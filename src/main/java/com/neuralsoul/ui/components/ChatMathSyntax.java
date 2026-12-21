package com.neuralsoul.ui.components;

import java.util.*;
import java.util.regex.*;

/** Protects complete LaTeX spans before CommonMark can interpret underscores, braces or backslashes. */
final class ChatMathSyntax {
  record Formula(String latex, String source, boolean display) {}
  private static final int MAX_FORMULA = 4096;
  private static final int MAX_COUNT = 256;
  final String markdown;
  private final List<Formula> formulas;
  private final Pattern tokens;

  private ChatMathSyntax(String markdown, List<Formula> formulas, String prefix) {
    this.markdown = markdown;
    this.formulas = List.copyOf(formulas);
    this.tokens = Pattern.compile(Pattern.quote(prefix) + "(\\d+)X");
  }

  static ChatMathSyntax mask(String source, BitSet protectedChars) {
    String prefix = "NSMathTokenX";
    while (source.contains(prefix)) prefix += "X";
    if(source.indexOf('$')<0 && !source.contains("\\(") && !source.contains("\\["))
      return new ChatMathSyntax(source,List.of(),prefix);
    StringBuilder result = new StringBuilder(source.length());
    List<Formula> formulas = new ArrayList<>();
    for (int i = 0; i < source.length();) {
      if (formulas.size() >= MAX_COUNT || protectedChars.get(i) || escaped(source,i)) {
        result.append(source.charAt(i++)); continue;
      }
      String open = null, close = null;
      boolean display = false;
      if (source.startsWith("$$", i)) { open = close = "$$"; display = true; }
      else if (source.startsWith("\\[", i)) { open = "\\["; close = "\\]"; display = true; }
      else if (source.startsWith("\\(", i)) { open = "\\("; close = "\\)"; }
      else if (source.charAt(i) == '$' && (i == 0 || source.charAt(i-1) != '$')
          && i+1 < source.length() && !Character.isWhitespace(source.charAt(i+1))) {
        open = close = "$";
      }
      if (open == null) { result.append(source.charAt(i++)); continue; }
      int start = i + open.length(), end = findEnd(source,start,close,display);
      if (end < 0 || end == start || source.substring(start,end).isBlank()) {
        result.append(source, i, start); i = start; continue;
      }
      int after = end + close.length();
      // Do not swallow literal code/link spans or their delimiters. Display math can
      // contain indented lines which CommonMark would otherwise classify as code.
      int protectedAt = protectedChars.nextSetBit(i);
      if (!display && protectedAt >= 0 && protectedAt < after) {
        result.append(source,i,start); i = start; continue;
      }
      formulas.add(new Formula(source.substring(start,end).strip(),source.substring(i,after),display));
      result.append(prefix).append(formulas.size()-1).append('X');
      i = after;
    }
    return new ChatMathSyntax(result.toString(),formulas,prefix);
  }

  private static int findEnd(String s,int from,String close,boolean display) {
    int limit = Math.min(s.length(),from+MAX_FORMULA+close.length());
    for (int i=from;i<limit;i++) {
      if (!display && (s.charAt(i)=='\n' || s.charAt(i)=='\r')) return -1;
      if (!s.startsWith(close,i) || escaped(s,i)) continue;
      if (close.equals("$")) {
        if (i == from || Character.isWhitespace(s.charAt(i-1))
            || (i+1<s.length() && (s.charAt(i+1)=='$' || Character.isDigit(s.charAt(i+1)))))
          return -1; // currency or another opening delimiter, not an end
      }
      return i;
    }
    return -1;
  }

  private static boolean escaped(String s,int at) {
    int n=0;
    while (at>0 && s.charAt(--at)=='\\') n++;
    return (n&1)!=0;
  }

  Matcher matcher(String value) { return tokens.matcher(value); }
  Formula formula(Matcher match) {
    int index=Integer.parseInt(match.group(1));
    return formulas.get(index);
  }
  boolean hasMath() { return !formulas.isEmpty(); }
  boolean displayOnly(String value) {
    Matcher m=matcher(value.strip());
    return m.matches() && formula(m).display();
  }
  String restore(String text) {
    if (text==null || formulas.isEmpty()) return text;
    Matcher m=matcher(text);
    StringBuffer out=new StringBuffer();
    while(m.find()) m.appendReplacement(out,Matcher.quoteReplacement(formula(m).source()));
    m.appendTail(out);
    return out.toString();
  }
}
