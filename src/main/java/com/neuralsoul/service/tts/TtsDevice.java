package com.neuralsoul.service.tts;

/** Hardware device exposed to the native TTS runtime selector. */
public record TtsDevice(int index, String name, String vendor, long vramBytes,
                        boolean enabled, String uuid) {
  public TtsDevice(int index, String name, String vendor, long vramBytes, boolean enabled) {
    this(index, name, vendor, vramBytes, enabled, "");
  }
}
