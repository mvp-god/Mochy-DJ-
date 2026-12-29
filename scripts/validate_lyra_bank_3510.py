#!/usr/bin/env python3
"""Validate HiQore 3.5.10 authoritative Lyra banks, sidecar 1:1, exact SHA-256 hashes, and orientative 5-8s targets."""
from collections import Counter
import csv, hashlib, io, re, statistics, subprocess
from pathlib import Path
from validate_lyra_bank_358 import ASSET, validate

BASE = "e5041e57f86dbf0d9e3e089309d1be7f9cae1ff9"
MARKERS = re.compile(r"\{[^}]+\}")

EXPECTED_HASHES = {
    "app/src/main/assets/fm_personality/lyra_4800.tsv": "2873c66d0bc021eb2e5c840b70288b6839be188e26350cab90f9d7d63c487e15",
    "app/src/main/assets/fm_personality/lyra_context_policy.tsv": "06d0af6a9d4071f37eef4146963162ef3e768ef98d3979b333e1e259f0f98252",
    "app/src/main/assets/fm_personality/lyra_interactive.tsv": "7b7f0298a6daf87cdd1f861cd16b696e36c4acf181afa4a1133ef842c9686f96",
    "app/src/main/assets/fm_personality/lyra_commands_v2.tsv": "a6b99e0ee6c6bac2e489a31fcaa3b4d6bd661a61de52027544d6d1f794207196",
}

def read(data: bytes):
    return list(csv.DictReader(io.StringIO(data.decode("utf-8")), delimiter="\t"))

def p95(values):
    s = sorted(values)
    return s[min(len(s) - 1, int(0.95 * len(s)))]

def main():
    for rel, expected in EXPECTED_HASHES.items():
        actual = hashlib.sha256(Path(rel).read_bytes()).hexdigest()
        assert actual == expected, f"SHA-256 mismatch for {rel}: {actual} != {expected}"

    data = ASSET.read_bytes()
    original = subprocess.check_output(["git", "show", BASE + ":" + str(ASSET)])
    validate(data)
    current, before = read(data), read(original)
    assert len(current) == len(before) == 4800

    # Identity fields unchanged (text and emotion updates are explicitly authorized in 3.5.10).
    # All 700 context/fact rows retain exact 3.5.8 text.
    for new, old in zip(current, before):
        assert {k: v for k, v in new.items() if k not in ("text", "emotion")} == {
            k: v for k, v in old.items() if k not in ("text", "emotion")
        }, new["id"]
        if new["category"] in ("context", "fact"):
            assert new["text"] == old["text"], new["id"]

    # Sidecar 1:1 with 4800 IDs
    sidecar = read(Path("app/src/main/assets/fm_personality/lyra_context_policy.tsv").read_bytes())
    assert len(sidecar) == 4800
    assert {r["id"] for r in sidecar} == {r["id"] for r in current}

    # Interactive (174) and Commands V2 (143)
    interactive = read(Path("app/src/main/assets/fm_personality/lyra_interactive.tsv").read_bytes())
    assert len(interactive) == 174
    commands = read(Path("app/src/main/assets/fm_personality/lyra_commands_v2.tsv").read_bytes())
    assert len(commands) == 143

    # 3.5.10 orientative text-duration targets (15 chars/s + 28 chars metadata)
    for category in ("song", "temporal"):
        rows = [x for x in current if x["category"] == category]
        seconds = [(len(MARKERS.sub("", r["text"])) + 28) / 15.0 for r in rows]
        within8 = sum(t <= 8.0 for t in seconds) / len(seconds)
        assert within8 >= 0.95, (category, within8)
        assert p95(seconds) <= 8.05, (category, p95(seconds))
        assert max(seconds) <= 8.6, (category, max(seconds))
        orders = Counter(r["text"].index("{canción}") < r["text"].index("{artista}") for r in rows)
        assert min(orders.values()) >= len(rows) * 0.20, (category, orders)
        print(f"{category}: {len(rows)}, med={statistics.median(seconds):.2f}s p95={p95(seconds):.2f}s max={max(seconds):.2f}s <=8s={within8:.1%}")

    welcome = [len(r["text"]) / 15.0 for r in current if r["category"] == "greeting"]
    assert 5.0 <= statistics.median(welcome) <= 8.0, statistics.median(welcome)
    assert p95(welcome) <= 8.5, p95(welcome)
    assert max(welcome) <= 9.0, max(welcome)
    print(f"greeting: {len(welcome)}, med={statistics.median(welcome):.2f}s p95={p95(welcome):.2f}s max={max(welcome):.2f}s")
    print("HiQore 3.5.10 authoritative Lyra banks (4800+4800+174+143) and exact SHA-256 hashes verified.")

if __name__ == "__main__":
    main()
