# MTG Collection Scanner: Design

- **Date:** 2026-11-29
- **Status:** Draft, awaiting review
- **Owner:** edulpn

## 1. Summary

A free, open-source (GPL-3.0) app that scans Magic: The Gathering cards, including sleeved ones, into a collection the app owns. It is Android first; iOS comes later from the same Kotlin Multiplatform code base.

The app identifies the **exact printing** of each card by combining several independent clues: the name text, the collector line, the artwork and, later, the set symbol. Scanned cards land straight in a destination you pick: a folder, a deck, or Unsorted. A deck is scanned once and is in the collection immediately.

## 2. Problems this solves

| Pain point with existing apps | How this design addresses it |
|---|---|
| Mythic Tools needs two passes for a deck you already own: scan into the collection, then build a decklist and match it to those cards. | Every scan session has a **target container**. Scanning with a deck as the target creates the copies *in* the deck, in one pass. A second **scan intent**, "Already logged", moves existing copies into a deck instead of creating new ones (§6.4). |
| Sleeved cards fail to scan, probably because of glare. | Exposure-bracketed bursts, per-region glare scoring, and a resolver that scores several clues together. Glare that wipes out one clue (such as the name) leaves the others (art, collector line) to decide. Cards that still can't be resolved go to the tray as **needs review** instead of blocking (§5). |
| The scanner sometimes misses a newly dropped card. | A motion-then-settle trigger restricted to the calibrated card area. It is a deterministic, tested state machine. A manual shutter button and the volume keys are always available (§5.3). |
| ManaBox's free tier is limiting. | No paywall, by design and by Scryfall's terms (§10). |

## 3. Goals and non-goals

**Goals (v1, Android)**
- Fast, reliable scanning of sleeved cards in the 3D-printed stand under ambient light. Handheld scanning works too.
- Exact printing identification, a choice of finish limited to the finishes that printing actually has, and an easy "that's the wrong card" correction.
- A collection model in which every physical copy lives in exactly one place. Moving cards between folders and decks, and back where they came from, takes little effort.
- Decks for any format, not only Commander.
- Import from Mythic Tools and ManaBox. Decklist text in and out. Collection CSV export.
- Works offline once the catalog is downloaded. Backup to a file.

**Non-goals (v1)**
- Live multi-device sync, accounts, or any server holding user data.
- Automatic foil detection; finish is chosen in the tray.
- Prices in currencies other than USD/EUR, and any price-trend features.
- Monetization of any kind (§10.3).
- The iOS app, which is milestone M5.

## 4. Architecture

### 4.1 Platform choice

The app is **Kotlin Multiplatform with Compose Multiplatform UI**, Android first. The camera and ML pieces are written natively for each platform behind shared interfaces:

| Interface | Android | iOS (M5) |
|---|---|---|
| `CameraSource` | CameraX (Camera2 interop for exposure and focus locking) | AVFoundation |
| `TextReader` | ML Kit Text Recognition v2, with the Latin model bundled in the app (no download through Play services) | Apple Vision (`VNRecognizeTextRequest`) |
| `ArtEmbedder` | LiteRT (TensorFlow Lite) | LiteRT or Core ML, using the same model weights |
| `FilePicker` / backup location | Storage Access Framework (persisted URI) | Document picker + security-scoped bookmark |

### 4.2 Layering

The layering is inherited from the RVezy search scaffold, with a real domain layer added because this app is mostly rules, not a thin client for a backend.

```
View (Compose MP) → ViewModel → Use case ─→ Domain model + rules
                                     └─→ Ports (interfaces declared in domain) ←── data/ implements
```

- **Domain** is pure Kotlin: no SQLDelight, Ktor, Compose or Koin. It declares the ports it needs (`CopyStore`, `ContainerStore`, `CatalogStore`, `ArtIndex`, `ChangeLog`, `Clock`), and `data/` implements them.
- **Repositories and data sources** follow the RVezy split. Repositories own policy (caching, matching, refresh decisions). Data sources only fetch or persist.
- **ViewModels** expose exactly one `StateFlow<ViewState<T>>`, where `ViewState` is `loading | loaded | empty | error`. `empty` is a separate case rather than `loaded([])`.
- **Use cases** exist only for operations that coordinate several things: `CommitScan`, `MoveCopies`, `ReturnToOrigin`, `FillMissingSlots`, `DismantleDeck`, `ImportCollection`, `ReconcileDecklist`, `RefreshCatalog`, `RefreshPrices`, `CreateBackup` and `RestoreBackup`. Simple reads go straight to a repository.
- **Navigation** uses type-safe Compose Navigation routes that carry IDs, never models.

### 4.3 Dependency injection: Koin

Koin is used fully and idiomatically:
- `koin-core`, `koin-compose` and `koin-compose-viewmodel`, with the constructor DSL (`singleOf`, `factoryOf`, `viewModelOf`).
- One module per layer and feature, plus a `platformModule` with a separate implementation for Android and for iOS. On iOS, implementations written in Swift are registered from the host app.
- A **scan-session scope** that holds the capture pipeline, its trigger state and the session's photos for the lifetime of one scan screen. The camera itself is one for the app, because it remembers the zoom, and the tray lives in the scan session that the screen's ViewModel holds.
- Navigation arguments are passed into ViewModels through Koin parameters.
- `getAll<Importer>()` and `getAll<Exporter>()` provide the import/export plug-in seam (§8).

Rules:
- Koin is referenced only from DI modules and screen entry points. `domain/` and `recognition/` never import it.
- All dependencies are constructor parameters. There are no `get()` or `inject()` calls inside classes.
- A `KoinModulesVerificationTest` (`verify()` from `koin-test`) runs in CI.

### 4.4 Repository layout

```
mtg-collection-scanner/
├── androidApp/            Android host (AGP 9 requires the application in its own module)
├── iosApp/                Xcode host (M5)
├── shared/
│   ├── app/               Koin modules, Route, navigation graph, app shell
│   ├── features/          View + ViewModel per screen
│   │   ├── scan/          camera, calibration, tray
│   │   ├── collection/    folder tree, grouped card list, filters
│   │   ├── container/     folder and deck detail, deck zones and slots
│   │   ├── card/          card detail: copies, printings, history
│   │   ├── importexport/
│   │   └── settings/      backup, sync now, about and legal
│   ├── domain/            models, value objects, rules, ports, use cases
│   ├── recognition/       clues, resolver, trigger state machine, name matcher (pure Kotlin)
│   ├── data/              SQLDelight databases, Scryfall client, catalog builder, backup I/O
│   └── platform/          camera, text reader and art embedder from §4.1 + androidMain/iosMain implementations
├── pipeline/              Python: freshness job, art-index builder, model export, benchmark harness
├── hardware/stand/        CadQuery model of the scanning stand (supplied by owner)
└── docs/
```

Each folder under `shared/` is its own Gradle module (`:shared:domain`, `:shared:recognition`, `:shared:data`, `:shared:platform`, `:shared:features`, `:shared:app`), plus `:shared:testing`: test fakes and fixtures, used only by other modules' tests. `:shared:platform` is created in M2b, when its first interface (`CameraSource`) is needed. It holds the camera, the text reader and the art embedder, and the capture pipeline that joins them to `:shared:recognition`, which keeps CameraX, ML Kit and LiteRT out of the data layer. Screens don't depend on it: they see the pipeline as a domain port (`CardCapture`), and get the camera's live picture and its permission from the host app, like `FilePicker`. Storage stays where it is used: the Android-specific classes for data (database driver, network status, the backup folder over the Storage Access Framework) live in `:shared:data`'s `androidMain`, and `FilePicker` sits with the backup screens in `:shared:features`, implemented by the host app. `:shared:domain` and `:shared:recognition` declare no framework dependencies, so the "no framework imports" rule is enforced by the build rather than by convention.

## 5. Scan pipeline

```
CameraSource ─frames─▶ CardLocator ─flattened card─▶ CaptureTrigger ─burst─▶ ClueExtractors ─clues─▶ Resolver ─▶ ScanTray
                      (stand: calibrated      (motion → settle;             (name, collector,       (ranked        (film roll)
                       transform; handheld:    shutter / volume key)         art, later set symbol)  printings +
                       card outline)                                                                 confidence)
```

### 5.1 Scan modes
- **Stand mode.** The stand (`hardware/stand/card_scanner.py`) holds the phone face-up with its main lens 140 mm above the empty tray floor, centred over the card. Cards are tossed in face-up and **stack**, up to 80 sleeved cards (about 44 mm), so the top card moves from about 140 mm to about 96 mm from the lens as the pile grows. That's why a fixed perspective transform is **not** used:
  - A one-time calibration stores a **search area** (the tray opening in the image), the expected card orientation, and the range of expected card sizes.
  - Each capture detects the outline of the top card within that area. The search area also limits the motion trigger (§5.3).
  - Focus is triggered at the card centre for every capture (§5.4), because the distance changes from card to card.
  - The 1 mm per-side clearance in the tray keeps cards aligned. A card can still land rotated 180°. Which end is up is read from what stands at a card's bottom (the collector line with its set code, an old frame's number with its total, the copyright line, an old frame's artist credit), never from how well a line fits a card's name: a flavour text's attribution names a card too. When nothing at either end was read, both orientations are tried and the name alone resolves nothing.
  - As built and measured in M2b, the lens over the middle of the tray is not the main (1×) one: at 1× a card's centre sits at 54–64 % of the picture's width, and further out as the pile grows. Calibration must find the card, not assume it is centred, and chooses the lens and zoom.
- **Handheld mode.** The card's outline (four corners) is detected in every frame. A capture only happens when that outline is stable and big enough.
- Both modes produce the same **flattened card image** at a fixed resolution. Nothing after the `CardLocator` knows which mode produced it.

### 5.2 Card regions
The template regions on the flattened image are: name bar, art box, type line and set symbol, and the collector line at bottom left. Layout variants are detected by trying each template and keeping the one whose regions give the most confident clues:
- Standard frames.
- Pre-2015 cards, which have no collector line.
- Showcase and borderless frames.
- Split, adventure and double-faced cards.
- Full-art basic lands.

The text reader reads the whole card picture once and returns every line with its box; a template then says which lines are the name and which the collector line. One pass costs about the same whatever it reads (330–530 ms on the reference device), so reading each region of each template separately would cost seconds, and lines with boxes can be replayed exactly in tests (§11.2).

Until the card's outline is detected and the picture flattened (M2c), the regions are measured inside the rectangle the card's text covers, from its name to its collector line, instead of inside the picture: that finds the card's printed area wherever it lies and however large it is.

Measured on the owner's cards in M2b, three templates cover the five kinds:
- **Standard** (2015 and later): the name at the top, the collector line at the bottom left. Borderless and showcase cards, full-art lands, adventure cards and the faces of double-faced cards print the same two places.
- **Old frame** (before 2015): the same name; no set code or language, only `141/350` somewhere along the bottom.
- **Split:** two names printed sideways along the left; the collector line as on a standard card.

### 5.3 Capture trigger
`CaptureTrigger` is a state machine in `recognition/`:

`Empty → Motion → Settling → Capture → Cooldown → (Empty | Motion)`

- **Motion** starts when the frame-difference energy inside the card area rises above a threshold.
- **Settling** ends with **Capture** once the energy stays below a lower threshold for `settleMs` (default 250 ms). The two different thresholds stop the trigger from flickering between states.
- Every Motion→Settle cycle counts as a new card. Two identical cards dropped one after the other trigger twice.
- **Manual capture** (an on-screen shutter button, or either volume key) feeds `Capture` directly from any state.
- On every capture the app gives haptic and sound feedback. Both can be turned off.
- Thresholds and timings are constructor parameters. Tests replay recorded frame-difference sequences instead of using a real camera.

### 5.4 Glare handling (ambient light only, no flash)
- On capture, the app runs one autofocus at the card centre, locks focus, and takes a **burst of 3 frames** at exposure compensation of roughly −1, 0 and +0.7 EV. Focus is unlocked again after the burst.
- At the shortest stand distance (about 96 mm), M2 checks that the Pixel 10 Pro's main camera still focuses. If it doesn't, the camera choice moves to the lens that supports close focus.
  - Checked in M2b: the main lens focuses from 10.5 cm and still gave a sharp, fully read card on a full tray (about 9.5 cm), but at 1× that card no longer fits in the picture. Zoomed out below 1× the phone uses its ultrawide lens, which focuses from 2 cm and showed and read the whole card. M2c picks the lens and the zoom per capture.
- **Glare score per region:** the fraction of near-saturated, low-chroma pixels in that region (name bar, art box, set symbol, collector line).
- Each clue extractor reads its region only from the frames where that region is clean enough. Text from several frames is combined by agreement weighted by confidence.
- If every frame is glared for a region, that clue is simply missing and the resolver relies on the others.
- The flash is never used: it puts a hot spot straight back into the lens through the sleeve.
- A cross-polarized lighting mount for the stand is a possible future hardware upgrade (§13). The software must not depend on it.

### 5.5 Clues
Each extractor returns zero or more clues, each with a confidence value:

| Clue | Source | Output |
|---|---|---|
| `NameClue` | `TextReader` on the name bar | raw text → candidate card names via the fuzzy name matcher (§7.5) |
| `CollectorClue` | `TextReader` on the collector line | set code, collector number, language code, rarity letter (modern frames only) |
| `ArtClue` | `ArtEmbedder` on the art box | top-k `illustration_id`s with cosine similarity |
| `SetSymbolClue` | later milestone | top-k set codes |

### 5.6 Resolver
- **Input:** the set of clues. **Output:** a ranked list of `(printingId, score)` with an overall confidence.
- Candidates are generated from every clue: name → printings of that card, collector line → one exact printing, art → printings sharing that illustration. Each candidate is then scored by how many clues agree with it, using weights per clue type.
- A collector line that exactly matches a printing whose name and art agree is nearly conclusive. Shared-art reprints are separated by the collector line or set symbol. Without either of those, the default is the most recent non-promo printing that matches the art, and the confidence is lowered so the tray highlights the card.
- With text clues only (until M3's art clue), a card is resolved without asking in two cases, and in no other:
  - The collector line's **set and number together** name a printing of the card the name picks out. The name picks a card out when that card is its best match, and either the name was read exactly or every other card it could be scores clearly lower. A card that goes by the same name (an Art Series card and the card it shows) is not another card it could be.
  - The name was read exactly, **the card was printed only once**, the collector line doesn't speak against that printing, no other card's name anywhere in the catalog is one character away, and the name was found where a card's name is (see §5.1: not when the card's orientation couldn't be told).
- Until the card's outline is found (M2c), a second card's text in the picture is told by what one card can't show: something a card prints once (its name, its language line, its number with the rarity, its copyright line) standing there twice, a bottom at both ends, more rows at the bottom than a card has, or text at the bottom standing left of all the card's other text. Such a picture resolves nothing without asking. And a name is taken for the card's only when the text runs from that name down to a bottom line with nothing above it, beside it but the mana cost, under it where the art is, or below the bottom line; otherwise the name alone resolves nothing. These checks catch what a second card adds, not a neighbour whose visible text fits inside what one card looks like, so until M2c the promise of no wrong card without asking is for one card in the picture (the owner's decision, 2026-11-30).
- A set code without its number confirms nothing, and neither does a number without its set: one misread character turns a set code into a sibling set's, and much-reprinted cards have printings a digit apart. A collector line that names another card than the name does leaves both for review.
- At or above `autoAcceptThreshold`, the card is **resolved**. Below it, the card is **needs review**, with the top 5 candidates and the captured photo attached.
- The resolver is pure Kotlin. It is tested against committed clue fixtures (§11.2).

### 5.7 Language
- On modern frames, language comes from the collector line (for example `EN`, `JA`, `DE`). Artwork is identical across languages, so the art clue works for non-English cards too.
- The catalog contains English printings only (§7.2). A copy whose language isn't English is handled by fetching `GET /cards/:set/:number/:lang` from Scryfall (about one call per card, through the rate limiter in §7.6). That printing is stored in `collection.db` as a **localized printing**.
- **Offline:** the copy is stored against the English printing, with its language recorded and a "localized details pending" flag that is resolved the next time the app is online.
- Language can always be overridden under "More options".
- Old frames with no collector line default to English, and the user can override.

### 5.8 Scan tray (film roll)
- A horizontal strip at the bottom of the scan screen, newest card first.
- Each card shows a thumbnail, its name, a set icon and a finish chip. Its state is **resolved**, **needs review**, or **added as new** (§6.4).
- **On the tray itself:**
  - The **printing picker** is a sheet of the card's printings, shown with set icons and dates.
  - The **finish chip** cycles only through the printing's Scryfall `finishes` (`nonfoil`, `foil`, `etched`).
  - **Wrong card** opens the top 5 candidates, then a name search.
- **Behind "More options":** condition, language override, price paid, date acquired, notes, and flags (signed, altered, misprint, proxy).
- **Commit model:** each card is committed to the target container as soon as it is resolved, or when the user resolves it. There is no confirmation step. Every commit is an entry in the change log, so any card can be undone. The tray also offers "undo last N".
- Cards marked needs review stay in a session inbox, so they can be resolved after the scan is finished.

### 5.9 Performance targets
Measured on the reference device (§14): a Google Pixel 10 Pro, the phone the stand is built for.

| Metric | Target |
|---|---|
| Card settled → result in the tray | ≤ 700 ms at p90 |
| Art embedding per card | ≤ 80 ms |
| Sleeved cards from 2015 onward resolved automatically (stand, ambient light) | ≥ 95 % |
| Sleeved cards from before 2015 resolved automatically (stand, ambient light) | ≥ 85 % |
| Wrong printing auto-accepted | ≤ 1 % |

## 6. Domain model

### 6.1 Value objects
- `PrintingId`: a Scryfall card UUID.
- `OracleId`: identifies the card regardless of printing.
- `IllustrationId`: identifies one piece of artwork.
- `SetCode`: case-normalized.
- `CollectorNumber`: a string, because values like `123a` and `★` exist. It sorts by its numeric prefix.
- `Finish`: `NONFOIL`, `FOIL` or `ETCHED`.
- `Condition`: `NM`, `LP`, `MP`, `HP` or `DMG`. The default is `NM`.
- `Language`: a Scryfall language code.
- `Money(amount, currency)`: currency is `USD` or `EUR`.
- `Format`, §6.3.

### 6.2 Entities and invariants
- **`Copy`** is one physical card. Its fields are `id`, `printingId`, `finish`, `condition`, `language`, `containerId`, `originContainerId`, `pricePaid?`, `acquiredAt?`, `notes`, `flags` and `createdAt`.
  - A `Copy` cannot be constructed with a finish that isn't in its printing's `finishes`. The domain checks this, not just the UI.
  - A copy is in exactly one container.
  - Quantities are always derived from copies and never stored.
- **`Container`** is one of three kinds:
  - `Unsorted`: the root. There is exactly one and it cannot be deleted.
  - `Folder`: can be nested.
  - `Deck`: has a format, zones and slots, and a `homeContainerId` (Unsorted by default).
- **`DeckSlot`** belongs to a deck and a zone, refers to a card and an optional preferred printing, and is either filled by a copy or **missing**.
  - A copy fills at most one slot.
  - A copy that fills a slot must be inside that deck.
- **Origin.** When a copy is moved, `originContainerId` is set to the container it was moved out of. A copy created directly in a deck takes the deck's `homeContainerId` as its origin. So **Return** and **Dismantle** always have a destination.

### 6.3 Formats
`Format` is a domain type, not a hard-coded Commander assumption. Each format declares:
- Its zones: a commander zone (Commander and Brawl), a commander zone plus a signature spell (Oathbreaker), main, sideboard with a size limit, and maybeboard.
- Deck size, copy limits or singleton, and basic-land exemptions.
- Legality, read from Scryfall's per-format `legalities` stored in the catalog. Pauper uses Scryfall's `pauper` legality rather than the printing's rarity.

v1 formats: Commander, Pauper, Standard, Pioneer, Modern, Legacy, Vintage, Brawl, Oathbreaker and Casual (no rules). Rule violations show as **warnings** and never block an action.

### 6.4 Scan intents
Every scan session is started with a target container and an intent:
- **New cards** (the default). Each scan creates a new copy in the target. If the target is a deck, the copy fills a matching missing slot if there is one. Otherwise it is added to the main zone, or the user is asked once about cards that aren't on the list (§6.5).
- **Already logged.** For a deck physically built from cards that are already in the app.
  - Each scan finds an existing copy of the same printing, or failing that the same card, that is **not in another deck**. It prefers Unsorted, then folders, and among those the most recently added copy. That copy is moved into the deck.
  - If no such copy exists, a new copy is created and marked **added as new** in the tray.

Either way a copy is never counted twice, and the tray says which of the two happened for each card.

### 6.5 Deck operations
- **Fill missing:** for each missing slot, suggest the best owned copy, in this order: preferred printing in Unsorted, any printing in Unsorted, then folders.
  - Copies in other decks are listed separately as "in <Deck name>". Taking one moves it and leaves the source deck's slot visibly missing.
  - Used when building a deck from the collection (manually or from an imported decklist).
- **Scan into deck:** follows §6.4. If the deck came from an imported list, scanned cards fill matching slots. Cards not on the list ask once per session whether to add them to the main zone or send them to the deck's home container.
- **Dismantle:** every copy in the deck goes back to its origin, or to a folder the user picks. The slots stay as a missing-only list, so the deck can be rebuilt later. Deleting the deck is a separate action.
- **Move between decks:** a normal `MoveCopies`. The source deck's slot becomes missing, and the target deck's matching missing slot is filled automatically.

### 6.6 Change log and undo
- An append-only log sits next to the current-state tables. Its events are `CopyAdded`, `CopyMoved`, `CopyEdited`, `CopyRemoved`, `SlotAdded`, `SlotFilled`, `SlotCleared`, `ContainerCreated`, `ContainerEdited` and `ContainerDeleted`.
- Each event belongs to a **batch**. A batch is one user action: a single scan commit, a move of 30 cards, or a whole import.
- **Undo** applies the inverse of a batch's events as a new batch. The log is never rewritten.
- Every mutation shows a snackbar with Undo. More → History lists batches, any of which can be undone if no later batch depends on it. Undo is refused with an explanation otherwise.
- The log is also the foundation for real sync later.

## 7. Data

### 7.1 Two databases
- **`catalog.db`** is derived and disposable. It is rebuilt from Scryfall and replaced in one atomic swap.
- **`collection.db`** is the user's data. It is precious, it is what backups contain, and it refers to printings only by `PrintingId`.

A catalog refresh can never damage the collection. Both use SQLDelight 2 with the platform's SQLite: the `android-driver` on Android and the `native-driver` on iOS. SQLDelight has no driver for a bundled SQLite build. Instead, Android's `minSdk` is **30** (Android 11). That guarantees SQLite 3.28 or newer, which includes `VACUUM INTO` for backups (§9). Nothing in the design needs FTS5, because name matching happens in memory (§7.5).

### 7.2 What `catalog.db` contains
- **`printings`**: every non-digital row of Scryfall `default_cards`. That's English printings, plus printings that only exist in one other language. Columns:
  - IDs: Scryfall ID, `oracle_id`, `illustration_id`.
  - Name, set code, collector number, language, rarity, `finishes`, layout, frame, `promo`, `released_at`, artist.
  - `type_line`, mana cost, mana value, color identity, all format `legalities`.
  - Image URLs (full card sizes and `art_crop`).
  - Prices: `usd`, `usd_foil`, `usd_etched`, `eur`, `eur_foil`, plus `prices_date`.
- **`faces`**: per-face name, mana cost and type line for multi-face layouts.
- **`sets`**: code, name, set type, release date, parent set, icon SVG URL.
- **`names`**: normalized card and face names → `oracle_id`, the input for the name matcher.
- **`meta`**: Scryfall bulk `updated_at`, the gameplay hash (§7.4), schema version, build time.

There is no oracle text, because the card image shows it. The expected size is 40–60 MB.

### 7.3 Catalog refresh (`RefreshCatalog`)
1. Find the `default_cards` `jsonl_download_uri` with one call to `api.scryfall.com/bulk-data`. This step is skipped when the freshness manifest (§7.4) already gives the URL.
2. Stream the `.jsonl.gz` file (about 78 MB) from `data.scryfall.io`, which has no rate limit. It is parsed line by line with kotlinx.serialization, ignoring unknown keys, so memory use stays flat.
3. Write `catalog_next.db` in batched transactions, then check it: row counts within the expected range, and spot lookups of known printings.
4. Atomically swap it in. A failed refresh leaves the old catalog in place.
5. Apply Scryfall card migrations (`/migrations`) to `collection.db`, so copies never point at a merged or deleted ID.
6. Fetch `/sets` and cache the set icon SVGs that are used.

The first run requires this download, on Wi-Fi by default, before scanning can start. On Android, later refreshes run through WorkManager (on an unmetered network, while charging or with a good battery level).

### 7.4 Freshness manifest (CI-hosted metadata only)
- A `freshness` GitHub Actions job in the owner's personal repo runs every 6 hours and publishes `manifest.json` to **GitHub Pages**. It hosts **no Scryfall data**: only metadata and our own derived art index (§7.7). Its fields:
  - Scryfall `default_cards` `updated_at` and download URL.
  - Newest set code and release date.
  - **`gameplayHash`**: a hash over every catalog field except prices, computed by CI from the bulk file.
  - **`recommendation`**: `full` when the gameplay hash changed (new cards or sets, errata), `prices` when only prices changed, `none` otherwise.
  - Art index version, URL, model hash, entry count.
- When the gameplay hash changes, the job also triggers the art-index job.
- **On launch with a connection**, the app fetches the manifest and compares it with its own `meta`. It doesn't rely on the manifest's `recommendation`, which only describes the difference from the *previous manifest* and is kept for people reading it. The app's rules (`CatalogFreshnessPolicy`):
  - No catalog installed: download.
  - `gameplayHash` differs from the local one: download.
  - Same hash, but the manifest's `bulkUpdatedAt` is at least **7 days** newer than the local one: download, to refresh prices. Whole-collection prices come from the bulk file (§7.6), so this is the price refresh.
  - Otherwise the catalog is up to date.
  - Downloads run only on an unmetered network. The first download, and **Sync now**, may use mobile data after the user taps a button.
- A new art index is downloaded whenever there is one (from M3).
- **Sync now** (Settings) forces all of these.
- **Fallback:** if the manifest can't be reached, the app reads `/bulk-data/default_cards` `updated_at` itself and downloads when it is at least 7 days newer than the local catalog.
- WorkManager scheduling (§7.3) and Scryfall card migrations (§7.3 step 5) start in M1, when `collection.db` exists. M0 checks on every launch.
- The catalog sits behind a `CatalogSource` interface. A CI-built hosted catalog is possible later as a new data source, but only with Scryfall's explicit permission (§10.1).

### 7.5 Fuzzy name matching
- An in-memory trigram index over about 30k normalized names, including the individual faces of split, adventure and double-faced cards. Candidates are re-ranked by Damerau-Levenshtein distance.
- Normalization: case folding, stripped diacritics and punctuation, and mapping of common text-recognition confusions (`rn`↔`m`, `0`↔`O`, `1`↔`l`).
- It is pure Kotlin in `recognition/`, built from `catalog.db` `names` at startup or after a catalog swap.

### 7.6 Prices
- Only Scryfall's USD and EUR prices are shown, labelled as estimates, with their date.
- **Whole collection:** prices come from the bulk file during a `full` or `prices` refresh. That uses no API calls.
- **One deck or folder on demand** ("Refresh values"): `/cards/collection` with up to 75 IDs per call. It is limited to containers of at most 150 unique printings (2 calls) and is never used for the whole collection.
- **Scryfall client:** a single client with `User-Agent: <AppName>/<version>` (no personal data) and `Accept: application/json`.
  - One shared rate limiter: 1 request/s for `/cards/collection` and `/cards/:set/:number/:lang`, 5 requests/s for other API endpoints.
  - On HTTP 429 the client pauses all API calls for at least 30 s and then backs off exponentially.
  - `*.scryfall.io` file downloads bypass the API limiter.

### 7.7 Art index
- **Key:** `illustration_id`, about 40k unique artworks. Reprints that share artwork collapse into one entry, and the printing is then decided by the collector line, the set symbol, or the defaults in §5.6.
- **Build** (`pipeline/`, GitHub Actions, triggered by the freshness job):
  - Read `unique_artwork` and `default_cards` bulk data.
  - Download the `art_crop` image only for illustrations that are new since the last release, with limited concurrency.
  - Embed them with the shipped model. Quantize to int8 at about 128 dimensions; the exact size is set by the benchmark.
  - Carry earlier vectors forward from the previous release.
- **Publish:** `art-index-<date>.bin` plus its manifest entry (model hash, count, catalog date) as a GitHub Release asset. **The images themselves are never published.**
- **Parity:** the index is computed by running the **same `.tflite` file** the app ships, through the Python LiteRT interpreter. The app rejects any index whose model hash doesn't match its bundled model.
- **Search on the phone:** brute-force cosine similarity over about 40k int8 vectors, which takes a few milliseconds. No approximate-nearest-neighbour index is needed.

### 7.8 Model selection (M3 benchmark spike)
- **Candidates:**
  1. A perceptual-hash baseline (pHash or dHash).
  2. Two small pretrained image-embedding backbones exported to LiteRT, for example a MobileNetV3-class model and a small distilled ViT. Both are used frozen, with global-pooled features.
- **Test set:** about 300 photos of the owner's sleeved cards taken in the stand under ambient light, covering old and new frames, foils, and shared-art reprints. The photos stay local (§11.2).
- **Pass criteria:**
  - Top-1 illustration accuracy ≥ 97 %, top-5 ≥ 99 %.
  - Model ≤ 20 MB.
  - ≤ 80 ms per embedding on the reference device.
- If no candidate passes, fine-tuning on synthetic sleeve and glare augmentations is the next step. The winning model and its scores are recorded in `docs/`.

### 7.9 Images
- Coil 3 (multiplatform) with a disk cache, loading from Scryfall's image CDN.
- Full card images are shown uncropped, undistorted and unmodified.
- `art_crop` is shown only with the artist name and copyright line in the same view.
- The captured scan photo is kept per tray item for the session, and is attached to needs-review items until they are resolved. Photos are not kept after that, unless the copy is flagged and the user chooses to keep the photo.

## 8. Import and export
- **The seam:** `Importer` and `Exporter` interfaces live in the domain. Implementations are registered in Koin and collected with `getAll()`. A new format is one class plus one binding.
- **v1 formats:**
  - Importers: ManaBox CSV, Mythic Tools CSV, decklist text.
  - Exporters: decklist text, collection CSV.
- **Decklist text:** `1 Card Name (SET) 123 *F*`, where the set, number and finish markers are optional. This is compatible with Moxfield and Archidekt, and with the owner's `commander/` folder. Zone headers (`Commander`, `Sideboard`, `Maybeboard`) are recognized.
- **Collection CSV export:** columns compatible with Moxfield, Archidekt and ManaBox imports, for the whole collection or one container.
- **Import pipeline:**
  1. Parse.
  2. Match each row: by Scryfall ID, then set + collector number (+ language), then name with the default printing.
  3. Preview matched and unmatched rows, so unmatched ones can be fixed or skipped.
  4. Commit into a chosen container as **one undoable batch**.
- Decklist import creates a deck's slots, then offers **Fill missing** from copies that aren't in another deck. The missing list can be exported as text to paste into a store's cart.
- **Needed before M4:** sample CSV exports from Mythic Tools and ManaBox (§14).

## 9. Backup
- **Format:** a `.mtgbackup` zip containing a consistent `collection.db` snapshot (`VACUUM INTO`) and `manifest.json` (backup format version, schema version, app version, counts, SHA-256).
- **When:** daily (WorkManager), after imports of 50 or more rows, and on demand. Backups go to a folder the user picks once through the system document picker, so Google Drive works. The app keeps the last 10.
- **Restore:** verify the checksum and versions, migrate the schema if needed, and swap the restored database in after taking a backup of the current one first.
- **Export** (§8) is separate from backup and is not a substitute for it.

## 10. Compliance, licensing and legal

### 10.1 Scryfall API terms (read 2026-11-29)
- The data and images are free for creating Magic software. They may not be paywalled. Scryfall's name and logo may not be used to imply endorsement. The data may not be "simply repackaged or republished"; the software must add value.
  - **Design consequence:** the card catalog is downloaded from Scryfall directly to each device. Our infrastructure hosts only metadata (§7.4) and our own derived art vectors (§7.7).
- **Images:** never cover or crop the artist or copyright line, never distort, filter or watermark images. Show the artist and copyright alongside any `art_crop`.
- **Requests:** a real `User-Agent` and an `Accept` header on every request. Respect the rate limits: 10 requests/s generally, 2 requests/s for search, named and collection lookups. Never ignore HTTP 429. Scryfall encourages using bulk files for heavy lookups.
- Bulk prices are estimates and go stale after 24 hours.

### 10.2 Wizards of the Coast Fan Content Policy
- About → Legal shows the required "unofficial Fan Content… not approved/endorsed by Wizards" notice and the copyright line.
- No Wizards logos or mana symbols are used as app branding.
- Free access only (§10.3).

### 10.3 License and monetization
- **License: GPL-3.0-only.** This is real open source. The license qualifies for F-Droid, but ML Kit is a non-free dependency, so an F-Droid build would need an alternative `TextReader`. That is out of scope for v1. Anyone may use, modify and share the code. Every copy or fork that's distributed must ship its full source under GPL-3.0, so nobody can build a closed, paid product on this work.
- **The owner keeps the copyright** and is not bound by their own license. That allows dual licensing, publishing to app stores whose terms conflict with the GPL (Apple's App Store), and commercial licensing of the owner's own code.
- **Contributions** require a CLA (via the CLA Assistant GitHub app) that lets the owner relicense contributed code. Without it, contributed code would be GPL-only, which would block the App Store and any future dual licensing.
- **The owner's own monetization is still constrained.** Scryfall's no-paywall rule and Wizards' no-selling rule apply to the owner too. v1 has no monetization at all, beyond an optional donation link that never affects access to features. Any future paid feature must be unrelated to card data and must be cleared with Scryfall first.
- **App name and branding:** the public name must not imply endorsement by Scryfall or Wizards. Keeping "MTG" in the repo name is fine. The store name will avoid it. The working package is `dev.edulpn.cardscanner` (§14).

## 11. Errors and testing

### 11.1 Error handling
- Domain failures are sealed error types (for example `InvalidFinish`, `CopyInAnotherDeck`, `UndoConflict`, `CatalogUnavailable`, `ImportRowUnmatched`). They surface as `ViewState.error` with an action the user can take.
- **Scanning never blocks on an error.** A recognition failure becomes a needs-review tray item. A camera failure shows a recoverable error screen.
- Network work is offline-first, with retry and backoff. A failed catalog or art-index download keeps the previous version. A missing art index makes the resolver run without the art clue.
- Database changes run in transactions, together with their log batch.

### 11.2 Testing strategy
- **Domain:** JVM unit tests plus Kotest property-based tests for the invariants:
  - A copy is never in two places, and never fills two slots.
  - Derived quantities always equal the number of copies.
  - Undo of any batch restores the exact previous state.
  - A finish is always legal for its printing.
- **Recognition:**
  - The trigger is tested with recorded frame-difference sequences.
  - The resolver and name matcher are tested with **committed clue fixtures**: extracted text, collector strings, art vectors and glare scores, produced from the owner's local photos.
  - The photos themselves are **not** committed to the public repo, because card art is Wizards' IP.
  - The accuracy targets in §5.9 are checked by a benchmark task run against the local photo corpus.
- **Data:** SQLDelight queries against an in-memory driver. The catalog builder runs on a small recorded JSONL sample. Migrations, the Scryfall migration remapping and backup round-trips are all tested.
- **Koin:** `verify()`.
- **UI:** Compose UI tests for scan → tray → commit, wrong-card correction, move and return, deck fill and dismantle, and import preview.
- **CI:** GitHub Actions on every PR runs build, unit tests and Koin verification for Android, and (from M5) builds the iOS framework. The pipeline jobs have their own tests on recorded bulk samples.

## 12. Milestones
| # | Milestone | Scope | Done when |
|---|---|---|---|
| M0 | Foundation | Gradle KMP + Compose MP project; Koin; navigation; CI; Scryfall client with rate limiter; catalog builder + refresh; freshness job + manifest on GitHub Pages; card search screen | The app downloads and swaps a catalog, finds any card by fuzzy name, and passes CI |
| M1 | Collection domain | Value objects, copies, containers, formats, slots, origin, change log, undo; collection, folder and deck screens; move sheet; return; fill missing; dismantle; backup and restore | All §11.2 domain property tests pass; manual flows work on the device |
| M2 | Scanner (text) | CameraX; stand calibration; handheld card-outline detection; trigger; burst and glare scoring; name and collector clues; resolver; tray; both scan intents; localized printings | Scanning into a deck and into Unsorted works end to end; the §5.9 latency target is met |
| M3 | Art | Benchmark spike (§7.8); art-index pipeline and release; `ArtEmbedder`; art clue in the resolver | The model passes §7.8; the §5.9 accuracy targets are met on the corpus |
| M4 | Import/export | ManaBox and Mythic Tools CSV import; decklist in/out; CSV export; preview flow; per-container price refresh | The owner's real exports import with ≥ 99 % rows matched automatically |
| M5 | iOS | AVFoundation, Vision, iOS art embedder, iOS host, iOS CI build | Same flows as Android on an iPhone |

M1 and M2 are each planned and built in three parts. M1: collection core, collection screens, then backup, restore and scheduling. M2: the scan core (clues, resolver, trigger, scan session, localized printings; no camera), then the camera and scan screens, then stand automation and the latency target.

## 13. Later (explicitly out of v1)
- A set-symbol clue in the resolver.
- A cross-polarized lighting mount for the stand (in `hardware/stand/`).
- Real multi-device sync built on the change log.
- A CI-hosted catalog, only with Scryfall's permission.
- Price display in other currencies.
- Automatic foil detection.

## 14. Open inputs (none block the spec)
- **App name.** The placeholder is `dev.edulpn.cardscanner`. A final name is chosen before the first store release.
- **Reference device.** The Pixel 10 Pro, taken from the stand's `PHONE` preset. The owner should confirm this is the phone used for scanning.
- **Stand CadQuery model.** Now in `hardware/stand/card_scanner.py`. It's used for stand-mode defaults (§5.1) and as the base for the future polarizer mount.
- **Sample exports** from Mythic Tools and ManaBox. Needed before M4.
- **Photo corpus.** About 300 local photos of sleeved cards in the stand. Needed at the start of M3.

## 15. Decision log
| Decision | Choice | Rejected alternatives |
|---|---|---|
| Source of truth for the collection | This app (export to others is a convenience) | Scanner-only feeding an external service; two-way sync |
| Platform | KMP + Compose Multiplatform, Android first | KMP with native UI; two native apps |
| Identification level | Exact printing; finish chosen in the tray | Name only; automatic foil detection |
| Lighting | Ambient only, no flash, no phone accessories; polarizer later | Hardware lighting required |
| Collection model | Every copy in exactly one container | Decks as separate lists; tags |
| Recognition | Combined clue scoring, built up in stages | Text-first with art fallback; art-first |
| Card data hosting | Scryfall → device directly; we host only metadata and art vectors | Hosting a trimmed catalog |
| Freshness | CI manifest every 6 h on GitHub Pages + Sync now + direct fallback | App-only schedule |
| Prices | USD/EUR as given; bulk for the collection, `/cards/collection` only per container | CAD conversion; no prices |
| Backup | Local SQLite + versioned backup file to a picked folder | Cloud sync; no backup |
| Scan modes | Stand first, handheld supported | Stand only; handheld only |
| Dependency injection | Koin, used fully, constructor injection only, verified in CI | Manual composition root |
| Domain | Ports and adapters, value objects, append-only change log | Thin models |
| Formats | Generic `Format` with zones and rules | Commander only |
| Text recognition | ML Kit v2 with the bundled Latin model | The model downloaded through Play services on first use; a second engine for F-Droid in v1 |
| Reading a card's text | One pass over the whole card picture; templates assign the lines to clues | A pass of the text reader per region and template |
| Accepting a printing on text alone | Only a set and number that together name a printing of the named card, or an exactly read name of a card printed once | A set code alone; a name alone for a card with several printings |
| Where native code lives | Camera and ML in `:shared:platform`; storage adapters with the data layer | One module for everything native |
| License | GPL-3.0-only + CLA; owner keeps copyright | PolyForm Noncommercial (not OSI open source), AGPL-3.0, Apache-2.0, MIT |

## 16. Process note
This spec is tool-neutral. It came out of a Superpowers brainstorming session, and the implementation plan for each milestone can be written and run with whatever workflow the owner chooses (Superpowers plans or another tool).
