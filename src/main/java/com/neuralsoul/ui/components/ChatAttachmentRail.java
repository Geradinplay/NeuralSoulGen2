package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Map;
import javafx.animation.FadeTransition;
import javafx.animation.TranslateTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.Interpolator;
import javafx.util.Duration;
import javafx.beans.binding.Bindings;
import javafx.collections.ListChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;

/** Floating attachment cards, independently scrollable without a visible scrollbar. */
public final class ChatAttachmentRail extends VBox {
  private static final double SIZE = 94, GAP = 8, TOGGLE_HEIGHT = 24;
  private final VBox cards = new VBox(GAP);
  private final ScrollPane scroll = new ScrollPane(cards);
  private final Button toggle = new Button();
  private final AppState state;
  private boolean expanded = true;
  private ParallelTransition panelTransition;
  private Boolean pendingExpanded;
  private final Map<Path, Region> tiles = new LinkedHashMap<>();

  public ChatAttachmentRail(AppState state, Region available) {
    super(6);
    this.state = state;
    setAlignment(Pos.TOP_CENTER); setFillWidth(false); setPickOnBounds(false);
    setMinWidth(0); setPrefWidth(SIZE); setMaxWidth(SIZE);
    setMinHeight(0); setMaxHeight(USE_PREF_SIZE);
    cards.setAlignment(Pos.TOP_CENTER); cards.setFillWidth(false);
    cards.setMinWidth(SIZE); cards.setPrefWidth(SIZE);
    scroll.getStyleClass().add("page-scroll");
    scroll.setFitToWidth(true); scroll.setPannable(false);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    scroll.setStyle("-fx-background-color:transparent;-fx-background-insets:0;-fx-padding:0;-fx-control-inner-background:transparent;-fx-border-width:0;");
    scroll.skinProperty().addListener((o,a,b) -> {
      var viewport = scroll.lookup(".viewport");
      if (viewport != null) viewport.setStyle("-fx-background-color:transparent;");
    });
    scroll.setMinSize(0,0); scroll.setPrefWidth(SIZE); scroll.setMaxWidth(SIZE);
    scroll.prefHeightProperty().bind(Bindings.createDoubleBinding(() -> Math.max(0,
        Math.min(state.chatAttachments.size() * (SIZE + GAP) - GAP,
            available.getHeight() - TOGGLE_HEIGHT - 14)), available.heightProperty(), state.chatAttachments));
    scroll.maxHeightProperty().bind(scroll.prefHeightProperty());
    scroll.addEventFilter(ScrollEvent.SCROLL, e -> {
      double overflow = cards.getHeight() - scroll.getViewportBounds().getHeight();
      if (overflow > 0) {
        scroll.setVvalue(Math.max(0, Math.min(1, scroll.getVvalue() - e.getDeltaY()/overflow)));
        e.consume();
      }
    });
    toggle.setMinHeight(TOGGLE_HEIGHT); toggle.setPrefHeight(TOGGLE_HEIGHT); toggle.setMaxHeight(TOGGLE_HEIGHT);
    toggle.setOnAction(e -> animatePanelToggle());
    getChildren().addAll(toggle, scroll);
    state.chatAttachments.addListener((ListChangeListener<Path>) c -> {
      boolean added = false; while (c.next()) if (c.wasAdded()) added = true;
      finishPanelTransition();
      if (added) expanded = true;
      rebuild(added, false);
    });
    state.lightTheme.addListener((o,a,b) -> { finishPanelTransition(); rebuild(false, true); });
    rebuild(false, false);
  }

  /** Fade/slide out before changing the anchor, then reveal the new panel state. */
  private void animatePanelToggle() {
    if (panelTransition != null || state.chatAttachments.isEmpty()) return;
    pendingExpanded = !expanded;
    panelTransition = panelMotion(105, getOpacity(), 0, getTranslateX(), 12,
        Interpolator.EASE_IN);
    panelTransition.setOnFinished(e -> {
      expanded = pendingExpanded;
      refreshVisibility();
      panelTransition = panelMotion(220, 0, 1, 12, 0, Interpolator.EASE_OUT);
      panelTransition.setOnFinished(done -> finishPanelTransition());
      panelTransition.play();
    });
    panelTransition.play();
  }

  private ParallelTransition panelMotion(double millis, double fromOpacity,
      double toOpacity, double fromX, double toX, Interpolator easing) {
    Duration duration = Duration.millis(millis);
    FadeTransition fade = new FadeTransition(duration, this);
    fade.setFromValue(fromOpacity); fade.setToValue(toOpacity);
    fade.setInterpolator(easing);
    TranslateTransition slide = new TranslateTransition(duration, this);
    slide.setFromX(fromX); slide.setToX(toX);
    slide.setInterpolator(easing);
    return new ParallelTransition(fade, slide);
  }

  /** Settle interrupted transitions before changing the attachment list or theme. */
  private void finishPanelTransition() {
    if (panelTransition == null) return;
    panelTransition.setOnFinished(null);
    panelTransition.stop();
    panelTransition = null;
    if (pendingExpanded != null) expanded = pendingExpanded;
    pendingExpanded = null;
    setOpacity(1);
    setTranslateX(0);
    refreshVisibility();
  }

  private void refreshVisibility() {
    boolean any = !state.chatAttachments.isEmpty();
    setVisible(any); setManaged(any);
    scroll.setVisible(expanded && any); scroll.setManaged(expanded && any);
    setAlignment(expanded ? Pos.TOP_CENTER : Pos.BOTTOM_RIGHT);
    StackPane.setAlignment(this, expanded ? Pos.TOP_RIGHT : Pos.BOTTOM_RIGHT);
    toggle.setText(expanded ? "" : String.valueOf(state.chatAttachments.size()));
    toggle.setGraphic(symbol(expanded ? "M4 5 L11 12 L4 19 M12 5 L19 12 L12 19" : "M8 15 L17 6 Q23 2 23 8 L10 21 Q3 26 1 19 Q0 16 4 12 L14 2", state.lightTheme.get() ? "#6751ae" : "#c6b5ff", 16));
    toggle.setStyle(expanded ? "-fx-background-color:transparent;-fx-border-color:transparent;-fx-padding:0;" : "-fx-background-color:-ns-graph-main;-fx-border-color:-ns-tab-border-active;-fx-background-radius:8;-fx-border-radius:8;-fx-padding:2 9;-fx-text-fill:-ns-chat-text;");
    toggle.setTooltip(new Tooltip(expanded ? "Свернуть вложения" : "Развернуть вложения"));
  }

  private void rebuild(boolean animateNew, boolean restyle) {
    double position = scroll.getVvalue();
    Map<Path, Region> next = new LinkedHashMap<>();
    ArrayList<Region> entering = new ArrayList<>();
    for (Path path : state.chatAttachments) {
      if (next.containsKey(path)) continue;
      Region previous = tiles.get(path);
      Region tile = previous == null || restyle ? card(path) : previous;
      next.put(path, tile);
      if (animateNew && previous == null) {
        tile.setOpacity(0);
        tile.setTranslateX(8);
        entering.add(tile);
      }
    }
    // Keep existing nodes and their running animations whenever possible.
    cards.getChildren().removeIf(node -> !next.containsValue(node));
    int index = 0;
    for (Region tile : next.values()) {
      int current = cards.getChildren().indexOf(tile);
      if (current != index) {
        if (current >= 0) cards.getChildren().remove(current);
        cards.getChildren().add(index, tile);
      }
      index++;
    }
    tiles.clear();
    tiles.putAll(next);
    refreshVisibility();
    scroll.setVvalue(position);
    for (int i = 0; i < entering.size(); i++) animateEntry(entering.get(i), i);
  }

  private static void animateEntry(Region tile, int index) {
    Duration duration = Duration.millis(220);
    FadeTransition fade = new FadeTransition(duration, tile);
    fade.setFromValue(0);
    fade.setToValue(1);
    fade.setInterpolator(Interpolator.EASE_OUT);
    TranslateTransition slide = new TranslateTransition(duration, tile);
    slide.setFromX(8);
    slide.setToX(0);
    slide.setInterpolator(Interpolator.EASE_OUT);
    ParallelTransition animation = new ParallelTransition(fade, slide);
    animation.setDelay(Duration.millis(Math.min(index, 5) * 35));
    animation.play();
  }

  private record FileIcon(String path, String dark, String light) {}
  private static final String DOC = "M5 2 H14 L20 8 V22 H5 Z M14 2 V8 H20 ";
  private static FileIcon glyph(String path, String dark, String light) {
    return new FileIcon(path, dark, light);
  }
  private static FileIcon badge(String letters, String dark, String light) {
    // A small vector monogram, not a font glyph: consistent on every OS.
    StringBuilder path = new StringBuilder("M3 3 H21 V21 H3 Z ");
    double scale = letters.length() > 2 ? .52 : .75;
    double x = (24 - (letters.length()*6-1)*scale)/2;
    double y = (24-9*scale)/2;
    for (char c : letters.toCharArray()) {
      String strokes = switch(c) {
        case 'A' -> "M0 9 L2.5 0 L5 9 M1 6 H4";
        case 'B' -> "M0 9 V0 H3 Q5 0 5 2 Q5 4 3 4 H0 M3 4 Q5 4 5 6.5 Q5 9 3 9 H0";
        case 'C' -> "M5 1 Q0 -2 0 4.5 Q0 11 5 8";
        case 'D' -> "M0 0 H2 Q5 0 5 4.5 Q5 9 2 9 H0 Z";
        case 'E' -> "M5 0 H0 V9 H5 M0 4.5 H4";
        case 'F' -> "M0 9 V0 H5 M0 4 H4";
        case 'G' -> "M5 1 Q0 -2 0 4.5 Q0 11 5 8 V5 H3";
        case 'H' -> "M0 0 V9 M5 0 V9 M0 4.5 H5";
        case 'I' -> "M0 0 H5 M2.5 0 V9 M0 9 H5";
        case 'J' -> "M5 0 V6 Q5 10 0 8";
        case 'K' -> "M0 0 V9 M5 0 L0 5 L5 9";
        case 'L' -> "M0 0 V9 H5";
        case 'M' -> "M0 9 V0 L2.5 5 L5 0 V9";
        case 'N' -> "M0 9 V0 L5 9 V0";
        case 'O' -> "M0 4.5 Q0 0 2.5 0 Q5 0 5 4.5 Q5 9 2.5 9 Q0 9 0 4.5 Z";
        case 'P' -> "M0 9 V0 H3 Q5 0 5 2.5 Q5 5 3 5 H0";
        case 'Q' -> "M0 4.5 Q0 0 2.5 0 Q5 0 5 4.5 Q5 9 2.5 9 Q0 9 0 4.5 Z M3 7 L5 9";
        case 'R' -> "M0 9 V0 H3 Q5 0 5 2.5 Q5 5 3 5 H0 M3 5 L5 9";
        case 'S' -> "M5 1 Q0 -2 0 2 Q0 4 2.5 4.5 Q5 5 5 7 Q5 11 0 8";
        case 'T' -> "M0 0 H5 M2.5 0 V9";
        case 'U' -> "M0 0 V6 Q0 9 2.5 9 Q5 9 5 6 V0";
        case 'V' -> "M0 0 L2.5 9 L5 0";
        case 'W' -> "M0 0 L1 9 L2.5 4 L4 9 L5 0";
        case 'X' -> "M0 0 L5 9 M5 0 L0 9";
        case 'Y' -> "M0 0 L2.5 4.5 L5 0 M2.5 4.5 V9";
        case 'Z' -> "M0 0 H5 L0 9 H5";
        case '+' -> "M0 4.5 H5 M2.5 2 V7";
        case '#' -> "M1.5 1 L0.5 8 M4.5 1 L3.5 8 M0 3 H5 M0 6 H5";
        default -> "M0 0 H5 V9 H0 Z";
      };
      path.append(transformPath(strokes, x, y, scale)).append(' ');
      x += 6*scale;
    }
    return glyph(path.toString(), dark, light);
  }
  // Transform the limited absolute SVG commands used by the monogram alphabet.
  private static String transformPath(String source, double x, double y, double scale) {
    var matcher = java.util.regex.Pattern.compile("[A-Z]|-?\\d+(?:\\.\\d+)?").matcher(source);
    StringBuilder result = new StringBuilder();
    char command = 'M'; int coordinate = 0;
    while (matcher.find()) {
      String token = matcher.group();
      if (Character.isLetter(token.charAt(0))) {
        command = token.charAt(0); coordinate = 0; result.append(command).append(' ');
      } else {
        double offset = command == 'H' ? x : command == 'V' ? y : coordinate % 2 == 0 ? x : y;
        result.append(String.format(Locale.ROOT, "%.3f ", offset + Double.parseDouble(token)*scale));
        coordinate++;
      }
    }
    return result.toString();
  }
  private static FileIcon iconFor(String ext) {
    return switch(ext) {
      case "PY","PYW","PYI","PYC","IPYNB" -> glyph("M12 2 H8 Q4 2 4 6 V10 H12 M12 2 Q17 2 17 6 V11 Q17 14 13 14 H8 Q5 14 5 18 V20 M12 22 H16 Q20 22 20 18 V14 H12 M12 22 Q7 22 7 18 V13 Q7 10 11 10 H16 Q19 10 19 6 V4 M9 5 H9.1 M15 19 H15.1", "#79b8ed", "#286b9d");
      case "JAVA","CLASS","JAR" -> glyph("M8 3 Q14 6 9 10 M13 2 Q19 5 13 9 M4 12 H17 V16 Q17 20 11 20 Q4 20 4 16 Z M17 13 H20 Q23 13 21 16 L17 17 M2 22 H20", "#efa36f", "#ac4c1c");
      case "JS","MJS","CJS" -> badge("JS", "#f0d65b", "#8b7000");
      case "TS","MTS","CTS" -> badge("TS", "#79b8ff", "#245c9d");
      case "JSX","TSX" -> glyph("M12 12 H12.1 M2 12 A10 4 0 1 0 22 12 A10 4 0 1 0 2 12 M7 3 A10 4 60 1 0 17 21 A10 4 60 1 0 7 3 M17 3 A10 4 120 1 0 7 21 A10 4 120 1 0 17 3", "#7cdef4", "#16768b");
      case "C","H" -> badge("C", "#a4b8ff", "#495da6");
      case "CPP","CXX","CC","HPP","HXX","HH" -> badge("C++", "#79baff", "#2465a1");
      case "CS" -> badge("C#", "#bda1f7", "#7545b3");
      case "KT","KTS" -> glyph("M3 3 H21 L12 12 L21 21 H3 Z M3 21 L12 12", "#c69aff", "#8145bb");
      case "RS" -> badge("RS", "#e9a080", "#9e4a2a");
      case "GO" -> badge("GO", "#72d9e9", "#167f94");
      case "PHP" -> badge("PHP", "#b4adeb", "#6055a0");
      case "RB","GEMFILE" -> glyph("M3 9 L7 3 H17 L21 9 L12 22 Z M3 9 H21 M7 3 L9 9 L12 22 L15 9 L17 3", "#f28f9a", "#b32c43");
      case "SWIFT" -> glyph("M2 5 Q9 13 16 13 L9 3 Q20 9 21 17 L23 22 L17 19 Q8 23 2 15 Q9 18 13 16 Z", "#ffab78", "#bd4c20");
      case "DART" -> glyph("M3 8 L8 3 H17 L22 8 V21 H9 L3 15 Z M3 8 H15 L22 15 M8 3 V15 L14 21", "#75c5ff", "#22699e");
      case "LUA" -> glyph("M2 13 A9 9 0 1 0 20 13 A9 9 0 1 0 2 13 M12 10 A3 3 0 1 0 18 10 A3 3 0 1 0 12 10 M20 3 H20.1", "#9ca8ff", "#4553aa");
      case "R","RMD" -> badge("R", "#93bdf2", "#356bab");
      case "SCALA" -> glyph("M5 3 L19 1 V6 L5 8 Z M5 10 L19 8 V13 L5 15 Z M5 17 L19 15 V20 L5 22 Z", "#f28b91", "#b93445");
      case "GROOVY","GRADLE" -> badge("GR", "#8ed7c0", "#287762");
      case "VB","VBS" -> badge("VB", "#afa1f4", "#6251a9");
      case "FS","FSX" -> badge("F#", "#78d6eb", "#20778d");
      case "HS" -> glyph("M3 4 L10 12 L3 20 M8 4 L15 12 L8 20 M16 8 H22 M16 16 H22", "#b9a3ec", "#6e50a7");
      case "EX","EXS" -> glyph("M13 2 Q2 10 6 17 Q10 25 18 19 Q23 14 16 8 L13 2 Z M13 8 Q8 15 14 19", "#c3a0ef", "#7849a6");
      case "ZIG" -> badge("Z", "#f5bf71", "#a66a15");
      case "ASM","S" -> badge("ASM", "#d1b4a4", "#84614d");
      case "HTML","HTM","XHTML" -> glyph(DOC+"M8 11 L11 19 L17 17 L18 11 Z M10 14 H16 L15 17 H12", "#f6a17e", "#b94b22");
      case "CSS","SCSS","SASS","LESS" -> glyph("M8 3 H21 L18 21 L7 23 L3 3 Z M7 8 H17 L16 12 H9 L10 17 L15 16", "#8faaff", "#435ab4");
      case "VUE" -> glyph("M2 4 H8 L12 11 L16 4 H22 L12 22 Z M8 4 L12 11 L16 4", "#79d8af", "#24825b");
      case "SVELTE" -> glyph("M18 3 L7 9 Q3 12 7 15 L11 17 L17 13 M6 21 L17 15 Q21 12 17 9 L13 7 L7 11", "#ff9d83", "#b84227");
      case "SH","BASH","ZSH","FISH","BAT","CMD","PS1","PSM1" -> glyph("M2 4 H22 V20 H2 Z M5 8 L10 12 L5 16 M13 16 H19", "#91d6a7", "#2d7946");
      case "SQL","DB","SQLITE","SQLITE3","MDB" -> glyph("M3 6 A9 4 0 1 0 21 6 A9 4 0 1 0 3 6 M3 6 V18 Q12 25 21 18 V6 M3 12 Q12 19 21 12", "#80c8e8", "#327b9b");
      case "JSON","JSONL","JSON5" -> glyph(DOC+"M10 11 Q8 11 8 13 V14 L7 15 L8 16 V17 Q8 19 10 19 M15 11 Q17 11 17 13 V14 L18 15 L17 16 V17 Q17 19 15 19", "#e3cf83", "#927317");
      case "XML","XSD","XSL","XSLT" -> glyph(DOC+"M10 11 L7 15 L10 19 M15 11 L18 15 L15 19", "#e5a97d", "#a35e29");
      case "YAML","YML" -> badge("YML", "#dca4de", "#925194");
      case "TOML","INI","CFG","CONF","PROPERTIES","ENV","EDITORCONFIG" -> glyph(DOC+"M8 12 H17 M8 15 H17 M8 18 H17 M11 11 V13 M14 14 V16 M10 17 V19", "#a9b6ca", "#596b85");
      case "DOCKERFILE","CONTAINERFILE" -> glyph("M2 13 H19 L22 10 V14 Q20 21 10 21 Q3 21 2 13 Z M5 9 H8 V12 H5 Z M9 9 H12 V12 H9 Z M13 9 H16 V12 H13 Z M9 5 H12 V8 H9 Z", "#84c9fc", "#2679ae");
      case "GITIGNORE","GITATTRIBUTES","GITMODULES","GIT" -> glyph("M12 2 L22 12 L12 22 L2 12 Z M8 8 L16 16 M8 8 V15 M7 7 H9 V9 H7 Z M15 15 H17 V17 H15 Z M7 14 H9 V16 H7 Z", "#f2a18b", "#b64a2c");
      case "MAKEFILE","CMAKE","CMAKELISTS.TXT","POM.XML" -> glyph(DOC+"M12 11 V19 M8 15 H16 M9 12 L15 18 M15 12 L9 18", "#b0cf9c", "#557b39");
      case "PNG","JPG","JPEG","WEBP","GIF","BMP","SVG","ICO","TIFF","TIF","AVIF","HEIC","PSD" -> glyph("M3 3 H21 V21 H3 Z M8 7 A2 2 0 1 1 7.99 7 M3 17 L9 11 L13 15 L17 10 L21 14", "#b7a5ff", "#7455bb");
      case "ZIP","RAR","7Z","TAR","GZ","BZ2","XZ","TGZ","ZST" -> glyph(DOC+"M11 3 V5 H13 V7 H11 V9 H13 V11 H11 V13 H13 M10 14 H14 V18 H10 Z", "#94bddd", "#3575a3");
      case "PDF" -> badge("PDF", "#eb939d", "#b23f51");
      case "DOC","DOCX","ODT","RTF" -> badge("W", "#8eb5ff", "#315da6");
      case "PPT","PPTX","ODP" -> glyph("M3 3 H21 V17 H3 Z M12 17 V22 M8 22 H16 M7 13 L11 8 L14 12 L17 6", "#f3ad89", "#b75b2e");
      case "MD","MARKDOWN" -> glyph("M2 5 H22 V19 H2 Z M5 15 V9 L8 12 L11 9 V15 M17 9 V15 M14 12 L17 15 L20 12", "#b7c9e6", "#4e6487");
      case "TXT","LOG","README","LICENSE" -> glyph(DOC+"M8 12 H17 M8 15 H17 M8 18 H14", "#b8c6df", "#536780");
      case "MP3","WAV","FLAC","OGG","M4A","AAC","OPUS","MID" -> glyph("M10 18 V5 L21 3 V16 M10 18 A4 3 0 1 1 2 18 A4 3 0 1 1 10 18 M21 16 A4 3 0 1 1 13 16 A4 3 0 1 1 21 16", "#e8a3d5", "#a44788");
      case "MP4","MKV","MOV","AVI","WEBM","MPEG","M4V" -> glyph("M3 4 H21 V20 H3 Z M10 8 L16 12 L10 16 Z", "#9fbcff", "#465eb0");
      case "CSV","TSV","XLS","XLSX","ODS" -> glyph(DOC+"M8 11 H17 V19 H8 Z M8 15 H17 M12 11 V19", "#8bd9ad", "#258052");
      case "GGUF","SAFETENSORS","ONNX","PT","PTH","CKPT","TFLITE","H5","GGML" -> glyph("M5 4 H19 V20 H5 Z M9 1 V4 M15 1 V4 M9 20 V23 M15 20 V23 M2 8 H5 M2 16 H5 M19 8 H22 M19 16 H22 M9 8 H15 V16 H9 Z M9 8 L15 16 M15 8 L9 16", "#c2a2ff", "#774bb8");
      case "OBJ","FBX","GLTF","GLB","STL","BLEND","DAE","VRM" -> glyph("M12 2 L21 7 V17 L12 22 L3 17 V7 Z M3 7 L12 12 L21 7 M12 12 V22", "#9bd8e1", "#357c8a");
      case "EXE","DLL","MSI","SO","DYLIB","APPIMAGE","APK" -> glyph("M3 3 H21 V21 H3 Z M3 8 H21 M6 5.5 H6.1 M9 5.5 H9.1 M9 12 L15 15 L9 18 Z", "#a3b4ee", "#4c609f");
      case "TTF","OTF","WOFF","WOFF2" -> badge("Aa".toUpperCase(Locale.ROOT), "#d9b8e7", "#885399");
      default -> glyph(DOC, "#b8c6df", "#536780");
    };
  }
  private static String fileType(String name) {
    String upper = name.toUpperCase(Locale.ROOT);
    if (upper.equals("DOCKERFILE") || upper.startsWith("DOCKERFILE.")) return "DOCKERFILE";
    if (upper.equals("CONTAINERFILE") || upper.startsWith("CONTAINERFILE.")) return "CONTAINERFILE";
    if (java.util.Set.of("MAKEFILE","CMAKELISTS.TXT","POM.XML","GEMFILE","README","LICENSE").contains(upper)) return upper;
    if (upper.startsWith(".ENV.")) return "ENV";
    int dot = upper.lastIndexOf('.');
    return dot >= 0 && dot < upper.length()-1 ? upper.substring(dot+1) : "FILE";
  }
  private static StackPane symbol(String path, String color, double size) {
    SVGPath shape = new SVGPath(); shape.setContent(path);
    shape.setFill(Color.TRANSPARENT); shape.setStroke(Color.web(color));
    shape.setStrokeWidth(1.55); shape.setStrokeLineCap(StrokeLineCap.ROUND); shape.setStrokeLineJoin(StrokeLineJoin.ROUND);
    double factor = (size-3)/Math.max(shape.getBoundsInLocal().getWidth(), shape.getBoundsInLocal().getHeight());
    shape.setScaleX(factor); shape.setScaleY(factor);
    StackPane pane = new StackPane(new javafx.scene.Group(shape));
    pane.setMinSize(size,size); pane.setPrefSize(size,size); pane.setMaxSize(size,size);
    pane.setMouseTransparent(true);
    return pane;
  }
  private static String sizeLabel(Path path) {
    try {
      long bytes = Files.size(path);
      if (bytes < 1024) return bytes + " Б";
      double value = bytes/1024.0;
      String[] units = {"КБ","МБ","ГБ","ТБ"};
      int i=0; while(value>=1024 && i<units.length-1){value/=1024;i++;}
      return String.format(Locale.ROOT,value>=10?"%.0f %s":"%.1f %s",value,units[i]);
    } catch (Exception e) { return "—"; }
  }
  private Region card(Path path) {
    String name = path.getFileName() == null ? path.toString() : path.getFileName().toString();
    String ext = fileType(name);
    boolean light = state.lightTheme.get();
    FileIcon type = iconFor(ext);
    String color = light ? type.light() : type.dark();
    Label filename = Ui.label(name,"body"); filename.setMaxWidth(SIZE-12); filename.setAlignment(Pos.CENTER);
    filename.setTextOverrun(OverrunStyle.ELLIPSIS); filename.setStyle("-fx-font-size:11px;-fx-font-weight:600;-fx-text-fill:-ns-chat-text;");
    Label size = Ui.label(sizeLabel(path),"muted"); size.setStyle("-fx-font-size:10px;");
    VBox content = new VBox(4,symbol(type.path(),color,34),filename,size); content.setAlignment(Pos.CENTER);
    content.setPadding(new Insets(9,5,3,5));
    Button remove = new Button(); remove.setGraphic(symbol("M6 6 L18 18 M18 6 L6 18",light?"#596579":"#a5afc2",14));
    remove.setAccessibleText("Убрать " + name);
    remove.setMinSize(20,20); remove.setPrefSize(20,20); remove.setMaxSize(20,20);
    remove.setStyle("-fx-padding:0;-fx-background-color:transparent;-fx-border-color:transparent;");
    remove.disableProperty().bind(state.busy.or(state.recording));
    remove.setOnAction(e -> state.chatAttachments.remove(path));
    StackPane tile = new StackPane(content,remove);
    String base = "-fx-padding:0;-fx-background-radius:10;-fx-border-radius:10;-fx-border-width:1;-fx-background-color:"+(light?"rgba(244,246,252,.86)":"rgba(37,45,59,.80)")+";";
    String normal = base+"-fx-border-color:"+(light?"#b8c2d5":"#59617d")+";";
    tile.setStyle(normal);
    tile.setOnMouseEntered(e -> tile.setStyle(base+"-fx-border-color:"+color+";"));
    tile.setOnMouseExited(e -> tile.setStyle(normal));
    tile.setMinSize(SIZE,SIZE); tile.setPrefSize(SIZE,SIZE); tile.setMaxSize(SIZE,SIZE);
    StackPane.setAlignment(remove,Pos.TOP_RIGHT); StackPane.setMargin(remove,new Insets(3));
    Tooltip.install(tile,new Tooltip(path.toString()+"\n"+ext+" · "+size.getText()));
    return tile;
  }
}
