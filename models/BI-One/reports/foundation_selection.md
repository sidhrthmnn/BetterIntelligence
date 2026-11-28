# BI One 1.0 — Foundation Model Research & Selection Report

**Model:** BI One 1.0 (`Have an Idea`)  
**Selected Foundation:** `Qwen/Qwen3.5-4B` (`revision: 851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`)  
**Runner-Up Baseline (Colab Head-to-Head):** `google/gemma-4-E4B-it` (`revision: 4ecc2ba63bcac23ba4a767fc87025b1450f84c9c`)  
**Separate R&D Track:** `microsoft/bitnet-b1.58-2B-4T` (`revision: 04c3b9ad93616c1b3a90bf6e54b1f097f1d9637c`)  

---

## 1. Selection Criteria & Target Constraints
BI One 1.0 targets 4B–8B parameters with the highest possible intelligence-to-memory ratio across general reasoning, mathematics, coding, multilingual understanding (English, Malayalam, Tamil, Hindi + global coverage), tool calling, structured JSON, native visual understanding (OCR, charts, documents, spatial reasoning), commercial redistribution (`Apache-2.0` preferred), fine-tuning ecosystem support, and compatibility with Better Intelligence's mobile `llama.cpp v0.8.0` runtime (targeting ~3 GB or less practical runtime RAM for text inference where achievable without sacrificing substantial intelligence).

---

## 2. Candidate Comparison Matrix

| Model | Params (Total / Active) | License & Access | Modalities | Native Context | KV Bytes/Tok (F16) | BI Runtime Status | Key Published Benchmarks |
|---|---|---|---|---:|---:|---|---|
| **`Qwen/Qwen3.5-4B` (Selected)** | **4.66B** (4.0B LM + 24L ViT) | **Apache-2.0** (Ungated) | Text, Image, Video | 262K | **32,768** (64 MiB @ 2K) | `qwen35` in `llama.cpp v0.8.0`; **14/14** & **3,061 MiB** on HONOR VKP-NX9 (`Q4_K_M`) | MMLU-Pro **79.1**, GPQA **76.2**, IFEval **89.8**, LCBv6 **55.8**, TAU2 **79.9**, MMMU-Pro **66.3**, MathVision **74.6**, OCRBench **85.0** |
| `google/gemma-4-E4B-it` (Runner-Up) | 8.00B total (4.5B eff.) | Apache-2.0 (Ungated) | Text, Image, Audio, Video | 128K | 172,032 (336 MiB @ 2K) | `gemma4` in `llama.cpp v0.8.0` & LiteRT-LM 0.18 | MMLU-Pro 69.4, GPQA 58.6, LCBv6 52.0, TAU2 42.2, MMMU-Pro 52.6, MathVision 59.5 |
| `Qwen/Qwen3.5-9B` | ~9B | Apache-2.0 (Ungated) | Text, Image, Video | 262K | 32,768 | `qwen35` | MMLU-Pro 82.5, GPQA 81.7, LCBv6 65.6 (~5.7 GB Q4_K_M exceeds ~3 GB mobile RAM target) |
| `Qwen/Qwen3.5-2B` | ~2B | Apache-2.0 (Ungated) | Text, Image, Video | 262K | 12,288 | `qwen35` (**12/14**, 1,595 MiB on HONOR) | Failed subtraction reasoning probe on BI phone test; insufficient intelligence |
| `Qwen/Qwen3-VL-4B-Instruct` | 4.44B | Apache-2.0 (Ungated) | Text, Image, Video | 262K | >147,456 | `qwen3` (text) | Superseded by Qwen3.5-4B on both benchmarks and KV cache size |
| `Qwen/Qwen3-4B-Instruct-2507` | ~4B | Apache-2.0 (Ungated) | Text only | 262K | 147,456 | `qwen3` (3,116 MB est.) | No native vision; 4.5× higher KV cache than Qwen3.5-4B |
| `google/gemma-4-E2B-it` | ~5.1B total (2.3B eff.) | Apache-2.0 (Ungated) | Text, Image, Audio, Video | 128K | 71,680 | `gemma4` (3,551 MiB QAT Q4_0 on HONOR) | MMLU-Pro 60.0; Q4_0 GGUF is 3.35 GB (larger than Qwen3.5-4B Q4_K_M 2.74 GB) |
| `google/gemma-3-4b-it` | ~4B | Gemma License (Manual Gate) | Text, Image | 128K | — | `gemma3` | Non-Apache license; superseded by Gemma 4 and Qwen3.5 |
| `mistralai/Ministral-3-3B-Instruct-2512` | 3.85B (3.4B + 0.4B ViT) | Apache-2.0 (Ungated, FP8) | Text, Image | 256K | — | `mistral3` | Narrower Indic language coverage (248K vocab in Qwen3.5 vs 131K) |
| `mistralai/Ministral-3-8B-Instruct-2512` | 8.92B | Apache-2.0 (Ungated, FP8) | Text, Image | 256K | — | `mistral3` | ~5.5 GB quantized exceeds ~3 GB mobile RAM target |
| `meta-llama/Llama-3.2-3B-Instruct` | 3.2B | Llama 3.2 License (Gated) | Text only | 128K | — | `llama` | Text-only, custom commercial MAU restrictions, lower reasoning |
| `deepseek-ai/DeepSeek-R1-Distill-Qwen-7B` | 7.6B | MIT | Text only | 131K | 57,344 | `qwen2` (~5.2 GB RAM) | Older Qwen2.5 base, text-only, no non-thinking fast profile |
| `microsoft/bitnet-b1.58-2B-4T` | ~2.4B (1.58-bit ternary) | MIT | Text only | 4K | — | Requires bitnet.cpp / custom kernels | Separate R&D track; ultra-low RAM (~0.4 GB) but text-only & narrower multilingualism |

> **Data Provenance Note:** Published benchmark scores above are taken verbatim from official Hugging Face model cards (`Qwen/Qwen3.5-4B` and `google/gemma-4-E4B-it`). Physical phone measurements are taken from [MOBILE_MODEL_COMPARISON.md](../../../docs/2.5/MOBILE_MODEL_COMPARISON.md) and [LITERT_LLAMA_COMPARISON.md](../../../docs/LITERT_LLAMA_COMPARISON.md) on HONOR VKP-NX9. Head-to-head Colab verification of `Qwen/Qwen3.5-4B` vs `google/gemma-4-E4B-it` is scripted in `models/BI-One/notebooks/01_foundation_benchmark_colab.ipynb`.

---

## 3. Why `Qwen/Qwen3.5-4B` Wins for BI One 1.0

1. **Best Intelligence-to-Memory Ratio:** At 4.66B total parameters (2.74 GB in `Q4_K_M`, ~2.55 GB target in `Q4_K_S`), `Qwen3.5-4B` beats `Gemma 4 E4B` (8.00B total, 4.98 GB `Q4_K_M`) by **+9.7 pts on MMLU-Pro**, **+17.6 pts on GPQA Diamond**, **+13.7 pts on MMMU-Pro**, and **+15.1 pts on MathVision**.
2. **5.25× Lower KV-Cache Growth for Adaptive 2K–32K Context:** Because 24 of 32 layers use recurrent Gated DeltaNet linear attention (`full_attention_interval = 4`, only 8 full-attention layers with 4 KV heads), F16 KV cache growth is just **32,768 bytes/token** (64 MiB at 2K, 256 MiB at 8K, 1,024 MiB at 32K) compared to 172,032 bytes/token on Gemma 4 E4B.
3. **Native Early-Fusion Multimodality & Single-Model Reasoning Profiles:** Native 24-layer vision encoder (`patch_size = 16`, `spatial_merge_size = 2`) supports OCR, charts, documents, and UI understanding. Its official Jinja template natively toggles `<think>` reasoning vs `<think>\n\n</think>\n\n` fast responses, enabling BI One's single-model `FAST`, `BALANCED`, and `DEEP` profiles.
4. **201-Language Coverage (248,320 Vocab):** Strong tokenizer density for English, Malayalam (`ml`), Tamil (`ta`), and Hindi (`hi`) alongside global languages.
5. **Already Proven in BI's Bundled `llama.cpp v0.8.0`:** BI's `ModelMemoryPlanner.kt` and `gguf_jni.cpp` already parse `qwen35` recurrent layers accurately and passed 14/14 checks on HONOR VKP-NX9 (`3,061 MiB` peak PSS at `Q4_K_M`).
6. **Permissive Commercial Rights:** `Apache-2.0`, ungated, allowing full fine-tuning, distillation, merging, quantization, and Hugging Face redistribution under Have an Idea's BI One 1.0 branding with proper attribution.

### Known Tradeoffs & Mitigations
- **Mobile Speed & RAM:** On HONOR VKP-NX9 CPU, `Qwen3.5-4B` `Q4_K_M` achieved 5.87 tok/s and 3,061 MiB PSS. Exporting `Q4_K_S` and `Q3_K_M` with calibrated `imatrix` targets sub-3 GB RAM while benchmarking quality degradation carefully; `FAST` profile keeps non-thinking outputs concise to reduce latency.
- **LiteRT-LM Export Caveat:** Upstream `litert-community/Qwen3.5-4B` triggers a Qualcomm GPU reboot on LiteRT-LM 0.18 (blocked in `ModelLibrary.kt`). BI One 1.0 prioritizes verified `llama.cpp` GGUF variants and will only publish LiteRT-LM if an updated export passes hardware checks safely.
- **No Native Audio Encoder in Qwen3.5-4B:** Whereas Gemma 4 E4B includes a ~300M audio encoder, BI One 1.0 addresses speech via on-demand specialist models (Whisper ASR + lightweight TTS) documented in `models/BI-One/multimodal/` so RAM stays minimal when audio is unused.
