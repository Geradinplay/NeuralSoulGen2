package com.neuralsoul.service.tts;

import static org.junit.jupiter.api.Assertions.*;
import com.neuralsoul.config.SpeechGenerationSettingsStore;
import com.neuralsoul.service.api.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
final class StreamingSpeechSessionTest {
  static final class Tts implements TtsService {
    final StringBuilder text = new StringBuilder();
    final CountDownLatch opening = new CountDownLatch(1), allowStart = new CountDownLatch(1);
    volatile int opens, ends, stops;
    boolean slow, failAppend;
    public void start() {}
    public void stop() {}
    public boolean isRunning() { return true; }
    public boolean supportsSpeechSessions() { return true; }
    public byte[] convertTextToSpeech(String text) { throw new AssertionError("No independent WAV requests"); }
    public SpeechSession openSpeechSession(AudioPlayer player) throws Exception {
      opens++; opening.countDown(); if (slow) assertTrue(allowStart.await(5, TimeUnit.SECONDS));
      return new SpeechSession() {
        public void append(String fragment) {
          if (failAppend) throw new IllegalStateException("Native append failed");
          for (int i = 0; i < fragment.length(); i++) {
            char c = fragment.charAt(i);
            if (Character.isHighSurrogate(c)) {
              assertTrue(i + 1 < fragment.length() && Character.isLowSurrogate(fragment.charAt(++i)));
            } else assertFalse(Character.isLowSurrogate(c));
          }
          text.append(fragment);
        }
        public void finish() { ends++; }
        public void cancel() { stops++; }
      };
    }
  }
  static SpeechGenerationSettingsStore.Common config() {
    return new SpeechGenerationSettingsStore.Common(true, "zonos3", "http", "incremental", 1, 8, 10, 1, 0);
  }
  @Test void allBatchesUseOneSessionWithExactWhitespaceAndAutomaticEnd() throws Exception {
    Tts tts = new Tts(); String input = "Привет. Мир! Ещё одна фраза без потерь.";
    try (StreamingSpeechQueue queue = new StreamingSpeechQueue(tts, new ZonosSessionClientTest.Player(), config())) {
      for (int i = 0; i < input.length(); i++) queue.accept(input.substring(i, i + 1));
      queue.finish(); queue.await();
      assertEquals(input, tts.text.toString()); assertEquals(1, tts.opens); assertEquals(1, tts.ends);
    }
    assertEquals(0, tts.stops);
  }
  @Test void slowStartCoalescesBoundedBatchesInsteadOfDroppingTextOrMakingUtterances() throws Exception {
    Tts tts = new Tts(); tts.slow = true;
    try (StreamingSpeechQueue queue = new StreamingSpeechQueue(tts, new ZonosSessionClientTest.Player(), config())) {
      queue.accept("Начало. "); assertTrue(tts.opening.await(3, TimeUnit.SECONDS));
      String tail = "Продолжение. ".repeat(30);
      for (int i = 0; i < tail.length(); i++) queue.accept(tail.substring(i, i + 1));
      tts.allowStart.countDown(); queue.finish(); queue.await();
      assertEquals("Начало. " + tail, tts.text.toString()); assertEquals(1, tts.opens); assertEquals(1, tts.ends);
    }
    assertEquals(0, tts.stops);
  }
  @Test void explicitCancelDoesNotSendEnd() throws Exception {
    Tts tts = new Tts();
    StreamingSpeechQueue queue = new StreamingSpeechQueue(tts, new ZonosSessionClientTest.Player(), config());
    queue.accept("Текст. "); assertTrue(tts.opening.await(3, TimeUnit.SECONDS));
    queue.cancel(); assertThrows(Exception.class, queue::await);
    assertEquals(0, tts.ends);
  }
  @Test void appendNeverSplitsSupplementaryCharactersEvenAcrossLlmFragments() throws Exception {
    Tts tts = new Tts();
    String input = "1234567😀абвгдеж🚀 конец.";
    try (StreamingSpeechQueue queue = new StreamingSpeechQueue(tts, new ZonosSessionClientTest.Player(), config())) {
      for (int i = 0; i < input.length(); i++) queue.accept(input.substring(i, i + 1));
      queue.await();
      assertEquals(input, tts.text.toString());
      assertEquals(1, tts.ends);
    }
  }

  @Test void nativeAppendFailureCancelsItsSessionWithoutTouchingGlobalPlaybackAgain() throws Exception {
    Tts tts = new Tts(); tts.failAppend = true;
    ZonosSessionClientTest.Player player = new ZonosSessionClientTest.Player();
    try (StreamingSpeechQueue queue = new StreamingSpeechQueue(tts, player, config())) {
      queue.accept("Текст для проверки ошибки.");
      assertThrows(IllegalStateException.class, queue::await);
      assertTrue(tts.stops > 0); assertEquals(0, tts.ends);
    }
    assertEquals(0, player.cancels.get(), "Only the session may cancel its own audio epoch");
  }
}
