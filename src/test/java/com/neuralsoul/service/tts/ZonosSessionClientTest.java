package com.neuralsoul.service.tts;

import static org.junit.jupiter.api.Assertions.*;
import com.neuralsoul.config.SpeechGenerationSettingsStore;
import com.neuralsoul.service.api.AudioPlayer;
import com.neuralsoul.service.http.Json;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
final class ZonosSessionClientTest {
  static final class Player implements AudioPlayer {
    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    final AtomicInteger finishes = new AtomicInteger(), cancels = new AtomicInteger();
    volatile String playbackThread, finishThread;
    public void start() {}
    public void stop() {}
    public boolean isRunning() { return true; }
    public void play(byte[] wav) { fail("Session must not collect a complete WAV"); }
    public void playPcm(InputStream in, int rate, int channels, int buffer) throws Exception {
      assertEquals(44100, rate); assertEquals(1, channels);
      playbackThread = Thread.currentThread().getName();
      try (in) { in.transferTo(bytes); }
    }
    public void finishSpeech() { finishThread = Thread.currentThread().getName(); finishes.incrementAndGet(); }
    public void cancelSpeech() { cancels.incrementAndGet(); }
  }

  static final class Runtime implements AutoCloseable {
    final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    final ExecutorService executor = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
    final BlockingQueue<Map<String, Object>> events = new LinkedBlockingQueue<>();
    final List<String> text = new CopyOnWriteArrayList<>();
    final AtomicInteger starts = new AtomicInteger(), ends = new AtomicInteger(), stops = new AtomicInteger();
    final CountDownLatch startReached = new CountDownLatch(1), releaseStart = new CountDownLatch(1), stopped = new CountDownLatch(1);
    volatile String id;
    volatile boolean delayStart, badSequence, abruptEof, badClose, unappliedText;
    volatile boolean earlyEoa, guardMetadata, badEoaCounter;
    int flushes = 1;
    long version, textBytes, sequence, samples, rejectedEoa;
    Runtime() throws IOException {
      server.setExecutor(executor); server.createContext("/v2/sessions", this::request); server.start();
    }
    URI base() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }
    void request(HttpExchange exchange) throws IOException {
      try {
        if (exchange.getRequestMethod().equals("GET")) {
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream"); exchange.sendResponseHeaders(200, 0);
          try (OutputStream out = exchange.getResponseBody()) {
            send(out, event("SESSION_READY"));
            for (;;) {
              Map<String, Object> event = events.take();
              if (event.get("type").equals("TEST_EOF")) return;
              send(out, event);
              if (Set.of("SESSION_CLOSED", "SESSION_STOPPED").contains(event.get("type"))) return;
            }
          }
        }
        Map<String, Object> body = Json.object(Json.read(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        String type = Json.text(body.get("type"));
        if (type.equals("START")) {
          starts.incrementAndGet(); id = Json.text(body.get("session_id"));
          assertEquals(0, ((Number) body.get("lookahead_tokens")).intValue());
          startReached.countDown(); if (delayStart) assertTrue(releaseStart.await(10, TimeUnit.SECONDS));
          respond(exchange, 202, Map.of("type", "START_ACCEPTED"));
        } else if (type.equals("APPEND")) {
          String fragment = Json.text(body.get("text")); text.add(fragment); version++;
          textBytes += fragment.getBytes(StandardCharsets.UTF_8).length;
          if (earlyEoa) rejectEoa();
          audio(.25f, -.25f);
          Map<String, Object> done = event("CHUNK_FINISHED");
          done.put("audio_complete", false); done.put("completion_scope", "text_revision"); events.add(done);
          events.add(event("WAITING_FOR_TEXT"));
          if (abruptEof) events.add(event("TEST_EOF"));
          respond(exchange, 200, Map.of("type", "TEXT_ACCEPTED", "text_version", version, "text_bytes", textBytes));
        } else if (type.equals("END")) {
          ends.incrementAndGet();
          if (earlyEoa) rejectEoa(); // Progress after END must still not close PCM or finish playback.
          audio(.5f);
          Map<String, Object> close = event("SESSION_CLOSED");
          close.put("text_version", unappliedText ? version - 1 : version);
          close.put("input_text_version", version); close.put("text_bytes", textBytes);
          close.put("decoder_flushes", flushes);
          if (guardMetadata) {
            close.put("rejected_eoa", badEoaCounter ? rejectedEoa + 1 : rejectedEoa);
            close.put("alignment_truncation_check", "enabled");
          }
          close.put("audio_chunks", sequence); close.put("audio_samples", badClose ? samples + 1 : samples); events.add(close);
          respond(exchange, 200, Map.of("type", "END_ACCEPTED"));
        } else if (type.equals("STOP")) {
          stops.incrementAndGet(); stopped.countDown(); events.offer(event("SESSION_STOPPED"));
          respond(exchange, 200, Map.of("type", "SESSION_STOPPED"));
        } else throw new IOException("Unexpected command " + type);
      } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
      finally { exchange.close(); }
    }
    Map<String, Object> event(String type) {
      Map<String, Object> e = new LinkedHashMap<>();
      e.put("type", type); e.put("session_id", id); e.put("text_version", version);
      e.put("audio_sequence_exclusive", sequence); e.put("audio_samples", samples); return e;
    }
    void audio(float... values) {
      ByteBuffer data = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
      for (float value : values) data.putFloat(value);
      Map<String, Object> e = event("AUDIO_CHUNK");
      e.put("format", "f32le"); e.put("sample_rate", 44100); e.put("channels", 1);
      e.put("sequence", badSequence ? 99 : sequence); e.put("sample_offset", samples);
      e.put("sample_count", values.length); e.put("audio_base64", Base64.getEncoder().encodeToString(data.array()));
      sequence++; samples += values.length; events.add(e);
    }
    void rejectEoa() {
      rejectedEoa++;
      Map<String, Object> event = event("EARLY_EOA_REJECTED");
      event.put("audio_complete", false); event.put("generated_row", 50);
      event.put("read_position", 20); event.put("last_content_token", 60);
      events.add(event);
    }
    static void send(OutputStream out, Map<String, Object> e) throws IOException {
      out.write(("data: " + Json.write(e) + "\n\n").getBytes(StandardCharsets.UTF_8)); out.flush();
    }
    static void respond(HttpExchange exchange, int status, Map<String, Object> body) throws IOException {
      byte[] data = Json.write(body).getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(status, data.length); exchange.getResponseBody().write(data);
    }
    @Override public void close() { releaseStart.countDown(); server.stop(0); executor.shutdownNow(); }
  }

  static ZonosSessionClient client(Runtime runtime, Player player) {
    return new ZonosSessionClient(HttpClient.newHttpClient(), runtime.base(), Map.of("language", "ru"),
        player, 0, new ZonosStreamingPcm(SpeechGenerationSettingsStore.Cosy.defaults()));
  }

  @Test void oneSessionKeepsSpacesAndReceivesEndTailWithoutFlushingOnRevision() throws Exception {
    try (Runtime runtime = new Runtime()) {
      Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Привет."); session.append(" Мир!");
        assertEquals(0, runtime.ends.get());
        session.finish(); session.finish();
        assertEquals(List.of("Привет.", " Мир!"), runtime.text);
        assertEquals(1, runtime.starts.get()); assertEquals(1, runtime.ends.get());
        assertEquals(0, runtime.stops.get());
        assertEquals(10, player.bytes.size()); // two APPEND pairs plus the END-only sample
        assertEquals(1, player.finishes.get());
        assertEquals(player.playbackThread, player.finishThread);
        assertEquals(2, session.progress().acceptedRevision());
        assertEquals(2, session.progress().finishedRevision());
        assertTrue(session.progress().allAudioReceived());
        assertEquals("unavailable", session.progress().alignmentTruncationCheck(), "Old runtime stays compatible");
      }
      assertEquals(0, player.cancels.get(), "Closing a successful turn must not cancel the next one");
    }
  }

  @Test void cancelSendsStopNotEndAndJoinsOldProducer() throws Exception {
    try (Runtime runtime = new Runtime()) {
      Player player = new Player(); ZonosSessionClient session = client(runtime, player);
      session.start(); session.append("Текст"); session.cancel(); session.cancel(); session.awaitStopped();
      assertEquals(1, runtime.stops.get()); assertEquals(0, runtime.ends.get());
      assertEquals(0, player.finishes.get()); assertFalse(session.progress().allAudioReceived());
    }
  }

  @Test void cancellationDuringSlowStartCannotLeaveAnOrphanSession() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.delayStart = true;
      ZonosSessionClient session = client(runtime, new Player());
      ExecutorService worker = Executors.newSingleThreadExecutor();
      try {
        Future<?> start = worker.submit(() -> { assertThrows(Exception.class, session::start); });
        assertTrue(runtime.startReached.await(3, TimeUnit.SECONDS));
        session.cancel(); runtime.releaseStart.countDown(); start.get(5, TimeUnit.SECONDS);
        session.awaitStopped();
        assertEquals(1, runtime.stops.get()); assertEquals(0, runtime.ends.get());
      } finally { worker.shutdownNow(); }
    }
  }

  @Test void malformedSequenceFailsInsteadOfPretendingPlaybackFinished() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.badSequence = true; Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Текст");
        assertThrows(Exception.class, session::finish);
        assertEquals(0, player.finishes.get());
        session.awaitStopped();
      }
    }
  }

  @Test void eofWithoutTerminalEventIsAnError() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.abruptEof = true; Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Текст");
        // The error can arrive before or during END; neither path may finish audible playback.
        Throwable error = assertThrows(Exception.class, session::finish);
        while (error.getCause() != null) error = error.getCause();
        assertInstanceOf(EOFException.class, error, "Unexpected EOF must not be hidden as ordinary user cancellation");
        assertEquals(0, player.finishes.get());
        session.awaitStopped();
      }
    }
  }

  @Test void foreignAudioAndStaleRevisionCannotFinishOrCorruptCurrentTurn() throws Exception {
    try (Runtime runtime = new Runtime()) {
      Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Первая часть.");
        Map<String, Object> foreign = runtime.event("AUDIO_CHUNK");
        foreign.put("session_id", "obsolete-session"); // Deliberately lacks PCM fields.
        runtime.events.add(foreign);
        Map<String, Object> stale = runtime.event("CHUNK_FINISHED");
        stale.put("text_version", 0); stale.put("audio_samples", -1);
        runtime.events.add(stale);
        session.append(" Продолжение."); session.finish();
        assertEquals(10, player.bytes.size());
        assertEquals(1, player.finishes.get());
        assertEquals(1, runtime.ends.get());
      }
    }
  }

  @Test void incorrectEndWatermarkCannotDeclareCompleteAudio() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.badClose = true; Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Текст");
        assertThrows(Exception.class, session::finish);
        session.awaitStopped();
        assertFalse(session.progress().allAudioReceived());
        assertEquals(0, player.finishes.get());
      }
    }
  }

  @Test void acceptedButUnappliedTextCannotBeReportedAsSuccessfulCompletion() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.unappliedText = true; Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Первая часть."); session.append(" Продолжение.");
        assertThrows(Exception.class, session::finish);
        session.awaitStopped();
        assertFalse(session.progress().allAudioReceived());
        assertEquals(0, player.finishes.get());
      }
    }
  }

  @Test void rejectedEoaBeforeAndAfterEndRemainsProgressUntilTheActualTailCloses() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.earlyEoa = true; runtime.guardMetadata = true;
      Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Хотя… хм, давай проверим ещё раз.");
        assertEquals(0, runtime.ends.get()); assertEquals(0, player.finishes.get());
        session.finish();
        assertEquals(1, runtime.starts.get()); assertEquals(1, runtime.ends.get()); assertEquals(0, runtime.stops.get());
        assertEquals(2, session.progress().rejectedEoa());
        assertEquals("enabled", session.progress().alignmentTruncationCheck());
        assertEquals(6, player.bytes.size()); assertEquals(1, player.finishes.get());
        assertTrue(session.progress().allAudioReceived());
      }
    }
  }

  @Test void inconsistentEarlyEoaTerminalCounterIsAnErrorNotSuccessfulPlayback() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.guardMetadata = true; runtime.badEoaCounter = true;
      Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Текст");
        assertThrows(Exception.class, session::finish); session.awaitStopped();
        assertFalse(session.progress().allAudioReceived()); assertEquals(0, player.finishes.get());
      }
    }
  }

  @Test void multipleCodecFlushesCannotBeAcceptedAsOneContinuousSession() throws Exception {
    try (Runtime runtime = new Runtime()) {
      runtime.flushes = 2; Player player = new Player();
      try (ZonosSessionClient session = client(runtime, player)) {
        session.start(); session.append("Текст");
        assertThrows(Exception.class, session::finish); session.awaitStopped();
        assertFalse(session.progress().allAudioReceived()); assertEquals(0, player.finishes.get());
      }
    }
  }

  @Test void confirmedRuntimeExitJoinsOldPcmWithoutPostingStopToAReplacementProcess() throws Exception {
    try (Runtime runtime = new Runtime()) {
      Player player = new Player();
      ZonosSessionClient session = client(runtime, player);
      session.start(); session.append("Ответ до перезапуска.");
      session.runtimeExited(); session.awaitStopped();
      assertEquals(0, runtime.stops.get()); assertEquals(0, runtime.ends.get());
      assertEquals(0, player.finishes.get()); assertEquals(1, player.cancels.get());
      assertFalse(session.progress().allAudioReceived());
    }
  }
}
