#!/usr/bin/env python3
"""EPS -> PDF -> SVG conversion with pixel validation.

Every conversion route that is available is tried. The best route (lowest pixel difference
against a direct Ghostscript render of the EPS) is written to tools/work/<id>/converted.svg,
together with flattened path metadata for the splitting step.
"""
from __future__ import annotations

import argparse
import json
import math
import os
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

import cairosvg
import numpy as np
import pymupdf
from lxml import etree
from PIL import Image
from svgelements import Path as SvgPath
from svgelements import SVG

ROOT = Path(__file__).resolve().parent.parent
SOURCE_DIR = ROOT / "shutterstock"
WORK_DIR = ROOT / "tools" / "work"
DEFAULT_GS = Path.home() / ".local/share/nutday-tools/gs/usr/local/bin/gs"
DEFAULT_GS_LIB = Path.home() / ".local/share/nutday-tools/gs/usr/local/share/ghostscript/10.08.0/lib"
SVG_NS = "{http://www.w3.org/2000/svg}"


def gs_paths() -> tuple[str, str]:
    gs = os.environ.get("GS_BIN", str(DEFAULT_GS))
    gs_lib = os.environ.get("GS_LIB", str(DEFAULT_GS_LIB))
    if not Path(gs).exists():
        raise SystemExit(f"Ghostscript not found at {gs}; run tools/setup_tools.sh")
    return gs, gs_lib


def run(cmd: list[str], env: dict[str, str] | None = None) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, check=True, capture_output=True, text=True, env=env)


def eps_to_pdf(eps: Path, pdf: Path) -> None:
    gs, gs_lib = gs_paths()
    env = dict(os.environ)
    env["GS_LIB"] = gs_lib
    pdf.parent.mkdir(parents=True, exist_ok=True)
    run(
        [
            gs,
            "-q",
            "-dSAFER",
            "-dBATCH",
            "-dNOPAUSE",
            "-sDEVICE=pdfwrite",
            "-dEPSCrop",
            "-dAutoRotatePages=/None",
            "-dCompatibilityLevel=1.7",
            f"-sOutputFile={pdf}",
            str(eps),
        ],
        env=env,
    )


def render_eps_png(eps: Path, png: Path) -> None:
    gs, gs_lib = gs_paths()
    env = dict(os.environ)
    env["GS_LIB"] = gs_lib
    run(
        [
            gs,
            "-q",
            "-dSAFER",
            "-dBATCH",
            "-dNOPAUSE",
            "-sDEVICE=pngalpha",
            "-r72",
            "-dEPSCrop",
            "-dTextAlphaBits=4",
            "-dGraphicsAlphaBits=4",
            f"-sOutputFile={png}",
            str(eps),
        ],
        env=env,
    )


def pymupdf_svg(pdf: Path, out: Path) -> None:
    doc = pymupdf.open(pdf)
    svg = doc[0].get_svg_image(text_as_path=True)
    out.write_text(svg, encoding="utf-8")
    doc.close()


def pdftocairo_svg(pdf: Path, out: Path) -> None:
    if not shutil.which("pdftocairo"):
        raise FileNotFoundError("pdftocairo")
    run(["pdftocairo", "-svg", str(pdf), str(out.with_suffix(""))])
    produced = out.with_suffix(".svg")
    if produced != out:
        produced.replace(out)


def inkscape_svg(pdf: Path, out: Path) -> None:
    if not shutil.which("inkscape"):
        raise FileNotFoundError("inkscape")
    run(["inkscape", str(pdf), f"--export-plain-svg={out}"])


def normalize_color(value: Any) -> str | None:
    if value is None:
        return None
    try:
        rgb = value.rgb
        if isinstance(rgb, int):
            return f"#{rgb & 0xFFFFFF:06x}"
        return f"#{int(value.red):02x}{int(value.green):02x}{int(value.blue):02x}"
    except Exception:
        text = str(value)
        return text if text.startswith("#") else None


def parse_paths(svg_file: Path) -> tuple[list[dict[str, Any]], tuple[float, float]]:
    svg = SVG.parse(str(svg_file), reify=False)
    try:
        width = float(svg.values.get("width", svg.values.get("viewBox", "1000 1000").split()[2]))
    except Exception:
        width = 1000.0
    try:
        height = float(svg.values.get("height", svg.values.get("viewBox", "1000 1000").split()[3]))
    except Exception:
        height = 1000.0
    paths: list[dict[str, Any]] = []
    for index, element in enumerate(svg.elements()):
        if not isinstance(element, SvgPath):
            continue
        try:
            bbox = tuple(float(v) for v in element.bbox())
        except Exception:
            continue
        if len(bbox) != 4 or not all(math.isfinite(v) for v in bbox):
            continue
        if bbox[2] <= bbox[0] or bbox[3] <= bbox[1]:
            continue
        try:
            d = element.d()
        except Exception:
            continue
        if not d or len(d) < 8:
            continue
        paths.append(
            {
                "index": index,
                "d": d,
                "bbox": list(bbox),
                "fill": normalize_color(element.fill),
                "stroke": normalize_color(element.stroke),
                "stroke_width": float(getattr(element, "stroke_width", 0) or 0),
                "fill_rule": str(element.values.get("fill-rule", "nonzero")),
                "length": float(getattr(element, "length", lambda: 0)()),
            }
        )
    return paths, (width, height)


def render_svg_png(svg_file: Path, png: Path, width: int, height: int) -> None:
    png.parent.mkdir(parents=True, exist_ok=True)
    cairosvg.svg2png(
        url=str(svg_file),
        write_to=str(png),
        output_width=width,
        output_height=height,
        background_color="white",
    )


def flatten_to_white(image: Image.Image, size: tuple[int, int]) -> Image.Image:
    rgba = image.convert("RGBA")
    background = Image.new("RGBA", rgba.size, "white")
    background.alpha_composite(rgba)
    return background.convert("RGB").resize(size, Image.Resampling.LANCZOS)


def compare(gs_png: Path, svg_png: Path, width: int = 1200) -> dict[str, float]:
    left = Image.open(gs_png)
    height = max(1, round(width * left.height / left.width))
    a = np.asarray(flatten_to_white(left, (width, height)), dtype=np.int16)
    b = np.asarray(flatten_to_white(Image.open(svg_png), (width, height)), dtype=np.int16)
    diff = np.abs(a - b).mean(axis=2)
    return {
        "mean_abs": round(float(diff.mean()), 4),
        "percent_over_24": round(float((diff > 24).mean() * 100.0), 4),
        "percent_over_64": round(float((diff > 64).mean() * 100.0), 4),
        "max": int(diff.max()),
    }


def convert_one(eps: Path) -> dict[str, Any]:
    source_id = eps.stem.replace("shutterstock_", "")
    out = WORK_DIR / source_id
    out.mkdir(parents=True, exist_ok=True)
    pdf = out / "source.pdf"
    eps_to_pdf(eps, pdf)
    gs_png = out / "source-gs.png"
    if not gs_png.exists() or gs_png.stat().st_mtime < eps.stat().st_mtime:
        render_eps_png(eps, gs_png)

    candidates: list[dict[str, Any]] = []
    for name, converter in (
        ("pymupdf", pymupdf_svg),
        ("pdftocairo", pdftocairo_svg),
        ("inkscape", inkscape_svg),
    ):
        svg = out / f"candidate-{name}.svg"
        try:
            if not svg.exists() or svg.stat().st_mtime < pdf.stat().st_mtime:
                converter(pdf, svg)
            paths, canvas = parse_paths(svg)
            if not paths:
                raise ValueError("no vector paths")
            png = out / f"candidate-{name}.png"
            render_svg_png(svg, png, 1200, max(1, round(1200 * canvas[1] / canvas[0])))
            stats = compare(gs_png, png)
            candidates.append(
                {
                    "name": name,
                    "svg": svg,
                    "png": png,
                    "paths": paths,
                    "canvas": canvas,
                    "diff": stats,
                }
            )
            print(f"  {name}: {len(paths)} paths, diff={stats['percent_over_24']:.2f}%")
        except Exception as exc:
            print(f"  {name}: unavailable/failed ({exc})")

    if not candidates:
        raise RuntimeError(f"no usable conversion for {eps}")
    candidates.sort(key=lambda c: (c["diff"]["percent_over_24"], c["diff"]["mean_abs"]))
    best = candidates[0]
    converted = out / "converted.svg"
    shutil.copy2(best["svg"], converted)
    shutil.copy2(best["png"], out / "render.png")
    meta = {
        "source_file": eps.name,
        "source_file_id": source_id,
        "route": best["name"],
        "canvas": {"width": best["canvas"][0], "height": best["canvas"][1]},
        "diff": best["diff"],
        "candidates": {c["name"]: c["diff"] for c in candidates},
        "path_count": len(best["paths"]),
        "paths": best["paths"],
    }
    (out / "paths.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    return meta


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", help="comma separated Shutterstock file IDs")
    args = parser.parse_args()
    sources = sorted(SOURCE_DIR.glob("*.eps"))
    if args.only:
        wanted = {x.strip() for x in args.only.split(",")}
        sources = [p for p in sources if p.stem.replace("shutterstock_", "") in wanted]
    if not sources:
        print("no EPS files found", file=sys.stderr)
        return 1
    WORK_DIR.mkdir(parents=True, exist_ok=True)
    report: dict[str, Any] = {}
    for eps in sources:
        print(f"Converting {eps.name}")
        try:
            report[eps.name] = convert_one(eps)
        except Exception as exc:
            print(f"FAILED {eps.name}: {exc}", file=sys.stderr)
            report[eps.name] = {"error": str(exc)}
    (WORK_DIR / "conversion-report.json").write_text(
        json.dumps(report, indent=2),
        encoding="utf-8",
    )
    flagged = [
        name
        for name, value in report.items()
        if "error" in value or value.get("diff", {}).get("percent_over_24", 0) > 2.0
    ]
    print(f"Converted {len(report)} files; flagged: {flagged or 'none'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
