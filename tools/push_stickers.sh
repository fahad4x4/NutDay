#!/usr/bin/env bash
# Pushes the locally generated pack into the app's external inbox and triggers the in-app
# import receiver. Nothing is committed: the pack is licensed artwork kept on this machine/device.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PACK="$ROOT/stickerpack"
ADB="${ADB:-${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb}"
if [[ ! -x "$ADB" ]]; then
  ADB="$(command -v adb || true)"
fi
if [[ -z "$ADB" || ! -x "$ADB" ]]; then
  echo "adb not found. Set ADB or ANDROID_HOME." >&2
  exit 1
fi
if [[ ! -f "$PACK/manifest.json" ]]; then
  echo "No pack found at $PACK. Run tools/rebuild_pack.sh first." >&2
  exit 1
fi
"$ADB" wait-for-device
REMOTE="/sdcard/Android/data/com.abufaisal.nutday/files/stickers_inbox"
"$ADB" shell rm -rf "$REMOTE"
"$ADB" shell mkdir -p "$REMOTE"
"$ADB" push "$PACK/." "$REMOTE/"
"$ADB" shell am broadcast \
  -a com.abufaisal.nutday.IMPORT_STICKERS \
  -n com.abufaisal.nutday/.stickers.ImportStickersReceiver
echo "Sent import broadcast. Open NutDay > Add Sticker to see the pack."
