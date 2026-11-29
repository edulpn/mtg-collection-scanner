"""Publishes manifest.json: metadata about Scryfall's default_cards bulk file (spec §7.4).

The manifest holds no Scryfall card data: only timestamps, the download URL, a hash and the newest set code.
Uses the standard library only.

    python pipeline/freshness/freshness.py --previous previous.json --out site/manifest.json
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
import tempfile
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable, Iterator

API = "https://api.scryfall.com"
USER_AGENT = "CardScannerPipeline/0.1"
MANIFEST_SCHEMA = 1

# Every field the app's catalog stores except prices: ScryfallCardDto / CardFaceDto in
# shared/data/.../scryfall/ScryfallCardDto.kt. Keep the two lists in sync.
CARD_FIELDS = (
    "id", "oracle_id", "illustration_id", "name", "lang", "set", "set_name", "collector_number", "rarity",
    "finishes", "layout", "frame", "promo", "released_at", "artist", "type_line", "mana_cost", "cmc",
    "color_identity", "legalities", "image_uris",
)
FACE_FIELDS = ("name", "mana_cost", "type_line", "oracle_id", "illustration_id", "artist", "image_uris")


def gameplay_record(card: dict) -> dict | None:
    """The part of a card object the catalog depends on, or None for cards the catalog skips."""
    if card.get("digital"):
        return None
    record = {field: card.get(field) for field in CARD_FIELDS}
    faces = card.get("card_faces")
    if faces:
        record["card_faces"] = [{field: face.get(field) for field in FACE_FIELDS} for face in faces]
    return record


def gameplay_hash(lines: Iterable[str]) -> str:
    """Order-independent hash over every catalog-relevant record. Price-only changes leave it unchanged."""
    digests = []
    for line in lines:
        line = line.strip()
        if not line:
            continue
        record = gameplay_record(json.loads(line))
        if record is None:
            continue
        canonical = json.dumps(record, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
        digests.append(hashlib.sha256(canonical.encode("utf-8")).hexdigest())
    digests.sort()
    total = hashlib.sha256()
    for digest in digests:
        total.update(digest.encode("ascii"))
    return "sha256:" + total.hexdigest()


def recommend(previous: dict | None, bulk_updated_at: str, hash_: str) -> str:
    """Change since the previous manifest. Informational: the app compares with its own state."""
    if previous is None:
        return "full"
    last = previous.get("scryfall", {})
    if last.get("gameplayHash") != hash_:
        return "full"
    if last.get("bulkUpdatedAt") != bulk_updated_at:
        return "prices"
    return "none"


def newest_set(sets: list[dict], today: str) -> dict | None:
    released = [s for s in sets if not s.get("digital") and s.get("released_at") and s["released_at"] <= today]
    if not released:
        return None
    latest = max(released, key=lambda s: s["released_at"])
    return {"code": latest["code"], "releasedAt": latest["released_at"]}


def build_manifest(bulk: dict, hash_: str, previous: dict | None, newest: dict | None, now: datetime) -> dict:
    return {
        "schema": MANIFEST_SCHEMA,
        "generatedAt": now.isoformat(timespec="seconds"),
        "scryfall": {
            "bulkUpdatedAt": bulk["updated_at"],
            "downloadUri": bulk.get("jsonl_download_uri") or bulk["download_uri"],
            "compressedSize": bulk.get("compressed_size"),
            "gameplayHash": hash_,
        },
        "newestSet": newest,
        "recommendation": recommend(previous, bulk["updated_at"], hash_),
        "artIndex": None,
    }


def _open(url: str):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": "application/json;q=0.9,*/*;q=0.8"})
    return urllib.request.urlopen(request, timeout=120)


def _get_json(url: str) -> dict:
    with _open(url) as response:
        return json.load(response)


def _lines(path: Path) -> Iterator[str]:
    with path.open("rb") as raw:
        gzipped = raw.read(2) == b"\x1f\x8b"
    opener = gzip.open if gzipped else open
    with opener(path, "rt", encoding="utf-8") as text:
        yield from text


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--previous", type=Path, help="the previously published manifest.json, if any")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args(argv)

    previous = json.loads(args.previous.read_text()) if args.previous and args.previous.exists() else None
    bulk = _get_json(f"{API}/bulk-data/default_cards")
    sets = _get_json(f"{API}/sets")["data"]

    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "default_cards.jsonl.gz"
        with _open(bulk.get("jsonl_download_uri") or bulk["download_uri"]) as response, path.open("wb") as out:
            while chunk := response.read(1 << 20):
                out.write(chunk)
        hash_ = gameplay_hash(_lines(path))

    now = datetime.now(timezone.utc)
    manifest = build_manifest(bulk, hash_, previous, newest_set(sets, now.date().isoformat()), now)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"recommendation={manifest['recommendation']} {hash_}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
