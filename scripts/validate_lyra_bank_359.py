#!/usr/bin/env python3
"""Check stable editorial identity and conservative text-duration targets for 3.5.9."""
from collections import Counter
import argparse, csv, io, re, statistics, subprocess
from pathlib import Path
from validate_lyra_bank_358 import ASSET, validate

BASE = "e5041e57f86dbf0d9e3e089309d1be7f9cae1ff9"
MARKERS = re.compile(r"\{[^}]+\}")
WORDS = re.compile(r"\b\w+\b")

def read(data):
    return list(csv.DictReader(io.StringIO(data.decode("utf-8")), delimiter="\t"))

def p95(values):
    return sorted(values)[int(.95 * len(values)) - 1]

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", type=Path, help="Exact base TSV in a verified checkout")
    args = ap.parse_args()
    data = ASSET.read_bytes()
    original = args.base.read_bytes() if args.base else subprocess.check_output(["git", "show", BASE + ":" + str(ASSET)])
    validate(data)
    validate(original)
    current, before = read(data), read(original)
    assert len(current) == len(before) == 4800
    for new, old in zip(current, before):
        assert {k:v for k,v in new.items() if k != "text"} == {k:v for k,v in old.items() if k != "text"}, new["id"]
        if new["category"] in ("context", "fact", "weather"):
            assert new["text"] == old["text"], new["id"]
    for category in ("song", "temporal"):
        rows = [x for x in current if x["category"] == category]
        # Two-word titles and artists (word count); 28 chars combined for conservative duration model.
        words = [len(WORDS.findall(r["text"].replace("{canción}", "Título completo").replace("{artista}", "Artista musical"))) for r in rows]
        seconds = [(len(MARKERS.sub("",r["text"]))+28)/15.0 for r in rows]
        assert statistics.median(words) <= 8 and p95(words) <= 10, (category, statistics.median(words), p95(words))
        assert sum(t <= 4.0 for t in seconds)/len(seconds) >= .90, category
        assert max(seconds) <= 4.6, category
        orders = Counter(r["text"].index("{canción}") < r["text"].index("{artista}") for r in rows)
        assert min(orders.values()) >= len(rows)*.20, (category, orders)
        print(f"{category}: {len(rows)}, median/p95 words {statistics.median(words):g}/{p95(words)}, estimated median/p95 seconds {statistics.median(seconds):.2f}/{p95(seconds):.2f}, <=4s {sum(t<=4 for t in seconds)/len(seconds):.1%}; orders {dict(orders)}")
    welcome = [len(r["text"])/15.0 for r in current if r["category"] == "greeting"]
    assert all(4.8 <= t <= 7.4 for t in welcome)
    for row in current:
        if row["category"] in ("song", "temporal", "greeting"):
            assert not re.search(r"[?!][.,]|\s[.,]", row["text"]), row["id"]
            assert row["text"].count("¿")==row["text"].count("?") and row["text"].count("¡")==row["text"].count("!"), row["id"]
    print(f"Greetings: median/p95 {statistics.median(welcome):.2f}/{p95(welcome):.2f} estimated seconds; range {min(welcome):.2f}–{max(welcome):.2f}")
    print("Exact 4800 metadata records, unchanged context/fact/weather; text estimates, not measured audio.")

if __name__ == "__main__":
    main()
