package com.neuralsoul.ui.pages;

import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.Ui;
import com.neuralsoul.ui.styles.Appearance;
import com.neuralsoul.ui.components.WallpaperEditor;
import java.io.File;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;

/** Global visual settings; does not change agent IDs or prompts. */
public final class PersonalizationPage extends VBox {
  public PersonalizationPage(AppState state, Runnable save) {
    super(16);
    setPadding(new Insets(22));
    TextField name = new TextField(state.displayName());
    name.setPromptText("Nina");
    ComboBox<String> theme = new ComboBox<>();
    theme.getItems().setAll("Тёмная", "Светлая");
    theme.setValue(state.lightTheme.get() ? "Светлая" : "Тёмная");
    theme.setMaxWidth(Double.MAX_VALUE);
    Label path = Ui.label("", "muted");
    path.setWrapText(true);
    ImageView preview = new ImageView();
    preview.setFitWidth(460);
    preview.setFitHeight(200);
    preview.setPreserveRatio(true);
    Label error = Ui.label("", "body");
    error.setWrapText(true);
    Runnable refresh = () -> {
      String value = state.backgroundImage.get();
      path.setText(value == null || value.isBlank() ? "Стандартный фон" : value);
      preview.setImage(null);
      if (value != null && !value.isBlank()) {
        try {
          Image image = new Image(new File(value).toURI().toString(), 460, 200, true, true);
          if (!image.isError()) preview.setImage(image);
        } catch (RuntimeException ignored) { }
      }
    };
    Button choose = Ui.button("Выбрать изображение", "folder", () -> {
      FileChooser chooser = new FileChooser();
      chooser.setTitle("Фоновое изображение NeuralSoul");
      chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Изображения", "*.png", "*.jpg", "*.jpeg", "*.bmp", "*.gif"));
      File selected = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
      if (selected == null) return;
      try {
        Image image = new Image(selected.toURI().toString(), 460, 200, true, true);
        if (image.isError() || image.getWidth() <= 0) { error.setText("Не удалось открыть изображение."); return; }
        if (WallpaperEditor.show(getScene(), state, selected.getAbsolutePath(), false)) {
          error.setText(""); refresh.run(); save.run();
        }
      } catch (RuntimeException ex) { error.setText("Не удалось открыть изображение."); }
    });
    Button adjust = Ui.button("Настроить положение", "image", () -> {
      if (WallpaperEditor.show(getScene(), state, state.backgroundImage.get(), true)) {
        error.setText(""); refresh.run(); save.run();
      }
    });
    adjust.disableProperty().bind(state.backgroundImage.isEmpty());
    Button clear = Ui.button("Убрать фон", "trash", () -> {
      state.backgroundImage.set(""); resetPlacement(state); error.setText(""); refresh.run(); save.run();
    });
    Button apply = Ui.button("Сохранить имя", "file", () -> {
      state.assistantDisplayName.set(name.getText().isBlank() ? "Nina" : name.getText().strip());
      name.setText(state.displayName()); save.run();
    });
    name.setOnAction(e -> apply.fire());
    theme.setOnAction(e -> { state.lightTheme.set("Светлая".equals(theme.getValue())); save.run(); });
    Button reset = Ui.button("Сбросить оформление", "refresh", () -> {
      state.assistantDisplayName.set("Nina"); name.setText("Nina");
      state.backgroundImage.set(""); resetPlacement(state); state.lightTheme.set(false); theme.setValue("Тёмная");
      error.setText(""); refresh.run(); save.run();
    });
    getChildren().addAll(Ui.label("Персонализация", "page-title"),
        Ui.label("Внешний вид приложения", "muted"),
        Ui.card("Имя ассистента", name, Ui.label("Только отображаемое имя в интерфейсе.", "muted"), apply),
        Ui.card("Тема", theme),
        Ui.card("Фоновое изображение", Ui.row(choose, adjust, clear), path, preview, error), reset);
    refresh.run();
  }
  private static void resetPlacement(AppState state) {
    state.backgroundZoom.set(1); state.backgroundX.set(.5); state.backgroundY.set(.5);
  }
}
