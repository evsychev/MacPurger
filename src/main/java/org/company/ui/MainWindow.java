package org.company.ui;

import org.company.cleanup.Cleaner;
import org.company.cleanup.SystemTrash;
import org.company.cleanup.MacAccess;
import org.company.i18n.Localization;
import org.company.settings.Settings;
import org.company.settings.SettingsStore;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.SplitPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.BorderPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;
import org.kordamp.ikonli.bootstrapicons.BootstrapIcons;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class MainWindow {
    private static final String CSS = Objects.requireNonNull(MainWindow.class.getResource("/ui/app.css")).toExternalForm();
    private final Stage stage;
    private final Path home;
    private final SettingsStore store;
    private final CleanupSection standard;
    private final CleanupSection custom;
    private Settings settings;
    private Localization language;
    private boolean busy;

    @FXML private ComboBox<String> languageChoice;
    @FXML private ToggleButton mode;
    @FXML private SplitPane sections;

    public MainWindow(Stage stage, Path home, Cleaner cleaner, SettingsStore store, Settings settings, Localization language) {
        this.stage = stage;
        this.home = home;
        this.store = store;
        this.settings = settings;
        this.language = language;
        standard = new CleanupSection(this, cleaner, Cleaner.Scope.STANDARD);
        custom = new CleanupSection(this, cleaner, Cleaner.Scope.CUSTOM);
    }

    public void show() throws IOException {
        updateTheme();
        stage.setTitle("MacPurger");
        stage.setScene(new Scene(loadView(), 1040, 750));
        stage.getScene().getStylesheets().add(CSS);
        stage.setMinWidth(840);
        stage.setMinHeight(590);
        stage.setOnCloseRequest(event -> {
            if (busy) event.consume();
        });
        stage.show();
    }

    private Parent loadView() throws IOException {
        Parent root = load("main.fxml", this);
        sections.getItems().setAll(standard.loadView(), custom.loadView());
        languageChoice.getItems().setAll(Localization.LANGUAGES);
        languageChoice.setConverter(new StringConverter<>() {
            @Override
            public String toString(String code) {
                if (code == null) return "";
                Locale locale = Locale.forLanguageTag(code);
                return locale.getDisplayLanguage(locale);
            }

            @Override
            public String fromString(String value) {
                throw new UnsupportedOperationException();
            }
        });
        languageChoice.setValue(settings.language());
        languageChoice.valueProperty().addListener((observable, previous, choice) -> changeLanguage(choice));
        showThemeChoice();
        return root;
    }

    Parent load(String file, Object controller) throws IOException {
        var url = Objects.requireNonNull(MainWindow.class.getResource("/ui/" + file));
        var loader = new FXMLLoader(url, language.messages());
        loader.setController(controller);
        return loader.load();
    }

    Settings settings() {
        return settings;
    }

    Localization language() {
        return language;
    }

    String display(Path path) {
        if (path.equals(home)) return "~";
        return path.startsWith(home) ? "~/" + home.relativize(path) : path.toString();
    }

    private void changeLanguage(String choice) {
        if (choice == null || choice.equals(settings.language())) return;
        if (save(settings.withLanguage(choice))) {
            language = new Localization(choice);
            try {
                double[] positions = sections.getDividerPositions();
                stage.getScene().setRoot(loadView());
                sections.setDividerPositions(positions);
            } catch (IOException e) {
                message(Alert.AlertType.ERROR, language.text("error"), e.getLocalizedMessage());
            }
        } else {
            languageChoice.setValue(settings.language());
        }
    }

    @FXML
    private void changeTheme() {
        if (save(settings.withDark(mode.isSelected()))) {
            updateTheme();
        }
        showThemeChoice();
    }

    private void updateTheme() {
        var theme = settings.dark() ? new PrimerDark().getUserAgentStylesheet() : new PrimerLight().getUserAgentStylesheet();
        Application.setUserAgentStylesheet(theme);
    }

    private void showThemeChoice() {
        mode.setText(language.text(settings.dark() ? "dark" : "light"));
        mode.setGraphic(new FontIcon(settings.dark() ? BootstrapIcons.MOON : BootstrapIcons.SUN));
        mode.setSelected(settings.dark());
    }

    boolean save(Settings next) {
        try {
            store.save(next);
            settings = next;
            return true;
        } catch (IOException e) {
            message(Alert.AlertType.ERROR, language.text("error"), e.getLocalizedMessage());
            return false;
        }
    }

    void changeAge(int days) {
        if (days != settings.days() && save(settings.withDays(days))) {
            standard.reset();
            custom.reset();
        }
    }

    void hide(Set<Path> paths) {
        standard.hide(paths);
        custom.hide(paths);
    }

    void chooseFolder() {
        var chooser = new DirectoryChooser();
        chooser.setTitle(language.text("add"));
        File file = chooser.showDialog(stage);
        if (file == null) return;
        Path folder = file.toPath().toAbsolutePath().normalize();
        addFolder(folder);
    }

    void addFolder(Path folder) {
        if (settings.folders().contains(folder)) return;
        var folders = new ArrayList<>(settings.folders());
        folders.add(folder);
        if (save(settings.withFolders(folders))) custom.reset();
    }

    void showFolders() {
        var folders = settings.folders();
        var summaries = custom.summaries(folders);
        new PathDialogs(stage, CSS, language).edit(folders, "folders", "forget",
            path -> {
                var stats = summaries.get(path);
                if (stats == null) return display(path);
                return display(path) + "   ·   " + language.text("files") + " " + language.count(stats.getCount())
                    + "   ·   " + language.size(stats.getSum());
            }, remaining -> {
                if (!save(settings.withFolders(remaining))) return false;
                custom.reset();
                summaries.clear();
                return true;
            });
    }

    @FXML
    private void showIgnored() {
        new PathDialogs(stage, CSS, language).edit(settings.ignored().stream().sorted().toList(), "ignored", "restore",
            this::display, remaining -> save(settings.withIgnored(Set.copyOf(remaining))));
    }

    List<Path> showFailures(Map<Path, String> skipped, Map<Path, Path> accessFolders) {
        var selected = new PathDialogs(stage, CSS, language).skipped(skipped, accessFolders, this::display);
        return requestFolderAccess(selected);
    }

    List<Path> offerFolderAccess(Collection<Path> requested) {
        var folders = MacAccess.folders(requested);
        if (folders.isEmpty()) return List.of();

        String title = language.text("requestAccess");
        var allow = new ButtonType(title, ButtonBar.ButtonData.OK_DONE);
        var cancel = new ButtonType(language.text("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION,
            language.text("folderAccessPrompt") + " (" + language.count(folders.size()) + ")", cancel, allow);
        style(prompt, title);
        return prompt.showAndWait().orElse(cancel) == allow ? requestFolderAccess(folders) : List.of();
    }

    private List<Path> requestFolderAccess(Collection<Path> requested) {
        var selectedFolders = new ArrayList<Path>();
        for (Path folder : MacAccess.folders(requested)) {
            if (selectedFolders.stream().anyMatch(folder::startsWith)) continue;
            var chooser = new DirectoryChooser();
            chooser.setTitle(language.text("requestAccess") + " — " + folder);
            Path initial = folder;
            while (initial != null && !Files.isDirectory(initial)) initial = initial.getParent();
            if (initial != null) chooser.setInitialDirectory(initial.toFile());
            File choice = chooser.showDialog(stage);
            if (choice == null) break;
            Path selected = choice.toPath().toAbsolutePath().normalize();
            if (!folder.startsWith(selected)) {
                message(Alert.AlertType.WARNING, language.text("requestAccess"),
                    language.text("folderAccessMismatch") + "\n" + folder);
                break;
            }
            selectedFolders.add(selected);
        }
        return selectedFolders;
    }

    void offerAccessSettings() {
        var settings = new ButtonType(language.text("trashAccessSettings"), ButtonBar.ButtonData.OTHER);
        var cancel = new ButtonType(language.text("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var prompt = new Alert(Alert.AlertType.INFORMATION, language.text("folderAccessStillDenied"), cancel, settings);
        style(prompt, language.text("requestAccess"));
        if (prompt.showAndWait().orElse(cancel) == settings) openAccessSettings();
    }

    private void openAccessSettings() {
        work(() -> {
            MacAccess.openSettings();
            return null;
        }, ignored -> {});
    }

    @FXML
    private void emptyTrash() {
        work(SystemTrash::summarize, this::confirmEmptyTrash);
    }

    private void confirmEmptyTrash(SystemTrash.Summary summary) {
        String title = language.text("emptyTrash");
        if (summary.items() == 0) {
            message(Alert.AlertType.INFORMATION, title, language.text("empty"));
            return;
        }
        var cancel = new ButtonType(language.text("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var empty = new ButtonType(title, ButtonBar.ButtonData.OTHER);
        String size = summary.bytes().isPresent() ? language.size(summary.bytes().getAsLong()) : "—";
        String detail = language.text("trashItems") + " " + language.count(summary.items())
            + "   ·   " + language.text("trashSize") + " " + size;
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, language.text("emptyTrashConfirm") + "\n\n" + detail, cancel, empty);
        var access = new ButtonType(language.text("trashAccessSettings"), ButtonBar.ButtonData.HELP);
        if (summary.bytes().isEmpty()) {
            prompt.setContentText(prompt.getContentText() + "\n\n" + language.text("trashAccessHint"));
            prompt.getButtonTypes().add(access);
        }
        style(prompt, title);
        prompt.getDialogPane().lookupButton(empty).getStyleClass().add("empty-trash");
        var choice = prompt.showAndWait().orElse(cancel);
        if (choice == access) {
            openAccessSettings();
            return;
        }
        if (choice != empty) return;

        work(() -> {
            SystemTrash.empty();
            return null;
        }, ignored -> {});
    }

    boolean confirm(String action, List<Cleaner.Candidate> files) {
        var confirm = new ButtonType(action, ButtonBar.ButtonData.OK_DONE);
        var cancel = new ButtonType(language.text("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        long bytes = files.stream().mapToLong(Cleaner.Candidate::bytes).sum();
        String summary = language.text("selected") + " " + language.count(files.size()) + "   ·   " + language.size(bytes);
        var prompt = new Alert(Alert.AlertType.CONFIRMATION, summary, cancel, confirm);
        style(prompt, action);
        prompt.setHeaderText(action + "?");
        return prompt.showAndWait().orElse(cancel) == confirm;
    }

    void message(Alert.AlertType type, String title, String body) {
        var ok = new ButtonType(language.text("ok"), ButtonBar.ButtonData.OK_DONE);
        var alert = new Alert(type, body, ok);
        style(alert, title);
        alert.showAndWait();
    }

    private void style(Alert alert, String title) {
        alert.initOwner(stage);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.getDialogPane().getStylesheets().add(CSS);
    }

    <T> void work(Callable<T> job, Consumer<T> success) {
        var task = new Task<T>() {
            @Override
            protected T call() throws Exception {
                return job.call();
            }
        };
        work(task, success);
    }

    <T> void work(Task<T> task, Consumer<T> success) {
        setBusy(true);
        task.setOnSucceeded(event -> {
            setBusy(false);
            success.accept(task.getValue());
        });
        task.setOnCancelled(event -> setBusy(false));
        task.setOnFailed(event -> {
            setBusy(false);
            standard.updateControls();
            custom.updateControls();
            message(Alert.AlertType.ERROR, language.text("error"), task.getException().toString());
        });
        Thread.startVirtualThread(task);
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        ((BorderPane) stage.getScene().getRoot()).getTop().setDisable(busy);
        standard.setBusy(busy);
        custom.setBusy(busy);
    }
}
