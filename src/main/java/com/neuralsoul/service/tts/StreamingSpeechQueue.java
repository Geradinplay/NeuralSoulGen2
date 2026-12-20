package com.neuralsoul.service.tts;

import com.neuralsoul.config.SpeechGenerationSettingsStore.Common;
import com.neuralsoul.service.api.AudioPlayer;
import com.neuralsoul.service.api.TtsService;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sequential, bounded, cancellable TTS queue fed by the LLM token stream. */
public final class StreamingSpeechQueue implements AutoCloseable {
  private final ArrayBlockingQueue<String> chunks;
  private final TtsService tts;
  private final AudioPlayer player;
  private final Common config;
  private final boolean nativeSessions;
  private volatile TtsService.SpeechSession session;
  private volatile boolean successfullyFinished;
  private final StringBuilder pending = new StringBuilder();
  private final Thread worker;
  private final String traceId;
  private final long createdNs = System.nanoTime();
  private int receivedFragments;
  private int receivedCharacters;
  private int processed;
  private boolean firstFragmentLogged;
  private final AtomicBoolean cancelled = new AtomicBoolean();
  private volatile boolean completed;
  private volatile Exception error;
  private volatile boolean overflow;
  private volatile int submitted;

  public StreamingSpeechQueue(TtsService tts, AudioPlayer player, Common config) {
    this(tts, player, config, "untracked");
  }

  public StreamingSpeechQueue(TtsService tts, AudioPlayer player, Common config, String traceId) {
    this.traceId = traceId == null ? "untracked" : traceId;
    this.tts = tts;
    this.player = player;
    this.config = config;
    this.nativeSessions = tts.supportsSpeechSessions();
    chunks = new ArrayBlockingQueue<>(config.queueLimit());
    TtsTrace.log(this.traceId, "QUEUE_CREATED", "minChars=" + config.minChunkCharacters()
        + " maxChars=" + config.maxChunkCharacters() + " limit=" + config.queueLimit()
        + " flushDelayMs=" + config.flushDelayMs());
    worker = new Thread(this::work, "tts-stream-queue");
    worker.setDaemon(true);
    worker.start();
  }
  public synchronized void accept(String token) {
    if (completed || cancelled.get() || token == null || token.isEmpty()) return;
    pending.append(token);
    receivedFragments++;
    receivedCharacters += token.length();
    if (!firstFragmentLogged) {
      firstFragmentLogged = true;
      TtsTrace.log(traceId, "QUEUE_FIRST_TEXT", "fragmentChars=" + token.length()
          + " elapsedMs=" + elapsedMs());
    }
    if (receivedFragments % 40 == 0) {
      TtsTrace.log(traceId, "QUEUE_INPUT_PROGRESS", "fragments=" + receivedFragments
          + " chars=" + receivedCharacters + " pendingChars=" + pending.length());
    }
    drainSentences(false);
  }
  /** Queues an already completed final answer without dropping phrases when the queue is bounded. */
  public synchronized void acceptCompleteText(String text) throws InterruptedException {
    if (completed || cancelled.get() || text == null || text.isBlank()) return;
    pending.append(text);
    receivedFragments++;
    receivedCharacters += text.length();
    TtsTrace.log(traceId, "QUEUE_COMPLETE_TEXT", "chars=" + text.length());
    drainSentences(true, true);
  }
  private void drainSentences(boolean force) {
    try {
      drainSentences(force, false);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      cancel();
    }
  }
  private void drainSentences(boolean force, boolean waitForCapacity) throws InterruptedException {
    int configuredMax = config.maxChunkCharacters();
    int max = configuredMax == 0 ? Integer.MAX_VALUE : configuredMax;
    int min = config.minChunkCharacters();
    while (pending.length() >= min || (force && !pending.isEmpty())) {
      int split = -1;
      // Do not submit a phrase before the configured minimum. A short sentence is
      // joined to the following one; only the final remainder may be shorter.
      int sentenceStart = Math.max(0, min - 1);
      for (int i = sentenceStart; i < Math.min(max, pending.length()); i++) {
        char c = pending.charAt(i);
        if (isSentencePunctuation(c)) {
          int end = i + 1;
          // Keep ellipses and combined punctuation ("...", "?!", "!..") in one phrase.
          while (end < pending.length() && isSentencePunctuation(pending.charAt(end))) end++;
          while (end < pending.length() && isClosingQuote(pending.charAt(end))) end++;
          // At the live stream tail, a single '.' or '?' may only be the first
          // character of "...", "?!" or "!.." arriving in the next LLM fragment.
          // Wait for look-ahead; finish() is allowed to close the final sentence.
          if ((end == pending.length() && force)
              || (end < pending.length() && Character.isWhitespace(pending.charAt(end)))) {
            split = end;
            break;
          }
          i = end - 1;
        }
      }
      if (split < 0 && configuredMax > 0 && pending.length() >= max) {
        for (int i = max - 1; i >= min - 1; i--) {
          if (Character.isWhitespace(pending.charAt(i)) || ",;:，；：".indexOf(pending.charAt(i)) >= 0) { split = i + 1; break; }
        }
        if (split < 0) split = max;
      }
      if (split < 0) break;
      if (nativeSessions && split > 0 && Character.isHighSurrogate(pending.charAt(split - 1))) {
        if (split == pending.length() && !force) break; // Next LLM fragment may contain the low surrogate.
        if (split < pending.length() && Character.isLowSurrogate(pending.charAt(split))) {
          split = split == 1 ? 2 : split - 1;
        }
      }
      offer(pending.substring(0, split), waitForCapacity);
      pending.delete(0, split);
    }
    if (force && !pending.isEmpty()) {
      offer(pending.toString(), waitForCapacity);
      pending.setLength(0);
    }
  }
  private static boolean isSentencePunctuation(char c) {
    return ".!?\n…。！？".indexOf(c) >= 0;
  }
  private static boolean isClosingQuote(char c) {
    return "\"'»”’)]}".indexOf(c) >= 0;
  }
  private void offer(String raw) {
    try {
      offer(raw, false);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      cancel();
    }
  }
  private void offer(String raw, boolean waitForCapacity) throws InterruptedException {
    // Native APPEND concatenates verbatim. Stripping each transport batch glued
    // words/sentences together and changed tokenization across revision boundaries.
    String text = nativeSessions ? raw : raw.strip();
    if (text.isEmpty() || (!nativeSessions && text.isBlank()) || cancelled.get()) return;
    if (waitForCapacity) {
      while (!cancelled.get() && !chunks.offer(text, 100, TimeUnit.MILLISECONDS)) {
        if (error != null) throw new IllegalStateException("Очередь TTS остановлена", error);
      }
      if (cancelled.get()) return;
      submitted++;
      TtsTrace.log(traceId, "PHRASE_ENQUEUED", "phrase=" + submitted
          + " chars=" + text.length() + " queueDepth=" + chunks.size()
          + " elapsedMs=" + elapsedMs());
      return;
    }
    // Never block LLM decoding: if TTS falls too far behind, report and stop speech for this turn.
    if (!chunks.offer(text)) {
      if (nativeSessions) {
        // Coalesce ONLY transport batches during a slow START/APPEND. Never drop
        // text or start another utterance; one bounded pending native revision suffices.
        java.util.List<String> buffered = new java.util.ArrayList<>();
        chunks.drainTo(buffered);
        StringBuilder combined = new StringBuilder();
        buffered.forEach(combined::append);
        combined.append(text);
        if (combined.length() <= 256 * 1024 && chunks.offer(combined.toString())) {
          submitted++;
          TtsTrace.log(traceId, "SESSION_TEXT_COALESCED", "chars=" + combined.length());
          return;
        }
      }
      overflow = true;
      TtsTrace.log(traceId, "QUEUE_OVERFLOW", "limit=" + config.queueLimit()
          + " pendingChars=" + pending.length() + " submitted=" + submitted);
      cancel();
      return;
    }
    submitted++;
    TtsTrace.log(traceId, "PHRASE_ENQUEUED", "phrase=" + submitted
        + " chars=" + text.length() + " queueDepth=" + chunks.size()
        + " elapsedMs=" + elapsedMs());
  }
  public synchronized void finish() {
    if (completed) return;
    drainSentences(true);
    completed = true;
    TtsTrace.log(traceId, "QUEUE_INPUT_FINISHED", "fragments=" + receivedFragments
        + " chars=" + receivedCharacters + " submittedPhrases=" + submitted
        + " queued=" + chunks.size() + " elapsedMs=" + elapsedMs());
  }
  public void await() throws Exception {
    finish();
    TtsTrace.log(traceId, "QUEUE_AWAIT", "submitted=" + submitted + " processed=" + processed);
    worker.join();
    TtsTrace.log(traceId, "QUEUE_JOINED", "submitted=" + submitted
        + " processed=" + processed + " elapsedMs=" + elapsedMs()
        + " cancelled=" + cancelled.get() + " failed=" + (error != null));
    if (overflow) throw new IllegalStateException("Очередь TTS переполнена; увеличь лимит или используй более быструю модель");
    if (error != null) throw error;
    if (cancelled.get()) throw new CancellationException("TTS отменён");
  }
  public int submitted() { return submitted; }
  private void work() {
    try (TtsTrace.Scope ignored = TtsTrace.with(traceId)) {
      TtsTrace.log("QUEUE_WORKER_START", "thread=" + Thread.currentThread().getName());
      while (!cancelled.get()) {
        String next = chunks.poll(Math.max(10, config.flushDelayMs()), TimeUnit.MILLISECONDS);
        if (next == null) {
          if (completed && chunks.isEmpty()) {
            // Keep one Java Sound line open across all phrases; drain it only now.
            TtsTrace.log("QUEUE_AUDIO_FINISH", "processed=" + processed);
            if (session != null) session.finish(); // END only after the LLM input and all APPENDs
            else player.finishSpeech();
            successfullyFinished = true;
            TtsTrace.log("QUEUE_WORKER_END", "processed=" + processed + " elapsedMs=" + elapsedMs());
            return;
          }
          // Chunk mode may flush on a pause. Incremental mode must wait for sentence
          // punctuation (or max length / end of answer); otherwise a short LLM pause
          // can cut a word or intonation phrase in the middle.
          synchronized (this) {
            if (!completed
                && !com.neuralsoul.config.SpeechGenerationSettingsStore.INCREMENTAL.equals(config.textInputMode())
                && pending.length() >= config.minChunkCharacters()) {
              TtsTrace.log("QUEUE_FLUSH_TIMEOUT", "pendingChars=" + pending.length());
              drainSentences(true);
            }
          }
          continue;
        }
        int phrase = processed + 1;
        TtsTrace.log("PHRASE_DEQUEUED", "phrase=" + phrase + " chars=" + next.length()
            + " queuedRemaining=" + chunks.size() + " elapsedMs=" + elapsedMs());
        if (!tts.isRunning()) {
          TtsTrace.log("TTS_RECONNECT", "service not running; attempting start");
          tts.start();
        }
        if (cancelled.get()) return;
        long synthStartNs = System.nanoTime();
        TtsTrace.log("PHRASE_SYNTH_START", "phrase=" + phrase + " chars=" + next.length());
        if (nativeSessions) {
          if (session == null) {
            TtsService.SpeechSession opened = tts.openSpeechSession(player);
            session = opened;
            if (cancelled.get()) { opened.cancel(); return; }
          }
          session.append(next); // Never wait for CHUNK_FINISHED: its residual tail may need END.
        } else tts.speak(next, player);
        processed++;
        TtsTrace.log("PHRASE_DONE", "phrase=" + phrase + " synthesisAndEnqueueMs="
            + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - synthStartNs)
            + " completed=" + processed + "/" + submitted);
      }
      TtsTrace.log("QUEUE_WORKER_CANCELLED", "processed=" + processed + " elapsedMs=" + elapsedMs());
    } catch (InterruptedException | CancellationException e) {
      if (!cancelled.get()) error = e;
      TtsTrace.log(traceId, "QUEUE_WORKER_INTERRUPTED", e.getClass().getSimpleName()
          + " processed=" + processed + " elapsedMs=" + elapsedMs());
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      if (!cancelled.get()) {
        error = e;
        TtsTrace.log(traceId, "QUEUE_WORKER_FAILED", e.getClass().getSimpleName()
            + ": " + e.getMessage() + " processed=" + processed);
        System.err.println("[ZONOS3/TTS] synthesis/playback failed: " + e);
        // A native session owns its playback epoch. A late failure of this queue
        // must not globally cancel a newer turn after that session's fence exits.
        if (!nativeSessions) player.cancelSpeech();
      }
    } finally {
      TtsService.SpeechSession current = session;
      if (current != null && !successfullyFinished) current.cancel();
    }
  }
  private long elapsedMs() {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - createdNs);
  }
  public void cancel() {
    if (successfullyFinished || !cancelled.compareAndSet(false, true)) return;
    TtsTrace.log(traceId, "QUEUE_CANCEL", "submitted=" + submitted + " processed=" + processed
        + " queued=" + chunks.size() + " elapsedMs=" + elapsedMs());
    completed = true;
    chunks.clear();
    TtsService.SpeechSession current = session;
    if (current != null) current.cancel();
    else if (!nativeSessions) tts.cancelSpeech();
    if (!nativeSessions) player.cancelSpeech();
    worker.interrupt();
  }
  @Override public void close() { cancel(); }
}
