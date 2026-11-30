#!/usr/bin/env python3
"""Build an animated sticker pack (flipbook) from a folder of PNG frame sequences.

The app plays a flipbook by decoding its frames once and stepping through them at `fps`, so a pack
is just a manifest plus numbered PNGs. This tool only *packages* artwork you already have: it does
not download or bundle anything by itself.

Usage
-----
    python3 tools/flipbook_pack.py --source /path/to/frames --out retro-pack.zip
    python3 tools/flipbook_pack.py --source /path/to/frames --out pack.zip --limit 10 --size 288

`--source` is a directory whose direct children are sticker folders, each holding PNG frames
(`005kite_anim/…png`). Folders that only contain other folders are ignored.

Behaviour flags read from a folder name
---------------------------------------
    noloop        play once, then hold the last frame
    zoom.NNN      render at that scale (zoom.130 -> 1.30)
    noshadow      no effect (the shadow is baked into the artwork)
    norandom      no effect (variant selection is not used)
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import sys
import zipfile
from pathlib import Path

from PIL import Image

ANGLE_PHASE = re.compile(r"_ang(\d+)_ph(\d+)", re.IGNORECASE)
TRAILING_NUMBER = re.compile(r"(\d+)")
ZOOM = re.compile(r"zoom\.(\d+)", re.IGNORECASE)
LEADING_GROUP = re.compile(r"^[0-9]+(?:-[0-9]+)*(?:[a-z](?=[_-])[_-]?|[_-])?", re.IGNORECASE)


def natural_key(name: str):
    parts = TRAILING_NUMBER.split(name)
    return [int(p) if p.isdigit() else p.lower() for p in parts]


def frame_order(folder: Path) -> list[Path]:
    """Sort frames into playback order.

    Two naming schemes are supported: `name_ang07_ph02` (angle major, phase minor) and a plain
    trailing number. Anything else falls back to a natural sort.
    """
    frames = [p for p in folder.iterdir() if p.suffix.lower() == ".png" and p.stem != "thumb"]
    if not frames:
        return []
    with_groups = [f for f in frames if ANGLE_PHASE.search(f.stem)]
    if len(with_groups) == len(frames):
        def key(p: Path):
            match = ANGLE_PHASE.search(p.stem)
            return (int(match.group(1)), int(match.group(2)))
        return sorted(frames, key=key)
    return sorted(frames, key=lambda p: natural_key(p.stem))


def pretty_name(folder: str) -> str:
    name = LEADING_GROUP.sub("", folder)
    # A lone letter left over from "0-0-0-v_boxboy" style prefixes.
    name = re.sub(r"^[a-z][_-]", "", name, flags=re.IGNORECASE)
    name = name.replace("_", " ").replace("-", " ")
    name = re.sub(r"\b(anim|3d|noshadow|norandom|noloop|zoom)\b", "", name, flags=re.IGNORECASE)
    name = re.sub(r"\.\d+", "", name)
    name = re.sub(r"\s+", " ", name).strip()
    return name.title() if name else folder


def category_of(folder: str) -> str:
    group = folder.split("-")
    return "animated" if not group or not group[0].isdigit() else "animated"


def sticker_id(folder: str, used: set[str]) -> str:
    base = re.sub(r"[^a-z0-9]+", "_", folder.lower()).strip("_") or "sticker"
    candidate, index = base, 2
    while candidate in used:
        candidate = f"{base}_{index}"
        index += 1
    used.add(candidate)
    return candidate


def build(source: Path, out: Path, size: int, fps: int, limit: int | None, quiet: bool) -> None:
    folders = sorted([d for d in source.iterdir() if d.is_dir()])
    staging = out.parent / (out.stem + "-staging")
    if staging.exists():
        shutil.rmtree(staging)
    (staging / "frames").mkdir(parents=True)
    (staging / "thumbs").mkdir(parents=True)

    entries, used, skipped = [], set(), []
    for folder in folders:
        if limit is not None and len(entries) >= limit:
            break
        frames = frame_order(folder)
        if len(frames) < 2:
            skipped.append(folder.name)
            continue
        sid = sticker_id(folder.name, used)
        frame_dir = staging / "frames" / sid
        frame_dir.mkdir()
        paths = []
        for index, frame in enumerate(frames):
            with Image.open(frame) as image:
                rgba = image.convert("RGBA")
                if max(rgba.size) > size:
                    rgba.thumbnail((size, size), Image.LANCZOS)
                target = frame_dir / f"{index:03d}.png"
                rgba.save(target, "PNG", optimize=True)
            paths.append(str(target.relative_to(staging)).replace("\\", "/"))

        thumb_source = folder / "thumb.png"
        thumb = staging / "thumbs" / f"{sid}.png"
        if thumb_source.exists():
            with Image.open(thumb_source) as image:
                image.convert("RGBA").save(thumb, "PNG", optimize=True)
        else:
            shutil.copyfile(frame_dir / "000.png", thumb)

        zoom = ZOOM.search(folder.name)
        entries.append({
            "id": sid,
            "name": pretty_name(folder.name),
            "category": category_of(folder.name),
            "tags": [],
            "class": "color",
            "tintable": False,
            "svg": "",
            "thumb": str(thumb.relative_to(staging)).replace("\\", "/"),
            "frames": paths,
            "fps": fps,
            "loop": "noloop" not in folder.name.lower(),
            "scale": round(int(zoom.group(1)) / 100, 2) if zoom else 1.0,
        })
        if not quiet:
            print(f"  {sid:<42} {len(paths):>3} frames  loop={entries[-1]['loop']}")

    manifest = {
        "pack_version": 1,
        "name": out.stem,
        "coordinate_size": 512,
        "sources": [{"source_file_id": "flipbook", "source_file": source.name,
                     "sha256": "", "sticker_count": len(entries),
                     "unique_sticker_count": len(entries)}],
        "total_stickers": len(entries),
        "stickers": entries,
    }
    (staging / "manifest.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")

    file_count = sum(1 for _ in staging.rglob("*") if _.is_file())
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as archive:
        for file in sorted(staging.rglob("*")):
            if file.is_file():
                archive.write(file, file.relative_to(staging).as_posix())
    shutil.rmtree(staging)

    total_frames = sum(len(e["frames"]) for e in entries)
    megabytes = out.stat().st_size / (1024 * 1024)
    print(f"\n{len(entries)} stickers · {total_frames} frames · {file_count} files · {megabytes:.1f} MB")
    print(f"wrote {out}")
    if skipped:
        print(f"skipped {len(skipped)} folders without a usable sequence: {', '.join(skipped[:6])}"
              + (" …" if len(skipped) > 6 else ""))


def main() -> int:
    parser = argparse.ArgumentParser(description="Package PNG frame sequences as a flipbook pack.")
    parser.add_argument("--source", required=True, type=Path, help="folder of sticker folders")
    parser.add_argument("--out", required=True, type=Path, help="output .zip")
    parser.add_argument("--size", type=int, default=288, help="max frame edge in pixels (default 288)")
    parser.add_argument("--fps", type=int, default=12, help="playback rate (default 12)")
    parser.add_argument("--limit", type=int, default=None, help="only the first N stickers")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    if not args.source.is_dir():
        print(f"not a folder: {args.source}", file=sys.stderr)
        return 2
    build(args.source, args.out, args.size, args.fps, args.limit, args.quiet)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
