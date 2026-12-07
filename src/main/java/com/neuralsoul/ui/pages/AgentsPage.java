package com.neuralsoul.ui.pages;

import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.AgentGraphEditor;
import com.neuralsoul.ui.components.Ui;
import javafx.geometry.Insets;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Directed agent graph editor. Prompts belong to routes, not role types. */
public final class AgentsPage extends VBox {
  public AgentsPage(AppState state, Runnable save) {
    super(12);
    setPadding(new Insets(18));
    AgentGraphEditor editor = new AgentGraphEditor(state, save);
    editor.disableProperty().bind(state.systemRunning.or(state.systemStarting));
    VBox.setVgrow(editor, Priority.ALWAYS);
    VBox heading = new VBox(6, Ui.label("Схематика", "page-title"),
        Ui.label("Стрелки показывают направление передачи задач, данных, повторов и результатов. Для каждой стрелки отдельно "
            + "задаются инструкция перед задачей и инструкция перед возвращённым результатом.", "muted"));
    heading.visibleProperty().bind(editor.warningBanner().visibleProperty().not());
    heading.managedProperty().bind(heading.visibleProperty());
    getChildren().addAll(heading, editor.warningBanner(), editor);
  }
}
