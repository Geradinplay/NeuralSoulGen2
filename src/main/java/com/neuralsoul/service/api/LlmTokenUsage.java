package com.neuralsoul.service.api;

/** Server-provided usage for one call, when the response contains it. */
public record LlmTokenUsage(int inputTokens,int outputTokens) {
  public LlmTokenUsage {
    if(inputTokens<0 || outputTokens<0) throw new IllegalArgumentException("Negative token usage");
  }
}
