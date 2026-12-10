package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import com.neuralsoul.model.ChatAttachments;
import javafx.animation.FadeTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Full-chat drop target. Unmanaged and mouse transparent: never changes chat layout. */
public final class ChatDropOverlay extends StackPane {
  private FadeTransition fade;
  public ChatDropOverlay(AppState state, Node target) {
    setManaged(false); setMouseTransparent(true); setVisible(false); setOpacity(0);
    setPadding(new Insets(12));
    StackPane frame = new StackPane();
    frame.setStyle("-fx-background-color:rgba(110,85,220,0.06);-fx-background-radius:14;"
        + "-fx-border-color:-ns-tab-border-active;-fx-border-width:2;-fx-border-style:segments(12,8);-fx-border-radius:14;");
    StackPane icon = Icons.of("file");
    StackPane iconSpace = new StackPane(icon);
    iconSpace.setPrefSize(84,84);
    icon.setScaleX(3.0); icon.setScaleY(3.0);
    VBox hint = new VBox(9, iconSpace, Ui.label("Перетащите файлы сюда", "page-title"),
        Ui.label("Прикрепить к следующему сообщению", "muted"));
    hint.setAlignment(Pos.CENTER); hint.setPadding(new Insets(20));
    hint.setMaxSize(USE_PREF_SIZE, USE_PREF_SIZE);
    hint.setStyle("-fx-background-color:rgba(27,24,44,0.55);-fx-background-radius:14;");
    frame.getChildren().add(hint); getChildren().add(frame);
    target.addEventFilter(DragEvent.DRAG_OVER, e -> {
      if (e.getDragboard().hasFiles() && !state.busy.get() && !state.recording.get()) {
        e.acceptTransferModes(TransferMode.COPY); show(true); e.consume();
      }
    });
    target.addEventHandler(DragEvent.DRAG_EXITED, e -> { if (e.getTarget() == target) show(false); });
    target.addEventFilter(DragEvent.DRAG_DROPPED, e -> {
      boolean accept = e.getDragboard().hasFiles() && !state.busy.get() && !state.recording.get();
      if (accept) ChatAttachments.add(state.chatAttachments, e.getDragboard().getFiles());
      show(false);
      if (e.getDragboard().hasFiles()) { e.setDropCompleted(accept); e.consume(); }
    });
    state.busy.addListener((o,a,b)-> { if (b) show(false); });
    state.recording.addListener((o,a,b)-> { if (b) show(false); });
    target.sceneProperty().addListener((o,a,b)-> { if (b == null) show(false); });
  }
  private boolean shown;
  private void show(boolean value) {
    if (shown == value) return;
    shown = value;
    if (fade != null) fade.stop();
    if (value) { setVisible(true); toFront(); }
    fade = new FadeTransition(Duration.millis(150), this);
    fade.setToValue(value ? 1 : 0);
    fade.setOnFinished(e -> { if (!shown) setVisible(false); });
    fade.play();
  }
}
