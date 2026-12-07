package com.neuralsoul.ui.pages;

import com.neuralsoul.memory.MemoryService;
import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.Ui;
import java.util.EnumMap;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Two views of one memory system, sharing the active profile. */
public final class MemoryHubPage extends VBox {
  private enum Section { MAIN, FILES }

  private final AppState state;
  private final MemoryService memory;
  private final Runnable attachFile;
  private final Runnable openProject;
  private final Runnable persist;
  private final EnumMap<Section, Node> pages = new EnumMap<>(Section.class);
  private final EnumMap<Section, ToggleButton> tabs = new EnumMap<>(Section.class);
  private final VBox pageHost = new VBox();
  private Section current = Section.MAIN;

  public MemoryHubPage(AppState state, MemoryService memory,
                       Runnable attachFile, Runnable openProject, Runnable persist) {
    super(14);
    this.state = state;
    this.memory = memory;
    this.attachFile = attachFile;
    this.openProject = openProject;
    this.persist = persist == null ? () -> {} : persist;
    setPadding(new Insets(18));

    getChildren().addAll(
        Ui.label("Память", "page-title"),
        Ui.label("Основная память и сохранённые файлы", "muted"));

    HBox navigation = new HBox(8);
    navigation.setMaxWidth(Double.MAX_VALUE);
    ToggleGroup group = new ToggleGroup();
    addTab(navigation, group, Section.MAIN, "Основная память");
    addTab(navigation, group, Section.FILES, "Файловая память");
    getChildren().addAll(navigation, pageHost);
    showMainMemory();
  }

  private void addTab(HBox row, ToggleGroup group, Section section, String label) {
    ToggleButton tab = new ToggleButton(label);
    tab.setToggleGroup(group);
    tab.setMaxWidth(Double.MAX_VALUE);
    tab.setMinWidth(0);
    HBox.setHgrow(tab, Priority.ALWAYS);
    tab.setOnAction(e -> show(section));
    tabs.put(section, tab);
    row.getChildren().add(tab);
  }

  public void showMainMemory() { show(Section.MAIN); }
  public void showFileMemory() { show(Section.FILES); }

  private void show(Section section) {
    current = section;
    Node page = pages.computeIfAbsent(section, this::createPage);
    pageHost.getChildren().setAll(page);
    ToggleButton active = tabs.get(section);
    if (!active.isSelected()) active.setSelected(true);
    for (var entry : tabs.entrySet()) {
      boolean selected = entry.getKey() == current;
      entry.getValue().setStyle(
          "-fx-background-color:" + (selected ? "-ns-tab-active" : "-ns-tab-idle") + ";"
          + "-fx-text-fill:" + (selected ? "-ns-tab-text-active" : "-ns-tab-text-idle") + ";"
          + "-fx-border-color:" + (selected ? "-ns-tab-border-active" : "-ns-tab-border-idle") + ";"
          + "-fx-background-radius:9;-fx-border-radius:9;-fx-border-width:1;"
          + "-fx-font-weight:600;-fx-padding:10 12;-fx-cursor:hand;");
    }
  }

  private Node createPage(Section section) {
    return switch (section) {
      case MAIN -> new MemoryPage(memory, state.memorySettings, state, true);
      case FILES -> new WorkspacePage(
          "Файлы", state, attachFile, () -> {}, openProject, persist);
    };
  }
}
