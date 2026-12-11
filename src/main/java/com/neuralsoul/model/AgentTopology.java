package com.neuralsoul.model;

import java.util.*;
import static com.neuralsoul.model.AgentGraph.RouteType.*;

/** One place for logical node identity, model binding and profile-specific system routes.
 * Runtime startup, settings, the editor and the execution snapshot use this same topology.
 */
public final class AgentTopology {
  private AgentTopology() {}
  private static Profile profile(Profile p) { return p == null ? Profile.NORMAL : p; }

  public static ModelAssignment mainModel(AppState state, Profile p) {
    return find(state, profile(p), ModelRole.MAIN_LLM, null, false);
  }

  public static ModelAssignment webModel(AppState state, Profile p) {
    p = profile(p);
    ModelAssignment selected = null;
    for (ModelAssignment model : state.models) {
      if (!model.webSearchOnly) continue;
      ModelAssignment.ProfileConfig cfg = state.modelProfileConfig(p, model);
      if (!cfg.enabled() || !cfg.roles().contains(ModelRole.WEB_SEARCH)) continue;
      if (selected != null) throw new IllegalStateException("Для профиля " + p.label() + " выбрано несколько Web Search моделей");
      selected = model;
    }
    return selected;
  }

  /** The exact same fallback rules are used by the runtime and the graph. */
  public static ModelAssignment webReasoningModel(AppState state, Profile p) {
    p = profile(p);
    ModelAssignment web = webModel(state, p);
    if (web == null) return null;
    String key = AgentGraph.normalizeModelKey(state.webReasoningModelValue(p, web.fileName));
    ModelAssignment main = mainModel(state, p);
    if (key.isBlank() || ProfileState.MAIN_LLM_REASONING.equals(key)) return main;
    ModelAssignment model = find(state, p, ModelRole.REASONING, key, false);
    return model == null || state.modelProfileConfig(p, model).roles().contains(ModelRole.MAIN_LLM) ? main : model;
  }

  private static ModelAssignment find(AppState state, Profile p, ModelRole role, String key, boolean web) {
    for (ModelAssignment model : state.models) {
      if (web ? !model.webSearchOnly : !model.generalModel()) continue;
      if (key != null && !AgentGraph.normalizeModelKey(model.fileName).equals(key)) continue;
      ModelAssignment.ProfileConfig cfg = state.modelProfileConfig(p, model);
      if (cfg.enabled() && cfg.roles().contains(role)) return model;
    }
    return null;
  }

  public static List<AgentGraph.Node> nodes(AppState state, Profile requested) {
    return allNodes(state, requested).stream().filter(n -> state.agentGraph(profile(requested)).isActive(n.id())).toList();
  }

  public static List<AgentGraph.Node> allNodes(AppState state, Profile requested) {
    Profile p = profile(requested);
    LinkedHashMap<String, AgentGraph.Node> nodes = new LinkedHashMap<>();
    ModelAssignment main = mainModel(state, p), web = webModel(state, p), reasoning = webReasoningModel(state, p);
    if (main == null) main = assignedIncludingDisabled(state,p,ModelRole.MAIN_LLM);
    if (web == null) web = assignedIncludingDisabled(state,p,ModelRole.WEB_SEARCH);
    if (web == null && state.agentGraph(p).isVisible(AgentGraph.webSearchId())) {
      AgentGraph.Node old = state.agentGraph(p).customNodes().get(AgentGraph.webSearchId());
      if (old == null) old = state.agentGraph(p).rememberedNodes().get(AgentGraph.webSearchId());
      if (old != null) {
        String oldKey = old.modelKey();
        web = state.models.stream().filter(m -> m.fileName.equals(oldKey)).findFirst().orElse(null);
      }
    }
    String explicitReasoning = web == null ? "" : AgentGraph.normalizeModelKey(state.webReasoningModelValue(p, web.fileName));
    boolean explicit = !explicitReasoning.isBlank() && !ProfileState.MAIN_LLM_REASONING.equals(explicitReasoning);
    if (explicit) reasoning = state.models.stream().filter(m -> AgentGraph.normalizeModelKey(m.fileName).equals(explicitReasoning)).findFirst().orElse(null);
    else if (reasoning == null && web != null) reasoning = main;
    if (main != null) add(state, p, nodes, AgentGraph.mainId(), "Main LLM", main, ModelRole.MAIN_LLM, AgentGraph.Node.Kind.MAIN);
    if (web != null) add(state, p, nodes, AgentGraph.webSearchId(), "Web Search", web, ModelRole.WEB_SEARCH, AgentGraph.Node.Kind.WEB_SEARCH);
    if (reasoning != null) add(state, p, nodes, AgentGraph.reasoningId(), "Reasoning", reasoning, ModelRole.REASONING, AgentGraph.Node.Kind.MODEL_AGENT);
    else if (web != null && explicit) nodes.put(AgentGraph.reasoningId(), new AgentGraph.Node(AgentGraph.reasoningId(), "Reasoning · " + explicitReasoning, explicitReasoning, ModelRole.REASONING, AgentGraph.Node.Kind.MODEL_AGENT));
    ModelAssignment memory = null;
    for (ModelAssignment model : state.models) {
      ModelAssignment.ProfileConfig cfg = state.modelProfileConfig(p, model);
      for (ModelRole role : cfg.roles()) {
        switch (role) {
          case MAIN_LLM, WEB_SEARCH, FILE_SEARCH -> { }
          case MEMORY -> { if (memory == null || cfg.enabled()) memory = model; }
          default -> {
            if (role == ModelRole.REASONING && model == reasoning) continue;
            add(state, p, nodes, AgentGraph.modelRoleId(role, model.fileName), role.title(), model, role, AgentGraph.Node.Kind.MODEL_AGENT);
          }
        }
      }
    }
    add(state, p, nodes, AgentGraph.memoryId(), "Memory Search", memory, ModelRole.MEMORY, AgentGraph.Node.Kind.MEMORY);
    add(state, p, nodes, AgentGraph.fileToolsId(), "File Tools", null, ModelRole.FILE_SEARCH, AgentGraph.Node.Kind.FILE_TOOLS);
    add(state, p, nodes, AgentGraph.commandToolsId(), "Command Tools", null, ModelRole.FILE_SEARCH, AgentGraph.Node.Kind.COMMAND_TOOLS);
    AgentGraph graph = state.agentGraph(p);
    for (AgentGraph.Node previous : graph.rememberedNodes().values()) {
      AgentGraph.Node current = nodes.get(previous.id());
      if (current != null && !current.modelKey().isBlank()) continue;
      ModelAssignment old = state.models.stream().filter(m -> m.fileName.equals(previous.modelKey())).findFirst().orElse(null);
      if (graph.isVisible(previous.id()) && (!graph.isActive(previous.id()) || old == null || !state.modelProfileConfig(p,old).enabled())) nodes.put(previous.id(), previous);
    }
    for (AgentGraph.Node n : graph.customNodes().values()) {
      boolean fixed = n.id().equals(AgentGraph.mainId()) || n.id().equals(AgentGraph.webSearchId()) || n.id().equals(AgentGraph.memoryId()) || n.id().equals(AgentGraph.reasoningId());
      AgentGraph.Node base = nodes.get(n.id());
      String modelKey = fixed && base != null && !base.modelKey().isBlank() ? base.modelKey() : n.modelKey();
      ModelAssignment model = state.models.stream().filter(a -> a.fileName.equals(modelKey)).findFirst().orElse(null);
      String label = n.label() + (model == null ? "" : " · " + model.displayName(state.modelProfileConfig(p, model).remoteModelId()));
      String key = modelKey;
      nodes.put(n.id(), new AgentGraph.Node(n.id(), label, key, n.role(), n.kind(), n.description(), n.instruction()));
    }
    return nodes.values().stream().map(n -> {
      String name = graph.names().get(n.id());
      if (name == null) return n;
      int separator = n.label().indexOf(" · ");
      return new AgentGraph.Node(n.id(), name + (separator < 0 ? "" : n.label().substring(separator)), n.modelKey(), n.role(), n.kind(), n.description(), n.instruction());
    }).toList();
  }

  private static ModelAssignment assignedIncludingDisabled(AppState state, Profile p, ModelRole role) {
    return state.models.stream().filter(m -> state.modelProfileConfig(p,m).roles().contains(role)).findFirst().orElse(null);
  }

  public static List<AgentGraph.Node> visibleNodes(AppState state, Profile p) {
    return allNodes(state,p).stream().filter(n -> state.agentGraph(p).isVisible(n.id())).toList();
  }

  public static String modelError(AppState state, Profile p, AgentGraph.Node n) {
    if (n.kind() == AgentGraph.Node.Kind.FILE_TOOLS || n.kind() == AgentGraph.Node.Kind.COMMAND_TOOLS || n.kind() == AgentGraph.Node.Kind.VISION) return "";
    if (n.modelKey() == null || n.modelKey().isBlank()) return n.kind() == AgentGraph.Node.Kind.MEMORY ? "" : "Модель не назначена";
    ModelAssignment model = state.models.stream().filter(m -> m.fileName.equals(n.modelKey())).findFirst().orElse(null);
    if (model == null) return "Модель не найдена: " + n.modelKey();
    ModelAssignment.ProfileConfig cfg = state.modelProfileConfig(p,model);
    if (!cfg.enabled()) return "Модель отключена: " + model.name + " (" + model.fileName + ")";
    if (n.id().equals(AgentGraph.webSearchId()) && !cfg.roles().contains(ModelRole.WEB_SEARCH)
        || n.id().equals(AgentGraph.mainId()) && !cfg.roles().contains(ModelRole.MAIN_LLM)
        || n.id().equals(AgentGraph.memoryId()) && !cfg.roles().contains(ModelRole.MEMORY)
        || n.id().equals(AgentGraph.reasoningId()) && !cfg.roles().contains(ModelRole.REASONING) && !cfg.roles().contains(ModelRole.MAIN_LLM))
      return "Модель не назначена на необходимую роль: " + model.name;
    return "";
  }

  public static List<String> invalidNodes(AppState state, Profile p) {
    List<String> errors = new ArrayList<>();
    for (AgentGraph.Node n : nodes(state,p)) {
      String error = modelError(state,p,n);
      if (!error.isBlank()) errors.add(n.label() + " [" + n.id() + "] · " + n.role().title() + ": " + error);
    }
    return errors;
  }

  private static void add(AppState state, Profile profile, Map<String, AgentGraph.Node> nodes, String id, String label,
                          ModelAssignment model, ModelRole role, AgentGraph.Node.Kind kind) {
    nodes.putIfAbsent(id, new AgentGraph.Node(id, label + (model == null ? "" : " · " + model.displayName(state.modelProfileConfig(profile, model).remoteModelId())),
        model == null ? "" : model.fileName, role, kind));
  }

  public static void reconcile(AppState state, Profile requested) {
    Profile p = profile(requested);
    AgentGraph graph = state.agentGraph(p);
    List<AgentGraph.Node> nodes = allNodes(state, p);
    graph.rememberNodes(nodes);
    boolean hadGraph = graph.configured();
    boolean wasTyped = graph.typedTopology();
    AgentGraph.Node reasoning = nodes.stream().filter(n -> n.id().equals(AgentGraph.reasoningId())).findFirst().orElse(null);
    if (reasoning != null && !reasoning.modelKey().isBlank()) {
      String oldId = AgentGraph.modelRoleId(ModelRole.REASONING, reasoning.modelKey());
      graph.remapNode(oldId, AgentGraph.reasoningId());
    }
    graph.ensureDefaultMainRoutes(nodes);
    boolean hasWeb = graph.isActive(AgentGraph.webSearchId()) && nodes.stream().anyMatch(n -> n.id().equals(AgentGraph.webSearchId()));
    boolean hasReasoning = reasoning != null && graph.isActive(AgentGraph.reasoningId());
    boolean hasMain = graph.isActive(AgentGraph.mainId()) && nodes.stream().anyMatch(n -> n.id().equals(AgentGraph.mainId()));
    Map<String, AgentGraph.RouteType> required = new LinkedHashMap<>();
    if (hasWeb && hasReasoning && hasMain) {
      // Migrate old MAIN-as-reasoning connections without deleting the real Main -> Web task route.
      AgentGraph.Edge oldData = graph.edges().get(AgentGraph.edgeKey(AgentGraph.webSearchId(), AgentGraph.mainId()));
      AgentGraph.Edge oldTask = graph.edges().get(AgentGraph.edgeKey(AgentGraph.mainId(), AgentGraph.webSearchId()));
      if (oldTask != null && oldTask.required.get()) oldTask.required.set(false);
      if (oldData != null && oldData.required.get()) {
        String dataKey = AgentGraph.edgeKey(AgentGraph.webSearchId(), AgentGraph.reasoningId());
        if (!graph.edges().containsKey(dataKey)) {
          AgentGraph.Edge migrated = graph.connect(AgentGraph.webSearchId(), AgentGraph.reasoningId());
          migrated.inputInstruction.set(oldData.inputInstruction.get());
          migrated.outputInstruction.set(oldData.outputInstruction.get());
        }
        graph.edges().remove(oldData.key());
      }
      required.put(AgentGraph.edgeKey(AgentGraph.webSearchId(), AgentGraph.reasoningId()), DATA);
      required.put(AgentGraph.edgeKey(AgentGraph.reasoningId(), AgentGraph.webSearchId()), RETRY);
      required.put(AgentGraph.edgeKey(AgentGraph.reasoningId(), AgentGraph.mainId()), RESULT);
    }
    // Old service-to-agent edges were auto-forwarding. Preserve that behaviour as DATA, not TASK.
    if (!graph.typedTopology()) {
      for (AgentGraph.Edge edge : graph.edges().values()) {
        if (edge.required.get()) continue;
        if (isService(edge.sourceId())) edge.type.set(edge.targetId().equals(AgentGraph.mainId()) ? RESULT : DATA);
      }
      // An old default Main -> chosen reasoning edge was implicitly exposed as a direct tool.
      // Preserve explicit legacy routes rather than guessing whether the user added them.
      graph.setTypedTopology(true);
    }
    Set<String> newKeys = new LinkedHashSet<>(required.keySet());
    newKeys.removeAll(graph.edges().keySet());
    boolean suspendedWeb = List.of(AgentGraph.webSearchId(), AgentGraph.reasoningId(), AgentGraph.mainId()).stream().anyMatch(id -> graph.disabledVisibleNodes().contains(id));
    if (!suspendedWeb || !required.isEmpty()) graph.reconcileRequiredEdges(required.keySet());
    required.forEach((key, type) -> {
      AgentGraph.Edge edge = graph.edges().get(key);
      edge.type.set(type);
      if (newKeys.contains(key)) edge.outputInstruction.set("");
    });
    if ((!hadGraph || !wasTyped) && hasMain) {
      for (String service : List.of(AgentGraph.memoryId(), AgentGraph.fileToolsId())) {
        if (graph.edges().containsKey(AgentGraph.edgeKey(service, AgentGraph.mainId()))) continue;
        if (!graph.edges().containsKey(AgentGraph.edgeKey(AgentGraph.mainId(), service))) continue;
        AgentGraph.Edge result = graph.connect(service, AgentGraph.mainId());
        result.type.set(RESULT);
        result.outputInstruction.set("");
      }
    }
    graph.removeMissingNodes(nodes.stream().map(AgentGraph.Node::id).toList());
  }

  private static boolean isService(String id) {
    return id.equals(AgentGraph.webSearchId()) || id.equals(AgentGraph.memoryId()) || id.equals(AgentGraph.fileToolsId());
  }

  public static AgentGraph.Snapshot snapshot(AppState state, Profile p) {
    reconcile(state, p);
    return state.agentGraph(p).snapshot(nodes(state, p));
  }
}
