package com.neuralsoul.ui.components;

import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.layout.StackPane;
import javafx.geometry.Pos;

/** Keeps native JavaFX keyboard navigation and popup positioning. */
public final class NeuralContextMenu extends ContextMenu {
  public NeuralContextMenu(MenuItem... items) {
    super(items);
    getStyleClass().add("neural-context-menu");
    setAutoHide(true);
    setHideOnEscape(true);
    for (MenuItem item : items) decorate(item);
    addEventHandler(javafx.stage.WindowEvent.WINDOW_SHOWING, event -> {
      javafx.scene.Node owner = getOwnerNode();
      boolean light = owner != null && owner.getScene() != null && owner.getScene().getRoot().getStyleClass().contains("ns-light");
      getStyleClass().remove("ns-light");
      if (light) getStyleClass().add("ns-light");
    });
  }
  private static void decorate(MenuItem item) {
    if (item instanceof SeparatorMenuItem || item.getGraphic() != null) return;
    String text = item.getText() == null ? "" : item.getText().toLowerCase(java.util.Locale.ROOT);
    boolean danger = text.startsWith("удалить");
    String path = danger ? "M3 5 H15 M6 5 V3 H12 V5 M5 5 L6 16 H12 L13 5 M8 8 V13 M10 8 V13"
        : text.contains("копир") || text.contains("дублир") ? "M6 6 H15 V16 H6 Z M3 12 V3 H12"
        : text.contains("неиспольз") || text.contains("резерв") ? "M2 3 H16 V7 H2 Z M4 7 V16 H14 V7 M7 10 H11"
        : text.contains("связь") ? "M3 9 H15 M11 5 L15 9 L11 13"
        : text.contains("создать") ? "M9 3 V15 M3 9 H15"
        : "M3 15 L4 10 L12 2 L16 6 L8 14 Z M10 4 L14 8";
    SVGPath icon = new SVGPath(); icon.setContent(path); icon.setFill(Color.TRANSPARENT);
    icon.setStrokeWidth(1.4); icon.getStyleClass().add("neural-menu-icon");
    StackPane slot = new StackPane(icon); slot.setAlignment(Pos.CENTER); slot.setMinSize(18,18); slot.setPrefSize(18,18);
    item.setGraphic(slot);
    if (danger) item.getStyleClass().add("neural-menu-danger");
  }
}
