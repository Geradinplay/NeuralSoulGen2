package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import com.neuralsoul.model.FileToolApprovalMode;
import com.neuralsoul.ui.styles.UiStyles;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

public final class Composer extends VBox {
  public final GrowingMessageInput input = new GrowingMessageInput();

  public Composer(AppState state, Consumer<String> send, Runnable attach, Runnable newChat) {
    this(state, send, attach, newChat, () -> {}, () -> {});
  }

  public Composer(
      AppState state,
      Consumer<String> send,
      Runnable attach,
      Runnable newChat,
      Runnable stop,
      Runnable microphone) {
    super(9);
    setMinWidth(0);
    setMinHeight(Region.USE_PREF_SIZE);
    getStyleClass().add("composer");
    // Keep the composer compact near the bottom edge.
    // Explicit padding also prevents the theme from leaving an oversized bottom gap.
    setPadding(new Insets(10, 12, 5, 12));
    Button fresh = Ui.link("Новый чат", newChat);
    fresh.setGraphic(Icons.of("chat"));
    fresh.setTooltip(new Tooltip("Сохранить текущий контекст в память и начать новый чат"));
    fresh.disableProperty().bind(state.busy.or(state.recording));
    Button clip = Ui.button("", "attach", attach);
    clip.setTooltip(new Tooltip("Прикрепить файлы · Ctrl+V для вставки из буфера"));
    clip.disableProperty().bind(state.busy.or(state.recording));
    ToggleButton voice = Ui.toggle(state.voice);
    voice.setTooltip(new Tooltip("Озвучивать ответы через TTS"));
    Label voiceText = Ui.label("Голос", "muted");
    ToggleButton listen = Ui.toggle(state.alwaysListen);
    listen.setTooltip(new Tooltip("Непрерывный голосовой ввод. Поведение во время генерации задаётся во вкладке «Голос»."));
    Label listenText = Ui.label("Слушать", "muted");
    Button submit = new Button();
    Runnable updateSubmit = () -> {
      boolean busy = state.busy.get();
      submit.setId(busy ? "stop-generation" : "send-message");
      UiStyles.composerAction(submit, busy);
      submit.setAccessibleText(busy ? "Остановить генерацию" : "Отправить сообщение");
      submit.setTooltip(new Tooltip(submit.getAccessibleText()));
    };
    updateSubmit.run();
    state.busy.addListener((o,a,b) -> updateSubmit.run());
    submit.setOnAction(e -> { if (state.busy.get()) stop.run(); else submit(state, send); });
    submit.disableProperty().bind(state.busy.not().and(state.recording.or(state.systemRunning.not())
        .or(javafx.beans.binding.Bindings.createBooleanBinding(() -> input.getText().isBlank() && state.chatAttachments.isEmpty(), input.textProperty(), state.chatAttachments))));
    Button mic = Ui.button("", "mic", microphone);
    mic.setId("microphone");
    mic.setTooltip(new Tooltip("Начать запись / закончить и отправить"));
    // Voice modes decide what a microphone press does while Main LLM is busy:
    // interrupt immediately or record into the voice buffer.
    mic.disableProperty().bind(state.systemRunning.not());
    mic.setAccessibleText("Микрофон");
    state.recording.addListener(
        (o, old, recording) -> {
          UiStyles.microphone(mic, recording);
        });
    getChildren().add(Ui.row(fresh, Ui.spacer(), clip, mic, listenText, listen, voiceText, voice));
    ToggleGroup modes = new ToggleGroup();
    FlowPane modeRow = new FlowPane(7, 7);
    for (String name : new String[] {"Обычный", "Глубокий анализ", "Разработка"}) {
      ToggleButton b = new ToggleButton(name);
      b.setToggleGroup(modes);
      b.setSelected(name.equals(state.mode.get()));
      b.setOnAction(
          e -> {
            if (b.isSelected()) state.mode.set(name);
            else b.setSelected(true);
          });
      modeRow.getChildren().add(b);
    }
    modeRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
    modeRow.setMinWidth(0);
    var autoSelected = new javafx.beans.property.SimpleBooleanProperty(
        state.fileToolApprovalMode.get() == FileToolApprovalMode.AUTO_CONFIRM);
    ToggleButton autoApprove = Ui.toggle(autoSelected);
    autoApprove.setId("chat-auto-approve");
    autoApprove.setAccessibleText("Автоапрув файловых операций и команд");
    autoApprove.setTooltip(new Tooltip("Автоапрув: чтение, изменение, удаление файлов и выполнение команд без ручного подтверждения. Команды выполняются с правами NeuralSoul."));
    autoSelected.addListener((o, old, enabled) -> state.fileToolApprovalMode.set(
        enabled ? FileToolApprovalMode.AUTO_CONFIRM : FileToolApprovalMode.MANUAL));
    state.fileToolApprovalMode.addListener((o, old, value) ->
        autoSelected.set(value == FileToolApprovalMode.AUTO_CONFIRM));
    Label autoLabel = Ui.label("Автоапрув", "muted");
    autoLabel.setGraphic(Icons.of("shield-check"));
    autoLabel.setOnMouseClicked(e -> autoApprove.fire());
    HBox approval = new HBox(7, autoLabel, autoApprove);
    approval.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
    approval.setMinWidth(Region.USE_PREF_SIZE);
    HBox modesAndApproval = new HBox(10, modeRow, approval);
    modesAndApproval.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
    HBox.setHgrow(modeRow, Priority.ALWAYS);
    getChildren().add(modesAndApproval);
    input.setId("message-input");
    input.getStyleClass().add("chat-message-input");
    input.setTooltip(new Tooltip("Enter — отправить, Shift+Enter — новая строка, Ctrl+V — вставить текст, файл или изображение"));
    input.setAttachmentPaste(() -> ChatClipboardAttachments.paste(state));
    input.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
      if (e.getCode() != KeyCode.ENTER) return;
      e.consume();
      if (input.isDisabled()) return;
      if (e.isShiftDown()) {
        input.replaceSelection("\n");
      } else if (!submit.isDisabled() && !state.busy.get()) {
        submit(state, send);
      }
    });
    input.disableProperty().bind(state.busy.or(state.recording).or(state.systemRunning.not()));
    input.promptTextProperty().bind(
        javafx.beans.binding.Bindings.when(state.systemRunning)
            .then("Напишите сообщение…")
            .otherwise("Сначала запустите систему"));
    HBox inputRow = new HBox(8, input, submit);
    inputRow.setAlignment(javafx.geometry.Pos.BOTTOM_LEFT);
    HBox.setHgrow(input, Priority.ALWAYS);
    input.setMinWidth(0);
    getChildren().add(inputRow);
  }

  private void submit(AppState state, Consumer<String> send) {
    String message = input.getText();
    if (!message.isBlank() || !state.chatAttachments.isEmpty()) {
      input.clear();
      send.accept(message);
    }
  }
}
