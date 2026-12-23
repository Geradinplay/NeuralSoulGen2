package com.neuralsoul.files;

/** The actual authorization used for one tool invocation. */
public enum FilePermissionDecision {
  DENIED("Отклонено"), MANUAL("Подтверждено вручную"), AUTOMATIC("Автоапрув"), NOT_REQUIRED("Не требуется");
  private final String label;
  FilePermissionDecision(String label) { this.label = label; }
  public boolean allowed() { return this != DENIED; }
  public String label() { return label; }
}
