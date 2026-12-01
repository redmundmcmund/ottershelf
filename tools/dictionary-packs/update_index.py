#!/usr/bin/env python3
"""Adds (or replaces) one pack in index.json, the list the app downloads.

    update_index.py <index.json> <pack.json from build_pack.py> <download URL>

index.json: {"format": 1, "packs": [{code, language, url, size, unpacked, entries, sha256, version}]},
sorted by language.
"""

import json
import sys


def main():
    index_path, pack_path, url = sys.argv[1:4]
    with open(index_path, encoding="utf-8") as f:
        index = json.load(f)
    with open(pack_path, encoding="utf-8") as f:
        pack = json.load(f)
    pack.pop("file", None)
    pack["url"] = url
    packs = [p for p in index.get("packs", []) if p.get("code") != pack["code"]]
    packs.append(pack)
    packs.sort(key=lambda p: p["language"])
    with open(index_path, "w", encoding="utf-8") as f:
        json.dump({"format": 1, "packs": packs}, f, ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
