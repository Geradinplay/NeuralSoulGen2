package com.neuralsoul.ui.pages;

import com.neuralsoul.hardware.*;
import com.neuralsoul.model.*;
import com.neuralsoul.ui.components.*;
import java.util.*;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.util.Duration;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;

public final class DashboardPage extends VBox {
  private final HardwareLocator hardware = HardwareLocator.getInstance();

  private final Label cpuValue = Ui.label("—", "body");
  private final ProgressBar cpuBar = Ui.progress(0, "");

  private final Label ramValue = Ui.label("—", "body");
  private final ProgressBar ramBar = Ui.progress(0, "");

  private final Map<Integer, Label> gpuUsageValues = new HashMap<>();
  private final Map<Integer, ProgressBar> gpuUsageBars = new HashMap<>();
  private final Map<Integer, Label> gpuVramValues = new HashMap<>();
  private final Map<Integer, ProgressBar> gpuVramBars = new HashMap<>();
  private final Map<Integer, Label> gpuDetails = new HashMap<>();

  private AutoCloseable telemetrySubscription;
  private final Map<ProgressBar, Timeline> progressAnimations = new HashMap<>();
  private static final Duration PROGRESS_ANIMATION_DURATION = Duration.millis(750);

  private final Timeline refresh;
  public record ServiceView(String name, String detail, String status, String page) {}

  public DashboardPage(AppState state, Consumer<String> navigate, Runnable settings,
      java.util.function.Supplier<List<ServiceView>> serviceSnapshot) {
    super(10);
    setPadding(new Insets(18, 22, 18, 22));
    Label profile = Ui.label("", "muted");
    Label systemStatus = Ui.label("", "card-title");
    Label modelCount = Ui.label("", "page-title");
    Label serviceCount = Ui.label("", "page-title");
    VBox services = new VBox(8);
    ScrollPane serviceScroll = Ui.scroll(services);
    serviceScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    serviceScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
    serviceScroll.setPrefViewportHeight(340);
    serviceScroll.setMinHeight(120);
    serviceScroll.setPrefHeight(340);
    serviceScroll.setMaxHeight(Double.MAX_VALUE);
    VBox.setVgrow(serviceScroll, Priority.ALWAYS);
    VBox events = new VBox(6);
    Label current = Ui.label("", "body"); current.setWrapText(true);
    getChildren().addAll(Ui.row(new VBox(3, Ui.label("Обзор системы", "page-title"), profile), Ui.spacer(), systemStatus),
        new ResponsiveColumns(2, 540, Ui.card("Назначенные модели", modelCount), Ui.card("Готовые / работающие сервисы", serviceCount)),
        new ResponsiveColumns(2, 780, buildHardwareCard(settings), Ui.card("Сервисы и агенты", serviceScroll)),
        Ui.card("Последние события", current, events));
    Runnable update = () -> {
      profile.setText("NeuralSoul · " + state.displayName() + " · " + state.activeProfile.get().label());
      systemStatus.setText(state.systemStarting.get() ? "Starting" : state.systemRunning.get() ? "Running" : "Offline");
      modelCount.setText(Long.toString(state.models.stream().filter(m -> { var cfg = state.modelProfileConfig(state.activeProfile.get(), m); return cfg.enabled() && !cfg.roles().isEmpty(); }).count()));
      List<ServiceView> snapshot = serviceSnapshot.get();
      serviceCount.setText(snapshot.stream().filter(v -> v.status().equals("Ready") || v.status().equals("Running")).count() + " / " + snapshot.size());
      var appearanceKey = List.of(snapshot, state.lightTheme.get());
      if (!appearanceKey.equals(services.getUserData())) {
        services.setUserData(appearanceKey); services.getChildren().clear();
        for (ServiceView v : snapshot) {
          Label detail = Ui.label(v.detail(), "tiny"); detail.setWrapText(true);
          VBox text = new VBox(3, Ui.label(v.name(), "card-title"), detail); text.setMinWidth(0); HBox.setHgrow(text, Priority.ALWAYS);
          Label status = Ui.label(v.status(), "body"); status.setWrapText(true); status.setMaxWidth(130);
          boolean light = state.lightTheme.get();
          String color = v.status().equals("Ready") || v.status().equals("Running") ? (light ? "#16734d" : "#75cba3")
              : v.status().startsWith("Error") || v.status().startsWith("Ошибка") ? (light ? "#a82a37" : "#ef8790")
              : v.status().equals("Starting") || v.status().equals("Not configured") ? (light ? "#8a6115" : "#e1bc73")
              : (light ? "#586575" : "#a5afbd");
          status.setStyle("-fx-text-fill:" + color + ";");
          Button config = Ui.link("Настройки →", () -> navigate.accept(v.page()));
          services.getChildren().addAll(Ui.row(text, status, config), new Separator());
        }
      }
      current.setText(state.status.get());
      List<String> recent = List.copyOf(state.dashboardEvents);
      if (!recent.equals(events.getUserData())) {
        events.setUserData(recent); events.getChildren().clear();
        if (recent.isEmpty()) events.getChildren().add(Ui.label("Пока нет событий", "muted"));
        for (String event : recent) { Label l = Ui.label(event, "body"); l.setWrapText(true); events.getChildren().add(l); }
      }
    };
    refresh = new Timeline(new KeyFrame(Duration.seconds(1), e -> update.run()));
    refresh.setCycleCount(Timeline.INDEFINITE);
    sceneProperty().addListener((obs, oldScene, newScene) -> {
      if (newScene != null) { startHardwareUpdates(); update.run(); refresh.play(); }
      else { refresh.stop(); stopHardwareUpdates(); }
    });
    update.run();
  }

  private VBox buildHardwareCard(Runnable settings) {
    List<Node> rows = new ArrayList<>();
    rows.add(
        Ui.row(
            Ui.label("Система", "card-title"),
            Ui.spacer(),
            Ui.link("Подробно →", settings)));

    if (!hardware.isInitialized()) {
      rows.add(Ui.label("Мониторинг оборудования не инициализирован", "tiny"));
      return Ui.card("", rows.toArray(Node[]::new));
    }

    HardwareInfo info = hardware.info();

    rows.add(hardwareGroup("Процессор · CPU", info.cpu().name(),
        meter("Загрузка CPU", cpuValue, cpuBar)));
    rows.add(new Separator());
    rows.add(hardwareGroup("Оперативная память · RAM", "",
        meter("Использовано", ramValue, ramBar)));

    for (GpuInfo gpu : info.gpus()) {
      rows.add(new Separator());

      Label usageValue = Ui.label("—", "body");
      ProgressBar usageBar = Ui.progress(0, "");
      gpuUsageValues.put(gpu.index(), usageValue);
      gpuUsageBars.put(gpu.index(), usageBar);
      

      Label vramValue = Ui.label("—", "body");
      ProgressBar vramBar = Ui.progress(0, "");
      gpuVramValues.put(gpu.index(), vramValue);
      gpuVramBars.put(gpu.index(), vramBar);
      

      Label details = Ui.label("—", "body");
      gpuDetails.put(gpu.index(), details);
      details.setWrapText(true);
      rows.add(hardwareGroup("Видеокарта · GPU " + gpu.index(), gpu.name(),
          meter("Загрузка GPU", usageValue, usageBar),
          meter("Видеопамять · VRAM", vramValue, vramBar), details));
    }

    return Ui.card("", rows.toArray(Node[]::new));
  }

  private VBox hardwareGroup(String title, String subtitle, Node... metrics) {
    VBox group = new VBox(5);
    group.setPadding(new Insets(4, 2, 4, 2));
    Label heading = Ui.label(title, "card-title"); heading.setWrapText(true);
    group.getChildren().add(heading);
    if (!subtitle.isEmpty()) { Label name = Ui.label(subtitle, "body"); name.setWrapText(true); group.getChildren().add(name); }
    group.getChildren().addAll(metrics);
    return group;
  }

  private Node meter(String name, Label value, ProgressBar bar) {
    bar.setMaxWidth(Double.MAX_VALUE);
    VBox.setVgrow(bar, Priority.NEVER);
    Label caption = Ui.label(name, "body"); caption.setWrapText(true); caption.setMinWidth(0);
    value.setMinWidth(Region.USE_PREF_SIZE);
    value.setStyle("-fx-font-weight: bold;");
    return new VBox(3, Ui.row(caption, Ui.spacer(), value), bar);
  }

  private void startHardwareUpdates() {
    if (!hardware.isInitialized() || telemetrySubscription != null) return;

    telemetrySubscription =
        hardware.subscribe(
            telemetry -> Platform.runLater(() -> { if (getScene() != null) updateHardwareUi(telemetry); }));
  }

  private void stopHardwareUpdates() {
    if (telemetrySubscription == null) return;
    try {
      telemetrySubscription.close();
    } catch (Exception ignored) {
    }
    telemetrySubscription = null;

    for (Timeline animation : progressAnimations.values()) animation.stop();
    progressAnimations.clear();
  }

  private void updateHardwareUi(HardwareTelemetry telemetry) {
    HardwareInfo info = hardware.info();

    setPercent(cpuBar, cpuValue, telemetry.cpuUsagePercent());

    long totalRam = info.memory().totalBytes();
    long usedRam = telemetry.usedRamBytes();
    double ramAmount = totalRam > 0 ? (double) usedRam / totalRam : 0;
    animateProgress(ramBar, usedRam >= 0 && totalRam > 0 ? clamp01(ramAmount) : 0);
    ramValue.setText(usedRam >= 0 && totalRam > 0 ?
        String.format(Locale.US, "%.1f / %.1f GB", gib(usedRam), gib(totalRam)) : "N/A");

    Map<Integer, GpuTelemetry> current = new HashMap<>();
    for (GpuTelemetry gpu : telemetry.gpus()) current.put(gpu.index(), gpu);

    for (GpuInfo infoGpu : info.gpus()) {
      GpuTelemetry gpu = current.get(infoGpu.index());
      if (gpu == null) {
        setPercent(gpuUsageBars.get(infoGpu.index()), gpuUsageValues.get(infoGpu.index()), Double.NaN);
        animateProgress(gpuVramBars.get(infoGpu.index()), 0);
        gpuVramValues.get(infoGpu.index()).setText("N/A");
        gpuDetails.get(infoGpu.index()).setText("Телеметрия недоступна");
        continue;
      }

      Label usageValue = gpuUsageValues.get(infoGpu.index());
      ProgressBar usageBar = gpuUsageBars.get(infoGpu.index());
      setPercent(usageBar, usageValue, gpu.utilizationPercent());

      Label vramValue = gpuVramValues.get(infoGpu.index());
      ProgressBar vramBar = gpuVramBars.get(infoGpu.index());

      if (gpu.usedVramBytes() >= 0 && infoGpu.totalVramBytes() > 0) {
        animateProgress(
            vramBar,
            clamp01((double) gpu.usedVramBytes() / infoGpu.totalVramBytes()));
        vramValue.setText(
            String.format(
                Locale.US,
                "%.1f / %.1f GB",
                gib(gpu.usedVramBytes()),
                gib(infoGpu.totalVramBytes())));
      } else {
        animateProgress(vramBar, 0);
        vramValue.setText("N/A");
      }

      Label details = gpuDetails.get(infoGpu.index());
      if (details != null) {
        List<String> parts = new ArrayList<>();
        if (gpu.temperatureCelsius() >= 0)
          parts.add(String.format(Locale.US, "Темп. %.0f°C", gpu.temperatureCelsius()));
        if (gpu.powerWatts() >= 0)
          parts.add(String.format(Locale.US, "Мощность %.0f W", gpu.powerWatts()));
        if (gpu.fanPercent() >= 0)
          parts.add(String.format(Locale.US, "Вент. %.0f%%", gpu.fanPercent()));
        details.setText(parts.isEmpty() ? "Телеметрия недоступна" : String.join(" · ", parts));
      }
    }
  }

  private void setPercent(ProgressBar bar, Label value, double percent) {
    if (bar == null || value == null) return;
    if (!Double.isFinite(percent) || percent < 0) {
      animateProgress(bar, 0);
      value.setText("N/A");
      return;
    }
    animateProgress(bar, clamp01(percent / 100.0));
    value.setText(String.format(Locale.US, "%.0f%%", percent));
  }

  private void animateProgress(ProgressBar bar, double target) {
    Timeline previous = progressAnimations.remove(bar);
    if (previous != null) previous.stop();

    Timeline animation =
        new Timeline(
            new KeyFrame(
                PROGRESS_ANIMATION_DURATION,
                new KeyValue(
                    bar.progressProperty(),
                    target,
                    Interpolator.EASE_BOTH)));

    animation.setOnFinished(event -> progressAnimations.remove(bar, animation));
    progressAnimations.put(bar, animation);
    animation.play();
  }

  private static double clamp01(double value) {
    return Math.max(0, Math.min(1, value));
  }

  private static double gib(long bytes) {
    return bytes / 1024.0 / 1024.0 / 1024.0;
  }
}
