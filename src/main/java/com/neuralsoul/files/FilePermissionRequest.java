package com.neuralsoul.files;

/** Only explicitly supported operations may bypass the manual confirmation dialog. */
public record FilePermissionRequest(String operation, String path, String details) {
  public boolean canAutoConfirm() {
    if (operation == null) return false;
    return switch (operation) {
      case "read", "grep", "write", "edit", "patch", "apply_patch", "delete", "command" -> true;
      default -> false;
    };
  }
}
