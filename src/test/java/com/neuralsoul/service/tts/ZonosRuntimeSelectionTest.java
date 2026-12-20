package com.neuralsoul.service.tts;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ZonosRuntimeSelectionTest {
  @TempDir Path root;

  @Test void resolvedCpuAndVulkanUseTheirPackagesButCustomExeStillWorks() throws Exception {
    Path main = Files.createFile(root.resolve("zonos3-server.exe"));
    for (String backend : new String[]{"cpu", "vulkan"}) {
      Path variant = root.resolve("backends").resolve(backend).resolve("zonos3-server.exe");
      Files.createDirectories(variant.getParent()); Files.createFile(variant);
      assertEquals(variant, Zonos3TtsService.executableForBackend(main, backend));
      assertEquals(variant, Zonos3TtsService.executableForBackend(variant, backend));
    }
    assertEquals(main, Zonos3TtsService.executableForBackend(main, "cuda"));
    Path custom = Files.createDirectories(root.resolve("custom")).resolve("zonos3-server.exe");
    assertEquals(custom, Zonos3TtsService.executableForBackend(custom, "cpu"));
  }

  @Test void vulkanUsesPhysicalPciIdentityInsteadOfTheWindowsGpuOrdinal() {
    TtsDevice windowsGpuZero = new TtsDevice(0, "RTX 2060", "NVIDIA", 12L, true,
        "GPU-example", "00000000:04:00.0");
    TtsDevice windowsGpuOne = new TtsDevice(1, "RTX 5060 Ti", "NVIDIA", 16L, true,
        "GPU-other", "00000000:07:00.0");
    assertEquals("0000:04:00.0", Zonos3TtsService.vulkanDeviceSelector(windowsGpuZero, 0));
    assertEquals("0000:07:00.0", Zonos3TtsService.vulkanDeviceSelector(windowsGpuOne, 1));
  }

  @Test void missingHardwareUsesExplicitNativeIndexButMalformedPciCannotSilentlySelectAnotherGpu() {
    assertEquals("1", Zonos3TtsService.vulkanDeviceSelector(null, 1));
    assertEquals("0", Zonos3TtsService.vulkanDeviceSelector(new TtsDevice(0, "GPU", "NVIDIA", 0, true), 0));
    assertThrows(IllegalArgumentException.class, () -> Zonos3TtsService.vulkanDeviceSelector(
        new TtsDevice(0, "GPU", "NVIDIA", 0, true, "", "invalid-pci"), 0));
  }
}
