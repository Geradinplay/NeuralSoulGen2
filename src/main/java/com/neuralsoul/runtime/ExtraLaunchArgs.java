package com.neuralsoul.runtime;

import java.util.ArrayList;
import java.util.List;

/** Parses additional argv entries without a shell or environment expansion. */
public final class ExtraLaunchArgs {
  private ExtraLaunchArgs() {}

  public static List<String> parse(String raw) {
    List<String> args = new ArrayList<>();
    if (raw == null || raw.isBlank()) return args;
    StringBuilder token = new StringBuilder();
    char quote = 0;
    boolean started = false;
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c == 0) throw new IllegalArgumentException("NUL in llama.cpp launch arguments");
      if (quote != 0) {
        if (c == quote) quote = 0;
        else token.append(c);
      } else if (c == '\"' || c == '\'') {
        quote = c;
        started = true;
      } else if (Character.isWhitespace(c)) {
        if (started) { args.add(token.toString()); token.setLength(0); started = false; }
      } else {
        token.append(c);
        started = true;
      }
    }
    if (quote != 0) throw new IllegalArgumentException("Незакрытая кавычка в дополнительных аргументах llama.cpp");
    if (started) args.add(token.toString());
    return args;
  }

  public static void append(List<String> command, String raw) {
    command.addAll(parse(raw));
  }
}
