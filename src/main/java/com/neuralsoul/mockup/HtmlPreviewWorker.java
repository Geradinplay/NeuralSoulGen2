package com.neuralsoul.mockup;

import com.neuralsoul.service.http.Json;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.web.WebView;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;

/** Separate JVM, stdio only. The main JavaFX thread never executes model HTML/JS. */
@SuppressWarnings("removal")
public final class HtmlPreviewWorker {
  private WebView web;
  private StackPane root;
  private javafx.stage.Stage stage;
  private int width=620,height=160;
  private boolean ready;
  private int[] lastPixels;
  private long lastHeartbeat;
  private String pendingCopy;
  private long copyDeadline;
  private final ScheduledExecutorService tick=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"preview-frame");t.setDaemon(true);return t;});
  private final java.util.concurrent.atomic.AtomicBoolean pulseQueued=new java.util.concurrent.atomic.AtomicBoolean();

  public static void main(String[] args) throws Exception {
    if(args.length!=1)throw new IllegalArgumentException("scratch path required");
    Path scratch=Path.of(args[0]).toAbsolutePath().normalize();
    System.setProperty("javafx.cachedir",scratch.resolve("fx-cache").toString());
    System.setProperty("java.io.tmpdir",scratch.toString());
    ImageIO.setUseCache(false);
    HtmlPreviewWorker worker=new HtmlPreviewWorker();
    CompletableFuture<Void> started=new CompletableFuture<>();
    Platform.startup(()->{
      try {
        Platform.setImplicitExit(false);
        worker.init(scratch);
        started.complete(null);
      } catch(Throwable e){started.completeExceptionally(e);}
    });
    try{started.get(12,TimeUnit.SECONDS);}
    catch(Exception e){send(Map.of("type","error","message","WebView unavailable or isolation could not be enabled"));System.exit(2);return;}
    try(BufferedReader in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8))){
      String line;
      while((line=in.readLine())!=null){
        if(line.length()>300_000)break;
        Map<String,Object> command=Json.object(Json.read(line));
        if("close".equals(command.get("type")))break;
        Platform.runLater(()->{try{worker.command(command);}catch(RuntimeException ex){send(Map.of("type","error","message","Preview command failed"));}});
      }
    } finally {worker.tick.shutdownNow();System.exit(0);}
  }

  private void init(Path scratch) {
    web=new WebView();
    web.setContextMenuEnabled(false);
    web.getEngine().setUserDataDirectory(scratch.toFile());
    web.getEngine().setCreatePopupHandler(features->null);
    web.getEngine().setConfirmHandler(message->false);
    web.getEngine().setPromptHandler(prompt->null);
    web.getEngine().setOnAlert(event->{});
    root=new StackPane(web);
    stage=new javafx.stage.Stage(javafx.stage.StageStyle.UTILITY);
    stage.setScene(new Scene(root,width,height));
    stage.setX(-20000);stage.setY(-20000);
    stage.setOpacity(0);
    stage.show();
    stage.toBack();
    resize(width,height);
    // Fail closed on JDKs that removed SecurityManager rather than running scripts
    // with the privileges of NeuralSoul. Java 17 is the supported project runtime.
    System.setSecurityManager(new HtmlPreviewGuard(scratch));
    if(!(System.getSecurityManager() instanceof HtmlPreviewGuard))throw new IllegalStateException("isolation unavailable");
    web.getEngine().getLoadWorker().stateProperty().addListener((obs,old,state)->{
      if(state==Worker.State.SUCCEEDED){ready=true;lastPixels=null;}
      if(state==Worker.State.FAILED){ready=false;send(Map.of("type","error","message","WebView failed to load preview"));}
    });
    web.getEngine().locationProperty().addListener((o,a,b)->{
      if(b!=null&&!b.isEmpty()&&!b.equals("about:blank")&&!b.equals("about:srcdoc")){
        web.getEngine().getLoadWorker().cancel();ready=false;
        send(Map.of("type","error","message","Navigation blocked"));
      }
    });
    tick.scheduleAtFixedRate(()->{
      if(pulseQueued.compareAndSet(false,true))Platform.runLater(()->{
        try{pulse();}catch(Throwable ex){send(Map.of("type","error","message","Preview render failed"));}
        finally{pulseQueued.set(false);}
      });
    },100,160,TimeUnit.MILLISECONDS);
    send(Map.of("type","ready"));
  }

  private void resize(int w,int h){
    width=Math.max(160,Math.min(1200,w));height=Math.max(72,Math.min(900,h));
    web.setMinSize(width,height);web.setPrefSize(width,height);web.setMaxSize(width,height);
    root.resize(width,height);stage.sizeToScene();root.applyCss();root.layout();
  }
  private void command(Map<String,Object> c){
    String type=String.valueOf(c.get("type"));
    switch(type){
      case "load" -> {
        String html=Json.text(c.get("html"));
        ready=false;lastPixels=null;pendingCopy=null;resize(integer(c,"width",620),160);
        web.getEngine().loadContent(HtmlPreviewDocument.build(html,Boolean.TRUE.equals(c.get("light"))),"text/html");
      }
      case "resize" -> {resize(integer(c,"width",width),height);lastPixels=null;}
      case "copy" -> {
        String id=Json.text(c.get("id"));
        if(ready&&id.matches("[a-zA-Z0-9-]{1,64}")){
          pendingCopy=id;copyDeadline=System.nanoTime()+2_000_000_000L;
          web.getEngine().executeScript("window.__nsRequestCopy("+Json.write(id)+")");
        }
      }
      case "mouse","key","scroll","selectAll","cancel" -> {
        if(ready)web.getEngine().executeScript("document.getElementById('preview').contentWindow.postMessage({nsInput:"+Json.write(c)+"},'*')");
      }
      default -> {}
    }
  }

  private void pulse() throws IOException {
    long now=System.nanoTime();
    if(now-lastHeartbeat>1_000_000_000L){lastHeartbeat=now;send(Map.of("type","heartbeat"));}
    if(!ready)return;
    if(pendingCopy!=null){
      Object reply=web.getEngine().executeScript("window.__nsTakeCopy()");
      if(reply instanceof String json){
        Map<String,Object> data=Json.object(Json.read(json));
        String id=Json.text(data.get("id")),text=Json.text(data.get("text"));
        if(pendingCopy.equals(id)&&text.length()<=65536&&now<=copyDeadline)send(Map.of("type","copy","id",id,"text",text));
        pendingCopy=null;
      }else if(now>copyDeadline)pendingCopy=null;
    }
    Object measured=web.getEngine().executeScript("window.__nsHeight || 160");
    int h=measured instanceof Number n?Math.max(72,Math.min(900,n.intValue())):160;
    if(Math.abs(h-height)>2){resize(width,h);lastPixels=null;return;}
    WritableImage image=new WritableImage(width,height);
    web.snapshot(null,image);
    int[] pixels=new int[width*height];
    image.getPixelReader().getPixels(0,0,width,height,javafx.scene.image.PixelFormat.getIntArgbInstance(),pixels,0,width);
    if(Arrays.equals(pixels,lastPixels))return;
    lastPixels=pixels;
    BufferedImage out=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
    out.setRGB(0,0,width,height,pixels,0,width);
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
    ImageIO.write(out,"png",bytes);
    send(Map.of("type","frame","width",width,"height",height,"png",Base64.getEncoder().encodeToString(bytes.toByteArray())));
  }
  private static int integer(Map<String,Object> c,String key,int fallback){return c.get(key) instanceof Number n?n.intValue():fallback;}
  private static synchronized void send(Map<String,Object> event){System.out.println(Json.write(event));System.out.flush();}
}
