# pipeline

Jobs that run in GitHub Actions on this repository. None of them publish Scryfall card data (spec §10.1).

- `freshness/freshness.py`: every 6 hours, publishes `manifest.json` to GitHub Pages. It contains Scryfall's
  `default_cards` timestamp and URL plus a hash of the fields the app's catalog uses. The app reads it on launch
  to decide whether to re-download the catalog from Scryfall (spec §7.4).

The job validates everything it publishes: the download URL must be `https://data.scryfall.io/…`, timestamps,
sizes and set codes must have the expected shape, and the download is capped at 1 GiB. Anything unexpected fails
the run, so the last good manifest stays published.

Tests: `pip install --require-hashes -r pipeline/requirements-dev.txt`, then `pytest pipeline` (the job itself is
stdlib only). `requirements-dev.txt` is generated from `requirements-dev.in` with
`pip-compile --generate-hashes --allow-unsafe --strip-extras --no-emit-index-url`.
