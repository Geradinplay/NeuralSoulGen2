package com.neuralsoul.pipeline;

import com.neuralsoul.model.AgentGraph;
import java.util.*;
import java.util.function.Consumer;

/** The only entry point for graph-controlled transitions. No model-specific protocols here. */
public final class AgentRouter {
  private AgentRouter() {}

  public static class RouteRejected extends IllegalStateException {
    public RouteRejected(String message) { super(message); }
  }

  public static final class LocalBudgetExceeded extends RouteRejected {
    public LocalBudgetExceeded(String message) { super(message); }
  }

  @FunctionalInterface public interface Check { void run() throws InterruptedException; }
  @FunctionalInterface public interface Handler { String execute(Invocation invocation) throws Exception; }
  public record Invocation(Session session, Hop hop, String task, int depth) {}
  public record Hop(AgentGraph.Node source, AgentGraph.Node target, AgentGraph.EdgeSnapshot edge) {
    public String input(String payload) { return input(payload, new AgentExecutionContext(payload)); }
    public String input(String payload, AgentExecutionContext context) {
      boolean data = edge.type() == AgentGraph.RouteType.DATA;
      String task = data || edge.type() == AgentGraph.RouteType.RESULT ? context.originalTask() : payload;
      String result = data || edge.type() == AgentGraph.RouteType.RESULT ? payload : "";
      return render(task, result, payload, context, data);
    }
    public String reviewInput(String task, String evidence, AgentExecutionContext context) {
      return render(task, evidence, evidence, context, true);
    }
    private String render(String task, String result, String payload, AgentExecutionContext context, boolean data) {
      // Tools consume the protocol payload, not a natural-language prompt.
      if (target.kind() == AgentGraph.Node.Kind.FILE_TOOLS || target.kind() == AgentGraph.Node.Kind.COMMAND_TOOLS || target.kind() == AgentGraph.Node.Kind.VISION)
        return Objects.toString(payload, "");
      String template = Objects.toString(edge.inputInstruction(), "").trim();
      Map<String,String> values = Map.of("task", Objects.toString(task, ""), "result", Objects.toString(result, ""),
          "original_task", context.originalTask(), "source", source.label(), "target", target.label());
      java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\{(task|result|original_task|source|target)\\}").matcher(template);
      String rendered = matcher.replaceAll(m -> java.util.regex.Matcher.quoteReplacement(values.get(m.group(1))));

      // DATA/RESULT retain their existing optional forwarding semantics.
      // A TASK/RETRY must carry its task even when context forwarding is disabled.
      if (!edge.forwardContext() && (data || edge.type() == AgentGraph.RouteType.RESULT)) return rendered;
      StringBuilder automatic = new StringBuilder();
      if (edge.forwardContext() && data && !template.contains("{original_task}"))
        automatic.append("ORIGINAL TASK:\n").append(context.originalTask()).append("\n\n");
      boolean hasPayload = data || edge.type() == AgentGraph.RouteType.RESULT ? template.contains("{result}") : template.contains("{task}");
      if (!hasPayload) automatic.append(Objects.toString(payload, ""));
      if (rendered.isBlank()) return automatic.toString().strip();
      return (automatic.toString().strip() + "\n\n" + rendered).strip();
    }
  }

  /** Handlers are registered once by the composition root, not by the individual agents. */
  public static final class Registry {
    private final Map<AgentGraph.Node.Kind, Handler> handlers = new EnumMap<>(AgentGraph.Node.Kind.class);
    public Registry register(AgentGraph.Node.Kind kind, Handler handler) {
      handlers.put(Objects.requireNonNull(kind), Objects.requireNonNull(handler));
      return this;
    }
    private Handler handler(AgentGraph.Node.Kind kind) {
      Handler handler = handlers.get(kind);
      if (handler == null) throw new RouteRejected("Не зарегистрирован обработчик агента: " + kind);
      return handler;
    }
  }

  /** One immutable topology and a shared traversal budget per user request. */
  public static final class Session {
    private final AgentGraph.Snapshot graph;
    private final Check check;
    private final Consumer<Hop> trace;
    private int transitions;
    private final Budget calls = new Budget();
    private final ThreadLocal<AgentExecutionContext> currentContext = new ThreadLocal<>();
    public AgentExecutionContext context() {
      AgentExecutionContext context = currentContext.get();
      return context == null ? new AgentExecutionContext("") : context;
    }
    public interface ContextScope extends AutoCloseable { @Override void close(); }
    public ContextScope enterTask(String task) {
      AgentExecutionContext previous = currentContext.get();
      if (previous == null) currentContext.set(new AgentExecutionContext(task));
      return () -> { if (previous == null) currentContext.remove(); else currentContext.set(previous); };
    }

    /** Each scope is owned by a single invocation, never by the physical model. */
    public Budget newBudget() { return new Budget(); }
    public void iteration(Budget scope, String node, int maxRepeats) throws InterruptedException {
      check.run();
      synchronized (this) {
        String key = "iteration:" + node;
        int limit = maxRepeats < 0 ? -1 : maxRepeats + 1;
        scope.requireAvailable(key, limit);
        // First generation belongs to the incoming route; additional passes count against the fuse.
        if (scope.used(key) > 0) consumeTransition();
        scope.consume(key, limit);
      }
    }
    private void consumeTransition() {
      if (transitions >= graph.maxTransitions()) throw new RouteRejected("Достигнут аварийный лимит переходов: " + graph.maxTransitions());
      transitions++;
    }
    public int internalLimit(String node, String caller) {
      AgentGraph.EdgeSnapshot reverse = graph.edge(node, caller);
      if (reverse != null && reverse.enabled() && !AgentGraph.isCallRoute(reverse.type())) return reverse.maxIterations();
      return graph.outgoing(node).stream().filter(e -> !AgentGraph.isCallRoute(e.type()))
          .mapToInt(AgentGraph.EdgeSnapshot::maxIterations).filter(n -> n >= 0).min().orElse(-1);
    }

    public Session(AgentGraph.Snapshot graph, Check check, Consumer<Hop> trace) {
      this.graph = Objects.requireNonNull(graph);
      this.check = Objects.requireNonNull(check);
      this.trace = Objects.requireNonNull(trace);
    }
    public AgentGraph.Snapshot graph() { return graph; }
    public void checkpoint() throws InterruptedException { check.run(); }
    public synchronized void researchStep() throws InterruptedException {
      check.run();
      // Also bound loops that do not produce a graph hop (e.g. malformed model output).
      if (transitions >= graph.maxTransitions()) throw new RouteRejected("Достигнут аварийный лимит переходов: " + graph.maxTransitions());
    }
    public synchronized int transitions() { return transitions; }
    public List<AgentGraph.EdgeSnapshot> outgoing(String source, AgentGraph.RouteType type) {
      return graph.outgoing(source, type);
    }
    public Hop require(String sourceId, String targetId, AgentGraph.RouteType type) {
      AgentGraph.EdgeSnapshot edge = graph.edge(sourceId, targetId);
      AgentGraph.Node source = graph.nodes().get(AgentGraph.normalizeId(sourceId));
      AgentGraph.Node target = graph.nodes().get(AgentGraph.normalizeId(targetId));
      if (source == null || target == null || edge == null || !edge.enabled() || edge.type() != type)
        throw new RouteRejected("Нет активного маршрута " + type + ": " + sourceId + " → " + targetId);
      return new Hop(source, target, edge);
    }
    public Hop open(String sourceId, String targetId, AgentGraph.RouteType type, int depth) throws InterruptedException {
      return open(sourceId, targetId, type, depth, calls);
    }
    public Hop open(String sourceId, String targetId, AgentGraph.RouteType type, int depth, Budget scope) throws InterruptedException {
      return openInternal(sourceId, targetId, type, depth, scope, true);
    }
    /** An operation inside an existing research cycle is not a new external invocation. */
    public Hop researchOperation(String sourceId, String targetId, int depth) throws InterruptedException {
      return openInternal(sourceId, targetId, AgentGraph.RouteType.RETRY, depth, calls, false);
    }
    private Hop openInternal(String sourceId, String targetId, AgentGraph.RouteType type, int depth, Budget scope, boolean countCall) throws InterruptedException {
      check.run();
      Hop hop = require(sourceId, targetId, type);
      synchronized (this) {
        if (depth > graph.maxDepth()) throw new RouteRejected("Достигнут лимит глубины цепочки: " + graph.maxDepth());
        if (type != AgentGraph.RouteType.RESULT) {
          if (transitions >= graph.maxTransitions()) throw new RouteRejected("Достигнут аварийный лимит переходов: " + graph.maxTransitions());
          if (countCall && AgentGraph.isCallRoute(type)) scope.consume(AgentGraph.edgeKey(sourceId, targetId), hop.edge().maxCalls());
          consumeTransition();
        }
        System.out.println("[AgentRouter] " + transitions + "/" + graph.maxTransitions() + " depth=" + depth
            + " " + type.name() + " " + sourceId + " -> " + targetId);
      }
      trace.accept(hop);
      return hop;
    }
    public String dispatch(Registry registry, String source, String target, AgentGraph.RouteType type,
                           String task, int depth) throws Exception {
      return dispatch(registry, source, target, type, task, depth, calls);
    }
    public String dispatch(Registry registry, String source, String target, AgentGraph.RouteType type,
                           String task, int depth, Budget scope) throws Exception {
      if (type != AgentGraph.RouteType.TASK && type != AgentGraph.RouteType.DATA)
        throw new RouteRejected("Этот маршрут не запускает обработчик: " + type);
      Hop hop = open(source, target, type, depth, scope);
      String input = hop.input(task, context());
      System.out.println("[AgentRouter/Dispatch] source=" + source + " target=" + target
          + " kind=" + hop.target().kind() + " forwardContext=" + hop.edge().forwardContext()
          + "\nraw task:\n" + task + "\nrendered input:\n" + input);
      return registry.handler(hop.target().kind()).execute(new Invocation(this, hop, input, depth));
    }
  }

  /** Counters shared by the router; a fresh scope resets only its own counters. */
  public static final class Budget {
    private final Map<String,Integer> counts = new HashMap<>();
    public synchronized int used(String key) { return counts.getOrDefault(key, 0); }
    public synchronized boolean available(String key, int limit) { return limit < 0 || used(key) < limit; }
    public synchronized void requireAvailable(String key, int limit) {
      if (!available(key, limit)) throw new LocalBudgetExceeded("Лимит " + key + ": " + limit);
    }
    public synchronized void consume(String key, int limit) {
      requireAvailable(key, limit);
      counts.put(key, used(key) + 1);
    }
  }

  public static String format(String template, String placeholder, String payload,
                              AgentGraph.Node source, AgentGraph.Node target) {
    String instruction = Objects.toString(template, "").trim();
    String value = Objects.toString(payload, "");
    if (instruction.isBlank()) return value;
    instruction = instruction.replace("{source}", source == null ? "unknown" : source.label())
        .replace("{target}", target == null ? "unknown" : target.label());
    return instruction.contains(placeholder) ? instruction.replace(placeholder, value) : instruction + "\n\n" + value;
  }
}
