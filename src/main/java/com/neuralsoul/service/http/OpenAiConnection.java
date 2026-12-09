package com.neuralsoul.service.http;

import com.neuralsoul.config.EndpointConfig;
import com.neuralsoul.config.LlmConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** ChatGPT subscription connection. The selected model uses the public Responses API. */
public final class OpenAiConnection {
  public static final String BASE_URL = "https://api.openai.com";
  public static final int CONTEXT_BUDGET = 32768;
  public static final int MAX_COMPLETION_TOKENS = 8192;
  private final String id;
  private volatile ChatGptOAuth.Session session;
  private volatile List<String> models;
  private OpenAiConnection(String id, ChatGptOAuth.Session session, Collection<String> models) {
    this.id=UUID.fromString(id).toString(); this.session=session; this.models=List.copyOf(models);
  }
  public static OpenAiConnection restore(String id, Collection<String> models) {
    return new OpenAiConnection(id,ChatGptOAuth.load(id),models);
  }
  public static OpenAiConnection discover(String id) throws Exception {
    return new OpenAiConnection(id,null,List.of()).signIn();
  }
  public OpenAiConnection signIn() throws Exception {
    ChatGptOAuth.Session next=ChatGptOAuth.login(id,session);
    OpenAiConnection candidate=new OpenAiConnection(id,next,List.of());
    candidate.models=candidate.fetchModels();
    ChatGptOAuth.save(id,next);
    return candidate;
  }
  public synchronized String accessToken() throws IOException {
    try {
      if(session==null)throw new IOException("Войдите через ChatGPT");
      if(session.expires()<=Instant.now().getEpochSecond()+60) {
        ChatGptOAuth.Session updated=ChatGptOAuth.refresh(session);
        ChatGptOAuth.save(id,updated); session=updated;
      }
      return session.access();
    }catch(IOException e){throw e;}catch(Exception e){throw new IOException("Не удалось обновить авторизацию ChatGPT",e);}
  }
  private List<String> fetchModels() throws Exception {
    byte[] body=new HttpTransport(this::accessToken).request(endpoint("/v1/models"),"/v1/models","GET",null,null);
    List<String> list=decodeModels(body); if(list.isEmpty())throw new IOException("ChatGPT: нет доступных моделей");return list;
  }
  public synchronized OpenAiConnection refresh() throws Exception { models=fetchModels(); return this; }
  public synchronized void updateFrom(OpenAiConnection next) {
    if(!id.equals(next.id))throw new IllegalArgumentException("Connection ID mismatch");
    session=next.session; models=next.models;
  }
  public List<String> models(){return models;}
  public boolean hasCredential(){return session!=null&&session.validGrant();}
  public synchronized void signOut() throws Exception {
    ChatGptOAuth.Session old=session;session=null;
    try { ChatGptOAuth.clear(id); } finally { ChatGptOAuth.revoke(old); }
  }
  static List<String> decodeModels(byte[] body) {
    Object data=Json.object(Json.read(new String(body,StandardCharsets.UTF_8))).get("models");
    if(!(data instanceof List<?> list))throw new IllegalArgumentException("ChatGPT: invalid model catalog");
    Set<String> ids=new LinkedHashSet<>();
    for(Object item:list){var m=Json.object(item);if("list".equals(m.get("visibility"))&&m.get("slug") instanceof String slug&&!slug.isBlank())ids.add(slug);}
    return List.copyOf(ids);
  }
  private static EndpointConfig endpoint(String health){return new EndpointConfig(BASE_URL,"/v1/responses",health,"",120);}
  public Target snapshot(String modelId){
    if(!models.contains(modelId)||!hasCredential())throw new IllegalStateException("Авторизуйтесь через ChatGPT и выберите доступную модель");
    return new Target(modelId,this);
  }
  public static final class Target {
    private final String modelId; private final OpenAiConnection connection;
    private Target(String modelId,OpenAiConnection connection){this.modelId=modelId;this.connection=connection;}
    public String modelId(){return modelId;}
    public OpenAiLlmService client(int maxTokens){
      LlmConfig config=new LlmConfig(endpoint("/v1/models"),modelId,"",1.0,Math.max(1,maxTokens));
      return new OpenAiLlmService(()->config,new HttpTransport(connection::accessToken));
    }
    @Override public String toString(){return "ChatGPT:"+modelId;}
  }
}
