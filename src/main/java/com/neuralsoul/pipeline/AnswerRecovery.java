package com.neuralsoul.pipeline;

import com.neuralsoul.model.AgentIssue;
import com.neuralsoul.service.api.ConversationTurn;
import com.neuralsoul.service.api.LlmCompletionException;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;

/** Turn-scoped recovery budget. Never executes tools; a new inference is restricted to the current pass. */
final class AnswerRecovery {
  static final int MAX_RETRIES = 2;
  private final boolean enabled;
  private int retries;
  AnswerRecovery(boolean enabled) { this.enabled = enabled; }
  boolean enabled() { return enabled; }
  int retries() { return retries; }

  @FunctionalInterface interface Check { void run() throws InterruptedException; }
  @FunctionalInterface interface Attempt { void run(List<ConversationTurn> prompt) throws Exception; }
  @FunctionalInterface interface Compact { boolean run() throws Exception; }
  @FunctionalInterface interface Report { void issue(AgentIssue issue) throws InterruptedException; }

  /**
   * The caller retains the same stream filter across attempts. An unfinished tool
   * marker is discarded rather than concatenated with a new model response.
   * Returns false only when a nonempty partial answer must be preserved.
   */
  boolean execute(String model, List<ConversationTurn> base, Attempt attempt,
                  Supplier<String> draft, Runnable discardPending,
                  Compact compact, Check check, Report report) throws Exception {
    boolean retrying = false;
    while (true) {
      check.run();
      List<ConversationTurn> prompt = retrying ? continuation(base,draft.get()) : base;
      try {
        attempt.run(prompt);
        check.run();
        return true;
      } catch (InterruptedException | CancellationException cancelled) {
        throw cancelled;
      } catch (Exception failure) {
        check.run();
        AgentIssue issue = AgentIssue.from("Main LLM", model, failure);
        boolean context = "TOKEN_LIMIT".equals(issue.type());
        if (!(failure instanceof LlmCompletionException) && !context) throw failure;
        discardPending.run();
        boolean retry = enabled && retries < MAX_RETRIES;
        if (retry && context) {
          // Only retry a rejected prompt when its old history was actually compacted.
          retry = compact.run();
        }
        if (!retry) {
          AgentIssue terminal = issue.recoveryFailed(issue.message()+" "+(enabled
              ? "Восстановление невозможно или лимит попыток исчерпан."
              : "Принудительное восстановление отключено."));
          System.out.println("[AnswerRecovery] stopped: "+issue.type()+" retries="+retries);
          report.issue(terminal);
          if (!draft.get().isBlank()) return false;
          throw new AgentIssue.Failure(terminal);
        }
        retries++;
        System.out.println("[AnswerRecovery] "+issue.type()+" attempt="+retries+"/"+MAX_RETRIES);
        report.issue(issue.withMessage("Восстановление ответа: попытка " + retries + " / " + MAX_RETRIES));
        retrying = true;
      }
    }
  }

  private static List<ConversationTurn> continuation(List<ConversationTurn> base,String partial) {
    List<ConversationTurn> prompt = new ArrayList<>(base);
    // Explicitly preserve the existing tool transcript. A partial generated marker
    // is never inserted; only the already filtered visible prefix is present.
    if (partial != null && !partial.isBlank()) {
      prompt.add(new ConversationTurn("assistant",partial));
      prompt.add(new ConversationTurn("user","The previous answer was interrupted. Continue exactly from its end. "
          + "Do not repeat the existing text or repeat tools already completed. "
          + "If a new tool is necessary, emit only a complete new tool call."));
    } else {
      prompt.add(new ConversationTurn("system","The previous generation ended without a visible answer. "
          + "Complete the original task now with a concise response; keep any reasoning brief. "
          + "Use the existing tool results and do not repeat completed calls."));
    }
    return prompt;
  }
}
