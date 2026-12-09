package org.company.ui;

import org.company.i18n.Localization;

import javafx.geometry.Pos;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.bootstrapicons.BootstrapIcons;
import org.kordamp.ikonli.javafx.FontIcon;

final class CandidateCell extends ListCell<CleanupSection.Row> {
    private final MainWindow window;
    private final Localization language;
    private final CheckBox check = new CheckBox();
    private final Label name = new Label();
    private final Label path = new Label();
    private final Label bytes = new Label();
    private final HBox line;

    CandidateCell(MainWindow window, Localization language) {
        this.window = window;
        this.language = language;
        var detail = new VBox(2, name, path);
        HBox.setHgrow(detail, Priority.ALWAYS);
        detail.setMinWidth(0);
        bytes.setMinWidth(Region.USE_PREF_SIZE);
        name.getStyleClass().add("filename");
        path.getStyleClass().add("muted");
        line = new HBox(12, check, new FontIcon(BootstrapIcons.FILE_EARMARK_TEXT), detail, bytes);
        line.setAlignment(Pos.CENTER_LEFT);
    }

    @Override
    protected void updateItem(CleanupSection.Row row, boolean empty) {
        if (getItem() != null) check.selectedProperty().unbindBidirectional(getItem().checked());
        super.updateItem(row, empty);
        if (empty || row == null) {
            setGraphic(null);
            return;
        }
        var file = row.file();
        check.selectedProperty().bindBidirectional(row.checked());
        check.setAccessibleText(window.display(file.path()));
        name.setText(file.path().getFileName().toString());
        String location = window.display(file.path().getParent());
        path.setText(switch (file.scope()) {
            case DOWNLOADS -> language.text("downloads") + " · " + location;
            case TRASH -> language.text("bin") + " · " + language.text("delete") + " · " + location;
            default -> location;
        });
        bytes.setText(language.size(file.bytes()));
        setGraphic(line);
    }
}
