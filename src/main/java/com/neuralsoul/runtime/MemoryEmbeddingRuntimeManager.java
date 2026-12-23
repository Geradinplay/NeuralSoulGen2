package com.neuralsoul.runtime;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import com.neuralsoul.hardware.*;

/** Dedicated llama.cpp embedding runtime for BGE-M3. */
public final class MemoryEmbeddingRuntimeManager implements AutoCloseable {
  public static final int PORT = 8081;
  private Process process;

  /** Actual operating system process owned by this runtime; -1 if absent. */
  public synchronized long pid() { return process != null && process.isAlive() ? process.pid() : -1L; }

  public synchronized boolean isRunning() { return process != null && process.isAlive(); }

  public synchronized void start(int threads, Path model, String deviceId) throws Exception {
    start(threads, model, deviceId, false, false);
  }

  public synchronized void start(int threads, Path model, String deviceId,
                                 boolean automatic, boolean allowRamOffload) throws Exception {
    start(threads, model, deviceId, automatic, allowRamOffload, "auto");
  }

  public synchronized void start(int threads, Path model, String deviceId,
                                 boolean automatic, boolean allowRamOffload, String flashAttention) throws Exception {
    start(threads, model, deviceId, automatic, allowRamOffload, flashAttention, "");
  }

  public synchronized void start(int threads, Path model, String deviceId,
                                 boolean automatic, boolean allowRamOffload, String flashAttention, String extraLaunchArgs) throws Exception {
    // Compatibility entry point for callers without a model-card snapshot.
    start(threads, model, deviceId, automatic, allowRamOffload, "По устройству", extraLaunchArgs,
        new LlamaRuntimeParameters(4096, 1, 512, 128, "q8_0", "q8_0", flashAttention));
  }

  public synchronized void start(ModelLaunchConfig cfg) throws Exception {
    start(cfg.threads(), cfg.modelPath(), cfg.device(), cfg.automatic(), cfg.allowRamOffload(),
        cfg.isolation(), cfg.extraLaunchArgs(), cfg.llamaParameters());
  }

  private void start(int threads, Path model, String deviceId, boolean automatic, boolean allowRamOffload,
                     String isolation, String extraLaunchArgs, LlamaRuntimeParameters params) throws Exception {
    if (isRunning()) return;
    Path root=Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
    Path executable=root.resolve("runtime").resolve("llama").resolve("llama.exe");
    model = model.toAbsolutePath().normalize();
    if(!Files.isRegularFile(executable)) throw new FileNotFoundException("Не найден runtime/llama/llama.exe: "+executable);
    if(!Files.isRegularFile(model)) throw new FileNotFoundException("Не найдена memory-модель: "+model);

    ProcessBuilder pb = buildProcess(executable, model, threads, deviceId, automatic, allowRamOffload,
        isolation, extraLaunchArgs, params);
    System.out.println("[Memory/BGE] Starting: " + String.join(" ", pb.command()));
    process=pb.start();
    Process current=process;
    Thread drainer=new Thread(() -> {
      try(BufferedReader r=new BufferedReader(new InputStreamReader(current.getInputStream(), StandardCharsets.UTF_8))){
        String line; while((line=r.readLine())!=null) System.out.println("[bge] "+line);
      }catch(IOException ignored){}
    },"bge-runtime-output");
    drainer.setDaemon(true); drainer.start();
    waitReady(current);
    System.out.println("[Memory/BGE] Ready on http://127.0.0.1:"+PORT);
  }

  /** Prepare the exact argv and environment before spawning the embedding runtime. */
  ProcessBuilder buildProcess(Path executable, Path model, int threads, String deviceId,
                              boolean automatic, boolean allowRamOffload, String isolation,
                              String extraLaunchArgs, LlamaRuntimeParameters params) {
    List<String> command=new ArrayList<>(List.of(
        executable.toString(), "serve", "-m", model.toString(),
        "--host", "127.0.0.1", "--port", Integer.toString(PORT),
        "-t", Integer.toString(Math.max(1,threads)),
        "--embedding", "--pooling", "cls"));
    params.appendArgs(command);
    CudaModelPlacement combined = CudaModelPlacement.resolve(deviceId);
    GpuInfo selectedGpu = combined == null ? selectedGpu(deviceId) : null;
    boolean gpuRequested = combined == null && deviceId != null && deviceId.startsWith("GPU ");
    if (gpuRequested && selectedGpu == null)
      throw new IllegalStateException("Не удалось определить выбранную GPU для Memory Search: " + deviceId);
    boolean isolate = automatic || "По устройству".equals(isolation);
    int cudaIndex = selectedGpu == null ? -1 : cudaIndex(selectedGpu);
    if (combined != null) {
      combined.appendArgs(command);
    } else if (selectedGpu == null) {
      command.add("-ngl"); command.add("0");
    } else {
      command.add("-ngl"); command.add(automatic && allowRamOffload ? "auto" : "all");
      command.add("--main-gpu"); command.add(isolate ? "0" : Integer.toString(cudaIndex));
    }
    ExtraLaunchArgs.append(command, extraLaunchArgs);
    ProcessBuilder pb=new ProcessBuilder(command);
    pb.environment().put("CUDA_DEVICE_ORDER", "PCI_BUS_ID");
    if (combined != null) {
      combined.configure(pb);
    } else if (selectedGpu != null && isolate) {
      String selector = selectedGpu.id() == null || selectedGpu.id().isBlank()
          ? Integer.toString(cudaIndex) : selectedGpu.id();
      pb.environment().put("CUDA_VISIBLE_DEVICES", selector);
      System.out.println("[Memory/BGE] Device: " + selectedGpu.name() + " | CUDA_VISIBLE_DEVICES=" + selector);
    }
    pb.directory(executable.getParent().toFile());
    pb.redirectErrorStream(true);
    return pb;
  }

  private GpuInfo selectedGpu(String deviceId) {
    if (deviceId == null || !deviceId.startsWith("GPU ")) return null;
    try {
      int index = Integer.parseInt(deviceId.substring(4).trim());
      HardwareInfo info = HardwareLocator.getInstance().info();
      if (info != null) for (GpuInfo gpu : info.gpus()) if (gpu.index() == index) return gpu;
    } catch (Exception ignored) {}
    return null;
  }

  private int cudaIndex(GpuInfo selected) {
    List<GpuInfo> nvidia = HardwareLocator.getInstance().info().gpus().stream()
        .filter(g -> "NVIDIA".equalsIgnoreCase(g.vendor()))
        .sorted(Comparator.comparing(g -> g.pciBusId() == null ? "" : g.pciBusId().trim().toLowerCase(Locale.ROOT))).toList();
    for (int i=0; i<nvidia.size(); i++)
      if (Objects.equals(nvidia.get(i).id(), selected.id())) return i;
    return selected.index();
  }

  private void waitReady(Process current)throws Exception{
    HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
    URI uri=URI.create("http://127.0.0.1:"+PORT+"/v1/models");
    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(90);
    while(System.nanoTime()<deadline){
      if(!current.isAlive()) throw new IllegalStateException("BGE llama.exe завершился при загрузке");
      try{
        HttpResponse<Void> r=client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(2)).GET().build(),HttpResponse.BodyHandlers.discarding());
        if(r.statusCode()>=200&&r.statusCode()<500)return;
      }catch(Exception ignored){}
      Thread.sleep(300);
    }
    throw new TimeoutException("BGE runtime не открыл API на порту "+PORT);
  }

  public synchronized void stop(){
    Process p=process; process=null; if(p==null)return;
    p.destroy();
    try{if(!p.waitFor(3,TimeUnit.SECONDS)){p.destroyForcibly();p.waitFor(2,TimeUnit.SECONDS);}}catch(InterruptedException e){Thread.currentThread().interrupt();p.destroyForcibly();}
    System.out.println("[Memory/BGE] stopped");
  }
  public void close(){stop();}
}
