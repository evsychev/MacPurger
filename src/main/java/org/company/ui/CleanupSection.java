package org.company.ui;

import org.company.cleanup.Cleaner;
import org.company.i18n.Localization;
import org.company.settings.Settings;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import org.kordamp.ikonli.bootstrapicons.BootstrapIcons;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Set;

final class CleanupSection {
    record Row(Cleaner.Candidate file, BooleanProperty checked) {
        Row(Cleaner.Candidate file) {
            this(file, new SimpleBooleanProperty(file.preselected()));
        }
    }

    private static final List<Cleaner.Scope> SCOPES = List.of(
        Cleaner.Scope.STANDARD, Cleaner.Scope.DOWNLOADS, Cleaner.Scope.TRASH);

    private final MainWindow window;
    private final Cleaner cleaner;
    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private Cleaner.Scope scope;
    private Map<Path, String> skipped = Map.of();
    private boolean scanned;
    private int selectedCount;

    @FXML private Label heading;
    @FXML private Button scan;
    @FXML private Button remove;
    @FXML private Button ignore;
    @FXML private ListView<Row> list;
    @FXML private Label placeholder;
    @FXML private ChoiceBox<String> scopeChoice;
    @FXML private Label ageLabel;
    @FXML private Spinner<Integer> age;
    @FXML private Button addFolder;
    @FXML private Button manageFolders;
    @FXML private Label status;
    @FXML private Button details;

    CleanupSection(MainWindow window, Cleaner cleaner, Cleaner.Scope scope) {
        this.window = window;
        this.cleaner = cleaner;
        this.scope = scope;
    }

    Parent loadView() throws IOException {
        boolean custom = scope == Cleaner.Scope.CUSTOM;
        Parent view = window.load("section.fxml", this);
        Localization language = window.language();
        heading.setText(language.text(custom ? "custom" : "standard"));
        heading.setGraphic(new FontIcon(custom ? BootstrapIcons.FOLDER_PLUS : BootstrapIcons.FOLDER));
        list.setItems(rows);
        list.setCellFactory(ignored -> new CandidateCell(window, language));

        for (Node node : List.of(scopeChoice, ageLabel, age)) show(node, !custom);
        show(addFolder, custom);
        show(manageFolders, custom);
        if (!custom) {
            scopeChoice.getItems().setAll(language.text("standard"), language.text("downloads"), language.text("bin"));
            scopeChoice.getSelectionModel().select(SCOPES.indexOf(scope));
            scopeChoice.setOnAction(event -> {
                int index = scopeChoice.getSelectionModel().getSelectedIndex();
                if (index >= 0 && scope != SCOPES.get(index)) {
                    scope = SCOPES.get(index);
                    reset();
                }
            });
            var valueFactory = new SpinnerValueFactory.IntegerSpinnerValueFactory(
                Settings.MIN_DAYS, Settings.MAX_DAYS, window.settings().days());
            age.setValueFactory(valueFactory);
            ageLabel.setLabelFor(age);
            age.valueProperty().addListener((observable, previous, days) -> {
                window.changeAge(days);
                if (days != window.settings().days()) valueFactory.setValue(window.settings().days());
            });
        }
        updateControls();
        return view;
    }

    void reset() {
        rows.clear();
        skipped = Map.of();
        selectedCount = 0;
        scanned = false;
        updateControls();
    }

    void updateControls() {
        var language = window.language();
        var folders = window.settings().folders();
        boolean needsFolder = scope == Cleaner.Scope.CUSTOM && folders.isEmpty();
        boolean trash = scope == Cleaner.Scope.TRASH;
        scan.setDisable(needsFolder);
        ignore.setDisable(selectedCount == 0);
        remove.setDisable(selectedCount == 0);
        remove.setText(language.text(trash ? "delete" : "trash"));
        age.setDisable(trash);
        manageFolders.setDisable(folders.isEmpty());
        manageFolders.setText(language.text("folders") + " (" + language.count(folders.size()) + ")");
        String prompt = scanned ? "empty" : needsFolder ? "add" : "scan";
        placeholder.setText(language.text(prompt));
        status.setText(scanned ? language.text("files") + " " + language.count(rows.size())
            + "   ·   " + language.text("selected") + " " + language.count(selectedCount) : "");
        details.setText(language.text("skipped") + " " + language.count(skipped.size()));
        show(details, !skipped.isEmpty());
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    @FXML
    void analyze() {
        Settings snapshot = window.settings();
        Cleaner.Scope target = scope;
        status.setText(window.language().text("scan") + "…");
        window.work(() -> cleaner.scan(target, snapshot.folders(), snapshot.ignored(), snapshot.days()), result -> {
            List<Row> found = result.files().stream().map(Row::new).toList();
            for (Row row : found) {
                row.checked().addListener((observable, previous, checked) -> {
                    selectedCount += checked ? 1 : -1;
                    updateControls();
                });
            }
            rows.setAll(found);
            selectedCount = (int) found.stream().filter(row -> row.checked().get()).count();
            skipped = result.skipped();
            scanned = true;
            updateControls();
        });
    }

    void hide(Set<Path> paths) {
        rows.removeIf(row -> paths.contains(row.file().path()));
        selectedCount = (int) rows.stream().filter(row -> row.checked().get()).count();
        updateControls();
    }

    private List<Cleaner.Candidate> selected() {
        return rows.stream().filter(row -> row.checked().get()).map(Row::file).toList();
    }

    @FXML
    private void exclude() {
        var ignored = new HashSet<>(window.settings().ignored());
        selected().forEach(file -> ignored.add(file.path()));
        if (window.save(window.settings().withIgnored(ignored))) window.hide(ignored);
    }

    @FXML
    private void clean() {
        var files = selected();
        var language = window.language();
        String action = language.text(scope == Cleaner.Scope.TRASH ? "delete" : "trash");
        if (files.isEmpty() || !window.confirm(action, files)) return;

        Settings snapshot = window.settings();
        var roots = cleaner.roots(scope, snapshot.folders());
        window.work(() -> cleaner.remove(files, snapshot.ignored(), roots, snapshot.days()), result -> {
            skipped = result.skipped();
            window.hide(result.removed());
            String summary = action + " — " + language.count(result.removed().size()) + "\n"
                + language.text("skipped") + " " + language.count(skipped.size());
            window.message(Alert.AlertType.INFORMATION, action, summary);
        });
    }

    @FXML
    private void chooseFolder() {
        window.chooseFolder();
    }

    @FXML
    private void showFolders() {
        window.showFolders();
    }

    @FXML
    private void showFailures() {
        window.showFailures(skipped);
    }

    Map<Path, LongSummaryStatistics> summaries(List<Path> folders) {
        Map<Path, LongSummaryStatistics> summaries = new HashMap<>();
        if (scanned) {
            for (Path folder : folders) {
                var stats = rows.stream().map(Row::file).filter(file -> file.path().startsWith(folder))
                    .mapToLong(Cleaner.Candidate::bytes).summaryStatistics();
                summaries.put(folder, stats);
            }
        }
        return summaries;
    }
}
