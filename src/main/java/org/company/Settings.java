package org.company;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

record Settings(String language, boolean dark, int days, List<Path> folders, Set<Path> ignored) {
    Settings {
        folders = List.copyOf(folders);
        ignored = Set.copyOf(ignored);
        if (days < 1 || days > 3650) throw new IllegalArgumentException("days");
    }

    static Settings load(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.exists(file)) try (var in = Files.newInputStream(file)) { p.load(in); }
        return new Settings(p.getProperty("language","en"), Boolean.parseBoolean(p.getProperty("dark","true")),
            Integer.parseInt(p.getProperty("days","30")), paths(p,"folder."), Set.copyOf(paths(p,"ignore.")));
    }

    private static List<Path> paths(Properties p,String prefix) {
        return p.stringPropertyNames().stream().filter(k -> k.startsWith(prefix)).map(p::getProperty)
            .map(Path::of).filter(Path::isAbsolute).map(Path::normalize).distinct().sorted().toList();
    }

    void save(Path file) throws IOException {
        Properties p = new Properties();
        p.setProperty("language",language);
        p.setProperty("dark",String.valueOf(dark));
        p.setProperty("days",String.valueOf(days));
        int i = 0;
        for (Path path : folders) p.setProperty("folder."+i++,path.toString());
        for (Path path : ignored) p.setProperty("ignore."+i++,path.toString());
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(),"settings-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) { p.store(out,"MacPurger"); }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
}
