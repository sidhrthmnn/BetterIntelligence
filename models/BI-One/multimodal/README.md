# BI One Multimodal Architecture & Specialist Extensions

## Priority for BI One 1.0
1. **Text, Reasoning, Coding, Tool Calling & Multilingual Intelligence** — Primary release inside Better Intelligence (`llama.cpp` GGUF + `FAST`/`BALANCED`/`DEEP` profiles).
2. **Native Image Understanding** — Trained on BID visual datasets (`Chart2Text`, `VisText`, `DVQA`, `CLEVR-Math`, `AI2D`, plus 900 programmatic charts/receipts/invoices/documents/UI screenshots) using `Qwen3.5-4B`'s native 24-layer ViT encoder and exported as `mmproj-BI-One-1.0-F16.gguf`.

## On-Demand Specialist Media Models (Not Bundled into Text LLM)
Media generation (image generation, TTS, video synthesis) and heavy audio ASR are kept separate from BI One's core language weights so smartphone RAM stays minimal during text and reasoning tasks:
- **Semantic Embeddings:** Already supported optionally in Better Intelligence via small BERT GGUF encoders (`LocalEmbeddingRanker`, e.g., `bge-small` ~67 MB).
- **Speech Recognition / TTS / Image Editing / Video Generation:** Documented in [specialist_registry.yaml](specialist_registry.yaml) as future on-demand modules and explicitly reported as `false` in runtime capability discovery until implemented and tested on device.
