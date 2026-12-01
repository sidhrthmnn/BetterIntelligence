# Adaptive memory

Better Intelligence shares one inference request lease across chat, legacy integrations and the task API. The adaptive memory controller works at the existing request boundaries. There is no extra Android service, Binder method or permission to configure.

## Inference and model fit

- Automatic uses current physical memory, Android memory pressure, thermal status and power saver to choose the requested context ceiling and prompt batch. Performance keeps a larger batch when safe, Balanced uses a mid-size batch and Low RAM prefers a shorter context and a 32-token GGUF prompt batch. Memory Boost can be turned off independently of basic pressure protections.
- The GGUF loader uses memory mapping. Weight residency depends on Android's filesystem cache and the backend. The initial context estimator uses GGUF attention dimensions and a conservative F16 bound. Compatible CPU attention models can use Q8 key storage with F16 values; an unsuccessful context initialization falls back to F16. A recoverable allocation failure can retry the same model once before visible output. GPU failure uses the existing CPU recovery and model-scoped cooldown. CPU/GPU benchmark decisions account for prompt batch, context, model identity and device.
- LiteRT-LM keeps its own graph allocation rules. An export with a fixed-size KV allocation cannot reduce its physical footprint just by requesting a shorter prompt. Each delegate still requires its existing runtime support and admission checks. GPU offload uses shared physical RAM and Qualcomm NPU availability remains specific to validated packages and devices.
- Model cards distinguish temporary pressure from insufficient device RAM and indicate when a text model needs a shorter context. The comparison is an estimate. Download size and available disk space do not establish a model's memory compatibility.
- The selected idle timeout releases model and delegate resources at an idle boundary while keeping the active model preference. Android pressure callbacks also schedule idle release. Chat and external clients reload the same model on demand under the existing shared lease. Conversation history remains in the app-private database and is restored through the normal context builder. Native inference contexts and private messages are excluded from the compiled cache.

## Storage and diagnostics

Settings → Memory & performance offers Memory Boost, the four modes, idle retention and the compiled-cache allowance. Automatic reserves free internal storage and caps the managed cache to a fraction of available space. Manual allowances are further limited by the free-space reserve. Eviction is oldest-first and occurs when runtime resources are idle. A delegate can temporarily grow its compiled cache during initialization before the next safe eviction point.

Clear runtime cache unloads an idle model and removes regenerable runtime files. Model downloads, conversations and app permissions remain available. Diagnostics show app PSS, native and managed heap, effective disk allowance, active backend, observed GGUF batch and key-cache type, and device-reported GPU memory when available. App PSS includes a share of process mappings. It is different from the private allocator footprint and does not capture every driver allocation.

## Verification

Run the Kotlin test suite, Android lint/build and the Rust tests. The opt-in Android tests use a separate validation package.

- `ChatWorkflowDeviceTest` with `assistantWorkflow=true` uses a verified SmolLM2 360M GGUF and records `assistant-workflow.json`. Pass `memoryProfile=LOW_RAM` to verify the CPU key cache and 32-token batch.
- `AdaptiveMemoryDeviceTest` with `adaptiveMemory=true` checks Android memory-pressure handling, successful reload and compiled cache cleanup.
- `SimpleUiDeviceTest` with `simpleUi=true` covers the first message and reply placement and the Memory & performance screen across light, dark and AMOLED modes.
- `LiteRtReleaseDeviceTest` with a staged verified Qwen3 0.6B LiteRT package and SmolLM2 135M GGUF checks native generation, cancellation and engine switching.
- `ServiceIntegrationSetupTest` and `RustServiceCompatibilityTest` exercise the service from a separate Android app UID.
