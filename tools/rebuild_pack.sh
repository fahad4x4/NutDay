#!/usr/bin/env bash
# Rebuilds the entire personal sticker pack from the licensed EPS sources.
# The originals and all generated artwork stay out of git.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
tools/setup_tools.sh
export GS_BIN="${GS_BIN:-$HOME/.local/share/nutday-tools/gs/usr/local/bin/gs}"
export GS_LIB="${GS_LIB:-$HOME/.local/share/nutday-tools/gs/usr/local/share/ghostscript/10.08.0/lib}"
python3 tools/convert_eps.py
python3 tools/cluster_stickers.py
python3 tools/build_pack.py
python3 tools/write_report.py
echo "Pack ready: $ROOT/stickerpack"
