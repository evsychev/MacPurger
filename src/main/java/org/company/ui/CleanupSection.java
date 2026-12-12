package org.company.ui;

import org.company.cleanup.Cleaner;
import org.company.i18n.Localization;
import org.company.settings.Settings;

import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
import javafx.fxml.FXML;
import javafx.concurrent.Task;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.CheckBox;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.bootstrapicons.BootstrapIcons;
import org.kordamp.ikonli.javafx.FontIcon;

import java.io.IOException;
import java.nio.file.Path;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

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
    private Map<Path, Path> accessFolders = Map.of();
    private List<Path> pendingAccessCheck = List.of();
    private boolean scanned;
    private int selectedCount;
    private long totalBytes;
    private long selectedBytes;
    private boolean updatingSelection;

    @FXML private Label heading;
    @FXML private Button scan;
    @FXML private Button remove;
    @FXML private Button ignore;
    @FXML private CheckBox selectAll;
    @FXML private TableView<Row> files;
    @FXML private TableColumn<Row, Boolean> selectedColumn;
    @FXML private TableColumn<Row, Cleaner.Candidate> fileColumn;
    @FXML private TableColumn<Row, Long> sizeColumn;
    @FXML private Label placeholder;
    @FXML private Label ageLabel;
    @FXML private Spinner<Integer> age;
    @FXML private Button addFolder;
    @FXML private Button manageFolders;
    @FXML private Label status;
    @FXML private Node scanProgress;
    @FXML private Node controls;
    @FXML private Node footer;
    @FXML private ScrollPane workerScroll;
    @FXML private VBox workerRows;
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
        configureTable(language);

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
        show(scanProgress, false);
        updateControls();
        return view;
    }

    private void configureTable(Localization language) {
        var sorted = new SortedList<>(rows);
        sorted.comparatorProperty().bind(files.comparatorProperty());
        files.setItems(sorted);
        files.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        selectedColumn.setCellValueFactory(cell -> cell.getValue().checked());
        selectedColumn.setCellFactory(CheckBoxTableCell.forTableColumn(selectedColumn));

        fileColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().file()));
        var collator = Collator.getInstance(language.messages().getLocale());
        fileColumn.setComparator(Comparator.comparing((Cleaner.Candidate file) -> file.path().getFileName().toString(), collator)
            .thenComparing(Cleaner.Candidate::path));
        fileColumn.setCellFactory(ignored -> new CandidateCell(window, language));

        sizeColumn.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(cell.getValue().file().bytes()));
        sizeColumn.setCellFactory(ignored -> new TableCell<>() {
            @Override
            protected void updateItem(Long bytes, boolean empty) {
                super.updateItem(bytes, empty);
                setText(empty || bytes == null ? null : language.size(bytes));
            }
        });
        sizeColumn.setSortType(TableColumn.SortType.DESCENDING);
        files.getSortOrder().setAll(List.of(sizeColumn));
    }

    void reset() {
        rows.clear();
        skipped = Map.of();
        accessFolders = Map.of();
        pendingAccessCheck = List.of();
        selectedCount = 0;
        totalBytes = 0;
        selectedBytes = 0;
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
        boolean allSelected = !rows.isEmpty() && selectedCount == rows.size();
        String checkboxLabel = language.text(allSelected ? "clearSelection" : "selectAll");
        selectAll.setDisable(rows.isEmpty());
        selectAll.setIndeterminate(selectedCount > 0 && !allSelected);
        selectAll.setSelected(allSelected);
        selectAll.setAccessibleText(checkboxLabel);
        Tooltip tooltip = selectAll.getTooltip();
        if (tooltip == null) selectAll.setTooltip(new Tooltip(checkboxLabel));
        else tooltip.setText(checkboxLabel);
        remove.setText(language.text("trash"));
        manageFolders.setDisable(folders.isEmpty());
        manageFolders.setText(language.text("folders") + " (" + language.count(folders.size()) + ")");
        String prompt = scanned ? "empty" : needsFolder ? "add" : "scan";
        placeholder.setText(language.text(prompt));
        status.setText(scanned ? language.text("files") + " " + language.count(rows.size()) + " (" + language.size(totalBytes) + ")"
            + "   ·   " + language.text("selected") + " " + language.count(selectedCount) + " (" + language.size(selectedBytes) + ")" : "");
        details.setText(language.text("skipped") + " " + language.count(skipped.size()));
        show(details, !skipped.isEmpty());
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    @FXML
    private void analyze() {
        var selectedFolders = pendingAccessCheck;
        Settings snapshot = window.settings();
        int workers = cleaner.scanWorkerCount();
        var paths = new AtomicReferenceArray<Path>(workers);
        var labels = new ArrayList<Label>(workers);
        for (int index = 0; index < workers; index++) {
            var label = new Label(workerLine(index, null));
            label.setWrapText(true);
            label.setMaxWidth(Double.MAX_VALUE);
            labels.add(label);
        }
        workerRows.getChildren().setAll(labels);
        workerScroll.setPrefViewportHeight(Math.min(workers * 23.0, 130));
        var lastRefresh = new AtomicLong(System.nanoTime() - 80_000_000L);
        Runnable refresh = () -> {
            if (!scanProgress.isVisible()) return;
            for (int index = 0; index < workers; index++) {
                String text = workerLine(index, paths.get(index));
                Label label = labels.get(index);
                if (!label.getText().equals(text)) label.setText(text);
            }
        };
        var task = new Task<Cleaner.Scan>() {
            @Override
            protected Cleaner.Scan call() {
                return cleaner.scan(scope, snapshot.folders(), snapshot.ignored(), snapshot.days(), (worker, path) -> {
                    paths.set(worker, path);
                    long previous = lastRefresh.get();
                    long now = System.nanoTime();
                    if (now - previous >= 80_000_000L && lastRefresh.compareAndSet(previous, now)) {
                        Platform.runLater(refresh);
                    }
                });
            }
        };
        show(scanProgress, true);
        task.stateProperty().addListener((observable, previous, state) -> {
            switch (state) {
                case SUCCEEDED, FAILED, CANCELLED -> {
                    refresh.run();
                    show(scanProgress, false);
                    workerRows.getChildren().clear();
                }
                default -> { }
            }
        });
        window.work(task, result -> {
            List<Row> found = result.files().stream().map(Row::new).toList();
            for (Row row : found) {
                row.checked().addListener((observable, previous, checked) -> {
                    int delta = checked ? 1 : -1;
                    selectedCount += delta;
                    selectedBytes += delta * row.file().bytes();
                    if (!updatingSelection) updateControls();
                });
            }
            rows.setAll(found);
            recount();
            skipped = result.skipped();
            accessFolders = result.accessFolders();
            scanned = true;
            updateControls();
            pendingAccessCheck = List.of();
            if (selectedFolders.isEmpty()) {
                pendingAccessCheck = window.offerFolderAccess(accessFolders.values());
            } else if (accessFolders.values().stream().anyMatch(folder -> selectedFolders.stream().anyMatch(folder::startsWith))) {
                window.offerAccessSettings();
            }
        });
    }

    private String workerLine(int index, Path path) {
        var language = window.language();
        return language.text("scanWorker") + " " + language.count(index + 1)
            + " · " + (path == null ? "—" : path.toAbsolutePath());
    }

    void setBusy(boolean busy) {
        controls.setDisable(busy);
        files.setDisable(busy);
        footer.setDisable(busy);
    }

    void hide(Set<Path> paths) {
        rows.removeIf(row -> paths.contains(row.file().path()));
        recount();
        updateControls();
    }

    private void recount() {
        selectedCount = 0;
        totalBytes = 0;
        selectedBytes = 0;
        for (Row row : rows) {
            long bytes = row.file().bytes();
            totalBytes += bytes;
            if (!row.checked().get()) continue;
            selectedCount++;
            selectedBytes += bytes;
        }
    }

    private List<Cleaner.Candidate> selected() {
        return rows.stream().filter(row -> row.checked().get()).map(Row::file).toList();
    }

    @FXML
    private void selectAll() {
        setSelection(selectedCount < rows.size());
    }

    private void setSelection(boolean checked) {
        updatingSelection = true;
        try {
            for (Row row : rows) row.checked().set(checked);
        } finally {
            updatingSelection = false;
            updateControls();
        }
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
        String action = language.text("trash");
        if (!window.confirm(action, files)) return;

        Settings snapshot = window.settings();
        var roots = cleaner.roots(scope, snapshot.folders());
        window.work(() -> cleaner.remove(files, snapshot.ignored(), roots, snapshot.days()), result -> {
            skipped = result.skipped();
            accessFolders = result.accessFolders();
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
        var selected = window.showFailures(skipped, accessFolders);
        if (!selected.isEmpty()) {
            var pending = new ArrayList<>(pendingAccessCheck);
            pending.addAll(selected);
            pendingAccessCheck = List.copyOf(pending);
        }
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
