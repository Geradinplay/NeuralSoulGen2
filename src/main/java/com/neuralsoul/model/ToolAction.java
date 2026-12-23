package com.neuralsoul.model;

import com.neuralsoul.files.FilePermissionDecision;
import java.util.UUID;

/** Immutable execution snapshot. The same UUID identifies a card from start to completion. */
public record ToolAction(UUID id, String operation, String target, String command,
    FilePermissionDecision approval, Status status, String diff, String output) {
  public enum Status {
    RUNNING("Выполняется"), SUCCESS("Выполнено"), FAILED("Ошибка"), INTERRUPTED("Прервано");
    private final String label;
    Status(String label) { this.label = label; }
    public String label() { return label; }
  }
  public static ToolAction start(String operation, String target, String command,
      FilePermissionDecision approval) {
    return new ToolAction(UUID.randomUUID(), operation, target, command, approval, Status.RUNNING, "", "");
  }
  public ToolAction update(Status state, String diff, String output) {
    return new ToolAction(id, operation, target, command, approval, state, diff, output);
  }
  public ToolAction interrupt() {
    return status == Status.RUNNING ? update(Status.INTERRUPTED, diff, output) : this;
  }
  public String title() {
    return switch (operation) {
      case "read" -> "Чтение файла";
      case "write" -> "Запись файла";
      case "edit", "patch", "apply_patch" -> "Изменение файлов";
      case "delete" -> "Удаление файла или папки";
      case "command" -> "Выполнение команды";
      case "grep" -> "Поиск по содержимому";
      case "glob", "search" -> "Поиск файлов";
      case "list" -> "Просмотр каталога";
      case "roots" -> "Просмотр дисков";
      default -> operation;
    };
  }
}
