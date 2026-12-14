#!/usr/bin/env python3
"""
Generate an XPATCH01 binary delta patch and delta-manifest.json for Xcluice Play Smart Updates.
Pure Python stdlib — zero external dependencies.
"""

import argparse
import gzip
import hashlib
import io
import json
import os
import struct
import sys

MAGIC = b"XPATCH01"
OP_EOF = 0x00
OP_COPY = 0x01
OP_ADD = 0x02
OP_INSERT = 0x03


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def build_patch(old_data: bytes, new_data: bytes) -> bytes:
    old_len = len(old_data)
    new_len = len(new_data)

    win = 32
    if old_len <= 2 * 1024 * 1024:
        index_step = 8
        scan_step = 4
    elif old_len <= 10 * 1024 * 1024:
        index_step = 24
        scan_step = 8
    else:
        index_step = 48
        scan_step = 16

    index: dict[bytes, int] = {}
    for pos in range(0, max(0, old_len - win + 1), index_step):
        chunk = old_data[pos : pos + win]
        if chunk not in index:
            index[chunk] = pos

    out = io.BytesIO()
    out.write(MAGIC)
    out.write(struct.pack(">Q", new_len))

    def emit_insert(start: int, end: int) -> None:
        if end > start:
            length = end - start
            out.write(struct.pack(">BI", OP_INSERT, length))
            out.write(new_data[start:end])

    def emit_copy(old_pos: int, length: int) -> None:
        out.write(struct.pack(">BQI", OP_COPY, old_pos, length))

    i = 0
    lit_start = 0
    limit = new_len - win

    while i <= limit:
        old_pos = index.get(new_data[i : i + win])
        if old_pos is not None:
            m_new = i
            m_old = old_pos
            while m_new > lit_start and m_old > 0 and new_data[m_new - 1] == old_data[m_old - 1]:
                m_new -= 1
                m_old -= 1

            m_end_new = i + win
            m_end_old = old_pos + win
            while m_end_new < new_len and m_end_old < old_len and new_data[m_end_new] == old_data[m_end_old]:
                m_end_new += 1
                m_end_old += 1

            match_len = m_end_new - m_new
            if match_len >= 24:
                emit_insert(lit_start, m_new)
                emit_copy(m_old, match_len)
                i = m_end_new
                lit_start = i
                continue
        i += scan_step

    emit_insert(lit_start, new_len)
    out.write(struct.pack(">B", OP_EOF))

    return gzip.compress(out.getvalue(), compresslevel=9)


def apply_patch(old_data: bytes, patch_gz: bytes) -> bytes:
    raw = gzip.decompress(patch_gz)
    stream = io.BytesIO(raw)
    magic = stream.read(8)
    if magic != MAGIC:
        raise ValueError(f"Invalid patch magic: {magic!r}")
    (expected_size,) = struct.unpack(">Q", stream.read(8))
    out = bytearray()

    while True:
        op_b = stream.read(1)
        if not op_b:
            raise ValueError("Unexpected EOF in patch stream")
        op = op_b[0]
        if op == OP_EOF:
            break
        elif op == OP_COPY:
            old_pos, length = struct.unpack(">QI", stream.read(12))
            out.extend(old_data[old_pos : old_pos + length])
        elif op == OP_ADD:
            old_pos, length = struct.unpack(">QI", stream.read(12))
            diffs = stream.read(length)
            old_slice = old_data[old_pos : old_pos + length]
            out.extend((old_slice[k] + diffs[k]) & 0xFF for k in range(length))
        elif op == OP_INSERT:
            (length,) = struct.unpack(">I", stream.read(4))
            out.extend(stream.read(length))
        else:
            raise ValueError(f"Unknown opcode: {op}")

    if len(out) != expected_size:
        raise ValueError(f"Size mismatch: expected {expected_size}, got {len(out)}")
    return bytes(out)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--old", required=True)
    ap.add_argument("--old-tag", default="")
    ap.add_argument("--new", required=True)
    ap.add_argument("--new-tag", required=True)
    ap.add_argument("--patch-out", required=True)
    ap.add_argument("--manifest-out", required=True)
    args = ap.parse_args()

    if not os.path.isfile(args.old) or not os.path.isfile(args.new):
        print("Skipping delta patch: old or new APK missing", file=sys.stderr)
        return 1

    old_data = open(args.old, "rb").read()
    new_data = open(args.new, "rb").read()

    old_sha = sha256_bytes(old_data)
    new_sha = sha256_bytes(new_data)

    patch_gz = build_patch(old_data, new_data)

    reconstructed = apply_patch(old_data, patch_gz)
    if sha256_bytes(reconstructed) != new_sha:
        print("ERROR: Delta patch self-verification SHA-256 mismatch!", file=sys.stderr)
        return 2

    with open(args.patch_out, "wb") as f:
        f.write(patch_gz)

    patch_name = os.path.basename(args.patch_out)
    patch_sha = sha256_bytes(patch_gz)
    savings_pct = round((1.0 - (len(patch_gz) / max(1, len(new_data)))) * 100.0, 1)

    manifest = {
        "format": "XPATCH01",
        "versionTag": args.new_tag,
        "toSha256": new_sha,
        "fullSize": len(new_data),
        "patches": [
            {
                "fromTag": args.old_tag,
                "fromSha256": old_sha,
                "patchFile": patch_name,
                "patchSize": len(patch_gz),
                "patchSha256": patch_sha,
            }
        ],
    }

    with open(args.manifest_out, "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2)

    print(
        f"Smart Update patch verified: {len(new_data)} B -> {len(patch_gz)} B "
        f"({savings_pct}% saved), sha256={new_sha[:12]}..."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
