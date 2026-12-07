package com.neuralsoul.pipeline;

import com.neuralsoul.model.AgentGraph;
import com.neuralsoul.service.api.ConversationTurn;
import com.neuralsoul.web.WebSearchAgent;
import java.util.*;
import static com.neuralsoul.model.AgentGraph.RouteType.*;

/** Adapter for the existing SEARCH / FETCH / ANSWER protocol. The graph, not the model,
 * authorizes every actual transition. Retries remain at the same depth (not recursion).
 */
public final class WebResearchRouter implements WebSearchAgent.ResearchRouting {
  private final AgentRouter.Session session;
  private final String web, judge, caller;
  private final int depth;
  private final AgentRouter.Budget calls;
  private AgentRouter.Budget iterations;
  private final ResearchCycleBudget cycle;
  private final int judgeRepeats;
  private AgentRouter.Budget judgeIterations;

  public WebResearchRouter(AgentRouter.Invocation invocation, WebSearchAgent agent) {
    session = invocation.session();
    web = invocation.hop().target().id();
    judge = AgentGraph.reasoningId();
    caller = invocation.hop().source().id();
    depth = invocation.depth() + 1;
    AgentRouter.Hop review = session.require(web, judge, DATA);
    AgentGraph.EdgeSnapshot retryEdge = session.require(judge, web, RETRY).edge();
    calls = session.newBudget();
    iterations = session.newBudget();
    cycle = new ResearchCycleBudget(review.edge().maxIterations(), review.edge().maxSearchCalls(), review.edge().maxFetchCalls(), retryEdge.maxCalls());
    judgeRepeats = session.require(judge, caller, RESULT).edge().maxIterations();
    judgeIterations = session.newBudget();
    if (!agent.matchesModels(invocation.hop().target().modelKey(), review.target().modelKey()))
      throw new AgentRouter.RouteRejected("Запущенные Web Search/Reasoning модели не соответствуют схеме. Перезапустите систему.");
  }

  public static WebSearchAgent.ResearchRouting legacyRouting() {
    return new WebSearchAgent.ResearchRouting() {
      private final AgentRouter.Budget total = new AgentRouter.Budget();
      private final ResearchCycleBudget cycle = new ResearchCycleBudget(
          AgentGraph.defaultIterations(AgentGraph.webSearchId(), AgentGraph.reasoningId()),
          AgentGraph.defaultSearchCalls(), AgentGraph.defaultFetchCalls(),
          AgentGraph.defaultCalls(AgentGraph.reasoningId(), AgentGraph.webSearchId()));
      public void step() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        total.consume("legacy research steps", 128);
      }
      public void queryIteration() { total.consume("query generations", 128); }
      public void initialSearch() { requireOperation(cycle, false); cycle.operation(false); }
      public String review(String currentTask, List<ConversationTurn> turns, WebSearchAgent.ControllerCall controller) throws Exception {
        requireDelivery(cycle); cycle.delivery();
        List<ConversationTurn> prompt = new ArrayList<>(turns);
        prompt.add(new ConversationTurn("system", budgetHint())); return controller.generate(prompt);
      }
      public String retry(String payload, boolean fetch) {
        if (!cycle.canOperate(fetch)) {
          if (fetch) { requireOperation(cycle, true); }
          return restart(payload);
        }
        cycle.operation(fetch); return payload;
      }
      public String restart(String payload) {
        requireRestart(cycle, false); cycle.restart(); cycle.operation(false); return payload;
      }
      public String complete(String report) { return report; }
      public String budgetHint() { return cycle.hint(); }
    };
  }
  private static void requireDelivery(ResearchCycleBudget cycle) {
    if (!cycle.canDeliver()) throw new AgentRouter.LocalBudgetExceeded("Лимит результатов текущего цикла исчерпан");
  }
  private static void requireOperation(ResearchCycleBudget cycle, boolean fetch) {
    if (!cycle.canOperate(fetch)) throw new AgentRouter.LocalBudgetExceeded("Операция запрещена бюджетом цикла");
  }
  private static void requireRestart(ResearchCycleBudget cycle, boolean fetch) {
    if (!cycle.canRestart() || !cycle.freshAllows(fetch))
      throw new AgentRouter.LocalBudgetExceeded("Нет доступного бюджета для " + (fetch ? "FETCH" : "SEARCH") + "; " + cycle.hint());
  }
  @Override public String queryInstruction() { return session.graph().nodes().get(web).instruction(); }

  @Override public void initialSearch() { requireOperation(cycle, false); cycle.operation(false); }

  @Override public void queryIteration() throws InterruptedException {
    session.iteration(iterations, web, -1);
  }
  @Override public void step() throws InterruptedException {
    // Local generation is counted separately; actual graph hops consume the emergency budget.
    session.researchStep();
  }
  @Override public boolean evidenceVisible() {
    AgentGraph.EdgeSnapshot edge = session.require(web, judge, DATA).edge();
    return edge.forwardContext() || edge.inputInstruction().contains("{result}");
  }
  @Override public String review(String currentTask, List<ConversationTurn> turns, WebSearchAgent.ControllerCall controller) throws Exception {
    requireDelivery(cycle);
    judgeIterations.consume("Reasoning self-review", judgeRepeats < 0 ? -1 : judgeRepeats + 1);
    AgentRouter.Hop hop = session.open(web, judge, DATA, depth);
    cycle.delivery();
    List<ConversationTurn> prompt = new ArrayList<>();
    prompt.add(turns.get(0)); // Mandatory controller protocol, not optional task context.
    if (!hop.target().instruction().isBlank()) prompt.add(new ConversationTurn("system", hop.target().instruction()));
    String task = currentTask;
    String evidence = turns.get(turns.size() - 1).content();
    prompt.add(new ConversationTurn("system", budgetHint()));
    prompt.add(new ConversationTurn("user", hop.reviewInput(task, evidence, session.context())));
    return controller.generate(List.copyOf(prompt));
  }

  @Override public String retry(String payload, boolean fetch) throws InterruptedException {
    if (!cycle.canOperate(fetch)) {
      if (fetch) requireOperation(cycle, true);
      return restart(payload);
    }
    AgentRouter.Hop hop = session.researchOperation(judge, web, depth);
    cycle.operation(fetch);
    iterations = session.newBudget();
    judgeIterations = session.newBudget();
    if (fetch) return payload; // Never rewrite a deterministic URL.
    return hop.input(payload, session.context());
  }

  @Override public String restart(String payload) throws InterruptedException {
    requireRestart(cycle, false);
    AgentRouter.Hop hop = session.open(judge, web, RETRY, depth, calls);
    cycle.restart();
    cycle.operation(false);
    iterations = session.newBudget();
    judgeIterations = session.newBudget();
    System.out.println("[WebResearch] New cycle: " + cycle.hint());
    return hop.input(payload, session.context());
  }

  @Override public String budgetHint() { return cycle.hint(); }
  @Override public String complete(String report) throws InterruptedException {
    AgentRouter.Hop hop = session.open(judge, caller, RESULT, depth);
    return hop.input(report, session.context());
  }
}
