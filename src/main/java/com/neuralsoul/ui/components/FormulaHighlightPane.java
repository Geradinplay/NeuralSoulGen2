package com.neuralsoul.ui.components;

import java.util.*;
import javafx.application.Platform;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.IndexRange;
import javafx.scene.control.TextArea;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;
import javafx.scene.transform.Affine;

/** Decorative, mouse-transparent syntax layer over the native TextArea.
 * Native editing, selection, clipboard, undo and scrolling stay in the control.
 */
public final class FormulaHighlightPane extends StackPane {
  private final TextArea editor;
  private final ObservableBooleanValue light;
  private final Pane ink = new Pane();
  private final Rectangle viewportClip = new Rectangle();
  private boolean queued;

  public FormulaHighlightPane(TextArea editor, ObservableBooleanValue light) {
    this.editor = Objects.requireNonNull(editor);
    this.light = Objects.requireNonNull(light);
    ink.setManaged(false);
    ink.setMouseTransparent(true);
    ink.setClip(viewportClip);
    getChildren().setAll(editor, ink);
    editor.textProperty().addListener((o,a,b)->schedule());
    editor.selectionProperty().addListener((o,a,b)->schedule());
    editor.scrollTopProperty().addListener((o,a,b)->schedule());
    editor.scrollLeftProperty().addListener((o,a,b)->schedule());
    editor.fontProperty().addListener((o,a,b)->schedule());
    editor.skinProperty().addListener((o,a,b)->schedule());
    editor.sceneProperty().addListener((o,a,b)->schedule());
    sceneProperty().addListener((o,a,b)->schedule());
    light.addListener((o,a,b)->schedule());
  }
  @Override protected void layoutChildren() {
    super.layoutChildren();
    ink.resizeRelocate(0,0,getWidth(),getHeight());
    schedule();
  }
  private void schedule() {
    if (queued || getScene()==null) return;
    queued=true;
    Platform.runLater(()->{queued=false; redraw();});
  }
  private void redraw() {
    ink.getChildren().clear();
    if(getScene()==null || editor.getSkin()==null) return;
    Node viewport=editor.lookup(".viewport"), content=editor.lookup(".content");
    if(content==null && editor.lookup(".scroll-pane") instanceof ScrollPane scroll) content=scroll.getContent();
    if(content==null) return;
    if(viewport==null) viewport=editor;
    if(getChildren().get(getChildren().size()-1)!=ink) ink.toFront();
    Bounds clip=ink.sceneToLocal(viewport.localToScene(viewport.getBoundsInLocal()));
    viewportClip.setX(clip.getMinX()); viewportClip.setY(clip.getMinY());
    viewportClip.setWidth(clip.getWidth()); viewportClip.setHeight(clip.getHeight());
    List<Text> paragraphs=new ArrayList<>(); collect(content,paragraphs);
    IndexRange selection=editor.getSelection();
    String full=editor.getText();
    // TextAreaSkin commonly uses one Text for the entire document, including newlines.
    for(Text original:paragraphs) {
      if(matchesParagraph(original,full)) {
        paint(original,full,0,selection,clip);
        return;
      }
    }
    // Also support skins that expose individual paragraphs.
    int offset=0, cursor=0;
    for(CharSequence value:editor.getParagraphs()) {
      String line=value.toString();
      if(!line.isEmpty()) {
        int found=cursor;
        while(found<paragraphs.size() && !matchesParagraph(paragraphs.get(found),line)) found++;
        if(found<paragraphs.size()) {
          paint(paragraphs.get(found),line,offset,selection,clip);
          cursor=found+1;
        }
      }
      offset+=line.length()+1;
    }
  }
  private void paint(Text original,String value,int offset,IndexRange selection,Bounds clip) {
    if(value.isEmpty()) return;
    Bounds bounds=ink.sceneToLocal(original.localToScene(original.getBoundsInLocal()));
    if(!bounds.intersects(clip)) return;
    Map<FormulaSyntax.Kind,Path> masks=new EnumMap<>(FormulaSyntax.Kind.class);
    for(var token:FormulaSyntax.tokenize(value)) {
      Path path=masks.computeIfAbsent(token.kind(),k->new Path());
      int a=token.start(), b=token.end();
      int sa=selection.getStart()-offset, sb=selection.getEnd()-offset;
      if(sa==sb || sb<=a || sa>=b) addRange(path,original,a,b);
      else {addRange(path,original,a,Math.min(b,sa));addRange(path,original,Math.max(a,sb),b);}
    }
    for(var entry:masks.entrySet()) {
      if(entry.getValue().getElements().isEmpty()) continue;
      Text copy=new Text(original.getText());
      copy.setManaged(false);
      copy.setFont(original.getFont()); copy.setTextOrigin(original.getTextOrigin());
      copy.setBoundsType(original.getBoundsType()); copy.setTextAlignment(original.getTextAlignment());
      copy.setWrappingWidth(original.getWrappingWidth()); copy.setLineSpacing(original.getLineSpacing());
      copy.setX(original.getX()); copy.setY(original.getY());
      copy.setFill(Color.web(color(entry.getKey(),light.get())));
      copy.setStyle("-fx-fill:"+color(entry.getKey(),light.get())+";");
      entry.getValue().setFill(Color.BLACK); entry.getValue().setStroke(null);
      copy.setClip(entry.getValue());
      Point2D p=ink.sceneToLocal(original.localToScene(0,0));
      Point2D x=ink.sceneToLocal(original.localToScene(1,0));
      Point2D y=ink.sceneToLocal(original.localToScene(0,1));
      copy.getTransforms().add(new Affine(x.getX()-p.getX(),y.getX()-p.getX(),p.getX(),x.getY()-p.getY(),y.getY()-p.getY(),p.getY()));
      ink.getChildren().add(copy);
    }
  }
  private static boolean matchesParagraph(Text node,String line) {
    String value=node.getText();
    return Objects.equals(value,line) || Objects.equals(value,line+"\n") || Objects.equals(value,line+"\r\n");
  }
  private static void addRange(Path path,Text text,int start,int end){
    if(end>start) path.getElements().addAll(text.rangeShape(start,end));
  }
  private static void collect(Node node,List<Text> out){
    if(node instanceof Text text){out.add(text);return;}
    if(node instanceof Parent parent) for(Node child:parent.getChildrenUnmodifiable()) collect(child,out);
  }
  private static String color(FormulaSyntax.Kind kind,boolean light){
    return switch(kind){
      case PARAMETER -> light?"#005e92":"#82cfff";
      case FUNCTION -> light?"#7445a0":"#d4a5ff";
      case CONSTANT -> light?"#96531a":"#ffc58a";
      case NUMBER -> light?"#226e42":"#a8db9a";
      case VARIABLE -> light?"#135c69":"#9edddc";
      case OPERATOR -> light?"#455267":"#bec6d7";
      case COMMENT -> light?"#64748b":"#8996a8";
    };
  }
}
