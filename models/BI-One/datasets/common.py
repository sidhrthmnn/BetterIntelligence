"""Shared schema, I/O, and deterministic helper utilities for BI Intelligence Dataset (BID)."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
from typing import Any

DATA_ROOT = Path(r"D:\BI-Antigravity\bi-one-data\bid_v1")
REPO_ROOT = Path(__file__).resolve().parents[3]
BID_DIR = Path(__file__).resolve().parent

# Section 11 exact target training counts and pool targets (~11.2% extra so 90/5/5 split yields >= 25,000 train).
CATEGORY_TARGETS: dict[str, dict[str, int]] = {
    "advanced_reasoning": {"train_target": 5000, "pool_target": 5600},
    "general_intelligence": {"train_target": 4000, "pool_target": 4500},
    "programming": {"train_target": 3000, "pool_target": 3400},
    "mathematics_science": {"train_target": 3000, "pool_target": 3400},
    "function_tool_calling": {"train_target": 2500, "pool_target": 2800},
    "bi_application_tasks": {"train_target": 2500, "pool_target": 2800},
    "multilingual_intelligence": {"train_target": 1500, "pool_target": 1700},
    "visual_reasoning": {"train_target": 1500, "pool_target": 1700},
    "reliability_uncertainty": {"train_target": 2000, "pool_target": 2250},
}

VALID_CATEGORIES = set(CATEGORY_TARGETS.keys())
VALID_DIFFICULTIES = {"easy", "medium", "hard"}
VALID_ROLES = {"system", "user", "assistant", "tool"}


def ensure_data_dirs() -> dict[str, Path]:
    paths = {
        "root": DATA_ROOT,
        "public": DATA_ROOT / "public",
        "generated": DATA_ROOT / "generated",
        "images": DATA_ROOT / "images",
        "accepted": DATA_ROOT / "accepted",
        "rejected": DATA_ROOT / "rejected",
        "review": DATA_ROOT / "review_required",
        "splits": DATA_ROOT / "splits",
    }
    for p in paths.values():
        p.mkdir(parents=True, exist_ok=True)
    return paths


def stable_hash(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8", errors="replace")).hexdigest()


def make_record(
    *,
    record_id: str,
    category: str,
    subcategory: str,
    difficulty: str,
    language: str,
    messages: list[dict[str, Any]],
    source_type: str,
    dataset_name: str,
    subset: str,
    revision: str,
    license_name: str,
    redistributable: bool,
    source_url: str,
    verified: bool,
    verification_method: str,
    problem_group_id: str | None = None,
    reasoning_mode: str = "balanced",
    tools: list[dict[str, Any]] | None = None,
    images: list[str] | None = None,
    extra_meta: dict[str, Any] | None = None,
) -> dict[str, Any]:
    if category not in VALID_CATEGORIES:
        raise ValueError(f"Unsupported category: {category}")
    if difficulty not in VALID_DIFFICULTIES:
        difficulty = "medium"
    clean_msgs: list[dict[str, Any]] = []
    for msg in messages:
        role = str(msg.get("role", "")).strip().lower()
        if role not in VALID_ROLES:
            raise ValueError(f"Unsupported role {role!r} in {record_id}")
        item: dict[str, Any] = {"role": role, "content": str(msg.get("content") or "")}
        if msg.get("tool_calls"):
            item["tool_calls"] = msg["tool_calls"]
        clean_msgs.append(item)
    group_id = problem_group_id or stable_hash(f"{dataset_name}:{subset}:{record_id}")[:16]
    rec: dict[str, Any] = {
        "id": record_id,
        "problem_group_id": group_id,
        "category": category,
        "subcategory": subcategory,
        "difficulty": difficulty,
        "language": language,
        "reasoning_mode": reasoning_mode,
        "messages": clean_msgs,
        "source": {
            "type": source_type,
            "dataset": dataset_name,
            "subset": subset,
            "revision": revision,
            "license": license_name,
            "redistributable": redistributable,
            "url": source_url,
        },
        "validation": {
            "verified": bool(verified),
            "method": verification_method,
        },
    }
    if tools:
        rec["tools"] = tools
    if images:
        rec["images"] = images
    if extra_meta:
        rec["metadata"] = extra_meta
    return rec


def write_jsonl(path: Path, records: list[dict[str, Any]]) -> int:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        for r in records:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    return len(records)


def read_jsonl(path: Path) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                records.append(json.loads(line))
    return records
