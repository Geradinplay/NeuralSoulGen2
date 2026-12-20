# NeuralSoul

A local JavaFX assistant built with Java 17, llama.cpp, Qdrant, whisper.cpp, and ZONOS3-Mini. All models and native runtimes are stored inside the project directory. Docker and a separate Python installation are not required at runtime.

## Running the application

1. Install JDK 17 and Maven.
2. Open `pom.xml` as a Maven project.
3. Run `com.neuralsoul.Launcher` from the IDE, or execute:

```powershell
mvn clean javafx:run
```

All paths below are relative to the project root. The current installation uses `D:\NEGen2`, but the complete project can be moved to another drive.

## Model directory

Models are stored under `model/`. Main LLM subdirectory names are arbitrary; grouping GGUF files by model family is recommended. NeuralSoul scans these directories and stores the selected paths in the user configuration.

Actual example from `D:\NEGen2\model`:

```text
D:\NEGen2\model\
├── main\                              # Main LLMs and LoRA adapters
│   ├── gemma\
│   │   └── google_gemma-4-26B-A4B-it-Q4_K_M.gguf
│   ├── glm\
│   │   └── GLM-4.7-Flash-Q5_K_S.gguf
│   ├── llama\
│   │   ├── Meta-Llama-3.1-8B-Instruct-Q6_K.gguf
│   │   └── lora\                     # LoRA adapters for a compatible base model
│   │       ├── roleplay.gguf
│   │       ├── roleplay-v3.gguf
│   │       ├── ru.gguf
│   │       └── ts.gguf
│   └── qwen\
│       └── qwen2.5-coder-14b-instruct-q4_k_m.gguf
├── memory\                            # Long-term memory embedding model
│   └── bgeQ4\
│       └── bge-m3-Q4_K_S.gguf
├── web_search\                       # Dedicated Web Search agent LLM
│   └── venus\
│       └── DR-Venus-4B-RL.Q4_K_M.gguf
├── stt\                              # Speech-to-text models
│   └── whisper\
│       └── ggml-large-v3-turbo.bin
└── tts\                              # Text-to-speech models
    └── zonos3\
        ├── backbone-ptq.gguf          # Required ZONOS3-Mini backbone
        ├── zac-keep2.gguf             # Required audio decoder
        ├── spk-encoder.gguf           # Required for WAV to speaker embedding
        ├── steer.gguf                 # Emotion and voice steering directions
        └── voices\
            └── russian-voice-averaged.embedding.npy
```

### Where to place a new model

| Purpose | Directory | Format |
|---|---|---|
| Main LLM | `model/main/<family>/` | `.gguf` |
| Main LLM LoRA | Next to its model, normally `model/main/<family>/lora/` | `.gguf` |
| Memory embeddings | `model/memory/<name>/` | `.gguf` |
| Web Search LLM | `model/web_search/<name>/` | `.gguf` |
| Whisper STT | `model/stt/whisper/` | `.bin` |
| ZONOS3-Mini | `model/tts/zonos3/` | `.gguf` |
| ZONOS3 voices | `model/tts/zonos3/voices/` | `.embedding.npy` |

After copying a model, select it in the NeuralSoul settings. Do not rename ZONOS3 companion files: the application expects `zac-keep2.gguf`, `spk-encoder.gguf`, and `steer.gguf` next to the backbone.

ZONOS3 model files are available from the official model repository:

- [Zyphra/ZONOS3-Mini on Hugging Face](https://huggingface.co/Zyphra/ZONOS3-Mini)
- [Native GGUF setup](https://github.com/Zyphra/ZONOS3-Mini/blob/main/servers/ggml/README.md)

## Native runtime directory

Extract each runtime **in full** into its designated directory. Do not copy only the executable: native runtimes normally require the matching DLL files from the same build.

```text
D:\NEGen2\runtime\
├── llama\
│   ├── llama.exe                     # NeuralSoul starts it with the serve subcommand
│   ├── llama.dll
│   ├── ggml.dll
│   ├── ggml-base.dll
│   ├── ggml-cuda.dll
│   ├── cublas64_12.dll
│   ├── cublasLt64_12.dll
│   ├── cudart64_12.dll
│   └── ...other DLL files from the same archive
├── whisper\
│   ├── whisper-cli.exe
│   ├── whisper.dll
│   ├── ggml*.dll
│   ├── CUDA DLL files (for the CUDA build)
│   └── ...other files from the archive
├── zonos3\
│   ├── zonos3-server.exe
│   ├── spk-encoder-cli.exe
│   ├── cublas64_12.dll
│   ├── cublasLt64_12.dll
│   ├── cudart64_12.dll
│   ├── vulkan-1.dll
│   └── ...Visual C++ runtime DLL files
└── data\
    ├── qdrant.exe
    └── qdrant_storage\               # Created and modified automatically
```

### Runtime versions and repositories

| Component | Version in `D:\NEGen2\runtime` | Repository / download |
|---|---|---|
| llama.cpp | `0.8.0-dev`, build `12005`, commit `e0f142d5d` | [ggml-org/llama.cpp](https://github.com/ggml-org/llama.cpp), [exact commit](https://github.com/ggml-org/llama.cpp/commit/e0f142d5d) |
| whisper.cpp | `1.9.5` | [ggml-org/whisper.cpp](https://github.com/ggml-org/whisper.cpp), [release v1.9.5](https://github.com/ggml-org/whisper.cpp/releases/tag/v1.9.5) |
| Qdrant | `1.17.1` | [qdrant/qdrant](https://github.com/qdrant/qdrant), [release v1.17.1](https://github.com/qdrant/qdrant/releases/tag/v1.17.1) |
| ZONOS3-Mini native ggml | Upstream snapshot; the Windows executable does not embed a version number | [Zyphra/ZONOS3-Mini](https://github.com/Zyphra/ZONOS3-Mini), [native ggml runtime](https://github.com/Zyphra/ZONOS3-Mini/tree/main/servers/ggml) |

### Installing a runtime

1. Stop NeuralSoul and its related processes.
2. Download the required Windows x64 build from the official repository or Releases page.
3. Remove or rename only the old directory for that runtime. Do not modify the other runtime directories.
4. Extract the **entire archive contents** into the appropriate location:
   - llama.cpp → `runtime/llama/`;
   - whisper.cpp → `runtime/whisper/`;
   - ZONOS3 native server → `runtime/zonos3/`;
   - `qdrant.exe` → `runtime/data/`.
5. Do not place model files under `runtime`; models always belong under `model/`.
6. Start NeuralSoul and verify the paths on the corresponding settings page.

The `runtime/data/qdrant_storage/` directory contains the persistent long-term memory database. Do not delete or replace it when updating `qdrant.exe`. Create a backup before performing manual operations on this directory.

## ZONOS3-Mini

NeuralSoul uses the local native session API (`/v2/sessions` and SSE), Russian language conditioning, and speaker embeddings. The legacy WAV conversion method still uses `/v2/generate`. The original WAV file is required only when creating a voice:

```text
WAV → runtime/zonos3/spk-encoder-cli.exe
    → model/tts/zonos3/voices/<voice>.embedding.npy
```

The WAV file is not required for subsequent speech synthesis. An `.embedding.npy` file cannot be decoded back into the original recording.

Both text modes use **one continuous TTS session per LLM reply**. Streaming mode sends APPEND batches during LLM generation; chunk mode waits for the confirmed answer. Batch boundaries do not reset model state, RNG, or the ZAC decoder. The application sends END automatically after successful LLM completion and all APPENDs; cancellation sends STOP. The LLM does not generate these commands. VTS tags and tool calls inside square brackets are excluded from TTS.

`CHUNK_FINISHED` is tentative completion of a text revision, **not** complete audio delivery or playback. It never triggers END; residual code frames and codec samples remain until the final END/drain/flush. Playback completion waits for SESSION_CLOSED and the audio-device fence. SSE float32 audio is converted to PCM16 mono 44.1 kHz through a bounded playback queue.

Session volume leveling is causal and stateful across network packets, not the legacy whole-WAV lookahead leveler. Configured emotion applies to the whole session (no delayed `control_spans`). `chunkTokens` is the generation budget for the **entire session**, not each APPEND. CPU and Vulkan variants under `runtime/zonos3/backends/` are selected automatically when available.

The early-EOA runtime extension is handled explicitly: `EARLY_EOA_REJECTED` is progress only, even after END. The client logs its session-wide counter and the terminal `alignmentTruncationCheck` (`enabled` / `unavailable`), checks applied text revisions, PCM watermarks and the single final codec flush. A pre-fix runtime remains compatible but logs an unavailable-protection diagnostic; transport completion is never a claim of exact spoken-transcript verification. Vulkan uses physical PCI identity when hardware detection supplies it, rather than confusing Windows/NVIDIA ordinals with Vulkan device order. AUTO CPU fallback selects the CPU package when present.

Native sessions own their playback cancellation: a late queue failure must not cancel a newer turn's global audio epoch. After the service confirms its old runtime process has exited, a failed STOP connection to that dead process no longer prevents reopening a session, but the old PCM producer is still joined. Original transport/protocol/model failures remain visible rather than being reduced to generic user cancellation.

Real-weight integration tests are opt-in and use temporary settings and a PCM sink (no speakers):

```powershell
mvn "-Dtest=ZonosNativeIntegrationTest" "-Dzonos.native=true" "-Dzonos.backend=CUDA" test
# Backend can also be CPU or VULKAN. Models are read-only; normal tests do not load them.
```

To test a candidate runtime without replacing the installed package or changing saved GUI settings:

```powershell
mvn "-Dtest=ZonosNativeIntegrationTest" "-Dzonos.native=true" "-Dzonos.backend=VULKAN" "-Dzonos.runtime=D:\ZonosSessionRuntimeNative-fix\out\native-session-vulkan\zonos3-server.exe" "-Dzonos.requireAlignment=true" "-Dzonos.truncation=true" "-Dzonos.captureDir=logs/zonos-new-runtime-java" test
```

This uses temporary settings, a separate server port, and a PCM sink, not the live audio device. The truncation regression saves WAV and expected text for **independent** transcription/listening; a successful SESSION_CLOSED alone is insufficient. Optional `-Dzonos.pci=00000000:04:00.0` also checks Vulkan's actual reported PCI device against the requested physical GPU (use an address from your own hardware).

## Build verification

```powershell
mvn test
mvn package
```

`mvn package` creates `target/NeuralSoul.jar` with dependencies using Maven Shade, not a standalone native executable. Running it still requires a compatible JDK, the selected model files, and the corresponding native runtime files.
