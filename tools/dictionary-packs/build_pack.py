#!/usr/bin/env python3
"""Builds Ottershelf's offline Wiktionary packs from kaikki.org's extracts.

kaikki.org publishes en.wiktionary.org as JSON lines, one file per language (wiktextract): every
word of that language with English definitions. This keeps what the reader's Look up sheet shows
(the part of speech, the definitions with one example each, and the word a "form of" definition
points at) in a small SQLite file the app downloads (feature.dictionary, ARCHITECTURE.md):

    meta(key TEXT PRIMARY KEY, value TEXT)
        format=1, kind=wiktionary, lang=<Wiktionary code>, lang_name, name, source=wiktionary:<code>,
        version=<build date>, entries, license
    entries(word TEXT NOT NULL, pos TEXT NOT NULL, senses TEXT NOT NULL)   index on word
        senses: a JSON array of {"g": gloss, "e": example, "t": its translation, "f": form of}

The file is gzipped for the download. Usage:

    build_pack.py <language as kaikki names it> <out dir> [--input file.jsonl.gz]

prints one JSON line describing the pack (for index.json). Standard library only.
"""

import argparse
import datetime
import gzip
import hashlib
import json
import os
import shutil
import sqlite3
import sys
import urllib.parse
import urllib.request
import unicodedata

KAIKKI = "https://kaikki.org/dictionary/{dir}/kaikki.org-dictionary-{file}.jsonl.gz"
LICENSE = "Wiktionary, CC BY-SA 4.0 and GFDL; extracted by kaikki.org (wiktextract)"
USER_AGENT = "Ottershelf dictionary pack builder (https://github.com/redmundmcmund/ottershelf)"

# The definitions kept per entry (the sheet shows four and counts the rest).
MAX_SENSES = 10
MAX_EXAMPLE = 300

# wiktextract's part of speech codes as en.wiktionary's headings (what the online answer says).
POS = {
    "noun": "Noun", "verb": "Verb", "adj": "Adjective", "adv": "Adverb", "name": "Proper noun",
    "pron": "Pronoun", "prep": "Preposition", "postp": "Postposition", "conj": "Conjunction",
    "intj": "Interjection", "num": "Numeral", "det": "Determiner", "article": "Article",
    "particle": "Particle", "prefix": "Prefix", "suffix": "Suffix", "infix": "Infix",
    "interfix": "Interfix", "circumfix": "Circumfix", "affix": "Affix", "phrase": "Phrase",
    "prep_phrase": "Prepositional phrase", "proverb": "Proverb", "abbrev": "Abbreviation",
    "character": "Letter", "symbol": "Symbol", "contraction": "Contraction",
    "classifier": "Classifier", "counter": "Counter", "punct": "Punctuation mark",
    "romanization": "Romanization", "adnominal": "Adnominal", "combining_form": "Combining form",
}
SKIPPED_POS = {"soft-redirect", "hard-redirect"}


def pos_name(code):
    return POS.get(code) or code.replace("_", " ").capitalize()


def example_of(sense):
    """The first short example (an example before a quotation), as (text, translation)."""
    best = None
    for ex in sense.get("examples") or []:
        text = (ex.get("text") or "").strip()
        if not text or len(text) > MAX_EXAMPLE:
            continue
        translation = (ex.get("translation") or ex.get("english") or "").strip()
        if ex.get("type") != "quotation":
            return text, translation
        if best is None:
            best = (text, translation)
    return best or (None, None)


def form_of(sense):
    for key in ("form_of", "alt_of"):
        for target in sense.get(key) or []:
            word = (target.get("word") or "").strip()
            if word and ":" not in word:
                return word
    return None


def senses_of(entry):
    out = []
    for sense in entry.get("senses") or []:
        glosses = sense.get("raw_glosses") or sense.get("glosses")
        if not glosses:
            continue
        gloss = glosses[-1].strip()
        if not gloss:
            continue
        s = {"g": gloss}
        text, translation = example_of(sense)
        if text:
            s["e"] = text
            if translation:
                s["t"] = translation
        target = form_of(sense)
        if target:
            s["f"] = target
        out.append(s)
        if len(out) == MAX_SENSES:
            break
    return out


def download(language, dest):
    url = KAIKKI.format(dir=urllib.parse.quote(language), file=urllib.parse.quote(language.replace(" ", "")))
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request) as response, open(dest, "wb") as out:
        shutil.copyfileobj(response, out, 1 << 20)


def build(language, source, out_dir):
    db_path = os.path.join(out_dir, "pack.sqlite")
    if os.path.exists(db_path):
        os.remove(db_path)
    db = sqlite3.connect(db_path)
    db.execute("PRAGMA journal_mode=OFF")
    db.execute("PRAGMA synchronous=OFF")
    db.execute("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
    db.execute("CREATE TABLE entries(word TEXT NOT NULL, pos TEXT NOT NULL, senses TEXT NOT NULL)")
    code = None
    count = 0
    batch = []
    with gzip.open(source, "rt", encoding="utf-8") as lines:
        for line in lines:
            entry = json.loads(line)
            if entry.get("lang") != language:
                continue
            code = code or entry.get("lang_code")
            word = unicodedata.normalize("NFC", (entry.get("word") or "").strip())
            pos = entry.get("pos") or ""
            if not word or pos in SKIPPED_POS:
                continue
            senses = senses_of(entry)
            if not senses:
                continue
            batch.append((word, pos_name(pos), json.dumps(senses, ensure_ascii=False, separators=(",", ":"))))
            count += 1
            if len(batch) >= 10000:
                db.executemany("INSERT INTO entries VALUES (?, ?, ?)", batch)
                batch.clear()
    db.executemany("INSERT INTO entries VALUES (?, ?, ?)", batch)
    if code is None:
        raise SystemExit(f"No {language} entries in {source}")
    db.execute("CREATE INDEX entries_word ON entries(word)")
    meta = {
        "format": "1",
        "kind": "wiktionary",
        "lang": code,
        "lang_name": language,
        "name": f"{language} (Wiktionary)",
        "source": f"wiktionary:{code}",
        "version": datetime.date.today().isoformat(),
        "entries": str(count),
        "license": LICENSE,
    }
    db.executemany("INSERT INTO meta VALUES (?, ?)", meta.items())
    db.commit()
    db.execute("VACUUM")
    db.close()

    packed = os.path.join(out_dir, f"wiktionary-{code}.sqlite.gz")
    with open(db_path, "rb") as raw, gzip.open(packed, "wb", compresslevel=9) as gz:
        shutil.copyfileobj(raw, gz, 1 << 20)
    unpacked_size = os.path.getsize(db_path)
    os.remove(db_path)
    digest = hashlib.sha256()
    with open(packed, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return {
        "code": code,
        "language": language,
        "file": os.path.basename(packed),
        "size": os.path.getsize(packed),
        "unpacked": unpacked_size,
        "entries": count,
        "sha256": digest.hexdigest(),
        "version": meta["version"],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("language", help="the language as kaikki.org names it (French, Norwegian Bokmål)")
    parser.add_argument("out_dir")
    parser.add_argument("--input", help="a kaikki .jsonl.gz already downloaded")
    args = parser.parse_args()
    os.makedirs(args.out_dir, exist_ok=True)
    source = args.input
    if source is None:
        source = os.path.join(args.out_dir, "source.jsonl.gz")
        download(args.language, source)
    try:
        print(json.dumps(build(args.language, source, args.out_dir), ensure_ascii=False))
    finally:
        if args.input is None and os.path.exists(source):
            os.remove(source)


if __name__ == "__main__":
    sys.exit(main())
