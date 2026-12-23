package com.neuralsoul.ui.pages;

import com.neuralsoul.config.*;
import com.neuralsoul.model.*;
import com.neuralsoul.model.Profile;
import com.neuralsoul.service.http.OpenAiConnection;
import javafx.concurrent.Task;
import com.neuralsoul.ui.components.*;
import java.nio.file.Path;
import java.util.*;
import javafx.beans.property.*;
import javafx.collections.ListChangeListener;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

public final class ResourcesPage extends VBox {
  /** General model placement (including memory embeddings) vs. dedicated web search. */
  public enum View { GENERAL, WEB_SEARCH }

  private final boolean webSearch;
  private boolean searchPage() { return webSearch; }
  private final AppState state;
  private final Runnable persist;
  private final VBox devicesHost = new VBox();
  private final VBox assignments;
  private enum ModelFilter {
    ALL("Все модели"), LLM("LLM (локальные)"), OPENAI("ChatGPT"), EMBEDDING("Embedding / память"), WEB_SEARCH("Web Search");
    private final String label;
    ModelFilter(String label) { this.label = label; }
    @Override public String toString() { return label; }
    boolean matches(ModelAssignment model) {
      return switch (this) {
        case ALL -> true;
        case LLM -> model.generalModel() && !model.cloudModel();
        case OPENAI -> model.cloudModel();
        case EMBEDDING -> model.memoryOnly;
        case WEB_SEARCH -> model.webSearchOnly;
      };
    }
  }
  private final ComboBox<ModelFilter> modelFilter = new ComboBox<>();
  private final VBox modelRows = new VBox(8);
  private final Label emptyModels = Ui.label("Нет моделей выбранного типа.", "muted");
  private final Map<Node, ModelAssignment> displayedModels = new LinkedHashMap<>();
  /** Live refresh hooks for every Web Search reasoning selector currently rendered. */
  private final List<Runnable> reasoningSelectorRefreshers = new ArrayList<>();

  public ResourcesPage(AppState state) {
    this(state, () -> {});
  }

  public ResourcesPage(AppState state, Runnable persist) {
    this(state, persist, View.GENERAL);
  }

  public ResourcesPage(AppState state, Runnable persist, View view) {
    super(10);
    this.state = state;
    this.persist = persist == null ? () -> {} : persist;
    this.webSearch = view == View.WEB_SEARCH;
    setPadding(new Insets(18));

    if (searchPage()) {
      getChildren().addAll(
          Ui.label("Модели Web Search", "section-title"),
          Ui.label("Модели для поиска информации в интернете", "muted"),
          profileSelector());
      String directory = "model/web_search";
      Label hint = Ui.label(
          "Источник GGUF: " + directory + " (относительно каталога NeuralSoul). "
          + "Выбрать модель из другой папки нельзя. Параметры сохраняются для каждого профиля.", "tiny");
      hint.setWrapText(true);
      getChildren().add(hint);
      getChildren().add(Ui.button("Обновить модели из " + directory, "refresh", this::refreshAll));
      assignments = Ui.card("Модели интернет-поиска",
          Ui.label("Положи GGUF в " + directory + ". Новые файлы не подключаются автоматически. "
              + "Выбери роли и включи нужную модель в текущем профиле.", "tiny"));
      assignments.getChildren().add(modelRows);
      getChildren().add(assignments);
      disableProperty().bind(state.systemStarting.or(state.systemRunning));
      opacityProperty().bind(
          javafx.beans.binding.Bindings.when(state.systemStarting.or(state.systemRunning))
              .then(0.62).otherwise(1.0));
      state.devices.addListener((ListChangeListener<Device>) change -> rebuild());
      state.models.addListener((ListChangeListener<ModelAssignment>) change -> rebuild());
      rebuild();
      return;
    }

    getChildren().addAll(
        Ui.label("Основные модели", "section-title"),
        Ui.label("Локальные и облачные LLM, модели памяти и вычислительные ресурсы", "muted"),
        profileSelector());

    VBox modelContent = new VBox(10);
    modelContent.getChildren().add(
        Ui.row(
            Ui.label("Доступные устройства", "card-title"),
            Ui.spacer(),
            Ui.button("Обновить", "refresh", this::refreshAll)));
    modelContent.getChildren().add(devicesHost);

    Label description =
        Ui.label(
            "В автоматическом режиме NeuralSoul сам выбирает разрешённые CPU/GPU и распределение памяти.",
            "tiny");
    description.setWrapText(true);

    CheckBox allowSwap = Ui.check("Разрешить swap моделей", state.allowSwap);
    allowSwap.setTooltip(new Tooltip(
        "Автоматическое размещение может убрать лёгкую вспомогательную модель из VRAM в RAM/CPU, "
            + "если это освобождает место для более тяжёлых моделей. Main LLM в swap не отправляется."));
    CheckBox allowRamOffload =
        Ui.check("Разрешить совместное использование VRAM + RAM", state.allowRamOffload);
    allowRamOffload.setTooltip(new Tooltip(
        "Если целая модель не помещается в VRAM выбранной GPU, разрешить llama.cpp автоматически "
            + "оставить часть слоёв в RAM. Если выключено — автоматическое размещение использует "
            + "только полную загрузку в VRAM либо CPU/RAM."));
    allowSwap.setOnAction(e -> commitAndPersist());
    allowRamOffload.setOnAction(e -> commitAndPersist());
    VBox permissions = new VBox(6, allowSwap, allowRamOffload);

    ToggleButton automatic = Ui.toggle(state.automatic);
    automatic.setOnAction(e -> commitAndPersist());
    ToggleButton recovery = Ui.toggle(state.forceAnswerRecovery);
    recovery.setOnAction(e -> persist.run());
    recovery.setTooltip(new Tooltip("При обрыве ответа или исчерпании лимита генерации продолжить ответ; "
        + "при переполнении контекста — суммаризировать историю и повторить запрос. "
        + "Не более двух попыток восстановления за запрос. Настройка общая для всех профилей."));
    Label recoveryDescription = Ui.label("Восстанавливать прерванные ответы без повторного запуска выполненных инструментов.", "tiny");
    recoveryDescription.setWrapText(true);
    modelContent.getChildren().add(
        Ui.card(
            "Управление моделями",
            Ui.row(
                automatic,
                Ui.label("Автоматическое размещение моделей", "body")),
            description,
            permissions,
            Ui.row(recovery, Ui.label("Принудительное восстановление ответов", "body")),
            recoveryDescription));

    // The connection editor is intentionally ABOVE the unified assignment list.
    modelContent.getChildren().add(openAiAddCard());
    assignments =
        Ui.card(
            "Размещение моделей",
            Ui.label(
                "В автоматическом режиме остаются доступны параметры и роли моделей; "
                    + "NeuralSoul блокирует только ручной выбор локального устройства и изоляцию. "
                    + "Для ChatGPT выбирается облачная модель, а не устройство.",
                "tiny"));
    modelFilter.getItems().setAll(ModelFilter.values());
    modelFilter.setValue(ModelFilter.ALL);
    modelFilter.setPrefWidth(230);
    modelFilter.setTooltip(new Tooltip("Фильтр меняет только отображение карточек, не настройки и не загрузку моделей."));
    modelFilter.valueProperty().addListener((obs, oldValue, newValue) -> applyModelFilter());
    assignments.getChildren().addAll(Ui.row(Ui.label("Тип модели", "tiny"), modelFilter), modelRows);
    modelContent.getChildren().add(assignments);


    Label warning =
        Ui.label(
            "Рычажок устройства запрещает NeuralSoul использовать его для моделей. "
                + "Отключённое устройство автоматически становится недоступным в размещении.",
            "tiny");
    warning.setWrapText(true);
    modelContent.getChildren().add(warning);

    getChildren().add(modelContent);

    disableProperty().bind(state.systemStarting.or(state.systemRunning));
    opacityProperty().bind(
        javafx.beans.binding.Bindings.when(state.systemStarting.or(state.systemRunning))
            .then(0.62).otherwise(1.0));

    state.devices.addListener((ListChangeListener<Device>) c -> rebuild());
    state.models.addListener((ListChangeListener<ModelAssignment>) c -> rebuild());
    rebuild();
  }

  private Node profileSelector() {
    HBox buttons = new HBox(6);
    buttons.setFillHeight(true);
    buttons.setMaxWidth(Double.MAX_VALUE);
    ToggleGroup group = new ToggleGroup();

    for (Profile profile : Profile.values()) {
      ToggleButton button = new ToggleButton(profile.label());
      button.setToggleGroup(group);
      button.setUserData(profile);
      button.setMinWidth(0);
      button.setPrefWidth(1);
      button.setMaxWidth(Double.MAX_VALUE);
      HBox.setHgrow(button, Priority.ALWAYS);
      if (profile == state.activeProfile.get()) button.setSelected(true);
      buttons.getChildren().add(button);
    }

    Runnable refreshStyles = () -> {
      for (Node node : buttons.getChildren()) {
        ToggleButton button = (ToggleButton) node;
        boolean active = button.isSelected();
        button.setStyle(
            "-fx-background-color:" + (active ? "-ns-tab-active" : "-ns-tab-idle") + ";"
                + "-fx-text-fill:" + (active ? "-ns-tab-text-active" : "-ns-tab-text-idle") + ";"
                + "-fx-background-radius:9;-fx-border-radius:9;"
                + "-fx-border-color:" + (active ? "-ns-tab-border-active" : "-ns-tab-border-idle") + ";"
                + "-fx-border-width:1;-fx-font-weight:600;-fx-padding:8 7;-fx-cursor:hand;");
      }
    };

    group.selectedToggleProperty().addListener((obs, oldToggle, newToggle) -> {
      if (newToggle == null) {
        if (oldToggle != null) oldToggle.setSelected(true);
        return;
      }
      Profile selected = (Profile) newToggle.getUserData();
      if (state.activeProfile.get() != selected) {
        state.activeProfile.set(selected);
        persist.run();
      }
      refreshStyles.run();
      rebuild();
    });

    state.activeProfile.addListener((obs, oldProfile, newProfile) -> {
      if (newProfile == null) return;
      for (Toggle toggle : group.getToggles()) {
        if (toggle.getUserData() == newProfile) {
          if (!toggle.isSelected()) toggle.setSelected(true);
          break;
        }
      }
      refreshStyles.run();
      rebuild();
    });

    refreshStyles.run();
    return buttons;
  }

  private void refreshAll() {
    if (!searchPage()) state.refreshHardwareDevices();
    state.refreshModelFiles();
    state.status.set(webSearch ? "Список GGUF из model/web_search обновлён"
        : "Список устройств и моделей обновлён");
    rebuild();
  }

  private void rebuild() {
    if (!searchPage()) rebuildDeviceCards();
    rebuildAssignments();
  }

  private void rebuildDeviceCards() {
    List<Node> cards = new ArrayList<>();

    for (Device d : state.devices) {
      Label name = Ui.label(d.name, "tiny");
      name.setWrapText(true);
      Label details = Ui.label(d.details, "tiny");
      details.setWrapText(true);

      ToggleButton enabled = Ui.toggle(d.enabled);
      enabled.setTooltip(new Tooltip("Разрешить NeuralSoul использовать " + d.id));
      enabled.setOnAction(e -> {
        if (!d.enabled.get()) disableDeviceInAssignments(d.id);
        // Notify cached model pages too (all model cards share the device list).
        state.devices.setAll(new ArrayList<>(state.devices));
        commitAndPersist();
      });

      VBox card =
          Ui.card(
              "",
              Ui.row(Icons.of("chip"), Ui.label(d.id, "card-title")),
              name,
              details,
              Ui.row(Ui.label("Использовать", "tiny"), Ui.spacer(), enabled));

      card.setMinWidth(0);
      card.setPrefWidth(180);
      HBox.setHgrow(card, Priority.ALWAYS);
      cards.add(card);
    }

    devicesHost.getChildren().setAll(
        new ResponsiveColumns(Math.max(1, Math.min(3, cards.size())), 600, cards.toArray(Node[]::new)));
  }

  private void rebuildAssignments() {
    if (assignments == null) return;
    reasoningSelectorRefreshers.clear();
    displayedModels.clear();
    modelRows.getChildren().clear();
    for (ModelAssignment model : state.models) {
      if (searchPage() && !model.webSearchOnly) continue;
      Node row = model.cloudModel() ? openAiAssignment(model)
          : !model.generalModel() && model.roles.isEmpty() ? unassignedModel(model) : assignment(model);
      displayedModels.put(row, model);
      modelRows.getChildren().add(row);
    }
    modelRows.getChildren().add(emptyModels);
    applyModelFilter();
  }

  private void applyModelFilter() {
    ModelFilter filter = modelFilter.getValue();
    if (filter == null || searchPage()) filter = ModelFilter.ALL;
    int shown = 0;
    for (Map.Entry<Node, ModelAssignment> entry : displayedModels.entrySet()) {
      boolean visible = filter.matches(entry.getValue());
      entry.getKey().setVisible(visible);
      entry.getKey().setManaged(visible);
      if (visible) shown++;
    }
    emptyModels.setVisible(shown == 0);
    emptyModels.setManaged(shown == 0);
  }

  private Node unassignedModel(ModelAssignment model) {
    Label name = Ui.label(model.name, "model-name");
    Label file = Ui.label(model.details, "tiny");
    file.setWrapText(true);
    HBox title = new HBox(8, Icons.of(model.icon), name);
    title.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(title, Priority.ALWAYS);
    Button add = Ui.button("Подключить", "file", () -> {
      if (model.memoryOnly) {
        model.setRole(ModelRole.MEMORY, true);
      } else {
        for (ModelAssignment other : state.models) {
          if (other.webSearchOnly && other != model) {
            other.setRole(ModelRole.WEB_SEARCH, false);
            other.enabled.set(false);
          }
        }
        model.setRole(ModelRole.WEB_SEARCH, true);
      }
      model.enabled.set(true);
      commitAndPersist();
      state.status.set("Подключена модель: " + model.name);
      rebuildAssignments();
    });
    HBox top = new HBox(10, title, add);
    top.setAlignment(Pos.CENTER_LEFT);
    VBox row = new VBox(6, top, file);
    row.getStyleClass().add("model-row");
    return row;
  }

  private void disableDeviceInAssignments(String id) {
    for (ModelAssignment model : state.models) {
      if (model.cloudModel()) continue;
      model.placement(id).set(false);
      String remaining = ModelPlacement.without(model.device.get(), id);
      if (!Objects.equals(remaining, model.device.get())) {
        List<String> enabledIds = state.devices.stream().filter(d -> d.enabled.get()).map(d -> d.id).toList();
        if (ModelPlacement.available(remaining, enabledIds)) {
          model.device.set(remaining);
          continue;
        }
        String fallback = "";
        for (Device device : state.devices) {
          if (!id.equals(device.id) && device.enabled.get()) {
            fallback = device.id;
            break;
          }
        }
        model.device.set(fallback);
      }
    }
  }

  private VBox openAiAddCard() {
    TextField alias = new TextField();
    alias.setPromptText("Название подключения (необязательно)");
    Label status = Ui.label("", "tiny"); status.setWrapText(true);
    Button add = new Button("Continue with ChatGPT", Icons.of("globe"));
    Label hint = Ui.label("Авторизация через браузер. Контекст отправляется в OpenAI. Лимиты подписки и расходование кредитов регулируются в аккаунте ChatGPT.", "tiny");
    hint.setWrapText(true);
    Button usage = Ui.button("Управление лимитами", "settings", this::openChatGptUsage);
    VBox controls = new VBox(7, alias, Ui.row(add, usage, status));
    add.setOnAction(e -> {
      String name = alias.getText().strip(); String id = UUID.randomUUID().toString();
      runOpenAiDiscovery(controls, status, () -> OpenAiConnection.discover(id), connection -> {
        String cardName = name.isBlank() ? nextOpenAiName() : name;
        state.addOpenAiModel(ModelAssignment.openAi(id, cardName, connection));
        alias.clear(); modelFilter.setValue(ModelFilter.ALL); commitAndPersist();
        state.status.set("Подключён ChatGPT: " + cardName);
        status.setText("Найдено моделей: " + connection.models().size());
      });
    });
    return Ui.card("Подключение ChatGPT", hint, controls);
  }

  private void openChatGptUsage() {
    try { java.awt.Desktop.getDesktop().browse(java.net.URI.create("https://chatgpt.com/settings/usage")); }
    catch (Exception ex) { state.status.set("Откройте https://chatgpt.com/settings/usage в браузере"); }
  }

  private String nextOpenAiName() {
    int n = 1;
    Set<String> names = new HashSet<>();
    for (ModelAssignment m : state.models) names.add(m.name);
    while (names.contains("OpenAI " + n)) n++;
    return "OpenAI " + n;
  }

  /** Discovery never blocks JavaFX and never modifies a connection on failed authentication. */
  private void runOpenAiDiscovery(Node controls, Label status,
      java.util.concurrent.Callable<OpenAiConnection> request,
      java.util.function.Consumer<OpenAiConnection> success) {
    if (state.systemRunning.get() || state.systemStarting.get()) return;
    controls.setDisable(true);
    status.setText("Получение списка моделей…");
    Task<OpenAiConnection> task = new Task<>() {
      @Override protected OpenAiConnection call() throws Exception { return request.call(); }
    };
    task.setOnSucceeded(e -> {
      controls.setDisable(false);
      if (state.systemRunning.get() || state.systemStarting.get()) {
        status.setText("Остановите систему, чтобы изменить подключение");
        return;
      }
      try { success.accept(task.getValue()); }
      catch (RuntimeException ex) { status.setText("Не удалось сохранить подключение"); }
    });
    task.setOnFailed(e -> {
      controls.setDisable(false);
      Throwable failure = task.getException();
      // The direct HTTP transport never includes response bodies or authorization headers in errors.
      String message = failure == null ? "Неизвестная ошибка" : Objects.toString(failure.getMessage(), "Ошибка подключения");
      status.setText(message);
      state.status.set("OpenAI: " + message);
    });
    Thread worker = new Thread(task, "openai-model-discovery");
    worker.setDaemon(true);
    worker.start();
  }

  private Node openAiAssignment(ModelAssignment model) {
    Label name = Ui.label(model.name, "model-name");
    Label connectionStatus = Ui.label("", "tiny");
    connectionStatus.setWrapText(true);
    ToggleButton useModel = Ui.toggle(model.enabled);
    useModel.setTooltip(new Tooltip("Использовать это облачное подключение в текущем профиле"));
    useModel.setOnAction(e -> { commitAndPersist(); refreshReasoningSelectors(); });
    ComboBox<String> choice = new ComboBox<>();
    choice.setPrefWidth(280);
    choice.setMaxWidth(280);
    choice.setMinWidth(120);
    choice.setPromptText("Выберите GPT-модель");
    choice.getItems().setAll(model.openAi.models());
    String selected = model.remoteModelId.get();
    if (selected != null && !selected.isBlank()) {
      // Preserve the configured ID, even if the provider no longer lists it. Never silently switch a billed model.
      if (!choice.getItems().contains(selected)) choice.getItems().add(0, selected);
      choice.setValue(selected);
    }
    Runnable updateStatus = () -> {
      boolean available = model.openAi.models().contains(model.remoteModelId.get());
      connectionStatus.setText("ChatGPT · " + (model.openAi.hasCredential() ? "Авторизован" : "Требуется вход")
          + " · " + model.openAi.models().size() + " моделей"
          + (available ? "" : " · Выбранная модель недоступна, обновите список или выберите другую"));
    };
    choice.setOnAction(e -> {
      String selectedId = choice.getValue();
      if (selectedId == null) return;
      model.remoteModelId.set(selectedId);
      commitAndPersist(); updateStatus.run(); refreshReasoningSelectors();
    });
    choice.setTooltip(new Tooltip("Модель из списка OpenAI API. Выбор сохраняется для текущего профиля."));
    HBox title = new HBox(8, Icons.of(model.icon), name);
    title.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(title, Priority.ALWAYS);
    HBox top = new HBox(12, title, Ui.label("Использовать", "tiny"), useModel, choice);
    top.setAlignment(Pos.CENTER_LEFT);

    FlowPane roles = new FlowPane(10, 4);
    for (ModelRole role : List.of(ModelRole.MAIN_LLM, ModelRole.CODING, ModelRole.REASONING,
        ModelRole.COMPUTER_USE, ModelRole.GENERAL)) {
      CheckBox check = new CheckBox(role.title());
      check.setSelected(model.roles.contains(role));
      check.setTooltip(new Tooltip(role.description()));
      check.selectedProperty().addListener((obs, old, enabled) -> {
        if (role == ModelRole.MAIN_LLM) {
          if (enabled) {
            model.enabled.set(true);
            state.assignMainLlm(state.activeProfile.get(), model);
            commitAndPersist(); rebuildAssignments();
          } else if (model.roles.contains(ModelRole.MAIN_LLM)) check.setSelected(true);
          return;
        }
        model.setRole(role, enabled);
        commitAndPersist(); refreshReasoningSelectors();
      });
      roles.getChildren().add(check);
    }
    Button credentials = Ui.button(model.openAi.hasCredential() ? "Повторный вход" : "Войти через ChatGPT", "settings",
        () -> editOpenAiLogin(model));
    Button refresh = new Button("Обновить модели", Icons.of("refresh"));
    refresh.setDisable(!model.openAi.hasCredential());
    Button remove = Ui.button("Удалить", "trash", () -> {
      Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
          "Удалить подключение «" + model.name + "»? Ноды, использующие его, нужно будет переназначить.",
          ButtonType.OK, ButtonType.CANCEL);
      if (getScene() != null && getScene().getWindow() != null) confirm.initOwner(getScene().getWindow());
      confirm.setHeaderText("Удаление облачной модели");
      if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
        state.removeOpenAiModel(model); commitAndPersist();
        Thread logout = new Thread(() -> { try { model.openAi.signOut(); } catch (Exception ex) { javafx.application.Platform.runLater(() -> state.status.set("Не удалось подтвердить отзыв сессии. Проверьте доступ приложения в настройках ChatGPT.")); } }, "chatgpt-signout"); logout.setDaemon(true); logout.start();
      }
    });
    HBox actions = Ui.row(credentials, refresh, Ui.button("Лимиты и кредиты", "settings", this::openChatGptUsage), Ui.spacer(), remove);
    refresh.setOnAction(e -> runOpenAiDiscovery(actions, connectionStatus, model.openAi::refresh,
        connection -> applyOpenAiRefresh(model, connection)));
    VBox card = new VBox(7, top, connectionStatus, Ui.label("Роли модели", "tiny"), roles, actions);
    card.getStyleClass().add("model-row");
    updateStatus.run();
    return card;
  }

  private void applyOpenAiRefresh(ModelAssignment model, OpenAiConnection connection) {
    if (!state.models.contains(model)) return;
    model.openAi.updateFrom(connection);
    // Keep all profile selections unless a profile has never selected a model.
    if (model.remoteModelId.get().isBlank()) model.remoteModelId.set(connection.models().get(0));
    commitAndPersist(); rebuildAssignments();
    state.status.set("Список моделей OpenAI обновлён: " + model.name);
  }

  private void editOpenAiLogin(ModelAssignment model) {
    Dialog<ButtonType> dialog = new Dialog<>(); dialog.setTitle("ChatGPT · " + model.name);
    if (getScene() != null && getScene().getWindow() != null) dialog.initOwner(getScene().getWindow());
    if (getScene() != null) dialog.getDialogPane().getStylesheets().setAll(getScene().getStylesheets());
    Label status = Ui.label("", "tiny"); status.setWrapText(true);
    Button login = new Button("Continue with ChatGPT", Icons.of("globe"));
    VBox controls = new VBox(8, login, status); controls.setPadding(new Insets(10)); controls.setPrefWidth(450);
    dialog.getDialogPane().setContent(controls); dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
    login.setOnAction(e -> runOpenAiDiscovery(controls, status, model.openAi::signIn, connection -> {
      applyOpenAiRefresh(model, connection); dialog.close();
    }));
    dialog.showAndWait();
  }

  private Node assignment(ModelAssignment model) {
    Label name = Ui.label(model.name, "model-name");
    Label details = Ui.label(model.details, "tiny");
    ToggleButton useModel = Ui.toggle(model.enabled);
    useModel.setTooltip(new Tooltip("Загружать и использовать эту модель при запуске системы"));
    useModel.setOnAction(e -> {
      commitAndPersist();
      refreshReasoningSelectors();
    });

    ComboBox<String> placement = new ComboBox<>();
    Map<String, String> labels = new LinkedHashMap<>();
    List<String> cudaIds = new ArrayList<>();
    for (Device d : state.devices) if (d.enabled.get()) {
      placement.getItems().add(d.id);
      labels.put(d.id, d.name);
      if (d.id.startsWith("GPU ") && d.name.toLowerCase(Locale.ROOT).contains("nvidia")) cudaIds.add(d.id);
    }
    boolean cpuEnabled = labels.containsKey("CPU");
    for (String choice : ModelPlacement.combinedChoices(cudaIds, cpuEnabled)) {
      placement.getItems().add(choice);
      labels.put(choice, choice.replace("RAM", "ОЗУ"));
    }
    placement.setConverter(new StringConverter<>() {
      @Override public String toString(String id) { return id == null ? "" : labels.getOrDefault(id, id); }
      @Override public String fromString(String value) { return null; }
    });

    String selectedDevice = model.device.get();
    if (!placement.getItems().contains(selectedDevice)) {
      selectedDevice = placement.getItems().isEmpty() ? "" : placement.getItems().get(0);
      model.device.set(selectedDevice);
    }
    placement.setValue(selectedDevice.isEmpty() ? null : selectedDevice);
    placement.setOnAction(e -> {
      String newDevice = placement.getValue();
      if (newDevice != null && !Objects.equals(model.device.get(), newDevice)) model.device.set(newDevice);
      commitAndPersist();
    });
    placement.setPrefWidth(280);
    placement.disableProperty().bind(state.automatic);
    placement.setTooltip(new Tooltip(
        "GPU + GPU — разделение слоёв между выбранными GPU. GPU + ОЗУ — автоматическая выгрузка "
            + "непоместившихся весов в RAM. Комбинированный режим изолирует выбранные GPU. "
            + "В автоматическом режиме устройство выбирает NeuralSoul."));

    HBox title = new HBox(8, Icons.of(model.icon), name);
    title.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(title, Priority.ALWAYS);

    HBox top = new HBox(12, title, Ui.label("Использовать", "tiny"), useModel, placement);
    top.setAlignment(Pos.CENTER_LEFT);

    GridPane llamaParams = new GridPane();
    llamaParams.setHgap(8);
    llamaParams.setVgap(6);
    llamaParams.add(Ui.label("llama.cpp параметры модели", "tiny"), 0, 0, 4, 1);

    Spinner<Integer> ctxSize = intSpinner(model.ctxSize, 256, 262144, 256, this::commitAndPersist);
    Spinner<Integer> maxOutputTokens = intSpinner(model.maxOutputTokens, 64, 131072, 64, this::commitAndPersist);
    maxOutputTokens.setTooltip(new Tooltip("Максимум токенов, которые эта модель может сгенерировать за один запрос. Это не --ctx-size."));
    Spinner<Integer> parallel = intSpinner(model.parallel, 1, 16, 1, this::commitAndPersist);
    Spinner<Integer> batchSize = intSpinner(model.batchSize, 32, 8192, 32, this::commitAndPersist);
    Spinner<Integer> ubatchSize = intSpinner(model.ubatchSize, 32, 8192, 32, this::commitAndPersist);
    ComboBox<String> cacheK = cacheTypeBox(model.cacheTypeK, this::commitAndPersist);
    ComboBox<String> cacheV = cacheTypeBox(model.cacheTypeV, this::commitAndPersist);
    ComboBox<String> flashAttention = new ComboBox<>();
    flashAttention.getItems().addAll("Auto", "ON", "OFF");
    String flashMode = FlashAttention.normalize(model.flashAttention.get());
    flashAttention.setValue(switch (flashMode) { case "on" -> "ON"; case "off" -> "OFF"; default -> "Auto"; });
    flashAttention.setPrefWidth(110);
    flashAttention.setTooltip(new Tooltip("Auto — стандартное поведение llama.cpp; ON / OFF — принудительное включение / отключение Flash Attention. При OFF для V-кэша используйте f16."));
    flashAttention.valueProperty().addListener((obs, oldValue, newValue) -> {
      if (newValue == null) return;
      String mode = FlashAttention.normalize(newValue);
      if (!Objects.equals(model.flashAttention.get(), mode)) {
        model.flashAttention.set(mode);
        commitAndPersist();
      }
    });
    ComboBox<String> isolation = new ComboBox<>();
    isolation.getItems().addAll("Нет", "По устройству");
    if (!isolation.getItems().contains(model.isolation.get())) model.isolation.set("Нет");
    if (ModelPlacement.combined(model.device.get())) model.isolation.set("По устройству");
    isolation.setValue(model.isolation.get());
    placement.valueProperty().addListener((obs, oldValue, newValue) -> {
      if (ModelPlacement.combined(newValue)) isolation.setValue("По устройству");
    });
    isolation.valueProperty().addListener((obs, oldValue, newValue) -> {
      if (newValue != null && !Objects.equals(model.isolation.get(), newValue)) {
        model.isolation.set(newValue);
        commitAndPersist();
      }
    });
    isolation.setPrefWidth(150);
    isolation.disableProperty().bind(state.automatic.or(javafx.beans.binding.Bindings.createBooleanBinding(
        () -> ModelPlacement.combined(model.device.get()), model.device)));
    isolation.setTooltip(new Tooltip(
        "Нет — llama.cpp видит все устройства. По устройству — процесс видит только выбранную GPU. "
            + "Для комбинированного режима изоляция обязательна. В автоматическом режиме изоляцией управляет NeuralSoul."));

    llamaParams.add(Ui.label("--ctx-size", "tiny"), 0, 1); llamaParams.add(ctxSize, 1, 1);
    llamaParams.add(Ui.label("--parallel", "tiny"), 2, 1); llamaParams.add(parallel, 3, 1);
    llamaParams.add(Ui.label("--batch-size", "tiny"), 0, 2); llamaParams.add(batchSize, 1, 2);
    llamaParams.add(Ui.label("--ubatch-size", "tiny"), 2, 2); llamaParams.add(ubatchSize, 3, 2);
    llamaParams.add(Ui.label("--cache-type-k", "tiny"), 0, 3); llamaParams.add(cacheK, 1, 3);
    llamaParams.add(Ui.label("--cache-type-v", "tiny"), 2, 3); llamaParams.add(cacheV, 3, 3);
    llamaParams.add(Ui.label("Flash Attention", "tiny"), 2, 4);
    llamaParams.add(flashAttention, 3, 4);
    if (!model.memoryOnly) {
      Label maxTokensLabel = Ui.label("Max output tokens", "tiny");
      maxTokensLabel.setTooltip(new Tooltip("Параметр max_tokens OpenAI-compatible API для этой модели."));
      llamaParams.add(maxTokensLabel, 0, 4);
      llamaParams.add(maxOutputTokens, 1, 4);
    }

    TextArea extraArgs = new TextArea(model.extraLaunchArgs.get());
    extraArgs.setPromptText("--cache-reuse 0 --cache-ram 0");
    extraArgs.setPrefRowCount(2);
    extraArgs.setWrapText(true);
    extraArgs.setMaxWidth(Double.MAX_VALUE);
    extraArgs.setTooltip(new Tooltip("Дополнительные аргументы llama.cpp, передаваемые после стандартных. Кавычки для путей с пробелами. Применяются после перезапуска модели."));
    extraArgs.textProperty().addListener((obs, oldValue, newValue) -> {
      if (!Objects.equals(model.extraLaunchArgs.get(), newValue)) {
        model.extraLaunchArgs.set(newValue);
        commitAndPersist();
      }
    });
    VBox extraArgsBox = new VBox(4, Ui.label("Дополнительные аргументы запуска llama.cpp", "tiny"), extraArgs);

    HBox isolationRow = new HBox(10, Ui.label("Изоляция модели:", "tiny"), isolation);
    isolationRow.setAlignment(Pos.CENTER_LEFT);

    VBox roleBox = new VBox(4);
    roleBox.getChildren().add(Ui.label(model.memoryOnly ? "Функции поисковой модели" : model.webSearchOnly ? "Роль интернет-поиска" : "Роли модели", "tiny"));
    FlowPane roles = new FlowPane(10, 4);
    VBox webReasoningBox = model.webSearchOnly ? webReasoningSelector(model) : null;
    if (webReasoningBox != null) {
      boolean webRoleInitiallyEnabled = model.roles.contains(ModelRole.WEB_SEARCH);
      webReasoningBox.setVisible(webRoleInitiallyEnabled);
      webReasoningBox.setManaged(webRoleInitiallyEnabled);
    }

    for (ModelRole role : ModelRole.values()) {
      if (role == ModelRole.FILE_SEARCH) continue; // Built-in Java tools; no model assignment.
      boolean memoryRole = role == ModelRole.MEMORY;
      if (model.memoryOnly && !memoryRole) continue;
      if (model.webSearchOnly && role != ModelRole.WEB_SEARCH) continue;
      if (model.generalModel() && (memoryRole || role == ModelRole.WEB_SEARCH)) continue;
      CheckBox check = new CheckBox(role.title());
      check.setSelected(model.roles.contains(role));
      check.setTooltip(new Tooltip(role.description()));
      check.selectedProperty().addListener((obs, old, enabled) -> {
        if (role == ModelRole.MAIN_LLM) {
          // MAIN_LLM is exclusive and profile-owned. Move it atomically in ProfileState instead
          // of mutating only the live model sets (which are merely the active-profile projection).
          if (enabled) {
            state.assignMainLlm(state.activeProfile.get(), model);
            commitAndPersist();
            rebuildAssignments();
          } else if (model.roles.contains(ModelRole.MAIN_LLM)) {
            // A running profile must always have one Main LLM. To move it, select Main LLM on
            // another model; assignMainLlm() will clear the previous one.
            check.setSelected(true);
          }
          return;
        }

        if (model.webSearchOnly && enabled) {
          for (ModelAssignment other : state.models) {
            if (other.webSearchOnly && other != model) {
              other.setRole(ModelRole.WEB_SEARCH, false);
              other.enabled.set(false);
            }
          }
          model.enabled.set(true);
        }
        model.setRole(role, enabled);
        if (!model.generalModel() && model.roles.isEmpty()) {
          // An unassigned file must not be loaded in the background.
          model.enabled.set(false);
          commitAndPersist();
          rebuildAssignments();
          return;
        }
        if (role == ModelRole.WEB_SEARCH && webReasoningBox != null) {
          webReasoningBox.setVisible(enabled);
          webReasoningBox.setManaged(enabled);
        }
        commitAndPersist();
        if (role == ModelRole.REASONING || role == ModelRole.WEB_SEARCH) {
          refreshReasoningSelectors();
        }
        if (model.webSearchOnly && enabled) rebuildAssignments();
      });
      roles.getChildren().add(check);
    }
    roleBox.getChildren().add(roles);
    if (webReasoningBox != null) roleBox.getChildren().add(webReasoningBox);

    // Advanced llama.cpp settings and model roles take a lot of vertical space.
    // Keep them collapsed by default and reveal them only when the user asks for them.
    VBox advancedContent = new VBox(6, llamaParams, extraArgsBox, isolationRow, roleBox);
    advancedContent.setVisible(false);
    advancedContent.setManaged(false);

    ToggleButton advancedToggle = new ToggleButton("Параметры модели  ▸");
    advancedToggle.setSelected(false);
    advancedToggle.setFocusTraversable(false);
    advancedToggle.setTooltip(new Tooltip("Показать параметры llama.cpp и роли модели"));
    advancedToggle.setStyle(
        "-fx-background-color: transparent;"
            + "-fx-text-fill: #aebbd0;"
            + "-fx-padding: 4 12 4 12;"
            + "-fx-cursor: hand;"
            + "-fx-font-size: 11px;");
    advancedToggle.selectedProperty().addListener((obs, wasOpen, isOpen) -> {
      advancedContent.setVisible(isOpen);
      advancedContent.setManaged(isOpen);
      advancedToggle.setText(isOpen ? "Параметры модели  ▾" : "Параметры модели  ▸");
    });

    VBox card = new VBox(6, top, details, advancedToggle, advancedContent);
    card.getStyleClass().add("model-row");
    return card;
  }

  private VBox webReasoningSelector(ModelAssignment webModel) {
    Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    ComboBox<ReasoningChoice> box = new ComboBox<>();
    box.setPrefWidth(360);

    // The list is intentionally live. A user can tick/untick the Reasoning role on another
    // model while this Web Search card is already on screen; rebuilding the whole Models page
    // would collapse every advanced section and used to leave this ComboBox stale.
    Runnable refreshChoices = () -> refreshReasoningChoices(box, webModel, profile);
    reasoningSelectorRefreshers.add(refreshChoices);

    box.setConverter(new StringConverter<>() {
      @Override public String toString(ReasoningChoice choice) { return choice == null ? "" : choice.label(); }
      @Override public ReasoningChoice fromString(String value) { return null; }
    });

    refreshChoices.run();

    box.valueProperty().addListener((obs, oldValue, newValue) -> {
      if (newValue == null) return;
      String current = state.webReasoningModelValue(profile, webModel.fileName);
      if (!Objects.equals(current, newValue.key())) {
        state.webReasoningModel(profile, webModel.fileName).set(newValue.key());
        commitAndPersist();
      }
    });

    Label hint = Ui.label(
        "В списке доступны Main LLM и включённые модели с ролью Reasoning. "
            + "Main LLM не загружается второй раз; отдельная Reasoning-модель запускается как зависимость Web Search.",
        "tiny");
    hint.setWrapText(true);
    HBox row = new HBox(10, Ui.label("Reasoning для Web Search:", "tiny"), box);
    row.setAlignment(Pos.CENTER_LEFT);
    VBox container = new VBox(4, row, hint);
    container.setPadding(new Insets(4, 0, 0, 14));
    return container;
  }

  private void refreshReasoningChoices(
      ComboBox<ReasoningChoice> box, ModelAssignment webModel, Profile profile) {
    if (box == null || webModel == null) return;

    String selectedKey = state.webReasoningModelValue(profile, webModel.fileName).replace('\\', '/');
    List<ReasoningChoice> choices = new ArrayList<>();

    String mainName = state.models.stream()
        .filter(ModelAssignment::generalModel)
        .filter(m -> state.modelProfileConfig(profile, m).enabled())
        .filter(m -> state.modelProfileConfig(profile, m).roles().contains(ModelRole.MAIN_LLM))
        .map(m -> m.name)
        .findFirst().orElse("текущая");
    choices.add(new ReasoningChoice(ProfileState.MAIN_LLM_REASONING, "Main LLM — " + mainName));

    for (ModelAssignment candidate : state.models) {
      if (!candidate.generalModel() || candidate == webModel) continue;
      ModelAssignment.ProfileConfig cfg = state.modelProfileConfig(profile, candidate);
      if (!cfg.enabled()) continue;
      if (cfg.roles().contains(ModelRole.MAIN_LLM)) continue;
      if (!cfg.roles().contains(ModelRole.REASONING)) continue;
      choices.add(new ReasoningChoice(candidate.fileName.replace('\\', '/'), candidate.name));
    }

    ReasoningChoice selected = choices.stream()
        .filter(choice -> choice.key().equals(selectedKey))
        .findFirst().orElse(choices.get(0));

    box.getItems().setAll(choices);
    box.setValue(selected);

    // If the selected model was disabled or lost the Reasoning role, immediately fall back to
    // Main LLM so the persisted configuration can never point at an invalid hidden candidate.
    if (!selected.key().equals(selectedKey)) {
      state.webReasoningModel(profile, webModel.fileName).set(selected.key());
      persist.run();
    }
  }

  private void refreshReasoningSelectors() {
    // Copy the list because a future UI refresh may replace selector nodes while an event is firing.
    for (Runnable refresher : List.copyOf(reasoningSelectorRefreshers)) refresher.run();
  }

  private record ReasoningChoice(String key, String label) {}

  /**
   * Commits the live Models editor into the active profile immediately.
   * This is intentionally user-action driven: rebuilding/applying another profile must not
   * overwrite the profile that is being loaded.
   */
  private void commitAndPersist() {
    Profile profile = state.activeProfile.get();
    if (profile != null) state.snapshotActiveProfile(profile);
    persist.run();
  }

  private Spinner<Integer> intSpinner(
      IntegerProperty property, int min, int max, int step, Runnable onChange) {
    Spinner<Integer> spinner = new Spinner<>(min, max, Math.max(min, Math.min(max, property.get())), step);
    spinner.setEditable(true);
    spinner.setPrefWidth(110);
    spinner.getValueFactory().valueProperty().addListener((obs, oldValue, newValue) -> {
      if (newValue != null && property.get() != newValue) {
        property.set(newValue);
        onChange.run();
      }
    });
    // Editable spinners must persist typed values even when the user clicks Start
    // without pressing Enter. Invalid text is reverted to the last valid value.
    Runnable commit = () -> {
      try {
        int parsed = Integer.parseInt(spinner.getEditor().getText().trim());
        spinner.getValueFactory().setValue(Math.max(min, Math.min(max, parsed)));
      } catch (NumberFormatException ignored) {
        // Keep the last saved numeric value.
      }
      spinner.getEditor().setText(Integer.toString(spinner.getValue()));
    };
    spinner.getEditor().setOnAction(e -> commit.run());
    spinner.getEditor().focusedProperty().addListener((obs, old, focused) -> {
      if (!focused) commit.run();
    });
    return spinner;
  }

  private ComboBox<String> cacheTypeBox(StringProperty property, Runnable onChange) {
    ComboBox<String> box = new ComboBox<>();
    box.getItems().addAll("f32", "f16", "q8_0", "q4_0", "q4_1", "iq4_nl");
    if (!box.getItems().contains(property.get())) box.getItems().add(property.get());
    box.setValue(property.get());
    box.valueProperty().addListener((obs, oldValue, newValue) -> {
      if (newValue != null && !Objects.equals(property.get(), newValue)) {
        property.set(newValue);
        onChange.run();
      }
    });
    box.setPrefWidth(110);
    return box;
  }

  private Node limit(String title, DoubleProperty property, int min, int max, String unit) {
    Label l = Ui.label(title, "tiny");
    l.setPrefWidth(200);
    l.setMinWidth(110);
    l.setWrapText(true);

    Slider slider = new Slider(min, max, property.get());
    slider.setBlockIncrement(1);
    slider.setMajorTickUnit(1);
    slider.setMinorTickCount(0);
    slider.setSnapToTicks(true);
    slider.valueProperty().bindBidirectional(property);
    slider.setMinWidth(80);
    HBox.setHgrow(slider, Priority.ALWAYS);

    Label value = Ui.label("", "tiny");
    value.textProperty().bind(property.asString("%.0f / " + max + " " + unit));
    value.setPrefWidth(85);
    return Ui.row(l, slider, value);
  }
}
