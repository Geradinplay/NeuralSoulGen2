package com.neuralsoul.pipeline;

public record PipelineEvent(long generation, Type type, String text,
    java.util.List<com.neuralsoul.avatar.AvatarTags.Command> avatarCommands, com.neuralsoul.model.AgentIssue issue, com.neuralsoul.model.ToolAction action) {
  public PipelineEvent { avatarCommands = java.util.List.copyOf(avatarCommands); }
  public PipelineEvent(long generation, Type type, String text,
      java.util.List<com.neuralsoul.avatar.AvatarTags.Command> commands, com.neuralsoul.model.AgentIssue issue) {
    this(generation,type,text,commands,issue,null);
  }
  public PipelineEvent(long generation, Type type, String text, java.util.List<com.neuralsoul.avatar.AvatarTags.Command> commands) {
    this(generation,type,text,commands,null);
  }
  public PipelineEvent(long generation, Type type, String text) {
    this(generation, type, text, java.util.List.of());
  }
  public enum Type {
    STATUS,
    TRANSCRIPT,
    RESPONSE,
    MEMORY_SKIP,
    CHUNK,
    /** Remove only the uncommitted text of the preceding attempt. */
    CLEAR_DRAFT,
    /** User-visible prose of a completed Main LLM pass before an actual tool call. */
    PROGRESS_TEXT,
    WARNING,
    AGENT_ISSUE,
    ROUTE,
    THINK_START,
    THINK_END,
    FILE_DIFF,
    TOOL_CALL,
    TOOL_ACTION,
    /** Development mode: a plan proposal that waits for user approval in the chat UI. */
    PLAN
  }
}
