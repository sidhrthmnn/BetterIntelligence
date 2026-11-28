"""Optional Preference Optimization (DPO) stage for BI One 1.0 using TRL DPOTrainer.

Uses Apache-2.0 SmolTalk 2 preference pairs plus optional BI reliability contrast pairs.
Run only if pilot/SFT benchmarks show preference alignment improves instruction adherence without math/code regression.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--adapter-dir", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--max-samples", type=int, default=1500)
    parser.add_argument("--max-steps", type=int, default=150)
    parser.add_argument("--beta", type=float, default=0.1)
    args = parser.parse_args()

    import torch
    from datasets import Dataset, load_dataset
    from peft import PeftModel
    from transformers import AutoModelForImageTextToText, AutoTokenizer, BitsAndBytesConfig
    from trl import DPOConfig, DPOTrainer

    repo_id = "Qwen/Qwen3.5-4B"
    rev = "851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a"

    ds_stream = load_dataset(
        "HuggingFaceTB/smoltalk2",
        name="Preference",
        split="tulu_3_8b_pref_mix_Qwen3_32B_Qwen3_0.6B_think",
        revision="fc6cc2103c066455aade5d7fbb346039ae36ca5e",
        streaming=True,
    ).shuffle(seed=42, buffer_size=2000)

    pairs: list[dict[str, str]] = []
    for row in ds_stream:
        chosen = row.get("chosen") or []
        rejected = row.get("rejected") or []
        if len(chosen) >= 2 and len(rejected) >= 2:
            prompt = chosen[0]["content"]
            c_ans = chosen[-1]["content"]
            r_ans = rejected[-1]["content"]
            if prompt and c_ans and r_ans and c_ans != r_ans and len(c_ans) < 4000:
                pairs.append({"prompt": prompt, "chosen": c_ans, "rejected": r_ans})
        if len(pairs) >= args.max_samples:
            break

    train_ds = Dataset.from_list(pairs)
    tokenizer = AutoTokenizer.from_pretrained(repo_id, revision=rev)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token

    bnb = BitsAndBytesConfig(
        load_in_4bit=True,
        bnb_4bit_quant_type="nf4",
        bnb_4bit_compute_dtype=torch.bfloat16,
        bnb_4bit_use_double_quant=True,
    )
    base = AutoModelForImageTextToText.from_pretrained(repo_id, revision=rev, quantization_config=bnb, device_map="auto", torch_dtype=torch.bfloat16)
    model = PeftModel.from_pretrained(base, str(args.adapter_dir), is_trainable=True)

    dpo_args = DPOConfig(
        output_dir=str(args.output_dir),
        max_steps=args.max_steps,
        per_device_train_batch_size=1,
        gradient_accumulation_steps=8,
        learning_rate=2e-5,
        beta=args.beta,
        bf16=True,
        logging_steps=15,
        save_steps=50,
        max_length=2048,
        report_to="none",
    )
    trainer = DPOTrainer(model=model, args=dpo_args, processing_class=tokenizer, train_dataset=train_ds)
    out = trainer.train()
    final_dir = args.output_dir / "final_dpo_adapter"
    trainer.save_model(str(final_dir))
    (args.output_dir / "dpo_report.json").write_text(json.dumps({"samples": len(pairs), "metrics": out.metrics}, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
