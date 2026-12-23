package com.neuralsoul.runtime;

import com.neuralsoul.model.FlashAttention;
import java.util.Collections;
import java.util.List;

/** Common llama.cpp server parameters for every local model role, including embeddings. */
public record LlamaRuntimeParameters(int ctxSize, int parallel, int batchSize, int ubatchSize,
                                     String cacheTypeK, String cacheTypeV, String flashAttention) {
  public void appendArgs(List<String> command) {
    Collections.addAll(command,
        "--ctx-size", Integer.toString(ctxSize),
        "--parallel", Integer.toString(parallel),
        "--batch-size", Integer.toString(batchSize),
        "--ubatch-size", Integer.toString(ubatchSize),
        "--cache-type-k", cacheTypeK,
        "--cache-type-v", cacheTypeV);
    FlashAttention.appendArgs(command, flashAttention);
  }

  /** Configured context per slot. Actual backend allocation can differ (e.g. extra CLI overrides). */
  public int contextPerSlot() {
    return Math.max(1, ctxSize / Math.max(1, parallel));
  }
}
