package com.neuralsoul.avatar;

import java.util.*;

/** Built-in monochrome vector icons, independent of fonts and external assets. */
public final class EmotionIcons {
  private EmotionIcons() {}
  private static final Map<String,String> PATHS = new LinkedHashMap<>();
  private static final String FACE = "M8 1 A7 7 0 1 1 7.99 1 Z ";
  private static final String EYES = "M5 6 V6.6 M11 6 V6.6 ";
  static {
    put("none", "");
    put("smile", FACE+EYES+"M4.5 9 Q8 13 11.5 9");
    put("laugh", FACE+"M3.5 6 Q5 4 6.5 6 M9.5 6 Q11 4 12.5 6 M4 9 H12 Q8 15 4 9 Z");
    put("grin", FACE+EYES+"M3.5 9 H12.5 Q8 14 3.5 9 Z M5 11 H11");
    put("wink", FACE+"M5 6 V6.6 M9.5 6 L11 5 L12.5 6 M4.5 9 Q8 13 11.5 9");
    put("sad", FACE+EYES+"M4.5 12 Q8 8 11.5 12");
    put("cry", FACE+EYES+"M4 7 V10 M12 7 V10 M5 12 Q8 9 11 12");
    put("angry", FACE+"M4 5 L7 6.5 M12 5 L9 6.5 M5 11 Q8 8 11 11");
    put("neutral", FACE+EYES+"M5 10 H11");
    put("surprised", FACE+EYES+"M8 9 A2 2 0 1 1 7.99 9 Z");
    put("sleepy", FACE+"M3.5 6 Q5 8 6.5 6 M9.5 6 Q11 8 12.5 6 M6 11 H10");
    put("confused", FACE+"M4 5 H6 M10 7 H12 M5 11 L8 9 L11 11");
    put("shy", FACE+EYES+"M3 8 L4 9 M12 8 L13 9 M6 11 Q8 12 10 11");
    put("kiss", FACE+"M4 6 Q5 5 6 6 M10 6 Q11 5 12 6 M7 9 Q11 8 9 10 Q11 12 7 12");
    put("cool", FACE+"M2 5 H14 M3 5 L4 8 H6 L7 5 M9 5 L10 8 H12 L13 5 M5 11 Q8 13 11 11");
    put("heart-eyes", FACE+"M5 8 L3 6 Q3 4 5 5 Q7 4 7 6 Z M11 8 L9 6 Q9 4 11 5 Q13 4 13 6 Z M5 10 Q8 13 11 10");
    put("heart", "M8 14 L2.5 8 Q-1 2 4 2 Q7 2 8 5 Q9 2 12 2 Q17 2 13.5 8 Z");
    put("broken-heart", "M8 14 L2.5 8 Q-1 2 4 2 Q7 2 8 5 Q9 2 12 2 Q17 2 13.5 8 Z M9 4 L6 8 L10 9 L8 14");
    put("sparkles", "M7 1 L9 6 L14 8 L9 10 L7 15 L5 10 L0 8 L5 6 Z M13 1 V5 M11 3 H15");
    put("star", "M8 1 L10 5.5 L15 6 L11.3 9.5 L12.5 15 L8 12 L3.5 15 L4.7 9.5 L1 6 L6 5.5 Z");
    put("bolt", "M9 1 L3 9 H7 L6 15 L13 6 H9 Z");
    put("flame", "M8 1 Q14 7 13 11 Q12 16 7 15 Q0 13 4 7 Q5 11 7 8 Q9 5 8 1 Z");
    put("drop", "M8 1 Q0 10 4 13 Q8 17 12 13 Q16 10 8 1 Z");
    put("snowflake", "M8 1 V15 M2 4 L14 12 M2 12 L14 4 M6 3 L8 5 L10 3 M6 13 L8 11 L10 13");
    put("sun", "M8 4 A4 4 0 1 1 7.99 4 Z M8 0 V2 M8 14 V16 M0 8 H2 M14 8 H16 M2 2 L4 4 M12 12 L14 14 M2 14 L4 12 M12 4 L14 2");
    put("moon", "M11 1 Q2 0 1 8 Q2 15 9 15 Q14 14 15 9 Q7 12 7 5 Q8 2 11 1 Z");
    put("cloud", "M4 13 A3 3 0 0 1 3 7 Q4 2 9 4 Q12 4 13 8 A2.5 2.5 0 0 1 12 13 Z");
    put("rain", "M3 10 A3 3 0 0 1 3 4 Q8 0 11 5 A3 3 0 0 1 12 10 Z M5 12 L4 15 M9 12 L8 15 M13 12 L12 15");
    put("eye", "M1 8 Q8 -1 15 8 Q8 17 1 8 Z M8 5 A3 3 0 1 1 7.99 5 Z");
    put("eye-off", "M1 8 Q8 -1 15 8 Q8 17 1 8 Z M1 1 L15 15");
    put("question", "M4 5 Q4 1 8 1 Q13 1 12 5 Q12 7 8 9 V11 M8 14 V15");
    put("exclamation", "M8 1 V10 M8 13 V15");
    put("check", "M2 8 L6 12 L14 3");
    put("cross", "M3 3 L13 13 M13 3 L3 13");
    put("warning", "M8 1 L15 14 H1 Z M8 5 V9 M8 11 V12");
    put("info", FACE+"M8 7 V12 M8 4 V4.5");
    put("music", "M5 12 V3 L14 1 V10 M5 5 L14 3 M5 12 Q5 9 2 10 Q0 12 2 14 Q5 15 5 12 M14 10 Q14 7 11 8 Q9 10 11 12 Q14 13 14 10");
    put("bell", "M2 12 H14 L12 9 V5 Q12 1 8 1 Q4 1 4 5 V9 Z M6 14 Q8 16 10 14");
    put("coffee", "M2 5 H11 V10 Q11 14 6 14 Q2 14 2 10 Z M11 6 H13 Q16 6 14 10 H11 M4 1 V3 M8 1 V3");
    put("gift", "M1 5 H15 V8 H1 Z M2 8 V15 H14 V8 M8 5 V15 M8 5 Q1 4 3 1 Q6 0 8 5 Q10 0 13 1 Q15 4 8 5");
    put("crown", "M1 4 L5 8 L8 2 L11 8 L15 4 L13 14 H3 Z");
    put("trophy", "M4 1 H12 V7 Q12 11 8 11 Q4 11 4 7 Z M4 3 H1 V6 Q1 9 5 9 M12 3 H15 V6 Q15 9 11 9 M8 11 V14 M4 15 H12");
    put("flower", "M8 6 Q3 0 2 5 Q0 8 6 9 Q1 15 6 15 Q8 15 8 11 Q10 17 14 13 Q16 10 10 9 Q16 6 13 3 Q10 1 8 6 Z M8 7 A2 2 0 1 1 7.99 7 Z");
    put("leaf", "M2 14 Q0 1 15 1 Q15 15 2 14 Z M2 14 L11 5");
    put("cat", "M2 7 V1 L6 5 H10 L14 1 V7 Q17 15 8 15 Q-1 15 2 7 Z M5 8 V9 M11 8 V9 M7 11 H9 L8 12 Z");
    put("ghost", "M2 15 V7 Q2 1 8 1 Q14 1 14 7 V15 L11 12 L8 15 L5 12 Z M5 6 V8 M11 6 V8");
    put("skull", "M4 15 V12 Q0 10 1 6 Q2 1 8 1 Q14 1 15 6 Q16 10 12 12 V15 Z M4 6 H6 V8 H4 Z M10 6 H12 V8 H10 Z M8 10 V11 M7 13 V15 M9 13 V15");
    put("robot", "M2 5 H14 V14 H2 Z M8 1 V5 M6 1 H10 M5 8 V9 M11 8 V9 M5 12 H11 M0 8 V11 M16 8 V11");
    put("brain", "M8 3 Q5 -1 3 3 Q0 4 2 8 Q0 12 4 13 Q5 16 8 13 Q11 16 12 13 Q16 12 14 8 Q16 4 13 3 Q11 -1 8 3 Z M8 3 V13 M3 6 Q6 5 6 9 M13 6 Q10 5 10 9");
    put("bulb", "M5 12 Q5 10 3 8 Q0 1 8 1 Q16 1 13 8 Q11 10 11 12 Z M5 14 H11 M7 16 H9");
    put("activity", "M1 8 H4 L6 3 L9 13 L11 8 H15");
    put("wave", "M1 8 Q4 1 8 8 Q12 15 15 8");
    put("hourglass", "M3 1 H13 M3 15 H13 M4 1 Q4 5 8 8 Q12 11 12 15 M12 1 Q12 5 8 8 Q4 11 4 15");
    put("clock", FACE+"M8 3 V8 L11 10");
    put("lock", "M3 7 H13 V15 H3 Z M5 7 V4 Q5 1 8 1 Q11 1 11 4 V7 M8 10 V12");
    put("shield", "M8 1 L14 4 V8 Q14 12 8 15 Q2 12 2 8 V4 Z");
    put("target", FACE+"M8 4 A4 4 0 1 1 7.99 4 Z M8 7 A1 1 0 1 1 7.99 7 Z");
    put("chat", "M1 2 H15 V12 H7 L3 15 V12 H1 Z M4 6 H12 M4 9 H10");
    put("ellipsis", "M3 8 A.8 .8 0 1 1 2.99 8 Z M8 8 A.8 .8 0 1 1 7.99 8 Z M13 8 A.8 .8 0 1 1 12.99 8 Z");
    put("thumb-up", "M1 7 H4 V14 H1 Z M4 7 L7 2 Q10 0 10 4 V6 H14 Q16 6 15 9 L13 14 H4");
    put("thumb-down", "M1 2 H4 V9 H1 Z M4 9 L7 14 Q10 16 10 12 V10 H14 Q16 10 15 7 L13 2 H4");
    put("peace", "M5 8 L3 2 Q3 0 5 1 L8 7 L11 1 Q13 0 13 3 L11 8 Q15 8 14 12 Q12 16 7 15 Q3 14 3 10 Z");
    put("flag", "M2 15 V1 H14 L11 5 L14 9 H2");
    put("rocket", "M5 11 Q3 5 14 1 Q15 11 9 12 Z M5 7 L2 7 L1 12 L5 11 M9 12 L9 15 L13 13 L13 9 M5 13 L2 15 M10 5 A2 2 0 1 1 9.99 5 Z");
  }
  private static void put(String key,String path){PATHS.put(key,path);}
  public static List<String> ids(){return List.copyOf(PATHS.keySet());}
  public static boolean contains(String id){return PATHS.containsKey(id);}
  public static String path(String id){return PATHS.getOrDefault(id,PATHS.get("neutral"));}
  public static String defaultIcon(String key){return switch(Objects.toString(key,"")){
    case "happy" -> "smile"; case "angry" -> "angry"; case "blush" -> "heart"; case "shock" -> "bolt"; case "suspicious" -> "eye"; case "drop" -> "drop"; default -> "neutral";
  };}
}
