package com.neuralsoul.ui.pages;

import com.neuralsoul.avatar.*;
import com.neuralsoul.model.AppState;
import com.neuralsoul.service.audio.LipSyncService;
import com.neuralsoul.ui.components.Ui;
import com.neuralsoul.ui.components.FormulaHighlightPane;
import com.neuralsoul.ui.styles.UiStyles;
import java.util.*;
import javafx.animation.*;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.chart.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import javafx.stage.StageStyle;
import javafx.stage.Window;

/** VTube Studio connection, animation library and live procedural preview. */
public final class AvatarPage extends VBox {
  private final AvatarRuntime runtime;
  private final AppState state;
  private final Runnable save;
  private final Label status=new Label();
  private final Label error=new Label();
  private final Label values=new Label();
  private final TextArea formula=new TextArea();
  private final TextField seconds=new TextField("3");
  private final TextField name=new TextField("head_shake_formula");
  private final CheckBox loop=new CheckBox("Зациклить");
  private final CheckBox live=new CheckBox("Обновлять формулы при редактировании");
  private final ComboBox<String> library=new ComboBox<>();
  private final NumberAxis timeAxis=new NumberAxis(), valueAxis=new NumberAxis();
  private final LineChart<Number,Number> chart=new LineChart<>(timeAxis,valueAxis);
  private TextArea promptInstruction;
  private boolean previewing;
  private boolean loading;
  private final PauseTransition debounce=new PauseTransition(Duration.millis(350));
  public AvatarPage(AppState state,AvatarRuntime runtime,Runnable save){
    this.state=state;this.runtime=runtime;this.save=save;
    setPadding(new Insets(22));setSpacing(12);
    TextField uri=new TextField(state.avatarUri.get());
    uri.textProperty().addListener((o,a,b)->state.avatarUri.set(b));
    ComboBox<Integer> fps=new ComboBox<>();fps.getItems().setAll(30,60);fps.setValue(state.avatarFps.get()==30?30:60);
    fps.setOnAction(e->{if(fps.getValue()!=null){state.avatarFps.set(fps.getValue());runtime.setFps(fps.getValue());save.run();}});
    CheckBox idle=new CheckBox("Idle-анимация");idle.setSelected(state.avatarIdle.get());idle.setOnAction(e->{state.avatarIdle.set(idle.isSelected());runtime.setIdleEnabled(idle.isSelected());save.run();});
    status.setWrapText(true);error.setWrapText(true);values.setWrapText(true);
    styleDiagnostic(error);
    error.visibleProperty().bind(error.textProperty().isNotEmpty());
    error.managedProperty().bind(error.visibleProperty());
    error.textProperty().addListener((o,a,b)->error.setStyle("Анимация сохранена".equals(b)?"-fx-text-fill:#79d9a0;-fx-font-weight:bold;":DIAGNOSTIC_STYLE));
    Label connectionError=diagnostic("");
    connectionError.setVisible(false);
    connectionError.managedProperty().bind(connectionError.visibleProperty());
    connectionError.visibleProperty().bind(connectionError.textProperty().isNotEmpty());
    HBox.setHgrow(uri,Priority.ALWAYS);
    Label connectionState=Ui.label("","body");connectionState.textProperty().bind(status.textProperty());
    status.textProperty().addListener((o,a,b)->styleConnectionStatus(status,b));
    VBox connection=new VBox(14,
      Ui.card("VTube Studio",Ui.row(Ui.label("WebSocket API","muted"),Ui.spacer(),connectionState),Ui.label("Адрес сервера","tiny"),
        Ui.row(uri,Ui.button("Подключить","play",()->{try{runtime.connect(uri.getText());save.run();connectionError.setText("");error.setText("");}catch(Exception ex){connectionError.setText(String.valueOf(ex.getMessage()));}}),Ui.button("Отключить","stop",()->{previewing=false;runtime.disconnect();connectionError.setText("");})),connectionError),
      Ui.card("Поведение персонажа",Ui.row(Ui.label("Частота обновления","body"),Ui.spacer(),fps),hint("30 FPS снижает частоту отправки параметров, не замедляя анимацию."),new Separator(),idle,
        Ui.row(Ui.spacer(),Ui.button("Сбросить движения","refresh",()->{previewing=false;runtime.stop();}))));
    promptInstruction=new TextArea();promptInstruction.setEditable(false);promptInstruction.setWrapText(true);promptInstruction.setPrefRowCount(8);
    refreshPromptInstruction();
    connection.getChildren().add(Ui.card("Управление аватаром из промпта",
      hint("Скопируйте инструкцию в системный промпт Main LLM. Названия берутся из текущих библиотек. Команды выполняются после финального ответа и не озвучиваются."),
      promptInstruction,Ui.row(Ui.spacer(),Ui.button("Копировать инструкцию","file",()->{
        var clipboard=new javafx.scene.input.ClipboardContent();clipboard.putString(promptInstruction.getText());javafx.scene.input.Clipboard.getSystemClipboard().setContent(clipboard);
      }))));
    VBox emotionRows=new VBox(8);
    Runnable refreshEmotions=()->refreshEmotions(emotionRows);
    VBox emotionPage=new VBox(14,Ui.row(Ui.label("Библиотека эмоций","card-title"),Ui.spacer(),Ui.button("+ Добавить эмоцию","spark",()->{editEmotion(null);refreshEmotions.run();})),hint("Выражения Live2D и связанные с ними движения."),emotionRows,
      Ui.row(Ui.spacer(),Ui.button("Остановить / сбросить","refresh",()->{previewing=false;runtime.stop();})));
    refreshEmotions.run();
    state.avatarLibraryError.addListener((o,a,b)->{if(!b.isBlank())error.setText(b);});
    formula.setPrefRowCount(8);formula.setStyle("-fx-font-family:Consolas;");formula.setText("phase = t * 5\nwave = 1.5 * sin(phase) - 0.5 * sin(phase)^3\nParamAngleX = clamp(wave * 32, -30, 30)\nParamAngleY = -8 + cos(phase * 1.5) * 2\nParamAngleZ = -wave * 18\nParamBodyAngleX = ParamAngleX * 0.4\nParamBodyAngleZ = ParamAngleZ * 0.3");
    loop.setSelected(true);live.setSelected(true);
    chart.setAnimated(false);chart.setCreateSymbols(false);chart.setLegendVisible(true);chart.setPrefHeight(270);timeAxis.setLabel("Время, с");valueAxis.setLabel("Значение");
    library.setPromptText("Сохранённые анимации");library.getItems().setAll(state.avatarAnimations.keySet());library.setMaxWidth(Double.MAX_VALUE);library.setOnAction(e->loadAnimation(library.getValue()));
    debounce.setOnFinished(e->updatePreview(false));
    formula.textProperty().addListener((o,a,b)->{if(!loading)debounce.playFromStart();});seconds.textProperty().addListener((o,a,b)->{if(!loading)debounce.playFromStart();});loop.selectedProperty().addListener((o,a,b)->{if(!loading)debounce.playFromStart();});
    VBox editor=Ui.card("Редактор процедурных анимаций",library,Ui.label("Название","tiny"),name,Ui.row(Ui.label("Длительность, с","tiny"),seconds,loop),hint("Одна формула на строку: параметр = выражение. Переменные t, dt, pi, e; sin, cos, clamp, lerp, smoothstep, min, max, pow и другие базовые функции."),new FormulaHighlightPane(formula,state.lightTheme),live,chart,
      Ui.row(Ui.button("Проверить / воспроизвести","play",()->{previewing=true;updatePreview(true);}),Ui.button("Остановить","stop",()->{previewing=false;runtime.stop();}),Ui.button("Сохранить","file",this::saveAnimation)),error,values);
    VBox animationRows=new VBox(6);
    VBox animations=new VBox(12);
    HBox tabs=new HBox(6);
    StackPane tabContent=new StackPane();
    ToggleGroup tabGroup=new ToggleGroup();
    List<ToggleButton> tabButtons=new ArrayList<>();
    List<VBox> pages=List.of(connection,emotionPage,animations,editor,lipSyncPage());
    List<String> tabNames=List.of("Подключение","Эмоции","Анимации","Редактор","Синхронизация губ");
    for(int i=0;i<pages.size();i++){
      ToggleButton tab=new ToggleButton(tabNames.get(i));
      tab.setToggleGroup(tabGroup);tab.setUserData(pages.get(i));
      tabButtons.add(tab);tabs.getChildren().add(tab);
    }
    tabGroup.selectedToggleProperty().addListener((o,previous,next)->{
      if(next==null){if(previous!=null)previous.setSelected(true);return;}
      tabContent.getChildren().setAll((VBox)next.getUserData());
      for(ToggleButton tab:tabButtons)UiStyles.voiceTab(tab,tab.isSelected());
    });
    Runnable refreshLibrary=()->{
      animationRows.getChildren().clear();
      for(String key:state.avatarAnimations.keySet()){
        try{
          var entry=AvatarLibrary.Entry.read(state.avatarAnimations.get(key));
          Label details=hint(String.format(Locale.ROOT,"%s · %.1f с%s",key,entry.duration(),entry.loop()?" · цикл":""));
          animationRows.getChildren().add(Ui.card("",Ui.row(new VBox(4,Ui.label(key,"card-title"),details),Ui.spacer(),
            Ui.button("Воспроизвести","play",()->{try{previewing=false;runtime.playBuiltIn(key);error.setText("");}catch(Exception ex){error.setText(ex.getMessage());}}),
            Ui.button("Редактировать","file",()->{library.setValue(key);loadAnimation(key);tabButtons.get(3).setSelected(true);})))) ;
        }catch(Exception ex){animationRows.getChildren().add(diagnostic(key+": "+ex.getMessage()));}
      }
    };
    library.getItems().addListener((javafx.collections.ListChangeListener<String>)change->{refreshLibrary.run();refreshEmotions.run();});
    animations.getChildren().addAll(Ui.row(Ui.label("Библиотека анимаций","card-title"),Ui.spacer(),Ui.button("+ Создать","file",()->{library.getSelectionModel().clearSelection();name.setText("new_animation");tabButtons.get(3).setSelected(true);})),hint("Все движения доступны в редакторе формул."),animationRows,
      Ui.row(Ui.spacer(),Ui.button("Остановить / сбросить","refresh",()->{previewing=false;runtime.stop();})));
    refreshLibrary.run();
    tabButtons.get(0).setSelected(true);
    Label libraryWarning=diagnostic("");libraryWarning.textProperty().bind(state.avatarLibraryError);libraryWarning.visibleProperty().bind(libraryWarning.textProperty().isNotEmpty());libraryWarning.managedProperty().bind(libraryWarning.visibleProperty());
    Label runtimeWarning=diagnostic("");runtimeWarning.textProperty().bind(error.textProperty());runtimeWarning.visibleProperty().bind(error.textProperty().isNotEmpty().and(error.textProperty().isNotEqualTo("Анимация сохранена")).and(tabButtons.get(3).selectedProperty().not()));runtimeWarning.managedProperty().bind(runtimeWarning.visibleProperty());
    getChildren().addAll(Ui.row(Ui.label("Аватар","page-title"),Ui.spacer(),status),tabs,new Separator(),libraryWarning,runtimeWarning,tabContent);
    Timeline poll=new Timeline(new KeyFrame(Duration.millis(250),e->{status.setText(runtime.status());StringJoiner join=new StringJoiner("   ");runtime.latest().forEach((k,v)->join.add(k+" = "+String.format(Locale.ROOT,"%.2f",v)));values.setText(join.toString());}));poll.setCycleCount(Animation.INDEFINITE);
    sceneProperty().addListener((o,a,b)->{if(b==null){poll.stop();debounce.stop();}else poll.play();});
    updatePreview(false);status.setText(runtime.status());
  }
  private VBox lipSyncPage(){
    LipSyncService.Config initial=state.avatarLipSync.get();
    CheckBox enabled=new CheckBox("Включить синхронизацию губ");enabled.setSelected(initial.enabled());
    ComboBox<String> mode=new ComboBox<>();mode.getItems().setAll("Громкость (RMS)","Громкость и спектр (RMS + FFT)");
    mode.getSelectionModel().select(initial.spectral()?1:0);mode.setMaxWidth(Double.MAX_VALUE);
    ComboBox<String> openId=new ComboBox<>();openId.setEditable(true);openId.setValue(initial.openParameter());openId.setMaxWidth(Double.MAX_VALUE);
    ComboBox<String> formId=new ComboBox<>();formId.setEditable(true);formId.setValue(initial.formParameter());formId.setMaxWidth(Double.MAX_VALUE);
    Runnable refreshChoices=()->{
      List<String> available=runtime.client().inputParameters();
      updateLipChoices(openId,available,List.of("MouthOpen","VoiceVolume","VoiceVolumePlusMouthOpen","ParamMouthOpen",LipSyncService.OPEN_PARAMETER));
      updateLipChoices(formId,available,List.of("MouthSmile","VoiceFrequency","VoiceFrequencyPlusMouthSmile",LipSyncService.FORM_PARAMETER));
    };
    refreshChoices.run();
    Button refreshInputs=Ui.button("Обновить входы VTS","refresh",()->runtime.client().refreshInputParameters());
    Slider gain=lipSlider(.5,20,initial.gain()), gate=lipSlider(0,.2,initial.gate()), attack=lipSlider(0,250,initial.attackMs()), release=lipSlider(0,500,initial.releaseMs()), lead=lipSlider(-200,200,initial.leadMs());
    Label warning=diagnostic("");warning.visibleProperty().bind(warning.textProperty().isNotEmpty());warning.managedProperty().bind(warning.visibleProperty());
    Runnable update=()->{
      boolean spectral=mode.getSelectionModel().getSelectedIndex()==1;
      String open=Objects.toString(openId.getValue(), "").strip(), form=Objects.toString(formId.getValue(), "").strip();
      if(open.isBlank())open=LipSyncService.OPEN_PARAMETER;if(form.isBlank())form=LipSyncService.FORM_PARAMETER;
      warning.setText(open.equals(form)?"Параметры открытия и формы должны различаться. Анализ формы отключён.":"");
      var cfg=new LipSyncService.Config(enabled.isSelected(),spectral,open,form,gain.getValue(),gate.getValue(),attack.getValue(),release.getValue(),(int)Math.round(lead.getValue()));
      state.avatarLipSync.set(cfg);
    };
    Runnable apply=()->{update.run();save.run();};
    enabled.setOnAction(e->apply.run());mode.setOnAction(e->apply.run());
    openId.valueProperty().addListener((o,a,b)->{if(b!=null&&!b.isBlank())apply.run();});
    formId.valueProperty().addListener((o,a,b)->{if(b!=null&&!b.isBlank())apply.run();});
    for(ComboBox<String> field:List.of(openId,formId)){
      field.getEditor().focusedProperty().addListener((o,a,b)->{
        if(!b){String typed=field.getEditor().getText().strip();if(!typed.isBlank())field.setValue(typed);else field.getEditor().setText(field.getValue());}
      });
    }
    for(Slider slider:List.of(gain,gate,attack,release,lead)){
      slider.valueProperty().addListener((o,a,b)->{update.run();if(!slider.isValueChanging())save.run();});
      slider.valueChangingProperty().addListener((o,a,b)->{if(!b)save.run();});
    }
    VBox parameters=Ui.card("Параметры VTube Studio",refreshInputs,Ui.label("Открытие рта — входной параметр VTS","tiny"),openId,
      hint("Выберите любой вход VTS, связанный с открытием рта вашей модели (0–1). Отключите Auto-Blinking и Auto-Breathing для рта."),
      Ui.label("Форма рта — входной параметр VTS","tiny"),formId,
      hint("Выберите любой вход VTS, связанный с формой рта вашей модели. Отключите Auto-Blinking и Auto-Breathing. FFT приблизительно определяет форму, не фонемы."),warning);
    // Form mapping is also used by the manual preview in RMS mode.
    VBox controls=Ui.card("Чувствительность и синхронизация",lipSliderRow("Усиление",gain,"%.1f×"),lipSliderRow("Порог тишины (RMS)",gate,"%.3f"),lipSliderRow("Открытие (атака)",attack,"%.0f мс"),lipSliderRow("Закрытие (затухание)",release,"%.0f мс"),lipSliderRow("Опережение / задержка",lead,"%+.0f мс"),hint("Положительное значение — рот опережает звук. Отрицательное — запаздывает. Ноль использует позицию воспроизведения звукового устройства."));
    ProgressBar mouth=new ProgressBar(0), shape=new ProgressBar(.5);mouth.setMaxWidth(Double.MAX_VALUE);shape.setMaxWidth(Double.MAX_VALUE);
    Label level=hint("Открытие 0.00 · форма 0.50 · RMS 0.000");
    CheckBox manual=new CheckBox("Ручная проверка параметров");
    Slider previewOpen=lipSlider(0,1,0), previewForm=lipSlider(0,1,.5);
    previewOpen.setBlockIncrement(.05);previewForm.setBlockIncrement(.05);
    previewOpen.disableProperty().bind(manual.selectedProperty().not());
    previewForm.disableProperty().bind(manual.selectedProperty().not());
    Runnable sendPreview=()->{if(manual.isSelected())runtime.previewLipSync(previewOpen.getValue(),previewForm.getValue());};
    manual.setOnAction(e->{if(manual.isSelected()){apply.run();sendPreview.run();}else runtime.stopLipSyncTest();});
    previewOpen.valueProperty().addListener((o,a,b)->sendPreview.run());
    previewForm.valueProperty().addListener((o,a,b)->sendPreview.run());
    Button neutral=Ui.button("Нейтральное положение","refresh",()->{previewOpen.setValue(0);previewForm.setValue(.5);sendPreview.run();});
    neutral.disableProperty().bind(manual.selectedProperty().not());
    Button test=Ui.button("Проверить движение рта","play",()->{manual.setSelected(false);apply.run();runtime.testLipSync();});
    test.disableProperty().bind(enabled.selectedProperty().not());
    Button stop=Ui.button("Остановить проверку","stop",()->{manual.setSelected(false);runtime.stopLipSyncTest();});
    Button reset=Ui.link("По умолчанию",()->{
      var defaults=LipSyncService.Config.defaults();
      mode.getSelectionModel().select(defaults.spectral()?1:0);openId.setValue(defaults.openParameter());formId.setValue(defaults.formParameter());
      gain.setValue(defaults.gain());gate.setValue(defaults.gate());attack.setValue(defaults.attackMs());release.setValue(defaults.releaseMs());lead.setValue(defaults.leadMs());apply.run();
    });
    Timeline monitor=new Timeline(new KeyFrame(Duration.millis(50),e->{if(manual.isSelected()&&!runtime.manualLipSyncPreviewActive())manual.setSelected(false);var f=runtime.lipSyncFrame();mouth.setProgress(f.open());shape.setProgress(f.form());level.setText(String.format(Locale.ROOT,"Открытие %.2f · форма %.2f · RMS %.3f",f.open(),f.form(),f.rms()));}));monitor.setCycleCount(Animation.INDEFINITE);
    VBox preview=Ui.card("Предварительный просмотр",Ui.label("Открытие рта","tiny"),mouth,Ui.label("Форма рта","tiny"),shape,level,manual,lipSliderRow("Открытие рта (ручное)",previewOpen,"%.2f"),lipSliderRow("Форма рта (ручная)",previewForm,"%.2f"),neutral,hint("Ползунки независимо управляют выбранными входами VTS, даже без TTS и FFT. Для проверки формы приоткройте рот и оставьте открытие фиксированным."),Ui.row(test,stop),hint("Для движения модели нужно подключение VTube Studio."));
    VBox page=new VBox(14,Ui.card("Синхронизация губ (Lip Sync)",enabled,hint("Анализ PCM-аудио от TTS на CPU. Не требует микрофона, виртуального аудиокабеля или дополнительной нейросети."),Ui.label("Режим анализа","tiny"),mode),parameters,controls,preview,Ui.row(Ui.spacer(),reset));
    Timeline inputsMonitor=new Timeline(new KeyFrame(Duration.millis(500),e->refreshChoices.run()));inputsMonitor.setCycleCount(Animation.INDEFINITE);
    page.sceneProperty().addListener((o,a,b)->{if(b==null){monitor.stop();inputsMonitor.stop();manual.setSelected(false);runtime.stopLipSyncTest();}else {runtime.client().refreshInputParameters();monitor.play();inputsMonitor.play();}});
    return page;
  }
  private static void updateLipChoices(ComboBox<String> box,List<String> available,List<String> fallback){
    if(box.isShowing() || box.getEditor().isFocused())return;
    Set<String> names=new LinkedHashSet<>(available.isEmpty()?fallback:available);
    names.addAll(fallback.stream().filter(n->n.startsWith("NSMouth")).toList());
    String selected=box.getValue();
    if(selected!=null&&!selected.isBlank())names.add(selected);
    List<String> next=List.copyOf(names);
    if(!box.getItems().equals(next)){box.getItems().setAll(next);box.setValue(selected);}
  }
  private static Slider lipSlider(double min,double max,double value){Slider s=new Slider(min,max,value);s.setMaxWidth(Double.MAX_VALUE);s.setBlockIncrement((max-min)/50);return s;}
  private static VBox lipSliderRow(String title,Slider slider,String format){
    Label value=Ui.label(String.format(Locale.ROOT,format,slider.getValue()),"tiny");
    slider.valueProperty().addListener((o,a,b)->value.setText(String.format(Locale.ROOT,format,b.doubleValue())));
    return new VBox(4,Ui.row(Ui.label(title,"body"),Ui.spacer(),value),slider);
  }
  private void refreshPromptInstruction(){
    runtime.setEmotions(state.avatarEmotions);
    if(promptInstruction!=null)promptInstruction.setText(AvatarTags.instruction(state.avatarAnimations.keySet(),state.avatarEmotions.keySet()));
  }
  private void refreshEmotions(VBox rows){
    refreshPromptInstruction();
    rows.getChildren().clear();
    state.avatarEmotions.forEach((key,stored)->{
      try{
        var emotion=AvatarLibrary.Emotion.read(stored);
        String detail=emotion.file()+" · "+emotion.seconds()+" с"+(emotion.animation().isBlank()?"":" · "+emotion.animation());
        String color=AvatarLibrary.emotionColor(key,stored);
        Label preview = UiStyles.avatarTag("Expression: "+key, color, state.lightTheme.get(), AvatarLibrary.emotionIcon(key,stored));
        rows.getChildren().add(Ui.card("",Ui.row(new VBox(4,Ui.label(key,"card-title"),hint(detail),preview),Ui.spacer(),
          Ui.button("Воспроизвести","play",()->{try{previewing=false;runtime.expression(emotion.file(),emotion.seconds(),emotion.animation());error.setText("");}catch(Exception ex){error.setText(ex.getMessage());}}),
          Ui.button("Редактировать","file",()->{editEmotion(key);refreshEmotions(rows);}),
          Ui.button("Удалить","trash",()->{if(confirmDelete(key)){state.avatarEmotions.remove(key);save.run();refreshEmotions(rows);}}))));
      }catch(Exception ex){rows.getChildren().add(diagnostic(key+": "+ex.getMessage()));}
    });
  }
  private boolean confirmDelete(String key){
    Dialog<ButtonType> dialog=new Dialog<>();dialog.setTitle("Удалить эмоцию");dialog.getDialogPane().setContent(hint("Удалить «"+key+"» из библиотеки? Файл Live2D останется без изменений."));dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK,ButtonType.CANCEL);styleDialog(dialog);return dialog.showAndWait().orElse(ButtonType.CANCEL)==ButtonType.OK;
  }
  private void styleDialog(Dialog<?> dialog){
    if(getScene()!=null){dialog.initOwner(getScene().getWindow());dialog.getDialogPane().getStylesheets().setAll(getScene().getStylesheets());}
    dialog.initStyle(StageStyle.UNDECORATED);
    DialogPane pane=dialog.getDialogPane();
    pane.getStyleClass().add("root");
    if(state.lightTheme.get())pane.getStyleClass().add("ns-light");
    pane.setHeaderText(null);
    pane.setGraphic(null);
    pane.setStyle(state.lightTheme.get()
      ? "-fx-background-color:#f7f8fb; -fx-border-color:#c7cfdb; -fx-border-width:1;"
      : "-fx-background-color:#101722; -fx-border-color:#344158; -fx-border-width:1;");
    Label heading=Ui.label(dialog.getTitle(),"card-title");
    Region space=new Region(); HBox.setHgrow(space,Priority.ALWAYS);
    Button close=new Button("×");
    close.setAccessibleText("Закрыть");
    close.setStyle(state.lightTheme.get()
      ? "-fx-background-color:transparent; -fx-text-fill:#4f5d73; -fx-font-size:18px; -fx-padding:0 9 0 9;"
      : "-fx-background-color:transparent; -fx-text-fill:#bac5d8; -fx-font-size:18px; -fx-padding:0 9 0 9;");
    close.setOnAction(e->dialog.close());
    HBox bar=new HBox(8,heading,space,close);
    bar.setAlignment(Pos.CENTER_LEFT);
    bar.setPadding(new Insets(6,8,6,12));
    bar.setStyle(state.lightTheme.get()
      ? "-fx-background-color:#eef1f6;"
      : "-fx-background-color:#151e2b;");
    double[] grab=new double[2];
    bar.setOnMousePressed(e->{
      Window window=pane.getScene().getWindow();
      grab[0]=e.getScreenX()-window.getX();
      grab[1]=e.getScreenY()-window.getY();
    });
    bar.setOnMouseDragged(e->{
      if(!e.isPrimaryButtonDown())return;
      Window window=pane.getScene().getWindow();
      window.setX(e.getScreenX()-grab[0]);
      window.setY(e.getScreenY()-grab[1]);
    });
    pane.setHeader(bar);
  }
  private void editEmotion(String oldKey){
    var existing=oldKey==null?new AvatarLibrary.Emotion("happy.exp3.json",5,""):AvatarLibrary.Emotion.read(state.avatarEmotions.get(oldKey));
    TextField title=new TextField(oldKey==null?"":oldKey),file=new TextField(existing.file()),length=new TextField(Double.toString(existing.seconds()));
    ComboBox<String> motion=new ComboBox<>();motion.getItems().add("");motion.getItems().addAll(state.avatarAnimations.keySet());motion.setValue(existing.animation());motion.setMaxWidth(Double.MAX_VALUE);motion.setPromptText("Без анимации");
    ColorPicker colorPicker = new ColorPicker(javafx.scene.paint.Color.web(AvatarLibrary.emotionColor(oldKey, oldKey == null ? null : state.avatarEmotions.get(oldKey))));
    var selectedIcon = new javafx.beans.property.SimpleStringProperty(AvatarLibrary.emotionIcon(oldKey, oldKey == null ? null : state.avatarEmotions.get(oldKey)));
    Label colorPreview = UiStyles.avatarTag("Expression: " + (oldKey == null ? "preview" : oldKey), UiStyles.hexColor(colorPicker.getValue()), state.lightTheme.get(), selectedIcon.get());
    Runnable updateColorPreview = () -> { colorPreview.setText("Expression: " + (title.getText().isBlank() ? "preview" : title.getText())); UiStyles.styleAvatarTag(colorPreview, UiStyles.hexColor(colorPicker.getValue()), state.lightTheme.get(), selectedIcon.get()); };
    title.textProperty().addListener((o,a,b)->updateColorPreview.run());
    Button resetColor = Ui.link("По умолчанию", () -> colorPicker.setValue(javafx.scene.paint.Color.web(AvatarLibrary.defaultEmotionColor(title.getText().strip()))));
    ToggleGroup iconGroup = new ToggleGroup();
    GridPane iconGrid = new GridPane(); iconGrid.setHgap(5); iconGrid.setVgap(5); iconGrid.setAlignment(javafx.geometry.Pos.TOP_CENTER);
    Map<String,ToggleButton> iconButtons = new LinkedHashMap<>();
    int iconIndex = 0;
    for (String id : EmotionIcons.ids()) {
      ToggleButton button = new ToggleButton(); button.setToggleGroup(iconGroup);
      button.setMinSize(36,34); button.setPrefSize(36,34); button.setMaxSize(36,34);
      button.setAccessibleText(id); button.setTooltip(new Tooltip(id.equals("none") ? "Без иконки" : id));
      if (id.equals("none")) button.setText("—");
      else button.setGraphic(UiStyles.emotionIconGraphic(id, colorPicker.getValue().interpolate(state.lightTheme.get() ? javafx.scene.paint.Color.BLACK : javafx.scene.paint.Color.WHITE, state.lightTheme.get() ? .65 : .18)));
      button.setOnAction(e -> { selectedIcon.set(id); button.setSelected(true); });
      iconButtons.put(id,button); iconGrid.add(button,iconIndex%10,iconIndex/10); iconIndex++;
    }
    Runnable refreshIcons = () -> {
      iconButtons.forEach((id,button)-> {
        if (!id.equals("none")) button.setGraphic(UiStyles.emotionIconGraphic(id, colorPicker.getValue().interpolate(state.lightTheme.get() ? javafx.scene.paint.Color.BLACK : javafx.scene.paint.Color.WHITE, state.lightTheme.get() ? .65 : .18)));
        button.setStyle(id.equals(selectedIcon.get()) ? "-fx-border-color:#8970ed;-fx-border-width:2;-fx-border-radius:5;" : "-fx-border-color:transparent;-fx-border-width:2;");
        button.setSelected(id.equals(selectedIcon.get()));
      });
      updateColorPreview.run();
    };
    selectedIcon.addListener((o,a,b)->refreshIcons.run());
    colorPicker.valueProperty().addListener((o,a,b)->refreshIcons.run());
    refreshIcons.run();
    Button resetIcon = Ui.link("По умолчанию", () -> selectedIcon.set(EmotionIcons.defaultIcon(title.getText().strip())));
    ScrollPane iconScroll = new ScrollPane(iconGrid); iconScroll.setFitToWidth(true); iconScroll.setPrefViewportHeight(155); iconScroll.setMaxHeight(165); iconScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    Label validation=diagnostic("");validation.visibleProperty().bind(validation.textProperty().isNotEmpty());validation.managedProperty().bind(validation.visibleProperty());Dialog<ButtonType> dialog=new Dialog<>();dialog.setTitle(oldKey==null?"Новая эмоция":"Редактирование эмоции");VBox editor = new VBox(8,Ui.label("Название","tiny"),title,Ui.label("Файл выражения VTube Studio","tiny"),file,hint("Имя существующего файла .exp3.json в модели Live2D."),Ui.label("Длительность, с","tiny"),length,Ui.label("Дополнительная анимация","tiny"),motion,Ui.label("Цвет плашки в чате","tiny"),Ui.row(colorPicker,resetColor),Ui.row(Ui.label("Иконка плашки","tiny"),Ui.spacer(),resetIcon),iconScroll,Ui.label("Предварительный просмотр","tiny"),colorPreview,validation); ScrollPane editorScroll = new ScrollPane(editor); editorScroll.setFitToWidth(true); editorScroll.setPrefViewportHeight(520); dialog.getDialogPane().setContent(editorScroll);dialog.getDialogPane().setPrefWidth(500);dialog.getDialogPane().getButtonTypes().setAll(ButtonType.OK,ButtonType.CANCEL);styleDialog(dialog);
    dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION,e->{try{
      String key=title.getText().strip(),path=file.getText().strip();if(key.isEmpty())throw new IllegalArgumentException("Укажите название");if(!Objects.equals(oldKey,key)&&state.avatarEmotions.containsKey(key))throw new IllegalArgumentException("Название уже используется");
      if(path.isBlank())throw new IllegalArgumentException("Укажите файл выражения");if(!path.endsWith(".exp3.json"))path+=".exp3.json";
      var entry=new AvatarLibrary.Emotion(path,Double.parseDouble(length.getText().strip().replace(',','.')),Objects.toString(motion.getValue(),""),UiStyles.hexColor(colorPicker.getValue()),selectedIcon.get());
      if(oldKey!=null&&!oldKey.equals(key))state.avatarEmotions.remove(oldKey);state.avatarEmotions.put(key,entry.json());save.run();
    }catch(Exception ex){validation.setText(ex.getMessage());e.consume();}});
    dialog.showAndWait();
  }
  private static final String DIAGNOSTIC_STYLE = "-fx-text-fill:#ff6868;-fx-font-weight:bold;-fx-background-color:#29151d;-fx-background-radius:5;-fx-padding:4 7 4 7;";
  private static void styleDiagnostic(Label label){
    label.setStyle(DIAGNOSTIC_STYLE);
    label.setWrapText(true);
  }
  private static Label diagnostic(String text){
    Label label=new Label(text);
    styleDiagnostic(label);
    return label;
  }
  private static void styleConnectionStatus(Label label,String text){
    String value=Objects.toString(text,"");
    boolean problem=value.startsWith("Ошибка")||value.startsWith("VTS:")||value.startsWith("Отключён:")||value.startsWith("Авторизация отклонена")||value.startsWith("Подтвердите доступ");
    label.setStyle(problem?DIAGNOSTIC_STYLE:"");
  }
  private static Label hint(String text){Label label=Ui.label(text,"muted");label.setWrapText(true);return label;}
  private double duration(){double d=Double.parseDouble(seconds.getText().trim().replace(',','.'));if(!Double.isFinite(d)||d<=0||d>3600)throw new IllegalArgumentException("Длительность: 0–3600 с");return d;}
  private void updatePreview(boolean force){try{var compiled=FormulaAnimation.compile(formula.getText());double d=duration();Map<String,XYChart.Series<Number,Number>> series=new LinkedHashMap<>();for(int i=0;i<=180;i++){double t=i*d/180;compiled.evaluate(t,1.0/state.avatarFps.get()).forEach((k,v)->{var line=series.computeIfAbsent(k,key->{var x=new XYChart.Series<Number,Number>();x.setName(key);return x;});line.getData().add(new XYChart.Data<>(t,v));});}chart.getData().setAll(series.values());error.setText("");if(force||(previewing&&live.isSelected()))runtime.play(compiled,d,loop.isSelected());}catch(Exception ex){error.setText("Формула: "+ex.getMessage());if(force)previewing=false;}}
  private void saveAnimation(){try{FormulaAnimation.compile(formula.getText()).evaluate(0,1.0/state.avatarFps.get());double d=duration();String key=name.getText().trim();if(key.isEmpty())throw new IllegalArgumentException("Укажите название");state.avatarAnimations.put(key,new AvatarLibrary.Entry(formula.getText(),d,loop.isSelected()).json());runtime.setLibrary(state.avatarAnimations);refreshPromptInstruction();library.getItems().setAll(state.avatarAnimations.keySet());library.setValue(key);save.run();error.setText(state.avatarLibraryError.get().isBlank()?"Анимация сохранена":state.avatarLibraryError.get());}catch(Exception ex){error.setText(ex.getMessage());}}
  private void loadAnimation(String key){if(key==null)return;String stored=state.avatarAnimations.get(key);if(stored==null)return;try{loading=true;var data=com.neuralsoul.service.http.Json.object(com.neuralsoul.service.http.Json.read(stored));name.setText(key);formula.setText(String.valueOf(data.get("formula")));seconds.setText(String.valueOf(data.get("duration")));loop.setSelected(Boolean.TRUE.equals(data.get("loop")));}catch(Exception ex){error.setText(ex.getMessage());}finally{loading=false;}updatePreview(false);}
}
