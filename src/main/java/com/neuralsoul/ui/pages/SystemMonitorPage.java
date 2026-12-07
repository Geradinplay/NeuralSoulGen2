package com.neuralsoul.ui.pages;

import com.neuralsoul.hardware.*;
import com.neuralsoul.model.AppState;
import com.neuralsoul.ui.components.*;
import java.util.*;
import javafx.animation.KeyFrame;
import javafx.animation.AnimationTimer;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.util.Duration;

/** Detailed monitor, using the global hardware sampler without additional probes. */
public final class SystemMonitorPage extends VBox {
  private final HardwareLocator hardware = HardwareLocator.getInstance();
  private final AppState state;
  private final List<Device> devices = new ArrayList<>();
  private final Map<Integer,VBox> cards = new LinkedHashMap<>();
  private final Map<Integer,Map<String,Label>> readings = new LinkedHashMap<>();
  private enum Metric {
    LOAD("Нагрузка чипов", "%", 100), TEMP("Температура", "°C", 100),
    POWER("Энергопотребление", " W", 100), CLOCK("Частота чипов", " MHz", 1000),
    MEMORY("RAM / VRAM", "%", 100);
    final String title, unit; final double minimumScale;
    Metric(String title,String unit,double minimumScale){this.title=title;this.unit=unit;this.minimumScale=minimumScale;}
  }
  private Metric primaryMetric = Metric.LOAD;
  private final Label chartTitle = Ui.label(Metric.LOAD.title,"card-title");
  private VBox equipment;
  private List<Integer> equipmentIds = List.of();
  private final HistoryChart loadChart = new HistoryChart(false), memoryChart = new HistoryChart(true);
  private final Timeline refresh;
  private double displayedEnd = Double.NaN, fromEnd, targetEnd = Double.NaN;
  private long animationStart, lastFrame;
  private double animationMillis = 1000;
  private final AnimationTimer motion = new AnimationTimer() {
    @Override public void handle(long now) {
      if (now-lastFrame < 30_000_000L) return;
      lastFrame=now;
      advance(now);
      loadChart.draw(); memoryChart.draw();
      if (displayedEnd >= targetEnd) stop();
    }
  };
  private void advance(long now) {
    if (!Double.isFinite(targetEnd)) return;
    double fraction=Math.max(0,Math.min(1,(now-animationStart)/1_000_000.0/animationMillis));
    displayedEnd=fromEnd+(targetEnd-fromEnd)*fraction;
  }
  private void moveWindow(List<HardwareTelemetry> samples) {
    if(samples.isEmpty()) return;
    double next=samples.get(samples.size()-1).timestamp().toEpochMilli();
    if (!Double.isFinite(targetEnd) || next<targetEnd || next-targetEnd>3000) {
      motion.stop(); displayedEnd=fromEnd=targetEnd=next; return;
    }
    if(next==targetEnd) return;
    long now=System.nanoTime(); advance(now);
    fromEnd=displayedEnd; animationMillis=Math.max(100,Math.min(1000,next-targetEnd));
    targetEnd=next; animationStart=now;
    if(getScene()!=null) motion.start(); else displayedEnd=fromEnd=targetEnd;
  }
  private int selected = Integer.MIN_VALUE, period = 60;
  private static final int ALL = Integer.MIN_VALUE, CPU = -1;
  private record Device(int id, String name, long bytes) {}
  public SystemMonitorPage(AppState state) {
    super(14); this.state = state;
    setPadding(new Insets(22)); setMinWidth(0);
    getChildren().add(Ui.row(new VBox(3,Ui.label("Мониторинг","page-title"),Ui.label("Производительность оборудования","muted")),Ui.spacer(),liveIndicator()));
    refresh = new Timeline(new KeyFrame(Duration.seconds(1), e -> update()));
    refresh.setCycleCount(Timeline.INDEFINITE);
    if (!hardware.isInitialized()) { getChildren().add(Ui.card("",Ui.label("Мониторинг оборудования не инициализирован","body"))); return; }
    HardwareInfo info = hardware.info();
    devices.add(new Device(CPU,info.cpu().name(),info.memory().totalBytes()));
    for (GpuInfo gpu:info.gpus()) devices.add(new Device(gpu.index(),gpu.name(),gpu.totalVramBytes()));
    FlowPane filters = new FlowPane(6,6); ToggleGroup filterGroup = new ToggleGroup();
    addFilter(filters,filterGroup,"Все устройства",ALL);
    for (Device d:devices) addFilter(filters,filterGroup,d.id()==CPU?"CPU":"GPU "+d.id(),d.id());
    filterGroup.getToggles().get(0).setSelected(true);
    getChildren().add(filters);
    getChildren().add(Ui.label("Оборудование","card-title"));
    equipment = Ui.card(""); equipment.setSpacing(10); equipment.setStyle("-fx-padding: 0;"); equipment.setFillWidth(true);
    equipment.setMinWidth(0); equipment.setMaxWidth(Double.MAX_VALUE);
    for (Device d:devices) {
      VBox card=equipmentCard(d,info); cards.put(d.id(),card);
    }
    getChildren().add(equipment);
    ToggleGroup periods = new ToggleGroup(); HBox choices = new HBox(5);
    for (int seconds:new int[]{60,300,900}) {
      ToggleButton b = new ToggleButton(seconds/60+" мин"); b.setToggleGroup(periods); b.setUserData(seconds); choices.getChildren().add(b);
      if(seconds==period)b.setSelected(true);
    }
    periods.selectedToggleProperty().addListener((o,a,b)->{if(b==null){if(a!=null)a.setSelected(true);return;}period=(Integer)b.getUserData();update();});
    FlowPane modes = new FlowPane(6,6); ToggleGroup modeGroup = new ToggleGroup();
    String[] names={"Нагрузка","Темп.","Мощность","Частота"};
    Metric[] metrics={Metric.LOAD,Metric.TEMP,Metric.POWER,Metric.CLOCK};
    for(int i=0;i<metrics.length;i++){
      ToggleButton b=new ToggleButton(names[i]); b.setToggleGroup(modeGroup); b.setUserData(metrics[i]);
      modes.getChildren().add(b); if(i==0)b.setSelected(true);
    }
    modeGroup.selectedToggleProperty().addListener((o,a,b)->{
      if(b==null){if(a!=null)a.setSelected(true);return;}
      primaryMetric=(Metric)b.getUserData();chartTitle.setText(primaryMetric.title);update();
    });
    getChildren().addAll(new Separator(),Ui.row(Ui.label("История","card-title"),Ui.spacer(),choices),
      Ui.card("",modes,chartTitle,loadChart,new Separator(),Ui.label("RAM / VRAM","card-title"),memoryChart));
    getChildren().add(Ui.label("История хранится в памяти приложения до 15 минут. Недоступные показания не заменяются нулями.","tiny"));
    filterGroup.selectedToggleProperty().addListener((o,a,b)->{if(b==null){if(a!=null)a.setSelected(true);return;}selected=(Integer)b.getUserData();update();});
    sceneProperty().addListener((o,a,b)->{if(b==null){refresh.stop();motion.stop();displayedEnd=targetEnd=Double.NaN;}else{update();refresh.play();}});
    update();
  }
  private void addFilter(FlowPane pane,ToggleGroup group,String title,int id){ToggleButton b=new ToggleButton(title);b.setToggleGroup(group);b.setUserData(id);pane.getChildren().add(b);}
  private boolean visible(Device d){return selected==ALL||selected==d.id();}
  private static boolean valid(double v){return Double.isFinite(v)&&v>=0;}
  private static String percent(double v){return valid(v)?String.format(Locale.US,"%.0f%%",v):"N/A";}
  private static double gib(long bytes){return bytes/1073741824.0;}
  private static String metric(double v,String unit){return valid(v)?String.format(Locale.US,"%.0f%s",v,unit):"N/A";}
  private HBox liveIndicator(){
    Label label=Ui.label("Live","body"); label.setStyle("-fx-text-fill:#65c69b;-fx-font-size:12px;");
    javafx.scene.shape.Circle dot=new javafx.scene.shape.Circle(3.5,Color.web("#65c69b"));
    HBox row=new HBox(6,dot,label);row.setAlignment(Pos.CENTER_LEFT);return row;
  }
  private void resizeCards(){
    List<Integer> ids=devices.stream().filter(this::visible).map(Device::id).toList();
    if(ids.equals(equipmentIds))return;
    equipmentIds=ids;
    equipment.getChildren().clear();
    for(int i=0;i<ids.size();i++){
      if(i>0){
        Region line=new Region();
        line.setMinHeight(1);line.setPrefHeight(1);line.setMaxHeight(1);
        line.setMaxWidth(Double.MAX_VALUE);
        line.setBackground(new Background(new BackgroundFill(Color.rgb(160,170,185,0.48), CornerRadii.EMPTY, Insets.EMPTY)));
        VBox.setMargin(line,new Insets(0,48,0,48));
        equipment.getChildren().add(line);
      }
      equipment.getChildren().add(cards.get(ids.get(i)));
    }
  }

  private StackPane parameterIcon(String key){
    String path=switch(key){
      case "load","memUtil" -> "M1 7 H4 L6 2 L9 12 L11 7 H14";
      case "temp" -> "M5 9 V3 A2 2 0 0 1 9 3 V9 A3.5 3.5 0 1 1 5 9 M7 5 V11";
      case "power","limit" -> "M8 1 L3 8 H7 L6 14 L12 6 H8 Z";
      case "clock","memClock" -> "M2 11 A6 6 0 1 1 12 11 M7 8 L10 4 M7 8 H7.2";
      case "fan" -> "M7 7 C0 8 0 2 4 2 C7 2 7 5 7 7 C5 0 12 0 12 4 C12 7 9 7 7 7 C14 5 14 12 10 12 C7 12 7 9 7 7 C9 14 2 14 2 10 C2 7 5 7 7 7";
      default -> "M1 3 H13 V10 H1 Z M3 5 H5 V8 H3 Z M7 5 H9 V8 H7 Z M3 10 V13 M6 10 V13 M9 10 V13 M12 10 V13";
    };
    SVGPath svg=new SVGPath();svg.setContent(path);svg.setFill(Color.TRANSPARENT);svg.setStroke(Color.web("#98a4b6"));svg.setStyle("-fx-stroke:-ns-icon;");svg.setStrokeWidth(1.15);svg.setStrokeLineCap(StrokeLineCap.ROUND);svg.setStrokeLineJoin(StrokeLineJoin.ROUND);
    StackPane pane=new StackPane(new Group(svg));pane.setMinSize(15,15);pane.setPrefSize(15,15);pane.setMaxSize(15,15);pane.setMouseTransparent(true);return pane;
  }
  private VBox reading(Map<String,Label> map,String key,String caption){
    Label v=Ui.label("N/A","body");v.setStyle("-fx-font-weight:bold;-fx-font-size:14px;");v.setWrapText(false);v.setMinWidth(0);map.put(key,v);
    Label name=Ui.label(caption,"muted");name.setStyle("-fx-font-size:12px;");name.setWrapText(false);name.setMinWidth(0);
    HBox heading=new HBox(4,parameterIcon(key),name);heading.setAlignment(Pos.CENTER_LEFT);heading.setMinWidth(0);
    VBox box=new VBox(4,heading,v);box.setMinWidth(0);return box;
  }
  private VBox equipmentCard(Device d,HardwareInfo info){
    Map<String,Label> map=new LinkedHashMap<>();readings.put(d.id(),map);
    javafx.scene.shape.Circle dot=new javafx.scene.shape.Circle(4,color(d));
    state.lightTheme.addListener((o,a,b)->dot.setFill(color(d)));
    Label title=Ui.label(d.name(),"card-title");title.setWrapText(true);title.setMinWidth(0);title.setStyle("-fx-font-size:14px;-fx-font-weight:bold;");title.setMaxWidth(Double.MAX_VALUE);
    Label idLabel=Ui.label(d.id()==CPU?"CPU":"GPU "+d.id(),"muted");idLabel.setStyle("-fx-font-size:11px;");idLabel.setMinWidth(Region.USE_PREF_SIZE);
    HBox header=new HBox(6,dot,title,Ui.spacer(),idLabel);header.setAlignment(Pos.CENTER_LEFT);
    GridPane grid=new GridPane();grid.setHgap(12);grid.setVgap(12);grid.setMinWidth(0);
    for(int i=0;i<3;i++){ColumnConstraints col=new ColumnConstraints();col.setPercentWidth(100.0/3);col.setMinWidth(0);grid.getColumnConstraints().add(col);}
    String[][] keys={{"load","Загрузка"},{"temp","Температура"},{"power","Потребление"},{"memory","Память"},{"clock","Частота"},{"fan","Вентиляторы"}};
    for(int i=0;i<keys.length;i++)grid.add(reading(map,keys[i][0],keys[i][1]),i%3,i/3);
    VBox extra=new VBox(8);extra.setMinWidth(0);
    extra.getChildren().add(reading(map,"free","Свободная память"));
    if(d.id()==CPU){CpuInfo cpu=info.cpu();extra.getChildren().add(Ui.label("Ядра: "+cpu.physicalCores()+" · Потоки: "+cpu.logicalCores()+" · "+cpu.architecture(),"body"));}
    else {
      extra.getChildren().addAll(reading(map,"memClock","Частота видеопамяти"),reading(map,"limit","Лимит мощности"),reading(map,"memUtil","Загрузка контроллера памяти"));
      info.gpus().stream().filter(g->g.index()==d.id()).findFirst().ifPresent(g->{Label l=Ui.label("Драйвер: "+g.driverVersion()+" · PCI: "+g.pciBusId()+" · Compute: "+g.computeCapability(),"tiny");l.setWrapText(true);extra.getChildren().add(l);});
    }
    extra.setVisible(false);extra.setManaged(false);
    Runnable toggleExtra=()->{boolean open=!extra.isVisible();extra.setVisible(open);extra.setManaged(open);};
    header.setOnMouseClicked(e->{if(e.getButton()==javafx.scene.input.MouseButton.PRIMARY)toggleExtra.run();});
    header.setFocusTraversable(true);
    header.setOnKeyPressed(e->{if(e.getCode()==javafx.scene.input.KeyCode.ENTER||e.getCode()==javafx.scene.input.KeyCode.SPACE){toggleExtra.run();e.consume();}});
    header.setAccessibleText("Расширенные параметры: "+d.name());
    header.setCursor(javafx.scene.Cursor.HAND);
    Tooltip.install(header,new Tooltip("Расширенные параметры"));
    VBox card=new VBox(12,header,grid,extra);card.setPadding(new Insets(12,12,24,12));card.setMinWidth(0);card.setMaxWidth(Double.MAX_VALUE);return card;
  }
  private double value(HardwareTelemetry t,Device d,Metric metric){
    if(d.id()==CPU)return switch(metric){case MEMORY -> d.bytes()>0&&t.usedRamBytes()>=0?100.0*t.usedRamBytes()/d.bytes():Double.NaN;case LOAD -> t.cpuUsagePercent();default -> Double.NaN;};
    for(GpuTelemetry g:t.gpus())if(g.index()==d.id())return switch(metric){
      case MEMORY -> d.bytes()>0&&g.usedVramBytes()>=0?100.0*g.usedVramBytes()/d.bytes():Double.NaN;
      case LOAD -> g.utilizationPercent();case TEMP -> g.temperatureCelsius();case POWER -> g.powerWatts();case CLOCK -> g.coreClockMHz();};
    return Double.NaN;
  }
  private static void put(Map<String,Label> m,String key,String value){Label label=m.get(key);if(label!=null)label.setText(value);}
  private void update(){
    if(!hardware.isInitialized())return;
    HardwareTelemetry t=hardware.telemetry();
    for(Device d:devices){
      int id=d.id();Map<String,Label> map=readings.get(id);double m=value(t,d,Metric.MEMORY);
      put(map,"load",percent(value(t,d,Metric.LOAD)));put(map,"temp",metric(value(t,d,Metric.TEMP),"°C"));
      put(map,"power",metric(value(t,d,Metric.POWER)," W"));put(map,"clock",metric(value(t,d,Metric.CLOCK)," MHz"));
      GpuTelemetry gpu=t.gpus().stream().filter(g->g.index()==id).findFirst().orElse(null);
      long used=id==CPU?t.usedRamBytes():gpu==null?-1:gpu.usedVramBytes();
      long free=id==CPU?t.freeRamBytes():gpu==null?-1:gpu.freeVramBytes();
      put(map,"memory",valid(m)?String.format(Locale.US,"%.1f / %.1f GB",gib(used),gib(d.bytes())):"N/A");
      put(map,"free",free>=0?String.format(Locale.US,"%.1f GB",gib(free)):"N/A");
      put(map,"fan",gpu==null?"N/A":metric(gpu.fanPercent(),"%"));
      put(map,"memClock",gpu==null?"N/A":metric(gpu.memoryClockMHz()," MHz"));
      put(map,"limit",gpu==null?"N/A":metric(gpu.powerLimitWatts()," W"));
      put(map,"memUtil",gpu==null?"N/A":metric(gpu.memoryUtilizationPercent(),"%"));
      VBox c=cards.get(id);c.setVisible(visible(d));c.setManaged(visible(d));
    }
    resizeCards();
    List<HardwareTelemetry> samples=hardware.history();moveWindow(samples);loadChart.render(samples);memoryChart.render(samples);
  }
  private Color color(Device d){int i=devices.indexOf(d);String[] palette=state.lightTheme.get()?new String[]{"#7045bc","#147c99","#a96016","#237b42","#b63867"}:new String[]{"#aa8aef","#55b9d0","#e4ac65","#64bd83","#e17d99"};return i<palette.length?Color.web(palette[i]):Color.hsb(i*137.508%360,.7,state.lightTheme.get()?.6:.95);}
  private final class HistoryChart extends VBox {
    final Canvas canvas=new Canvas(0,190);final FlowPane legend=new FlowPane(12,6);final boolean memory;
    List<HardwareTelemetry> samples=List.of();
    double axisScale=100;
    HistoryChart(boolean memory){super(7);this.memory=memory;setMinWidth(0);setMaxWidth(Double.MAX_VALUE);Pane plot=new Pane(canvas);canvas.setManaged(false);plot.setMinSize(0,190);plot.setPrefSize(0,190);plot.setMaxSize(Double.MAX_VALUE,190);canvas.widthProperty().bind(plot.widthProperty());canvas.widthProperty().addListener((o,a,b)->draw());getChildren().addAll(plot,legend);}
    Metric metricType(){return memory?Metric.MEMORY:primaryMetric;}
    void render(List<HardwareTelemetry> data){samples=data;axisScale=calculateScale();legend.getChildren().clear();for(Device d:devices)if(visible(d)){Label l=Ui.label((d.id()==CPU?(memory?"RAM":"CPU"):(memory?"VRAM ":"GPU ")+d.id())+" · "+(data.isEmpty()?"N/A":metric(value(data.get(data.size()-1),d,metricType()),metricType().unit)),"body");l.setStyle("-fx-font-size:12px;"); HBox item=new HBox(5,new javafx.scene.shape.Circle(3.5,color(d)),l);item.setAlignment(Pos.CENTER_LEFT);legend.getChildren().add(item);}draw();}
    double calculateScale(){
      Metric mode=metricType();double scale=mode.minimumScale;
      if(mode==Metric.LOAD||mode==Metric.MEMORY)return scale;
      double peak=0,cutoff=targetEnd-period*1000.0-2500;
      for(HardwareTelemetry t:samples)if(t.timestamp().toEpochMilli()>=cutoff)
        for(Device d:devices)if(visible(d)){double v=value(t,d,mode);if(valid(v))peak=Math.max(peak,v);}
      double step=mode==Metric.POWER?50:mode==Metric.CLOCK?500:20;
      return Math.max(scale,Math.ceil(peak/step)*step);
    }
    void draw(){double w=canvas.getWidth(),h=canvas.getHeight();if(w<85)return;var g=canvas.getGraphicsContext2D();g.clearRect(0,0,w,h);double left=66,right=w-8,top=10,bottom=h-22;boolean light=state.lightTheme.get();Color grid=Color.web(light?"#8290a4":"#a4b0c4",.25),text=Color.web(light?"#526071":"#a4b0c4");g.setFont(javafx.scene.text.Font.font(11));g.setLineWidth(1);
      Metric mode=metricType();double scale=axisScale;
      for(int i=0;i<=4;i++){double y=top+(bottom-top)*i/4;g.setStroke(grid);g.strokeLine(left,y,right,y);g.setFill(text);g.fillText(String.format(Locale.US,"%.0f%s",scale*(4-i)/4,mode.unit),0,y+4);}
      for(int i=0;i<=6;i++){double x=left+(right-left)*i/6;g.setStroke(grid);g.strokeLine(x,top,x,bottom);}g.setFill(text);g.fillText("−"+period/60+" мин",left,h-4);g.fillText("Сейчас",right-42,h-4);
      if(samples.isEmpty() || !Double.isFinite(displayedEnd))return;
      double end=displayedEnd,start=end-period*1000.0;
      g.save();g.beginPath();g.rect(left,top,right-left,bottom-top);g.clip();
      for(Device d:devices)if(visible(d)){g.setStroke(color(d));g.setFill(color(d));g.setLineWidth(1.7);g.beginPath();boolean started=false;long last=0;for(HardwareTelemetry t:samples){long ts=t.timestamp().toEpochMilli();if(ts<start-2500)continue; if(ts>end+2500)break;double v=value(t,d,mode);if(!valid(v)){started=false;continue;}double x=left+(ts-start)*(right-left)/(period*1000.0),y=bottom-Math.min(scale,v)*(bottom-top)/scale;if(started&&ts-last<=2500)g.lineTo(x,y);else{g.moveTo(x,y);g.fillOval(x-1.5,y-1.5,3,3);}started=true;last=ts;}g.stroke();}
      g.restore();
    }
  }
}
