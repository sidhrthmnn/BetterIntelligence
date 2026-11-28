"""BI One 1.0 QLoRA/SFT Training Pipeline (Unsloth primary + Transformers/PEFT/TRL fallback).

Supports:
- Pinned Qwen/Qwen3.5-4B foundation revision
- 4-bit NF4 QLoRA with bf16 compute & gradient checkpointing
- Official chat template formatting (preserving native <think> vs </think> switches & tool schemas)
- Text SFT (with frozen vision encoder) and optional Multimodal Vision+Text SFT
- Checkpoint auto-resume from Google Drive, early stopping, and compute telemetry reporting
"""

from __future__ import annotations

import argparse
import inspect
import json
import os
from pathlib import Path
import time
from typing import Any
import yaml


def _load_jsonl(path: Path, limit: int | None = None, only_multimodal: bool = False) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            obj = json.loads(line)
            has_img = bool(obj.get("images"))
            if only_multimodal and not has_img:
                continue
            if not only_multimodal and has_img:
                # Text-only SFT stage keeps multimodal weights untouched; visual records train in multimodal stage
                continue
            rows.append(obj)
            if limit and len(rows) >= limit:
                break
    return rows


def resolve_image_path(raw_path: str, image_root: Path | None = None) -> Path:
    """Resolve image paths across Windows-generated manifests and Linux Colab runtimes."""
    normalized = raw_path.replace("\\", "/")
    candidate = Path(normalized)
    if candidate.is_file():
        return candidate
    filename = Path(normalized).name
    if image_root:
        rooted = image_root / filename
        if rooted.is_file():
            return rooted
        return rooted
    return candidate


def _format_text_row(row: dict[str, Any], tokenizer: Any) -> dict[str, str]:
    msgs = row["messages"]
    tools = row.get("tools")
    mode = str(row.get("reasoning_mode", "balanced")).lower()
    enable_thinking = mode == "deep"
    # Render messages cleanly via pinned Qwen3.5 chat template
    try:
        rendered = tokenizer.apply_chat_template(
            msgs,
            tools=tools,
            tokenize=False,
            add_generation_prompt=False,
            enable_thinking=enable_thinking,
        )
    except TypeError:
        rendered = tokenizer.apply_chat_template(msgs, tokenize=False, add_generation_prompt=False)
    return {"text": rendered}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--config", type=Path, required=True)
    parser.add_argument("--resume-from-checkpoint", type=str, default="auto")
    parser.add_argument("--use-unsloth", action="store_true")
    args = parser.parse_args()

    cfg = yaml.safe_load(args.config.read_text(encoding="utf-8"))
    import torch
    from datasets import Dataset
    from peft import LoraConfig, PeftModel, get_peft_model, prepare_model_for_kbit_training
    from transformers import (
        AutoModelForImageTextToText,
        AutoProcessor,
        AutoTokenizer,
        BitsAndBytesConfig,
        EarlyStoppingCallback,
    )
    from trl import SFTConfig, SFTTrainer

    repo_id = cfg["foundation_repo"]
    rev = cfg["foundation_revision"]
    t_cfg = cfg["training"]
    q_cfg = cfg["qlora"]
    d_cfg = cfg["data"]
    out_dir = Path(t_cfg["output_dir"])
    out_dir.mkdir(parents=True, exist_ok=True)

    include_images = bool(d_cfg.get("include_images", False))
    only_mm = bool(d_cfg.get("only_multimodal", False))

    train_rows = _load_jsonl(Path(d_cfg["train_file"]), d_cfg.get("max_train_samples"), only_multimodal=only_mm)
    val_rows = _load_jsonl(Path(d_cfg["val_file"]), d_cfg.get("max_val_samples"), only_multimodal=only_mm)
    print(f"Loaded {len(train_rows)} train / {len(val_rows)} val rows (multimodal={include_images})")
    if not train_rows:
        raise RuntimeError("No matching training records found for this stage.")

    tokenizer = AutoTokenizer.from_pretrained(repo_id, revision=rev)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token

    bnb_cfg = BitsAndBytesConfig(
        load_in_4bit=bool(q_cfg.get("load_in_4bit", True)),
        bnb_4bit_quant_type=q_cfg.get("bnb_4bit_quant_type", "nf4"),
        bnb_4bit_compute_dtype=torch.bfloat16 if t_cfg.get("bf16", True) else torch.float16,
        bnb_4bit_use_double_quant=bool(q_cfg.get("bnb_4bit_use_double_quant", True)),
    )

    backend_used = "transformers+peft+trl"
    model = None
    if args.use_unsloth and not include_images:
        try:
            from unsloth import FastLanguageModel

            model, tokenizer = FastLanguageModel.from_pretrained(
                model_name=repo_id,
                revision=rev,
                max_seq_length=int(d_cfg["max_seq_length"]),
                load_in_4bit=bool(q_cfg.get("load_in_4bit", True)),
                dtype=torch.bfloat16,
            )
            model = FastLanguageModel.get_peft_model(
                model,
                r=int(q_cfg["lora_r"]),
                lora_alpha=int(q_cfg["lora_alpha"]),
                lora_dropout=float(q_cfg["lora_dropout"]),
                target_modules=q_cfg["target_modules"],
                use_gradient_checkpointing="unsloth",
                random_state=int(t_cfg.get("seed", 42)),
            )
            backend_used = "unsloth"
        except Exception as exc:
            print(f"Unsloth unavailable ({exc}); falling back to Transformers+PEFT+TRL.")
            model = None

    if model is None:
        model = AutoModelForImageTextToText.from_pretrained(
            repo_id,
            revision=rev,
            quantization_config=bnb_cfg,
            device_map="auto",
            torch_dtype=torch.bfloat16 if t_cfg.get("bf16", True) else torch.float16,
        )
        model.config.use_cache = False
        model = prepare_model_for_kbit_training(model, use_gradient_checkpointing=bool(t_cfg.get("gradient_checkpointing", True)))

        if q_cfg.get("freeze_vision_encoder", True) and hasattr(model, "model") and hasattr(model.model, "visual"):
            for p in model.model.visual.parameters():
                p.requires_grad = False
            print("Vision encoder frozen cleanly to prevent catastrophic forgetting of visual features.")

        resume_adapter = cfg.get("resume_adapter_dir")
        if resume_adapter and Path(resume_adapter).exists():
            model = PeftModel.from_pretrained(model, resume_adapter, is_trainable=True)
            print(f"Resumed PEFT adapter from {resume_adapter}")
        else:
            freeze_vis = bool(q_cfg.get("freeze_vision_encoder", True))
            available_linear_names = {
                name.split(".")[-1]
                for name, mod in model.named_modules()
                if not (freeze_vis and ".visual" in name)
                and any(cls_name in type(mod).__name__ for cls_name in ("Linear", "Linear4bit"))
            }
            filtered_targets = [m for m in q_cfg["target_modules"] if m in available_linear_names]
            if not filtered_targets:
                filtered_targets = sorted(available_linear_names - {"lm_head"})
            print(f"Resolved LoRA target_modules: {filtered_targets}")
            lora_cfg = LoraConfig(
                r=int(q_cfg["lora_r"]),
                lora_alpha=int(q_cfg["lora_alpha"]),
                lora_dropout=float(q_cfg["lora_dropout"]),
                bias="none",
                task_type="CAUSAL_LM",
                target_modules=filtered_targets,
            )
            model = get_peft_model(model, lora_cfg)

    model.print_trainable_parameters()

    start_ts = time.time()
    if torch.cuda.is_available():
        torch.cuda.reset_peak_memory_stats()

    if not include_images:
        train_ds = Dataset.from_list([_format_text_row(r, tokenizer) for r in train_rows])
        val_ds = Dataset.from_list([_format_text_row(r, tokenizer) for r in val_rows])

        sft_params = set(inspect.signature(SFTConfig.__init__).parameters.keys())
        sft_kwargs: dict[str, Any] = {
            "output_dir": str(out_dir),
            "run_name": cfg["run_name"],
            "num_train_epochs": float(t_cfg.get("num_train_epochs", 1)),
            "max_steps": int(t_cfg.get("max_steps", -1)),
            "per_device_train_batch_size": int(t_cfg["per_device_train_batch_size"]),
            "per_device_eval_batch_size": int(t_cfg["per_device_train_batch_size"]),
            "gradient_accumulation_steps": int(t_cfg["gradient_accumulation_steps"]),
            "learning_rate": float(t_cfg["learning_rate"]),
            "lr_scheduler_type": t_cfg.get("lr_scheduler_type", "cosine"),
            "weight_decay": float(t_cfg.get("weight_decay", 0.01)),
            "bf16": bool(t_cfg.get("bf16", True)),
            "fp16": not bool(t_cfg.get("bf16", True)),
            "logging_steps": int(t_cfg.get("logging_steps", 20)),
            "eval_strategy": "steps",
            "eval_steps": int(t_cfg.get("eval_steps", 100)),
            "save_strategy": "steps",
            "save_steps": int(t_cfg.get("save_steps", 100)),
            "save_total_limit": int(t_cfg.get("save_total_limit", 3)),
            "load_best_model_at_end": True,
            "metric_for_best_model": "eval_loss",
            "greater_is_better": False,
            "group_by_length": True,
            "dataloader_num_workers": int(t_cfg.get("dataloader_num_workers", 0)),
            "dataset_text_field": "text",
            "seed": int(t_cfg.get("seed", 42)),
            "report_to": "none",
        }
        max_len = int(d_cfg["max_seq_length"])
        if "max_length" in sft_params:
            sft_kwargs["max_length"] = max_len
        elif "max_seq_length" in sft_params:
            sft_kwargs["max_seq_length"] = max_len
        warmup_ratio = float(t_cfg.get("warmup_ratio", 0.05))
        if "warmup_steps" in sft_params and "warmup_ratio" not in sft_params:
            eff_batch = max(1, int(t_cfg["per_device_train_batch_size"]) * int(t_cfg["gradient_accumulation_steps"]))
            est_steps = int(t_cfg.get("max_steps", -1)) if int(t_cfg.get("max_steps", -1)) > 0 else max(1, (len(train_rows) // eff_batch) * int(t_cfg.get("num_train_epochs", 1)))
            sft_kwargs["warmup_steps"] = max(5, int(est_steps * warmup_ratio))
        else:
            sft_kwargs["warmup_ratio"] = warmup_ratio

        sft_args = SFTConfig(**{k: v for k, v in sft_kwargs.items() if k in sft_params})
        trainer = SFTTrainer(
            model=model,
            processing_class=tokenizer,
            args=sft_args,
            train_dataset=train_ds,
            eval_dataset=val_ds,
            callbacks=[EarlyStoppingCallback(early_stopping_patience=int(t_cfg.get("early_stopping_patience", 3)))],
        )
    else:
        from PIL import Image

        processor = AutoProcessor.from_pretrained(repo_id, revision=rev)
        image_root = Path(d_cfg.get("image_root", ""))

        def resolve_img(p: str) -> Image.Image:
            return Image.open(resolve_image_path(p, image_root)).convert("RGB")

        def mm_collate(batch: list[dict[str, Any]]) -> dict[str, Any]:
            texts: list[str] = []
            images: list[Image.Image] = []
            for ex in batch:
                img = resolve_img(ex["images"][0])
                images.append(img)
                mm_msgs = []
                user_injected = False
                for m in ex["messages"]:
                    if m["role"] == "user" and not user_injected:
                        mm_msgs.append({"role": "user", "content": [{"type": "image"}, {"type": "text", "text": m["content"]}]})
                        user_injected = True
                    else:
                        mm_msgs.append({"role": m["role"], "content": [{"type": "text", "text": m["content"]}]})
                texts.append(processor.apply_chat_template(mm_msgs, tokenize=False, add_generation_prompt=False))
            enc = processor(text=texts, images=images, padding=True, truncation=True, max_length=int(d_cfg["max_seq_length"]), return_tensors="pt")
            labels = enc["input_ids"].clone()
            mask_ids = {
                getattr(processor.tokenizer, attr, None)
                for attr in ("pad_token_id", "image_token_id", "video_token_id", "vision_start_token_id", "vision_end_token_id")
            } | {
                getattr(model.config, attr, None)
                for attr in ("image_token_id", "video_token_id", "vision_start_token_id", "vision_end_token_id")
            }
            for tid in mask_ids:
                if isinstance(tid, int) and tid >= 0:
                    labels[labels == tid] = -100
            enc["labels"] = labels
            return enc

        from transformers import Trainer, TrainingArguments

        ta_params = set(inspect.signature(TrainingArguments.__init__).parameters.keys())
        ta_kwargs: dict[str, Any] = {
            "output_dir": str(out_dir),
            "run_name": cfg["run_name"],
            "num_train_epochs": float(t_cfg.get("num_train_epochs", 1)),
            "max_steps": int(t_cfg.get("max_steps", -1)),
            "per_device_train_batch_size": int(t_cfg["per_device_train_batch_size"]),
            "per_device_eval_batch_size": 1,
            "gradient_accumulation_steps": int(t_cfg["gradient_accumulation_steps"]),
            "learning_rate": float(t_cfg["learning_rate"]),
            "lr_scheduler_type": t_cfg.get("lr_scheduler_type", "cosine"),
            "bf16": bool(t_cfg.get("bf16", True)),
            "logging_steps": int(t_cfg.get("logging_steps", 20)),
            "eval_strategy": "steps",
            "eval_steps": int(t_cfg.get("eval_steps", 100)),
            "save_strategy": "steps",
            "save_steps": int(t_cfg.get("save_steps", 100)),
            "save_total_limit": int(t_cfg.get("save_total_limit", 2)),
            "dataloader_num_workers": int(t_cfg.get("dataloader_num_workers", 0)),
            "remove_unused_columns": False,
            "seed": int(t_cfg.get("seed", 42)),
            "report_to": "none",
        }
        mm_wr = float(t_cfg.get("warmup_ratio", 0.05))
        if "warmup_steps" in ta_params and "warmup_ratio" not in ta_params:
            mm_eff = max(1, int(t_cfg["per_device_train_batch_size"]) * int(t_cfg["gradient_accumulation_steps"]))
            mm_est = max(1, (len(train_rows) // mm_eff) * int(t_cfg.get("num_train_epochs", 1)))
            ta_kwargs["warmup_steps"] = max(5, int(mm_est * mm_wr))
        else:
            ta_kwargs["warmup_ratio"] = mm_wr

        train_args = TrainingArguments(**{k: v for k, v in ta_kwargs.items() if k in ta_params})
        trainer = Trainer(
            model=model,
            args=train_args,
            train_dataset=train_rows,
            eval_dataset=val_rows,
            data_collator=mm_collate,
        )

    resume_arg: bool | str | None = None
    if args.resume_from_checkpoint == "auto":
        ckpts = sorted(out_dir.glob("checkpoint-*"), key=lambda p: int(p.name.split("-")[-1]) if p.name.split("-")[-1].isdigit() else 0)
        if ckpts:
            resume_arg = str(ckpts[-1])
            print(f"Auto-resuming from checkpoint: {resume_arg}")
    elif args.resume_from_checkpoint not in {"", "none", "false"}:
        resume_arg = args.resume_from_checkpoint

    train_out = trainer.train(resume_from_checkpoint=resume_arg)
    eval_out = trainer.evaluate()

    final_adapter = out_dir / "final_adapter"
    trainer.save_model(str(final_adapter))
    tokenizer.save_pretrained(str(final_adapter))

    elapsed_s = round(time.time() - start_ts, 2)
    peak_vram_gb = round(torch.cuda.max_memory_allocated() / 1e9, 3) if torch.cuda.is_available() else 0.0
    gpu_name = torch.cuda.get_device_name(0) if torch.cuda.is_available() else "CPU"
    report = {
        "run_name": cfg["run_name"],
        "backend": backend_used,
        "gpu": gpu_name,
        "peak_vram_gb": peak_vram_gb,
        "elapsed_seconds": elapsed_s,
        "train_samples": len(train_rows),
        "val_samples": len(val_rows),
        "train_metrics": train_out.metrics,
        "eval_metrics": eval_out,
        "final_adapter_dir": str(final_adapter),
    }
    (out_dir / "training_report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
