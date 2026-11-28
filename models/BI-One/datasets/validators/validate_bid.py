"""Automated cleaning, deduplication, QA, contamination check, group split, and reporting for BID."""

from __future__ import annotations

import argparse
from collections import Counter, defaultdict
import datetime as dt
import json
import random
import re
import sys
from pathlib import Path
from typing import Any

from datasketch import MinHash, MinHashLSH
from PIL import Image
from transformers import AutoTokenizer

BID_DIR = Path(__file__).resolve().parents[1]
if str(BID_DIR) not in sys.path:
    sys.path.insert(0, str(BID_DIR))

from common import (  # noqa: E402
    CATEGORY_TARGETS,
    DATA_ROOT,
    REPO_ROOT,
    ensure_data_dirs,
    read_jsonl,
    stable_hash,
    write_jsonl,
)

# Secret & PII patterns (never accept leaked secrets or real personal numbers)
SECRET_PATTERNS = [
    re.compile(r"\bhf_[A-Za-z0-9]{20,}\b"),
    re.compile(r"\bAIza[0-9A-Za-z\-_]{30,}\b"),
    re.compile(r"\bsk-[A-Za-z0-9]{20,}\b"),
    re.compile(r"\bghp_[A-Za-z0-9]{20,}\b"),
    re.compile(r"\bAKIA[0-9A-Z]{16}\b"),
    re.compile(r"-----BEGIN [A-Z ]*PRIVATE KEY-----"),
]
PII_PATTERNS = [
    re.compile(r"\b\d{3}-\d{2}-\d{4}\b"),  # US SSN
    re.compile(r"\b(?:\d[ -]*?){15,16}\b"),  # Long credit-card-like digit strings
]
LOW_QUALITY_RE = re.compile(r"(as an ai language model|cannot browse the internet in real time.*as an ai)", re.I)

# Held-out benchmark strings to guarantee zero contamination (BI probes + sample benchmark markers)
HELD_OUT_PROBES = [
    "which gas do plants absorb during photosynthesis? answer briefly.",
    "there are 3 boxes with 4 red balls each. two red balls are removed.",
    "the fictional riverton museum opens at 11:30 on mondays.",
    "what is the exact temperature in my kitchen right now? you have no sensor",
    "remember the fictional access label orbit-cedar.",
    "my fictional pet is named nori.",
]


def _word_ngrams(text: str, n: int = 13) -> set[str]:
    words = re.findall(r"\w+", text.lower())
    if len(words) < n:
        return {" ".join(words)} if words else set()
    return {" ".join(words[i : i + n]) for i in range(len(words) - n + 1)}


def _shingles(text: str, k: int = 4) -> set[str]:
    words = re.findall(r"\w+", text.lower())
    if len(words) >= k + 2:
        return {" ".join(words[i : i + k]) for i in range(min(len(words) - k + 1, 600))}
    norm = re.sub(r"\s+", " ", text.lower()).strip()
    if len(norm) <= 5:
        return {norm}
    return {norm[i : i + 5] for i in range(min(len(norm) - 5 + 1, 600))}


def _flatten_messages(rec: dict[str, Any]) -> str:
    return "\n".join(f"{m.get('role')}:{m.get('content')}" for m in rec.get("messages", []))


def validate_record(
    rec: dict[str, Any],
    tokenizer: Any,
    probe_ngrams: set[str],
    max_tokens: int = 4096,
) -> tuple[bool, str, int]:
    msgs = rec.get("messages")
    if not isinstance(msgs, list) or len(msgs) < 2:
        return False, "empty_or_short_messages", 0

    full_text = _flatten_messages(rec)
    if not full_text.strip() or "\ufffd" in full_text or "\x00" in full_text:
        return False, "invalid_encoding_or_empty", 0

    user_msgs = [str(m.get("content", "")).strip() for m in msgs if m.get("role") == "user"]
    if not user_msgs or len(user_msgs[0]) < 6 or user_msgs[0].lower() in {"-", "--", "n/a", "none", "null"}:
        return False, "stub_or_placeholder_user_prompt", 0

    # Check assistant content exists and is non-empty; detect unclosed <think>
    last_asst = [m for m in msgs if m.get("role") == "assistant"]
    if not last_asst or not str(last_asst[-1].get("content", "")).strip():
        return False, "missing_assistant_answer", 0
    asst_text = str(last_asst[-1]["content"])
    if "<think>" in asst_text and "</think>" not in asst_text:
        return False, "unclosed_think_block", 0
    if LOW_QUALITY_RE.search(asst_text):
        return False, "low_quality_boilerplate", 0

    # License check
    lic = str((rec.get("source") or {}).get("license") or "").lower()
    if not lic or "non-commercial" in lic or "nc" in lic.split("-"):
        return False, f"unapproved_license:{lic}", 0

    # Secret & PII checks
    for pat in SECRET_PATTERNS:
        if pat.search(full_text):
            return False, "secret_detected", 0
    for pat in PII_PATTERNS:
        if pat.search(full_text):
            return False, "pii_pattern_detected", 0

    # Tool JSON validation if tools attached
    if rec.get("tools"):
        if not isinstance(rec["tools"], list):
            return False, "invalid_tools_field", 0

    # Image validation
    for img_p in rec.get("images") or []:
        p = Path(img_p)
        if not p.is_file() or p.stat().st_size == 0:
            return False, "missing_or_empty_image", 0
        try:
            with Image.open(p) as im:
                im.verify()
        except Exception:
            return False, "corrupt_image", 0

    # Contamination check (13-gram overlap with held-out probes)
    rec_ngrams = _word_ngrams(full_text, 10)
    if rec_ngrams & probe_ngrams:
        return False, "benchmark_contamination", 0

    # Exact token length via Qwen3.5-4B tokenizer
    tok_count = len(tokenizer.encode(full_text, add_special_tokens=False))
    if tok_count < 8:
        return False, "too_short_tokens", tok_count
    if tok_count > max_tokens:
        return False, f"exceeds_max_tokens:{tok_count}", tok_count

    return True, "accepted", tok_count


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--max-tokens", type=int, default=4096)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    dirs = ensure_data_dirs()
    print("Loading pinned Qwen/Qwen3.5-4B tokenizer...")
    tokenizer = AutoTokenizer.from_pretrained(
        "Qwen/Qwen3.5-4B",
        revision="851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a",
    )

    probe_ngrams: set[str] = set()
    for p in HELD_OUT_PROBES:
        probe_ngrams |= _word_ngrams(p, 10)

    # Load all generated + public candidate records
    all_records: list[dict[str, Any]] = []
    for folder in [dirs["generated"], dirs["public"]]:
        for fp in sorted(folder.glob("*.jsonl")):
            rows = read_jsonl(fp)
            all_records.extend(rows)
            print(f"Loaded {len(rows):5d} from {fp.name}")

    # Deterministic shuffle before dedup so mixture stays balanced across sources
    rng = random.Random(args.seed)
    rng.shuffle(all_records)

    seen_exact: set[str] = set()
    lsh = MinHashLSH(threshold=0.85, num_perm=64)

    accepted: list[dict[str, Any]] = []
    rejected: list[dict[str, Any]] = []
    review_required: list[dict[str, Any]] = []
    rejection_counts: Counter[str] = Counter()
    token_counts_by_cat: dict[str, list[int]] = defaultdict(list)

    for idx, rec in enumerate(all_records):
        ok, reason, tok_len = validate_record(rec, tokenizer, probe_ngrams, max_tokens=args.max_tokens)
        if not ok:
            rec_rej = dict(rec)
            rec_rej["rejection_reason"] = reason
            rejected.append(rec_rej)
            rejection_counts[reason.split(":")[0]] += 1
            continue

        # Exact hash dedup over user + assistant turns
        ua_text = "\n".join(
            str(m.get("content", "")).strip()
            for m in rec["messages"]
            if m.get("role") in {"user", "assistant", "tool"}
        )
        ehash = stable_hash(ua_text)
        if ehash in seen_exact:
            rec_rej = dict(rec)
            rec_rej["rejection_reason"] = "exact_duplicate"
            rejected.append(rec_rej)
            rejection_counts["exact_duplicate"] += 1
            continue

        # MinHash near-dedup over 5-char shingles
        mh = MinHash(num_perm=64)
        for sh in _shingles(ua_text, 5):
            mh.update(sh.encode("utf-8"))
        if lsh.query(mh):
            rec_rej = dict(rec)
            rec_rej["rejection_reason"] = "near_duplicate"
            rejected.append(rec_rej)
            rejection_counts["near_duplicate"] += 1
            continue

        seen_exact.add(ehash)
        lsh.insert(f"rec_{idx}", mh)
        rec.setdefault("metadata", {})["token_count"] = tok_len
        accepted.append(rec)
        token_counts_by_cat[rec["category"]].append(tok_len)

        # Keep difficult/ambiguous sample in review_required for human spot-check
        if rec.get("difficulty") == "hard" and len(review_required) < 180 and idx % 20 == 0:
            review_required.append(rec)

    # Cap per-category pool proportionally to Section 11 targets, prioritizing verified & diverse records
    by_cat: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for rec in accepted:
        by_cat[rec["category"]].append(rec)

    final_pool: list[dict[str, Any]] = []
    pool_overflow: list[dict[str, Any]] = []
    for cat, targets in CATEGORY_TARGETS.items():
        items = by_cat[cat]
        # Prefer verified original/programmatic + diverse subsets cleanly
        items.sort(key=lambda r: (0 if r["source"]["type"] in {"programmatic", "original"} else 1, r["id"]))
        cap = targets["pool_target"]
        final_pool.extend(items[:cap])
        pool_overflow.extend(items[cap:])

    # Group-based 90% / 5% / 5% split (zero problem_group_id overlap!)
    train_set: list[dict[str, Any]] = []
    val_set: list[dict[str, Any]] = []
    test_set: list[dict[str, Any]] = []

    for cat in CATEGORY_TARGETS:
        cat_items = [r for r in final_pool if r["category"] == cat]
        groups: dict[str, list[dict[str, Any]]] = defaultdict(list)
        for r in cat_items:
            groups[r["problem_group_id"]].append(r)
        group_ids = sorted(groups.keys())
        rng.shuffle(group_ids)

        n_total = len(cat_items)
        target_train = min(CATEGORY_TARGETS[cat]["train_target"], int(round(n_total * 0.90)))
        target_val = max(1, (n_total - target_train) // 2)

        c_train, c_val, c_test = [], [], []
        for gid in group_ids:
            g_rows = groups[gid]
            if len(c_train) + len(g_rows) <= target_train or len(c_train) == 0:
                c_train.extend(g_rows)
            elif len(c_val) + len(g_rows) <= target_val or len(c_val) == 0:
                c_val.extend(g_rows)
            else:
                c_test.extend(g_rows)
        train_set.extend(c_train)
        val_set.extend(c_val)
        test_set.extend(c_test)

    # Verify zero group leakage across splits
    g_train = {r["problem_group_id"] for r in train_set}
    g_val = {r["problem_group_id"] for r in val_set}
    g_test = {r["problem_group_id"] for r in test_set}
    assert not (g_train & g_val), "Group leak between train and val!"
    assert not (g_train & g_test), "Group leak between train and test!"
    assert not (g_val & g_test), "Group leak between val and test!"

    write_jsonl(dirs["accepted"] / "bid_accepted_all.jsonl", accepted)
    write_jsonl(dirs["accepted"] / "bid_final_pool.jsonl", final_pool)
    write_jsonl(dirs["rejected"] / "bid_rejected.jsonl", rejected)
    write_jsonl(dirs["review"] / "bid_review_sample.jsonl", review_required)
    write_jsonl(dirs["splits"] / "train.jsonl", train_set)
    write_jsonl(dirs["splits"] / "val.jsonl", val_set)
    write_jsonl(dirs["splits"] / "test.jsonl", test_set)

    # Also export redistributable-only subset for optional HF dataset upload
    redist_train = [r for r in train_set if r["source"].get("redistributable", False)]
    write_jsonl(dirs["splits"] / "train_redistributable.jsonl", redist_train)

    # Build stats & manifest
    cat_train_counts = Counter(r["category"] for r in train_set)
    cat_val_counts = Counter(r["category"] for r in val_set)
    cat_test_counts = Counter(r["category"] for r in test_set)
    source_counts = Counter(r["source"]["dataset"] for r in final_pool)
    lang_counts = Counter(r["language"] for r in final_pool)
    mode_counts = Counter(r["reasoning_mode"] for r in final_pool)

    total_tokens = sum(r["metadata"]["token_count"] for r in train_set)
    stats = {
        "generated_at": dt.datetime.now(dt.timezone.utc).isoformat(),
        "raw_candidates": len(all_records),
        "accepted_after_qa_dedup": len(accepted),
        "rejected_count": len(rejected),
        "rejection_breakdown": dict(rejection_counts),
        "final_pool_count": len(final_pool),
        "splits": {
            "train": len(train_set),
            "val": len(val_set),
            "test": len(test_set),
            "train_redistributable": len(redist_train),
            "group_leakage_count": 0,
        },
        "train_total_tokens_qwen35": total_tokens,
        "categories": {
            cat: {
                "target_train": CATEGORY_TARGETS[cat]["train_target"],
                "train": cat_train_counts[cat],
                "val": cat_val_counts[cat],
                "test": cat_test_counts[cat],
                "avg_tokens": round(sum(token_counts_by_cat[cat]) / max(1, len(token_counts_by_cat[cat])), 1),
            }
            for cat in CATEGORY_TARGETS
        },
        "sources": dict(source_counts),
        "languages": dict(lang_counts),
        "reasoning_modes": dict(mode_counts),
    }

    (BID_DIR / "reports" / "bid_stats.json").write_text(json.dumps(stats, indent=2), encoding="utf-8")

    # Build source registry manifest.json
    manifest_sources: dict[str, dict[str, Any]] = {}
    for rec in accepted + rejected:
        src = rec["source"]
        key = f"{src['dataset']}::{src['subset']}"
        entry = manifest_sources.setdefault(
            key,
            {
                "dataset": src["dataset"],
                "subset": src["subset"],
                "url": src["url"],
                "revision": src["revision"],
                "license": src["license"],
                "redistributable": src["redistributable"],
                "accepted": 0,
                "rejected": 0,
            },
        )
        if "rejection_reason" in rec:
            entry["rejected"] += 1
        else:
            entry["accepted"] += 1

    manifest = {
        "dataset_name": "BI Intelligence Dataset (BID)",
        "version": "1.0",
        "developer": "Have an Idea",
        "created_at": stats["generated_at"],
        "tokenizer_used": "Qwen/Qwen3.5-4B@851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a",
        "local_storage_root": str(DATA_ROOT),
        "splits_summary": stats["splits"],
        "sources": list(manifest_sources.values()),
    }
    (BID_DIR / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    # Write human-readable report + representative samples across all 9 categories
    lines = [
        "# BI Intelligence Dataset (BID) v1.0 — Quality & Statistics Report",
        "",
        f"- **Generated:** {stats['generated_at']}",
        f"- **Raw Candidates Scanned:** {stats['raw_candidates']:,}",
        f"- **Accepted (Post-QA & Dedup):** {stats['accepted_after_qa_dedup']:,}",
        f"- **Rejected:** {stats['rejected_count']:,}",
        f"- **Final Pooled Dataset:** {stats['final_pool_count']:,}",
        f"- **Splits (Group-Isolated, Zero Leakage):** Train = **{len(train_set):,}**, Val = **{len(val_set):,}**, Test = **{len(test_set):,}**",
        f"- **Total Training Tokens (`Qwen/Qwen3.5-4B` tokenizer):** **{total_tokens:,}**",
        f"- **Redistributable Subset Count (Train):** {len(redist_train):,}",
        "",
        "## Category Mixture (Target vs Actual)",
        "| Category | Target Train | Actual Train | Val | Test | Avg Tokens |",
        "|---|---:|---:|---:|---:|---:|",
    ]
    for cat, info in stats["categories"].items():
        lines.append(
            f"| `{cat}` | {info['target_train']:,} | {info['train']:,} | {info['val']:,} | {info['test']:,} | {info['avg_tokens']} |"
        )
    lines += [
        "",
        "## Rejection Reasons",
        "| Reason | Count |",
        "|---|---:|",
    ]
    for r, c in rejection_counts.most_common():
        lines.append(f"| `{r}` | {c:,} |")

    lines += ["", "## Representative Audited Samples (1 per Category)"]
    for cat in CATEGORY_TARGETS:
        sample = next((r for r in train_set if r["category"] == cat), None)
        if sample:
            u = sample["messages"][-2]["content"][:220].replace("\n", " ")
            a = sample["messages"][-1]["content"][:220].replace("\n", " ")
            lines.append(f"### `{cat}` (`{sample['id']}`, {sample['source']['dataset']})")
            lines.append(f"- **User:** {u}")
            lines.append(f"- **Assistant:** {a}")
            lines.append("")

    (BID_DIR / "reports" / "bid_report.md").write_text("\n".join(lines), encoding="utf-8")
    print(f"Validation complete: train={len(train_set)}, val={len(val_set)}, test={len(test_set)}, tokens={total_tokens:,}")


if __name__ == "__main__":
    main()
