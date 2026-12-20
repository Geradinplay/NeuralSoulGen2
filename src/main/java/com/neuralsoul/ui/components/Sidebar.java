package com.neuralsoul.ui.components;

import java.util.*;
import java.util.function.Consumer;
import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

public final class Sidebar extends VBox {
  private static final double EXPANDED_WIDTH = 200;
  // The existing navigation button height is the base for both compact dimensions.
  private static final double COMPACT_BUTTON_HEIGHT = 36;
  private static final double SIDE_PADDING = 10;
  private final VBox profile =
      new VBox(4, Ui.label("Nina", "card-title"), Ui.label("● Локально", "green"));
  private final Map<String, Button> buttons = new LinkedHashMap<>();
  private final HBox profileRow = Ui.row(Icons.of("spark"), profile);
  private boolean compactMode;

  public Sidebar(Consumer<String> navigate) {
    this(navigate, () -> {});
  }

  public Sidebar(Consumer<String> navigate, Runnable systemToggle) {
    setSpacing(5);
    setPadding(new Insets(10, SIDE_PADDING, 16, SIDE_PADDING));
    setPrefWidth(EXPANDED_WIDTH);
    getStyleClass().add("sidebar");
    String[][] items = {
      {"Главная", "home"},
      {"Мониторинг", "monitor"},
      {"Чат", "chat"},
      {"Текущий промт", "tasks"},
      {"Схематика", "layers"},
      {"Память", "memory"},
      {"Интернет", "globe"},
      {"Зрение", "vision"},
      {"Генерация речи", "voice"},
      {"Распознавание речи", "mic"},
      {"Модели", "layers"},
      {"Аватар", "spark"},
      {"Персонализация", "settings"}
    };
    for (String[] item : items) {
      Button b = Ui.button(item[0], item[1], () -> navigate.accept(item[0]));
      if ("Генерация речи".equals(item[0]) || "Распознавание речи".equals(item[0])) {
        b.setWrapText(true);
      }
      b.setTooltip(new Tooltip(item[0]));
      b.setAccessibleText(item[0]);
      b.setMaxWidth(Double.MAX_VALUE);
      b.getStyleClass().add("nav-button");
      buttons.put(item[0], b);
      getChildren().add(b);
    }
    Region gap = new Region();
    VBox.setVgrow(gap, Priority.ALWAYS);

    getChildren().addAll(gap, profileRow);
    select("Главная");
    setSystemRunning(false);
  }

  public void setDisplayName(String name) {
    ((Label) profile.getChildren().get(0)).setText(name);
  }

  public void setCompact(boolean compact) {
    if (compactMode == compact) return;
    compactMode = compact;
    setPrefWidth(compact ? COMPACT_BUTTON_HEIGHT + 2 * SIDE_PADDING : EXPANDED_WIDTH);
    setAlignment(compact ? Pos.TOP_CENTER : Pos.TOP_LEFT);
    buttons.forEach((name, b) -> {
      b.setContentDisplay(compact ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT);
      if (compact) {
        b.setMinSize(COMPACT_BUTTON_HEIGHT, COMPACT_BUTTON_HEIGHT);
        b.setPrefSize(COMPACT_BUTTON_HEIGHT, COMPACT_BUTTON_HEIGHT);
        b.setMaxSize(COMPACT_BUTTON_HEIGHT, COMPACT_BUTTON_HEIGHT);
        b.setStyle("-fx-alignment:center;-fx-padding:0;");
      } else {
        b.setMinSize(Region.USE_COMPUTED_SIZE, Region.USE_COMPUTED_SIZE);
        b.setPrefSize(Region.USE_COMPUTED_SIZE, Region.USE_COMPUTED_SIZE);
        b.setMaxSize(Double.MAX_VALUE, Region.USE_COMPUTED_SIZE);
        b.setStyle("");
      }
    });
    profile.setVisible(!compact);
    profile.setManaged(!compact);
    profileRow.setAlignment(compact ? Pos.CENTER : Pos.CENTER_LEFT);
  }

  public void setSystemRunning(boolean running) {
    profile.getChildren().set(
        1, Ui.label(running ? "● Система запущена" : "○ Система остановлена",
            running ? "green" : "tiny"));
  }

  public void select(String page) {
    buttons.forEach(
        (name, b) -> {
          b.getStyleClass().remove("nav-selected");
          if (name.equals(page)) b.getStyleClass().add("nav-selected");
        });
  }
}
