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
import re
import sys
import tempfile
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from typing import BinaryIO, Iterable, Iterator
from urllib.parse import urlsplit

API = "https://api.scryfall.com"
USER_AGENT = "CardScannerPipeline/0.1"
MANIFEST_SCHEMA = 1
DOWNLOAD_HOST = "data.scryfall.io"
MAX_DOWNLOAD_BYTES = 1 << 30
MAX_URI_LENGTH = 512
_URI_PATH = re.compile(r"/[A-Za-z0-9._~/-]+")
_TIMESTAMP = re.compile(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,6})?(Z|[+-]\d{2}:\d{2})")
_DATE = re.compile(r"\d{4}-\d{2}-\d{2}")
_SET_CODE = re.compile(r"[a-z0-9]{2,6}")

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


def validate_bulk(bulk: dict) -> dict:
    """The bulk-data fields the manifest publishes, checked so untrusted API data can't reach it.

    Raises ValueError for anything unexpected; the job then fails and the last good manifest stays published.
    """
    # Only the JSON Lines file: download_uri is one JSON array, which neither this job nor the app reads.
    uri = bulk.get("jsonl_download_uri")
    if not isinstance(uri, str) or len(uri) > MAX_URI_LENGTH:
        raise ValueError("bad download URI")
    parts = urlsplit(uri)
    if (
        parts.scheme != "https"
        or parts.netloc != DOWNLOAD_HOST
        or parts.query
        or parts.fragment
        or not _URI_PATH.fullmatch(parts.path)
    ):
        raise ValueError(f"download URI not on https://{DOWNLOAD_HOST}/")
    updated_at = bulk.get("updated_at")
    if not isinstance(updated_at, str) or not _TIMESTAMP.fullmatch(updated_at):
        raise ValueError("bad updated_at")
    size = bulk.get("compressed_size")
    if size is not None and (isinstance(size, bool) or not isinstance(size, int) or not 0 <= size <= MAX_DOWNLOAD_BYTES):
        raise ValueError("bad compressed_size")
    return {"updated_at": updated_at, "download_uri": uri, "compressed_size": size}


def validate_newest_set(newest: dict | None) -> dict | None:
    if newest is None:
        return None
    code, released = newest.get("code"), newest.get("releasedAt")
    if not isinstance(code, str) or not _SET_CODE.fullmatch(code):
        raise ValueError("bad set code")
    if not isinstance(released, str) or not _DATE.fullmatch(released):
        raise ValueError("bad set release date")
    return {"code": code, "releasedAt": released}


def load_previous(path: Path | None) -> dict | None:
    """The last published manifest, or None if it is missing or malformed (then the job republishes from scratch)."""
    if path is None or not path.exists():
        return None
    try:
        previous = json.loads(path.read_text())
    except (OSError, UnicodeDecodeError, ValueError):
        return None
    if not isinstance(previous, dict) or not isinstance(previous.get("scryfall", {}), dict):
        return None
    return previous


def copy_capped(source: BinaryIO, out: BinaryIO, limit: int = MAX_DOWNLOAD_BYTES, chunk: int = 1 << 20) -> int:
    total = 0
    while data := source.read(chunk):
        total += len(data)
        if total > limit:
            raise ValueError(f"download larger than {limit} bytes")
        out.write(data)
    return total


def build_manifest(bulk: dict, hash_: str, previous: dict | None, newest: dict | None, now: datetime) -> dict:
    checked = validate_bulk(bulk)
    return {
        "schema": MANIFEST_SCHEMA,
        "generatedAt": now.isoformat(timespec="seconds"),
        "scryfall": {
            "bulkUpdatedAt": checked["updated_at"],
            "downloadUri": checked["download_uri"],
            "compressedSize": checked["compressed_size"],
            "gameplayHash": hash_,
        },
        "newestSet": validate_newest_set(newest),
        "recommendation": recommend(previous, checked["updated_at"], hash_),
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

    previous = load_previous(args.previous)
    bulk = _get_json(f"{API}/bulk-data/default_cards")
    download_uri = validate_bulk(bulk)["download_uri"]
    sets = _get_json(f"{API}/sets")["data"]

    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "default_cards.jsonl.gz"
        with _open(download_uri) as response, path.open("wb") as out:
            copy_capped(response, out)
        hash_ = gameplay_hash(_lines(path))

    now = datetime.now(timezone.utc)
    manifest = build_manifest(bulk, hash_, previous, newest_set(sets, now.date().isoformat()), now)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(manifest, indent=2) + "\n")
    print(f"recommendation={manifest['recommendation']} {hash_}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
