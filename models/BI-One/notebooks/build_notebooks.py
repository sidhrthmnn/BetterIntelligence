"""Generate reproducible Google Colab Jupyter Notebooks for BI One 1.0."""

from __future__ import annotations

from pathlib import Path
import nbformat as nbf

OUT_DIR = Path(__file__).resolve().parent


def make_nb(title: str, cells: list[tuple[str, str]], filename: str) -> None:
    nb = nbf.v4.new_notebook()
    nb.cells = [nbf.v4.new_markdown_cell(f"# {title}")]
    for ctype, text in cells:
        if ctype == "md":
            nb.cells.append(nbf.v4.new_markdown_cell(text))
        else:
            nb.cells.append(nbf.v4.new_code_cell(text.strip()))
    nb.metadata["accelerator"] = "GPU"
    nb.metadata["colab"] = {"provenance": [], "gpuType": "L4"}
    out = OUT_DIR / filename
    nbf.write(nb, str(out))
    print(f"Wrote {out}")


COMMON_SETUP = """
from google.colab import drive
drive.mount('/content/drive')

import os, subprocess
!nvidia-smi
if not os.path.exists('/content/BetterIntelligence'):
    !git clone https://github.com/sidhrthmnn/BetterIntelligence.git /content/BetterIntelligence
else:
    !git -C /content/BetterIntelligence pull --ff-only
"""

EXTRACT_DATA_BUNDLE = """
import sys, tarfile
from pathlib import Path
data_dir = Path('/content/drive/MyDrive/BI-One/data')
bundle = Path('/content/drive/MyDrive/BI-One/bid_v1_drive_upload.tar.gz')
if not (data_dir / 'splits' / 'train.jsonl').is_file():
    if not bundle.is_file():
        raise FileNotFoundError(f'Missing {bundle}; upload bid_v1_drive_upload.tar.gz to Google Drive first.')
    data_dir.mkdir(parents=True, exist_ok=True)
    with tarfile.open(bundle, 'r:gz') as tf:
        if sys.version_info >= (3, 12):
            tf.extractall(data_dir, filter='data')
        else:
            tf.extractall(data_dir)
    print('Extracted BID dataset bundle ->', data_dir)
else:
    print('BID dataset already prepared at', data_dir)
"""


def main() -> None:
    make_nb(
        "BI One 1.0 — 01. Foundation Candidate Benchmark (Qwen3.5-4B vs Gemma 4 E4B)",
        [
            ("md", "Benchmarks pinned `Qwen/Qwen3.5-4B` (`851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a`) vs `google/gemma-4-E4B-it` (`4ecc2ba63bcac23ba4a767fc87025b1450f84c9c`) on the same GPU runtime."),
            ("code", COMMON_SETUP),
            ("code", "!pip install -q -U transformers accelerate bitsandbytes peft datasets sympy jsonschema pyyaml"),
            ("code", """
import sys
sys.path.insert(0, '/content/BetterIntelligence/models/BI-One')
from evaluation.benchmark_suite import evaluate_hf_model, PUBLIC_BENCHMARK_PROBES, BI_PROBES
import json
from pathlib import Path

probes = PUBLIC_BENCHMARK_PROBES + BI_PROBES
qwen_res = evaluate_hf_model('Qwen/Qwen3.5-4B', '851bf6e806efd8d0a36b00ddf55e13ccb7b8cd0a', None, probes)
gemma_res = evaluate_hf_model('google/gemma-4-E4B-it', '4ecc2ba63bcac23ba4a767fc87025b1450f84c9c', None, probes)
out_path = Path('/content/drive/MyDrive/BI-One/reports/foundation_colab_benchmark.json')
out_path.parent.mkdir(parents=True, exist_ok=True)
out_path.write_text(json.dumps({'qwen3_5_4b': qwen_res, 'gemma4_e4b': gemma_res}, indent=2))
print('Qwen3.5-4B:', qwen_res['passed'], '/', qwen_res['total'], 'VRAM GB:', qwen_res['peak_vram_gb'], 'tok/s:', qwen_res['mean_tok_per_s'])
print('Gemma4-E4B:', gemma_res['passed'], '/', gemma_res['total'], 'VRAM GB:', gemma_res['peak_vram_gb'], 'tok/s:', gemma_res['mean_tok_per_s'])
"""),
        ],
        "01_foundation_benchmark_colab.ipynb",
    )

    make_nb(
        "BI One 1.0 — 02. Pilot Training on NVIDIA L4",
        [
            ("md", "Runs a bounded 150-step pilot QLoRA run on L4 to measure loss curve, VRAM, tok/s, and Colab compute-unit burn rate before full training."),
            ("code", COMMON_SETUP),
            ("code", EXTRACT_DATA_BUNDLE),
            ("code", "!pip install -q -U transformers accelerate bitsandbytes peft trl datasets pyyaml"),
            ("code", "!python3 /content/BetterIntelligence/models/BI-One/training/train_sft.py --config /content/BetterIntelligence/models/BI-One/configs/pilot_l4.yaml"),
        ],
        "02_pilot_training_l4.ipynb",
    )

    make_nb(
        "BI One 1.0 — 03. Full SFT & Multimodal Training (L4 / A100)",
        [
            ("md", "Executes full BI One 1.0 SFT over 25,000 BID examples with automatic Google Drive checkpoint recovery, followed by the multimodal vision+text stage."),
            ("code", COMMON_SETUP),
            ("code", EXTRACT_DATA_BUNDLE),
            ("code", "!pip install -q -U transformers accelerate bitsandbytes peft trl datasets pillow pyyaml"),
            ("code", "!python3 /content/BetterIntelligence/models/BI-One/training/train_sft.py --config /content/BetterIntelligence/models/BI-One/configs/full_sft_l4.yaml --resume-from-checkpoint auto"),
            ("code", "!python3 /content/BetterIntelligence/models/BI-One/training/train_sft.py --config /content/BetterIntelligence/models/BI-One/configs/multimodal_sft_a100.yaml --resume-from-checkpoint auto"),
        ],
        "03_full_sft_training_l4_a100.ipynb",
    )

    make_nb(
        "BI One 1.0 — 04. Merge, Implied Imatrix, Quantise & Verify GGUF",
        [
            ("md", "Merges final BI One 1.0 adapter into BF16, builds `llama.cpp`, generates calibration `imatrix`, exports `Q3_K_M`, `Q4_K_S`, `Q4_K_M`, `Q5_K_M`, `Q8_0` + `mmproj`, and verifies inference on every GGUF."),
            ("code", COMMON_SETUP),
            ("code", """
!pip install -q -U transformers peft accelerate huggingface_hub
!git clone --depth 1 --branch v0.8.0 https://github.com/ggml-org/llama.cpp.git /content/llama.cpp
!cmake -B /content/llama.cpp/build -S /content/llama.cpp -DGGML_CUDA=ON
!cmake --build /content/llama.cpp/build --config Release -j4 --target llama-quantize llama-imatrix llama-cli
"""),
            ("code", """
!python3 /content/BetterIntelligence/models/BI-One/quantisation/export_gguf.py \\
  --adapter-dir /content/drive/MyDrive/BI-One/checkpoints/multimodal_sft/final_adapter \\
  --merged-dir /content/drive/MyDrive/BI-One/artifacts/BI-One-1.0-HF \\
  --gguf-dir /content/drive/MyDrive/BI-One/artifacts/BI-One-1.0-GGUF \\
  --llama-cpp-dir /content/llama.cpp \\
  --calib-file /content/drive/MyDrive/BI-One/data/splits/imatrix_calibration.txt
"""),
        ],
        "04_export_quantise_gguf.ipynb",
    )

    make_nb(
        "BI One 1.0 — 05. Comprehensive Evaluation, Release Gate & Hugging Face Publish",
        [
            ("md", "Compares foundation vs trained BI One 1.0 (HF + GGUF variants), checks the automated release gate, and publishes verified artifacts + SHA-256 checksums to Hugging Face."),
            ("code", COMMON_SETUP),
            ("code", "!pip install -q -U transformers accelerate bitsandbytes peft huggingface_hub sympy jsonschema"),
            ("code", """
!python3 /content/BetterIntelligence/models/BI-One/evaluation/benchmark_suite.py \\
  --adapter-dir /content/drive/MyDrive/BI-One/checkpoints/multimodal_sft/final_adapter \\
  --output /content/drive/MyDrive/BI-One/reports/final_eval_report.json
"""),
            ("code", """
from huggingface_hub import login
import os
if os.environ.get('HF_TOKEN'):
    login(token=os.environ['HF_TOKEN'])
else:
    login()
!python3 /content/BetterIntelligence/models/BI-One/publishing/publish_hf.py \\
  --namespace HaveAnIdea \\
  --merged-dir /content/drive/MyDrive/BI-One/artifacts/BI-One-1.0-HF \\
  --gguf-dir /content/drive/MyDrive/BI-One/artifacts/BI-One-1.0-GGUF \\
  --dataset-file /content/drive/MyDrive/BI-One/data/splits/train_redistributable.jsonl
"""),
        ],
        "05_full_evaluation_and_publish.ipynb",
    )


if __name__ == "__main__":
    main()
