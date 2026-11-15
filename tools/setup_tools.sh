#!/usr/bin/env bash
# Installs the local conversion toolchain without touching the original EPS files.
# Idempotent: every download and extraction is skipped when already present.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS="$ROOT/tools"
TOOL_HOME="${NUTDAY_TOOL_HOME:-$HOME/.local/share/nutday-tools}"
mkdir -p "$TOOL_HOME"

python3 -m pip install --user --break-system-packages -r "$TOOLS/requirements.txt"

GS_BIN="${GS_BIN:-$TOOL_HOME/gs/usr/local/bin/gs}"
if [[ ! -x "$GS_BIN" ]]; then
  echo "Fetching a self-contained Ghostscript 10.08 build..."
  mkdir -p "$TOOL_HOME/download"
  SNAP_TGZ="$TOOL_HOME/download/gs_snap.tgz"
  if [[ ! -s "$SNAP_TGZ" ]]; then
    curl -fL --retry 3 -o "$SNAP_TGZ" \
      "https://github.com/ArtifexSoftware/ghostpdl-downloads/releases/download/gs10080/gs_10.08.0_amd64_snap.tgz"
  fi
  tar xzf "$SNAP_TGZ" -C "$TOOL_HOME/download"
  python3 "$TOOLS/extract_gs_snap.py" \
    "$TOOL_HOME/download/gs_10.08.0_amd64_snap/gs_10.08.0_amd64.snap" \
    "$TOOL_HOME/gs"
fi
chmod +x "$GS_BIN"
GS_LIB="$TOOL_HOME/gs/usr/local/share/ghostscript/10.08.0/lib"
echo "Ghostscript: $GS_BIN (GS_LIB=$GS_LIB)"
"$GS_BIN" --version
