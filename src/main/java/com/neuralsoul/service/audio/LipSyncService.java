package com.neuralsoul.service.audio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.SourceDataLine;

/** CPU-only PCM analysis. The animation clock reads the features at the audio device's
 * playback position, not at the arrival time of network audio or at queue insertion. */
public final class LipSyncService {
  public static final String OPEN_PARAMETER = "NSMouthOpen", FORM_PARAMETER = "NSMouthForm";
  public record Config(boolean enabled, boolean spectral, String openParameter, String formParameter,
                       double gain, double gate, double attackMs, double releaseMs, int leadMs) {
    public Config {
      openParameter = parameter(openParameter, OPEN_PARAMETER);
      formParameter = parameter(formParameter, FORM_PARAMETER);
      gain = bound(gain, .5, 20, 5);
      gate = bound(gate, 0, .2, .012);
      attackMs = bound(attackMs, 0, 250, 25);
      releaseMs = bound(releaseMs, 0, 500, 90);
      leadMs = Math.max(-200, Math.min(200, leadMs));
    }
    public static Config defaults() {
      return new Config(false, false, OPEN_PARAMETER, FORM_PARAMETER, 5, .012, 25, 90, 0);
    }
    private static String parameter(String value, String fallback) {
      return value == null || value.isBlank() ? fallback : value.strip();
    }
    private static double bound(double value, double min, double max, double fallback) {
      return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }
  }
  public record Frame(double open, double form, double rms) {
    public static final Frame SILENCE = new Frame(0, .5, 0);
  }
  private record Feature(long start, long end, double rms, double form) {}
  private final List<Track> tracks = new ArrayList<>();
  private volatile Config config = Config.defaults();
  private volatile Frame latest = Frame.SILENCE;
  private double open, form = .5;
  private long lastSample;
  private volatile long previewUntil;
  private Frame manualPreview;
  private long lastAudioTrace;
  private long speechWrites;

  /** Real speech takes precedence over the silent rig test. */
  private synchronized void onSpeechWrite() {
    speechWrites++;
    if (manualPreview != null || previewUntil != 0) {
      manualPreview = null; previewUntil = 0;
    }
  }

  public Config config() { return config; }
  public Frame latest() { return latest; }
  public void configure(Config value) {
    if (value == null) throw new IllegalArgumentException("Lip sync config is required");
    config = value;
    if (!value.enabled()) {
      previewUntil = 0;
      synchronized (this) { open = 0; form = .5; latest = Frame.SILENCE; }
      for (Track track : snapshotTracks()) track.clearFeatures();
    }
  }
  /** Synthetic, silent motion check. Does not inject audio into the output device. */
  public synchronized void test() {
    manualPreview = null;
    if (config.enabled()) previewUntil = System.nanoTime() + 2_500_000_000L;
  }
  /** Manual rig check bypasses DSP, gain, smoothing and automatic lip-sync enablement. */
  public synchronized void preview(double opening, double shape) {
    if (!Double.isFinite(opening) || !Double.isFinite(shape)) return;
    previewUntil = 0;
    manualPreview = new Frame(clamp(opening), clamp(shape), 0);
  }
  public synchronized boolean testActive(long now) { return previewUntil > now; }
  public synchronized boolean manualPreviewActive() { return manualPreview != null; }
  public synchronized void stopTest() {
    previewUntil = 0;
    manualPreview = null;
    open = 0; form = .5; latest = Frame.SILENCE;
  }

  public synchronized Track attach(SourceDataLine line, AudioFormat format) {
    Track track = new Track(line, format);
    tracks.add(track);
    return track;
  }
  private synchronized List<Track> snapshotTracks() { return List.copyOf(tracks); }
  private synchronized void detach(Track track) { tracks.remove(track); }

  /** Invoked by the existing avatar update loop, including while VTS is disconnected. */
  public synchronized Frame sample(long now) {
    Config c = config;
    double dt = lastSample == 0 ? .016 : Math.max(0, Math.min(.25, (now - lastSample) / 1e9));
    lastSample = now;
    if (manualPreview != null) return latest = manualPreview;
    if (!c.enabled()) return latest = Frame.SILENCE;
    double rms = 0, shape = .5;
    for (Track track : tracks) {
      Feature value = track.current(c.leadMs());
      if (value != null && value.rms() > rms) { rms = value.rms(); shape = value.form(); }
    }
    if (speechWrites > 0 && now - lastAudioTrace >= 1_000_000_000L) {
      lastAudioTrace = now;
      com.neuralsoul.service.tts.TtsTrace.log("LIP_AUDIO", "speechBlocks=" + speechWrites
          + " tracks=" + tracks.size() + " rms=" + rms + " gate=" + c.gate()
          + " gain=" + c.gain() + " target=" + clamp((rms-c.gate())*c.gain())
          + " clock=" + tracks.stream().map(Track::diagnostic).toList());
      speechWrites = 0;
    }
    double target = clamp((rms - c.gate()) * c.gain());
    if (previewUntil > now && rms <= c.gate()) {
      double t = (2_500_000_000L - (previewUntil - now)) / 1e9;
      target = Math.pow(Math.max(0, Math.sin(t * Math.PI * 4)), .7);
      shape = .5 + .45 * Math.sin(t * Math.PI * 2);
    }
    open = smooth(open, target, dt, target > open ? c.attackMs() : c.releaseMs());
    if (target == 0 && open < .002) open = 0;
    form = smooth(form, target > 0 && c.spectral() ? shape : .5, dt, 65);
    return latest = new Frame(clamp(open), clamp(form), rms);
  }
  private static double smooth(double from, double to, double dt, double millis) {
    return millis <= 0 ? to : from + (to - from) * -Math.expm1(-dt * 1000 / millis);
  }
  private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

  /** One timeline per physical SourceDataLine. Only compact RMS/spectrum features are retained. */
  public final class Track implements AutoCloseable {
    private final SourceDataLine line;
    private final int rate, channels, frameBytes, windowFrames;
    private final ArrayDeque<Feature> features = new ArrayDeque<>();
    private long nextFrame, revision;
    private boolean closed;
    private Track(SourceDataLine line, AudioFormat format) {
      this.line = line;
      rate = (int) format.getSampleRate(); channels = format.getChannels();
      frameBytes = format.getFrameSize(); windowFrames = Math.max(1, rate / 50);
      nextFrame = position();
    }
    private long position() { return line.getLongFramePosition(); }
    private void prune(long played) {
      // Keep a short history for negative synchronization offsets.
      long threshold = played - rate / 4L;
      while (!features.isEmpty() && features.peekFirst().end() <= threshold) features.removeFirst();
    }
    private synchronized String diagnostic() {
      Feature first = features.peekFirst(), last = features.peekLast();
      double peak = 0;
      for (Feature f : features) peak = Math.max(peak, f.rms());
      return "played=" + position() + ",next=" + nextFrame + ",features=" + features.size()
          + ",range=" + (first == null ? "-" : first.start() + ".." + last.end()) + ",peak=" + peak;
    }
    private synchronized void clearFeatures() { features.clear(); }
    /** Flush/restart invalidates all previously queued animation features. */
    public synchronized void reset() {
      revision++; features.clear(); nextFrame = position();
    }
    private synchronized Feature current(int leadMs) {
      if (closed || !line.isOpen()) return null;
      long played = position(); prune(played);
      long at = played + Math.round(rate * leadMs / 1000.0);
      for (Feature f : features) {
        if (at < f.start()) break;
        if (at < f.end()) return f;
      }
      return null;
    }
    /** Register upcoming features before a potentially blocking write, then adjust for a short write.
     * The driver never waits for the avatar or websocket, and cancelled writes cannot restore old features. */
    public int write(byte[] pcm, int offset, int length, boolean speech) {
      return write(pcm, offset, length, speech, () -> true);
    }
    public int write(byte[] pcm, int offset, int length, boolean speech, BooleanSupplier valid) {
      if (speech && config.enabled() && valid.getAsBoolean()) onSpeechWrite();
      long start, ticket;
      synchronized (this) {
        ticket = revision;
        if (closed || !valid.getAsBoolean()) return 0;
        long played = position(); prune(played);
        start = Math.max(nextFrame, played);
        nextFrame = start + length / frameBytes;
        Config c = config;
        if (speech && c.enabled() && frameBytes == channels * 2 && channels > 0) {
          for (int pos = 0; pos < length; ) {
            int count = Math.min(windowFrames, (length - pos) / frameBytes);
            if (count <= 0) break;
            Feature f = analyze(pcm, offset + pos, count, channels, rate, c.spectral(), start + pos / frameBytes);
            features.addLast(f); pos += count * frameBytes;
          }
          while (features.size() > 512) features.removeFirst();
        }
      }
      int actual;
      if (!valid.getAsBoolean()) {
        synchronized (this) { if (revision == ticket) reset(); }
        return 0;
      }
      try { actual = line.write(pcm, offset, length); }
      catch (RuntimeException | Error ex) {
        synchronized (this) { if (revision == ticket) reset(); }
        throw ex;
      }
      synchronized (this) {
        if (revision == ticket && actual != length) {
          long end = start + Math.max(0, actual) / frameBytes;
          while (!features.isEmpty() && features.peekLast().start() >= end) features.removeLast();
          if (!features.isEmpty() && features.peekLast().end() > end) {
            Feature f = features.removeLast();
            features.addLast(new Feature(f.start(), end, f.rms(), f.form()));
          }
          nextFrame = Math.max(position(), end);
        }
      }
      return actual;
    }
    @Override public void close() {
      synchronized (this) { if (closed) return; closed = true; revision++; features.clear(); }
      detach(this);
    }
  }

  private static Feature analyze(byte[] pcm, int offset, int count, int channels, int rate,
                                 boolean spectral, long start) {
    double sum = 0;
    double[] mono = spectral ? new double[count] : null;
    for (int i = 0; i < count; i++) {
      double sample = 0;
      for (int c = 0; c < channels; c++) {
        int j = offset + (i * channels + c) * 2;
        double x = (short)((pcm[j] & 255) | (pcm[j + 1] << 8)) / 32768.0;
        sum += x * x; sample += x;
      }
      if (mono != null) mono[i] = sample / channels;
    }
    double rms = Math.sqrt(sum / (count * (double)channels));
    double form = mono != null && rms > .001 && count >= 16 ? spectrum(mono, rate) : .5;
    return new Feature(start, start + count, rms, form);
  }
  /** A lightweight FFT spectral-shape heuristic, not a phoneme recognizer.
   * Low spectral centroid -> rounded/narrow form; high -> broad form. */
  private static double spectrum(double[] samples, int rate) {
    int n = 1; while (n < samples.length) n <<= 1;
    double[] re = new double[n], im = new double[n];
    double mean = 0; for (double x : samples) mean += x; mean /= samples.length;
    for (int i = 0; i < samples.length; i++) {
      re[i] = (samples[i] - mean) * (.5 - .5 * Math.cos(2 * Math.PI * i / (samples.length - 1)));
    }
    for (int i = 1, j = 0; i < n; i++) {
      int bit = n >> 1; while ((j & bit) != 0) { j ^= bit; bit >>= 1; } j ^= bit;
      if (i < j) { double tmp = re[i]; re[i] = re[j]; re[j] = tmp; }
    }
    for (int len = 2; len <= n; len <<= 1) {
      double angle = -2 * Math.PI / len, wr = Math.cos(angle), wi = Math.sin(angle);
      for (int i = 0; i < n; i += len) {
        double ar = 1, ai = 0;
        for (int j = 0; j < len / 2; j++) {
          int a = i + j, b = a + len / 2;
          double tr = ar * re[b] - ai * im[b], ti = ar * im[b] + ai * re[b];
          re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti;
          double next = ar * wr - ai * wi; ai = ar * wi + ai * wr; ar = next;
        }
      }
    }
    double power = 0, weighted = 0;
    for (int i = 1; i < n / 2; i++) {
      double hz = i * (double)rate / n;
      if (hz < 180 || hz > 4000) continue;
      double p = re[i] * re[i] + im[i] * im[i];
      power += p; weighted += p * hz;
    }
    return power < 1e-12 ? .5 : clamp((weighted / power - 400) / 2000);
  }
}
