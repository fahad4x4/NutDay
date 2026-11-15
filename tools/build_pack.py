#!/usr/bin/env python3
"""Normalize, classify, animate and package every extracted sticker.

Reads tools/work/<source>/clusters.json + tools/metadata.json and writes stickerpack/.
The pack is deliberately excluded from git: it contains licensed artwork.
"""
from __future__ import annotations

import hashlib
import json
import math
import re
import shutil
from collections import Counter, defaultdict
from pathlib import Path

import cairosvg
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from skimage.measure import approximate_polygon
from skimage.morphology import skeletonize
from svgelements import Matrix, Path as SvgPath

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "tools" / "work"
SOURCE_DIR = ROOT / "shutterstock"
PACK = ROOT / "stickerpack"
METADATA = json.loads((ROOT / "tools" / "metadata.json").read_text())
SIZE = 512.0
PADDING = 0.04
SVG_NS = "http://www.w3.org/2000/svg"
REVEAL_CLASS = "reveal"

CATEGORY_ORDER = [
    "faces", "reactions", "lettering", "objects", "nature", "food_drink",
    "decor", "characters", "symbols", "misc",
]


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def color_hex(value: str | None) -> str | None:
    if not value:
        return None
    value = value.strip().lower()
    if value.startswith("#"):
        return value
    if value.startswith("rgb("):
        parts = re.findall(r"\d+", value)
        if len(parts) >= 3:
            return "#{:02x}{:02x}{:02x}".format(*(int(p) for p in parts[:3]))
    return value


def rgb(value: str | None) -> tuple[int, int, int] | None:
    value = color_hex(value)
    if not value or not value.startswith("#"):
        return None
    if len(value) == 4:
        value = "#" + "".join(c * 2 for c in value[1:])
    if len(value) != 7:
        return None
    try:
        return tuple(int(value[i:i + 2], 16) for i in (1, 3, 5))
    except ValueError:
        return None


def is_near_white(value: str | None) -> bool:
    c = rgb(value)
    return c is not None and min(c) >= 235


def is_colored(value: str | None) -> bool:
    c = rgb(value)
    if c is None:
        return False
    return max(c) - min(c) > 18 and min(c) < 225


def is_near_black(value: str | None) -> bool:
    c = rgb(value)
    return c is not None and max(c) <= 45


def round_numbers(data: str) -> str:
    def repl(match: re.Match[str]) -> str:
        number = float(match.group(0))
        if abs(number - round(number)) < 0.005:
            return str(int(round(number)))
        return f"{number:.2f}".rstrip("0").rstrip(".")

    return re.sub(r"-?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?", repl, data)


def normalize_cluster(cluster: dict) -> tuple[list[dict], tuple[float, float, float, float]]:
    x0, y0, x1, y1 = cluster["bbox"]
    width, height = max(1e-6, x1 - x0), max(1e-6, y1 - y0)
    inner = SIZE * (1 - 2 * PADDING)
    scale = inner / max(width, height)
    offset_x = (SIZE - width * scale) / 2 - x0 * scale
    offset_y = (SIZE - height * scale) / 2 - y0 * scale
    matrix = Matrix(scale, 0, 0, scale, offset_x, offset_y)
    groups = []
    for group in cluster["paths"]:
        try:
            parsed = SvgPath(group["d"]) * matrix
            d = round_numbers(parsed.d())
        except Exception:
            continue
        if not d:
            continue
        groups.append({
            "d": d,
            "fill": color_hex(group.get("fill")),
            "fill_rule": group.get("fill_rule", "nonzero"),
            "stroke": color_hex(group.get("stroke")),
            "stroke_width": float(group.get("stroke_width") or 0) * scale,
        })
    nx0 = offset_x + x0 * scale
    ny0 = offset_y + y0 * scale
    nx1 = offset_x + x1 * scale
    ny1 = offset_y + y1 * scale
    return groups, (nx0, ny0, nx1, ny1)


def classify(groups: list[dict]) -> tuple[str, bool, bool]:
    colors = []
    has_white_fill = False
    all_strokes = True
    for group in groups:
        if group.get("fill"):
            colors.append(group["fill"])
            if is_near_white(group["fill"]):
                has_white_fill = True
            all_strokes = False
        if group.get("stroke"):
            colors.append(group["stroke"])
            if group.get("fill"):
                all_strokes = False
        else:
            all_strokes = False
    colored = any(is_colored(c) for c in colors)
    if colored:
        return "color", False, has_white_fill
    if all_strokes:
        return "stroke", True, has_white_fill
    tintable = not has_white_fill and all(
        (not c) or is_near_white(c) or is_near_black(c) for c in colors
    )
    return "outline-fill", tintable, has_white_fill


def make_svg(groups: list[dict], reveal_d: str | None = None) -> str:
    parts = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<svg xmlns="{SVG_NS}" width="512" height="512" viewBox="0 0 512 512">',
    ]
    for group in groups:
        attrs = [f'd="{group["d"]}"']
        if group.get("fill"):
            attrs.append(f'fill="{group["fill"]}"')
            attrs.append(f'fill-rule="{group.get("fill_rule", "nonzero")}"')
        else:
            attrs.append('fill="none"')
        if group.get("stroke"):
            attrs.append(f'stroke="{group["stroke"]}"')
            attrs.append(f'stroke-width="{group.get("stroke_width", 1):.2f}"')
            attrs.append('stroke-linecap="round"')
            attrs.append('stroke-linejoin="round"')
        parts.append(f'  <path {" ".join(attrs)}/>')
    if reveal_d:
        parts.append(
            f'  <path id="{REVEAL_CLASS}" class="{REVEAL_CLASS}" d="{reveal_d}" '
            'fill="none" stroke="none"/>'
        )
    parts.append("</svg>")
    return "\n".join(parts)


def render_mask(svg_text: str) -> np.ndarray:
    png = cairosvg.svg2png(bytestring=svg_text.encode(), output_width=512, output_height=512)
    from io import BytesIO
    image = Image.open(BytesIO(png)).convert("RGBA")
    alpha = np.asarray(image.getchannel("A"))
    return alpha > 16


def trace_skeleton(skeleton: np.ndarray) -> list[list[tuple[int, int]]]:
    pixels = set(map(tuple, np.argwhere(skeleton)))
    neighbours: dict[tuple[int, int], list[tuple[int, int]]] = {}
    for (r, c) in pixels:
        candidates = []
        for dr, dc in (
            (-1, 0), (1, 0), (0, -1), (0, 1),
            (-1, -1), (-1, 1), (1, -1), (1, 1),
        ):
            q = (r + dr, c + dc)
            if q not in pixels:
                continue
            if dr != 0 and dc != 0:
                # Avoid triangular shortcuts around an orthogonal connection.
                if (r + dr, c) in pixels or (r, c + dc) in pixels:
                    continue
            candidates.append(q)
        neighbours[(r, c)] = candidates

    visited: set[tuple[tuple[int, int], tuple[int, int]]] = set()

    def edge(a, b):
        return (a, b) if a <= b else (b, a)

    paths: list[list[tuple[int, int]]] = []

    def walk(start: tuple[int, int], second: tuple[int, int]):
        path = [start, second]
        visited.add(edge(start, second))
        prev, current = start, second
        while True:
            candidates = [n for n in neighbours.get(current, []) if n != prev]
            if len(neighbours.get(current, [])) != 2 or not candidates:
                break
            nxt = candidates[0]
            e = edge(current, nxt)
            if e in visited:
                break
            visited.add(e)
            path.append(nxt)
            prev, current = current, nxt
            if current == start:
                break
        return path

    starts = [p for p in pixels if len(neighbours.get(p, [])) != 2]
    for start in starts:
        for second in neighbours.get(start, []):
            if edge(start, second) not in visited:
                path = walk(start, second)
                if len(path) >= 3:
                    paths.append(path)
    # Closed loops with no endpoint.
    for start in pixels:
        for second in neighbours.get(start, []):
            if edge(start, second) not in visited:
                path = walk(start, second)
                if len(path) >= 3:
                    paths.append(path)
    return paths


def polyline_d(paths: list[list[tuple[int, int]]]) -> tuple[str, float]:
    parts = []
    total = 0.0
    for path in paths:
        if len(path) < 2:
            continue
        points = approximate_polygon(np.array([[r, c] for r, c in path], dtype=float), tolerance=1.1)
        if len(points) < 2:
            continue
        xy = [(round(float(c), 2), round(float(r), 2)) for r, c in points]
        for (x0, y0), (x1, y1) in zip(xy, xy[1:]):
            total += math.hypot(x1 - x0, y1 - y0)
        d = f"M {xy[0][0]},{xy[0][1]}"
        for x, y in xy[1:]:
            d += f" L {x},{y}"
        parts.append(d)
    return " ".join(parts), total


def reveal_for(svg_text: str, groups: list[dict]) -> dict:
    mask = render_mask(svg_text)
    if not mask.any():
        return {"mode": "wipe", "d": None, "width": 0, "length": 0.0}
    skeleton = skeletonize(mask)
    paths = trace_skeleton(skeleton)
    d, length = polyline_d(paths)
    if not d:
        return {"mode": "wipe", "d": None, "width": 0, "length": 0.0}
    # Find the smallest round brush that masks almost all artwork pixels.
    width = None
    for candidate in range(3, 129):
        canvas = Image.new("L", (512, 512), 0)
        draw = ImageDraw.Draw(canvas)
        radius = candidate / 2
        for path in paths:
            points = [(c, r) for r, c in path]
            if len(points) >= 2:
                draw.line(points, fill=255, width=candidate, joint="curve")
                for x, y in (points[0], points[-1]):
                    draw.ellipse([x - radius, y - radius, x + radius, y + radius], fill=255)
            elif points:
                x, y = points[0]
                draw.ellipse([x - radius, y - radius, x + radius, y + radius], fill=255)
        painted = np.asarray(canvas) > 127
        coverage = float((painted & mask).sum()) / max(1, int(mask.sum()))
        if coverage >= 0.94:
            width = candidate
            break
    if width is None:
        return {"mode": "wipe", "d": None, "width": 0, "length": length}
    return {"mode": "mask", "d": d, "width": width, "length": round(length, 2)}


def dhash(image: Image.Image) -> int:
    gray = image.convert("L").resize((17, 16), Image.Resampling.LANCZOS)
    data = np.asarray(gray, dtype=np.int16)
    bits = (data[:, 1:] > data[:, :-1]).flatten()
    value = 0
    for bit in bits:
        value = (value << 1) | int(bit)
    return value


def hamming(a: int, b: int) -> int:
    return (a ^ b).bit_count()


def source_metadata(source_id: str, count: int) -> list[dict]:
    if source_id in METADATA:
        entries = METADATA[source_id]
        if len(entries) != count:
            raise SystemExit(f"{source_id}: metadata has {len(entries)} entries, clusters={count}")
        return entries
    if source_id == "2616865291":
        return [
            {
                "id": f"mustache_{i + 1:02d}",
                "name": f"Mustache {i + 1:02d}",
                "category": "faces",
                "tags": ["mustache", "facial_hair", "face", "retro"],
            }
            for i in range(count)
        ]
    if source_id == "2712261637":
        return [
            {
                "id": f"burst_{i + 1:02d}",
                "name": f"Burst {i + 1:02d}",
                "category": "decor",
                "tags": ["burst", "rays", "celebration", "emphasis"],
            }
            for i in range(count)
        ]
    raise SystemExit(f"No metadata for source {source_id} with {count} clusters")


def make_contact_sheet(category: str, thumbs: list[tuple[str, Path]], out: Path) -> None:
    cols = 5
    tile_w, tile_h = 240, 270
    rows = max(1, math.ceil(len(thumbs) / cols))
    sheet = Image.new("RGB", (cols * tile_w, rows * tile_h), "white")
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 15)
    except Exception:
        font = ImageFont.load_default()
    for i, (name, thumb) in enumerate(thumbs):
        x = (i % cols) * tile_w
        y = (i // cols) * tile_h
        image = Image.open(thumb).convert("RGB").resize((220, 220), Image.Resampling.LANCZOS)
        sheet.paste(image, (x + 10, y + 8))
        draw.rectangle([x + 8, y + 6, x + 232, y + 230], outline=(210, 210, 210))
        draw.text((x + 12, y + 238), name[:30], fill=(25, 25, 25), font=font)
    sheet.save(out)


def main() -> int:
    if PACK.exists():
        shutil.rmtree(PACK)
    PACK.mkdir(parents=True)
    for category in CATEGORY_ORDER:
        (PACK / category).mkdir(parents=True, exist_ok=True)
    (PACK / "previews" / "thumbs").mkdir(parents=True, exist_ok=True)

    stickers = []
    source_rows = []
    for source_dir in sorted(p for p in WORK.iterdir() if p.is_dir()):
        source_id = source_dir.name
        clusters_file = source_dir / "clusters.json"
        if not clusters_file.exists():
            continue
        data = json.loads(clusters_file.read_text())
        clusters = data["clusters"]
        metas = source_metadata(source_id, len(clusters))
        source_eps = SOURCE_DIR / f"shutterstock_{source_id}.eps"
        source_rows.append({
            "source_file_id": source_id,
            "source_file": source_eps.name,
            "sha256": sha256(source_eps),
            "sticker_count": len(clusters),
            "conversion_route": data.get("route", "pymupdf"),
        })
        print(f"Packaging {source_id}: {len(clusters)} stickers")
        for cluster, meta in zip(clusters, metas):
            groups, normalized_bbox = normalize_cluster(cluster)
            if not groups:
                print(f"  skipping empty cluster {cluster['index'] + 1}")
                continue
            klass, tintable, _has_white = classify(groups)
            if tintable:
                for group in groups:
                    if group.get("fill") and is_near_black(group["fill"]):
                        group["fill"] = "#000000"
            svg_text = make_svg(groups)
            reveal = {"mode": "none", "d": None, "width": 0, "length": 0.0}
            if klass == "outline-fill":
                reveal = reveal_for(svg_text, groups)
            if klass == "stroke":
                total_length = 0.0
                for group in groups:
                    try:
                        total_length += float(SvgPath(group["d"]).length())
                    except Exception:
                        pass
            elif klass == "outline-fill" and reveal["mode"] == "mask":
                total_length = reveal["length"]
            else:
                total_length = 0.0
            draw_ms = 500
            if klass == "color":
                draw_ms = 400
            elif total_length > 0:
                draw_ms = int(max(500, min(1000, 500 + total_length / 5.5)))
            svg_text = make_svg(groups, reveal["d"])
            sticker = {
                "id": meta["id"],
                "name": meta["name"],
                "category": meta["category"],
                "tags": sorted(set(meta["tags"]))[:5],
                "class": klass,
                "tintable": bool(tintable),
                "source_file_id": source_id,
                "source_index": cluster["index"] + 1,
                "bbox": [round(v, 2) for v in cluster["bbox"]],
                "view_box": [round(v, 2) for v in normalized_bbox],
                "path_count": len(groups),
                "total_length": round(float(total_length), 2),
                "recommended_draw_ms": draw_ms,
                "reveal_mode": reveal["mode"],
                "mask_stroke_width": int(reveal["width"]),
                "source_has_white_fill": bool(_has_white),
                "svg": f"{meta['category']}/{meta['id']}.svg",
                "thumb": f"previews/thumbs/{meta['id']}.png",
            }
            svg_path = PACK / sticker["svg"]
            svg_path.write_text(svg_text, encoding="utf-8")
            svg_path.chmod(0o644)
            thumb_path = PACK / sticker["thumb"]
            cairosvg.svg2png(
                bytestring=svg_text.encode(),
                write_to=str(thumb_path),
                output_width=256,
                output_height=256,
                background_color="white",
            )
            with Image.open(thumb_path) as thumbnail:
                image = thumbnail.convert("L")
                sticker["_hash"] = dhash(image)
                sticker["_image"] = np.asarray(image.resize((128, 128))) < 245
            stickers.append(sticker)

    # Remove exact/near-identical silhouettes, keeping the richer source drawing.
    categories = defaultdict(list)
    for sticker in stickers:
        categories[sticker["category"]].append(sticker)
    kept = []
    duplicates = []
    for category, items in categories.items():
        for sticker in items:
            duplicate_of = None
            for existing in kept:
                if existing["category"] != category or existing["class"] != sticker["class"]:
                    continue
                if hamming(existing["_hash"], sticker["_hash"]) > 5:
                    continue
                a, b = existing["_image"], sticker["_image"]
                intersection = np.logical_and(a, b).sum()
                union = np.logical_or(a, b).sum()
                iou = float(intersection) / max(1, union)
                if iou >= 0.97:
                    duplicate_of = existing
                    break
            if duplicate_of is not None:
                if sticker["total_length"] > duplicate_of["total_length"]:
                    kept.remove(duplicate_of)
                    duplicates.append({
                        "removed_id": duplicate_of["id"],
                        "kept_id": sticker["id"],
                        "source_file_id": duplicate_of["source_file_id"],
                    })
                    kept.append(sticker)
                else:
                    duplicates.append({
                        "removed_id": sticker["id"],
                        "kept_id": duplicate_of["id"],
                        "source_file_id": sticker["source_file_id"],
                    })
                # Remove the duplicate files.
                (PACK / sticker["svg"]).unlink(missing_ok=True)
                (PACK / sticker["thumb"]).unlink(missing_ok=True)
            else:
                kept.append(sticker)

    for sticker in kept:
        sticker.pop("_hash", None)
        sticker.pop("_image", None)
    kept.sort(key=lambda s: (CATEGORY_ORDER.index(s["category"]), s["id"]))

    source_counts = Counter(s["source_file_id"] for s in kept)
    for row in source_rows:
        row["unique_sticker_count"] = source_counts[row["source_file_id"]]
    totals_by_category = Counter(s["category"] for s in kept)
    totals_by_class = Counter(s["class"] for s in kept)
    manifest = {
        "pack_version": 1,
        "name": "NutDay Shutterstock Sticker Pack",
        "coordinate_size": 512,
        "sources": source_rows,
        "total_stickers": len(kept),
        "totals_by_category": dict(sorted(totals_by_category.items())),
        "totals_by_class": dict(sorted(totals_by_class.items())),
        "stickers": kept,
    }
    (PACK / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")

    # Per-category labelled contact sheets.
    by_category = defaultdict(list)
    for sticker in kept:
        by_category[sticker["category"]].append((sticker["name"], PACK / sticker["thumb"]))
    for category, thumbs in by_category.items():
        make_contact_sheet(category, thumbs, PACK / "previews" / f"{category}.png")
    all_thumbs = [(s["name"], PACK / s["thumb"]) for s in kept]
    make_contact_sheet("all", all_thumbs, PACK / "previews" / "all.png")

    report = {
        "duplicates": duplicates,
        "sources": source_rows,
        "totals_by_category": dict(totals_by_category),
        "totals_by_class": dict(totals_by_class),
        "wipe_fallbacks": [s["id"] for s in kept if s["reveal_mode"] == "wipe"],
        "stroke_stickers": [s["id"] for s in kept if s["class"] == "stroke"],
        "color_stickers": [s["id"] for s in kept if s["class"] == "color"],
        "total_stickers": len(kept),
    }
    (PACK / "build-summary.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(f"Built {len(kept)} stickers; duplicates removed: {len(duplicates)}")
    print(f"Categories: {dict(totals_by_category)}")
    print(f"Classes: {dict(totals_by_class)}")
    print(f"Wipe fallbacks: {report['wipe_fallbacks']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
