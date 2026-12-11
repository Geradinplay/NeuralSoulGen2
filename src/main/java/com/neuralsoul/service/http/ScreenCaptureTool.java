package com.neuralsoul.service.http;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;
import javax.imageio.ImageIO;

/** On-demand primary display capture. No disk files, no background capture. */
public final class ScreenCaptureTool {
  private ScreenCaptureTool() {}
  public static String capture() throws AWTException, IOException {
    if (GraphicsEnvironment.isHeadless()) throw new IOException("No graphical desktop");
    GraphicsDevice device = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
    Rectangle bounds = device.getDefaultConfiguration().getBounds();
    BufferedImage image = new Robot(device).createScreenCapture(bounds);
    // Bound image dimensions and encoded size; keep text readable on ordinary 1080p displays.
    double scale = Math.min(1.0, 2560.0 / Math.max(image.getWidth(), image.getHeight()));
    if (scale < 1.0) {
      BufferedImage resized = new BufferedImage(Math.max(1, (int)(image.getWidth()*scale)),
          Math.max(1, (int)(image.getHeight()*scale)), BufferedImage.TYPE_INT_RGB);
      Graphics2D g = resized.createGraphics();
      try { g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(image, 0, 0, resized.getWidth(), resized.getHeight(), null); }
      finally { g.dispose(); }
      image = resized;
    }
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    if (!ImageIO.write(image, "png", bytes) || bytes.size() > 12 * 1024 * 1024)
      throw new IOException("Screenshot exceeds image limit");
    return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
  }
}
