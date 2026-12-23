package com.neuralsoul.model;

import com.neuralsoul.avatar.AvatarTags;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Visible reply text, avatar commands and ordered inline file diffs are separate data. */
public record ChatMessage(String author, String text, List<AvatarTags.Command> avatarCommands,
    LocalTime time, List<InlineDiff> inlineDiffs, List<java.nio.file.Path> attachments) {
  /** UTF-16 character offset in text, as used by String.substring. Equal offsets retain insertion order. */
  public record InlineDiff(int offset, String diff, boolean activity, AgentIssue issue, ToolAction action) {
    public InlineDiff(int offset, String diff, boolean activity, AgentIssue issue) { this(offset,diff,activity,issue,null); }
    public InlineDiff(int offset, String diff, boolean activity) { this(offset,diff,activity,null); }
    public InlineDiff(int offset, String diff) { this(offset, diff, false); }
    public InlineDiff {
      if (offset < 0) throw new IllegalArgumentException("Negative diff offset");
      Objects.requireNonNull(diff, "diff");
    }
  }

  public ChatMessage {
    text = Objects.requireNonNullElse(text, "");
    avatarCommands = List.copyOf(avatarCommands);
    inlineDiffs = List.copyOf(inlineDiffs);
    attachments = List.copyOf(attachments);
    int previous = 0;
    for (InlineDiff diff : inlineDiffs) {
      if (diff.offset() < previous || diff.offset() > text.length())
        throw new IllegalArgumentException("Diff offsets must be ordered and inside the message");
      previous = diff.offset();
    }
  }
  public ChatMessage(String author, String text, List<AvatarTags.Command> commands, LocalTime time, List<InlineDiff> diffs) {
    this(author, text, commands, time, diffs, List.of());
  }
  public static ChatMessage user(String text, List<java.nio.file.Path> attachments) {
    return new ChatMessage("Вы", text, List.of(), LocalTime.now(), List.of(), attachments);
  }
  public ChatMessage(String author, String text) { this(author, text, List.of()); }
  public ChatMessage(String author, String text, List<AvatarTags.Command> commands) {
    this(author, text, commands, LocalTime.now());
  }
  public ChatMessage(String author, String text, List<AvatarTags.Command> commands, LocalTime time) {
    this(author, text, commands, time, List.of());
  }

  public boolean hasVisibleContent() { return !text.isBlank() || !inlineDiffs.isEmpty() || !attachments.isEmpty(); }

  public ChatMessage withAuthor(String value) {
    return new ChatMessage(value, text, avatarCommands, time, inlineDiffs, attachments);
  }

  public ChatMessage withAvatarCommands(List<AvatarTags.Command> commands) {
    return new ChatMessage(author, text, commands, time, inlineDiffs, attachments);
  }

  public ChatMessage appendText(String value) {
    if (value == null || value.isEmpty()) return this;
    return new ChatMessage(author, text + value, avatarCommands, time, inlineDiffs, attachments);
  }

  /** A completed, visible LLM pass starts a new paragraph, not a new chat bubble. */
  public ChatMessage appendParagraph(String value) {
    if (value == null || value.isBlank()) return this;
    return appendText((text.isEmpty() ? "" : "\n\n") + value.strip());
  }

  public ChatMessage appendActivity(String label) {
    if (label == null || label.isBlank()) return this;
    List<InlineDiff> next = new ArrayList<>(inlineDiffs);
    next.add(new InlineDiff(text.length(), label, true));
    return new ChatMessage(author, text, avatarCommands, time, next, attachments);
  }

  /** Replace an existing execution snapshot in situ, preserving its original text offset. */
  public ChatMessage upsertAction(ToolAction action) {
    List<InlineDiff> next = new ArrayList<>(inlineDiffs);
    for (int i = 0; i < next.size(); i++) {
      InlineDiff item = next.get(i);
      if (item.action() != null && item.action().id().equals(action.id())) {
        if (item.action().status() != ToolAction.Status.RUNNING) return this;
        next.set(i, new InlineDiff(item.offset(), "", false, null, action));
        return new ChatMessage(author, text, avatarCommands, time, next, attachments);
      }
    }
    next.add(new InlineDiff(text.length(), "", false, null, action));
    return new ChatMessage(author, text, avatarCommands, time, next, attachments);
  }

  public ChatMessage interruptActions() {
    if (inlineDiffs.stream().noneMatch(item -> item.action() != null && item.action().status() == ToolAction.Status.RUNNING))
      return this;
    List<InlineDiff> next = inlineDiffs.stream().map(item -> item.action() == null ? item :
        new InlineDiff(item.offset(), item.diff(), item.activity(), item.issue(), item.action().interrupt())).toList();
    return new ChatMessage(author, text, avatarCommands, time, next, attachments);
  }

  public ChatMessage appendIssue(AgentIssue issue) {
    List<InlineDiff> next = new ArrayList<>(inlineDiffs);
    next.add(new InlineDiff(text.length(), "", false, issue));
    return new ChatMessage(author,text,avatarCommands,time,next,attachments);
  }

  public ChatMessage appendDiff(String diff) {
    if (diff == null || diff.isBlank()) return this;
    List<InlineDiff> next = new ArrayList<>(inlineDiffs);
    next.add(new InlineDiff(text.length(), diff));
    return new ChatMessage(author, text, avatarCommands, time, next, attachments);
  }
}
