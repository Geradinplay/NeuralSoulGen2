package com.neuralsoul.ui.components;

import com.neuralsoul.ui.styles.UiStyles;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;
import org.commonmark.parser.Parser;
import org.commonmark.parser.IncludeSourceSpans;
import java.util.BitSet;
import org.commonmark.node.*;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.*;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import java.awt.Desktop;
import java.net.URI;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Native JavaFX rendering of CommonMark/GFM AST. No executable HTML or implicit remote loads. */
public final class ChatMarkdownRenderer {
  private static final Parser PARSER = Parser.builder().extensions(List.of(
      TablesExtension.create(), StrikethroughExtension.create(),
      TaskListItemsExtension.create(), AutolinkExtension.create()))
      .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES).build();
  private static final Object DISPLAY_MATH = new Object();
  private static final Pattern LEGACY_CODE = Pattern.compile(
      "(?is)^\\s*<code(?:\\s+(?:lang|language)=\\\"?([\\w.+#-]+)\\\"?)?>(.*?)</code>\\s*$");
  private final boolean thinking;
  private final boolean light;
  private final ChatMathSyntax math;
  private final BiFunction<String,String,Node> code;
  private final Function<String,Node> plain;

  private ChatMarkdownRenderer(boolean thinking, boolean light, ChatMathSyntax math,
      BiFunction<String,String,Node> code, Function<String,Node> plain) {
    this.thinking = thinking; this.light = light; this.math = math; this.code = code; this.plain = plain;
  }

  public static Node render(String value, boolean thinking, boolean light, BiFunction<String,String,Node> code,
      Function<String,Node> plain) {
    String source = value == null ? "" : value;
    // Leave empty messages compact. Parse failures must not break the chat feed.
    if (source.isBlank()) return plain.apply(source);
    try {
      org.commonmark.node.Node original=PARSER.parse(source);
      BitSet protectedChars=new BitSet(source.length());
      if(source.indexOf('$')>=0 || source.contains("\\(") || source.contains("\\["))
        protect(original,protectedChars);
      ChatMathSyntax math=ChatMathSyntax.mask(source,protectedChars);
      ChatMarkdownRenderer r=new ChatMarkdownRenderer(thinking,light,math,code,plain);
      VBox box = r.blocks(math.hasMath()?PARSER.parse(math.markdown):original, 0);
      if (box.getChildren().isEmpty()) return plain.apply(source);
      r.copyMenu(box, source, "Копировать Markdown");
      return box;
    } catch (RuntimeException ex) {
      return plain.apply(source);
    }
  }

  /** CommonMark already knows fenced/indented code and inline code, so use its source
   * spans instead of attempting to find code fences with a second regular expression. */
  private static void protect(org.commonmark.node.Node node,BitSet protectedChars) {
    if(node instanceof Code || node instanceof FencedCodeBlock || node instanceof IndentedCodeBlock
        || node instanceof HtmlBlock || node instanceof HtmlInline || node instanceof Image
        || node instanceof Link || node instanceof LinkReferenceDefinition) {
      for(var span:node.getSourceSpans()) {
        int start=span.getInputIndex();
        protectedChars.set(start,start+span.getLength());
      }
      return;
    }
    for(var child=node.getFirstChild();child!=null;child=child.getNext()) protect(child,protectedChars);
  }

  private VBox blocks(org.commonmark.node.Node parent, int depth) {
    VBox box = new VBox(9);
    box.setMinWidth(0); box.setFillWidth(true);
    for (org.commonmark.node.Node n = parent.getFirstChild(); n != null; n = n.getNext()) {
      Node view = block(n, depth);
      if (view != null) box.getChildren().add(view);
    }
    return box;
  }

  private Node block(org.commonmark.node.Node n, int depth) {
    if (depth > 80) return plain.apply(text(n));
    if (n instanceof Paragraph) {
      TextFlow flow=inline(n, new Style(false,false,false,13), null);
      StringBuilder raw=new StringBuilder(); collect(n,raw,0);
      if(math.displayOnly(raw.toString())) {
        flow.setTextAlignment(TextAlignment.CENTER);
        flow.setPadding(new Insets(4,0,4,0));
      }
      return flow;
    }
    if (n instanceof Heading h) {
      int[] sizes = {24,21,18,16,14,13};
      TextFlow f = inline(h, new Style(true,false,false,sizes[Math.max(0,Math.min(5,h.getLevel()-1))]), null);
      f.setPadding(new Insets(5,0,2,0));
      return f;
    }
    if (n instanceof FencedCodeBlock f) {
      String info = f.getInfo() == null ? "" : f.getInfo().strip();
      return code.apply(info.isEmpty()?"code":info.split("\\s+",2)[0], math.restore(f.getLiteral()));
    }
    if (n instanceof IndentedCodeBlock c) return code.apply("code", math.restore(c.getLiteral()));
    if (n instanceof ThematicBreak) {
      Region rule = new Region(); rule.setMinHeight(1); rule.setPrefHeight(1);
      rule.setMaxHeight(1); rule.setStyle("-fx-background-color:rgba(130,140,170,0.45);");
      return rule;
    }
    if (n instanceof BlockQuote) {
      VBox quote = blocks(n, depth+1);
      quote.setPadding(new Insets(4,8,4,13));
      quote.setStyle("-fx-border-color:rgba(151,125,225,0.75);-fx-border-width:0 0 0 3;"
          + "-fx-background-color:rgba(105,82,170,0.08);-fx-background-radius:4;");
      return quote;
    }
    if (n instanceof ListBlock list) return list(list, depth);
    if (n instanceof TableBlock table) return table(table);
    if (n instanceof HtmlBlock html) {
      var matcher = LEGACY_CODE.matcher(math.restore(html.getLiteral()));
      if (matcher.matches()) return code.apply(matcher.group(1),matcher.group(2));
      return plain.apply(math.restore(html.getLiteral())); // never evaluate model-generated HTML
    }
    if (n instanceof LinkReferenceDefinition || n instanceof TaskListItemMarker) return null;
    return n.getFirstChild() == null ? null : blocks(n,depth+1);
  }

  private Node list(ListBlock list, int depth) {
    VBox result = new VBox(list.isTight()?3:8); result.setMinWidth(0);
    int number = list instanceof OrderedList o && o.getMarkerStartNumber()!=null ? o.getMarkerStartNumber() : 1;
    String delimiter = list instanceof OrderedList o && o.getMarkerDelimiter()!=null ? o.getMarkerDelimiter() : ".";
    for (org.commonmark.node.Node item = list.getFirstChild(); item != null; item = item.getNext()) {
      if (!(item instanceof ListItem)) continue;
      String marker = list instanceof OrderedList ? (number++)+delimiter : (depth%2==0?"•":"◦");
      TaskListItemMarker task = taskMarker(item);
      Node markerView;
      if (task != null) {
        CheckBox check = new CheckBox(); check.setSelected(task.isChecked());
        check.setMouseTransparent(true); check.setFocusTraversable(false); markerView=check;
      } else {
        Label label = new Label(marker); label.setStyle("-fx-text-fill:-ns-chat-text;-fx-font-size:13px;");
        markerView=label;
      }
      VBox content = new VBox(list.isTight()?3:8); content.setMinWidth(0);
      for (org.commonmark.node.Node child=item.getFirstChild();child!=null;child=child.getNext()) {
        Node view = block(child,depth+1);
        if (view!=null) content.getChildren().add(view);
      }
      SelectableTextFlow.prefixFirst(content, (task != null ? (task.isChecked() ? "[x]" : "[ ]") : marker) + " ");
      HBox row = new HBox(8,markerView,content); row.setAlignment(Pos.TOP_LEFT);
      row.setMinWidth(0); row.setPadding(new Insets(0,0,0,5)); HBox.setHgrow(content,Priority.ALWAYS);
      result.getChildren().add(row);
    }
    return result;
  }

  private static TaskListItemMarker taskMarker(org.commonmark.node.Node item) {
    for (org.commonmark.node.Node n=item.getFirstChild();n!=null;n=n.getNext()) {
      if(n instanceof TaskListItemMarker marker) return marker;
      if(n instanceof Paragraph && n.getFirstChild() instanceof TaskListItemMarker marker) return marker;
    }
    return null;
  }

  private Node table(TableBlock table) {
    GridPane grid = new GridPane(); grid.getStyleClass().add("markdown-table");
    grid.setStyle("-fx-border-color:rgba(130,140,170,0.35);-fx-border-width:1 0 0 1;");
    int rowIndex=0;
    for (org.commonmark.node.Node section=table.getFirstChild();section!=null;section=section.getNext()) {
      for (org.commonmark.node.Node row=section.getFirstChild();row!=null;row=row.getNext()) {
        if(!(row instanceof org.commonmark.ext.gfm.tables.TableRow)) continue;
        int col=0;
        for(org.commonmark.node.Node cell=row.getFirstChild();cell!=null;cell=cell.getNext()) {
          if(!(cell instanceof org.commonmark.ext.gfm.tables.TableCell c)) continue;
          if (col>=grid.getColumnConstraints().size()) {
            ColumnConstraints cc=new ColumnConstraints(90,160,320); grid.getColumnConstraints().add(cc);
          }
          ColumnConstraints cc=grid.getColumnConstraints().get(col);
          cc.setPrefWidth(Math.max(cc.getPrefWidth(),Math.min(320,28+text(c).length()*7.0)));
          TextFlow f=inline(c,new Style(c.isHeader(),false,false,13),null);
          if(c.getAlignment()!=null) f.setTextAlignment(switch(c.getAlignment()) {
            case CENTER -> TextAlignment.CENTER; case RIGHT -> TextAlignment.RIGHT; default -> TextAlignment.LEFT;
          });
          StackPane tile=new StackPane(f); tile.setAlignment(Pos.TOP_LEFT); tile.setPadding(new Insets(7,9,7,9));
          tile.getStyleClass().add(c.isHeader()?"markdown-table-header":"markdown-table-cell");
          tile.setStyle("-fx-border-color:rgba(130,140,170,0.35);-fx-border-width:0 1 1 0;"
              + "-fx-background-color:"+(c.isHeader()?"rgba(105,82,170,0.22)":rowIndex%2==0?"rgba(130,140,170,0.08)":"transparent")+";");
          if(!c.isHeader()&&rowIndex%2==0) tile.getStyleClass().add("markdown-table-cell-alt");
          grid.add(tile,col++,rowIndex);
        }
        rowIndex++;
      }
    }
    ScrollPane sc=new ScrollPane(grid); sc.getStyleClass().add("markdown-table-scroll");
    sc.setStyle("-fx-background-color:transparent;-fx-background:transparent;-fx-padding:0;");
    sc.setFitToHeight(true); sc.setFitToWidth(false); sc.setMinWidth(0); sc.setMaxWidth(Double.MAX_VALUE);
    sc.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);sc.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    return sc;
  }

  private record Style(boolean bold, boolean italic, boolean strike,int size) {
    Style withBold(){return new Style(true,italic,strike,size);}
    Style withItalic(){return new Style(bold,true,strike,size);}
    Style withStrike(){return new Style(bold,italic,true,size);}
  }
  private TextFlow inline(org.commonmark.node.Node parent,Style style,String link) {
    TextFlow flow=new TextFlow(); flow.setMinWidth(0); flow.setMaxWidth(Double.MAX_VALUE); flow.setLineSpacing(2);
    StringBuilder raw=new StringBuilder(); collect(parent,raw,0);
    if(math.displayOnly(raw.toString())) flow.getProperties().put(DISPLAY_MATH,Boolean.TRUE);
    for(org.commonmark.node.Node n=parent.getFirstChild();n!=null;n=n.getNext()) append(flow,n,style,link,0);
    SelectableTextFlow.install(flow); return flow;
  }
  private void append(TextFlow flow,org.commonmark.node.Node n,Style s,String link,int depth) {
    if(depth>100){addText(flow,text(n),s,link);return;}
    if(n instanceof org.commonmark.node.Text t){addText(flow,t.getLiteral(),s,link);return;}
    if(n instanceof SoftLineBreak){addText(flow," ",s,link);return;}
    if(n instanceof HardLineBreak){addText(flow,"\n",s,link);return;}
    if(n instanceof Code c){
      Label label=new Label(math.restore(c.getLiteral()));UiStyles.chatInlineCode(label,thinking);
      label.setWrapText(true); label.maxWidthProperty().bind(javafx.beans.binding.Bindings.max(40, flow.widthProperty().subtract(10)));
      flow.getChildren().add(label);return;
    }
    if(n instanceof HtmlInline h){addLiteral(flow,math.restore(h.getLiteral()),s,link);return;}
    if(n instanceof Image image){
      String alt=text(image);
      URI uri=safeUri(math.restore(image.getDestination()));
      if(uri==null){addText(flow,"[Изображение: "+alt+"]",s,null);return;}
      // Fetch only after an explicit user action, not during message rendering.
      Button load=new Button("Показать изображение"+(alt.isBlank()?"":": "+alt));
      load.setWrapText(true); load.setTooltip(new Tooltip(uri.toASCIIString()));
      VBox preview=new VBox(4,load); preview.setMinWidth(0);
      preview.maxWidthProperty().bind(javafx.beans.binding.Bindings.max(40,flow.widthProperty().subtract(10)));
      load.setOnAction(e->{
        load.setDisable(true); load.setText("Загрузка изображения…");
        try {
          javafx.scene.image.Image picture=new javafx.scene.image.Image(uri.toASCIIString(),640,480,true,true,true);
          javafx.scene.image.ImageView view=new javafx.scene.image.ImageView(picture);
          view.setPreserveRatio(true); view.setFitWidth(640);
          view.fitWidthProperty().bind(javafx.beans.binding.Bindings.min(640,javafx.beans.binding.Bindings.max(40,flow.widthProperty().subtract(16))));
          picture.errorProperty().addListener((o,a,b)->{if(b){preview.getChildren().setAll(load);load.setText("Не удалось загрузить · повторить");load.setDisable(false);}});
          if(picture.isError()){load.setText("Не удалось загрузить · повторить");load.setDisable(false);}
          else {preview.getChildren().setAll(view);}
        } catch(RuntimeException ex){load.setText("Не удалось загрузить · повторить");load.setDisable(false);}
      });
      flow.getChildren().add(preview);return;
    }
    if(n instanceof TaskListItemMarker) return;
    if(n instanceof StrongEmphasis) s=s.withBold();
    if(n instanceof Emphasis) s=s.withItalic();
    if(n instanceof Strikethrough) s=s.withStrike();
    if(n instanceof Link l) link=math.restore(l.getDestination());
    for(org.commonmark.node.Node child=n.getFirstChild();child!=null;child=child.getNext()) append(flow,child,s,link,depth+1);
  }
  private void addText(TextFlow flow,String value,Style s,String link) {
    if(value==null||value.isEmpty())return;
    var matcher=math.matcher(value);
    int previous=0;
    while(matcher.find()) {
      addLiteral(flow,value.substring(previous,matcher.start()),s,link);
      var formula=math.formula(matcher);
      boolean standalone = flow.getProperties().containsKey(DISPLAY_MATH);
      if(formula.display() && !standalone)
        addLiteral(flow,"\n",s,null);
      ChatFormulaView view=ChatFormulaView.create(formula,
          formula.display()?Math.max(17,s.size()):s.size()+1,s.bold(),light,thinking,flow);
      if(view!=null) flow.getChildren().add(view);
      else addLiteral(flow,formula.source(),s,link);
      if(formula.display() && !standalone)
        addLiteral(flow,"\n",s,null);
      previous=matcher.end();
    }
    addLiteral(flow,value.substring(previous),s,link);
  }

  private void addLiteral(TextFlow flow,String value,Style s,String link) {
    if(value==null||value.isEmpty())return;
    Text t=new Text(value); UiStyles.chatInline(t,thinking,s.bold());
    t.setStyle(t.getStyle()+"-fx-font-size:"+s.size()+"px;"+(s.italic()?"-fx-font-style:italic;":""));
    t.setStrikethrough(s.strike());
    URI uri=safeUri(link);
    if(uri!=null){
      t.setUnderline(true);t.setStyle(t.getStyle()+"-fx-fill:#9c8de7;-fx-cursor:hand;");
      Tooltip.install(t,new Tooltip(uri.toASCIIString()));
      t.setOnMouseClicked(e->{if(e.getButton()==javafx.scene.input.MouseButton.PRIMARY){
        // Explicit click only. Never launch file:, javascript:, or custom protocols.
        java.util.concurrent.CompletableFuture.runAsync(()->{try{if(Desktop.isDesktopSupported()&&Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))Desktop.getDesktop().browse(uri);}catch(Exception ignored){}});
        e.consume();
      }});
    }
    flow.getChildren().add(t);
  }
  private static URI safeUri(String url){
    try{if(url==null)return null; URI u=URI.create(url);return ("https".equalsIgnoreCase(u.getScheme())||"http".equalsIgnoreCase(u.getScheme()))&&u.getHost()!=null?u:null;}catch(IllegalArgumentException e){return null;}
  }
  private String text(org.commonmark.node.Node root){
    StringBuilder b=new StringBuilder(); collect(root,b,0);return math.restore(b.toString());
  }
  private static void collect(org.commonmark.node.Node n,StringBuilder b,int depth){
    if(depth>110)return;
    if(n instanceof org.commonmark.node.Text t)b.append(t.getLiteral());
    else if(n instanceof Code c)b.append(c.getLiteral());
    else if(n instanceof SoftLineBreak)b.append(' ');
    else if(n instanceof HardLineBreak)b.append('\n');
    else if(n instanceof HtmlInline h)b.append(h.getLiteral());
    else for(org.commonmark.node.Node child=n.getFirstChild();child!=null;child=child.getNext())collect(child,b,depth+1);
  }
  private void copyMenu(Node node,String value,String title){
    MenuItem copy=new MenuItem(title);copy.setOnAction(e->{ClipboardContent c=new ClipboardContent();c.putString(value);Clipboard.getSystemClipboard().setContent(c);});
    ContextMenu menu=new NeuralContextMenu(copy);
    node.setOnContextMenuRequested(e->{menu.show(node,e.getScreenX(),e.getScreenY());e.consume();});
  }
}
