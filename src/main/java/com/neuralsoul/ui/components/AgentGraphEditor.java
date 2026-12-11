package com.neuralsoul.ui.components;

import com.neuralsoul.model.*;
import java.util.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.scene.Cursor;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.input.MouseButton;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;

/** Visual editor for profile-specific directed agent routes. */
public final class AgentGraphEditor extends BorderPane {
  private static final double GRID_MINOR = 28;
  private static final double GRID_MAJOR = GRID_MINOR * 4;
  private static final double EDGE_PICK_RADIUS = 11;

  private final AppState state;
  private final Runnable save;
  private final Canvas canvas = new Canvas(760, 430);
  private final Pane diagram = new Pane();
  private final Map<String, GraphCard> cards = new LinkedHashMap<>();
  private final List<EdgeHit> edgeHits = new ArrayList<>();
  private final ListView<AgentGraph.Edge> edgeList = new ListView<>();
  private ContextMenu openMenu;
  private final ToggleButton hand = new ToggleButton();
  private final ToggleButton link = new ToggleButton();
  private final HBox toolbar = new HBox(6, link, hand);
  private GraphCard pending;
  private double zoom = 1.0;
  private double panX, panY, pressX, pressY, originX, originY;
  private boolean panning, dragged;
  private AgentGraph graph;
  private List<AgentGraph.Node> nodes = List.of();
  private AgentGraph.Edge selected;
  private final Button create = new Button();
  private void editNode(AgentGraph.Node node) {
    AgentGraph.Node saved = graph.customNodes().get(node.id());
    nodeDialog(saved == null ? node : new AgentGraph.Node(node.id(), saved.label(), node.modelKey(), node.role(), node.kind(), saved.description(), saved.instruction()));
  }
  private void nodeDialog(AgentGraph.Node existing) {
    if (graph == null || (state.systemRunning.get() || state.systemStarting.get())) return;
    Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    boolean system = existing != null && !existing.id().startsWith("CUSTOM:");
    boolean fixed = system && (existing.kind() == AgentGraph.Node.Kind.MAIN || existing.kind() == AgentGraph.Node.Kind.WEB_SEARCH || existing.kind() == AgentGraph.Node.Kind.MEMORY || existing.id().equals(AgentGraph.reasoningId()));
    Dialog<ButtonType> dialog = new Dialog<>();
    styleDialog(dialog, existing == null ? "Создание ноды" : "Редактирование ноды", "");
    String originalName = existing == null ? "" : graph.names().getOrDefault(existing.id(), existing.label().split(" · ", 2)[0]);
    ToggleButton enabled = Ui.toggle(new javafx.beans.property.SimpleBooleanProperty(true));
    enabled.setAccessibleText("Нода включена");
    boolean originalEnabled = existing == null || graph.isActive(existing.id());
    enabled.setSelected(originalEnabled);
    TextField name = new TextField(originalName);
    name.setPromptText("Введите название...");
    ComboBox<String> role = new ComboBox<>();
    Map<String, ModelRole> roles = new LinkedHashMap<>();
    for (ModelRole r : List.of(ModelRole.GENERAL, ModelRole.WEB_SEARCH, ModelRole.CODING,
        ModelRole.REASONING, ModelRole.COMPUTER_USE)) roles.put(r.title(), r);
    if (fixed) roles.put(existing.role().title(), existing.role());
    role.getItems().addAll(roles.keySet()); role.getItems().addAll("File Tools", "Command Tools", "Vision");
    role.setDisable(fixed);
    ComboBox<ModelAssignment> model = new ComboBox<>();
    model.setConverter(new javafx.util.StringConverter<>() {
      public String toString(ModelAssignment m) { return m == null ? "" : m.displayName(); }
      public ModelAssignment fromString(String text) { return null; }
    });
    Runnable refreshModels = () -> {
      ModelAssignment previous = model.getValue();
      String choice = role.getValue();
      model.getItems().setAll(state.models.stream().filter(m -> {
        // Model folders/categories only organize the Models page. They must not prevent a
        // custom graph node from receiving the purpose selected by the user.
        if (fixed && existing.kind() == AgentGraph.Node.Kind.WEB_SEARCH) return m.webSearchOnly;
        if (fixed && existing.kind() == AgentGraph.Node.Kind.MEMORY) return m.memoryOnly;
        if (ModelRole.GENERAL.title().equals(choice) || ModelRole.WEB_SEARCH.title().equals(choice)) return true;
        return roles.containsKey(choice) && m.generalModel();
      }).toList());
      model.setValue(model.getItems().contains(previous) ? previous : null);
    };
    model.setPromptText("Выберите модель");
    TextArea description = new TextArea(existing == null ? "" : existing.description());
    description.setPromptText("За что отвечает эта нода..."); description.setPrefRowCount(2); description.setWrapText(true);
    TextArea instruction = new TextArea(existing == null ? "" : existing.instruction());
    instruction.setPromptText("Инструкция для этой ноды..."); instruction.setPrefRowCount(4); instruction.setWrapText(true);
    ButtonType apply = new ButtonType(existing == null ? "Создать ноду" : "Сохранить", ButtonBar.ButtonData.OK_DONE);
    ButtonType reset = new ButtonType("Сбросить", ButtonBar.ButtonData.LEFT);
    ButtonType cancel = new ButtonType("Отмена", ButtonBar.ButtonData.CANCEL_CLOSE);
    dialog.getDialogPane().getButtonTypes().addAll(reset, apply, cancel);
    javafx.scene.Node ok = dialog.getDialogPane().lookupButton(apply);
    Runnable validate = () -> {
      boolean skill = !roles.containsKey(role.getValue());
      model.setDisable(skill);
      instruction.setDisable(skill);
      ok.setDisable(name.getText().isBlank() || role.getValue() == null || (!skill && enabled.isSelected() && model.getValue() == null && existing == null));
    };
    role.valueProperty().addListener((o,a,b) -> { refreshModels.run(); validate.run(); });
    name.textProperty().addListener((o,a,b) -> validate.run());
    model.valueProperty().addListener((o,a,b) -> validate.run());
    enabled.selectedProperty().addListener((o,a,b) -> validate.run());
    Runnable restore = () -> {
      enabled.setSelected(originalEnabled);
      name.setText(originalName);
      role.setValue(existing == null ? ModelRole.GENERAL.title() : purpose(existing));
      refreshModels.run();
      model.setValue(null);
      if (existing != null) model.getItems().stream().filter(m -> m.fileName.equals(existing.modelKey())).findFirst().ifPresent(model::setValue);
      description.setText(existing == null ? "" : existing.description());
      instruction.setText(existing == null ? "" : existing.instruction());
      validate.run();
    };
    restore.run();
    dialog.getDialogPane().lookupButton(reset).addEventFilter(javafx.event.ActionEvent.ACTION, e -> { e.consume(); restore.run(); });
    name.setMaxWidth(Double.MAX_VALUE); role.setMaxWidth(Double.MAX_VALUE); model.setMaxWidth(Double.MAX_VALUE);
    HBox enabledRow = new HBox(10, Ui.label("Нода включена", "body"), enabled);
    enabledRow.setAlignment(Pos.CENTER_LEFT);
    VBox content = new VBox(9, enabledRow, Ui.label("Название ноды", "tiny"), name, Ui.label("Предназначение", "tiny"), role, Ui.label("Модель", "tiny"), model,
        Ui.label("Описание ноды", "tiny"), description, Ui.label("Индивидуальный промпт / инструкция", "tiny"), instruction);
    content.setPadding(new Insets(12)); content.setPrefWidth(570);
    dialog.getDialogPane().setContent(content);
    styleNodeControls(content.getChildren());
    styleNodeButtons(dialog.getDialogPane()); validate.run();
    dialog.setOnShown(e -> {
      dialog.getDialogPane().applyCss();
      javafx.scene.Node footer = dialog.getDialogPane().lookup(".button-bar");
      if (footer instanceof ButtonBar buttons) buttons.setButtonOrder("L+OC");
      content.applyCss();
      for (TextArea area : List.of(description, instruction)) {
        javafx.scene.Node inner = area.lookup(".content");
        if (inner != null) inner.setStyle("-fx-background-color:#1c2739;-fx-background-radius:4;");
      }
    });
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != apply || (state.systemRunning.get() || state.systemStarting.get())) return;
    String choice = role.getValue();
    AgentGraph.Node.Kind kind = fixed ? existing.kind() : choice.equals("File Tools") ? AgentGraph.Node.Kind.FILE_TOOLS : choice.equals("Command Tools") ? AgentGraph.Node.Kind.COMMAND_TOOLS : choice.equals("Vision") ? AgentGraph.Node.Kind.VISION : AgentGraph.Node.Kind.MODEL_AGENT;
    ModelRole selectedRole = roles.getOrDefault(choice, choice.equals("Vision") ? ModelRole.GENERAL : ModelRole.FILE_SEARCH);
    String id = existing == null ? "CUSTOM:" + UUID.randomUUID() : existing.id();
    String key = roles.containsKey(choice) ? (model.getValue() != null ? model.getValue().fileName : existing == null ? "" : existing.modelKey()) : "";
    if (fixed && model.getValue() != null && !Objects.equals(key, existing.modelKey())) {
      ModelAssignment selectedModel = model.getValue();
      if (existing.kind() == AgentGraph.Node.Kind.MAIN) {
        state.assignMainLlm(profile, selectedModel);
      } else if (existing.kind() == AgentGraph.Node.Kind.WEB_SEARCH || existing.kind() == AgentGraph.Node.Kind.MEMORY) {
        for (ModelAssignment candidate : state.models) {
          if (existing.kind() == AgentGraph.Node.Kind.WEB_SEARCH ? candidate.webSearchOnly : candidate.memoryOnly) {
            candidate.setRole(selectedRole, candidate == selectedModel);
            if (candidate != selectedModel) candidate.enabled.set(false);
          }
        }
        if (existing.kind() == AgentGraph.Node.Kind.WEB_SEARCH && !existing.modelKey().isBlank()) {
          state.webReasoningModel(profile, key).set(state.webReasoningModelValue(profile, existing.modelKey()));
        }
      } else if (id.equals(AgentGraph.reasoningId())) {
        ModelAssignment web = AgentTopology.webModel(state, profile);
        if (!selectedModel.roles.contains(ModelRole.MAIN_LLM)) selectedModel.setRole(ModelRole.REASONING, true);
        if (web != null) state.webReasoningModel(profile, web.fileName).set(
            selectedModel.roles.contains(ModelRole.MAIN_LLM) ? ProfileState.MAIN_LLM_REASONING : key);
      }
      state.snapshotActiveProfile(profile);
    }
    graph.name(id, null);
    graph.putCustomNode(new AgentGraph.Node(id, name.getText().trim(), key, selectedRole, kind, description.getText(), roles.containsKey(choice) ? instruction.getText() : ""));
    graph.setNodeEnabled(id, enabled.isSelected());
    if (existing == null) {
      double x = 20, y = 65;
      while (occupied(x,y)) { y += 76; if (y > Math.max(430,diagram.getHeight()-70)) { y = 65; x += 195; } }
      graph.position(id,x,y);
    }
    save.run(); reload();
  }
  private void deleteNode(AgentGraph.Node node) {
    if ((state.systemRunning.get() || state.systemStarting.get())) return;
    Dialog<ButtonType> dialog = new Dialog<>();
    styleDialog(dialog, "Удаление ноды", node.label());
    Label message = new Label("Нода и все её связи будут удалены из текущей схемы. Модель и её файлы останутся на диске.");
    message.setWrapText(true); message.setPrefWidth(370); message.setStyle("-fx-text-fill:#c5cde0;-fx-padding:12;");
    dialog.getDialogPane().setContent(message);
    ButtonType remove = new ButtonType("Удалить", ButtonBar.ButtonData.OK_DONE);
    dialog.getDialogPane().getButtonTypes().addAll(remove, ButtonType.CANCEL);
    styleNodeButtons(dialog.getDialogPane());
    dialog.getDialogPane().lookupButton(remove).setStyle("-fx-background-color:#843e4b;-fx-text-fill:white;-fx-background-radius:5;-fx-padding:7 16;");
    if (dialog.showAndWait().orElse(ButtonType.CANCEL) != remove || (state.systemRunning.get() || state.systemStarting.get())) return;
    graph.deleteNode(node.id()); save.run(); reload();
  }
  private boolean occupied(double x, double y) {
    return cards.values().stream().anyMatch(c -> Math.abs(c.getLayoutX()-x)<184 && Math.abs(c.getLayoutY()-y)<70);
  }
  private static String purpose(AgentGraph.Node node) {
    return node.kind() == AgentGraph.Node.Kind.VISION ? "Vision" : node.kind() == AgentGraph.Node.Kind.COMMAND_TOOLS ? "Command Tools" : node.kind() == AgentGraph.Node.Kind.FILE_TOOLS ? "File Tools" : node.role().title();
  }
  private final Label warning = new Label();
  private Set<String> invalidRoutes = Set.of();
  public Label warningBanner() { return warning; }
  private void validateGraph() {
    if (graph == null) return;
    List<AgentGraphValidator.Issue> issues = new ArrayList<>(AgentGraphValidator.validate(graph.snapshot(nodes), true));
    Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    for (String error : AgentTopology.invalidNodes(state,profile)) issues.add(new AgentGraphValidator.Issue(true,error,Set.of()));
    Set<String> keys = new HashSet<>();
    issues.stream().filter(AgentGraphValidator.Issue::critical).forEach(i -> keys.addAll(i.routes()));
    invalidRoutes = keys;
    boolean critical = issues.stream().anyMatch(AgentGraphValidator.Issue::critical);
    warning.setText(issues.stream().map(i -> (i.critical() ? "Warning: " : "Предупреждение: ") + i.message()).reduce((a,b) -> a + "\n" + b).orElse(""));
    warning.setStyle("-fx-background-color:" + (critical ? "#a9232d" : "#705022") + ";-fx-text-fill:white;-fx-background-radius:5;-fx-padding:12;");
    warning.setVisible(!issues.isEmpty());
    warning.setManaged(!issues.isEmpty());
  }

  public AgentGraphEditor(AppState state, Runnable save) {
    this.state = Objects.requireNonNull(state);
    this.save = save == null ? () -> {} : save;
    setMinWidth(0);
    warning.setWrapText(true);
    warning.setMaxWidth(Double.MAX_VALUE);

    diagram.setMinSize(240, 240);
    diagram.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
    canvas.setManaged(false);
    setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
    diagram.setPrefSize(760, 560);
    diagram.getStyleClass().add("card");
    canvas.widthProperty().bind(diagram.widthProperty());
    canvas.heightProperty().bind(diagram.heightProperty());
    canvas.widthProperty().addListener((o, a, b) -> draw());
    canvas.heightProperty().addListener((o, a, b) -> draw());
    Rectangle clip = new Rectangle();
    clip.widthProperty().bind(diagram.widthProperty());
    clip.heightProperty().bind(diagram.heightProperty());
    diagram.setClip(clip);
    ToggleGroup tools = new ToggleGroup();
    hand.setToggleGroup(tools); link.setToggleGroup(tools);
    hand.setGraphic(toolIcon("M 5 11 L 5 5 Q 7 2 8 5 L 8 10 L 8 2 Q 10 0 11 2 L 11 10 L 11 4 Q 13 2 14 4 L 14 11 L 14 7 Q 16 5 17 7 L 17 14 Q 17 20 11 20 Q 6 20 3 14 L 1 11 Q 2 9 5 11 Z"));
    link.setGraphic(toolIcon("M 2 18 L 18 2 M 8 2 L 18 2 L 18 12"));
    hand.setTooltip(new Tooltip("Рука: перемещение карты и блоков"));
    link.setTooltip(new Tooltip("Стрелка: выберите отправителя, затем получателя"));
    hand.setSelected(true);
    tools.selectedToggleProperty().addListener((o,a,b) -> {
      if (b == null) { if (a != null) a.setSelected(true); return; }
      clearPending();
      canvas.setCursor(link.isSelected() ? Cursor.CROSSHAIR : Cursor.OPEN_HAND);
      cards.values().forEach(c -> c.setCursor(link.isSelected() ? Cursor.CROSSHAIR : Cursor.OPEN_HAND));
    });
    toolbar.setManaged(false); toolbar.resize(140, 38); toolbar.relocate(10, 10);
    create.setGraphic(toolIcon("M 10 2 L 10 18 M 2 10 L 18 10"));
    create.setTooltip(new Tooltip("Создать ноду"));
    create.setOnAction(e -> nodeDialog(null));
    create.disableProperty().bind(state.systemRunning.or(state.systemStarting));
    toolbar.getChildren().add(create);
    canvas.setCursor(Cursor.OPEN_HAND);
    canvas.setOnMousePressed(event -> {
      dragged = false;
      panning = event.getButton() == MouseButton.MIDDLE || (hand.isSelected() && event.getButton() == MouseButton.PRIMARY && findEdgeAt(event.getX(), event.getY()) == null);
      pressX = event.getX(); pressY = event.getY(); originX = panX; originY = panY;
      if (panning) canvas.setCursor(Cursor.CLOSED_HAND);
    });
    canvas.setOnMouseDragged(event -> {
      if (!panning) return;
      double dx = event.getX()-pressX, dy = event.getY()-pressY;
      if (Math.hypot(dx,dy)>3) dragged = true;
      if (dragged) { panX = originX+dx; panY = originY+dy; updateViewport(); }
    });
    canvas.setOnMouseReleased(event -> { panning = false; canvas.setCursor(link.isSelected()?Cursor.CROSSHAIR:Cursor.OPEN_HAND); });
    canvas.setOnMouseClicked(event -> {
      if (dragged || event.getButton()!=MouseButton.PRIMARY) return;
      AgentGraph.Edge hit = findEdgeAt(event.getX(), event.getY());
      if (hit != null) chooseEdge(hit); else clearPending();
    });
    canvas.setOnContextMenuRequested(event -> {
      AgentGraph.Edge hit = findEdgeAt(event.getX(), event.getY());
      if (hit != null) { chooseEdge(hit); showRouteMenu(hit, canvas, event.getScreenX(), event.getScreenY()); event.consume(); }
    });
    Ui.localScrollOwner(diagram);
    diagram.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, event -> {
      if (event.getDeltaY() == 0 || panning || event.isInertia()) return;
      javafx.geometry.Point2D cursor = diagram.sceneToLocal(event.getSceneX(), event.getSceneY());
      double next = Math.max(0.25, Math.min(2.5, zoom * Math.exp(Math.max(-240, Math.min(240, event.getDeltaY())) * 0.003)));
      double ratio = next / zoom;
      panX = cursor.getX() - (cursor.getX() - panX) * ratio;
      panY = cursor.getY() - (cursor.getY() - panY) * ratio;
      zoom = next;
      updateViewport();
      event.consume();
    });
    diagram.getChildren().addAll(canvas, toolbar);

    VBox editor = buildEditor();
    editor.setPrefWidth(380);
    editor.setMinWidth(340);
    HBox body = new HBox(14, diagram, editor);
    HBox.setHgrow(diagram, Priority.ALWAYS);
    setCenter(body);

    sceneProperty().addListener((o, oldScene, newScene) -> {
      if (newScene == null && openMenu != null) openMenu.hide();
    });
    state.activeProfile.addListener((obs, oldProfile, newProfile) -> reload());
    state.models.addListener((javafx.collections.ListChangeListener<ModelAssignment>) change -> reload());
    state.activeRoute.addListener((obs, old, value) -> draw());
    state.lightTheme.addListener((obs, old, value) -> draw());
    reload();
  }

  private VBox buildEditor() {
    edgeList.setPrefHeight(205);
    edgeList.setMinHeight(100);
    edgeList.setMaxHeight(Double.MAX_VALUE);
    VBox.setVgrow(edgeList, Priority.ALWAYS);
    edgeList.setFixedCellSize(46);
    edgeList.setMinWidth(0);
    edgeList.setCellFactory(list -> new ListCell<>() {
      @Override protected void updateItem(AgentGraph.Edge edge, boolean empty) {
        super.updateItem(edge, empty);
        if (empty || edge == null) { setText(null); setGraphic(null); setContextMenu(null); setOnContextMenuRequested(null); return; }
        setContextMenu(null);
        setOnContextMenuRequested(e -> {
          if (getItem()!=null && !isEmpty()) {
            AgentGraph.Edge item = getItem();
            chooseEdge(item); showRouteMenu(item, this, e.getScreenX(), e.getScreenY()); e.consume();
          }
        });
        setText(null);
        Label name = new Label(nodeLabel(edge.sourceId()) + " → " + nodeLabel(edge.targetId()));
        name.setWrapText(true);
        Label detail = Ui.label(edge.type.get() + " · " + limitText(edge) + (edge.required.get() ? " · системный маршрут" : ""), "tiny");
        setGraphic(new VBox(2, name, detail));
      }
    });
    edgeList.getSelectionModel().selectedItemProperty().addListener((o, old, edge) -> {
      selectEdge(edge);
    });

    Spinner<Integer> depth = new Spinner<>(1, 32, 4);
    Spinner<Integer> transitions = new Spinner<>(1, 256, 64);
    depth.setEditable(true);
    transitions.setEditable(true);
    depth.valueProperty().addListener((o, a, b) -> { if (graph != null && b != null) { graph.maxDepth.set(b); this.save.run(); }});
    transitions.valueProperty().addListener((o, a, b) -> { if (graph != null && b != null) { graph.maxTransitions.set(b); this.save.run(); }});
    depth.setUserData("depth");
    transitions.setUserData("transitions");

    VBox limits = Ui.card("Ограничения цепочки",
        Ui.row(Ui.label("Максимальная глубина", "tiny"), Ui.spacer(), depth),
        Ui.row(Ui.label("Аварийный лимит переходов", "tiny"), Ui.spacer(), transitions));
    limits.setUserData(List.of(depth, transitions));

    Button saveButton = Ui.button("Сохранить схему", "file", this.save);
    saveButton.setMaxWidth(Double.MAX_VALUE);
    Button resetLayout = Ui.button("Собрать блоки компактно", "refresh", () -> {
      if (graph == null) return;
      graph.clearPositions();
      panX = panY = 0;
      zoom = 1.0;
      clearPending();
      rebuildCards();
      this.save.run();
    });
    resetLayout.setMaxWidth(Double.MAX_VALUE);
    TitledPane extraSettings = new TitledPane("Настройки схемы", new VBox(8, limits, resetLayout));
    extraSettings.setExpanded(false);
    VBox editor = new VBox(9, edgeList, extraSettings, saveButton);
    editor.setFillWidth(true);
    editor.setPadding(new Insets(0, 0, 0, 0));
    editor.setUserData(limits);
    return editor;
  }

  @SuppressWarnings("unchecked")
  private void reload() {
    Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
    graph = state.agentGraph(profile);
    nodes = AgentTopology.visibleNodes(state,profile);
    state.ensureDefaultAgentGraph(profile);
    nodes = AgentTopology.visibleNodes(state,profile);
    clearPending();
    panX = panY = 0;
      zoom = 1.0;
    edgeList.getItems().setAll(graph.edges().values().stream().filter(e -> graph.isActive(e.sourceId()) && graph.isActive(e.targetId())).toList());
    edgeList.getSelectionModel().clearSelection();
    selectEdge(null);
    if (!edgeList.getItems().isEmpty()) edgeList.getSelectionModel().selectFirst();
    VBox editor = (VBox) ((HBox) getCenter()).getChildren().get(1);
    VBox limits = (VBox) editor.getUserData();
    List<Spinner<Integer>> spinners = (List<Spinner<Integer>>) limits.getUserData();
    spinners.get(0).getValueFactory().setValue(graph.maxDepth.get());
    spinners.get(1).getValueFactory().setValue(graph.maxTransitions.get());
    rebuildCards();
    draw();
  }

  private static SVGPath toolIcon(String path) {
    SVGPath icon = new SVGPath(); icon.setContent(path);
    icon.setFill(Color.TRANSPARENT); icon.setStroke(Color.web("#c5cde0")); icon.setStrokeWidth(1.5);
    return icon;
  }

  private void chooseEdge(AgentGraph.Edge edge) {
    edgeList.getSelectionModel().select(edge); edgeList.scrollTo(edge);
  }

  private void clearPending() {
    if (pending != null) { pending.setEffect(null); pending = null; }
  }

  private void pickNode(GraphCard card) {
    if (!graph.isActive(card.node.id()) || state.systemRunning.get() || state.systemStarting.get()) return;
    if (pending == null) {
      pending = card;
      card.setEffect(new javafx.scene.effect.DropShadow(12, Color.web("#b995ff")));
      return;
    }
    GraphCard from = pending; clearPending();
    AgentGraph.Edge existing = graph.edges().get(AgentGraph.edgeKey(from.node.id(), card.node.id()));
    if (existing != null) { chooseEdge(existing); return; }
    ChoiceDialog<AgentGraph.RouteType> dialog = new ChoiceDialog<>(AgentGraph.RouteType.TASK, AgentGraph.RouteType.values());
    styleDialog(dialog, "Новая связь", nodeLabel(from.node.id()) + " → " + nodeLabel(card.node.id()));
    dialog.setContentText("Тип связи:");

    dialog.showAndWait().ifPresent(type -> {
      AgentGraph.Edge edge = graph.connect(from.node.id(), card.node.id());
      edge.type.set(type); refreshEdges(edge); save.run();
    });
  }

  private static final String NODE_FIELD_STYLE = "-fx-background-color:#1c2739;-fx-control-inner-background:#1c2739;-fx-text-fill:#e4e9f2;-fx-prompt-text-fill:#8594aa;-fx-border-color:#40516c;-fx-border-radius:5;-fx-background-radius:5;-fx-padding:7;";
  private void styleNodeControls(Collection<javafx.scene.Node> controls) {
    for (javafx.scene.Node control : controls) {
      if (control instanceof Label) control.setStyle("-fx-text-fill:#c5cde0;");
      else if (control instanceof TextInputControl) control.setStyle(NODE_FIELD_STYLE);
      else if (control instanceof ComboBox<?> combo) {
        combo.setStyle(NODE_FIELD_STYLE);
        styleCombo(combo);
      }
    }
  }
  private static <T> void styleCombo(ComboBox<T> combo) {
    javafx.util.Callback<ListView<T>, ListCell<T>> factory = list -> new ListCell<>() {
      @Override protected void updateItem(T item, boolean empty) {
        super.updateItem(item, empty);
        setText(empty || item == null ? null : combo.getConverter() == null ? item.toString() : combo.getConverter().toString(item));
        setStyle("-fx-text-fill:#e4e9f2;-fx-background-color:" + (isSelected() ? "#40366b" : "#1c2739") + ";");
      }
    };
    combo.setCellFactory(factory);
    combo.setButtonCell(factory.call(null));
  }
  private void styleNodeButtons(DialogPane pane) {
    for (ButtonType type : pane.getButtonTypes()) {
      javafx.scene.Node button = pane.lookupButton(type);
      if (button != null) button.setStyle("-fx-background-color:" + (type.getButtonData().isDefaultButton() ? "#514284" : "#202c3d") + ";-fx-text-fill:#e4e9f2;-fx-background-radius:5;-fx-padding:7 16;");
    }
  }
  private void styleDialog(Dialog<?> dialog, String title, String subtitle) {
    dialog.initStyle(StageStyle.UNDECORATED);
    dialog.setTitle(title);
    DialogPane pane = dialog.getDialogPane();
    if (getScene() != null) {
      if (dialog.getOwner() == null) dialog.initOwner(getScene().getWindow());
      pane.getStylesheets().setAll(getScene().getStylesheets());
      {
        javafx.scene.Parent root = getScene().getRoot();
        for (String css : root.getStylesheets()) if (!pane.getStylesheets().contains(css)) pane.getStylesheets().add(css);
      }
    }
    pane.setHeaderText(null);
    pane.setGraphic(null);
    pane.setStyle("-fx-background-color:#101722; -fx-border-color:#344158; -fx-border-width:1;");
    Label heading = new Label(title);
    heading.setStyle("-fx-text-fill:#e4e9f2; -fx-font-size:13px; -fx-font-weight:bold;");
    Region space = new Region();
    HBox.setHgrow(space, Priority.ALWAYS);
    Button close = new Button("×");
    close.setAccessibleText("Закрыть");
    close.setStyle("-fx-background-color:transparent; -fx-text-fill:#bac5d8; -fx-font-size:18px; -fx-padding:0 9 0 9;");
    close.setOnAction(e -> dialog.close());
    HBox bar = new HBox(8, heading, space, close);
    bar.setAlignment(Pos.CENTER_LEFT);
    bar.setPadding(new Insets(6, 8, 6, 12));
    bar.setStyle("-fx-background-color:#151e2b;");
    double[] grab = new double[2];
    bar.setOnMousePressed(e -> {
      Window window = pane.getScene().getWindow();
      grab[0] = e.getScreenX() - window.getX();
      grab[1] = e.getScreenY() - window.getY();
    });
    bar.setOnMouseDragged(e -> {
      if (!e.isPrimaryButtonDown()) return;
      Window window = pane.getScene().getWindow();
      window.setX(e.getScreenX() - grab[0]);
      window.setY(e.getScreenY() - grab[1]);
    });
    Label route = new Label(subtitle);
    route.setWrapText(true);
    route.setPadding(new Insets(10, 12, 10, 12));
    route.setStyle("-fx-text-fill:#c5cde0; -fx-font-size:13px;");
    VBox header = subtitle == null || subtitle.isBlank() ? new VBox(bar) : new VBox(bar, route);
    header.setFillWidth(true);
    pane.setHeader(header);
  }

  private void showRouteMenu(AgentGraph.Edge edge, javafx.scene.Node owner, double screenX, double screenY) {
    if (openMenu != null) openMenu.hide();
    ContextMenu menu = routeMenu(edge);
    menu.setAutoHide(true);
    menu.setHideOnEscape(true);
    menu.setConsumeAutoHidingEvents(false);
    javafx.scene.Scene scene = owner.getScene();
    // PopupWindow ignores some clicks on its owner node. Explicitly handle the
    // owner scene too; clicks inside the popup belong to its separate scene.
    javafx.event.EventHandler<javafx.scene.input.MouseEvent> outside = e -> menu.hide();
    if (scene != null) scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, outside);
    menu.setOnHidden(e -> {
      if (scene != null) scene.removeEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, outside);
      if (openMenu == menu) openMenu = null;
    });
    openMenu = menu;
    menu.show(owner, screenX, screenY);
  }

  private ContextMenu routeMenu(AgentGraph.Edge edge) {
    MenuItem edit = new MenuItem("Edit");
    edit.setOnAction(e -> { chooseEdge(edge); editRoute(edge); });
    MenuItem reverse = new MenuItem("Добавить обратную связь");
    reverse.setOnAction(e -> { refreshEdges(graph.connect(edge.targetId(),edge.sourceId())); save.run(); });
    MenuItem remove = new MenuItem("Удалить связь");
    remove.setDisable(edge.required.get());
    remove.setOnAction(e -> { graph.disconnect(edge.sourceId(),edge.targetId()); refreshEdges(null); save.run(); });
    return new NeuralContextMenu(edit, reverse, new SeparatorMenuItem(), remove);
  }

  private void editRoute(AgentGraph.Edge edge) {
    Dialog<ButtonType> dialog = new Dialog<>();
    styleDialog(dialog, "Редактирование связи", nodeLabel(edge.sourceId())+" → "+nodeLabel(edge.targetId()));

    boolean toolTarget = nodes.stream().anyMatch(node -> node.id().equals(edge.targetId())
        && (node.kind() == AgentGraph.Node.Kind.FILE_TOOLS || node.kind() == AgentGraph.Node.Kind.COMMAND_TOOLS || node.kind() == AgentGraph.Node.Kind.VISION));
    ComboBox<AgentGraph.RouteType> type = new ComboBox<>();
    type.getItems().setAll(AgentGraph.RouteType.values()); type.setValue(edge.type.get()); type.setDisable(edge.required.get());
    Label typeHint = new Label(); typeHint.setWrapText(true);
    Label limitTitle = new Label();
    TextField calls = new TextField(Integer.toString(edge.maxCalls.get()));
    TextField iterations = new TextField(Integer.toString(edge.maxIterations.get()));
    Label limitHint = new Label(); limitHint.setWrapText(true);
    TextField searchCalls = new TextField(Integer.toString(edge.maxSearchCalls.get()));
    TextField fetchCalls = new TextField(Integer.toString(edge.maxFetchCalls.get()));
    VBox webLimits = new VBox(5, new Label("SEARCH за цикл (включая первый)"), searchCalls,
        new Label("FETCH за цикл (чтение страниц)"), fetchCalls);
    TitledPane webLimitsPane = new TitledPane("Дополнительные лимиты поиска", webLimits);
    webLimitsPane.setExpanded(false);
    VBox callLimit = new VBox(4, calls);
    VBox iterationLimit = new VBox(4, iterations);
    TextArea in = new TextArea(edge.inputInstruction.get());
    in.setWrapText(true); in.setPrefRowCount(8);
    Label vars = new Label("{original_task}, {task}, {result}, {source}, {target}");
    vars.setWrapText(true);
    vars.setTooltip(new Tooltip("{original_task} — исходная задача; {task} — текущая задача или запрос; {result} — данные/результат. Переменные подставляются даже при выключенной галочке. Сама задача передаётся всегда."));
    CheckBox forwardContext = new CheckBox("Передавать контекст задачи автоматически");
    forwardContext.setSelected(!toolTarget && edge.forwardContext.get());
    forwardContext.setDisable(toolTarget);
    in.setDisable(toolTarget);
    if (toolTarget) {
      in.clear();
      in.setPromptText("Задача передаётся инструменту напрямую, без инструкции и контекста.");
      vars.setVisible(false); vars.setManaged(false);
    }
    Label contextPreview = new Label();
    contextPreview.setWrapText(true);
    contextPreview.setStyle("-fx-text-fill:#e27777; -fx-padding:8;");
    VBox instructionBox = new VBox(0, contextPreview, in);
    contextPreview.visibleProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
        () -> !toolTarget && (forwardContext.isSelected() || type.getValue() == AgentGraph.RouteType.TASK
            || type.getValue() == AgentGraph.RouteType.RETRY), forwardContext.selectedProperty(), type.valueProperty()));
    contextPreview.managedProperty().bind(contextPreview.visibleProperty());
    Runnable updateContextPreview = () -> {
      boolean data = type.getValue() == AgentGraph.RouteType.DATA;
      boolean result = data || type.getValue() == AgentGraph.RouteType.RESULT;
      String text = in.getText() == null ? "" : in.getText();
      List<String> parts = new ArrayList<>();
      if (data && forwardContext.isSelected() && !text.contains("{original_task}")) parts.add("[original task text]");
      if (!text.contains(result ? "{result}" : "{task}")) parts.add(result ? "[result text]" : "[task text]");
      contextPreview.setText(parts.isEmpty() ? "[Контекст подставляется в переменные инструкции]" : String.join("\n", parts));
    };
    type.valueProperty().addListener((o,a,b) -> updateContextPreview.run());
    in.textProperty().addListener((o,a,b) -> updateContextPreview.run());
    forwardContext.selectedProperty().addListener((o,a,b) -> updateContextPreview.run());
    updateContextPreview.run();
    TextField tag = new TextField(edge.callTag.get());
    tag.setPromptText("Пусто — стандартный формат");
    TextField preview = new TextField();
    preview.setEditable(false);
    preview.setAccessibleText("Пример обращения к ноде");
    HBox.setHgrow(preview, Priority.ALWAYS);
    Button copyPreview = new Button("Копировать");
    copyPreview.setTooltip(new Tooltip("Скопировать пример обращения целиком"));
    copyPreview.setOnAction(event -> {
      ClipboardContent clipboardContent = new ClipboardContent();
      clipboardContent.putString(preview.getText());
      if (Clipboard.getSystemClipboard().setContent(clipboardContent)) {
        copyPreview.setText("Скопировано");
      }
    });
    preview.textProperty().addListener((o, a, b) -> copyPreview.setText("Копировать"));
    HBox previewRow = new HBox(8, preview, copyPreview);
    previewRow.setAlignment(Pos.CENTER_LEFT);
    Label error = new Label();
    error.setStyle("-fx-text-fill:#ef8888;");
    VBox tagBox = new VBox(5, new Label("Тег обращения Main LLM"), tag, previewRow, error);
    VBox content = new VBox(8,new Label("Тип связи"),type,typeHint,tagBox,limitTitle,callLimit,iterationLimit,limitHint,webLimitsPane,forwardContext,new Label("Инструкция при передаче по этой стрелке"),instructionBox,vars);
    dialog.getDialogPane().setContent(content);
    dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK,ButtonType.CANCEL);
    Runnable validate = () -> {
      boolean call = AgentGraph.isCallRoute(type.getValue());
      callLimit.setVisible(call); callLimit.setManaged(call);
      iterationLimit.setVisible(!call); iterationLimit.setManaged(!call);
      typeHint.setText(switch(type.getValue()) {
        case TASK -> "Отправляет новую задачу получателю.";
        case RETRY -> "Инициирует новый вызов получателя, сбрасывая его внутренний счётчик.";
        case DATA -> "Передаёт промежуточные данные следующему агенту.";
        case RESULT -> "Передаёт готовый результат без нового вызова получателя.";
      });
      limitTitle.setText(call ? "Максимум внешних вызовов" : "Максимум внутренних повторов отправителя");
      limitHint.setText(call ? "-1 — без лимита; 0 — ни одного вызова. Внутренние повторы не расходуют этот лимит." : "-1 — без лимита; 0 — только первая генерация. Счётчик сбрасывается при новом вызове.");
      boolean webRetry = type.getValue() == AgentGraph.RouteType.DATA && AgentGraph.isWebReview(edge.sourceId(), edge.targetId());
      if (webRetry) {
        limitTitle.setText("Максимум передач результатов за цикл");
        limitHint.setText("-1 — без лимита; 0 — не передавать результаты. При перезапуске счётчики SEARCH, FETCH и результатов сбрасываются.");
      } else if (type.getValue() == AgentGraph.RouteType.RETRY && AgentGraph.isWebRetry(edge.sourceId(), edge.targetId())) {
        limitTitle.setText("Максимум перезапусков цикла поиска");
        limitHint.setText("-1 — без лимита; 0 — только начальный цикл. SEARCH и FETCH внутри цикла не расходуют перезапуски.");
      }
      webLimitsPane.setVisible(webRetry); webLimitsPane.setManaged(webRetry);
      boolean limitValid = parseLimit(call ? calls.getText() : iterations.getText()) != null
          && (!webRetry || (parseLimit(searchCalls.getText()) != null && parseLimit(fetchCalls.getText()) != null));
      boolean applicable = edge.sourceId().equals(AgentGraph.mainId()) && type.getValue() == AgentGraph.RouteType.TASK;
      tagBox.setVisible(applicable); tagBox.setManaged(applicable);
      String value = tag.getText().strip();
      boolean valid = !applicable || value.isEmpty() || AgentGraph.validCallTag(value);
      AgentGraph.EdgeSnapshot current = edge.snapshot();
      AgentGraph.EdgeSnapshot standard = new AgentGraph.EdgeSnapshot(current.sourceId(), current.targetId(),
          current.enabled(), current.required(), type.getValue(), current.inputInstruction(), current.outputInstruction(), "");
      AgentGraph.Snapshot snapshot = graph.snapshot(nodes);
      Map<String, AgentGraph.EdgeSnapshot> previewEdges = new LinkedHashMap<>(snapshot.edges());
      previewEdges.put(edge.key(), standard);
      AgentGraph.Snapshot previewGraph = new AgentGraph.Snapshot(snapshot.maxDepth(), snapshot.maxTransitions(), snapshot.nodes(), previewEdges);
      preview.setText(value.isEmpty() ? AgentGraph.routeTemplate(standard, previewGraph) : "[[" + value + "|{task}]]");
      copyPreview.setDisable(!applicable || !valid || preview.getText().isBlank());
      error.setText(valid ? "" : "Тег содержит разделитель протокола, управляющий символ или конфликтует со встроенной командой");
      error.setWrapText(true);
      dialog.getDialogPane().lookupButton(ButtonType.OK).setDisable(!valid || !limitValid);
    };
    searchCalls.textProperty().addListener((o,a,b) -> validate.run());
    fetchCalls.textProperty().addListener((o,a,b) -> validate.run());
    calls.textProperty().addListener((o,a,b) -> validate.run());
    iterations.textProperty().addListener((o,a,b) -> validate.run());
    tag.textProperty().addListener((o,a,b) -> validate.run());
    type.valueProperty().addListener((o,a,b) -> validate.run());
    validate.run();
    dialog.showAndWait().filter(ButtonType.OK::equals).ifPresent(b -> {
      if (!edge.required.get()) edge.type.set(type.getValue());
      if (edge.sourceId().equals(AgentGraph.mainId()) && edge.type.get() == AgentGraph.RouteType.TASK)
        edge.callTag.set(tag.getText().strip());
      if (AgentGraph.isCallRoute(edge.type.get())) edge.maxCalls.set(parseLimit(calls.getText()));
      else edge.maxIterations.set(parseLimit(iterations.getText()));
      if (edge.type.get() == AgentGraph.RouteType.DATA && AgentGraph.isWebReview(edge.sourceId(), edge.targetId())) {
        edge.maxSearchCalls.set(parseLimit(searchCalls.getText()));
        edge.maxFetchCalls.set(parseLimit(fetchCalls.getText()));
      }
      edge.forwardContext.set(!toolTarget && forwardContext.isSelected());
      edge.inputInstruction.set(toolTarget ? "" : in.getText());
      edgeList.refresh(); draw(); save.run();
    });
  }

  private static Integer parseLimit(String value) {
    try { int n = Integer.parseInt(value.trim()); return n >= -1 && n <= 10000 ? n : null; }
    catch (NumberFormatException ex) { return null; }
  }
  private static String limitText(AgentGraph.Edge edge) {
    int n = AgentGraph.isCallRoute(edge.type.get()) ? edge.maxCalls.get() : edge.maxIterations.get();
    return n < 0 ? "∞" : Integer.toString(n);
  }

  private void updateViewport() {
    for (GraphCard card : cards.values()) applyViewport(card);
    draw();
  }

  private void applyViewport(GraphCard card) {
    card.getTransforms().setAll(new javafx.scene.transform.Scale(zoom, zoom, 0, 0));
    card.setTranslateX(panX + (zoom - 1) * card.getLayoutX());
    card.setTranslateY(panY + (zoom - 1) * card.getLayoutY());
  }

  private void refreshEdges(AgentGraph.Edge select) {
    edgeList.getItems().setAll(graph.edges().values().stream().filter(e -> graph.isActive(e.sourceId()) && graph.isActive(e.targetId())).toList());
    if (select != null) {
      edgeList.getSelectionModel().select(select);
      edgeList.scrollTo(select);
    } else { edgeList.getSelectionModel().clearSelection(); selectEdge(null); }
    draw();
  }

  private void selectEdge(AgentGraph.Edge edge) {
    selected = edge;
    draw();
  }

  private String nodeLabel(String id) {
    if (id.equals(AgentGraph.mainId())) return "Main LLM";
    if (id.equals(AgentGraph.webSearchId())) return "Web Search";
    if (id.equals(AgentGraph.reasoningId())) return "Reasoning";
    if (id.equals(AgentGraph.memoryId())) return "Memory Search";
    if (id.equals(AgentGraph.fileToolsId())) return "File Tools";
    return nodes.stream().filter(node -> node.id().equals(id)).map(AgentGraph.Node::label)
        .map(label -> label.split(" · ", 2)[0]).findFirst().orElse(id);
  }

  private void rebuildCards() {
    diagram.getChildren().setAll(canvas, toolbar);
    cards.clear();
    double availableWidth = Math.max(620, diagram.getWidth() > 1 ? diagram.getWidth() : diagram.getPrefWidth());
    double center = (availableWidth - 176) / 2;
    int extra = 0;
    for (AgentGraph.Node node : nodes) {
      double x, y;
      if (node.id().equals(AgentGraph.mainId())) { x = center; y = 24; }
      else if (node.id().equals(AgentGraph.webSearchId())) { x = center; y = 155; }
      else if (node.id().equals(AgentGraph.reasoningId())) { x = center; y = 315; }
      else if (node.id().equals(AgentGraph.memoryId())) { x = 18; y = 155; }
      else if (node.id().equals(AgentGraph.fileToolsId())) { x = availableWidth - 194; y = 155; }
      else { x = 18 + (extra % 3) * 195; y = 420 + (extra / 3) * 88; extra++; }
      addCard(node, x, y);
    }
    // The viewport is independent of world coordinates; off-screen cards can be reached by panning.
    diagram.setMinHeight(240);
    draw();
  }

  private void addCard(AgentGraph.Node node, double defaultX, double defaultY) {
    GraphCard card = new GraphCard(node);
    card.setManaged(false);
    card.setManaged(false);
    card.resize(176, 62);
    AgentGraph.Position saved = graph.position(node.id());
    card.relocate(saved == null ? defaultX : saved.x(), saved == null ? defaultY : saved.y());
    applyViewport(card);
    cards.put(node.id(), card);
    diagram.getChildren().add(card);
    card.widthProperty().addListener((o, a, b) -> draw());
    card.heightProperty().addListener((o, a, b) -> draw());
  }

  private void draw() {
    validateGraph();
    double width = canvas.getWidth(), height = canvas.getHeight();
    if (width < 10 || height < 10) return;
    GraphicsContext g = canvas.getGraphicsContext2D();
    g.setFill(Color.web(state.lightTheme.get() ? "#f6f7f9" : "#0b111b"));
    g.fillRect(0, 0, width, height);
    drawGrid(g, width, height);
    edgeHits.clear();
    if (nodes.isEmpty()) return;

    g.save();
    g.translate(panX, panY);
    g.scale(zoom, zoom);
    g.setLineWidth(1.8);
    g.setFont(javafx.scene.text.Font.font(11));
    for (AgentGraph.Edge edge : graph.edges().values()) {
      if (!edge.enabled.get() || !graph.isActive(edge.sourceId()) || !graph.isActive(edge.targetId())) continue;
      GraphCard from = cards.get(edge.sourceId()), to = cards.get(edge.targetId());
      if (from == null || to == null) continue;
      Color edgeColor = switch (edge.type.get()) {
        case TASK -> Color.web(state.lightTheme.get() ? "#526fa7" : "#859bd5");
        case DATA -> Color.web(state.lightTheme.get() ? "#287da6" : "#70b8e0");
        case RETRY -> Color.web(state.lightTheme.get() ? "#a76b20" : "#dfa854");
        case RESULT -> Color.web(state.lightTheme.get() ? "#238363" : "#42b38b");
      };
      boolean active = edge.key().equals(state.activeRoute.get());
      g.setLineWidth(active || edge == selected ? 3.5 : 1.8);
      if (active) edgeColor = Color.web(state.lightTheme.get() ? "#35435a" : "#ffffff");
      Color paint = invalidRoutes.contains(edge.key()) ? Color.web("#ff535b") : edge == selected ? Color.web(state.lightTheme.get() ? "#6954a8" : "#b995ff") : edgeColor;
      if (invalidRoutes.contains(edge.key())) g.setLineWidth(3.5);
      g.setStroke(paint);
      g.setFill(paint);
      boolean reverse = graph.edges().containsKey(AgentGraph.edgeKey(edge.targetId(), edge.sourceId()));
      if (edge.sourceId().equals(AgentGraph.reasoningId()) && edge.targetId().equals(AgentGraph.mainId())) {
        Point a = from.center(), b = to.center();
        double lane = Math.min(from.getLayoutX(), to.getLayoutX()) - 20;
        double sx = from.getLayoutX() - 3, tx = to.getLayoutX() - 3;
        g.strokePolyline(new double[]{sx, lane, lane, tx}, new double[]{a.y, a.y, b.y, b.y}, 4);
        if (tx > lane + 1) arrowHead(g, lane, b.y, tx, b.y);
        edgeHits.add(EdgeHit.polyline(edge, new Point(sx, a.y), new Point(lane, a.y), new Point(lane, b.y), new Point(tx, b.y)));
      } else {
        EdgeHit hit = drawArrow(g, edge, from, to, edge.sourceId().equals(edge.targetId()), reverse, 1);
        if (hit != null) edgeHits.add(hit);
      }
    }
    // Use exactly the sampled geometry used by hit testing, including polylines and curves.
    for (EdgeHit hit : edgeHits) {
      List<Point> samples = hit.samples();
      if (samples.size() < 2) continue;
      double length = 0;
      for (int i = 1; i < samples.size(); i++) length += Math.hypot(samples.get(i).x-samples.get(i-1).x, samples.get(i).y-samples.get(i-1).y);
      double left = length / 2;
      Point middle = samples.get(0);
      for (int i = 1; i < samples.size(); i++) {
        Point a = samples.get(i-1), b = samples.get(i);
        double segment = Math.hypot(b.x-a.x,b.y-a.y);
        if (segment > 0 && left <= segment) { double t = left/segment; middle = new Point(a.x+t*(b.x-a.x),a.y+t*(b.y-a.y)); break; }
        left -= segment;
      }
      String label = limitText(hit.edge());
      double w = Math.max(20, 9 * label.length()+10);
      g.setFill(Color.web(state.lightTheme.get() ? "#edf0f4" : "#101722")); g.fillRoundRect(middle.x-w/2,middle.y-9,w,18,7,7);
      g.setFill(Color.web(state.lightTheme.get() ? "#273244" : "#e3e9f5"));
      g.setTextAlign(javafx.scene.text.TextAlignment.CENTER); g.setTextBaseline(javafx.geometry.VPos.CENTER);
      g.fillText(label,middle.x,middle.y);
    }
    g.restore();
    canvas.toBack();
    toolbar.toFront();
  }

  private static double gridOffset(double offset, double step) { return ((offset % step) + step) % step; }

  private void drawGrid(GraphicsContext g, double width, double height) {
    g.setLineWidth(1.0);
    g.setStroke(Color.web(state.lightTheme.get() ? "#e6e9ee" : "#101827"));
    for (double x = gridOffset(panX, GRID_MINOR * zoom); x <= width; x += GRID_MINOR * zoom) {
      g.strokeLine(x + 0.5, 0, x + 0.5, height);
    }
    for (double y = gridOffset(panY, GRID_MINOR * zoom); y <= height; y += GRID_MINOR * zoom) {
      g.strokeLine(0, y + 0.5, width, y + 0.5);
    }
    g.setStroke(Color.web(state.lightTheme.get() ? "#d5dbe3" : "#172235"));
    for (double x = gridOffset(panX, GRID_MAJOR * zoom); x <= width; x += GRID_MAJOR * zoom) {
      g.strokeLine(x + 0.5, 0, x + 0.5, height);
    }
    for (double y = gridOffset(panY, GRID_MAJOR * zoom); y <= height; y += GRID_MAJOR * zoom) {
      g.strokeLine(0, y + 0.5, width, y + 0.5);
    }
  }

  private AgentGraph.Edge findEdgeAt(double x, double y) {
    AgentGraph.Edge best = null;
    double bestDistance = EDGE_PICK_RADIUS / zoom;
    x = (x - panX) / zoom;
    y = (y - panY) / zoom;
    for (int i = edgeHits.size() - 1; i >= 0; i--) {
      EdgeHit hit = edgeHits.get(i);
      double distance = hit.distanceTo(x, y);
      if (distance <= bestDistance) {
        bestDistance = distance;
        best = hit.edge();
      }
    }
    return best;
  }

  private static EdgeHit drawArrow(GraphicsContext g, AgentGraph.Edge edge, GraphCard from, GraphCard to,
                                   boolean self, boolean paired, int side) {
    Point fromCenter = from.center(), toCenter = to.center();
    if (self) {
      double x = from.getLayoutX() + from.getWidth() - 26;
      double y = from.getLayoutY() - 27;
      g.strokeOval(x, y, 54, 54);
      arrowHead(g, x + 48, y + 35, x + 50, y + 44);
      return EdgeHit.polyline(edge,
          new Point(x + 27, y), new Point(x + 54, y + 27), new Point(x + 27, y + 54), new Point(x, y + 27));
    }
    double dx = toCenter.x - fromCenter.x, dy = toCenter.y - fromCenter.y;
    double length = Math.hypot(dx, dy);
    if (length < 0.001) return null;
    double offset = paired ? Math.min(48, Math.max(28, length * 0.20)) * side : 0;
    double cx = (fromCenter.x + toCenter.x) / 2 - dy / length * offset;
    double cy = (fromCenter.y + toCenter.y) / 2 + dx / length * offset;
    Point control = new Point(cx, cy);
    double gap = 3;
    Point start = boundary(fromCenter, control, from.getWidth() / 2 + gap, from.getHeight() / 2 + gap);
    Point end = boundary(toCenter, control, to.getWidth() / 2 + gap, to.getHeight() / 2 + gap);
    if ((end.x - start.x) * dx + (end.y - start.y) * dy <= 0) return null;
    g.beginPath();
    g.moveTo(start.x, start.y);
    g.quadraticCurveTo(cx, cy, end.x, end.y);
    g.stroke();
    arrowHead(g, cx, cy, end.x, end.y);
    return EdgeHit.quadratic(edge, start, control, end);
  }

  private static Point boundary(Point center, Point toward, double halfWidth, double halfHeight) {
    double dx = toward.x - center.x, dy = toward.y - center.y;
    if (Math.abs(dx) < .001 && Math.abs(dy) < .001) return center;
    double scale = 1.0 / Math.max(Math.abs(dx) / Math.max(1, halfWidth),
        Math.abs(dy) / Math.max(1, halfHeight));
    return new Point(center.x + dx * scale, center.y + dy * scale);
  }

  private static void arrowHead(GraphicsContext g, double sx, double sy, double tx, double ty) {
    double angle = Math.atan2(ty - sy, tx - sx), size = 9;
    double x1 = tx - size * Math.cos(angle - Math.PI / 6);
    double y1 = ty - size * Math.sin(angle - Math.PI / 6);
    double x2 = tx - size * Math.cos(angle + Math.PI / 6);
    double y2 = ty - size * Math.sin(angle + Math.PI / 6);
    g.fillPolygon(new double[] {tx, x1, x2}, new double[] {ty, y1, y2}, 3);
  }

  private static double distanceToSegment(Point p, Point a, Point b) {
    double dx = b.x - a.x;
    double dy = b.y - a.y;
    if (Math.abs(dx) < 0.0001 && Math.abs(dy) < 0.0001) return Math.hypot(p.x - a.x, p.y - a.y);
    double t = ((p.x - a.x) * dx + (p.y - a.y) * dy) / (dx * dx + dy * dy);
    t = Math.max(0, Math.min(1, t));
    double px = a.x + t * dx;
    double py = a.y + t * dy;
    return Math.hypot(p.x - px, p.y - py);
  }

  private static Point quadratic(Point a, Point c, Point b, double t) {
    double u = 1 - t;
    return new Point(u * u * a.x + 2 * u * t * c.x + t * t * b.x,
        u * u * a.y + 2 * u * t * c.y + t * t * b.y);
  }

  private record Point(double x, double y) {}

  private record EdgeHit(AgentGraph.Edge edge, List<Point> samples) {
    static EdgeHit polyline(AgentGraph.Edge edge, Point... points) {
      return new EdgeHit(edge, List.of(points));
    }

    static EdgeHit quadratic(AgentGraph.Edge edge, Point start, Point control, Point end) {
      List<Point> points = new ArrayList<>();
      for (int i = 0; i <= 24; i++) {
        points.add(AgentGraphEditor.quadratic(start, control, end, i / 24.0));
      }
      return new EdgeHit(edge, points);
    }

    double distanceTo(double x, double y) {
      if (samples.size() < 2) return Double.POSITIVE_INFINITY;
      Point p = new Point(x, y);
      double best = Double.POSITIVE_INFINITY;
      for (int i = 1; i < samples.size(); i++) {
        best = Math.min(best, distanceToSegment(p, samples.get(i - 1), samples.get(i)));
      }
      return best;
    }
  }

  private final class GraphCard extends StackPane {
    private final AgentGraph.Node node;
    private double pressSceneX, pressSceneY, startX, startY;

    GraphCard(AgentGraph.Node node) {
      this.node = node;
      setPrefSize(176, 62);
      setMinSize(176, 62);
      setMaxSize(176, 62);
      getStyleClass().add("graph-node");
      Label label = Ui.label(node.label(), "body");
      label.setWrapText(true);
      label.setMaxWidth(154);
      Label purposeLabel = Ui.label(purpose(node), "tiny");
      purposeLabel.setMaxWidth(154);
      VBox labels = new VBox(2, label, purposeLabel); labels.setAlignment(Pos.CENTER);
      getChildren().add(labels);
      MenuItem rename = new MenuItem("Редактировать ноду"); rename.setOnAction(e -> editNode(node));
      rename.disableProperty().bind(state.systemRunning.or(state.systemStarting));
      MenuItem remove = new MenuItem("Удалить ноду");
      remove.disableProperty().bind(state.systemRunning.or(state.systemStarting));
      remove.setOnAction(e -> deleteNode(node));
      ContextMenu menu = new NeuralContextMenu(rename, new SeparatorMenuItem(), remove);
      setOnContextMenuRequested(e -> { menu.show(this,e.getScreenX(),e.getScreenY()); e.consume(); });
      setPadding(new Insets(8));
      setStyle(node.kind() == AgentGraph.Node.Kind.MAIN
          ? "-fx-background-color:-ns-graph-main;-fx-background-radius:10;-fx-border-color:#8b78e8;-fx-border-radius:10;-fx-border-width:1.5;"
          : "-fx-background-color:-ns-graph-node;-fx-background-radius:10;-fx-border-color:#496b9e;-fx-border-radius:10;-fx-border-width:1.3;");
      Profile profile = state.activeProfile.get() == null ? Profile.NORMAL : state.activeProfile.get();
      String error = AgentTopology.modelError(state,profile,node);
      if (!graph.isActive(node.id())) {
        setOpacity(0.55); purposeLabel.setText(purpose(node) + " · Отключена");
      } else if (!error.isBlank()) {
        setStyle("-fx-background-color:#45222b;-fx-background-radius:10;-fx-border-color:#ff535b;-fx-border-radius:10;-fx-border-width:2;");
        purposeLabel.setText("Модель недоступна");
        Tooltip.install(this,new Tooltip(error));
      }
      setCursor(link.isSelected()?Cursor.CROSSHAIR:Cursor.OPEN_HAND);
      setOnMousePressed(event -> {
        if (event.getButton()!=MouseButton.PRIMARY || link.isSelected()) { event.consume(); return; }
        pressSceneX = event.getSceneX(); pressSceneY = event.getSceneY();
        startX = getLayoutX(); startY = getLayoutY();
        setCursor(Cursor.CLOSED_HAND);
        toFront();
        event.consume();
      });
      setOnMouseDragged(event -> {
        if (link.isSelected() || !event.isPrimaryButtonDown()) { event.consume(); return; }
        double x = startX + (event.getSceneX() - pressSceneX) / zoom;
        double y = startY + (event.getSceneY() - pressSceneY) / zoom;
        relocate(x, y);
        applyViewport(this);
        draw();
        event.consume();
      });
      setOnMouseReleased(event -> {
        if (event.getButton()!=MouseButton.PRIMARY || link.isSelected()) { event.consume(); return; }
        setCursor(Cursor.OPEN_HAND);
        graph.position(node.id(), getLayoutX(), getLayoutY());
        save.run();
        event.consume();
      });
      setOnMouseClicked(event -> { if (link.isSelected() && event.getButton()==MouseButton.PRIMARY) pickNode(this); event.consume(); });
    }

    Point center() {
      return new Point(getLayoutX() + getWidth() / 2, getLayoutY() + getHeight() / 2);
    }
  }
}
