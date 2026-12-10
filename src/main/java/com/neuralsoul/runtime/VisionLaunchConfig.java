package com.neuralsoul.runtime;

import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Immutable startup snapshot. Only the Main runtime applies projector flags. */
public record VisionLaunchConfig(boolean enabled, Path projector, boolean gpuOffload) {
  public static VisionLaunchConfig disabled() { return new VisionLaunchConfig(false, null, false); }
  public static VisionLaunchConfig cloud() { return new VisionLaunchConfig(true, null, false); }
  public static VisionLaunchConfig local(String path, boolean gpu, String mainDevice) {
    if (path == null || path.isBlank()) throw new IllegalArgumentException("Зрение: выберите файл mmproj для Main LLM");
    Path p = Path.of(path).toAbsolutePath().normalize();
    if (!Files.isRegularFile(p) || !p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gguf"))
      throw new IllegalArgumentException("Зрение: не найден файл GGUF: " + p);
    try (var in = Files.newInputStream(p)) {
      if (!Arrays.equals(in.readNBytes(4), new byte[]{'G','G','U','F'}))
        throw new IllegalArgumentException("Зрение: файл не является GGUF: " + p);
    } catch (IOException ex) { throw new IllegalArgumentException("Зрение: ошибка чтения mmproj", ex); }
    // A CPU-only Main LLM should not silently allocate GPU memory.
    return new VisionLaunchConfig(true, p, gpu && mainDevice != null && mainDevice.startsWith("GPU"));
  }
  public void appendArgs(List<String> args) {
    if (!enabled || projector == null) return;
    for (String arg : args) {
      String flag = arg.split("=", 2)[0];
      if (Set.of("-mm", "--mmproj", "-mmu", "--mmproj-url", "--mmproj-auto", "--no-mmproj",
          "--no-mmproj-auto", "--mmproj-offload", "--no-mmproj-offload", "-mmdev", "--mmproj-device").contains(flag))
        throw new IllegalArgumentException("Зрение: конфликт параметра " + flag + " с настройками mmproj");
    }
    args.add("--mmproj"); args.add(projector.toString());
    args.add(gpuOffload ? "--mmproj-offload" : "--no-mmproj-offload");
  }
}
