package com.neuralsoul.service.tts;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.*;

/** Converts a WAV reference to mono float32 NPY and invokes the bundled ZONOS3 speaker encoder. */
public final class ZonosSpeakerEmbeddingBuilder {
  private ZonosSpeakerEmbeddingBuilder() {}

  public static Path encode(Path root, Path wav, String name, boolean gpu) throws Exception {
    root = root.toAbsolutePath().normalize(); wav = wav.toAbsolutePath().normalize();
    if (!Files.isRegularFile(wav)) throw new FileNotFoundException("WAV не найден: " + wav);
    String safe = name == null ? "" : name.strip().replaceAll("[^a-zA-Z0-9._-]", "_");
    if (safe.isBlank()) safe = "voice";
    Path runtime = root.resolve("runtime/zonos3/spk-encoder-cli.exe");
    Path model = root.resolve("model/tts/zonos3/spk-encoder.gguf");
    Path voices = root.resolve("model/tts/zonos3/voices"); Files.createDirectories(voices);
    Path output = voices.resolve(safe + ".embedding.npy");
    Path pcm = Files.createTempFile(voices, ".speaker-", ".pcm.npy");
    Path log = root.resolve("logs/tts-zonos3-speaker.log"); Files.createDirectories(log.getParent());
    try {
      writePcmNpy(wav, pcm);
      List<String> cmd = List.of(runtime.toString(), model.toString(), "--audio", pcm.toString(),
          output.toString(), gpu ? "--gpu" : "--cpu");
      ProcessBuilder pb = new ProcessBuilder(cmd).directory(runtime.getParent().toFile());
      pb.redirectErrorStream(true); pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
      if (gpu) pb.environment().put("GGML_DISABLE_VULKAN", "1");
      Process p = pb.start();
      if (!p.waitFor(5, TimeUnit.MINUTES)) { p.destroyForcibly(); throw new IOException("Speaker encoder: таймаут"); }
      if (p.exitValue() != 0 || !Files.isRegularFile(output))
        throw new IOException("Speaker encoder завершился с кодом " + p.exitValue() + "; смотри " + log);
      return output;
    } finally { Files.deleteIfExists(pcm); }
  }

  private static void writePcmNpy(Path wav, Path output) throws Exception {
    AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 44100, 16, 1, 2, 44100, false);
    byte[] pcm;
    try (AudioInputStream source = AudioSystem.getAudioInputStream(wav.toFile());
         AudioInputStream converted = AudioSystem.getAudioInputStream(target, source);
         ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
      converted.transferTo(bytes); pcm = bytes.toByteArray();
    }
    int samples = pcm.length / 2;
    String dict = "{'descr': '<f4', 'fortran_order': False, 'shape': (" + samples + ",), }";
    int headerLen = dict.length() + 1;
    int padding = (64 - ((10 + headerLen) % 64)) % 64;
    String header = dict + " ".repeat(padding) + "\n";
    try (OutputStream raw = Files.newOutputStream(output); DataOutputStream out = new DataOutputStream(raw)) {
      out.write(new byte[]{(byte)0x93,'N','U','M','P','Y',1,0});
      int n = header.getBytes(StandardCharsets.US_ASCII).length;
      out.writeByte(n & 0xff); out.writeByte((n >>> 8) & 0xff); out.write(header.getBytes(StandardCharsets.US_ASCII));
      ByteBuffer floats = ByteBuffer.allocate(samples * 4).order(ByteOrder.LITTLE_ENDIAN);
      for (int i = 0; i < samples; i++) {
        int lo = pcm[2*i] & 0xff, hi = pcm[2*i+1]; short value = (short)((hi << 8) | lo);
        floats.putFloat(value / 32768f);
      }
      out.write(floats.array());
    }
  }
}
