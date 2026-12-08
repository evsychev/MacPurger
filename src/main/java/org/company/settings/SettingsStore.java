package org.company.settings;

import org.apache.commons.lang3.math.NumberUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

public final class SettingsStore {
    private final Path file;

    public SettingsStore(Path file) {
        this.file = file.toAbsolutePath().normalize();
    }

    public Settings load() throws IOException {
        var properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (NoSuchFileException missing) {
            // First launch uses the system language and the standard cleanup settings.
        }
        return new Settings(
                properties.getProperty("language", Locale.getDefault().toLanguageTag()),
                Boolean.parseBoolean(properties.getProperty("dark", "true")),
                Integer.parseInt(properties.getProperty("days", Integer.toString(Settings.DEFAULT_DAYS))),
                readPaths(properties, "folder."), Set.copyOf(readPaths(properties, "ignore.")));
    }

    private static List<Path> readPaths(Properties properties, String prefix) {
        // Older files also use numbered keys, sometimes starting above zero for exclusions.
        Comparator<String> byIndex = Comparator.comparingInt(key ->
                NumberUtils.toInt(key.substring(prefix.length()), Integer.MAX_VALUE));
        return properties.stringPropertyNames().stream()
                .filter(key -> key.startsWith(prefix))
                .sorted(byIndex.thenComparing(Comparator.naturalOrder()))
                .map(properties::getProperty)
                .map(Path::of)
                .filter(Path::isAbsolute)
                .map(Path::normalize)
                .distinct()
                .toList();
    }

    public void save(Settings settings) throws IOException {
        var properties = new Properties();
        properties.setProperty("language", settings.language());
        properties.setProperty("dark", Boolean.toString(settings.dark()));
        properties.setProperty("days", Integer.toString(settings.days()));
        writePaths(properties, "folder.", settings.folders());
        writePaths(properties, "ignore.", settings.ignored().stream().sorted().toList());

        Path parent = Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(parent, "settings-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                properties.store(output, "MacPurger");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void writePaths(Properties properties, String prefix, Collection<Path> paths) {
        int index = 0;
        for (Path path : paths) {
            properties.setProperty(prefix + index++, path.toString());
        }
    }
}
