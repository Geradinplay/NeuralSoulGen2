package com.neuralsoul.pipeline;

import java.util.Objects;

/** One immutable original task per delegated execution, independent of routing budgets. */
public record AgentExecutionContext(String originalTask) {
  public AgentExecutionContext { originalTask = Objects.toString(originalTask, ""); }
}
