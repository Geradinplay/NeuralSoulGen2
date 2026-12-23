package com.neuralsoul.files;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Terminal execution. The caller must obtain authorization (manual or auto-approval) before invoking execute. */
public final class CommandToolService {
  private CommandToolService() {}
  public record Request(String shell, Path directory, String command) {}
  @FunctionalInterface public interface Cancellation { void check() throws InterruptedException; }
  public static Request parse(String task) {
    String[] fields = Objects.toString(task, "").split("\\|", 3);
    if (fields.length != 3 || fields[2].isBlank()) throw new IllegalArgumentException("Expected cmd|directory|command or powershell|directory|command");
    String shell = fields[0].trim().toLowerCase(Locale.ROOT);
    if (!Set.of("cmd", "powershell").contains(shell)) throw new IllegalArgumentException("Unsupported shell: " + shell);
    Path directory = Path.of(fields[1].trim());
    if (!directory.isAbsolute() || !Files.isDirectory(directory)) throw new IllegalArgumentException("Working directory must be an existing absolute directory");
    return new Request(shell, directory.normalize(), fields[2]);
  }
  @FunctionalInterface public interface OutputListener { void update(String output) throws InterruptedException; }
  public static String execute(Request request, Cancellation cancellation) throws IOException, InterruptedException {
    return execute(request, cancellation, output -> {});
  }
  public static String execute(Request request, Cancellation cancellation, OutputListener updates) throws IOException, InterruptedException {
    if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) return "COMMAND_TOOL_ERROR: Windows required";
    cancellation.check();
    String windows = System.getenv("SystemRoot");
    if (windows == null || windows.isBlank()) throw new IOException("SystemRoot unavailable");
    Path system = Path.of(windows, "System32");
    List<String> args = request.shell().equals("cmd")
        ? List.of(system.resolve("cmd.exe").toString(), "/d", "/c", request.command())
        : List.of(system.resolve("WindowsPowerShell/v1.0/powershell.exe").toString(), "-NoLogo", "-NoProfile", "-NonInteractive", "-Command", request.command());
    System.out.println("[CommandTool/Process] start cwd=" + request.directory() + " argv=" + args);
    Process process = new ProcessBuilder(args).directory(request.directory().toFile()).start();
    System.out.println("[CommandTool/Process] pid=" + process.pid());
    Capture stdout = new Capture(process.getInputStream()), stderr = new Capture(process.getErrorStream());
    Thread out = new Thread(stdout, "command-stdout"), err = new Thread(stderr, "command-stderr");
    out.setDaemon(true); err.setDaemon(true); out.start(); err.start();
    Set<ProcessHandle> children = new HashSet<>();
    try {
      process.getOutputStream().close();
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
      boolean timeout = false;
      long lastUpdate = 0;
      String lastOutput = "";
      while (true) {
        cancellation.check();
        process.descendants().forEach(children::add);
        long now = System.nanoTime();
        if (now - lastUpdate >= TimeUnit.MILLISECONDS.toNanos(400)) {
          String output = "stdout:\n" + stdout.text() + "\nstderr:\n" + stderr.text();
          if (!output.equals(lastOutput)) { updates.update(output); lastOutput = output; }
          lastUpdate = now;
        }
        if (process.waitFor(100, TimeUnit.MILLISECONDS)) break;
        if (System.nanoTime() >= deadline) { timeout = true; break; }
      }
      if (timeout) {
        System.out.println("[CommandTool/Process] timeout pid=" + process.pid() + "\nstdout:\n" + stdout.text() + "\nstderr:\n" + stderr.text());
        return "COMMAND_TOOL_ERROR: timeout after 60 seconds\nstdout:\n" + stdout.text() + "\nstderr:\n" + stderr.text();
      }
      out.join(500); err.join(500);
      String result = "COMMAND_TOOL_RESULT\nexitCode=" + process.exitValue() + "\nstdout:\n" + stdout.text() + "\nstderr:\n" + stderr.text();
      System.out.println("[CommandTool/Process] pid=" + process.pid() + "\n" + result);
      return result;
    } catch (InterruptedException | IOException failure) {
      System.out.println("[CommandTool/Process] interrupted or failed pid=" + process.pid() + " error=" + failure);
      throw failure;
    } finally {
      process.descendants().forEach(children::add);
      children.forEach(p -> { if (p.isAlive()) p.destroyForcibly(); });
      if (process.isAlive()) process.destroyForcibly();
      try { process.getInputStream().close(); } catch (IOException ignored) {}
      try { process.getErrorStream().close(); } catch (IOException ignored) {}
    }
  }
  private static final class Capture implements Runnable {
    private final InputStream stream;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    private boolean truncated;
    Capture(InputStream stream) { this.stream = stream; }
    @Override public void run() {
      try (stream) {
        byte[] bytes = new byte[4096]; int n;
        while ((n = stream.read(bytes)) != -1) synchronized (this) {
          int count = Math.min(n, 65536 - buffer.size());
          buffer.write(bytes, 0, count); if (count < n) truncated = true;
        }
      } catch (IOException ignored) {}
    }
    synchronized String text() { return buffer.toString(Charset.defaultCharset()) + (truncated ? "\n[OUTPUT TRUNCATED]" : ""); }
  }
}
