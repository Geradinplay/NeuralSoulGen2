package com.neuralsoul.files;

import java.io.IOException;
import com.neuralsoul.files.editing.EditEngine;
import com.neuralsoul.files.editing.FileBackupHistory;
import com.neuralsoul.files.editing.PatchParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Local filesystem operations exposed to the agent. Permission is enforced by GenerationPipeline. */
public final class FileToolService {
  private static final int MAX_READ_CHARS = 180_000;
  private static final int MAX_GREP_MATCHES = 80;
  private final FileSearchService search = new FileSearchService();
  private volatile List<String> preferredRoots = List.of();

  public void setSearchMaxVisited(int value) { search.setMaxVisited(value); }

  public void setPreferredRoots(Collection<String> roots) {
    preferredRoots = roots == null ? List.of() : roots.stream()
        .filter(Objects::nonNull).map(String::trim).filter(value -> !value.isBlank())
        .map(FileToolService::resolvePath).distinct().toList();
  }

  public String execute(String operation, List<String> args) throws IOException {
    String op = operation.toLowerCase(Locale.ROOT);
    try {
      if (!args.isEmpty() && hasMask(args.get(0)) && Set.of("list", "glob", "search").contains(op)
          && (!op.equals("search") || args.size() == 1)) {
        String mask = args.get(0).replace('\\', '/');
        int first = firstMask(mask), slash = mask.lastIndexOf('/', first);
        String root = slash < 0 ? "." : mask.substring(0, slash + 1);
        String pattern = mask.substring(slash + 1);
        return glob(List.of(root, pattern));
      }
      if (op.equals("search") && args.size() >= 2 && hasMask(args.get(1))) return glob(args);
      if (!args.isEmpty() && hasMask(args.get(0)) && !op.equals("roots") && !op.equals("apply_patch"))
        return "FILE_TOOL_ERROR: wildcard paths are allowed only for list/glob/search; use a concrete path.";
      return switch (op) {
      case "roots" -> roots(args);
      case "list" -> list(args);
      case "glob" -> glob(args);
      case "search" -> search(args);
      case "grep" -> grep(args);
      case "read" -> read(args);
      case "write" -> write(args);
      case "edit" -> edit(args);
      case "patch" -> patch(args);
      case "apply_patch" -> applyMutation(op, args);
      case "delete" -> delete(args);
      default -> "FILE_TOOL_ERROR: unknown operation '" + operation
          + "'. Supported: roots, list, glob, search, grep, read, write, edit, patch, apply_patch, delete.";
      };
    } catch (IllegalArgumentException | java.io.UncheckedIOException e) {
      return "FILE_TOOL_ERROR: " + e.getMessage();
    }
  }

  public static boolean hasMask(String value) { return value != null && firstMask(value) >= 0; }
  private static int firstMask(String value) {
    int star = value.indexOf('*'), question = value.indexOf('?');
    return star < 0 ? question : question < 0 ? star : Math.min(star, question);
  }

  private String roots(List<String> args) {
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT roots\n");
    for (String root : preferredRoots) {
      Path path = Path.of(root);
      if (Files.exists(path)) out.append("[PREFERRED] ").append(path).append('\n');
    }
    for (Path root : FileSystems.getDefault().getRootDirectories()) {
      out.append("[ROOT] ").append(root.toAbsolutePath().normalize()).append('\n');
    }
    return out.toString();
  }

  private String list(List<String> args) throws IOException {
    Path dir = path(require(args, 0, "directory path"));
    if (!Files.isDirectory(dir)) return "FILE_TOOL_ERROR: not a directory: " + dir;
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT list ").append(dir).append('\n');
    int count = 0;
    try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
      List<Path> entries = new ArrayList<>();
      for (Path entry : stream) entries.add(entry);
      entries.sort(Comparator.comparing(p -> String.valueOf(p.getFileName()), String.CASE_INSENSITIVE_ORDER));
      for (Path entry : entries) {
        if (count++ >= 500) {
          out.append("[TRUNCATED: more than 500 entries]\n");
          break;
        }
        out.append(Files.isDirectory(entry) ? "[DIR] " : "[FILE] ")
            .append(entry.toAbsolutePath().normalize()).append('\n');
      }
    }
    if (count == 0) out.append("Directory is empty.\n");
    return out.toString();
  }

  private String search(List<String> args) {
    // Preferred agent form: search|path|name. Keep search|query for compatibility.
    Path root = null;
    String query;
    if (args.size() >= 2 && !args.get(1).isBlank()) {
      root = path(require(args, 0, "search root"));
      query = require(args, 1, "search query");
      if (!Files.isDirectory(root)) return "FILE_TOOL_ERROR: search root is not a directory: " + root;
    } else {
      query = require(args, 0, "search query");
    }
    List<FileSearchResult> found = root == null
        ? search.searchPrioritized(preferredRoots, query, 30)
        : search.searchIn(root, query, 30);
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT search");
    if (root != null) out.append(" in ").append(root);
    out.append('\n');
    if (found.isEmpty()) return out.append("No matching files or folders found. Do not invent paths.").toString();
    for (FileSearchResult f : found) out.append(f.directory() ? "[DIR] " : "[FILE] ").append(f.path()).append('\n');
    return out.toString();
  }

  /** OpenCode-style path glob below an explicit root. It never reads file contents. */
  private String glob(List<String> args) throws IOException {
    Path root = Path.of(resolveToolPath(require(args, 0, "glob root")));
    String pattern = require(args, 1, "glob pattern").replace('\\', '/');
    if (!Files.isDirectory(root)) return "FILE_TOOL_ERROR: glob root is not a directory: " + root;
    java.util.regex.Pattern matcher = globRegex(pattern);
    int depth = pattern.contains("**") ? 20 : Math.min(20, pattern.split("/", -1).length);
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT glob ").append(pattern)
        .append(" in ").append(root).append('\n');
    int matches = 0;
    int visited = 0;
    try (var stream = Files.walk(root, depth)) {
      Iterator<Path> it = stream.iterator();
      while (it.hasNext() && visited++ < 120_000 && matches < 100) {
        Path item = it.next();
        if (item.equals(root)) continue;
        Path relative = root.relativize(item);
        String unix = relative.toString().replace('\\', '/');
        if (matcher.matcher(unix).matches()) {
          out.append(Files.isDirectory(item) ? "[DIR] " : "[FILE] ")
              .append(item.toAbsolutePath().normalize()).append('\n');
          matches++;
        }
      }
    }
    if (matches == 0) out.append("No matching paths found.\n");
    if (matches >= 100) out.append("[TRUNCATED: 100 matches]\n");
    return out.toString();
  }

  static java.util.regex.Pattern globRegex(String pattern) {
    StringBuilder regex = new StringBuilder("^");
    for (int i = 0; i < pattern.length(); i++) {
      char ch = pattern.charAt(i);
      if (ch == '*') {
        if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '*') {
          i++;
          if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '/') { i++; regex.append("(?:.*/)?"); }
          else regex.append(".*");
        } else regex.append("[^/]*");
      } else if (ch == '?') regex.append("[^/]");
      else regex.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
    }
    return java.util.regex.Pattern.compile(regex.append('$').toString(),
        java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
  }

  private String grep(List<String> args) throws IOException {
    Path target = path(require(args, 0, "path"));
    String expression = require(args, 1, "regular expression");
    if (!Files.exists(target)) return "FILE_TOOL_ERROR: path does not exist: " + target;
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT grep ").append(target).append('\n');
    java.util.regex.Pattern pattern;
    try {
      pattern = java.util.regex.Pattern.compile(expression,
          java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    } catch (java.util.regex.PatternSyntaxException e) {
      return "FILE_TOOL_ERROR: invalid grep regular expression: " + e.getDescription();
    }
    int[] count = {0};
    if (Files.isRegularFile(target)) grepFile(target, pattern, out, count);
    else {
      try (var stream = Files.walk(target, 10)) {
        Iterator<Path> it = stream.filter(Files::isRegularFile).iterator();
        while (it.hasNext() && count[0] < MAX_GREP_MATCHES) {
          Path p = it.next();
          if (isTextCandidate(p)) grepFile(p, pattern, out, count);
        }
      }
    }
    if (count[0] == 0) out.append("No matches found.\n");
    return out.toString();
  }

  private void grepFile(Path file, java.util.regex.Pattern pattern, StringBuilder out, int[] count) {
    try (var lines = Files.lines(file, StandardCharsets.UTF_8)) {
      Iterator<String> iterator = lines.iterator();
      int line = 0;
      while (iterator.hasNext() && count[0] < MAX_GREP_MATCHES) {
        String value = iterator.next();
        line++;
        if (pattern.matcher(value).find()) {
          out.append(file).append(':').append(line).append(": ").append(value).append('\n');
          count[0]++;
        }
      }
    } catch (IOException | RuntimeException ignored) {}
  }

  private String read(List<String> args) throws IOException {
    Path p = path(require(args, 0, "path"));
    if (!Files.isRegularFile(p)) return "FILE_TOOL_ERROR: not a readable file: " + p;
    int offset = positiveInt(args, 1, 1);
    int limit = Math.min(2000, positiveInt(args, 2, 400));
    StringBuilder out = new StringBuilder("FILE_TOOL_RESULT read ").append(p)
        .append(" lines ").append(offset).append("-").append(offset + limit - 1).append('\n');
    int chars = 0;
    int emitted = 0;
    int line = 0;
    try (var lines = Files.lines(p, StandardCharsets.UTF_8)) {
      Iterator<String> iterator = lines.iterator();
      while (iterator.hasNext() && emitted < limit && chars < MAX_READ_CHARS) {
        String value = iterator.next();
        line++;
        if (line < offset) continue;
        String numbered = line + ": " + value + '\n';
        if (chars + numbered.length() > MAX_READ_CHARS) break;
        out.append(numbered);
        chars += numbered.length();
        emitted++;
      }
    }
    if (emitted == limit || chars >= MAX_READ_CHARS) out.append("[TRUNCATED: request the next offset to continue]\n");
    if (emitted == 0) out.append("[NO LINES AT THIS OFFSET]\n");
    return out.toString();
  }

  public EditEngine.Plan planMutation(String op, List<String> args) throws IOException {
    if (op.equals("apply_patch")) return PatchParser.plan(require(args, 0, "patch"), this::mutationPath);
    Path p = mutationPath(require(args, 0, "path"));
    if (op.equals("write")) {
      String content = argument(args, 1);
      return EditEngine.write(p, args.size() > 2 && args.get(2).equals("json") ? content : unescapeLiteralEscapes(content));
    }
    boolean json = args.size() > 4 && args.get(4).equals("json");
    String old = argument(args, 1), replacement = argument(args, 2);
    return EditEngine.edit(p, json ? old : unescapeLiteralEscapes(old), json ? replacement : unescapeLiteralEscapes(replacement), args.size() > 3 && Boolean.parseBoolean(args.get(3)));
  }
  private Path mutationPath(String raw) {
    if (raw.isBlank() || hasMask(raw)) throw new IllegalArgumentException("Concrete file path required");
    return Path.of(resolveToolPath(raw)).toAbsolutePath().normalize();
  }
  private static String argument(List<String> args, int index) {
    if (index >= args.size() || args.get(index) == null) throw new IllegalArgumentException("Missing argument " + index);
    return args.get(index);
  }
  private String applyMutation(String op, List<String> args) throws IOException {
    EditEngine.Plan plan = planMutation(op, args);
    plan.commit();
    return "FILE_TOOL_RESULT " + op + "\n" + plan.paths() + "\n" + plan.diff();
  }
  private String write(List<String> args) throws IOException { return applyMutation("write", args); }
  private String edit(List<String> args) throws IOException { return applyMutation("edit", args); }

  /**
   * Small local models sometimes send escaped text like "line1\\nline2\\t\\tline3"
   * with literal backslash-n sequences instead of real line breaks (observed: a
   * whole HTML page written on one line). When the argument contains no real
   * newline at all but does contain escape sequences, expand them. Text that
   * already has real newlines is left untouched, so intentional "\\n" inside code
   * strings keeps its literal meaning.
   */
  static String unescapeLiteralEscapes(String value) {
    if (value == null || value.indexOf('\n') >= 0) return value;
    if (!value.contains("\\n") && !value.contains("\\t") && !value.contains("\\r")) return value;
    return value
        .replace("\\r\\n", "\n")
        .replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\r", "\n");
  }

  /** Focused exact replacement; named patch to match the higher-level agent vocabulary. */
  private String patch(List<String> args) throws IOException {
    return applyMutation("patch", args);
  }

  /** Snapshot each removed regular file before deletion, archive only successful removals. */
  private String delete(List<String> args) throws IOException {
    Path p = path(require(args, 0, "path"));
    if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return "FILE_TOOL_ERROR: path does not exist: " + p;
    List<Path> all;
    try (var stream = Files.walk(p)) { all = stream.sorted(Comparator.reverseOrder()).toList(); }
    int files = 0, dirs = 0;
    for (Path item : all) {
      boolean regular = Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS);
      boolean directory = Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS);
      byte[] old = regular && FileBackupHistory.enabled() ? Files.readAllBytes(item) : null;
      Files.delete(item);
      if (regular) { files++; FileBackupHistory.recordDeletion(item, old); }
      else if (directory) dirs++;
    }
    return "FILE_TOOL_RESULT delete\nDeleted: " + p + "\nFiles: " + files + ", directories: " + dirs;
  }

  /**
   * Resolves a path for actual tool execution. A bare relative name (e.g. "index.html")
   * must never anchor to the application's own working directory: the model could then
   * read or mutate NeuralSoul's own files by accident. Such paths are anchored to the
   * configured preferred roots (the user's project folders) instead; if the file does
   * not exist there, the first preferred root is used so the resulting FILE_TOOL_ERROR
   * shows the intended absolute path and the model can retry via search.
   */
  public String resolveToolPath(String raw) {
    String value = raw == null ? "" : raw.trim();
    if (hasMask(value)) return value;
    if (isBareRelative(value)) {
      List<String> roots = preferredRoots;
      String windowsStyle = value.replace('/', '\\');
      for (String root : roots) {
        Path candidate = Path.of(root, windowsStyle).normalize();
        if (Files.exists(candidate)) return candidate.toString();
      }
      if (!roots.isEmpty()) {
        return Path.of(roots.get(0), windowsStyle).normalize().toString();
      }
    }
    return resolvePath(value);
  }

  /** True for names like "index.html" or "subdir\file.txt" — no drive, UNC, ~ or %var% prefix. */
  private static boolean isBareRelative(String value) {
    if (value.isBlank()) return false;
    String v = value.replace('/', '\\');
    if (v.startsWith("\\\\") || (v.length() >= 2 && v.charAt(1) == ':')) return false;
    if (v.startsWith("~") || v.startsWith("%")) return false;
    return !Path.of(v).isAbsolute();
  }

  public static String resolvePath(String raw) {
    if (raw == null) return "";
    String value = raw.trim().replace('/', '\\');

    String envHome = System.getenv("USERPROFILE");
    String home = envHome != null && !envHome.isBlank()
        ? envHome.replace('/', '\\')
        : System.getProperty("user.home", "").replace('/', '\\');
    String appData = System.getenv("APPDATA");
    String localAppData = System.getenv("LOCALAPPDATA");
    String temp = System.getenv("TEMP");

    // NeuralSoul uses local profile folders only. No OneDrive lookup/redirection.
    String desktop = home.isBlank() ? "" : home + "\\Desktop";
    String documents = home.isBlank() ? "" : home + "\\Documents";
    String downloads = home.isBlank() ? "" : home + "\\Downloads";

    value = replaceIgnoreCase(value, "%USERPROFILE%", home);
    value = replaceIgnoreCase(value, "%APPDATA%", appData);
    value = replaceIgnoreCase(value, "%LOCALAPPDATA%", localAppData);
    value = replaceIgnoreCase(value, "%TEMP%", temp);
    value = replaceIgnoreCase(value, "%TMP%", System.getenv("TMP"));
    value = replaceIgnoreCase(value, "%DESKTOP%", desktop);
    value = replaceIgnoreCase(value, "%DOCUMENTS%", documents);
    value = replaceIgnoreCase(value, "%DOWNLOADS%", downloads);

    if (value.equals("~")) value = home;
    else if (value.startsWith("~\\")) value = home + value.substring(1);

    // IMPORTANT: never trust a username invented by the LLM.
    // Any C:\Users\<anything>\... path is rebased onto the actual current user.
    // Example:
    // C:\Users\Ваш_Имя\Документы\x.txt -> C:\Users\rocsa\Documents\x.txt
    // C:\Users\Bob\Desktop\x.txt       -> C:\Users\rocsa\Desktop\x.txt
    value = rebaseWindowsUserPath(value, home);

    // Normalize localized/common standard folder names immediately below the profile.
    value = normalizeProfileStandardFolders(value, home, desktop, documents, downloads);

    // Relative standard folders are also resolved under the actual current profile.
    value = replaceLeadingLocalFolder(value, desktop, "desktop", "рабочий стол");
    value = replaceLeadingLocalFolder(value, documents, "documents", "документы", "my documents");
    value = replaceLeadingLocalFolder(value, downloads, "downloads", "загрузки");

    return Path.of(value).toAbsolutePath().normalize().toString();
  }

  private static String rebaseWindowsUserPath(String value, String home) {
    if (home == null || home.isBlank() || value == null || value.isBlank()) return value;
    String normalized = value.replace('/', '\\');

    // Match C:\Users\<one path segment> case-insensitively.
    java.util.regex.Matcher matcher = java.util.regex.Pattern
        .compile("(?i)^([a-z]:\\\\users\\\\)([^\\\\]+)(.*)$")
        .matcher(normalized);
    if (!matcher.matches()) return value;

    String tail = matcher.group(3);
    String rebased = home + tail;
    if (!normalized.equalsIgnoreCase(rebased)) {
      System.out.println("[FileTool] rebased model user path: " + normalized + " -> " + rebased);
    }
    return rebased;
  }

  private static String normalizeProfileStandardFolders(
      String value, String home, String desktop, String documents, String downloads) {
    if (home == null || home.isBlank()) return value;
    String normalized = value.replace('/', '\\');
    String prefix = home.endsWith("\\") ? home : home + "\\";
    if (!normalized.regionMatches(true, 0, prefix, 0, prefix.length())) return value;

    String rest = normalized.substring(prefix.length());
    int slash = rest.indexOf('\\');
    String folder = slash >= 0 ? rest.substring(0, slash) : rest;
    String tail = slash >= 0 ? rest.substring(slash) : "";
    String f = folder.toLowerCase(Locale.ROOT);

    if (f.equals("desktop") || f.equals("рабочий стол")) return desktop + tail;
    if (f.equals("documents") || f.equals("документы") || f.equals("my documents")) return documents + tail;
    if (f.equals("downloads") || f.equals("загрузки")) return downloads + tail;
    return value;
  }

  private static String replaceLeadingLocalFolder(String value, String actual, String... aliases) {
    if (actual == null || actual.isBlank()) return value;
    String normalized = value.replace('/', '\\');
    String lower = normalized.toLowerCase(Locale.ROOT);
    for (String alias : aliases) {
      String a = alias.toLowerCase(Locale.ROOT);
      if (lower.equals(a)) return actual;
      if (lower.startsWith(a + "\\")) return actual + normalized.substring(alias.length());
    }
    return value;
  }

  private static String replaceIgnoreCase(String value, String token, String replacement) {
    if (replacement == null || replacement.isBlank()) return value;
    return value.replaceAll("(?i)" + java.util.regex.Pattern.quote(token),
        java.util.regex.Matcher.quoteReplacement(replacement));
  }

  private static Path path(String raw) { return Path.of(resolvePath(raw)); }

  private static int positiveInt(List<String> args, int index, int fallback) {
    if (args == null || index >= args.size() || args.get(index) == null || args.get(index).isBlank()) return fallback;
    try { return Math.max(1, Integer.parseInt(args.get(index).trim())); }
    catch (NumberFormatException ignored) { return fallback; }
  }
  private static String require(List<String> args, int i, String name) {
    if (args == null || i >= args.size() || args.get(i) == null || args.get(i).isBlank())
      throw new IllegalArgumentException("Missing " + name);
    return args.get(i);
  }
  private static boolean isTextCandidate(Path p) {
    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
    return n.endsWith(".java") || n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".json")
        || n.endsWith(".xml") || n.endsWith(".yml") || n.endsWith(".yaml") || n.endsWith(".properties")
        || n.endsWith(".css") || n.endsWith(".js") || n.endsWith(".ts") || n.endsWith(".py")
        || n.endsWith(".c") || n.endsWith(".cpp") || n.endsWith(".h") || n.endsWith(".hpp")
        || n.endsWith(".gradle") || n.endsWith(".pom") || n.endsWith(".log");
  }
}
