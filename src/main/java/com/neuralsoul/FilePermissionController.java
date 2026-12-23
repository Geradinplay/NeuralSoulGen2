package com.neuralsoul;

import com.neuralsoul.model.*;
import com.neuralsoul.pipeline.*;
import com.neuralsoul.files.FilePermissionRequest;
import com.neuralsoul.files.FilePermissionDecision;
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

final class FilePermissionController {
  private final Stage stage;
  private final AppState state;
  private final BorderPane content;
  private final ChatPage chat;
  private volatile FileToolApprovalMode approvalMode;
  FilePermissionController(Stage stage, AppState state, BorderPane content, ChatPage chat) {
    this.stage = stage;
    this.state = state;
    this.content = content;
    this.chat = chat;
    approvalMode = state.fileToolApprovalMode.get();
    state.fileToolApprovalMode.addListener((o, old, value) -> approvalMode = value);
  }
  FilePermissionDecision requestFilePermission(FilePermissionRequest request) {
    if (request.canAutoConfirm() && approvalMode == FileToolApprovalMode.AUTO_CONFIRM) {
      System.out.println("[FileTool] auto-confirmed: " + request.operation() + " " + request.path());
      return FilePermissionDecision.AUTOMATIC;
    }
    // Preferred UX: an approval block right inside the chat, with code highlighting.
    if (content.getCenter() == chat) {
      FilePermissionDecision accepted = chat.awaitFilePermission(request, state);
      System.out.println("[FileTool] chat-card decision: " + accepted.label()
          + " " + request.operation() + " " + request.path());
      return accepted;
    }
    return showFilePermissionAlert(request) ? FilePermissionDecision.MANUAL : FilePermissionDecision.DENIED;
  }

  /** Modal fallback for permission requests issued while the user is not on the chat page. */
  private boolean showFilePermissionAlert(FilePermissionRequest request) {
    java.util.concurrent.CompletableFuture<Boolean> decision = new java.util.concurrent.CompletableFuture<>();
    Runnable show = () -> {
      try {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.initOwner(stage);
        alert.setTitle("NeuralSoul · Подтверждение инструмента");
        String action = switch (request.operation()) {
          case "command" -> "Выполнить команду";
          case "read" -> "Прочитать файл";
          case "write" -> "Записать файл";
          case "edit" -> "Изменить файл";
          case "patch", "apply_patch" -> "Применить изменение";
          case "grep" -> "Искать внутри файлов";
          case "delete" -> "Удалить файл или папку";
          default -> request.operation();
        };
        alert.setHeaderText(action + "?");
        alert.setContentText("Путь:\n"
            + request.path() + "\n\nОтказ остановит текущую генерацию.");
        TextArea preview = new TextArea(request.details());
        preview.setEditable(false);
        preview.setWrapText(false);
        preview.setPrefColumnCount(80);
        preview.setPrefRowCount(Math.min(22, Math.max(6, request.details().split("\\R", -1).length + 2)));
        UiStyles.monospace(preview);
        alert.getDialogPane().setExpandableContent(preview);
        alert.getDialogPane().setExpanded(true);
        ButtonType accept = new ButtonType("Подтвердить", ButtonBar.ButtonData.OK_DONE);
        ButtonType deny = new ButtonType("Отклонить", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(accept, deny);
        decision.complete(alert.showAndWait().orElse(deny) == accept);
      } catch (Throwable e) {
        decision.complete(false);
      }
    };
    if (Platform.isFxApplicationThread()) show.run(); else Platform.runLater(show);
    try { return decision.get(); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    catch (java.util.concurrent.ExecutionException e) { return false; }
  }

}
