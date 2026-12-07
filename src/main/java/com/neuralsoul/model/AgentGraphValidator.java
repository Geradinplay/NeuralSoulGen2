package com.neuralsoul.model;

import java.util.*;

/** Pure validation shared by the editor, startup and runtime snapshot installation. */
public final class AgentGraphValidator {
  private AgentGraphValidator() {}
  public record Issue(boolean critical, String message, Set<String> routes) {
    public Issue { routes = Set.copyOf(routes); }
  }
  public static List<Issue> validate(AgentGraph.Snapshot graph, boolean requireMain) {
    List<Issue> issues = new ArrayList<>();
    Map<String, List<AgentGraph.EdgeSnapshot>> commands = new LinkedHashMap<>();
    for (AgentGraph.EdgeSnapshot edge : graph.edges().values()) {
      String key = AgentGraph.edgeKey(edge.sourceId(), edge.targetId());
      if (!edge.enabled()) {
        if (edge.required()) issues.add(new Issue(true, "Отключён обязательный маршрут: " + key, Set.of(key)));
        continue;
      }
      if (!graph.nodes().containsKey(edge.sourceId()) || !graph.nodes().containsKey(edge.targetId())) {
        issues.add(new Issue(true, "Несуществующий агент: " + key, Set.of(key))); continue;
      }
      if (edge.sourceId().equals(AgentGraph.mainId()) && edge.type() == AgentGraph.RouteType.TASK) {
        if (!edge.callTag().isBlank() && !AgentGraph.validCallTag(edge.callTag()))
          issues.add(new Issue(true, "Недопустимый тег: " + edge.callTag(), Set.of(key)));
        commands.computeIfAbsent(AgentGraph.routeTemplate(edge, graph), ignored -> new ArrayList<>()).add(edge);
      }
    }
    commands.forEach((command, edges) -> {
      if (edges.size() < 2) return;
      Set<String> keys = new LinkedHashSet<>();
      List<String> names = new ArrayList<>();
      for (AgentGraph.EdgeSnapshot edge : edges) {
        keys.add(AgentGraph.edgeKey(edge.sourceId(), edge.targetId()));
        names.add(graph.nodes().get(edge.sourceId()).label().split(" · ",2)[0] + " → " + graph.nodes().get(edge.targetId()).label().split(" · ",2)[0]);
      }
      issues.add(new Issue(true, "Дублирование тега " + command + ": " + String.join("; ", names), keys));
    });
    if (requireMain && !graph.nodes().containsKey(AgentGraph.mainId()))
      issues.add(new Issue(true, "Не назначена модель Main LLM", Set.of()));
    if (graph.nodes().containsKey(AgentGraph.webSearchId())) {
      if (!graph.nodes().containsKey(AgentGraph.reasoningId())) {
        issues.add(new Issue(true, "Web Search: не назначена модель Reasoning", Set.of()));
      } else if (graph.nodes().containsKey(AgentGraph.mainId())) {
        require(graph, issues, AgentGraph.webSearchId(), AgentGraph.reasoningId(), AgentGraph.RouteType.DATA);
        require(graph, issues, AgentGraph.reasoningId(), AgentGraph.webSearchId(), AgentGraph.RouteType.RETRY);
        require(graph, issues, AgentGraph.reasoningId(), AgentGraph.mainId(), AgentGraph.RouteType.RESULT);
      }
    }
    for (AgentGraph.Node node : graph.nodes().values()) {
      if (node.isModelBacked() && (node.modelKey() == null || node.modelKey().isBlank()))
        issues.add(new Issue(true, "Не назначена модель: " + node.label(), Set.of()));
      if (node.id().equals(AgentGraph.mainId())) continue;
      if (graph.edges().values().stream().noneMatch(e -> e.enabled() && (e.sourceId().equals(node.id()) || e.targetId().equals(node.id()))))
        issues.add(new Issue(false, "Изолированный агент: " + node.label(), Set.of()));
    }
    return List.copyOf(issues);
  }
  private static void require(AgentGraph.Snapshot graph, List<Issue> issues, String from, String to, AgentGraph.RouteType type) {
    AgentGraph.EdgeSnapshot edge = graph.edge(from,to);
    if (edge == null || !edge.enabled() || edge.type() != type)
      issues.add(new Issue(true, "Отсутствует обязательный маршрут: " + from + " → " + to, Set.of(AgentGraph.edgeKey(from,to))));
  }
  public static void requireValid(AgentGraph.Snapshot graph, boolean requireMain) {
    String errors = validate(graph, requireMain).stream().filter(Issue::critical).map(Issue::message).reduce((a,b) -> a + "\n" + b).orElse("");
    if (!errors.isEmpty()) throw new IllegalStateException(errors);
  }
}
