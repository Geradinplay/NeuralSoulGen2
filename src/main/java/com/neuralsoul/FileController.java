package com.neuralsoul;

import com.neuralsoul.model.*;
import com.neuralsoul.pipeline.*;
import com.neuralsoul.files.FilePermissionRequest;
import com.neuralsoul.service.*;
import com.neuralsoul.service.audio.*;
import com.neuralsoul.config.SttConfig;
import com.neuralsoul.runtime.*;
import com.neuralsoul.memory.*;
import com.neuralsoul.ui.components.*;
import com.neuralsoul.ui.styles.UiStyles;
import com.neuralsoul.ui.pages.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import com.neuralsoul.web.WebSearchAgent;
import com.neuralsoul.web.WebSearchHistoryStore;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;

final class FileController {
  private final Stage stage;
  private final AppState state;
  private final SettingsStore store;
  private final java.util.function.Consumer<String> navigate;
  FileController(Stage stage, AppState state, SettingsStore store, java.util.function.Consumer<String> navigate) {
    this.stage = stage;
    this.state = state;
    this.store = store;
    this.navigate = navigate;
  }
  void attachFile() {
    FileChooser chooser = new FileChooser();
    chooser.setTitle("Добавить файл в проект");
    File file = chooser.showOpenDialog(stage);
    if (file != null) {
      Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
      var routes = state.fileRoutes(profile);
      routes.remove(file.getAbsolutePath());
      routes.add(0, file.getAbsolutePath());
      store.save(state);
      state.status.set(
          "Файл добавлен в профиль " + profile.label() + ": " + file.getName()
              + ". Содержимое не отправлено в модель.");
    }
  }

  void openProject() {
    DirectoryChooser chooser = new DirectoryChooser();
    chooser.setTitle("Открыть проект");
    File file = chooser.showDialog(stage);
    if (file != null) {
      Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
      var routes = state.fileRoutes(profile);
      routes.remove(file.getAbsolutePath());
      routes.add(0, file.getAbsolutePath());
      store.save(state);
      state.status.set("Проект добавлен в профиль " + profile.label() + ": " + file.getName());
      navigate.accept("Файлы"); // Legacy route opens Память → Файловая память.
    }
  }

  void addTask() {
    TextInputDialog d = new TextInputDialog();
    d.initOwner(stage);
    d.setTitle("Новое задание");
    d.setHeaderText("Какую задачу добавить?");
    d.getDialogPane()
        .getStylesheets()
        .add(getClass().getResource("/com/neuralsoul/theme.css").toExternalForm());
    d.showAndWait()
        .filter(s -> !s.isBlank())
        .ifPresent(
            s -> {
              state.tasks.add(s.trim());
              state.status.set("Задача добавлена в список. Исполнитель не подключён.");
              navigate.accept("Задачи");
            });
  }


}
