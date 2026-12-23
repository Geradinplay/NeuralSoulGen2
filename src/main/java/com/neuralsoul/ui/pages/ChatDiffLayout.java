package com.neuralsoul.ui.pages;

import com.neuralsoul.model.ChatMessage;
import com.neuralsoul.model.AgentType;
import java.util.*;

/** Presentation-only association; streaming replacements keep their list position. */
final class ChatDiffLayout {
  record Layout(Map<Integer, List<ChatMessage>> attachments, Set<Integer> embedded) {}
  record Part(String text, boolean diff, boolean activity, com.neuralsoul.model.AgentIssue issue, com.neuralsoul.model.ToolAction action) {
    Part(String text, boolean diff, boolean activity, com.neuralsoul.model.AgentIssue issue) { this(text,diff,activity,issue,null); }
    Part(String text, boolean diff, boolean activity) { this(text,diff,activity,null); }
    Part(String text, boolean diff) { this(text, diff, false); }
  }

  /** New replies own their ordered changes; legacy grouping below is only a fallback. */
  static List<Part> timeline(ChatMessage message) { return timeline(message, true); }

  static List<Part> timeline(ChatMessage message, boolean showActivities) {
    return timeline(message,showActivities,true,true);
  }

  static List<Part> timeline(ChatMessage message, boolean showActivities, boolean showRecoverable, boolean showFatal) {
    return timeline(message,showActivities,showRecoverable,showFatal,true);
  }

  static List<Part> timeline(ChatMessage message, boolean showActivities, boolean showRecoverable, boolean showFatal, boolean showActions) {
    if (message.inlineDiffs().isEmpty()) return List.of(new Part(message.text(), false));
    List<Part> parts = new ArrayList<>();
    int from = 0;
    for (ChatMessage.InlineDiff change : message.inlineDiffs()) {
      if (change.action()!=null && !showActions) continue;
      if (change.activity() && !showActivities) continue;
      if (change.issue()!=null && !(change.issue().retryable()?showRecoverable:showFatal)) continue;
      String before = message.text().substring(from, change.offset()).strip();
      if (!before.isEmpty()) parts.add(new Part(before, false));
      parts.add(new Part(change.diff(), !change.activity() && change.issue()==null && change.action()==null, change.activity(),change.issue(),change.action()));
      from = change.offset();
    }
    String after = message.text().substring(from).strip();
    if (!after.isEmpty()) parts.add(new Part(after, false));
    return List.copyOf(parts);
  }

  static Layout group(List<ChatMessage> messages) {
    Map<Integer, List<ChatMessage>> attachments = new HashMap<>();
    Set<Integer> embedded = new HashSet<>();
    int previous = -1;
    List<Integer> pending = new ArrayList<>();
    for (int i = 0; i < messages.size(); i++) {
      ChatMessage message = messages.get(i);
      if ("Вы".equals(message.author())) {
        previous = -1;
        pending.clear(); // Never associate changes with another user turn.
      } else if ("File Diff".equals(message.author())) {
        if (previous >= 0) attach(attachments, embedded, previous, i, messages);
        else pending.add(i);
      } else if (isReply(message)) {
        previous = i;
        for (int index : pending) attach(attachments, embedded, i, index, messages);
        pending.clear();
      }
    }
    return new Layout(attachments, embedded);
  }

  private static boolean isReply(ChatMessage message) {
    String author = message.author();
    if ("Nina".equals(author)) return !message.text().startsWith("📋 План разработки\n\n");
    for (AgentType type : AgentType.values()) {
      if (type != AgentType.IDLE && type.displayName().equals(author)) return true;
    }
    return false;
  }

  private static void attach(Map<Integer, List<ChatMessage>> attachments, Set<Integer> embedded,
                             int reply, int diff, List<ChatMessage> messages) {
    attachments.computeIfAbsent(reply, ignored -> new ArrayList<>()).add(messages.get(diff));
    embedded.add(diff);
  }
}
