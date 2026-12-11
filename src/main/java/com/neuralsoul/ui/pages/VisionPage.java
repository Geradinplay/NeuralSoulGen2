package com.neuralsoul.ui.pages;

import com.neuralsoul.model.*;
import com.neuralsoul.ui.components.Icons;
import com.neuralsoul.ui.components.Ui;
import javafx.geometry.Insets;
import javafx.concurrent.Task;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.scene.Scene;
import com.neuralsoul.runtime.VisionProjectorImport;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;
import java.nio.file.*;
import java.util.*;

/** Model-owned native vision configuration; only the active Main LLM loads its projector. */
public final class VisionPage extends VBox {
  private final AppState state;
  private final Runnable save;
  private final ComboBox<ModelAssignment> models = new ComboBox<>();
  private final VBox editor = new VBox(12);
  private final VBox configured = new VBox(8);
  private final VBox overview = new VBox(6);
  private final VBox controls = new VBox(12);

  public VisionPage(AppState state, Runnable save) {
    super(18);
    this.state = state;
    this.save = save;
    setPadding(new Insets(24));
    setMinWidth(0);
    setMaxWidth(Double.MAX_VALUE);
    models.setMaxWidth(Double.MAX_VALUE);
    models.setConverter(new StringConverter<>() {
      @Override public String toString(ModelAssignment m) {
        if (m == null) return "";
        return m.displayName() + (isMain(m) ? " · Main LLM" : "");
      }
      @Override public ModelAssignment fromString(String s) { return null; }
    });
    models.getItems().setAll(state.models.stream().filter(ModelAssignment::generalModel).toList());
    models.valueProperty().addListener((o, a, b) -> refreshEditor());
    var main = mainModel();
    if (main != null) models.setValue(main);
    else if (!models.getItems().isEmpty()) models.getSelectionModel().selectFirst();
    controls.getChildren().addAll(Ui.label("Настраиваемая модель", "muted"), models, editor);
    ToggleButton capture = Ui.toggle(state.screenCaptureEnabled);
    capture.setAccessibleText("Разрешить захват экрана моделью");
    capture.setOnAction(e -> save.run());
    getChildren().addAll(Ui.label("Зрение", "page-title"),
        Ui.card("Захват экрана", Ui.row(Ui.label("Разрешить модели делать скриншоты", "body"), Ui.spacer(), capture),
            notice("Для вызова создайте ноду Vision в разделе «Схематика» и соедините её с Main LLM маршрутом Задача. Скриншот основного монитора передаётся в текущий запрос. При облачной Main LLM изображение отправляется её провайдеру. Отключение запрещает новые захваты.")),
        notice("Нативный анализ изображений основной языковой моделью. Настройки сохраняются отдельно для каждой модели."),
        Ui.card("Текущая Main LLM", overview), Ui.card("Настройки зрения", controls),
        Ui.card("Настроенные модули зрения", configured),
        Ui.card("Как это работает", notice("Для локальной LLM нужен совместимый mmproj. Он загружается только вместе с Main LLM. "
            + "При смене модели путь и настройки сохраняются. Для ChatGPT используется нативный ввод изображений без mmproj."),
            notice("Поддерживаются PNG и JPEG; для ChatGPT также WebP. Максимум 8 изображений, 12 МиБ на файл и 24 МиБ суммарно. "
                + "Изображения передаются из вложений текущего сообщения и разрешённого инструмента Vision. Остальные файлы по-прежнему передаются как пути.")));
    editor.disableProperty().bind(state.systemStarting.or(state.systemRunning));
    refreshEditor();
  }

  private boolean isMain(ModelAssignment m) {
    return m.enabled.get() && m.roles.contains(ModelRole.MAIN_LLM);
  }
  private ModelAssignment mainModel() {
    return state.models.stream().filter(ModelAssignment::generalModel).filter(this::isMain).findFirst().orElse(null);
  }
  private void changed() {
    save.run();
    refreshEditor();
  }
  private void refreshEditor() {
    ModelAssignment m = models.getValue();
    editor.getChildren().clear();
    overview.getChildren().clear();
    configured.getChildren().clear();
    ModelAssignment main = mainModel();
    overview.getChildren().addAll(Ui.row(Icons.of("vision"), Ui.label(main == null ? "Не назначена" : main.displayName(), "card-title")),
        notice(main == null ? "Назначьте модель в разделе «Модели»." : status(main)));
    if (m == null) {
      editor.getChildren().add(notice("Нет доступных языковых моделей."));
    } else {
      CheckBox enable = new CheckBox(m.cloudModel() ? "Разрешить передачу изображений в ChatGPT" : "Подключать модуль зрения");
      enable.setSelected(m.visionEnabled.get());
      enable.setOnAction(e -> { m.visionEnabled.set(enable.isSelected()); changed(); });
      editor.getChildren().addAll(enable, notice("Загружать только при назначении этой модели как Main LLM."));
      if (m.cloudModel()) {
        editor.getChildren().add(notice("При включении прикреплённые изображения будут отправляться на серверы OpenAI. "
            + "Доступность зависит от выбранной облачной модели и возможностей её API. Локальный mmproj не требуется."));
      } else {
        TextField path = new TextField(m.visionModelPath.get());
        path.setEditable(false);
        path.setPromptText("Файл mmproj.gguf не выбран");
        path.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(path, Priority.ALWAYS);
        Button browse = Ui.button("Выбрать", "folder", () -> chooseProjector(m));
        Button clear = new Button("Очистить");
        clear.setDisable(m.visionModelPath.get().isBlank());
        clear.setOnAction(e -> { m.visionModelPath.set(""); m.visionEnabled.set(false); changed(); });
        ComboBox<String> device = new ComboBox<>();
        device.getItems().setAll("CPU — оперативная память", "GPU — вместе с Main LLM");
        device.setMaxWidth(Double.MAX_VALUE);
        device.getSelectionModel().select(m.visionGpuOffload.get() ? 1 : 0);
        device.setOnAction(e -> { m.visionGpuOffload.set(device.getSelectionModel().getSelectedIndex() == 1); changed(); });
        editor.getChildren().addAll(Ui.label("Визуальный энкодер (GGUF)", "muted"), Ui.row(path, browse, clear),
            notice("Энкодер копируется в папку vision рядом с весами этой модели. Исходный файл сохраняется."),
            Ui.label("Устройство обработки изображений", "muted"), device,
            notice("GPU использует размещение Main LLM. При запуске Main LLM только на CPU энкодер также работает на CPU."));
        if (!m.visionModelPath.get().isBlank()) {
          try {
            Path existing = Path.of(m.visionModelPath.get()).toAbsolutePath().normalize();
            Path destination = VisionProjectorImport.directory(Path.of(""), m.fileName);
            if (Files.isRegularFile(existing) && !destination.equals(existing.getParent())) {
              editor.getChildren().add(Ui.button("Импортировать текущий файл", "folder", () -> importProjector(m, existing)));
            }
          } catch (RuntimeException ignored) {}
        }
        try {
          if (!m.visionModelPath.get().isBlank()) {
            Path p = Path.of(m.visionModelPath.get());
            if (Files.isRegularFile(p)) editor.getChildren().add(notice(String.format(Locale.ROOT,
                "Размер весов энкодера: %.1f МиБ (без вычислительных буферов)", Files.size(p) / 1048576.0)));
          }
        } catch (Exception ignored) {}
      }
      editor.getChildren().add(notice(status(m)));
      if (state.systemRunning.get() || state.systemStarting.get())
        editor.getChildren().add(notice("Для изменения параметров остановите систему."));
    }
    for (ModelAssignment model : models.getItems()) {
      if (model.visionModelPath.get().isBlank() && !model.visionEnabled.get()) continue;
      VBox description = new VBox(4, Ui.label(model.displayName(), "card-title"), notice(status(model)));
      if (!model.cloudModel()) description.getChildren().add(notice(model.visionModelPath.get()));
      HBox.setHgrow(description, Priority.ALWAYS);
      Button settings = new Button("Настроить");
      settings.setOnAction(e -> models.setValue(model));
      configured.getChildren().add(Ui.row(Icons.of("vision"), description, settings));
    }
    if (configured.getChildren().isEmpty()) configured.getChildren().add(notice("Модули зрения пока не настроены."));
  }
  private String status(ModelAssignment m) {
    if (!m.visionEnabled.get()) return "Отключён";
    if (!m.cloudModel()) {
      try {
        if (m.visionModelPath.get().isBlank() || !Files.isRegularFile(Path.of(m.visionModelPath.get())))
          return "Не выбран или отсутствует файл mmproj";
      } catch (RuntimeException ex) { return "Некорректный путь mmproj"; }
    }
    if (!isMain(m)) return "Настроен · ожидает назначения Main LLM";
    return "Настроен для Main LLM";
  }
  private void chooseProjector(ModelAssignment m) {
    if (state.systemRunning.get() || state.systemStarting.get()) return;
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Выберите совместимый визуальный энкодер");
    chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("GGUF", "*.gguf"));
    try {
      Path dir = m.visionModelPath.get().isBlank() ? VisionProjectorImport.directory(Path.of(""), m.fileName).getParent() : Path.of(m.visionModelPath.get()).toAbsolutePath().getParent();
      if (dir != null && Files.isDirectory(dir)) chooser.setInitialDirectory(dir.toFile());
    } catch (RuntimeException ignored) {}
    var file = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
    if (file == null) return;
    importProjector(m, file.toPath());
  }

  private void importProjector(ModelAssignment m, Path selected) {
    if (state.systemRunning.get() || state.systemStarting.get()) return;
    Task<String> task = new Task<>() {
      @Override protected String call() throws Exception {
        updateProgress(-1, 1);
        return VisionProjectorImport.importFile(Path.of(""), m.fileName, selected,
            value -> updateProgress(value, 1));
      }
    };
    Stage dialog = new Stage();
    dialog.initModality(Modality.APPLICATION_MODAL);
    if (getScene() != null) dialog.initOwner(getScene().getWindow());
    dialog.setTitle("Импорт модуля зрения");
    ProgressBar progress = new ProgressBar();
    progress.setMaxWidth(Double.MAX_VALUE);
    progress.progressProperty().bind(task.progressProperty());
    VBox body = new VBox(12, notice("Копирование и проверка целостности mmproj…"),
        notice(selected.getFileName().toString()), progress);
    body.setPadding(new Insets(20));
    Scene scene = new Scene(body, 460, 150);
    if (getScene() != null) scene.getStylesheets().setAll(getScene().getStylesheets());
    dialog.setScene(scene);
    dialog.setOnCloseRequest(e -> { if (!task.isDone()) e.consume(); });
    task.setOnSucceeded(e -> {
      dialog.close();
      m.visionModelPath.set(task.getValue());
      changed();
    });
    task.setOnFailed(e -> {
      dialog.close();
      Throwable ex = task.getException();
      Alert error = new Alert(Alert.AlertType.ERROR, Objects.toString(ex.getMessage(), "Ошибка импорта"));
      error.setHeaderText("Не удалось импортировать визуальный энкодер");
      if (getScene() != null) error.initOwner(getScene().getWindow());
      error.showAndWait();
    });
    Thread worker = new Thread(task, "vision-projector-import");
    worker.setDaemon(true);
    dialog.show();
    worker.start();
  }
  private static Label notice(String text) {
    Label label = Ui.label(text, "muted");
    label.setWrapText(true);
    label.setMinWidth(0);
    label.setMaxWidth(Double.MAX_VALUE);
    return label;
  }
}
