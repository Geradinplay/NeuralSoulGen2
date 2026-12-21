package com.neuralsoul.service.http;

import com.neuralsoul.config.EndpointConfig;
import java.io.IOException;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

public final class HttpTransport {
  @FunctionalInterface public interface OAuthToken { String get() throws IOException; }
  private final OAuthToken oauthToken;
  public HttpTransport() { this.oauthToken = null; }
  public HttpTransport(OAuthToken token) { this.oauthToken = java.util.Objects.requireNonNull(token); }
  public boolean directOpenAi() { return oauthToken != null; }

  private java.net.URI requestUri(EndpointConfig endpoint, String path) throws IOException {
    java.net.URI uri = endpoint.uri(path);
    if (directOpenAi() && (!OpenAiConnection.BASE_URL.equals(endpoint.baseUrl())
        || !"https".equals(uri.getScheme()) || !"api.openai.com".equals(uri.getHost())
        || uri.getUserInfo() != null || uri.getPort() != -1))
      throw new IOException("OpenAI OAuth token may only be used with api.openai.com over HTTPS");
    return uri;
  }

  private void authorize(HttpRequest.Builder builder, EndpointConfig endpoint) throws IOException {
    if (directOpenAi()) {
      if (!OpenAiConnection.BASE_URL.equals(endpoint.baseUrl())) throw new IOException("OpenAI OAuth token may only be used with api.openai.com over HTTPS");
      builder.header("Authorization", "Bearer " + oauthToken.get());
    } else if (!endpoint.apiKeyEnv().isBlank()) {
      String key = System.getenv(endpoint.apiKeyEnv());
      if (key == null || key.isBlank()) throw new IOException("Не задана переменная окружения " + endpoint.apiKeyEnv());
      builder.header("Authorization", "Bearer " + key);
    }
  }
  private static String cloudError(int status) {
    return switch (status) {
      case 401 -> " · требуется повторная авторизация ChatGPT";
      case 403 -> " · нет доступа к API или модели";
      case 404 -> " · модель недоступна для этого аккаунта";
      case 429 -> " · исчерпан лимит ChatGPT или превышена частота запросов";
      case 400 -> " · модель или параметры не поддерживают Responses API";
      default -> " · ошибка OpenAI API";
    };
  }
  private final java.util.Set<java.io.InputStream> activeStreams =
      java.util.concurrent.ConcurrentHashMap.newKeySet();
  private final HttpClient client =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(5))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();

  public byte[] request(
      EndpointConfig c, String path, String method, String contentType, byte[] body)
      throws Exception {
    return perform(c, path, method, contentType, body, false);
  }


  public void stream(
      EndpointConfig c,
      String path,
      String method,
      String contentType,
      byte[] body,
      java.util.function.Consumer<String> lineConsumer)
      throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(requestUri(c, path)).timeout(Duration.ofSeconds(c.timeoutSeconds()));
    if (contentType != null) b.header("Content-Type", contentType);
    b.header("Accept", "text/event-stream");
    authorize(b, c);
    b.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofByteArray(body));

    HttpResponse<java.io.InputStream> response;
    try {
      response = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
    } catch (IOException e) {
      throw new IOException("Нет связи с " + c.baseUrl() + ": " + e.getClass().getSimpleName(), e);
    }
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      String detail = "";
      try (var error = response.body()) {
        detail = new String(error.readNBytes(8192), StandardCharsets.UTF_8);
      } catch (IOException ignored) {}
      throw new IOException("HTTP " + response.statusCode() + " · " + c.baseUrl() + path
          + (directOpenAi() ? cloudError(response.statusCode()) : "")
          + (detail.isBlank() ? "" : " · " + detail));
    }

    java.io.InputStream stream = response.body();
    activeStreams.add(stream);
    try (stream;
         java.io.BufferedReader reader =
             new java.io.BufferedReader(new java.io.InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) lineConsumer.accept(line);
    } finally {
      activeStreams.remove(stream);
    }
  }

  /** Closes active SSE bodies so a cancelled generation unblocks readLine immediately. */
  public void cancelStreams() {
    for (java.io.InputStream stream : activeStreams) {
      try { stream.close(); } catch (IOException ignored) {}
    }
  }

  public void probe(EndpointConfig c) throws Exception {
    perform(
        new EndpointConfig(
            c.baseUrl(), c.path(), c.healthPath(), c.apiKeyEnv(), Math.min(8, c.timeoutSeconds())),
        c.healthPath().isBlank() ? "/" : c.healthPath(),
        "GET",
        null,
        null,
        c.healthPath().isBlank());
  }

  private byte[] perform(
      EndpointConfig c,
      String path,
      String method,
      String type,
      byte[] body,
      boolean reachabilityOnly)
      throws Exception {
    HttpRequest.Builder b =
        HttpRequest.newBuilder(requestUri(c, path)).timeout(Duration.ofSeconds(c.timeoutSeconds()));
    if (type != null) b.header("Content-Type", type);
    authorize(b, c);
    b.method(
        method,
        body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofByteArray(body));
    HttpResponse<byte[]> response;
    try {
      response = client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
    } catch (IOException e) {
      throw new IOException("Нет связи с " + c.baseUrl() + ": " + e.getClass().getSimpleName(), e);
    }
    int status = response.statusCode();
    if ((status < 200 || status >= 300)
        && !(reachabilityOnly && (status == 404 || status == 405))) {
      if (directOpenAi()) throw new IOException("HTTP " + status + " · " + c.baseUrl() + path + cloudError(status));
      String detail = new String(response.body(), StandardCharsets.UTF_8);
      if (detail.length() > 500) detail = detail.substring(0, 500);
      throw new IOException("HTTP " + status + " · " + c.baseUrl() + path + " · " + detail);
    }
    return response.body();
  }
}
