package org.company.ui;

import org.company.i18n.Localization;

import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.nio.file.Path;
import java.util.List;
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

    void showEntries(String titleKey, List<String> entries) {
        var list = new ListView<>(FXCollections.observableArrayList(entries));
        show(titleKey, new BorderPane(list));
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
