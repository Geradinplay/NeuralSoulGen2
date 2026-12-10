package com.neuralsoul.service.http;

import com.neuralsoul.service.api.ConversationTurn;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Only paths supplied by the chat attachment picker are ever opened here. */
public final class VisionPayload {
  private VisionPayload() {}
  // Conservative limits for bounded temporary RAM and HTTP request sizes.
  private static final int MAX_IMAGE = 12 * 1024 * 1024;
  private static final int MAX_TOTAL = 24 * 1024 * 1024;
  private static final int MAX_COUNT = 8;
  private static String mime(Path p, boolean cloud) {
    String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
    if (name.endsWith(".png")) return "image/png";
    if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
    if (cloud && name.endsWith(".webp")) return "image/webp";
    return null;
  }
  public static boolean supported(Path p, boolean cloud) { return p != null && mime(p, cloud) != null; }
  public static List<String> load(List<Path> paths, boolean cloud) throws IOException {
    List<String> result = new ArrayList<>(); int total = 0;
    for (Path path : paths) {
      String mime = mime(path, cloud);
      if (mime == null) continue;
      if (result.size() >= MAX_COUNT) throw new IOException("Зрение: максимум 8 изображений на сообщение");
      if (!Files.isRegularFile(path)) throw new IOException("Зрение: файл не найден: " + path);
      int limit = Math.min(MAX_IMAGE, MAX_TOTAL - total);
      if (limit <= 0 || Files.size(path) > limit) throw new IOException("Зрение: превышен лимит размера изображений (12 МиБ на файл, 24 МиБ суммарно)");
      byte[] bytes;
      try (InputStream in = Files.newInputStream(path)) { bytes = in.readNBytes(limit + 1); }
      if (bytes.length > limit) throw new IOException("Зрение: превышен лимит размера изображений");
      if (!signature(bytes, mime)) throw new IOException("Зрение: содержимое не соответствует формату изображения: " + path);
      total += bytes.length;
      result.add("data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes));
    }
    return List.copyOf(result);
  }
  private static boolean signature(byte[] b, String mime) {
    if (mime.equals("image/png")) return b.length >= 8 && Arrays.equals(Arrays.copyOf(b, 8), new byte[]{(byte)137,80,78,71,13,10,26,10});
    if (mime.equals("image/jpeg")) return b.length >= 3 && (b[0]&255)==255 && (b[1]&255)==216 && (b[2]&255)==255;
    return b.length >= 12 && b[0]=='R' && b[1]=='I' && b[2]=='F' && b[3]=='F'
        && b[8]=='W' && b[9]=='E' && b[10]=='B' && b[11]=='P';
  }
  public static Map<String,Object> message(ConversationTurn turn, boolean responses) {
    String role = responses && "system".equals(turn.role()) ? "developer" : turn.role();
    if (turn.images().isEmpty()) return Map.of("role", role, "content", turn.content());
    List<Map<String,Object>> parts = new ArrayList<>();
    parts.add(Map.of("type", responses ? "input_text" : "text", "text", turn.content()));
    for (String url : turn.images()) {
      parts.add(responses ? Map.of("type", "input_image", "image_url", url, "detail", "auto")
          : Map.of("type", "image_url", "image_url", Map.of("url", url)));
    }
    return Map.of("role", role, "content", parts);
  }
}
