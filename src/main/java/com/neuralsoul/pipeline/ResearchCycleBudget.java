package com.neuralsoul.pipeline;

/** One research invocation: deliveries and operation quotas reset, restarts do not. */
public final class ResearchCycleBudget {
  private final int maxResults, maxSearch, maxFetch, maxRestarts;
  private int results, searches, fetches, restarts;
  public ResearchCycleBudget(int maxResults, int maxSearch, int maxFetch, int maxRestarts) {
    this.maxResults = maxResults; this.maxSearch = maxSearch;
    this.maxFetch = maxFetch; this.maxRestarts = maxRestarts;
  }
  private static boolean available(int used, int max) { return max < 0 || used < max; }
  public boolean canDeliver() { return available(results, maxResults); }
  public boolean canOperate(boolean fetch) { return canDeliver() && (fetch ? available(fetches, maxFetch) : available(searches, maxSearch)); }
  public boolean canRestart() { return available(restarts, maxRestarts); }
  public boolean freshAllows(boolean fetch) { return maxResults != 0 && (fetch ? maxFetch != 0 : maxSearch != 0); }
  public void restart() {
    if (!canRestart()) throw new IllegalStateException("Research restart budget exhausted");
    restarts++; results = searches = fetches = 0;
  }
  public void operation(boolean fetch) {
    if (!canOperate(fetch)) throw new IllegalStateException("Research cycle operation budget exhausted");
    if (fetch) fetches++; else searches++;
  }
  public void delivery() {
    if (!canDeliver()) throw new IllegalStateException("Research cycle result budget exhausted");
    results++;
  }
  private static String remaining(int used, int max) { return max < 0 ? "unlimited" : Integer.toString(Math.max(0, max-used)); }
  public String hint() {
    return "Cycle " + (restarts+1) + ": remaining result deliveries=" + remaining(results,maxResults)
        + ", SEARCH=" + remaining(searches,maxSearch) + ", FETCH=" + remaining(fetches,maxFetch)
        + "; remaining full cycle restarts=" + remaining(restarts,maxRestarts)
        + ". SEARCH available now=" + canOperate(false) + ", FETCH available now=" + canOperate(true)
        + ", RESTART available=" + (canRestart() && freshAllows(false))
        + ". SEARCH and FETCH normally stay in this cycle. Choose RESTART with a new SEARCH NEED when the current cycle is insufficient. "
        + "An exhausted SEARCH request may start a fresh cycle if permitted; an exhausted FETCH cannot. "
        + "Use ANSWER as soon as evidence is sufficient. If no further operation is allowed, use ANSWER with the available evidence and identify gaps.";
  }
}
