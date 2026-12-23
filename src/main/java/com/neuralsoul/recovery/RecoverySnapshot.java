package com.neuralsoul.recovery;

import com.neuralsoul.model.Profile;
import com.neuralsoul.service.api.ConversationTurn;
import com.neuralsoul.service.http.Json;
import com.neuralsoul.memory.MemoryRecord;
import java.time.Instant;
import java.util.*;

/** Versioned, text-only checkpoint; never stores credentials, images or model/tool state. */
public record RecoverySnapshot(UUID owner, UUID id, Instant capturedAt, Profile profile,
    String summary, long summaryCount, List<ConversationTurn> turns, String request, String partial) {
  public RecoverySnapshot {
    Objects.requireNonNull(owner); Objects.requireNonNull(id); Objects.requireNonNull(capturedAt);
    Objects.requireNonNull(profile); Objects.requireNonNull(summary);
    Objects.requireNonNull(request); Objects.requireNonNull(partial);
    turns = List.copyOf(turns);
    if (summaryCount < 0 || turns.size() % 2 != 0) throw new IllegalArgumentException("Invalid recovery context");
    for (int i = 0; i < turns.size(); i++)
      if (!(i % 2 == 0 ? "user" : "assistant").equals(turns.get(i).role()))
        throw new IllegalArgumentException("Invalid recovery role");
  }

  public boolean empty() { return summary.isBlank() && turns.isEmpty() && request.isBlank(); }

  public String encode() {
    return Json.write(Map.of("version", 1, "owner", owner.toString(), "id", id.toString(),
        "capturedAt", capturedAt.toString(), "profile", profile.name(), "summary", summary,
        "summaryCount", summaryCount, "turns", turns.stream()
          .map(t -> Map.of("role", t.role(), "content", t.content())).toList(),
        "request", request, "partial", partial));
  }

  public static RecoverySnapshot decode(String text) {
    Map<String,Object> obj = Json.object(Json.read(text));
    if (!(obj.get("version") instanceof Number n) || n.intValue() != 1)
      throw new IllegalArgumentException("Unknown recovery snapshot version");
    List<ConversationTurn> turns = new ArrayList<>();
    for (Object item : (List<?>) obj.get("turns")) {
      var t = Json.object(item);
      turns.add(new ConversationTurn(Json.text(t.get("role")), Json.text(t.get("content"))));
    }
    return new RecoverySnapshot(UUID.fromString(Json.text(obj.get("owner"))),
        UUID.fromString(Json.text(obj.get("id"))), Instant.parse(Json.text(obj.get("capturedAt"))),
        Profile.valueOf(Json.text(obj.get("profile"))), Json.text(obj.get("summary")),
        ((Number)obj.get("summaryCount")).longValue(), turns,
        Json.text(obj.get("request")), Json.text(obj.get("partial")));
  }

  public List<ConversationTurn> restoredTurns() {
    List<ConversationTurn> result = new ArrayList<>(turns);
    if (!request.isBlank()) {
      result.add(new ConversationTurn("user", request));
      result.add(new ConversationTurn("assistant", partial.isBlank()
          ? "[Ответ не завершён: аварийное завершение NeuralSoul.]"
          : partial + "\n[Ответ не завершён: аварийное завершение NeuralSoul.]"));
    }
    return List.copyOf(result);
  }

  /** Incomplete current request/answer stays in session history, not the vector index. */
  public MemoryRecord memoryRecord() {
    StringJoiner text = new StringJoiner("\n");
    if (!summary.isBlank()) text.add("Сводка контекста: " + summary);
    for (int i = 0; i < turns.size(); i += 2) {
      ConversationTurn user = turns.get(i), answer = turns.get(i + 1);
      if (answer.content().endsWith("[Ответ не завершён: аварийное завершение NeuralSoul.]")
          || answer.content().endsWith("[Ответ был прерван пользователем до завершения.]")) continue;
      text.add("Вы: " + user.content()).add("Nina: " + answer.content());
    }
    return text.length() == 0 ? null : new MemoryRecord(id.toString(), capturedAt, "recovered_context", text.toString());
  }
}
