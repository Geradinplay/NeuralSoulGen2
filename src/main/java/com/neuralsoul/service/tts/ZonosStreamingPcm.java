package com.neuralsoul.service.tts;

import com.neuralsoul.config.SpeechGenerationSettingsStore.Cosy;
import java.io.IOException;
import java.nio.*;

/** Per-turn float32 LE -> PCM16 with optional causal AGC; state never restarts at SSE boundaries. */
final class ZonosStreamingPcm {
  private final Cosy config;
  private final double[] energy = new double[44100 * 3 / 10];
  private final double target, alpha;
  private int index, count;
  private long samples, firstVoice = -1;
  private double sum, gain = 1;
  ZonosStreamingPcm(Cosy config) {
    this.config = config;
    target = Math.pow(10, config.levelTargetDb() / 20);
    alpha = 1 - Math.exp(-1.0 / Math.max(1, 44100.0 * config.levelSmoothingMs() / 1000));
  }
  byte[] convert(byte[] floats) throws IOException {
    if (floats.length % 4 != 0) throw new IOException("Unaligned float32 PCM");
    ByteBuffer input = ByteBuffer.wrap(floats).order(ByteOrder.LITTLE_ENDIAN);
    ByteBuffer output = ByteBuffer.allocate(floats.length / 2).order(ByteOrder.LITTLE_ENDIAN);
    while (input.hasRemaining()) {
      double value = input.getFloat();
      if (!Double.isFinite(value)) throw new IOException("Nonfinite ZONOS3 audio sample");
      if (config.volumeLeveling()) {
        if (firstVoice < 0 && Math.abs(value) >= .004) firstVoice = samples;
        sum -= energy[index]; energy[index] = value * value; sum += energy[index];
        index = (index + 1) % energy.length; count = Math.min(count + 1, energy.length);
        double rms = Math.sqrt(Math.max(0, sum) / count);
        if (rms >= .004) {
          double desired = Math.max(config.levelMinGain(), Math.min(config.levelMaxGain(), target / rms));
          // Protect the attack causally: do not boost a first word from preceding silence.
          if (firstVoice < 0 || samples - firstVoice < 44100L * config.levelAttackMs() / 1000) desired = Math.min(1, desired);
          gain += alpha * (desired - gain);
        }
        value = Math.tanh(value * gain / .75) * .75;
        value = Math.max(-.9, Math.min(.9, value));
      }
      samples++;
      output.putShort((short) Math.round(Math.max(-1, Math.min(1, value)) * 32767));
    }
    return output.array();
  }
}
