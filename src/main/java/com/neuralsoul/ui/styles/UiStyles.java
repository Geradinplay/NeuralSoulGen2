package com.neuralsoul.ui.styles;

import javafx.scene.Node;
import com.neuralsoul.avatar.EmotionIcons;
import javafx.scene.control.*;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;

/** Central home for programmatic JavaFX styles that cannot live in theme.css. */
public final class UiStyles {
  private UiStyles() {}

  public static String hexColor(javafx.scene.paint.Color color) {
    return String.format(java.util.Locale.ROOT, "#%02x%02x%02x", Math.round(color.getRed()*255), Math.round(color.getGreen()*255), Math.round(color.getBlue()*255));
  }
  public static Label avatarTag(String text, String color, boolean light) {
    return avatarTag(text, color, light, defaultTagIcon(text));
  }
  public static Label avatarTag(String text, String color, boolean light, String iconId) {
    Label label = new Label(text);
    styleAvatarTag(label, color, light, iconId);
    return label;
  }
  public static void styleAvatarTag(Label label, String color, boolean light) {
    styleAvatarTag(label, color, light, defaultTagIcon(label.getText()));
  }
  public static void styleAvatarTag(Label label, String color, boolean light, String iconId) {
    javafx.scene.paint.Color accent = javafx.scene.paint.Color.web(color);
    // Preserve the accent hue, but choose contrasting text in both themes.
    javafx.scene.paint.Color background = (light ? javafx.scene.paint.Color.WHITE : javafx.scene.paint.Color.web("#151923")).interpolate(accent, light ? .20 : .20);
    javafx.scene.paint.Color foreground = accent.interpolate(light ? javafx.scene.paint.Color.BLACK : javafx.scene.paint.Color.WHITE, light ? .65 : .18);
    label.setStyle("-fx-background-color:"+hexColor(background)+";-fx-text-fill:"+hexColor(foreground)
        +";-fx-background-radius:5;-fx-padding:3 7 3 7;-fx-font-size:12px;-fx-font-weight:600;");
    label.setMaxWidth(Double.MAX_VALUE);
    label.setWrapText(true);
    label.setGraphic("none".equals(iconId) ? null : emotionIconGraphic(iconId, foreground));
    label.setGraphicTextGap(5);
  }
  private static String defaultTagIcon(String text) {
    return text.startsWith("Animation:") ? "activity" : EmotionIcons.defaultIcon(text.substring(Math.min(text.length(), "Expression:".length())).strip());
  }
  public static javafx.scene.shape.SVGPath emotionIconGraphic(String id, javafx.scene.paint.Color color) {
    javafx.scene.shape.SVGPath icon = new javafx.scene.shape.SVGPath();
    icon.setContent(EmotionIcons.path(id));
    icon.setFill(javafx.scene.paint.Color.TRANSPARENT);
    icon.setStroke(color);
    icon.setStrokeWidth(1.2);
    icon.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.ROUND);
    icon.setStrokeLineJoin(javafx.scene.shape.StrokeLineJoin.ROUND);
    return icon;
  }
  public static void composerAction(Button button, boolean busy) {
    button.setStyle("-fx-background-color:#6950d9;-fx-background-radius:100;-fx-border-radius:100;"
        +"-fx-border-color:transparent;-fx-padding:0;-fx-cursor:hand;");
    button.setMinSize(42,42); button.setPrefSize(42,42); button.setMaxSize(42,42);
    javafx.scene.shape.SVGPath icon = new javafx.scene.shape.SVGPath();
    icon.setContent(busy ? "M5 5 H15 V15 H5 Z" : "M3 3 L19 10 L3 17 L6 10 Z");
    icon.setFill(javafx.scene.paint.Color.WHITE);
    button.setGraphic(icon);
  }

  public static void microphone(Button button, boolean recording) {
    button.setStyle(recording ? "-fx-background-color:#922b53;" : "");
  }

  public static void splashPanel(Region node) { node.setStyle("-fx-background-color:rgba(10,11,22,.97);-fx-background-radius:18;-fx-border-color:rgba(139,122,220,.48);-fx-border-radius:18;-fx-border-width:1;"); }
  public static void splashTitle(Label node) { node.setStyle("-fx-text-fill:linear-gradient(to right,#f4f1ff,#a66cff);-fx-font-size:42px;-fx-font-weight:300;"); }
  public static void splashSubtitle(Label node) { node.setStyle("-fx-text-fill:#aaa6ba;-fx-font-size:16px;-fx-letter-spacing:2px;"); }
  public static void accentProgress(ProgressBar node) { node.setStyle("-fx-accent:#9d5cff;"); }
  public static void splashStatus(Label node) { node.setStyle("-fx-text-fill:#a9a5b8;-fx-font-size:13px;"); }
  public static void splashPercent(Label node) { node.setStyle("-fx-text-fill:#bcb6d2;-fx-font-size:13px;"); }

  public static void startupLog(TextArea node) { node.setStyle("-fx-control-inner-background:#0b0c14;-fx-text-fill:#bdb8cf;-fx-font-family:'Consolas';-fx-font-size:12px;-fx-background-color:#0b0c14;"); }
  public static void dangerButton(Button node) { node.setStyle("-fx-background-color:#3a171d;-fx-text-fill:#fff0f0;-fx-border-color:#9a4551;-fx-border-radius:10;-fx-background-radius:10;-fx-padding:9 16;"); }
  public static void startupPanel(Region node, boolean error) { node.setStyle("-fx-background-color:rgba(10,11,20,.98);-fx-background-radius:18;-fx-border-radius:18;-fx-border-width:1;-fx-border-color:"+(error?"rgba(205,76,91,.70)":"rgba(128,111,185,.55)")+";"); }
  public static void label(Label node, int size, String color) { node.setStyle("-fx-text-fill:"+color+";-fx-font-size:"+size+"px;"); }
  public static void ready(Label node) { label(node,14,"#82e5b0"); }
  public static void errorDetails(TextArea node) { node.setStyle("-fx-control-inner-background:#160d12;-fx-text-fill:#ff9b9b;-fx-font-family:'Consolas';-fx-font-size:12px;"); }
  public static void secondaryDialogButton(Button node, String border) { node.setStyle("-fx-background-color:#14121a;-fx-text-fill:#eee8f2;-fx-border-color:"+border+";-fx-border-radius:10;-fx-background-radius:10;-fx-padding:10 18;"); }
  public static void retryButton(Button node) { node.setStyle("-fx-background-color:#3a171d;-fx-text-fill:#fff0f0;-fx-border-color:#9a4551;-fx-border-radius:10;-fx-background-radius:10;-fx-padding:10 22;"); }

  public static void thinkingBubble(Region node) { node.setStyle("-fx-border-color:rgba(130,130,150,0.35);-fx-border-radius:10;-fx-background-radius:10;"); }
  public static void userBubble(Region node) { node.setStyle("-fx-background-color:rgba(83,66,155,0.94);-fx-background-radius:12;-fx-border-color:rgba(155,135,240,0.45);-fx-border-radius:12;-ns-chat-text:#ffffff;"); }
  public static void heading(Label node, boolean thinking) { node.setStyle("-fx-text-fill:-ns-chat-text;-fx-font-size:15px;-fx-font-weight:bold;-fx-padding:3 0 1 0;"+(thinking?"-fx-opacity:0.78;-fx-font-style:italic;":"")); }
  public static void chatText(TextArea node, boolean thinking) { node.setStyle("-fx-background-color:transparent;-fx-background-insets:0;-fx-padding:0;-fx-border-color:transparent;-fx-control-inner-background:transparent;-fx-text-fill:-ns-chat-text;-fx-prompt-text-fill:-ns-chat-text;-fx-highlight-fill:#6650a4;-fx-highlight-text-fill:#ffffff;"+(thinking?"-fx-opacity:0.78;-fx-font-style:italic;":"")); }
  public static void chatInline(Text node, boolean thinking, boolean bold) {
    node.setStyle("-fx-fill:-ns-chat-text;-fx-font-size:13px;"
        + (bold ? "-fx-font-weight:bold;" : "")
        + (thinking ? "-fx-opacity:0.78;-fx-font-style:italic;" : ""));
  }
  public static void chatInlineCode(Label node, boolean thinking) {
    node.setStyle("-fx-font-family:'Consolas';-fx-font-size:12px;-fx-text-fill:#d7c9ff;"
        + "-fx-background-color:rgba(105,82,170,0.28);-fx-background-radius:4;"
        + "-fx-border-color:rgba(151,125,225,0.30);-fx-border-radius:4;-fx-padding:0 4 0 4;"
        + (thinking ? "-fx-opacity:0.78;-fx-font-style:italic;" : ""));
  }
  public static void codeFlow(Node node) { node.setStyle("-fx-padding:10 12 10 12;-fx-background-color:rgba(10,12,18,0.96);"); }
  public static void codeScroll(ScrollPane node) { node.setStyle("-fx-background:rgba(10,12,18,0.96);-fx-background-color:rgba(10,12,18,0.96);-fx-border-color:rgba(130,140,170,0.35);-fx-border-radius:8;-fx-background-radius:8;"); }
  public static void codeBox(Region node) { node.setStyle("-fx-background-color:rgba(12,14,20,0.72);-fx-background-radius:10;-fx-border-color:rgba(130,140,170,0.22);-fx-border-radius:10;"); }
  public static void codeToken(Text node, String color) { node.setStyle("-fx-font-family:'Consolas';-fx-font-size:12px;-fx-fill:"+color+";"); }
  public static void monospace(TextArea node) { node.setStyle("-fx-font-family:'Consolas';-fx-font-size:12px;"); }

  public static void segmented(ToggleButton button, boolean active, boolean left) {
    String radius = left ? "10 0 0 10" : "0 10 10 0";
    button.setStyle("-fx-background-color:"+(active?"-ns-tab-active":"-ns-tab-idle")+";"
        +"-fx-text-fill:"+(active?"-ns-tab-text-active":"-ns-tab-text-idle")+";"
        +"-fx-background-radius:"+radius+";-fx-border-radius:"+radius+";"
        +"-fx-border-color:"+(active?"-ns-tab-border-active":"-ns-tab-border-idle")+";-fx-border-width:1;"
        +"-fx-font-weight:600;-fx-padding:8 18;-fx-cursor:hand;");
  }
  public static void loraModelSelector(ToggleButton button, boolean active) {
    button.setStyle(
        "-fx-background-color:" + (active ? "-ns-tab-active" : "-ns-tab-idle") + ";"
            + "-fx-text-fill:" + (active ? "-ns-tab-text-active" : "-ns-tab-text-idle") + ";"
            + "-fx-background-radius:12;-fx-border-radius:12;"
            + "-fx-border-color:" + (active ? "-ns-tab-border-active" : "-ns-tab-border-idle") + ";"
            + "-fx-border-width:" + (active ? "1.5" : "1") + ";"
            + "-fx-padding:12 14;-fx-cursor:hand;-fx-alignment:center-left;");
  }

  public static void loraEnabledCheck(CheckBox checkBox) {
    checkBox.setStyle(
        "-fx-font-size:14px;-fx-font-weight:600;-fx-text-fill:-ns-button-text;"
            + "-fx-padding:6 8;-fx-cursor:hand;");
    checkBox.setScaleX(1.08);
    checkBox.setScaleY(1.08);
  }

  public static void architectureContainer(Region node) {
    node.setStyle("-fx-background-color:rgba(9,14,24,.58);-fx-background-radius:16;"
        + "-fx-border-color:rgba(90,115,160,.34);-fx-border-radius:16;-fx-border-width:1;-fx-padding:16;");
  }

  public static void architectureDetails(Region node) {
    node.setStyle("-fx-background-color:rgba(15,21,33,.88);-fx-background-radius:14;"
        + "-fx-border-color:rgba(77,98,132,.42);-fx-border-radius:14;-fx-border-width:1;-fx-padding:16;");
  }


  public static void architecturePopup(Region node) {
    node.setStyle("-fx-background-color:rgba(15,21,33,.97);-fx-background-radius:12;"
        + "-fx-border-color:rgba(105,129,173,.70);-fx-border-radius:12;-fx-border-width:1;-fx-padding:12;"
        + "-fx-effect:dropshadow(gaussian,rgba(0,0,0,.45),18,0.22,0,6);");
  }

  public static void architectureToolbar(Region node) {
    node.setStyle("-fx-background-color:rgba(12,17,27,.92);-fx-background-radius:10;"
        + "-fx-border-color:rgba(77,98,132,.45);-fx-border-radius:10;-fx-border-width:1;");
  }

  public static void architectureMiniButton(Button node) {
    node.setStyle("-fx-background-color:rgba(24,31,46,.96);-fx-text-fill:#dce6f5;"
        + "-fx-border-color:#33445f;-fx-border-radius:7;-fx-background-radius:7;"
        + "-fx-padding:5 9;-fx-font-size:11px;-fx-cursor:hand;");
  }

  public static void architecturePopupClose(Button node) {
    node.setStyle("-fx-background-color:transparent;-fx-text-fill:#9fb0ca;-fx-font-size:18px;"
        + "-fx-padding:0 2 0 6;-fx-cursor:hand;");
  }

  public static void architectureNode(Region node, String kind, boolean selected) {
    String border = switch (kind) {
      case "MAIN" -> selected ? "#8b7cff" : "#6f63d9";
      case "SERVICE" -> selected ? "#55e5d6" : "#287f83";
      default -> selected ? "#68a2ff" : "#355b9c";
    };
    String background = switch (kind) {
      case "MAIN" -> "rgba(46,38,105,.88)";
      case "SERVICE" -> "rgba(16,55,61,.82)";
      default -> "rgba(20,39,70,.84)";
    };
    node.setStyle("-fx-background-color:" + background + ";-fx-background-radius:14;"
        + "-fx-border-color:" + border + ";-fx-border-radius:14;-fx-border-width:"
        + (selected ? "2" : "1.2") + ";-fx-cursor:hand;");
  }

  public static void voiceTabBar(Region node) {
    node.setStyle("-fx-background-color:-ns-voice-bar;-fx-background-radius:13;"
        + "-fx-border-color:-ns-voice-border;-fx-border-radius:13;-fx-border-width:1;");
  }

  public static void voiceTab(ToggleButton button, boolean active) {
    button.setStyle(
        "-fx-background-color:" + (active ? "-ns-tab-active" : "transparent") + ";"
            + "-fx-text-fill:" + (active ? "-ns-tab-text-active" : "-ns-tab-text-idle") + ";"
            + "-fx-background-radius:10;-fx-border-radius:10;"
            + "-fx-border-color:" + (active ? "-ns-tab-border-active" : "transparent") + ";"
            + "-fx-border-width:1;-fx-font-weight:" + (active ? "700" : "600") + ";"
            + "-fx-padding:9 16;-fx-cursor:hand;");
  }

  public static void voiceMode(ToggleButton button, boolean active) {
    button.setStyle(
        "-fx-background-color:" + (active ? "-ns-tab-active" : "-ns-tab-idle") + ";"
            + "-fx-text-fill:" + (active ? "-ns-tab-text-active" : "-ns-tab-text-idle") + ";"
            + "-fx-background-radius:11;-fx-border-radius:11;"
            + "-fx-border-color:" + (active ? "-ns-tab-border-active" : "-ns-tab-border-idle") + ";"
            + "-fx-border-width:" + (active ? "1.5" : "1") + ";"
            + "-fx-font-weight:600;-fx-padding:10 16;-fx-cursor:hand;");
  }


}
