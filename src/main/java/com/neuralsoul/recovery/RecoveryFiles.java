package com.neuralsoul.recovery;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;

final class RecoveryFiles {
  private RecoveryFiles() {}
  static Path active(Path root) { return root.resolve("active.json"); }
  static Path pending(Path root) { return root.resolve("pending"); }
  static Path lock(Path root) { return root.resolve("owner.lock"); }

  static void write(Path path, String content) throws IOException {
    Files.createDirectories(path.getParent());
    Path temp = Files.createTempFile(path.getParent(), ".checkpoint-", ".tmp");
    try {
      try (FileChannel out = FileChannel.open(temp, StandardOpenOption.WRITE)) {
        ByteBuffer bytes = ByteBuffer.wrap(content.getBytes(StandardCharsets.UTF_8));
        while (bytes.hasRemaining()) out.write(bytes);
        out.force(true);
      }
      // Never replace a good checkpoint with a partially written one.
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally { Files.deleteIfExists(temp); }
  }
  static RecoverySnapshot read(Path path) throws IOException {
    return RecoverySnapshot.decode(Files.readString(path, StandardCharsets.UTF_8));
  }
  static Path spool(Path root, RecoverySnapshot snap) throws IOException {
    Path path = pending(root).resolve(snap.id() + ".json");
    if (!Files.exists(path) || !read(path).capturedAt().isAfter(snap.capturedAt()))
      write(path, snap.encode());
    return path;
  }
  static List<Path> pendingFiles(Path root) throws IOException {
    if (!Files.isDirectory(pending(root))) return List.of();
    try (var stream = Files.list(pending(root))) {
      return stream.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
    }
  }
}
