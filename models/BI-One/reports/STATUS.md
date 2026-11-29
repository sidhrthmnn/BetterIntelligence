# BI One 1.0 — Project Status Tracker

- **Updated:** 2026-11-29T11:08:00Z
- **Developer:** Have an Idea
- **Selected Foundation:** `Qwen/Qwen3.5-4B` (`851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`, `Apache-2.0`)
- **Runner-Up Colab Baseline:** `google/gemma-4-E4B-it` (`4ecc2ba63bcac23ba4a767fc87025b1450f84c9c`, `Apache-2.0`)
- **Compute Budget:** **64.53** total compute units consumed (`209.90` -> `145.37` remaining, **0** active sessions, `0.00/hr`; within `200` provisional allowance)
- **Hugging Face Release:** [`sidhrth/BI-1`](https://huggingface.co/sidhrth/BI-1) (`revision: 903fbd6450ba0911fe2ad404c6b5c7f4e7338670`, `22` verified files; `BI-One-1.0-Q4_K_S.gguf` + `BI-One-1.0-int4.litertlm` + hardware/NPU reports; [published_release.json](published_release.json))
- **App Integration & On-Device Acceleration:** **BI One 1.0** (`BI-One-1.0-Q4_K_S.gguf` primary + `BI-One-1.0-int4.litertlm` LiteRT) integrated with **OpenCL (`ggml-opencl` Adreno A8X)** GPU acceleration, **Qualcomm QNN `2.50.0` HTP v79 + `litert-npu-runtime-qualcomm:2.4.0`** NPU dispatch enabled (`biQualcommNpu = true`), **LiteRT-LM `0.20.0`**, and verified live on **HONOR `VKP-NX9` (`SM8750` / `Adreno 830`)** ([honor_sm8750_gpu_npu_report.json](honor_sm8750_gpu_npu_report.json), [litert_npu_report.json](litert_npu_report.json)).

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
- **`llama.cpp` `v0.8.0` Compact GGUF & LiteRT-LM INT4 Optimization ([gguf_export_manifest.json](gguf_export_manifest.json), [gguf_compact_eval_report.json](gguf_compact_eval_report.json), [litert_export_report.json](litert_export_report.json)):**
  - **Compact GGUF Selection (`llama.cpp` `8642541`, `80`-chunk `imatrix`):** Evaluated `Q4_K_S` (`2,563,887,904` bytes, **12/15** = `0.80` raw probes, `mean_latency_s=2.7`), `IQ4_XS` (`2,514,285,344` bytes, `12/15` raw, regressed on `bi_neuron_sequel` abstention and absent from `GgufConstants.QuantizationType`), and `Q3_K_M` (`2,262,063,904` bytes, `10/15` raw / `11/15` clean, hallucinated `<tool_call>` on `math_1` and missed `gpqa_1`). Selected **`BI-One-1.0-Q4_K_S.gguf`** (`~2.39 GiB`, SHA-256 `0ea1b0e3f05d7fa5baa7f0f37333e73213177aece121f68f9d7c266b40b60da2`), reducing `ModelMemoryPlanner` estimated RAM at `2048` context from `3,118 MiB` (`Q4_K_M`) to **`2,969 MiB`** (`-149 MiB`, `< 3 GiB`) while preserving native `v0.8.0` GGUF compatibility.
  - **LiteRT-LM INT4 Bundle:** [BI-One-1.0-int4.litertlm](../../BI-One-1.0-int4.litertlm) — **`2,380,703,888` bytes (`~2.22 GiB`)**, SHA-256 `a3968e921ea53cf79d99936f0a22daad70d93a08e2bc67db3716019c2515b735`, quantized with `dynamic_wi4b32_afp32` (`litert-torch==0.10.0`, `ai-edge-quantizer==0.10.1`, `litert-lm-builder==0.20.0`), `weights_in_model_graph=true` (leaving `Min Runtime Version` unset for `0.18.0+` compatibility), `validate_metadata=True`, `Max Context Tokens: 2048` dynamic, `Supports Thinking: YES`, `Supports Function Call: YES`. Passed 3/3 `litert-lm run --backend=cpu` smoke checks (`102`, corrected English sentence, `{"status": "ok", "count": 3}`).
  - **Vision Projector:** [mmproj-BI-One-1.0-F16.gguf](../../mmproj-BI-One-1.0-F16.gguf) — **`672,422,944` bytes (`~641 MiB`)**, SHA-256 `ea92ab94b48fe7c9d43080ef16d33b6a29f07e8db78acbd4f891ca80b5fdbf25` (preserved on HF).
  - **Legacy Baseline GGUF Eval ([gguf_eval_report.json](gguf_eval_report.json)):** Initial `BI-One-1.0-Q4_K_M.gguf` (`2,708,804,416` bytes, **12/15** = `0.8000`) was removed from `sidhrth/BI-1` `main` in favor of `BI-One-1.0-Q4_K_S.gguf` + `BI-One-1.0-int4.litertlm`.

## Completed Local Engineering, Dataset & Android Verification
- **Workspace & Foundation:** Pipeline under `models/BI-One/`, large artifacts gitignored or stored under `D:\BI-Antigravity\bi-one-data\`, pinned foundation configs under [configs/foundation_hf/](../configs/foundation_hf/) and [foundation_selection.md](foundation_selection.md).
- **BI Intelligence Dataset (BID) v1.0 (`D:\BI-Antigravity\bi-one-data\bid_v1`):** **37,430** raw -> **31,546** accepted -> **28,150** pool (**0** leakage, **0** stub prompts): Train = **25,000** (`15,487,080` Qwen3.5 tokens; **21,619** redistributable), Val = **1,575**, Test = **1,575** across all 9 categories (`bid_stats.json`, `bid_report.md`, `manifest.json`).
- **Model Catalog, Acceleration & Unit Tests:**
  - Switched [library.json](../../library.json) and [model-library.json](../../../app/src/main/assets/model-library.json) (**28** entries, **8** featured) from `BI-One-1.0-Q4_K_M.gguf` (`3,118 MiB`) to `BI-One-1.0-Q4_K_S.gguf` (primary, `2,969 MiB` est @ 2048 ctx) and added `BI-One-1.0-int4.litertlm` (`2,780 MiB` est @ 2048 ctx), pinned to `sidhrth/BI-1@903fbd6450ba0911fe2ad404c6b5c7f4e7338670`.
  - Added Adreno-optimized `ggml-opencl` (`OpenClStub.cmake` + unversioned `/vendor/lib64/libOpenCL.so` runtime binding), upgraded `liteRtLm` to `0.20.0`, enabled `biQualcommNpu` (`qnn-runtime:2.50.0` + `litert-npu-runtime-qualcomm:2.4.0`), added reclaimable background RAM detection for `>=10 GB` flagships in `HardwareAnalyzer`, and capped `SmartBackendSelector` cold shader compile penalty.
- **On-Device Hardware Verification (HONOR `VKP-NX9`, `SM8750` / `Adreno 830`, Android 17 API 37):**
  - `BiOneHardwareDeviceTest` passed live (`OK (1 test)`): OpenCL GPU detected (`Adreno 830`, `4,818,507,776` B free) and automatically selected over CPU for `BI-One-1.0-Q4_K_S.gguf` (`24/33` layers offloaded: **`13.46–13.66 tok/s`**, **`994 ms` prefill / `860 ms` selector TTFT**, **`1,550.0 MiB` PSS** vs CPU `8.34 tok/s`, `2,550 ms` prefill, `2,808.4 MiB` PSS).
  - `BI-One-1.0-int4.litertlm` answered `"102"` on LiteRT-LM `0.20.0` CPU (`12.60 tok/s`, `7,153 ms` prefill, `3,400.6 MiB` PSS) with automatic fallback when `ml_drift` OpenCL fails on `qwen3_5`.
  - All 5 Qualcomm QNN HTP v79 + LiteRT dispatch libraries and `cdsprpc` FastRPC driver verified on device; `litert_npu_report.json` confirms QNN SM8750 AOT supports `qwen3` but not `qwen3_5` (`gated_delta_update`).

## Hugging Face Release ([published_release.json](published_release.json))
- **Repository:** https://huggingface.co/sidhrth/BI-1 (`revision: 903fbd6450ba0911fe2ad404c6b5c7f4e7338670`, uploaded by `sidhrth`, `22` verified files; `BI-One-1.0-Q4_K_M.gguf` removed from `main`)
- **GGUF Download URL (`Q4_K_S`):** https://huggingface.co/sidhrth/BI-1/resolve/903fbd6450ba0911fe2ad404c6b5c7f4e7338670/BI-One-1.0-Q4_K_S.gguf (`2,563,887,904` bytes, SHA-256 `0ea1b0e3f05d7fa5baa7f0f37333e73213177aece121f68f9d7c266b40b60da2`)
- **LiteRT-LM Download URL (`INT4`):** https://huggingface.co/sidhrth/BI-1/resolve/903fbd6450ba0911fe2ad404c6b5c7f4e7338670/BI-One-1.0-int4.litertlm (`2,380,703,888` bytes, SHA-256 `a3968e921ea53cf79d99936f0a22daad70d93a08e2bc67db3716019c2515b735`)
- **Vision Projector URL (`F16`):** https://huggingface.co/sidhrth/BI-1/resolve/903fbd6450ba0911fe2ad404c6b5c7f4e7338670/mmproj-BI-One-1.0-F16.gguf (`672,422,944` bytes, SHA-256 `ea92ab94b48fe7c9d43080ef16d33b6a29f07e8db78acbd4f891ca80b5fdbf25`)

## Optional Future Actions
1. **Multimodal LoRA SFT Pass (Optional):** Cap `max_pixels` in `mm_collate` before `max_seq_length` truncation to run multimodal LoRA SFT without hitting image-token truncation mismatch.
