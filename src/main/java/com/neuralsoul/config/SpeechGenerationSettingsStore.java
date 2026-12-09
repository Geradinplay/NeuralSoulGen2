package com.neuralsoul.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

/**
 * Configuration for the pluggable TTS runtime.
 *
 * Kept separate from tts.properties so existing Coqui/OpenAI speech settings
 * remain available when CosyVoice is disabled.
 * Keys are separated into common.* and engine.cosy.* namespaces, so new engines
 * can own their own settings without changing the common streaming contract.
 */
public final class SpeechGenerationSettingsStore {
  /** Kept under the old Java constant name temporarily to avoid a broad UI/settings API break. */
  public static final String COSYVOICE = "zonos3";
  public static final String LEGACY_COSYVOICE = "cosyvoice";
  /** Legacy engine ids read from old configs; mapped to ZONOS3 on load. */
  public static final String LEGACY_FISH_S2 = "fish-s2";
  public static final String HTTP = "http";
  public static final String CHUNKS = "chunks";
  public static final String INCREMENTAL = "incremental";
  // Default path is relative to the NeuralSoul working directory; never hard-code drive letters.
  // {backend} resolves at runtime to a portable pack folder: cpu, cuda-12.4, cuda-13.5 or vulkan.
  public static final String DEFAULT_COSY_EXECUTABLE = "runtime/zonos3/zonos3-server.exe";
  public static final String DEFAULT_MODEL = "model/tts/zonos3/backbone-ptq.gguf";
  public static final String DEFAULT_VOICE = "default";
  public static final String SERVED_MODEL_NAME = "cosyvoice";

  public record Common(
      boolean enabled, String engineId, String transport, String textInputMode,
      int minChunkCharacters, int maxChunkCharacters, int flushDelayMs, int queueLimit,
      int playbackStartBufferMs) {
    public static Common defaults() {
      return new Common(false, COSYVOICE, HTTP, CHUNKS, 25, 180, 220, 8, 400);
    }
  }

  public record Cosy(
      String executablePath, String modelPath, String voice, String voicePromptPath,
      String referenceWavPath, String referenceText,
      String backend, String cudaPack, int deviceIndex, int cpuThreads, String host, int httpPort,
      double temperature, double topP, int topK, double speed, int chunkTokens,
      double minP, int repetitionWindow, double repetitionPenalty, int silencePrefillFrames,
      long seed, String emotion, double emotionDose, boolean volumeLeveling,
      double levelTargetDb, int levelAttackMs, double levelMinGain, double levelMaxGain,
      int levelSmoothingMs) {
    public static Cosy defaults() {
      return new Cosy(
          DEFAULT_COSY_EXECUTABLE,
          DEFAULT_MODEL,
          DEFAULT_VOICE, "model/tts/zonos3/voices/russian-voice-averaged.embedding.npy", "", "",
          "AUTO", "auto", 0, 8, "127.0.0.1", 5020,
          0.75, 0.69, 80, 18.0, 600,
          0.0, 96, 2.4, 5, 31L, "happy", 0.3, true,
          -33.0, 450, 0.25, 6.0, 1000);
    }
  }

  public record Settings(Common common, Cosy cosy) {
    public static Settings defaults() { return new Settings(Common.defaults(), Cosy.defaults()); }
  }

  private final Path path;

  public SpeechGenerationSettingsStore(Path configDirectory) {
    this.path = configDirectory.resolve("tts-generation.properties");
  }

  public Path path() { return path; }

  public synchronized Settings load() throws IOException {
    Properties props = new Properties();
    if (Files.isRegularFile(path)) {
      try (InputStream in = Files.newInputStream(path)) { props.load(in); }
    }
    Common d = Common.defaults();
    String configuredEngine = str(props, "common.engine", d.engineId());
    boolean legacyEngine = LEGACY_COSYVOICE.equals(configuredEngine) || LEGACY_FISH_S2.equals(configuredEngine);
    Common common = new Common(
        bool(props, "common.enabled", d.enabled()),
        migrateEngine(configuredEngine),
        HTTP,
        str(props, "common.text-input", d.textInputMode()),
        integer(props, "common.min-chunk-chars", d.minChunkCharacters()),
        integer(props, "common.max-chunk-chars", d.maxChunkCharacters()),
        integer(props, "common.flush-delay-ms", d.flushDelayMs()),
        integer(props, "common.queue-limit", d.queueLimit()),
        integer(props, "common.playback-start-buffer-ms", d.playbackStartBufferMs()));
    Cosy c = Cosy.defaults();
    String executable = str(props, "engine.cosy.executable", c.executablePath());
    String model = str(props, "engine.cosy.model", c.modelPath());
    String voicePrompt = str(props, "engine.cosy.voice-prompt", c.voicePromptPath());
    boolean legacyCosyPaths = isCosyPath(executable) || isCosyPath(model) || isCosyPath(voicePrompt);
    if (isCosyPath(executable)) executable = c.executablePath();
    if (isCosyPath(model)) model = c.modelPath();
    if (isCosyPath(voicePrompt)) voicePrompt = c.voicePromptPath();
    Cosy cosy = new Cosy(
        executable,
        model,
        legacyCosyPaths ? "russian-voice-averaged" : str(props, "engine.cosy.voice", c.voice()),
        voicePrompt,
        legacyCosyPaths ? "" : str(props, "engine.cosy.reference-wav", c.referenceWavPath()),
        legacyCosyPaths ? "" : str(props, "engine.cosy.reference-text", c.referenceText()),
        str(props, "engine.cosy.backend", c.backend()),
        str(props, "engine.cosy.cuda-pack", c.cudaPack()),
        integer(props, "engine.cosy.device-index", c.deviceIndex()),
        integer(props, "engine.cosy.cpu-threads", c.cpuThreads()),
        str(props, "engine.cosy.host", c.host()),
        integer(props, "engine.cosy.http-port", c.httpPort()),
        decimal(props, "engine.cosy.temperature", c.temperature()),
        decimal(props, "engine.cosy.top-p", c.topP()),
        integer(props, "engine.cosy.top-k", c.topK()),
        decimal(props, "engine.cosy.speed", c.speed()),
        integer(props, "engine.cosy.chunk-tokens", c.chunkTokens()),
        decimal(props, "engine.zonos.min-p", c.minP()),
        integer(props, "engine.zonos.repetition-window", c.repetitionWindow()),
        decimal(props, "engine.zonos.repetition-penalty", c.repetitionPenalty()),
        integer(props, "engine.zonos.silence-prefill-frames", c.silencePrefillFrames()),
        longInteger(props, "engine.zonos.seed", c.seed()),
        str(props, "engine.zonos.emotion", c.emotion()),
        decimal(props, "engine.zonos.emotion-dose", c.emotionDose()),
        bool(props, "engine.zonos.volume-leveling", c.volumeLeveling()),
        decimal(props, "engine.zonos.level-target-db", c.levelTargetDb()),
        integer(props, "engine.zonos.level-attack-ms", c.levelAttackMs()),
        decimal(props, "engine.zonos.level-min-gain", c.levelMinGain()),
        decimal(props, "engine.zonos.level-max-gain", c.levelMaxGain()),
        integer(props, "engine.zonos.level-smoothing-ms", c.levelSmoothingMs()));
    Settings settings = new Settings(common, cosy);
    // Existing installations retain absolute choices in this properties file. Persist the
    // one-time CosyVoice -> ZONOS3 path migration so the old model cannot reappear in the UI.
    if (legacyCosyPaths || legacyEngine) save(settings);
    return settings;
  }

  private static boolean isCosyPath(String value) {
    return value != null && value.replace('\\', '/').toLowerCase(java.util.Locale.ROOT)
        .contains("/cosyvoice/");
  }

  /** Removed engines are migrated to the current native ZONOS3 backend. */
  private static String migrateEngine(String configured) {
    if (configured == null || configured.isBlank() || LEGACY_FISH_S2.equals(configured)
        || LEGACY_COSYVOICE.equals(configured))
      return COSYVOICE;
    return configured;
  }

  public synchronized void save(Settings settings) throws IOException {
    validate(settings);
    Common c = settings.common();
    Cosy cosy = settings.cosy();
    Properties p = new Properties();
    put(p, "common.enabled", c.enabled());
    put(p, "common.engine", c.engineId());
    put(p, "common.transport", c.transport());
    put(p, "common.text-input", c.textInputMode());
    put(p, "common.min-chunk-chars", c.minChunkCharacters());
    put(p, "common.max-chunk-chars", c.maxChunkCharacters());
    put(p, "common.flush-delay-ms", c.flushDelayMs());
    put(p, "common.queue-limit", c.queueLimit());
    put(p, "common.playback-start-buffer-ms", c.playbackStartBufferMs());
    put(p, "engine.cosy.executable", cosy.executablePath());
    put(p, "engine.cosy.model", cosy.modelPath());
    put(p, "engine.cosy.voice", cosy.voice());
    put(p, "engine.cosy.voice-prompt", cosy.voicePromptPath());
    put(p, "engine.cosy.reference-wav", cosy.referenceWavPath());
    put(p, "engine.cosy.reference-text", cosy.referenceText());
    put(p, "engine.cosy.backend", cosy.backend());
    put(p, "engine.cosy.cuda-pack", cosy.cudaPack());
    put(p, "engine.cosy.device-index", cosy.deviceIndex());
    put(p, "engine.cosy.cpu-threads", cosy.cpuThreads());
    put(p, "engine.cosy.host", cosy.host());
    put(p, "engine.cosy.http-port", cosy.httpPort());
    put(p, "engine.cosy.temperature", cosy.temperature());
    put(p, "engine.cosy.top-p", cosy.topP());
    put(p, "engine.cosy.top-k", cosy.topK());
    put(p, "engine.cosy.speed", cosy.speed());
    put(p, "engine.cosy.chunk-tokens", cosy.chunkTokens());
    put(p, "engine.zonos.min-p", cosy.minP());
    put(p, "engine.zonos.repetition-window", cosy.repetitionWindow());
    put(p, "engine.zonos.repetition-penalty", cosy.repetitionPenalty());
    put(p, "engine.zonos.silence-prefill-frames", cosy.silencePrefillFrames());
    put(p, "engine.zonos.seed", cosy.seed());
    put(p, "engine.zonos.emotion", cosy.emotion());
    put(p, "engine.zonos.emotion-dose", cosy.emotionDose());
    put(p, "engine.zonos.volume-leveling", cosy.volumeLeveling());
    put(p, "engine.zonos.level-target-db", cosy.levelTargetDb());
    put(p, "engine.zonos.level-attack-ms", cosy.levelAttackMs());
    put(p, "engine.zonos.level-min-gain", cosy.levelMinGain());
    put(p, "engine.zonos.level-max-gain", cosy.levelMaxGain());
    put(p, "engine.zonos.level-smoothing-ms", cosy.levelSmoothingMs());

    Files.createDirectories(path.getParent());
    Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
    try {
      try (OutputStream out = Files.newOutputStream(tmp)) {
        p.store(out, "NeuralSoul TTS settings");
      }
      try {
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (java.nio.file.AtomicMoveNotSupportedException e) {
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  public static void validate(Settings s) {
    Common c = s.common();
    Cosy f = s.cosy();
    if (!COSYVOICE.equals(c.engineId())) throw new IllegalArgumentException("Неизвестный TTS-движок");
    if (!HTTP.equals(c.transport())) throw new IllegalArgumentException("Неизвестный транспорт");
    if (!CHUNKS.equals(c.textInputMode()) && !INCREMENTAL.equals(c.textInputMode()))
      throw new IllegalArgumentException("Неизвестный режим входного текста");
    if (c.minChunkCharacters() < 1 || c.minChunkCharacters() > 10000
        || (c.maxChunkCharacters() != 0
            && (c.maxChunkCharacters() < c.minChunkCharacters() || c.maxChunkCharacters() > 10000)))
      throw new IllegalArgumentException("Размер чанка: минимум 1–10000; максимум 0 (без ограничения) или >= минимума");
    inRange("Задержка отправки чанка", c.flushDelayMs(), 0, 30000);
    inRange("Очередь чанков", c.queueLimit(), 1, 256);
    inRange("Буфер воспроизведения", c.playbackStartBufferMs(), 0, 30000);
    if (!java.util.Set.of("AUTO", "CPU", "CUDA", "VULKAN").contains(f.backend()))
      throw new IllegalArgumentException("Неизвестное устройство ZONOS3");
    if (!java.util.Set.of("auto", "cuda-13.5", "cuda-12.4").contains(f.cudaPack()))
      throw new IllegalArgumentException("Неизвестный вариант CUDA для ZONOS3");
    inRange("GPU index", f.deviceIndex(), 0, 32);
    inRange("CPU threads", f.cpuThreads(), 1, 256);
    inRange("HTTP port", f.httpPort(), 1, 65535);
    if (f.host().isBlank()) throw new IllegalArgumentException("Адрес сервера не указан");
    if (!Double.isFinite(f.temperature()) || f.temperature() <= 0 || f.temperature() > 4)
      throw new IllegalArgumentException("Temperature: 0–4 (не включая 0)");
    if (!Double.isFinite(f.topP()) || f.topP() <= 0 || f.topP() > 1)
      throw new IllegalArgumentException("Top-p: 0–1 (не включая 0)");
    inRange("Top-k", f.topK(), 0, 1000);
    if (!Double.isFinite(f.speed()) || f.speed() < 6 || f.speed() > 30)
      throw new IllegalArgumentException("Speaking rate: 6–30");
    inRange("Max tokens", f.chunkTokens(), 1, 8192);
    if (!Double.isFinite(f.minP()) || f.minP() < 0 || f.minP() > 1)
      throw new IllegalArgumentException("Min-p: 0–1");
    inRange("Repetition window", f.repetitionWindow(), 0, 8192);
    if (!Double.isFinite(f.repetitionPenalty()) || f.repetitionPenalty() < 1 || f.repetitionPenalty() > 10)
      throw new IllegalArgumentException("Repetition penalty: 1–10");
    inRange("Silence prefill", f.silencePrefillFrames(), 0, 30);
    if (f.seed() < 0 || f.seed() > 4294967295L) throw new IllegalArgumentException("Seed: 0–4294967295");
    if (!f.emotion().isBlank() && !f.emotion().matches("[a-zA-Z0-9_.-]+"))
      throw new IllegalArgumentException("Некорректное имя эмоции");
    if (!Double.isFinite(f.emotionDose()) || f.emotionDose() < 0 || f.emotionDose() > 16)
      throw new IllegalArgumentException("Сила эмоции: 0–16");
    if (!Double.isFinite(f.levelTargetDb()) || f.levelTargetDb() < -60 || f.levelTargetDb() > -6)
      throw new IllegalArgumentException("Целевая громкость: -60…-6 dB");
    inRange("Защита первого слова", f.levelAttackMs(), 0, 3000);
    if (!Double.isFinite(f.levelMinGain()) || f.levelMinGain() < 0.05 || f.levelMinGain() > 1)
      throw new IllegalArgumentException("Минимальный gain: 0.05–1");
    if (!Double.isFinite(f.levelMaxGain()) || f.levelMaxGain() < 1 || f.levelMaxGain() > 20
        || f.levelMaxGain() < f.levelMinGain())
      throw new IllegalArgumentException("Максимальный gain: 1–20 и не меньше минимального");
    inRange("Сглаживание громкости", f.levelSmoothingMs(), 0, 4000);
    requireRelative("EXE", f.executablePath());
    requireRelative("GGUF", f.modelPath());
    if (f.voice().isBlank()) throw new IllegalArgumentException("Имя голоса не указано");
    if (!f.voicePromptPath().isBlank()) requireRelative("Prompt speech", f.voicePromptPath());
    if (!f.referenceWavPath().isBlank()) requireRelative("Reference WAV", f.referenceWavPath());
  }

  private static void requireRelative(String name, String raw) {
    if (raw.isBlank()) throw new IllegalArgumentException(name + ": путь не указан");
    Path path = Path.of(raw);
    if (path.isAbsolute() || raw.matches("(?i)^[a-z]:.*") || path.normalize().startsWith(".."))
      throw new IllegalArgumentException(name + ": укажи путь относительно каталога NeuralSoul");
  }

  private static void inRange(String label, int v, int lo, int hi) {
    if (v < lo || v > hi) throw new IllegalArgumentException(label + ": допустимо " + lo + "–" + hi);
  }
  private static String str(Properties p, String key, String fallback) {
    return p.getProperty(key, fallback).strip();
  }
  private static boolean bool(Properties p, String key, boolean fallback) {
    return Boolean.parseBoolean(p.getProperty(key, Boolean.toString(fallback)));
  }
  private static int integer(Properties p, String key, int fallback) {
    try { return Integer.parseInt(p.getProperty(key, "").strip()); }
    catch (NumberFormatException e) { return fallback; }
  }
  private static double decimal(Properties p, String key, double fallback) {
    try { return Double.parseDouble(p.getProperty(key, "").strip()); }
    catch (NumberFormatException e) { return fallback; }
  }
  private static long longInteger(Properties p, String key, long fallback) {
    try { return Long.parseLong(p.getProperty(key, "").strip()); }
    catch (NumberFormatException e) { return fallback; }
  }
  private static void put(Properties p, String key, Object value) { p.setProperty(key, String.valueOf(value)); }
}
