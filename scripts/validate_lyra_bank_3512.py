#!/usr/bin/env python3
"""Validate the approved 3.5.12 editorial payload and exact packaged assets."""
import argparse
import csv
import hashlib
import io
import json
import re
import statistics
import unicodedata
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

ASSET = Path("app/src/main/assets/fm_personality")
MANIFEST_NAME = "lyra_3512_manifest.json"
MANIFEST_HASH = "d3c3f4827d23e8b01d3ab5ae92fc0cb465840880370d101cda62353bd4453941"
HASHES = {
    "lyra_3512_editorial_policy_v3.tsv": "312daf1dd1513bc29f48d03ae4da9ef2d72786e6c928b1c57530fbc471ed2854",
    "lyra_3512_editorial.tsv": "e1e9c8f54cde4aa52e0bd745e4e0d7a5ff4354d6f12b4e4e8f10f06c08b8b601",
    "lyra_interactive.tsv": "7b7f0298a6daf87cdd1f861cd16b696e36c4acf181afa4a1133ef842c9686f96",
    "lyra_commands_v2.tsv": "a6b99e0ee6c6bac2e489a31fcaa3b4d6bd661a61de52027544d6d1f794207196",
    "lyra_3512_migration.tsv": "de99403c0739a89603851dd850207a0124953114d699c8de9740f17263da71f9",
    "lyra_3512_context_policy.tsv": "447f1d653ee99b627021b182c0c45861580c653556f19e3ef5305ead0ccfc0e3",
}
ARCHIVE_HASHES = {
    "lyra_4800.tsv": "2873c66d0bc021eb2e5c840b70288b6839be188e26350cab90f9d7d63c487e15",
    "lyra_context_policy.tsv": "06d0af6a9d4071f37eef4146963162ef3e768ef98d3979b333e1e259f0f98252",
}
COUNTS = {"song": 1619, "temporal": 345, "greeting": 433, "context": 400, "fact": 300, "weather": 300}
PREFIX = dict(zip(COUNTS, ("SON", "TEM", "GRE", "CON", "FAC", "WEA")))
SLOTS = {"song": ("artista", "canción"), "temporal": ("artista", "canción"),
         "greeting": (), "context": ("dato",), "fact": ("dato",), "weather": ("clima",)}
BANK_FIELDS = ("id", "category", "bands", "profiles", "emotion", "semantic_family",
               "secondary_family", "idea_a", "idea_b", "required_evidence", "text")
CONTEXT_FIELDS = ("id", "allowed_contexts", "intent", "spoken_anchor_a",
                  "spoken_anchor_b", "min_song_gap", "weather_guard")
POLICY_FIELDS = ("id", "concept", "topic_group", "facade", "preferred_moods", "order",
                 "idea", "source", "required_evidence", "genre_hint")
MIGRATION_FIELDS = ("new_id", "concept", "old_source_id", "old_idea_a", "old_idea_b",
                    "old_spoken_anchor_a", "old_spoken_anchor_b", "rule")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def read(data, fields=None):
    reader = csv.DictReader(io.StringIO(data.decode("utf-8"), newline=""), delimiter="\t", strict=True)
    if fields is not None:
        assert tuple(reader.fieldnames or ()) == fields, reader.fieldnames
    rows = list(reader)
    for row in rows:
        assert None not in row and all(v and v == v.strip() for v in row.values()), row
        assert all(not any(unicodedata.category(c).startswith("C") for c in v) for v in row.values())
    return rows


def unique(rows, name):
    values = {row[name] for row in rows}
    assert len(values) == len(rows), f"Duplicate {name}"
    return values


def canonical(text):
    return "".join(c for c in unicodedata.normalize("NFD", text.casefold()) if c.isalnum())


def validate_candidate(data, manifest_data):
    assert sha(manifest_data) == MANIFEST_HASH, "Original approved candidate manifest changed"
    manifest = json.loads(manifest_data)
    assert manifest["base"] == "27727178ee2c6abd9ba990c26a23a3b898e6ae11"
    assert manifest["checkpoint_a"] == "20baffce130e337c9d55a87a1bfe67ae8bc11d3b"
    assert manifest["files"] == HASHES
    assert manifest["category_counts"] == COUNTS
    assert manifest["editorial_selected"] == 2397 and manifest["total_active_if_approved"] == 3397
    for name, expected in HASHES.items():
        assert sha(data[name]) == expected, f"SHA-256 mismatch: {name}"

    bank = read(data["lyra_3512_editorial.tsv"], BANK_FIELDS)
    contexts = read(data["lyra_3512_context_policy.tsv"], CONTEXT_FIELDS)
    v3 = read(data["lyra_3512_editorial_policy_v3.tsv"], POLICY_FIELDS)
    migration = read(data["lyra_3512_migration.tsv"], MIGRATION_FIELDS)
    bank_ids = unique(bank, "id")
    expected_ids = {f"LY-{PREFIX[cat]}-{n:04d}" for cat, count in COUNTS.items() for n in range(1, count + 1)}
    assert bank_ids == expected_ids and len(bank) == 3397
    assert Counter(row["category"] for row in bank) == COUNTS
    assert len({canonical(row["text"]) for row in bank}) == 3397
    assert len({(row["idea_a"], row["idea_b"]) for row in bank}) == 3397
    indexed = {row["id"]: row for row in bank}
    editorial = [row for row in bank if row["category"] in ("song", "temporal", "greeting")]
    editorial_ids = {row["id"] for row in editorial}
    assert len(editorial_ids) == 2397
    assert Counter(f'{row["category"]}/{row["bands"]}' for row in editorial) == manifest["editorial_by_band"]
    assert unique(contexts, "id") == bank_ids and len(contexts) == 3397
    assert unique(v3, "id") == editorial_ids and len(v3) == 2397
    for field in ("concept", "idea", "source"):
        unique(v3, field)
    assert len({row["spoken_anchor_a"] for row in contexts if row["id"] in editorial_ids}) == 2397
    assert Counter(row["facade"] for row in v3) == manifest["facets"]
    order_counts = Counter()
    for row in bank:
        text = row["text"]
        category = row["category"]
        assert row["profiles"] == "compatible"
        assert tuple(sorted(re.findall(r"\{([^{}]+)\}", text))) == SLOTS[category], row["id"]
        assert not re.search(r"[{}]", re.sub(r"\{[^{}]+\}", "", text)), row["id"]
        assert re.fullmatch(r"I[0-9a-f]{12}", row["idea_a"]), row["id"]
        assert row["idea_b"] == "NONE" or re.fullmatch(r"I[0-9a-f]{12}", row["idea_b"]), row["id"]
        assert len(text) <= 220 and canonical(text)
    for policy in v3:
        row = indexed[policy["id"]]
        assert policy["idea"] == row["idea_a"]
        assert policy["topic_group"] == row["semantic_family"]
        assert policy["facade"] == row["secondary_family"]
        assert policy["required_evidence"] == row["required_evidence"]
        if row["category"] == "greeting":
            assert policy["order"] == "none"
        else:
            order = "artist_first" if row["text"].index("{artista}") < row["text"].index("{canción}") else "title_first"
            assert order == policy["order"]
            order_counts[f'{row["category"]}/{row["bands"]}/{order}'] += 1
    assert order_counts == manifest["order_counts"]
    assert len(migration) == 131 and unique(migration, "new_id") <= editorial_ids
    by_policy = {row["id"]: row for row in v3}
    for row in migration:
        assert row["concept"] == by_policy[row["new_id"]]["concept"]
        assert row["rule"] == "preserve_heard_conservatively_if_source_was_heard"
    assert len(read(data["lyra_interactive.tsv"])) == 174
    assert len(read(data["lyra_commands_v2.tsv"])) == 143
    for cat in ("song", "temporal", "greeting"):
        times = sorted((len(re.sub(r"\{[^{}]+\}", "", row["text"])) + (0 if cat == "greeting" else 28)) / 15.0
                       for row in editorial if row["category"] == cat)
        stats = manifest["duration"][cat]
        assert round(statistics.median(times), 2) == stats["median"]
        assert round(times[int(0.95 * len(times))], 2) == stats["p95"]
        assert round(max(times), 2) == stats["max"] and max(times) <= 10
        print(f"{cat}: {len(times)} rows, estimated med={stats['median']}s p95={stats['p95']}s max={stats['max']}s")
    print("Active 3.5.12 payload: 3397 exact unique records, 2397 editorial metadata rows and 131 migration rows.")
    return bank, contexts, migration


def validate_archive(data, bank, contexts, migration):
    for name, expected in ARCHIVE_HASHES.items():
        assert sha(data[name]) == expected, f"Legacy archive SHA-256 mismatch: {name}"
    old = {row["id"]: row for row in read(data["lyra_4800.tsv"], BANK_FIELDS)}
    old_context = {row["id"]: row for row in read(data["lyra_context_policy.tsv"], CONTEXT_FIELDS)}
    current_context = {row["id"]: row for row in contexts}
    for row in bank:
        if row["category"] in ("context", "fact", "weather"):
            assert row == old[row["id"]], row["id"]
            assert current_context[row["id"]] == old_context[row["id"]], row["id"]
    for mapping in migration:
        original = old[mapping["old_source_id"]]
        policy = old_context[mapping["old_source_id"]]
        assert mapping["old_idea_a"] == original["idea_a"]
        assert mapping["old_idea_b"] == original["idea_b"]
        assert mapping["old_spoken_anchor_a"] == policy["spoken_anchor_a"]
        assert mapping["old_spoken_anchor_b"] == policy["spoken_anchor_b"]
    print("Verified 1000 informative records and context policies unchanged; legacy archive and migration sources match.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    names = (*HASHES, *ARCHIVE_HASHES, MANIFEST_NAME)
    data = {name: (ASSET / name).read_bytes() for name in names}
    bank, contexts, migration = validate_candidate(data, data[MANIFEST_NAME])
    validate_archive(data, bank, contexts, migration)
    if args.apk is not None:
        with ZipFile(args.apk) as apk:
            for name in names:
                asset = "assets/fm_personality/" + name
                assert apk.namelist().count(asset) == 1 and apk.read(asset) == data[name], asset
        print("Verified exact signed APK editorial payload and preserved archive.")


if __name__ == "__main__":
    main()
