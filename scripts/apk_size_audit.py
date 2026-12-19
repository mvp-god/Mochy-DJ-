#!/usr/bin/env python3
"""Report APK ZIP size attribution without altering, decoding or installing it."""

import argparse
import json
from pathlib import Path
from zipfile import ZipFile


def category(name: str) -> str:
    if name.startswith("lib/"):
        return "native_libraries"
    if name.startswith("com/atilika/kuromoji/"):
        return "kuromoji_dictionary"
    if name.startswith("assets/packs/"):
        return "essential_module_packs"
    if name.startswith("assets/"):
        return "other_assets"
    if "/" not in name and name.endswith(".dex"):
        return "dex"
    if name == "resources.arsc":
        return "resource_table"
    if name.startswith("res/"):
        return "resources"
    return "other"


def audit(path: Path, top: int = 20) -> dict:
    total = path.stat().st_size
    with ZipFile(path) as apk:
        names = set(apk.namelist())
        if not {"AndroidManifest.xml", "classes.dex"}.issubset(names):
            raise ValueError("Expected an APK containing AndroidManifest.xml and classes.dex")
        groups: dict[str, int] = {}
        entries = []
        for item in apk.infolist():
            if item.is_dir():
                continue
            key = category(item.filename)
            groups[key] = groups.get(key, 0) + item.compress_size
            entries.append({
                "path": item.filename,
                "stored_bytes": item.compress_size,
                "uncompressed_bytes": item.file_size,
            })
    stored = sum(groups.values())
    return {
        "apk": path.name,
        "apk_bytes": total,
        "zip_entries_bytes": stored,
        # Includes alignment/padding, headers, central directory and signing data.
        "zip_overhead_bytes": total - stored,
        "categories_stored_bytes": dict(sorted(groups.items(), key=lambda item: (-item[1], item[0]))),
        "largest_entries": sorted(
            entries, key=lambda item: (-item["stored_bytes"], item["path"])
        )[:max(0, top)],
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--top", type=int, default=20)
    parser.add_argument("--output", type=Path, help="Write the JSON report to this file instead of stdout")
    args = parser.parse_args()
    result = json.dumps(audit(args.apk, args.top), indent=2, ensure_ascii=False) + "\n"
    if args.output:
        args.output.write_text(result, encoding="utf-8")
    else:
        print(result, end="")


if __name__ == "__main__":
    main()
