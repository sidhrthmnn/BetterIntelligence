# BI One 1.0 — Have an Idea

**BI One 1.0** is Have an Idea's general-purpose, multimodal local AI model designed for smartphones and personal computers inside **Better Intelligence**.

## Specifications & Architecture
- **Developer:** Have an Idea
- **Version:** 1.0 (Experimental until full physical-device validation completes)
- **Foundation Model:** `Qwen/Qwen3.5-4B` (immutable revision `851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`, Apache-2.0)
- **Total Parameters:** 4.66B (4.0B language backbone + early-fusion 24-layer native vision encoder)
- **Language Architecture:** 32-layer hybrid (`8 × (3 × Gated DeltaNet linear attention + 1 × Gated Full Attention)`), `hidden_size = 2560`, `vocab_size = 248320`, `max_position_embeddings = 262144`
- **Reasoning Profiles:** Single-model adaptive reasoning via `FAST`, `BALANCED`, and `DEEP` decoding/thinking profiles
- **Target Formats:** GGUF (`Q3_K_M`, `Q4_K_S`, `Q4_K_M`, `Q5_K_M`, `Q8_0`) + vision multimodal projector (`mmproj`) for `llama.cpp` v0.8.0+; LiteRT-LM export investigated separately

## Repository Structure
- `configs/` — Foundation pinning, training, evaluation, and reasoning profile configs
- `datasets/` — BI Intelligence Dataset (BID) acquisition, generation, validation, license registry, and reports (large data stored outside Git in `D:\BI-Antigravity\bi-one-data\` and Google Drive)
- `training/` — QLoRA/SFT and preference-optimization scripts
- `distillation/` — License-compliant open-weight teacher distillation with external verification
- `evaluation/` — Head-to-head public and BI-specific benchmark harnesses
- `quantisation/` — Adapter merging, imatrix calibration, GGUF quantization, and RAM study
- `multimodal/` — Native vision pipeline and specialist media/embedding registry
- `notebooks/` — End-to-end Google Colab notebooks (L4 / A100)
- `publishing/` — Hugging Face release scripts, model cards, and Better Intelligence catalog updater
- `reports/` — Foundation selection study, compute/status tracker, and benchmark results

## Boundary with Better Intelligence & Connected Apps
Better Intelligence remains the local inference and model-management runtime. Connected applications (such as **Neuron**, **TypeRight**, **Healthy**, and **BookShelf**) retain responsibility for web search, retrieval, UI orchestration, and domain workflows; BI One processes supplied evidence, tool schemas, and local prompts without making hidden network requests.
