package com.neuralsoul.runtime;

import java.io.IOException;
import java.nio.file.*;
import java.util.function.DoubleConsumer;

/** Imports a projector into the directory of its owning physical model. */
public final class VisionProjectorImport {
  private VisionProjectorImport() {}

  public static Path directory(Path projectRoot, String modelName) {
    Path root = projectRoot.toAbsolutePath().normalize().resolve("model");
    Path model = root.resolve(modelName).normalize();
    if (!model.startsWith(root) || model.equals(root))
      throw new IllegalArgumentException("Некорректный путь модели");
    return model.getParent().resolve("vision");
  }

  public static String importFile(Path projectRoot, String modelName, Path selected,
                                  DoubleConsumer progress) throws IOException {
    Path root = projectRoot.toAbsolutePath().normalize();
    Path source = VisionLaunchConfig.local(selected.toString(), false, "CPU").projector();
    Path model = root.resolve("model").resolve(modelName).normalize();
    Path dir = directory(root, modelName);
    if (Files.isSameFile(model, source))
      throw new IllegalArgumentException("Нельзя использовать саму LLM вместо mmproj");
    Files.createDirectories(dir);
    String name = source.getFileName().toString();
    String stem = name.substring(0, name.length() - 5);
    Path target = dir.resolve(name);
    long size = Files.size(source);
    // Preserve old encoders and never overwrite a different file with the same name.
    for (int i = 1; Files.exists(target, LinkOption.NOFOLLOW_LINKS); i++) {
      if (!Files.isSymbolicLink(target) && Files.isRegularFile(target)
          && (Files.isSameFile(source, target) || (Files.size(target) == size && Files.mismatch(source, target) == -1))) {
        progress.accept(1);
        return relative(root, target);
      }
      target = dir.resolve(stem + "-" + i + ".gguf");
    }
    Path temporary = Files.createTempFile(dir, ".vision-import-", ".part");
    try {
      long copied = 0;
      try (var in = Files.newInputStream(source); var out = Files.newOutputStream(temporary)) {
        byte[] buffer = new byte[1024 * 1024];
        int n;
        while ((n = in.read(buffer)) != -1) {
          if (Thread.currentThread().isInterrupted()) throw new IOException("Импорт прерван");
          out.write(buffer, 0, n);
          copied += n;
          progress.accept(Math.min(0.9, 0.9 * copied / Math.max(1, size)));
        }
      }
      if (copied != size || Files.size(source) != size || Files.mismatch(source, temporary) != -1)
        throw new IOException("Проверка копии mmproj не пройдена");
      // Same-directory move, without REPLACE_EXISTING; a concurrent import cannot overwrite a file.
      Files.move(temporary, target);
      VisionLaunchConfig.local(target.toString(), false, "CPU");
      progress.accept(1);
      return relative(root, target);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static String relative(Path root, Path path) {
    return root.relativize(path).toString().replace('\\', '/');
  }
}
