package com.neuralsoul.ui.pages;

import com.neuralsoul.model.ToolAction;
import com.neuralsoul.ui.components.Icons;
import com.neuralsoul.ui.components.Ui;
import com.neuralsoul.ui.styles.UiStyles;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.function.Function;

/** A stable, initially collapsed card; updates the same nodes while the command runs. */
final class ToolActionCard extends VBox {
  private final Function<String, Node> diffFactory;
  private final StackPane iconSlot = new StackPane();
  private final Label title = Ui.label("", "card-title");
  private final Label target = Ui.label("", "muted");
  private final Label status = new Label();
  private final Label arrow = new Label("▸");
  private final Button header = new Button();
  private final VBox details = new VBox(6);
  private ToolAction action;
  private boolean light;
  private boolean expanded;
  private Label detailStatus;
  private TextArea output;
  private String shownDiff = "";
  private Node diffNode;

  ToolActionCard(Function<String, Node> diffFactory) {
    super(5);
    this.diffFactory = diffFactory;
    setMinWidth(0);
    setMaxWidth(Double.MAX_VALUE);
    setPadding(new Insets(6, 8, 6, 8));
    target.setMaxWidth(Double.MAX_VALUE);
    target.setTextOverrun(OverrunStyle.ELLIPSIS);
    VBox labels = new VBox(2, title, target);
    labels.setMinWidth(0);
    HBox.setHgrow(labels, Priority.ALWAYS);
    HBox content = new HBox(8, iconSlot, labels, status, arrow);
    content.setAlignment(Pos.CENTER_LEFT);
    header.setGraphic(content);
    header.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
    header.setMaxWidth(Double.MAX_VALUE);
    header.setMinWidth(0);
    content.prefWidthProperty().bind(javafx.beans.binding.Bindings.max(0, header.widthProperty().subtract(20)));
    header.setStyle("-fx-background-color:transparent;-fx-padding:4;-fx-alignment:center-left;");
    header.setOnAction(e -> setExpanded(!expanded));
    details.setMinWidth(0);
    details.setPadding(new Insets(2, 6, 6, 6));
    getChildren().add(header);
  }

  void update(ToolAction next, boolean lightTheme) {
    if (next.equals(action) && light == lightTheme) return;
    boolean changedOperation = action == null || !action.operation().equals(next.operation());
    action = next; light = lightTheme;
    if (changedOperation) iconSlot.getChildren().setAll(Icons.of(switch(action.operation()) {
      case "command" -> "code";
      case "delete" -> "trash";
      case "list", "roots", "glob", "search" -> "folder";
      default -> "file";
    }));
    String displayTarget = action.command().isBlank() ? action.target() : action.command();
    String firstLine = displayTarget.replace('\r', ' ').replace('\n', ' ');
    target.setText(firstLine);
    target.setTooltip(new Tooltip(displayTarget));
    title.setText(action.title());
    String icon = switch(action.status()) {
      case RUNNING -> "◌";
      case SUCCESS -> "✓";
      case FAILED -> "×";
      case INTERRUPTED -> "!";
    };
    String color = switch(action.status()) {
      case RUNNING -> light ? "#6542b4" : "#b19af9";
      case SUCCESS -> light ? "#216e46" : "#79d5a1";
      case FAILED -> light ? "#ad2635" : "#ff9ca8";
      case INTERRUPTED -> light ? "#805600" : "#f5cf69";
    };
    status.setText(icon + " " + action.status().label());
    status.setStyle("-fx-text-fill:" + color + ";-fx-font-size:11px;-fx-font-weight:bold;");
    setStyle("-fx-border-radius:8;-fx-background-radius:8;-fx-border-color:"
        + (expanded ? color : light ? "#d1d5df" : "#3b4154") + ";-fx-background-color:"
        + (light ? "rgba(230,232,242,0.55)" : "rgba(13,17,26,0.60)") + ";");
    header.setAccessibleText(action.title() + " · " + action.status().label() + " · раскрыть подробности");
    if (expanded) refreshDetails();
  }

  private void setExpanded(boolean value) {
    expanded = value;
    arrow.setText(value ? "▾" : "▸");
    if (value) {
      buildDetails();
      getChildren().add(details);
    } else {
      getChildren().remove(details);
      details.getChildren().clear();
      output = null; diffNode = null; shownDiff = "";
    }
    ToolAction current = action;
    action = null; // refresh border after an expansion, even when execution state is unchanged
    if (current != null) update(current, light);
  }

  private void buildDetails() {
    details.getChildren().clear();
    detailStatus = Ui.label("", "muted");
    details.getChildren().add(detailStatus);
    details.getChildren().addAll(Ui.label("Разрешение: " + action.approval().label(), "muted"),
        detailLabel("Путь", action.target()));
    if (!action.command().isBlank()) details.getChildren().add(detailLabel("Команда", action.command()));
    output = new TextArea();
    output.setEditable(false);
    output.setWrapText(false);
    output.setPrefRowCount(6);
    output.setMaxHeight(230);
    UiStyles.monospace(output);
    Button copy = new Button("Копировать");
    copy.setOnAction(e -> {
      var data = new javafx.scene.input.ClipboardContent();
      data.putString(output.getText());
      javafx.scene.input.Clipboard.getSystemClipboard().setContent(data);
    });
    details.getChildren().addAll(new HBox(8, Ui.label("Результат / вывод", "muted"), Ui.spacer(), copy), output);
    shownDiff = "";
    diffNode = null;
    refreshDetails();
  }

  private VBox detailLabel(String label, String value) {
    Label text = Ui.label(value.isBlank() ? "—" : value, "body");
    text.setWrapText(true); text.setMinWidth(0);
    return new VBox(3, Ui.label(label, "muted"), text);
  }

  private void refreshDetails() {
    detailStatus.setText("Статус: " + action.status().label());
    if (!output.getText().equals(action.output())) {
      double top = output.getScrollTop();
      output.setText(action.output());
      output.setScrollTop(top);
    }
    if (!shownDiff.equals(action.diff())) {
      if (diffNode != null) details.getChildren().remove(diffNode);
      shownDiff = action.diff();
      diffNode = shownDiff.isBlank() ? null : diffFactory.apply(shownDiff);
      if (diffNode != null) details.getChildren().add(details.getChildren().size() - 2, diffNode);
    }
  }
}
