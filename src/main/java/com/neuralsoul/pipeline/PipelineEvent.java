package com.neuralsoul.pipeline;

public record PipelineEvent(long generation, Type type, String text,
    java.util.List<com.neuralsoul.avatar.AvatarTags.Command> avatarCommands) {
  public PipelineEvent { avatarCommands = java.util.List.copyOf(avatarCommands); }
  public PipelineEvent(long generation, Type type, String text) {
    this(generation, type, text, java.util.List.of());
  }
  public enum Type {
    STATUS,
    TRANSCRIPT,
    RESPONSE,
    MEMORY_SKIP,
    CHUNK,
    WARNING,
    ROUTE,
    THINK_START,
    THINK_END,
    /** Development mode: a plan proposal that waits for user approval in the chat UI. */
    PLAN
  }
}
