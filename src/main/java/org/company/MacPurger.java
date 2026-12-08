package org.company;

import javafx.application.Application;
import javafx.beans.property.*;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.fxml.FXMLLoader;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.stage.*;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.text.NumberFormat;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class MacPurger extends Application {
    private static final List<String> LANGS = List.of("en","zh","hi","es","ar","fr","bn","pt","id","ur","ru","de","ja","pcm","arz","mr","vi","te","ha","tr");
    private final Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
    private final Path config = home.resolve("Library/Application Support/MacPurger/settings.properties");
    private final Cleaner cleaner = new Cleaner(home);
    private final BorderPane root = new BorderPane();
    private final String css = Objects.requireNonNull(getClass().getResource("/ui/app.css")).toExternalForm();
    private Settings settings;
    private ResourceBundle messages;
    private Stage stage;
    private Section standard,custom;
    private FileChannel instance;
    private Task<?> running;

    @Override public void start(Stage primary) throws IOException {
        stage = primary;
        Files.createDirectories(config.getParent());
        instance = FileChannel.open(config.resolveSibling("session.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
        if (instance.tryLock() == null) {
            new Alert(Alert.AlertType.INFORMATION,"MacPurger is already running.").showAndWait();
            javafx.application.Platform.exit();
            return;
        }
        try { settings = Settings.load(config); }
        catch (IOException | IllegalArgumentException e) {
            new Alert(Alert.AlertType.ERROR,"MacPurger: "+config+"\n"+e.getLocalizedMessage()).showAndWait();
            javafx.application.Platform.exit();
            return;
        }
        standard = new Section(false); custom = new Section(true);
        var split = new SplitPane(standard.box,custom.box);
        split.setOrientation(Orientation.VERTICAL);
        root.setCenter(split);
        refresh();
        stage.setTitle("MacPurger");
        stage.setScene(scene(root,1040,750));
        stage.setMinWidth(840); stage.setMinHeight(590);
        stage.setOnCloseRequest(e -> { if (running!=null) e.consume(); });
        stage.show();
    }

    @Override public void stop() throws IOException { if (instance!=null) instance.close(); }

    private String t(String key) { return messages.getString(key); }
    private Locale locale() { return Locale.forLanguageTag(settings.language()); }
    private String size(long bytes) {
        double n=bytes; int unit=0;
        var units=List.of("B","KB","MB","GB","TB");
        while (n>=1000 && unit<units.size()-1) { n/=1000; unit++; }
        var format=NumberFormat.getNumberInstance(locale()); format.setMaximumFractionDigits(1);
        return format.format(n)+" "+units.get(unit);
    }
    private String display(Path path) {
        return path.startsWith(home) ? "~/"+home.relativize(path) : path.toString();
    }
    private Scene scene(Parent content,int width,int height) {
        Scene scene = new Scene(content,width,height);
        scene.getStylesheets().add(css); theme(content);
        return scene;
    }
    private void theme(Parent node) {
        node.getStyleClass().remove("dark");
        if (settings.dark()) node.getStyleClass().add("dark");
    }

    private static SVGPath icon(String outline) {
        SVGPath icon = new SVGPath();
        icon.setContent(outline);
        icon.getStyleClass().add("icon");
        return icon;
    }

    private void refresh() {
        messages = ResourceBundle.getBundle("ui.Messages",locale(),MacPurger.class.getModule());
        theme(root);
        Label brand = new Label("MacPurger");
        brand.getStyleClass().add("brand");
        brand.setGraphic(icon("M2 5 H20 M7 5 V2 H15 V5 M4 5 L5 21 H17 L18 5 M9 9 V17 M13 9 V17"));
        Region space = new Region(); HBox.setHgrow(space,Priority.ALWAYS);
        ComboBox<String> languages = new ComboBox<>();
        for (String code : LANGS) {
            Locale loc = Locale.forLanguageTag(code);
            languages.getItems().add(loc.getDisplayLanguage(loc));
        }
        languages.getSelectionModel().select(Math.max(0,LANGS.indexOf(settings.language())));
        languages.setAccessibleText(t("language"));
        languages.setOnAction(e -> {
            String language = LANGS.get(languages.getSelectionModel().getSelectedIndex());
            save(new Settings(language,settings.dark(),settings.days(),settings.folders(),settings.ignored()));
            refresh();
        });
        var mode = new ToggleButton(settings.dark() ? "☾  "+t("dark") : "☀  "+t("light"));
        mode.setSelected(settings.dark());
        mode.setOnAction(e -> {
            save(new Settings(settings.language(),!settings.dark(),settings.days(),settings.folders(),settings.ignored()));
            refresh();
        });
        var ignored = new Button(t("ignored")); ignored.setOnAction(e -> showIgnored());
        var toolbar = new HBox(10,brand,space,languages,mode,ignored);
        toolbar.setAlignment(Pos.CENTER_LEFT); toolbar.getStyleClass().add("toolbar");
        root.setTop(toolbar); standard.labels(); custom.labels();
    }

    private boolean save(Settings next) {
        try { next.save(config); settings=next; return true; }
        catch (IOException e) { message(t("error"), e.getLocalizedMessage()); return false; }
    }

    private void message(String title,String body) {
        var alert = new Alert(Alert.AlertType.INFORMATION,body);
        style(alert,title); alert.showAndWait();
    }

    private void style(Dialog<?> dialog,String title) {
        dialog.initOwner(stage); dialog.setTitle(title); dialog.setHeaderText(null);
        dialog.getDialogPane().getStylesheets().add(css); theme(dialog.getDialogPane());
    }

    private <T> void work(Callable<T> job,Consumer<T> success) {
        Task<T> task = new Task<>() { @Override protected T call() throws Exception { return job.call(); } };
        running=task; root.setDisable(true);
        task.setOnSucceeded(e -> { running=null; root.setDisable(false); success.accept(task.getValue()); });
        task.setOnFailed(e -> { running=null; root.setDisable(false); standard.count(); custom.count(); message(t("error"),task.getException().toString()); });
        Thread.startVirtualThread(task);
    }

    private record Row(Cleaner.Candidate file,BooleanProperty checked) {
        Row(Cleaner.Candidate file) { this(file,new SimpleBooleanProperty(true)); }
    }

    private final class FileCell extends ListCell<Row> {
        final CheckBox check = new CheckBox();
        final Label name = new Label(), path = new Label(), bytes = new Label();
        final VBox detail = new VBox(2,name,path);
        final HBox line = new HBox(12,check,icon("M2 1 H12 L18 7 V23 H2 Z M12 1 V7 H18 M5 12 H14 M5 16 H12"),detail,bytes);
        Row previous;
        FileCell() {
            HBox.setHgrow(detail,Priority.ALWAYS); detail.setMinWidth(0); bytes.setMinWidth(Region.USE_PREF_SIZE);
            name.getStyleClass().add("filename"); path.getStyleClass().add("muted"); line.setAlignment(Pos.CENTER_LEFT);
        }
        @Override protected void updateItem(Row row,boolean empty) {
            super.updateItem(row,empty);
            if (previous!=null) check.selectedProperty().unbindBidirectional(previous.checked());
            previous = empty ? null : row;
            if (previous==null) { setGraphic(null); return; }
            var item = row.file(); check.selectedProperty().bindBidirectional(row.checked());
            name.setText(item.path().getFileName().toString()); path.setText(display(item.path().getParent()));
            check.setAccessibleText(display(item.path())); bytes.setText(size(item.bytes())); setGraphic(line);
        }
    }

    private final class Section {
        final boolean personal;
        final VBox box;
        final Label heading,status = new Label();
        final ListView<Row> list;
        final Button scan,remove,ignore;
        final FlowPane footer;
        final Button details = new Button();
        Cleaner.Scope scope;
        Map<Path,String> skipped = Map.of();
        int marked;
        boolean scanned;

        @SuppressWarnings("unchecked")
        Section(boolean personal) throws IOException {
            this.personal=personal; scope=personal ? Cleaner.Scope.CUSTOM : Cleaner.Scope.STANDARD;
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/ui/section.fxml"));
            box=loader.load(); var ids=loader.getNamespace();
            heading=(Label)ids.get("heading");
            heading.setGraphic(icon(personal ? "M2 5 H9 L12 8 H22 V12 M14 21 H2 V5 M18 14 V22 M14 18 H22"
                : "M2 5 H9 L12 8 H22 V21 H2 Z"));
            list=(ListView<Row>)ids.get("list");
            scan=(Button)ids.get("scan"); remove=(Button)ids.get("remove"); ignore=(Button)ids.get("ignore");
            footer=(FlowPane)ids.get("footer");
            status.getStyleClass().add("muted"); list.setCellFactory(view -> new FileCell());
            scan.setOnAction(e -> analyze()); ignore.setOnAction(e -> exclude()); remove.setOnAction(e -> clean());
            details.setOnAction(e -> showFailures(skipped));
        }

        void labels() {
            heading.setText(t(personal?"custom":"standard")); scan.setText(t("scan"));
            remove.setText(t(scope==Cleaner.Scope.TRASH?"delete":"trash")); ignore.setText(t("ignore"));
            footer.getChildren().clear();
            if (personal) {
                Button add=new Button("+  "+t("add")); add.setOnAction(e -> chooseFolder());
                Button manage=new Button(t("folders")+" ("+settings.folders().size()+")");
                manage.setDisable(settings.folders().isEmpty()); manage.setOnAction(e -> manageFolders());
                footer.getChildren().addAll(add,manage);
            } else {
                var scopes=List.of(Cleaner.Scope.STANDARD,Cleaner.Scope.DOWNLOADS,Cleaner.Scope.TRASH);
                var select=new ChoiceBox<String>(FXCollections.observableArrayList(t("standard"),t("downloads"),t("bin")));
                select.getSelectionModel().select(scopes.indexOf(scope));
                select.setOnAction(e -> { scope=scopes.get(select.getSelectionModel().getSelectedIndex()); reset(); labels(); });
                var days=new Spinner<Integer>(1,3650,settings.days());
                days.setPrefWidth(85); days.setDisable(scope==Cleaner.Scope.TRASH);
                var label=new Label(t("days")); label.setLabelFor(days);
                days.valueProperty().addListener((o,old,value) -> {
                    if(save(new Settings(settings.language(),settings.dark(),value,settings.folders(),settings.ignored()))) {
                        standard.reset(); custom.reset();
                    } else labels();
                });
                footer.getChildren().addAll(select,label,days);
            }
            footer.getChildren().addAll(status,details); list.refresh(); count();
        }

        void reset() {
            list.getItems().clear(); skipped=Map.of(); marked=0; scanned=false; count();
        }
        void count() {
            scan.setDisable(personal && settings.folders().isEmpty());
            ignore.setDisable(marked==0); remove.setDisable(marked==0);
            status.setText(scanned ? t("files")+" "+list.getItems().size()+"  ·  "+t("selected")+" "+marked : "");
            list.setPlaceholder(new Label(t(scanned?"empty":personal && settings.folders().isEmpty()?"add":"scan")));
            details.setText(t("skipped")+" "+skipped.size());
            details.setVisible(!skipped.isEmpty()); details.setManaged(!skipped.isEmpty());
        }
        void analyze() {
            var snapshot=settings; var target=scope;
            status.setText(t("scan")+"…");
            work(() -> cleaner.scan(target,snapshot.folders(),snapshot.ignored(),snapshot.days()), result -> {
                List<Row> rows=result.files().stream().map(Row::new).toList();
                for (Row row: rows) row.checked().addListener((o,b,c) -> { marked+=c?1:-1; count(); });
                marked=rows.size(); list.getItems().setAll(rows); skipped=result.skipped(); scanned=true; count();
            });
        }
        List<Cleaner.Candidate> selected() {
            return list.getItems().stream().filter(r -> r.checked().get()).map(Row::file).toList();
        }
        void exclude() {
            Set<Path> next=new HashSet<>(settings.ignored());
            selected().forEach(f -> next.add(f.path()));
            if(save(new Settings(settings.language(),settings.dark(),settings.days(),settings.folders(),next))) hide(next);
        }
        void clean() {
            var files=selected(); if(files.isEmpty()) return;
            String action=t(scope==Cleaner.Scope.TRASH?"delete":"trash");
            ButtonType confirm=new ButtonType(action,ButtonBar.ButtonData.OK_DONE);
            ButtonType cancel=new ButtonType(t("cancel"),ButtonBar.ButtonData.CANCEL_CLOSE);
            var prompt=new Alert(Alert.AlertType.CONFIRMATION,t("selected")+" "+files.size()+"   ·   "+
                size(files.stream().mapToLong(Cleaner.Candidate::bytes).sum()),cancel,confirm);
            style(prompt,action); prompt.setHeaderText(action+"?");
            if(prompt.showAndWait().orElse(cancel)!=confirm) return;
            var snapshot=settings; var roots=cleaner.roots(scope,snapshot.folders());
            work(() -> cleaner.remove(files,snapshot.ignored(),roots,snapshot.days()),out -> {
                skipped=out.skipped(); hide(out.removed());
                message(action,action+" — "+out.removed().size()+"\n"+t("skipped")+" "+skipped.size());
            });
        }
    }

    private void hide(Set<Path> paths) {
        for (Section s : List.of(standard,custom)) {
            s.list.getItems().removeIf(row -> paths.contains(row.file().path()));
            s.marked=(int)s.list.getItems().stream().filter(row -> row.checked().get()).count(); s.count();
        }
    }

    private void chooseFolder() {
        var chooser=new DirectoryChooser(); chooser.setTitle(t("add"));
        File file=chooser.showDialog(stage); if(file==null) return;
        var folders=new LinkedHashSet<>(settings.folders()); folders.add(file.toPath().toAbsolutePath().normalize());
        if(save(new Settings(settings.language(),settings.dark(),settings.days(),List.copyOf(folders),settings.ignored()))) {
            custom.labels(); custom.analyze();
        }
    }

    private void manageFolders() { pathsWindow(true); }
    private void showIgnored() { pathsWindow(false); }

    private void pathsWindow(boolean folders) {
        var items=FXCollections.observableArrayList(folders?settings.folders():new TreeSet<>(settings.ignored()));
        var list=new ListView<Path>(items); list.setPlaceholder(new Label(t("empty")));
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        if (folders) {
            // Summaries correspond to the current scan, including files in nested selected folders.
            Map<Path,LongSummaryStatistics> summaries = new HashMap<>();
            for (Path folder : settings.folders()) {
                summaries.put(folder,custom.list.getItems().stream().map(Row::file)
                    .filter(f -> f.path().startsWith(folder)).mapToLong(Cleaner.Candidate::bytes).summaryStatistics());
            }
            list.setCellFactory(view -> new ListCell<>() {
                @Override protected void updateItem(Path path,boolean empty) {
                    super.updateItem(path,empty);
                    if (empty || path==null) { setText(null); return; }
                    var stats=summaries.get(path);
                    String summary=custom.scanned ? "   ·   "+t("files")+" "+stats.getCount()+"   ·   "+size(stats.getSum()) : "";
                    setText(display(path)+summary);
                }
            });
        }
        var button=new Button(t(folders?"forget":"restore"));
        button.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        button.setOnAction(e -> {
            var selected=List.copyOf(list.getSelectionModel().getSelectedItems());
            var remaining=new ArrayList<>(items); remaining.removeAll(selected);
            var next=new Settings(settings.language(),settings.dark(),settings.days(),
                folders?remaining:settings.folders(),folders?settings.ignored():Set.copyOf(remaining));
            if(save(next)) {
                items.removeAll(selected);
                if(folders) { custom.reset(); custom.labels(); }
            }
        });
        var panel=new VBox(12,list,button); panel.setPadding(new Insets(16)); VBox.setVgrow(list,Priority.ALWAYS);
        window(t(folders?"folders":"ignored"),panel);
    }

    private void showFailures(Map<Path,String> skipped) {
        var list=new ListView<String>();
        skipped.forEach((p,reason)->list.getItems().add(display(p)+"   ·   "+t(reason)));
        window(t("skipped"),new BorderPane(list));
    }

    private void window(String title,Parent panel) {
        var dialog=new Stage(); dialog.initOwner(stage); dialog.initModality(Modality.WINDOW_MODAL);
        dialog.setTitle(title); dialog.setScene(scene(panel,660,380)); dialog.showAndWait();
    }
}
