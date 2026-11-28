"""Publish validated BI One 1.0 weights, GGUF variants, and permitted BID dataset assets to Hugging Face."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from typing import Any
from huggingface_hub import HfApi


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def resolve_namespace(api: HfApi, preferred_org: str) -> str:
    who = api.whoami()
    username = who["name"]
    orgs = [o["name"] for o in who.get("orgs", [])]
    if preferred_org in orgs:
        return preferred_org
    print(f"Namespace '{preferred_org}' not found in user orgs {orgs}; using personal namespace '{username}'.")
    return username


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--namespace", default="HaveAnIdea")
    parser.add_argument("--merged-dir", type=Path, required=True)
    parser.add_argument("--gguf-dir", type=Path, required=True)
    parser.add_argument("--dataset-file", type=Path, default=None)
    parser.add_argument("--model-card", type=Path, default=Path(__file__).with_name("model_card_template.md"))
    parser.add_argument("--out-json", type=Path, default=Path(__file__).resolve().parents[1] / "reports" / "published_release.json")
    args = parser.parse_args()

    api = HfApi()
    ns = resolve_namespace(api, args.namespace)

    hf_repo = f"{ns}/BI-One-1.0"
    gguf_repo = f"{ns}/BI-One-1.0-GGUF"
    ds_repo = f"{ns}/BI-Intelligence-Dataset"

    for repo_id, repo_type in [(hf_repo, "model"), (gguf_repo, "model")]:
        api.create_repo(repo_id=repo_id, repo_type=repo_type, exist_ok=True)

    # Upload merged HF model + card
    (args.merged_dir / "README.md").write_text(args.model_card.read_text(encoding="utf-8"), encoding="utf-8")
    hf_commit = api.upload_folder(
        folder_path=str(args.merged_dir),
        repo_id=hf_repo,
        repo_type="model",
        commit_message="Publish BI One 1.0 BF16 weights and tokenizer",
    )

    # Upload GGUF files + mmproj + model card
    (args.gguf_dir / "README.md").write_text(args.model_card.read_text(encoding="utf-8"), encoding="utf-8")
    gguf_commit = api.upload_folder(
        folder_path=str(args.gguf_dir),
        repo_id=gguf_repo,
        repo_type="model",
        allow_patterns=["*.gguf", "README.md", "export_manifest.json"],
        commit_message="Publish BI One 1.0 verified GGUF quantised variants",
    )

    gguf_info = api.model_info(gguf_repo, files_metadata=True)
    rev = gguf_info.sha
    published_files = []
    for fpath in sorted(args.gguf_dir.glob("*.gguf")):
        digest = sha256_file(fpath)
        published_files.append({
            "filename": fpath.name,
            "bytes": fpath.stat().st_size,
            "sha256": digest,
            "repo": gguf_repo,
            "revision": rev,
            "url": f"https://huggingface.co/{gguf_repo}/resolve/{rev}/{fpath.name}",
        })

    ds_rev = None
    if args.dataset_file and args.dataset_file.is_file():
        api.create_repo(repo_id=ds_repo, repo_type="dataset", exist_ok=True)
        api.upload_file(
            path_or_fileobj=str(args.dataset_file),
            path_in_repo="data/bid_v1_redistributable.jsonl",
            repo_id=ds_repo,
            repo_type="dataset",
            commit_message="Publish redistributable subset of BI Intelligence Dataset v1.0",
        )
        ds_rev = api.dataset_info(ds_repo).sha

    release = {
        "namespace": ns,
        "hf_model_repo": hf_repo,
        "hf_model_revision": api.model_info(hf_repo).sha,
        "gguf_repo": gguf_repo,
        "gguf_revision": rev,
        "dataset_repo": ds_repo if ds_rev else None,
        "dataset_revision": ds_rev,
        "artifacts": published_files,
        "hf_commit_url": str(hf_commit),
        "gguf_commit_url": str(gguf_commit),
    }
    args.out_json.parent.mkdir(parents=True, exist_ok=True)
    args.out_json.write_text(json.dumps(release, indent=2), encoding="utf-8")
    print(f"Published release manifest -> {args.out_json}")


if __name__ == "__main__":
    main()
