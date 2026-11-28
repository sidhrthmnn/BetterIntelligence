"""Chunked file upload/download helper for Google Colab CLI sessions with SHA-256 verification."""

from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile
import time

from colab_cli.auth import AuthProvider
from colab_cli.common import state
from colab_cli.contents import ContentsClient


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1024 * 1024):
            h.update(chunk)
    return h.hexdigest()


def run_remote_py(session: str, code: str) -> str:
    with tempfile.NamedTemporaryFile("w", suffix=".py", delete=False, encoding="utf-8") as tf:
        tf.write(code)
        tmp_path = tf.name
    try:
        res = subprocess.run(
            ["colab", "--auth=oauth2", "exec", "--timeout", "0", "-s", session, "-f", tmp_path],
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode != 0:
            raise RuntimeError(f"Remote exec failed ({res.returncode}):\nSTDOUT:\n{res.stdout}\nSTDERR:\n{res.stderr}")
        return res.stdout
    finally:
        Path(tmp_path).unlink(missing_ok=True)


def get_contents_client(session: str) -> ContentsClient:
    state.auth_provider = AuthProvider.OAUTH2
    name = state.resolve_session(session)
    sess = state.get_session(name)
    if sess is None:
        raise RuntimeError(f"Colab session {session!r} not found.")
    return ContentsClient(sess)


def to_contents_path(remote_path: str) -> str:
    return remote_path.strip("/")


def upload_chunked(session: str, local_path: Path, remote_path: str, chunk_mb: int) -> None:
    if not local_path.is_file():
        raise FileNotFoundError(local_path)
    expected_sha = sha256_file(local_path)
    total_size = local_path.stat().st_size
    chunk_bytes = chunk_mb * 1024 * 1024
    remote_abs = remote_path if remote_path.startswith("/") else f"/content/{remote_path}"
    remote_dir = str(Path(remote_abs).parent).replace("\\", "/")
    chunk_dir = "/content/_upload_chunks"

    run_remote_py(
        session,
        f"import os, shutil\nshutil.rmtree({chunk_dir!r}, ignore_errors=True)\nos.makedirs({chunk_dir!r}, exist_ok=True)\nos.makedirs({remote_dir!r}, exist_ok=True)\nprint('CHUNK_DIR_READY')\n",
    )

    chunk_names: list[str] = []
    with tempfile.TemporaryDirectory(prefix="colab_up_") as tmpdir, local_path.open("rb") as f:
        idx = 0
        while True:
            buf = f.read(chunk_bytes)
            if not buf:
                break
            part_name = f"part_{idx:05d}"
            local_part = Path(tmpdir) / part_name
            local_part.write_bytes(buf)
            remote_part = to_contents_path(f"{chunk_dir}/{part_name}")
            for attempt in range(1, 4):
                try:
                    contents = get_contents_client(session)
                    contents.upload(str(local_part), remote_part)
                    break
                except Exception as exc:
                    if attempt == 3:
                        raise RuntimeError(f"Chunk {part_name} upload failed after 3 attempts: {exc}") from exc
                    time.sleep(2 * attempt)
            chunk_names.append(part_name)
            print(f"Uploaded {part_name} ({len(buf) / 1048576:.2f} MB)", flush=True)
            idx += 1

    merge_code = f"""
import hashlib, shutil
from pathlib import Path

chunk_dir = Path({chunk_dir!r})
out_path = Path({remote_abs!r})
out_path.parent.mkdir(parents=True, exist_ok=True)
parts = {chunk_names!r}
h = hashlib.sha256()
total = 0
with out_path.open("wb") as out:
    for name in parts:
        p = chunk_dir / name
        data = p.read_bytes()
        out.write(data)
        h.update(data)
        total += len(data)
shutil.rmtree(chunk_dir, ignore_errors=True)
actual_sha = h.hexdigest()
print(f"REMOTE_MERGED bytes={{total}} sha256={{actual_sha}}")
assert total == {total_size}, f"Size mismatch: {{total}} != {total_size}"
assert actual_sha == {expected_sha!r}, f"SHA mismatch: {{actual_sha}} != {expected_sha!r}"
"""
    print(run_remote_py(session, merge_code).strip(), flush=True)


def download_chunked(session: str, remote_path: str, local_path: Path, chunk_mb: int) -> None:
    remote_abs = remote_path if remote_path.startswith("/") else f"/content/{remote_path}"
    chunk_dir = "/content/_dl_chunks"
    chunk_bytes = chunk_mb * 1024 * 1024

    split_code = f"""
import hashlib, json, shutil
from pathlib import Path

src = Path({remote_abs!r})
if not src.is_file():
    raise FileNotFoundError(str(src))
chunk_dir = Path({chunk_dir!r})
shutil.rmtree(chunk_dir, ignore_errors=True)
chunk_dir.mkdir(parents=True, exist_ok=True)
h = hashlib.sha256()
parts = []
total = 0
with src.open("rb") as f:
    idx = 0
    while True:
        buf = f.read({chunk_bytes})
        if not buf:
            break
        name = f"dl_part_{{idx:05d}}"
        (chunk_dir / name).write_bytes(buf)
        h.update(buf)
        parts.append({{"name": name, "bytes": len(buf)}})
        total += len(buf)
        idx += 1
meta = {{"bytes": total, "sha256": h.hexdigest(), "parts": parts}}
(chunk_dir / "meta.json").write_text(json.dumps(meta))
print("SPLIT_META:" + json.dumps(meta))
"""
    out = run_remote_py(session, split_code)
    meta = None
    for line in out.splitlines():
        if line.startswith("SPLIT_META:"):
            import json

            meta = json.loads(line.split("SPLIT_META:", 1)[1])
            break
    if not meta:
        raise RuntimeError(f"Failed to parse split metadata from output:\n{out}")

    local_path.parent.mkdir(parents=True, exist_ok=True)
    local_chunk_dir = local_path.parent / f".{local_path.name}_chunks"
    local_chunk_dir.mkdir(parents=True, exist_ok=True)

    for p in meta["parts"]:
        name = p["name"]
        expected_bytes = int(p["bytes"])
        local_part = local_chunk_dir / name
        if local_part.is_file() and local_part.stat().st_size == expected_bytes:
            print(f"Cached {name} ({expected_bytes / 1048576:.2f} MB)", flush=True)
            continue
        remote_part = to_contents_path(f"{chunk_dir}/{name}")
        for attempt in range(1, 4):
            try:
                contents = get_contents_client(session)
                contents.download(remote_part, str(local_part))
                if local_part.stat().st_size != expected_bytes:
                    raise RuntimeError(f"Size mismatch {local_part.stat().st_size} != {expected_bytes}")
                break
            except Exception as exc:
                if attempt == 3:
                    raise RuntimeError(f"Download {name} failed after 3 attempts: {exc}") from exc
                time.sleep(2 * attempt)
        print(f"Downloaded {name} ({expected_bytes / 1048576:.2f} MB)", flush=True)

    h = hashlib.sha256()
    with local_path.open("wb") as out_f:
        for p in meta["parts"]:
            data = (local_chunk_dir / p["name"]).read_bytes()
            out_f.write(data)
            h.update(data)
    actual_sha = h.hexdigest()
    if actual_sha != meta["sha256"] or local_path.stat().st_size != meta["bytes"]:
        raise RuntimeError(f"Local SHA/size mismatch: sha={actual_sha} vs {meta['sha256']}")

    for p in meta["parts"]:
        (local_chunk_dir / p["name"]).unlink(missing_ok=True)
    local_chunk_dir.rmdir()
    run_remote_py(session, f"import shutil\nshutil.rmtree({chunk_dir!r}, ignore_errors=True)\nprint('REMOTE_CHUNKS_CLEANED')\n")
    print(f"DOWNLOAD_VERIFIED path={local_path} bytes={meta['bytes']} sha256={actual_sha}", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="cmd", required=True)

    up = sub.add_parser("upload-chunked")
    up.add_argument("--session", required=True)
    up.add_argument("--local", type=Path, required=True)
    up.add_argument("--remote", required=True)
    up.add_argument("--chunk-mb", type=int, default=16)

    dl = sub.add_parser("download-chunked")
    dl.add_argument("--session", required=True)
    dl.add_argument("--remote", required=True)
    dl.add_argument("--local", type=Path, required=True)
    dl.add_argument("--chunk-mb", type=int, default=32)

    args = parser.parse_args()
    if args.cmd == "upload-chunked":
        upload_chunked(args.session, args.local, args.remote, args.chunk_mb)
    else:
        download_chunked(args.session, args.remote, args.local, args.chunk_mb)


if __name__ == "__main__":
    main()
