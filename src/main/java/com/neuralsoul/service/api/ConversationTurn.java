package com.neuralsoul.service.api;

public record ConversationTurn(String role, String content, java.util.List<String> images) {
  public ConversationTurn {
    images = java.util.List.copyOf(images);
    if (!images.isEmpty() && !"user".equals(role)) throw new IllegalArgumentException("Images require a user turn");
  }
  public ConversationTurn(String role, String content) { this(role, content, java.util.List.of()); }
  // Never put image bytes in logs or textual tool prompts.
  @Override public String toString() { return "ConversationTurn[role=" + role + ", content=" + content + ", imageCount=" + images.size() + "]"; }
}
