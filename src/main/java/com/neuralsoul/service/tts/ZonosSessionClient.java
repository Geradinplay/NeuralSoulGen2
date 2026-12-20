package com.neuralsoul.service.tts;

import com.neuralsoul.service.api.AudioPlayer;
import com.neuralsoul.service.api.TtsService;
import com.neuralsoul.service.http.Json;
import java.io.*;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One START/APPEND/END/STOP turn, independent command connections and one ordered SSE/PCM stream. */
final class ZonosSessionClient implements TtsService.SpeechSession {
  record Progress(long acceptedRevision, long finishedRevision, long waitingRevision,
                  long receivedSamples, boolean allAudioReceived, long rejectedEoa,
                  String alignmentTruncationCheck) {}
  private final HttpClient http;
  private final URI base;
  private final Map<String, Object> parameters;
  private final AudioPlayer player;
  private final ZonosStreamingPcm converter;
  private final int initialBufferMs;
  private final String id = "neuralsoul-" + UUID.randomUUID();
  private final String trace = TtsTrace.id();
  private final Object lifecycle = new Object(), commands = new Object();
  private final PcmPipe pcm = new PcmPipe();
  private final CompletableFuture<Void> startRequestDone = new CompletableFuture<>();
  private final CompletableFuture<Void> ready = new CompletableFuture<>();
  private final CompletableFuture<Void> terminal = new CompletableFuture<>();
  private final CompletableFuture<Void> playback = new CompletableFuture<>();
  private final CompletableFuture<Void> stopped = new CompletableFuture<>();
  private volatile InputStream events;
  private volatile boolean cancelled, startRequested, playbackStarted, endSent, remoteTerminal, closedNormally;
  private volatile boolean runtimeExited;
  private volatile boolean startDispatched;
  private boolean stopScheduled;
  private volatile long acceptedRevision, sentRevision, finishedRevision, waitingRevision = -1;
  private volatile long samples, nextSequence;
  private volatile long rejectedEoa;
  private volatile String alignmentTruncationCheck = "unavailable";
  private volatile Exception failure;
  private long textBytes;

  ZonosSessionClient(HttpClient http, URI base, Map<String, Object> parameters,
      AudioPlayer player, int initialBufferMs, ZonosStreamingPcm converter) {
    this.http = http; this.base = base; this.parameters = Map.copyOf(parameters);
    this.player = player; this.initialBufferMs = initialBufferMs; this.converter = converter;
  }

  void start() throws Exception {
    synchronized (lifecycle) {
      if (cancelled) throw new CancellationException("TTS session cancelled before START");
      startRequested = true;
    }
    try {
      try {
        check();
        startDispatched = true;
        post("/v2/sessions", Map.of("type", "START", "session_id", id, "lookahead_tokens", 0,
            "timeout_seconds", 120, "parameters", parameters));
      } finally { startRequestDone.complete(null); }
      check();
      HttpResponse<InputStream> response = http.send(HttpRequest.newBuilder(uri(path() + "/events"))
          .header("Accept", "text/event-stream").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
      events = response.body();
      if (response.statusCode() != 200) throw responseError(response.statusCode(), events);
      synchronized (lifecycle) {
        check();
        player.start();
        playbackStarted = true;
        daemon("zonos-pcm", this::play).start();
        daemon("zonos-sse", this::readEvents).start();
      }
      await(ready, 120);
      check();
      TtsTrace.log(trace, "SESSION_STARTED", "session=" + id);
    } catch (Exception e) {
      // If playback never started, its fence still needs to be released for the next turn.
      fail(e);
      if (!playbackStarted) {
        InputStream in = events; // May have arrived after an earlier cancel() saw null.
        if (in != null) try { in.close(); } catch (IOException ignored) {}
        playback.completeExceptionally(e);
      }
      throw e;
    }
  }

  @Override public void append(String text) throws Exception {
    if (text == null || text.isEmpty()) return;
    synchronized (commands) {
      check();
      if (endSent) throw new IllegalStateException("APPEND after END");
      sentRevision = acceptedRevision + 1;
      long expectedBytes = textBytes + text.getBytes(StandardCharsets.UTF_8).length;
      try {
        Map<String, Object> ack = post(path(), Map.of("type", "APPEND", "text", text));
        if (integer(ack, "text_version") != sentRevision || integer(ack, "text_bytes") != expectedBytes)
          throw new IOException("ZONOS3 returned an inconsistent text revision");
        acceptedRevision = sentRevision; textBytes = expectedBytes;
        TtsTrace.log(trace, "SESSION_APPEND", "session=" + id + " revision=" + acceptedRevision + " bytes=" + textBytes);
      } catch (Exception e) { fail(e); throw e; }
    }
  }

  @Override public void finish() throws Exception {
    synchronized (commands) {
      check();
      if (!endSent) {
        endSent = true;
        try { post(path(), Map.of("type", "END")); }
        catch (Exception e) { fail(e); throw e; }
        TtsTrace.log(trace, "SESSION_END_SENT", "session=" + id + " revision=" + acceptedRevision);
      }
    }
    try {
      await(terminal, 600); // SESSION_CLOSED, not tentative EOA or CHUNK_FINISHED
      await(playback, 600); // Includes the final PCM tail and the audio-device finish fence.
    } catch (Exception e) { fail(e); throw e; }
  }

  Progress progress() {
    return new Progress(acceptedRevision, finishedRevision, waitingRevision, samples, closedNormally,
        rejectedEoa, alignmentTruncationCheck);
  }

  private void readEvents() {
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(events, StandardCharsets.UTF_8))) {
      StringBuilder data = new StringBuilder();
      String line;
      while (!cancelled && (line = reader.readLine()) != null) {
        if (line.isEmpty()) {
          if (!data.isEmpty()) {
            handle(Json.object(Json.read(data.toString())));
            data.setLength(0);
            if (remoteTerminal) return;
          }
        } else if (line.startsWith("data:")) {
          String part = line.substring(5);
          if (part.startsWith(" ")) part = part.substring(1);
          if (!data.isEmpty()) data.append('\n');
          data.append(part);
          if (data.length() > 8 * 1024 * 1024) throw new IOException("Oversized ZONOS3 event");
        }
      }
      if (!cancelled && !remoteTerminal) throw new EOFException("ZONOS3 SSE ended without SESSION_CLOSED");
    } catch (Exception e) { if (!cancelled) fail(e); }
  }

  private void handle(Map<String, Object> event) throws Exception {
    if (!id.equals(event.get("session_id"))) return; // Never play a stale/foreign session.
    String type = Json.text(event.get("type"));
    switch (type) {
      case "SESSION_READY" -> ready.complete(null);
      case "AUDIO_CHUNK" -> {
        if (!"f32le".equals(event.get("format")) || integer(event, "sample_rate") != 44100
            || integer(event, "channels") != 1 || integer(event, "sequence") != nextSequence
            || integer(event, "sample_offset") != samples) throw new IOException("Invalid ZONOS3 PCM sequence/format");
        byte[] floats = Base64.getDecoder().decode(Json.text(event.get("audio_base64")));
        if (floats.length % 4 != 0 || integer(event, "sample_count") != floats.length / 4)
          throw new IOException("Invalid ZONOS3 sample count");
        pcm.write(converter.convert(floats));
        samples += floats.length / 4; nextSequence++;
      }
      case "CHUNK_FINISHED", "WAITING_FOR_TEXT" -> {
        long revision = integer(event, "text_version");
        if (revision < acceptedRevision) return;
        if (revision > sentRevision) throw new IOException("Unsubmitted ZONOS3 revision");
        if (integer(event, "audio_sequence_exclusive") != nextSequence || integer(event, "audio_samples") != samples)
          throw new IOException("ZONOS3 completion precedes its audio watermark");
        if (type.equals("CHUNK_FINISHED")) finishedRevision = Math.max(finishedRevision, revision);
        else waitingRevision = revision;
        // These are generation/progress notices, not waveform completion or a reason to send END.
        TtsTrace.log(trace, type, "session=" + id + " revision=" + revision
            + " samples=" + samples + " audioComplete=" + event.get("audio_complete")
            + " pendingFrames=" + event.get("pending_code_frames") + " heldSamples=" + event.get("codec_held_samples"));
      }
      case "EARLY_EOA_REJECTED" -> {
        long revision = integer(event, "text_version");
        if (revision < 0 || revision > sentRevision || !Boolean.FALSE.equals(event.get("audio_complete")))
          throw new IOException("Invalid ZONOS3 early-EOA progress event");
        // Count even older revisions: the terminal counter spans the whole session.
        // This notice is NEVER a reason for END, another START, PCM EOF or playback drain.
        rejectedEoa++;
        TtsTrace.log(trace, type, "session=" + id + " revision=" + revision
            + " count=" + rejectedEoa + " row=" + event.get("generated_row")
            + " readPosition=" + event.get("read_position") + " lastToken=" + event.get("last_content_token"));
      }
      case "SESSION_CLOSED" -> {
        if (!endSent || integer(event, "audio_chunks") != nextSequence || integer(event, "audio_samples") != samples
            || integer(event, "text_version") != acceptedRevision
            || integer(event, "input_text_version") != acceptedRevision || integer(event, "text_bytes") != textBytes)
          throw new IOException("Unexpected ZONOS3 session close");
        long flushes = integer(event, "decoder_flushes");
        if (flushes < 0 || flushes > 1 || (samples > 0 && flushes != 1))
          throw new IOException("ZONOS3 closed without exactly one final audio flush");
        // Optional additive diagnostics: keep the pre-fix native runtime interoperable.
        if (event.containsKey("rejected_eoa") && integer(event, "rejected_eoa") != rejectedEoa)
          throw new IOException("ZONOS3 early-EOA counter mismatch");
        if (event.containsKey("alignment_truncation_check")) {
          String check = Json.text(event.get("alignment_truncation_check"));
          if (!Set.of("enabled", "unavailable").contains(check))
            throw new IOException("Invalid ZONOS3 alignment diagnostic");
          alignmentTruncationCheck = check;
        }
        remoteTerminal = true; closedNormally = true;
        pcm.finish(); terminal.complete(null); stopped.complete(null);
        TtsTrace.log(trace, "SESSION_CLOSED", "session=" + id + " samples=" + samples
            + " appliedRevision=" + event.get("text_version") + " inputRevision=" + event.get("input_text_version")
            + " textBytes=" + event.get("text_bytes") + " reason=" + event.get("reason")
            + " decoderFlushes=" + flushes + " rejectedEoa=" + rejectedEoa
            + " alignmentTruncationCheck=" + alignmentTruncationCheck);
        if (!"enabled".equals(alignmentTruncationCheck))
          TtsTrace.log(trace, "SESSION_ALIGNMENT_UNAVAILABLE", "session=" + id
              + " runtime did not confirm reading-based early-EOA protection; audio delivery is not transcript verification");
      }
      case "SESSION_STOPPED", "SESSION_ERROR" -> {
        remoteTerminal = true; stopped.complete(null);
        TtsTrace.log(trace, type, "session=" + id + " reason=" + event.get("reason")
            + " revision=" + event.get("text_version") + " samples=" + samples);
        fail(new IOException("ZONOS3 " + type + ": " + event.get("reason")));
      }
      default -> { /* GENERATING/CONTEXT_REPLAYED and future additive events do not finish audio. */ }
    }
  }

  private void play() {
    try (TtsTrace.Scope ignored = TtsTrace.with(trace)) {
      player.playPcm(pcm, 44100, 1, initialBufferMs);
      check();
      if (!closedNormally) throw new IOException("PCM ended before SESSION_CLOSED");
      // JavaSoundPlayer uses a thread-local epoch: finish on this SAME producer thread.
      player.finishSpeech();
      playback.complete(null);
    } catch (Exception e) {
      // Complete the producer fence only AFTER any cancellation of its audio epoch.
      // Otherwise a new turn could start before this old producer calls cancelSpeech().
      if (!cancelled) fail(e);
      playback.completeExceptionally(e);
    }
  }

  @Override public void cancel() {
    synchronized (lifecycle) {
      if (cancelled || (closedNormally && playback.isDone() && !playback.isCompletedExceptionally())) return;
      cancelled = true;
      pcm.fail(new IOException("TTS session cancelled"));
      ready.completeExceptionally(new CancellationException("TTS cancelled"));
      terminal.completeExceptionally(new CancellationException("TTS cancelled"));
      player.cancelSpeech();
      InputStream in = events;
      if (in != null) try { in.close(); } catch (IOException ignored) {}
      if (!startRequested) { stopped.complete(null); playback.complete(null); return; }
      if (remoteTerminal || runtimeExited) { stopped.complete(null); return; }
      if (!stopScheduled) {
        stopScheduled = true;
        daemon("zonos-stop", () -> {
          try {
            await(startRequestDone, 50); // Longer than the START request timeout; never race its reservation.
            if (!startDispatched || runtimeExited) { stopped.complete(null); return; }
            post(path(), Map.of("type", "STOP"));
            stopped.complete(null);
            TtsTrace.log(trace, "SESSION_STOPPED", "session=" + id);
          } catch (Exception e) {
            if (runtimeExited) { stopped.complete(null); return; }
            stopped.completeExceptionally(e);
            TtsTrace.log(trace, "SESSION_STOP_FAILED", "session=" + id + " error=" + e.getMessage());
          }
        }).start();
      }
    }
  }

  void awaitStopped() throws Exception {
    if (!runtimeExited) await(stopped, 75);
    try { await(playback, 30); }
    catch (ExecutionException | CancellationException expected) { /* Cancelled old producer has exited. */ }
  }

  /** The service has confirmed its owned process is dead; only the old PCM producer fence remains. */
  void runtimeExited() {
    runtimeExited = true;
    cancel();
    stopped.complete(null);
  }

  private void fail(Exception error) {
    boolean report = false;
    synchronized (lifecycle) {
      if (failure == null && !cancelled && !(error instanceof CancellationException)) {
        failure = error; report = true;
      }
    }
    if (report) TtsTrace.log(trace, "SESSION_FAILURE", "session=" + id
        + " error=" + error.getClass().getSimpleName() + ": " + error.getMessage());
    ready.completeExceptionally(error); terminal.completeExceptionally(error);
    pcm.fail(error instanceof IOException io ? io : new IOException(error));
    cancel();
  }

  private void check() throws Exception {
    if (failure != null) throw failure; // Preserve the real transport/protocol/model error instead of masking it as cancel.
    if (cancelled || Thread.currentThread().isInterrupted()) throw new CancellationException("TTS session cancelled");
  }
  private String path() { return "/v2/sessions/" + id; }
  private URI uri(String path) { return base.resolve(path); }
  private Map<String, Object> post(String path, Map<String, Object> body) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(uri(path)).timeout(java.time.Duration.ofSeconds(40))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8)).build();
    HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
    try (InputStream in = response.body()) {
      if (response.statusCode() != 200 && response.statusCode() != 202) throw responseError(response.statusCode(), in);
      return Json.object(Json.read(new String(in.readNBytes(1024 * 1024), StandardCharsets.UTF_8)));
    }
  }
  private static IOException responseError(int status, InputStream in) throws IOException {
    return new IOException("ZONOS3 HTTP " + status + ": " + new String(in.readNBytes(8192), StandardCharsets.UTF_8));
  }
  private static long integer(Map<String, Object> object, String key) throws IOException {
    try { return ((BigDecimal) object.get(key)).longValueExact(); }
    catch (RuntimeException e) { throw new IOException("Invalid ZONOS3 integer: " + key, e); }
  }
  private static void await(CompletableFuture<Void> future, long seconds) throws Exception {
    try { future.get(seconds, TimeUnit.SECONDS); }
    catch (ExecutionException e) {
      if (e.getCause() instanceof CancellationException cancelled) throw cancelled;
      throw e;
    }
  }
  private static Thread daemon(String name, Runnable body) {
    Thread thread = new Thread(body, name); thread.setDaemon(true); return thread;
  }

  /** Bounded PCM16 handoff. Backpressure is memory-bounded; failures are never mistaken for normal EOF. */
  private static final class PcmPipe extends InputStream {
    private final Deque<byte[]> queue = new ArrayDeque<>();
    private byte[] current;
    private int offset;
    private boolean finished, closed;
    private IOException failure;
    synchronized void write(byte[] bytes) throws IOException, InterruptedException {
      for (int p = 0; p < bytes.length; p += 8192) {
        while (queue.size() >= 32 && !closed && failure == null) wait();
        if (closed || failure != null) throw failure == null ? new IOException("PCM pipe closed") : failure;
        queue.add(Arrays.copyOfRange(bytes, p, Math.min(bytes.length, p + 8192))); notifyAll();
      }
    }
    synchronized void finish() { finished = true; notifyAll(); }
    synchronized void fail(IOException error) { failure = error; queue.clear(); notifyAll(); }
    @Override public synchronized int read(byte[] bytes, int at, int length) throws IOException {
      Objects.checkFromIndexSize(at, length, bytes.length);
      if (length == 0) return 0;
      for (;;) {
        if (failure != null) throw failure;
        if (closed) throw new IOException("PCM pipe closed");
        if (current != null && offset < current.length) {
          int n = Math.min(length, current.length - offset);
          System.arraycopy(current, offset, bytes, at, n); offset += n; return n;
        }
        current = queue.poll(); offset = 0; notifyAll();
        if (current != null) continue;
        if (finished) return -1;
        try { wait(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("PCM interrupted", e); }
      }
    }
    @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : one[0] & 255; }
    @Override public synchronized void close() { closed = true; queue.clear(); notifyAll(); }
  }
}
