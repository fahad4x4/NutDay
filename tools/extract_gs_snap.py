#!/usr/bin/env python3
"""Extract the self-contained Ghostscript binary from Artifex's official snap tarball.
The snap stores Ghostscript under /usr/local; only that subtree is copied out."""
from __future__ import annotations
import os
import pathlib
import shutil
import sys
from PySquashfsImage import SquashFsImage


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: extract_gs_snap.py IMAGE.snap DEST_DIR", file=sys.stderr)
        return 2
    snap, dest = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    if dest.exists():
        shutil.rmtree(dest)
    count = 0
    with snap.open("rb") as handle:
        image = SquashFsImage(handle)
        for entry in image.root.riter():
            path = entry.path
            if not (path == "/usr/local/bin/gs" or path.startswith("/usr/local/share/ghostscript")):
                continue
            target = dest / path.lstrip("/")
            if entry.is_dir:
                target.mkdir(parents=True, exist_ok=True)
                continue
            if entry.is_symlink:
                target.parent.mkdir(parents=True, exist_ok=True)
                if not target.exists():
                    os.symlink(entry.read_text(), target)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(entry.read_bytes())
            try:
                os.chmod(target, int(entry.filemode, 8) & 0o777)
            except (TypeError, ValueError):
                pass
            count += 1
    os.chmod(dest / "usr/local/bin/gs", 0o755)
    print(f"extracted {count} Ghostscript files to {dest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
