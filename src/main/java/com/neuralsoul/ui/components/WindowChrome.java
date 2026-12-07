package com.neuralsoul.ui.components;

import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Control;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.Stage;

/** Native-title-bar replacement so the complete window is one capturable client surface. */
public final class WindowChrome {
  private static final double RESIZE_BORDER = 6;

  private WindowChrome() {}

  /** Turns the existing application header into the draggable title bar. */
  public static void installTitleBar(Stage stage, HBox bar) {
    Button minimize = windowButton("—", "window-minimize", () -> stage.setIconified(true));
    Button maximize = windowButton("□", "window-maximize", () -> stage.setMaximized(!stage.isMaximized()));
    Button close = windowButton("×", "window-close", stage::close);
    HBox controls = new HBox(minimize, maximize, close);
    controls.setAlignment(Pos.CENTER_RIGHT);
    controls.getStyleClass().add("window-controls");
    bar.getChildren().add(controls);

    final double[] press = new double[4];
    bar.setOnMousePressed(event -> {
      if (event.getButton() != MouseButton.PRIMARY || isControl(event.getTarget())) return;
      press[0] = event.getScreenX();
      press[1] = event.getScreenY();
      press[2] = stage.getX();
      press[3] = stage.getY();
    });
    bar.setOnMouseDragged(event -> {
      if (!event.isPrimaryButtonDown() || isControl(event.getTarget())) return;
      if (stage.isMaximized()) {
        double ratio = event.getSceneX() / Math.max(1, stage.getScene().getWidth());
        stage.setMaximized(false);
        stage.setX(event.getScreenX() - stage.getWidth() * ratio);
        stage.setY(event.getScreenY() - event.getY());
        press[0] = event.getScreenX();
        press[1] = event.getScreenY();
        press[2] = stage.getX();
        press[3] = stage.getY();
      } else {
        stage.setX(press[2] + event.getScreenX() - press[0]);
        stage.setY(press[3] + event.getScreenY() - press[1]);
      }
    });
    bar.setOnMouseClicked(event -> {
      if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2
          && !isControl(event.getTarget())) stage.setMaximized(!stage.isMaximized());
    });
  }

  private static Button windowButton(String text, String styleClass, Runnable action) {
    Button button = new Button(text);
    button.getStyleClass().addAll("window-control", styleClass);
    button.setId(styleClass);
    button.setFocusTraversable(false);
    button.setOnAction(event -> action.run());
    return button;
  }

  private static boolean isControl(Object target) {
    Node node = target instanceof Node n ? n : null;
    while (node != null) {
      if (node instanceof Control) return true;
      node = node.getParent();
    }
    return false;
  }

  /** Adds normal edge/corner resizing to an undecorated stage without imposing size limits. */
  public static void installResize(Stage stage, Scene scene, Pane surface) {
    ResizeState state = new ResizeState();
    surface.addEventFilter(MouseEvent.MOUSE_MOVED, event -> {
      if (!stage.isMaximized() && !state.resizing) scene.setCursor(cursorAt(scene, event));
    });
    surface.addEventFilter(MouseEvent.MOUSE_EXITED, event -> {
      if (!state.resizing) scene.setCursor(Cursor.DEFAULT);
    });
    surface.addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
      if (event.getButton() != MouseButton.PRIMARY || stage.isMaximized()) return;
      Cursor cursor = cursorAt(scene, event);
      if (cursor == Cursor.DEFAULT) return;
      state.resizing = true;
      state.cursor = cursor;
      state.screenX = event.getScreenX();
      state.screenY = event.getScreenY();
      state.x = stage.getX();
      state.y = stage.getY();
      state.width = stage.getWidth();
      state.height = stage.getHeight();
      event.consume();
    });
    surface.addEventFilter(MouseEvent.MOUSE_DRAGGED, event -> {
      if (!state.resizing) return;
      resize(stage, state, event.getScreenX() - state.screenX, event.getScreenY() - state.screenY);
      event.consume();
    });
    surface.addEventFilter(MouseEvent.MOUSE_RELEASED, event -> {
      if (!state.resizing) return;
      state.resizing = false;
      scene.setCursor(cursorAt(scene, event));
      event.consume();
    });
  }

  private static Cursor cursorAt(Scene scene, MouseEvent event) {
    boolean left = event.getSceneX() <= RESIZE_BORDER;
    boolean right = event.getSceneX() >= scene.getWidth() - RESIZE_BORDER;
    boolean top = event.getSceneY() <= RESIZE_BORDER;
    boolean bottom = event.getSceneY() >= scene.getHeight() - RESIZE_BORDER;
    if (left && top) return Cursor.NW_RESIZE;
    if (right && top) return Cursor.NE_RESIZE;
    if (left && bottom) return Cursor.SW_RESIZE;
    if (right && bottom) return Cursor.SE_RESIZE;
    if (left) return Cursor.W_RESIZE;
    if (right) return Cursor.E_RESIZE;
    if (top) return Cursor.N_RESIZE;
    if (bottom) return Cursor.S_RESIZE;
    return Cursor.DEFAULT;
  }

  private static void resize(Stage stage, ResizeState s, double dx, double dy) {
    double min = 1;
    if (s.cursor == Cursor.E_RESIZE || s.cursor == Cursor.NE_RESIZE || s.cursor == Cursor.SE_RESIZE)
      stage.setWidth(Math.max(min, s.width + dx));
    if (s.cursor == Cursor.S_RESIZE || s.cursor == Cursor.SE_RESIZE || s.cursor == Cursor.SW_RESIZE)
      stage.setHeight(Math.max(min, s.height + dy));
    if (s.cursor == Cursor.W_RESIZE || s.cursor == Cursor.NW_RESIZE || s.cursor == Cursor.SW_RESIZE) {
      double width = Math.max(min, s.width - dx);
      stage.setX(s.x + s.width - width);
      stage.setWidth(width);
    }
    if (s.cursor == Cursor.N_RESIZE || s.cursor == Cursor.NE_RESIZE || s.cursor == Cursor.NW_RESIZE) {
      double height = Math.max(min, s.height - dy);
      stage.setY(s.y + s.height - height);
      stage.setHeight(height);
    }
  }

  private static final class ResizeState {
    boolean resizing;
    Cursor cursor = Cursor.DEFAULT;
    double screenX, screenY, x, y, width, height;
  }
}
