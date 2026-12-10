package com.neuralsoul.model;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

/** Draft attachment paths only. File contents are accessed through existing File Tools. */
public final class ChatAttachments {
  private ChatAttachments() {}
  public static void add(List<Path> target, List<File> files) {
    for (File file : files) {
      if (file == null) continue;
      Path path = file.toPath().toAbsolutePath().normalize();
      if (!target.contains(path)) target.add(path);
    }
  }
  public static String request(String text, List<Path> paths) {
    return request(text, paths, false);
  }
  public static String request(String text, List<Path> paths, boolean vision) {
    String message = text == null ? "" : text.strip();
    if (paths.isEmpty()) return message;
    StringBuilder result = new StringBuilder(message);
    if (!message.isEmpty()) result.append("\n\n");
    result.append(vision ? "Attached local file paths (supported images are provided separately as visual input; other contents not included):\n"
        : "Attached local file paths (contents not included):\n");
    for (Path path : paths) result.append("- ").append(path.toAbsolutePath().normalize()).append('\n');
    return result.toString().stripTrailing();
  }
}
