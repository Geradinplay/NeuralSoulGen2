package com.neuralsoul.ui.pages;

import com.neuralsoul.files.FilePermissionRequest;
import com.neuralsoul.files.FilePermissionDecision;
import com.neuralsoul.model.*;
import com.neuralsoul.mockup.MockupRenderer;
import com.neuralsoul.pipeline.GenerationPipeline;
import com.neuralsoul.ui.components.*;
import com.neuralsoul.ui.styles.UiStyles;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.collections.ListChangeListener;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import com.neuralsoul.avatar.AvatarLibrary;
import java.time.format.DateTimeFormatter;
import javafx.collections.MapChangeListener;

public final class ChatPage extends BorderPane {
  private final VBox conversation = new VBox(10);
  private final ChatViewport scroll;
  private final javafx.animation.PauseTransition feedBatch = new javafx.animation.PauseTransition(javafx.util.Duration.millis(55));
  private boolean feedQueued;
  private final ChatFeedRows feedRows;
  private final ChatDropOverlay dropOverlay;
  private final VBox planPanel = new VBox(8);
  private final TextArea planArea = new TextArea();
  private final TextField planFeedback = new TextField();
  /** File-tool approval card currently waiting in the chat. FX-thread only. */
  private Node pendingPermissionCard;
  private final Map<UUID, ToolActionCard> actionCards = new HashMap<>();

  public ChatPage(AppState state) {
    setMinSize(0, 0);
    VBox header = Ui.page("Чат · " + state.displayName(), "Локальный AI-компаньон · " + state.mode.get());
    ((Label) header.getChildren().get(0)).textProperty().bind(
        javafx.beans.binding.Bindings.createStringBinding(() -> "Чат · " + state.displayName(), state.assistantDisplayName));
    MenuButton display = new MenuButton("Отображение", Icons.of("settings"));
    CheckMenuItem animations = new CheckMenuItem("Отображать вызванные анимации");
    CheckMenuItem expressions = new CheckMenuItem("Отображать вызванные эмоции");
    animations.selectedProperty().bindBidirectional(state.showChatAnimations);
    expressions.selectedProperty().bindBidirectional(state.showChatExpressions);
    CheckMenuItem toolCalls = new CheckMenuItem("Отображать вызовы инструментов");
    toolCalls.selectedProperty().bindBidirectional(state.showChatToolCalls);
    CheckMenuItem actions = new CheckMenuItem("Выполняемые действия (файлы и команды)");
    actions.selectedProperty().bindBidirectional(state.showChatActions);
    CheckMenuItem recoverable = new CheckMenuItem("Восстановимые ошибки");
    CheckMenuItem fatal = new CheckMenuItem("Критические ошибки");
    recoverable.selectedProperty().bindBidirectional(state.showChatRecoverableErrors);
    fatal.selectedProperty().bindBidirectional(state.showChatFatalErrors);
    display.getItems().addAll(animations, expressions, toolCalls, actions, new SeparatorMenuItem(), recoverable, fatal);
    display.getStyleClass().add("chat-display-menu");
    display.setMinHeight(34);
    display.setPopupSide(Side.BOTTOM);
    Label title = (Label) header.getChildren().remove(0);
    HBox titleRow = Ui.row(title, Ui.spacer(), new ContextIndicator(state), display);
    titleRow.setAlignment(Pos.CENTER_LEFT);
    header.getChildren().add(0, titleRow);
    header.setSpacing(10);
    setTop(header);
    conversation.setPadding(new Insets(12, 24, 8, 24));
    scroll = new ChatViewport(conversation);
    StackPane chatCenter = new StackPane(scroll);
    chatCenter.setMinSize(0, 0);
    ChatAttachmentRail rail = new ChatAttachmentRail(state, chatCenter);
    StackPane.setAlignment(rail, Pos.TOP_RIGHT);
    StackPane.setMargin(rail, new Insets(3, 12, 3, 0));
    chatCenter.getChildren().add(rail);
    setCenter(chatCenter);
    dropOverlay = new ChatDropOverlay(state, this);
    getChildren().add(dropOverlay);
    // Capture Ctrl+V or Shift+Insert on this page even when the clipboard has no
    // text format (some JavaFX skins do not invoke native paste in that case).
    addEventFilter(KeyEvent.KEY_PRESSED,e->{
      boolean shortcut=e.getCode()==KeyCode.V && e.isShortcutDown() && !e.isShiftDown() && !e.isAltDown();
      boolean insert=e.getCode()==KeyCode.INSERT && e.isShiftDown() && !e.isControlDown() && !e.isAltDown();
      if(!shortcut && !insert) return;
      Node focus=getScene()==null?null:getScene().getFocusOwner();
      // Do not steal ordinary paste from plan feedback or another editable field.
      if(focus instanceof GrowingMessageInput input) {
        input.paste();
        e.consume();
        return;
      }
      if(focus instanceof TextInputControl) return;
      for(Node n=focus;n!=null;n=n.getParent())
        if(Boolean.TRUE.equals(n.getProperties().get("neuralsoul.mockup")))return;
      if(ChatClipboardAttachments.paste(state)) e.consume();
    });
    buildPlanPanel(state);
    feedRows = new ChatFeedRows(conversation, (message,diffs,mockups)->messageRow(state,message,diffs,mockups),
        ()->Ui.card(state.displayName(),selectableText("Привет! Напиши сообщение внизу, чтобы начать разговор.",false)));
    Runnable render=()->refreshFeed(state,true);
    feedBatch.setOnFinished(e -> {
      feedQueued = false;
      refreshFeed(state, false);
    });
    state.messages.addListener((ListChangeListener<ChatMessage>) change -> {
      // Coalesce only appended assistant text. New messages, tools, results, diffs,
      // deletions and replacements still appear immediately, in their original order.
      boolean appendOnly = state.busy.get();
      while (change.next()) {
        if (!change.wasReplaced() || change.getRemovedSize() != 1 || change.getAddedSize() != 1) {
          appendOnly = false; continue;
        }
        ChatMessage old = change.getRemoved().get(0);
        ChatMessage next = change.getAddedSubList().get(0);
        if (!"Nina".equals(next.author()) || !old.author().equals(next.author())
            || next.text().length() <= old.text().length() || !next.text().startsWith(old.text())
            || !old.inlineDiffs().equals(next.inlineDiffs())
            || !old.avatarCommands().equals(next.avatarCommands())
            || !old.attachments().equals(next.attachments())) appendOnly = false;
      }
      if (appendOnly) {
        if (!feedQueued) { feedQueued = true; feedBatch.playFromStart(); }
      } else refreshFeed(state, false);
    });
    state.busy.addListener((o, old, busy) -> { if (!busy && feedQueued) refreshFeed(state, false); });
    state.assistantDisplayName.addListener((o,a,b)->render.run());
    state.showChatRecoverableErrors.addListener((o,a,b)->render.run());
    state.showChatFatalErrors.addListener((o,a,b)->render.run());
    state.showChatToolCalls.addListener((o,a,b)->render.run());
    state.showChatActions.addListener((o,a,b)->render.run());
    state.showChatAnimations.addListener((o,a,b)->render.run());
    state.showChatExpressions.addListener((o,a,b)->render.run());
    state.lightTheme.addListener((o,a,b)->render.run());
    state.avatarEmotions.addListener((MapChangeListener<String,String>) change->render.run());
    render.run();
  }

  private void refreshFeed(AppState state,boolean invalidate) {
    if (feedQueued) { feedBatch.stop(); feedQueued = false; }
    if (state.messages.isEmpty()) actionCards.clear();
    feedRows.render(state.messages,pendingPermissionCard,invalidate);
    scroll.contentChanged();
  }

  private Node messageRow(AppState state,ChatMessage m,List<ChatMessage> legacyDiffs, MockupRenderer.Session mockups) {
    boolean thinking = "Think".equals(m.author());
    Node body = "Вы".equals(m.author()) ? renderUserText(m.text())
        : "File Diff".equals(m.author()) ? diffBlock(m.text()) : renderReplyTimeline(m, thinking, state, mockups);
    String author = m.author() == null || m.author().isBlank() ? "Generating" : m.author();
    if ("Nina".equals(author)) author = state.displayName();
    boolean userMessage = "Вы".equals(m.author());
    // User messages mirror the assistant layout on the right.
    boolean nina = "Nina".equals(m.author());
    VBox bubble = Ui.card(userMessage || nina ? "" : (thinking ? "Think" : author));
    if (nina) {
      FlowPane tags = avatarTags(state, m);
      if (!tags.getChildren().isEmpty()) bubble.getChildren().add(tags);
    }
    if (!userMessage || !m.text().isBlank()) bubble.getChildren().add(body);
    if (userMessage && !m.attachments().isEmpty())
      bubble.getChildren().add(SentAttachmentCards.create(m.attachments(), state.lightTheme.get()));
    MenuItem copyMessage = new MenuItem("Копировать сообщение (Markdown)");
    copyMessage.setOnAction(e -> SelectableTextFlow.copy(m.text()));
    NeuralContextMenu messageMenu = new NeuralContextMenu(copyMessage);
    bubble.setOnContextMenuRequested(e -> {
      messageMenu.show(bubble,e.getScreenX(),e.getScreenY()); e.consume();
    });
    for (ChatMessage change : legacyDiffs) {
      VBox inlineDiff = new VBox(6, Ui.label("File Diff", "card-title"), diffBlock(change.text()));
      inlineDiff.setMinWidth(0);
      inlineDiff.setFillWidth(true);
      bubble.getChildren().addAll(new Separator(), inlineDiff);
    }
    SelectableTextFlow.installMessage(bubble, m.text());
    bubble.getStyleClass().add(
        thinking ? "think-bubble" : (userMessage ? "user-bubble" : "assistant-bubble"));
    if (thinking) {
      bubble.setMaxWidth(680);
      UiStyles.thinkingBubble(bubble);
    }
    if (userMessage) {
      double preferred = Math.max(userBubbleWidth(m.text()),
          Math.min(720, 28 + m.attachments().size() * 72.0));
      bubble.setMinWidth(0);
      bubble.setPrefWidth(preferred);
      bubble.setMaxWidth(720);
      bubble.setPadding(new Insets(10, 14, 10, 14));
      UiStyles.userBubble(bubble);

      VBox message = new VBox(5, Ui.label("Вы", "card-title"), bubble);
      message.setAlignment(Pos.TOP_RIGHT);
      message.setMinWidth(0);
      message.setPrefWidth(preferred);
      message.setMaxWidth(720);
      if (m.hasVisibleContent()) message.getChildren().add(Ui.label(m.time().format(DateTimeFormatter.ofPattern("HH:mm")), "muted"));
      StackPane avatar = new StackPane(Ui.label("В", "card-title"));
      avatar.setMinSize(36,36); avatar.setPrefSize(36,36); avatar.setMaxSize(36,36);
      avatar.getStyleClass().add("chat-user-avatar");
      HBox row = new HBox(10, message, avatar);
      row.setAlignment(Pos.TOP_RIGHT);
      row.setFillHeight(false);
      return row;
    } else if (nina) {
      bubble.setPadding(new Insets(12));
      StackPane avatar = new StackPane(Icons.of("spark"));
      avatar.setMinSize(36,36); avatar.setPrefSize(36,36); avatar.setMaxSize(36,36);
      avatar.setStyle("-fx-background-color:#293044;-fx-background-radius:10;");
      VBox message = new VBox(5, Ui.label(author,"card-title"), bubble);
      if (m.hasVisibleContent()) message.getChildren().add(messageFooter(m));
      message.setMinWidth(0);
      HBox.setHgrow(message, Priority.ALWAYS);
      HBox row = new HBox(10,avatar,message);
      row.setAlignment(Pos.TOP_LEFT);
      return row;
    } else {
      return bubble;
    }
  }


  @Override protected void layoutChildren() {
    super.layoutChildren();
    if (dropOverlay != null) {
      dropOverlay.resizeRelocate(0, 0, getWidth(), getHeight());
      dropOverlay.toFront();
    }
  }

  private static FlowPane avatarTags(AppState state, ChatMessage message) {
    FlowPane tags = new FlowPane(6, 5);
    tags.setAlignment(Pos.CENTER_LEFT);
    for (var command : message.avatarCommands()) {
      if (state.showChatAnimations.get() && command.animation() != null) {
        Label tag = UiStyles.avatarTag("Animation: " + command.animation(), "#9bcaff", state.lightTheme.get());
        tags.getChildren().add(tag);
      }
      if (state.showChatExpressions.get() && command.expression() != null) {
        String color = AvatarLibrary.emotionColor(command.expression(), state.avatarEmotions.get(command.expression()));
        Label tag = UiStyles.avatarTag("Expression: " + command.expression(), color, state.lightTheme.get(), AvatarLibrary.emotionIcon(command.expression(), state.avatarEmotions.get(command.expression())));
        tags.getChildren().add(tag);
      }
    }
    return tags;
  }

  private static double userBubbleWidth(String value) {
    String text = value == null ? "" : value;
    double longest = 0;
    for (String line : text.split("\\R", -1)) {
      Text measure = new Text(line);
      measure.setFont(javafx.scene.text.Font.font(13));
      longest = Math.max(longest, measure.getLayoutBounds().getWidth());
    }
    // Account for the message padding and TextArea skin, without a large fixed minimum.
    return Math.max(84, Math.min(720, Math.ceil(longest) + 46));
  }

  /** Scrolls the conversation to the newest message immediately after send. */
  public void scrollToBottom() {
    if(javafx.application.Platform.isFxApplicationThread()) scroll.followBottom();
    else javafx.application.Platform.runLater(scroll::followBottom);
  }

  /**
   * Development mode: bottom area = plan approval panel (visible only while a plan is
   * pending) + the regular composer. The composer keeps its own padding.
   */
  public void attachComposer(Node composer, Node status) {
    planPanel.setVisible(false);
    planPanel.setManaged(false);
    VBox bottom = new VBox(6, status, planPanel, composer);
    bottom.setFillWidth(true);
    // Never compress the composer: otherwise its last row (the input) is laid out below
    // the window and clipped. The conversation ScrollPane is the part that may shrink.
    bottom.setMinHeight(Region.USE_PREF_SIZE);
    setBottom(bottom);
  }

  private void buildPlanPanel(AppState state) {
    Label title = Ui.label("План разработки", "muted");
    UiStyles.heading(title, false);
    planArea.setEditable(true);
    planArea.setWrapText(true);
    planArea.getStyleClass().add("body");
    planArea.setMaxWidth(Double.MAX_VALUE);
    planArea.setPrefRowCount(6);
    UiStyles.chatText(planArea, false);
    Label feedbackLabel = Ui.label("Что доработать:", "muted");
    planFeedback.setPromptText("Опишите, что изменить в плане (для кнопки «Доработать»)");
    planFeedback.setMaxWidth(Double.MAX_VALUE);
    HBox.setHgrow(planFeedback, Priority.ALWAYS);

    Button approve = new Button("Одобрить");
    Button revise = new Button("Доработать");
    Button reject = new Button("Отказаться");
    approve.setOnAction(e -> sendDecision(state, GenerationPipeline.PlanDecision.approve(planArea.getText())));
    revise.setOnAction(e -> {
      String feedback = planFeedback.getText().trim();
      if (feedback.isEmpty()) {
        planFeedback.setPromptText("Сначала опишите, что доработать в плане");
        return;
      }
      sendDecision(state, GenerationPipeline.PlanDecision.revise(feedback));
      planFeedback.clear();
    });
    reject.setOnAction(e -> sendDecision(state, GenerationPipeline.PlanDecision.reject()));
    HBox actions = new HBox(8, feedbackLabel, planFeedback, approve, revise, reject);
    actions.setAlignment(Pos.CENTER_LEFT);
    actions.setMaxWidth(Double.MAX_VALUE);

    planPanel.getChildren().addAll(title, planArea, actions);
    planPanel.setPadding(new Insets(10, 12, 0, 12));
    planPanel.setFillWidth(true);
    // The panel exists only while the pipeline waits for a plan decision.
    state.pendingPlan.addListener(
        (o, old, plan) ->
            javafx.application.Platform.runLater(() -> {
              boolean present = plan != null && !plan.isBlank();
              if (present) planArea.setText(plan);
              planPanel.setVisible(present);
              planPanel.setManaged(present);
              if (present) scrollToBottom();
            }));
  }

  private void sendDecision(AppState state, GenerationPipeline.PlanDecision decision) {
    Consumer<GenerationPipeline.PlanDecision> handler = state.planDecisionHandler;
    if (handler == null) {
      System.out.println("[Plan] decision dropped: no handler wired");
      return;
    }
    // Hide immediately; the pipeline will show a new plan on the next PLAN event.
    state.pendingPlan.set(null);
    handler.accept(decision);
  }

  /**
   * File-tool approval as an inline chat block (not a modal dialog). The calling pipeline
   * thread blocks until the user presses "Подтвердить" or "Отклонить" in the chat.
   */
  public FilePermissionDecision awaitFilePermission(FilePermissionRequest request, AppState state) {
    CompletableFuture<FilePermissionDecision> decision = new CompletableFuture<>();
    Runnable show = () -> {
      try {
        if (decision.isDone()) return;
        // The switch may have changed while the FX task was queued.
        if (request.canAutoConfirm() && state.fileToolApprovalMode.get() == FileToolApprovalMode.AUTO_CONFIRM) {
          decision.complete(FilePermissionDecision.AUTOMATIC);
          return;
        }
        Node card = permissionCard(request, decision, state);
        if (decision.isDone()) return;
        pendingPermissionCard = card;
        conversation.getChildren().add(card);
        scroll.contentChanged();
        scrollToBottom();
      } catch (Throwable e) {
        pendingPermissionCard = null;
        decision.complete(FilePermissionDecision.DENIED);
      }
    };
    if (javafx.application.Platform.isFxApplicationThread()) show.run();
    else javafx.application.Platform.runLater(show);
    try {
      return decision.get();
    } catch (InterruptedException e) {
      decision.complete(FilePermissionDecision.DENIED);
      Thread.currentThread().interrupt();
      return FilePermissionDecision.DENIED;
    } catch (java.util.concurrent.ExecutionException e) {
      return FilePermissionDecision.DENIED;
    }
  }

  /** Inline approval card; after the decision it stays in the chat as a record. */
  private Node permissionCard(FilePermissionRequest request, CompletableFuture<FilePermissionDecision> decision, AppState state) {
    String action = switch (request.operation()) {
      case "command" -> "Выполнить команду";
      case "read" -> "Прочитать файл";
      case "write" -> "Записать файл";
      case "edit" -> "Изменить файл";
      case "patch", "apply_patch" -> "Применить изменение";
      case "grep" -> "Поиск внутри файлов";
      case "delete" -> "Удалить файл или папку";
      default -> request.operation();
    };
    Label title = Ui.label("Запрос доступа · " + action, "muted");
    UiStyles.heading(title, false);
    Label pathLabel = Ui.label(request.path(), "muted");
    pathLabel.setWrapText(true);
    pathLabel.setStyle("-fx-font-family:'Consolas';-fx-font-size:12px;");
    Node details = permissionDetails(request);

    Button approve = new Button("Подтвердить");
    Button deny = new Button("Отклонить");
    HBox actions = new HBox(8, approve, deny);
    actions.setAlignment(Pos.CENTER_LEFT);

    VBox card = new VBox(8, title, pathLabel, details, actions);
    card.setFillWidth(true);
    card.setPadding(new Insets(10, 12, 10, 12));
    card.getStyleClass().add("assistant-bubble");

    Consumer<Boolean> resolve = accepted -> {
      if (decision.isDone()) return;
      title.setText((accepted ? "Подтверждено · " : "Отклонено · ") + action);
      decision.complete(accepted ? FilePermissionDecision.MANUAL : FilePermissionDecision.DENIED);
    };
    approve.setOnAction(e -> resolve.accept(true));
    deny.setOnAction(e -> resolve.accept(false));
    javafx.beans.value.ChangeListener<FileToolApprovalMode> autoListener = (o, old, value) -> {
      if (value == FileToolApprovalMode.AUTO_CONFIRM && request.canAutoConfirm() && !decision.isDone()) {
        title.setText("Автоподтверждено · " + action);
        decision.complete(FilePermissionDecision.AUTOMATIC);
      }
    };
    state.fileToolApprovalMode.addListener(autoListener);
    decision.whenComplete((accepted, error) -> {
      Runnable cleanup = () -> {
        state.fileToolApprovalMode.removeListener(autoListener);
        approve.setDisable(true);
        deny.setDisable(true);
        if ((accepted == null || !accepted.allowed()) && title.getText().startsWith("Запрос доступа"))
          title.setText("Отменено · " + action);
        if (pendingPermissionCard == card) pendingPermissionCard = null;
      };
      if (javafx.application.Platform.isFxApplicationThread()) cleanup.run();
      else javafx.application.Platform.runLater(cleanup);
    });
    return card;
  }

  /**
   * Permission details rendered with code highlighting. Sections of the details text
   * ("--- CURRENT ---", "--- PROPOSED ---", "--- OLD ---", "--- NEW ---") become labelled
   * code blocks; anything without sections stays a plain selectable text.
   */
  private static Node permissionDetails(FilePermissionRequest request) {
    String details = request.details() == null ? "" : request.details();
    String lang = languageForPath(request.path());
    Pattern section = Pattern.compile("(?m)^---\\s*(.+?)\\s*---\\s*$");
    Matcher first = section.matcher(details);
    if (!first.find()) return selectableText(details, false);

    VBox box = new VBox(6);
    box.setFillWidth(true);
    Matcher matcher = section.matcher(details);
    int from = 0;
    while (matcher.find()) {
      if (matcher.start() > from) {
        String head = details.substring(from, matcher.start()).strip();
        if (!head.isBlank()) box.getChildren().add(selectableText(head, false));
      }
      Label tag = Ui.label(matcher.group(1), "muted");
      int bodyStart = matcher.end();
      int bodyEnd = details.length();
      Matcher next = section.matcher(details);
      if (next.find(bodyStart)) bodyEnd = next.start();
      String body = details.substring(bodyStart, bodyEnd).strip();
      box.getChildren().add(tag);
      box.getChildren().add("DIFF".equals(matcher.group(1)) ? diffBlock(body) : codeBlock(lang, body.isEmpty() ? "(пусто)" : body));
      from = bodyEnd;
    }
    if (from < details.length()) {
      String tail = details.substring(from).strip();
      if (!tail.isBlank()) box.getChildren().add(selectableText(tail, false));
    }
    return box;
  }

  private static Node messageFooter(ChatMessage message) {
    Button copy = new Button("", Icons.of("copy"));
    copy.setTooltip(new Tooltip("Копировать всё сообщение (Markdown)"));
    copy.setAccessibleText("Копировать сообщение");
    copy.setStyle("-fx-background-color:transparent;-fx-border-color:transparent;-fx-padding:2 5;-fx-cursor:hand;");
    copy.setOnAction(e -> SelectableTextFlow.copy(message.text()));
    HBox footer = new HBox(8, Ui.label(message.time().format(DateTimeFormatter.ofPattern("HH:mm")),"muted"), copy);
    footer.setAlignment(Pos.CENTER_LEFT);
    return footer;
  }

  /** Text and actual file changes share the same message bubble in chronological order. */
  private Node renderReplyTimeline(ChatMessage message, boolean thinking, AppState state, MockupRenderer.Session mockups) {
    boolean showActivities=state.showChatToolCalls.get(), showActions=state.showChatActions.get(), yellow=state.showChatRecoverableErrors.get(), red=state.showChatFatalErrors.get();
    if (message.inlineDiffs().stream().noneMatch(d -> d.action()!=null ? showActions : d.issue()!=null ? (d.issue().retryable()?yellow:red) : !d.activity() || showActivities))
      return renderMessage(message.text(), thinking, state.lightTheme.get(), mockups);
    VBox timeline = new VBox(10);
    timeline.setMinWidth(0);
    timeline.setFillWidth(true);
    for (ChatDiffLayout.Part part : ChatDiffLayout.timeline(message, showActivities,yellow,red,showActions)) {
      if (part.action()!=null) {
        ToolActionCard card = actionCards.computeIfAbsent(part.action().id(), id -> new ToolActionCard(ChatPage::diffBlock));
        card.update(part.action(), state.lightTheme.get());
        timeline.getChildren().add(card);
      } else if (part.issue()!=null) {
        timeline.getChildren().add(issueCard(part.issue(),state.lightTheme.get()));
      } else if (part.activity()) {
        Label activity = Ui.label("Tool called: " + part.text(), "muted");
        activity.setWrapText(true);
        activity.setStyle("-fx-border-color: -fx-text-base-color; -fx-border-radius: 7; -fx-background-radius: 7; -fx-padding: 4 10; -fx-font-size: 11px;");
        timeline.getChildren().add(activity);
      } else if (!part.diff()) {
        timeline.getChildren().add(renderMessage(part.text(), thinking, state.lightTheme.get(), mockups));
      } else {
        VBox inlineDiff = new VBox(6, Ui.label("File Diff", "card-title"), diffBlock(part.text()));
        inlineDiff.setMinWidth(0);
        inlineDiff.setFillWidth(true);
        timeline.getChildren().add(inlineDiff);
      }
    }
    return timeline;
  }

  private static Node issueCard(AgentIssue issue, boolean light) {
    String color = issue.retryable() ? (light?"#805600":"#f5cf69") : (light?"#a51d30":"#ff9ca8");
    Label title = new Label(issue.title()), detail = new Label(issue.detail());
    title.setWrapText(true); detail.setWrapText(true);
    title.setStyle("-fx-font-weight:bold;-fx-font-size:12px;-fx-text-fill:"+color+";");
    detail.setStyle("-fx-font-size:11px;-fx-text-fill:"+color+";");
    VBox box=new VBox(2,title,detail); box.setMinWidth(0);
    box.setStyle("-fx-padding:6 9;-fx-background-radius:6;-fx-border-radius:6;-fx-border-color:"+color+";-fx-background-color:"+(issue.retryable()?"rgba(210,160,20,0.10)":"rgba(220,50,70,0.10)")+";");
    return box;
  }

  private static Node diffBlock(String diff) {
    VBox rows = new VBox(1);
    int added = 0, removed = 0;
    for (String line : diff.split("\\n", -1)) {
      boolean header = line.startsWith("--- ") || line.startsWith("+++ ") || line.startsWith("@@");
      boolean plus = !header && line.startsWith("+");
      boolean minus = !header && line.startsWith("-");
      if (plus) added++; if (minus) removed++;
      Label row = new Label(line);
      row.setMaxWidth(Double.MAX_VALUE);
      row.setStyle("-fx-font-family:Consolas;-fx-font-size:12px;-fx-padding:2 7;" +
          (plus ? "-fx-background-color:#214c38;-fx-text-fill:#a6efb4;" : minus ? "-fx-background-color:#522b35;-fx-text-fill:#ffacb7;" : header ? "-fx-background-color:#29354a;-fx-text-fill:#bcd0ee;" : ""));
      rows.getChildren().add(row);
    }
    ScrollPane scroll = new ScrollPane(rows);
    scroll.setFitToWidth(true); scroll.setMaxHeight(420); scroll.setPrefViewportHeight(Math.min(400, rows.getChildren().size()*22));
    Button copy = new Button("Копировать diff");
    copy.setOnAction(e -> { javafx.scene.input.ClipboardContent content = new javafx.scene.input.ClipboardContent(); content.putString(diff); javafx.scene.input.Clipboard.getSystemClipboard().setContent(content); });
    return new VBox(6, new HBox(10, Ui.label("+" + added + " / −" + removed, "muted"), copy), scroll);
  }

  /** Picks a syntax-highlighting language from the target file extension. */
  private static String languageForPath(String path) {
    String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
    if (p.endsWith(".html") || p.endsWith(".htm")) return "html";
    if (p.endsWith(".css")) return "css";
    if (p.endsWith(".js")) return "javascript";
    if (p.endsWith(".ts")) return "typescript";
    if (p.endsWith(".py")) return "python";
    if (p.endsWith(".java")) return "java";
    if (p.endsWith(".json")) return "json";
    if (p.endsWith(".xml") || p.endsWith(".yml") || p.endsWith(".yaml")) return "xml";
    return "code";
  }

  /** User input is literal: pasted code, indentation and soft line breaks are not Markdown. */
  private static Node renderUserText(String value) {
    Text token = new Text(value);
    UiStyles.chatInline(token, false, false);
    TextFlow flow = new TextFlow(token);
    flow.setMinWidth(0);
    flow.setMaxWidth(Double.MAX_VALUE);
    flow.setLineSpacing(2);
    SelectableTextFlow.install(flow);
    return flow;
  }

  /** Parse complete Markdown blocks, including the currently streamed tail. */
  private static Node renderMessage(String value, boolean thinking, boolean light, MockupRenderer.Session mockups) {
    return ChatMarkdownRenderer.render(value, thinking, light, (lang, source) ->
        !thinking && "neuralsoul-html".equals(lang) ? mockups.renderHtml(source,light) : codeBlock(lang,source), text -> {
      if (text == null || text.isEmpty()) return selectableText("", thinking);
      Text token = new Text(text);
      UiStyles.chatInline(token, thinking, false);
      TextFlow flow = new TextFlow(token);
      flow.setMinWidth(0);
      flow.setMaxWidth(Double.MAX_VALUE);
      flow.setLineSpacing(2);
      SelectableTextFlow.install(flow);
      return flow;
    });
  }

  private static TextArea selectableText(String text, boolean thinking) {
    TextArea area = new TextArea(text);
    area.setEditable(false);
    area.setWrapText(true);
    area.setFocusTraversable(true);
    area.getStyleClass().addAll("body", "chat-text");
    area.setMaxWidth(Double.MAX_VALUE);
    VBox.setVgrow(area, Priority.NEVER);
    UiStyles.chatText(area, thinking);

    // The chat ScrollPane owns vertical scrolling. A message TextArea therefore must
    // not reserve a fixed/capped viewport of its own: its height follows the actual
    // wrapped text and the surrounding card follows that height automatically.
    // Recalculate only when the available width really changes, so resizing works
    // without creating a width <-> height feedback loop while tokens are streaming.
    area.widthProperty().addListener((obs, oldWidth, newWidth) -> {
      double width = newWidth == null ? 0 : newWidth.doubleValue();
      if (width > 40 && Math.abs(width - oldWidth.doubleValue()) > 0.5) {
        fitTextAreaToContent(area, text, width);
      }
    });
    javafx.application.Platform.runLater(() -> {
      double width = area.getWidth();
      fitTextAreaToContent(area, text, width > 40 ? width : 820);
    });
    // Compact first layout before the real control width is known.
    fitTextAreaToContent(area, text, 820);
    return area;
  }

  private static void fitTextAreaToContent(TextArea area, String value, double width) {
    String text = value == null ? "" : value;
    double usableWidth = Math.max(80, width - 12);

    Text measure = new Text(text.isEmpty() ? " " : text);
    measure.setFont(area.getFont());
    measure.setWrappingWidth(usableWidth);
    double textHeight = Math.ceil(measure.getLayoutBounds().getHeight());

    // A few pixels are kept for the TextArea skin/caret. There is deliberately no
    // upper cap: long answers grow and are scrolled by the conversation ScrollPane.
    double height = Math.max(30, textHeight + 10);
    area.setPrefHeight(height);
    area.setMinHeight(height);
    area.setMaxHeight(height);
  }

  private static Node codeBlock(String language, String code) {
    String lang = language == null || language.isBlank() ? "code" : language.trim();
    String clean = code == null ? "" : code;
    if (clean.startsWith("\n")) clean = clean.substring(1);
    if (clean.endsWith("\n")) clean = clean.substring(0, clean.length() - 1);

    Label tag = Ui.label(lang, "muted");
    Button copy = new Button("Копировать");
    String finalClean = clean;
    copy.setOnAction(e -> {
      ClipboardContent content = new ClipboardContent();
      content.putString(finalClean);
      Clipboard.getSystemClipboard().setContent(content);
    });
    HBox head = new HBox(8, tag, Ui.spacer(), copy);
    head.setAlignment(Pos.CENTER_LEFT);

    TextFlow codeFlow = highlightedCode(clean, lang);
    codeFlow.setLineSpacing(1.5);
    // TextFlow hitTest/rangeShape in JavaFX 17 do not account for its padding.
    // Keep the selectable text at (0,0) and put the visual padding on its parent.
    codeFlow.setPadding(Insets.EMPTY);
    SelectableTextFlow.install(codeFlow);
    StackPane codeContent = new StackPane(codeFlow);
    codeContent.setAlignment(Pos.TOP_LEFT);
    codeContent.setPadding(new Insets(10, 12, 10, 12));
    UiStyles.codeFlow(codeContent);

    ScrollPane codeScroll = new ScrollPane(codeContent);
    codeScroll.setFitToHeight(false);
    codeScroll.setFitToWidth(false);
    codeScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
    codeScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);

    // Size the viewport from the actual monospace line height rather than
    // reserving two or more rows for a one-line command. Cap long snippets.
    Text line = new Text("Ag");
    line.setFont(javafx.scene.text.Font.font("Consolas", 12));
    double lineHeight = Math.ceil(line.getLayoutBounds().getHeight());
    double maxHeight = 20 + 20 * lineHeight + 19 * codeFlow.getLineSpacing();
    double contentHeight = Math.max(20 + lineHeight, Math.ceil(codeContent.prefHeight(-1)));
    codeScroll.setPrefViewportHeight(Math.min(contentHeight, maxHeight));
    codeScroll.setMaxWidth(Double.MAX_VALUE);
    UiStyles.codeScroll(codeScroll);

    VBox box = new VBox(4, head, codeScroll);
    box.setFillWidth(true);
    box.setPadding(new Insets(6));
    UiStyles.codeBox(box);
    return box;
  }


  private static TextFlow highlightedCode(String code, String language) {
    TextFlow flow = new TextFlow();
    Pattern pattern = syntaxPattern(language);
    Matcher matcher = pattern.matcher(code);
    int last = 0;
    while (matcher.find()) {
      if (matcher.start() > last) addCodeText(flow, code.substring(last, matcher.start()), "#e7eaf0");
      String color = "#e7eaf0";
      if (matcher.group("COMMENT") != null) color = "#6f7d8f";
      else if (matcher.group("STRING") != null) color = "#9ad17b";
      else if (matcher.group("NUMBER") != null) color = "#e5b567";
      else if (matcher.group("KEYWORD") != null) color = "#c792ea";
      else if (matcher.group("TYPE") != null) color = "#82aaff";
      else if (matcher.group("ANNOTATION") != null) color = "#ffcb6b";
      addCodeText(flow, matcher.group(), color);
      last = matcher.end();
    }
    if (last < code.length()) addCodeText(flow, code.substring(last), "#e7eaf0");
    return flow;
  }

  private static void addCodeText(TextFlow flow, String value, String color) {
    Text text = new Text(value);
    // Use the same font before the first CSS pass, so prefHeight is accurate.
    text.setFont(javafx.scene.text.Font.font("Consolas", 12));
    UiStyles.codeToken(text, color);
    flow.getChildren().add(text);
  }

  private static Pattern syntaxPattern(String language) {
    String lang = language == null ? "" : language.toLowerCase();
    String keywords;
    String types;
    if (lang.contains("python") || lang.equals("py")) {
      keywords = "and|as|assert|async|await|break|class|continue|def|del|elif|else|except|False|finally|for|from|global|if|import|in|is|lambda|None|nonlocal|not|or|pass|raise|return|True|try|while|with|yield";
      types = "str|int|float|bool|list|dict|set|tuple|bytes|object";
    } else if (lang.contains("javascript") || lang.equals("js") || lang.contains("typescript") || lang.equals("ts")) {
      keywords = "break|case|catch|class|const|continue|debugger|default|delete|do|else|export|extends|finally|for|from|function|if|import|in|instanceof|let|new|return|static|super|switch|this|throw|try|typeof|var|void|while|with|yield|async|await";
      types = "string|number|boolean|any|unknown|never|object|Array|Promise|Map|Set";
    } else {
      keywords = "abstract|assert|boolean|break|byte|case|catch|char|class|const|continue|default|do|double|else|enum|extends|final|finally|float|for|goto|if|implements|import|instanceof|int|interface|long|native|new|package|private|protected|public|return|short|static|strictfp|super|switch|synchronized|this|throw|throws|transient|try|void|volatile|while|var|record|sealed|permits|namespace|using|async|await|override|virtual";
      types = "String|Integer|Long|Double|Float|Boolean|Object|List|Map|Set|Collection|Optional|Stream|Task|DateTime|Exception|RuntimeException";
    }
    String regex =
        "(?<COMMENT>//[^\\n]*|/\\*[\\s\\S]*?\\*/|#[^\\n]*)"
            + "|(?<STRING>\\\"(?:\\\\.|[^\\\"\\\\])*\\\"|'(?:\\\\.|[^'\\\\])*')"
            + "|(?<NUMBER>\\b(?:0x[0-9A-Fa-f]+|\\d+(?:\\.\\d+)?)\\b)"
            + "|(?<ANNOTATION>@[A-Za-z_$][\\w$]*)"
            + "|(?<KEYWORD>\\b(?:" + keywords + ")\\b)"
            + "|(?<TYPE>\\b(?:" + types + ")\\b)";
    return Pattern.compile(regex);
  }

}
