package com.neuralsoul.files.editing;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Immutable snapshots are submitted after successful mutations; disk I/O runs on one worker. */
public final class FileBackupHistory {
  private static final Path ROOT = Path.of(System.getProperty("user.home"), ".neuralsoul", "file_backups");
  private static final Path SETTING = ROOT.resolve("enabled.txt");
  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");
  private static volatile boolean enabled = loadEnabled();
  private static final AtomicReference<String> error = new AtomicReference<>("");
  private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
      new ArrayBlockingQueue<>(256), r -> { Thread t = new Thread(r, "file-backup-history"); t.setDaemon(true); return t; });
  static { Runtime.getRuntime().addShutdownHook(new Thread(() -> {
    WORKER.shutdown(); try { if (!WORKER.awaitTermination(15, TimeUnit.SECONDS)) System.err.println("[FileBackup] history queue not fully saved"); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
  }, "file-backup-shutdown")); }
  private FileBackupHistory() {}
  public static Path root() { return ROOT; }
  public static boolean enabled() { return enabled; }
  public static String error() { return error.get(); }
  public static int pending() { return WORKER.getQueue().size() + WORKER.getActiveCount(); }
  private static boolean loadEnabled() { try { return !Files.exists(SETTING) || Boolean.parseBoolean(Files.readString(SETTING).trim()); } catch(IOException e) { return true; } }
  public static synchronized void setEnabled(boolean value) throws IOException {
    Files.createDirectories(ROOT); Files.writeString(SETTING, Boolean.toString(value)); enabled = value;
  }
  public record Entry(Path folder, String timestamp, String originalPath, String operation, Path oldFile, Path resultFile) {
    @Override public String toString() { return timestamp + "  ·  " + operation + "  ·  " + originalPath; }
  }
  public static void record(EditEngine.Change c) {
    if (!enabled || Objects.equals(c.before(), c.after())) return;
    submit(c.path(), c.before(), c.after(), null);
  }
  /** Ownership of bytes transfers to the worker; caller must not modify them. */
  public static void recordDeletion(Path path, byte[] old) { if (old != null) submit(path, null, null, old); }
  private static void submit(Path path, String before, String after, byte[] deletedBytes) {
    String timestamp = LocalDateTime.now().format(STAMP);
    try { WORKER.execute(() -> {
      Path staging = null;
      try {
        Files.createDirectories(ROOT);
        String name = path.getFileName().toString();
        String shortName = name.length() > 64 ? name.substring(0,64) : name;
        String id = timestamp + "_" + shortName + "_" + UUID.randomUUID().toString().substring(0,8);
        staging = Files.createTempDirectory(ROOT, ".pending-");
        boolean hasOld = before != null || deletedBytes != null;
        boolean hasResult = after != null;
        String oldName = "old_" + name, resultName = "result_" + name;
        if (deletedBytes != null) Files.write(staging.resolve(oldName), deletedBytes);
        else if (hasOld) Files.writeString(staging.resolve(oldName), before, StandardCharsets.UTF_8);
        if (hasResult) Files.writeString(staging.resolve(resultName), after, StandardCharsets.UTF_8);
        Properties p = new Properties(); p.setProperty("path", path.toAbsolutePath().normalize().toString()); p.setProperty("timestamp", timestamp);
        p.setProperty("operation", !hasOld ? "CREATE" : !hasResult ? "DELETE" : "EDIT");
        if (hasOld) p.setProperty("old",oldName); if (hasResult) p.setProperty("result",resultName);
        try (Writer w = Files.newBufferedWriter(staging.resolve("metadata.properties"))) { p.store(w,"NeuralSoul file history"); }
        Files.move(staging, ROOT.resolve(id)); staging = null;
      } catch (IOException | RuntimeException e) { report(e); }
      finally { if(staging != null) try(var paths = Files.walk(staging)) { for(Path x:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(x); } catch(IOException e) { report(e); } }
    }); } catch (RejectedExecutionException e) { report(new IOException("History queue full or closed; snapshot not saved: " + path)); }
  }
  private static void report(Exception e) { error.set(e.toString()); System.err.println("[FileBackup] " + e); }
  public static List<Entry> list() throws IOException {
    if (!Files.isDirectory(ROOT)) return List.of();
    List<Entry> result = new ArrayList<>();
    try (var dirs = Files.list(ROOT)) {
      for (Path d : dirs.filter(x -> Files.isDirectory(x, LinkOption.NOFOLLOW_LINKS) && !x.getFileName().toString().startsWith(".")).toList()) {
        Path meta = d.resolve("metadata.properties"); if (!Files.isRegularFile(meta, LinkOption.NOFOLLOW_LINKS)) continue;
        try (Reader r = Files.newBufferedReader(meta)) {
          Properties p = new Properties(); p.load(r);
          result.add(new Entry(d,p.getProperty("timestamp", ""),p.getProperty("path", ""),p.getProperty("operation", ""),version(d,p.getProperty("old")),version(d,p.getProperty("result"))));
        } catch(IOException | RuntimeException e) { report(e); }
      }
    }
    result.sort(Comparator.comparing(Entry::timestamp).reversed().thenComparing(e -> e.folder().toString())); return List.copyOf(result);
  }
  private static Path version(Path folder,String name) {
    if (name == null) return null; Path p = folder.resolve(name).normalize();
    return folder.equals(p.getParent()) && Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS) ? p : null;
  }
}
