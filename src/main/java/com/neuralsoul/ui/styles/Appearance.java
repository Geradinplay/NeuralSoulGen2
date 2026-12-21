package com.neuralsoul.ui.styles;

import com.neuralsoul.model.AppState;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import java.util.Locale;
import javafx.scene.layout.Region;

/** Applies an appearance overlay without replacing the existing theme resource. */
public final class Appearance {
  private Appearance() {}
  public static void install(Scene scene, Region root, AppState state) {
    try {
      Path css = Files.createTempFile("neuralsoul-appearance-", ".css");
      Files.writeString(css, CSS);
      css.toFile().deleteOnExit();
      scene.getStylesheets().add(css.toUri().toString());
    } catch (java.io.IOException e) {
      state.status.set("Не удалось загрузить оформление: " + e.getMessage());
    }
    final String[] cachedFile = {null};
    final Image[] cachedImage = {null};
    Runnable refresh = () -> {
      root.getStyleClass().removeAll("ns-light");
      if (state.lightTheme.get()) root.getStyleClass().add("ns-light");
      String file = state.backgroundImage.get();
      if (!java.util.Objects.equals(cachedFile[0], file)) {
        cachedFile[0] = file;
        cachedImage[0] = loadWallpaper(file);
      }
      applyWallpaper(root, file, cachedImage[0], state.backgroundZoom.get(),
          state.backgroundX.get(), state.backgroundY.get());
    };
    state.lightTheme.addListener((o,a,b) -> refresh.run());
    state.backgroundImage.addListener((o,a,b) -> refresh.run());
    state.backgroundZoom.addListener((o,a,b) -> refresh.run());
    state.backgroundX.addListener((o,a,b) -> refresh.run());
    state.backgroundY.addListener((o,a,b) -> refresh.run());
    root.widthProperty().addListener((o,a,b) -> refresh.run());
    root.heightProperty().addListener((o,a,b) -> refresh.run());
    refresh.run();
  }

  public static double bound(double value, double min, double max, double fallback) {
    return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
  }

  public static Image loadWallpaper(String file) {
    if (file == null || file.isBlank() || !new File(file).isFile()) return null;
    try {
      Image image = new Image(new File(file).toURI().toString(), 2048, 2048, true, true);
      return image.isError() || image.getWidth() <= 0 || image.getHeight() <= 0 ? null : image;
    } catch (RuntimeException ex) { return null; }
  }

  public static double coverScale(Region root, Image image, double zoom) {
    return Math.max(root.getWidth() / image.getWidth(), root.getHeight() / image.getHeight())
        * bound(zoom, 1, 4, 1);
  }

  public static void applyWallpaper(Region root, String file, Image image, double zoom, double x, double y) {
    root.getStyleClass().removeAll("ns-wallpaper");
    if (image == null || file == null || file.isBlank()) { root.setStyle(""); return; }
    root.getStyleClass().add("ns-wallpaper");
    String uri = new File(file).toURI().toASCIIString().replace("'", "%27");
    double scale = coverScale(root, image, zoom);
    double width = Math.max(1, image.getWidth() * scale), height = Math.max(1, image.getHeight() * scale);
    root.setStyle(String.format(Locale.ROOT,
        "-fx-background-image:url('%s');-fx-background-size:%.3fpx %.3fpx;-fx-background-position:%.5f%% %.5f%%;-fx-background-repeat:no-repeat;",
        uri, width, height, 100 * bound(x, 0, 1, .5), 100 * bound(y, 0, 1, .5)));
  }
  private static final String CSS = """
       .root { -ns-chat-text:#f4f4f4;
        -ns-tab-active:#6d5dfc; -ns-tab-idle:rgba(18,25,37,.82);
        -ns-tab-text-active:#ffffff; -ns-tab-text-idle:#aebbd0;
        -ns-tab-border-active:#8578ff; -ns-tab-border-idle:#2b3950;
        -ns-graph-main:#30265f; -ns-graph-node:#17243a;
        -ns-button-bg:#182131; -ns-button-text:#dce6f5;
        -ns-button-border:#33445f;
        -ns-lora-bg:#151c28; -ns-lora-border:#2d3b51; -ns-lora-selected-border:#465875;
        -ns-voice-bar:rgba(10,15,25,.72); -ns-voice-border:rgba(72,91,126,.48); -ns-icon:#bec9e0;
      }
      .ns-light { -ns-chat-text:#20283a;
        -ns-tab-active:#dce1e8; -ns-tab-idle:#edf0f4;
        -ns-tab-text-active:#20283a; -ns-tab-text-idle:#34415a;
        -ns-tab-border-active:#aab4c3; -ns-tab-border-idle:#cbd2dc;
        -ns-graph-main:#e5e2f0; -ns-graph-node:#e9edf3;
        -ns-button-bg:#e8ebf0; -ns-button-text:#20283a; -ns-button-border:#c7ced8;
        -ns-lora-bg:#edf0f4; -ns-lora-border:#cbd2dc; -ns-lora-selected-border:#aab4c3;
        -ns-voice-bar:#edf0f4; -ns-voice-border:#cbd2dc; -ns-icon:#596579;
        -fx-base:#e8ebf2; -fx-background:#f5f6fa; -fx-control-inner-background:#ffffff;
        -fx-text-base-color:#20283a; -fx-text-background-color:#20283a;
        -fx-accent:#6c59d6; -fx-focus-color:#8877e9; -fx-background-color:#f5f6fa;
      }
      .ns-light .label, .ns-light .text-field, .ns-light .text-area, .ns-light .check-box,
      .ns-light .radio-button, .ns-light .combo-box .list-cell { -fx-text-fill:#20283a; }
      .ns-light .muted, .ns-light .tiny, .ns-light .eyebrow, .ns-light .status { -fx-text-fill:#596579; }
      .ns-light .green { -fx-text-fill:#177650; }
      .ns-light .card, .ns-light .assistant-bubble, .ns-light .think-bubble,
      .ns-light .composer, .ns-light .model-row { -fx-background-color:#ffffff; -fx-border-color:#d6dce7; }
      .ns-light .sidebar, .ns-light .app-header { -fx-background-color:#e9edf5; -fx-border-color:#d6dce7; }
      .ns-light .button, .ns-light .toggle-button, .ns-light .combo-box,
      .ns-light .choice-box, .ns-light .spinner, .ns-light .titled-pane > .title {
        -fx-background-color:#e6eaf3; -fx-text-fill:#20283a; -fx-border-color:#cbd3e2;
      }
      .ns-light .button:hover, .ns-light .nav-selected, .ns-light .toggle-button:selected {
        -fx-background-color:#dce1e8; -fx-text-fill:#20283a;
      }
      .ns-light .nav-button { -fx-text-fill:#34415a; }
      .ns-light .list-view, .ns-light .list-cell, .ns-light .table-view,
      .ns-light .table-cell, .ns-light .tree-cell, .ns-light .titled-pane > .content {
        -fx-background-color:#ffffff; -fx-text-fill:#20283a;
      }
      .ns-light .list-cell:selected, .ns-light .table-row-cell:selected .table-cell,
      .ns-light .tree-cell:selected { -fx-background-color:#ddd5ff; -fx-text-fill:#24203d; }
      .ns-light .text-area, .ns-light .text-field {
        -fx-background-color:#ffffff; -fx-border-color:#c7ced8;
        -fx-control-inner-background:#ffffff; -fx-prompt-text-fill:#788393;
      }
      .ns-light .text-area .content, .ns-light .text-area .scroll-pane,
      .ns-light .text-area .scroll-pane .viewport { -fx-background-color:#ffffff; }
      .ns-light .text-area:focused, .ns-light .text-field:focused { -fx-border-color:#a5afbe; }
      .ns-light .button:pressed, .ns-light .toggle-button:pressed { -fx-background-color:#d2d8e0; }
      .ns-light .button:disabled, .ns-light .toggle-button:disabled { -fx-opacity:0.55; }
      .ns-light .progress-bar > .track { -fx-background-color:#dce1e8; -fx-background-insets:0; }
      .ns-light .progress-bar > .bar { -fx-background-color:#a69ad8; -fx-background-insets:0; }
      .ns-light .slider .track { -fx-background-color:#d3d9e2; }
      .ns-light .slider .thumb { -fx-background-color:#a2adbd; }
      .ns-light .scroll-bar .track { -fx-background-color:#edf0f4; }
      .ns-light .scroll-bar .thumb { -fx-background-color:#b8c1ce; }
      .ns-light .spinner .increment-arrow-button, .ns-light .spinner .decrement-arrow-button,
      .ns-light .combo-box .arrow-button, .ns-light .choice-box .open-button { -fx-background-color:#e2e6ec; }
      .ns-light .table-view .column-header, .ns-light .table-view .filler { -fx-background-color:#e8ebf0; }
      .ns-light .table-row-cell { -fx-background-color:#ffffff; }
      .ns-light .table-row-cell:odd { -fx-background-color:#f4f6f8; }
      .ns-light .check-box .box, .ns-light .radio-button .radio { -fx-background-color:#edf0f4; -fx-border-color:#b7c0ce; }
      .ns-light .check-box:selected .mark { -fx-background-color:#46536a; }
      .ns-light .radio-button:selected .dot { -fx-background-color:#46536a; }
      .ns-light .combo-box .list-cell { -fx-background-color:transparent; }
      .ns-light .chat-text .content { -fx-background-color:transparent; }
      .ns-light .text-area .scroll-pane { -fx-background-color:transparent; }
      .ns-light .page-scroll, .ns-light .scroll-pane > .viewport { -fx-background-color:transparent; }
      .ns-light .portrait .label { -fx-text-fill:#ffffff; }
      .ns-light .user-bubble { -ns-chat-text:#ffffff; }
      .ns-light .user-bubble .label { -fx-text-fill:#ffffff; }
      .ns-light .brand { -fx-text-fill:#4e3ba8; }
      .ns-light .link-button { -fx-text-fill:#4936ad; }
      .ns-wallpaper .page-scroll, .ns-wallpaper .scroll-pane > .viewport { -fx-background-color:transparent; }
      .ns-wallpaper .card, .ns-wallpaper .assistant-bubble, .ns-wallpaper .composer {
        -fx-background-color:rgba(16,22,35,0.88);
      }
      .ns-wallpaper .sidebar, .ns-wallpaper .app-header { -fx-background-color:rgba(16,22,35,0.93); }
      .ns-light.ns-wallpaper .card, .ns-light.ns-wallpaper .assistant-bubble, .ns-light.ns-wallpaper .composer {
        -fx-background-color:rgba(255,255,255,0.91);
      }
      .ns-light.ns-wallpaper .sidebar, .ns-light.ns-wallpaper .app-header { -fx-background-color:rgba(233,237,245,0.94); }
      .ns-wallpaper .page-title, .ns-wallpaper .status, .ns-wallpaper .muted {
        -fx-effect:dropshadow(gaussian,rgba(0,0,0,0.45),4,0.3,0,1);
      }
      .chat-message-input {
        -fx-background-color:-ns-tab-idle; -fx-background-insets:0;
        -fx-background-radius:9; -fx-border-radius:9;
        -fx-border-color:-ns-tab-border-idle; -fx-padding:0;
        -fx-text-fill:-ns-chat-text; -fx-prompt-text-fill:-ns-tab-text-idle;
        -fx-font-size:13px;
      }
      .chat-message-input:focused { -fx-border-color:-ns-tab-border-active; }
      .chat-message-input .scroll-pane, .chat-message-input .scroll-pane .viewport,
      .chat-message-input .content, .ns-light .chat-message-input .content,
      .ns-light .chat-message-input .scroll-pane, .ns-light .chat-message-input .scroll-pane .viewport {
        -fx-background-color:transparent; -fx-background-insets:0;
      }
      .chat-message-input .content { -fx-padding:7 10 7 10; }
      .ns-light .chat-message-input { -fx-background-color:#ffffff; }
      .chat-display-menu {
        -fx-background-color:-ns-button-bg; -fx-background-insets:0;
        -fx-background-radius:9; -fx-border-radius:9;
        -fx-border-color:-ns-button-border; -fx-padding:3 7 3 7;
        -fx-cursor:hand;
      }
      .chat-display-menu > .label { -fx-text-fill:-ns-button-text; -fx-font-size:13px; }
      .chat-display-menu > .arrow-button > .arrow { -fx-background-color:-ns-button-text; }
      .chat-display-menu:hover, .chat-display-menu:showing { -fx-border-color:-ns-tab-border-active; }
      .chat-user-avatar { -fx-background-color:#51418a; -fx-background-radius:10; }
      .chat-user-avatar .label { -fx-text-fill:#ffffff; }
      .ns-light .chat-user-avatar { -fx-background-color:#6b59b4; }
      .chat-text .content, .chat-text .scroll-pane, .chat-text .scroll-pane .viewport,
      .ns-light .chat-text .content, .ns-light .chat-text .scroll-pane,
      .ns-light .chat-text .scroll-pane .viewport { -fx-background-color:transparent; }
      .context-menu {
        -fx-background-color:#252d3b; -fx-background-insets:0;
        -fx-background-radius:9; -fx-border-color:#414b5d;
        -fx-border-radius:9; -fx-padding:5;
        -fx-effect:dropshadow(gaussian,rgba(0,0,0,.32),14,.12,0,4);
      }
      .context-menu .menu-item { -fx-background-radius:5; -fx-padding:7 12 7 9; }
      .context-menu .menu-item .label { -fx-text-fill:#e4e9f2; -fx-font-size:13px; }
      .context-menu .menu-item:focused { -fx-background-color:#384358; }
      .context-menu .separator .line { -fx-border-color:#414b5d transparent transparent transparent; }
      .context-menu .neural-menu-icon { -fx-stroke:#b0bdd1; }
      .context-menu .neural-menu-danger .label { -fx-text-fill:#e47d83; }
      .context-menu .neural-menu-danger .neural-menu-icon { -fx-stroke:#e47d83; }
      .ns-light .context-menu, .context-menu.ns-light {
        -fx-background-color:#f5f6fa; -fx-border-color:#d1d6e0;
      }
      .ns-light .context-menu .menu-item .label, .context-menu.ns-light .menu-item .label { -fx-text-fill:#20283a; }
      .ns-light .context-menu .menu-item:focused, .context-menu.ns-light .menu-item:focused { -fx-background-color:#e1e5f0; }
      .ns-light .context-menu .neural-menu-icon, .context-menu.ns-light .neural-menu-icon { -fx-stroke:#59677e; }
      .ns-light .context-menu .separator .line, .context-menu.ns-light .separator .line { -fx-border-color:#d1d6e0 transparent transparent transparent; }
      .ns-light .context-menu .neural-menu-danger .label, .context-menu.ns-light .neural-menu-danger .label { -fx-text-fill:#c64e56; }
      .ns-light .context-menu .neural-menu-danger .neural-menu-icon, .context-menu.ns-light .neural-menu-danger .neural-menu-icon { -fx-stroke:#c64e56; }
      .ns-light .graph-node .label { -fx-text-fill:#20283a; }
      """;
}
