package com.neuralsoul.pipeline;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Sends the first visible fragment immediately, then coalesces busy token streams. */
final class ChatStreamBatch implements Consumer<String> {
  private final Consumer<String> output;
  private final LongSupplier clock;
  private final StringBuilder pending = new StringBuilder();
  private boolean sent;
  private long last;
  private static final long INTERVAL = 40_000_000L;

  ChatStreamBatch(Consumer<String> output) { this(output, System::nanoTime); }
  ChatStreamBatch(Consumer<String> output, LongSupplier clock) {
    this.output = output;
    this.clock = clock;
  }

  @Override public void accept(String fragment) {
    if (fragment == null || fragment.isEmpty()) return;
    pending.append(fragment);
    if (!sent || clock.getAsLong() - last >= INTERVAL) flush();
  }
  void flush() {
    if (pending.length() == 0) return;
    String text = pending.toString();
    pending.setLength(0);
    last = clock.getAsLong();
    sent = true;
    output.accept(text);
  }
}
