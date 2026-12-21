package com.neuralsoul.service.api;

/** A model request ended without a complete answer; partial content is never reasoning text. */
public final class LlmCompletionException extends Exception {
  private static final long serialVersionUID = 1L;
  public enum Kind { OUTPUT_LIMIT, STREAM_INTERRUPTED, EMPTY_RESPONSE }
  private final Kind kind;
  private final String partial;
  private final Integer limit;

  public LlmCompletionException(Kind kind, String partial, Integer limit) {
    this(kind, partial, limit, null);
  }
  public LlmCompletionException(Kind kind, String partial, Integer limit, Throwable cause) {
    super(kind.name(), cause);
    this.kind = kind;
    this.partial = partial == null ? "" : partial;
    this.limit = limit;
  }
  public Kind kind() { return kind; }
  public String partial() { return partial; }
  public Integer limit() { return limit; }
}
