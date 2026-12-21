package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import com.neuralsoul.model.ContextUsage;
import com.neuralsoul.model.ModelRole;
import java.text.NumberFormat;
import java.util.Locale;
import javafx.animation.*;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.*;
import javafx.scene.AccessibleRole;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.*;
import javafx.stage.Popup;
import javafx.stage.Screen;
import javafx.util.Duration;

/** Main LLM context gauge and a live, keyboard-accessible details popup. */
public final class ContextIndicator extends Button {
  private final AppState state;
  private final Meter small = new Meter(36, 3.5);
  private final Meter large = new Meter(92, 6);
  private final Popup popup = new Popup();
  private final VBox panel = new VBox(10);
  private final ScrollPane scroll = new ScrollPane(panel);
  private final Label model = new Label(), status = new Label(), total = new Label();
  private final Label note = new Label(), server = new Label();
  private final Label[] values = new Label[12];
  private final Label options = new Label();
  private final Tooltip tooltip = new Tooltip();
  private final NumberFormat numbers = NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU"));

  public ContextIndicator(AppState state) {
    this.state = state;
    setGraphic(small);
    setAccessibleRole(AccessibleRole.BUTTON);
    setTooltip(tooltip);
    setStyle("-fx-background-color: transparent; -fx-border-color: transparent; -fx-padding: 2;");
    setMinSize(40,40);
    setPrefSize(40,40);
    setMaxSize(40,40);
    setOnAction(e -> toggle());
    buildPopup();
    state.contextUsage.addListener((obs, oldValue, value) -> update(false));
    state.lightTheme.addListener((obs, oldValue, value) -> update(true));
    state.systemRunning.addListener((obs, oldValue, value) -> update(false));
    state.forceAnswerRecovery.addListener((obs, oldValue, value) -> update(false));
    state.activeProfile.addListener((obs, oldValue, value) -> update(false));
    state.memorySettings.summarizeOnContextFull.addListener((obs, oldValue, value) -> update(false));
    state.models.addListener((javafx.collections.ListChangeListener<com.neuralsoul.model.ModelAssignment>) change -> update(false));
    sceneProperty().addListener((obs, oldValue, value) -> { if (value == null) popup.hide(); });
    update(true);
  }

  private void buildPopup() {
    Label heading = new Label("Контекст Main LLM");
    heading.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;");
    Button close = new Button("×");
    close.setAccessibleText("Закрыть информацию о контексте");
    close.setOnAction(e -> popup.hide());
    Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox top = new HBox(heading, spacer, close); top.setAlignment(Pos.CENTER_LEFT);
    model.setWrapText(true); model.setMaxWidth(330);
    status.setWrapText(true);
    total.setWrapText(true);
    total.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
    VBox overview = new VBox(4, status, total); overview.setAlignment(Pos.CENTER_LEFT);
    HBox hero = new HBox(14, large, overview); hero.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(overview,Priority.ALWAYS);
    panel.getChildren().addAll(top, model, hero, new Separator());
    GridPane table = new GridPane(); table.setHgap(12); table.setVgap(6);
    ColumnConstraints left = new ColumnConstraints(); left.setHgrow(Priority.ALWAYS);
    ColumnConstraints right = new ColumnConstraints(); right.setHalignment(HPos.RIGHT);
    table.getColumnConstraints().addAll(left,right);
    String[] names = {"Системный промпт", "История диалога", "Сводка истории",
        "Долговременная память", "Текущий запрос", "Инструменты и агенты",
        "Сгенерировано", "Служебные токены", "Свободно", "Резерв ответа",
        "Доступно для ввода", "Лимит генерации"};
    for(int i=0;i<names.length;i++) {
      Label label = new Label(names[i]);
      values[i] = new Label("—");
      values[i].setStyle("-fx-font-weight: bold;");
      table.addRow(i,label,values[i]);
    }
    options.setWrapText(true); note.setWrapText(true); server.setWrapText(true);
    panel.getChildren().addAll(table,new Separator(),options,server,note);
    panel.setPadding(new Insets(14));
    panel.setPrefWidth(350);
    scroll.setFitToWidth(true);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    scroll.setPrefViewportWidth(370);
    scroll.setStyle("-fx-background-insets: 0; -fx-padding: 0;");
    popup.getContent().add(scroll);
    popup.setAutoHide(true); popup.setAutoFix(true); popup.setHideOnEscape(true);
  }

  private void toggle() {
    if(popup.isShowing()) { popup.hide(); return; }
    Bounds b = localToScreen(getBoundsInLocal());
    if(b == null || getScene() == null) return;
    update(false);
    Screen screen = Screen.getScreensForRectangle(b.getMinX(), b.getMinY(), b.getWidth(), b.getHeight())
        .stream().findFirst().orElse(Screen.getPrimary());
    Rectangle2D area = screen.getVisualBounds();
    scroll.setPrefViewportWidth(Math.min(350,area.getWidth()-26));
    panel.setPrefWidth(Math.min(350,area.getWidth()-26));
    scroll.setPrefViewportHeight(Math.min(panel.prefHeight(Math.min(350,area.getWidth()-26))+4, Math.min(610,area.getHeight()-32)));
    popup.show(getScene().getWindow(), b.getMaxX()-365, b.getMaxY()+8);
  }

  private String n(int value) { return numbers.format(value); }

  private void update(boolean themeChanged) {
    ContextUsage u = state.contextUsage.get();
    boolean known = u != null && u.known() && u.capacity() > 0;
    boolean light = state.lightTheme.get();
    double fraction = known ? u.usedFraction() : 0;
    String pct = known ? Math.round(fraction*100) + "%" : "—";
    Color accent = Color.web(fraction >= .90 ? (light?"#B94565":"#E47B91")
        : fraction >= .75 ? (light?"#A56A19":"#E7B866") : (light?"#7157D9":"#8B76F4"));
    Color track = Color.web(light?"#DADDE8":"#30364B");
    small.update(fraction,pct,accent,track,light);
    String summary = known ? "Контекст: " + n(u.used()) + " / " + n(u.capacity()) + " токенов (оценка)"
        : "Контекст Main LLM: нет измерений";
    tooltip.setText(summary);
    setAccessibleText(summary + ". Открыть подробности.");
    if(themeChanged) {
      String fg = light?"#242638":"#E6E8F4", bg = light?"#F6F7FC":"#191E2C";
      panel.setStyle("-fx-background-color: "+bg+"; -fx-border-color: "+(light?"#DADDE8":"#41485D")
          +"; -fx-border-radius: 12; -fx-background-radius: 12; -fx-text-base-color: "+fg+";");
      styleLabels(panel,fg);
      scroll.setStyle("-fx-background: "+bg+"; -fx-background-color: "+bg+"; -fx-background-insets: 0; -fx-padding: 0;");
    }
    if (!known) {
      var configured = state.models.stream().filter(m -> m.generalModel() && m.enabled.get()
          && m.roles.contains(ModelRole.MAIN_LLM)).findFirst().orElse(null);
      model.setText(configured == null ? "Main LLM не выбрана" : configured.name);
      status.setText("Нет измерений");
      total.setText(configured == null ? "—" : "Лимит: "+n(configured.ctxSize.get()));
      for (Label value : values) value.setText("—");
      server.setText("");
      options.setText("Автосуммаризация: "+on(state.memorySettings.summarizeOnContextFull.get())
          +"\nПринудительное восстановление: "+on(state.forceAnswerRecovery.get()));
      note.setText("Запустите систему, чтобы рассчитать контекст.");
    } else {
      model.setText(u.modelKey() + " · " + u.profile());
      status.setText(!state.systemRunning.get() ? "Система остановлена · сохранённая оценка"
          : u.generating() ? "Текущий запрос · "+u.mode() : "Оценка следующего запроса · "+u.mode());
      total.setText(n(u.used())+" / "+n(u.capacity())+" ток.");
      int[] counts = {u.system(),u.history(),u.summary(),u.memory(),u.request(),u.tools(),
          u.generated(),u.overhead(),u.free(),u.effectiveReserve(),u.freeForInput(),u.outputLimit()};
      for(int i=0;i<counts.length;i++) values[i].setText(n(counts[i]));
      options.setText("Сообщений в контексте: "+u.historyMessages()+" · Суммаризаций: "+u.summaryCount()
          +"\nАвтосуммаризация: "+on(state.memorySettings.summarizeOnContextFull.get())
          +"\nПринудительное восстановление: "+on(state.forceAnswerRecovery.get()));
      server.setText(u.actualInput() == null ? "Сервер не передал счётчики токенов."
          : "Последний измеренный вызов Main LLM:\n"+n(u.actualInput())+" вход · "+n(u.actualOutput())+" выход");
      note.setText("Токены приблизительные. Лимит — настройка Main LLM, не измерение KV-кэша. Память и инструменты учитываются при вызове."
          +(u.imageCount()>0?" Изображений: "+u.imageCount()+". Их токены не учтены.":"")
          +" Скрытое рассуждение может не учитываться.");
    }
    large.update(fraction,pct,accent,track,light);
  }

  private static String on(boolean value) { return value?"Вкл.":"Выкл."; }
  private static void styleLabels(javafx.scene.Parent parent,String fg) {
    for (javafx.scene.Node child : parent.getChildrenUnmodifiable()) {
      if(child instanceof Label label) label.setTextFill(Color.web(fg));
      if(child instanceof javafx.scene.Parent nested) styleLabels(nested,fg);
    }
  }

  private static final class Meter extends StackPane {
    final Circle track;
    final Arc fill;
    final Label percent = new Label();
    final DoubleProperty fraction = new SimpleDoubleProperty();
    Timeline animation;
    double target = -1;
    Meter(double size,double width) {
      double r = (size-width)/2;
      track = new Circle(r); track.setFill(Color.TRANSPARENT); track.setStrokeWidth(width);
      fill = new Arc(0,0,r,r,90,0); fill.setType(ArcType.OPEN); fill.setFill(Color.TRANSPARENT);
      fill.setStrokeWidth(width); fill.setStrokeLineCap(StrokeLineCap.ROUND);
      // Arc bounds depend on angle; use an unmanaged arc at the same fixed center as the track.
      track.setManaged(false); fill.setManaged(false);
      track.setCenterX(size/2); track.setCenterY(size/2);
      fill.setCenterX(size/2); fill.setCenterY(size/2);
      percent.setStyle("-fx-font-size: "+(size>50?22:10)+"px; -fx-font-weight: bold;");
      getChildren().addAll(track,fill,percent);
      setMinSize(size,size); setPrefSize(size,size); setMaxSize(size,size);
      fraction.addListener((obs,old,value)->{
        fill.setLength(-360*value.doubleValue());
        fill.setVisible(value.doubleValue()>0);
      });
      fill.setVisible(false); setMouseTransparent(true);
    }
    void update(double value,String text,Color accent,Color free,boolean light) {
      track.setStroke(free); fill.setStroke(accent);
      percent.setText(text); percent.setTextFill(Color.web(light?"#34304C":"#E6E0FF"));
      if (Math.abs(target-value)<0.000001) return;
      target=value;
      if(animation!=null) animation.stop();
      animation = new Timeline(new KeyFrame(Duration.millis(200),new KeyValue(fraction,value,Interpolator.EASE_BOTH)));
      animation.play();
    }
  }
}
