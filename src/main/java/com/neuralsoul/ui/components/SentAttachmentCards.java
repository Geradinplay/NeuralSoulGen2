package com.neuralsoul.ui.components;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.stage.StageStyle;

/** Read-only attachments of a sent message, independent of the composer draft. */
public final class SentAttachmentCards {
  private SentAttachmentCards() {}
  private static final double SIZE = 64;
  // Small, bounded thumbnail cache: streaming chat updates recreate the visual nodes.
  private static final java.util.Map<Path, Image> THUMBNAILS = new java.util.LinkedHashMap<>(32, .75f, true) {
    @Override protected boolean removeEldestEntry(java.util.Map.Entry<Path, Image> e) { return size() > 96; }
  };
  public static FlowPane create(List<Path> paths, boolean light) {
    FlowPane pane = new FlowPane(8, 8);
    pane.setAlignment(Pos.TOP_LEFT);
    pane.setMinWidth(0);
    for (Path path : paths) pane.getChildren().add(tile(path, light));
    return pane;
  }
  private static String name(Path p) { return p.getFileName() == null ? p.toString() : p.getFileName().toString(); }
  private static Node artwork(Path path, String ext, boolean light, double size) {
    var type = ChatAttachmentRail.iconFor(ext);
    StackPane fallback = ChatAttachmentRail.symbol(type.path(), light ? type.light() : type.dark(), size);
    if (!Set.of("PNG","JPG","JPEG","GIF","BMP").contains(ext) || !Files.isRegularFile(path)) return fallback;
    try {
      Image image = THUMBNAILS.computeIfAbsent(path, p -> new Image(p.toUri().toString(), 128, 128, true, true, true));
      if (image.isError()) return fallback;
      ImageView view = new ImageView(image);
      view.setFitWidth(size); view.setFitHeight(size); view.setPreserveRatio(true); view.setSmooth(true);
      StackPane stack = new StackPane(fallback, view);
      view.visibleProperty().bind(image.progressProperty().greaterThanOrEqualTo(1).and(image.errorProperty().not()));
      fallback.visibleProperty().bind(view.visibleProperty().not());
      return stack;
    } catch (RuntimeException ex) { return fallback; }
  }
  private static Region tile(Path path, boolean light) {
    String ext = ChatAttachmentRail.fileType(name(path));
    Label label = new Label(ext);
    label.setMaxWidth(SIZE-8); label.setTextOverrun(OverrunStyle.ELLIPSIS);
    label.setStyle("-fx-font-size:10px;-fx-text-fill:"+(light?"#392b60":"#eee8ff")+";");
    VBox tile = new VBox(3, artwork(path, ext, light, 32), label);
    tile.setAlignment(Pos.CENTER); tile.setPadding(new Insets(4));
    tile.setMinSize(SIZE,SIZE); tile.setPrefSize(SIZE,SIZE); tile.setMaxSize(SIZE,SIZE);
    String base = "-fx-background-radius:8;-fx-border-radius:8;-fx-border-width:1;-fx-background-color:"+(light?"rgba(255,255,255,.35)":"rgba(27,23,56,.36)")+";";
    String normal = base+"-fx-border-color:rgba(255,255,255,.20);";
    tile.setStyle(normal);
    tile.setOnMouseEntered(e -> tile.setStyle(base+"-fx-border-color:#b3a1ff;"));
    tile.setOnMouseExited(e -> tile.setStyle(normal));
    Tooltip.install(tile, new Tooltip(name(path)));
    MenuItem open = new MenuItem("Открыть файл"); open.setOnAction(e -> open(path, tile));
    MenuItem folder = new MenuItem("Открыть расположение"); folder.setOnAction(e -> open(path.getParent(), tile));
    MenuItem copy = new MenuItem("Копировать путь"); copy.setOnAction(e -> SelectableTextFlow.copy(path.toString()));
    MenuItem props = new MenuItem("Свойства"); props.setOnAction(e -> properties(path, tile, light));
    NeuralContextMenu menu = new NeuralContextMenu(open, folder, copy, new SeparatorMenuItem(), props);
    tile.setOnContextMenuRequested(e -> { menu.show(tile,e.getScreenX(),e.getScreenY()); e.consume(); });
    tile.setOnMouseClicked(e -> { if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) { open(path,tile); e.consume(); } });
    return tile;
  }
  private static void open(Path path, Node owner) {
    try {
      if (path == null || !Files.exists(path)) throw new java.io.IOException("Файл или папка недоступны");
      if (!java.awt.Desktop.isDesktopSupported()) throw new java.io.IOException("Открытие файлов не поддерживается");
      java.awt.Desktop.getDesktop().open(path.toFile());
    } catch (Exception e) {
      Alert alert = new Alert(Alert.AlertType.ERROR, "Не удалось открыть: " + e.getMessage(), ButtonType.OK);
      if (owner.getScene()!=null) alert.initOwner(owner.getScene().getWindow());
      alert.showAndWait();
    }
  }
  private static void properties(Path path, Node owner, boolean light) {
    Dialog<ButtonType> dialog = new Dialog<>();
    dialog.initOwner(owner.getScene().getWindow()); dialog.initStyle(StageStyle.UNDECORATED);
    dialog.setTitle("Свойства файла");
    DialogPane pane = dialog.getDialogPane();
    pane.getStylesheets().setAll(owner.getScene().getStylesheets());
    for(String css:owner.getScene().getRoot().getStylesheets()) if(!pane.getStylesheets().contains(css)) pane.getStylesheets().add(css);
    pane.getStyleClass().add("root"); if(light) pane.getStyleClass().add("ns-light");
    pane.setStyle(light?"-fx-background-color:#f5f6fa;-fx-border-color:#bac3d0;":"-fx-background-color:#222837;-fx-border-color:#48516a;");
    pane.getButtonTypes().add(new ButtonType("Закрыть",ButtonBar.ButtonData.CANCEL_CLOSE));
    String ext = ChatAttachmentRail.fileType(name(path));
    Label title = Ui.label("Свойства файла", "card-title");
    Label filename = Ui.label(name(path),"body"); filename.setWrapText(true);
    HBox head = new HBox(12,artwork(path,ext,light,42),new VBox(4,filename,Ui.label(ext,"muted"))); head.setAlignment(Pos.CENTER_LEFT);
    TextField location = new TextField(path.toString()); location.setEditable(false); location.setMaxWidth(Double.MAX_VALUE);
    String modified = "—";
    try { modified = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").format(Files.getLastModifiedTime(path).toInstant().atZone(ZoneId.systemDefault())); } catch(Exception ignored) {}
    Button copy = new Button("Копировать путь"); copy.setMaxWidth(Double.MAX_VALUE); copy.setOnAction(e -> SelectableTextFlow.copy(path.toString()));
    VBox content = new VBox(10,title,head,new Separator(),Ui.label("Расположение","muted"),location,
        Ui.label("Размер: "+ChatAttachmentRail.sizeLabel(path),"body"),Ui.label("Тип файла: "+ext,"body"),
        Ui.label("Изменён: "+modified,"body"),Ui.label(Files.exists(path)?"Файл доступен":"Файл больше недоступен","muted"),copy);
    content.setPadding(new Insets(14)); content.setPrefWidth(440); pane.setContent(content);
    dialog.showAndWait();
  }
}
