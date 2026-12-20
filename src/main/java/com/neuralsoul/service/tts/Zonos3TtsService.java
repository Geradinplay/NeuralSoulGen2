package com.neuralsoul.service.tts;

import com.neuralsoul.config.SpeechGenerationSettingsStore;
import com.neuralsoul.config.SpeechGenerationSettingsStore.Settings;
import com.neuralsoul.service.api.AudioPlayer;
import com.neuralsoul.service.api.TtsService;
import com.neuralsoul.service.http.Json;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Persistent local ZONOS3-Mini server used as NeuralSoul's native TTS runtime. */
public final class Zonos3TtsService implements TtsService {
  private final SpeechGenerationSettingsStore store;
  private final Supplier<List<TtsDevice>> hardware;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  private final Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
  private volatile Process process;
  private volatile boolean ready;
  private volatile InputStream activeStream;
  private final Object sessionLock = new Object();
  private volatile ZonosSessionClient activeSession;

  public Zonos3TtsService(SpeechGenerationSettingsStore store,
      Supplier<List<TtsDevice>> hardware) {
    this.store = Objects.requireNonNull(store);
    this.hardware = hardware == null ? List::of : hardware;
  }

  public long ownedPid() {
    Process p = process;
    return p != null && p.isAlive() ? p.pid() : -1L;
  }

  @Override public synchronized void start() throws Exception {
    if (isRunning()) return;
    Settings s = store.load();
    if (!s.common().enabled()) throw new IllegalStateException("ZONOS3 отключён в настройках генерации речи");
    var f = s.cosy(); // Retained settings record; UI migration is intentionally separate.
    Path backbone = resolve(f.modelPath());
    Path modelDir = backbone.getParent();
    Path zac = modelDir.resolve("zac-keep2.gguf");
    Path spk = modelDir.resolve("spk-encoder.gguf");
    Path steer = modelDir.resolve("steer.gguf");
    List<TtsDevice> devices = hardware.get();
    TtsDevice selected = devices.stream()
        .filter(d -> d.enabled() && ("VULKAN".equalsIgnoreCase(f.backend())
            ? !"CPU".equalsIgnoreCase(d.vendor()) : "NVIDIA".equalsIgnoreCase(d.vendor())))
        .filter(d -> "AUTO".equalsIgnoreCase(f.backend()) || d.index() == f.deviceIndex())
        .max(Comparator.comparingLong(TtsDevice::vramBytes)).orElse(null);
    boolean cpu = "CPU".equalsIgnoreCase(f.backend())
        || ("AUTO".equalsIgnoreCase(f.backend()) && selected == null);
    String backend = cpu ? "cpu" : "VULKAN".equalsIgnoreCase(f.backend()) ? "vulkan" : "cuda";
    Path exe = executableForBackend(resolve(f.executablePath()), backend);
    require(exe, "ZONOS3 runtime"); require(backbone, "backbone"); require(zac, "ZAC decoder");
    String nativeDevice = "vulkan".equals(backend) ? vulkanDeviceSelector(selected, f.deviceIndex()) : "0";
    List<String> cmd = new ArrayList<>(List.of(exe.toString(), backbone.toString(),
        "--zac", zac.toString(), "--host", f.host(), "--port", Integer.toString(f.httpPort()),
        "--batch", "1", "--max", Integer.toString(f.chunkTokens())));
    if (Files.isRegularFile(spk)) Collections.addAll(cmd, "--spk-encoder", spk.toString());
    if (Files.isRegularFile(steer)) Collections.addAll(cmd, "--steer", steer.toString());
    Collections.addAll(cmd, "--backend", backend, "--device", nativeDevice, "--zac-threads", "1");
    TtsTrace.log("RUNTIME_START", "exe=" + exe + " backend=" + backend + " nativeDevice=" + nativeDevice
        + " selected=" + (selected == null ? "native index / CPU" : selected.name()));

    Files.createDirectories(root.resolve("logs"));
    ProcessBuilder pb = new ProcessBuilder(cmd).directory(exe.getParent().toFile());
    pb.redirectErrorStream(true);
    pb.redirectOutput(ProcessBuilder.Redirect.appendTo(root.resolve("logs/tts-zonos3.log").toFile()));
    if (cpu) {
      pb.environment().put("CUDA_VISIBLE_DEVICES", "-1");
      pb.environment().put("GGML_DISABLE_VULKAN", "1");
    } else if ("VULKAN".equalsIgnoreCase(f.backend())) {
      pb.environment().put("CUDA_VISIBLE_DEVICES", "-1");
      pb.environment().remove("GGML_VK_VISIBLE_DEVICES");
      pb.environment().remove("GGML_DISABLE_VULKAN");
    } else {
      String selector = selected != null && selected.uuid().matches("(?i)GPU-[0-9a-f-]{8,}")
          ? selected.uuid() : Integer.toString(f.deviceIndex());
      pb.environment().put("CUDA_VISIBLE_DEVICES", selector);
      pb.environment().put("GGML_DISABLE_VULKAN", "1");
    }
    process = pb.start();
    for (int i = 0; i < 240; i++) {
      if (!process.isAlive()) throw new IOException("ZONOS3 завершился при запуске; смотри logs/tts-zonos3.log");
      if (health(f.host(), f.httpPort())) { ready = true; return; }
      Thread.sleep(500);
    }
    stop();
    throw new IOException("ZONOS3 не открыл HTTP-порт за 120 секунд");
  }

  @Override public boolean isRunning() {
    Process p = process;
    return ready && p != null && p.isAlive();
  }

  @Override public synchronized void stop() {
    ready = false;
    ZonosSessionClient retiring = activeSession;
    cancelSpeech();
    Process p = process; process = null;
    if (p != null) {
      p.destroy();
      try {
        if (!p.waitFor(2, TimeUnit.SECONDS)) {
          p.destroyForcibly(); p.waitFor(5, TimeUnit.SECONDS);
        }
      }
      catch (InterruptedException e) { p.destroyForcibly(); Thread.currentThread().interrupt(); }
      // A STOP transport error from the killed OLD runtime must not poison opening
      // a session after restart. Still retain/join its playback fence in openSpeechSession.
      if (!p.isAlive() && retiring != null) retiring.runtimeExited();
    }
  }

  @Override public void cancelSpeech() {
    ZonosSessionClient current = activeSession;
    if (current != null) current.cancel();
    InputStream in = activeStream;
    if (in != null) try { in.close(); } catch (IOException ignored) {}
  }

  @Override public boolean supportsSpeechSessions() { return true; }

  @Override public SpeechSession openSpeechSession(AudioPlayer player) throws Exception {
    synchronized (sessionLock) {
      Process owner = process;
      if (!ready || owner == null || !owner.isAlive()) throw new IllegalStateException("ZONOS3 не подключён");
      ZonosSessionClient previous = activeSession;
      if (previous != null) {
        previous.cancel();
        previous.awaitStopped(); // Do not let an obsolete PCM producer cancel a newer turn.
      }
      Settings settings = store.load();
      var f = settings.cosy();
      Path embedding = f.voicePromptPath().isBlank()
          ? root.resolve("model/tts/zonos3/voices/russian-voice-averaged.embedding.npy") : resolve(f.voicePromptPath());
      require(embedding, "speaker embedding");
      Map<String, Object> parameters = new LinkedHashMap<>();
      parameters.put("language", "ru");
      parameters.put("speaker_embedding_base64", Base64.getEncoder().encodeToString(Files.readAllBytes(embedding)));
      parameters.put("temperature", f.temperature()); parameters.put("top_p", f.topP());
      parameters.put("topk", f.topK()); parameters.put("min_p", f.minP());
      parameters.put("repetition_window", f.repetitionWindow()); parameters.put("repetition_penalty", f.repetitionPenalty());
      parameters.put("max_tokens", f.chunkTokens()); parameters.put("condition_values", Map.of("speaking_rate", f.speed()));
      parameters.put("silence_prefill_frames", f.silencePrefillFrames()); parameters.put("seed", f.seed());
      if (!f.emotion().isBlank() && f.emotionDose() > 0) {
        parameters.put("controls", Map.of("emotions." + f.emotion(), f.emotionDose()));
        TtsTrace.log("SESSION_EMOTION", "scope=whole_reply emotion=" + f.emotion() + " dose=" + f.emotionDose());
      }
      ZonosSessionClient session = new ZonosSessionClient(http,
          URI.create("http://" + f.host() + ":" + f.httpPort()), parameters, player,
          settings.common().playbackStartBufferMs(), new ZonosStreamingPcm(f));
      synchronized (this) {
        if (!ready || process != owner || !owner.isAlive())
          throw new java.util.concurrent.CancellationException("ZONOS3 был остановлен во время открытия сессии");
        activeSession = session; // Publish atomically with stop's owned-process snapshot, before START.
      }
      session.start();
      return session;
    }
  }

  @Override public byte[] convertTextToSpeech(String text) throws Exception {
    if (!isRunning()) throw new IllegalStateException("ZONOS3 не подключён");
    if (text == null || text.isBlank()) throw new IllegalArgumentException("Нет текста для TTS");
    Settings s = store.load();
    var f = s.cosy();
    Path embedding = f.voicePromptPath().isBlank()
        ? root.resolve("model/tts/zonos3/voices/russian-voice-averaged.embedding.npy")
        : resolve(f.voicePromptPath());
    require(embedding, "speaker embedding");
    Map<String,Object> body = new LinkedHashMap<>();
    body.put("text", text);
    body.put("language", "ru");
    body.put("speaker_mode", "embedding");
    body.put("speaker_embedding_base64", Base64.getEncoder().encodeToString(Files.readAllBytes(embedding)));
    body.put("speaker_embedding_name", embedding.getFileName().toString());
    body.put("temperature", f.temperature());
    body.put("top_p", f.topP());
    body.put("topk", f.topK());
    body.put("min_p", f.minP());
    body.put("repetition_window", f.repetitionWindow());
    body.put("repetition_penalty", f.repetitionPenalty());
    body.put("max_tokens", f.chunkTokens());
    body.put("condition_values", Map.of("speaking_rate", f.speed()));
    body.put("silence_prefill_frames", f.silencePrefillFrames());
    body.put("seed", f.seed());
    if (!f.emotion().isBlank() && f.emotionDose() > 0) {
      int start = emotionStart(text);
      if (start < text.length()) {
        body.put("control_spans", List.of(Map.of(
            "start", start, "end", text.length(),
            "controls", Map.of("emotions." + f.emotion(), f.emotionDose()))));
        body.put("control_span_follow", "reading");
      } else {
        TtsTrace.log("ZONOS_EMOTION_SKIPPED", "reason=no-text-after-first-sentence chars=" + text.length());
      }
    }
    body.put("stream", false);
    body.put("format", "wav");
    body.put("short_text", "auto");
    byte[] payload = Json.write(body).getBytes(StandardCharsets.UTF_8);
    URI uri = URI.create("http://" + f.host() + ":" + f.httpPort() + "/v2/generate");
    HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(10))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofByteArray(payload)).build();
    HttpResponse<InputStream> response = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
    activeStream = response.body();
    try (InputStream in = response.body()) {
      byte[] bytes = in.readAllBytes();
      if (response.statusCode() != 200)
        throw new IOException("ZONOS3 HTTP " + response.statusCode() + ": " + new String(bytes, StandardCharsets.UTF_8));
      if (bytes.length < 44 || !"RIFF".equals(new String(bytes, 0, 4, StandardCharsets.US_ASCII)))
        throw new IOException("ZONOS3 вернул некорректный WAV");
      return f.volumeLeveling() ? ZonosWavLeveler.balance(bytes, f.levelTargetDb(),
          f.levelAttackMs(), f.levelMinGain(), f.levelMaxGain(), f.levelSmoothingMs()) : bytes;
    } finally { activeStream = null; }
  }

  @Override public void speak(String text, AudioPlayer player) throws Exception {
    if (text == null || text.isBlank()) throw new IllegalArgumentException("Нет текста для TTS");
    try (SpeechSession session = openSpeechSession(player)) {
      session.append(text);
      session.finish();
    }
  }

  private record WavPcm(int offset, int length, int sampleRate, int channels) {}

  private static WavPcm wavPcm(byte[] wav) throws IOException {
    if (wav.length < 44 || !"RIFF".equals(new String(wav, 0, 4, StandardCharsets.US_ASCII)))
      throw new IOException("Некорректный WAV ZONOS3");
    ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
    int position = 12;
    int sampleRate = 0;
    int channels = 0;
    int bits = 0;
    int format = 0;
    int dataOffset = -1;
    int dataLength = 0;
    while (position + 8 <= wav.length) {
      String id = new String(wav, position, 4, StandardCharsets.US_ASCII);
      int size = b.getInt(position + 4);
      if (size < 0 || position + 8L + size > wav.length) throw new IOException("Повреждённый WAV ZONOS3");
      int body = position + 8;
      if ("fmt ".equals(id) && size >= 16) {
        format = Short.toUnsignedInt(b.getShort(body));
        channels = Short.toUnsignedInt(b.getShort(body + 2));
        sampleRate = b.getInt(body + 4);
        bits = Short.toUnsignedInt(b.getShort(body + 14));
      } else if ("data".equals(id)) {
        dataOffset = body;
        dataLength = size;
        break;
      }
      position = body + size + (size & 1);
    }
    if (format != 1 || bits != 16 || dataOffset < 0 || sampleRate <= 0 || channels < 1)
      throw new IOException("ZONOS3 WAV должен быть PCM16");
    return new WavPcm(dataOffset, dataLength, sampleRate, channels);
  }

  private Path resolve(String relative) { return root.resolve(relative).normalize(); }
  static Path executableForBackend(Path configured, String backend) {
    if (Set.of("cpu", "vulkan").contains(backend.toLowerCase(Locale.ROOT))) {
      Path variant = configured.getParent().resolve("backends").resolve(backend.toLowerCase(Locale.ROOT))
          .resolve("zonos3-server.exe");
      if (Files.isRegularFile(variant)) return variant;
    }
    return configured;
  }
  static String vulkanDeviceSelector(TtsDevice selected, int fallbackIndex) {
    if (selected == null || selected.pciBusId() == null || selected.pciBusId().isBlank())
      return Integer.toString(fallbackIndex);
    // nvidia-smi uses an eight-digit domain; Vulkan exposes the same PCI identity with four digits.
    String pci = selected.pciBusId().strip().toLowerCase(Locale.ROOT).replaceFirst("^0000(?=[0-9a-f]{4}:)", "");
    if (!pci.matches("[0-9a-f]{4}:[0-9a-f]{2}:[0-9a-f]{2}\\.[0-7]"))
      throw new IllegalArgumentException("Некорректный PCI адрес выбранного TTS GPU: " + selected.pciBusId());
    return pci; // Windows/NVIDIA index is NOT a Vulkan index; never silently select another card.
  }
  private static void require(Path path, String label) throws FileNotFoundException {
    if (!Files.isRegularFile(path)) throw new FileNotFoundException(label + " не найден: " + path);
  }
  private boolean health(String host, int port) {
    try {
      HttpRequest req = HttpRequest.newBuilder(URI.create("http://" + host + ":" + port + "/v2/health"))
          .timeout(Duration.ofSeconds(2)).GET().build();
      return http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
    } catch (Exception ignored) { return false; }
  }

  private static int emotionStart(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (".!?".indexOf(text.charAt(i)) >= 0) return Math.min(text.length(), i + 1);
    }
    return 0;
  }
}
