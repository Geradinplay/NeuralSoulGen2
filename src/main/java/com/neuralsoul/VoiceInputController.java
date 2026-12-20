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

final class VoiceInputController {
  private final Stage stage;
  private final AppState state;
  private final SettingsStore store;
  private final ServiceLocator services;
  private final GenerationPipeline pipeline;
  private final WhisperRuntimeManager whisperRuntime;
  private final java.util.function.BooleanSupplier closed;
  private final Runnable interruptForVoice, refreshStatuses;
  private final java.util.function.Consumer<String> send;
  private final ContinuousSpeechListener continuousVoice = new ContinuousSpeechListener();
  private final MicrophoneMonitor microphoneMonitor = new MicrophoneMonitor();
  /** Completed WAV phrases waiting to be transcribed. Never drop a phrase just because Whisper is busy. */
  private record PendingVoiceWav(byte[] wav, boolean bufferAfterRecognition) {}
  private final java.util.concurrent.ConcurrentLinkedQueue<PendingVoiceWav> voiceWavQueue =
      new java.util.concurrent.ConcurrentLinkedQueue<>();
  private final java.util.concurrent.atomic.AtomicBoolean voiceTranscriptionWorker =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  private final java.util.concurrent.atomic.AtomicBoolean bufferCurrentVoiceUtterance =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  /** Recognized phrases collected while Main LLM is busy in BUFFER mode. FX thread only. */
  private final Deque<String> bufferedVoiceMessages = new ArrayDeque<>();
  private volatile boolean resumeAlwaysListenAfterManual;
  private volatile boolean manualRecordingShouldBuffer;
  VoiceInputController(Stage stage, AppState state, SettingsStore store, ServiceLocator services,
      GenerationPipeline pipeline, WhisperRuntimeManager whisperRuntime,
      java.util.function.BooleanSupplier closed, Runnable interruptForVoice,
      Runnable refreshStatuses, java.util.function.Consumer<String> send) {
    this.stage = stage;
    this.state = state;
    this.store = store;
    this.services = services;
    this.pipeline = pipeline;
    this.whisperRuntime = whisperRuntime;
    this.closed = closed;
    this.interruptForVoice = interruptForVoice;
    this.refreshStatuses = refreshStatuses;
    this.send = send;
  }

  void stopMonitor() { microphoneMonitor.stop(); }
  void closeMonitor() { microphoneMonitor.close(); }

  void microphone() {
    if (pipeline == null || services == null) {
      state.status.set("Аудиосервис не подключён");
      return;
    }
    if (!state.systemRunning.get()) {
      state.status.set("Сначала запусти систему");
      return;
    }

    if (state.recording.get()) {
      state.recording.set(false);
      state.status.set("Микрофон · подготавливаю запись…");
      final boolean forceBuffer = manualRecordingShouldBuffer;
      manualRecordingShouldBuffer = false;
      CompletableFuture.supplyAsync(() -> {
        try {
          return services.recorder().finishRecording();
        } catch (Exception e) {
          throw new CompletionException(e);
        }
      }).whenComplete((wav, error) -> Platform.runLater(() -> {
        if (error != null) {
          state.status.set("Микрофон: " + GenerationPipeline.message(error));
        } else {
          voiceWavQueue.add(new PendingVoiceWav(wav, forceBuffer));
          drainVoiceWavQueue();
          state.status.set(forceBuffer ? "Микрофон · фраза добавляется в буфер" : "Whisper · распознавание речи…");
        }
        if (resumeAlwaysListenAfterManual && state.alwaysListen.get() && state.systemRunning.get()) {
          resumeAlwaysListenAfterManual = false;
          javafx.animation.PauseTransition resume =
              new javafx.animation.PauseTransition(javafx.util.Duration.millis(300));
          resume.setOnFinished(e -> startContinuousListening());
          resume.play();
        }
      }));
      return;
    }

    boolean generating = pipeline.isGenerating();
    if (generating && state.voiceInputMode.get() == VoiceInputMode.INTERRUPT) {
      interruptForVoice.run();
      generating = false;
    }
    manualRecordingShouldBuffer = generating && state.voiceInputMode.get() == VoiceInputMode.BUFFER;
    resumeAlwaysListenAfterManual = state.alwaysListen.get() && continuousVoice.isRunning();
    stopContinuousListening();
    try {
      if (!services.isInitialized()) services.initialize(store.configs());
      services.recorder().start();
      state.recording.set(true);
      state.status.set(manualRecordingShouldBuffer
          ? "Запись микрофона · текущий ответ продолжает генерироваться"
          : "Запись микрофона · нажми микрофон ещё раз для отправки");
    } catch (Exception e) {
      manualRecordingShouldBuffer = false;
      state.recording.set(false);
      state.status.set("Микрофон: " + GenerationPipeline.message(e));
      if (resumeAlwaysListenAfterManual && state.alwaysListen.get()) {
        resumeAlwaysListenAfterManual = false;
        startContinuousListening();
      }
    }
  }

  void transcribeFileForVoicePage(java.util.function.Consumer<String> resultConsumer) {
    if (state.recording.get()) return;
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Проверить Whisper на WAV");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("WAV audio", "*.wav"));
    File file = chooser.showOpenDialog(stage);
    if (file == null) return;
    state.busy.set(true);
    state.status.set("Whisper · распознавание WAV…");
    CompletableFuture.supplyAsync(() -> {
      try {
        ensureWhisperReady();
        byte[] wav = java.nio.file.Files.readAllBytes(file.toPath());
        if (wav.length > 32 * 1024 * 1024) throw new IllegalArgumentException("WAV больше 32 MB");
        return services.stt().convertSpeechToText(wav);
      } catch (Exception e) { throw new CompletionException(e); }
    }).whenComplete((text, error) -> Platform.runLater(() -> {
      state.busy.set(false);
      refreshStatuses.run();
      if (error != null) state.status.set("Whisper: " + GenerationPipeline.message(error));
      else {
        resultConsumer.accept(text);
        state.status.set("WAV распознан · в Main LLM не отправлялся");
      }
    }));
  }

  void toggleMicrophoneMonitor(java.util.function.DoubleConsumer levelConsumer) {
    if (microphoneMonitor.isRunning()) {
      microphoneMonitor.stop();
      state.microphoneMonitor.set(false);
      state.status.set("Проверка микрофона остановлена");
      if (state.alwaysListen.get() && state.systemRunning.get()) startContinuousListening();
      return;
    }
    stopContinuousListening();
    try {
      microphoneMonitor.start(store.configs(), level -> Platform.runLater(() -> levelConsumer.accept(level)));
      state.microphoneMonitor.set(true);
      state.status.set("Проверка микрофона · говори в микрофон");
    } catch (Exception e) {
      state.microphoneMonitor.set(false);
      state.status.set("Микрофон: " + GenerationPipeline.message(e));
    }
  }

  void saveSttSettings(SttConfig config) {
    store.configs().saveStt(config);
    if (!state.systemRunning.get()) return;
    stopContinuousListening();
    state.status.set("Перезапуск Whisper с новыми настройками…");
    CompletableFuture.runAsync(() -> {
      try {
        if (services != null && services.isInitialized()) services.stt().stop();
        whisperRuntime.restart(config);
        if (services != null) {
          if (!services.isInitialized()) services.initialize(store.configs());
          services.stt().start();
        }
      } catch (Exception e) { throw new CompletionException(e); }
    }).whenComplete((v, e) -> Platform.runLater(() -> {
      refreshStatuses.run();
      if (e != null) state.status.set("Whisper: " + GenerationPipeline.message(e));
      else {
        state.status.set("Whisper перезапущен");
        if (state.alwaysListen.get()) startContinuousListening();
      }
    }));
  }

  private void ensureWhisperReady() throws Exception {
    if (services == null) throw new IllegalStateException("Аудиосервисы недоступны");
    if (!services.isInitialized()) services.initialize(store.configs());
    SttConfig cfg = store.configs().stt();
    if (cfg.runtimeEnabled() && !whisperRuntime.isRunning()) whisperRuntime.start(cfg);
    if (!services.stt().isRunning()) services.stt().start();
  }

  void startContinuousListening() {
    if (closed.getAsBoolean() || !state.alwaysListen.get()) return;
    if (!state.systemRunning.get()) {
      state.voiceListenerStatus.set("Ждёт запуска системы");
      return;
    }
    if (state.recording.get() || microphoneMonitor.isRunning() || continuousVoice.isRunning()) return;
    try {
      continuousVoice.start(store.configs(), store.configs().stt(),
          () -> Platform.runLater(this::onContinuousSpeechStarted),
          this::dispatchContinuousUtterance,
          text -> Platform.runLater(() -> state.voiceListenerStatus.set(text)));
      state.voiceListenerStatus.set("Всегда слушаю · ожидание речи");
    } catch (Exception e) {
      state.voiceListenerStatus.set("Ошибка микрофона: " + GenerationPipeline.message(e));
      state.status.set(state.voiceListenerStatus.get());
    }
  }

  void stopContinuousListening() {
    continuousVoice.stop();
    if (!state.alwaysListen.get()) state.voiceListenerStatus.set("Выключено");
    else state.voiceListenerStatus.set("Приостановлено");
  }

  private void onContinuousSpeechStarted() {
    boolean generating = pipeline != null && pipeline.isGenerating();
    boolean buffer = state.voiceInputMode.get() == VoiceInputMode.BUFFER && generating;
    bufferCurrentVoiceUtterance.set(buffer);
    if (state.voiceInputMode.get() == VoiceInputMode.INTERRUPT) {
      interruptForVoice.run();
    } else if (buffer) {
      state.voiceListenerStatus.set("Слышу речь · добавлю в буфер после распознавания");
    }
  }

  private void dispatchContinuousUtterance(byte[] wav) {
    if (wav == null || wav.length == 0) return;
    voiceWavQueue.add(new PendingVoiceWav(wav, bufferCurrentVoiceUtterance.getAndSet(false)));
    drainVoiceWavQueue();
  }

  /**
   * Whisper is independent from the serial GenerationPipeline, so voice can keep being recognized
   * while Main LLM is answering. A single worker drains WAVs in order instead of dropping phrases.
   */
  private void drainVoiceWavQueue() {
    if (!voiceTranscriptionWorker.compareAndSet(false, true)) return;
    CompletableFuture.runAsync(() -> {
      try {
        PendingVoiceWav pendingWav;
        while ((pendingWav = voiceWavQueue.poll()) != null) {
          final PendingVoiceWav item = pendingWav;
          try {
            ensureWhisperReady();
            String text = services.stt().convertSpeechToText(item.wav());
            Platform.runLater(() -> handleContinuousTranscript(text, null, item.bufferAfterRecognition()));
          } catch (Exception error) {
            Platform.runLater(() -> handleContinuousTranscript(null, error, item.bufferAfterRecognition()));
          }
        }
      } finally {
        voiceTranscriptionWorker.set(false);
        if (!voiceWavQueue.isEmpty()) drainVoiceWavQueue();
        else Platform.runLater(this::flushBufferedVoiceIfReady);
      }
    });
  }

  private void handleContinuousTranscript(String text, Throwable error, boolean forceBuffer) {
    if (error != null) {
      state.status.set("Whisper: " + GenerationPipeline.message(error));
      return;
    }
    String recognized = text == null ? "" : text.strip();
    if (recognized.isBlank()) {
      state.voiceListenerStatus.set("Whisper · речь не распознана");
      return;
    }

    if (forceBuffer || (state.voiceInputMode.get() == VoiceInputMode.BUFFER && state.busy.get())) {
      bufferedVoiceMessages.addLast(recognized);
      state.voiceBufferSize.set(bufferedVoiceMessages.size());
      state.voiceListenerStatus.set("Буфер · " + bufferedVoiceMessages.size() + " фраз");
      state.status.set("Голосовой буфер: " + bufferedVoiceMessages.size() + " фраз");
      return;
    }

    // If an interruption was requested, speechStarted already cancelled the old generation.
    // In the tiny race where the UI is still busy, keep the phrase rather than losing it.
    if (state.busy.get() || state.recording.get()) {
      bufferedVoiceMessages.addLast(recognized);
      state.voiceBufferSize.set(bufferedVoiceMessages.size());
      state.voiceListenerStatus.set("Буфер · " + bufferedVoiceMessages.size() + " фраз");
      return;
    }

    if (!bufferedVoiceMessages.isEmpty()) {
      bufferedVoiceMessages.addLast(recognized);
      state.voiceBufferSize.set(bufferedVoiceMessages.size());
      flushBufferedVoiceIfReady();
    } else {
      state.status.set("Распознано: " + recognized);
      send.accept(recognized);
    }
  }

  /** Sends all phrases accumulated during one busy period as a single coherent next user turn. */
  void flushBufferedVoiceIfReady() {
    if (closed.getAsBoolean() || bufferedVoiceMessages.isEmpty() || state.busy.get() || state.recording.get()) return;
    if (voiceTranscriptionWorker.get() || !voiceWavQueue.isEmpty()) return;
    if (!state.systemRunning.get()) return;
    StringBuilder combined = new StringBuilder();
    while (!bufferedVoiceMessages.isEmpty()) {
      String part = bufferedVoiceMessages.removeFirst();
      if (part == null || part.isBlank()) continue;
      if (combined.length() > 0) combined.append(' ');
      combined.append(part.strip());
    }
    state.voiceBufferSize.set(0);
    if (combined.length() == 0) return;
    String message = combined.toString();
    state.status.set("Отправляю голосовой буфер…");
    send.accept(message);
  }

  void clearVoiceBuffer() {
    bufferedVoiceMessages.clear();
    voiceWavQueue.clear();
    bufferCurrentVoiceUtterance.set(false);
    manualRecordingShouldBuffer = false;
    state.voiceBufferSize.set(0);
  }

}
