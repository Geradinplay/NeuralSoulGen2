package com.neuralsoul.service.tts;

import java.io.IOException;
import java.nio.*;
import java.util.Arrays;

/** Slow speech AGC for ZONOS3 PCM16 WAV output; keeps emotional peaks without end-of-line fade. */
final class ZonosWavLeveler {
  private ZonosWavLeveler() {}

  static byte[] balance(byte[] wav, double targetDb, int attackMs,
      double minGain, double maxGain, int smoothingMs) throws IOException {
    if (wav.length < 44 || ascii(wav, 0, 4).equals("RIFF") == false) return wav;
    ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
    int pos = 12, data = -1, size = 0, channels = 1, bits = 16;
    while (pos + 8 <= wav.length) {
      String id = ascii(wav, pos, 4); int n = b.getInt(pos + 4); int body = pos + 8;
      if ("fmt ".equals(id) && n >= 16) { channels = b.getShort(body + 2); bits = b.getShort(body + 14); }
      if ("data".equals(id)) { data = body; size = Math.min(n, wav.length - body); break; }
      pos = body + n + (n & 1);
    }
    if (data < 0 || bits != 16 || channels < 1) return wav;
    int samples = size / 2, frames = samples / channels;
    float[] mono = new float[frames];
    for (int f = 0; f < frames; f++) {
      float sum = 0;
      for (int c = 0; c < channels; c++) sum += b.getShort(data + 2 * (f * channels + c)) / 32768f;
      mono[f] = sum / channels;
    }
    int rate = findRate(wav), window = Math.max(1, rate * 3 / 10), hop = Math.max(1, rate / 50);
    int points = (frames + hop - 1) / hop;
    double[] gains = new double[points];
    double target = Math.pow(10, targetDb / 20.0);
    int firstVoice = 0;
    while (firstVoice < frames && Math.abs(mono[firstVoice]) < .004f) firstVoice++;
    if (firstVoice == frames) return wav;
    // Initial codec silence must not make the AGC boost the first word. Measure the
    // first voiced 450 ms looking forward, then hold that gain through the attack.
    int attackEnd = Math.min(frames, firstVoice + Math.max(1, rate * attackMs / 1000));
    double attackEnergy = 0;
    for (int i = firstVoice; i < attackEnd; i++) attackEnergy += mono[i] * mono[i];
    double attackRms = Math.sqrt(attackEnergy / Math.max(1, attackEnd - firstVoice));
    double attackGain = clampGain(target / Math.max(attackRms, 1e-6), minGain, maxGain);
    for (int p = 0; p < points; p++) {
      int center = p * hop, from = Math.max(0, center - window / 2), to = Math.min(frames, center + window / 2);
      double sum = 0; for (int i = from; i < to; i++) sum += mono[i] * mono[i];
      double rms = Math.sqrt(sum / Math.max(1, to - from));
      gains[p] = center <= attackEnd || rms < .004
          ? attackGain : clampGain(target / rms, minGain, maxGain);
    }
    double[] smooth = Arrays.copyOf(gains, gains.length);
    int radius = Math.max(0, smoothingMs / 40);
    for (int p = 0; p < points; p++) {
      int from = Math.max(0, p - radius), to = Math.min(points, p + radius + 1); double sum = 0;
      for (int i = from; i < to; i++) sum += gains[i]; smooth[p] = sum / (to - from);
    }
    byte[] out = Arrays.copyOf(wav, wav.length); ByteBuffer o = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
    for (int f = 0; f < frames; f++) {
      double g = smooth[Math.min(points - 1, f / hop)];
      for (int c = 0; c < channels; c++) {
        int at = data + 2 * (f * channels + c); double x = b.getShort(at) / 32768.0;
        double y = Math.tanh((x * g) / .75) * .75;
        o.putShort(at, (short)Math.round(Math.max(-.9, Math.min(.9, y)) * 32767));
      }
    }
    return out;
  }

  private static double clampGain(double gain, double minGain, double maxGain) {
    return Math.max(minGain, Math.min(maxGain, gain));
  }

  private static int findRate(byte[] wav) {
    ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN); int pos = 12;
    while (pos + 24 <= wav.length) {
      int n = b.getInt(pos + 4); if (ascii(wav, pos, 4).equals("fmt ")) return b.getInt(pos + 12);
      pos += 8 + n + (n & 1);
    }
    return 44100;
  }
  private static String ascii(byte[] b, int at, int n) { return new String(b, at, n, java.nio.charset.StandardCharsets.US_ASCII); }
}
