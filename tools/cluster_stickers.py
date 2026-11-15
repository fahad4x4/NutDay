#!/usr/bin/env python3
"""Split converted drawings into individual stickers with union-find bbox clustering.

Outputs tools/work/<id>/clusters.json plus annotated contact sheets (full sheet and numbered
tiles) so a human can visually audit and add per-file overrides in tools/overrides.json.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

import cairosvg
import numpy as np
from lxml import etree
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage
from svgelements import Path as SvgPath
from svgelements import SVG

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "tools" / "work"
OVERRIDES = ROOT / "tools" / "overrides.json"
SVG_NS = "http://www.w3.org/2000/svg"


class UnionFind:
    def __init__(self, n: int) -> None:
        self.parent = list(range(n))
        self.rank = [0] * n

    def find(self, x: int) -> int:
        while self.parent[x] != x:
            self.parent[x] = self.parent[self.parent[x]]
            x = self.parent[x]
        return x

    def union(self, a: int, b: int) -> None:
        ra, rb = self.find(a), self.find(b)
        if ra == rb:
            return
        if self.rank[ra] < self.rank[rb]:
            ra, rb = rb, ra
        self.parent[rb] = ra
        if self.rank[ra] == self.rank[rb]:
            self.rank[ra] += 1


def is_light(color: str | None) -> bool:
    if not color:
        return False
    color = color.lower()
    if color in {"#ffffff", "#fff", "white", "#f2f2f3", "#f5f6f9"}:
        return True
    if len(color) == 7 and color.startswith("#"):
        try:
            r, g, b = (int(color[i:i + 2], 16) for i in (1, 3, 5))
            return min(r, g, b) >= 235
        except ValueError:
            return False
    return False


def filter_backgrounds(data: dict) -> list[dict]:
    canvas = data["canvas"]
    area = canvas["width"] * canvas["height"]
    raw = data["paths"]
    # A transparency grid baked into some Shutterstock previews is thousands of light
    # rectangles covering most of the canvas. It is not artwork.
    light = [p for p in raw if is_light(p.get("fill")) or is_light(p.get("stroke"))]
    light_area = sum((p["bbox"][2] - p["bbox"][0]) * (p["bbox"][3] - p["bbox"][1]) for p in light)
    grid_background = len(light) > 50 and light_area > area * 0.3
    paths = []
    for p in raw:
        bbox = p["bbox"]
        frac = (bbox[2] - bbox[0]) * (bbox[3] - bbox[1]) / area
        simple = len(p.get("d", "")) < 300
        fill_light = is_light(p.get("fill"))
        stroke_light = is_light(p.get("stroke"))
        if frac > 0.97 and simple and (fill_light or stroke_light or p.get("fill") is None):
            continue
        if grid_background and (fill_light or stroke_light):
            continue
        paths.append(p)
    return paths


def load_paths(source_id: str) -> tuple[dict, list[dict]]:
    data = json.loads((WORK / source_id / "paths.json").read_text())
    return data, filter_backgrounds(data)


def overlaps(a: list[float], b: list[float], pad: float) -> bool:
    return (
        a[0] - pad < b[2]
        and b[0] - pad < a[2]
        and a[1] - pad < b[3]
        and b[1] - pad < a[3]
    )


def cluster_paths(paths: list[dict], canvas: dict, padding_fraction: float) -> list[dict]:
    pad = min(canvas["width"], canvas["height"]) * padding_fraction
    n = len(paths)
    uf = UnionFind(n)
    for i in range(n):
        ai = paths[i]["bbox"]
        for j in range(i + 1, n):
            if overlaps(ai, paths[j]["bbox"], pad):
                uf.union(i, j)
    groups: dict[int, list[int]] = {}
    for i in range(n):
        groups.setdefault(uf.find(i), []).append(i)

    # Join tiny satellite marks (dots, dashes) to the nearest larger drawing when very close.
    entries = []
    for members in groups.values():
        xs = [paths[i]["bbox"][0] for i in members] + [paths[i]["bbox"][2] for i in members]
        ys = [paths[i]["bbox"][1] for i in members] + [paths[i]["bbox"][3] for i in members]
        bbox = [min(xs), min(ys), max(xs), max(ys)]
        entries.append({"members": sorted(members), "bbox": bbox})
    diag = math.hypot(canvas["width"], canvas["height"])
    large = [
        (idx, e) for idx, e in enumerate(entries)
        if max(e["bbox"][2] - e["bbox"][0], e["bbox"][3] - e["bbox"][1]) > diag * 0.025
    ]
    for idx, entry in enumerate(entries):
        w = entry["bbox"][2] - entry["bbox"][0]
        h = entry["bbox"][3] - entry["bbox"][1]
        if max(w, h) > diag * 0.02 or len(entry["members"]) > 4:
            continue
        cx = (entry["bbox"][0] + entry["bbox"][2]) / 2
        cy = (entry["bbox"][1] + entry["bbox"][3]) / 2
        best = None
        for target_idx, target in large:
            if target_idx == idx:
                continue
            tx0, ty0, tx1, ty1 = target["bbox"]
            dx = max(tx0 - cx, 0, cx - tx1)
            dy = max(ty0 - cy, 0, cy - ty1)
            distance = math.hypot(dx, dy)
            if distance <= diag * 0.022 and (best is None or distance < best[0]):
                best = (distance, target_idx)
        if best is not None:
            target = entries[best[1]]
            target["members"] = sorted(target["members"] + entry["members"])
            xs = [target["bbox"][0], target["bbox"][2], entry["bbox"][0], entry["bbox"][2]]
            ys = [target["bbox"][1], target["bbox"][3], entry["bbox"][1], entry["bbox"][3]]
            target["bbox"] = [min(xs), min(ys), max(xs), max(ys)]
            entry["members"] = []
    entries = [e for e in entries if e["members"]]
    # Stable reading order: rows first (5% of canvas tolerance), then x.
    row_tol = min(canvas["width"], canvas["height"]) * 0.06
    entries.sort(key=lambda e: (round(((e["bbox"][1] + e["bbox"][3]) / 2) / row_tol), e["bbox"][0]))
    return [
        {"index": i, "members": e["members"], "bbox": e["bbox"]}
        for i, e in enumerate(entries)
    ]


def bbox_distance(a: list[float], b: list[float]) -> float:
    ax = (a[0] + a[2]) / 2
    ay = (a[1] + a[3]) / 2
    dx = max(b[0] - ax, 0, ax - b[2])
    dy = max(b[1] - ay, 0, ay - b[3])
    return math.hypot(dx, dy)


def merge_satellites(
    source_id: str,
    clusters: list[dict],
    canvas: dict,
    fraction: float,
    keep_ids: set[int],
) -> list[dict]:
    diag = math.hypot(canvas["width"], canvas["height"])
    specs = []
    for i, cluster in enumerate(clusters):
        if cluster.get("protected") or i in keep_ids:
            continue
        x0, y0, x1, y1 = cluster["bbox"]
        maxdim = max(x1 - x0, y1 - y0)
        if maxdim < diag * 0.02 and cluster["subpath_count"] <= 4:
            specs.append(i)
    if not specs:
        return clusters
    large = [i for i in range(len(clusters)) if i not in specs]
    removed = set()
    for spec_index in specs:
        spec = clusters[spec_index]
        best = None
        for target_index in large:
            if target_index in removed:
                continue
            distance = bbox_distance(spec["bbox"], clusters[target_index]["bbox"])
            if distance <= diag * fraction and (best is None or distance < best[0]):
                best = (distance, target_index)
        if best is not None:
            target = clusters[best[1]]
            target["paths"] += spec["paths"]
            target["subpath_count"] += spec["subpath_count"]
            target["members"] = sorted(set(target["members"] + spec["members"]))
            target["protected"] = target.get("protected") or spec.get("protected")
            target["bbox"] = [
                min(target["bbox"][0], spec["bbox"][0]),
                min(target["bbox"][1], spec["bbox"][1]),
                max(target["bbox"][2], spec["bbox"][2]),
                max(target["bbox"][3], spec["bbox"][3]),
            ]
            removed.add(spec_index)
    result = [c for i, c in enumerate(clusters) if i not in removed]
    row_tol = min(canvas["width"], canvas["height"]) * 0.06
    result.sort(key=lambda e: (round(((e["bbox"][1] + e["bbox"][3]) / 2) / row_tol), e["bbox"][0]))
    for i, cluster in enumerate(result):
        cluster["index"] = i
    return result


def apply_overrides(clusters: list[dict], override: dict) -> list[dict]:
    if not override:
        return clusters
    # Overrides address clusters by their pre-override index and are applied as unions.

    def find(x: int) -> int:
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    def union(a: int, b: int) -> None:
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[rb] = ra

    split_groups = {int(i) - 1 for i in override.get("split_groups", [])}
    if split_groups:
        expanded: list[dict] = []
        for i, cluster in enumerate(clusters):
            if i not in split_groups or len(cluster.get("paths", [])) <= 1:
                expanded.append(cluster)
                continue
            for group in cluster["paths"]:
                try:
                    bbox = [float(v) for v in SvgPath(group["d"]).bbox()]
                except Exception:
                    expanded.append(cluster)
                    continue
                expanded.append({
                    "members": cluster.get("members", []),
                    "subpath_count": 1,
                    "bbox": bbox,
                    "paths": [group],
                    "protected": True,
                })
        clusters = expanded
        for i, cluster in enumerate(clusters):
            cluster["index"] = i
    parent = list(range(len(clusters)))

    def overlap_ratio(a: list[float], b: list[float]) -> float:
        ix = max(0.0, min(a[2], b[2]) - max(a[0], b[0]))
        iy = max(0.0, min(a[3], b[3]) - max(a[1], b[1]))
        inter = ix * iy
        area_a = max(1e-6, (a[2] - a[0]) * (a[3] - a[1]))
        return inter / area_a

    for group in override.get("merge_boxes", []):
        ids = []
        for box in group:
            best = None
            for i, cluster in enumerate(clusters):
                ratio = overlap_ratio(cluster["bbox"], box)
                if ratio > 0.5 and (best is None or ratio > best[0]):
                    best = (ratio, i)
            if best is not None:
                ids.append(best[1])
        for other in ids[1:]:
            union(ids[0], other)
    if override.get("merge_all"):
        for i in range(1, len(clusters)):
            union(0, i)
    for group in override.get("merge", []):
        for item in group[1:]:
            union(int(group[0]), int(item))
    grouped: dict[int, list[int]] = {}
    grid = override.get("grid")
    if grid:
        canvas = override.get("_canvas")
        cols = max(1, int(grid["cols"]))
        rows = max(1, int(grid["rows"]))
        for i, cluster in enumerate(clusters):
            cx = (cluster["bbox"][0] + cluster["bbox"][2]) / 2 / canvas["width"]
            cy = (cluster["bbox"][1] + cluster["bbox"][3]) / 2 / canvas["height"]
            cell = (min(rows - 1, int(cy * rows)), min(cols - 1, int(cx * cols)))
            grouped.setdefault(cell, []).append(i)
    else:
        for i in range(len(clusters)):
            grouped.setdefault(find(i), []).append(i)
    result = []
    for members in grouped.values():
        path_indices: list[int] = []
        path_groups: list[dict] = []
        bboxes = []
        subpath_count = 0
        for cluster_index in members:
            path_indices += clusters[cluster_index].get("members", [])
            path_groups += clusters[cluster_index].get("paths", [])
            subpath_count += clusters[cluster_index].get("subpath_count", 0)
            bboxes.append(clusters[cluster_index]["bbox"])
        bbox = [
            min(b[0] for b in bboxes),
            min(b[1] for b in bboxes),
            max(b[2] for b in bboxes),
            max(b[3] for b in bboxes),
        ]
        result.append({
            "members": sorted(set(path_indices)),
            "bbox": bbox,
            "paths": path_groups,
            "subpath_count": subpath_count,
            "protected": any(clusters[i].get("protected") for i in members),
            "merged_from": members,
        })
    result.sort(key=lambda e: (e["bbox"][1], e["bbox"][0]))
    for i, cluster in enumerate(result):
        cluster["index"] = i
    return result


def build_cleaned_svg(paths: list[dict], canvas: dict, out: Path) -> None:
    root = etree.Element(
        f"{{{SVG_NS}}}svg",
        nsmap={None: SVG_NS},
        version="1.1",
        width=str(canvas["width"]),
        height=str(canvas["height"]),
        viewBox=f"0 0 {canvas['width']} {canvas['height']}",
    )
    for path in paths:
        attrs = {
            "d": path["d"],
            "fill": path.get("fill") or "none",
            "fill-rule": path.get("fill_rule", "nonzero"),
        }
        if path.get("stroke"):
            attrs["stroke"] = path["stroke"]
            attrs["stroke-width"] = str(path.get("stroke_width") or 1)
        etree.SubElement(root, f"{{{SVG_NS}}}path", **attrs)
    out.write_bytes(etree.tostring(root, pretty_print=False))


def nearest_label(label_image: np.ndarray, label_count: int, cx: float, cy: float) -> int:
    h, w = label_image.shape
    if label_count == 0:
        return 0
    # Search outward on a coarse grid around the point.
    for radius in (4, 8, 16, 32, 64, 128, 256):
        x0, x1 = max(0, int(cx) - radius), min(w, int(cx) + radius + 1)
        y0, y1 = max(0, int(cy) - radius), min(h, int(cy) + radius + 1)
        crop = label_image[y0:y1, x0:x1]
        values = crop[crop > 0]
        if values.size:
            counts = np.bincount(values)
            return int(counts[1:].argmax() + 1)
    return 0


def raster_clusters(paths: list[dict], canvas: dict, dilation: int) -> list[dict]:
    """Connected components of a dilated raster, then map compound-path subpaths back."""
    out_dir = None
    return []


def cluster_paths_raster(source_id: str, paths: list[dict], canvas: dict, dilation: int) -> list[dict]:
    cleaned_svg = WORK / source_id / "cleaned.svg"
    cleaned_png = WORK / source_id / "cleaned.png"
    build_cleaned_svg(paths, canvas, cleaned_svg)
    width = 1400
    height = max(1, round(width * canvas["height"] / canvas["width"]))
    cairosvg.svg2png(
        url=str(cleaned_svg),
        write_to=str(cleaned_png),
        output_width=width,
        output_height=height,
        background_color="white",
    )
    image = np.asarray(Image.open(cleaned_png).convert("L"))
    art = image < 245
    labels, label_count = ndimage.label(ndimage.binary_dilation(art, iterations=dilation))
    sx, sy = width / canvas["width"], height / canvas["height"]

    # Each original path may contain disjoint drawings (mustache sheets) or a compound
    # shape with holes. Subpaths contained inside a larger subpath of the same path are
    # kept together, otherwise each subpath is assigned to its own visual component.
    primitives: list[dict] = []
    for path_index, path in enumerate(paths):
        try:
            parsed = SvgPath(path["d"])
            subpaths = list(parsed.as_subpaths())
        except Exception:
            subpaths = [parsed] if path.get("d") else []
        subs = []
        for sub_index, sub in enumerate(subpaths):
            try:
                bbox = tuple(float(v) for v in sub.bbox())
                d = sub.d()
            except Exception:
                continue
            if len(bbox) != 4 or not d:
                continue
            area = max(0.0, (bbox[2] - bbox[0]) * (bbox[3] - bbox[1]))
            subs.append({"sub_index": sub_index, "bbox": bbox, "d": d, "area": area})
        if not subs:
            continue
        parent = list(range(len(subs)))

        def find(x: int) -> int:
            while parent[x] != x:
                parent[x] = parent[parent[x]]
                x = parent[x]
            return x

        def union(a: int, b: int) -> None:
            ra, rb = find(a), find(b)
            if ra != rb:
                parent[rb] = ra

        order = sorted(range(len(subs)), key=lambda i: subs[i]["area"], reverse=True)
        for oi, large_idx in enumerate(order):
            lx0, ly0, lx1, ly1 = subs[large_idx]["bbox"]
            lw, lh = max(lx1 - lx0, 1e-6), max(ly1 - ly0, 1e-6)
            for small_idx in order[oi + 1:]:
                sx0, sy0, sx1, sy1 = subs[small_idx]["bbox"]
                inside = sx0 >= lx0 - 1 and sy0 >= ly0 - 1 and sx1 <= lx1 + 1 and sy1 <= ly1 + 1
                if inside:
                    union(large_idx, small_idx)
        compound_groups: dict[int, list[dict]] = {}
        for i, sub in enumerate(subs):
            compound_groups.setdefault(find(i), []).append(sub)
        for members in compound_groups.values():
            lead = max(members, key=lambda item: item["area"])
            bbox = lead["bbox"]
            x0, y0, x1, y1 = bbox
            px0 = max(0, min(width - 1, int(x0 * sx)))
            px1 = max(1, min(width, int(math.ceil(x1 * sx))))
            py0 = max(0, min(height - 1, int(y0 * sy)))
            py1 = max(1, min(height, int(math.ceil(y1 * sy))))
            crop = labels[py0:py1, px0:px1]
            values = crop[crop > 0]
            if values.size:
                counts = np.bincount(values)
                component = int(counts[1:].argmax() + 1)
            else:
                component = nearest_label(labels, label_count, (px0 + px1) / 2, (py0 + py1) / 2)
            if component == 0:
                continue
            members.sort(key=lambda item: item["sub_index"])
            xs = [item["bbox"][0] for item in members] + [item["bbox"][2] for item in members]
            ys = [item["bbox"][1] for item in members] + [item["bbox"][3] for item in members]
            primitives.append(
                {
                    "path_index": path_index,
                    "sub_index": members[0]["sub_index"],
                    "bbox": [min(xs), min(ys), max(xs), max(ys)],
                    "d": " ".join(item["d"] for item in members),
                    "fill": path.get("fill"),
                    "fill_rule": path.get("fill_rule", "nonzero"),
                    "stroke": path.get("stroke"),
                    "stroke_width": path.get("stroke_width", 0),
                    "component": component,
                }
            )

    grouped: dict[int, list[dict]] = {}
    for primitive in primitives:
        grouped.setdefault(primitive["component"], []).append(primitive)

    clusters: list[dict] = []
    for component, items in grouped.items():
        items.sort(key=lambda item: (item["path_index"], item["sub_index"]))
        xs = [i["bbox"][0] for i in items] + [i["bbox"][2] for i in items]
        ys = [i["bbox"][1] for i in items] + [i["bbox"][3] for i in items]
        bbox = [min(xs), min(ys), max(xs), max(ys)]
        clusters.append(
            {
                "members": sorted({i["path_index"] for i in items}),
                "subpath_count": len(items),
                "bbox": bbox,
                "paths": [
                    {
                        "d": i["d"],
                        "fill": i["fill"],
                        "fill_rule": i["fill_rule"],
                        "stroke": i["stroke"],
                        "stroke_width": i["stroke_width"],
                    }
                    for i in items
                ],
            }
        )
    clusters = [c for c in clusters if c["subpath_count"] > 0]
    diag = math.hypot(canvas["width"], canvas["height"])
    clusters = [
        c for c in clusters
        if max(c["bbox"][2] - c["bbox"][0], c["bbox"][3] - c["bbox"][1]) > diag * 0.002
    ]
    row_tol = min(canvas["width"], canvas["height"]) * 0.06
    clusters.sort(key=lambda e: (round(((e["bbox"][1] + e["bbox"][3]) / 2) / row_tol), e["bbox"][0]))
    for i, cluster in enumerate(clusters):
        cluster["index"] = i
    return clusters


def write_cluster_svg(source_id: str, paths: list[dict], cluster: dict, out: Path) -> None:
    x0, y0, x1, y1 = cluster["bbox"]
    w, h = max(x1 - x0, 1e-3), max(y1 - y0, 1e-3)
    pad = max(w, h) * 0.04
    root = etree.Element(
        f"{{{SVG_NS}}}svg",
        nsmap={None: SVG_NS},
        version="1.1",
        width="512",
        height="512",
        viewBox=f"{x0 - pad} {y0 - pad} {w + 2 * pad} {h + 2 * pad}",
    )
    path_groups = cluster.get("paths")
    if path_groups is None:
        path_groups = []
        for member in cluster["members"]:
            path = paths[member]
            path_groups.append({
                "d": path["d"], "fill": path.get("fill"),
                "fill_rule": path.get("fill_rule", "nonzero"),
                "stroke": path.get("stroke"), "stroke_width": path.get("stroke_width") or 1,
            })
    for path in path_groups:
        attrs = {
            "d": path["d"],
            "fill": path.get("fill") or "none",
            "fill-rule": path.get("fill_rule", "nonzero"),
        }
        if path.get("stroke"):
            attrs["stroke"] = path["stroke"]
            attrs["stroke-width"] = str(path.get("stroke_width") or 1)
        etree.SubElement(root, f"{{{SVG_NS}}}path", **attrs)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(etree.tostring(root, pretty_print=False))


def annotated_sheet(source_id: str, render: Path, canvas: dict, clusters: list[dict]) -> None:
    image = Image.open(render).convert("RGBA")
    bg = Image.new("RGBA", image.size, "white")
    bg.alpha_composite(image)
    image = bg.convert("RGB")
    scale = 1600 / canvas["width"]
    image = image.resize((1600, max(1, round(image.height * 1600 / image.width))), Image.Resampling.LANCZOS)
    draw = ImageDraw.Draw(image)
    try:
        font = ImageFont.truetype("DejaVuSans-Bold.ttf", 20)
        small = ImageFont.truetype("DejaVuSans-Bold.ttf", 16)
    except Exception:
        font = ImageFont.load_default()
        small = font
    for cluster in clusters:
        x0, y0, x1, y1 = [v * scale for v in cluster["bbox"]]
        draw.rectangle([x0, y0, x1, y1], outline=(220, 20, 20), width=3)
        label = str(cluster["index"] + 1)
        tx, ty = x0 + 2, max(0, y0 - 22)
        bbox = draw.textbbox((tx, ty), label, font=small)
        draw.rectangle([bbox[0] - 2, bbox[1] - 1, bbox[2] + 2, bbox[3] + 1], fill=(255, 255, 255))
        draw.text((tx, ty), label, fill=(180, 0, 0), font=small)
    image.save(WORK / source_id / "annotated.png")


def tile_sheet(source_id: str, paths: list[dict], clusters: list[dict], canvas: dict) -> None:
    thumb = 220
    cols = 6
    rows = math.ceil(len(clusters) / cols)
    sheet = Image.new("RGB", (cols * thumb, rows * (thumb + 24)), (245, 245, 245))
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 16)
    except Exception:
        font = ImageFont.load_default()
    for i, cluster in enumerate(clusters):
        svg = WORK / source_id / "tiles" / f"{i + 1:03d}.svg"
        png = svg.with_suffix(".png")
        write_cluster_svg(source_id, paths, cluster, svg)
        cairosvg.svg2png(url=str(svg), write_to=str(png), output_width=thumb, output_height=thumb,
                         background_color="white")
        image = Image.open(png).convert("RGBA")
        bg = Image.new("RGBA", image.size, "white")
        bg.alpha_composite(image)
        image = bg.convert("RGB")
        x = (i % cols) * thumb
        y = (i // cols) * (thumb + 24)
        sheet.paste(image, (x, y))
        draw.rectangle([x, y, x + thumb - 1, y + thumb + 23], outline=(180, 180, 180))
        draw.text((x + 6, y + thumb + 3), f"{i + 1}", fill=(20, 20, 20), font=font)
    sheet.save(WORK / source_id / "tiles.png")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", help="comma separated source IDs")
    parser.add_argument("--padding", type=float, default=0.015)
    parser.add_argument("--dilation", type=int, default=6)
    args = parser.parse_args()
    overrides = json.loads(OVERRIDES.read_text()) if OVERRIDES.exists() else {}
    ids = sorted(p.name for p in WORK.iterdir() if p.is_dir())
    if args.only:
        ids = [i for i in ids if i in {x.strip() for x in args.only.split(",")}]
    summary = {}
    for source_id in ids:
        data, paths = load_paths(source_id)
        override = overrides.get(source_id, {})
        dilation = int(override.get("dilation", args.dilation))
        clusters = cluster_paths_raster(source_id, paths, data["canvas"], dilation)
        override = dict(override)
        override["_canvas"] = data["canvas"]
        clusters = apply_overrides(clusters, override)
        if override.get("satellite_fraction", 0) > 0:
            keep_ids = {int(v) - 1 for v in override.get("satellite_keep", [])}
            clusters = merge_satellites(
                source_id,
                clusters,
                data["canvas"],
                float(override["satellite_fraction"]),
                keep_ids,
            )
        out = {
            "source_file_id": source_id,
            "canvas": data["canvas"],
            "route": data["route"],
            "path_count": len(paths),
            "clusters": clusters,
        }
        (WORK / source_id / "clusters.json").write_text(json.dumps(out, indent=2))
        annotated_sheet(source_id, WORK / source_id / "cleaned.png", data["canvas"], clusters)
        tile_sheet(source_id, paths, clusters, data["canvas"])
        summary[source_id] = len(clusters)
        print(f"{source_id}: {len(paths)} paths -> {len(clusters)} clusters")
    (WORK / "cluster-summary.json").write_text(json.dumps(summary, indent=2))
    print(f"total clusters: {sum(summary.values())}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
