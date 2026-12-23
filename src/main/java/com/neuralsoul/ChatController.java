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

final class ChatController {
  private final Stage stage;
  private final AppState state;
  private final AssistantBackend backend;
  private final GenerationPipeline pipeline;
  private final ModelRuntimeManager runtime;
  private final ChatPage chat;
  private final VoiceInputController voiceInput;
  private final MemoryController memoryController;
  private final java.util.function.BooleanSupplier closed;
  private final Runnable refreshStatuses;
  private final java.util.function.Consumer<String> navigate;
  private boolean responseShown;
  private int streamingMessageIndex = -1;
  private int thinkMessageIndex = -1;
  private final LiveChatDraft liveDraft = new LiveChatDraft();
  private final StringBuilder streamingAnswer = new StringBuilder();
  private volatile boolean memoryAgentActive;
  private volatile long memoryAgentVisibleSinceNanos;
  private volatile String pendingMemoryRequest;
  private volatile Profile pendingMemoryProfile = Profile.NORMAL;
  private volatile boolean pendingMemorySuppressed;

  private long conversationVersion;
  long version() { return conversationVersion; }
  ChatController(Stage stage, AppState state, AssistantBackend backend, GenerationPipeline pipeline, ModelRuntimeManager runtime, ChatPage chat, VoiceInputController voiceInput, MemoryController memoryController, java.util.function.BooleanSupplier closed, Runnable refreshStatuses, java.util.function.Consumer<String> navigate) {
    this.stage = stage;
    this.state = state;
    this.backend = backend;
    this.pipeline = pipeline;
    this.runtime = runtime;
    this.chat = chat;
    this.voiceInput = voiceInput;
    this.memoryController = memoryController;
    this.closed = closed;
    this.refreshStatuses = refreshStatuses;
    this.navigate = navigate;
  }
  void installListener() {
    if (pipeline != null) {
      pipeline.addContextListener(usage -> Platform.runLater(() -> {
        if (!closed.getAsBoolean()) state.contextUsage.set(pipeline.contextUsage());
      }));
      Runnable refreshContext = () -> {
        if (state.systemRunning.get() && !state.busy.get()) {
          pipeline.setContextMessageLimit(state.memorySettings.contextMessages.get());
          pipeline.setSummarizeOnContextFull(state.memorySettings.summarizeOnContextFull.get());
          pipeline.refreshContextUsage(state.activeProfile.get(), state.mode.get());
        }
      };
      state.systemRunning.addListener((obs, oldValue, value) -> refreshContext.run());
      state.busy.addListener((obs, oldValue, value) -> {
        if (!value) interruptRunningActions();
        refreshContext.run();
      });
      state.mode.addListener((obs, oldValue, value) -> refreshContext.run());
      state.activeProfile.addListener((obs, oldValue, value) -> refreshContext.run());
      state.memorySettings.contextMessages.addListener((obs, oldValue, value) -> refreshContext.run());
      state.memorySettings.summarizeOnContextFull.addListener((obs, oldValue, value) -> refreshContext.run());
    }
    if (pipeline != null)
      pipeline.addListener(
          event ->
              Platform.runLater(
                  () -> {
                    if (closed.getAsBoolean() || event.generation() != pipeline.generationId()) return;
                    if (event.type() != PipelineEvent.Type.CHUNK) refreshStatuses.run();
                    switch (event.type()) {
                      case STATUS -> {
                        // Do not let low-level pipeline status text replace the active agent name.
                        // While a response is running the footer must consistently show
                        // Generating / Memory Search / etc.
                        if (state.busy.get() && state.activeAgent.get() != AgentType.IDLE) {
                          state.status.set(state.activeAgent.get().displayName());
                        } else {
                          state.status.set(event.text());
                        }
                      }
                      case WARNING -> state.status.set(event.text());
                      case MEMORY_SKIP -> {
                        pendingMemorySuppressed = true;
                        System.out.println("[Memory] UI writer suppression armed: " + event.text());
                      }
                      case ROUTE -> {
                        state.activeRoute.set(event.text());
                        String target = event.text().substring(event.text().indexOf("->") + 2);
                        AgentType type = target.equals(AgentGraph.reasoningId()) ? AgentType.REASONING
                            : target.equals(AgentGraph.webSearchId()) ? AgentType.WEB_SEARCH
                            : target.equals(AgentGraph.mainId()) ? AgentType.MAIN_LLM
                            : target.equals(AgentGraph.fileToolsId()) ? AgentType.FILE_SEARCH
                            : target.equals(AgentGraph.memoryId()) ? AgentType.MEMORY_SEARCH : AgentType.GENERAL;
                        state.activeAgent.set(type);
                        state.status.set(type.displayName());
                      }
                      case AGENT_ISSUE -> updateStreamingReply(ensureStreamingReply().appendIssue(event.issue()));
                      case TOOL_CALL -> updateStreamingReply(ensureStreamingReply().appendActivity(event.text()));
                      case TOOL_ACTION -> updateStreamingReply(ensureStreamingReply().upsertAction(event.action()));
                      case THINK_START -> {
                        memoryAgentActive = true;
                        memoryAgentVisibleSinceNanos = System.nanoTime();
                        if (event.text() != null && event.text().regionMatches(true, 0, "File ", 0, 5))
                          state.activeAgent.set(AgentType.FILE_SEARCH);
                        else if (event.text() != null && event.text().startsWith("Web Search"))
                          state.activeAgent.set(AgentType.WEB_SEARCH);
                        else
                          state.activeAgent.set(AgentType.MEMORY_SEARCH);
                        state.status.set(state.activeAgent.get().displayName());
                        if (streamingMessageIndex >= 0 && streamingMessageIndex < state.messages.size()) {
                          // Keep text Nina already streamed before [[MEMORY_RECALL:...]].
                          // Only the author/status changes while the tool is working.
                          state.messages.set(
                              streamingMessageIndex,
                              streamingStatusMessage());
                        }
                      }
                      case THINK_END -> {
                        // BGE recall is often only ~50-100 ms. JavaFX can process START and END
                        // before a visible pulse, so keep the Memory Agent state on screen briefly.
                        long elapsedMs =
                            (System.nanoTime() - memoryAgentVisibleSinceNanos) / 1_000_000L;
                        long delayMs = Math.max(0L, 450L - elapsedMs);
                        javafx.animation.PauseTransition pause =
                            new javafx.animation.PauseTransition(
                                javafx.util.Duration.millis(delayMs));
                        pause.setOnFinished(
                            ignored -> {
                              if (!memoryAgentActive) return;
                              memoryAgentActive = false;
                              state.activeAgent.set(AgentType.MAIN_LLM);
                              state.status.set(state.activeAgent.get().displayName());
                              if (streamingMessageIndex >= 0
                                  && streamingMessageIndex < state.messages.size()) {
                                state.messages.set(
                                    streamingMessageIndex,
                                    streamingStatusMessage());
                              }
                            });
                        pause.play();
                      }
                      case CLEAR_DRAFT -> {
                        if (liveDraft.active() && streamingMessageIndex >= 0 && streamingMessageIndex < state.messages.size())
                          updateStreamingReply(liveDraft.commit(ensureStreamingReply(), ""));
                        else liveDraft.reset();
                      }
                      case PROGRESS_TEXT -> {
                        updateStreamingReply(liveDraft.commit(ensureStreamingReply(), event.text()));
                      }
                      case FILE_DIFF -> {
                        // This event is emitted only after the actual file commit succeeds.
                        // Record its current text offset; later LLM prose stays below it.
                        updateStreamingReply(ensureStreamingReply().appendDiff(event.text()));
                      }
                      case TRANSCRIPT -> state.messages.add(new ChatMessage("Вы", event.text()));
                      case PLAN -> {
                        // The empty streaming bubble becomes the plan itself; the final
                        // summary arrives later as a separate message (streamingMessageIndex
                        // is released so RESPONSE adds a new bubble instead of overwriting).
                        liveDraft.reset();
                        String planText = "📋 План разработки\n\n" + event.text();
                        if (streamingMessageIndex >= 0 && streamingMessageIndex < state.messages.size()) {
                          state.messages.set(streamingMessageIndex, new ChatMessage("Nina", planText));
                          streamingMessageIndex = -1;
                        } else {
                          state.messages.add(new ChatMessage("Nina", planText));
                        }
                        state.pendingPlan.set(event.text());
                        state.status.set("План готов · ожидает подтверждения");
                      }
                      case CHUNK -> {
                        state.activeRoute.set("");
                        memoryAgentActive = false;
                        state.activeAgent.set(AgentType.MAIN_LLM);
                        updateStreamingReply(liveDraft.append(ensureStreamingReply(), event.text()));
                        state.status.set(state.activeAgent.get().displayName());
                      }
                      case RESPONSE -> {
                        state.activeRoute.set("");
                        memoryAgentActive = false;
                        state.pendingPlan.set(null);
                        // Only final response commands, never intermediate agent output.
                        var commands = event.avatarCommands().stream().map(command ->
                            new com.neuralsoul.avatar.AvatarTags.Command(
                                state.avatarAnimations.containsKey(command.animation()) ? command.animation() : null,
                                state.avatarEmotions.containsKey(command.expression()) ? command.expression() : null))
                            .filter(command -> command.animation() != null || command.expression() != null).toList();
                        // RESPONSE is the final tool-free pass, not the complete on-screen timeline.
                        // Keep earlier prose and all inline diffs; append the final text after them.
                        updateStreamingReply(liveDraft.commit(ensureStreamingReply(), event.text())
                            .withAvatarCommands(commands));
                        responseShown = true;
                        state.activeAgent.set(AgentType.IDLE);
                        state.status.set("");
                        int savedReplyIndex = streamingMessageIndex;
                        long savedReplyVersion=conversationVersion;
                        ChatMessage savedReply = state.messages.get(savedReplyIndex);
                        streamingMessageIndex = -1;
                        streamingAnswer.setLength(0);
                        String memoryRequest = pendingMemoryRequest;
                        Profile memoryProfile = pendingMemoryProfile;
                        boolean skipMemory = pendingMemorySuppressed;
                        pendingMemoryRequest = null;
                        pendingMemorySuppressed = false;
                        if (skipMemory) {
                          System.out.println("[Memory] Background exchange save skipped: unverified web result");
                        } else if (memoryRequest != null && !memoryRequest.isBlank()
                            && event.text() != null && !event.text().isBlank()) {
                          memoryController.saveExchange(memoryProfile, memoryRequest, event.text(), issues -> Platform.runLater(() -> {
                            if(closed.getAsBoolean() || savedReplyVersion!=conversationVersion || savedReplyIndex>=state.messages.size()) return;
                            ChatMessage current=state.messages.get(savedReplyIndex);
                            if(current!=savedReply && !(current.time().equals(savedReply.time()) && current.text().equals(savedReply.text()))) return;
                            for(AgentIssue issue:issues) current=current.appendIssue(issue);
                            state.messages.set(savedReplyIndex,current);
                          }));
                        }
                        streamingMessageIndex = -1;
                        streamingAnswer.setLength(0);
                      }
                    }
                  }));
  }
  // JavaFX thread only. The message itself owns the timeline so UI re-renders and
  // active-agent changes cannot detach diffs from their text positions.
  private void interruptRunningActions() {
    for (int i = state.messages.size() - 1; i >= 0; i--) {
      ChatMessage message = state.messages.get(i);
      if ("Вы".equals(message.author())) break;
      ChatMessage updated = message.interruptActions();
      if (updated != message) state.messages.set(i, updated);
    }
  }

  private ChatMessage ensureStreamingReply() {
    if (streamingMessageIndex < 0 || streamingMessageIndex >= state.messages.size()) {
      liveDraft.reset();
      streamingAnswer.setLength(0);
      streamingMessageIndex = state.messages.size();
      state.messages.add(new ChatMessage("Nina", ""));
    }
    return state.messages.get(streamingMessageIndex).withAuthor("Nina");
  }

  private void updateStreamingReply(ChatMessage reply) {
    streamingAnswer.setLength(0);
    streamingAnswer.append(reply.text());
    state.messages.set(streamingMessageIndex, reply);
  }

  private ChatMessage streamingStatusMessage() {
    ChatMessage reply = state.messages.get(streamingMessageIndex);
    return reply.withAuthor(reply.hasVisibleContent() ? "Nina" : state.activeAgent.get().displayName());
  }

  void attachChatFiles() {
    if (state.busy.get() || state.recording.get()) return;
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Прикрепить файлы к сообщению");
    var files = chooser.showOpenMultipleDialog(stage);
    if (files != null) ChatAttachments.add(state.chatAttachments, files);
  }

  void sendChatDraft(String message) {
    if (state.busy.get() || state.recording.get() || !state.systemRunning.get() || pipeline == null) return;
    var paths = List.copyOf(state.chatAttachments);
    var active = runtime.active();
    boolean vision = active != null && active.vision().enabled();
    boolean cloudVision = vision && active.remote() != null;
    var imagePaths = vision ? paths.stream()
        .filter(p -> com.neuralsoul.service.http.VisionPayload.supported(p, cloudVision)).toList()
        : java.util.List.<java.nio.file.Path>of();
    String request = ChatAttachments.request(message, paths, !imagePaths.isEmpty());
    if (request.isBlank()) return;
    state.chatAttachments.clear();
    send(request, imagePaths, cloudVision, message == null ? "" : message, paths);
  }

  public void send(String message) {
    send(message, java.util.List.of(), false, message, java.util.List.of());
  }

  private void send(String message, java.util.List<java.nio.file.Path> imagePaths, boolean cloudVision, String displayText, java.util.List<java.nio.file.Path> attachments) {
    if (message == null || message.isBlank() || state.busy.get() || state.recording.get()) return;
    if (!state.systemRunning.get()) {
      state.status.set("Сначала запусти систему");
      return;
    }
    pendingMemoryRequest = (message == null || message.isBlank()) ? null : message;
    pendingMemoryProfile = state.activeProfile.get();
    pendingMemorySuppressed = false;
    if (pipeline != null) {
      pipeline.setFileRouteSearchConfig(
          pendingMemoryProfile,
          java.util.List.copyOf(state.fileRoutes(pendingMemoryProfile)),
          !state.fileRoutes(pendingMemoryProfile).isEmpty());
    }
    pipeline.setContextMessageLimit(state.memorySettings.contextMessages.get());
    pipeline.setSummarizeOnContextFull(state.memorySettings.summarizeOnContextFull.get());
    pipeline.setForceAnswerRecovery(state.forceAnswerRecovery.get());
    state.messages.add(ChatMessage.user(displayText, attachments));

    // One response bubble per request. It exists immediately and is reused for
    // Generating -> Memory Agent -> Generating -> Nina.
    liveDraft.reset();
    streamingAnswer.setLength(0);
    // Set the agent BEFORE creating the reusable response bubble. Previously the
    // bubble was created while the agent was still IDLE, so its title was blank
    // until the first streamed chunk arrived.
    state.activeAgent.set(AgentType.MAIN_LLM);
    state.status.set(state.activeAgent.get().displayName());
    streamingMessageIndex = state.messages.size();
    state.messages.add(new ChatMessage(state.activeAgent.get().displayName(), ""));
    state.busy.set(true);
    responseShown = false;
    thinkMessageIndex = -1;
    navigate.accept("Чат");
    // A newly sent message must be visible immediately, before generation starts.
    chat.scrollToBottom();
    try {
      if (backend instanceof PipelineBackend pb)
        complete(pb.send(message, state.selectedModel.get(), state.mode.get(), pendingMemoryProfile, imagePaths, cloudVision));
      else complete(backend.send(message, state.selectedModel.get(), state.mode.get()));
    } catch (RuntimeException e) {
      state.busy.set(false);
      state.status.set(GenerationPipeline.message(e));
    }
  }

  private void complete(CompletionStage<String> result) {
    long version = conversationVersion;
    result.whenComplete(
        (answer, error) ->
            Platform.runLater(
                () -> {
                  if (closed.getAsBoolean() || version != conversationVersion) return;
                  state.busy.set(false);
                  state.pendingPlan.set(null); // plan panel never outlives the generation
                  refreshStatuses.run();
                  if (error != null) {
                    liveDraft.reset();
                    Throwable cause=error;
                    while(cause.getCause()!=null && cause.getCause()!=cause &&
                        !(cause instanceof AgentIssue.Failure)) cause=cause.getCause();
                    if(cause instanceof AgentIssue.Failure) {
                      state.status.set("Генерация остановлена");
                    } else {
                      String text = "Ошибка: " + GenerationPipeline.message(error);
                      state.messages.add(new ChatMessage("Система", text));
                      state.status.set(text);
                    }
                  } else {
                    if (!responseShown) {
                      if (streamingMessageIndex >= 0 && streamingMessageIndex < state.messages.size()) {
                        updateStreamingReply(liveDraft.commit(ensureStreamingReply(), answer));
                        streamingMessageIndex = -1;
                        streamingAnswer.setLength(0);
                      } else {
                        state.messages.add(new ChatMessage("Nina", answer));
                      }
                    }
                    if (pipeline == null) state.status.set("Ответ получен");
                  }
                  voiceInput.flushBufferedVoiceIfReady();
                }));
  }

  void cancelGeneration() {
    conversationVersion++;
    liveDraft.reset();
    streamingMessageIndex = -1;
    thinkMessageIndex = -1;
    streamingAnswer.setLength(0);
    if (pipeline != null) pipeline.cancel();
    state.busy.set(false);
    state.recording.set(false);
    state.status.set("Операция остановлена");
  }

  void interruptForVoice() {
    if (!state.busy.get() || pipeline == null || !pipeline.isGenerating()) return;
    conversationVersion++;
    String partial = streamingAnswer.toString();
    pipeline.cancelPreservingContext(partial);
    if (streamingMessageIndex >= 0 && streamingMessageIndex < state.messages.size()) {
      ChatMessage current = state.messages.get(streamingMessageIndex);
      if (!current.hasVisibleContent()) {
        state.messages.remove(streamingMessageIndex);
      } else {
        state.messages.set(streamingMessageIndex, current.withAuthor("Nina"));
      }
    }
    liveDraft.reset();
    streamingMessageIndex = -1;
    thinkMessageIndex = -1;
    streamingAnswer.setLength(0);
    responseShown = false;
    pendingMemoryRequest = null;
    pendingMemorySuppressed = false;
    state.activeAgent.set(AgentType.IDLE);
    state.busy.set(false);
    state.status.set("Перебивание · слушаю тебя…");
  }

  public void newChat() {
    if (state.busy.get() || state.recording.get()) return;
    int saved = 0;
    if (pipeline != null) {
      try {
        saved = pipeline.flushAndClearConversationContext();
        pipeline.resetConversation();
      } catch (RuntimeException e) {
        state.status.set("Не удалось начать новый чат: " + GenerationPipeline.message(e));
        System.out.println("[Context] new chat failed: " + e);
        return;
      }
    }
    voiceInput.clearVoiceBuffer();
    state.recording.set(false);
    conversationVersion++;
    pendingMemoryRequest = null;
    pendingMemorySuppressed = false;
    liveDraft.reset();
    streamingMessageIndex = -1;
    thinkMessageIndex = -1;
    streamingAnswer.setLength(0);
    responseShown = false;
    state.messages.clear();
    state.chatAttachments.clear();
    state.busy.set(false);
    state.status.set(saved > 0
        ? "Новый чат · сохранено в память: " + saved + " сообщений"
        : "Новый чат");
    navigate.accept("Чат");
  }


}
