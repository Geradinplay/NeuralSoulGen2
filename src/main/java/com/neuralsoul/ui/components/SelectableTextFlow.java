package com.neuralsoul.ui.components;

import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/** Native selection for formatted JavaFX text, without flattening its styling. */
public final class SelectableTextFlow {
  private SelectableTextFlow() {}
  public static void install(TextFlow flow) { new Selection(flow); }
  public static void copy(String text) {
    ClipboardContent data = new ClipboardContent();
    data.putString(text == null ? "" : text);
    Clipboard.getSystemClipboard().setContent(data);
  }
  private static final class Selection {
    private final TextFlow flow;
    private final Path highlight = new Path();
    private int anchor, end;
    private boolean dragging, dragged;
    Selection(TextFlow flow) {
      this.flow = flow;
      highlight.setManaged(false);
      highlight.setMouseTransparent(true);
      highlight.setFill(Color.web("#9174ec", .40));
      highlight.setStroke(null);
      flow.getChildren().add(highlight);
      flow.setFocusTraversable(true);
      flow.setCursor(Cursor.TEXT);
      flow.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
        if (e.getButton() != MouseButton.PRIMARY || interactive(e.getTarget())) return;
        flow.requestFocus();
        anchor = e.isShiftDown() ? anchor : index(e);
        end = index(e); dragging = true; dragged = false; redraw();
      });
      flow.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
        if (!dragging || !e.isPrimaryButtonDown()) return;
        end = index(e); dragged = true; redraw(); e.consume();
      });
      flow.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
        if (dragging && e.getButton() == MouseButton.PRIMARY) {
          if (dragged) { end = index(e); redraw(); e.consume(); }
          dragging = false;
        }
      });
      flow.addEventFilter(MouseEvent.MOUSE_CLICKED, e -> {
        if (dragged && e.getButton() == MouseButton.PRIMARY) { dragged = false; e.consume(); }
      });
      flow.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
        if (!flow.isFocused() || !e.isShortcutDown()) return;
        if (e.getCode() == KeyCode.A) { anchor = 0; end = length(); redraw(); e.consume(); }
        if (e.getCode() == KeyCode.C && anchor != end) { copy(selected()); e.consume(); }
      });
      flow.layoutBoundsProperty().addListener((o,a,b) -> redraw());
      MenuItem selection = new MenuItem("Копировать выделенное");
      selection.setOnAction(e -> copy(selected()));
      MenuItem all = new MenuItem("Копировать текст блока");
      all.setOnAction(e -> copy(slice(0,length())));
      NeuralContextMenu menu = new NeuralContextMenu(selection,all);
      flow.setOnContextMenuRequested(e -> {
        selection.setDisable(anchor == end);
        menu.show(flow,e.getScreenX(),e.getScreenY()); e.consume();
      });
    }
    private boolean interactive(Object target) {
      for (Node n = target instanceof Node node ? node : null; n != null && n != flow; n = n.getParent())
        if (n instanceof javafx.scene.control.ButtonBase || n instanceof javafx.scene.control.TextInputControl) return true;
      return false;
    }
    private int index(MouseEvent event) {
      Point2D p = flow.sceneToLocal(event.getSceneX(), event.getSceneY());
      return Math.max(0, Math.min(length(), flow.hitTest(p).getInsertionIndex()));
    }
    // TextFlow represents every managed embedded node as one object-replacement character.
    // Expand inline code labels back into their literal text when copying.
    private int length() {
      int len=0;
      for (Node n:flow.getChildren()) if(n.isManaged()) len+=n instanceof Text t?t.getText().length():1;
      return len;
    }
    private String selected() { return slice(Math.min(anchor,end),Math.max(anchor,end)); }
    private String slice(int from,int to) {
      StringBuilder out=new StringBuilder(); int offset=0;
      for(Node n:flow.getChildren()) {
        if(!n.isManaged()) continue;
        if(n instanceof Text t) {
          String s=t.getText(); int a=Math.max(0,from-offset), b=Math.min(s.length(),to-offset);
          if(a<b) out.append(s,a,b); offset+=s.length();
        } else {
          if(from<=offset&&offset<to && n instanceof Label l) out.append(l.getText());
          offset++;
        }
      }
      return out.toString();
    }
    private void redraw() {
      if(anchor==end) { highlight.getElements().clear(); return; }
      highlight.getElements().setAll(flow.rangeShape(Math.min(anchor,end),Math.max(anchor,end)));
    }
  }
}
