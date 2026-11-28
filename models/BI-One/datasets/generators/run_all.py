"""Run all deterministic original and programmatic BID dataset generators locally on CPU."""

from __future__ import annotations

import sys
from pathlib import Path

BID_DIR = Path(__file__).resolve().parents[1]
if str(BID_DIR) not in sys.path:
    sys.path.insert(0, str(BID_DIR))

from common import ensure_data_dirs, write_jsonl  # noqa: E402
from generators.bi_apps_gen import generate_bi_app_records  # noqa: E402
from generators.code_sandbox_gen import generate_code_records  # noqa: E402
from generators.math_sympy_gen import generate_math_science_records  # noqa: E402
from generators.multilingual_gen import generate_multilingual_records  # noqa: E402
from generators.reasoning_verified_gen import generate_reasoning_records  # noqa: E402
from generators.reliability_gen import generate_reliability_records  # noqa: E402
from generators.tool_calling_gen import generate_tool_calling_records  # noqa: E402
from generators.visual_synthetic_gen import generate_visual_records  # noqa: E402


def main() -> None:
    dirs = ensure_data_dirs()
    out_dir = dirs["generated"]
    img_dir = dirs["images"]

    batches = [
        ("reasoning_verified.jsonl", generate_reasoning_records(count=2200, seed=42)),
        ("math_sympy.jsonl", generate_math_science_records(count=1300, seed=42)),
        ("code_sandbox.jsonl", generate_code_records(count=1100, seed=42)),
        ("tool_calling.jsonl", generate_tool_calling_records(count=1600, seed=42)),
        ("bi_apps.jsonl", generate_bi_app_records(count=3150, seed=42)),
        ("multilingual_indic.jsonl", generate_multilingual_records(count=550, seed=42)),
        ("visual_synthetic.jsonl", generate_visual_records(count=1050, seed=42, img_dir=img_dir)),
        ("reliability_safety.jsonl", generate_reliability_records(count=2350, seed=42)),
    ]
    total = 0
    for filename, rows in batches:
        n = write_jsonl(out_dir / filename, rows)
        total += n
        print(f"Generated {n:5d} records -> {out_dir / filename}")
    print(f"Total original/programmatic BID records generated: {total}")


if __name__ == "__main__":
    main()
