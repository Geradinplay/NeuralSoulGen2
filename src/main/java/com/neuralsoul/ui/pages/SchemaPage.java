package com.neuralsoul.ui.pages;

import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.AgentGraphEditor;
import com.neuralsoul.ui.components.Ui;
import javafx.geometry.Insets;
import javafx.scene.layout.VBox;

/** Page showing only the automatically built model architecture graph. */
public final class SchemaPage extends VBox {
  public SchemaPage(AppState state) {
    this(state, () -> {});
  }

  public SchemaPage(AppState state, Runnable save) {
    super(14);
    setPadding(new Insets(18));
    getChildren()
        .addAll(
            Ui.label("Схема", "page-title"),
            Ui.label(
                "Направленные связи между Main LLM, агентами и сервисами активного профиля.",
                "muted"),
            new AgentGraphEditor(state, save));
  }
}
