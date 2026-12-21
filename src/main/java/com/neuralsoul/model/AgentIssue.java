package com.neuralsoul.model;

import com.neuralsoul.service.http.Json;
import java.util.*;
import java.util.regex.*;

/** Error metadata is separate from generated text, speech and tool-call display. */
public record AgentIssue(String agent, String model, String type, boolean retryable,
                         Integer tokens, Integer limit, Integer httpStatus, String message) {
  private static final Pattern HTTP = Pattern.compile("(?i)\\bHTTP\\s+(\\d{3})");
  private static final Pattern INPUT = Pattern.compile("(?i)input\\s*\\((\\d+) tokens\\)");
  private static final Pattern BATCH = Pattern.compile("(?i)(?:current batch size|n_ctx|context window|maximum context length)[\"\\s:=]+(\\d+)");
  private static final Pattern PROMPT = Pattern.compile("(?i)(?:n_prompt_tokens|prompt tokens|requested)[\"\\s:=]+(\\d+)");
  private static final Pattern RATIO = Pattern.compile("(\\d+)\\s*/\\s*(\\d+)\\s*токен");
  private static Integer number(Pattern p, String s) {
    Matcher m = p.matcher(s);
    try { return m.find() ? Integer.valueOf(m.group(1)) : null; }
    catch (NumberFormatException e) { return null; }
  }
  public static AgentIssue from(String agent, String model, Throwable error) {
    StringBuilder b = new StringBuilder();
    boolean timeout = false, connection = false;
    for (Throwable e = error; e != null; e = e.getCause()) {
      b.append(e.getMessage()).append(' ');
      timeout |= e instanceof java.net.http.HttpTimeoutException || e instanceof java.net.SocketTimeoutException;
      connection |= e instanceof java.net.ConnectException;
      if (e instanceof Failure f) return f.issue();
      if (e instanceof com.neuralsoul.service.api.LlmCompletionException c) {
        String type = c.kind().name();
        return new AgentIssue(agent,model,type,true,null,c.limit(),null,switch(c.kind()) {
          case OUTPUT_LIMIT -> "Исчерпан лимит генерации ответа.";
          case STREAM_INTERRUPTED -> "Поток ответа оборвался.";
          case EMPTY_RESPONSE -> "Модель не сформировала ответ.";
        });
      }
      if (e.getCause() == e) break;
    }
    return classify(agent, model, b.toString(), timeout, connection);
  }
  public static AgentIssue from(String agent, String model, String error) {
    return classify(agent, model, Objects.toString(error, ""), false, false);
  }
  private static AgentIssue classify(String agent,String model,String raw,boolean timeout,boolean connection) {
    String s = raw.toLowerCase(Locale.ROOT);
    Integer http = number(HTTP, raw);
    boolean context = s.contains("physical batch size") || s.contains("is too large to process")
        || s.contains("context length") || s.contains("context window") || s.contains("context size")
        || s.contains("exceed_context_size") || s.contains("prompt is too long") || s.contains("prompt too long") || s.contains("context_length_exceeded")
        || s.contains("context limit") || s.contains("контекст не помещается");
    if (context) {
      Integer n = number(INPUT,raw), max = number(BATCH,raw);
      if(n == null) n = number(PROMPT,raw);
      Matcher ratio = RATIO.matcher(raw);
      if(ratio.find()) { n = Integer.valueOf(ratio.group(1)); max = Integer.valueOf(ratio.group(2)); }
      return new AgentIssue(agent,model,"TOKEN_LIMIT",true,n,max,http,"Сократите или разделите входные данные.");
    }
    boolean unavailable = connection || s.contains("не запущен") || s.contains("not loaded")
        || s.contains("not running") || s.contains("не загружен") || s.contains("connection refused")
        || s.contains("недоступен") && http == null;
    if (unavailable) return new AgentIssue(agent,model,"MODEL_UNAVAILABLE",false,null,null,http,"Модель или сервис недоступны.");
    if(timeout || s.contains("timed out") || s.contains("timeout"))
      return new AgentIssue(agent,model,"TIMEOUT",true,null,null,http,"Истекло время ожидания.");
    if (http != null) {
      boolean retry = http == 408 || http == 429 || http == 502 || http == 503 || http == 504;
      return new AgentIssue(agent,model,"HTTP_ERROR",retry,null,null,http,retry ? "Временная ошибка сервиса." : "Сервис отклонил запрос.");
    }
    return new AgentIssue(agent,model,"AGENT_FAILURE",false,null,null,null,"Вызов не выполнен. Подробности в журнале.");
  }
  public AgentIssue blocked() {
    return new AgentIssue(agent,model,"RETRY_BLOCKED",false,tokens,limit,httpStatus,"Повтор заблокирован в текущем запросе.");
  }
  public AgentIssue recovered(String value) { return new AgentIssue(agent,model,"TOKEN_LIMIT_RECOVERED",true,tokens,limit,httpStatus,value); }
  public AgentIssue recoveryFailed(String value) { return new AgentIssue(agent,model,"RECOVERY_FAILED",false,tokens,limit,httpStatus,value); }
  public AgentIssue withMessage(String value) {
    return new AgentIssue(agent,model,type,retryable,tokens,limit,httpStatus,value);
  }
  public String title() {
    String name = model == null || model.isBlank() ? agent : model.replace('\\','/');
    name = name.substring(name.lastIndexOf('/')+1);
    return name + " · " + switch(type) {
      case "TOKEN_LIMIT", "TOKEN_LIMIT_RECOVERED" -> "Превышен лимит токенов";
      case "OUTPUT_LIMIT" -> "Исчерпан лимит генерации";
      case "STREAM_INTERRUPTED" -> "Ответ прерван";
      case "EMPTY_RESPONSE" -> "Пустой ответ";
      case "RECOVERY_FAILED" -> "Не удалось восстановить ответ";
      case "MODEL_UNAVAILABLE" -> "Модель недоступна";
      case "TIMEOUT" -> "Тайм-аут";
      case "RETRY_BLOCKED" -> "Повтор заблокирован";
      case "HTTP_ERROR" -> "Ошибка HTTP " + httpStatus;
      default -> "Ошибка вызова";
    };
  }
  public String detail() {
    return (tokens != null ? tokens + (limit != null ? " / " + limit : "") + " токенов · "
        : limit != null ? "Лимит " + limit + " токенов · " : "")
        + agent + " · " + (type.equals("TOKEN_LIMIT_RECOVERED")?"Восстановлено":retryable ? "Возможен повтор" : "Повтор невозможен") + " · " + message;
  }
  public String result() {
    Map<String,Object> data = new LinkedHashMap<>();
    boolean recovered=type.equals("TOKEN_LIMIT_RECOVERED");
    data.put("status",recovered?"recovered":"error"); data.put("agent",agent); data.put("model",Objects.toString(model,""));
    data.put("type",type); data.put("retryable",retryable && !recovered);
    data.put("category",retryable ? "RECOVERABLE" : "UNRECOVERABLE");
    if(tokens != null) data.put("tokens",tokens);
    if(limit != null) data.put("limit",limit);
    if(httpStatus != null) data.put("http_status",httpStatus);
    data.put("message",message);
    return (recovered?"AGENT_RECOVERED\n":"AGENT_ERROR\n") + Json.write(data) + "\n"
        + (recovered?"The memory save recovered automatically. No retry is needed.":retryable ? "You may retry within the route budget; for TOKEN_LIMIT shorten or split the task."
          : "Do not call this failed agent again in this request. Use another agent or continue independently.");
  }
  public static final class Failure extends Exception {
    private static final long serialVersionUID=1L;
    private final AgentIssue issue;
    public Failure(String agent,String model,Throwable cause) { super(cause); issue = AgentIssue.from(agent,model,cause); }
    public Failure(AgentIssue issue) { super(issue.message()); this.issue=issue; }
    public AgentIssue issue() { return issue; }
  }
}
