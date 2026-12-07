package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.styles.Appearance;
import javafx.animation.PauseTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.transform.Transform;
import javafx.stage.StageStyle;
import javafx.util.Duration;

/** A transactional, live preview of the actual application root, not a mockup. */
public final class WallpaperEditor {
  private WallpaperEditor() {}

  public static boolean show(Scene owner, AppState state, String file, boolean existing) {
    if (owner == null || !(owner.getRoot() instanceof Region root)) return false;
    Image image = Appearance.loadWallpaper(file);
    if (image == null || root.getWidth() <= 0 || root.getHeight() <= 0) return false;
    double[] position = {existing ? Appearance.bound(state.backgroundX.get(),0,1,.5) : .5,
                         existing ? Appearance.bound(state.backgroundY.get(),0,1,.5) : .5};
    Slider zoom = new Slider(1, 4, existing ? Appearance.bound(state.backgroundZoom.get(),1,4,1) : 1);
    Label percent = new Label();
    Label title = Ui.label("Настройка фонового изображения", "card-title");
    Dialog<ButtonType> dialog = new Dialog<>();
    dialog.initOwner(owner.getWindow());
    dialog.initStyle(StageStyle.UNDECORATED);
    DialogPane pane = dialog.getDialogPane();
    pane.getStylesheets().addAll(owner.getStylesheets());
    pane.getStyleClass().add("root");
    if (state.lightTheme.get()) pane.getStyleClass().add("ns-light");
    pane.setStyle(state.lightTheme.get() ? "-fx-background-color:#f5f6fa;-fx-border-color:#bac3d0;" : "-fx-background-color:#151d29;-fx-border-color:#344158;");
    ButtonType apply = new ButtonType("Применить", ButtonBar.ButtonData.OK_DONE);
    ButtonType cancel = new ButtonType("Отмена", ButtonBar.ButtonData.CANCEL_CLOSE);
    pane.getButtonTypes().setAll(apply, cancel);
    ImageView preview = new ImageView();
    preview.setPreserveRatio(true);
    preview.setSmooth(true);
    double maxWidth = Math.min(800, Math.max(260, root.getWidth() - 80));
    double maxHeight = Math.min(510, Math.max(180, root.getHeight() - 220));
    preview.setFitWidth(maxWidth);
    preview.setFitHeight(maxHeight);
    preview.setCursor(Cursor.OPEN_HAND);
    StackPane frame = new StackPane(preview);
    frame.setAlignment(Pos.CENTER);
    frame.setStyle("-fx-border-color:#8290a4;-fx-border-width:1;");
    Label help = Ui.label("Перетащите изображение мышью. Колесико или ползунок — масштаб.", "muted");
    help.setWrapText(true);
    HBox controls = new HBox(10, new Label("Масштаб"), zoom, percent);
    controls.setAlignment(Pos.CENTER_LEFT); HBox.setHgrow(zoom, Priority.ALWAYS);
    Button reset = new Button("По центру / 100%");
    VBox content = new VBox(10, title, help, frame, controls, reset);
    content.setPadding(new Insets(12));
    pane.setContent(content);

    String oldStyle = root.getStyle();
    boolean oldWallpaper = root.getStyleClass().contains("ns-wallpaper");
    Runnable render = () -> {
      percent.setText(Math.round(zoom.getValue() * 100) + "%");
      // Use exactly the same CSS and dimensions as the real wallpaper.
      Appearance.applyWallpaper(root, file, image, zoom.getValue(), position[0], position[1]);
      try {
        root.applyCss(); root.layout();
        double scale = Math.min(maxWidth / root.getWidth(), maxHeight / root.getHeight());
        SnapshotParameters params = new SnapshotParameters();
        params.setTransform(Transform.scale(scale, scale));
        preview.setImage(root.snapshot(params, null));
      } finally {
        root.setStyle(oldStyle);
        root.getStyleClass().removeAll("ns-wallpaper");
        if (oldWallpaper) root.getStyleClass().add("ns-wallpaper");
        root.applyCss();
      }
    };
    PauseTransition redraw = new PauseTransition(Duration.millis(35));
    redraw.setOnFinished(e -> render.run());
    Runnable schedule = () -> { if (redraw.getStatus() != javafx.animation.Animation.Status.RUNNING) redraw.playFromStart(); };
    zoom.valueProperty().addListener((o,a,b) -> schedule.run());
    reset.setOnAction(e -> { position[0] = .5; position[1] = .5; zoom.setValue(1); schedule.run(); });
    preview.setOnScroll(e -> {
      zoom.setValue(Appearance.bound(zoom.getValue() * Math.pow(1.12, e.getDeltaY()/40),1,4,1));
      e.consume();
    });
    double[] last = new double[2];
    preview.setOnMousePressed(e -> { last[0]=e.getSceneX(); last[1]=e.getSceneY(); preview.setCursor(Cursor.CLOSED_HAND); });
    preview.setOnMouseReleased(e -> preview.setCursor(Cursor.OPEN_HAND));
    preview.setOnMouseDragged(e -> {
      double scale = Math.min(maxWidth/root.getWidth(), maxHeight/root.getHeight());
      double cover = Appearance.coverScale(root,image,zoom.getValue());
      double overflowX = (image.getWidth()*cover-root.getWidth())*scale;
      double overflowY = (image.getHeight()*cover-root.getHeight())*scale;
      if (overflowX > .01) position[0] = Appearance.bound(position[0]-(e.getSceneX()-last[0])/overflowX,0,1,.5);
      if (overflowY > .01) position[1] = Appearance.bound(position[1]-(e.getSceneY()-last[1])/overflowY,0,1,.5);
      last[0]=e.getSceneX(); last[1]=e.getSceneY(); schedule.run(); e.consume();
    });
    dialog.setOnHidden(e -> redraw.stop());
    render.run();
    if (dialog.showAndWait().orElse(cancel) != apply) return false;
    state.backgroundZoom.set(zoom.getValue());
    state.backgroundX.set(position[0]); state.backgroundY.set(position[1]);
    state.backgroundImage.set(file);
    return true;
  }
}
