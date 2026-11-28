"""Public Hugging Face streaming collector for BI Intelligence Dataset (BID)."""

from __future__ import annotations

import argparse
import gc
import itertools
import json
import sys
from pathlib import Path
from typing import Any
import pyarrow as pa
import yaml
from datasets import load_dataset

BID_DIR = Path(__file__).resolve().parents[1]
if str(BID_DIR) not in sys.path:
    sys.path.insert(0, str(BID_DIR))

from common import DATA_ROOT, ensure_data_dirs, make_record, stable_hash, write_jsonl  # noqa: E402


def _clean_messages(raw_msgs: Any, require_user: bool = True) -> list[dict[str, str]] | None:
    if not isinstance(raw_msgs, list) or len(raw_msgs) < 2:
        return None
    out: list[dict[str, str]] = []
    for m in raw_msgs:
        if not isinstance(m, dict):
            return None
        role = str(m.get("role", "")).strip().lower()
        if role in {"human"}:
            role = "user"
        elif role in {"gpt", "model"}:
            role = "assistant"
        if role not in {"system", "user", "assistant", "tool"}:
            return None
        content = str(m.get("content") or "").strip()
        if not content:
            return None
        out.append({"role": role, "content": content})
    if (require_user and not any(m["role"] == "user" for m in out)) or not any(m["role"] == "assistant" for m in out):
        return None
    return out


def _normalize_row(source_cfg: dict[str, Any], row: dict[str, Any], idx: int, img_dir: Path) -> tuple[dict[str, Any] | None, str]:
    ds_id = source_cfg["dataset_id"]
    cfg = source_cfg.get("config") or "default"
    split = source_cfg["split"]
    category = source_cfg["category"]
    lic = source_cfg["license"]
    rev = source_cfg["revision"]
    redist = bool(source_cfg.get("redistributable", False))
    url = source_cfg["url"]

    # Source-specific allowlist filtering
    if ds_id == "allenai/Dolci-Instruct-SFT":
        src = str(row.get("source_dataset") or "")
        allowed = set(source_cfg.get("allowed_subsets", []))
        if src not in allowed:
            return None, f"excluded_subset:{src}"
        msgs = _clean_messages(row.get("messages"))
        if not msgs:
            return None, "invalid_messages"
        # Map domain cleanly to our category if needed
        dom = str(row.get("domain") or "").lower()
        cat = category
        if "math" in dom:
            cat = "mathematics_science"
        elif "code" in dom or "coding" in dom:
            cat = "programming"
        elif "reason" in dom or "logic" in src.lower():
            cat = "advanced_reasoning"
        rec = make_record(
            record_id=f"bid-pub-dolci-{idx:06d}",
            problem_group_id=f"dolci-{row.get('id') or stable_hash(msgs[0]['content'])[:12]}",
            category=cat,
            subcategory=f"dolci_{src.lower().replace(' ', '_')[:32]}",
            difficulty="medium",
            language="en",
            reasoning_mode="balanced",
            messages=msgs,
            source_type="public",
            dataset_name=ds_id,
            subset=src,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_source_filter",
        )
        return rec, "ok"

    if ds_id == "allenai/tulu-3-sft-mixture":
        src = str(row.get("source") or "")
        allowed = set(source_cfg.get("allowed_subsets", []))
        if allowed and src not in allowed:
            return None, f"excluded_subset:{src}"
        msgs = _clean_messages(row.get("messages"))
        if not msgs:
            return None, "invalid_messages"
        rec = make_record(
            record_id=f"bid-pub-tulu3-{idx:06d}",
            problem_group_id=f"tulu3-{row.get('id') or stable_hash(msgs[0]['content'])[:12]}",
            category=category,
            subcategory=f"tulu3_{src.split('/')[-1][:28]}",
            difficulty="medium",
            language="en",
            reasoning_mode="balanced",
            messages=msgs,
            source_type="public",
            dataset_name=ds_id,
            subset=src,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_source_filter",
        )
        return rec, "ok"

    if ds_id == "HuggingFaceTB/smoltalk2":
        msgs = _clean_messages(row.get("messages"))
        if not msgs:
            return None, "invalid_messages"
        mode = "deep" if "_think" in split else "balanced"
        if "multilingual" in split or "aya" in split:
            lang = "multilingual"
        else:
            lang = "en"
        rec = make_record(
            record_id=f"bid-pub-smol2-{split[:14]}-{idx:06d}",
            problem_group_id=f"smoltalk2-{split}-{stable_hash(msgs[0]['content'])[:12]}",
            category=category,
            subcategory=f"smoltalk2_{split[:32]}",
            difficulty="medium" if mode == "balanced" else "hard",
            language=lang,
            reasoning_mode=mode,
            messages=msgs,
            source_type="public",
            dataset_name=ds_id,
            subset=f"{cfg}/{split}",
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="apache2_split_filter",
        )
        return rec, "ok"

    if ds_id == "nvidia/OpenMathReasoning":
        prob = str(row.get("problem") or "").strip()
        sol = str(row.get("generated_solution") or "").strip()
        exp = str(row.get("expected_answer") or "").strip()
        if not prob or not sol or not exp:
            return None, "missing_math_fields"
        if len(sol) > 8000:
            return None, "excessive_length"
        rec = make_record(
            record_id=f"bid-pub-omr-{idx:06d}",
            problem_group_id=f"omr-{stable_hash(prob)[:14]}",
            category="mathematics_science",
            subcategory=f"openmath_{str(row.get('problem_source') or split)[:28]}",
            difficulty="hard",
            language="en",
            reasoning_mode="deep",
            messages=[
                {"role": "system", "content": "Solve the mathematical problem step by step and state the exact final answer."},
                {"role": "user", "content": prob},
                {"role": "assistant", "content": sol},
            ],
            source_type="public",
            dataset_name=ds_id,
            subset=split,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_expected_answer_present",
            extra_meta={"expected_answer": exp},
        )
        return rec, "ok"

    if ds_id == "nvidia/OpenCodeReasoning":
        row_lic = str(row.get("license") or "").lower()
        if row_lic not in {"mit", "apache-2.0", "bsd-3-clause", "bsd-2-clause", "cc-by-4.0", "cc0-1.0"}:
            return None, f"excluded_row_license:{row_lic}"
        q = str(row.get("input") or "").strip()
        sol = str(row.get("solution") or "").strip()
        if len(q) < 30 or q == "-" or len(sol) < 20:
            return None, "missing_or_stub_code_fields"
        if len(sol) > 9000:
            return None, "excessive_length"
        assistant_ans = sol if "```" in sol else f"```python\n{sol}\n```"
        diff = str(row.get("difficulty") or "hard").lower()
        rec = make_record(
            record_id=f"bid-pub-ocr1-{idx:06d}",
            problem_group_id=f"ocr1-{row.get('id') or stable_hash(q)[:12]}",
            category="programming",
            subcategory=f"opencodereasoning_{split}",
            difficulty=diff if diff in {"easy", "medium", "hard"} else "hard",
            language="en",
            reasoning_mode="deep",
            messages=[
                {"role": "system", "content": "Solve the programming problem with a clean, correct Python implementation."},
                {"role": "user", "content": q},
                {"role": "assistant", "content": assistant_ans},
            ],
            source_type="public",
            dataset_name=ds_id,
            subset=f"{cfg}/{split} ({row_lic})",
            revision=rev,
            license_name=f"cc-by-4.0+{row_lic}",
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_license_and_prompt_guard",
        )
        return rec, "ok"

    if ds_id == "nvidia/OpenCodeReasoning-2":
        row_lic = str(row.get("license") or "").lower()
        if row_lic not in {"mit", "apache-2.0", "bsd-3-clause", "bsd-2-clause", "cc-by-4.0", "cc0-1.0"}:
            return None, f"excluded_row_license:{row_lic}"
        q = str(row.get("question") or "").strip()
        sol = str(row.get("solution") or row.get("r1_generation") or "").strip()
        if len(q) < 30 or q == "-" or len(sol) < 20:
            return None, "missing_or_stub_code_fields"
        if len(sol) > 9000:
            return None, "excessive_length"
        rec = make_record(
            record_id=f"bid-pub-ocr2-{split}-{idx:06d}",
            problem_group_id=f"ocr2-{row.get('question_id') or stable_hash(q)[:12]}",
            category="programming",
            subcategory=f"opencodereasoning2_{split}",
            difficulty=str(row.get("difficulty") or "hard").lower() if str(row.get("difficulty") or "").lower() in {"easy", "medium", "hard"} else "hard",
            language="en",
            reasoning_mode="deep",
            messages=[
                {"role": "system", "content": f"Write a clean, correct {split} solution with clear reasoning."},
                {"role": "user", "content": q},
                {"role": "assistant", "content": sol},
            ],
            source_type="public",
            dataset_name=ds_id,
            subset=f"{cfg}/{split} ({row_lic})",
            revision=rev,
            license_name=f"cc-by-4.0+{row_lic}",
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_license_and_pass_filter",
        )
        return rec, "ok"

    if ds_id == "smolagents/toolcalling":
        if not row.get("is_correct", False):
            return None, "incorrect_trace"
        orig_q = str(row.get("original_question") or "").strip()
        msgs = _clean_messages(row.get("messages"), require_user=False)
        if not orig_q or not msgs:
            return None, "invalid_tool_trace"
        # Ensure user prompt leads before assistant tool calls
        if msgs[0]["role"] != "user":
            msgs = [{"role": "user", "content": orig_q}] + msgs
        if sum(len(m["content"]) for m in msgs) > 13000:
            return None, "excessive_length"
        rec = make_record(
            record_id=f"bid-pub-smoltc-{idx:06d}",
            problem_group_id=f"smoltc-{stable_hash(orig_q)[:12]}",
            category="function_tool_calling",
            subcategory="smolagents_toolcalling",
            difficulty="hard",
            language="en",
            reasoning_mode="deep" if row.get("is_thinking") else "balanced",
            messages=msgs,
            source_type="public",
            dataset_name=ds_id,
            subset=cfg,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="upstream_is_correct_true",
        )
        return rec, "ok"

    if ds_id == "ai4bharat/indic-align":
        if cfg == "Anudesh":
            inter = row.get("interactions") or []
            if not inter or not isinstance(inter[0], list) or len(inter[0]) < 2:
                return None, "invalid_anudesh"
            msgs: list[dict[str, str]] = []
            for turn in inter:
                if len(turn) >= 2 and str(turn[0]).strip() and str(turn[1]).strip():
                    msgs.append({"role": "user", "content": str(turn[0]).strip()})
                    msgs.append({"role": "assistant", "content": str(turn[1]).strip()})
            if not msgs:
                return None, "empty_anudesh"
            lang = "en-in"
            gid = f"indicalign-anudesh-{row.get('id') or idx}"
        else:
            # Prefer native script columns for Malayalam, Tamil, Hindi (rotated for balanced coverage)
            picked = None
            lang_order = [("mal_Mlym", "ml"), ("tam_Taml", "ta"), ("hin_Deva", "hi")]
            rotated = lang_order[idx % 3 :] + lang_order[: idx % 3]
            for col, lcode in rotated:
                turns = row.get(col)
                if isinstance(turns, list) and turns and isinstance(turns[0], list) and len(turns[0]) >= 2:
                    u, a = str(turns[0][0]).strip(), str(turns[0][1]).strip()
                    if u and a and not (not u.endswith("?") and a.endswith("?")):
                        picked = (lcode, u, a)
                        break
            if not picked:
                return None, "no_valid_target_indic_script"
            lang, u, a = picked
            msgs = [
                {"role": "system", "content": "Respond naturally and accurately in the language of the user's request."},
                {"role": "user", "content": u},
                {"role": "assistant", "content": a},
            ]
            gid = f"indicalign-{cfg}-{row.get('doc_id') or stable_hash(u)[:12]}"

        rec = make_record(
            record_id=f"bid-pub-indic-{cfg[:8]}-{idx:06d}",
            problem_group_id=gid,
            category="multilingual_intelligence",
            subcategory=f"indicalign_{cfg.lower()}",
            difficulty="medium",
            language=lang,
            reasoning_mode="balanced",
            messages=msgs,
            source_type="public",
            dataset_name=ds_id,
            subset=cfg,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="indic_script_and_qa_order_check",
        )
        return rec, "ok"

    if ds_id == "HuggingFaceM4/the_cauldron":
        imgs = row.get("images") or []
        texts = row.get("texts") or []
        if not imgs or not texts or not isinstance(texts[0], dict):
            return None, "missing_cauldron_image_or_text"
        u = str(texts[0].get("user") or "").strip()
        a = str(texts[0].get("assistant") or "").strip()
        if not u or not a:
            return None, "empty_cauldron_qa"
        img = imgs[0]
        img_out = img_dir / f"cauldron_{cfg}_{idx:05d}.png"
        if not img_out.exists():
            img.convert("RGB").save(img_out, format="PNG")
        rec = make_record(
            record_id=f"bid-pub-cauldron-{cfg[:10]}-{idx:06d}",
            problem_group_id=f"cauldron-{cfg}-{stable_hash(u + a)[:12]}",
            category="visual_reasoning",
            subcategory=f"cauldron_{cfg}",
            difficulty="medium",
            language="en",
            reasoning_mode="balanced",
            messages=[
                {"role": "system", "content": "Analyze the supplied image and answer accurately."},
                {"role": "user", "content": u},
                {"role": "assistant", "content": a},
            ],
            images=[str(img_out)],
            source_type="public",
            dataset_name=ds_id,
            subset=cfg,
            revision=rev,
            license_name=lic,
            redistributable=redist,
            source_url=url,
            verified=True,
            verification_method="commercial_subset_and_image_save",
        )
        return rec, "ok"

    return None, "unhandled_source"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--sources", type=Path, default=BID_DIR / "sources.yaml")
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    dirs = ensure_data_dirs()
    cfg = yaml.safe_load(args.sources.read_text(encoding="utf-8"))
    summary: dict[str, Any] = {}

    for entry in cfg["sources"]:
        name = entry["name"]
        target = int(entry["target_collect"])
        if entry.get("requires_auth") and not entry.get("force_if_unauthenticated", False):
            # Check HF auth presence gracefully
            from huggingface_hub import get_token
            if not get_token():
                print(f"[SKIP] {name}: requires HF authentication/license acceptance (unauthenticated).")
                summary[name] = {"accepted": 0, "rejected": 0, "status": "skipped_requires_hf_auth"}
                continue

        out_path = dirs["public"] / f"{name}.jsonl"
        if out_path.exists() and out_path.stat().st_size > 0:
            existing_count = sum(1 for _ in out_path.open("r", encoding="utf-8"))
            if existing_count >= int(target * 0.9):
                print(f"[CACHE] {name}: reusing {existing_count} cached records at {out_path}")
                summary[name] = {"accepted": existing_count, "rejected": 0, "status": "cached"}
                continue

        print(f"[STREAM] {name} ({entry['dataset_id']} / {entry.get('config', 'default')} / {entry['split']}) target={target}", flush=True)
        accepted: list[dict[str, Any]] = []
        rejected_reasons: dict[str, int] = {}
        ds = None
        try:
            load_kwargs: dict[str, Any] = {
                "name": entry.get("config"),
                "split": entry["split"],
                "revision": entry["revision"],
                "streaming": True,
            }
            if entry.get("columns"):
                load_kwargs["columns"] = entry["columns"]
            ds = load_dataset(entry["dataset_id"], **load_kwargs)
            shuffle_buf = int(entry.get("shuffle_buffer", 500))
            if shuffle_buf > 1:
                ds = ds.shuffle(seed=args.seed, buffer_size=shuffle_buf)
            max_scan = int(entry.get("max_scan", max(target * 12, 15000)))
            for idx, row in enumerate(itertools.islice(ds, max_scan)):
                rec, reason = _normalize_row(entry, row, idx, dirs["images"])
                if rec is not None:
                    accepted.append(rec)
                    if len(accepted) >= target:
                        break
                else:
                    rejected_reasons[reason] = rejected_reasons.get(reason, 0) + 1
            write_jsonl(out_path, accepted)
            print(f"  -> saved {len(accepted)} accepted | rejected={sum(rejected_reasons.values())} {dict(list(rejected_reasons.items())[:4])}", flush=True)
            summary[name] = {"accepted": len(accepted), "rejected": sum(rejected_reasons.values()), "reasons": rejected_reasons, "status": "ok"}
        except Exception as exc:
            if accepted:
                write_jsonl(out_path, accepted)
            print(f"  -> [WARN] {name} failed (saved partial={len(accepted)}): {exc}", flush=True)
            summary[name] = {"accepted": len(accepted), "rejected": sum(rejected_reasons.values()), "status": f"error:{exc}"}
        finally:
            del ds
            gc.collect()
            pa.default_memory_pool().release_unused()

    (dirs["public"] / "_collection_summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
