package com.neuralsoul.service.tts;

import static org.junit.jupiter.api.Assertions.*;
import com.neuralsoul.config.SpeechGenerationSettingsStore;
import com.neuralsoul.service.api.TtsService;
import com.neuralsoul.service.http.Json;
import java.io.OutputStream;
import java.io.ByteArrayInputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.*;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/** Explicit opt-in: loads installed real weights, but never writes models or user settings. */
@EnabledIfSystemProperty(named = "zonos.native", matches = "true")
@Timeout(900)
final class ZonosNativeIntegrationTest {
  @TempDir Path config;

  @Test void realRuntimeRevisionTailStopAndAutomaticQueueEnd() throws Exception {
    String backend = System.getProperty("zonos.backend", "CUDA");
    SpeechGenerationSettingsStore store = isolatedSettings(backend);
    Zonos3TtsService service = new Zonos3TtsService(store, List::of);
    try {
      service.start();
      long pid = service.ownedPid();
      ZonosSessionClientTest.Player player = new ZonosSessionClientTest.Player();
      try (TtsService.SpeechSession turn = service.openSpeechSession(player)) {
        ZonosSessionClient session = (ZonosSessionClient) turn;
        turn.append("Привет, это проверка непрерывной речи.");
        waitForRevision(session, 1);
        assertFalse(session.progress().allAudioReceived());
        turn.append(" А это продолжение того же ответа.");
        waitForRevision(session, 2);
        long beforeEnd = session.progress().receivedSamples();
        turn.finish();
        assertTrue(session.progress().receivedSamples() > beforeEnd, "END must deliver residual audio");
        assertEquals(session.progress().receivedSamples() * 2, player.bytes.size());
        assertEquals(1, player.finishes.get());
        if (Boolean.getBoolean("zonos.requireAlignment"))
          assertEquals("enabled", session.progress().alignmentTruncationCheck());
        System.out.println("NATIVE_INTEGRATION backend=" + backend + " samples="
            + session.progress().receivedSamples() + " endTail=" + (session.progress().receivedSamples() - beforeEnd));
      }
      ZonosSessionClient cancelled = (ZonosSessionClient) service.openSpeechSession(new ZonosSessionClientTest.Player());
      cancelled.append("Этот ответ будет отменён.");
      cancelled.cancel(); cancelled.awaitStopped();
      assertFalse(cancelled.progress().allAudioReceived());
      ZonosSessionClientTest.Player next = new ZonosSessionClientTest.Player();
      try (StreamingSpeechQueue queue = new StreamingSpeechQueue(service, next, store.load().common())) {
        queue.accept("Новый ответ после отмены. ");
        queue.accept("Проверка завершена.");
        queue.await(); // Application lifecycle sends END, not an LLM command.
      }
      assertEquals(1, next.finishes.get());
      assertTrue(next.bytes.size() > 0);
      assertEquals(pid, service.ownedPid(), "Weights must stay loaded across turns");
    } finally { service.stop(); }
  }

  @Test @EnabledIfSystemProperty(named = "zonos.truncation", matches = "true")
  void applicationQueueSavesThePreviouslyTruncatedReplyForIndependentTranscription() throws Exception {
    String backend = System.getProperty("zonos.backend", "CUDA");
    SpeechGenerationSettingsStore store = isolatedSettings(backend);
    Zonos3TtsService service = new Zonos3TtsService(store, List::of);
    ZonosSessionClientTest.Player player = new ZonosSessionClientTest.Player();
    String text = "Мда… ну и денёк. Э-э… сейчас, секунду… Кажется, всё работает. Хотя… хм, давай проверим ещё раз: раз… два… три… Вот теперь точно.";
    try {
      service.start();
      try (StreamingSpeechQueue queue = new StreamingSpeechQueue(service, player, store.load().common())) {
        queue.accept(text.substring(0, 38));
        Thread.sleep(50); queue.accept(text.substring(38, 67));
        Thread.sleep(115); queue.accept(text.substring(67, 100));
        Thread.sleep(596); queue.accept(text.substring(100));
        queue.await(); // END is automatic, not sent by the test in response to an SSE notice.
      }
      assertEquals(1, player.finishes.get()); assertEquals(0, player.cancels.get());
      assertTrue(player.bytes.size() > 0);
      String capture = System.getProperty("zonos.captureDir", "");
      if (!capture.isBlank()) {
        Path directory = Path.of(capture).toAbsolutePath(); Files.createDirectories(directory);
        Path wav = directory.resolve("java-reply-" + backend.toLowerCase(java.util.Locale.ROOT) + ".wav");
        byte[] pcm = player.bytes.toByteArray();
        try (AudioInputStream audio = new AudioInputStream(new ByteArrayInputStream(pcm),
            new AudioFormat(44100, 16, 1, true, false), pcm.length / 2)) {
          AudioSystem.write(audio, AudioFileFormat.Type.WAVE, wav.toFile());
        }
        Files.writeString(wav.resolveSibling(wav.getFileName() + ".expected.txt"), text);
        System.out.println("JAVA_SPOKEN_TAIL_CAPTURE " + wav + " samples=" + pcm.length / 2
            + " (requires independent transcript check, not merely successful SESSION_CLOSED)");
      }
    } finally { service.stop(); }
  }

  private SpeechGenerationSettingsStore isolatedSettings(String backend) throws Exception {
    int port;
    try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
    Properties settings = new Properties();
    settings.setProperty("common.enabled", "true");
    settings.setProperty("common.text-input", "incremental");
    settings.setProperty("engine.cosy.backend", backend);
    settings.setProperty("engine.cosy.http-port", Integer.toString(port));
    settings.setProperty("engine.cosy.chunk-tokens", "600");
    settings.setProperty("engine.cosy.temperature", "0.5");
    settings.setProperty("engine.cosy.speed", "17.964924787909027");
    settings.setProperty("common.max-chunk-chars", "500");
    String executable = System.getProperty("zonos.runtime", "");
    if (!executable.isBlank()) settings.setProperty("engine.cosy.executable", executable);
    try (OutputStream out = Files.newOutputStream(config.resolve("tts-generation.properties"))) {
      settings.store(out, "Isolated native integration test");
    }
    return new SpeechGenerationSettingsStore(config);
  }

  @Test @EnabledIfSystemProperty(named = "zonos.pci", matches = ".+")
  void vulkanSelectionUsesPhysicalGpuEvenWhenNativeAndWindowsIndicesDiffer() throws Exception {
    SpeechGenerationSettingsStore store = isolatedSettings("VULKAN");
    TtsDevice physical = new TtsDevice(0, "Integration GPU", "NVIDIA", 0, true, "", System.getProperty("zonos.pci"));
    Zonos3TtsService service = new Zonos3TtsService(store, () -> List.of(physical));
    try {
      service.start();
      var settings = store.load().cosy();
      URI uri = URI.create("http://" + settings.host() + ":" + settings.httpPort() + "/v2/capabilities");
      var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode());
      var caps = Json.object(Json.read(response.body()));
      var actual = Json.object(Json.object(caps.get("compute")).get("backbone"));
      assertEquals("vulkan", actual.get("backend"));
      assertEquals(Zonos3TtsService.vulkanDeviceSelector(physical, 0), actual.get("pci_id"));
      ZonosSessionClientTest.Player player = new ZonosSessionClientTest.Player();
      try (TtsService.SpeechSession turn = service.openSpeechSession(player)) {
        turn.append("Выбрана нужная видеокарта."); turn.finish();
      }
      assertEquals(1, player.finishes.get());
      System.out.println("JAVA_VULKAN_PHYSICAL_SELECTION pci=" + actual.get("pci_id")
          + " gpu=" + actual.get("description"));
    } finally { service.stop(); }
  }

  @Test void runtimeRestartAfterCancellingAnActiveTurnDoesNotKeepAFailedStopFence() throws Exception {
    String backend = System.getProperty("zonos.backend", "CUDA");
    SpeechGenerationSettingsStore store = isolatedSettings(backend);
    Zonos3TtsService service = new Zonos3TtsService(store, List::of);
    try {
      service.start(); long previousPid = service.ownedPid();
      TtsService.SpeechSession obsolete = service.openSpeechSession(new ZonosSessionClientTest.Player());
      obsolete.append("Этот ответ прерывается перезапуском runtime.");
      service.stop(); service.start();
      ZonosSessionClientTest.Player next = new ZonosSessionClientTest.Player();
      try (TtsService.SpeechSession turn = service.openSpeechSession(next)) {
        turn.append("Ответ после перезапуска."); turn.finish();
      }
      assertEquals(1, next.finishes.get()); assertEquals(0, next.cancels.get());
      assertTrue(next.bytes.size() > 0);
      System.out.println("NATIVE_RESTART backend=" + backend + " oldPid=" + previousPid + " newPid=" + service.ownedPid());
    } finally { service.stop(); }
  }

  private static void waitForRevision(ZonosSessionClient session, long revision) throws Exception {
    long deadline = System.nanoTime() + Duration.ofMinutes(5).toNanos();
    while (session.progress().finishedRevision() < revision && System.nanoTime() < deadline) Thread.sleep(25);
    assertEquals(revision, session.progress().finishedRevision());
  }
}
