package com.neuralsoul.ui.pages;

import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.Ui;
import javafx.geometry.Insets;
import javafx.scene.layout.VBox;

/** Internet workspace: search history. Model placement is managed on the Models page. */
public final class InternetHubPage extends VBox {
  public InternetHubPage(AppState state, Runnable persist, Runnable clearHistory) {
    super(14);
    setMinWidth(0);
    setMaxWidth(Double.MAX_VALUE);
    setPadding(new Insets(18));
    Runnable save = persist == null ? () -> {} : persist;
    Runnable clear = clearHistory == null ? () -> {} : clearHistory;
    getChildren().addAll(
        Ui.label("Интернет", "page-title"),
        Ui.label("История интернет-поиска", "muted"),
        new WorkspacePage("Интернет", state, () -> {}, () -> {}, () -> {}, save, clear, true));
  }
}
