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

    private final MainWindow window;
    private final Cleaner cleaner;
    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private final Cleaner.Scope scope;
    private Map<Path, String> skipped = Map.of();
    private boolean scanned;
    private int selectedCount;
    private int selectedInTrash;

    @FXML private Label heading;
    @FXML private Button scan;
    @FXML private Button remove;
    @FXML private Button ignore;
    @FXML private ListView<Row> list;
    @FXML private Label placeholder;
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

        for (Node node : List.of(ageLabel, age)) show(node, !custom);
        show(addFolder, custom);
        show(manageFolders, custom);
        if (!custom) {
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
        selectedInTrash = 0;
        scanned = false;
        updateControls();
    }

    void updateControls() {
        var language = window.language();
        var folders = window.settings().folders();
        boolean needsFolder = scope == Cleaner.Scope.CUSTOM && folders.isEmpty();
        scan.setDisable(needsFolder);
        ignore.setDisable(selectedCount == 0);
        remove.setDisable(selectedCount == 0);
        remove.setText(language.text(actionKey()));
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
        status.setText(window.language().text("scan") + "…");
        window.work(() -> cleaner.scan(scope, snapshot.folders(), snapshot.ignored(), snapshot.days()), result -> {
            List<Row> found = result.files().stream().map(Row::new).toList();
            for (Row row : found) {
                row.checked().addListener((observable, previous, checked) -> {
                    int delta = checked ? 1 : -1;
                    selectedCount += delta;
                    if (row.file().scope() == Cleaner.Scope.TRASH) selectedInTrash += delta;
                    updateControls();
                });
            }
            rows.setAll(found);
            recount();
            skipped = result.skipped();
            scanned = true;
            updateControls();
        });
    }

    void hide(Set<Path> paths) {
        rows.removeIf(row -> paths.contains(row.file().path()));
        recount();
        updateControls();
    }

    private void recount() {
        selectedCount = 0;
        selectedInTrash = 0;
        for (Row row : rows) {
            if (!row.checked().get()) continue;
            selectedCount++;
            if (row.file().scope() == Cleaner.Scope.TRASH) selectedInTrash++;
        }
    }

    private String actionKey() {
        if (selectedInTrash == 0) return "trash";
        return selectedInTrash == selectedCount ? "delete" : "clean";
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
        if (files.isEmpty()) return;
        String action = language.text(actionKey());
        var moves = files.stream().filter(f -> f.scope() != Cleaner.Scope.TRASH).toList();
        var deletions = files.stream().filter(f -> f.scope() == Cleaner.Scope.TRASH).toList();
        if (!moves.isEmpty() && !window.confirm(language.text("trash"), moves)) return;
        if (!deletions.isEmpty() && !window.confirm(language.text("delete"), deletions)) return;

        Settings snapshot = window.settings();
        var roots = cleaner.roots(scope, snapshot.folders());
        window.work(() -> cleaner.remove(files, snapshot.ignored(), roots, snapshot.days()), result -> {
            skipped = result.skipped();
            window.hide(result.removed());
            var summary = new StringBuilder();
            if (!moves.isEmpty()) appendResult(summary, "trash", moves, result.removed());
            if (!deletions.isEmpty()) appendResult(summary, "delete", deletions, result.removed());
            summary.append(language.text("skipped")).append(" ").append(language.count(skipped.size()));
            window.message(Alert.AlertType.INFORMATION, action, summary.toString());
        });
    }

    private void appendResult(StringBuilder summary, String key, List<Cleaner.Candidate> files, Set<Path> removed) {
        long count = files.stream().filter(file -> removed.contains(file.path())).count();
        var language = window.language();
        summary.append(language.text(key)).append(" — ").append(language.count(count)).append("\n");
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
