package com.neuralsoul.ui.components;

import com.neuralsoul.model.AppState;
import com.neuralsoul.model.ChatAttachments;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.imageio.ImageIO;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.input.Clipboard;

/** Routes file/image clipboard payloads through the same draft attachments as drag-and-drop. */
public final class ChatClipboardAttachments {
  private static final long MAX_PIXELS = 24_000_000L;
  private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

  private ChatClipboardAttachments() {}

  /** True only when a file/image paste was handled (including an explicit failure).
   * Plain text belongs to the native JavaFX text input, not this handler.
   */
  public static boolean paste(AppState state) {
    if (state.busy.get() || state.recording.get()) return false;
    try {
      Clipboard clipboard=Clipboard.getSystemClipboard();
      // Windows Explorer may also expose a textual representation. Prefer the actual files.
      if (clipboard.hasFiles()) {
        var files=clipboard.getFiles();
        if (files!=null && !files.isEmpty()) {
          ChatAttachments.add(state.chatAttachments,files);
          return true;
        }
      }
      // Screenshot, copied image from a browser, Paint, etc. No network or magic path detection.
      if (clipboard.hasImage()) {
        Image image=clipboard.getImage();
        if (image==null || image.isError()) {
          state.status.set("Не удалось прочитать изображение из буфера обмена");
          return true;
        }
        Path saved=saveImage(image,Path.of(".neuralsoul","clipboard-attachments"));
        ChatAttachments.add(state.chatAttachments,List.of(saved.toFile()));
        return true;
      }
      return false;
    } catch(IOException | RuntimeException failure) {
      state.status.set("Не удалось вставить вложение: "+(failure.getMessage()==null
          ?failure.getClass().getSimpleName():failure.getMessage()));
      return true;
    }
  }

  /** A real local PNG keeps the file available to vision/File Tools and sent-message previews. */
  static Path saveImage(Image source,Path directory) throws IOException {
    double w=source.getWidth(),h=source.getHeight();
    if(!Double.isFinite(w)||!Double.isFinite(h)||w<1||h<1
        ||w>Integer.MAX_VALUE||h>Integer.MAX_VALUE||w*h>MAX_PIXELS)
      throw new IOException("Изображение слишком большое (максимум 24 Мп)");
    int width=(int)w,height=(int)h;
    var reader=source.getPixelReader();
    if(reader==null) throw new IOException("Изображение недоступно");
    BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
    // Read one row at a time to avoid holding another full-size pixel array.
    int[] row=new int[width];
    for(int y=0;y<height;y++) {
      reader.getPixels(0,y,width,1,PixelFormat.getIntArgbInstance(),row,0,width);
      image.setRGB(0,y,width,1,row,0,width);
    }
    Path folder=directory.toAbsolutePath().normalize();
    Files.createDirectories(folder);
    Path path=Files.createTempFile(folder,"clipboard-"+STAMP.format(LocalDateTime.now())+"-",".png");
    boolean success=false;
    try {
      if(!ImageIO.write(image,"png",path.toFile())) throw new IOException("Кодировщик PNG недоступен");
      success=true;
      return path;
    } finally {
      image.flush();
      if(!success) Files.deleteIfExists(path);
    }
  }
}
