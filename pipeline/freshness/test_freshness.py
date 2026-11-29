import json
from datetime import datetime, timezone

from freshness import build_manifest, gameplay_hash, newest_set, recommend

SOL_RING = {
    "object": "card", "id": "0afa0e33-4804-4b00-b625-c2d6b61090fc", "oracle_id": "6ad8011d-3471-4369-9d68-b264cc027487",
    "name": "Sol Ring", "lang": "en", "set": "c21", "set_name": "Commander 2021", "collector_number": "263",
    "rarity": "uncommon", "finishes": ["nonfoil"], "layout": "normal", "released_at": "2021-04-23",
    "type_line": "Artifact", "digital": False, "edhrec_rank": 1, "prices": {"usd": "1.49"},
}
DELVER = {
    "object": "card", "id": "11bf83bb-c95b-4b4f-9a56-ce7a1816307a", "oracle_id": "53f6d1c5-1f6b-4f3d-9d7c-5d4b6d0f8a11",
    "name": "Delver of Secrets // Insectile Aberration", "lang": "en", "set": "isd", "set_name": "Innistrad",
    "collector_number": "51", "rarity": "common", "finishes": ["nonfoil", "foil"], "layout": "transform",
    "released_at": "2011-09-30", "digital": False, "prices": {"usd": "0.25"},
    "card_faces": [{"name": "Delver of Secrets"}, {"name": "Insectile Aberration"}],
}
ARENA_ONLY = {**SOL_RING, "id": "4b2c3d4e-5f60-4a71-8b82-9c93a4b5c6d7", "name": "Arena Only", "digital": True}


def lines(*cards):
    return [json.dumps(c) for c in cards]


def test_hash_ignores_line_order():
    assert gameplay_hash(lines(SOL_RING, DELVER)) == gameplay_hash(lines(DELVER, SOL_RING))


def test_hash_ignores_prices_and_unrelated_fields():
    repriced = {**SOL_RING, "prices": {"usd": "99.00"}, "edhrec_rank": 2}
    assert gameplay_hash(lines(SOL_RING)) == gameplay_hash(lines(repriced))


def test_hash_changes_with_catalog_fields():
    renamed = {**SOL_RING, "name": "Sol Ring (errata)"}
    assert gameplay_hash(lines(SOL_RING)) != gameplay_hash(lines(renamed))
    refaced = {**DELVER, "card_faces": [{"name": "Delver of Secrets"}, {"name": "Insectile Abomination"}]}
    assert gameplay_hash(lines(DELVER)) != gameplay_hash(lines(refaced))


def test_hash_excludes_digital_cards_and_blank_lines():
    assert gameplay_hash(lines(SOL_RING)) == gameplay_hash(lines(SOL_RING, ARENA_ONLY) + ["", "\n"])


def test_hash_has_prefix():
    assert gameplay_hash(lines(SOL_RING)).startswith("sha256:")


def test_recommendation():
    previous = {"scryfall": {"bulkUpdatedAt": "2026-11-28T10:00:00+00:00", "gameplayHash": "sha256:a"}}
    assert recommend(None, "2026-11-29T10:00:00+00:00", "sha256:a") == "full"
    assert recommend(previous, "2026-11-29T10:00:00+00:00", "sha256:b") == "full"
    assert recommend(previous, "2026-11-29T10:00:00+00:00", "sha256:a") == "prices"
    assert recommend(previous, "2026-11-28T10:00:00+00:00", "sha256:a") == "none"


def test_newest_set_ignores_future_and_digital_sets():
    sets = [
        {"code": "old", "released_at": "2026-01-01", "digital": False},
        {"code": "new", "released_at": "2026-11-14", "digital": False},
        {"code": "alchemy", "released_at": "2026-11-20", "digital": True},
        {"code": "future", "released_at": "2027-02-01", "digital": False},
        {"code": "undated", "digital": False},
    ]
    assert newest_set(sets, today="2026-11-29") == {"code": "new", "releasedAt": "2026-11-14"}
    assert newest_set([], today="2026-11-29") is None


def test_manifest_shape():
    bulk = {
        "updated_at": "2026-11-29T10:06:25.324+00:00",
        "jsonl_download_uri": "https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
        "compressed_size": 81334802,
    }
    now = datetime(2026, 11, 29, 12, 17, 3, tzinfo=timezone.utc)
    manifest = build_manifest(bulk, "sha256:abc", None, {"code": "new", "releasedAt": "2026-11-14"}, now)
    assert manifest == {
        "schema": 1,
        "generatedAt": "2026-11-29T12:17:03+00:00",
        "scryfall": {
            "bulkUpdatedAt": "2026-11-29T10:06:25.324+00:00",
            "downloadUri": "https://data.scryfall.io/default-cards/default-cards-20261129100625.jsonl.gz",
            "compressedSize": 81334802,
            "gameplayHash": "sha256:abc",
        },
        "newestSet": {"code": "new", "releasedAt": "2026-11-14"},
        "recommendation": "full",
        "artIndex": None,
    }
