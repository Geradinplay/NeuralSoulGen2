package com.neuralsoul.ui.components;

import java.util.*;
import java.util.regex.*;

/** Lexical highlighting only: the animation compiler remains authoritative. */
public final class FormulaSyntax {
  private FormulaSyntax() {}
  public enum Kind { PARAMETER, FUNCTION, CONSTANT, VARIABLE, NUMBER, OPERATOR, COMMENT }
  public record Token(int start, int end, Kind kind) {}
  private static final Set<String> FUNCTIONS = Set.of("sin","cos","abs","sqrt","exp","log","floor","ceil","min","max","pow","eq","gt","ge","clamp","lerp","smoothstep","choose","prev","rand");
  private static final Set<String> CONSTANTS = Set.of("t","dt","pi","e");
  private static final Pattern TOKEN = Pattern.compile("#[^\\r\\n]*|[A-Za-z_][A-Za-z0-9_]*|(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)|[=+*/^(),-]");
  public static List<Token> tokenize(String line) {
    List<Token> result = new ArrayList<>();
    Matcher m = TOKEN.matcher(line);
    while (m.find()) {
      String s = m.group();
      Kind kind;
      if (s.startsWith("#")) kind = Kind.COMMENT;
      else if (Character.isDigit(s.charAt(0)) || s.startsWith(".")) kind = Kind.NUMBER;
      else if (s.startsWith("Param")) kind = Kind.PARAMETER;
      else if (CONSTANTS.contains(s)) kind = Kind.CONSTANT;
      else if (FUNCTIONS.contains(s) && line.substring(m.end()).stripLeading().startsWith("(")) kind = Kind.FUNCTION;
      else if (Character.isLetter(s.charAt(0)) || s.startsWith("_")) kind = Kind.VARIABLE;
      else kind = Kind.OPERATOR;
      result.add(new Token(m.start(), m.end(), kind));
    }
    return result;
  }
}
