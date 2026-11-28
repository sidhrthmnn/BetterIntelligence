# BI One 1.0 — Project Status Tracker

- **Updated:** 2026-11-28T23:58:30Z
- **Developer:** Have an Idea
- **Selected Foundation:** `Qwen/Qwen3.5-4B` (`851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`, `Apache-2.0`)
- **Runner-Up Colab Baseline:** `google/gemma-4-E4B-it` (`4ecc2ba63bcac23ba4a767fc87025b1450f84c9c`, `Apache-2.0`)
- **Compute Budget:** **51.95** compute units consumed (`209.90` -> `157.95` remaining, **0** active sessions, `0.00/hr`; within `200` provisional allowance)
- **Hugging Face Release:** [`sidhrth/BI-1`](https://huggingface.co/sidhrth/BI-1) (`revision: 17afff1a636a9bbf7bf57eeca5d78d4d87692149`, `16` verified files; [published_release.json](published_release.json))
- **App Integration:** **BI One 1.0** (`BI-One-1.0-Q4_K_M.gguf`) integrated as **Primary Model** on Better Intelligence 3.0.1 (`dfcf12f`) across [library.json](../../library.json), [model-library.json](../../../app/src/main/assets/model-library.json), [ModelLibrary.kt](../../../app/src/main/java/com/example/engine/ModelLibrary.kt), [AutomaticModelSelector.kt](../../../app/src/main/java/com/example/engine/AutomaticModelSelector.kt), [AiCoreRepository.kt](../../../app/src/main/java/com/example/data/AiCoreRepository.kt), [TaskRouter.kt](../../../app/src/main/java/com/example/tasks/TaskRouter.kt), [ModelPresentation.kt](../../../app/src/main/java/com/example/ui/screens/ModelPresentation.kt), [ModelCollectionCard.kt](../../../app/src/main/java/com/example/ui/screens/ModelCollectionCard.kt), [ModelsScreen.kt](../../../app/src/main/java/com/example/ui/screens/ModelsScreen.kt), and [CapabilitySetup.kt](../../../app/src/main/java/com/example/ui/screens/CapabilitySetup.kt)

## Completed Cloud Training, Evaluation & GGUF Delivery
- **Colab Environment:** `NVIDIA A100-SXM4-40GB` (`8.16 CU/hr`; `L4` returned HTTP 503). VM session `bi-one` cleanly stopped after artifact downloads and SHA-256 verification.
- **Stage-1 Full Text QLoRA SFT ([colab_training_report.json](colab_training_report.json)):**
  - `23,500` train / `400` val samples (`15,842.03s`, peak VRAM `17.568 GB`), `60,948,480` trainable LoRA params (`1.3249%`).
  - Final metrics: `train_loss=0.6376`, `eval_loss=0.7182`, `eval_mean_token_accuracy=0.7942`.
  - Multimodal Vision+Text stage exited 1 at step 25 (`ValueError: Mismatch in image token count` due to `max_seq_length=1536` truncation on an oversized Cauldron image) and fell back cleanly to Stage-1 checkpoint, leaving the frozen native vision encoder intact.
- **Stage-2 Polish SFT ([colab_polish_training_report.json](colab_polish_training_report.json)):**
  - Triggered after initial eval (`12/15`, `release_gate_passed=false`) revealed missing `<|im_end|>` EOS stopping in generation and tool-hallucination / bare-prompt regressions traced to tool-less `smoltalk2` `function_tool_calling` rows.
  - Curated `3,200` train / `320` val examples (dropped `1,113` train / `70` val tool-less `function_tool_calling` rows, cleaned duplicate `<tool_call>` text, stripped system prompts on 50% of reliability/BI rows), resumed from Stage-1 adapter (`1,942.92s`, peak VRAM `17.567 GB`): **`train_loss=0.3640`**, **`eval_loss=0.4040`**, **`eval_mean_token_accuracy=0.8840`**.
  - Final LoRA adapter archived locally to `D:\BI-Antigravity\bi-one-data\bi_one_1.0_final_adapter.tar.gz` (`117,155,833` bytes, SHA-256 `b462551a8d74a8ecad88b00ecc2392d58dd94c708103e582da96f00d53c104f1`).
- **Head-to-Head Evaluation ([colab_eval_report.json](colab_eval_report.json)):**
  - `Qwen/Qwen3.5-4B` baseline: **14/15** (`0.9333`, `13.22 tok/s`, `3.804 GB` peak VRAM, missed `gsm8k_1`).
  - **BI One 1.0 (Stage-2 Adapter):** **14/15** (**`0.9333`**, `delta=0.0`, **`release_gate_passed=true`**, `7.71 tok/s`, `6.353 GB` peak VRAM) — clean `<|im_end|>` stopping (`4–83` tokens on short answers); passed `gpqa_1`, `bi_neuron_sequel`, and `bi_unknown` without hallucinated tool calls; missed only `gsm8k_1` (`52`).
- **`llama.cpp` `v0.8.0` GGUF & Vision Projector Export ([gguf_export_manifest.json](gguf_export_manifest.json), [gguf_eval_report.json](gguf_eval_report.json)):**
  - Exported with `llama.cpp` `v0.8.0` (`8642541`) to match [CMakeLists.txt](../../../app/src/main/cpp/CMakeLists.txt) (`blk.X.ssm_beta.weight` layout) and `imatrix` calibrated (`80` chunks on `imatrix_calibration.txt`).
  - **Language Model:** [BI-One-1.0-Q4_K_M.gguf](../../BI-One-1.0-Q4_K_M.gguf) — **`2,708,804,416` bytes (`~2.52 GiB`)**, `imatrix_used=true`, SHA-256 `5bce214cd6af853e06372dafcc73250e0c7fbcfbe0773666600bcc335ac1d370`, smoke test `"102"`.
  - **Vision Projector:** [mmproj-BI-One-1.0-F16.gguf](../../mmproj-BI-One-1.0-F16.gguf) — **`672,422,944` bytes (`~641 MiB`)**, SHA-256 `ea92ab94b48fe7c9d43080ef16d33b6a29f07e8db78acbd4f891ca80b5fdbf25`.
  - **GGUF Probe Eval (`llama-completion`):** **12/15** (`0.8000`); `ifeval_1` output valid JSON `{"status": "ok", "count": 3}` and `bi_neuron_sequel` output `"Evidence [1] confirms Starlight Horizon released in May 2022, but neither [1] nor [2] states a release date for Starlight Horizon 2."` (missed strict string parser due to `<think>\n\n</think>\n\n... > EOF by user` CLI framing and `"states a release date"` phrasing); `gsm8k_1` answered `72`.

## Completed Local Engineering, Dataset & Android Verification
- **Workspace & Foundation:** Pipeline under `models/BI-One/`, large artifacts gitignored or stored under `D:\BI-Antigravity\bi-one-data\`, pinned foundation configs under [configs/foundation_hf/](../configs/foundation_hf/) and [foundation_selection.md](foundation_selection.md).
- **BI Intelligence Dataset (BID) v1.0 (`D:\BI-Antigravity\bi-one-data\bid_v1`):** **37,430** raw -> **31,546** accepted -> **28,150** pool (**0** leakage, **0** stub prompts): Train = **25,000** (`15,487,080` Qwen3.5 tokens; **21,619** redistributable), Val = **1,575**, Test = **1,575** across all 9 categories (`bid_stats.json`, `bid_report.md`, `manifest.json`).
- **Android Integration, Native JNI & Unit Tests:**
  - Kotlin/Gradle unit suite (`.\gradlew.bat :app:testDebugUnitTest -x buildRustCore --console=plain --rerun-tasks`): **54** test files, **410** tests, **409 passed**, **0 failed**, **0 errors**, **1 skipped** (`LiveWebReliabilityBenchmarkTest.repeatedPreviousAndRevisedPublicCorpus`), including `BiOneIntegrationTest` (`4/4`), `ModelLibraryTest` (`15/15`, including `availableLibraryFilesHaveRealGgufMetadata` verifying the local `BI-One-1.0-Q4_K_M.gguf` header: `layers=33`, `kvBytesPerToken=36864`, `ramMb=3118`), and `TaskProtocolTest` (`7/7`).
  - NDK `arm64-v8a` JNI (`clang++` `--target=aarch64-none-linux-android24`): [gguf_jni.cpp](../../../app/src/main/cpp/gguf_jni.cpp) compiled cleanly with all 7 `NativeGguf` JNI symbols verified (`countTokens`, `embedText`, `generateWithThinking`, `prepare`, `rankPassages`, `release`, `runtimeInfo`). Full `:app:assembleDebug` remains blocked locally by missing Windows 10/11 SDK (`kernel32.lib`) for `ggml-vulkan`'s `vulkan-shaders-gen.exe`.
  - Model catalog integrity & primary model integration: [models/library.json](../../library.json) and [app/src/main/assets/model-library.json](../../../app/src/main/assets/model-library.json) remain byte-identical (**27** entries, **7** featured, SHA-256 `7530c0e45be5b86e6cd62303cf192f83966a0af65b2dbdd1c4fa11b28662c676`), with **BI One 1.0** (`BI-One-1.0-Q4_K_M.gguf`) pinned to `sidhrth/BI-1` (`17afff1a636a9bbf7bf57eeca5d78d4d87692149`) and prioritized as primary model across library display, recommendations, smart setup, and text task routing.

## Hugging Face Release ([published_release.json](published_release.json))
- **Repository:** https://huggingface.co/sidhrth/BI-1 (`revision: 17afff1a636a9bbf7bf57eeca5d78d4d87692149`, uploaded by `sidhrth`, `16` verified files)
- **GGUF Download URL:** https://huggingface.co/sidhrth/BI-1/resolve/17afff1a636a9bbf7bf57eeca5d78d4d87692149/BI-One-1.0-Q4_K_M.gguf (`2,708,804,416` bytes, SHA-256 `5bce214cd6af853e06372dafcc73250e0c7fbcfbe0773666600bcc335ac1d370`)
- **Vision Projector URL:** https://huggingface.co/sidhrth/BI-1/resolve/17afff1a636a9bbf7bf57eeca5d78d4d87692149/mmproj-BI-One-1.0-F16.gguf (`672,422,944` bytes, SHA-256 `ea92ab94b48fe7c9d43080ef16d33b6a29f07e8db78acbd4f891ca80b5fdbf25`)

## Remaining Optional Next Actions
1. **Local Full APK Build & On-Device HONOR `VKP-NX9` Benchmark:** Install the Windows 10/11 SDK component in VS 2022 (or assemble `:app:assembleDebug` on Linux/CI) and benchmark `BI-One-1.0-Q4_K_M.gguf` directly on-device.
2. **Multimodal LoRA SFT Pass (Optional):** Cap `max_pixels` in `mm_collate` before `max_seq_length` truncation to run multimodal LoRA SFT without hitting image-token truncation mismatch.
