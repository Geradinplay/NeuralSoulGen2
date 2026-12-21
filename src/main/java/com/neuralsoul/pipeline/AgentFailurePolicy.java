package com.neuralsoul.pipeline;

import com.neuralsoul.model.AgentIssue;
import java.util.*;

/** One request only; independent of graph repeat limits. Never re-executes a red failure. */
final class AgentFailurePolicy {
  private final Map<String,AgentIssue> failures = new HashMap<>();
  private final Map<String,Integer> attempts = new HashMap<>();
  AgentIssue before(String key) {
    AgentIssue issue = failures.get(key);
    if(issue == null) return null;
    if(!issue.retryable() || attempts.getOrDefault(key,0) >= 2) return issue.blocked();
    attempts.merge(key,1,Integer::sum);
    return null;
  }
  AgentIssue failed(String key,AgentIssue issue) {
    if(issue.retryable() && attempts.getOrDefault(key,0) >= 2) issue = issue.blocked();
    failures.put(key,issue);
    return issue;
  }
  boolean canRepeat(String key) {
    AgentIssue issue=failures.get(key);
    return issue!=null && issue.retryable() && attempts.getOrDefault(key,0)<2;
  }
  void succeeded(String key) { failures.remove(key); }
}
