package com.neuralsoul;

import com.neuralsoul.model.*;
import com.neuralsoul.pipeline.*;
import com.neuralsoul.files.FilePermissionRequest;
import com.neuralsoul.service.*;
import com.neuralsoul.service.audio.*;
import com.neuralsoul.config.SttConfig;
import com.neuralsoul.runtime.*;
import com.neuralsoul.memory.*;
import com.neuralsoul.ui.components.*;
import com.neuralsoul.ui.styles.UiStyles;
import com.neuralsoul.ui.pages.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import com.neuralsoul.web.WebSearchAgent;
import com.neuralsoul.web.WebSearchHistoryStore;
import javafx.application.Platform;
import javafx.geometry.*;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;

final class MemoryController {
  private final MemoryService memory;
  private final ExecutorService memoryWriter =
      Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"memory-writer");
        t.setDaemon(true);
        return t;
      });
  MemoryController(AppState state, ServiceLocator services) {
    java.util.function.Supplier<com.neuralsoul.service.api.LlmService> memoryLlm = () -> {
      if (services == null) throw new IllegalStateException("LLM сервис недоступен");
      return services.llm();
    };
    String qdrantUrl = "http://127.0.0.1:" + QdrantRuntimeManager.PORT;
    java.util.EnumMap<Profile, MemoryService> profileMemories =
        new java.util.EnumMap<>(Profile.class);
    for (Profile profile : Profile.values()) {
      ProfileState.MemoryConfig memoryCfg = state.profile(profile).memory();
      LocalMemoryService local = new LocalMemoryService(memoryLlm, state.memorySettings,
          java.nio.file.Path.of(System.getProperty("user.dir"), "data", memoryCfg.fileName()));
      MemoryService service = new QdrantMemoryService(local, qdrantUrl,
          memoryCfg.qdrantCollection(), memoryCfg.semanticCollection());
      profileMemories.put(profile, service);
    }
    this.memory = new ProfileMemoryService(profileMemories, state.activeProfile::get);
  }
  MemoryService service() { return memory; }
  void flush() { memory.save(); }
  void stopWriter() {
    memoryWriter.shutdown();
    try {
      if (!memoryWriter.awaitTermination(3, TimeUnit.SECONDS))
        System.out.println("[Memory] memory-writer did not finish within 3 seconds");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
  void saveExchange(Profile memoryProfile, String memoryRequest, String answer, java.util.function.Consumer<List<AgentIssue>> onIssues) {
                          memoryWriter.submit(() -> {
                            MemoryService target = memory instanceof ProfileMemoryService profiles
                                  ? profiles.service(memoryProfile)
                                  : memory;
                            try {
                              target.saveExchange(memoryRequest, answer);
                            } catch (Exception e) {
                              System.out.println("[Memory] Background exchange save failed: " + e);
                              e.printStackTrace(System.out);
                              onIssues.accept(List.of(AgentIssue.from("Memory Save","Memory",e)));
                            } finally {
                              List<AgentIssue> issues=target.drainOperationIssues();
                              if(!issues.isEmpty()) onIssues.accept(issues);
                            }
                          });
  }
}
