package com.neuralsoul.mockup;

import java.util.function.UnaryOperator;

/** An HTML presentation block, not an agent call. Stored verbatim with the answer. */
public final class MockupProtocol {
  public static final String OPEN = "```neuralsoul-html\n";
  public static final String OPEN_CRLF = "```neuralsoul-html\r\n";
  public static final java.util.List<String> OPENERS = java.util.List.of(OPEN,OPEN_CRLF);
  public static final String CLOSE = "\n```";
  public static final int MAX_CHARS = 48_000;
  private MockupProtocol() {}

  public static int end(String text, int start) { return end(text,start,true); }
  public static int end(String text,int start,boolean finishing) {
    String opener=openerAt(text,start);
    if(opener==null) return -1;
    return closingFenceEnd(text,start+opener.length(),finishing);
  }
  /** Streaming must not accept a fence at a chunk boundary before its line ends. */
  public static int closingFenceEnd(String text,int from,boolean finishing) {
    int at=from;
    while ((at = text.indexOf(CLOSE, at)) >= 0) {
      int end = at + CLOSE.length();
      if(end==text.length())return finishing?end:-1;
      if(text.charAt(end)=='\n'||text.charAt(end)=='\r')return end;
      at=end;
    }
    return -1;
  }

  /** Transform only ordinary conversational text; HTML is opaque even if incomplete. */
  public static String mapProse(String text, UnaryOperator<String> op, boolean preserveBlocks) {
    if (text == null || text.isEmpty()) return "";
    StringBuilder result = new StringBuilder();
    int from = 0, at;
    while ((at = start(text, from)) >= 0) {
      result.append(op.apply(text.substring(from, at)));
      int end = end(text, at);
      if (end < 0) end = text.length();
      if (preserveBlocks) result.append(text, at, end);
      else result.append('\n');
      from = end;
    }
    return result.append(op.apply(text.substring(from))).toString();
  }
  public static String prose(String text) { return mapProse(text, s -> s, false); }
  public static boolean explicitPreviewRequest(String text) {
    if (text == null) return false;
    String t=text.toLowerCase(java.util.Locale.ROOT);
    boolean inChat=t.contains("в чате") || t.contains("в этом чате") || t.contains("in chat") || t.contains("in the chat");
    boolean visual=t.matches("(?s).*(?:макет|диаграмм|график|калькулятор|визуализац|mockup|chart|diagram|calculator|preview).*");
    boolean fileWork=t.matches("(?s).*(?:файл|папк|проект|сохран|запиш|записать|на диск|file|folder|project|save|directory|[a-z]:[\\\\/]).*");
    return inChat && visual && !fileWork;
  }

  public static int start(String text,int from) {
    int best=-1;
    for(String opener:OPENERS) {
      int at=text.indexOf(opener,from);
      if(at>=0 && (best<0 || at<best)) best=at;
    }
    return best;
  }
  public static String openerAt(String text,int index) {
    for(String opener:OPENERS) if(text.startsWith(opener,index)) return opener;
    return null;
  }
  public static boolean isBlock(String text) { return text!=null && OPENERS.contains(text); }
}
