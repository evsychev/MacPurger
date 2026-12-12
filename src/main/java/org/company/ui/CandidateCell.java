package org.company.ui;

import org.company.i18n.Localization;
import org.company.cleanup.Cleaner;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.kordamp.ikonli.bootstrapicons.BootstrapIcons;
import org.kordamp.ikonli.javafx.FontIcon;

final class CandidateCell extends TableCell<CleanupSection.Row, Cleaner.Candidate> {
    private final MainWindow window;
    private final Localization language;
    private final Label name = new Label();
    private final Label path = new Label();
    private final HBox line;

    CandidateCell(MainWindow window, Localization language) {
        this.window = window;
        this.language = language;
        var detail = new VBox(2, name, path);
        HBox.setHgrow(detail, Priority.ALWAYS);
        detail.setMinWidth(0);
        name.getStyleClass().add("filename");
        path.getStyleClass().add("muted");
        line = new HBox(12, new FontIcon(BootstrapIcons.FILE_EARMARK_TEXT), detail);
        line.setAlignment(Pos.CENTER_LEFT);
    }

    @Override
    protected void updateItem(Cleaner.Candidate file, boolean empty) {
        super.updateItem(file, empty);
        if (empty || file == null) {
            setGraphic(null);
            return;
        }
        name.setText(file.path().getFileName().toString());
        String location = window.display(file.path().getParent());
        path.setText(switch (file.scope()) {
            case DOWNLOADS -> language.text("downloads") + " · " + location;
            default -> location;
        });
        setGraphic(line);
    }
}
