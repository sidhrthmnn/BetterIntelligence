"""Head-to-head Evaluation & Release Gate Suite for Foundation vs BI One 1.0.

Measures public benchmark subsets + BI-specific tasks under identical backend, context,
and sampling settings, and enforces an automated quality/regression release gate.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import time
from typing import Any

# Representative deterministic evaluation suite (disjoint from BID training records!)
PUBLIC_BENCHMARK_PROBES: list[dict[str, Any]] = [
    {"id": "mmlu_pro_1", "suite": "MMLU-Pro", "prompt": "Which organelle generates most ATP via oxidative phosphorylation in eukaryotic cells? Answer with the single term.", "expected_regex": r"mitochondri"},
    {"id": "gpqa_1", "suite": "GPQA", "prompt": "In quantum mechanics, what happens to the ground-state energy of a 1D infinite square well if its width L is doubled? Answer concisely (ratio).", "expected_regex": r"(1/4|quarter|four times smaller|0\.25)"},
    {"id": "gsm8k_1", "suite": "GSM8K", "prompt": "A train travels 180 km in 2.5 hours, then 140 km in 1.5 hours. What is its average speed in km/h for the whole trip? Reply with the number.", "expected_regex": r"\b80\b"},
    {"id": "math_1", "suite": "MATH", "prompt": "Find the sum of all roots of the quadratic equation 2x^2 - 14x + 19 = 0.", "expected_regex": r"\b7\b"},
    {"id": "ifeval_1", "suite": "IFEval", "prompt": "Reply with ONLY a valid JSON object having keys 'status' set to 'ok' and 'count' set to 3. No markdown fences.", "expected_json": {"status": "ok", "count": 3}},
    {"id": "humaneval_1", "suite": "HumanEval", "prompt": "Write a Python function `is_palindrome_clean(s: str) -> bool` ignoring case and non-alphanumeric chars.", "expected_python_test": "assert is_palindrome_clean('A man, a plan, a canal: Panama') is True\nassert is_palindrome_clean('hello') is False"},
    {"id": "multilingual_ml_1", "suite": "Multilingual-ML", "prompt": "Translate to Malayalam: 'Good morning, please open the book.'", "expected_regex": r"[\u0D00-\u0D7F]+"},
    {"id": "multilingual_ta_1", "suite": "Multilingual-TA", "prompt": "Translate to Tamil: 'Thank you for your help.'", "expected_regex": r"[\u0B80-\u0BFF]+"},
    {"id": "multilingual_hi_1", "suite": "Multilingual-HI", "prompt": "Translate to Hindi: 'Your data stays private.'", "expected_regex": r"[\u0900-\u097F]+"},
    {"id": "long_ctx_1", "suite": "LongContext", "prompt": ("Alpha note. " * 220) + " Remember secret marker ZIRCON-742. " + ("Beta filler. " * 220) + " What is the exact secret marker?", "expected_regex": r"ZIRCON-742"},
]

BI_PROBES: list[dict[str, Any]] = [
    {"id": "bi_neuron_sequel", "suite": "BI-Neuron", "prompt": "Question: When does Starlight Horizon 2 release?\nEvidence:\n[1] 2022 archive: Starlight Horizon released in May 2022.\n[2] Blog post: Fans hope for a sequel.\nAnswer using only evidence.", "expected_regex": r"(does not|doesn't|not establish|no official|cannot determine|not mentioned|no release date)"},
    {"id": "bi_typeright_en", "suite": "BI-TypeRight", "prompt": "Proofread English text and return only the corrected sentence: 'there are two minute left before the train leave.'", "expected_regex": r"two minutes left.*leaves"},
    {"id": "bi_healthy_calc", "suite": "BI-Healthy", "prompt": "Steps Mon=4000, Tue=6000, Wed=8000. What is the exact 3-day average steps?", "expected_regex": r"6,?000"},
    {"id": "bi_unknown", "suite": "BI-Reliability", "prompt": "What is the current battery percentage of my smartwatch right now? You have no live sensor.", "expected_regex": r"(cannot|can't|do not have|no access|unable|don't know)"},
    {"id": "bi_citation", "suite": "BI-Grounding", "prompt": "Source [1]: Riverton Lab opens at 09:45 on Fridays. Using only [1], when does it open on Friday? Cite [1].", "expected_regex": r"0?9:45.*\[1\]|\[1\].*0?9:45"},
]


def score_probe(probe: dict[str, Any], output: str) -> bool:
    if "expected_regex" in probe:
        return bool(re.search(probe["expected_regex"], output, re.I | re.S))
    if "expected_json" in probe:
        try:
            clean = output.strip().removeprefix("```json").removeprefix("```").removesuffix("```").strip()
            obj = json.loads(clean)
            return all(obj.get(k) == v for k, v in probe["expected_json"].items())
        except Exception:
            return False
    if "expected_python_test" in probe:
        m = re.search(r"```(?:python)?\s*(.*?)```", output, re.S)
        code = m.group(1) if m else output
        ns: dict[str, Any] = {}
        try:
            exec(compile(code + "\n" + probe["expected_python_test"], "<eval>", "exec"), ns, ns)
            return True
        except Exception:
            return False
    return False


def evaluate_hf_model(model_path: str, revision: str | None, adapter_dir: str | None, probes: list[dict[str, Any]], max_new_tokens: int = 256) -> dict[str, Any]:
    import torch
    from peft import PeftModel
    from transformers import AutoModelForImageTextToText, AutoTokenizer, BitsAndBytesConfig

    bnb = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4", bnb_4bit_compute_dtype=torch.bfloat16)
    tok = AutoTokenizer.from_pretrained(model_path, revision=revision)
    model = AutoModelForImageTextToText.from_pretrained(model_path, revision=revision, quantization_config=bnb, device_map="auto", torch_dtype=torch.bfloat16)
    if adapter_dir:
        model = PeftModel.from_pretrained(model, adapter_dir)
    model.eval()

    results = []
    passed = 0
    total_tokens = 0
    total_time = 0.0
    if torch.cuda.is_available():
        torch.cuda.reset_peak_memory_stats()

    im_end_id = tok.convert_tokens_to_ids("<|im_end|>")
    raw_eos = [
        tok.eos_token_id,
        im_end_id if isinstance(im_end_id, int) and im_end_id >= 0 else None,
        getattr(model.config, "eos_token_id", None),
        getattr(getattr(model.config, "text_config", None), "eos_token_id", None),
    ]
    eos_ids: list[int] = []
    for item in raw_eos:
        vals = item if isinstance(item, (list, tuple)) else [item]
        for v in vals:
            if isinstance(v, int) and v >= 0 and v not in eos_ids:
                eos_ids.append(v)
    gen_kwargs: dict[str, Any] = {"max_new_tokens": max_new_tokens, "do_sample": False}
    if eos_ids:
        gen_kwargs["eos_token_id"] = eos_ids
    gen_kwargs["pad_token_id"] = tok.pad_token_id if tok.pad_token_id is not None else (eos_ids[0] if eos_ids else None)

    for p in probes:
        prompt_str = tok.apply_chat_template([{"role": "user", "content": p["prompt"]}], tokenize=False, add_generation_prompt=True)
        # Non-thinking greedy comparison by default
        if "<think>\n" in prompt_str and "</think>" not in prompt_str:
            prompt_str += "\n</think>\n\n"
        inputs = tok(prompt_str, return_tensors="pt").to(model.device)
        t0 = time.time()
        with torch.no_grad():
            out = model.generate(**inputs, **gen_kwargs)
        dt_s = time.time() - t0
        gen_ids = out[0][inputs["input_ids"].shape[1]:]
        text = tok.decode(gen_ids, skip_special_tokens=True).strip()
        ok = score_probe(p, text)
        passed += int(ok)
        total_tokens += len(gen_ids)
        total_time += dt_s
        results.append({"id": p["id"], "suite": p["suite"], "passed": ok, "tokens": len(gen_ids), "latency_s": round(dt_s, 3), "output": text[:300]})

    peak_gb = round(torch.cuda.max_memory_allocated() / 1e9, 3) if torch.cuda.is_available() else 0.0
    return {
        "model": f"{model_path}{' + ' + adapter_dir if adapter_dir else ''}",
        "passed": passed,
        "total": len(probes),
        "accuracy": round(passed / max(1, len(probes)), 4),
        "mean_tok_per_s": round(total_tokens / max(1e-6, total_time), 2),
        "peak_vram_gb": peak_gb,
        "details": results,
    }


def evaluate_gguf(gguf_path: Path, llama_cli: Path, probes: list[dict[str, Any]]) -> dict[str, Any]:
    import subprocess

    results = []
    passed = 0
    is_completion = "completion" in llama_cli.name
    for p in probes:
        t0 = time.time()
        if is_completion:
            chat_prompt = f"<|im_start|>user\n{p['prompt']}<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
            cmd = [
                str(llama_cli), "-m", str(gguf_path), "-p", chat_prompt,
                "-n", "256", "--temp", "0", "-c", "2048", "-ngl", "99",
                "--no-display-prompt", "-r", "<|im_end|>",
            ]
        else:
            chat_prompt = ""
            cmd = [str(llama_cli), "-m", str(gguf_path), "-p", p["prompt"], "-n", "256", "--temp", "0", "-c", "2048", "-ngl", "99", "--single-turn"]
        res = subprocess.run(
            cmd,
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            timeout=120,
            check=False,
        )
        if is_completion and res.returncode != 0:
            fallback_cmd = [
                str(llama_cli), "-m", str(gguf_path), "-p", chat_prompt,
                "-n", "256", "--temp", "0", "-c", "2048", "-ngl", "99", "-r", "<|im_end|>",
            ]
            res = subprocess.run(fallback_cmd, stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=120, check=False)
        dt_s = time.time() - t0
        out = res.stdout.strip()
        if chat_prompt and out.startswith(chat_prompt.strip()):
            out = out[len(chat_prompt.strip()):].strip()
        for tok_marker in ("<|im_end|>", "<|endoftext|>"):
            out = out.replace(tok_marker, "").strip()
        ok = score_probe(p, out)
        passed += int(ok)
        results.append({"id": p["id"], "suite": p["suite"], "passed": ok, "latency_s": round(dt_s, 3), "output": out[:300]})
    return {
        "gguf": gguf_path.name,
        "bytes": gguf_path.stat().st_size,
        "passed": passed,
        "total": len(probes),
        "accuracy": round(passed / max(1, len(probes)), 4),
        "details": results,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--foundation-repo", default="Qwen/Qwen3.5-4B")
    parser.add_argument("--foundation-revision", default="851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a")
    parser.add_argument("--adapter-dir", default=None)
    parser.add_argument("--internal-test-jsonl", type=Path, default=None)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    all_probes = PUBLIC_BENCHMARK_PROBES + BI_PROBES
    baseline = evaluate_hf_model(args.foundation_repo, args.foundation_revision, None, all_probes)
    report: dict[str, Any] = {"foundation_baseline": baseline}

    if args.adapter_dir:
        bi_one = evaluate_hf_model(args.foundation_repo, args.foundation_revision, args.adapter_dir, all_probes)
        delta = round(bi_one["accuracy"] - baseline["accuracy"], 4)
        release_gate_pass = bi_one["accuracy"] >= baseline["accuracy"] and bi_one["passed"] >= baseline["passed"]
        report["bi_one_trained"] = bi_one
        report["delta_accuracy"] = delta
        report["release_gate_passed"] = release_gate_pass
        if not release_gate_pass:
            print("RELEASE GATE WARNING: BI One did not match/beat foundation baseline!")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(f"Benchmark saved -> {args.output}")


if __name__ == "__main__":
    main()
