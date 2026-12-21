package com.neuralsoul.ui.pages;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;

/** Preserve a pixel offset when browsing history; follow the bottom only while the user is there. */
final class ChatScrollAnchor {
  private static final double BOTTOM_TOLERANCE = 24;
  private final ScrollPane scroll;
  private final Node content;
  private final Runnable afterLayout = this::restore;
  private boolean pending;
  private boolean adjusting;
  private boolean following = true;
  private double top;

  ChatScrollAnchor(ScrollPane scroll, Node content) {
    this.scroll=scroll;
    this.content=content;
    scroll.vvalueProperty().addListener((o,a,b)->{
      if(!adjusting && !pending) capture();
    });
    // Both width changes (line wrapping) and height changes can alter the scroll range.
    content.layoutBoundsProperty().addListener((o,a,b)->geometryChanged());
    scroll.viewportBoundsProperty().addListener((o,a,b)->geometryChanged());
    scroll.sceneProperty().addListener((o,a,b)->attach(a,b));
    attach(null,scroll.getScene());
    capture();
  }

  /** Call on an ancestor of the ScrollPane, before its wheel acceleration filter consumes input. */
  void observeInput(Node ancestor) {
    ancestor.addEventFilter(ScrollEvent.SCROLL,e->{
      if(e.getDeltaY()!=0 && ownsWheel(e.getTarget())) userInput();
    });
    ancestor.addEventFilter(MouseEvent.MOUSE_PRESSED,e->{
      if(outerScrollbar(e.getTarget())) userInput();
    });
    ancestor.addEventFilter(MouseEvent.MOUSE_DRAGGED,e->{
      if(outerScrollbar(e.getTarget())) userInput();
    });
  }

  private boolean ownsWheel(Object target) {
    for(Node n=target instanceof Node node?node:null;n!=null;n=n.getParent()) {
      if(n==scroll) return true;
      if(n instanceof ScrollPane || n instanceof javafx.scene.control.TextInputControl) return false;
    }
    return false;
  }

  private boolean outerScrollbar(Object target) {
    boolean bar=false;
    for(Node n=target instanceof Node node?node:null;n!=null;n=n.getParent()) {
      if(n==scroll) return bar;
      if(n instanceof ScrollPane) return false;
      if(n instanceof ScrollBar sb) bar=sb.getOrientation()==javafx.geometry.Orientation.VERTICAL;
    }
    return false;
  }

  private void userInput() {
    // Do not allow an already scheduled pin-to-bottom to override a wheel/drag gesture.
    pending=false;
    capture();
  }

  void beforeChange() {
    if(!pending) capture();
    geometryChanged();
  }

  void followBottom() {
    following=true;
    pending=true;
    setValue(scroll.getVmax());
    Platform.requestNextPulse();
  }

  private void attach(Scene old,Scene next) {
    if(old!=null) old.removePostLayoutPulseListener(afterLayout);
    if(next!=null) {
      next.addPostLayoutPulseListener(afterLayout);
      geometryChanged();
    }
  }

  private void geometryChanged() {
    if(adjusting) return;
    pending=true;
    if(scroll.getScene()!=null) Platform.requestNextPulse();
  }

  private double overflow() {
    return Math.max(0,content.getLayoutBounds().getHeight()-scroll.getViewportBounds().getHeight());
  }

  private double range() { return scroll.getVmax()-scroll.getVmin(); }

  private void capture() {
    double height=overflow();
    top=range()<=0?0:height*(scroll.getVvalue()-scroll.getVmin())/range();
    top=Math.max(0,Math.min(height,top));
    following=height-top<=BOTTOM_TOLERANCE;
  }

  private void restore() {
    if(!pending || scroll.getScene()==null) return;
    double height=overflow();
    double target=following?scroll.getVmax():scroll.getVmin()
        +(height<=0?0:Math.min(1,Math.max(0,top/height)))*range();
    setValue(target);
    pending=false;
    // Keep the chosen pixel position for any subsequent layout-only changes.
    if(following) top=height;
    else top=Math.min(top,height);
  }

  private void setValue(double value) {
    adjusting=true;
    try {
      if(Math.abs(scroll.getVvalue()-value)>0.000001) scroll.setVvalue(value);
    } finally { adjusting=false; }
  }
}
