package com.neuralsoul.service.api;

public interface TtsService extends ManagedService {
  /** One continuous native generation per LLM reply; APPEND is not a new utterance. */
  interface SpeechSession extends AutoCloseable {
    void append(String text) throws Exception;
    /** Send END once, receive its tail and wait until that reply has played. */
    void finish() throws Exception;
    /** Idempotently cancel this session and its playback, never an already newer turn. */
    void cancel();
    @Override default void close() { cancel(); }
  }

  default boolean supportsSpeechSessions() { return false; }
  default SpeechSession openSpeechSession(AudioPlayer player) throws Exception {
    throw new UnsupportedOperationException("This TTS engine has no native session API");
  }

  /** Stream to the audio device; legacy TTS falls back to one completed WAV. */
  default void speak(String text, AudioPlayer player) throws Exception {
    player.start();
    player.play(convertTextToSpeech(text));
  }

  /** Cancel only the current audio request, leaving a persistent runtime loaded. */
  default void cancelSpeech() {}

  byte[] convertTextToSpeech(String text) throws Exception;

  default byte[] convertTextToSpeak(String text) throws Exception {
    return convertTextToSpeech(text);
  }
}
