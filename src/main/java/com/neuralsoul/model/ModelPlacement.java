package com.neuralsoul.model;

import java.util.*;

/** Stable per-profile placement IDs. Legacy CPU/GPU IDs remain unchanged. */
public final class ModelPlacement {
  private ModelPlacement() {}

  public static boolean combined(String value) {
    return value != null && value.contains(" + ");
  }

  public static boolean ram(String value) {
    return combined(value) && value.endsWith(" + RAM");
  }

  public static List<String> gpuIds(String value) {
    if (value == null) return List.of();
    return Arrays.stream(value.split(" \\+ ", -1))
        .filter(id -> id.matches("GPU [0-9]+")).toList();
  }

  public static String combine(List<String> gpuIds, boolean ram) {
    if (gpuIds.isEmpty()) return ram ? "CPU" : "";
    return String.join(" + ", gpuIds) + (ram ? " + RAM" : "");
  }

  public static boolean available(String value, Collection<String> deviceIds) {
    if (value == null || value.isBlank()) return false;
    if (!combined(value)) return deviceIds.contains(value);
    List<String> gpus = gpuIds(value);
    return !gpus.isEmpty() && (ram(value) || gpus.size() > 1)
        && new HashSet<>(gpus).size() == gpus.size()
        && combine(gpus, ram(value)).equals(value)
        && deviceIds.containsAll(gpus) && (!ram(value) || deviceIds.contains("CPU"));
  }

  /** Keep the surviving members of a combined selection when a device is disabled. */
  public static String without(String value, String id) {
    if (!combined(value)) return Objects.equals(value, id) ? "" : value;
    List<String> gpus = gpuIds(value).stream().filter(gpu -> !gpu.equals(id)).toList();
    return combine(gpus, ram(value) && !"CPU".equals(id));
  }

  /** Generate individual, pair, all-GPU and (where permitted) RAM variants. */
  public static List<String> combinedChoices(List<String> gpuIds, boolean cpuEnabled) {
    List<String> result = new ArrayList<>();
    for (String gpu : gpuIds) if (cpuEnabled) result.add(combine(List.of(gpu), true));
    for (int i = 0; i < gpuIds.size(); i++) {
      for (int j = i + 1; j < gpuIds.size(); j++) {
        List<String> pair = List.of(gpuIds.get(i), gpuIds.get(j));
        result.add(combine(pair, false));
        if (cpuEnabled) result.add(combine(pair, true));
      }
    }
    if (gpuIds.size() > 2) {
      result.add(combine(gpuIds, false));
      if (cpuEnabled) result.add(combine(gpuIds, true));
    }
    return List.copyOf(result);
  }
}
