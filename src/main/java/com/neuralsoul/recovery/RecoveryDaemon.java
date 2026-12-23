package com.neuralsoul.recovery;

import com.neuralsoul.memory.HashingTextVectorizer;
import com.neuralsoul.memory.MemoryRecord;
import com.neuralsoul.model.Profile;
import com.neuralsoul.service.http.Json;
import java.net.URI;
import java.net.http.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

/** Standalone JVM with no GUI or inference model. Main process must hold owner.lock. */
public final class RecoveryDaemon {
  private RecoveryDaemon() {}
  public static void main(String[] args) {
    try {
      if (args.length != 5) throw new IllegalArgumentException("Expected root, PID, start time, owner UUID, Qdrant port");
      Path root = Path.of(args[0]);
      long pid = Long.parseLong(args[1]);
      Instant started = Instant.parse(args[2]);
      UUID owner = UUID.fromString(args[3]);
      int port = Integer.parseInt(args[4]);
      System.out.println("[Recovery/Daemon] watching PID " + pid);
      var process = ProcessHandle.of(pid);
      if (process.isPresent() && process.get().info().startInstant().map(started::equals).orElse(true))
        process.get().onExit().get();
      // If a new app instance has already acquired ownership, it will recover the journal.
      try (FileChannel channel = FileChannel.open(RecoveryFiles.lock(root), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
           FileLock lock = channel.tryLock()) {
        if (lock == null || !Files.exists(RecoveryFiles.active(root))) return;
        RecoverySnapshot snap = RecoveryFiles.read(RecoveryFiles.active(root));
        if (!owner.equals(snap.owner()) || snap.empty()) return;
        RecoveryFiles.spool(root, snap);
        System.out.println("[Recovery/Daemon] crash checkpoint queued: " + snap.id());
        try { fastIndex(snap, port); }
        catch (Exception unavailable) {
          System.out.println("[Recovery/Daemon] Qdrant unavailable; checkpoint queued for next launch: " + unavailable.getMessage());
        }
      }
    } catch (Exception e) { System.err.println("[Recovery/Daemon] " + e); }
  }

  private static void fastIndex(RecoverySnapshot snap, int port) throws Exception {
    MemoryRecord record = snap.memoryRecord();
    if (record == null) return;
    String collection = "neuralsoul_memory" + (snap.profile() == Profile.NORMAL ? "" : "_" + snap.profile().key());
    URI base = URI.create("http://127.0.0.1:" + port + "/collections/" + collection);
    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    var response = request(client, base, "GET", null);
    if (response.statusCode() == 404) {
      requireOk(request(client, base, "PUT", Json.write(Map.of("vectors", Map.of(
          "size", HashingTextVectorizer.DIMENSIONS, "distance", "Cosine")))));
    } else requireOk(response);
    List<Double> vector = new ArrayList<>();
    for (float v : new HashingTextVectorizer().vectorize(record.text())) vector.add((double)v);
    var point = Map.of("id", record.id(), "vector", vector, "payload", Map.of(
        "id", record.id(), "createdAt", record.createdAt().toString(), "type", record.type(), "text", record.text()));
    requireOk(request(client, URI.create(base + "/points?wait=true"), "PUT",
        Json.write(Map.of("points", List.of(point)))));
    System.out.println("[Recovery/Daemon] Qdrant FAST checkpoint saved: " + record.id());
  }
  private static HttpResponse<String> request(HttpClient client, URI uri, String method, String body) throws Exception {
    return client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3))
        .header("Content-Type", "application/json").method(method, body == null
          ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
        HttpResponse.BodyHandlers.ofString());
  }
  private static void requireOk(HttpResponse<String> r) {
    if (r.statusCode() < 200 || r.statusCode() >= 300) throw new IllegalStateException("Qdrant HTTP " + r.statusCode());
  }
}
