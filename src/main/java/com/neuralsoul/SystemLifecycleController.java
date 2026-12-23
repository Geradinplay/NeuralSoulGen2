package com.neuralsoul;

import com.neuralsoul.model.*;
import com.neuralsoul.pipeline.*;
import com.neuralsoul.files.FilePermissionRequest;
import com.neuralsoul.service.*;
import com.neuralsoul.service.audio.*;
import com.neuralsoul.config.SttConfig;
import com.neuralsoul.runtime.*;
import com.neuralsoul.memory.*;
import com.neuralsoul.ui.components.*;
import com.neuralsoul.ui.styles.UiStyles;
import com.neuralsoul.ui.pages.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import com.neuralsoul.web.WebSearchAgent;
import com.neuralsoul.web.WebSearchHistoryStore;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;

final class SystemLifecycleController {
  private final Stage stage;
  private final AppState state;
  private final SettingsStore store;
  private final ServiceLocator services;
  private final GenerationPipeline pipeline;
  private final RuntimeLifecycleManager runtimeLifecycle;
  private final ModelRuntimeManager runtime;
  private final MemoryService memory;
  private final MemoryEmbeddingRuntimeManager memoryEmbeddingRuntime;
  private final WebSearchRuntimeManager webSearchRuntime;
  private final WebReasoningRuntimeManager webReasoningRuntime;
  private final GeneralAgentRuntimeManager generalAgentRuntime;
  private final SummarizationRuntimeManager summarizationRuntime;
  private final WhisperRuntimeManager whisperRuntime;
  private final WebSearchAgent webSearchAgent;
  private final VoiceInputController voiceInput;
  private final Sidebar sidebar;
  private final QdrantRuntimeManager qdrantRuntime;
  private final Runnable flushMemory;
  private final Runnable refreshStatuses;
  private final java.util.function.Consumer<Boolean> updateHeaderSystemButton;
  private final java.util.function.Consumer<String> navigate;
  private volatile String ttsStartupError;
  String ttsStartupError() { return ttsStartupError; }
  SystemLifecycleController(Stage stage, AppState state, SettingsStore store, ServiceLocator services, GenerationPipeline pipeline, RuntimeLifecycleManager runtimeLifecycle, ModelRuntimeManager runtime, MemoryService memory, MemoryEmbeddingRuntimeManager memoryEmbeddingRuntime, WebSearchRuntimeManager webSearchRuntime, WebReasoningRuntimeManager webReasoningRuntime, GeneralAgentRuntimeManager generalAgentRuntime, SummarizationRuntimeManager summarizationRuntime, WhisperRuntimeManager whisperRuntime, WebSearchAgent webSearchAgent, VoiceInputController voiceInput, Sidebar sidebar, QdrantRuntimeManager qdrantRuntime, Runnable flushMemory, Runnable refreshStatuses, java.util.function.Consumer<Boolean> updateHeaderSystemButton, java.util.function.Consumer<String> navigate) {
    this.stage = stage;
    this.state = state;
    this.store = store;
    this.services = services;
    this.pipeline = pipeline;
    this.runtimeLifecycle = runtimeLifecycle;
    this.runtime = runtime;
    this.memory = memory;
    this.memoryEmbeddingRuntime = memoryEmbeddingRuntime;
    this.webSearchRuntime = webSearchRuntime;
    this.webReasoningRuntime = webReasoningRuntime;
    this.generalAgentRuntime = generalAgentRuntime;
    this.summarizationRuntime = summarizationRuntime;
    this.whisperRuntime = whisperRuntime;
    this.webSearchAgent = webSearchAgent;
    this.voiceInput = voiceInput;
    this.sidebar = sidebar;
    this.qdrantRuntime = qdrantRuntime;
    this.flushMemory = flushMemory;
    this.refreshStatuses = refreshStatuses;
    this.updateHeaderSystemButton = updateHeaderSystemButton;
    this.navigate = navigate;
  }
  void toggleSystem() {
    if (pipeline == null || state.systemStarting.get()) {
      if (pipeline == null) state.status.set("Системный пайплайн недоступен в тестовом режиме");
      return;
    }

    if (state.systemRunning.get()) {
      ttsStartupError = null;
      flushMemory.run();
      voiceInput.stopContinuousListening();
      voiceInput.clearVoiceBuffer();
      voiceInput.stopMonitor();
      state.microphoneMonitor.set(false);
      pipeline.stop();
      webSearchAgent.close();
      runtimeLifecycle.stopAll();
      if (services != null && services.isInitialized()) services.selectMainLlm(null);
      state.systemRunning.set(false);
      sidebar.setSystemRunning(false);
      updateHeaderSystemButton.accept(false);
      updateHeaderSystemButton.accept(false);
      state.busy.set(false);
      state.status.set("Система остановлена");
      refreshStatuses.run();
      return;
    }

    Profile active = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    try {
      List<String> invalidNodes = new java.util.ArrayList<>();
      for (Profile p : Profile.values()) {
        for (String error : AgentTopology.invalidNodes(state,p)) invalidNodes.add(p.label() + ": " + error);
      }
      if (!invalidNodes.isEmpty()) throw new IllegalStateException(String.join("\n",invalidNodes));
      for (Profile p : Profile.values()) {
        try { AgentGraphValidator.requireValid(state.agentGraphSnapshot(p), p == active); }
        catch (IllegalStateException invalid) { throw new IllegalStateException(p.label() + ": " + invalid.getMessage(), invalid); }
      }
    } catch (IllegalStateException invalid) {
      state.status.set("Ошибка схематики: " + invalid.getMessage());
      navigate.accept("Схематика");
      Alert alert = new Alert(Alert.AlertType.ERROR, invalid.getMessage() + "\n\nПроверьте схематику: включите модель, замените её, отключите невалидную ноду или удалите её.", ButtonType.OK);
      alert.initOwner(stage);
      alert.setTitle("Ошибка схематики");
      alert.setHeaderText("Исправьте ошибки схематики перед запуском");
      alert.getDialogPane().getStylesheets().setAll(stage.getScene().getStylesheets());
      alert.getDialogPane().setMinWidth(560);
      TextArea details = new TextArea(invalid.getMessage());
      details.setEditable(false); details.setWrapText(true); details.setPrefRowCount(8);
      alert.getDialogPane().setContent(new VBox(10, details, new Label("Проверьте схематику: включите модель, замените её,\nотключите невалидную ноду или удалите её.")));
      ((Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setText("ОК");
      alert.showAndWait();
      return;
    }
    ttsStartupError = null;
    System.out.println("[System] Start button pressed");
    java.util.concurrent.atomic.AtomicBoolean startupCancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
    StartupDialog startupDialog = new StartupDialog(stage, null, () -> {
      if (!startupCancelled.compareAndSet(false, true)) return;
      System.out.println("[System] EMERGENCY startup stop requested");
      state.status.set("Экстренная остановка запуска…");
      CompletableFuture.runAsync(() -> {
        try { if (pipeline != null) pipeline.stop(); } catch (Throwable ignored) {}
        runtimeLifecycle.stopAll();
      });
    });
    startupDialog.show();
    final String[] startupStage = {"Чтение конфигурации"};
    state.systemStarting.set(true);
    state.busy.set(true);
    state.status.set("Чтение конфигурации…");

    CompletableFuture.runAsync(
            () -> {
              try {
                // Snapshot is made once from the GUI. From this point until Stop,
                // the Models page is locked and the runtime uses this immutable configuration.
                checkStartupCancelled(startupCancelled);
                System.out.println("[System] Reading model configuration from GUI...");
                AutomaticModelPlacement.Plan placementPlan = AutomaticModelPlacement.plan(state);
                placementPlan.printToLog();
                ModelLaunchConfig config = runtime.snapshot(state, placementPlan);
                if (services != null) {
                  if (!services.isInitialized()) services.initialize(store.configs());
                  services.selectMainLlm(null);
                  services.setLlmMaxOutputTokens(config.maxOutputTokens());
                }
                SummarizationRuntimeManager.SummarizationTarget summarizationConfig =
                    summarizationRuntime.snapshot(state, placementPlan);
                ModelLaunchConfig webSearchConfig = webSearchRuntime.snapshot(state, placementPlan);
                WebReasoningRuntimeManager.ReasoningTarget webReasoningConfig =
                    webSearchConfig == null ? null : webReasoningRuntime.snapshot(state, placementPlan);
                Profile startupProfileForModels = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
                String mainModelKey = state.models.stream()
                    .filter(m -> m.generalModel())
                    .filter(m -> {
                      ModelAssignment.ProfileConfig mc = state.modelProfileConfig(startupProfileForModels, m);
                      return mc.enabled() && mc.roles().contains(ModelRole.MAIN_LLM);
                    })
                    .map(m -> m.fileName.replace('\\', '/'))
                    .findFirst().orElse("");
                java.util.List<GeneralAgentRuntimeManager.GeneralLaunch> generalConfigs =
                    generalAgentRuntime.snapshot(state, placementPlan);
                System.out.println("[System] GUI configuration captured");
                startupStatus("Конфигурация прочитана · сохранение настроек…");
                System.out.println("[System] Saving settings...");
                store.save(state);
                checkStartupCancelled(startupCancelled);
                ModelAssignment memoryModel = state.models.stream()
                    .filter(m -> m.memoryOnly && m.enabled.get())
                    .findFirst().orElse(null);
                boolean semanticMemory = memoryModel != null;
                if (memory instanceof ProfileMemoryService profiles) {
                  for (Profile profile : Profile.values()) {
                    MemoryService service = profiles.service(profile);
                    if (service instanceof QdrantMemoryService q) q.setSemanticEnabled(semanticMemory);
                  }
                } else if (memory instanceof QdrantMemoryService q) q.setSemanticEnabled(semanticMemory);
                // Qdrant storage is persistent. Re-indexing every memory on every application start
                // is both redundant and extremely expensive when semantic memory is enabled because
                // every record would be embedded through BGE-M3 again. Explicit import/refresh actions
                // still call MemoryService.synchronize() when a rebuild is actually requested.
                System.out.println("[System] Skipping full memory re-index on startup (persistent Qdrant)");
                SttConfig startupStt = store.configs().stt();
                ModelStartupPlan startupPlan = new ModelStartupPlan(runtimeLifecycle.registry());
                startupPlan.add(new ModelLaunch<>(RuntimeKey.QDRANT, QdrantRuntimeManager.class,
                    "Qdrant Memory Runtime", null, (Void) null, false,
                    (selectedRuntime, ignored) -> selectedRuntime.start()));

                if (semanticMemory) {
                  java.nio.file.Path memoryPath = java.nio.file.Path.of(
                      System.getProperty("user.dir"), "model").resolve(memoryModel.fileName).normalize();
                  String memoryDevice = state.automatic.get()
                      ? placementPlan.device(AutomaticModelPlacement.Purpose.MEMORY,
                          memoryModel.fileName, memoryModel.device.get())
                      : memoryModel.device.get();
                  state.validateCombinedPlacement(memoryDevice);
                  ModelAssignment.ProfileConfig memoryProfile = state.modelProfileConfig(startupProfileForModels, memoryModel);
                  ModelLaunchConfig memorySettings = new ModelLaunchConfig(
                      memoryModel.name, memoryPath, memoryDevice, java.util.Set.copyOf(memoryProfile.roles()),
                      Math.max(1, (int)Math.round(state.threads.get())), Math.max(256, memoryProfile.ctxSize()),
                      Math.max(64, memoryProfile.maxOutputTokens()), Math.max(1, memoryProfile.parallel()),
                      Math.max(32, memoryProfile.batchSize()), Math.max(32, memoryProfile.ubatchSize()),
                      memoryProfile.cacheTypeK(), memoryProfile.cacheTypeV(), memoryProfile.flashAttention(),
                      memoryProfile.extraLaunchArgs(), memoryProfile.isolation(), Math.max(0, (int)Math.round(state.vram.get())),
                      state.automatic.get(), state.allowSwap.get(), state.allowRamOffload.get(), java.util.List.of());
                  startupPlan.add(new ModelLaunch<>(RuntimeKey.MEMORY_SEARCH,
                      MemoryEmbeddingRuntimeManager.class, memoryModel.name, memoryPath,
                      memorySettings, false, MemoryEmbeddingRuntimeManager::start));
                } else {
                  memoryEmbeddingRuntime.stop();
                  System.out.println("[System] Memory Search model disabled; FAST memory remains active");
                }

                startupPlan.add(new ModelLaunch<>(RuntimeKey.MAIN_LLM, ModelRuntimeManager.class,
                    config.name(), config.modelPath(), config, false,
                    ModelRuntimeManager::start));

                startupPlan.add(new ModelLaunch<>(RuntimeKey.SUMMARIZATION,
                    SummarizationRuntimeManager.class, summarizationConfig.displayName(),
                    summarizationConfig.config() == null ? config.modelPath()
                        : summarizationConfig.config().modelPath(),
                    summarizationConfig, false, SummarizationRuntimeManager::start));

                if (startupStt.runtimeEnabled()) {
                  startupPlan.add(new ModelLaunch<>(RuntimeKey.WHISPER_STT,
                      WhisperRuntimeManager.class, java.nio.file.Path.of(startupStt.modelPath()).getFileName().toString(),
                      java.nio.file.Path.of(startupStt.modelPath()), startupStt, true,
                      WhisperRuntimeManager::start));
                } else {
                  whisperRuntime.stop();
                }

                if (webSearchConfig != null) {
                  startupPlan.add(new ModelLaunch<>(RuntimeKey.WEB_REASONING,
                      WebReasoningRuntimeManager.class, webReasoningConfig.displayName(),
                      webReasoningConfig.config() == null ? null : webReasoningConfig.config().modelPath(),
                      webReasoningConfig, false, WebReasoningRuntimeManager::start));
                  startupPlan.add(new ModelLaunch<>(RuntimeKey.WEB_SEARCH,
                      WebSearchRuntimeManager.class, webSearchConfig.name(), webSearchConfig.modelPath(),
                      webSearchConfig, false, WebSearchRuntimeManager::start));
                } else {
                  webSearchAgent.close();
                  webReasoningRuntime.stop();
                  webSearchRuntime.stop();
                  System.out.println("[System] Web Search role is not assigned; agent disabled");
                }

                if (!generalConfigs.isEmpty()) {
                  generalAgentRuntime.prepareStart();
                  for (GeneralAgentRuntimeManager.GeneralLaunch general : generalConfigs) {
                    startupPlan.add(new ModelLaunch<>(RuntimeKey.GENERAL_AGENTS,
                        GeneralAgentRuntimeManager.class, general.displayName(),
                        general.config().modelPath(), general, false,
                        GeneralAgentRuntimeManager::start));
                  }
                } else {
                  generalAgentRuntime.stop();
                  System.out.println("[System] General role is not assigned; agents disabled");
                }

                var ttsSettings = new com.neuralsoul.config.SpeechGenerationSettingsStore(
                    store.configs().directory()).load();
                if (ttsSettings.common().enabled() && services != null) {
                  // TTS is a real runtime in the startup plan, not a lazy pipeline side effect.
                  // Create it before plan execution and attach it to the global lifecycle.
                  if (!services.isInitialized()) services.initialize(store.configs());
                  runtimeLifecycle.attach(RuntimeKey.ZONOS3_TTS, services.tts());
                  java.nio.file.Path ttsModelPath = java.nio.file.Path.of(System.getProperty("user.dir"))
                      .resolve(ttsSettings.cosy().modelPath()).normalize();
                  startupPlan.add(new ModelLaunch<>(RuntimeKey.ZONOS3_TTS,
                      com.neuralsoul.service.api.TtsService.class,
                      "ZONOS3 · " + ttsModelPath.getFileName(), ttsModelPath,
                      ttsSettings, true, (selectedRuntime, ignored) -> selectedRuntime.start()));
                }

                ModelStartupPlan.Listener startupEvents = new ModelStartupPlan.Listener() {
                  @Override public void planReady(java.util.List<ModelLaunch<?, ?>> launches) {
                    Platform.runLater(() -> startupDialog.planReady(launches));
                  }
                  @Override public void starting(ModelLaunch<?, ?> launch, int index, int total) {
                    startupStage[0] = "Загрузка " + launch.displayName();
                    startupStatus("Загрузка " + launch.displayName() + "…");
                    Platform.runLater(() -> startupDialog.modelStarting(launch, index, total));
                  }
                  @Override public void ready(ModelLaunch<?, ?> launch, int index, int total) {
                    Platform.runLater(() -> startupDialog.modelReady(launch, index, total));
                  }
                  @Override public void failed(ModelLaunch<?, ?> launch, int index, int total, Throwable error) {
                    if (launch.runtimeKey() == RuntimeKey.ZONOS3_TTS)
                      ttsStartupError = GenerationPipeline.message(error);
                    Platform.runLater(() -> startupDialog.modelFailed(launch, index, total, error));
                  }
                };
                startupPlan.execute(startupEvents, () -> checkStartupCancelled(startupCancelled));
                pipeline.indexRecoveredContext();
                checkStartupCancelled(startupCancelled);
                if (services != null) services.selectMainLlm(runtime.cloudService());

                if (webSearchConfig != null) {
                  webSearchAgent.configure(webSearchConfig.name(), webSearchConfig.maxOutputTokens(),
                      webReasoningRuntime.service(), webReasoningConfig.displayName(),
                      AgentTopology.webModel(state, startupProfileForModels).fileName, webReasoningConfig.modelKey());
                  System.out.println("[System] Web Search Agent ready; reasoning="
                      + webReasoningConfig.displayName());
                }

                startupStatus("Модели готовы · подготовка пайплайна…");
                System.out.println("[System] Capturing prompt snapshot...");
                Profile startupProfile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
                Set<ModelRole> availableRoles = new LinkedHashSet<>();
                for (ModelAssignment m : state.models) {
                  if (m.memoryOnly) continue; // Memory/file search use their own routes.
                  ModelAssignment.ProfileConfig mc = state.modelProfileConfig(startupProfile, m);
                  if (mc.enabled()) availableRoles.addAll(mc.roles());
                }
                pipeline.setAgentSystemPrompts(state.agentPromptsSnapshot());
                pipeline.setGeneralAgentSystemPrompts(state.generalAgentSystemPromptsSnapshot());
                for (Profile profile : Profile.values())
                  pipeline.setAgentGraph(profile, state.agentGraphSnapshot(profile));
                webSearchAgent.setSystemPrompt(state.agentPrompt(ModelRole.WEB_SEARCH).get());
                pipeline.setAvailableAgentRoles(availableRoles);
                // File Tools are built in and no longer inherit limits from a File Search GGUF.
                pipeline.setFileSearchMaxVisited(120_000);
                pipeline.setMainModelKey(mainModelKey);
                pipeline.setMainContextWindowTokens(config.contextPerSlot());
                pipeline.setMainOutputReserve(config.maxOutputTokens());
                pipeline.setSummarizeOnContextFull(state.memorySettings.summarizeOnContextFull.get());
                pipeline.setForceAnswerRecovery(state.forceAnswerRecovery.get());
                pipeline.setMainParallel(config.parallel());
                pipeline.setPromptSnapshot(
                    state.personalityPrompt(Profile.NORMAL).get(),
                    state.effectiveGeneralPrompt(),
                    state.personalityPrompt(Profile.ROLEPLAY).get(),
                    state.effectiveRoleplayGeneralPrompt(),
                    "",
                    false);
                for (Profile profile : Profile.values()) {
                  pipeline.setProfilePromptSnapshot(profile,
                      state.personalityPrompt(profile).get(), state.effectiveGeneralPrompt(profile));
                  pipeline.setAgentCallTemplates(profile, state.agentCallTemplates(profile));
                  pipeline.setGeneralAgentCallTemplates(
                      profile, state.generalAgentCallTemplates(profile), state.generalAgentNames(profile));
                }
                startupStage[0] = "Запуск GenerationPipeline";
                System.out.println("[System] Starting GenerationPipeline...");
                checkStartupCancelled(startupCancelled);
                pipeline.start();
                checkStartupCancelled(startupCancelled);

                // Model startup is owned by ModelStartupPlan. Audio output is a
                // post-start resource, not a model runtime, so it stays here.
                if (ttsSettings.common().enabled() && services != null && services.isInitialized()
                    && services.tts().isRunning()) {
                  try {
                    services.player().preparePcmOutput(44100, 1);
                    System.out.println("[ZONOS3/Audio] persistent output ready (44100 Hz mono)");
                  } catch (Exception audioError) {
                    System.err.println("[ZONOS3/Audio] pre-open failed; will retry on playback: " + audioError);
                  }
                }
                checkStartupCancelled(startupCancelled);
                if (whisperRuntime.isRunning() && services != null) {
                  try { services.stt().start(); }
                  catch (Exception e) { System.out.println("[Whisper] client connect failed: " + e); }
                }
                System.out.println("[System] GenerationPipeline started");
                // One-shot measured OS/device allocation, not the intended GPU in the GUI.
                // Windows WDDM per-process counters are read only after EVERY runtime is ready.
                startupStage[0] = "Измерение фактической VRAM";
                startupStatus("Измерение фактической памяти GPU по PID процессов…");
                try {
                  java.util.List<com.neuralsoul.hardware.GpuMemoryAudit.Target> audit =
                      new java.util.ArrayList<>();
                  if (runtime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Main LLM: " + (runtime.active() == null ? "unknown" : runtime.active().name()), runtime.pid()));
                  if (memoryEmbeddingRuntime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Memory Search: " + (memoryModel == null ? "BGE" : memoryModel.name), memoryEmbeddingRuntime.pid()));
                  if (whisperRuntime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Whisper: " + java.nio.file.Path.of(startupStt.modelPath()).getFileName(), whisperRuntime.pid()));
                  if (webSearchRuntime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Web Search: " + (webSearchRuntime.active() == null ? "unknown" : webSearchRuntime.active().name()), webSearchRuntime.pid()));
                  if (webReasoningRuntime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Web Reasoning: " + (webReasoningConfig == null ? "unknown" : webReasoningConfig.displayName()), webReasoningRuntime.pid()));
                  if (summarizationRuntime.pid() > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                      "Summary: " + (summarizationConfig == null ? "unknown" : summarizationConfig.displayName()), summarizationRuntime.pid()));
                  for (var entry : generalAgentRuntime.activePids().entrySet()) audit.add(
                      new com.neuralsoul.hardware.GpuMemoryAudit.Target("General: " + entry.getKey(), entry.getValue()));
                  if (services != null && services.isInitialized()
                      && services.tts() instanceof com.neuralsoul.service.tts.RoutingTtsService routing) {
                    long cosyPid = routing.cosyOwnedPid();
                    if (cosyPid > 0) audit.add(new com.neuralsoul.hardware.GpuMemoryAudit.Target(
                        "ZONOS3", cosyPid));
                    else if (routing.isCosyEnabled()) System.out.println(
                        "[GPU/ACTUAL] ZONOS3 has no owned PID (external server or startup failure); "
                        + "cannot safely attribute another process's memory");
                  }
                  com.neuralsoul.hardware.GpuMemoryAudit.printAfterStartup(audit);
                } catch (Throwable auditError) {
                  System.out.println("[GPU/ACTUAL] Audit failed without affecting model startup: " + auditError);
                }
              } catch (Exception e) {
                System.out.println("[System] START FAILED: " + e);
                e.printStackTrace(System.out);
                try { pipeline.stop(); } catch (Exception stopError) {
                  System.out.println("[System] Pipeline cleanup failed: " + stopError);
                }
                webSearchAgent.close();
                runtimeLifecycle.stopAll();
                throw new CompletionException(e);
              }
            })
        .whenComplete(
            (ignored, error) ->
                Platform.runLater(
                    () -> {
                      state.systemStarting.set(false);
                      state.busy.set(false);
                      if (startupCancelled.get()) {
                        System.out.println("[System] Startup cancelled by user");
                        try { pipeline.stop(); } catch (Throwable ignored2) {}
                        webSearchAgent.close();
                        runtimeLifecycle.stopAll();
                        state.systemRunning.set(false);
                        sidebar.setSystemRunning(false);
      updateHeaderSystemButton.accept(false);
                        state.status.set("Запуск системы остановлен");
                        startupDialog.close();
                      } else if (error != null) {
                        System.out.println("[System] Startup completed with ERROR");
                        error.printStackTrace(System.out);
                        state.systemRunning.set(false);
                        sidebar.setSystemRunning(false);
      updateHeaderSystemButton.accept(false);
                        state.status.set(
                            "Не удалось запустить систему: " + GenerationPipeline.message(error)
                                + " · детали в System.out");
                        Throwable cause = error;
                        while (cause.getCause() != null && cause != cause.getCause()) cause = cause.getCause();
                        startupDialog.fail(startupStage[0], cause);
                      } else {
                        System.out.println("[System] Startup completed successfully");
                        state.systemRunning.set(true);
                        sidebar.setSystemRunning(true);
                        updateHeaderSystemButton.accept(true);
                        state.availableModels.setAll(
                            state.models.stream()
                                .filter(m -> m.roles.contains(ModelRole.MAIN_LLM))
                                .map(m -> m.cloudModel() ? m.remoteModelId.get() : m.name)
                                .toList());
                        if (!state.availableModels.isEmpty())
                          state.selectedModel.set(state.availableModels.get(0));
                        state.status.set(ttsStartupError == null
                            ? "Система запущена · Main LLM готова"
                            : "Система запущена · TTS не запущен: " + ttsStartupError);
                        if (state.alwaysListen.get()) voiceInput.startContinuousListening();
                        startupDialog.successAndClose();
                      }
                      refreshStatuses.run();
                    }));
  }

  private static void checkStartupCancelled(java.util.concurrent.atomic.AtomicBoolean cancelled) {
    if (cancelled.get()) throw new CancellationException("Startup cancelled by user");
  }

  private void startupStatus(String text) {
    Platform.runLater(() -> {
      if (state.systemStarting.get()) state.status.set(text);
    });
  }

}
