# pipeline

Jobs that run in GitHub Actions on this repository. None of them publish Scryfall card data (spec §10.1).

- `freshness/freshness.py`: every 6 hours, publishes `manifest.json` to GitHub Pages. It contains Scryfall's
  `default_cards` timestamp and URL plus a hash of the fields the app's catalog uses. The app reads it on launch
  to decide whether to re-download the catalog from Scryfall (spec §7.4).

Tests: `pytest pipeline` (stdlib only; pytest is the single dev dependency).
