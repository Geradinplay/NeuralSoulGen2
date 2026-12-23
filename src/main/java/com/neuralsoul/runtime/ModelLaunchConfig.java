package com.neuralsoul.runtime;

import com.neuralsoul.model.ModelRole;
import java.nio.file.Path;
import java.util.Set;
import java.util.List;

public record ModelLaunchConfig(
    String name,
    Path modelPath,
    String device,
    Set<ModelRole> roles,
    int threads,
    int ctxSize,
    int maxOutputTokens,
    int parallel,
    int batchSize,
    int ubatchSize,
    String cacheTypeK,
    String cacheTypeV,
    String flashAttention,
    String extraLaunchArgs,
    String isolation,
    int maxVramGb,
    boolean automatic,
    boolean allowSwap,
    boolean allowRamOffload,
    List<LoraLaunchConfig> loras,
    com.neuralsoul.service.http.OpenAiConnection.Target remote,
    VisionLaunchConfig vision) {
  public ModelLaunchConfig {
    vision = vision == null ? VisionLaunchConfig.disabled() : vision;
  }

  public LlamaRuntimeParameters llamaParameters() {
    return new LlamaRuntimeParameters(ctxSize, parallel, batchSize, ubatchSize, cacheTypeK, cacheTypeV, flashAttention);
  }

  public int contextPerSlot() {
    return remote == null ? llamaParameters().contextPerSlot() : ctxSize;
  }

  public ModelLaunchConfig withVision(VisionLaunchConfig value) {
    return new ModelLaunchConfig(name, modelPath, device, roles, threads, ctxSize, maxOutputTokens,
        parallel, batchSize, ubatchSize, cacheTypeK, cacheTypeV, flashAttention, extraLaunchArgs,
        isolation, maxVramGb, automatic, allowSwap, allowRamOffload, loras, remote, value);
  }
  public ModelLaunchConfig(String name, Path modelPath, String device, Set<ModelRole> roles,
      int threads, int ctxSize, int maxOutputTokens, int parallel, int batchSize, int ubatchSize,
      String cacheTypeK, String cacheTypeV, String flashAttention, String extraLaunchArgs,
      String isolation, int maxVramGb, boolean automatic, boolean allowSwap, boolean allowRamOffload,
      List<LoraLaunchConfig> loras) {
    this(name, modelPath, device, roles, threads, ctxSize, maxOutputTokens, parallel, batchSize, ubatchSize,
        cacheTypeK, cacheTypeV, flashAttention, extraLaunchArgs, isolation, maxVramGb, automatic,
        allowSwap, allowRamOffload, loras, null, VisionLaunchConfig.disabled());
  }

  public static ModelLaunchConfig cloud(com.neuralsoul.model.ModelAssignment model,
      com.neuralsoul.model.ModelAssignment.ProfileConfig cfg, int maxOutputTokens) {
    var target = model.openAi.snapshot(cfg.remoteModelId());
    return new ModelLaunchConfig(model.name + " / " + target.modelId(), null, "", Set.copyOf(cfg.roles()),
        1, cfg.ctxSize(), maxOutputTokens, 1, 0, 0, "", "", "", "", "", 0, false, false, false,
        List.of(), target, VisionLaunchConfig.disabled());
  }
}
