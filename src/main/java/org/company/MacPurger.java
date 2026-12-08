package org.company;

import org.company.cleanup.Cleaner;
import org.company.i18n.Localization;
import org.company.settings.Settings;
import org.company.settings.SettingsStore;
import org.company.ui.MainWindow;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

public final class MacPurger extends Application {
    private FileChannel instance;

    @Override
    public void start(Stage primary) {
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        Path directory = home.resolve("Library/Application Support/MacPurger");
        Localization language = new Localization(Localization.supportedLanguage(Locale.getDefault()));
        try {
            Files.createDirectories(directory);
            instance = FileChannel.open(directory.resolve("session.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            if (instance.tryLock() == null) {
                startupMessage(Alert.AlertType.INFORMATION, language, language.text("alreadyRunning"));
                return;
            }
            SettingsStore store = new SettingsStore(directory.resolve("settings.properties"));
            Settings settings = store.load();
            language = new Localization(settings.language());
            new MainWindow(primary, home, new Cleaner(home), store, settings, language).show();
        } catch (IOException | IllegalArgumentException e) {
            startupMessage(Alert.AlertType.ERROR, language, directory + "\n" + e.getLocalizedMessage());
        }
    }

    private static void startupMessage(Alert.AlertType type, Localization language, String details) {
        ButtonType ok = new ButtonType(language.text("ok"), ButtonBar.ButtonData.OK_DONE);
        Alert alert = new Alert(type, details, ok);
        alert.setTitle("MacPurger");
        alert.setHeaderText(type == Alert.AlertType.ERROR ? language.text("error") : null);
        alert.showAndWait();
        Platform.exit();
    }

    @Override
    public void stop() throws IOException {
        if (instance != null) {
            instance.close();
        }
    }
}
