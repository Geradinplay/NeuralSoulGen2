package com.neuralsoul.avatar;

import com.neuralsoul.service.http.Json;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Java 17 WebSocket transport, independent of GUI and model generation. */
public final class AvatarClient implements AutoCloseable {
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private final Path tokenPath = Path.of(System.getProperty("user.dir"), "data", "vts_token.txt");
  private volatile WebSocket socket;
  private volatile String status = "Не подключён";
  private volatile boolean authenticated;
  private long generation;
  private CompletableFuture<WebSocket> pending;
  private CompletableFuture<WebSocket> outgoing = CompletableFuture.completedFuture(null);
  private String token = "";
  private boolean requestedToken;
  public String status() { return status; }
  public boolean ready() { return authenticated && socket != null && !socket.isOutputClosed(); }
  public synchronized void connect(String address) {
    URI uri = URI.create(address.trim());
    if (!Set.of("ws", "wss").contains(uri.getScheme()) || uri.getHost()==null)
      throw new IllegalArgumentException("Укажите ws:// или wss:// адрес VTube Studio");
    close(); long id = generation;
    status = "Подключение…"; requestedToken = false;
    try { token = Files.exists(tokenPath) ? Files.readString(tokenPath).trim() : ""; }
    catch (Exception e) { token = ""; }
    pending = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(5)).buildAsync(uri, new WebSocket.Listener() {
      private final StringBuilder fragments = new StringBuilder();
      @Override public void onOpen(WebSocket ws) {
        synchronized (AvatarClient.this) {
          if (id != generation) { ws.abort(); return; }
          socket = ws; status = "Авторизация…";
          outgoing = CompletableFuture.completedFuture(ws);
          if (token.isBlank()) requestToken(); else authenticate();
        }
        ws.request(1);
      }
      @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
        synchronized (AvatarClient.this) {
          if (id == generation) {
            fragments.append(data);
            if (last) { try { receive(fragments.toString()); } catch (Exception e) { status = "Ошибка VTS: " + e.getMessage(); } finally { fragments.setLength(0); } }
          }
        }
        ws.request(1); return null;
      }
      @Override public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
        synchronized (AvatarClient.this) { if (id == generation) { authenticated = false; socket = null; status = "Отключён: " + reason; } }
        return null;
      }
      @Override public void onError(WebSocket ws, Throwable e) { fail(id,e); }
    });
    pending.whenComplete((ws,e)-> { if(e != null) fail(id,e); });
  }
  private synchronized void fail(long id, Throwable e) {
    if (id != generation) return;
    authenticated=false; status="Ошибка подключения: " + e.getMessage();
    WebSocket old=socket; socket=null; if(old!=null) old.abort();
  }
  private Map<String,Object> identity() { return new LinkedHashMap<>(Map.of("pluginName","AI_Controller","pluginDeveloper","Geradine")); }
  private void requestToken() { requestedToken=true; status="Подтвердите доступ в VTube Studio"; send("AuthenticationTokenRequest",identity()); }
  private void authenticate() { var data=identity(); data.put("authenticationToken",token); send("AuthenticationRequest",data); }
  private void receive(String message) {
    var msg=Json.object(Json.read(message)); String type=String.valueOf(msg.get("messageType"));
    var data=msg.get("data") instanceof Map<?,?> ? Json.object(msg.get("data")) : Map.<String,Object>of();
    switch(type) {
      case "AuthenticationTokenResponse" -> {
        token=Json.text(data.get("authenticationToken"));
        try { Files.createDirectories(tokenPath.getParent()); Files.writeString(tokenPath,token); } catch(Exception ignored) {}
        authenticate();
      }
      case "AuthenticationResponse" -> {
        authenticated=Boolean.TRUE.equals(data.get("authenticated"));
        if(authenticated) { status="Подключён и авторизован"; registerParameters(); }
        else if(!requestedToken) requestToken(); else status="Авторизация отклонена";
      }
      case "APIError" -> {
        if(!authenticated && !requestedToken) requestToken();
        else status="VTS: " + data.getOrDefault("message","Ошибка API");
      }
      default -> { }
    }
  }
  private void registerParameters() {
    for(String id: List.of("ParamAngleX","ParamAngleY","ParamAngleZ","ParamBodyAngleX","ParamBodyAngleY","ParamBodyAngleZ","ParamEyeBallX","ParamEyeBallY","ParamExtraBlush","ParamBrowInnerUp","ParamEyeOpenL","ParamEyeOpenR","ParamMouthOpen","ParamBreath","ParamBodyX","ParamBodyY")) {
      double max=id.startsWith("ParamAngle")?15:id.startsWith("ParamBody")?10:1;
      double min=id.contains("Open")||id.contains("Blush")||id.contains("Breath")?0:-max;
      send("ParameterCreationRequest",Map.of("parameterName",id,"explanation", "NeuralSoul avatar: "+id,"min",min,"max",max,"defaultValue",0));
    }
  }
  public synchronized void sendExpression(String name, boolean active) {
    if(ready() && name!=null && !name.isBlank()) send("ExpressionActivationRequest",Map.of("expressionFile",name.endsWith(".exp3.json")?name:name+".exp3.json","active",active));
  }
  public synchronized void sendWeights(Map<String,Double> weights) {
    // Don't queue stale frames if the socket is slower than the animation clock.
    if(!ready() || !outgoing.isDone() || weights.isEmpty()) return;
    List<Object> values=new ArrayList<>();
    weights.forEach((id,v)-> { if(Double.isFinite(v)) values.add(Map.of("id",id,"value",v,"weight",1)); });
    if(!values.isEmpty()) send("InjectParameterDataRequest",Map.of("faceFound",true,"mode","set","parameterValues",values));
  }
  private synchronized void send(String type, Map<String,Object> data) {
    WebSocket ws=socket; if(ws==null || ws.isOutputClosed()) return;
    String message=Json.write(Map.of("apiName","VTubeStudioPublicAPI","apiVersion","1.0","requestID",UUID.randomUUID().toString(),"messageType",type,"data",data));
    long id=generation;
    outgoing=outgoing.thenCompose(ignored -> ws.sendText(message,true));
    outgoing.whenComplete((v,e)->{if(e!=null) fail(id,e);});
  }
  @Override public synchronized void close() {
    generation++; authenticated=false; status="Не подключён";
    if(pending!=null) pending.cancel(true); pending=null;
    WebSocket ws=socket; socket=null;
    if(ws!=null) {
      outgoing.handle((v,e)->null).thenCompose(v->ws.sendClose(WebSocket.NORMAL_CLOSURE,"Disconnect"))
          .orTimeout(1,TimeUnit.SECONDS).exceptionally(e->{ws.abort();return null;});
    }
    outgoing=CompletableFuture.completedFuture(null);
  }
}
