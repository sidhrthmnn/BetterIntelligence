# BI One 1.0 — Model Card

- **Model Name:** BI One 1.0
- **Developer:** Have an Idea
- **Foundation Model:** [`Qwen/Qwen3.5-4B`](https://huggingface.co/Qwen/Qwen3.5-4B) (`revision: 851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`, Apache-2.0)
- **License:** Apache-2.0
- **Parameters:** ~4.66B total (4.0B hybrid language backbone + native 24-layer vision encoder)
- **Languages:** English, Malayalam (`ml`), Tamil (`ta`), Hindi (`hi`), plus broad 201-language support inherited from Qwen3.5
- **Context Window:** 2K–32K recommended mobile adaptive range (262,144 native architectural max)

## Overview
**BI One 1.0** is trained by **Have an Idea** for offline, privacy-first execution inside **Better Intelligence** on smartphones and personal computers. It uses QLoRA supervised fine-tuning on the curated **BI Intelligence Dataset (BID v1.0)** covering verified mathematics, sandbox-tested code, structured schema-validated tool calling, evidence-grounded synthesis (**Neuron**), multilingual proofreading (**TypeRight**), wellness trend math (**Healthy**), collection queries (**BookShelf**), and synthetic visual reasoning.

## Single-Model Reasoning Profiles
- **`FAST`:** Non-thinking (`<think>\n\n</think>\n\n`), low-latency responses for proofreading, short edits, and predictions.
- **`BALANCED`:** Everyday assistant chat, summarization, and grounded evidence answers.
- **`DEEP`:** Enables `<think>` step-by-step reasoning for mathematics, coding, constraint solving, and contradictory evidence.

## Quantised Variants & Hardware Targets
*(Populated with exact measured SHA-256 checksums, file sizes, tok/s, and peak RAM after Colab export and device validation.)*

## Attribution & Limitations
Built on `Qwen/Qwen3.5-4B` (Apache-2.0). Better Intelligence remains an offline local inference runtime; web search and retrieval are handled exclusively by Neuron or connected applications when explicitly approved by the user. Verify critical factual, medical, financial, or safety outputs independently.
