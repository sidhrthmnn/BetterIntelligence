# BI One 1.0 — Intelligence & Runtime RAM Optimization Study

## 1. Architecture & KV Cache Efficiency
- **Selected Backbone:** `Qwen/Qwen3.5-4B` (`qwen35` hybrid architecture: 24 Gated DeltaNet linear-attention layers + 8 Gated Full-Attention layers with 4 KV heads, `head_dim = 256`).
- **F16 KV Cache Cost:** `8 × 4 × (256 + 256) × 2 = 32,768` bytes/token (**64 MiB** at 2K context, **256 MiB** at 8K, **1,024 MiB** at 32K). This is **5.25× smaller** than `google/gemma-4-E4B-it` (`172,032` bytes/token) and **4.5× smaller** than dense `Qwen3-4B` (`147,456` bytes/token).
- **Memory-Mapped Loading (`LLAMA_LOAD_MODE_MMAP`):** Better Intelligence's native `gguf_jni.cpp` already uses mmap, allowing Android to keep unused embedding/cold weight pages backed cleanly by flash rather than eager anonymous heap.

## 2. Quantisation Variants & Selective Precision
We export and verify five GGUF variants calibrated via `llama-imatrix`:
- `BI-One-1.0-Q3_K_M.gguf` — Experimental ultra-compact mobile tier (~2.1 GB file, targeting <2.6 GB RAM at 2K context; evaluate perplexity/coding loss carefully before recommendation).
- `BI-One-1.0-Q4_K_S.gguf` — Candidate sub-3 GB mobile default (~2.50 GB file, targeting <=2.95 GB peak RAM at 2K context).
- `BI-One-1.0-Q4_K_M.gguf` — Balanced quality/memory tier (foundation measured at **2.74 GB** disk / **3,061 MiB** peak PSS on HONOR VKP-NX9 with 14/14 checks).
- `BI-One-1.0-Q5_K_M.gguf` — Higher-accuracy tier (~3.2 GB) for 12–16 GB phones and desktop/laptops.
- `BI-One-1.0-Q8_0.gguf` — Near-lossless reference (~4.8 GB) for desktop/workstation evaluation.
- `mmproj-BI-One-1.0-F16.gguf` — Separate native vision projector loaded only when image understanding is active.

## 3. Adaptive Context & Single-Model Reasoning Profiles
Rather than loading multiple large models for speed vs depth, Better Intelligence runs **one BI One 1.0 model** with three explicit profiles (`ReasoningProfile.FAST`, `BALANCED`, `DEEP`) toggling `<think>` reasoning tags and max output budgets (`256` / `512` / `1024` tokens) alongside dynamic context scaling (2K–32K depending on free RAM).

## 4. KV-Cache Quantisation, Speculative Decoding & LiteRT-LM Investigation
- **KV Cache Quantisation (`Q8_0` / `Q4_0`):** Reduces 32K context KV cache on `qwen35` from ~1.0 GiB (F16) to ~512 MiB (`Q8_0`) or ~256 MiB (`Q4_0`) on desktop/supported llama.cpp builds; requires quality/perplexity gate before enabling by default.
- **Speculative Decoding:** Can pair `Qwen3.5-0.8B` as a draft model on desktop/workstation CPU/GPU; NOT enabled on mobile due to extra RAM cost of loading a second model.
- **LiteRT-LM Export Investigation:** Upstream `litert-community/Qwen3.5-4B` triggers a documented Qualcomm GPU reboot on LiteRT-LM 0.18 (`ModelLibrary.liteRtGpuRestriction`). Therefore BI One 1.0 targets verified `llama.cpp` GGUF first and will only ship a `.litertlm` package if an updated LiteRT-LM runtime & device validation pass safely.

## 5. Separate BitNet / Ternary R&D Track
`microsoft/bitnet-b1.58-2B-4T` (MIT) offers ternary `{-1, 0, +1}` 1.58-bit weights (~0.4 GB RAM footprint). However, it is text-only, supports only 4K context, has narrower Indic language fluency, and requires `bitnet.cpp` lookup kernels outside BI's pinned `llama.cpp v0.8.0`. We retain it as an independent R&D track without risking BI One 1.0's multimodal general intelligence release.
