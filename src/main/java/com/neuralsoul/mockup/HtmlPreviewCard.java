package com.neuralsoul.mockup;

import com.neuralsoul.service.http.Json;
import com.neuralsoul.ui.components.Icons;
import javafx.scene.Cursor;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The chat hosts pixels and forwards input. Model code never runs on the chat JVM. */
final class HtmlPreviewCard extends VBox implements AutoCloseable {
  private static final Semaphore WORKERS=new Semaphore(4);
  private static final ExecutorService IO=Executors.newCachedThreadPool(r->{Thread t=new Thread(r,"html-preview-io");t.setDaemon(true);return t;});
  private static final ScheduledExecutorService WATCH=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"html-preview-watch");t.setDaemon(true);return t;});
  private static final Set<Run> LIVE=ConcurrentHashMap.newKeySet();
  static {Runtime.getRuntime().addShutdownHook(new Thread(()->LIVE.forEach(Run::stop),"html-preview-shutdown"));}
  private final String source;
  private boolean light;
  private final ImageView image=new ImageView();
  private final Label status=new Label();
  private final Label title=new Label("Макет",Icons.of("monitor"));
  private final Button reload=new Button("Сброс",Icons.of("refresh"));
  private final PauseTransition resizeDelay=new PauseTransition(Duration.millis(130));
  private Run run;
  private int frameWidth=620,frameHeight=160;
  private int requestedWidth=620;
  private boolean pointerDown;
  private boolean clipboardShortcut;
  private String pendingCopy;
  private long copyDeadline;

  HtmlPreviewCard(String source,boolean light) {
    super(6);this.source=source;this.light=light;
    setMinWidth(0);setMaxWidth(Double.MAX_VALUE);setFillWidth(true);setPadding(new Insets(10));
    getProperties().put("neuralsoul.mockup",Boolean.TRUE);
    title.setGraphicTextGap(5);
    Region spacer=new Region();HBox.setHgrow(spacer,Priority.ALWAYS);
    reload.setGraphicTextGap(5);
    reload.setCursor(Cursor.HAND);
    reload.setAccessibleText("Сбросить макет");
    reload.setTooltip(new Tooltip("Сбросить макет в исходное состояние"));
    reload.setOnAction(e->{close();start();});
    reload.hoverProperty().addListener((o,a,b)->styleReload());
    reload.armedProperty().addListener((o,a,b)->styleReload());
    reload.focusedProperty().addListener((o,a,b)->styleReload());
    HBox head=new HBox(6,title,spacer,reload);head.setAlignment(Pos.CENTER_LEFT);head.setMinWidth(0);
    status.setWrapText(true);status.setMinWidth(0);status.getStyleClass().add("muted");
    status.managedProperty().bind(status.visibleProperty());
    image.setPreserveRatio(true);image.setSmooth(true);image.setFocusTraversable(true);image.setPickOnBounds(true);
    image.visibleProperty().bind(image.imageProperty().isNotNull());
    image.managedProperty().bind(image.visibleProperty());
    getChildren().addAll(head,status,image);
    widthProperty().addListener((o,a,b)->{
      image.setFitWidth(Math.max(1,b.doubleValue()-getPadding().getLeft()-getPadding().getRight()));
      resizeDelay.playFromStart();
    });
    resizeDelay.setOnFinished(e->{
      if(pointerDown){resizeDelay.playFromStart();return;}
      int w=contentWidth();
      if(run!=null && Math.abs(w-requestedWidth)>=4){requestedWidth=w;run.send(Map.of("type","resize","width",w));}
    });
    installInput();style();start();
  }

  private void style(){
    setStyle("-fx-background-color:"+(light?"#f8f6ff":"#202332")+";-fx-background-radius:10;-fx-border-radius:10;-fx-border-color:"+(light?"#d8d1e9":"#41445e")+";");
    title.setStyle("-fx-font-size:12px;-fx-font-weight:600;-fx-text-fill:"+(light?"#423950":"#dfe2ef")+";");
    styleReload();
  }
  private void styleReload(){
    boolean active=reload.isHover()||reload.isArmed()||reload.isFocused();
    String background=reload.isArmed()?(light?"#dfd4f7":"#494063"):active?(light?"#ede7fa":"#38314e"):"transparent";
    String text=active?(light?"#59419c":"#d6c7ff"):(light?"#655d77":"#a8afc3");
    String border=active?(light?"#c5b6e8":"#65538e"):"transparent";
    reload.setStyle("-fx-background-color:"+background+";-fx-background-insets:0;-fx-background-radius:6;"
        +"-fx-border-color:"+border+";-fx-border-radius:6;-fx-border-width:1;-fx-padding:2 7;"
        +"-fx-text-fill:"+text+";-fx-font-size:12px;-fx-effect:null;");
  }
  void theme(boolean value){if(light==value)return;light=value;style();if(run!=null){close();start();}}
  private int contentWidth(){return getWidth()>40?(int)Math.max(160,Math.min(1200,getWidth()-20)):620;}
  private void setStatus(String text){status.setText(text);status.setVisible(!text.isBlank());}

  private void start(){
    if(run!=null)return;
    if(source.length()>MockupProtocol.MAX_CHARS){setStatus("HTML слишком большой.");return;}
    if(!acquireWorker()){setStatus("Все HTML-процессы заняты. Повторите сброс чуть позже.");return;}
    requestedWidth=contentWidth();image.setImage(null);
    setStatus("Загрузка HTML-макета…");
    Run next=new Run(this,source,light,requestedWidth);run=next;LIVE.add(next);
    IO.execute(next::start);
  }

  /** FX thread: recycle an inactive preview when the worker budget is exhausted. */
  private boolean acquireWorker(){
    if(WORKERS.tryAcquire())return true;
    Run oldest=LIVE.stream()
        .filter(r->r.card!=this && r.card.run==r && !r.stopped.get())
        .min(Comparator.<Run,Boolean>comparing(r->r.card.pointerDown)
            .thenComparingLong(r->r.lastUse)).orElse(null);
    // A worker may have released its permit while selecting the candidate.
    if(WORKERS.tryAcquire())return true;
    if(oldest!=null){
      oldest.card.close(); // preserves its last rendered image
      oldest.card.setStatus("Макет остановлен для освобождения ресурсов. «Сброс» запустит его заново.");
    }
    return WORKERS.tryAcquire();
  }

  private void frame(Run from,Image value,int w,int h){
    if(run!=from)return;
    frameWidth=w;frameHeight=h;image.setFitWidth(Math.max(1,getWidth()>40?getWidth()-20:w));image.setImage(value);setStatus("");
  }
  private void failed(Run from,String message){
    if(run!=from)return;
    run=null;pointerDown=false;pendingCopy=null;from.stop();setStatus(message);
  }
  @Override public void close(){
    resizeDelay.stop();pointerDown=false;pendingCopy=null;clipboardShortcut=false;
    Run old=run;run=null;if(old!=null)old.stop();
  }

  private void installInput(){
    MenuItem copySelection=new MenuItem("Копировать выделенный текст");
    copySelection.setOnAction(e->requestCopy());
    MenuItem selectAll=new MenuItem("Выделить всё");
    selectAll.setOnAction(e->{if(run!=null){image.requestFocus();run.send(Map.of("type","selectAll"));}});
    ContextMenu menu=new ContextMenu(copySelection,selectAll);
    image.addEventFilter(MouseEvent.MOUSE_PRESSED,e->{
      if(e.getButton()==MouseButton.SECONDARY){e.consume();return;}
      if(e.getButton()!=MouseButton.PRIMARY||run==null)return;
      image.requestFocus();pointerDown=true;mouse(e,"press");
    });
    image.addEventFilter(MouseEvent.MOUSE_RELEASED,e->{
      if(e.getButton()==MouseButton.SECONDARY){if(run!=null&&!menu.isShowing())menu.show(image,e.getScreenX(),e.getScreenY());e.consume();return;}
      if(e.getButton()!=MouseButton.PRIMARY||!pointerDown)return;
      pointerDown=false;mouse(e,"release");
    });
    // Activation is paired with press/release in the child, not a second FX click.
    image.addEventFilter(MouseEvent.MOUSE_CLICKED,e->{if(e.getButton()==MouseButton.PRIMARY||e.getButton()==MouseButton.SECONDARY)e.consume();});
    image.addEventFilter(MouseEvent.MOUSE_DRAGGED,e->{if(pointerDown)mouse(e,"drag");});
    image.addEventFilter(MouseEvent.MOUSE_MOVED,e->mouse(e,"move"));
    image.addEventFilter(ScrollEvent.SCROLL,e->{
      if(!e.isAltDown()||run==null)return;
      Point2D at=point(e.getSceneX(),e.getSceneY());
      run.send(Map.of("type","scroll","x",at.getX(),"y",at.getY(),"dy",e.getDeltaY()));e.consume();
    });
    image.addEventFilter(KeyEvent.KEY_PRESSED,e->key(e,"pressed"));
    image.addEventFilter(KeyEvent.KEY_RELEASED,e->key(e,"released"));
    image.addEventFilter(KeyEvent.KEY_TYPED,e->key(e,"typed"));
    image.focusedProperty().addListener((o,old,focused)->{
      if(!focused){pointerDown=false;clipboardShortcut=false;if(run!=null)run.send(Map.of("type","cancel"));}
    });
    image.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED,e->{
      if(run!=null&&!menu.isShowing())menu.show(image,e.getScreenX(),e.getScreenY());
      e.consume();
    });
    image.setAccessibleText("Интерактивный HTML-макет");
  }
  private Point2D point(double sceneX,double sceneY){
    Point2D local=image.sceneToLocal(sceneX,sceneY);
    Bounds b=image.getBoundsInLocal();
    return new Point2D((local.getX()-b.getMinX())*frameWidth/Math.max(1,b.getWidth()),
        (local.getY()-b.getMinY())*frameHeight/Math.max(1,b.getHeight()));
  }
  private void mouse(MouseEvent e,String kind){
    if(run==null)return;
    Point2D at=point(e.getSceneX(),e.getSceneY());
    run.send(Map.of("type","mouse","kind",kind,"x",at.getX(),"y",at.getY(),"count",e.getClickCount(),
        "down",pointerDown,"shift",e.isShiftDown(),"ctrl",e.isShortcutDown(),"alt",e.isAltDown()));
    e.consume();
  }
  private void key(KeyEvent e,String kind){
    if(run==null)return;
    boolean clipboardKey=e.getCode()==KeyCode.C||e.getCode()==KeyCode.V||e.getCode()==KeyCode.X;
    if("pressed".equals(kind)&&e.isShortcutDown()&&clipboardKey){
      if(e.getCode()==KeyCode.C&&!clipboardShortcut)requestCopy();
      clipboardShortcut=true;e.consume();return;
    }
    if(clipboardShortcut){
      if("released".equals(kind))clipboardShortcut=false;
      e.consume();return;
    }
    // Never paste from the host. Ctrl+Insert copies; Shift+Insert/JVM paste stays blocked.
    if(e.getCode()==KeyCode.INSERT&&(e.isShiftDown()||e.isShortcutDown())){
      if("pressed".equals(kind)&&e.isShortcutDown())requestCopy();
      e.consume();return;
    }
    run.send(Map.of("type","key","kind",kind,"code",e.getCode().name(),"char",e.getCharacter(),
      "shift",e.isShiftDown(),"ctrl",e.isShortcutDown(),"alt",e.isAltDown()));e.consume();
  }
  private void requestCopy(){
    if(run==null)return;
    pendingCopy=UUID.randomUUID().toString();
    copyDeadline=System.nanoTime()+3_000_000_000L;
    run.send(Map.of("type","copy","id",pendingCopy));
  }
  private void acceptCopy(Run from,String id,String text){
    if(run!=from||pendingCopy==null||!pendingCopy.equals(id))return;
    pendingCopy=null;
    if(System.nanoTime()>copyDeadline||text.isEmpty()||text.length()>65536)return;
    ClipboardContent data=new ClipboardContent();data.putString(text);
    Clipboard.getSystemClipboard().setContent(data);
  }

  private static final class Run {
    private final HtmlPreviewCard card;
    private final String source;
    private final boolean light;
    private final int width;
    private final AtomicBoolean stopped=new AtomicBoolean();
    private final BlockingQueue<String> outgoing=new LinkedBlockingQueue<>(128);
    private volatile Process process;
    private volatile Path dir;
    private volatile long activity=System.nanoTime();
    private volatile long lastUse=System.nanoTime();
    private volatile long launched;
    private volatile boolean firstFrame;
    private volatile ScheduledFuture<?> watchdog;
    Run(HtmlPreviewCard card,String source,boolean light,int width){
      this.card=card;this.source=source;this.light=light;this.width=width;
      outgoing.add(Json.write(Map.of("type","load","html",source,"light",light,"width",width)));
    }
    void start(){
      try{
        if(stopped.get())return;
        dir=Files.createTempDirectory("neuralsoul-html-");
        Path java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win")?"java.exe":"java");
        List<String> args=new ArrayList<>(List.of(java.toString(),"-Djava.security.manager=allow","-Dfile.encoding=UTF-8","-Xmx160m","-cp",absolutePathList(System.getProperty("java.class.path"))));
        // Retain optional module-path deployments. Normal Maven/IDE classpath needs no flag.
        String modulePath=System.getProperty("jdk.module.path","");
        if(!modulePath.isBlank()){args.addAll(List.of("--module-path",absolutePathList(modulePath),"--add-modules","javafx.controls,javafx.web"));}
        // Preserve the project's headless test settings when explicitly supplied.
        for(String property:List.of("glass.platform","monocle.platform","prism.order","java.awt.headless")){
          String value=System.getProperty(property);if(value!=null)args.add("-D"+property+"="+value);
        }
        args.add(HtmlPreviewWorker.class.getName());args.add(dir.toString());
        Process created=new ProcessBuilder(args).directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        process=created;launched=activity=System.nanoTime();
        if(stopped.get()){created.destroyForcibly();deleteDir();return;}
        watchdog=WATCH.scheduleAtFixedRate(()->{
          long now=System.nanoTime();
          if(!stopped.get()&&(now-activity>12_000_000_000L||(!firstFrame&&now-launched>20_000_000_000L)))
            fail("Макет завис или не запустился. Процесс остановлен.");
        },2,2,TimeUnit.SECONDS);
        IO.execute(()->write(created));
        read(created);
        if(!stopped.get())fail("Не удалось запустить HTML-рендерер. Проверьте Java 17 и javafx-web.");
      }catch(Exception ex){if(!stopped.get())fail("HTML-рендерер недоступен. Проверьте Java 17 и javafx-web.");}
      finally{if(stopped.get())deleteDir();}
    }
    void send(Map<String,Object> event){
      if(stopped.get())return;
      if(!"resize".equals(event.get("type")))lastUse=System.nanoTime();
      String line=Json.write(event);
      if(!outgoing.offer(line)){
        // Motion/resize can be dropped; never block the FX thread.
        if("mouse".equals(event.get("type"))&&("move".equals(event.get("kind"))||"drag".equals(event.get("kind"))))return;
        fail("Слишком много событий макета. Перезапустите его.");
      }
    }
    private void write(Process p){
      try(BufferedWriter out=new BufferedWriter(new OutputStreamWriter(p.getOutputStream(),StandardCharsets.UTF_8))){
        while(!stopped.get()){String line=outgoing.poll(1,TimeUnit.SECONDS);if(line==null)continue;out.write(line);out.newLine();out.flush();}
      }catch(Exception ex){if(!stopped.get())fail("Связь с HTML-рендерером потеряна.");}
    }
    private void read(Process p) throws IOException {
      try(BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
        String line;
        while(!stopped.get()&&(line=in.readLine())!=null){
          if(line.length()>7_000_000){fail("Слишком большой кадр макета.");return;}
          Map<String,Object> e;
          try{e=Json.object(Json.read(line));}catch(RuntimeException ignored){continue;}
          activity=System.nanoTime();
          switch(String.valueOf(e.get("type"))){
            case "frame" -> {
              int w=((Number)e.get("width")).intValue(),h=((Number)e.get("height")).intValue();
              if(w<160||w>1200||h<72||h>900){fail("Некорректный размер макета.");return;}
              byte[] bytes=Base64.getDecoder().decode(Json.text(e.get("png")));
              Image rendered=new Image(new ByteArrayInputStream(bytes));
              if(rendered.isError())continue;
              firstFrame=true;
              Platform.runLater(()->card.frame(this,rendered,w,h));
            }
            case "copy" -> {
              String id=Json.text(e.get("id")), text=Json.text(e.get("text"));
              if(text.length()<=65536)Platform.runLater(()->card.acceptCopy(this,id,text));
            }
            case "error" -> {fail("HTML-макет остановлен: "+String.valueOf(e.get("message")));return;}
            default -> {}
          }
        }
      }
    }
    private void fail(String message){stop();Platform.runLater(()->card.failed(this,message));}
    void stop(){
      if(!stopped.compareAndSet(false,true))return;
      LIVE.remove(this);WORKERS.release();
      ScheduledFuture<?> timer=watchdog;if(timer!=null)timer.cancel(false);
      Process p=process;if(p!=null)p.destroyForcibly();
      IO.execute(()->{if(p!=null){try{p.waitFor(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}}deleteDir();});
    }
    private static String absolutePathList(String paths){
      StringJoiner result=new StringJoiner(File.pathSeparator);
      for(String path:paths.split(java.util.regex.Pattern.quote(File.pathSeparator),-1))
        result.add(Path.of(path.isEmpty()?".":path).toAbsolutePath().normalize().toString());
      return result.toString();
    }
    private void deleteDir(){
      Path d=dir;if(d==null)return;
      try(var paths=Files.walk(d)){paths.sorted(Comparator.reverseOrder()).forEach(p->{try{Files.deleteIfExists(p);}catch(IOException ignored){}});}catch(IOException ignored){}
    }
  }
}
