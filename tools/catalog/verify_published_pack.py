#!/usr/bin/env python3
"""Validate published metadata and a host-side SQLite model of the Android index.
Not an Android instrumentation test or live streaming availability check."""
import csv
import gzip
import hashlib
import json
import pathlib
import sqlite3
import sys
import tempfile
import time
import unicodedata

root=pathlib.Path(sys.argv[1])
m=json.loads((root/"manifest.json").read_text())
p=root/"mochi-catalog.tsv.gz"
latam = sys.argv[2:] == ["--latam"]
assert not sys.argv[2:] or latam, "Unknown catalog profile"
pin = "1aa4e8821f9f98b774b65fc8a417d7cab287e97e53608f1851890a2dd81375a2" if latam else "d9b2bd131f844195ba3910df0c068f0254e58b528c140bbd5155f02cbb7f497b"
expected_rows, expected_bytes = (777722, 28807404) if latam else (754985, 27984749)
assert m["schema"]==2 and m["snapshot"]=="2026-12-03" and m["license"]=="CC0-1.0"
assert m["rows"]==expected_rows and m["sha256"]==pin and m["bytes"]==p.stat().st_size==expected_bytes
if latam:
    assert m["profile"]=="latam" and m["regional_artist_count"]==119 and m["regional_target_count"]==122
    assert len(m["regional_artist_rows"])==119
with p.open("rb") as f:
    assert hashlib.file_digest(f,"sha256").hexdigest()==pin

def norm(s):
    text=unicodedata.normalize("NFD",s.lower())
    return " ".join("".join(c if unicodedata.category(c)[0] in "LN" else " "
                             for c in text if unicodedata.category(c)[0]!="M").split())

start=time.perf_counter()
with tempfile.TemporaryDirectory() as tmp:
    dbpath=pathlib.Path(tmp)/"index.sqlite"
    with sqlite3.connect(dbpath) as db:
        db.execute("CREATE TABLE tracks(title TEXT NOT NULL,artist TEXT NOT NULL,title_key TEXT NOT NULL,artist_key TEXT NOT NULL,album TEXT NOT NULL,album_key TEXT NOT NULL,mbid TEXT NOT NULL,UNIQUE(title_key,artist_key,album_key,mbid))")
        batch=[]
        raw=0
        with gzip.open(p,"rt",encoding="utf-8",newline="") as f:
            assert f.readline().rstrip("\n")=="title\tartist\talbum\tmbid"
            for line in f:
                fields=line.rstrip("\n").split("\t")
                assert len(fields)==4 and all(len(s)<=500 for s in fields)
                title,artist,album,mbid=fields
                raw+=1
                t,a=norm(title),norm(artist)
                if t and a:
                    batch.append((title,artist,t,a,album,norm(album),mbid))
                if len(batch)>=1000:
                    db.executemany("INSERT OR IGNORE INTO tracks VALUES(?,?,?,?,?,?,?)",batch)
                    db.commit()
                    batch.clear()
            if batch:
                db.executemany("INSERT OR IGNORE INTO tracks VALUES(?,?,?,?,?,?,?)",batch)
        assert raw==m["rows"]
        db.execute("CREATE INDEX tracks_album ON tracks(album_key)")
        db.execute("CREATE INDEX tracks_artist ON tracks(artist_key,title_key)")
        db.commit()
        count=db.execute("SELECT count(*) FROM tracks").fetchone()[0]
        assert count >= (770000 if latam else 740000)
        assert db.execute("PRAGMA quick_check").fetchone()[0]=="ok"
        assert dbpath.stat().st_size<1024**3
        query="SELECT DISTINCT title,artist FROM tracks WHERE title_key=? AND artist_key>=? AND artist_key<? LIMIT 41"
        for title,artist in [("mia","eddie santiago"),("one dance","drake"),("in the end","linkin park")]:
            params=(title,artist[:3],artist[:3]+"\uffff")
            rows=db.execute(query,params).fetchall()
            assert any(norm(a)==artist or norm(a).startswith(artist+" ") for _,a in rows), (title,artist)
            print("Reference metadata found:",title,artist,"candidate rows",len(rows))
        if latam:
            for artist in ("corazon serrano", "grupo 5", "agua marina", "armonia 10", "romeo santos"):
                found = db.execute("SELECT count(*) FROM tracks WHERE artist_key=?", (artist,)).fetchone()[0]
                assert found > 0, artist
                print("Regional index coverage:", artist, found)
        plan=db.execute("EXPLAIN QUERY PLAN "+query,("mia","edd","edd\uffff")).fetchall()
        assert any("SEARCH" in str(row) and "INDEX" in str(row) for row in plan),plan
        artist_plan=db.execute("EXPLAIN QUERY PLAN SELECT DISTINCT title,artist FROM tracks WHERE artist_key=? AND title_key>? ORDER BY title_key LIMIT 24",("eddie santiago","mia")).fetchall()
        assert any("tracks_artist" in str(row) for row in artist_plan),artist_plan
        t=time.perf_counter()
        for _ in range(200):
            db.execute(query,("mia","edd","edd\uffff")).fetchall()
        print(json.dumps({"source_rows":raw,"indexed_rows":count,"sqlite_bytes":dbpath.stat().st_size,
                          "host_build_seconds":round(time.perf_counter()-start,3),
                          "host_mean_query_ms":round((time.perf_counter()-t)*1000/200,4)}))
