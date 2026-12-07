package com.neuralsoul.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

final class AgentGraphTest {
  private static final AgentGraph.Node MAIN = new AgentGraph.Node(
      AgentGraph.mainId(), "Main", "main.gguf", ModelRole.MAIN_LLM, AgentGraph.Node.Kind.MAIN);
  private static final AgentGraph.Node A = new AgentGraph.Node(
      "A", "A", "a.gguf", ModelRole.REASONING, AgentGraph.Node.Kind.MODEL_AGENT);
  private static final AgentGraph.Node B = new AgentGraph.Node(
      "B", "B", "b.gguf", ModelRole.CODING, AgentGraph.Node.Kind.MODEL_AGENT);

  @Test void promptsBelongToDirectedEdge() {
    AgentGraph graph = new AgentGraph();
    AgentGraph.Edge aToB = graph.connect("A", "B");
    AgentGraph.Edge mainToB = graph.connect(AgentGraph.mainId(), "B");
    aToB.inputInstruction.set("from A");
    mainToB.inputInstruction.set("from Main");
    aToB.outputInstruction.set("return to A");

    AgentGraph.Snapshot snapshot = graph.snapshot(List.of(MAIN, A, B));
    assertEquals("from A", snapshot.edge("A", "B").inputInstruction());
    assertEquals("from Main", snapshot.edge(AgentGraph.mainId(), "B").inputInstruction());
    assertEquals("return to A", snapshot.edge("A", "B").outputInstruction());
    assertNull(snapshot.edge("B", "A"), "reverse route must be configured separately");
  }

  @Test void samePhysicalModelCanHaveSelfRouteBetweenLogicalRoles() {
    AgentGraph.Node reasoning = new AgentGraph.Node(
        "MODEL:REASONING:same.gguf", "Reasoning", "same.gguf",
        ModelRole.REASONING, AgentGraph.Node.Kind.MODEL_AGENT);
    AgentGraph graph = new AgentGraph();
    graph.connect(AgentGraph.mainId(), reasoning.id());
    AgentGraph.Snapshot snapshot = graph.snapshot(List.of(
        new AgentGraph.Node(AgentGraph.mainId(), "Main", "same.gguf",
            ModelRole.MAIN_LLM, AgentGraph.Node.Kind.MAIN), reasoning));
    assertNotNull(snapshot.edge(AgentGraph.mainId(), reasoning.id()));
  }

  @Test void intentionallyEmptyGraphDoesNotRestoreDefaults() {
    AgentGraph graph = new AgentGraph();
    graph.ensureDefaultMainRoutes(List.of(MAIN, A));
    assertFalse(graph.edges().isEmpty());
    graph.disconnect(AgentGraph.mainId(), "A");
    graph.ensureDefaultMainRoutes(List.of(MAIN, A));
    assertTrue(graph.edges().isEmpty());
  }

  @Test void nodePositionsAreIndependentFromRoutes() {
    AgentGraph graph = new AgentGraph();
    graph.position("A", 125.5, 48.0);
    assertEquals(125.5, graph.position("A").x());
    assertEquals(48.0, graph.position("A").y());
    graph.removeMissingNodes(List.of("A"));
    assertNotNull(graph.position("A"));
    graph.removeMissingNodes(List.of("B"));
    assertNull(graph.position("A"));
  }

  @Test void requiredArchitectureRouteCannotBeDeletedAsUserRoute() {
    AgentGraph graph = new AgentGraph();
    graph.reconcileRequiredEdges(List.of(AgentGraph.edgeKey("A", "B")));
    assertTrue(graph.edges().get(AgentGraph.edgeKey("A", "B")).required.get());
    graph.disconnect("A", "B");
    assertNotNull(graph.edges().get(AgentGraph.edgeKey("A", "B")));
    graph.reconcileRequiredEdges(List.of());
    assertNull(graph.edges().get(AgentGraph.edgeKey("A", "B")));
  }
}
