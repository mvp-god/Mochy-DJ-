#!/usr/bin/env python3
"""Produce an importable, deterministic CC0 metadata subset; never fetch audio.
Source format: https://musicbrainz.org/doc/Canonical_MusicBrainz_data
"""
import argparse
import csv
import gzip
import hashlib
import io
import json
import pathlib
import re
import subprocess
import tarfile
import unicodedata
import collections

SOURCE = "https://data.metabrainz.org/pub/musicbrainz/canonical_data/musicbrainz-canonical-dump-20261203-080003/musicbrainz-canonical-dump-20261203-080003.tar.zst"
COLUMNS = ("id", "artist_credit_id", "artist_mbids", "artist_credit_name",
           "release_mbid", "release_name", "recording_mbid", "recording_name",
           "combined_lookup", "score")
ARTISTS = ("Eddie Santiago", "Drake", "Linkin Park", "Aventura", "Romeo Santos",
           "Juan Luis Guerra", "Prince Royce", "Monchy & Alexandra", "Héctor Lavoe",
           "Marc Anthony", "Galy Galiano", "Grupo 5", "Agua Marina", "Armonía 10",
           "Los Mirlos", "Los Shapis", "Dina Páucar", "Flor Pucarina",
           "Chacalón", "Tego Calderón", "Daddy Yankee", "Shakira", "Bad Bunny",
           "Michael Jackson", "The Beatles", "Queen", "Metallica", "Daft Punk")
MBID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
def norm(s):
    return " ".join(re.sub(r"[^\w]+", " ", "".join(c for c in unicodedata.normalize("NFKD",s.casefold()) if not unicodedata.combining(c))).split())
TARGETS = {norm(a) for a in ARTISTS}
# Curated coverage targets, not a country/genre classification or popularity ranking.
# Exact normalized full credits only for additional targets to avoid prefix collisions.
LATAM_ARTISTS = (
    "Los Kjarkas", "Gian Marco", "Pedro Suárez-Vértiz", "Eva Ayllón", "Susana Baca",
    "Lucha Reyes", "Los Destellos", "Bareto", "Mar de Copas", "Libido", "Río",
    "Corazón Serrano", "Hermanos Yaipén", "Deyvis Orosco", "Marisol",
    "Raúl Romero", "Daniel F", "Miki González", "Tania Libertad", "Pelo d'Ambrosio",
    "William Luna", "Los Compadres", "Celia Cruz", "Rubén Blades", "Willie Colón",
    "Gilberto Santa Rosa", "Víctor Manuelle", "Jerry Rivera", "Frankie Ruiz",
    "Tito Nieves", "La India", "Oscar D'León", "Grupo Niche", "Guayacán Orquesta",
    "Joe Arroyo", "Fruko y sus Tesos", "Carlos Vives", "Juanes", "Bomba Estéreo",
    "Fonseca", "Maluma", "J Balvin", "Karol G", "Feid", "Manuel Turizo",
    "Luis Miguel", "Juan Gabriel", "José José", "Vicente Fernández", "Marco Antonio Solís",
    "Los Bukis", "Los Ángeles Azules", "Los Tigres del Norte", "Maná", "Caifanes",
    "Café Tacvba", "Natalia Lafourcade", "Julieta Venegas", "Christian Nodal",
    "Selena", "Gloria Estefan", "Chayanne", "Ricky Martin", "Wisin & Yandel",
    "Don Omar", "Nicky Jam", "Ozuna", "Rauw Alejandro", "Myke Towers", "Residente",
    "Zion & Lennox", "Héctor & Tito", "Ivy Queen", "Ana Gabriel", "Ricardo Arjona",
    "Soda Stereo", "Gustavo Cerati", "Charly García", "Fito Páez", "Mercedes Sosa",
    "Los Fabulosos Cadillacs", "Los Auténticos Decadentes", "Ráfaga", "Damas Gratis",
    "Miranda!", "Duki", "Bizarrap", "Nicki Nicole", "Los Prisioneros", "Mon Laferte",
    "Los Bunkers", "Violeta Parra", "Ana Tijoux", "Jorge Drexler", "No Te Va Gustar",
    "Cuarteto de Nos", "Armonía 10", "Los Palmeras", "Américo", "Rombai",
    "José Luis Rodríguez", "Ricardo Montaner", "Franco de Vita", "Servando & Florentino",
    "El Gran Combo de Puerto Rico", "Wilfrido Vargas", "Johnny Ventura", "Milly Quezada",
    "Anthony Santos", "Raulín Rodríguez", "Frank Reyes", "Zacarías Ferreira", "Luis Vargas",
    "João Gilberto", "Caetano Veloso", "Gilberto Gil", "Marisa Monte", "Anitta",
    "Roberto Carlos", "Chico Buarque", "Tim Maia", "Ivete Sangalo", "Seu Jorge",
)
LATAM_TARGETS = {norm(a) for a in LATAM_ARTISTS} - TARGETS
REQUIRED = {("mia","eddie santiago"),("one dance","drake"),("in the end","linkin park")}

def clean(s):
    return " ".join(s.split())[:500]

def verify(path, digestfile):
    expected = digestfile.read_text("ascii").split()[0].lower()
    if not re.fullmatch("[0-9a-f]{64}", expected):
        raise ValueError("invalid upstream SHA-256")
    with path.open("rb") as f:
        got = hashlib.file_digest(f,"sha256").hexdigest()
    if got != expected:
        raise ValueError("upstream checksum mismatch")
    return got

class SequentialMember(io.RawIOBase):
    """Adapt a non-seekable streaming tar member to the text decoder."""
    def __init__(self, member):
        super().__init__()
        self.member = member

    def readable(self):
        return True

    def readinto(self, buffer):
        chunk = self.member.read(len(buffer))
        buffer[:len(chunk)] = chunk
        return len(chunk)

def convert(reader, target, limit, require_real=True, profile="global"):
    if profile not in ("global", "latam"):
        raise ValueError("unknown catalog profile")
    rows = csv.reader(reader)
    first = next(rows)
    if set(COLUMNS).issubset(first):
        positions = {key:first.index(key) for key in COLUMNS}
    elif len(first) == len(COLUMNS) and first[0].isdigit():
        positions = {key:i for i,key in enumerate(COLUMNS)}
        from itertools import chain
        rows = chain([first], rows)
    else:
        raise ValueError("unrecognized canonical CSV schema")
    seen = set()
    covered = set()
    chosen = collections.Counter()
    base_count = 0
    total = 0
    with target.open("wb") as raw, gzip.GzipFile(fileobj=raw,mode="wb",mtime=0,filename="") as gz:
        gz.write(b"title\tartist\talbum\tmbid\n")
        for row in rows:
            if len(row) != len(positions):
                raise ValueError("unexpected column count")
            title, artist, album, mbid = (clean(row[positions[k]]) for k in ("recording_name","artist_credit_name","release_name","recording_mbid"))
            if not title or not artist or not MBID.fullmatch(mbid.lower()):
                continue
            t, a = norm(title), norm(artist)
            if not t or not a:
                continue
            # Exact leading credit only. Targeted artist coverage is additional to
            # the bounded source-order subset; not a popularity ranking.
            first_words = a.split()
            target_artist = next((" ".join(first_words[:n]) for n in range(min(5,len(first_words)),0,-1)
                                  if " ".join(first_words[:n]) in TARGETS), None)
            if profile == "latam" and a in LATAM_TARGETS:
                target_artist = a
            required = next(((t, name) for (song,name) in REQUIRED if t == song and (a == name or a.startswith(name+" "))), None)
            priority = target_artist is not None and chosen[target_artist] < 800
            if base_count >= limit and not priority and required not in (REQUIRED - covered):
                continue
            identity = (t,a,norm(album),mbid)
            if identity in seen:
                continue
            seen.add(identity)
            gz.write(("\t".join((title,artist,album,mbid.lower()))+"\n").encode("utf-8"))
            total += 1
            if base_count < limit:
                base_count += 1
            if target_artist:
                chosen[target_artist] += 1
            if required:
                covered.add(required)
    if require_real and (base_count < limit or covered != REQUIRED):
        raise ValueError(f"insufficient coverage: rows={total}, examples={covered}")
    return total, sorted(covered), dict(chosen)

def selftest():
    import tempfile
    with tempfile.TemporaryDirectory() as tmp:
        out = pathlib.Path(tmp)/"test.tsv.gz"
        inp = io.StringIO()
        w = csv.writer(inp)
        w.writerow(COLUMNS)
        w.writerow(["1","2","{}","Eddie Santiago","", "Album","00000000-0000-0000-0000-000000000001","Mía","","1"])
        w.writerow(["2","2","{}","Eddie Santiago","", "Album","00000000-0000-0000-0000-000000000001","Mía","","1"])
        inp.seek(0)
        n,c,_ = convert(inp,out,10,False)
        assert n == 1 and c == [("mia","eddie santiago")]
        assert gzip.open(out,"rt",encoding="utf-8").read().splitlines()[1].startswith("Mía\tEddie Santiago")
        # Exercise the same non-seekable TAR path used in production, including
        # multiline quoted fields and UTF-8. StringIO alone missed this bug.
        payload = io.StringIO(newline="")
        writer = csv.writer(payload)
        writer.writerow(COLUMNS)
        writer.writerow(["1","2","{}","Eddie Santiago","", "Album,\nsegunda línea","00000000-0000-0000-0000-000000000001","Mía","","1"])
        raw = payload.getvalue().encode("utf-8")
        archive = io.BytesIO()
        with tarfile.open(fileobj=archive,mode="w") as tar:
            info = tarfile.TarInfo("canonical_musicbrainz_data.csv")
            info.size = len(raw)
            tar.addfile(info,io.BytesIO(raw))
        archive.seek(0)
        with tarfile.open(fileobj=archive,mode="r|") as tar:
            for member in tar:
                with tar.extractfile(member) as data, io.TextIOWrapper(io.BufferedReader(SequentialMember(data)),encoding="utf-8",newline="") as reader:
                    n,c,_ = convert(reader,out,10,False)
                    assert n == 1 and c == [("mia","eddie santiago")]
        assert "Album, segunda línea" in gzip.open(out,"rt",encoding="utf-8").read()
        sample = io.StringIO()
        writer = csv.writer(sample)
        writer.writerow(COLUMNS)
        for i, name in enumerate(("Unrelated", "Corazón Serrano", "Corazón Serrano Tribute"), 1):
            writer.writerow([str(i),"2","{}",name,"","Album",f"00000000-0000-0000-0000-{i:012d}","Tema","","1"])
        payload = sample.getvalue()
        n, _, _ = convert(io.StringIO(payload), out, 1, False)
        assert n == 1
        n, _, counts = convert(io.StringIO(payload), out, 1, False, "latam")
        assert n == 2 and counts["corazon serrano"] == 1
        assert "Tribute" not in gzip.open(out,"rt",encoding="utf-8").read()
        print("Synthetic catalog conversion, regional coverage and non-seekable TAR checks passed")

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--self-test",action="store_true")
    p.add_argument("--archive",type=pathlib.Path)
    p.add_argument("--checksum",type=pathlib.Path)
    p.add_argument("--output",type=pathlib.Path,default=pathlib.Path("catalog-output"))
    p.add_argument("--limit",type=int,default=750000)
    p.add_argument("--profile",choices=("global","latam"),default="global")
    args=p.parse_args()
    if args.self_test:
        selftest()
        return
    if not args.archive or not args.checksum or not 10000 <= args.limit <= 1000000:
        p.error("verified archive, checksum and bounded row limit required")
    upstream_sha = verify(args.archive,args.checksum)
    args.output.mkdir(parents=True,exist_ok=True)
    output=args.output/"mochi-catalog.tsv.gz"
    proc=subprocess.Popen(["zstd","-dc",str(args.archive)],stdout=subprocess.PIPE)
    found=False
    try:
        with tarfile.open(fileobj=proc.stdout,mode="r|") as tar:
            for member in tar:
                if member.isfile() and pathlib.PurePosixPath(member.name).name == "canonical_musicbrainz_data.csv":
                    if found:
                        raise ValueError("duplicate canonical CSV")
                    found=True
                    with tar.extractfile(member) as data, io.TextIOWrapper(io.BufferedReader(SequentialMember(data)),encoding="utf-8",newline="") as reader:
                        n,coverage,artists=convert(reader,output,args.limit,profile=args.profile)
        # tarfile stops at the end marker; drain any remaining padding before
        # waiting so the decompressor cannot block on a full stdout pipe.
        while proc.stdout.read(1024 * 1024):
            pass
        if proc.wait() != 0 or not found:
            raise ValueError("failed to read canonical CSV")
    finally:
        if proc.poll() is None:
            proc.terminate()
            proc.wait()
    with output.open("rb") as f:
        digest=hashlib.file_digest(f,"sha256").hexdigest()
    if output.stat().st_size > 512*1024*1024:
        raise ValueError("package exceeds app download limit")
    manifest={"schema":2,"source":"MusicBrainz canonical metadata","license":"CC0-1.0",
              "snapshot":"2026-12-03","source_url":SOURCE,"source_sha256":upstream_sha,
              "file":output.name,"bytes":output.stat().st_size,"sha256":digest,"rows":n,
              "coverage_examples":coverage,"targeted_artist_rows":artists,
              "selection":"bounded source-order subset plus selected artists; not a complete catalog"}
    if args.profile == "latam":
        regional = {a: count for a,count in artists.items() if a in LATAM_TARGETS}
        if len(regional) < 40:
            raise ValueError(f"insufficient curated regional coverage: {len(regional)}")
        manifest.update(profile="latam", regional_artist_rows=regional,
                        regional_artist_count=len(regional), regional_target_count=len(LATAM_TARGETS))
    (args.output/"manifest.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(manifest,ensure_ascii=False))
if __name__=="__main__":
    main()
