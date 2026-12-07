package com.neuralsoul.avatar;

import com.neuralsoul.service.http.Json;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;

/** Single persistent library shared by the editor, playback and expression mappings. */
public final class AvatarLibrary {
  private AvatarLibrary() {}
  public record Emotion(String file, double seconds, String animation, String color, String icon) {
    public Emotion(String file, double seconds, String animation, String color) { this(file, seconds, animation, color, ""); }
    public Emotion(String file, double seconds, String animation) { this(file, seconds, animation, ""); }
    public Emotion { if(file==null || file.isBlank() || !Double.isFinite(seconds) || seconds<=0 || seconds>3600 || animation==null) throw new IllegalArgumentException("Некорректная эмоция");
      icon = Objects.toString(icon, "").strip();
      color = color == null ? "" : color.strip();
      if (!color.isEmpty() && !color.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Цвет: #RRGGBB");
    }
    public String json(){return Json.write(Map.of("file",file,"duration",seconds,"animation",animation,"color",color,"icon",icon));}
    public static Emotion read(String text){var m=Json.object(Json.read(text));return new Emotion(Json.text(m.get("file")),((Number)m.get("duration")).doubleValue(),Objects.toString(m.get("animation"),""),Objects.toString(m.get("color"),""),Objects.toString(m.get("icon"),""));}
  }
  public static String defaultEmotionColor(String key) {
    return switch (Objects.toString(key, "")) {
      case "happy" -> "#8ce0af";
      case "angry" -> "#ff9da9";
      case "blush" -> "#efa6d7";
      case "shock" -> "#efcc85";
      case "suspicious" -> "#cbb0ff";
      case "dull_eyes" -> "#adb8cd";
      case "drop" -> "#9ddce7";
      default -> "#adb8cd";
    };
  }
  public static String emotionColor(String key, String stored) {
    if (stored != null) {
      try { String color = Emotion.read(stored).color(); if (!color.isEmpty()) return color; }
      catch (RuntimeException ignored) { }
    }
    return defaultEmotionColor(key);
  }
  public static String emotionIcon(String key, String stored) {
    if (stored != null) {
      try { String icon = Emotion.read(stored).icon(); if (EmotionIcons.contains(icon)) return icon; }
      catch (RuntimeException ignored) { }
    }
    return EmotionIcons.defaultIcon(key);
  }
  public record Entry(String formula,double duration,boolean loop) {
    public Entry {if(formula==null || !Double.isFinite(duration) || duration<=0 || duration>3600)throw new IllegalArgumentException("Некорректная анимация");}
    public static Entry read(String text){var m=Json.object(Json.read(text));return new Entry(Json.text(m.get("formula")),((Number)m.get("duration")).doubleValue(),Boolean.TRUE.equals(m.get("loop")));}
    public String json(){return Json.write(Map.of("formula",formula,"duration",duration,"loop",loop));}
  }
  public static Map<String,String> defaultAnimations(){var m=new LinkedHashMap<String,String>();
    m.put("default",new Entry("""
        # Idle: state is updated at 60 Hz independently of output FPS.
        clock = t * 1.5
        change = ge(clock, prev(nextImpulse))
        nextImpulse = choose(change, clock + 2.5 + rand() * 4, prev(nextImpulse))
        impulseX = choose(change, rand() * 80 - 40, prev(impulseX))
        impulseY = choose(change, choose(gt(rand(), 0.8), -rand() * 6, 0), prev(impulseY))
        ParamAngleX = lerp(prev(ParamAngleX), sin(clock * 0.15) * 4 + impulseX, 0.12)
        ParamAngleY = lerp(prev(ParamAngleY), sin(clock * 0.1) * 0.5 + impulseY, 0.05)
        ParamAngleZ = lerp(prev(ParamAngleZ), sin(clock * 0.15) * 5, 0.08)
        ParamBodyAngleX = lerp(prev(ParamBodyAngleX), ParamAngleX * 0.35, 0.04)
        ParamEyeBallX = lerp(prev(ParamEyeBallX), clamp(ParamAngleX * 0.01 + sin(clock * 1.1) * 0.35, -0.45, 0.45), 0.6)
        ParamEyeBallY = lerp(prev(ParamEyeBallY), clamp(ParamAngleY * 0.02 + cos(clock * 0.9) * 0.1, -0.35, 0.1), 0.6)
        """,30,true).json());
    m.put("head_shake",new Entry("""
        phase = t * 7.5
        wave = 1.5 * sin(phase) - 0.5 * sin(phase)^3
        ParamAngleX = clamp(wave * 32, -30, 30)
        ParamAngleY = -8 + cos(phase * 1.5) * 2
        ParamAngleZ = -wave * 18
        ParamBodyAngleX = ParamAngleX * 0.4
        ParamBodyAngleZ = ParamAngleZ * 0.3
        """,3,false).json());
    m.put("shyblush",new Entry("""
        # 0 = looking away, 1 = slow look, 2 = snap back
        side = choose(eq(prev(side), 0), choose(gt(rand(), 0.5), 1, -1), prev(side))
        expired = ge(t, prev(deadline))
        panic = gt(1 - abs(prev(angleX)) / 35, prev(threshold))
        mode = choose(eq(prev(mode), 1), choose(expired, 0, choose(panic, 2, 1)), choose(expired, choose(eq(prev(mode), 2), 0, 1), prev(mode)))
        changed = 1 - eq(mode, prev(mode))
        threshold = choose(changed * eq(mode, 1), 0.2 + rand() * 0.5, prev(threshold))
        pause = choose(eq(prev(mode), 2) * gt(0.6, rand()), 1.5 + rand() * 1.5, 3 + rand() * 4)
        deadline = choose(changed, t + choose(eq(mode, 1), 4, choose(eq(mode, 2), 0.8, pause)), prev(deadline))
        angleX = lerp(prev(angleX), choose(eq(mode, 0), side * 35, choose(eq(mode, 1), 0, side * 42)), choose(eq(mode, 0), 0.07, choose(eq(mode, 1), 0.02, 0.45)))
        ParamAngleX = angleX + sin(t * 7.5) * 1.3
        ParamAngleY = lerp(prev(ParamAngleY), choose(eq(mode, 0), -10, choose(eq(mode, 1), -5, -14)), choose(eq(mode, 0), 0.07, choose(eq(mode, 1), 0.02, 0.45)))
        ParamAngleZ = angleX * 0.2
        ParamBodyX = angleX * 0.1
        ParamBodyY = lerp(prev(ParamBodyY), choose(eq(mode, 0), -5, choose(eq(mode, 1), 0, -25)), choose(eq(mode, 0), 0.07, choose(eq(mode, 1), 0.02, 0.4)))
        ParamEyeBallX = lerp(prev(ParamEyeBallX), choose(eq(mode, 0), -side * 0.8, choose(eq(mode, 1), 0, side * 1.3)), choose(eq(mode, 0), 0.07, choose(eq(mode, 1), 0.04, 0.5)))
        ParamEyeBallY = -0.1
        ParamBreath = choose(eq(mode, 2), 1.4, 0.7)
        """,30,false).json());return m;
  }
  public static Map<String,String> defaultEmotions(){var m=new LinkedHashMap<String,String>();for(String id:List.of("happy","angry","blush","shock","suspicious","dull_eyes","drop"))m.put(id,new Emotion(id+".exp3.json",id.equals("blush")?20:5,id.equals("blush")?"shyblush":"").json());return m;}
  public static void load(Path path,Map<String,String> animations,Map<String,String> emotions,Map<String,String> old) throws IOException {
    var a=new LinkedHashMap<String,String>();var e=new LinkedHashMap<String,String>();
    if(Files.exists(path)){var root=Json.object(Json.read(Files.readString(path)));readEntries(root.get("animations"),a);readEntries(root.get("emotions"),e);}
    else {a.putAll(defaultAnimations());a.putAll(old);e.putAll(defaultEmotions());save(path,a,e);}
    // Validate structure before replacing live maps; preserve the original on any failure.
    a.values().forEach(Entry::read);e.values().forEach(Emotion::read);
    animations.clear();animations.putAll(a);emotions.clear();emotions.putAll(e);
  }
  private static void readEntries(Object raw,Map<String,String> dest){Json.object(raw).forEach((k,v)->dest.put(k,Json.write(Json.object(v))));}
  private static Map<String,Object> decode(Map<String,String> entries){var m=new LinkedHashMap<String,Object>();entries.forEach((k,v)->m.put(k,Json.read(v)));return m;}
  public static void save(Path path,Map<String,String> animations,Map<String,String> emotions) throws IOException {
    String data=Json.write(Map.of("version",1,"animations",decode(animations),"emotions",decode(emotions)));if(Files.exists(path)&&Files.readString(path).equals(data))return;
    Files.createDirectories(path.toAbsolutePath().getParent());Path temp=Files.createTempFile(path.toAbsolutePath().getParent(),"avatar-library-",".tmp");try{Files.writeString(temp,data);try{Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}catch(AtomicMoveNotSupportedException ex){Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);}}finally{Files.deleteIfExists(temp);}
  }
}
