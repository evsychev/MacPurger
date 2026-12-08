package org.company.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SettingsStoreTest {
    @TempDir Path home;

    @Test
    @ResourceLock(Resources.LOCALE)
    void firstLaunchUsesSystemLanguageWithEnglishFallback() throws IOException {
        Locale previous = Locale.getDefault();
        try {
            var store = new SettingsStore(home.resolve("settings.properties"));
            Locale.setDefault(Locale.forLanguageTag("ru-KZ"));
            var defaults = store.load();
            assertEquals("ru", defaults.language());
            assertTrue(defaults.dark());
            assertEquals(30, defaults.days());
            Locale.setDefault(Locale.ITALY);
            assertEquals("en", store.load().language());
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void settingsRoundTripPreservesFolderOrderAndExclusions() throws IOException {
        var store = new SettingsStore(home.resolve("app/settings.properties"));
        var original = new Settings("ru", false, 90, List.of(home.resolve("Я"), home.resolve("А")),
                Set.of(home.resolve("Папка с пробелами")));
        store.save(original);
        assertEquals(original, store.load());
        store.save(original.withDays(60));
        assertEquals(original.withDays(60), store.load());
    }

    @Test
    void readsPreviouslySavedNumberedPathsAndRejectsInvalidAge() throws IOException {
        Path config = home.resolve("settings.properties");
        var store = new SettingsStore(config);
        Files.writeString(config, "language=de\nfolder.10=/Z\nfolder.2=/A/../B\nignore.11=/old.ignore\n");
        assertEquals(List.of(Path.of("/B"), Path.of("/Z")), store.load().folders());
        assertEquals(Set.of(Path.of("/old.ignore")), store.load().ignored());
        assertEquals("de", store.load().language());
        Files.writeString(config, "days=0\n");
        assertThrows(IllegalArgumentException.class, store::load);
        assertEquals("days=0\n", Files.readString(config));
    }
}
