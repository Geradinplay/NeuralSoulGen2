package com.neuralsoul.ui.components;

import javafx.animation.AnimationTimer;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Parent;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.ContextMenuEvent;
import java.util.ArrayList;
import java.util.List;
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
  private static final Object SELECTION_KEY = new Object();
  public static void install(TextFlow flow) {
    if (!flow.getProperties().containsKey(SELECTION_KEY))
      flow.getProperties().put(SELECTION_KEY, new Selection(flow));
  }

  /** One selection across all formatted fragments of a single chat message. */
  public static void installMessage(Parent root, String markdown) {
    List<Selection> parts = new ArrayList<>();
    collect(root, parts);
    if (!parts.isEmpty()) new MessageSelection(root, parts, markdown);
  }

  /** Retain list numbering/bullets when the first text of an item is copied. */
  public static void prefixFirst(Node root, String prefix) {
    List<Selection> parts = new ArrayList<>();
    collect(root, parts);
    if (!parts.isEmpty()) parts.get(0).prefix = prefix + parts.get(0).prefix;
  }

  private static void collect(Node node, List<Selection> parts) {
    if (node instanceof TextFlow flow) {
      if (flow.getProperties().get(SELECTION_KEY) instanceof Selection part) parts.add(part);
      return;
    }
    // ScrollPane content may not be in the skin's child list until the first CSS pass.
    if (node instanceof ScrollPane pane) {
      if (pane.getContent() != null) collect(pane.getContent(), parts);
    } else if (node instanceof Parent parent) {
      for (Node child : parent.getChildrenUnmodifiable()) collect(child, parts);
    }
  }
  public static void copy(String text) {
    ClipboardContent data = new ClipboardContent();
    data.putString(text == null ? "" : text);
    Clipboard.getSystemClipboard().setContent(data);
  }
  private static final class Selection {
    private final TextFlow flow;
    private final Path highlight = new Path();
    private int anchor, end;
    private String prefix = "";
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
      flow.insetsProperty().addListener((o,a,b) -> redraw());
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
      return index(event.getSceneX(), event.getSceneY());
    }
    private int index(double sceneX, double sceneY) {
      Point2D p = flow.sceneToLocal(sceneX, sceneY);
      if (p == null) return 0;
      var insets = flow.getInsets();
      double x = p.getX() - insets.getLeft();
      double y = p.getY() - insets.getTop();
      if (y < 0) return 0;
      if (y >= flow.getHeight() - insets.getTop() - insets.getBottom()) return length();
      return Math.max(0, Math.min(length(), flow.hitTest(new Point2D(x,y)).getInsertionIndex()));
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
          if(from<=offset&&offset<to) {
            if(n instanceof Label l) out.append(l.getText());
            else if(n instanceof ChatFormulaView formula) out.append(formula.source());
          }
          offset++;
        }
      }
      return out.toString();
    }
    private void redraw() {
      highlight.setTranslateX(flow.getInsets().getLeft());
      highlight.setTranslateY(flow.getInsets().getTop());
      if(anchor==end) { highlight.getElements().clear(); return; }
      highlight.getElements().setAll(flow.rangeShape(Math.min(anchor,end),Math.max(anchor,end)));
    }
    private void select(int from, int to) {
      if (anchor == from && end == to) return;
      anchor = from; end = to; redraw();
    }
  }
  private record Position(int part, int offset) implements Comparable<Position> {
    @Override public int compareTo(Position other) {
      int result = Integer.compare(part, other.part);
      return result == 0 ? Integer.compare(offset, other.offset) : result;
    }
  }

  private static final class MessageSelection {
    private final Parent root;
    private final List<Selection> parts;
    private final String markdown;
    private Position anchor, end;
    private boolean dragging, dragged;
    private double mouseX, mouseY;
    private long lastScroll;
    private final AnimationTimer edgeScroll = new AnimationTimer() {
      @Override public void handle(long now) {
        if (!dragging || root.getScene() == null) { stop(); return; }
        if (now - lastScroll < 25_000_000L) return;
        lastScroll = now;
        ChatViewport chat = outerChatViewport();
        if (chat != null) {
          Bounds visible = chat.visibleBoundsInScene();
          if (visible != null) {
            double delta = mouseY < visible.getMinY() + 16 ? -12
                : mouseY > visible.getMaxY() - 16 ? 12 : 0;
            if (delta != 0 && chat.scrollByPixels(delta)) {
              end = position(mouseX, mouseY); redraw();
            }
          }
          return;
        }
        ScrollPane pane = outerScroll();
        if (pane == null || pane.getContent() == null) return;
        Node viewport = pane.lookup(".viewport");
        if (viewport == null) return;
        Bounds visible = viewport.localToScene(viewport.getBoundsInLocal());
        double delta = mouseY < visible.getMinY() + 16 ? -12
            : mouseY > visible.getMaxY() - 16 ? 12 : 0;
        double overflow = pane.getContent().getLayoutBounds().getHeight() - pane.getViewportBounds().getHeight();
        if (delta == 0 || overflow <= 0) return;
        double old = pane.getVvalue();
        double next = Math.max(pane.getVmin(), Math.min(pane.getVmax(),
            old + delta * (pane.getVmax() - pane.getVmin()) / overflow));
        if (next != old) {
          pane.setVvalue(next);
          end = position(mouseX, mouseY);
          redraw();
        }
      }
    };

    MessageSelection(Parent root, List<Selection> parts, String markdown) {
      this.root = root;
      this.parts = List.copyOf(parts);
      this.markdown = markdown == null ? "" : markdown;
      root.setFocusTraversable(true);
      root.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
        if (e.getButton() != MouseButton.PRIMARY || interactive(e.getTarget())) return;
        root.requestFocus();
        Position p = position(e.getSceneX(), e.getSceneY());
        if (!e.isShiftDown() || anchor == null) anchor = p;
        end = p; dragging = true; dragged = false; redraw();
        e.consume(); // local TextFlow handlers must not replace the message selection
      });
      root.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
        if (!dragging || !e.isPrimaryButtonDown()) return;
        mouseX = e.getSceneX(); mouseY = e.getSceneY();
        end = position(mouseX, mouseY); dragged = true; redraw();
        edgeScroll.start();
        e.consume();
      });
      root.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
        if (!dragging || e.getButton() != MouseButton.PRIMARY) return;
        dragging = false; edgeScroll.stop();
        if (dragged) {
          end = position(e.getSceneX(), e.getSceneY()); redraw(); e.consume();
        }
      });
      root.addEventFilter(MouseEvent.MOUSE_CLICKED, e -> {
        if (dragged && e.getButton() == MouseButton.PRIMARY) { dragged = false; if (!interactive(e.getTarget())) e.consume(); }
      });
      root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
        if (!e.isShortcutDown() || interactive(e.getTarget())) return;
        if (e.getCode() == KeyCode.A) {
          anchor = new Position(0, 0);
          int last = parts.size() - 1;
          end = new Position(last, parts.get(last).length());
          redraw(); e.consume();
        } else if (e.getCode() == KeyCode.C && hasSelection()) {
          copy(selected()); e.consume();
        }
      });
      MenuItem selection = new MenuItem("Копировать выделенное");
      selection.setOnAction(e -> copy(selected()));
      MenuItem all = new MenuItem("Копировать всё сообщение (Markdown)");
      all.setOnAction(e -> copy(this.markdown));
      NeuralContextMenu menu = new NeuralContextMenu(selection, all);
      root.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, e -> {
        if (interactive(e.getTarget())) return;
        selection.setDisable(!hasSelection());
        menu.show(root, e.getScreenX(), e.getScreenY()); e.consume();
      });
    }

    private ChatViewport outerChatViewport() {
      for (Node n = root.getParent(); n != null; n = n.getParent())
        if (n instanceof ChatViewport chat) return chat;
      return null;
    }

    private ScrollPane outerScroll() {
      for (Node n = root.getParent(); n != null; n = n.getParent())
        if (n instanceof ScrollPane pane) return pane;
      return null;
    }
    private boolean interactive(Object target) {
      for (Node n = target instanceof Node node ? node : null; n != null && n != root; n = n.getParent()) {
        if (n instanceof javafx.scene.control.ButtonBase || n instanceof javafx.scene.control.TextInputControl
            || n instanceof javafx.scene.control.Slider || n instanceof javafx.scene.control.ComboBoxBase<?>
            || n instanceof ScrollBar || Boolean.TRUE.equals(n.getProperties().get("neuralsoul.mockup"))) return true;
      }
      return false;
    }
    private boolean hasSelection() { return anchor != null && end != null && anchor.compareTo(end) != 0; }
    private Position position(double x, double y) {
      int closest = 0;
      double minDistance = Double.POSITIVE_INFINITY;
      for (int i = 0; i < parts.size(); i++) {
        TextFlow flow = parts.get(i).flow;
        Bounds b = flow.localToScene(flow.getBoundsInLocal());
        if (b == null) continue;
        double left = b.getMinX(), right = b.getMaxX(), top = b.getMinY(), bottom = b.getMaxY();
        // Only the visible portion of nested code/table viewports is a hit target.
        for (Node n = flow.getParent(); n != null && n != root; n = n.getParent()) {
          if (n instanceof ScrollPane pane) {
            Node viewport = pane.lookup(".viewport");
            if (viewport != null) {
              Bounds v = viewport.localToScene(viewport.getBoundsInLocal());
              left = Math.max(left, v.getMinX()); right = Math.min(right, v.getMaxX());
              top = Math.max(top, v.getMinY()); bottom = Math.min(bottom, v.getMaxY());
            }
          }
        }
        if (right < left || bottom < top) continue;
        double dy = Math.max(0, Math.max(top-y, y-bottom));
        double dx = Math.max(0, Math.max(left-x, x-right));
        // Prefer the nearest line vertically, then the nearest table cell horizontally.
        double distance = dy * 10000 + dx;
        if (distance < minDistance) { minDistance = distance; closest = i; }
      }
      return new Position(closest, parts.get(closest).index(x,y));
    }
    private void redraw() {
      if (anchor == null || end == null) return;
      Position from = anchor.compareTo(end) <= 0 ? anchor : end;
      Position to = anchor.compareTo(end) <= 0 ? end : anchor;
      for (int i = 0; i < parts.size(); i++) {
        Selection part = parts.get(i);
        if (i < from.part() || i > to.part()) part.select(0,0);
        else part.select(i == from.part() ? from.offset() : 0,
            i == to.part() ? to.offset() : part.length());
      }
    }
    private String selected() {
      if (!hasSelection()) return "";
      Position from = anchor.compareTo(end) <= 0 ? anchor : end;
      Position to = anchor.compareTo(end) <= 0 ? end : anchor;
      List<String> chunks = new ArrayList<>();
      for (int i = from.part(); i <= to.part(); i++) {
        Selection part = parts.get(i);
        int start = i == from.part() ? from.offset() : 0;
        int finish = i == to.part() ? to.offset() : part.length();
        if (start < finish) chunks.add((start == 0 ? part.prefix : "") + part.slice(start,finish));
        else if (i > from.part() && i < to.part()) chunks.add("");
      }
      return String.join("\n", chunks);
    }
  }

}
