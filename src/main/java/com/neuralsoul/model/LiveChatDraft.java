package com.neuralsoul.model;

import java.util.ArrayList;
import java.util.List;

/** FX-thread-owned, replaceable tail of the current assistant message. */
public final class LiveChatDraft {
  private int start = -1;

  public ChatMessage append(ChatMessage message, String chunk) {
    if (chunk == null || chunk.isEmpty()) return message;
    if (start < 0) {
      start = message.text().length();
      if (start > 0) chunk = "\n\n" + chunk;
    }
    return message.appendText(chunk);
  }

  /** Replace provisional text with exactly the accepted pass, without duplication. */
  public ChatMessage commit(ChatMessage message, String accepted) {
    if (start < 0) return message.appendParagraph(accepted);
    int offset = Math.min(start, message.text().length());
    String replacement = accepted == null || accepted.isBlank() ? ""
        : (offset == 0 ? "" : "\n\n") + accepted.strip();
    reset();
    String text = message.text().substring(0, offset) + replacement;
    List<ChatMessage.InlineDiff> items = new ArrayList<>();
    // Errors received during a provisional pass survive even if that pass is rejected.
    for (ChatMessage.InlineDiff item : message.inlineDiffs()) {
      items.add(new ChatMessage.InlineDiff(Math.min(item.offset(), text.length()),
          item.diff(), item.activity(), item.issue(), item.action()));
    }
    return new ChatMessage(message.author(), text, message.avatarCommands(), message.time(),
        items, message.attachments());
  }

  public boolean active() { return start >= 0; }
  public void reset() { start = -1; }
}
