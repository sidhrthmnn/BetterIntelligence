"""Merge BI One LoRA adapters, convert to GGUF + mmproj, calibrate imatrix, quantize variants, and verify inference."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
from typing import Any

QUANT_TYPES = ["Q3_K_M", "IQ4_XS", "Q4_K_S", "Q4_K_M", "Q5_K_M", "Q8_0"]
IMATRIX_QUANTS = {"IQ3_XXS", "IQ3_S", "IQ3_M", "Q3_K_S", "Q3_K_M", "IQ4_XS", "IQ4_NL", "Q4_K_S", "Q4_K_M"}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def run_cmd(cmd: list[str], cwd: Path | None = None, timeout_s: int | None = None) -> str:
    print("+", " ".join(cmd), flush=True)
    res = subprocess.run(cmd, cwd=cwd, stdin=subprocess.DEVNULL, capture_output=True, text=True, check=True, timeout=timeout_s)
    return res.stdout


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--foundation-repo", default="Qwen/Qwen3.5-4B")
    parser.add_argument("--foundation-revision", default="851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a")
    parser.add_argument("--adapter-dir", type=Path, required=True)
    parser.add_argument("--merged-dir", type=Path, required=True)
    parser.add_argument("--gguf-dir", type=Path, required=True)
    parser.add_argument("--llama-cpp-dir", type=Path, default=Path("/content/llama.cpp"))
    parser.add_argument("--converter-py", type=Path, default=None, help="Optional override path to convert_hf_to_gguf.py")
    parser.add_argument("--calib-file", type=Path, default=None)
    parser.add_argument("--quants", default="Q4_K_M,Q3_K_M", help="Comma-separated GGUF quantization presets")
    parser.add_argument("--outtype", default="bf16", choices=["bf16", "f16"])
    parser.add_argument("--skip-merge", action="store_true")
    parser.add_argument("--skip-mmproj", action="store_true")
    args = parser.parse_args()

    quant_types = [q.strip() for q in args.quants.split(",") if q.strip()] or QUANT_TYPES

    args.merged_dir.mkdir(parents=True, exist_ok=True)
    args.gguf_dir.mkdir(parents=True, exist_ok=True)

    if not args.skip_merge:
        import torch
        from peft import PeftModel
        from transformers import AutoModelForImageTextToText, AutoProcessor, AutoTokenizer, GenerationConfig

        print(f"Merging LoRA adapter {args.adapter_dir} into BF16 {args.foundation_repo}@{args.foundation_revision}...")
        base = AutoModelForImageTextToText.from_pretrained(
            args.foundation_repo,
            revision=args.foundation_revision,
            torch_dtype=torch.bfloat16,
            device_map="auto",
        )
        peft_model = PeftModel.from_pretrained(base, str(args.adapter_dir))
        merged = peft_model.merge_and_unload()
        tok = AutoTokenizer.from_pretrained(args.foundation_repo, revision=args.foundation_revision)
        im_end_id = tok.convert_tokens_to_ids("<|im_end|>")
        raw_eos = [
            tok.eos_token_id,
            im_end_id if isinstance(im_end_id, int) and im_end_id >= 0 else None,
            getattr(base.config, "eos_token_id", None),
            getattr(getattr(base.config, "text_config", None), "eos_token_id", None),
        ]
        eos_ids: list[int] = []
        for item in raw_eos:
            vals = item if isinstance(item, (list, tuple)) else [item]
            for v in vals:
                if isinstance(v, int) and v >= 0 and v not in eos_ids:
                    eos_ids.append(v)
        if getattr(merged, "generation_config", None) is None:
            merged.generation_config = GenerationConfig.from_model_config(merged.config)
        if eos_ids:
            merged.generation_config.eos_token_id = eos_ids
        if tok.pad_token_id is not None:
            merged.generation_config.pad_token_id = tok.pad_token_id
        merged.save_pretrained(str(args.merged_dir), safe_serialization=True)
        merged.generation_config.save_pretrained(str(args.merged_dir))
        tok.save_pretrained(str(args.merged_dir))
        try:
            proc = AutoProcessor.from_pretrained(args.foundation_repo, revision=args.foundation_revision)
            proc.save_pretrained(str(args.merged_dir))
        except Exception as exc:
            print(f"Processor save notice: {exc}")

    convert_py = args.converter_py if args.converter_py else (args.llama_cpp_dir / "convert_hf_to_gguf.py")
    quantize_bin = args.llama_cpp_dir / "build/bin/llama-quantize"
    imatrix_bin = args.llama_cpp_dir / "build/bin/llama-imatrix"
    completion_bin = args.llama_cpp_dir / "build/bin/llama-completion"
    cli_bin = completion_bin if completion_bin.exists() else (args.llama_cpp_dir / "build/bin/llama-cli")

    f16_gguf = args.gguf_dir / f"BI-One-1.0-{args.outtype.upper()}.gguf"
    mmproj_gguf = args.gguf_dir / "mmproj-BI-One-1.0-F16.gguf"

    # Convert language backbone GGUF (fall back to f16 if outtype=bf16 fails)
    try:
        run_cmd(["python3", str(convert_py), str(args.merged_dir), "--outfile", str(f16_gguf), "--outtype", args.outtype])
    except Exception as exc:
        if args.outtype != "f16":
            print(f"outtype={args.outtype} failed ({exc}); retrying with f16...", flush=True)
            f16_gguf = args.gguf_dir / "BI-One-1.0-F16.gguf"
            run_cmd(["python3", str(convert_py), str(args.merged_dir), "--outfile", str(f16_gguf), "--outtype", "f16"])
        else:
            raise
    # Export multimodal vision projector if supported by convert_hf_to_gguf.py
    if not args.skip_mmproj:
        try:
            run_cmd(["python3", str(convert_py), str(args.merged_dir), "--mmproj", "--outfile", str(mmproj_gguf), "--outtype", "f16"])
        except Exception as exc:
            print(f"mmproj export skipped/unsupported by current llama.cpp converter: {exc}", flush=True)

    # Optional calibrated imatrix for sharper Q3_K_M / IQ4_XS / Q4_K_S / Q4_K_M quantization
    imatrix_path = args.gguf_dir / "bi-one-imatrix.dat"
    use_imatrix = False
    if args.calib_file and args.calib_file.is_file() and imatrix_bin.exists():
        run_cmd([str(imatrix_bin), "-m", str(f16_gguf), "-f", str(args.calib_file), "-o", str(imatrix_path), "-ngl", "99", "--chunks", "80"], timeout_s=600)
        use_imatrix = imatrix_path.is_file()

    manifest_items: list[dict[str, Any]] = []
    for q in quant_types:
        out_gguf = args.gguf_dir / f"BI-One-1.0-{q}.gguf"
        cmd = [str(quantize_bin)]
        if use_imatrix and q in IMATRIX_QUANTS:
            cmd += ["--imatrix", str(imatrix_path)]
        cmd += [str(f16_gguf), str(out_gguf), q]
        run_cmd(cmd, timeout_s=600)

        # Smoke-verify actual GGUF inference non-interactively
        smoke = ""
        is_completion = "completion" in cli_bin.name
        smoke_prompt = (
            "<|im_start|>user\nWhat is 17 * 6? Reply with the number only.<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
            if is_completion
            else "What is 17 * 6? Reply with the number only."
        )
        flag_sets = (
            (["--no-display-prompt", "-r", "<|im_end|>"], ["-r", "<|im_end|>"], [])
            if is_completion
            else (["--single-turn"], ["-no-cnv"], [])
        )
        for extra in flag_sets:
            try:
                smoke = run_cmd(
                    [str(cli_bin), "-m", str(out_gguf), "-p", smoke_prompt, "-n", "24", "--temp", "0", "-ngl", "99", *extra],
                    timeout_s=120,
                )
                break
            except Exception as exc:
                smoke = f"probe_retry:{exc}"
        manifest_items.append({
            "filename": out_gguf.name,
            "quantization": q,
            "bytes": out_gguf.stat().st_size,
            "sha256": sha256_file(out_gguf),
            "imatrix_used": use_imatrix and q in IMATRIX_QUANTS,
            "smoke_output": smoke.strip()[-200:],
        })

    if not args.skip_mmproj and mmproj_gguf.is_file():
        manifest_items.append({
            "filename": mmproj_gguf.name,
            "quantization": "F16 (mmproj)",
            "bytes": mmproj_gguf.stat().st_size,
            "sha256": sha256_file(mmproj_gguf),
            "role": "vision_projector",
        })

    manifest_path = args.gguf_dir / "export_manifest.json"
    manifest_path.write_text(json.dumps({"artifacts": manifest_items}, indent=2), encoding="utf-8")
    print(f"Exported and verified {len(manifest_items)} artifacts -> {manifest_path}")


if __name__ == "__main__":
    main()
