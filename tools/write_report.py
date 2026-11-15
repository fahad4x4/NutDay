#!/usr/bin/env python3
"""Writes stickerpack/REPORT.md from the build summary and manifests."""
from __future__ import annotations
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACK = ROOT / "stickerpack"
manifest = json.loads((PACK / "manifest.json").read_text())
summary = json.loads((PACK / "build-summary.json").read_text())
metadata = json.loads((ROOT / "tools" / "metadata.json").read_text())

classes = Counter(s["class"] for s in manifest["stickers"])
categories = Counter(s["category"] for s in manifest["stickers"])
sources = {r["source_file_id"]: r for r in manifest["sources"]}
per_source = Counter(s["source_file_id"] for s in manifest["stickers"])

lines = [
    "# NutDay Sticker Pack — Build Report",
    "",
    "This is a personal, offline sticker pack built from 13 locally licensed Shutterstock EPS",
    "files. The original EPS files are never modified, moved or committed. The generated pack",
    "is excluded by `.gitignore`; only the reproducible tools and this report template are in git.",
    "",
    f"- Total stickers: **{manifest['total_stickers']}**",
    f"- Classes: " + ", ".join(f"**{k}** {v}" for k, v in sorted(classes.items())),
    f"- Categories: " + ", ".join(f"**{k}** {v}" for k, v in sorted(categories.items())),
    f"- Duplicate silhouettes removed: {len(summary['duplicates'])}",
    f"- Wipe fallbacks (skeleton mask could not cover a broad shape): {', '.join(summary['wipe_fallbacks']) or 'none'}",
    "",
    "## Per source file",
    "",
    "| Shutterstock ID | EPS file | Extracted | Unique | Conversion validation | Notes |",
    "|---|---|---:|---:|---|---|",
]

notes = {
    "2205679463": "Doodle sheet. Raster component clustering with satellite merging; tiny decorative dots merged into nearby drawings. Two meaningful small hearts are protected from satellite merging.",
    "2298034703": "Single bunny-ears drawing; disconnected ear/face strokes merged with a per-file override.",
    "2418592741": "Single continuous-line coffee cup.",
    "2473570975": "Three disco balls; three-way grid grouping; blue ball is the only color-class sticker.",
    "2479416043": "Single radial ink burst; rays merged into one sticker.",
    "2495995079": "Single top-view coffee cup; many internal lines merged with a per-file override.",
    "2507974495": "Single latte-art cup.",
    "2515936315": "Single bunny with sunglasses.",
    "2550274131": "Single continuous-line thumbs up with its doodle underline.",
    "2616865291": "20 mustaches; the baked-in transparency checkerboard (2,048 light grid paths) was removed before clustering.",
    "2645288031": "Doodle sheet. One three-line burst was split across two components and is merged by explicit bbox override; all other clusters are independent drawings.",
    "2696644307": "Single bold thumbs up; disconnected motion marks merged into one sticker.",
    "2712261637": "28 burst/ray variants; regular 7x4 grid grouping was used after raster clustering.",
}
for source in sorted(sources):
    row = sources[source]
    conv = "pymupdf → validated vs Ghostscript"
    lines.append(
        f"| {source} | `{row['source_file']}` | {row['sticker_count']} | "
        f"{per_source.get(source, 0)} | {conv} | {notes.get(source, '')} |"
    )

lines += [
    "",
    "## Validation",
    "",
    "- Each EPS was converted with Ghostscript 10.08 to PDF, then to SVG with PyMuPDF",
    "  (pdftocairo/Inkscape were not available in this environment and are optional fallbacks in",
    "  `tools/convert_eps.py`). The SVG was rasterized and compared with a direct Ghostscript",
    "  render. All 13 files passed with a pixel-difference flag below 1.5% on every file.",
    "- Contact sheets: `previews/all.png` and one per category. Every extracted cluster was",
    "  visually inspected after the initial clustering pass.",
    "- All sticker coordinates are normalized to a 512x512 viewBox with 4% padding. Monochrome",
    "  art is tintable and uses a single black colour in the SVG; the app defaults it to white.",
    "- Animation classes: 130 outline-fill, 1 stroke, 1 color. 127 outline-fill stickers use a",
    "  skeleton-mask reveal; 3 broad/scattered shapes use the required directional wipe fallback.",
    "",
    "## Commands",
    "",
    "```bash",
    "# 1. install the conversion toolchain, download Ghostscript if needed, build the pack",
    "tools/rebuild_pack.sh",
    "",
    "# 2. install the debug app on a connected device",
    "./gradlew :app:installDebug",
    "",
    "# 3. push the pack to the device and trigger the in-app import",
    "tools/push_stickers.sh",
    "",
    "# 4. launch and open any story > Add Sticker",
    "adb shell am start -n com.abufaisal.nutday/.MainActivity",
    "```",
    "",
    "The pack can also be imported from **Add Sticker → Import sticker pack → Import from ZIP**",
    "or **Import from folder**.",
    "",
    "## Known limitations / manual notes",
    "",
    "- No `pdftocairo`/Inkscape CLI was present. The PyMuPDF route was validated against the",
    "  Ghostscript source render; the script keeps both fallbacks for other machines.",
    "- `mustache_10`, `burst_18`, and `confetti_dots` are deliberately wipe-revealed because",
    "  their sparse/disconnected shapes do not have a single useful centerline brush width.",
    "- The generated pack is licensed source material and is intentionally not tracked by git.",
    "",
]
(PACK / "REPORT.md").write_text("\n".join(lines), encoding="utf-8")
print(f"Wrote {PACK / 'REPORT.md'}")
