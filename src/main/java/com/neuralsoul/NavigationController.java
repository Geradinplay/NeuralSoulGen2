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

final class NavigationController {
  private final AppState state;
  private final SettingsStore store;
  private final MemoryService memory;
  private final Sidebar sidebar;
  private final BorderPane content;
  private final ChatPage chat;
  private final com.neuralsoul.avatar.AvatarRuntime avatarRuntime;
  private final VoiceInputController voiceInput;
  private final GenerationPipeline pipeline;
  private final ModelRuntimeManager runtime;
  private final WebSearchRuntimeManager webSearchRuntime;
  private final WebSearchAgent webSearchAgent;
  private final QdrantRuntimeManager qdrantRuntime;
  private final MemoryEmbeddingRuntimeManager memoryEmbeddingRuntime;
  private final WebReasoningRuntimeManager webReasoningRuntime;
  private final GeneralAgentRuntimeManager generalAgentRuntime;
  private final FileController files;
  private final Runnable clearWebSearchHistory;
  private final java.util.function.Consumer<String> speakTest;
  private ScrollPane avatarScroll;
  private MemoryHubPage memoryHub;
  private ScrollPane memoryScroll;
  private InternetHubPage internetHub;
  private ScrollPane internetScroll;
  private ModelsHubPage modelsHub;
  private ScrollPane modelsScroll;
  private ScrollPane speechGenerationScroll;
  private ScrollPane speechRecognitionScroll;
  NavigationController(AppState state, SettingsStore store, MemoryService memory, Sidebar sidebar, BorderPane content, ChatPage chat, com.neuralsoul.avatar.AvatarRuntime avatarRuntime, VoiceInputController voiceInput, GenerationPipeline pipeline, ModelRuntimeManager runtime, WebSearchRuntimeManager webSearchRuntime, WebSearchAgent webSearchAgent, QdrantRuntimeManager qdrantRuntime, MemoryEmbeddingRuntimeManager memoryEmbeddingRuntime, WebReasoningRuntimeManager webReasoningRuntime, GeneralAgentRuntimeManager generalAgentRuntime, FileController files, Runnable clearWebSearchHistory, java.util.function.Consumer<String> speakTest) {
    this.state = state;
    this.store = store;
    this.memory = memory;
    this.sidebar = sidebar;
    this.content = content;
    this.chat = chat;
    this.avatarRuntime = avatarRuntime;
    this.voiceInput = voiceInput;
    this.pipeline = pipeline;
    this.runtime = runtime;
    this.webSearchRuntime = webSearchRuntime;
    this.webSearchAgent = webSearchAgent;
    this.qdrantRuntime = qdrantRuntime;
    this.memoryEmbeddingRuntime = memoryEmbeddingRuntime;
    this.webReasoningRuntime = webReasoningRuntime;
    this.generalAgentRuntime = generalAgentRuntime;
    this.files = files;
    this.clearWebSearchHistory = clearWebSearchHistory;
    this.speakTest = speakTest;
  }
  private MemoryHubPage memoryHub() {
    if (memoryHub == null) {
      memoryHub = new MemoryHubPage(state, memory, files::attachFile, files::openProject,
          () -> store.save(state));
      memoryScroll = Ui.scroll(memoryHub);
    }
    return memoryHub;
  }

  private InternetHubPage internetHub() {
    if (internetHub == null) {
      internetHub = new InternetHubPage(state, () -> store.save(state), clearWebSearchHistory);
      internetScroll = Ui.scroll(internetHub);
    }
    return internetHub;
  }

  private ModelsHubPage modelsHub() {
    if (modelsHub == null) {
      modelsHub = new ModelsHubPage(state, () -> store.save(state));
      modelsScroll = Ui.scroll(modelsHub);
    }
    return modelsHub;
  }

  private java.util.List<DashboardPage.ServiceView> dashboardServices() {
    var result = new java.util.ArrayList<DashboardPage.ServiceView>();
    boolean starting = state.systemStarting.get(), running = state.systemRunning.get();
    Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    try {
      ModelAssignment main = AgentTopology.mainModel(state, profile);
      for (AgentGraph.Node node : state.agentNodes(profile)) {
        String[] label = node.label().split(" · ", 2);
        String detail = label.length > 1 ? label[1] : "Встроенный инструмент";
        String page = switch (node.kind()) {
          case WEB_SEARCH -> "Интернет";
          case MEMORY -> "Память";
          case FILE_TOOLS -> "Файлы";
          case COMMAND_TOOLS -> "Схематика";
          case VISION -> "Зрение";
          default -> "Модели";
        };
        if (node.id().equals(AgentGraph.reasoningId())) page = "Интернет";
        String status = "Ready";
        if (starting) status = "Starting";
        else if (running) {
          // Read runtime state only outside startup, whose managers hold startup locks.
          boolean ready = switch (node.kind()) {
            case MAIN -> runtime.isRunning();
            case WEB_SEARCH -> webSearchRuntime.isRunning() && webSearchAgent.isReady();
            case MEMORY -> qdrantRuntime.isRunning() && (node.modelKey().isBlank() || memoryEmbeddingRuntime.isRunning());
            case VISION -> state.screenCaptureEnabled.get() && runtime.active() != null && runtime.active().vision().enabled();
            case FILE_TOOLS, COMMAND_TOOLS -> pipeline != null && pipeline.isRunning();
            case MODEL_AGENT -> node.id().equals(AgentGraph.reasoningId())
                ? webReasoningRuntime.isReady()
                : webSearchRuntime.isRunning() && webSearchAgent.matchesSearchModel(node.modelKey())
                    || (main != null && AgentGraph.normalizeModelKey(main.fileName).equals(AgentGraph.normalizeModelKey(node.modelKey()))
                        ? runtime.isRunning() : generalAgentRuntime.isReady(node.modelKey()));
          };
          status = ready ? "Running" : "Error";
        }
        if (node.kind() == AgentGraph.Node.Kind.MEMORY) detail = "Qdrant · " + (node.modelKey().isBlank() ? "FAST" : detail);
        result.add(new DashboardPage.ServiceView(label[0], detail, status, page));
      }
    } catch (RuntimeException ex) {
      result.add(new DashboardPage.ServiceView("Схематика", Objects.toString(ex.getMessage(), "Ошибка конфигурации"), "Error", "Схематика"));
    }
    try {
      boolean enabled = store.configs().stt().runtimeEnabled();
      result.add(new DashboardPage.ServiceView("STT", "Whisper", dashboardStatus(enabled,state.sttStatus.get(),starting,running,true), "Распознавание речи"));
    } catch (Exception ex) { result.add(new DashboardPage.ServiceView("STT", "Ошибка конфигурации", "Error", "Распознавание речи")); }
    try {
      boolean enabled = new com.neuralsoul.config.SpeechGenerationSettingsStore(store.configs().directory()).load().common().enabled();
      result.add(new DashboardPage.ServiceView("TTS", "Генерация речи", dashboardStatus(enabled,state.ttsStatus.get(),starting,running,true), "Генерация речи"));
    } catch (Exception ex) { result.add(new DashboardPage.ServiceView("TTS", "Ошибка конфигурации", "Error", "Генерация речи")); }
    String avatar = avatarRuntime.status();
    result.add(new DashboardPage.ServiceView("Аватар", "VTube Studio · " + avatar, avatar.equals("Подключён и авторизован") ? "Running" : avatar.startsWith("Ошибка") || avatar.contains("отклонена") ? "Error" : avatar.startsWith("Подключение") || avatar.startsWith("Авторизация") || avatar.startsWith("Подтвердите") ? "Starting" : "Offline", "Аватар"));
    return java.util.List.copyOf(result);
  }

  private static String dashboardStatus(boolean enabled, String live, boolean starting, boolean running, boolean optional) {
    if (live.startsWith("Ошибка")) return live;
    if (live.equals("Подключён")) return "Running";
    if (!enabled) return optional ? "Disabled" : "Not configured";
    if (starting) return "Starting";
    return running ? "Error" : "Ready";
  }

  public void navigate(String name) {
    // Legacy navigation calls to the former Voice hub still open recognition.
    if ("Голос".equals(name)) {
      navigate("Распознавание речи");
      return;
    }
    sidebar.select("Файлы".equals(name) ? "Память" :
        "LoRA".equals(name) ? "Модели" : name);
    switch (name) {
      case "Главная" ->
          content.setCenter(
              Ui.scroll(
                  new DashboardPage(
                      state,
                      this::navigate,
                      () -> navigate("Мониторинг"),
                      this::dashboardServices)));
      case "Мониторинг" ->
          content.setCenter(Ui.scroll(new SystemMonitorPage(state)));
      case "Чат" -> content.setCenter(chat);
      case "Аватар" -> {
        if (avatarScroll == null) avatarScroll = Ui.scroll(new AvatarPage(state, avatarRuntime, () -> store.save(state)));
        content.setCenter(avatarScroll);
      }
      case "Персонализация" -> content.setCenter(Ui.scroll(new PersonalizationPage(state, () -> {
        store.save(state);
        state.status.set("Персонализация сохранена");
      })));
      case "Модели" -> {
        modelsHub();
        content.setCenter(modelsScroll);
      }
      // Compatibility for older navigation calls: open the LoRA subpage inside "Модели".
      case "LoRA" -> {
        modelsHub().showLora();
        content.setCenter(modelsScroll);
      }
      case "Текущий промт" ->
          content.setCenter(Ui.scroll(new PromptPage(state, () -> {
            store.save(state);
            state.status.set("Промты сохранены");
          })));
      case "Схематика" -> {
        ScrollPane schematics = Ui.scroll(new AgentsPage(state, () -> {
          store.save(state);
          state.status.set("Схема агентов и промпты связей сохранены");
        }));
        schematics.setFitToHeight(true);
        content.setCenter(schematics);
      }
      case "Память" -> {
        memoryHub();
        content.setCenter(memoryScroll);
      }
      case "Интернет" -> {
        internetHub();
        content.setCenter(internetScroll);
      }
      // Older calls to the removed sidebar item still open the correct subpage.
      case "Файлы" -> {
        memoryHub().showFileMemory();
        content.setCenter(memoryScroll);
      }
      case "Зрение" -> content.setCenter(Ui.scroll(new VisionPage(state, () -> store.save(state))));
      case "Генерация речи" -> {
        if (speechGenerationScroll == null)
          speechGenerationScroll = Ui.scroll(new SpeechGenerationPage(state, store.configs(), speakTest));
        content.setCenter(speechGenerationScroll);
      }
      case "Распознавание речи" -> {
        if (speechRecognitionScroll == null)
          speechRecognitionScroll = Ui.scroll(new VoicePage(
              state, store.configs(), voiceInput::toggleMicrophoneMonitor,
              voiceInput::transcribeFileForVoicePage, voiceInput::saveSttSettings));
        content.setCenter(speechRecognitionScroll);
      }
      default ->
          content.setCenter(
              Ui.scroll(
                  new WorkspacePage(
                      name, state, files::attachFile, files::addTask, files::openProject,
                      () -> store.save(state), clearWebSearchHistory)));
    }
  }

}
