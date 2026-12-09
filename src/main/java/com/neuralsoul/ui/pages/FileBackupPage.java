package com.neuralsoul.ui.pages;

import com.neuralsoul.files.editing.FileBackupHistory;
import com.neuralsoul.files.editing.FileBackupHistory.Entry;
import com.neuralsoul.files.editing.EditEngine;
import com.neuralsoul.ui.components.Ui;
import com.neuralsoul.ui.styles.UiStyles;
import java.awt.Desktop;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

/** Read-only file history; filesystem scans and comparisons never run on the FX thread. */
public final class FileBackupPage extends VBox {
  private static final long MAX_PREVIEW = 512 * 1024;
  private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r, "file-history-preview"); t.setDaemon(true); return t;
  });
  private final ListView<Entry> history = new ListView<>();
  private final Label status = Ui.label("", "muted"), path = Ui.label("", "tiny");
  private final TextArea oldText = area(), newText = area(), diff = area();
  private final Button oldOpen = new Button("Путь к оригиналу"), newOpen = new Button("Путь к результату");
  private final CheckBox enabled = new CheckBox("Сохранять резервные копии файлов");
  private long selectionVersion;
  private boolean loading;
  public FileBackupPage() {
    super(10); setMinWidth(0); setMaxWidth(Double.MAX_VALUE);
    enabled.setSelected(FileBackupHistory.enabled());
    enabled.setOnAction(e -> {
      boolean value = enabled.isSelected(); enabled.setDisable(true);
      IO.execute(() -> { String failure = null; try { FileBackupHistory.setEnabled(value); } catch(Exception ex) { failure = ex.toString(); }
        String message = failure; Platform.runLater(() -> { enabled.setSelected(FileBackupHistory.enabled()); enabled.setDisable(false); if(message != null) status.setText(message); else refresh(); }); });
    });
    Button refresh = new Button("Обновить историю"); refresh.setOnAction(e -> refresh());
    Button folder = new Button("Открыть file_backups"); folder.setOnAction(e -> open(FileBackupHistory.root(), false));
    FlowPane toolbar = new FlowPane(8,8,refresh,folder); toolbar.setAlignment(Pos.CENTER_LEFT);
    status.setWrapText(true); path.setWrapText(true);
    history.setPrefHeight(190); history.setMinWidth(0); history.setMaxWidth(Double.MAX_VALUE); history.setPlaceholder(new Label("История пока пуста"));
    history.getSelectionModel().selectedItemProperty().addListener((o,a,b) -> select(b));
    oldOpen.setDisable(true); newOpen.setDisable(true);
    oldOpen.setOnAction(e -> { Entry x = history.getSelectionModel().getSelectedItem(); if(x != null) open(x.oldFile(),true); });
    newOpen.setOnAction(e -> { Entry x = history.getSelectionModel().getSelectedItem(); if(x != null) open(x.resultFile(),true); });
    VBox left = Ui.card("Оригинал", oldText, oldOpen);
    VBox right = Ui.card("Результат", newText, newOpen);
    for (VBox column : new VBox[]{left, right}) {
      column.setMinWidth(0); column.setPrefWidth(0); column.setMaxWidth(Double.MAX_VALUE);
      HBox.setHgrow(column, Priority.ALWAYS);
    }
    HBox comparison = new HBox(10, left, right);
    oldText.setPrefHeight(280); newText.setPrefHeight(280); diff.setPrefHeight(320);
    ToggleButton compareTab = new ToggleButton("Оригинал / результат");
    ToggleButton diffTab = new ToggleButton("Diff");
    ToggleGroup group = new ToggleGroup();
    for (ToggleButton button : new ToggleButton[]{compareTab, diffTab}) {
      button.setToggleGroup(group); button.setMinWidth(0);
      button.setMaxWidth(Double.MAX_VALUE); HBox.setHgrow(button, Priority.ALWAYS);
    }
    VBox comparisonHost = new VBox();
    Runnable updateMode = () -> {
      boolean showDiff = diffTab.isSelected();
      if (!showDiff) compareTab.setSelected(true);
      UiStyles.voiceMode(compareTab, !showDiff);
      UiStyles.voiceMode(diffTab, showDiff);
      comparisonHost.getChildren().setAll(showDiff ? diff : comparison);
    };
    compareTab.setOnAction(e -> { compareTab.setSelected(true); updateMode.run(); });
    diffTab.setOnAction(e -> { diffTab.setSelected(true); updateMode.run(); });
    compareTab.setSelected(true); updateMode.run();
    getChildren().addAll(Ui.card("История изменений файлов", enabled,
        Ui.label("Копии находятся в .neuralsoul/file_backups. Отключение не удаляет существующую историю.","tiny"), toolbar,status,history),
        Ui.card("Сравнение версий", path, new HBox(8,compareTab,diffTab), comparisonHost));
    refresh();
  }
  private static TextArea area() { TextArea a = new TextArea(); a.setEditable(false); a.setWrapText(false); UiStyles.monospace(a); a.setMinWidth(0); VBox.setVgrow(a, Priority.ALWAYS); return a; }
  public void refresh() {
    if(loading) return; loading=true; Entry selected = history.getSelectionModel().getSelectedItem();
    IO.execute(() -> { try { List<Entry> entries=FileBackupHistory.list(); Platform.runLater(() -> {
      history.getItems().setAll(entries); if(selected != null) entries.stream().filter(x->x.folder().equals(selected.folder())).findFirst().ifPresent(x->history.getSelectionModel().select(x));
      if(history.getSelectionModel().getSelectedItem()==null && !entries.isEmpty()) history.getSelectionModel().select(0);
      status.setText("Записей: " + entries.size() + " · В очереди: " + FileBackupHistory.pending() + (FileBackupHistory.error().isBlank()?"":" · Ошибка: "+FileBackupHistory.error())); loading=false;
    }); } catch(Exception ex) { Platform.runLater(() -> { status.setText(ex.toString()); loading=false; }); } });
  }
  private void select(Entry x) {
    long version=++selectionVersion; oldOpen.setDisable(x==null||x.oldFile()==null); newOpen.setDisable(x==null||x.resultFile()==null);
    path.setText(x==null?"":x.originalPath()); oldText.clear(); newText.clear(); diff.clear(); if(x==null)return;
    IO.execute(() -> { String a=preview(x.oldFile()), b=preview(x.resultFile()); String d;
      if((x.oldFile()!=null && a==null)||(x.resultFile()!=null && b==null)) d="Diff недоступен для бинарных или больших файлов. Откройте сохранённую версию в проводнике.";
      else { try { d=new EditEngine.Plan(List.of(new EditEngine.Change(Path.of(x.originalPath()),a,b))).diff(); } catch(Exception e) { d=e.toString(); } }
      String delta=d; Platform.runLater(() -> { if(version!=selectionVersion)return;
        oldText.setText(x.oldFile()==null?"Версия не существовала":a==null?"Бинарный файл или размер более 512 КиБ":a);
        newText.setText(x.resultFile()==null?"Версия не существует (удалён)":b==null?"Бинарный файл или размер более 512 КиБ":b); diff.setText(delta);
      }); });
  }
  private static String preview(Path p) { if(p==null)return null; try { if(Files.size(p)>MAX_PREVIEW)return null; String s=Files.readString(p); return s.indexOf('\0')>=0?null:s; } catch(Exception e) { return null; } }
  private void open(Path p, boolean selectFile) {
    if(p==null)return; IO.execute(() -> { try {
      if(selectFile && System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("win")) new ProcessBuilder("explorer.exe", "/select,"+p.toAbsolutePath()).start();
      else { if(!selectFile) Files.createDirectories(p); Desktop.getDesktop().open((selectFile?p.getParent():p).toFile()); }
    } catch(Exception e) { Platform.runLater(()->status.setText("Не удалось открыть путь: "+e.getMessage())); } });
  }
}
