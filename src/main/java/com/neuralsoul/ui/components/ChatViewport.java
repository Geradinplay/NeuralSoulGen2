package com.neuralsoul.ui.components;

import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;

/**
 * The chat's vertical viewport. Scroll position and content extent are measured in pixels
 * in the same layout pass. No normalized ScrollPane vvalue/skin feedback is involved.
 * A constant narrow scrollbar gutter also prevents line wrapping when overflow appears.
 */
public final class ChatViewport extends Region {
  private static final double GUTTER = 12;
  private final Region content;
  private final Pane viewport = new Pane();
  private final Rectangle clip = new Rectangle();
  private final ScrollBar bar = new ScrollBar();
  private boolean following = true;
  private boolean updating;
  private boolean layingOut;
  private double offset;
  private double extent;

  public ChatViewport(Region content) {
    this.content = content;
    setMinSize(0, 0);
    setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
    getStyleClass().add("page-scroll");
    viewport.setManaged(false);
    viewport.setClip(clip);
    viewport.setPickOnBounds(true);
    content.setManaged(false);
    viewport.getChildren().add(content);

    bar.setManaged(false);
    bar.setOrientation(Orientation.VERTICAL);
    bar.setMin(0);
    bar.setMax(0);
    bar.setUnitIncrement(34);
    bar.setBlockIncrement(180);
    bar.setVisible(false);
    bar.valueProperty().addListener((o, old, value) -> {
      if (updating) return;
      offset = clamp(value.doubleValue());
      following = extent - offset < 0.5;
      positionContent();
    });
    getChildren().addAll(viewport, bar);
    // Unmanaged content deliberately does not propagate layout requests to its parent.
    // Explicitly invalidate the viewport when a nested card, image, or code block changes size.
    content.needsLayoutProperty().addListener((o, old, dirty) -> {
      if (dirty && !layingOut) requestLayout();
    });

    addEventHandler(ScrollEvent.SCROLL, e -> {
      if (e.isConsumed() || e.isControlDown() || e.getDeltaY() == 0 || !ownsWheel(e.getTarget())) return;
      if (scrollByPixels(-e.getDeltaY() * 1.2)) e.consume();
    });
    addEventHandler(KeyEvent.KEY_PRESSED, e -> {
      if (e.isConsumed() || !ownsWheel(e.getTarget())) return;
      if (e.getCode() == KeyCode.PAGE_UP) { if (scrollByPixels(-viewport.getHeight() * .9)) e.consume(); }
      else if (e.getCode() == KeyCode.PAGE_DOWN) { if (scrollByPixels(viewport.getHeight() * .9)) e.consume(); }
      else if (e.isShortcutDown() && e.getCode() == KeyCode.END) { followBottom(); e.consume(); }
      else if (e.isShortcutDown() && e.getCode() == KeyCode.HOME) { scrollByPixels(-extent); e.consume(); }
    });
  }

  private boolean ownsWheel(Object target) {
    for (Node n = target instanceof Node node ? node : null; n != null && n != this; n = n.getParent()) {
      if (n instanceof TextInputControl || n instanceof ScrollBar) return false;
      if (n instanceof ScrollPane nested && nested.getContent() != null
          && nested.getContent().getLayoutBounds().getHeight() > nested.getViewportBounds().getHeight() + 1)
        return false;
    }
    return true;
  }

  /** Call after the feed's children have been reconciled. */
  public void contentChanged() { requestLayout(); }

  public void followBottom() {
    following = true;
    offset = extent;
    syncValue();
    positionContent();
    requestLayout();
  }

  public boolean scrollByPixels(double delta) {
    if (!Double.isFinite(delta) || delta == 0 || extent <= 0) return false;
    double previous = offset;
    offset = clamp(previous + delta);
    following = delta > 0 && extent - offset < 0.5;
    syncValue();
    positionContent();
    return Math.abs(previous - offset) > 0.001;
  }

  public Bounds visibleBoundsInScene() {
    return viewport.localToScene(viewport.getLayoutBounds());
  }

  public double pixelOffset() { return offset; }
  public double scrollableHeight() { return extent; }
  public boolean isFollowingBottom() { return following; }

  @Override protected void layoutChildren() {
    layingOut = true;
    try {
      double w = Math.max(0, getWidth() - GUTTER);
      double h = Math.max(0, getHeight());
      viewport.resizeRelocate(0, 0, w, h);
      clip.setWidth(w);
      clip.setHeight(h);
      // Region.prefHeight(width) measures the actual wrapped VBox at its final width.
      // Keeping the gutter even for short messages makes this width independent of extent.
      double contentHeight = Math.max(0, Math.ceil(content.prefHeight(w)));
      content.resize(w, contentHeight);
      content.layout();
      extent = Math.max(0, content.getHeight() - h);
      offset = following ? extent : clamp(offset);
      if (extent <= 0) following = true;
      positionContent();

      updating = true;
      try {
        bar.setMax(extent);
        bar.setVisibleAmount(contentHeight <= 0 ? 0 : extent * Math.min(1, h / contentHeight));
        bar.setBlockIncrement(Math.max(34, h * .9));
        bar.setValue(offset);
        bar.setVisible(extent > 0.5);
        bar.resizeRelocate(w, 0, GUTTER, h);
      } finally { updating = false; }
    } finally { layingOut = false; }
  }

  private double clamp(double value) { return Math.max(0, Math.min(extent, value)); }
  private void positionContent() { content.setLayoutY(-offset); }
  private void syncValue() {
    updating = true;
    try { bar.setValue(offset); }
    finally { updating = false; }
  }
}
