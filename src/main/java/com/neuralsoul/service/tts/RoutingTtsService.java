package com.neuralsoul.service.tts;

import com.neuralsoul.config.SpeechGenerationSettingsStore;
import com.neuralsoul.service.api.AudioPlayer;
import com.neuralsoul.service.api.TtsService;
import java.util.Objects;

/** Chooses between pre-existing Coqui/OpenAI TTS and the native ZONOS3 runtime. */
public final class RoutingTtsService implements TtsService {
  public long cosyOwnedPid() { return zonos.ownedPid(); }
  private final TtsService legacy;
  private final Zonos3TtsService zonos;
  private final SpeechGenerationSettingsStore store;
  public RoutingTtsService(TtsService legacy, Zonos3TtsService zonos, SpeechGenerationSettingsStore store) {
    this.legacy = Objects.requireNonNull(legacy);
    this.zonos = Objects.requireNonNull(zonos);
    this.store = Objects.requireNonNull(store);
  }
  private TtsService selected() {
    try {
      var c = store.load().common();
      if (!c.enabled()) return legacy;
      if (SpeechGenerationSettingsStore.COSYVOICE.equals(c.engineId())) return zonos;
      throw new IllegalStateException("Неизвестный TTS-движок: " + c.engineId());
    }
    catch (Exception e) { throw new IllegalStateException("Не удалось прочитать настройки TTS", e); }
  }
  @Override public void start() throws Exception { selected().start(); }
  @Override public boolean isRunning() { return selected().isRunning(); }
  @Override public void stop() { zonos.stop(); legacy.stop(); }
  @Override public void cancelSpeech() { zonos.cancelSpeech(); }
  @Override public byte[] convertTextToSpeech(String text) throws Exception { return selected().convertTextToSpeech(text); }
  @Override public void speak(String text, AudioPlayer player) throws Exception { selected().speak(text, player); }
  @Override public boolean supportsSpeechSessions() { return selected().supportsSpeechSessions(); }
  @Override public SpeechSession openSpeechSession(AudioPlayer player) throws Exception {
    return selected().openSpeechSession(player);
  }
  public boolean isCosyEnabled() {
    try { return store.load().common().enabled(); } catch (Exception e) { return false; }
  }
  public SpeechGenerationSettingsStore.Common streamingSettings() throws Exception {
    return store.load().common();
  }
}
