package com.neuralsoul.ui.components;

import javafx.beans.property.BooleanProperty;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.*;

public final class Ui {
  private static final double SCROLL_SPEED = 1.2;
  private Ui() {}

  public static Label label(String text, String style) {
    Label l = new Label(text);
    l.getStyleClass().add(style);
    return l;
  }

  public static Region spacer() {
    Region r = new Region();
    HBox.setHgrow(r, Priority.ALWAYS);
    return r;
  }

  public static HBox row(Node... nodes) {
    HBox r = new HBox(10, nodes);
    r.setAlignment(Pos.CENTER_LEFT);
    return r;
  }

  public static VBox card(String title, Node... children) {
    VBox box = new VBox(8);
    box.getStyleClass().add("card");
    if (!title.isEmpty()) box.getChildren().add(label(title, "card-title"));
    box.getChildren().addAll(children);
    return box;
  }

  public static Button button(String text, String icon, Runnable action) {
    Button b = new Button(text, Icons.of(icon));
    b.setOnAction(e -> action.run());
    return b;
  }

  public static Button link(String text, Runnable action) {
    Button b = new Button(text);
    b.getStyleClass().add("link-button");
    b.setOnAction(e -> action.run());
    return b;
  }

  public static ToggleButton toggle(BooleanProperty prop) {
    ToggleButton b = new ToggleButton();
    b.getStyleClass().add("switch");
    Region dot = new Region();
    dot.getStyleClass().add("switch-dot");
    b.setGraphic(dot);
    b.selectedProperty().bindBidirectional(prop);
    b.setAccessibleText("Разрешить использование");
    return b;
  }

  public static CheckBox check(String text, BooleanProperty prop) {
    CheckBox c = new CheckBox(text);
    c.setWrapText(true);
    c.selectedProperty().bindBidirectional(prop);
    return c;
  }

  public static ScrollPane scroll(Node content) {
    ScrollPane s = new ScrollPane(content);
    s.setFitToWidth(true);
    s.setMinSize(0, 0);
    s.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
    s.getStyleClass().add("page-scroll");
    accelerateScroll(s);
    return s;
  }

  /** Makes wheel/touchpad scrolling 20% faster than the JavaFX default. */
  public static void accelerateScroll(ScrollPane scroll) {
    scroll.addEventFilter(ScrollEvent.SCROLL, event -> {
      if (event.isControlDown() || event.getDeltaY() == 0 || scroll.getContent() == null) return;
      double overflow = scroll.getContent().getBoundsInLocal().getHeight()
          - scroll.getViewportBounds().getHeight();
      if (overflow <= 0) return;
      double range = scroll.getVmax() - scroll.getVmin();
      double next = scroll.getVvalue() - event.getDeltaY() * SCROLL_SPEED * range / overflow;
      scroll.setVvalue(Math.max(scroll.getVmin(), Math.min(scroll.getVmax(), next)));
      event.consume();
    });
  }

  public static VBox page(String title, String subtitle, Node... nodes) {
    VBox p = new VBox(18);
    p.setPadding(new Insets(22));
    p.getChildren().addAll(label(title, "page-title"), label(subtitle, "muted"));
    p.getChildren().addAll(nodes);
    return p;
  }

  public static ProgressBar progress(double value, String style) {
    ProgressBar p = new ProgressBar(value);
    p.setMaxWidth(Double.MAX_VALUE);
    p.getStyleClass().add(style);
    return p;
  }
}
