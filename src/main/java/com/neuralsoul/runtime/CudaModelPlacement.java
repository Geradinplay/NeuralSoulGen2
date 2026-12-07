package com.neuralsoul.runtime;

import com.neuralsoul.hardware.*;
import com.neuralsoul.model.ModelPlacement;
import java.util.*;

/** Combined manual placements for llama.cpp. Never exposes unselected CUDA devices. */
final class CudaModelPlacement {
  private final String placement;
  private final String selectors;
  private final boolean ram;
  private final int gpuCount;

  private CudaModelPlacement(String placement, String selectors, boolean ram, int gpuCount) {
    this.placement = placement;
    this.selectors = selectors;
    this.ram = ram;
    this.gpuCount = gpuCount;
  }

  static CudaModelPlacement resolve(String value) {
    if (!ModelPlacement.combined(value)) return null;
    HardwareInfo hw = HardwareLocator.getInstance().info();
    if (hw == null) throw new IllegalStateException("Не удалось определить GPU для размещения: " + value);
    return resolve(value, hw.gpus());
  }

  static CudaModelPlacement resolve(String value, List<GpuInfo> hardware) {
    if (!ModelPlacement.combined(value)) return null;
    List<String> ids = new ArrayList<>();
    ids.add("CPU");
    for (GpuInfo gpu : hardware) ids.add("GPU " + gpu.index());
    if (!ModelPlacement.available(value, ids))
      throw new IllegalArgumentException("Недопустимое комбинированное размещение: " + value);
    List<String> selectors = new ArrayList<>();
    for (String id : ModelPlacement.gpuIds(value)) {
      int index = Integer.parseInt(id.substring(4));
      GpuInfo gpu = hardware.stream().filter(g -> g.index() == index).findFirst().orElseThrow();
      if (!"NVIDIA".equalsIgnoreCase(gpu.vendor())
          && (gpu.name() == null || !gpu.name().toLowerCase(Locale.ROOT).contains("nvidia")))
        throw new IllegalArgumentException("Для комбинированного CUDA-размещения не подходит: " + gpu.name());
      if (gpu.id() == null || !gpu.id().startsWith("GPU-"))
        throw new IllegalStateException("Не определён CUDA UUID для " + gpu.name());
      selectors.add(gpu.id());
    }
    return new CudaModelPlacement(value, String.join(",", selectors), ModelPlacement.ram(value), selectors.size());
  }

  void appendArgs(List<String> command) {
    // Full GPU mode uses all offloadable layers; hybrid leaves the fitter free to pick layers.
    Collections.addAll(command, "-ngl", ram ? "auto" : "all", "--fit", ram ? "on" : "off",
        "--split-mode", gpuCount > 1 ? "layer" : "none", "--main-gpu", "0");
  }

  void configure(ProcessBuilder pb) {
    pb.environment().put("CUDA_DEVICE_ORDER", "PCI_BUS_ID");
    pb.environment().put("CUDA_VISIBLE_DEVICES", selectors);
    System.out.println("[Runtime/Placement] " + placement + " | CUDA_VISIBLE_DEVICES=" + selectors
        + " | split=" + (gpuCount > 1 ? "layer" : "none") + " | RAM fallback=" + ram);
  }
}
