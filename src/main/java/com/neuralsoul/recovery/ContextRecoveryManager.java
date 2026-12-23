package com.neuralsoul.recovery;

import com.neuralsoul.memory.*;
import com.neuralsoul.model.Profile;
import com.neuralsoul.service.api.ConversationTurn;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Owns the durable live checkpoint and the independent watchdog JVM. */
public final class ContextRecoveryManager implements AutoCloseable {
  private final Path root;
  private final MemoryService memory;
  private final int port;
  private final UUID owner = UUID.randomUUID();
  private UUID id = UUID.randomUUID();
  private FileChannel channel;
  private FileLock lock;
  private Process daemon;
  private RecoverySnapshot restored;
  private boolean closed;
  private boolean healthy = true;
  private boolean initialized;

  public ContextRecoveryManager(Path root, MemoryService memory, int port) {
    this.root = root.toAbsolutePath().normalize();
    this.memory = memory;
    this.port = port;
    try {
      Files.createDirectories(this.root);
      channel = FileChannel.open(RecoveryFiles.lock(this.root), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
      // A previous watchdog may be finishing its short Qdrant request.
      long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(11);
      do {
        lock = channel.tryLock();
        if (lock != null) break;
        Thread.sleep(100);
      } while (System.nanoTime() < deadline);
      if (lock == null) throw new IllegalStateException("Recovery directory is already in use");
      if (Files.exists(RecoveryFiles.active(this.root))) {
        RecoverySnapshot old = null;
        try { old = RecoveryFiles.read(RecoveryFiles.active(this.root)); }
        catch (Exception invalid) {
          // Preserve invalid bytes for manual recovery; never silently overwrite them.
          Files.move(RecoveryFiles.active(this.root), this.root.resolve("corrupt-" + UUID.randomUUID() + ".json"));
          healthy = false;
          System.err.println("[Recovery] invalid checkpoint quarantined: " + invalid);
        }
        if (old != null && !old.empty()) {
          RecoveryFiles.spool(this.root, old);
          restored = old;
          // Keep the original UUID across repeated crashes; Qdrant upsert is idempotent.
          id = old.id();
          RecoveryFiles.write(RecoveryFiles.active(this.root), new RecoverySnapshot(owner, id,
              old.capturedAt(), old.profile(), old.summary(), old.summaryCount(), old.turns(),
              old.request(), old.partial()).encode());
        }
      }
      initialized = true;
      importLocalPending();
      launchDaemon();
    } catch (Exception e) {
      healthy = false;
      System.err.println("[Recovery] startup failed: " + e);
      if (lock == null) release();
    }
  }

  public RecoverySnapshot restored() { return restored; }
  public boolean healthy() { return healthy; }

  private void launchDaemon() throws Exception {
    String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "javaw.exe" : "java";
    Path java = Path.of(System.getProperty("java.home"), "bin", executable);
    if (!Files.exists(java)) java = Path.of(System.getProperty("java.home"), "bin",
        executable.endsWith(".exe") ? "java.exe" : "java");
    // Works with Maven/IDE as well as an ordinary application JAR. No JavaFX modules needed.
    String code = Path.of(RecoveryDaemon.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    ProcessHandle self = ProcessHandle.current();
    daemon = new ProcessBuilder(java.toString(), "-Xms8m", "-Xmx128m", "-cp", code,
        RecoveryDaemon.class.getName(), root.toString(), Long.toString(self.pid()),
        self.info().startInstant().orElseThrow().toString(), owner.toString(), Integer.toString(port))
        .redirectOutput(ProcessBuilder.Redirect.appendTo(root.resolve("daemon.log").toFile()))
        .redirectErrorStream(true).start();
    System.out.println("[Recovery] watchdog PID=" + daemon.pid());
  }

  /** Called by the pipeline at its context mutation boundaries; no HTTP or model calls here. */
  public synchronized void checkpoint(Profile profile, String summary, long count,
      List<ConversationTurn> history, String request, String partial) {
    if (closed || lock == null || !initialized) return;
    try {
      RecoverySnapshot snap = new RecoverySnapshot(owner, id, Instant.now(), profile,
          summary, count, history, request, partial);
      if (snap.empty()) { Files.deleteIfExists(RecoveryFiles.active(root)); id = UUID.randomUUID(); }
      else RecoveryFiles.write(RecoveryFiles.active(root), snap.encode());
      if (daemon == null || !daemon.isAlive()) {
        try { launchDaemon(); } catch (Exception e) { healthy = false; System.err.println("[Recovery] watchdog restart failed: " + e); }
      }
    } catch (Exception e) {
      healthy = false;
      System.err.println("[Recovery] checkpoint failed (previous snapshot retained): " + e);
    }
  }

  /** Explicit new-chat reset must not silently leave an old live checkpoint behind. */
  public synchronized void forget() {
    if (closed || lock == null || !initialized) return;
    try {
      Files.deleteIfExists(RecoveryFiles.active(root));
      id = UUID.randomUUID();
    } catch (Exception e) { throw new IllegalStateException("Не удалось очистить аварийный контекст", e); }
  }

  private QdrantMemoryService target(Profile profile) {
    MemoryService service = memory instanceof ProfileMemoryService p ? p.service(profile) : memory;
    if (!(service instanceof QdrantMemoryService q)) throw new IllegalStateException("Recovery requires Qdrant memory");
    return q;
  }

  private void importLocalPending() throws Exception {
    for (Path path : RecoveryFiles.pendingFiles(root)) {
      try {
        RecoverySnapshot snap = RecoveryFiles.read(path);
        MemoryRecord record = snap.memoryRecord();
        if (record != null) target(snap.profile()).persistRecovered(record);
      } catch (Exception e) { System.err.println("[Recovery] local import deferred: " + e); }
    }
  }

  /** Called on the existing background system startup worker, after Qdrant/BGE startup. */
  public synchronized void indexPending() {
    if (closed || lock == null || !initialized) return;
    try {
      for (Path path : RecoveryFiles.pendingFiles(root)) {
        try {
          RecoverySnapshot snap = RecoveryFiles.read(path);
          MemoryRecord record = snap.memoryRecord();
          if (record != null) target(snap.profile()).indexRecovered(record);
          Files.deleteIfExists(path);
          System.out.println("[Recovery] imported checkpoint " + snap.id());
        } catch (Exception e) { System.err.println("[Recovery] Qdrant import deferred: " + e); }
      }
    } catch (Exception e) { System.err.println("[Recovery] pending scan failed: " + e); }
  }

  private void release() {
    try { if (lock != null) lock.close(); } catch (Exception ignored) {}
    try { if (channel != null) channel.close(); } catch (Exception ignored) {}
    lock = null;
  }

  /** Normal close only, after stopping generation. A dead JVM cannot execute this. */
  @Override public synchronized void close() {
    if (closed) return;
    closed = true;
    if (lock != null && initialized) {
      try { Files.deleteIfExists(RecoveryFiles.active(root)); }
      catch (Exception e) { System.err.println("[Recovery] clean close could not clear checkpoint: " + e); }
    }
    if (daemon != null) daemon.destroy();
    release();
  }
}
