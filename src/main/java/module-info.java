module com.macpurger {
    requires atlantafx.base;
    requires java.desktop;
    requires javafx.controls;
    requires javafx.fxml;
    requires org.apache.commons.io;
    requires org.apache.commons.lang3;
    requires org.kordamp.ikonli.bootstrapicons;
    requires org.kordamp.ikonli.javafx;
    requires org.slf4j;
    requires static lombok;

    exports org.company to javafx.graphics;
    opens org.company.ui to javafx.fxml;
}
