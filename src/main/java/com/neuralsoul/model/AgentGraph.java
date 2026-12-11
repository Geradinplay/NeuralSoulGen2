package com.neuralsoul.model;

import java.util.*;
import javafx.beans.property.*;
import javafx.collections.*;

/** Profile-owned directed graph of concrete agents and services. */
public final class AgentGraph {
  public record Node(String id, String label, String modelKey, ModelRole role, Kind kind, String description, String instruction) {
    public Node(String id, String label, String modelKey, ModelRole role, Kind kind) { this(id, label, modelKey, role, kind, "", ""); }
    public enum Kind { MAIN, MODEL_AGENT, WEB_SEARCH, MEMORY, FILE_TOOLS, COMMAND_TOOLS, VISION }
    public boolean isModelBacked() { return kind == Kind.MAIN || kind == Kind.MODEL_AGENT; }
  }

  /** Control flow is not the same as model delegation. */
  public enum RouteType {
    TASK("Задача"), DATA("Данные"), RETRY("Повтор"), RESULT("Результат");
    private final String label;
    RouteType(String label) { this.label = label; }
    @Override public String toString() { return label; }
  }

  public record EdgeSnapshot(String sourceId, String targetId, boolean enabled, boolean required, RouteType type,
                             String inputInstruction, String outputInstruction, String callTag, int maxCalls, int maxIterations, int maxSearchCalls, int maxFetchCalls, boolean forwardContext) {
    public EdgeSnapshot(String sourceId, String targetId, boolean enabled, boolean required, RouteType type, String inputInstruction, String outputInstruction, String callTag) {
      this(sourceId, targetId, enabled, required, type, inputInstruction, outputInstruction, callTag, defaultCalls(sourceId, targetId), defaultIterations(sourceId, targetId), defaultSearchCalls(), defaultFetchCalls(), true);
    }
  }

  public static final class Edge {
    private final String sourceId;
    private final String targetId;
    public final ObjectProperty<RouteType> type = new SimpleObjectProperty<>(RouteType.TASK);
    public final BooleanProperty forwardContext = new SimpleBooleanProperty(true);
    public final BooleanProperty enabled = new SimpleBooleanProperty(true);
    public final BooleanProperty required = new SimpleBooleanProperty(false);
    public final IntegerProperty maxCalls = new SimpleIntegerProperty();
    public final IntegerProperty maxIterations = new SimpleIntegerProperty();
    public final IntegerProperty maxSearchCalls = new SimpleIntegerProperty(defaultSearchCalls());
    public final IntegerProperty maxFetchCalls = new SimpleIntegerProperty(defaultFetchCalls());
    public final StringProperty callTag = new SimpleStringProperty("");
    public final StringProperty inputInstruction = new SimpleStringProperty("");
    /** Legacy storage only; never executed. Kept for migration of old profiles. */
    public final StringProperty outputInstruction = new SimpleStringProperty("");

    private Edge(String sourceId, String targetId) {
      this.sourceId = normalizeId(sourceId);
      this.targetId = normalizeId(targetId);
      maxCalls.set(defaultCalls(this.sourceId, this.targetId));
      maxIterations.set(defaultIterations(this.sourceId, this.targetId));
    }

    public String sourceId() { return sourceId; }
    public String targetId() { return targetId; }
    public String key() { return edgeKey(sourceId, targetId); }
    public EdgeSnapshot snapshot() {
      return new EdgeSnapshot(sourceId, targetId, enabled.get(), required.get(), type.get(),
          Objects.toString(inputInstruction.get(), ""), Objects.toString(outputInstruction.get(), ""), Objects.toString(callTag.get(), ""), Math.max(-1, maxCalls.get()), Math.max(-1, maxIterations.get()), Math.max(-1, maxSearchCalls.get()), Math.max(-1, maxFetchCalls.get()), forwardContext.get());
    }
  }

  public record Position(double x, double y) {}

  public record Snapshot(int maxDepth, int maxTransitions, Map<String, Node> nodes,
                         Map<String, EdgeSnapshot> edges) {
    public List<EdgeSnapshot> outgoing(String sourceId) {
      String source = normalizeId(sourceId);
      return edges.values().stream().filter(EdgeSnapshot::enabled)
          .filter(edge -> edge.sourceId().equals(source)).toList();
    }
    public List<EdgeSnapshot> outgoing(String sourceId, RouteType type) {
      return outgoing(sourceId).stream().filter(edge -> edge.type() == type).toList();
    }
    public EdgeSnapshot edge(String sourceId, String targetId) {
      return edges.get(edgeKey(sourceId, targetId));
    }
  }

  public final IntegerProperty maxDepth = new SimpleIntegerProperty(4);
  public final IntegerProperty maxTransitions = new SimpleIntegerProperty(128);
  private final ObservableMap<String, Edge> edges = FXCollections.observableMap(new LinkedHashMap<>());
  private final Map<String, Position> positions = new LinkedHashMap<>();
  private final Set<String> inactive = new LinkedHashSet<>(Set.of(commandToolsId()));
  private final Set<String> disabledVisible = new LinkedHashSet<>();
  public Set<String> disabledVisibleNodes() { return Collections.unmodifiableSet(disabledVisible); }
  public boolean isVisible(String id) { return isActive(id) || disabledVisible.contains(normalizeId(id)); }
  public void setNodeEnabled(String id, boolean enabled) {
    id = normalizeId(id);
    setActive(id, enabled);
    if (enabled) disabledVisible.remove(id); else disabledVisible.add(id);
  }
  private final Map<String,String> names = new LinkedHashMap<>();
  public Set<String> inactiveNodes() { return Collections.unmodifiableSet(inactive); }
  public boolean isActive(String id) { return !inactive.contains(normalizeId(id)); }
  public void setActive(String id, boolean active) { if (active) inactive.remove(normalizeId(id)); else inactive.add(normalizeId(id)); }
  public Map<String,String> names() { return Collections.unmodifiableMap(names); }
  public void name(String id, String value) { if (value == null || value.isBlank()) names.remove(normalizeId(id)); else names.put(normalizeId(id), value.trim()); }
  // Last known model bindings survive model removal or disconnection from the resources page.
  private final Map<String, Node> rememberedNodes = new LinkedHashMap<>();
  public Map<String, Node> rememberedNodes() { return Collections.unmodifiableMap(rememberedNodes); }
  public void rememberNode(Node node) { if (node.modelKey() != null && !node.modelKey().isBlank()) rememberedNodes.put(node.id(), node); }
  public void rememberNodes(Collection<Node> nodes) {
    rememberedNodes.clear();
    for (Node node : nodes) if (isVisible(node.id()) && !customNodes.containsKey(node.id())) rememberNode(node);
  }
  private final Map<String, Node> customNodes = new LinkedHashMap<>();
  public Map<String, Node> customNodes() { return Collections.unmodifiableMap(customNodes); }
  public void putCustomNode(Node node) { customNodes.put(node.id(), node); }
  public void deleteNode(String id) {
    boolean custom = id.startsWith("CUSTOM:");
    deleteCustomNode(id);
    if (!custom) setActive(id, false);
    configured = true;
  }
  public void deleteCustomNode(String id) {
    customNodes.remove(id); rememberedNodes.remove(id); positions.remove(id); names.remove(id); inactive.remove(id); disabledVisible.remove(id);
    edges.values().removeIf(e -> e.sourceId().equals(id) || e.targetId().equals(id));
  }
  private boolean configured;
  private boolean typedTopology;
  public boolean typedTopology() { return typedTopology; }
  public void setTypedTopology(boolean value) { typedTopology = value; }

  public ObservableMap<String, Edge> edges() { return edges; }
  public Map<String, Position> positions() { return Collections.unmodifiableMap(positions); }
  public Position position(String nodeId) { return positions.get(normalizeId(nodeId)); }
  public void clearPositions() { positions.clear(); }
  public void position(String nodeId, double x, double y) {
    if (!Double.isFinite(x) || !Double.isFinite(y)) return;
    positions.put(normalizeId(nodeId), new Position(x, y));
  }
  public boolean configured() { return configured; }
  public void setConfigured(boolean configured) { this.configured = configured; }

  public Edge connect(String sourceId, String targetId) {
    configured = true;
    String source = normalizeId(sourceId), target = normalizeId(targetId);
    if (source.isBlank() || target.isBlank()) throw new IllegalArgumentException("Agent edge requires two nodes");
    return edges.computeIfAbsent(edgeKey(source, target), ignored -> new Edge(source, target));
  }

  /** Move the logical node without losing configured edge prompts or its layout. */
  public void remapNode(String previous, String current) {
    if (previous.equals(current)) return;
    Position position = positions.remove(previous);
    if (position != null) positions.putIfAbsent(current, position);
    for (Edge old : new ArrayList<>(edges.values())) {
      if (!old.sourceId().equals(previous) && !old.targetId().equals(previous)) continue;
      String source = old.sourceId().equals(previous) ? current : old.sourceId();
      String target = old.targetId().equals(previous) ? current : old.targetId();
      edges.remove(old.key());
      if (edges.containsKey(edgeKey(source, target))) continue;
      Edge edge = connect(source, target);
      edge.enabled.set(old.enabled.get());
      edge.required.set(old.required.get());
      edge.type.set(old.type.get());
      edge.callTag.set(old.callTag.get());
      edge.forwardContext.set(old.forwardContext.get());
      edge.maxCalls.set(old.maxCalls.get());
      edge.maxIterations.set(old.maxIterations.get());
      edge.maxSearchCalls.set(old.maxSearchCalls.get());
      edge.maxFetchCalls.set(old.maxFetchCalls.get());
      edge.inputInstruction.set(old.inputInstruction.get());
      edge.outputInstruction.set(old.outputInstruction.get());
    }
  }

  public void disconnect(String sourceId, String targetId) {
    configured = true;
    Edge edge = edges.get(edgeKey(sourceId, targetId));
    if (edge != null && edge.required.get()) return;
    edges.remove(edgeKey(sourceId, targetId));
  }

  public void reconcileRequiredEdges(Collection<String> requiredKeys) {
    Set<String> desired = new LinkedHashSet<>();
    if (requiredKeys != null) for (String key : requiredKeys) desired.add(key);
    List<String> obsolete = edges.entrySet().stream()
        .filter(entry -> entry.getValue().required.get() && !desired.contains(entry.getKey())
            && isActive(entry.getValue().sourceId()) && isActive(entry.getValue().targetId()))
        .map(Map.Entry::getKey).toList();
    obsolete.forEach(edges::remove);
    for (String key : desired) {
      int split = key.indexOf("->");
      if (split <= 0) continue;
      Edge edge = connect(key.substring(0, split), key.substring(split + 2));
      edge.required.set(true);
      edge.enabled.set(true);
    }
  }

  public void removeMissingNodes(Collection<String> nodeIds) {
    Set<String> valid = new HashSet<>();
    if (nodeIds != null) for (String id : nodeIds) valid.add(normalizeId(id));
    edges.entrySet().removeIf(entry -> !valid.contains(entry.getValue().sourceId())
        || !valid.contains(entry.getValue().targetId()));
    positions.keySet().retainAll(valid);
  }

  public void ensureDefaultMainRoutes(Collection<Node> nodes) {
    if (configured || !edges.isEmpty() || nodes == null) return;
    boolean hasMain = nodes.stream().anyMatch(node -> node.kind() == Node.Kind.MAIN);
    if (!hasMain) return;
    configured = true;
    for (Node node : nodes) {
      if (node.kind() != Node.Kind.MAIN && !node.id().equals(reasoningId())) connect(mainId(), node.id());
    }
  }

  public Snapshot snapshot(Collection<Node> availableNodes) {
    LinkedHashMap<String, Node> nodeMap = new LinkedHashMap<>();
    if (availableNodes != null) for (Node node : availableNodes) if (isActive(node.id())) nodeMap.put(normalizeId(node.id()), node);
    LinkedHashMap<String, EdgeSnapshot> edgeMap = new LinkedHashMap<>();
    edges.forEach((key, edge) -> {
      if (nodeMap.containsKey(edge.sourceId()) && nodeMap.containsKey(edge.targetId()))
        edgeMap.put(key, edge.snapshot());
    });
    return new Snapshot(Math.max(1, maxDepth.get()), Math.max(1, maxTransitions.get()),
        Collections.unmodifiableMap(nodeMap), Collections.unmodifiableMap(edgeMap));
  }

  public static boolean validCallTag(String tag) {
    if (tag == null || tag.isBlank() || tag.contains("[[") || tag.contains("]]")
        || tag.contains("|") || tag.codePoints().anyMatch(Character::isISOControl)) return false;
    // Keep the actual built-in protocol namespaces distinct from custom calls.
    // AGENT:WEB_SEARCH and other agent tags are valid user-defined routes.
    return !tag.matches("(?i)(?:ROUTE|MEMORY_RECALL|FILE_TOOL|FILE_SEARCH)(?:\\s*:.*)?")
        && !tag.matches("(?i)AGENT:FILE_SEARCH(?:\\s*:.*)?");
  }

  /** Built-in commands retain their original public syntax for Main LLM. */
  public static String routeTemplate(EdgeSnapshot edge, Snapshot graph) {
    if (!edge.sourceId().equals(mainId()) || edge.type() != RouteType.TASK
        || validCallTag(edge.callTag())) return routeTemplate(edge);
    Node target = graph.nodes().get(edge.targetId());
    if (target == null || target.role() == null || target.kind() == Node.Kind.COMMAND_TOOLS || target.id().startsWith("CUSTOM:")) return routeTemplate(edge);
    ModelRole role = target.role();
    if (!ProfileState.callTemplateRoles().contains(role)) return routeTemplate(edge);
    long count = graph.outgoing(mainId(), RouteType.TASK).stream()
        .filter(other -> !validCallTag(other.callTag()))
        .map(other -> graph.nodes().get(other.targetId()))
        .filter(node -> node != null && node.kind() != Node.Kind.COMMAND_TOOLS && node.role() == role).count();
    // Role-wide syntax must never select an ambiguous concrete target.
    return count == 1 ? ProfileState.defaultAgentCallTemplate(role) : routeTemplate(edge);
  }

  public static String routeTemplate(EdgeSnapshot edge) {
    if (edge.sourceId().equals(mainId()) && edge.type() == RouteType.TASK && validCallTag(edge.callTag()))
      return "[[" + edge.callTag() + "|{task}]]";
    String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
        normalizeId(edge.targetId()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    return "[[ROUTE:" + encoded + "|{task}]]";
  }

  public static boolean isCallRoute(RouteType type) { return type == RouteType.TASK || type == RouteType.RETRY; }
  // -1 means unlimited locally; the session emergency budget still applies.
  public static int defaultCalls(String source, String target) {
    return source.equals(reasoningId()) && target.equals(webSearchId()) ? 2 : -1;
  }
  public static int defaultIterations(String source, String target) {
    return source.equals(webSearchId()) && target.equals(reasoningId()) ? 14 : -1;
  }
  public static int defaultSearchCalls() { return 6; } // SEARCH operations per cycle, including initial search
  public static int defaultFetchCalls() { return 8; }
  public static boolean isWebReview(String source, String target) { return webSearchId().equals(source) && reasoningId().equals(target); }
  public static boolean isWebRetry(String source, String target) { return reasoningId().equals(source) && webSearchId().equals(target); }
  public static String mainId() { return "MAIN"; }
  public static String commandToolsId() { return "SERVICE:COMMAND_TOOLS"; }
  public static String fileToolsId() { return "SERVICE:FILE_TOOLS"; }
  public static String memoryId() { return "SERVICE:MEMORY"; }
  public static String reasoningId() { return "SERVICE:WEB_REASONING"; }
  public static String webSearchId() { return "SERVICE:WEB_SEARCH"; }
  public static String modelRoleId(ModelRole role, String modelKey) {
    return "MODEL:" + Objects.requireNonNull(role).name() + ":" + normalizeModelKey(modelKey);
  }
  public static String edgeKey(String sourceId, String targetId) {
    return normalizeId(sourceId) + "->" + normalizeId(targetId);
  }
  public static String normalizeId(String value) { return Objects.toString(value, "").replace('\\', '/').trim(); }
  public static String normalizeModelKey(String value) { return Objects.toString(value, "").replace('\\', '/').trim(); }
}
