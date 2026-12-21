package com.neuralsoul.model;

/** Immutable snapshot of the Main LLM context; counts are tokenizer-free estimates.
 * Last server counters (when present) describe the last completed inference only. */
public record ContextUsage(
    String modelKey, String profile, String mode, int capacity, int outputLimit,
    int reservedOutput, boolean autoSummary, boolean generating, boolean known,
    int system, int summary, int history, int memory, int request, int tools,
    int generated, int overhead, int historyMessages, int imageCount,
    long summaryCount, Integer actualInput, Integer actualOutput) {
  public static ContextUsage unavailable() {
    return new ContextUsage("","","",0,0,0,false,false,false,
        0,0,0,0,0,0,0,0,0,0,0,null,null);
  }
  public int input() { return system+summary+history+memory+request+tools+overhead; }
  public int used() { return input()+generated; }
  public int free() { return Math.max(0,capacity-used()); }
  public int effectiveReserve() { return Math.min(free(),Math.max(0,reservedOutput-generated)); }
  public int freeForInput() { return Math.max(0,free()-effectiveReserve()); }
  public double usedFraction() { return capacity<=0?0:Math.min(1,used()/(double)capacity); }
  public double freeFraction() { return capacity<=0?0:free()/(double)capacity; }
  public ContextUsage withGenerated(int value) {
    return new ContextUsage(modelKey,profile,mode,capacity,outputLimit,reservedOutput,autoSummary,
        generating,known,system,summary,history,memory,request,tools,Math.max(0,value),overhead,
        historyMessages,imageCount,summaryCount,actualInput,actualOutput);
  }
}
