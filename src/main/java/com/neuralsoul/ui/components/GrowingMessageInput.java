package com.neuralsoul.ui.components;

import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;

/**
 * Multiline chat draft. Its height follows the actual wrapped text (including
 * empty lines) until the adaptive limit, then TextArea handles scrolling.
 */
public final class GrowingMessageInput extends TextArea {
  private static final double MIN_HEIGHT = 40;
  private static final double MAX_HEIGHT = 260;
  private static final double MAX_SCENE_FRACTION = 0.32;
  private final Text measure = new Text();
  private boolean resizeQueued;
  private java.util.function.BooleanSupplier attachmentPaste = () -> false;
  private final ChangeListener<Number> sceneSize = (o, a, b) -> scheduleResize();

  public GrowingMessageInput() {
    setWrapText(true);
    setPrefRowCount(1);
    setMinWidth(0);
    setMaxWidth(Double.MAX_VALUE);
    applyDraftHeight(MIN_HEIGHT);

    textProperty().addListener((o, a, b) -> scheduleResize());
    widthProperty().addListener((o, a, b) -> scheduleResize());
    fontProperty().addListener((o, a, b) -> scheduleResize());
    insetsProperty().addListener((o, a, b) -> scheduleResize());
    skinProperty().addListener((o, a, b) -> scheduleResize());
    sceneProperty().addListener((o, oldScene, newScene) -> {
      if (oldScene != null) oldScene.heightProperty().removeListener(sceneSize);
      if (newScene != null) newScene.heightProperty().addListener(sceneSize);
      scheduleResize();
    });
  }

  /** Native paste is left intact for text; clipboard attachments use the chat draft. */
  public void setAttachmentPaste(java.util.function.BooleanSupplier handler) {
    attachmentPaste = java.util.Objects.requireNonNull(handler);
  }

  @Override public void paste() {
    if (isDisabled() || !isEditable()) return;
    if (!attachmentPaste.getAsBoolean()) super.paste();
  }

  private void scheduleResize() {
    if (resizeQueued || getScene() == null) return;
    resizeQueued = true;
    Platform.runLater(() -> {
      resizeQueued = false;
      if (getScene() != null) resizeToDraft();
    });
  }

  private void resizeToDraft() {
    applyCss();
    if (getWidth() < 1) return;

    // Measure the area without the vertical scrollbar, as it should be absent
    // below the cap. This avoids a scrollbar causing a width/height feedback loop.
    Insets outer = getInsets();
    Node scroll = lookup(".scroll-pane");
    Node content = lookup(".content");
    Insets scrollInsets = scroll instanceof Region region ? region.getInsets() : Insets.EMPTY;
    Insets contentInsets = content instanceof Region region ? region.getInsets() : new Insets(5, 8, 5, 8);
    double horizontal = outer.getLeft() + outer.getRight()
        + scrollInsets.getLeft() + scrollInsets.getRight()
        + contentInsets.getLeft() + contentInsets.getRight();
    double vertical = outer.getTop() + outer.getBottom()
        + scrollInsets.getTop() + scrollInsets.getBottom()
        + contentInsets.getTop() + contentInsets.getBottom();

    measure.setFont(getFont());
    measure.setWrappingWidth(Math.max(1, getWidth() - horizontal - 2));
    // Zero-width marker makes the final empty paragraph measurable without
    // changing the user's draft, cursor position, selection or clipboard.
    measure.setText(getText() + "\u200B");
    double desired = Math.ceil(measure.getLayoutBounds().getHeight() + vertical + 3);
    Scene scene = getScene();
    double cap = scene != null && scene.getHeight() > 0
        ? Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, Math.floor(scene.getHeight() * MAX_SCENE_FRACTION)))
        : MAX_HEIGHT;
    applyDraftHeight(Math.max(MIN_HEIGHT, Math.min(cap, desired)));

  }

  private void applyDraftHeight(double height) {
    if (Math.abs(getPrefHeight() - height) < 0.5) return;
    setMinHeight(height);
    setPrefHeight(height);
    setMaxHeight(height);
  }
}
