package org.company.ui;

import org.company.i18n.Localization;

import javafx.beans.binding.Bindings;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

record PathDialogs(Stage owner, String stylesheet, Localization language) {
    void edit(List<Path> paths, String titleKey, String buttonKey, Function<Path, String> label,
              Predicate<List<Path>> save) {
        var items = FXCollections.observableArrayList(paths);
        var list = new ListView<>(items);
        list.setPlaceholder(new Label(language.text("empty")));
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Path path, boolean empty) {
                super.updateItem(path, empty);
                setText(empty || path == null ? null : label.apply(path));
            }
        });
        var button = new Button(language.text(buttonKey));
        button.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        button.setOnAction(event -> {
            var selected = Set.copyOf(list.getSelectionModel().getSelectedItems());
            var remaining = items.stream().filter(path -> !selected.contains(path)).toList();
            if (save.test(remaining)) {
                items.setAll(remaining);
                list.refresh();
            }
        });
        var panel = new VBox(12, list, button);
        panel.setPadding(new Insets(16));
        VBox.setVgrow(list, Priority.ALWAYS);
        show(titleKey, panel);
    }

    List<Path> skipped(Map<Path, String> reasons, Map<Path, Path> accessFolders, Function<Path, String> display) {
        var list = new ListView<>(FXCollections.observableArrayList(reasons.keySet().stream().sorted().toList()));
        var selection = list.getSelectionModel();
        selection.setSelectionMode(SelectionMode.MULTIPLE);
        list.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(Path path, boolean empty) {
                super.updateItem(path, empty);
                setText(empty || path == null ? null : display.apply(path) + "   ·   " + language.text(reasons.get(path)));
            }
        });

        var all = new Button(language.text("selectAll"));
        all.setOnAction(event -> selection.selectAll());
        var none = new Button(language.text("clearSelection"));
        none.setOnAction(event -> selection.clearSelection());
        none.disableProperty().bind(selection.selectedItemProperty().isNull());

        var request = new ButtonType(language.text("requestAccess"), ButtonBar.ButtonData.OK_DONE);
        var close = new ButtonType(language.text("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE);
        var dialog = new Dialog<List<Path>>();
        dialog.initOwner(owner);
        dialog.setTitle(language.text("skipped"));
        dialog.setResizable(true);
        var panel = new VBox(10, list, new FlowPane(8, 6, all, none));
        VBox.setVgrow(list, Priority.ALWAYS);
        panel.setPrefSize(760, 380);
        var pane = dialog.getDialogPane();
        pane.getStylesheets().add(stylesheet);
        pane.setContent(panel);
        pane.getButtonTypes().setAll(request, close);
        pane.lookupButton(request).disableProperty().bind(Bindings.createBooleanBinding(
            () -> selection.getSelectedItems().stream().noneMatch(accessFolders::containsKey),
            selection.getSelectedItems()));
        dialog.setResultConverter(button -> button == request
            ? selection.getSelectedItems().stream().map(accessFolders::get).filter(Objects::nonNull).toList()
            : List.of());
        return dialog.showAndWait().orElseGet(List::of);
    }

    private void show(String titleKey, Parent panel) {
        var dialog = new Stage();
        dialog.initOwner(owner);
        dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(language.text(titleKey));
        var scene = new Scene(panel, 660, 380);
        scene.getStylesheets().add(stylesheet);
        dialog.setScene(scene);
        dialog.showAndWait();
    }
}
