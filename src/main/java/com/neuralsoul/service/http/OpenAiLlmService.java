package com.neuralsoul.service.http;

import com.neuralsoul.config.*;
import com.neuralsoul.service.api.*;
import com.neuralsoul.service.tts.TtsTrace;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.Consumer;

public final class OpenAiLlmService extends AbstractHttpService implements LlmService {
  private final Supplier<LlmConfig> config;
  private final Map<String, Object> requestOptions;
  private volatile LlmTokenUsage lastTokenUsage;
  @Override public LlmTokenUsage lastTokenUsage() { return lastTokenUsage; }

  private void captureUsage(Object raw) {
    if (!(raw instanceof Map<?,?> usage)) return;
    Object in=usage.get("prompt_tokens"), out=usage.get("completion_tokens");
    if(in==null) in=usage.get("input_tokens");
    if(out==null) out=usage.get("output_tokens");
    if(in instanceof Number a && out instanceof Number b && a.intValue()>=0 && b.intValue()>=0)
      lastTokenUsage=new LlmTokenUsage(a.intValue(),b.intValue());
  }

  public OpenAiLlmService(ConfigLoader<LlmConfig> config, HttpTransport http) {
    this(config::get, http);
  }

  public OpenAiLlmService(Supplier<LlmConfig> config, HttpTransport http) {
    this(config, http, Map.of());
  }

  public OpenAiLlmService(Supplier<LlmConfig> config, HttpTransport http, Map<String, Object> requestOptions) {
    super(http, () -> config.get().endpoint());
    this.config = config;
    this.requestOptions = requestOptions == null ? Map.of() : Map.copyOf(requestOptions);
  }

  Map<String, Object> requestPayload(LlmConfig c, List<ConversationTurn> messages, String model, boolean streaming) {
    // A local vision request must not silently send attached image bytes to a remote endpoint.
    if (!http.directOpenAi() && messages.stream().anyMatch(m -> !m.images().isEmpty())) {
      String host = java.net.URI.create(c.endpoint().baseUrl()).getHost();
      if (!Set.of("localhost", "127.0.0.1", "[::1]", "::1").contains(host))
        throw new IllegalArgumentException("Зрение: локальный ввод изображений разрешён только для loopback API");
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    String selected = http.directOpenAi() ? c.model() : (model == null || model.isBlank() ? c.model() : model);
    if (!selected.isBlank()) payload.put("model", selected);
    if (http.directOpenAi()) {
      payload.put("input", messages.stream().map(m -> VisionPayload.message(m, true)).toList());
      payload.put("store", false);
      payload.put("stream", true);
    } else {
      payload.put("messages", messages.stream().map(m -> VisionPayload.message(m, false)).toList());
      payload.put("temperature", c.temperature());
      payload.put("max_tokens", c.maxTokens());
      payload.putAll(requestOptions);
      payload.put("stream", streaming);
      if (streaming) payload.put("cache_prompt", true);
    }
    return payload;
  }

  @Override
  public String generate(List<ConversationTurn> messages, String model) throws Exception {
    if (http.directOpenAi()) return generateStreaming(messages, model, chunk -> {});
    lastTokenUsage=null;
    LlmConfig c = config.get();
    Map<String, Object> payload = requestPayload(c, messages, model, false);
    byte[] body =
        request(
            c.endpoint(),
            c.endpoint().path(),
            "POST",
            "application/json",
            Json.write(payload).getBytes(StandardCharsets.UTF_8));
    Map<String, Object> result = Json.object(Json.read(new String(body, StandardCharsets.UTF_8)));
    captureUsage(result.get("usage"));
    if (!(result.get("choices") instanceof List<?> list) || list.isEmpty())
      throw new IllegalStateException("LLM ответ не содержит choices");
    Map<String,Object> choice = Json.object(list.get(0));
    Object content = Json.object(choice.get("message")).get("content");
    String text = content == null ? "" : Json.text(content);
    if ("content_filter".equals(choice.get("finish_reason")))
      throw new IllegalStateException("LLM: content_filter");
    if ("length".equals(choice.get("finish_reason")))
      throw new LlmCompletionException(LlmCompletionException.Kind.OUTPUT_LIMIT, text, c.maxTokens());
    if (text.isBlank()) throw new LlmCompletionException(LlmCompletionException.Kind.EMPTY_RESPONSE, text, null);
    return text;
  }

  @Override
  public String generateStreaming(
      List<ConversationTurn> messages, String model, Consumer<String> chunkConsumer)
      throws Exception {
    requireRunning();
    lastTokenUsage=null;
    LlmConfig c = config.get();
    Map<String, Object> payload = requestPayload(c, messages, model, true);
    String selected = Objects.toString(payload.get("model"), "");

    StringBuilder answer = new StringBuilder();
    long started = System.nanoTime();
    int[] chunkCount = {0};
    boolean[] completed = {false};
    boolean[] lengthLimited = {false};
    if (TtsTrace.active()) TtsTrace.log("LLM_HTTP_START", "model=" + selected
        + " messages=" + messages.size() + " maxTokens=" + c.maxTokens() + " stream=true");
    try {
      http.stream(
          c.endpoint(),
          c.endpoint().path(),
          "POST",
          "application/json",
          Json.write(payload).getBytes(StandardCharsets.UTF_8),
          line -> {
            if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            if (!line.startsWith("data:")) return;
            String data = line.substring(5).trim();
            if (data.isEmpty()) return;
            if ("[DONE]".equals(data)) { if (!http.directOpenAi()) completed[0] = true; return; }
            Object parsed = Json.read(data);
            Map<String, Object> root = Json.object(parsed);
            captureUsage(root.get("usage"));
            if (root.get("response") instanceof Map<?,?> response) captureUsage(response.get("usage"));
            String chunk;
            if (http.directOpenAi()) {
              String type = Objects.toString(root.get("type"), "");
              if ("response.completed".equals(type)) { completed[0] = true; return; }
              if ("response.incomplete".equals(type)) {
                Object response = root.get("response");
                Object details = response instanceof Map<?,?> ? Json.object(response).get("incomplete_details") : null;
                String reason = details instanceof Map<?,?> ? Objects.toString(Json.object(details).get("reason"), "") : "";
                if ("max_output_tokens".equals(reason)) { lengthLimited[0] = true; completed[0] = true; return; }
                throw new IllegalStateException("ChatGPT: response.incomplete " + reason);
              }
              if (Set.of("error", "response.failed").contains(type)) {
                Object error = root.get("error");
                if (error == null && root.get("response") instanceof Map<?,?>)
                  error = Json.object(root.get("response")).get("error");
                throw new IllegalStateException("ChatGPT: " + type + " " + Json.write(error));
              }
              if (!"response.output_text.delta".equals(type)) return;
              chunk = Json.text(root.get("delta"));
            } else {
              if (root.get("error") != null) throw new IllegalStateException("LLM: " + Json.write(root.get("error")));
              Object choicesObject = root.get("choices");
              if (!(choicesObject instanceof List<?> choices) || choices.isEmpty()) return;
              Map<String, Object> choice = Json.object(choices.get(0));
              Object finish = choice.get("finish_reason");
              if (finish != null && !Objects.toString(finish,"").isBlank()) {
                completed[0] = true;
                if ("length".equals(finish)) lengthLimited[0] = true;
                if ("content_filter".equals(finish)) throw new IllegalStateException("LLM: content_filter");
              }
              Object deltaObject = choice.get("delta");
              if (!(deltaObject instanceof Map<?, ?>)) return;
              Object content = Json.object(deltaObject).get("content");
              if (content == null) return;
              chunk = Json.text(content);
            }
            if (chunk.isEmpty()) return;
            answer.append(chunk);
            chunkCount[0]++;
            if (TtsTrace.active() && (chunkCount[0] == 1 || chunkCount[0] % 40 == 0)) {
              TtsTrace.log("LLM_HTTP_CHUNKS", "count=" + chunkCount[0] + " chars=" + answer.length()
                  + " elapsedMs=" + java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            }
            chunkConsumer.accept(chunk);
          });
    } catch (java.io.IOException interrupted) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException("LLM stream cancelled");
      if (answer.length() > 0) throw new LlmCompletionException(
          LlmCompletionException.Kind.STREAM_INTERRUPTED, answer.toString(), null, interrupted);
      throw interrupted;
    }

    if (TtsTrace.active()) TtsTrace.log("LLM_HTTP_DONE", "chunks=" + chunkCount[0]
        + " chars=" + answer.length() + " elapsedMs="
        + java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    if (lengthLimited[0]) throw new LlmCompletionException(LlmCompletionException.Kind.OUTPUT_LIMIT,
        answer.toString(), http.directOpenAi() ? null : c.maxTokens());
    if (!completed[0]) throw new LlmCompletionException(LlmCompletionException.Kind.STREAM_INTERRUPTED,
        answer.toString(), null);
    if (answer.toString().isBlank()) throw new LlmCompletionException(LlmCompletionException.Kind.EMPTY_RESPONSE,
        answer.toString(), null);
    return answer.toString();
  }

  @Override
  public void cancelGeneration() {
    http.cancelStreams();
  }

  @Override
  public void stop() {
    if (http.directOpenAi()) http.cancelStreams();
    super.stop();
  }

  @Override
  public List<String> listModels() throws Exception {
    // Discovery belongs to the model card; the running cloud service is pinned to its selected model.
    if (http.directOpenAi()) { requireRunning(); return List.of(config.get().model()); }
    EndpointConfig c = config.get().endpoint();
    byte[] body = request(c, "/v1/models", "GET", null, null);
    Object data = Json.object(Json.read(new String(body, StandardCharsets.UTF_8))).get("data");
    if (!(data instanceof List<?> list))
      throw new IllegalStateException("Models API: отсутствует data");
    List<String> names = new ArrayList<>();
    for (Object item : list) names.add(Json.text(Json.object(item).get("id")));
    return names;
  }
}
