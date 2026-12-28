#!/usr/bin/env python3
"""Validate the 3.5.8 editorial bank and, optionally, its exact APK copy."""
import argparse
from collections import Counter
import csv
import io
from pathlib import Path
import re
import unicodedata
from zipfile import ZipFile

ASSET = Path("app/src/main/assets/fm_personality/lyra_4800.tsv")
APK_ASSET = "assets/fm_personality/lyra_4800.tsv"
FIELDS = (
    "id", "category", "bands", "profiles", "emotion", "semantic_family",
    "secondary_family", "idea_a", "idea_b", "required_evidence", "text",
)
CATEGORY_COUNTS = {
    "song": 2400, "temporal": 800, "greeting": 600,
    "context": 400, "fact": 300, "weather": 300,
}
PREFIX = {
    "song": "SON", "temporal": "TEM", "greeting": "GRE",
    "context": "CON", "fact": "FAC", "weather": "WEA",
}
BANDS = ("dawn", "morning", "afternoon", "night")
MARKERS = {
    "song": ("artista", "canción"), "temporal": ("artista", "canción"),
    "greeting": (), "context": ("dato",), "fact": ("dato",), "weather": ("clima",),
}
EVIDENCE = frozenset("""
    cancion_confirmada ninguno clima_verificado dato_grabacion_verificado
    dato_verificado dato_instrumento_verificado dato_historico_verificado
    energia_alta dato_artista_verificado dato_album_verificado
    dato_teoria_verificado dato_genero_verificado cambio_ambiente_confirmado
    epoca_verificada energia_baja favorita_confirmada nuevo_para_sesion
    viento_reportado temperatura_disponible lluvia_reportada
    dato_musical_verificado alerta_meteorologica_verificada
""".split())


def fail(message):
    raise ValueError(message)


def normalized(text):
    return "".join(
        char for char in unicodedata.normalize("NFD", text.casefold())
        if char.isalnum()
    )


def validate(data):
    stream = io.StringIO(data.decode("utf-8"), newline="")
    reader = csv.DictReader(stream, delimiter="\t", strict=True)
    if tuple(reader.fieldnames or ()) != FIELDS:
        fail("Invalid editorial TSV header")
    counts = Counter()
    bands = Counter()
    ids, phrases, pairs = set(), set(), set()
    for row in reader:
        line = reader.line_num
        if None in row or any(not value or value != value.strip() for value in row.values()):
            fail(f"Missing, extra, empty or untrimmed field at line {line}")
        if any(any(unicodedata.category(ch).startswith("C") for ch in field)
               for field in row.values()):
            fail(f"Control character at line {line}")
        category = row["category"]
        if category not in CATEGORY_COUNTS:
            fail(f"Unexpected category at line {line}: {category}")
        counts[category] += 1
        row_id = row["id"]
        if not re.fullmatch(rf"LY-{PREFIX[category]}-\d{{4}}", row_id) or row_id in ids:
            fail(f"Invalid or duplicate ID at line {line}: {row_id}")
        ids.add(row_id)
        band = row["bands"]
        if band not in (BANDS if category in ("temporal", "greeting") else ("all",)):
            fail(f"Invalid band: {row_id}")
        bands[category, band] += 1
        if row["profiles"] != "compatible" or row["required_evidence"] not in EVIDENCE:
            fail(f"Unsupported profile or evidence: {row_id}")
        if not re.fullmatch(r"I[0-9a-f]{12}", row["idea_a"]):
            fail(f"Malformed primary idea: {row_id}")
        if (row["secondary_family"] == "none") != (row["idea_b"] == "NONE"):
            fail(f"Inconsistent second family and idea: {row_id}")
        if row["idea_b"] != "NONE" and not re.fullmatch(r"I[0-9a-f]{12}", row["idea_b"]):
            fail(f"Malformed secondary idea: {row_id}")
        pair = (row["idea_a"], row["idea_b"])
        if pair in pairs:
            fail(f"Repeated idea pair: {row_id}")
        pairs.add(pair)
        text = row["text"]
        if tuple(sorted(re.findall(r"\{([^{}]+)\}", text))) != MARKERS[category]:
            fail(f"Incorrect interpolation markers: {row_id}")
        if re.search(r"[{}]", re.sub(r"\{[^{}]+\}", "", text)):
            fail(f"Malformed interpolation markers: {row_id}")
        canonical = normalized(text)
        if not canonical or len(text) > 220 or canonical in phrases:
            fail(f"Blank, oversized or normalized duplicate phrase: {row_id}")
        phrases.add(canonical)

    if counts != CATEGORY_COUNTS:
        fail(f"Incorrect category counts: {dict(counts)}")
    expected_bands = {
        (category, band): count // 4
        for category, count in CATEGORY_COUNTS.items()
        if category in ("temporal", "greeting")
        for band in BANDS
    }
    expected_bands.update({
        (category, "all"): count
        for category, count in CATEGORY_COUNTS.items()
        if category not in ("temporal", "greeting")
    })
    if bands != expected_bands:
        fail(f"Incorrect category/daypart distribution: {dict(bands)}")
    if len(ids) != 4800 or len(phrases) != 4800:
        fail("Expected exactly 4800 unique IDs and normalized phrases")
    for category, count in CATEGORY_COUNTS.items():
        expected = {f"LY-{PREFIX[category]}-{num:04d}" for num in range(1, count + 1)}
        if not expected <= ids:
            fail(f"Missing stable ID sequence: {category}")
    print("Active Lyra 3.5.8 bank verified: " + ", ".join(
        f"{category}={counts[category]}" for category in CATEGORY_COUNTS
    ) + "; 4800 unique IDs, normalized phrases and idea pairs.")
    print("Daypart distribution verified; no hour/news bank categories.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--asset", type=Path, default=ASSET)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    try:
        data = args.asset.read_bytes()
        validate(data)
        if args.apk is not None:
            with ZipFile(args.apk) as apk:
                if apk.namelist().count(APK_ASSET) != 1 or apk.read(APK_ASSET) != data:
                    fail("Packaged editorial bank does not exactly match validated source")
            print(f"APK editorial bank verified: {APK_ASSET}")
    except (OSError, UnicodeError, csv.Error, ValueError, KeyError) as error:
        parser.exit(1, f"Lyra editorial bank validation failed: {error}\n")


if __name__ == "__main__":
    main()
