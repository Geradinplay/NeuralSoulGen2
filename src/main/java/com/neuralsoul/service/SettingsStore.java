package com.neuralsoul.service;

import com.neuralsoul.config.*;
import com.neuralsoul.model.*;
import com.neuralsoul.model.Profile;
import java.util.*;
import java.util.prefs.Preferences;

public final class SettingsStore {
  private static final int FILE_TOOLS_PROMPT_VERSION = 3;
  private final ConfigLocator configs;
  private final ConfigLoader<GuiConfig> legacyLoader;
  private boolean avatarLibraryWritable;
  private Map<String, String> values = new LinkedHashMap<>();

  public SettingsStore() {
    this(ConfigLocator.getInstance());
  }

  public SettingsStore(ConfigLocator configs) {
    this.configs = configs;
    this.legacyLoader = null;
  }

  /** Legacy constructor retained for existing integrations and isolated GUI tests. */
  public SettingsStore(Preferences prefs) {
    this.configs = null;
    this.legacyLoader =
        new ConfigLoader<>() {
          public GuiConfig get() {
            return reload();
          }

          public GuiConfig reload() {
            try {
              Map<String, String> m = new LinkedHashMap<>();
              for (String k : prefs.keys()) m.put(k, prefs.get(k, ""));
              return new GuiConfig(m);
            } catch (Exception e) {
              throw new IllegalStateException(e);
            }
          }

          public void save(GuiConfig c) {
            c.values().forEach(prefs::put);
            try {
              prefs.flush();
            } catch (Exception e) {
              throw new IllegalStateException(e);
            }
          }
        };
  }

  public ConfigLocator configs() {
    return configs != null ? configs : ConfigLocator.getInstance();
  }

  private GuiConfig gui() {
    return legacyLoader != null ? legacyLoader.get() : configs.gui();
  }

  private void saveGui(GuiConfig config) {
    if (legacyLoader != null) legacyLoader.save(config);
    else configs.saveGui(config);
  }

  private boolean getBoolean(String k, boolean fallback) {
    return Boolean.parseBoolean(values.getOrDefault(k, "" + fallback));
  }

  private double getDouble(String k, double fallback) {
    try {
      return Double.parseDouble(values.getOrDefault(k, "" + fallback));
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private int getInt(String k, int fallback) {
    try {
      return Integer.parseInt(values.getOrDefault(k, Integer.toString(fallback)));
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private String get(String k, String fallback) {
    return values.getOrDefault(k, fallback);
  }

  private void put(String k, Object v) {
    values.put(k, Objects.toString(v, ""));
  }

  public void load(AppState s) {
    values = new LinkedHashMap<>(gui().values());
    loadOpenAiCards(s);
    s.avatarUri.set(get("avatar.uri", "ws://localhost:8001"));
    s.avatarFps.set(getInt("avatar.fps",60)==30?30:60);
    s.avatarIdle.set(getBoolean("avatar.idle",true));
    s.avatarLipSync.set(new com.neuralsoul.service.audio.LipSyncService.Config(
        getBoolean("avatar.lipSync.enabled",false), getBoolean("avatar.lipSync.spectral",false),
        get("avatar.lipSync.openParameter","MouthOpen"), get("avatar.lipSync.formParameter","VoiceFrequency"),
        getDouble("avatar.lipSync.gain",5), getDouble("avatar.lipSync.gate",.012),
        getDouble("avatar.lipSync.attackMs",25), getDouble("avatar.lipSync.releaseMs",90),
        getInt("avatar.lipSync.leadMs",0)));
    var oldAnimations = new LinkedHashMap<String,String>();
    try {
      var animations = com.neuralsoul.service.http.Json.object(com.neuralsoul.service.http.Json.read(get("avatar.animations","{}")));
      animations.forEach((k,v)-> {if(v instanceof String text) oldAnimations.put(k,text);});
    } catch (RuntimeException ignored) {}
    s.avatarLibraryError.set("");
    try {
      com.neuralsoul.avatar.AvatarLibrary.load(configs().directory().resolve("avatar-library.json"),s.avatarAnimations,s.avatarEmotions,oldAnimations);
      avatarLibraryWritable=true;
    } catch(Exception ex) {
      avatarLibraryWritable=false;
      s.avatarAnimations.clear();s.avatarAnimations.putAll(com.neuralsoul.avatar.AvatarLibrary.defaultAnimations());s.avatarAnimations.putAll(oldAnimations);
      s.avatarEmotions.clear();s.avatarEmotions.putAll(com.neuralsoul.avatar.AvatarLibrary.defaultEmotions());
      s.avatarLibraryError.set("Ошибка загрузки avatar-library.json; файл не будет перезаписан: "+ex.getMessage());
    }
    s.assistantDisplayName.set(get("appearance.name", "Nina"));
    s.lightTheme.set(getBoolean("appearance.light", false));
    s.backgroundImage.set(get("appearance.background", ""));
    s.backgroundZoom.set(appearanceBound(getDouble("appearance.backgroundZoom", 1), 1, 4, 1));
    s.backgroundX.set(appearanceBound(getDouble("appearance.backgroundX", .5), 0, 1, .5));
    s.backgroundY.set(appearanceBound(getDouble("appearance.backgroundY", .5), 0, 1, .5));
    for (var role : com.neuralsoul.config.AgentPrompts.roles()) {
      String prompt = get("agents.system." + role.name(),
          com.neuralsoul.config.AgentPrompts.defaultPrompt(role));
      if (role == ModelRole.FILE_SEARCH
          && getInt("files.promptVersion", 0) < FILE_TOOLS_PROMPT_VERSION) {
        // Replace the former advisory prompt once: it allowed the model to print code and ask
        // the user to edit manually instead of executing deterministic write/edit/patch tools.
        prompt = com.neuralsoul.config.AgentPrompts.defaultPrompt(role);
        put("files.promptVersion", FILE_TOOLS_PROMPT_VERSION);
      }
      s.agentPrompt(role).set(prompt);
    }
    values.forEach((key, value) -> {
      if (key.startsWith("agents.general.system.")) {
        try {
          String modelKey = new String(java.util.Base64.getUrlDecoder().decode(key.substring("agents.general.system.".length())), java.nio.charset.StandardCharsets.UTF_8);
          s.generalAgentSystemPrompt(modelKey).set(value);
        } catch (IllegalArgumentException error) { System.out.println("[Agents] Invalid saved model key: " + key); }
      }
    });
    s.forceAnswerRecovery.set(getBoolean("modelManagement.forceAnswerRecovery", false));
    s.showChatRecoverableErrors.set(getBoolean("chat.showRecoverableErrors", true));
    s.showChatFatalErrors.set(getBoolean("chat.showFatalErrors", true));
    s.showChatToolCalls.set(getBoolean("chat.showToolCalls", false));
    s.showChatActions.set(getBoolean("chat.showActions", true));
    s.showChatAnimations.set(getBoolean("chat.showAnimations", true));
    s.showChatExpressions.set(getBoolean("chat.showExpressions", true));
    s.voice.set(getBoolean("voice", false));
    s.alwaysListen.set(getBoolean("voice.alwaysListen", false));
    try {
      s.voiceInputMode.set(VoiceInputMode.valueOf(get("voice.inputMode", VoiceInputMode.INTERRUPT.name())));
    } catch (IllegalArgumentException e) {
      s.voiceInputMode.set(VoiceInputMode.INTERRUPT);
    }
    try {
      s.fileToolApprovalMode.set(FileToolApprovalMode.valueOf(
          get("files.approvalMode", FileToolApprovalMode.MANUAL.name())));
    } catch (IllegalArgumentException e) {
      s.fileToolApprovalMode.set(FileToolApprovalMode.MANUAL);
    }
    s.mode.set(get("mode", "Обычный"));
    String savedProfile = get("activeProfile", "NORMAL");
    try { s.activeProfile.set(Profile.valueOf(savedProfile)); } catch (IllegalArgumentException e) { s.activeProfile.set(Profile.NORMAL); }
    // Migrate the old Roleplay chat mode to the new independent profile selector.
    if ("Автономный".equals(s.mode.get()) || "Roleplay".equals(s.mode.get())) {
      s.activeProfile.set(Profile.ROLEPLAY);
      s.mode.set("Обычный");
    }
    // Fresh installations start with the canonical editable general prompt. Existing
    // installations keep their saved copy; the GUI reset button restores the canonical one.
    String defaultPrompt = com.neuralsoul.config.AgentPrompts.defaultGeneralPrompt();
    s.personalityPrompt(Profile.NORMAL).set(get("prompt.personality", ""));
    String generalPrompt = get("prompt.general", defaultPrompt);
    String legacyMemoryPrompt = get("prompt.memoryAgent",
        com.neuralsoul.pipeline.GenerationPipeline.DEFAULT_MEMORY_AGENT_PROMPT);
    // Since Gen2 prompt UI no longer has a separate Memory Agent editor, migrate its
    // instructions into the general prompt once. This keeps existing installations intact.
    if (legacyMemoryPrompt != null && !legacyMemoryPrompt.isBlank()
        && !com.neuralsoul.config.AgentPrompts.hasMemoryRecallSection(generalPrompt)) {
      generalPrompt = generalPrompt.stripTrailing() + "\n\n" + legacyMemoryPrompt.trim();
      System.out.println("[Prompt] Migrated Memory Agent instructions into General prompt");
    }
    s.generalPrompt(Profile.NORMAL).set(generalPrompt);
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      String prefix = promptPrefix(profile);
      s.personalityPrompt(profile).set(get(prefix + ".personality", ""));
      s.generalPrompt(profile).set(get(prefix + ".general", generalPrompt));
    }
    s.memoryAgentPrompt.set(""); // legacy field; no longer a separate prompt layer

    // Built-in agent/tool call syntax is fixed. Ignore legacy custom values that older
    // versions allowed to edit; only model-scoped GENERAL call templates remain editable.
    for (Profile profile : Profile.values()) {
      for (ModelRole role : ProfileState.callTemplateRoles()) {
        s.agentCallTemplate(profile, role).set(ProfileState.defaultAgentCallTemplate(role));
      }
    }

    String defaultModel = configs != null ? configs.llm().model() : "";
    s.selectedModel.set(get("selectedModel", defaultModel));

    // File Search routes are profile-owned. Keep the old "files" key for Main migration/compatibility.
    loadList("files", s.fileRoutes(Profile.NORMAL));
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      loadList("profile." + profile.key() + ".files", s.fileRoutes(profile));
    }
    loadList("tasks", s.tasks);
    loadList("memories", s.memories);
    boolean mainAutomatic = getBoolean("automatic", true);
    boolean mainAllowSwap = getBoolean("modelManagement.allowSwap", getBoolean("unload", true) && getBoolean("load", true));
    boolean mainAllowRam = getBoolean("modelManagement.allowRamOffload", getBoolean("offload", true));
    s.vram.set(clamp(getDouble("vram", 24), 0, 28));
    s.ram.set(clamp(getDouble("ram", 48), 0, 64));
    s.threads.set(clamp(getDouble("threads", 8), 1, 12));
    s.screenCaptureEnabled.set(getBoolean("vision.screenCaptureEnabled", false));
    s.memorySettings.minScore.set(clamp(getDouble("memory.minScore", 0.60), 0, 1));
    s.memorySettings.maxResults.set((int) clamp(getDouble("memory.maxResults", 10), 1, 100));
    s.memorySettings.summarizeOnContextFull.set(getBoolean("memory.summarizeOnContextFull", false));
    s.memorySettings.contextMessages.set((int) clamp(getDouble("memory.contextMessages", 20), 1, 200));
    s.memorySettings.summarizationModel.set(get("memory.summarizationModel", com.neuralsoul.memory.MemorySettings.MAIN_LLM_SUMMARIZER));

    Map<String, Boolean> mainDevices = new LinkedHashMap<>();
    for (Device d : s.devices) mainDevices.put(d.id, getBoolean("device." + d.id, true));
    AppState.ResourceProfileConfig mainResources =
        new AppState.ResourceProfileConfig(mainAutomatic, mainAllowSwap, mainAllowRam, mainDevices);
    s.setResourceProfileConfig(Profile.NORMAL, mainResources);
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      String pk = "profile." + profile.key() + ".resources.";
      Map<String, Boolean> devices = new LinkedHashMap<>();
      for (Device d : s.devices)
        devices.put(d.id, getBoolean(pk + "device." + d.id, mainDevices.getOrDefault(d.id, true)));
      s.setResourceProfileConfig(profile, new AppState.ResourceProfileConfig(
          getBoolean(pk + "automatic", mainAutomatic),
          getBoolean(pk + "allowSwap", mainAllowSwap),
          getBoolean(pk + "allowRamOffload", mainAllowRam), devices));
    }
    s.applyResourceProfile(s.activeProfile.get());

    Set<String> detected = new LinkedHashSet<>();
    for (Device d : s.devices) detected.add(d.id);

    for (ModelAssignment m : s.models) {
      String visionKey = modelSettingsKey(m, Profile.NORMAL) + ".vision.";
      m.visionEnabled.set(getBoolean(visionKey + "enabled", false));
      m.visionModelPath.set(get(visionKey + "path", ""));
      m.visionGpuOffload.set(getBoolean(visionKey + "gpu", false));
      ModelAssignment.ProfileConfig main = loadModelProfile(s, m, Profile.NORMAL, null);
      s.setModelProfileConfig(Profile.NORMAL, m, main);
      s.profile(Profile.NORMAL).fileRouteStorage(m.fileName)
          .set(getBoolean(modelSettingsKey(m, Profile.NORMAL) + ".fileRouteStorage", false));
      s.webReasoningModel(Profile.NORMAL, m.fileName).set(
          get(modelSettingsKey(m, Profile.NORMAL) + ".webReasoningModel", ProfileState.MAIN_LLM_REASONING));
      String mainGeneralDefault = ProfileState.defaultGeneralAgentCallTemplate(m.fileName, m.name);
      String mainLegacyGeneral = values.get("profile." + Profile.NORMAL.key() + ".agentCall.GENERAL");
      String mainGeneralSaved = get(modelSettingsKey(m, Profile.NORMAL) + ".generalCallTemplate",
          mainLegacyGeneral == null || mainLegacyGeneral.isBlank() ? mainGeneralDefault : mainLegacyGeneral);
      if (mainGeneralSaved == null || mainGeneralSaved.isBlank() || !mainGeneralSaved.contains("{task}"))
        mainGeneralSaved = mainGeneralDefault;
      s.generalAgentCallTemplate(Profile.NORMAL, m).set(mainGeneralSaved);
      for (Profile profile : Profile.values()) {
        if (profile == Profile.NORMAL) continue;
        s.setModelProfileConfig(profile, m, loadModelProfile(s, m, profile, main));
        s.profile(profile).fileRouteStorage(m.fileName)
            .set(getBoolean(modelSettingsKey(m, profile) + ".fileRouteStorage",
                s.profile(Profile.NORMAL).fileRouteStorageEnabled(m.fileName)));
        s.webReasoningModel(profile, m.fileName).set(
            get(modelSettingsKey(m, profile) + ".webReasoningModel",
                s.webReasoningModelValue(Profile.NORMAL, m.fileName)));
        String def = ProfileState.defaultGeneralAgentCallTemplate(m.fileName, m.name);
        String legacyGeneral = values.get("profile." + profile.key() + ".agentCall.GENERAL");
        String saved = get(modelSettingsKey(m, profile) + ".generalCallTemplate",
            legacyGeneral == null || legacyGeneral.isBlank() ? def : legacyGeneral);
        if (saved == null || saved.isBlank() || !saved.contains("{task}")) saved = def;
        s.generalAgentCallTemplate(profile, m).set(saved);
      }
    }
    for (Profile profile : Profile.values()) normalizeMainRole(s, profile);
    s.applyProfile(s.activeProfile.get());
    for (Profile profile : Profile.values()) loadAgentGraph(s, profile);

  }

  private void loadAgentGraph(AppState state, Profile profile) {
    AgentGraph graph = state.agentGraph(profile);
    String prefix = "profile." + profile.key() + ".agentGraph.";
    graph.setConfigured(getBoolean(prefix + "configured", false));
    graph.setTypedTopology(getBoolean(prefix + "typedTopology", false));
    for (String key : values.keySet()) {
      if (!key.startsWith(prefix + "meta.")) continue;
      String tail = key.substring((prefix + "meta.").length());
      int dot = tail.indexOf('.'); if (dot < 1) continue;
      try {
        String id = new String(java.util.Base64.getUrlDecoder().decode(tail.substring(0,dot)), java.nio.charset.StandardCharsets.UTF_8);
        if (tail.endsWith(".active")) graph.setActive(id, getBoolean(key, true));
        if (tail.endsWith(".disabledVisible") && getBoolean(key, false)) graph.setNodeEnabled(id, false);
        if (tail.endsWith(".name")) graph.name(id, get(key, ""));
      } catch (IllegalArgumentException ignored) {}
    }
    String customPrefix = prefix + "custom.";
    for (String key : values.keySet()) {
      if (!key.startsWith(customPrefix) || !key.endsWith(".kind")) continue;
      String base = key.substring(0, key.length() - 4);
      String id = base.substring(customPrefix.length(), base.length() - 1);
      try {
        graph.putCustomNode(new AgentGraph.Node(id, get(base + "label", id), get(base + "model", ""),
            ModelRole.valueOf(get(base + "role", "GENERAL")), AgentGraph.Node.Kind.valueOf(get(key, "MODEL_AGENT")), get(base + "description", ""), get(base + "instruction", "")));
      } catch (IllegalArgumentException ignored) {}
    }
    String rememberedPrefix = prefix + "remembered.";
    for (String key : values.keySet()) {
      if (!key.startsWith(rememberedPrefix) || !key.endsWith(".kind")) continue;
      String base = key.substring(0, key.length() - 4);
      String id = base.substring(rememberedPrefix.length(), base.length() - 1);
      try {
        graph.rememberNode(new AgentGraph.Node(id, get(base + "label", id), get(base + "model", ""),
            ModelRole.valueOf(get(base + "role", "GENERAL")), AgentGraph.Node.Kind.valueOf(get(key, "MODEL_AGENT"))));
      } catch (IllegalArgumentException ignored) {}
    }
    graph.maxDepth.set((int) clamp(getDouble(prefix + "maxDepth", 4), 1, 32));
    int transitions = (int) clamp(getDouble(prefix + "maxTransitions", 128), 1, 256);
    // The previous default 12 interrupted the normal research cycle. Preserve other custom values.
    if (getInt(prefix + "budgetVersion", 0) == 0 && transitions == 12) transitions = 128;
    graph.maxTransitions.set(transitions);
    String edgePrefix = prefix + "edge.";
    LinkedHashSet<String> encodedEdges = new LinkedHashSet<>();
    for (String key : values.keySet()) {
      if (!key.startsWith(edgePrefix)) continue;
      String rest = key.substring(edgePrefix.length());
      int dot = rest.indexOf('.');
      if (dot > 0) encodedEdges.add(rest.substring(0, dot));
    }
    for (String encoded : encodedEdges) {
      try {
        String decoded = new String(java.util.Base64.getUrlDecoder().decode(encoded),
            java.nio.charset.StandardCharsets.UTF_8);
        int split = decoded.indexOf('\0');
        if (split <= 0 || split >= decoded.length() - 1) continue;
        String source = decoded.substring(0, split), target = decoded.substring(split + 1);
        AgentGraph.Edge edge = graph.connect(source, target);
        String key = edgePrefix + encoded + ".";
        edge.enabled.set(getBoolean(key + "enabled", true));
        edge.forwardContext.set(getBoolean(key + "forwardContext", true));
        edge.required.set(getBoolean(key + "required", false));
        try { edge.type.set(AgentGraph.RouteType.valueOf(get(key + "type", "TASK"))); }
        catch (IllegalArgumentException invalid) { edge.type.set(AgentGraph.RouteType.TASK); }
        edge.callTag.set(get(key + "callTag", ""));
        edge.maxCalls.set((int) clamp(getInt(key + "maxCalls", AgentGraph.defaultCalls(source, target)), -1, 10000));
        edge.maxIterations.set((int) clamp(getInt(key + "maxIterations", AgentGraph.defaultIterations(source, target)), -1, 10000));
        edge.maxSearchCalls.set((int) clamp(getInt(key + "maxSearchCalls", AgentGraph.defaultSearchCalls()), -1, 10000));
        edge.maxFetchCalls.set((int) clamp(getInt(key + "maxFetchCalls", AgentGraph.defaultFetchCalls()), -1, 10000));
        edge.inputInstruction.set(get(key + "input", ""));
        edge.outputInstruction.set(get(key + "output", ""));
      } catch (IllegalArgumentException error) {
        System.out.println("[AgentGraph] Invalid edge key: " + encoded);
      }
    }
    if (getInt(prefix + "budgetVersion", 0) < 2) {
      AgentGraph.Edge review = graph.edges().get(AgentGraph.edgeKey(AgentGraph.webSearchId(), AgentGraph.reasoningId()));
      AgentGraph.Edge retry = graph.edges().get(AgentGraph.edgeKey(AgentGraph.reasoningId(), AgentGraph.webSearchId()));
      if (review != null && retry != null) {
        String reviewRaw = review.sourceId() + '\0' + review.targetId();
        String retryRaw = retry.sourceId() + '\0' + retry.targetId();
        String reviewKey = edgePrefix + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(reviewRaw.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".";
        String retryKey = edgePrefix + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(retryRaw.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".";
        review.maxIterations.set((int) clamp(getInt(retryKey + "maxCalls", 14), -1, 10000));
        retry.maxCalls.set((int) clamp(getInt(reviewKey + "maxIterations", 2), -1, 10000));
        review.maxSearchCalls.set(retry.maxSearchCalls.get());
        review.maxFetchCalls.set(retry.maxFetchCalls.get());
      }
    }
    String nodePrefix = prefix + "node.";
    LinkedHashSet<String> encodedNodes = new LinkedHashSet<>();
    for (String key : values.keySet()) {
      if (!key.startsWith(nodePrefix)) continue;
      String rest = key.substring(nodePrefix.length());
      int dot = rest.indexOf('.');
      if (dot > 0) encodedNodes.add(rest.substring(0, dot));
    }
    for (String encoded : encodedNodes) {
      try {
        String nodeId = new String(java.util.Base64.getUrlDecoder().decode(encoded),
            java.nio.charset.StandardCharsets.UTF_8);
        String key = nodePrefix + encoded + ".";
        if (values.containsKey(key + "x") && values.containsKey(key + "y"))
          graph.position(nodeId, getDouble(key + "x", 0), getDouble(key + "y", 0));
      } catch (IllegalArgumentException error) {
        System.out.println("[AgentGraph] Invalid node position key: " + encoded);
      }
    }
    // Existing installations had an implicit Main -> every agent topology.
    state.ensureDefaultAgentGraph(profile);
    state.reconcileWebReasoningRoutes(profile);
    graph.removeMissingNodes(AgentTopology.allNodes(state, profile).stream().map(AgentGraph.Node::id).toList());
    migrateDirectionalInstructions(graph);
  }

  /** Legacy output prompts must not execute on the outgoing arrow. */
  private static void migrateDirectionalInstructions(AgentGraph graph) {
    for (AgentGraph.Edge edge : new java.util.ArrayList<>(graph.edges().values())) {
      String legacy = java.util.Objects.toString(edge.outputInstruction.get(), "").trim();
      if (legacy.isEmpty()) continue;
      // The old RESULT handler applied both fields in the same direction.
      AgentGraph.Edge destination = edge.type.get() == AgentGraph.RouteType.RESULT ? edge
          : graph.edges().get(AgentGraph.edgeKey(edge.targetId(), edge.sourceId()));
      if (destination == null || destination == edge && edge.type.get() != AgentGraph.RouteType.RESULT) {
        // Preserve orphaned legacy text in the config, but do not execute it.
        continue;
      }
      boolean compatible = edge.type.get() == AgentGraph.RouteType.RESULT
          || ((edge.type.get() == AgentGraph.RouteType.TASK || edge.type.get() == AgentGraph.RouteType.DATA)
              && destination.type.get() == AgentGraph.RouteType.RESULT)
          || (edge.type.get() == AgentGraph.RouteType.DATA && destination.type.get() == AgentGraph.RouteType.RETRY)
          || (edge.type.get() == AgentGraph.RouteType.RETRY && destination.type.get() == AgentGraph.RouteType.DATA);
      if (!compatible) continue;
      String existing = java.util.Objects.toString(destination.inputInstruction.get(), "").trim();
      if (existing.isEmpty()) destination.inputInstruction.set(legacy);
      else if (!existing.equals(legacy) && !existing.endsWith("\n\n" + legacy))
        destination.inputInstruction.set(existing + "\n\n" + legacy);
      edge.outputInstruction.set("");
    }
  }


  private void normalizeMainRole(AppState s, Profile profile) {
    boolean claimed = false;
    for (ModelAssignment m : s.models) {
      if (!m.generalModel()) continue;
      ModelAssignment.ProfileConfig cfg = s.modelProfileConfig(profile, m);
      if (!cfg.roles().contains(ModelRole.MAIN_LLM)) continue;
      if (!claimed) { claimed = true; continue; }
      Set<ModelRole> roles = new LinkedHashSet<>(cfg.roles());
      roles.remove(ModelRole.MAIN_LLM);
      s.setModelProfileConfig(profile, m, new ModelAssignment.ProfileConfig(
          cfg.enabled(), cfg.device(), cfg.ctxSize(), cfg.maxOutputTokens(), cfg.fileSearchMaxVisited(), cfg.parallel(), cfg.batchSize(), cfg.ubatchSize(),
          cfg.cacheTypeK(), cfg.cacheTypeV(), cfg.flashAttention(), cfg.extraLaunchArgs(), cfg.isolation(), roles, cfg.placements(), cfg.loras(), cfg.remoteModelId()));
    }
  }

  public void save(AppState s) {
    saveOpenAiCards(s);
    put("avatar.uri",s.avatarUri.get());
    put("avatar.fps",s.avatarFps.get());
    put("avatar.idle",s.avatarIdle.get());
    var lip=s.avatarLipSync.get();
    put("avatar.lipSync.enabled",lip.enabled());
    put("avatar.lipSync.spectral",lip.spectral());
    put("avatar.lipSync.openParameter",lip.openParameter());
    put("avatar.lipSync.formParameter",lip.formParameter());
    put("avatar.lipSync.gain",lip.gain());
    put("avatar.lipSync.gate",lip.gate());
    put("avatar.lipSync.attackMs",lip.attackMs());
    put("avatar.lipSync.releaseMs",lip.releaseMs());
    put("avatar.lipSync.leadMs",lip.leadMs());
    if(avatarLibraryWritable) try {
      com.neuralsoul.avatar.AvatarLibrary.save(configs().directory().resolve("avatar-library.json"),s.avatarAnimations,s.avatarEmotions);
      values.remove("avatar.animations");s.avatarLibraryError.set("");
    } catch(Exception ex) {s.avatarLibraryError.set("Не удалось сохранить библиотеку: "+ex.getMessage());}
    put("appearance.name", s.displayName());
    put("appearance.light", s.lightTheme.get());
    put("appearance.background", s.backgroundImage.get());
    put("appearance.backgroundZoom", s.backgroundZoom.get());
    put("appearance.backgroundX", s.backgroundX.get());
    put("appearance.backgroundY", s.backgroundY.get());
    s.generalAgentSystemPromptsSnapshot().forEach((key, value) ->
      put("agents.general.system." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)), value));
    for (var role : com.neuralsoul.config.AgentPrompts.roles())
      put("agents.system." + role.name(), s.agentPrompt(role).get());
    put("files.promptVersion", FILE_TOOLS_PROMPT_VERSION);
    s.snapshotActiveProfile(s.activeProfile.get());
    put("modelManagement.forceAnswerRecovery", s.forceAnswerRecovery.get());
    put("chat.showRecoverableErrors", s.showChatRecoverableErrors.get());
    put("chat.showFatalErrors", s.showChatFatalErrors.get());
    put("chat.showToolCalls", s.showChatToolCalls.get());
    put("chat.showActions", s.showChatActions.get());
    put("chat.showAnimations", s.showChatAnimations.get());
    put("chat.showExpressions", s.showChatExpressions.get());
    put("voice", s.voice.get());
    put("voice.alwaysListen", s.alwaysListen.get());
    put("voice.inputMode", s.voiceInputMode.get() == null ? VoiceInputMode.INTERRUPT.name() : s.voiceInputMode.get().name());
    put("files.approvalMode", s.fileToolApprovalMode.get() == null
        ? FileToolApprovalMode.MANUAL.name() : s.fileToolApprovalMode.get().name());
    put("mode", s.mode.get());
    put("activeProfile", s.activeProfile.get().name());
    for (Profile profile : Profile.values()) saveAgentGraph(s, profile);
    put("prompt.personality", s.personalityPrompt(Profile.NORMAL).get());
    put("prompt.general", s.generalPrompt(Profile.NORMAL).get());
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      String prefix = promptPrefix(profile);
      put(prefix + ".personality", s.personalityPrompt(profile).get());
      put(prefix + ".general", s.generalPrompt(profile).get());
    }
    put("prompt.memoryAgent", "");
    for (Profile profile : Profile.values()) {
      for (ModelRole role : ProfileState.callTemplateRoles()) {
        // Overwrite legacy editable values with the canonical built-in protocol.
        put("profile." + profile.key() + ".agentCall." + role.name(),
            ProfileState.defaultAgentCallTemplate(role));
      }
    }
    put("selectedModel", s.selectedModel.get());
    // Persist each profile's File Search routes as JSON arrays in gui.json.
    put("files", com.neuralsoul.service.http.Json.write(s.fileRoutes(Profile.NORMAL)));
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      put("profile." + profile.key() + ".files",
          com.neuralsoul.service.http.Json.write(s.fileRoutes(profile)));
    }
    put("tasks", com.neuralsoul.service.http.Json.write(s.tasks));
    put("memories", com.neuralsoul.service.http.Json.write(s.memories));
    AppState.ResourceProfileConfig mainResources = s.resourceProfileConfig(Profile.NORMAL);
    put("automatic", mainResources.automatic());
    put("modelManagement.allowSwap", mainResources.allowSwap());
    put("modelManagement.allowRamOffload", mainResources.allowRamOffload());
    for (Profile profile : Profile.values()) {
      if (profile == Profile.NORMAL) continue;
      AppState.ResourceProfileConfig cfg = s.resourceProfileConfig(profile);
      String pk = "profile." + profile.key() + ".resources.";
      put(pk + "automatic", cfg.automatic());
      put(pk + "allowSwap", cfg.allowSwap());
      put(pk + "allowRamOffload", cfg.allowRamOffload());
      for (Device d : s.devices) put(pk + "device." + d.id, cfg.devices().getOrDefault(d.id, true));
    }
    put("vram", s.vram.get());
    put("ram", s.ram.get());
    put("threads", s.threads.get());
    put("vision.screenCaptureEnabled", s.screenCaptureEnabled.get());
    put("memory.minScore", s.memorySettings.minScore.get());
    put("memory.maxResults", s.memorySettings.maxResults.get());
    put("memory.summarizeOnContextFull", s.memorySettings.summarizeOnContextFull.get());
    put("memory.contextMessages", s.memorySettings.contextMessages.get());
    put("memory.summarizationModel", s.memorySettings.summarizationModel.get());

    for (Device d : s.devices) put("device." + d.id, mainResources.devices().getOrDefault(d.id, true));
    for (ModelAssignment m : s.models) {
      String visionKey = modelSettingsKey(m, Profile.NORMAL) + ".vision.";
      put(visionKey + "enabled", m.visionEnabled.get());
      put(visionKey + "path", m.visionModelPath.get());
      put(visionKey + "gpu", m.visionGpuOffload.get());
      for (Profile profile : Profile.values()) {
        saveModelProfile(s, m, profile, s.modelProfileConfig(profile, m));
        put(modelSettingsKey(m, profile) + ".fileRouteStorage",
            s.profile(profile).fileRouteStorageEnabled(m.fileName));
        put(modelSettingsKey(m, profile) + ".webReasoningModel",
            s.webReasoningModelValue(profile, m.fileName));
        String generalTemplate = s.generalAgentCallTemplate(profile, m).get();
        if (generalTemplate == null || generalTemplate.isBlank() || !generalTemplate.contains("{task}"))
          generalTemplate = ProfileState.defaultGeneralAgentCallTemplate(m.fileName, m.name);
        put(modelSettingsKey(m, profile) + ".generalCallTemplate", generalTemplate);
      }
    }

    saveGui(new GuiConfig(values));
  }

  private void saveAgentGraph(AppState state, Profile profile) {
    AgentGraph graph = state.agentGraph(profile);
    String prefix = "profile." + profile.key() + ".agentGraph.";
    put(prefix + "maxDepth", graph.maxDepth.get());
    put(prefix + "maxTransitions", graph.maxTransitions.get());
    put(prefix + "budgetVersion", 2);
    put(prefix + "configured", graph.configured());
    put(prefix + "typedTopology", graph.typedTopology());
    values.keySet().removeIf(key -> key.startsWith(prefix + "meta."));
    Set<String> ids = new LinkedHashSet<>(graph.inactiveNodes());
    ids.addAll(graph.names().keySet()); ids.add(AgentGraph.commandToolsId());
    for (String id : ids) {
      String key = prefix + "meta." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".";
      put(key + "active", graph.isActive(id));
      put(key + "disabledVisible", graph.disabledVisibleNodes().contains(id));
      put(key + "name", graph.names().getOrDefault(id, ""));
    }
    values.keySet().removeIf(key -> key.startsWith(prefix + "custom."));
    graph.customNodes().values().forEach(node -> {
      String key = prefix + "custom." + node.id() + ".";
      put(key + "label", node.label()); put(key + "model", node.modelKey());
      put(key + "role", node.role().name()); put(key + "kind", node.kind().name());
      put(key + "description", node.description()); put(key + "instruction", node.instruction());
    });
    graph.rememberNodes(AgentTopology.allNodes(state,profile));
    values.keySet().removeIf(key -> key.startsWith(prefix + "remembered."));
    graph.rememberedNodes().values().forEach(node -> {
      String key = prefix + "remembered." + node.id() + ".";
      put(key + "label", node.label()); put(key + "model", node.modelKey());
      put(key + "role", node.role().name()); put(key + "kind", node.kind().name());
    });
    // Remove deleted routes from the persistent flat map before writing current routes.
    values.keySet().removeIf(key -> key.startsWith(prefix + "edge."));
    for (AgentGraph.Edge edge : graph.edges().values()) {
      String raw = edge.sourceId() + '\0' + edge.targetId();
      String encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
          raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      String key = prefix + "edge." + encoded + ".";
      put(key + "enabled", edge.enabled.get());
      put(key + "required", edge.required.get());
      put(key + "type", edge.type.get().name());
      put(key + "callTag", edge.callTag.get());
      put(key + "forwardContext", edge.forwardContext.get());
      put(key + "maxCalls", edge.maxCalls.get());
      put(key + "maxIterations", edge.maxIterations.get());
      put(key + "maxSearchCalls", edge.maxSearchCalls.get());
      put(key + "maxFetchCalls", edge.maxFetchCalls.get());
      put(key + "input", edge.inputInstruction.get());
      put(key + "output", edge.outputInstruction.get());
    }
    values.keySet().removeIf(key -> key.startsWith(prefix + "node."));
    graph.positions().forEach((nodeId, position) -> {
      String encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
          nodeId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      String key = prefix + "node." + encoded + ".";
      put(key + "x", position.x());
      put(key + "y", position.y());
    });
  }

  /** Only public metadata is stored. Never serialize API keys. */
  private void saveOpenAiCards(AppState state) {
    List<Map<String, Object>> cards = new ArrayList<>();
    for (ModelAssignment m : state.models) {
      if (!m.cloudModel()) continue;
      cards.add(Map.of("id", m.fileName.substring("openai/".length()), "name", m.name,
          "models", m.openAi.models()));
    }
    put("openai.cards", com.neuralsoul.service.http.Json.write(cards));
  }

  private void loadOpenAiCards(AppState state) {
    try {
      Object decoded = com.neuralsoul.service.http.Json.read(get("openai.cards", "[]"));
      if (!(decoded instanceof List<?> cards)) return;
      for (Object item : cards) {
        try {
          Map<String, Object> card = com.neuralsoul.service.http.Json.object(item);
          String id = com.neuralsoul.service.http.Json.text(card.get("id"));
          String name = com.neuralsoul.service.http.Json.text(card.get("name"));
          if (name.isBlank()) continue;
          if (state.models.stream().anyMatch(m -> m.fileName.equals("openai/" + id))) continue;
          List<String> modelIds = new ArrayList<>();
          if (card.get("models") instanceof List<?> ids)
            for (Object modelId : ids) if (modelId instanceof String text) modelIds.add(text);
          var connection = com.neuralsoul.service.http.OpenAiConnection.restore(id, modelIds);
          state.addOpenAiModel(ModelAssignment.openAi(id, name, connection));
        } catch (RuntimeException invalid) {
          System.err.println("[OpenAI] Invalid saved connection metadata; skipped");
        }
      }
    } catch (RuntimeException invalid) {
      System.err.println("[OpenAI] Cannot restore saved connection metadata");
    }
  }

  private String modelSettingsKey(ModelAssignment m, Profile profile) {
    String base = "model." + (m.memoryOnly ? "memory." : "") + m.fileName;
    return profile == Profile.NORMAL ? base : "profile." + profile.key() + "." + base;
  }

  private ModelAssignment.ProfileConfig loadModelProfile(
      AppState s, ModelAssignment m, Profile profile, ModelAssignment.ProfileConfig fallback) {
    String base = "model." + (m.memoryOnly ? "memory." : "") + m.fileName;
    String k = profile == Profile.NORMAL ? base : "profile." + profile.key() + "." + base;

    boolean enabled = getBoolean(k + ".enabled", fallback == null ? m.generalModel() && !m.cloudModel() : fallback.enabled());
    int ctx = (int) clamp(getDouble(k + ".ctxSize", fallback == null ? m.ctxSize.get() : fallback.ctxSize()), 256, 262144);
    int maxOutputTokens = (int) clamp(getDouble(k + ".maxOutputTokens", fallback == null ? m.maxOutputTokens.get() : fallback.maxOutputTokens()), 64, 131072);
    int fileSearchMaxVisited = (int) clamp(getDouble(k + ".fileSearchMaxVisited", fallback == null ? 120_000 : fallback.fileSearchMaxVisited()), 1_000, 5_000_000);
    int parallel = (int) clamp(getDouble(k + ".parallel", fallback == null ? 1 : fallback.parallel()), 1, 16);
    int batch = (int) clamp(getDouble(k + ".batchSize", fallback == null ? 512 : fallback.batchSize()), 32, 8192);
    int ubatch = (int) clamp(getDouble(k + ".ubatchSize", fallback == null ? 128 : fallback.ubatchSize()), 32, 8192);
    String cacheK = get(k + ".cacheTypeK", fallback == null ? "q8_0" : fallback.cacheTypeK());
    String cacheV = get(k + ".cacheTypeV", fallback == null ? "q8_0" : fallback.cacheTypeV());
    String flashAttention = com.neuralsoul.model.FlashAttention.normalize(get(k + ".flashAttention", fallback == null ? "auto" : fallback.flashAttention()));
    String extraLaunchArgs = get(k + ".extraLaunchArgs", fallback == null ? "" : fallback.extraLaunchArgs());
    String isolation = get(k + ".isolation", fallback == null ? "Нет" : fallback.isolation());
    if (!"По устройству".equals(isolation)) isolation = "Нет";

    Set<String> detected = new LinkedHashSet<>();
    for (Device d : s.devices) detected.add(d.id);
    String fallbackDevice = fallback == null ? m.device.get() : fallback.device();
    String device = get(k, fallbackDevice);
    if (m.cloudModel()) device = "";
    else if (!("Auto".equals(device) || ModelPlacement.available(device, detected))) device = "Auto";
    String remoteModelId = m.cloudModel() ? get(k + ".remoteModelId", fallback == null
        ? m.remoteModelId.get() : fallback.remoteModelId()) : "";

    // Existing search role assignments remain active after an upgrade. New GGUFs
    // are merely discovered, NOT auto-enabled, until the user clicks Connect.
    // Legacy search roles on regular LLMs are ignored; those roles can only be
    // assigned to models physically discovered inside model/memory.
    Set<ModelRole> roles = new LinkedHashSet<>();
    String defaultRoles = fallback == null
        ? m.roles.stream().map(ModelRole::name).sorted().collect(java.util.stream.Collectors.joining(","))
        : fallback.roles().stream().map(ModelRole::name).sorted().collect(java.util.stream.Collectors.joining(","));
    String rolesKey = k + ".roles";
    boolean rolesWereSaved = values.containsKey(rolesKey);
    String savedRoles = rolesWereSaved ? values.getOrDefault(rolesKey, "") : defaultRoles;
    for (String roleName : savedRoles.split(",")) {
      if (roleName.isBlank()) continue;
      String normalizedRole = roleName.trim();
      if ("RESEARCH".equalsIgnoreCase(normalizedRole)) normalizedRole = "WEB_SEARCH";
      try {
        ModelRole role = ModelRole.valueOf(normalizedRole);
        if (m.memoryOnly) {
          if (role == ModelRole.MEMORY) roles.add(role);
        } else if (m.webSearchOnly) {
          if (role == ModelRole.WEB_SEARCH) roles.add(role);
        } else if (role != ModelRole.MEMORY && role != ModelRole.FILE_SEARCH
            && role != ModelRole.WEB_SEARCH) {
          roles.add(role);
        }
      } catch (IllegalArgumentException ignored) {}
    }
    // An explicitly saved empty role list is meaningful for both types.
    if (m.generalModel() && !m.cloudModel() && roles.isEmpty() && fallback == null && !rolesWereSaved)
      roles.add(ModelRole.MAIN_LLM);

    Map<String, Boolean> placements = new LinkedHashMap<>();
    for (Device d : s.devices) {
      boolean fb = fallback == null ? d.id.equals(device) : fallback.placements().getOrDefault(d.id, d.id.equals(device));
      boolean value = getBoolean(k + ".placement." + d.id, fb);
      placements.put(d.id, d.enabled.get() && value);
    }
    Map<String, ModelAssignment.LoraConfig> loras = new LinkedHashMap<>();
    for (LoraSetting adapter : m.loras) {
      ModelAssignment.LoraConfig fb = fallback == null ? null : fallback.loras().get(adapter.relativePath);
      String lk = k + ".lora." + keyPart(adapter.relativePath);
      boolean loraEnabled = getBoolean(lk + ".enabled", fb != null && fb.enabled());
      double loraScale = clamp(getDouble(lk + ".scale", fb == null ? 1.0 : fb.scale()), -16.0, 16.0);
      loras.put(adapter.relativePath, new ModelAssignment.LoraConfig(loraEnabled, loraScale));
    }
    return new ModelAssignment.ProfileConfig(enabled, device, ctx, maxOutputTokens, fileSearchMaxVisited, parallel, batch, ubatch,
        cacheK, cacheV, flashAttention, extraLaunchArgs, isolation, roles, placements, loras, remoteModelId);
  }

  private void saveModelProfile(
      AppState s, ModelAssignment m, Profile profile, ModelAssignment.ProfileConfig cfg) {
    String base = "model." + (m.memoryOnly ? "memory." : "") + m.fileName;
    String k = profile == Profile.NORMAL ? base : "profile." + profile.key() + "." + base;
    put(k + ".enabled", cfg.enabled());
    put(k + ".ctxSize", cfg.ctxSize());
    put(k + ".maxOutputTokens", cfg.maxOutputTokens());
    put(k + ".fileSearchMaxVisited", cfg.fileSearchMaxVisited());
    put(k + ".parallel", cfg.parallel());
    put(k + ".batchSize", cfg.batchSize());
    put(k + ".ubatchSize", cfg.ubatchSize());
    put(k + ".cacheTypeK", cfg.cacheTypeK());
    put(k + ".cacheTypeV", cfg.cacheTypeV());
    put(k + ".flashAttention", cfg.flashAttention());
    put(k + ".extraLaunchArgs", cfg.extraLaunchArgs());
    put(k + ".isolation", cfg.isolation());
    put(k, cfg.device());
    if (m.cloudModel()) put(k + ".remoteModelId", cfg.remoteModelId());
    put(k + ".roles", cfg.roles().stream().map(ModelRole::name).sorted()
        .collect(java.util.stream.Collectors.joining(",")));
    for (Device d : s.devices)
      put(k + ".placement." + d.id, cfg.placements().getOrDefault(d.id, false));
    for (Map.Entry<String, ModelAssignment.LoraConfig> entry : cfg.loras().entrySet()) {
      String lk = k + ".lora." + keyPart(entry.getKey());
      put(lk + ".enabled", entry.getValue().enabled());
      put(lk + ".scale", entry.getValue().scale());
    }
  }

  private String promptPrefix(Profile profile) {
    return switch (profile) {
      case NORMAL -> "prompt";
      case ROLEPLAY -> "prompt.roleplay";
      case PROFILE_1 -> "prompt.profile1";
      case PROFILE_2 -> "prompt.profile2";
      case PROFILE_3 -> "prompt.profile3";
      case PROFILE_4 -> "prompt.profile4";
      case PROFILE_5 -> "prompt.profile5";
    };
  }

  private String keyPart(String value) {
    return java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  private void loadList(String key, javafx.collections.ObservableList<String> target) {
    String raw = values.get(key);
    if (raw == null) return;
    try {
      Object parsed = com.neuralsoul.service.http.Json.read(raw);
      if (parsed instanceof List<?> list)
        target.setAll(
            list.stream().filter(String.class::isInstance).map(String.class::cast).toList());
    } catch (IllegalArgumentException ignored) {
    }
  }

  private static double appearanceBound(double v, double min, double max, double fallback) {
    return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : fallback;
  }

  private double clamp(double v, double min, double max) {
    return Double.isFinite(v) ? Math.max(min, Math.min(max, v)) : min;
  }
}
