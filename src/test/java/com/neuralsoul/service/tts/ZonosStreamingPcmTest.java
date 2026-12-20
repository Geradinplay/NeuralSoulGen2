package com.neuralsoul.service.tts;

import static org.junit.jupiter.api.Assertions.*;
import com.neuralsoul.config.SpeechGenerationSettingsStore;
import java.io.*;
import java.nio.*;
import java.util.*;
import org.junit.jupiter.api.Test;

final class ZonosStreamingPcmTest {
  @Test void levelingStateIsIndependentOfNetworkPacketBoundaries() throws Exception {
    byte[] floats = new byte[44100 * 4];
    ByteBuffer data = ByteBuffer.wrap(floats).order(ByteOrder.LITTLE_ENDIAN);
    for (int i = 0; i < 44100; i++) data.putFloat(i < 1000 ? 0 : (float) (.04 * Math.sin(i * .1)));
    var config = SpeechGenerationSettingsStore.Cosy.defaults();
    byte[] whole = new ZonosStreamingPcm(config).convert(floats);
    ZonosStreamingPcm segmented = new ZonosStreamingPcm(config);
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    for (int p = 0; p < floats.length; p += 164) output.write(segmented.convert(Arrays.copyOfRange(floats, p, Math.min(p + 164, floats.length))));
    assertArrayEquals(whole, output.toByteArray());
  }
  @Test void invalidOrNonfiniteAudioIsRejected() {
    var pcm = new ZonosStreamingPcm(SpeechGenerationSettingsStore.Cosy.defaults());
    assertThrows(IOException.class, () -> pcm.convert(new byte[3]));
    assertThrows(IOException.class, () -> pcm.convert(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(Float.NaN).array()));
  }
}
