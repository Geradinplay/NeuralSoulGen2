package com.neuralsoul.model;

import java.util.List;
import java.util.Locale;

/** Shared validation and command-line mapping for llama.cpp Flash Attention. */
public final class FlashAttention {
  private FlashAttention() {}

  public static String normalize(String value) {
    if (value == null) return "auto";
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "on" -> "on";
      case "off" -> "off";
      default -> "auto";
    };
  }

  public static void appendArgs(List<String> command, String value) {
    String mode = normalize(value);
    // Preserve the runtime's original default for existing configurations.
    if (!"auto".equals(mode)) {
      command.add("--flash-attn");
      command.add(mode);
    }
  }
}
