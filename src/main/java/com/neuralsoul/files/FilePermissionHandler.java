package com.neuralsoul.files;

@FunctionalInterface
public interface FilePermissionHandler {
  FilePermissionDecision request(FilePermissionRequest request);
}
