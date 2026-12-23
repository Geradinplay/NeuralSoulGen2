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

public final class AppController implements AutoCloseable {
  private static final double DEFAULT_WINDOW_WIDTH = 980;
  private static final double DEFAULT_WINDOW_HEIGHT = 700;
  private final com.neuralsoul.avatar.AvatarRuntime avatarRuntime = new com.neuralsoul.avatar.AvatarRuntime();
  private final ChatController chatController;
  private final FileController files;
  private final FilePermissionController filePermissions;
  private final NavigationController navigationController;
  private final SystemLifecycleController systemLifecycle;
  private final Stage stage;
  private final AppState state;
  private final AssistantBackend backend;
  private final SettingsStore store;
  private final ServiceLocator services;
  private final GenerationPipeline pipeline;
  private final RuntimeLifecycleManager runtimeLifecycle = new RuntimeLifecycleManager();
  private final ModelRuntimeManager runtime = runtimeLifecycle.model();
  private final QdrantRuntimeManager qdrantRuntime = runtimeLifecycle.qdrant();
  private final MemoryEmbeddingRuntimeManager memoryEmbeddingRuntime = runtimeLifecycle.memoryEmbedding();
  private final WebSearchRuntimeManager webSearchRuntime = runtimeLifecycle.webSearch();
  private final WebReasoningRuntimeManager webReasoningRuntime = runtimeLifecycle.webReasoning();
  private final GeneralAgentRuntimeManager generalAgentRuntime = runtimeLifecycle.generalAgents();
  private final SummarizationRuntimeManager summarizationRuntime = runtimeLifecycle.summarization();
  private final WhisperRuntimeManager whisperRuntime = runtimeLifecycle.whisper();
  private final VoiceInputController voiceInput;
  private final WebSearchAgent webSearchAgent = new WebSearchAgent();
  private final WebSearchHistoryStore webSearchHistory = new WebSearchHistoryStore();
  private final MemoryService memory;
  private final MemoryController memoryController;
  private final com.neuralsoul.recovery.ContextRecoveryManager contextRecovery;
  private final BorderPane root = new BorderPane(), content = new BorderPane();
  private final Sidebar sidebar;
  private final ChatPage chat;
  private final Composer composer;
  private final VBox footer;
  private final Button headerSystemButton;
  private final AppHeader appHeader;
  private boolean closed;
  public AppController(Stage stage, AppState state, AssistantBackend backend, SettingsStore store) {
    this(stage, state, backend, store, null);
  }

  public AppController(
      Stage stage,
      AppState state,
      AssistantBackend backend,
      SettingsStore store,
      ServiceLocator services) {
    this.services = services;
    this.pipeline = backend instanceof PipelineBackend p ? p.pipeline() : null;
    this.stage = stage;
    this.state = state;
    this.backend = backend;
    this.store = store;
    this.voiceInput = new VoiceInputController(stage, state, store, services, pipeline, whisperRuntime,
        () -> closed, this::interruptForVoice, this::refreshStatuses, this::send);
    if (pipeline != null) {
      pipeline.setScreenCaptureEnabled(state.screenCaptureEnabled.get());
      state.screenCaptureEnabled.addListener((o,a,b) -> pipeline.setScreenCaptureEnabled(b));
      pipeline.setScreenVisionAvailable(() -> {
        var active = runtime.active();
        return active != null && active.vision().enabled();
      });
    }
    avatarRuntime.setLibrary(state.avatarAnimations);
    avatarRuntime.setEmotions(state.avatarEmotions);
    avatarRuntime.setFps(state.avatarFps.get());
    avatarRuntime.setIdleEnabled(state.avatarIdle.get());
    if (services != null) avatarRuntime.setLipSyncService(services.lipSync());
    avatarRuntime.configureLipSync(state.avatarLipSync.get());
    state.avatarLipSync.addListener((o,a,b)->avatarRuntime.configureLipSync(b));
    memoryController = new MemoryController(state, services);
    this.memory = memoryController.service();
    contextRecovery = pipeline == null ? null : new com.neuralsoul.recovery.ContextRecoveryManager(
        java.nio.file.Path.of(System.getProperty("user.dir"), ".neuralsoul", "context-recovery"),
        memory, QdrantRuntimeManager.PORT);
    if (contextRecovery != null) {
      pipeline.setContextRecovery(contextRecovery);
      var restored = contextRecovery.restored();
      if (restored != null) {
        state.activeProfile.set(restored.profile());
        if (!restored.summary().isBlank())
          state.messages.add(new ChatMessage("Nina", "Восстановленная сводка контекста:\n" + restored.summary()));
        for (var turn : restored.restoredTurns())
          state.messages.add(new ChatMessage("user".equals(turn.role()) ? "Вы" : "Nina", turn.content()));
        state.status.set("Контекст восстановлен после аварийного завершения");
      }
      if (!contextRecovery.healthy()) state.status.set("Аварийное сохранение: проверьте журнал recovery");
    }
    // The Internet workspace is a persistent journal of every real WEB_SEARCH execution.
    // Load the JSON journal once on startup, then persist each new batch before exposing it in UI.
    state.webSearches.setAll(webSearchHistory.load());
    webSearchAgent.setSearchListener(record -> {
      try {
        webSearchHistory.append(record);
      } catch (Exception e) {
        System.out.println("[WebSearch/History] append failed: " + e);
      }
      Platform.runLater(() -> {
        if (!closed) state.webSearches.add(record);
      });
    });
    if (pipeline != null) {
      pipeline.setAvatarCommandHandler(avatarRuntime::enqueue);
      pipeline.setMemory(memory, state.memorySettings);
      pipeline.setFilePermissionHandler(this::requestFilePermission);
      pipeline.setWebSearchAgent(webSearchAgent);
      pipeline.setGeneralAgentRuntime(generalAgentRuntime);
      pipeline.setSummarizationRuntime(summarizationRuntime);
    }
    sidebar = new Sidebar(this::navigate, this::toggleSystem);
    sidebar.setSystemRunning(pipeline != null && pipeline.isRunning());
    chat = new ChatPage(state);
    chatController = new ChatController(stage, state, backend, pipeline, runtime, chat, voiceInput, memoryController, () -> closed, this::refreshStatuses, this::navigate);
    files = new FileController(stage, state, store, this::navigate);
    filePermissions = new FilePermissionController(stage, state, content, chat);
    navigationController = new NavigationController(state, store, memory, sidebar, content, chat, avatarRuntime, voiceInput, pipeline, runtime, webSearchRuntime, webSearchAgent, qdrantRuntime, memoryEmbeddingRuntime, webReasoningRuntime, generalAgentRuntime, files, this::clearWebSearchHistory, this::speakTest);
    systemLifecycle = new SystemLifecycleController(stage, state, store, services, pipeline, runtimeLifecycle, runtime, memory, memoryEmbeddingRuntime, webSearchRuntime, webReasoningRuntime, generalAgentRuntime, summarizationRuntime, whisperRuntime, webSearchAgent, voiceInput, sidebar, qdrantRuntime, this::flushMemory, this::refreshStatuses, this::updateHeaderSystemButton, this::navigate);
    state.memorySettings.summarizeOnContextFull.addListener((o,a,b) -> store.save(state));
    state.showChatRecoverableErrors.addListener((o,a,b) -> store.save(state));
    state.showChatFatalErrors.addListener((o,a,b) -> store.save(state));
    state.showChatToolCalls.addListener((o,a,b) -> store.save(state));
    state.showChatActions.addListener((o,a,b) -> store.save(state));
    state.fileToolApprovalMode.addListener((o,a,b) -> store.save(state));
    state.showChatAnimations.addListener((o,a,b) -> store.save(state));
    state.showChatExpressions.addListener((o,a,b) -> store.save(state));
    headerSystemButton = Ui.button("Запустить систему", "play", this::toggleSystem);
    headerSystemButton.getStyleClass().add("header-system-button");
    updateHeaderSystemButton(pipeline != null && pipeline.isRunning());
    appHeader = new AppHeader(pipeline == null, state, headerSystemButton);
    root.setMinSize(0, 0);
    content.setMinSize(0, 0);
    WindowChrome.installTitleBar(stage, appHeader);
    root.setTop(appHeader);
    ScrollPane navigation = Ui.scroll(sidebar);
    navigation.setFitToHeight(true);
    navigation.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    // Do not reserve the expanded navigation scrollbar gutter in icon-only mode.
    var compactNavigation = sidebar.prefWidthProperty().lessThan(170);
    navigation.prefWidthProperty().bind(javafx.beans.binding.Bindings.when(compactNavigation)
        .then(sidebar.prefWidthProperty().add(2))
        .otherwise(sidebar.prefWidthProperty().add(10)));
    navigation.vbarPolicyProperty().bind(javafx.beans.binding.Bindings.when(compactNavigation)
        .then(ScrollPane.ScrollBarPolicy.NEVER)
        .otherwise(ScrollPane.ScrollBarPolicy.AS_NEEDED));
    navigation.setMinWidth(0);
    root.setLeft(navigation);
    root.setCenter(content);
    Label status = Ui.label("", "status");
    status.textProperty().bind(state.status);
    status.setWrapText(true);
    footer = new VBox(status);
    footer.setPadding(new Insets(0, 16, 0, 16));

    composer =
        new Composer(
            state,
            chatController::sendChatDraft,
            chatController::attachChatFiles,
            this::newChat,
            chatController::cancelGeneration,
            voiceInput::microphone);
    // The input belongs to ChatPage itself, never to the shared application footer.
    // attachComposer wraps it together with the development-mode plan approval panel.
    chat.attachComposer(composer, footer);
    state.planDecisionHandler =
        decision -> {
          if (pipeline != null) pipeline.resolvePlan(pipeline.generationId(), decision);
        };
    state.alwaysListen.addListener((obs, oldValue, enabled) -> {
      store.save(state);
      if (enabled) voiceInput.startContinuousListening(); else voiceInput.stopContinuousListening();
    });
    state.voiceInputMode.addListener((obs, oldValue, mode) -> {
      store.save(state);
      // If buffered phrases already exist and generation has ended, changing the mode must not
      // strand them indefinitely.
      voiceInput.flushBufferedVoiceIfReady();
    });
    Scene scene = new Scene(root, DEFAULT_WINDOW_WIDTH, DEFAULT_WINDOW_HEIGHT);
    scene
        .getStylesheets()
        .add(getClass().getResource("/com/neuralsoul/theme.css").toExternalForm());
    scene
        .getAccelerators()
        .put(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN), this::newChat);
    stage.setScene(scene);
    WindowChrome.installResize(stage, scene, root);
    stage.titleProperty().bind(javafx.beans.binding.Bindings.createStringBinding(
        () -> "NeuralSoul — " + state.displayName(), state.assistantDisplayName));
    sidebar.setDisplayName(state.displayName());
    state.assistantDisplayName.addListener((o, a, b) -> sidebar.setDisplayName(state.displayName()));
    com.neuralsoul.ui.styles.Appearance.install(scene, root, state);
    Runtime.getRuntime().addShutdownHook(
        new Thread(
            () -> {
              try { flushMemory(); } catch (Throwable ignored) {}
            },
            "neuralsoul-memory-flush"));
    WindowSizing.install(stage, null, DEFAULT_WINDOW_WIDTH, DEFAULT_WINDOW_HEIGHT);
    scene
        .widthProperty()
        .addListener(
            (o, old, width) -> {
              sidebar.setCompact(width.doubleValue() < 900);
              appHeader.setCompact(width.doubleValue() < 760);
            });
    state.busy.addListener((obs, old, busy) -> { if (!busy) state.activeRoute.set(""); });
    navigate(contextRecovery != null && contextRecovery.restored() != null ? "Чат" : "Главная");
    chatController.installListener();
  }

  private void updateHeaderSystemButton(boolean running) {
    if (headerSystemButton == null) return;
    headerSystemButton.setText(running ? "Остановить систему" : "Запустить систему");
    headerSystemButton.setGraphic(Icons.of(running ? "stop" : "play"));
    headerSystemButton.setTooltip(new Tooltip(running ? "Остановить NeuralSoul" : "Запустить NeuralSoul"));
    headerSystemButton.setAccessibleText(running ? "Остановить систему" : "Запустить систему");
    headerSystemButton.getStyleClass().remove("system-running");
    if (running) headerSystemButton.getStyleClass().add("system-running");
  }

  public void show() {
    stage.show();
    WindowSizing.fitToScreen(stage);
  }

  private void clearWebSearchHistory() {
    try {
      webSearchHistory.clear();
      state.webSearches.clear();
      state.status.set("История интернет-поиска очищена");
    } catch (Exception e) {
      state.status.set("Не удалось очистить историю поиска: " + e.getMessage());
    }
  }

  private void refreshStatuses() {
    if (services == null || !services.isInitialized()) {
      state.llmStatus.set("Отключён");
      state.sttStatus.set("Отключён");
      state.ttsStatus.set("Отключён");
      return;
    }
    state.llmStatus.set(services.llm().isRunning() ? "Подключён" : "Отключён");
    state.sttStatus.set(services.stt().isRunning() ? "Подключён" : "Отключён");
    try {
      if (services.tts().isRunning()) state.ttsStatus.set("Подключён");
      else if (systemLifecycle.ttsStartupError() != null) state.ttsStatus.set("Ошибка запуска: " + systemLifecycle.ttsStartupError());
      else state.ttsStatus.set("Отключён");
    } catch (Exception ttsError) {
      state.ttsStatus.set("Ошибка настроек TTS: " + GenerationPipeline.message(ttsError));
    }
  }

  private void speakTest(String text) {
    if (pipeline == null || state.busy.get() || text.isBlank()) return;
    state.busy.set(true);
    long version = chatController.version();
    pipeline
        .testSpeech(text)
        .whenComplete(
            (v, e) ->
                Platform.runLater(
                    () -> {
                      if (closed || version != chatController.version()) return;
                      state.busy.set(false);
                      refreshStatuses();
                      state.status.set(
                          e == null ? "Тест TTS завершён" : GenerationPipeline.message(e));
                    }));
  }

  private void refreshModels() {
    if (pipeline == null || state.busy.get()) return;
    state.busy.set(true);
    long version = chatController.version();
    pipeline
        .refreshModels()
        .whenComplete(
            (models, e) ->
                Platform.runLater(
                    () -> {
                      if (closed || version != chatController.version()) return;
                      state.busy.set(false);
                      refreshStatuses();
                      if (e != null) state.status.set(GenerationPipeline.message(e));
                      else {
                        state.availableModels.setAll(models);
                        if ((state.selectedModel.get() == null
                                || state.selectedModel.get().isBlank())
                            && !models.isEmpty()) state.selectedModel.set(models.get(0));
                        state.status.set("Список моделей обновлён");
                        navigate("Модели");
                      }
                    }));
  }

  private void flushMemory() {
    // Request/answer pairs are persisted continuously. Do not duplicate the
    // complete chat as one huge memory record on shutdown.
    memoryController.flush();
  }

  public void send(String message) { chatController.send(message); }
  public void newChat() { chatController.newChat(); }
  private void interruptForVoice() { chatController.interruptForVoice(); }
  public void navigate(String name) { navigationController.navigate(name); }
  private void toggleSystem() { systemLifecycle.toggleSystem(); }
  private com.neuralsoul.files.FilePermissionDecision requestFilePermission(FilePermissionRequest request) { return filePermissions.requestFilePermission(request); }

  @Override
  public synchronized void close() {
    if (closed) return;
    closed = true;
    System.out.println("[Lifecycle] AppController closing");
    avatarRuntime.close();
    memoryController.stopWriter();
    flushMemory();
    voiceInput.stopContinuousListening();
    voiceInput.closeMonitor();
    webSearchAgent.close();
    runtimeLifecycle.close();
    backend.close();
    if (contextRecovery != null) contextRecovery.close();
    try {
      store.save(state);
    } catch (RuntimeException error) {
      System.err.println(error.getMessage());
    }
  }
}
