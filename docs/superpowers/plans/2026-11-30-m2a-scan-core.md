# M2a Scan Core Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** Everything between "text and pixels read off a card" and "a copy in the collection" exists and is tested, before any camera code: clues, the resolver, the capture trigger, glare scoring, the scan session with both scan intents, and localized printings.

**Architecture:**
- **Recognition is pure Kotlin** (`:shared:recognition`). Text read off a card becomes clues (`NameClue`, `CollectorClue`); the `Resolver` scores the catalog's printings against them and returns a `ScanReading`. Pixel maths (`FrameDifference`, `GlareScorer`) and the `CaptureTrigger` state machine take plain arrays and numbers, never camera types.
- **The scan session is domain code** (`:shared:domain`, `domain.scan`). `ScanSession` is the tray: it takes `ScanReading`s, commits the sure ones at once through `CommitScan`, keeps the rest for review, and undoes or corrects any card through the change log. `ScanReading` lives in the domain, so screens depend on the domain only and `:shared:recognition` produces what they consume.
- **Localized printings hang off the catalog printing.** A copy always points at the catalog's printing and records its own language. What that printing looks like in another language is fetched from Scryfall, one request a second, and kept in `collection.db` (schema 2) keyed by printing and language. Nothing marks a copy "pending": it is pending while no row exists for its pair.
- **Nothing here opens a camera or shows a screen.** M2b adds `:shared:platform`, CameraX, the text reader and the scan screens on top of these classes; M2c adds stand calibration, the card outline, the live trigger and the latency target.

**Tech stack:** unchanged from M1c (Kotlin 2.4.21, Compose Multiplatform 1.12.2, Koin 4.2.2, SQLDelight 2.4.1, Ktor 3.6.2, Okio 3.18.2, kotlinx-serialization 1.13.0). No new dependency.

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §5.6 refer to it.

**Scope:** this is the first of three plans for spec §12 M2 (the owner chose the split on 2026-11-30, as M1 was split).
- **In (M2a):** the trigger state machine (§5.3), frame-difference energy and the glare score (§5.3, §5.4), text agreement across a burst (§5.4), name and collector clues (§5.5), the resolver with clue fixtures (§5.6, §11.2), language from the collector line and localized printings (§5.7), the tray's model and commit rules (§5.8), both scan intents (§6.4) and the question about cards that aren't on a deck's list (§6.5).
- **Out, to M2b (camera and scan screens):** `:shared:platform`, `CameraSource` over CameraX, `TextReader` over ML Kit, card templates and regions (§5.2), the extractors that read regions through the text reader, the scan screen, the tray and its sheets, manual capture, the entry points with a target and an intent, a Koin scan-session scope, showing localized names and images, and fixtures recorded from the owner's cards.
- **Out, to M2c (stand automation):** stand calibration (§5.1), the card outline and flattening, the trigger wired to live frames, the exposure-bracketed burst and focus (§5.4), haptic and sound feedback, tuned thresholds, and the §5.9 latency target.
- **Out, to M3:** the art clue. `ArtClue` exists as a seam and is ignored.

## Decisions

Each of these was open when the plan was written. The reason is recorded so a reviewer can disagree with it.

| Decision | Choice | Why |
|---|---|---|
| One plan or several for M2 | **Three: M2a scan core, M2b camera and scan screens, M2c stand automation and latency.** | The owner's choice (2026-11-30). M2 is about three times M1c. M2a needs no hardware, so it can be built and checked now; the camera-facing plans are written with the phone in the stand. |
| Text recognition engine (M2b builds it) | **ML Kit Text Recognition v2 with the bundled Latin model** (`com.google.mlkit:text-recognition`). | §4.1 names ML Kit. The bundled model works on first launch with no network, no Google account and no download through Play services, which is what "works with no setup" asks for; it costs about 4 MB per architecture. The unbundled variant is 260 KB but fetches its model through Play services on first use. Latin only: collector lines are Latin on every language's cards, and the catalog's names are English. §10.3 already records that ML Kit isn't free software. |
| `:shared:platform` and `FilePicker` | **`:shared:platform` is created in M2b for the camera, the text reader and (M3) the art embedder. `FilePicker` stays in `:shared:features` and the Storage Access Framework code in `:shared:data`.** Spec §4.4 is updated in the same PR as this plan. | The module's job is to keep CameraX, ML Kit and LiteRT out of the data layer. File picking is storage: `AndroidBackupFolder` implements domain ports like the database drivers beside it, and `FilePicker` is a screen's own callback. Moving them would add a `features → platform` dependency and churn for no gain. |
| Checking on real hardware | The owner's Pixel 10 Pro over adb, driven by Claude, with the owner at the stand, **for M2b and M2c, while those plans are written and when they are executed.** M2a's manual flows run on the project emulator. | The owner's answers (2026-11-30). Nothing in M2a touches a camera. The work emulator and the work device are never used. |
| Where `ScanReading` lives | `domain.scan`, not `:shared:recognition`. | `:shared:features` depends on the domain only (§4.2). The resolver produces the domain's type, the way `DefaultCardSearchRepository` implements a domain port with the name matcher. |
| When a card is accepted without asking | In two cases: **the collector line names a printing of the card the name fits best**, or **the name is read exactly and only one printing fits what was read.** Everything else needs review, best guesses first. | §5.6 calls a collector line plus a matching name "nearly conclusive". A name alone can't choose between a card's printings, and a collector line alone is one misread digit from another card, so accepting either would break the ≤ 1 % wrong-printing target (§5.9). M3's art clue is what lifts those two cases over the threshold. |
| A collector line that names another card than the name does | It counts as half support (0.5), and so does the name's own card; the card goes to review with both offered. "Another card" means the name's best candidate is a different card by more than 0.05. | Sets number their cards alphabetically within a colour, so a number one digit off usually names a neighbour whose name is similar ("Talisman of Conviction" next to "Talisman of Creativity"). A loosely matching name must not confirm that neighbour. |
| A collector number read without its set | Half support for the printing with that number; never enough to accept. | Much-reprinted cards have printings a digit apart (Lightning Bolt is 146 in one core set and 149 in the next), and without the set nothing cross-checks the number. |
| A number that is another printing's of the same card | Then no printing counts as "the only one that fits". | The set was probably misread as a sibling: Sol Ring is 259 in one Commander set and 222 in another, and `C13` read as `C18` would otherwise confirm the wrong year. |
| Scoring | `score = 0.4 × name agreement + 0.6 × collector agreement`, accepted at 0.85. Collector agreement is 1.0, 0.5 for half support (the two rows above, and a printing in the set that was read but not at the number), or 0. | §5.6 asks for weights per clue type. With these, neither clue alone can reach the threshold (0.4 and 0.6), both together can (1.0), and a name that only loosely fits (below about 0.63) can't ride on a collector line. They are constructor parameters, tuned against recorded fixtures in M2b and again when art arrives. |
| The text reader's confidence | A floor, not a factor: a clue the reader was less than 0.5 sure of counts as missing. | Text agreement (§5.4) already lowers a clue's confidence when a burst's frames disagree. Multiplying scores by an engine's raw confidence would tie the threshold to numbers nobody has measured yet. |
| Checking set codes | The parser is built from the installed catalog's set codes, like the name matcher is built from its names. | It tells the set code from an artist's name that spells one, and lets `M0M` be read as `MOM`. A misread that fits two sets is left out rather than guessed. |
| What a localized printing is | A row keyed by **catalog printing and language**. The copy keeps pointing at the catalog's printing. | §5.7 could be read as the copy pointing at Scryfall's localized card. That id isn't in the catalog, so every screen, price, legality check and Scryfall migration would see the copy as a deleted printing. |
| "Localized details pending" (§5.7) | Derived: a copy is pending when its language differs from its printing's and no row exists for the pair. | A stored flag would have to be kept in step with scans made offline, language edits, undo and restores. Derived, each of those is picked up by the next sync with no extra code. |
| Where localized printings are stored | `collection.db`, a new table, **schema 2** with the project's first migration. | §5.7 says so, and the reason holds: `catalog.db` is replaced wholesale on every refresh, while this must survive refreshes and travel with backups. A restore copies the table too. |
| When localized printings are fetched | As the last step of the card-data sync (launch, "Sync now", the 12-hour worker), at most 50 a run. A card Scryfall doesn't have is remembered and asked about again after 7 days. | 50 requests at one a second fit the worker's time with room to spare. Scryfall adds a set's other languages over its first weeks, so "not there" can't be final. M2b can also call the use case right after a scan. |
| Cards that aren't on a deck's list (§6.5) | A deck that has **missing entries when the session starts** is being built against a list: the first scanned card no missing entry wants raises the question, once. A deck without missing entries takes every card into its main zone. | The spec says "if the deck came from an imported list", but nothing records where a list came from, and lists are also typed in by hand. Without this rule, scanning a pile into a new empty deck would ask about its first card. |
| "Already logged" | Decks only. Each scan stands for one copy: it moves the best copy that no deck holds (the scanned printing before another printing of the card, Unsorted before a folder, the newest first), and with none it creates one and says so. **Copies the target deck already holds are never taken for the scanned card.** A copy one scan of the session found is never used for another. | §6.4, read in that order. A session that is left and picked up again must be able to add the deck's third and fourth Forest, so a copy already in the deck can't mean "this card is done". The price: scanning a whole pile a second time moves or adds every card again. That is visible in the tray ("moved", "added as new") and undoable, and it is in the backlog. Language and finish don't take part: finish isn't known at scan time. |
| Correcting a scanned card | A new copy changing to another printing of the same card is an edit, so its condition and notes stay. Anything else (another card, or a copy "Already logged" moved) is undone and committed again. | An edit can't turn a copy into another card (M1a's rule), and a moved copy that turns out wrong must go back where it was. Each step is its own batch, so History shows what happened. |
| Voting across a burst's frames | Frames vote for what they say (the card, or the parsed set, number and language), not for their exact text. | Three frames that read "Lightning Bolt R", "Lightning Bolt" and "Lightning Bolt 8" agree. Compared as text they would be three disagreeing votes, and the clue would fall under the confidence floor. |
| A scan undone, or its card removed, from another screen | The tray lets go of it: undoing the item just removes it, and choosing a card commits it afresh. Any item can also be forgotten, which takes it out of the tray and leaves the collection alone. | History, the app's Undo snackbar and the collection screens can change a scanned card behind the tray's back. Without this an item could be neither undone, corrected nor discarded. |
| A commit that fails while scanning | The card stays in the tray as needs review with the reason; scanning goes on. | §11.1: scanning never blocks on an error. Choosing the card tries again. |
| The needs-review inbox | Lives as long as the session. | §5.8 asks for "a session inbox". Surviving a killed app needs the photos and candidates on disk; that is in the backlog. |
| `Capture` in the trigger | A state the trigger stays in until the caller reports the burst finished; then a cooldown during which frames are ignored. | The burst changes exposure three times, which looks like motion. Without the hold, every capture would trigger another. |
| Thresholds for motion, settling and glare | Constructor parameters with reasonable defaults. | §5.3 asks for that. Real values need frames from the stand, which is M2c. |
| Clue fixtures | Written by hand from how cards are printed, checked against Scryfall's images of six cards from 2014 to 2024. | §11.2 wants fixtures made from the owner's photos. Those need the camera and the text reader, so M2b records them and adds them to the same list. |
| The prototype branch | Kept as `scratch/m2a-prototype`: one commit per task, in task order, holding exactly this plan's code. | The owner's request (2026-11-30). An executor may cherry-pick a task's commit instead of retyping its code; see **Execution**. |

**How this plan's code was checked.** Every code block below was built in a throwaway worktree on top of `main` (`dc7d0e6`) before the plan was written, and the blocks are taken from that branch's commits by a script, so they can't differ from what was built.
- `./gradlew check :androidApp:assembleDebug` passed on the finished branch: 520 JVM tests, 391 iOS simulator tests, the Koin check and lint.
- `./gradlew jvmTest :androidApp:testDebugUnitTest` passed at each of the eleven commits in order (331, 347, 360, 378, 397, 419, 450, 489, 497, 520 and 520 JVM tests).
- A main-model reviewer then read the plan and probed the prototype with throwaway tests, twice. Its findings were fixed in the prototype, with tests, before this version of the plan was generated. Two were blocking: a number one digit off could bring in the neighbouring card, and (after the first round) a session picked up again could not add further copies of a card.
- On the project emulator the prototype was installed over the M1c build: `collection.db` went from schema 1 to schema 2 with its three copies and eleven batches intact, and `PRAGMA integrity_check` said `ok`. With the copies' language set to German, the launch sync fetched three localized printings from Scryfall ("Blitzschlag", "Schwerter zu Pflugscharen", "Shiko und Narset, vereint"). The finished build, with the review fixes, was installed again: a copy set to French got "Foudre", and one set to Latin was recorded as a card Scryfall doesn't have.
- Not run: restoring an M1c backup through the app's own screens on the new build (the JVM test `aBackupFromSchemaOneIsMigratedAndRestored` covers the logic), Android's own backup and restore across the schema change, and the scheduled worker. Task 11's manual flows cover them.

So a block that doesn't compile during execution means `main` moved or a step was skipped, not that the plan guessed an API.

## Global constraints

- **Package and modules.** Package root `dev.edulpn.cardscanner`. New recognition code lives in `recognition.image`, `recognition.trigger`, `recognition.clues` and `recognition.resolver`. New domain code lives in `domain.scan`; localized printings sit in `domain.catalog` and `domain.sync`. New data code lives in `data.collection` and `data.scryfall`.
- **Targets and tests.** Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`. Unit tests run with `jvmTest`. Gradle's daemon runs on the Temurin 21 the repo pins (`gradle/gradle-daemon-jvm.properties`); launch Gradle with any JDK 17 or newer. On a machine with no system JDK: `export JAVA_HOME=$(ls -d ~/.gradle/jdks/eclipse_adoptium-17-*/*/Contents/Home | head -1)`. Bytecode target 17.
- **Framework-free modules.** `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines (§4.2). `:shared:recognition` may use the domain's types; the domain never imports `recognition`. No camera, bitmap, Okio, SQLDelight or Android type appears in either: images are `IntArray` and `ByteArray`, photos are reference strings.
- **The collection has one writer.** Only `CollectionLedger` changes what screens see. A scan is one batch; correcting or undoing a scanned card goes through the ledger too. Localized printings aren't collection state and don't go through the ledger.
- **Scanning never blocks on an error (§11.1).** A reading nothing could be made of, and a commit that fails, both become tray items that need review.
- **Never guess a printing into the collection.** A card is committed without asking only at or above the resolver's threshold. Below it nothing is written until the user picks.
- **`collection.db` is the user's data.** Its schema changes only through a numbered migration (`collectionSqldelight/migrations/N.sqm`) with a committed snapshot (`databases/N+1.db`), and every migration is tested from the previous snapshot with data in it, both by opening the database and by restoring a backup.
- **Scryfall (§7.6, §10.1).** `/cards/:set/:number/:lang` goes through the shared rate limiter's lookup lane, one request a second. A 404 is an answer; anything else is a failure and is never mistaken for one.
- **Koin (§4.3).** Referenced only in `:shared:app`, `:androidApp` and screen entry points. Every class takes its dependencies as constructor parameters. `KoinModulesVerificationTest` must pass after every task.
- **Commits.** Authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- **Branch.** Work happens on branch `m2a/scan-core`, created from `main`. Never commit to `main`.

## Review focus

The failures most likely to hurt someone using this, and where each is pinned down. A reviewer should look hardest here.

1. **A misread that lands on a real card.** One wrong digit in a collector number names another card, often a neighbour with a similar name; a name one letter off can be another card's name. Neither may be committed without asking. Tests: `aNumberOneDigitOffNeverBringsInTheNeighbouringCard`, `aMisreadNameAndAMisreadNumberTogetherAreNotAccepted`, `aNumberWithoutItsSetNeverPicksAPrintingByItself`, `aSetMisreadAsItsSiblingIsCaughtByTheNumber`, `aCollectorLineAloneIsNotEnoughToAccept`, `whenTheCluesDisagreeBothCardsAreOffered`, `aMisreadNameOfACardPrintedOnceIsNotAccepted`, `twoCardsWhoseNamesFitEquallyWellAreNeverAccepted`, `theNameMustAgreeWellEnoughWithTheCollectorLine`, `aSetTheCardIsNotInIsAContradictionNotAConfirmation` (Task 7); `aMisreadThatCouldBeTwoSetsIsLeftOut`, `anArtistNameThatSpellsASetCodeIsNotTheSet`, `anArtistNameThatEndsLikeALanguageIsNotASetGluedToIt` (Task 4).
2. **A card counted twice, or lost, when something fails mid-scan.** A failed write, two scans arriving together, or an undo blocked by a change made elsewhere must leave the tray saying exactly what is in the collection. Tests: `aCommitThatFailsLeavesTheCardForReviewAndScanningGoesOn`, `scansArrivingTogetherAreAllCommitted`, `anUndoBlockedByALaterChangeKeepsTheItem`, `aCorrectionBlockedPartWayKeepsExactlyTheBatchesThatStand`, `aCardUndoneFromAnotherScreenCanStillBeClearedOrCorrected`, `aCardRemovedFromAnotherScreenCanStillBeClearedOrCorrected`, `anItemTheTrayCanNoLongerUndoCanBeForgotten`, `aSessionPickedUpAgainMovesTheCopiesStillToCome`, `twoCopiesOfACardInOnePileAreTwoDifferentCopies`, `twoCardsSentToTheDecksHomeAreTwoDifferentCopies` (Task 8); `anAlreadyLoggedCardIsMovedNotCounted`, `copiesTheDeckAlreadyHoldsAreNeverTakenForTheScannedCard`, `aCopyStandsForOneScanOnly`, `copiesInAnyDeckAreLeftAloneAndANewCopyIsMarkedAddedAsNew`, `undoingAScanPutsEverythingBack` (Task 6).
3. **Updating the app over a collection made by an older build.** This is the first change to `collection.db`'s schema. The collection must open with everything in it, and a backup made before the update must still restore. Tests: `aSchemaOneDatabaseOpensWithItsDataAndGainsLocalizedPrintings`, `openingItASecondTimeChangesNothing`, `aBackupFromSchemaOneIsMigratedAndRestored`, `localizedPrintingsTravelWithTheBackup` (Task 9); manual flows 1 to 3 (Task 11).
4. **Scryfall failing, or not having the card, while localized printings are fetched.** A dropped connection must keep what was already fetched and must never be recorded as "Scryfall doesn't have it"; a card that really isn't there must not be asked for on every sync. One printing that fails every time must not hold up the others. Tests, all in Task 10: `aFailurePartWayKeepsWhatWasFetchedAndIsThrown`, `onePrintingThatKeepsFailingDoesNotHoldUpTheOnesAfterIt`, `aRunGivesUpAfterThreeFailuresInARow`, `aCardScryfallDoesNotHaveIsRememberedAndAskedAboutAgainAfterAWeek`, `aRunStopsAtItsLimitAndTheNextRunCarriesOn`, `otherFailuresAreNotMistakenForAMissingCard`, `anAnswerInAnotherLanguageOrWithABadIdCountsAsMissing`, `aLocalizedFailureLeavesTheOtherOutcomesStandingAndAsksForARetry`.
5. **The trigger firing twice for one card, or not at all.** The burst's own exposure changes look like motion, lamp flicker sits between the thresholds, and a second card can land during the cooldown. Tests: `theBurstsOwnFlickerIsNotMistakenForACard`, `noiseBetweenTheTwoThresholdsNeverStartsMotion`, `aCardArrivingDuringTheCooldownIsStillCaptured`, `aSecondPressDuringACaptureTakesNoSecondPicture`, `framesAreIgnoredUntilTheCaptureIsReportedFinished` (Task 3). The sequences are written by hand; M2c replays recorded ones.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Catalog lookups for collector lines | — | `domain/catalog/CatalogPorts.kt`, `Catalog.sq`, `data/catalog/SqlCatalogStore.kt`, `testing/` (`Fakes`, `Fixtures`) |
| 2 Frame measurements | — | `recognition/image/` |
| 3 The capture trigger | — | `recognition/trigger/` |
| 4 The collector-line parser | — | `recognition/clues/CollectorLineParser.kt` |
| 5 Text agreement and the name clue | — | `recognition/clues/TextAgreement.kt`, `NameClue.kt` |
| 6 Scan readings and `CommitScan` | — | `domain/scan/ScanReading.kt`, `CommitScan.kt` |
| 7 The resolver | 1, 4, 5, 6 | `recognition/resolver/`, `recognition/clues/BurstReadings.kt` |
| 8 The scan session | 6 | `domain/scan/ScanTray.kt`, `ScanSession.kt`, `domain/collection/CollectionLedger.kt` |
| 9 Localized printings in `collection.db` | — | `domain/catalog/LocalizedPrinting.kt`, `Collection.sq`, `collectionSqldelight/` (migration, snapshot), `data/collection/SqlLocalizedPrintingStore.kt`, `data/backup/SqlBackupArchive.kt`, `testing/LocalizedFakes.kt` |
| 10 Fetching localized printings during sync | 1, 9 | `data/scryfall/` (`ScryfallClient`, `ScryfallDtos`), `data/collection/ScryfallLocalizedPrintingSource.kt`, `domain/sync/`, `features` (`CatalogViewModelTest`), `app/AppModules.kt` |
| 11 Koin wiring and the upgrade flows | 6, 8, 9, 10 | `app/AppModules.kt` |

Three of these dependencies aren't obvious:
- Task 7 needs Task 1 for `FakeCatalogStore.printingAt` and Task 6 for `ScanReading`; it needs nothing from Task 8.
- Task 10 needs Task 1 only for the `language` parameter of the `aPrinting` test fixture.
- Task 10 adds the Koin definitions `SyncCardData` now needs, because `KoinModulesVerificationTest` would fail without them. Task 11 edits the same file in a later wave.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Tasks 1, 2, 3, 4, 5, 6, 9.
2. **Wave B:** Tasks 7, 8, 10.
3. **Wave C:** Task 11.

Wave A has seven tasks. If the 5-hour limit doesn't leave room for all of them, run it as two halves (1, 4, 5, 6, then 2, 3, 9): no task in it depends on another.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m2a/scan-core`. Copy `local.properties` from the main checkout into each worktree. Scratch files go in a per-task directory, never a shared one.
- **Implementers run on a smaller model** (`model: "sonnet"`): the plan is the code. Reviewers stay on the main model.
- **The task's code already exists.** Branch `scratch/m2a-prototype` has one commit per task, in task order, with exactly the code in this plan. There are two ways to produce a task's code, and the owner chooses one for the whole plan before Wave A (the choice is recorded in the handover):
  - **Retype it,** test first, as the steps say: write the failing test, see it fail for the stated reason, implement, see it pass.
  - **Cherry-pick it:** `git cherry-pick <the task's commit>` (the table below), then run the task's test commands and its last step. The steps' "see it fail" runs are skipped, because the code was built test-first when the prototype was made. The review gate is unchanged.
- **If plan code doesn't compile as written,** the agent makes the smallest fix and says so in the commit message, under "Deviations from the plan:". It never weakens or deletes a test.
- **Opt-ins.** Adding `@OptIn(ExperimentalTime::class)` or `@OptIn(ExperimentalCoroutinesApi::class)` wherever the compiler asks is an allowed minimal fix.
- **Test counts.** In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **Review gate before merging.**
  - A separate reviewer agent reads the task's diff against this plan and the spec sections it cites.
  - It reports every finding as blocking or minor. Blocking findings go back to the implementer.
  - Minor findings that aren't fixed are written up in `docs/hardening-backlog.md`, tagged `[M2a Task N]`, before the task is marked complete.
- **Merging.**
  - Each passed task is merged into `m2a/scan-core` with `git merge --no-ff`.
  - Then `./gradlew jvmTest :androidApp:testDebugUnitTest` runs on the merged tip before the next wave.
  - The orchestrator resolves conflicts on the branch. Only `docs/hardening-backlog.md` is likely to conflict.
- **Commits** stay authored as edulpn, with no trailers. Worktrees are removed after their task is merged.

| Task | Prototype commit (`scratch/m2a-prototype`) |
|---|---|
| 1 | "Add the catalog lookups a collector line needs" |
| 2 | "Measure frames: regions, frame-difference energy and the glare score" |
| 3 | "Add the capture trigger state machine" |
| 4 | "Read collector lines" |
| 5 | "Combine text across frames and read name clues" |
| 6 | "Add scan readings and CommitScan with both scan intents" |
| 7 | "Resolve clues into ranked printings" |
| 8 | "Add the scan session and its tray" |
| 9 | "Store localized printings in collection.db (schema 2)" |
| 10 | "Fetch localized printings from Scryfall during the card-data sync" |
| 11 | "Wire CommitScan and StartScanSession into Koin" |

Find a commit with `git log --format='%h %s' main..scratch/m2a-prototype`. The prototype doesn't touch `docs/hardening-backlog.md`: the backlog steps in Tasks 9 and 11 are done by hand either way.

### Stops for the owner

- **Before Wave A:** retype or cherry-pick (above), unless the handover already records the answer.
- **The end:**
  1. Run the manual flows on the project emulator (Task 11, Step 5) and fix what they find.
  2. Push `m2a/scan-core` and open the PR.
  3. A reviewer agent reviews the PR; fix its findings.
  4. Once CI is green, merge without asking (standing rule). Use a local `git merge --no-ff` pushed to `main`, rather than `gh pr merge`, unless the owner has made their email private on GitHub.

### Usage pacing

Check the 5-hour plan limit before dispatching each wave. Going past 90% is fine, but no agent may still be running when the limit is reached: start a wave only if its estimated cost leaves headroom. Otherwise wait for running agents, update the local `HANDOVER.md`, and resume after the reset.

### Done when

The **Done when** list at the end of this plan is met. The final report lists every deviation from the plan's code, anything left unverified, and the backlog entries added.

---

## File map

```
shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/
    catalog/CatalogPorts.kt            + CatalogStore.printingAt, setCodes                          (Task 1)
    catalog/LocalizedPrinting.kt       LocalizedPrinting, LocalizedPrintingStore,
                                       LocalizedPrintingSource                                      (Task 9)
    scan/ScanReading.kt                ScanCandidate, ScanReading, Printing.defaultFinish           (Task 6)
    scan/CommitScan.kt                 ScanIntent, OffListChoice, CommitScan                        (Task 6)
    scan/ScanTray.kt                   TrayItemId, TrayStatus, TrayItem, ScanSessionState           (Task 8)
    scan/ScanSession.kt                StartScanSession, ScanSession                                (Task 8)
    collection/CollectionLedger.kt     + wasUndone                                                  (Task 8)
    sync/ResolveLocalizedPrintings.kt  fetches the localized printings still pending                (Task 10)
    sync/SyncCardData.kt               + the localized step and its outcome                         (Task 10)
shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/
    image/Images.kt                    Region, LumaFrame, PixelImage                                (Task 2)
    image/FrameDifference.kt           energy between two preview frames                            (Task 2)
    image/GlareScorer.kt               the glare score of a region                                  (Task 2)
    trigger/CaptureTrigger.kt          Empty → Motion → Settling → Capture → Cooldown               (Task 3)
    clues/CollectorLineParser.kt       CollectorClue, CollectorLineParser                           (Task 4)
    clues/TextAgreement.kt             TextReading, TextAgreement                                   (Task 5)
    clues/NameClue.kt                  NameCandidate, NameClue, NameClueReader                      (Task 5)
    clues/BurstReadings.kt             a burst's frames vote for a name clue and a collector clue   (Task 7)
    resolver/Clues.kt                  ArtMatch, ArtClue (seam), Clues                              (Task 7)
    resolver/Resolver.kt               clues → ScanReading                                          (Task 7)
shared/data/src/commonMain/
    sqldelight/.../catalog/db/Catalog.sq               + printingAt, setCodes                       (Task 1)
    collectionSqldelight/.../collection/db/Collection.sq  + localized_printing and its queries      (Task 9)
    collectionSqldelight/migrations/1.sqm              schema 1 → 2                                 (Task 9)
    collectionSqldelight/databases/2.db                the schema-2 snapshot                        (Task 9)
    kotlin/.../data/catalog/SqlCatalogStore.kt         + printingAt, setCodes                       (Task 1)
    kotlin/.../data/collection/SqlLocalizedPrintingStore.kt                                         (Task 9)
    kotlin/.../data/backup/SqlBackupArchive.kt         + a restore copies localized printings       (Task 9)
    kotlin/.../data/scryfall/ScryfallClient.kt         + localizedCard                              (Task 10)
    kotlin/.../data/scryfall/ScryfallDtos.kt           + LocalizedCardDto, LocalizedFaceDto         (Task 10)
    kotlin/.../data/collection/ScryfallLocalizedPrintingSource.kt                                   (Task 10)
shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/
    Fakes.kt                           + FakeCatalogStore.printingAt, setCodes                      (Task 1)
    Fixtures.kt                        + aPrinting(language, rarity)                                (Task 1)
    LocalizedFakes.kt                  InMemoryLocalizedPrintingStore, FakeLocalizedPrintingSource  (Task 9)
shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/
    AppModules.kt                      + localized printings (Task 10), scan use cases              (Task 11)
```

Tests sit beside what they test: `shared/recognition/src/commonTest/.../recognition/{image,trigger,clues,resolver}/`, `shared/domain/src/commonTest/.../domain/{scan,sync}/`, `shared/data/src/{commonTest,jvmTest}/.../data/{catalog,collection,backup}/`.

Where a step shows a `diff`, apply it with `git apply` or make the same edits by hand; the lines around each change are there to place it.

---

### Task 1: Catalog lookups for collector lines

A collector line names a printing by set code and collector number. The catalog can't be asked that way yet, and nothing lists its set codes.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt`
- Modify: `shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt` (add three tests)

**Interfaces:**
- Consumes (M0): `CatalogStore`, `SqlCatalogStore`, `CatalogDatabaseHolder.read`, the `printing_set_number` index, `FakeCatalogStore`, `aPrinting`.
- Produces:
  - `suspend fun CatalogStore.printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing?`
  - `suspend fun CatalogStore.setCodes(): Set<SetCode>`
  - `aPrinting(..., language: Language = Language.ENGLISH, rarity: Rarity = Rarity.COMMON)`

**Rules these encode:**
- **One printing per set and number.** The catalog holds English printings plus those that exist in one other language only (§7.2), so a set and number normally give one row. If a set has the number in several languages, the English row wins, because that is the printing copies point at.
- **No catalog, no answers:** `printingAt` is null and `setCodes` is empty, like every other `CatalogStore` read.

- [ ] **Step 1: Create the branch**

```bash
git switch main && git pull --ff-only && git switch -c m2a/scan-core
```

(The orchestrator does this once before Wave A; a task agent skips it.)

- [ ] **Step 2: Extend the fixture and write the failing tests**

```diff
diff --git a/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt b/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt
--- a/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt
+++ b/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt
@@ -6,8 +6,12 @@ import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
 import dev.edulpn.cardscanner.data.scryfall.SetDto
 import dev.edulpn.cardscanner.domain.catalog.CardName
 import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
+import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
+import dev.edulpn.cardscanner.domain.catalog.Language
 import dev.edulpn.cardscanner.domain.catalog.Legality
 import dev.edulpn.cardscanner.domain.catalog.ManaColor
+import dev.edulpn.cardscanner.domain.catalog.Printing
+import dev.edulpn.cardscanner.domain.catalog.SetCode
 import dev.edulpn.cardscanner.testing.aPrinting
 import dev.edulpn.cardscanner.testing.oracleIdOf
 import kotlinx.coroutines.Dispatchers
@@ -140,4 +144,46 @@ class SqlCatalogStoreTest {
         )
         assertEquals(emptyMap(), store.printings(emptyList()))
     }
+
+    @Test
+    fun findsThePrintingACollectorLineNames() = runTest {
+        val bolt = aPrinting(n = 1, setCode = "dmu", collectorNumber = "137")
+        val japaneseOnly = aPrinting(n = 2, setCode = "war", collectorNumber = "180★", language = Language("ja"))
+        val english = aPrinting(n = 3, setCode = "war", collectorNumber = "180")
+        // The same number in two languages: the English printing is the one the catalog stands for.
+        val german = aPrinting(n = 4, setCode = "war", collectorNumber = "180", language = Language("de"))
+        buildCandidate(listOf(bolt, japaneseOnly, german, english).map(::rowOf), meta)
+        holder.swapIn(files.next)
+
+        assertEquals(bolt, store.printingAt(SetCode.of("DMU"), CollectorNumber("137")))
+        assertEquals(japaneseOnly, store.printingAt(SetCode.of("war"), CollectorNumber("180★")))
+        assertEquals(english, store.printingAt(SetCode.of("war"), CollectorNumber("180")))
+        assertNull(store.printingAt(SetCode.of("dmu"), CollectorNumber("138")))
+        assertNull(store.printingAt(SetCode.of("xyz"), CollectorNumber("137")))
+    }
+
+    @Test
+    fun listsEverySetCodeOnce() = runTest {
+        val rows = listOf(
+            aPrinting(n = 1, setCode = "dmu", collectorNumber = "1"),
+            aPrinting(n = 2, setCode = "dmu", collectorNumber = "2"),
+            aPrinting(n = 3, setCode = "2x2", collectorNumber = "1"),
+        ).map(::rowOf)
+        buildCandidate(rows, meta)
+        holder.swapIn(files.next)
+
+        assertEquals(setOf(SetCode.of("dmu"), SetCode.of("2x2")), store.setCodes())
+    }
+
+    @Test
+    fun noCatalogMeansNoSetCodesAndNoPrintingAt() = runTest {
+        assertEquals(emptySet(), store.setCodes())
+        assertNull(store.printingAt(SetCode.of("dmu"), CollectorNumber("137")))
+    }
+
+    private fun rowOf(printing: Printing) = CatalogRow(
+        printing = printing, layout = "normal", frame = "2015", manaCost = "{1}", manaValue = 1.0, colorIdentity = "",
+        legalitiesJson = "{}", imageLarge = null, imageArtCrop = null,
+        faces = emptyList(), names = setOf(printing.name),
+    )
 }
diff --git a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt
--- a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt
+++ b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt
@@ -37,6 +37,8 @@ fun aPrinting(
     isArtSeries: Boolean = false,
     legalities: Map<String, Legality> = emptyMap(),
     colorIdentity: Set<ManaColor> = emptySet(),
+    language: Language = Language.ENGLISH,
+    rarity: Rarity = Rarity.COMMON,
 ): Printing = Printing(
     id = PrintingId(testUuid(n)),
     oracleId = oracleIdOf(oracle),
@@ -45,8 +47,8 @@ fun aPrinting(
     setCode = SetCode.of(setCode),
     setName = "Test Set",
     collectorNumber = CollectorNumber(collectorNumber),
-    language = Language.ENGLISH,
-    rarity = Rarity.COMMON,
+    language = language,
+    rarity = rarity,
     finishes = finishes,
     releasedAt = releasedAt,
     isPromo = isPromo,
```

- [ ] **Step 3: Run the tests to see them fail**

Run: `./gradlew :shared:data:jvmTest --tests '*SqlCatalogStoreTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'printingAt'` and `Unresolved reference 'setCodes'`.

- [ ] **Step 4: Add the two lookups to the port, the SQL, the store and the fake**

```diff
diff --git a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt
--- a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt
+++ b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt
@@ -6,9 +6,11 @@ import dev.edulpn.cardscanner.data.catalog.db.CatalogQueries
 import dev.edulpn.cardscanner.domain.catalog.CardName
 import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
 import dev.edulpn.cardscanner.domain.catalog.CatalogStore
+import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
 import dev.edulpn.cardscanner.domain.catalog.OracleId
 import dev.edulpn.cardscanner.domain.catalog.Printing
 import dev.edulpn.cardscanner.domain.catalog.PrintingId
+import dev.edulpn.cardscanner.domain.catalog.SetCode
 import kotlinx.coroutines.CoroutineDispatcher
 import kotlinx.coroutines.withContext
 import kotlin.time.ExperimentalTime
@@ -46,6 +48,14 @@ class SqlCatalogStore(
         }.orEmpty()
     }
 
+    override suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing? = withContext(io) {
+        holder.read { it.catalogQueries.printingAt(setCode.value, collectorNumber.value).executeAsOneOrNull()?.toDomain() }
+    }
+
+    override suspend fun setCodes(): Set<SetCode> = withContext(io) {
+        holder.read { db -> db.catalogQueries.setCodes().executeAsList().map(SetCode::of).toSet() }.orEmpty()
+    }
+
     private fun readMeta(queries: CatalogQueries): CatalogMeta? {
         val bulk = queries.metaValue(MetaKeys.BULK_UPDATED_AT).executeAsOneOrNull() ?: return null
         return CatalogMeta(
diff --git a/shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq b/shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq
--- a/shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq
+++ b/shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq
@@ -95,6 +95,12 @@ SELECT * FROM printing WHERE oracle_id = ? ORDER BY released_at DESC, set_code,
 allNames:
 SELECT oracle_id, name FROM card_name;
 
+printingAt:
+SELECT * FROM printing WHERE set_code = ? AND collector_number = ? ORDER BY lang != 'en', id LIMIT 1;
+
+setCodes:
+SELECT DISTINCT set_code FROM printing;
+
 printingCount:
 SELECT count(*) FROM printing;
 
diff --git a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt
--- a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt
+++ b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt
@@ -11,6 +11,15 @@ interface CatalogStore {
     /** Newest release first. */
     suspend fun printingsOf(oracleId: OracleId): List<Printing>
     suspend fun allNames(): List<CardName>
+
+    /**
+     * The printing a collector line names (spec §5.5): the card with [collectorNumber] in [setCode]. When a set has
+     * that number in several languages, the English one.
+     */
+    suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing?
+
+    /** Every set code the catalog has a printing for: what a collector line's set code is checked against. */
+    suspend fun setCodes(): Set<SetCode>
 }
 
 interface FreshnessSource {
diff --git a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt
--- a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt
+++ b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt
@@ -8,13 +8,16 @@ import dev.edulpn.cardscanner.domain.catalog.CatalogAction
 import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
 import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
 import dev.edulpn.cardscanner.domain.catalog.CatalogStore
+import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
 import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
 import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
 import dev.edulpn.cardscanner.domain.catalog.InstallProgress
+import dev.edulpn.cardscanner.domain.catalog.Language
 import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
 import dev.edulpn.cardscanner.domain.catalog.OracleId
 import dev.edulpn.cardscanner.domain.catalog.Printing
 import dev.edulpn.cardscanner.domain.catalog.PrintingId
+import dev.edulpn.cardscanner.domain.catalog.SetCode
 import kotlinx.coroutines.CompletableDeferred
 
 class FakeCatalogStore(
@@ -36,6 +39,12 @@ class FakeCatalogStore(
         allNamesCalls++
         return names
     }
+
+    override suspend fun printingAt(setCode: SetCode, collectorNumber: CollectorNumber): Printing? =
+        printings.filter { it.setCode == setCode && it.collectorNumber == collectorNumber }
+            .minWithOrNull(compareBy({ it.language != Language.ENGLISH }, { it.id.value }))
+
+    override suspend fun setCodes(): Set<SetCode> = printings.map { it.setCode }.toSet()
 }
 
 class FakeFreshnessSource(
```

`CatalogPorts.kt` needs no new imports: `SetCode` and `CollectorNumber` are in its package.

- [ ] **Step 5: Run the tests to see them pass**

Run: `./gradlew :shared:data:jvmTest --tests '*SqlCatalogStoreTest*' --console=plain`
Expected: BUILD SUCCESSFUL, with `findsThePrintingACollectorLineNames`, `listsEverySetCodeOnce` and `noCatalogMeansNoSetCodesAndNoPrintingAt` among the tests.

- [ ] **Step 6: Run every unit test**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (331 JVM tests when this task is alone on the branch).

- [ ] **Step 7: Commit**

```bash
git add shared/domain shared/data shared/testing
git commit -m "Add the catalog lookups a collector line needs"
```

---

### Task 2: Frame measurements

Two numbers the scan pipeline reads off pixels: how much the picture changed between two preview frames (the trigger's input), and how much of a region is glare. Both work on plain arrays, so they run in JVM tests and on iOS unchanged.

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/Images.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/FrameDifference.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/GlareScorer.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/image/FrameDifferenceTest.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/image/GlareScorerTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `data class Region(left: Double, top: Double, right: Double, bottom: Double)` with `Region.FULL`: fractions of the image, origin top left.
  - `class LumaFrame(width: Int, height: Int, luma: ByteArray, rowStride: Int = width)`: one brightness byte per pixel.
  - `class PixelImage(width: Int, height: Int, pixels: IntArray)`: one ARGB int per pixel.
  - `FrameDifference.energy(previous: LumaFrame, current: LumaFrame, area: Region = Region.FULL, step: Int = 4): Double` in 0.0–1.0.
  - `GlareScorer(minBrightness: Int = 240, maxChroma: Int = 30).score(image: PixelImage, region: Region = Region.FULL): Double` in 0.0–1.0.

**Rules these encode:**
- **Energy is the mean brightness change** inside the area, sampled every `step` pixels: 0.0 for identical frames, 1.0 for black turning white (§5.3).
- **A camera's rows can be longer than the picture** (`rowStride`); the padding holds junk and is never read.
- **Glare is the share of blown-out pixels** in a region: nearly white and nearly colourless (§5.4). A bright yellow, or a pale grey card frame under the limit, is not glare.
- **A region always covers at least one pixel,** however small the image.

- [ ] **Step 1: Write the failing tests**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/image/FrameDifferenceTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FrameDifferenceTest {
    private fun frame(width: Int, height: Int, rowStride: Int = width, brightness: (x: Int, y: Int) -> Int): LumaFrame {
        val bytes = ByteArray(rowStride * height) { 77 } // padding bytes hold junk, as a camera's do
        for (y in 0 until height) for (x in 0 until width) bytes[y * rowStride + x] = brightness(x, y).toByte()
        return LumaFrame(width, height, bytes, rowStride)
    }

    @Test
    fun identicalFramesHaveNoEnergy() {
        val a = frame(40, 30) { x, y -> (x * 5 + y) % 256 }
        val b = frame(40, 30) { x, y -> (x * 5 + y) % 256 }

        assertEquals(0.0, FrameDifference.energy(a, b))
    }

    @Test
    fun blackTurningWhiteIsTheMostEnergyThereIs() {
        val black = frame(40, 30) { _, _ -> 0 }
        val white = frame(40, 30) { _, _ -> 255 }

        assertEquals(1.0, FrameDifference.energy(black, white))
        assertEquals(1.0, FrameDifference.energy(white, black))
    }

    @Test
    fun onlyChangesInsideTheAreaCount() {
        val before = frame(40, 40) { _, _ -> 100 }
        // Something moves in the right half only.
        val after = frame(40, 40) { x, _ -> if (x >= 20) 200 else 100 }
        val leftHalf = Region(0.0, 0.0, 0.5, 1.0)
        val rightHalf = Region(0.5, 0.0, 1.0, 1.0)

        assertEquals(0.0, FrameDifference.energy(before, after, leftHalf, step = 1))
        assertEquals(100 / 255.0, FrameDifference.energy(before, after, rightHalf, step = 1), absoluteTolerance = 1e-9)
        assertEquals(50 / 255.0, FrameDifference.energy(before, after, Region.FULL, step = 1), absoluteTolerance = 1e-9)
    }

    @Test
    fun rowPaddingIsNeverRead() {
        val before = frame(30, 20, rowStride = 48) { _, _ -> 10 }
        val after = frame(30, 20, rowStride = 48) { _, _ -> 10 }
        // Different junk in the padding of one frame.
        for (y in 0 until 20) for (x in 30 until 48) after.luma[y * 48 + x] = 200.toByte()

        assertEquals(0.0, FrameDifference.energy(before, after, step = 1))
    }

    @Test
    fun brightnessAbove127IsNotReadAsNegative() {
        val dim = frame(8, 8) { _, _ -> 120 }
        val bright = frame(8, 8) { _, _ -> 130 }

        assertEquals(10 / 255.0, FrameDifference.energy(dim, bright, step = 1), absoluteTolerance = 1e-9)
    }

    @Test
    fun aRegionThinnerThanOnePixelStillReadsOnePixel() {
        val before = frame(10, 10) { _, _ -> 0 }
        val after = frame(10, 10) { _, _ -> 255 }

        assertEquals(1.0, FrameDifference.energy(before, after, Region(0.5, 0.5, 0.501, 0.501)))
    }

    @Test
    fun framesOfDifferentSizesAreRefused() {
        assertFailsWith<IllegalArgumentException> {
            FrameDifference.energy(frame(10, 10) { _, _ -> 0 }, frame(20, 10) { _, _ -> 0 })
        }
    }

    @Test
    fun aRegionMustLieInsideTheImage() {
        assertFailsWith<IllegalArgumentException> { Region(0.2, 0.0, 0.1, 1.0) }
        assertFailsWith<IllegalArgumentException> { Region(0.0, 0.0, 1.1, 1.0) }
        assertFailsWith<IllegalArgumentException> { Region(-0.1, 0.0, 1.0, 1.0) }
    }

    @Test
    fun aFrameMustHoldEnoughBytes() {
        assertFailsWith<IllegalArgumentException> { LumaFrame(10, 10, ByteArray(99)) }
        // The last row needs no padding after it.
        LumaFrame(10, 10, ByteArray(16 * 9 + 10), rowStride = 16)
    }
}
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/image/GlareScorerTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.image

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GlareScorerTest {
    private val scorer = GlareScorer()

    private fun rgb(red: Int, green: Int, blue: Int): Int = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue

    private fun image(width: Int, height: Int, colour: (x: Int, y: Int) -> Int) =
        PixelImage(width, height, IntArray(width * height) { colour(it % width, it / width) })

    @Test
    fun aNormallyLitCardHasNoGlare() {
        val nameBar = image(20, 10) { x, _ -> if (x % 3 == 0) rgb(30, 25, 20) else rgb(215, 205, 180) }

        assertEquals(0.0, scorer.score(nameBar))
    }

    @Test
    fun aBlownOutPatchCountsByItsShareOfTheRegion() {
        // The left quarter is a white hot spot.
        val picture = image(40, 10) { x, _ -> if (x < 10) rgb(255, 255, 252) else rgb(120, 90, 60) }

        assertEquals(0.25, scorer.score(picture))
        assertEquals(1.0, scorer.score(picture, Region(0.0, 0.0, 0.25, 1.0)))
        assertEquals(0.0, scorer.score(picture, Region(0.25, 0.0, 1.0, 1.0)))
    }

    @Test
    fun brightButColourfulPixelsAreNotGlare() {
        val yellow = image(10, 10) { _, _ -> rgb(255, 250, 40) }
        val paleBlue = image(10, 10) { _, _ -> rgb(190, 215, 255) }

        assertEquals(0.0, scorer.score(yellow))
        assertEquals(0.0, scorer.score(paleBlue))
    }

    @Test
    fun paleGreyBelowTheBrightnessLimitIsNotGlare() {
        val whiteCardFrame = image(10, 10) { _, _ -> rgb(232, 230, 224) }

        assertEquals(0.0, scorer.score(whiteCardFrame))
    }

    @Test
    fun theLimitsCanBeTuned() {
        val picture = image(10, 10) { _, _ -> rgb(232, 230, 224) }

        assertEquals(1.0, GlareScorer(minBrightness = 225).score(picture))
        assertEquals(0.0, GlareScorer(minBrightness = 225, maxChroma = 5).score(picture))
    }

    @Test
    fun theAlphaChannelIsIgnored() {
        val opaque = image(4, 4) { _, _ -> rgb(250, 250, 250) }
        val transparent = PixelImage(4, 4, IntArray(16) { 0x00FAFAFA })

        assertEquals(scorer.score(opaque), scorer.score(transparent))
    }

    @Test
    fun anImageMustMatchItsSize() {
        assertFailsWith<IllegalArgumentException> { PixelImage(4, 4, IntArray(15)) }
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*FrameDifferenceTest*' --tests '*GlareScorerTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'LumaFrame'` (and `Region`, `PixelImage`, `FrameDifference`, `GlareScorer`).

- [ ] **Step 3: Write the image types and the two measurements**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/Images.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.image

/**
 * A rectangle inside an image, as fractions of its width and height, so the same region fits any resolution.
 * `(0, 0)` is the top-left corner.
 */
data class Region(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(left >= 0.0 && top >= 0.0 && right <= 1.0 && bottom <= 1.0 && left < right && top < bottom) {
            "Not a region inside the image: $left, $top, $right, $bottom"
        }
    }

    companion object {
        val FULL = Region(0.0, 0.0, 1.0, 1.0)
    }
}

/**
 * Brightness only: one byte per pixel, row by row. A camera preview frame's Y plane is exactly this, and
 * [rowStride] is how many bytes each of its rows takes, which can be more than [width].
 */
class LumaFrame(val width: Int, val height: Int, val luma: ByteArray, val rowStride: Int = width) {
    init {
        require(width > 0 && height > 0 && rowStride >= width) { "Bad frame size: $width x $height, stride $rowStride" }
        require(luma.size >= rowStride * (height - 1) + width) { "Frame data is too short for $width x $height" }
    }
}

/** A colour image: one ARGB int per pixel, row by row. */
class PixelImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0) { "Bad image size: $width x $height" }
        require(pixels.size == width * height) { "Expected ${width * height} pixels, got ${pixels.size}" }
    }
}

/** The pixels a [Region] covers: `x0 until x1`, `y0 until y1`. Never empty. */
internal class PixelBounds(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

internal fun Region.boundsIn(width: Int, height: Int): PixelBounds {
    val x0 = (left * width).toInt().coerceIn(0, width - 1)
    val y0 = (top * height).toInt().coerceIn(0, height - 1)
    val x1 = (right * width).toInt().coerceIn(x0 + 1, width)
    val y1 = (bottom * height).toInt().coerceIn(y0 + 1, height)
    return PixelBounds(x0, y0, x1, y1)
}
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/FrameDifference.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.image

import kotlin.math.abs

/** How much the picture changed between two preview frames: the input of the capture trigger (spec §5.3). */
object FrameDifference {
    /**
     * The mean brightness change inside [area], from 0.0 (identical) to 1.0 (black turned white). Only every
     * [step]th pixel in each direction is read, which is plenty for telling "a card is moving" from "nothing moves".
     */
    fun energy(previous: LumaFrame, current: LumaFrame, area: Region = Region.FULL, step: Int = 4): Double {
        require(previous.width == current.width && previous.height == current.height) {
            "Frames differ in size: ${previous.width} x ${previous.height} and ${current.width} x ${current.height}"
        }
        require(step >= 1) { "step must be at least 1" }
        val bounds = area.boundsIn(current.width, current.height)
        var total = 0L
        var samples = 0
        var y = bounds.y0
        while (y < bounds.y1) {
            var x = bounds.x0
            while (x < bounds.x1) {
                val before = previous.luma[y * previous.rowStride + x].toInt() and 0xFF
                val after = current.luma[y * current.rowStride + x].toInt() and 0xFF
                total += abs(after - before)
                samples++
                x += step
            }
            y += step
        }
        return total.toDouble() / (samples * 255.0)
    }
}
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/image/GlareScorer.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.image

/**
 * Measures glare (spec §5.4): light bouncing off a sleeve shows up as pixels that are nearly white and have almost
 * no colour left. Both limits are constructor parameters, so they can be tuned against real photos.
 */
class GlareScorer(
    /** A pixel counts as blown out only when its brightest channel is at least this (0–255). */
    private val minBrightness: Int = 240,
    /** …and its brightest and darkest channels are at most this far apart. */
    private val maxChroma: Int = 30,
) {
    /** The fraction of [region]'s pixels that are blown out, from 0.0 (clean) to 1.0 (all glare). */
    fun score(image: PixelImage, region: Region = Region.FULL): Double {
        val bounds = region.boundsIn(image.width, image.height)
        var glared = 0
        for (y in bounds.y0 until bounds.y1) {
            for (x in bounds.x0 until bounds.x1) {
                val pixel = image.pixels[y * image.width + x]
                val red = (pixel shr 16) and 0xFF
                val green = (pixel shr 8) and 0xFF
                val blue = pixel and 0xFF
                val brightest = maxOf(red, green, blue)
                val darkest = minOf(red, green, blue)
                if (brightest >= minBrightness && brightest - darkest <= maxChroma) glared++
            }
        }
        return glared.toDouble() / ((bounds.x1 - bounds.x0) * (bounds.y1 - bounds.y0))
    }
}
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*FrameDifferenceTest*' --tests '*GlareScorerTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 16 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/recognition
git commit -m "Measure frames: regions, frame-difference energy and the glare score"
```

---

### Task 3: The capture trigger

The state machine of §5.3. It is fed one number per preview frame and decides when a card has arrived and come to rest.

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/trigger/CaptureTrigger.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/trigger/CaptureTriggerTest.kt`

**Interfaces:**
- Consumes: nothing. (Its input is what Task 2's `FrameDifference.energy` returns, but it only takes the number.)
- Produces:
  - `class CaptureTrigger(motionThreshold: Double = 0.04, settleThreshold: Double = 0.015, settleMs: Long = 250, cooldownMs: Long = 300)`
  - `enum class CaptureTrigger.State { EMPTY, MOTION, SETTLING, CAPTURE, COOLDOWN }` and `val state: State`
  - `fun onFrame(timeMs: Long, energy: Double): Boolean`: true when this frame starts a capture.
  - `fun onManualCapture(): Boolean`: the shutter button and the volume keys.
  - `fun onCaptureFinished(timeMs: Long)`

**Rules these encode:**
- `Empty → Motion` when energy reaches `motionThreshold`. `Motion → Settling` when it drops below `settleThreshold`, which is lower, so noise between the two can't flip the state back and forth.
- `Settling → Capture` once energy has stayed below `settleThreshold` for `settleMs` (250 ms). Any frame at or above it sends the trigger back to `Motion`, and the wait starts again.
- **One motion-then-settle cycle is one card.** Two identical cards in a row are captured twice.
- **`Capture` holds until the caller says the burst is over.** Frames in between are ignored: the burst's exposure changes look like motion.
- **`Cooldown` ignores frames for `cooldownMs`,** then judges the first frame afresh: `Motion` if something is moving (the next card), `Empty` otherwise.
- **Manual capture works from any state,** except that a second press during a capture does nothing.
- Times are milliseconds from any steady clock. The class holds no clock and no thread.

- [ ] **Step 1: Write the failing test**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/trigger/CaptureTriggerTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.trigger

import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Replays frame-difference sequences (spec §11.2): one energy value per preview frame, 33 ms apart, as a 30 fps
 * camera gives them. The sequences here are written by hand; recorded ones from the stand join them in M2c.
 */
class CaptureTriggerTest {
    private val trigger = CaptureTrigger(motionThreshold = 0.04, settleThreshold = 0.015, settleMs = 250, cooldownMs = 300)

    private val still = 0.003
    private val quiet = List(10) { still }

    /** A card landing: a sharp rise, a few frames of sliding, then stillness. */
    private val drop = listOf(0.02, 0.21, 0.35, 0.18, 0.09, 0.05, 0.03, 0.012, 0.006) + List(12) { still }

    /**
     * Feeds [energies] one frame every 33 ms and returns the times of the captures. Each capture's burst takes
     * [burstMs], during which the exposure changes make the frames differ a lot.
     */
    private fun replay(energies: List<Double>, startMs: Long = 0, burstMs: Long = 200): List<Long> {
        val captures = mutableListOf<Long>()
        var burstEndsAt: Long? = null
        energies.forEachIndexed { index, energy ->
            val time = startMs + index * 33L
            val ending = burstEndsAt
            if (ending != null && time >= ending) {
                trigger.onCaptureFinished(ending)
                burstEndsAt = null
            }
            val seen = if (burstEndsAt != null) 0.5 else energy
            if (trigger.onFrame(time, seen)) {
                captures += time
                burstEndsAt = time + burstMs
            }
        }
        return captures
    }

    @Test
    fun aDroppedCardIsCapturedOnceItHasBeenStillForTheSettleTime() {
        val captures = replay(quiet + drop + quiet)

        // Frame 17 (561 ms) is the first one below the settle threshold; 250 ms later is frame 25 (825 ms).
        assertEquals(listOf(825L), captures)
    }

    @Test
    fun nothingHappensWhileNothingMoves() {
        assertEquals(emptyList(), replay(List(300) { still }))
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun noiseBetweenTheTwoThresholdsNeverStartsMotion() {
        // Camera noise and a flickering lamp: above the settle threshold, below the motion one.
        val noise = List(300) { if (it % 2 == 0) 0.03 else 0.01 }

        assertEquals(emptyList(), replay(noise))
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun twoIdenticalCardsDroppedOneAfterTheOtherAreCapturedTwice() {
        val captures = replay(quiet + drop + quiet + drop + quiet)

        assertEquals(2, captures.size)
    }

    @Test
    fun aCardThatKeepsSlidingRestartsTheWait() {
        // Still for 200 ms, a nudge, then still for good.
        val energies = listOf(0.3, 0.2) + List(6) { still } + listOf(0.02) + List(12) { still }

        val captures = replay(energies)

        // The nudge at frame 8 is above the settle threshold, so the 250 ms start again at frame 9 (297 ms).
        assertEquals(listOf(561L), captures)
    }

    @Test
    fun theBurstsOwnFlickerIsNotMistakenForACard() {
        // After the capture the card just lies there: the only movement is the burst's exposure changes.
        val captures = replay(quiet + drop + List(60) { still })

        assertEquals(1, captures.size)
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun aCardArrivingDuringTheCooldownIsStillCaptured() {
        trigger.onFrame(0, 0.3)
        trigger.onFrame(33, still)
        assertTrue(trigger.onFrame(300, still))
        trigger.onCaptureFinished(500)
        assertEquals(State.COOLDOWN, trigger.state)

        // The next card lands while the trigger is still cooling down, and is moving when the cooldown ends.
        assertFalse(trigger.onFrame(600, 0.3))
        assertEquals(State.COOLDOWN, trigger.state)
        assertFalse(trigger.onFrame(800, 0.2))
        assertEquals(State.MOTION, trigger.state)
        assertFalse(trigger.onFrame(833, still))
        assertTrue(trigger.onFrame(1100, still))
    }

    @Test
    fun theShutterCapturesFromAnyState() {
        assertEquals(State.EMPTY, trigger.state)
        assertTrue(trigger.onManualCapture())
        assertEquals(State.CAPTURE, trigger.state)
        trigger.onCaptureFinished(100)

        trigger.onFrame(500, 0.3)
        assertEquals(State.MOTION, trigger.state)
        assertTrue(trigger.onManualCapture())
        trigger.onCaptureFinished(600)

        assertEquals(State.COOLDOWN, trigger.state)
        assertTrue(trigger.onManualCapture())
    }

    @Test
    fun aSecondPressDuringACaptureTakesNoSecondPicture() {
        assertTrue(trigger.onManualCapture())

        assertFalse(trigger.onManualCapture())
        assertFalse(trigger.onFrame(10, 0.5))
        assertEquals(State.CAPTURE, trigger.state)
    }

    @Test
    fun framesAreIgnoredUntilTheCaptureIsReportedFinished() {
        trigger.onManualCapture()

        repeat(100) { assertFalse(trigger.onFrame(it * 33L, 0.4)) }

        assertEquals(State.CAPTURE, trigger.state)
    }

    @Test
    fun finishingWithoutACaptureChangesNothing() {
        trigger.onFrame(0, 0.3)

        trigger.onCaptureFinished(10)

        assertEquals(State.MOTION, trigger.state)
    }

    @Test
    fun aSettleTimeOfZeroCapturesOnTheFirstStillFrame() {
        val instant = CaptureTrigger(settleMs = 0)
        instant.onFrame(0, 0.3)

        assertTrue(instant.onFrame(33, 0.001))
    }

    @Test
    fun theSettleThresholdMustBeBelowTheMotionThreshold() {
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(motionThreshold = 0.02, settleThreshold = 0.02) }
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(settleThreshold = 0.0) }
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(settleMs = -1) }
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CaptureTriggerTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'CaptureTrigger'`.

- [ ] **Step 3: Write the trigger**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/trigger/CaptureTrigger.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.trigger

/**
 * Decides when to take a card's picture (spec §5.3): a card arriving makes the picture change, and once it has been
 * still for [settleMs] it is captured. One motion-then-settle cycle is one card, so two identical cards dropped one
 * after the other are captured twice.
 *
 * It knows nothing about cameras. The caller feeds it how much each preview frame differs from the one before
 * (`FrameDifference.energy`) with a time in milliseconds from any steady clock, and tells it when a capture is over.
 * Not thread-safe: call it from one thread.
 */
class CaptureTrigger(
    /** Energy at or above this starts [State.MOTION]. */
    private val motionThreshold: Double = 0.04,
    /** Energy below this counts as still. Lower than [motionThreshold], so noise can't flip the state back and forth. */
    private val settleThreshold: Double = 0.015,
    /** How long the picture must stay still before the capture. */
    private val settleMs: Long = 250,
    /** After a capture, frames are ignored this long: the camera's exposure is still coming back from the burst. */
    private val cooldownMs: Long = 300,
) {
    init {
        require(settleThreshold > 0.0 && settleThreshold < motionThreshold) {
            "settleThreshold ($settleThreshold) must be above zero and below motionThreshold ($motionThreshold)"
        }
        require(settleMs >= 0 && cooldownMs >= 0) { "settleMs and cooldownMs can't be negative" }
    }

    enum class State { EMPTY, MOTION, SETTLING, CAPTURE, COOLDOWN }

    var state: State = State.EMPTY
        private set

    private var stillSince = 0L
    private var cooldownUntil = 0L

    /**
     * One preview frame. Returns true when this frame starts a capture; the caller then takes the burst and calls
     * [onCaptureFinished]. Frames that arrive during a capture or its cooldown are ignored.
     */
    fun onFrame(timeMs: Long, energy: Double): Boolean {
        when (state) {
            State.EMPTY -> if (energy >= motionThreshold) state = State.MOTION
            State.MOTION -> if (energy < settleThreshold) {
                state = State.SETTLING
                stillSince = timeMs
                return captureIfSettled(timeMs)
            }
            State.SETTLING -> {
                if (energy >= settleThreshold) {
                    state = State.MOTION
                } else {
                    return captureIfSettled(timeMs)
                }
            }
            State.CAPTURE -> Unit
            State.COOLDOWN -> if (timeMs >= cooldownUntil) {
                // Whatever moved during the capture is judged afresh: the next card may already be on its way.
                state = if (energy >= motionThreshold) State.MOTION else State.EMPTY
            }
        }
        return false
    }

    /**
     * The shutter button or a volume key: captures from any state. Returns false only while a capture is already
     * running, so a double press doesn't take two pictures of one card.
     */
    fun onManualCapture(): Boolean {
        if (state == State.CAPTURE) return false
        state = State.CAPTURE
        return true
    }

    /** The burst is done, or failed. Always call it after a capture, or the trigger stays in [State.CAPTURE]. */
    fun onCaptureFinished(timeMs: Long) {
        if (state != State.CAPTURE) return
        state = State.COOLDOWN
        cooldownUntil = timeMs + cooldownMs
    }

    private fun captureIfSettled(timeMs: Long): Boolean {
        if (timeMs - stillSince < settleMs) return false
        state = State.CAPTURE
        return true
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CaptureTriggerTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 13 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/recognition
git commit -m "Add the capture trigger state machine"
```

---

### Task 4: The collector-line parser

Turns the text a text reader finds at a card's bottom left into a `CollectorClue` (§5.5): set code, collector number, language and rarity.

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt`

**Interfaces:**
- Consumes (M0): `SetCode`, `CollectorNumber`, `Language`, `Rarity`.
- Produces:
  - `data class CollectorClue(setCode: SetCode?, collectorNumber: CollectorNumber?, language: Language?, rarity: Rarity?, confidence: Double)`
  - `class CollectorLineParser(knownSetCodes: Set<SetCode>)` with `fun parse(text: String, confidence: Double = 1.0): CollectorClue?`

**Rules these encode:**
- **Two layouts.** From 2014: `100/269 R` over `M15 • EN`. From 2023: `C 0100` over `MOM • EN`. The number is reported without leading zeros and without the set's card count, which is how Scryfall writes it.
- **The set code is the word right before the language.** That tells it from an artist's name that happens to spell a set code. It must be one of the catalog's set codes, or a misreading of exactly one of them; in that position even a word that could pass for a number (`5LD`) is the set.
- **Look-alike characters are put right where that gives exactly one reading:** `O`, `I`, `l`, `S`, `B` as digits in a number; `0`, `1`, `5`, `8` as letters in a set code. A set-code misread that fits two known sets is left out.
- **A token that still has a letter after the swap isn't a number** (`D0M` is not `00m`).
- **The dot between set and language can be anything or nothing:** a foil card has a star there, and a text reader may drop it and read `DOMEN`. A word is split that way only when no language stands by itself in the text, or an artist called Allen would be the set `ALL` in `EN`.
- **Printed language codes aren't always Scryfall's:** `JP` is `ja`, `SP` is `es`, `CS` is `zhs`, `CT` is `zht`, `KR` is `ko`.
- **The rarity letter is the one next to the number.** `L` (basic lands) is common, as Scryfall files it. `T` (tokens) is no rarity.
- **Any part may be missing.** With no set code, number or language at all, there is no clue.

- [ ] **Step 1: Write the failing test**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CollectorLineParserTest {
    private val parser = CollectorLineParser(
        listOf("m15", "dom", "znr", "mom", "fdn", "war", "one", "2x2", "40k", "plst", "sld", "all", "rav").map(SetCode::of).toSet(),
    )

    private fun clue(set: String?, number: String?, language: String?, rarity: Rarity?, confidence: Double = 1.0) = CollectorClue(
        setCode = set?.let(SetCode::of),
        collectorNumber = number?.let(::CollectorNumber),
        language = language?.let(::Language),
        rarity = rarity,
        confidence = confidence,
    )

    @Test
    fun readsTheLayoutUsedFrom2014() {
        assertEquals(clue("m15", "100", "en", Rarity.RARE), parser.parse("100/269 R\nM15 • EN ✎ Chase Stone"))
        assertEquals(clue("war", "100", "en", Rarity.UNCOMMON), parser.parse("100/264 U\nWAR • EN ✎ Yongjae Choi"))
    }

    @Test
    fun readsTheLayoutUsedFrom2023() {
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C 0100\nMOM • EN ✎ Campbell White"))
        assertEquals(clue("fdn", "7", "en", Rarity.MYTHIC), parser.parse("M 0007\nFDN • EN ✎ Alexander Mokhov"))
    }

    @Test
    fun theConfidenceIsCarriedThrough() {
        assertEquals(0.62, parser.parse("C 0100\nMOM • EN", confidence = 0.62)?.confidence)
    }

    @Test
    fun aFoilStarInsteadOfTheDotChangesNothing() {
        assertEquals(clue("mom", "234", "en", Rarity.UNCOMMON), parser.parse("U 0234\nMOM ★ EN ✎ Someone"))
    }

    @Test
    fun printedLanguageCodesBecomeScryfallOnes() {
        assertEquals(Language("ja"), parser.parse("C 0100\nMOM • JP")?.language)
        assertEquals(Language("es"), parser.parse("C 0100\nMOM • SP")?.language)
        assertEquals(Language("zhs"), parser.parse("C 0100\nMOM • CS")?.language)
        assertEquals(Language("zht"), parser.parse("C 0100\nMOM • CT")?.language)
        assertEquals(Language("ko"), parser.parse("C 0100\nMOM • KR")?.language)
        assertEquals(Language("de"), parser.parse("C 0100\nMOM • DE")?.language)
    }

    @Test
    fun lookAlikeCharactersAreReadAsWhatFits() {
        // Zeros read as the letter O in the number, and the letter O read as a zero in the set code.
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C O1OO\nM0M . EN"))
        assertEquals(clue("one", "15", "en", Rarity.RARE), parser.parse("R 00l5\n0NE - EN"))
        assertEquals(clue("dom", "168", "en", Rarity.COMMON), parser.parse("l68/269 C\nD0M • EN"))
    }

    @Test
    fun aLostSeparatorStillSplitsSetAndLanguage() {
        assertEquals(clue("dom", "168", "en", Rarity.COMMON), parser.parse("168/269 C\nDOMEN ✎ Chris Rahn"))
        assertEquals(clue("znr", "200", "en", Rarity.COMMON), parser.parse("200/280 C ZNR EN Wylie Beckert"))
    }

    @Test
    fun setCodesWithDigitsAreNotTakenForTheNumber() {
        assertEquals(clue("2x2", "117", "en", Rarity.RARE), parser.parse("117/331 R\n2X2 • EN ✎ Someone"))
        assertEquals(clue("40k", "8", "en", Rarity.RARE), parser.parse("R 0008\n40K • EN ✎ Someone"))
    }

    @Test
    fun anArtistNameThatSpellsASetCodeIsNotTheSet() {
        assertEquals(clue("war", "100", "en", Rarity.UNCOMMON), parser.parse("100/264 U\nWAR • EN ✎ Dom One"))
        // Even when the artist's name comes first in what was read.
        assertEquals(SetCode.of("znr"), parser.parse("ONE 200/280 C\nZNR • EN")?.setCode)
    }

    @Test
    fun anArtistNameThatEndsLikeALanguageIsNotASetGluedToIt() {
        // "ALLEN" is the set ALL followed by EN, and "RAVEN" is RAV followed by EN; the misread set codes still win.
        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C 0100\nM0M • EN ✎ Allen Williams"))
        assertEquals(clue("sld", "1", "en", Rarity.SPECIAL), parser.parse("S 0001\n5LD • EN ✎ Raven Mimura"))
        assertEquals(SetCode.of("mom"), parser.parse("C 0100\nMOM • EN ✎ Allen Williams")?.setCode)
    }

    @Test
    fun aLetterAfterTheNumberIsKept() {
        assertEquals(CollectorNumber("123a"), parser.parse("123A/250 C\nDOM • EN")?.collectorNumber)
    }

    @Test
    fun anUnknownSetCodeIsLeftOut() {
        assertEquals(clue(null, "123", "en", Rarity.RARE), parser.parse("123/200 R\nXYZ • EN ✎ Someone"))
    }

    @Test
    fun aMisreadThatCouldBeTwoSetsIsLeftOut() {
        val twoCandidates = CollectorLineParser(setOf(SetCode.of("m10"), SetCode.of("mio")))

        assertNull(twoCandidates.parse("C 0100\nM1O • EN")?.setCode)
        assertEquals(SetCode.of("m10"), twoCandidates.parse("C 0100\nM10 • EN")?.setCode)
    }

    @Test
    fun partsThatCouldNotBeReadAreMissing() {
        assertEquals(clue("mom", null, "en", null), parser.parse("MOM • EN ✎ Campbell White"))
        assertEquals(clue(null, "100", null, Rarity.COMMON), parser.parse("C 0100"))
        assertEquals(clue(null, null, "en", null), parser.parse("EN"))
    }

    @Test
    fun landsAndSpecialRaritiesAreRead() {
        assertEquals(Rarity.COMMON, parser.parse("L 0280\nMOM • EN")?.rarity)
        assertEquals(Rarity.SPECIAL, parser.parse("S 0001\nSLD • EN")?.rarity)
        // T is a token's mark, which isn't a rarity.
        assertNull(parser.parse("T 0012\nMOM • EN")?.rarity)
    }

    @Test
    fun theRarityIsTheLetterNextToTheNumberOnly() {
        // "R" here belongs to the artist's initials, not to the number.
        assertNull(parser.parse("0100\nMOM • EN ✎ R Artist")?.rarity)
    }

    @Test
    fun textThatIsNotACollectorLineGivesNothing() {
        assertNull(parser.parse(""))
        assertNull(parser.parse("   \n  "))
        assertNull(parser.parse("Lightning Bolt"))
        assertNull(parser.parse("Illus. Christopher Rush"))
        assertNull(parser.parse("™ & © Wizards of the Coast"))
    }

    @Test
    fun aParserWithNoSetCodesStillReadsTheRest() {
        assertEquals(clue(null, "100", "en", Rarity.COMMON), CollectorLineParser(emptySet()).parse("C 0100\nMOM • EN"))
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CollectorLineParserTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'CollectorLineParser'`.

- [ ] **Step 3: Write the clue and the parser**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt`:

````kotlin
package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode

/**
 * What the collector line at a card's bottom left says (spec §5.5). Modern frames only; any part can be missing
 * when it couldn't be read. At least one of [setCode], [collectorNumber] and [language] is set.
 */
data class CollectorClue(
    val setCode: SetCode?,
    val collectorNumber: CollectorNumber?,
    val language: Language?,
    val rarity: Rarity?,
    /** How sure the text reader was of the text this came from, 0.0 to 1.0. */
    val confidence: Double,
)

/**
 * Reads a collector line out of recognized text. Both layouts are understood:
 *
 * ```
 * 100/269 R                 C 0100
 * M15 • EN  Chase Stone     MOM • EN  Campbell White
 * ```
 *
 * The set code is checked against [knownSetCodes] (the installed catalog's), which is also what lets a misread such
 * as `M0M` be put right. Build a new parser after a catalog swap.
 */
class CollectorLineParser(knownSetCodes: Set<SetCode>) {
    private val known: Set<String> = knownSetCodes.map { it.value.uppercase() }.toSet()

    /** Known codes by their [skeleton]; a skeleton two codes share maps to null, so a misread never picks between them. */
    private val bySkeleton: Map<String, String?> =
        known.groupBy(::skeleton).mapValues { (_, codes) -> codes.singleOrNull() }

    private class Token(val line: Int, val position: Int, val text: String)

    /** Returns null when [text] holds no set code, collector number or language. */
    fun parse(text: String, confidence: Double = 1.0): CollectorClue? {
        val tokens = text.uppercase().lines().flatMapIndexed { line, content ->
            content.split(SEPARATORS).filter { it.isNotEmpty() }.mapIndexed { position, token -> Token(line, position, token) }
        }
        if (tokens.isEmpty()) return null

        val (setToken, set, languageToken) = findSetAndLanguage(tokens)
        val used = setOfNotNull(setToken, languageToken)
        val numberToken = tokens.filter { it !in used }.let { free ->
            free.firstOrNull { '/' in it.text && numberOf(it.text) != null } ?: free.firstOrNull { numberOf(it.text) != null }
        }
        val number = numberToken?.let { numberOf(it.text) }
        val language = languageToken?.let { token -> PRINTED_LANGUAGES[token.text] ?: PRINTED_LANGUAGES[token.text.takeLast(2)] }
        if (set == null && number == null && language == null) return null

        return CollectorClue(
            setCode = set?.let(SetCode::of),
            collectorNumber = number?.let(::CollectorNumber),
            language = language,
            rarity = numberToken?.let { rarityNextTo(it, tokens) },
            confidence = confidence,
        )
    }

    private data class SetAndLanguage(val setToken: Token?, val set: String?, val languageToken: Token?)

    /**
     * The set code stands right before the language (`M15 • EN`), which tells it apart from an artist's name that
     * happens to spell a set code. Without that pair, each is looked for separately.
     */
    private fun findSetAndLanguage(tokens: List<Token>): SetAndLanguage {
        val pairs = tokens.zipWithNext().filter { (first, second) -> first.line == second.line && second.text in PRINTED_LANGUAGES }
        pairs.firstOrNull { (first, _) -> first.text in known }?.let { (first, second) -> return SetAndLanguage(first, first.text, second) }
        // Right before the language, a word is the set code even if it could also pass for a number ("5LD").
        pairs.firstOrNull { (first, _) -> fuzzySet(first.text, mayLookLikeANumber = true) != null }
            ?.let { (first, second) -> return SetAndLanguage(first, fuzzySet(first.text, mayLookLikeANumber = true), second) }
        val languageToken = tokens.firstOrNull { it.text in PRINTED_LANGUAGES }
        if (languageToken == null) {
            // The dot between them was lost and the two were read as one word: "DOMEN". Only when no language
            // stands by itself, or an artist's name would do: "Allen" is the set ALL followed by EN.
            tokens.firstOrNull { it.text.length > 2 && it.text.takeLast(2) in PRINTED_LANGUAGES && it.text.dropLast(2) in known }
                ?.let { return SetAndLanguage(it, it.text.dropLast(2), it) }
        }

        val setToken = tokens.firstOrNull { it.text in known } ?: tokens.firstOrNull { it !== languageToken && fuzzySet(it.text) != null }
        return SetAndLanguage(setToken, setToken?.let { if (it.text in known) it.text else fuzzySet(it.text) }, languageToken)
    }

    /** A known set code that [token] is a plausible misreading of: same length, differing only in look-alike characters. */
    private fun fuzzySet(token: String, mayLookLikeANumber: Boolean = false): String? {
        if (token.length !in 3..6 || token in PRINTED_LANGUAGES) return null
        if (!mayLookLikeANumber && numberOf(token) != null) return null
        return bySkeleton[skeleton(token)]
    }

    /**
     * The collector number in [token], without leading zeros and without the set's card count: `100/269` and `0100`
     * are both `100`. Look-alike letters are read as digits when that makes the whole token a number (`O1OO`).
     */
    private fun numberOf(token: String): String? {
        val match = NUMBER.matchEntire(token) ?: run {
            if (token.none { it.isDigit() }) return null
            // Only when every character then is a digit: with a letter left over, "D0M" would pass as "00m".
            DIGITS_ONLY.matchEntire(token.map { DIGIT_LOOKALIKES[it] ?: it }.joinToString("")) ?: return null
        }
        val digits = match.groupValues[1].trimStart('0').ifEmpty { "0" }
        return digits + match.groupValues[2].lowercase()
    }

    /** The rarity letter stands next to the number: after it on older cards, before it on newer ones. */
    private fun rarityNextTo(number: Token, tokens: List<Token>): Rarity? =
        tokens.filter { it.line == number.line && (it.position == number.position - 1 || it.position == number.position + 1) }
            .sortedBy { it.position }
            .firstNotNullOfOrNull { RARITY_LETTERS[it.text] }

    private companion object {
        /** Everything that separates words on a collector line: spaces, the dot or foil star, and what a brush icon is read as. */
        val SEPARATORS = Regex("[^A-Z0-9/]+")

        /** Digits, an optional letter suffix (`123a`), an optional card count after a slash. */
        val NUMBER = Regex("(\\d{1,5})([A-Z]?)(?:/\\d{1,5})?")

        val DIGITS_ONLY = Regex("(\\d{1,5})()(?:/\\d{1,5})?")

        val DIGIT_LOOKALIKES = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8', 'Z' to '2')

        /** Folds characters a text reader mixes up onto one of them, so `M0M` and `MOM` compare equal. */
        fun skeleton(code: String): String = code.map { SET_LOOKALIKES[it] ?: it }.joinToString("")
        val SET_LOOKALIKES = mapOf('0' to 'O', 'Q' to 'O', '1' to 'I', 'L' to 'I', '5' to 'S', '8' to 'B', '2' to 'Z', '6' to 'G')

        /** The language codes Wizards prints, which aren't always Scryfall's. */
        val PRINTED_LANGUAGES: Map<String, Language> = mapOf(
            "EN" to "en", "SP" to "es", "ES" to "es", "FR" to "fr", "DE" to "de", "IT" to "it", "PT" to "pt",
            "JP" to "ja", "JA" to "ja", "KR" to "ko", "KO" to "ko", "RU" to "ru", "CS" to "zhs", "CT" to "zht", "PH" to "ph",
        ).mapValues { Language(it.value) }

        /** `L` is what basic lands print; Scryfall files them under common. */
        val RARITY_LETTERS = mapOf(
            "C" to Rarity.COMMON, "U" to Rarity.UNCOMMON, "R" to Rarity.RARE, "M" to Rarity.MYTHIC,
            "L" to Rarity.COMMON, "S" to Rarity.SPECIAL,
        )
    }
}
````

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CollectorLineParserTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 18 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/recognition
git commit -m "Read collector lines"
```

---

### Task 5: Text agreement and the name clue

A burst gives up to three readings of the same region. `TextAgreement` picks the one most frames agree on (§5.4), and `NameClueReader` turns a name bar's text into candidate cards with the fuzzy matcher from M0 (§5.5, §7.5).

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/TextAgreement.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/TextAgreementTest.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt`

**Interfaces:**
- Consumes (M0): `TrigramNameMatcher.match(query, limit)`, `NameNormalizer.matchKey`, `osaDistance` (internal to this module), `CardName`, `OracleId`.
- Produces:
  - `data class TextReading(text: String, confidence: Double)`
  - `TextAgreement.combine(readings: List<TextReading>, key: (String) -> String = …): TextReading?`
  - `data class NameCandidate(oracleId: OracleId, name: String, score: Double)`
  - `data class NameClue(text: String, candidates: List<NameCandidate>, confidence: Double)`: candidates best first, at most five, never empty.
  - `class NameClueReader(matcher: TrigramNameMatcher)` with `fun read(reading: TextReading): NameClue?`

**Rules these encode:**
- **Agreement is weighted by confidence.** Readings with the same key vote together; the group with the most summed confidence wins, and its surest frame's own text is kept.
- **Disagreement lowers the result's confidence:** it is the winners' summed confidence divided by the number of frames that read anything. Three frames at 0.9 that agree give 0.9; two of three give 0.6.
- **A frame that read nothing doesn't vote.** No legible frame means no reading.
- **A name's score is how close the text is to the card's name,** by edit distance on the matcher's keys: 1.0 is exact. This is not the matcher's own score, which favours prefixes for search-as-you-type and would rate half a name too highly.
- **Stray characters after the name are dropped.** A name bar ends in the mana cost, which a text reader returns as a short word or two. Up to three trailing words of at most two characters are dropped, each costing 0.005, so the name read in full still ranks first.
- **Only the first line is the name.**
- **Readings are the same when their key is the same,** and the default key is the text itself, which is too strict for a burst: stray characters differ from frame to frame. The functions that make a burst's frames vote for the card they name and for the collector line they parse are in Task 7 (`BurstReadings.kt`), because they need this task and Task 4.

- [ ] **Step 1: Write the failing tests**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/TextAgreementTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TextAgreementTest {
    private fun assertReading(text: String, confidence: Double, actual: TextReading?) {
        assertEquals(text, actual?.text)
        assertEquals(confidence, actual!!.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatAgreeKeepTheirConfidence() {
        val combined = TextAgreement.combine(listOf(TextReading("Sol Ring", 0.9), TextReading("Sol Ring", 0.9), TextReading("Sol Ring", 0.9)))

        assertReading("Sol Ring", 0.9, combined)
    }

    @Test
    fun theMajorityWinsAndTheDissentLowersTheConfidence() {
        val combined = TextAgreement.combine(listOf(TextReading("C 0100", 0.9), TextReading("C 0108", 0.8), TextReading("C 0100", 0.9)))

        assertReading("C 0100", 0.6, combined)
    }

    @Test
    fun oneSureFrameBeatsTwoUnsureOnesThatAgree() {
        val combined = TextAgreement.combine(listOf(TextReading("Sol Ring", 0.95), TextReading("Sol Rinq", 0.3), TextReading("Sol Rinq", 0.3)))

        assertReading("Sol Ring", 0.95 / 3, combined)
    }

    @Test
    fun aSingleCleanFrameStandsAlone() {
        assertReading("Sol Ring", 0.8, TextAgreement.combine(listOf(TextReading("Sol Ring", 0.8))))
    }

    @Test
    fun framesThatReadNothingDoNotVote() {
        val combined = TextAgreement.combine(listOf(TextReading("", 0.0), TextReading("  ", 0.4), TextReading("Sol Ring", 0.8)))

        assertReading("Sol Ring", 0.8, combined)
    }

    @Test
    fun nothingLegibleGivesNothing() {
        assertNull(TextAgreement.combine(emptyList()))
        assertNull(TextAgreement.combine(listOf(TextReading("", 0.9), TextReading(" \n ", 0.9))))
    }

    @Test
    fun caseAndSpacingDoNotCountAsDisagreement() {
        val combined = TextAgreement.combine(listOf(TextReading("MOM  •  EN", 0.7), TextReading("mom • en", 0.9)))

        // The surest frame's own text is what's kept.
        assertReading("mom • en", 0.8, combined)
    }

    @Test
    fun theCallerDecidesWhatCountsAsTheSameText() {
        val readings = listOf(TextReading("Lightning Bo1t", 0.6), TextReading("Lightning Bolt", 0.9), TextReading("Lightning Bolt!", 0.5))

        val combined = TextAgreement.combine(readings) { it.filter(Char::isLetter).lowercase().replace("bot", "bolt") }

        assertReading("Lightning Bolt", 2.0 / 3, combined)
    }

    @Test
    fun aTieGoesToTheGroupWithTheSurestFrame() {
        val combined = TextAgreement.combine(listOf(TextReading("A", 0.4), TextReading("A", 0.4), TextReading("B", 0.8)))

        assertReading("B", 0.8 / 3, combined)
    }
}
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NameClueReaderTest {
    private val names = listOf(
        "Sol Ring", "Lightning Bolt", "Lightning Helix", "Lightning Axe", "Fire // Ice", "Fire", "Ice",
        "Borrowing 100,000 Arrows", "Jötun Grunt", "Urza's Saga", "Forest", "Forest Bear", "Go for the Throat",
    )
    private val oracle = names.withIndex().associate { (index, name) -> name to oracleIdOf(index + 1) }
    private val reader = NameClueReader(TrigramNameMatcher(names.map { CardName(oracle.getValue(it), it) }))

    private fun read(text: String, confidence: Double = 0.9) = reader.read(TextReading(text, confidence))

    @Test
    fun anExactNameScoresOne() {
        val clue = read("Lightning Bolt")!!

        assertEquals(NameCandidate(oracle.getValue("Lightning Bolt"), "Lightning Bolt", 1.0), clue.candidates.first())
        assertEquals("Lightning Bolt", clue.text)
        assertEquals(0.9, clue.confidence)
    }

    @Test
    fun strayCharactersFromTheManaCostAreDropped() {
        assertEquals(NameCandidate(oracle.getValue("Sol Ring"), "Sol Ring", 0.995), read("Sol Ring 1")!!.candidates.first())
        assertEquals("Lightning Bolt", read("Lightning Bolt R")!!.candidates.first().name)
        assertEquals("Forest", read("Forest 2 GG")!!.candidates.first().name)
    }

    @Test
    fun aNameReadInFullBeatsItsOwnBeginning() {
        val clue = read("Fire // Ice")!!

        assertEquals("Fire // Ice", clue.candidates.first().name)
        assertEquals(1.0, clue.candidates.first().score)
    }

    @Test
    fun aRealShortLastWordIsNotLost() {
        // "Go for the" would match nothing; the full name does.
        assertEquals(1.0, read("Go for the Throat")!!.candidates.first().score)
        assertEquals("Lightning Axe", read("Lightning Axe")!!.candidates.first().name)
    }

    @Test
    fun misreadsStillFindTheCard() {
        assertEquals("Lightning Bolt", read("Lightning Bo1t")!!.candidates.first().name)
        assertEquals("Lightning Bolt", read("Lightnirg Bolt")!!.candidates.first().name)
        assertEquals("Jötun Grunt", read("Jotun Grunt")!!.candidates.first().name)
        assertEquals("Urza's Saga", read("Urzas Saga")!!.candidates.first().name)
        assertEquals("Borrowing 100,000 Arrows", read("Borrowing 100.000 Arrows")!!.candidates.first().name)
    }

    @Test
    fun aMisreadScoresBelowAnExactRead() {
        val score = read("Lightnirg Bolt")!!.candidates.first().score

        assertTrue(score < 1.0 && score > 0.9, "score was $score")
    }

    @Test
    fun aPartialNameGivesSeveralCandidatesAndNoneScoresHigh() {
        val clue = read("Lightning")!!

        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Axe"), clue.candidates.map { it.name }.toSet())
        assertTrue(clue.candidates.all { it.score < 0.75 })
    }

    @Test
    fun candidatesAreBestFirstOnePerCard() {
        val clue = read("Forest")!!

        assertEquals(listOf("Forest", "Forest Bear"), clue.candidates.map { it.name }.take(2))
        assertEquals(clue.candidates.sortedByDescending { it.score }, clue.candidates)
        assertEquals(clue.candidates.map { it.oracleId }.distinct(), clue.candidates.map { it.oracleId })
    }

    @Test
    fun onlyTheFirstLineIsTheName() {
        assertEquals("Sol Ring", read("Sol Ring\nArtifact")!!.candidates.first().name)
    }

    @Test
    fun textThatIsNoCardNameGivesNothing() {
        assertNull(read(""))
        assertNull(read("  "))
        assertNull(read("Zzzzqqq Xxxxwww"))
        assertNull(read("12 //"))
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*TextAgreementTest*' --tests '*NameClueReaderTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'TextReading'` (and `TextAgreement`, `NameClueReader`, `NameCandidate`).

- [ ] **Step 3: Write text agreement and the name clue**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/TextAgreement.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

/** Text a text reader found in one region of one frame, and how sure it was of it (0.0 to 1.0). */
data class TextReading(val text: String, val confidence: Double)

/**
 * Combines what several frames of one burst read in the same region (spec §5.4): the text most frames agree on wins,
 * each frame's vote weighted by its confidence.
 */
object TextAgreement {
    /**
     * Returns the winning reading, or null when there is nothing to read. Readings are the same text when [key]
     * gives the same value for them; the default ignores case and spacing.
     *
     * The result's confidence is the winners' confidence spread over every frame that read something, so frames that
     * disagree pull it down: three frames at 0.9 that agree give 0.9, two of three give 0.6.
     */
    fun combine(readings: List<TextReading>, key: (String) -> String = ::spacingAndCaseFolded): TextReading? {
        val legible = readings.filter { it.text.isNotBlank() }
        if (legible.isEmpty()) return null
        val winners = legible.groupBy { key(it.text) }.values.maxWith(
            compareBy<List<TextReading>> { group -> group.sumOf { it.confidence } }.thenBy { group -> group.maxOf { it.confidence } },
        )
        return TextReading(
            text = winners.maxBy { it.confidence }.text,
            confidence = winners.sumOf { it.confidence } / legible.size,
        )
    }

    private fun spacingAndCaseFolded(text: String): String = text.uppercase().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    private val WHITESPACE = Regex("\\s+")
}
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.recognition.names.NameNormalizer
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.names.osaDistance

/** A card the name bar's text could be, with how closely the text matches its name (1.0 is exact). */
data class NameCandidate(val oracleId: OracleId, val name: String, val score: Double)

/** The cards a name bar's text could be, best first (spec §5.5). Never empty. */
data class NameClue(
    val text: String,
    val candidates: List<NameCandidate>,
    /** How sure the text reader was of [text], 0.0 to 1.0. */
    val confidence: Double,
)

/**
 * Turns the text read off a name bar into candidate cards with the fuzzy matcher (spec §7.5). Build a new reader,
 * with a new matcher, after a catalog swap.
 */
class NameClueReader(private val matcher: TrigramNameMatcher) {

    /** Returns null when no card name is close enough to [reading]'s text. */
    fun read(reading: TextReading): NameClue? {
        val best = HashMap<OracleId, NameCandidate>()
        variants(reading.text).forEachIndexed { dropped, variant ->
            val key = NameNormalizer.matchKey(variant)
            if (key.isEmpty()) return@forEachIndexed
            for (match in matcher.match(variant, limit = MATCHES_PER_VARIANT)) {
                val score = similarity(key, NameNormalizer.matchKey(match.name)) - dropped * DROPPED_WORD_PENALTY
                val known = best[match.oracleId]
                if (score >= MIN_SCORE && (known == null || score > known.score)) {
                    best[match.oracleId] = NameCandidate(match.oracleId, match.name, score)
                }
            }
        }
        if (best.isEmpty()) return null
        val candidates = best.values.sortedWith(compareByDescending<NameCandidate> { it.score }.thenBy { it.name }).take(MAX_CANDIDATES)
        return NameClue(reading.text, candidates, reading.confidence)
    }

    /**
     * The text as read, then with one, two and three trailing words dropped. A name bar ends in the mana cost, which
     * a text reader turns into stray characters ("Sol Ring 1", "Lightning Bolt R"). Only short words are dropped, so
     * a real last word never is.
     */
    private fun variants(text: String): List<String> {
        val words = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().split(' ').filter { it.isNotEmpty() }
        val variants = mutableListOf(words.joinToString(" "))
        var kept = words
        while (kept.size > 1 && variants.size <= MAX_DROPPED_WORDS && kept.last().length <= MAX_STRAY_WORD_LENGTH) {
            kept = kept.dropLast(1)
            variants += kept.joinToString(" ")
        }
        return variants
    }

    private fun similarity(a: String, b: String): Double =
        if (a == b) 1.0 else 1.0 - osaDistance(a, b).toDouble() / maxOf(a.length, b.length)

    private companion object {
        const val MATCHES_PER_VARIANT = 8
        const val MAX_CANDIDATES = 5
        const val MIN_SCORE = 0.5
        const val MAX_DROPPED_WORDS = 3
        const val MAX_STRAY_WORD_LENGTH = 2

        /** Keeps a name read in full ahead of the same text with a word dropped; small enough to still count as exact. */
        const val DROPPED_WORD_PENALTY = 0.005
    }
}
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*TextAgreementTest*' --tests '*NameClueReaderTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 19 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/recognition
git commit -m "Combine text across frames and read name clues"
```

---

### Task 6: Scan readings and `CommitScan`

The domain's side of a scan: what recognition hands over (`ScanReading`), and the use case that puts one card into the collection under either scan intent (§6.4).

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanReading.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/CommitScan.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/scan/CommitScanTest.kt`

**Interfaces:**
- Consumes (M1a): `CollectionLedger.commit`, the internal `plan`, `PlanBuilder.moveCopy`, `PlanBuilder.fillSlot`, `Printing.requireFinish`, `CollectionError`, `IdGenerator`, `Clock`.
- Produces:
  - `data class ScanCandidate(printing: Printing, score: Double)`
  - `data class ScanReading(candidates: List<ScanCandidate>, confidence: Double, language: Language?, autoAccept: Boolean)` with `val best: ScanCandidate?` and `ScanReading.UNREADABLE`
  - `fun Printing.defaultFinish(): Finish`
  - `enum class ScanIntent { NEW_CARDS, ALREADY_LOGGED }`, `enum class OffListChoice { ADD_TO_MAIN, SEND_HOME }`
  - `class CommitScan(ledger: CollectionLedger, clock: Clock, ids: IdGenerator)` with
    `suspend operator fun invoke(target: ContainerId, intent: ScanIntent, request: CommitScan.Request, offList: OffListChoice? = OffListChoice.ADD_TO_MAIN, claimed: Set<CopyId> = emptySet()): CommitScan.Outcome`
  - `CommitScan.Request(printing: Printing, finish: Finish = printing.defaultFinish(), language: Language = printing.language)`
  - `CommitScan.Outcome`: `Committed(batch: Batch, copyId: CopyId, containerId: ContainerId, kind: Kind)`, `AlreadyThere(copyId, containerId)`, `NotOnList`
  - `enum class CommitScan.Kind { CREATED, MOVED, ADDED_AS_NEW }`

**Rules these encode:**
- **One scan is one batch,** labelled "Scan <card name>", so it can be undone on its own (§5.8, §6.6).
- **New cards:** a new copy in the target. In a deck it fills a matching missing slot, and its origin is the deck's home (§6.2).
- **Already logged** (decks only): each scan stands for one copy the collection already has (§6.4).
  - Move the best copy no deck holds: one of the scanned printing before any other printing of the card, in Unsorted before a folder, the newest first.
  - With none, create a copy and report `ADDED_AS_NEW`.
  - Copies the target deck already holds are never taken for the scanned card, so a session picked up again can add the deck's further copies of a card.
  - `claimed` lists the copies earlier scans of the session found; they are skipped. It matters for cards sent to the deck's home: two of them must not both resolve to the one copy already there.
- **A card no missing slot wants is "not on the list"** (§6.5). With `offList = null` nothing is written and the outcome is `NotOnList`, so the session can ask once. `ADD_TO_MAIN` puts it in the deck's main zone; `SEND_HOME` puts it in the deck's home container instead.
- **A copy "Already logged" would move to where it already is** (a card not on the list, sent to the deck's home, found in that home) changes nothing either: `AlreadyThere`, no batch.
- **The finish defaults to nonfoil** when the printing has it, else its first finish; the user picks the real one in the tray (§3: no automatic foil detection). A finish the printing doesn't have is refused by the domain (§6.2).
- **The language read off the card is recorded on the copy;** the printing stays the catalog's (§5.7).

- [ ] **Step 1: Write the failing test**

Create `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/scan/CommitScanTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.scan.CommitScan.Kind
import dev.edulpn.cardscanner.domain.scan.CommitScan.Outcome
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CommitScanTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val commitScan = CommitScan(ledger, clock, SequentialIds())

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOther = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.FOIL, Finish.ETCHED))
    private val binder = aFolder(1, name = "Binder")
    private val box = aFolder(2, name = "Box")
    private val deck = aDeck(1, home = binder.id)
    private val otherDeck = aDeck(2)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    private suspend fun seedContainers() = seed(ContainerCreated(binder), ContainerCreated(box), ContainerCreated(deck), ContainerCreated(otherDeck))

    private fun at(seconds: Long) = Instant.fromEpochSeconds(1_700_000_000 + seconds)

    // --- New cards ---------------------------------------------------------------------------------------------

    @Test
    fun aNewCardScannedIntoUnsortedIsOneNewCopyInOneBatch() = runTest {
        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(sol))

        assertIs<Outcome.Committed>(outcome)
        assertEquals(Kind.CREATED, outcome.kind)
        assertEquals(ContainerId.UNSORTED, outcome.containerId)
        assertEquals("Scan Sol Ring", outcome.batch.label)
        val copy = ledger.current().copies.getValue(outcome.copyId)
        assertEquals(sol.id, copy.printingId)
        assertEquals(Finish.NONFOIL, copy.finish)
        assertEquals(Language.ENGLISH, copy.language)
        assertEquals(clock.now, copy.createdAt)
        assertNull(copy.originContainerId)
        assertEquals(1, store.commits)
    }

    @Test
    fun theDefaultFinishIsNonfoilWhenThePrintingHasItAndItsFirstOtherwise() = runTest {
        assertEquals(Finish.NONFOIL, sol.defaultFinish())
        assertEquals(Finish.FOIL, bolt.defaultFinish())

        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(bolt)) as Outcome.Committed

        assertEquals(Finish.FOIL, ledger.current().copies.getValue(outcome.copyId).finish)
    }

    @Test
    fun theLanguageReadOffTheCardIsRecorded() = runTest {
        val outcome = commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(sol, language = Language("ja"))) as Outcome.Committed

        val copy = ledger.current().copies.getValue(outcome.copyId)
        assertEquals(Language("ja"), copy.language)
        assertEquals(sol.id, copy.printingId)
    }

    @Test
    fun aFinishThePrintingDoesntHaveIsRefused() = runTest {
        assertFailsWith<CollectionError.InvalidFinish> {
            commitScan(ContainerId.UNSORTED, ScanIntent.NEW_CARDS, CommitScan.Request(solOther, finish = Finish.FOIL))
        }
        assertEquals(0, store.commits)
    }

    @Test
    fun aTargetThatIsGoneIsReported() = runTest {
        assertFailsWith<CollectionError.NotFound> {
            commitScan(ContainerId("folder-9"), ScanIntent.NEW_CARDS, CommitScan.Request(sol))
        }
    }

    @Test
    fun aNewCardScannedIntoADeckFillsItsMissingSlotAndReturnsToTheDecksHome() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.SIDEBOARD)))

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null) as Outcome.Committed

        val state = ledger.current()
        assertEquals(deck.id, outcome.containerId)
        assertEquals(outcome.copyId, state.slots.getValue(SlotId("slot-1")).copyId)
        assertEquals(1, state.slotsOf(deck.id).size)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).originContainerId)
    }

    @Test
    fun aDeckWithNoListTakesEveryCardIntoItsMainZone() = runTest {
        seedContainers()

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol)) as Outcome.Committed

        val slot = ledger.current().slotsOf(deck.id).single()
        assertEquals(Zone.MAIN, slot.zone)
        assertEquals(outcome.copyId, slot.copyId)
    }

    @Test
    fun aCardThatIsNotOnTheListWaitsForTheUsersChoice() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val commitsBefore = store.commits

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt), offList = null)

        assertEquals(Outcome.NotOnList, outcome)
        assertEquals(commitsBefore, store.commits)
        assertTrue(ledger.current().copies.isEmpty())
    }

    @Test
    fun aCardThatIsNotOnTheListCanBeSentToTheDecksHome() = runTest {
        seedContainers()

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        val state = ledger.current()
        assertEquals(binder.id, outcome.containerId)
        assertEquals(Kind.CREATED, outcome.kind)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).containerId)
        assertNull(state.copies.getValue(outcome.copyId).originContainerId)
        assertTrue(state.slotsOf(deck.id).isEmpty())
    }

    @Test
    fun aCardOnTheListGoesIntoTheDeckEvenWhenOffListCardsAreSentHome() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))

        val outcome = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(solOther), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        assertEquals(deck.id, outcome.containerId)
    }

    @Test
    fun aSecondCopyOfACardWhoseSlotIsAlreadyFilledIsOffTheList() = runTest {
        seedContainers()
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null)

        assertEquals(Outcome.NotOnList, commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(sol), offList = null))
    }

    // --- Already logged ----------------------------------------------------------------------------------------

    @Test
    fun anAlreadyLoggedCardIsMovedNotCounted() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = sol)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        val state = ledger.current()
        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(CopyId("copy-1"), outcome.copyId)
        assertEquals(1, state.copies.size)
        assertEquals(deck.id, state.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, state.copies.getValue(CopyId("copy-1")).originContainerId)
        assertEquals(CopyId("copy-1"), state.slotsOf(deck.id).single().copyId)
    }

    @Test
    fun theSamePrintingIsPreferredOverWhereTheCopyIs() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = solOther)), // another printing, in Unsorted
            CopyAdded(aCopy(2, printing = sol, containerId = box.id)), // the scanned printing, in a folder
        )

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(CopyId("copy-2"), outcome.copyId)
    }

    @Test
    fun unsortedIsPreferredOverAFolderAndThenTheNewestCopy() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = box.id, createdAt = at(300))),
            CopyAdded(aCopy(2, printing = sol, createdAt = at(100))),
            CopyAdded(aCopy(3, printing = sol, createdAt = at(200))),
        )

        val first = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val second = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val third = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(listOf(CopyId("copy-3"), CopyId("copy-2"), CopyId("copy-1")), listOf(first.copyId, second.copyId, third.copyId))
    }

    @Test
    fun anotherPrintingOfTheCardIsMovedWhenTheScannedOneIsNotOwned() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = solOther, containerId = box.id)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(solOther.id, ledger.current().copies.getValue(outcome.copyId).printingId)
    }

    @Test
    fun copiesTheDeckAlreadyHoldsAreNeverTakenForTheScannedCard() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = deck.id)),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            CopyAdded(aCopy(2, printing = sol)),
        )

        // The deck's second Sol Ring, scanned in a session picked up again: the spare is moved in.
        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(CopyId("copy-2"), outcome.copyId)
        assertEquals(2, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun aCopyStandsForOneScanOnly() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)))

        // Two Lightning Bolts that aren't on the list are sent to the deck's home, where one copy already is.
        val first = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME)
        val second = commitScan(
            deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME, claimed = setOf(CopyId("copy-1")),
        ) as Outcome.Committed

        assertEquals(Outcome.AlreadyThere(CopyId("copy-1"), binder.id), first)
        assertEquals(Kind.ADDED_AS_NEW, second.kind)
        assertEquals(binder.id, second.containerId)
        assertEquals(2, ledger.current().copiesIn(binder.id).size)
    }

    @Test
    fun copiesInAnyDeckAreLeftAloneAndANewCopyIsMarkedAddedAsNew() = runTest {
        seedContainers()
        seed(
            CopyAdded(aCopy(1, printing = sol, containerId = otherDeck.id)),
            SlotAdded(aSlot(1, otherDeck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            CopyAdded(aCopy(2, printing = sol, containerId = deck.id)),
            SlotAdded(aSlot(2, deck.id, sol.oracleId)),
            SlotFilled(SlotId("slot-2"), CopyId("copy-2")),
        )

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed

        val state = ledger.current()
        assertEquals(Kind.ADDED_AS_NEW, outcome.kind)
        assertEquals(3, state.copies.size)
        assertEquals(otherDeck.id, state.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(binder.id, state.copies.getValue(outcome.copyId).originContainerId)
    }

    @Test
    fun alreadyLoggedOnlyWorksForADeck() = runTest {
        seedContainers()

        val error = assertFailsWith<CollectionError.InvalidOperation> {
            commitScan(box.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol))
        }

        assertEquals("\"Already logged\" scans go into a deck.", error.message)
    }

    @Test
    fun anAlreadyLoggedCardThatIsOffTheListMovesToTheDecksHome() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt)))

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME) as Outcome.Committed

        assertEquals(Kind.MOVED, outcome.kind)
        assertEquals(binder.id, outcome.containerId)
        assertEquals(binder.id, ledger.current().copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun anAlreadyLoggedCardAlreadyInTheDecksHomeChangesNothing() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)))
        val commitsBefore = store.commits

        val outcome = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(bolt), offList = OffListChoice.SEND_HOME)

        assertEquals(Outcome.AlreadyThere(CopyId("copy-1"), binder.id), outcome)
        assertEquals(commitsBefore, store.commits)
    }

    // --- Undo --------------------------------------------------------------------------------------------------

    @Test
    fun undoingAScanPutsEverythingBack() = runTest {
        seedContainers()
        seed(CopyAdded(aCopy(1, printing = sol, containerId = box.id)), SlotAdded(aSlot(1, deck.id, bolt.oracleId)))
        val before = ledger.current()

        val moved = commitScan(deck.id, ScanIntent.ALREADY_LOGGED, CommitScan.Request(sol)) as Outcome.Committed
        val created = commitScan(deck.id, ScanIntent.NEW_CARDS, CommitScan.Request(bolt)) as Outcome.Committed
        ledger.undo(created.batch.id)
        ledger.undo(moved.batch.id)

        assertEquals(before, ledger.current())
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:domain:jvmTest --tests '*CommitScanTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'CommitScan'` (and `ScanIntent`, `OffListChoice`, `defaultFinish`).

- [ ] **Step 3: Write the reading types and the use case**

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanReading.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing

/** One printing a scanned card could be, and how well the clues agree with it (0.0 to 1.0). */
data class ScanCandidate(val printing: Printing, val score: Double)

/** What recognition made of one scanned card (spec §5.6). */
data class ScanReading(
    /** Best first, at most five. Empty when nothing on the card could be matched. */
    val candidates: List<ScanCandidate>,
    /** How sure the best candidate is, 0.0 to 1.0. */
    val confidence: Double,
    /** The language printed on the card; null when it couldn't be read. */
    val language: Language?,
    /** At or above the auto-accept threshold: the card is committed without asking. Below it, it needs review. */
    val autoAccept: Boolean,
) {
    val best: ScanCandidate? get() = candidates.firstOrNull()

    companion object {
        /** A capture nothing could be read from. It still becomes a tray item, so scanning never blocks (spec §11.1). */
        val UNREADABLE = ScanReading(emptyList(), 0.0, null, autoAccept = false)
    }
}

/** The finish a scanned card gets until the user picks one in the tray: nonfoil when the printing has it. */
fun Printing.defaultFinish(): Finish = Finish.entries.first { it in finishes }
```

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/CommitScan.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.collection.fillSlot
import dev.edulpn.cardscanner.domain.collection.moveCopy
import dev.edulpn.cardscanner.domain.collection.plan
import dev.edulpn.cardscanner.domain.collection.requireFinish
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What a scan session does with each card (spec §6.4). */
enum class ScanIntent {
    /** Each scan is a card the app doesn't know yet: a new copy is created. */
    NEW_CARDS,

    /** The cards are already in the collection and are being built into a deck: an existing copy is moved. */
    ALREADY_LOGGED,
}

/** What happens to a card scanned into a deck whose list doesn't have it (spec §6.5). */
enum class OffListChoice {
    /** It joins the deck's main zone. */
    ADD_TO_MAIN,

    /** It goes to the deck's home container instead of the deck. */
    SEND_HOME,
}

/**
 * Puts one scanned card into the collection as one undoable batch (spec §6.4).
 *
 * - **New cards:** a new copy is created in the target. In a deck it fills a matching missing slot.
 * - **Already logged** (decks only): each scan stands for one copy the collection already has. The best copy that
 *   isn't in a deck is moved in: one of the same printing before any other printing of the card, in Unsorted before
 *   a folder, the most recently added first. When there is none, a new copy is created and the outcome says so.
 *   Copies the target deck already holds are never taken for the scanned card: a session that is picked up again
 *   must be able to add the deck's third and fourth Forest. A copy stands for one scan only: the caller passes the
 *   copies earlier scans of the session already accounted for.
 * - **A card that isn't on the deck's list** (no missing slot wants it) follows [OffListChoice]. With no choice
 *   made yet, nothing is written and the outcome is [Outcome.NotOnList], so the session can ask once.
 */
class CommitScan(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    data class Request(
        val printing: Printing,
        val finish: Finish = printing.defaultFinish(),
        val language: Language = printing.language,
    )

    enum class Kind {
        /** A new copy, as "New cards" always makes. */
        CREATED,

        /** "Already logged" found the copy and moved it. */
        MOVED,

        /** "Already logged" found no copy, so a new one was created: the tray marks it "added as new". */
        ADDED_AS_NEW,
    }

    sealed interface Outcome {
        /** The card is now [copyId], in [containerId]. */
        data class Committed(val batch: Batch, val copyId: CopyId, val containerId: ContainerId, val kind: Kind) : Outcome

        /** "Already logged" found [copyId] already where the card belongs, so nothing changed. */
        data class AlreadyThere(val copyId: CopyId, val containerId: ContainerId) : Outcome

        /** The card isn't on the deck's list and no [OffListChoice] was given. Nothing was written. */
        data object NotOnList : Outcome
    }

    /**
     * [offList] only matters when [target] is a deck. Pass null while the user hasn't been asked yet. [claimed] only
     * matters for "Already logged": the copies this session's earlier scans found, which can't stand for another
     * card. It keeps two cards sent to the deck's home from both resolving to the one copy that is already there. Throws [CollectionError] when the target is gone, the finish isn't one the printing has, or
     * "Already logged" is used on something other than a deck.
     */
    suspend operator fun invoke(
        target: ContainerId,
        intent: ScanIntent,
        request: Request,
        offList: OffListChoice? = OffListChoice.ADD_TO_MAIN,
        claimed: Set<CopyId> = emptySet(),
    ): Outcome {
        val printing = request.printing
        printing.requireFinish(request.finish)
        val now = clock.now()
        var outcome: Outcome = Outcome.NotOnList
        var copyId: CopyId? = null
        var kind = Kind.CREATED
        var destination = target

        val batch = ledger.commit("Scan ${printing.name}") { current ->
            val container = current.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
            val deck = container as? Container.Deck
            if (intent == ScanIntent.ALREADY_LOGGED && deck == null) {
                throw CollectionError.InvalidOperation("\"Already logged\" scans go into a deck.")
            }
            if (deck != null && current.slotsOf(deck.id).none { it.isMissing && it.oracleId == printing.oracleId }) {
                when (offList) {
                    null -> return@commit emptyList()
                    OffListChoice.SEND_HOME -> destination = deck.homeContainerId
                    OffListChoice.ADD_TO_MAIN -> Unit
                }
            }
            val existing = if (intent == ScanIntent.ALREADY_LOGGED) current.bestLoggedCopy(printing, claimed) else null
            if (existing != null && existing.containerId == destination) {
                outcome = Outcome.AlreadyThere(existing.id, destination)
                return@commit emptyList()
            }
            plan(current, ids) {
                if (existing != null) {
                    copyId = existing.id
                    kind = Kind.MOVED
                    moveCopy(existing.id, destination)
                } else {
                    val created = Copy(
                        id = CopyId(newId()),
                        printingId = printing.id,
                        oracleId = printing.oracleId,
                        finish = request.finish,
                        condition = Condition.NM,
                        language = request.language,
                        containerId = destination,
                        // A copy created in a deck returns to the deck's home (spec §6.2).
                        originContainerId = deck?.homeContainerId?.takeIf { destination == deck.id },
                        pricePaid = null,
                        acquiredOn = null,
                        notes = "",
                        flags = emptySet(),
                        createdAt = now,
                    )
                    copyId = created.id
                    kind = if (intent == ScanIntent.ALREADY_LOGGED) Kind.ADDED_AS_NEW else Kind.CREATED
                    emit(CollectionEvent.CopyAdded(created))
                    if (destination == deck?.id) fillSlot(created.id, destination, Zone.MAIN, slotId = null)
                }
            }
        }
        return if (batch != null) Outcome.Committed(batch, copyId!!, destination, kind) else outcome
    }

    /** The copy "Already logged" moves: never one a deck holds (spec §6.4), nor one another scan already stands for. */
    private fun CollectionState.bestLoggedCopy(printing: Printing, claimed: Set<CopyId>): Copy? =
        copies.values
            .filter { it.oracleId == printing.oracleId && it.id !in claimed && containers[it.containerId] !is Container.Deck }
            .minWithOrNull(
                compareBy<Copy>(
                    { it.printingId != printing.id },
                    { it.containerId != ContainerId.UNSORTED },
                    { -it.createdAt.toEpochMilliseconds() },
                    { it.id.value },
                ),
            )
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:domain:jvmTest --tests '*CommitScanTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 22 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/domain
git commit -m "Add scan readings and CommitScan with both scan intents"
```

---

### Task 7: The resolver

Clues in, ranked printings out (§5.6). This is where "is this sure enough to commit without asking?" is decided.

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadingsTest.kt`

**Interfaces:**
- Consumes:
  - Task 1: `CatalogStore.printingAt(setCode, collectorNumber)`, `FakeCatalogStore`, `aPrinting(…)`.
  - Task 4: `CollectorClue`, `CollectorLineParser`.
  - Task 5: `NameClue`, `NameCandidate`, `NameClueReader`, `TextReading`.
  - Task 6: `ScanReading`, `ScanCandidate`.
  - M0: `CatalogStore.printingsOf(oracleId)`, `TrigramNameMatcher`.
- Produces:
  - `data class ArtMatch(illustrationId: IllustrationId, similarity: Double)`, `data class ArtClue(matches: List<ArtMatch>)`: M3's seam.
  - `data class Clues(name: NameClue? = null, collector: CollectorClue? = null, art: ArtClue? = null)`
  - `class Resolver(catalog: CatalogStore, config: Resolver.Config = Resolver.Config())` with `suspend fun resolve(clues: Clues): ScanReading`
  - `Resolver.Config(nameWeight = 0.4, collectorWeight = 0.6, autoAcceptThreshold = 0.85, partialAgreement = 0.5, exactName = 0.98, nameMargin = 0.05, otherCardShare = 0.75, minClueConfidence = 0.5, maxNameCards = 3, maxCandidates = 5)`
  - `fun NameClueReader.read(readings: List<TextReading>): NameClue?` and `fun CollectorLineParser.parse(readings: List<TextReading>): CollectorClue?`: a burst's frames vote, then the winner is read.

**Rules these encode:**
- **Candidates come from every clue:** the printing the collector line names, and every printing of the (up to three) cards the name could be.
- **`score = 0.4 × name agreement + 0.6 × collector agreement`.**
  - Name agreement is the name candidate's score for the printing's card.
  - Collector agreement is 1.0 for the printing the collector line names, **unless the name points at another card**: when the name's best candidate is a different card by more than 0.05, the line's printing gets 0.5. One of the two clues was misread, and a number one digit off usually names a neighbour with a similar name.
  - It is 0.5 for a printing in the set that was read but not at the number, and for a printing at the number when no set was read. Otherwise 0.
  - It is also 1.0 for **the only printing that fits**: the name is read exactly (0.98 or better, the next card at least 0.05 behind) and the card has exactly one printing, or exactly one in the set that was read. A card that isn't in the set that was read never fits, because then the clues contradict each other. The number can't confirm a fit, but it can rule one out: when it is another printing's number of the same card, the set was misread and nothing fits.
- **A card is accepted without asking at 0.85 or more.** So: a collector line naming a printing of the card the name fits best, or an exact name with one fitting printing. A name alone tops out at 0.4, a collector line alone at 0.6, and a number without its set at 0.7.
- **A burst's frames vote for what they say:** the card for a name bar, the parsed set, number and language for a collector line. Stray characters that differ from frame to frame are not disagreement; a different card or number is.
- **Between equal scores, the default of §5.6:** real cards before Art Series, non-promo before promo, the most recent release first.
- **At most five candidates, best first.** When another card scores at least 75 % of the top score and would be left out, its best printing replaces the lowest printing of a card listed more than once, so "Wrong card" offers the other cards it could be.
- **A clue the text reader was less than 0.5 sure of is treated as missing.**
- **The language is the collector line's.** The printing stays the catalog's English one (§5.7).
- **Nothing matched is an empty reading,** not an error.
- **The art clue is accepted and ignored** until M3.

The fixtures in `ClueFixtures.kt` run text through the real parser, the real name reader and the resolver, which is what the scan pipeline does once the text reader has run. They are the list M2b adds recorded fixtures to.

- [ ] **Step 1: Write the fixtures and the failing tests**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadingsTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BurstReadingsTest {
    private val names = listOf("Lightning Bolt", "Lightning Helix", "Sol Ring")
    private val reader = NameClueReader(TrigramNameMatcher(names.mapIndexed { index, name -> CardName(oracleIdOf(index + 1), name) }))
    private val parser = CollectorLineParser(setOf(SetCode.of("mom"), SetCode.of("dom")))

    @Test
    fun framesThatDifferOnlyInManaCostJunkAgreeOnTheCard() {
        val clue = reader.read(listOf(TextReading("Lightning Bolt R", 0.9), TextReading("Lightning Bolt", 0.9), TextReading("Lightning Bolt 8", 0.9)))!!

        assertEquals("Lightning Bolt", clue.candidates.first().name)
        assertEquals(0.9, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatReadDifferentCardsLowerTheNameCluesConfidence() {
        val clue = reader.read(listOf(TextReading("Lightning Bolt", 0.9), TextReading("Lightning Helix", 0.8), TextReading("Lightning Bolt 1", 0.9)))!!

        assertEquals("Lightning Bolt", clue.candidates.first().name)
        assertEquals(0.6, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatDifferOnlyInTheArtistsNameAgreeOnTheCollectorLine() {
        val clue = parser.parse(
            listOf(
                TextReading("C 0100\nMOM • EN ✎ Campbell White", 0.9),
                TextReading("C 0100\nMOM • EN", 0.8),
                TextReading("C O1OO\nM0M . EN Campbel Whte", 0.7),
            ),
        )!!

        assertEquals(SetCode.of("mom"), clue.setCode)
        assertEquals(CollectorNumber("100"), clue.collectorNumber)
        assertEquals(0.8, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun framesThatReadDifferentNumbersLowerTheCollectorCluesConfidence() {
        val clue = parser.parse(listOf(TextReading("C 0100\nMOM • EN", 0.9), TextReading("C 0108\nMOM • EN", 0.9)))!!

        assertEquals(0.45, clue.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun noLegibleFrameIsNoClue() {
        assertNull(reader.read(emptyList()))
        assertNull(reader.read(listOf(TextReading("  ", 0.9))))
        assertNull(parser.parse(listOf(TextReading("", 0.9))))
        assertNull(reader.read(listOf(TextReading("Zzzzqqq Xxxxwww", 0.9), TextReading("Zzzzqqq Xxxxwww", 0.9))))
    }
}
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.testing.aPrinting

/**
 * Clue fixtures (spec §11.2): the text a text reader returns for a card's name bar and collector line, and the
 * printing it should resolve to. These are written by hand from how the cards are printed. M2b adds fixtures
 * recorded from the owner's cards in the stand; the photos themselves are never committed.
 */
data class ClueFixture(
    val description: String,
    /** The name bar's text; null when glare left nothing to read. */
    val nameText: String?,
    /** The collector line's text; null on frames without one, or when it was glared out. */
    val collectorText: String?,
    /** The best candidate, as `set/number`; null when there should be none. */
    val expected: String?,
    val autoAccept: Boolean,
    val language: String? = null,
)

/** A small catalog with the cases that matter: reprints, a promo, a card printed once, two printings in one set. */
object FixtureCatalog {
    val boltM10 = aPrinting(1, name = "Lightning Bolt", oracle = 1, setCode = "m10", collectorNumber = "146", releasedAt = "2009-07-17")
    val boltM11 = aPrinting(2, name = "Lightning Bolt", oracle = 1, setCode = "m11", collectorNumber = "149", releasedAt = "2010-07-16")
    val bolt2x2 = aPrinting(3, name = "Lightning Bolt", oracle = 1, setCode = "2x2", collectorNumber = "117", releasedAt = "2022-07-08")
    val boltClb = aPrinting(4, name = "Lightning Bolt", oracle = 1, setCode = "clb", collectorNumber = "187", releasedAt = "2022-06-10")
    val boltPromo = aPrinting(5, name = "Lightning Bolt", oracle = 1, setCode = "pf25", collectorNumber = "1", releasedAt = "2025-02-01", isPromo = true)
    val helix = aPrinting(6, name = "Lightning Helix", oracle = 2, setCode = "2x2", collectorNumber = "240", releasedAt = "2022-07-08")
    val axe = aPrinting(7, name = "Lightning Axe", oracle = 3, setCode = "soi", collectorNumber = "170", releasedAt = "2016-04-08")

    /** Printed once. */
    val seer = aPrinting(8, name = "Aven Mindcensor Seer", oracle = 4, setCode = "dom", collectorNumber = "55", releasedAt = "2018-04-27")

    /** Two printings in one set: the regular one and a showcase one. */
    val invasion = aPrinting(9, name = "Invasion of Zendikar", oracle = 5, setCode = "mom", collectorNumber = "194", releasedAt = "2023-04-21")
    val invasionShowcase = aPrinting(10, name = "Invasion of Zendikar", oracle = 5, setCode = "mom", collectorNumber = "309", releasedAt = "2023-04-21")
    val elves = aPrinting(11, name = "Llanowar Elves", oracle = 6, setCode = "dom", collectorNumber = "168", releasedAt = "2018-04-27")
    val elvesM19 = aPrinting(12, name = "Llanowar Elves", oracle = 6, setCode = "m19", collectorNumber = "314", releasedAt = "2018-07-13")
    val fire = aPrinting(13, name = "Fire // Ice", oracle = 7, setCode = "mh2", collectorNumber = "290", releasedAt = "2021-06-18")

    /** Neighbours in one set: numbered alphabetically, so they are a digit apart and their names are alike. */
    val conviction = aPrinting(14, name = "Talisman of Conviction", oracle = 8, setCode = "cmm", collectorNumber = "237", releasedAt = "2023-08-04")
    val creativity = aPrinting(15, name = "Talisman of Creativity", oracle = 9, setCode = "cmm", collectorNumber = "238", releasedAt = "2023-08-04")
    val creativityEtched = aPrinting(16, name = "Talisman of Creativity", oracle = 9, setCode = "cmm", collectorNumber = "638", releasedAt = "2023-08-04")
    val rager = aPrinting(17, name = "Phyrexian Rager", oracle = 10, setCode = "one", collectorNumber = "102", releasedAt = "2023-02-10")
    val warhorse = aPrinting(18, name = "Phyrexian Warhorse", oracle = 11, setCode = "one", collectorNumber = "103", releasedAt = "2023-02-10")

    val printings: List<Printing> = listOf(
        boltM10, boltM11, bolt2x2, boltClb, boltPromo, helix, axe, seer, invasion, invasionShowcase, elves, elvesM19, fire,
        conviction, creativity, creativityEtched, rager, warhorse,
    )

    /** Like the catalog's `names`: every card name, and each face of a split card. */
    val names: List<CardName> =
        printings.map { CardName(it.oracleId, it.name) }.distinct() + listOf(CardName(fire.oracleId, "Fire"), CardName(fire.oracleId, "Ice"))
}

val clueFixtures: List<ClueFixture> = listOf(
    ClueFixture("2014 layout, both clues clean", "Llanowar Elves", "168/269 C\nDOM • EN ✎ Chris Rahn", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("2023 layout, both clues clean", "Invasion of Zendikar", "U 0194\nMOM • EN ✎ Someone", "mom/194", autoAccept = true, language = "en"),
    ClueFixture("showcase printing told apart by its number", "Invasion of Zendikar", "U 0309\nMOM • EN ✎ Someone", "mom/309", autoAccept = true, language = "en"),
    ClueFixture("mana cost read into the name", "Lightning Bolt R", "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = true, language = "en"),
    ClueFixture("name misread, collector line clean", "Lightnirg Bo1t", "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = true, language = "en"),
    ClueFixture("look-alike characters in the collector line", "Llanowar Elves", "l68/269 C\nD0M . EN", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("a Japanese card: the name isn't Latin text, the collector line is", null, "U 0194\nMOM • JP ✎ Someone", "mom/194", autoAccept = false, language = "ja"),
    ClueFixture("a German card whose name is close to the English one", "Llanowarelfen", "168/269 C\nDOM • DE ✎ Chris Rahn", "dom/168", autoAccept = true, language = "de"),
    ClueFixture("a German card whose name is nothing like the English one", "Blitzschlag", "117/331 R\n2X2 • DE ✎ Someone", "2x2/117", autoAccept = false, language = "de"),
    ClueFixture("name glared out", null, "117/331 R\n2X2 • EN ✎ Someone", "2x2/117", autoAccept = false, language = "en"),
    ClueFixture("collector line glared out, card printed once", "Aven Mindcensor Seer", null, "dom/55", autoAccept = true),
    ClueFixture("collector line glared out, card printed many times", "Lightning Bolt", null, "2x2/117", autoAccept = false),
    ClueFixture("old frame: no collector line at all", "Lightning Bolt", "Illus. Christopher Rush", "2x2/117", autoAccept = false),
    ClueFixture("number unreadable, one printing in the set", "Llanowar Elves", "DOM • EN ✎ Chris Rahn", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("number unreadable, two printings in the set", "Invasion of Zendikar", "MOM • EN ✎ Someone", "mom/194", autoAccept = false, language = "en"),
    ClueFixture("set unreadable: the number puts its printing first, for review", "Llanowar Elves", "314/280 C", "m19/314", autoAccept = false),
    ClueFixture("collector line says another card than the name", "Lightning Helix", "168/269 C\nDOM • EN", "2x2/240", autoAccept = false, language = "en"),
    ClueFixture("one digit off names the neighbouring card", "Talisman of Creativity", "U 0237\nCMM • EN", "cmm/238", autoAccept = false, language = "en"),
    ClueFixture("name and number each one character off", "Phyrexian Ragar", "C 0103\nONE • EN", "one/102", autoAccept = false, language = "en"),
    ClueFixture("a much-reprinted card with one digit off and no set", "Lightning Bolt", "149/249 C", "m11/149", autoAccept = false),
    ClueFixture("the name fits a card that isn't in the set that was read", "Aven Mindcensor Seer", "MOM • EN", "dom/55", autoAccept = false, language = "en"),
    ClueFixture("only half the name", "Lightning", null, "soi/170", autoAccept = false),
    ClueFixture("a split card read in full", "Fire // Ice", "290/303 U\nMH2 • EN", "mh2/290", autoAccept = true, language = "en"),
    ClueFixture("a collector line the catalog doesn't know, name clean", "Llanowar Elves", "999/999 C\nDOM • EN", "dom/168", autoAccept = true, language = "en"),
    ClueFixture("nothing legible", null, null, null, autoAccept = false),
    ClueFixture("text that is no card", "Zzzzqqq Xxxxwww", "™ & © Wizards", null, autoAccept = false),
)
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameCandidate
import dev.edulpn.cardscanner.recognition.clues.NameClue
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.clues.TextReading
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResolverTest {
    private val catalog = FakeCatalogStore(printings = FixtureCatalog.printings, names = FixtureCatalog.names)
    private val resolver = Resolver(catalog)
    private val nameReader = NameClueReader(TrigramNameMatcher(FixtureCatalog.names))
    private val collectorParser = CollectorLineParser(FixtureCatalog.printings.map { it.setCode }.toSet())

    /** Text in, reading out: what the scan pipeline does once the text reader has run. */
    private suspend fun resolve(nameText: String?, collectorText: String?, confidence: Double = 0.9): ScanReading = resolver.resolve(
        Clues(
            name = nameText?.let { nameReader.read(TextReading(it, confidence)) },
            collector = collectorText?.let { collectorParser.parse(it, confidence) },
        ),
    )

    private fun nameClue(vararg candidates: Pair<Printing, Double>, confidence: Double = 0.9) =
        NameClue("text", candidates.map { (printing, score) -> NameCandidate(printing.oracleId, printing.name, score) }, confidence)

    private fun collectorClue(set: String?, number: String?, language: String? = "en", confidence: Double = 0.9) =
        CollectorClue(set?.let(SetCode::of), number?.let(::CollectorNumber), language?.let(::Language), rarity = null, confidence = confidence)

    private val Printing.key get() = "${setCode.value}/${collectorNumber.value}"

    @Test
    fun everyFixtureResolvesAsItSays() = runTest {
        val failures = clueFixtures.mapNotNull { fixture ->
            val reading = resolve(fixture.nameText, fixture.collectorText)
            val actual = Triple(reading.best?.printing?.key, reading.autoAccept, reading.language?.code)
            val expected = Triple(fixture.expected, fixture.autoAccept, fixture.language)
            if (actual == expected) null else "${fixture.description}: expected $expected but was $actual (confidence ${reading.confidence})"
        }

        assertEquals(emptyList(), failures)
    }

    @Test
    fun aCollectorLineAndANameThatAgreeAreConclusive() = runTest {
        val reading = resolve("Lightning Bolt", "117/331 R\n2X2 • EN")

        assertEquals(FixtureCatalog.bolt2x2, reading.best?.printing)
        assertEquals(1.0, reading.confidence)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aNameAloneCannotChooseBetweenPrintings() = runTest {
        val reading = resolve("Lightning Bolt", null)

        assertFalse(reading.autoAccept)
        assertEquals(0.4, reading.confidence, absoluteTolerance = 1e-9)
        // The default order of spec §5.6: the most recent printing that isn't a promo first, promos last.
        assertEquals(
            listOf(FixtureCatalog.bolt2x2, FixtureCatalog.boltClb, FixtureCatalog.boltM11, FixtureCatalog.boltM10, FixtureCatalog.boltPromo),
            reading.candidates.map { it.printing },
        )
    }

    @Test
    fun aCollectorLineAloneIsNotEnoughToAccept() = runTest {
        val reading = resolve(null, "117/331 R\n2X2 • EN")

        assertEquals(listOf(FixtureCatalog.bolt2x2), reading.candidates.map { it.printing })
        assertEquals(0.6, reading.confidence, absoluteTolerance = 1e-9)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun whenTheCluesDisagreeBothCardsAreOffered() = runTest {
        val reading = resolve("Lightning Helix", "168/269 C\nDOM • EN")

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.helix, FixtureCatalog.elves), reading.candidates.map { it.printing }.take(2))
    }

    @Test
    fun aNumberOneDigitOffNeverBringsInTheNeighbouringCard() = runTest {
        // 238 read as 237: the collector line now names Talisman of Conviction, whose name is close to what was read.
        val reading = resolve("Talisman of Creativity", "U 0237\nCMM • EN")

        assertFalse(reading.autoAccept)
        assertEquals("Talisman of Creativity", reading.best?.printing?.name)
        assertTrue(reading.candidates.any { it.printing == FixtureCatalog.conviction })
    }

    @Test
    fun theSameMisreadStillResolvesWhenTheNamedCardHasOnePrintingInTheSet() = runTest {
        val oneEach = Resolver(FakeCatalogStore(printings = listOf(FixtureCatalog.conviction, FixtureCatalog.creativity)))
        val name = nameClue(FixtureCatalog.creativity to 1.0, FixtureCatalog.conviction to 0.64)

        val reading = oneEach.resolve(Clues(name = name, collector = collectorClue("cmm", "237")))

        // The exact name and the set leave one printing; the number is the part that was misread.
        assertEquals(FixtureCatalog.creativity, reading.best?.printing)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aMisreadNameAndAMisreadNumberTogetherAreNotAccepted() = runTest {
        val reading = resolve("Phyrexian Ragar", "C 0103\nONE • EN")

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.rager, FixtureCatalog.warhorse), reading.candidates.map { it.printing })
    }

    @Test
    fun theCollectorLinesCardMayBeSecondByNameWithinTheMargin() = runTest {
        // Two cards fit the name almost equally; the collector line is what tells them apart.
        val name = nameClue(FixtureCatalog.creativity to 0.93, FixtureCatalog.conviction to 0.9)

        val reading = resolver.resolve(Clues(name = name, collector = collectorClue("cmm", "237")))

        assertEquals(FixtureCatalog.conviction, reading.best?.printing)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aNumberWithoutItsSetNeverPicksAPrintingByItself() = runTest {
        // The card is M10's 146, read as 149: that is M11's number.
        val reading = resolve("Lightning Bolt", "149/249 C")

        assertFalse(reading.autoAccept)
        assertEquals(FixtureCatalog.boltM11, reading.best?.printing)
        assertEquals(0.7, reading.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun anExactNameWithOnlyOnePrintingIsAccepted() = runTest {
        val reading = resolve("Aven Mindcensor Seer", null)

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertEquals(1.0, reading.confidence)
        assertTrue(reading.autoAccept)
    }

    @Test
    fun aMisreadNameOfACardPrintedOnceIsNotAccepted() = runTest {
        // One character off: close, but nothing else confirms it.
        val reading = resolve("Aven Mindcensor Seen", null)

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun theSetAloneAcceptsWhenTheCardHasOnePrintingInIt() = runTest {
        assertTrue(resolve("Llanowar Elves", "DOM • EN").autoAccept)

        val twoInTheSet = resolve("Invasion of Zendikar", "MOM • EN")
        assertFalse(twoInTheSet.autoAccept)
        assertEquals(0.7, twoInTheSet.confidence, absoluteTolerance = 1e-9)
        assertEquals(listOf(FixtureCatalog.invasion, FixtureCatalog.invasionShowcase), twoInTheSet.candidates.map { it.printing })
    }

    @Test
    fun aSetTheCardIsNotInIsAContradictionNotAConfirmation() = runTest {
        val reading = resolve("Aven Mindcensor Seer", "MOM • EN")

        assertEquals(FixtureCatalog.seer, reading.best?.printing)
        assertEquals(0.4, reading.confidence, absoluteTolerance = 1e-9)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun aNumberThatFitsNoPrintingOfTheCardIsTakenForAMisread() = runTest {
        // The card has one printing; the number read off it is wrong.
        assertTrue(resolve("Aven Mindcensor Seer", "C 0056").autoAccept)
    }

    @Test
    fun aSetMisreadAsItsSiblingIsCaughtByTheNumber() = runTest {
        // The card is C13's Sol Ring, number 259; "C13" was read as "C18", where Sol Ring is number 222.
        val c13 = aPrinting(60, name = "Sol Ring", oracle = 60, setCode = "c13", collectorNumber = "259", releasedAt = "2013-11-01")
        val c18 = aPrinting(61, name = "Sol Ring", oracle = 60, setCode = "c18", collectorNumber = "222", releasedAt = "2018-08-09")
        val commander = Resolver(FakeCatalogStore(printings = listOf(c13, c18)))

        val reading = commander.resolve(Clues(name = nameClue(c13 to 1.0), collector = collectorClue("c18", "259")))

        assertFalse(reading.autoAccept)
        assertEquals(setOf(c13, c18), reading.candidates.map { it.printing }.toSet())
    }

    @Test
    fun twoCardsWhoseNamesFitEquallyWellAreNeverAccepted() = runTest {
        val clue = nameClue(FixtureCatalog.seer to 1.0, FixtureCatalog.axe to 0.97)

        val reading = resolver.resolve(Clues(name = clue))

        assertFalse(reading.autoAccept)
        assertEquals(listOf(FixtureCatalog.seer, FixtureCatalog.axe), reading.candidates.map { it.printing })
    }

    @Test
    fun theNameMustAgreeWellEnoughWithTheCollectorLine() = runTest {
        val collector = collectorClue("2x2", "117")

        val weak = resolver.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 0.6), collector = collector))
        val fair = resolver.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 0.65), collector = collector))

        assertEquals(0.84, weak.confidence, absoluteTolerance = 1e-9)
        assertFalse(weak.autoAccept)
        assertEquals(0.86, fair.confidence, absoluteTolerance = 1e-9)
        assertTrue(fair.autoAccept)
    }

    @Test
    fun aClueTheReaderWasUnsureOfIsTreatedAsMissing() = runTest {
        val unsureCollector = resolver.resolve(
            Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117", language = "ja", confidence = 0.45)),
        )
        val unsureName = resolver.resolve(
            Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0, confidence = 0.3), collector = collectorClue("2x2", "117")),
        )

        assertEquals(0.4, unsureCollector.confidence, absoluteTolerance = 1e-9)
        assertNull(unsureCollector.language)
        assertEquals(0.6, unsureName.confidence, absoluteTolerance = 1e-9)
    }

    @Test
    fun theLanguageOnTheCardIsReportedWithTheEnglishPrinting() = runTest {
        val reading = resolve(null, "U 0194\nMOM • JP")

        assertEquals(Language("ja"), reading.language)
        assertEquals(FixtureCatalog.invasion, reading.best?.printing)
        assertEquals(Language.ENGLISH, reading.best?.printing?.language)
    }

    @Test
    fun atMostFiveCandidatesBestFirstAndEveryCardTheNameCouldBeIsAmongThem() = runTest {
        val reading = resolve("Lightning", null)

        assertEquals(5, reading.candidates.size)
        assertEquals(reading.candidates.sortedByDescending { it.score }, reading.candidates)
        assertEquals(setOf("Lightning Bolt", "Lightning Helix", "Lightning Axe"), reading.candidates.map { it.printing.name }.toSet())
        assertFalse(reading.autoAccept)
    }

    @Test
    fun nothingReadIsAnEmptyReading() = runTest {
        assertEquals(ScanReading.UNREADABLE, resolver.resolve(Clues()))
        assertEquals(ScanReading.UNREADABLE, resolve("Zzzzqqq Xxxxwww", null))
    }

    @Test
    fun withNoCatalogInstalledNothingResolves() = runTest {
        val empty = Resolver(FakeCatalogStore())

        val reading = empty.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117")))

        assertTrue(reading.candidates.isEmpty())
        assertEquals(Language.ENGLISH, reading.language)
        assertFalse(reading.autoAccept)
    }

    @Test
    fun anArtSeriesCardRanksBelowTheRealCardOfTheSameName() = runTest {
        val real = aPrinting(50, name = "Mystic Vista", oracle = 50, setCode = "mh2", collectorNumber = "250", releasedAt = "2021-06-18")
        val artCard = aPrinting(51, name = "Mystic Vista", oracle = 50, setCode = "amh2", collectorNumber = "12", releasedAt = "2021-06-18", isArtSeries = true)
        val both = Resolver(FakeCatalogStore(printings = listOf(artCard, real)))

        val reading = both.resolve(Clues(name = nameClue(real to 1.0)))

        assertEquals(listOf(real, artCard), reading.candidates.map { it.printing })
    }

    @Test
    fun theArtClueIsIgnoredUntilM3() = runTest {
        val art = ArtClue(listOf(ArtMatch(IllustrationId(testUuid(200_001)), 0.99)))

        assertEquals(resolve("Lightning Bolt", null), resolver.resolve(Clues(name = nameReader.read(TextReading("Lightning Bolt", 0.9)), art = art)))
    }

    @Test
    fun theWeightsAndTheThresholdAreConfigurable() = runTest {
        val nameOnly = Resolver(catalog, Resolver.Config(nameWeight = 1.0, collectorWeight = 0.0))
        val strict = Resolver(catalog, Resolver.Config(autoAcceptThreshold = 1.01))

        assertTrue(nameOnly.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0))).autoAccept)
        assertFalse(strict.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117"))).autoAccept)
        assertFailsWith<IllegalArgumentException> { Resolver.Config(nameWeight = 0.0, collectorWeight = 0.0) }
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ResolverTest*' --tests '*BurstReadingsTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'Resolver'` (and `Clues`, `ArtClue`, `ArtMatch`), and with `read` and `parse` not accepting a list.

- [ ] **Step 3: Write the burst voting, the clue bundle and the resolver**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.clues

/**
 * Clues from a burst (spec §5.4): each frame's reading of a region votes for **what it says**, not for its exact
 * text. Three frames that read "Lightning Bolt R", "Lightning Bolt" and "Lightning Bolt 8" agree on the card, and
 * comparing them as text would count three disagreeing votes and throw a good clue away.
 */

/** The name clue of the card most frames agree on. Frames that match no card vote by their text. */
fun NameClueReader.read(readings: List<TextReading>): NameClue? {
    val winner = TextAgreement.combine(readings) { text ->
        read(TextReading(text, 1.0))?.candidates?.first()?.oracleId?.value ?: text.trim().uppercase()
    }
    return winner?.let(::read)
}

/** The collector clue most frames agree on: frames vote by the set code, number and language they read. */
fun CollectorLineParser.parse(readings: List<TextReading>): CollectorClue? {
    val winner = TextAgreement.combine(readings) { text ->
        parse(text)?.let { "${it.setCode?.value}/${it.collectorNumber?.value}/${it.language?.code}" } ?: text.trim().uppercase()
    }
    return winner?.let { parse(it.text, it.confidence) }
}
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.IllustrationId
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.NameClue

/** One artwork the art box could show, with its cosine similarity. */
data class ArtMatch(val illustrationId: IllustrationId, val similarity: Double)

/**
 * The art clue (spec §5.5). Nothing produces one until M3 adds the art index; the resolver already takes it, so
 * that changes no signature. Until then the resolver ignores it.
 */
data class ArtClue(val matches: List<ArtMatch>)

/** Everything read off one card. A clue is null when its region was glared out or nothing legible was in it. */
data class Clues(
    val name: NameClue? = null,
    val collector: CollectorClue? = null,
    val art: ArtClue? = null,
)
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.resolver

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.NameClue

/**
 * Turns the clues read off one card into ranked printings (spec §5.6).
 *
 * Candidates come from every clue: the printing the collector line names, and the printings of the cards the name
 * could be. Each is scored by how far the clues agree with it:
 *
 * `score = nameWeight × name agreement + collectorWeight × collector agreement`
 *
 * - **Name agreement** is how closely the name bar's text matches the printing's card (1.0 is exact).
 * - **Collector agreement** is 1.0 for the printing the collector line names, **unless the name points at another
 *   card**: sets number their cards alphabetically, so one misread digit usually names a neighbour with a similar
 *   name. Then, and for a printing that matches only the set or only the number, it is
 *   [Config.partialAgreement]. It is also 1.0 when the name is read exactly and this is the **only printing that
 *   fits** what was read: then there is nothing left for a collector line to tell apart.
 *
 * So a card is accepted without asking in two cases: the collector line names a printing of the card the name fits
 * best, or the name is exact and only one printing fits. A name alone can't choose between a card's printings, and a
 * collector line alone may be one misread digit away from another card; both go to review with the best guesses
 * first.
 */
class Resolver(
    private val catalog: CatalogStore,
    private val config: Config = Config(),
) {
    data class Config(
        val nameWeight: Double = 0.4,
        val collectorWeight: Double = 0.6,
        /** At or above this, a card is committed without asking (spec §5.6). */
        val autoAcceptThreshold: Double = 0.85,
        /**
         * The collector agreement of a printing the collector line only half supports: it is in the set that was
         * read but not at the number, it has the number but no set was read, or the line names it while the name
         * points at another card.
         */
        val partialAgreement: Double = 0.5,
        /**
         * A name counts as read exactly from this score, and when the next card scores at least [nameMargin] less.
         * A single misread character scores lower; stray mana-cost characters after the name don't.
         */
        val exactName: Double = 0.98,
        val nameMargin: Double = 0.05,
        /** Another card is worth offering when its best printing scores at least this share of the top score. */
        val otherCardShare: Double = 0.75,
        /** A clue the text reader was less sure of than this is treated as missing. */
        val minClueConfidence: Double = 0.5,
        /** How many of the name's cards are considered. */
        val maxNameCards: Int = 3,
        val maxCandidates: Int = 5,
    ) {
        init {
            require(nameWeight >= 0 && collectorWeight >= 0 && nameWeight + collectorWeight > 0) { "Weights can't be negative or all zero" }
            require(maxCandidates >= 1 && maxNameCards >= 1) { "maxCandidates and maxNameCards must be at least 1" }
        }
    }

    suspend fun resolve(clues: Clues): ScanReading {
        val name = clues.name?.takeIf { it.confidence >= config.minClueConfidence }
        val collector = clues.collector?.takeIf { it.confidence >= config.minClueConfidence }

        val named: Printing? = collector?.let { clue ->
            if (clue.setCode != null && clue.collectorNumber != null) catalog.printingAt(clue.setCode, clue.collectorNumber) else null
        }
        val nameScores: Map<OracleId, Double> = name?.candidates.orEmpty().take(config.maxNameCards).associate { it.oracleId to it.score }
        val printingsByCard: Map<OracleId, List<Printing>> = nameScores.keys.associateWith { catalog.printingsOf(it) }

        val pool = LinkedHashMap<PrintingId, Printing>()
        named?.let { pool[it.id] = it }
        printingsByCard.values.forEach { printings -> printings.forEach { pool.getOrPut(it.id) { it } } }
        if (pool.isEmpty()) return ScanReading(emptyList(), 0.0, collector?.language, autoAccept = false)

        val onlyFit = onlyPrintingThatFits(name, collector, printingsByCard)
        // The name's best card is another one than the collector line names: one of the two was misread.
        val namedIsContradicted = named != null && name != null &&
            (nameScores[named.oracleId] ?: 0.0) < name.candidates.first().score - config.nameMargin
        val weightSum = config.nameWeight + config.collectorWeight
        val ranked = pool.values.map { printing ->
            val collectorAgreement = when {
                printing.id == onlyFit -> 1.0
                printing.id == named?.id -> if (namedIsContradicted) config.partialAgreement else 1.0
                collector?.setCode != null && printing.setCode == collector.setCode -> config.partialAgreement
                collector?.setCode == null && collector?.collectorNumber != null &&
                    printing.collectorNumber == collector.collectorNumber -> config.partialAgreement
                else -> 0.0
            }
            val score = (config.nameWeight * (nameScores[printing.oracleId] ?: 0.0) + config.collectorWeight * collectorAgreement) / weightSum
            ScanCandidate(printing, score)
        }.sortedWith(RANKING)

        val candidates = withEveryCard(ranked)
        val confidence = candidates.first().score
        return ScanReading(candidates, confidence, collector?.language, autoAccept = confidence >= config.autoAcceptThreshold)
    }

    /**
     * When the name was read exactly: the card's one printing, or its one printing in the set that was read. Null
     * when several fit, or when the card isn't in the set that was read (then the clues contradict each other).
     *
     * The number can't confirm a printing here. With the set, a number that named one of these printings is already
     * the collector line's printing; without the set it proves nothing, because much-reprinted cards have printings
     * a digit apart. It can only speak against: a number that is another printing's of the same card means the set
     * was misread (a sibling set, such as one Commander year for another), so nothing fits.
     */
    private fun onlyPrintingThatFits(name: NameClue?, collector: CollectorClue?, printingsByCard: Map<OracleId, List<Printing>>): PrintingId? {
        val candidates = name?.candidates.orEmpty()
        val top = candidates.firstOrNull() ?: return null
        if (top.score < config.exactName) return null
        if (candidates.size > 1 && candidates[1].score > top.score - config.nameMargin) return null

        val printings = printingsByCard[top.oracleId].orEmpty()
        val fitting = collector?.setCode?.let { set -> printings.filter { it.setCode == set } } ?: printings
        val only = fitting.singleOrNull() ?: return null
        val numberIsAnotherPrintings = collector?.collectorNumber?.let { number ->
            only.collectorNumber != number && printings.any { it.collectorNumber == number }
        } ?: false
        return if (numberIsAnotherPrintings) null else only.id
    }

    /**
     * The best [Config.maxCandidates], still best first. When that would leave out a card that scores nearly as well
     * as the top one, that card's best printing takes the place of the lowest printing of a card listed more than
     * once: "Wrong card" (spec §5.8) should offer the other cards it could be, not five printings of one.
     */
    private fun withEveryCard(ranked: List<ScanCandidate>): List<ScanCandidate> {
        val picked = ranked.take(config.maxCandidates).toMutableList()
        val worthOffering = ranked.first().score * config.otherCardShare
        for (candidate in ranked.distinctBy { it.printing.oracleId }) {
            if (candidate.score < worthOffering) break
            if (picked.any { it.printing.oracleId == candidate.printing.oracleId }) continue
            val replaced = picked.indexOfLast { listed -> picked.count { it.printing.oracleId == listed.printing.oracleId } > 1 }
            if (replaced < 0) break
            picked[replaced] = candidate
        }
        return picked.sortedWith(RANKING)
    }

    private companion object {
        /**
         * By score; between equal scores, the default of spec §5.6: real cards before Art Series, non-promo before
         * promo, the most recent release first.
         */
        val RANKING: Comparator<ScanCandidate> =
            compareByDescending<ScanCandidate> { it.score }
                .thenBy { it.printing.isArtSeries }
                .thenBy { it.printing.isPromo }
                .thenByDescending { it.printing.releasedAt }
                .thenBy { it.printing.setCode.value }
                .thenBy { it.printing.collectorNumber }
                .thenBy { it.printing.id.value }
    }
}
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ResolverTest*' --tests '*BurstReadingsTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 31 tests (26 and 5). `everyFixtureResolvesAsItSays` runs all 26 fixtures and lists any that fail by description.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/recognition
git commit -m "Resolve clues into ranked printings"
```

---

### Task 8: The scan session and its tray

The model behind the film roll of §5.8: every card scanned in a session, what state it is in, and everything the tray can do to it.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanTray.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanSession.kt`
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/scan/ScanSessionTest.kt`

**Interfaces:**
- Consumes:
  - Task 6: `ScanReading`, `ScanIntent`, `OffListChoice`, `CommitScan` (with its `claimed` parameter), `Printing.defaultFinish()`.
  - M1a: `CollectionLedger.current()`, `CollectionLedger.undo(batchId)`, `EditCopy`, `CatalogStore.printing(id)`, `Printing.requireFinish`, `IdGenerator`.
- Produces:
  - `suspend fun CollectionLedger.wasUndone(batchId: BatchId): Boolean`
  - `value class TrayItemId(value: String)`
  - `enum class TrayStatus { NEEDS_REVIEW, NOT_ON_LIST, ADDED, MOVED, ADDED_AS_NEW, ALREADY_THERE }` with `val isCommitted: Boolean`
  - `data class TrayItem(id, status, reading: ScanReading, photo: String?, printing: Printing?, finish: Finish?, language: Language?, copyId: CopyId? = null, containerId: ContainerId? = null, batchIds: List<BatchId> = emptyList(), error: String? = null)`
  - `data class ScanSessionState(items: List<TrayItem> = emptyList(), offListChoice: OffListChoice?)` with `val asksAboutOffListCards: Boolean`
  - `class StartScanSession(ledger: CollectionLedger, catalog: CatalogStore, commitScan: CommitScan, editCopy: EditCopy, ids: IdGenerator)` with `suspend operator fun invoke(target: ContainerId, intent: ScanIntent): ScanSession`
  - `class ScanSession` (built only by `StartScanSession`): `val target`, `val intent`, `val state: StateFlow<ScanSessionState>`, and
    - `suspend fun add(reading: ScanReading, photo: String? = null): TrayItem`
    - `suspend fun choose(itemId: TrayItemId, printing: Printing): TrayItem`
    - `suspend fun setFinish(itemId: TrayItemId, finish: Finish): TrayItem`
    - `suspend fun edit(itemId: TrayItemId, change: (Copy) -> Copy): TrayItem`
    - `suspend fun answerOffList(choice: OffListChoice)`
    - `suspend fun undo(itemId: TrayItemId)`, `suspend fun undoLast(count: Int): Int`, `suspend fun discard(itemId: TrayItemId)`, `suspend fun forget(itemId: TrayItemId)`

**Rules these encode:**
- **Commit model (§5.8):** a reading with `autoAccept` is committed at once, with no confirmation. Anything else waits as `NEEDS_REVIEW` and nothing is written until the user chooses a printing.
- **The tray is newest first,** and an item keeps its place when it is resolved or corrected.
- **`add` never throws for a failed commit.** The item needs review and carries the reason; choosing a card tries again (§11.1). The user's own actions (`choose`, `setFinish`, `edit`, `undo`) do throw `CollectionError`, for the screen to show.
- **Every item remembers its batches.** Undoing an item undoes them newest first and takes it out of the tray. If a later change elsewhere blocks one, the item stays and lists exactly the batches that still stand.
- **A batch already undone elsewhere** (History, the app's Undo snackbar) is skipped, not undone twice, and when the copy itself has been removed since, none of the item's batches is undone: the item can still be cleared from the tray or committed afresh.
- **`forget` takes any item out of the tray and leaves the collection alone.** It is the way out for a card that was moved or edited from another screen, which the tray can no longer undo.
- **`choose` on a committed item:** another printing of the same card, on a copy this session created, is an edit that keeps the copy and its details; a finish the new printing doesn't have falls back to its default. Anything else is undone and committed again.
- **"Already logged" shows the copy it found,** which may be another printing or language than the card that was scanned. When such an item is corrected to another card, the found copy's finish and language aren't carried over.
- **Each copy stands for one item.** The session tells `CommitScan` which copies its other items already account for.
- **A session can be picked up again.** A new session on the same deck moves the copies still to come; it never takes a copy the deck already holds for the card being scanned.
- **Cards not on the list are asked about once** (§6.5). Until the answer, they wait as `NOT_ON_LIST`; the answer commits them oldest first and holds for the rest of the session. A session on a deck with no missing entries never asks.
- **Starting a session checks the target:** it must exist, and "Already logged" needs a deck.
- **Actions run one at a time,** so scans arriving together can't interleave.
- **The photo is a reference string** the platform understands; the domain only carries it (§7.9).

- [ ] **Step 1: Write the failing test**

Create `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/scan/ScanSessionTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanSessionTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOld = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL), releasedAt = "2020-01-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.FOIL, Finish.ETCHED))
    private val catalog = FakeCatalogStore(printings = listOf(sol, solOld, bolt))
    private val start = StartScanSession(ledger, catalog, CommitScan(ledger, clock, ids), EditCopy(ledger), SequentialIds("item"))

    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, home = binder.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    private fun sure(printing: Printing, language: Language? = null) =
        ScanReading(listOf(ScanCandidate(printing, 1.0)), confidence = 1.0, language = language, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { index, printing -> ScanCandidate(printing, 0.4 - index * 0.01) }, confidence = 0.4, language = null, autoAccept = false)

    private suspend fun copies() = ledger.current().copies

    // --- Scanning ----------------------------------------------------------------------------------------------

    @Test
    fun aSureReadingIsCommittedAtOnce() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol), photo = "content://photo/1")

        assertEquals(TrayStatus.ADDED, item.status)
        assertEquals(sol, item.printing)
        assertEquals(Finish.NONFOIL, item.finish)
        assertEquals(Language.ENGLISH, item.language)
        assertEquals("content://photo/1", item.photo)
        assertEquals(ContainerId.UNSORTED, item.containerId)
        assertEquals(1, item.batchIds.size)
        assertEquals(sol.id, copies().getValue(item.copyId!!).printingId)
        assertEquals(listOf(item), session.state.value.items)
    }

    @Test
    fun anUnsureReadingWaitsForReviewAndNothingIsWritten() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(unsure(sol, solOld))

        assertEquals(TrayStatus.NEEDS_REVIEW, item.status)
        assertEquals(sol, item.printing)
        assertNull(item.copyId)
        assertTrue(copies().isEmpty())
        assertEquals(0, store.commits)
    }

    @Test
    fun anUnreadableCaptureStillBecomesATrayItem() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(ScanReading.UNREADABLE, photo = "content://photo/1")

        assertEquals(TrayStatus.NEEDS_REVIEW, item.status)
        assertNull(item.printing)
        assertNull(item.finish)
        assertEquals("content://photo/1", item.photo)
    }

    @Test
    fun theTrayIsNewestFirst() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val first = session.add(sure(sol))
        val second = session.add(unsure(bolt))
        val third = session.add(sure(bolt))

        assertEquals(listOf(third.id, second.id, first.id), session.state.value.items.map { it.id })
    }

    @Test
    fun theLanguageReadOffTheCardGoesOnTheCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol, language = Language("ja")))

        assertEquals(Language("ja"), item.language)
        assertEquals(Language("ja"), copies().getValue(item.copyId!!).language)
    }

    @Test
    fun aCommitThatFailsLeavesTheCardForReviewAndScanningGoesOn() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        store.failNextCommit = IllegalStateException("disk full")

        val failed = session.add(sure(sol))
        val next = session.add(sure(bolt))

        assertEquals(TrayStatus.NEEDS_REVIEW, failed.status)
        assertEquals("disk full", failed.error)
        assertEquals(sol, failed.printing)
        assertEquals(TrayStatus.ADDED, next.status)

        // Choosing the card tries again.
        val retried = session.choose(failed.id, sol)
        assertEquals(TrayStatus.ADDED, retried.status)
        assertNull(retried.error)
    }

    @Test
    fun scansArrivingTogetherAreAllCommitted() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        List(20) { async { session.add(sure(sol)) } }.awaitAll()

        assertEquals(20, session.state.value.items.size)
        assertEquals(20, copies().size)
        assertEquals(20, session.state.value.items.map { it.id }.distinct().size)
    }

    // --- Starting ----------------------------------------------------------------------------------------------

    @Test
    fun aSessionNeedsATargetThatExists() = runTest {
        assertFailsWith<CollectionError.NotFound> { start(ContainerId("folder-9"), ScanIntent.NEW_CARDS) }
    }

    @Test
    fun alreadyLoggedNeedsADeck() = runTest {
        seed(ContainerCreated(binder))

        assertFailsWith<CollectionError.InvalidOperation> { start(binder.id, ScanIntent.ALREADY_LOGGED) }
        assertFailsWith<CollectionError.InvalidOperation> { start(ContainerId.UNSORTED, ScanIntent.ALREADY_LOGGED) }
    }

    // --- Resolving and correcting ------------------------------------------------------------------------------

    @Test
    fun choosingACardResolvesAnItemThatNeededReview() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol, solOld))

        val resolved = session.choose(item.id, solOld)

        assertEquals(TrayStatus.ADDED, resolved.status)
        assertEquals(solOld, resolved.printing)
        assertEquals(solOld.id, copies().values.single().printingId)
        assertEquals(listOf(resolved), session.state.value.items)
    }

    @Test
    fun theFinishPickedBeforeResolvingIsUsed() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol))

        session.setFinish(item.id, Finish.FOIL)
        val resolved = session.choose(item.id, sol)

        assertEquals(Finish.FOIL, copies().getValue(resolved.copyId!!).finish)
    }

    @Test
    fun aFinishTheChosenPrintingDoesntHaveFallsBackToItsDefault() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(unsure(sol, bolt))

        val resolved = session.choose(item.id, bolt)

        // The guess was nonfoil Sol Ring; this Lightning Bolt only comes in foil and etched.
        assertEquals(Finish.FOIL, resolved.finish)
    }

    @Test
    fun anotherPrintingOfTheSameCardIsAnEditThatKeepsTheCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        session.setFinish(item.id, Finish.FOIL)
        session.edit(item.id) { it.copy(condition = Condition.LP, notes = "signed at GP") }

        val changed = session.choose(item.id, solOld)

        val copy = copies().values.single()
        assertEquals(item.copyId, copy.id)
        assertEquals(solOld.id, copy.printingId)
        // Foil doesn't exist for the older printing, so the finish falls back; the other details stay.
        assertEquals(Finish.NONFOIL, copy.finish)
        assertEquals(Condition.LP, copy.condition)
        assertEquals("signed at GP", copy.notes)
        assertEquals(4, changed.batchIds.size)
        assertEquals(TrayStatus.ADDED, changed.status)
    }

    @Test
    fun aWrongCardIsUndoneAndCommittedAgainAsTheRightOne() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val corrected = session.choose(item.id, bolt)

        val copy = copies().values.single()
        assertEquals(bolt.id, copy.printingId)
        assertEquals(bolt.oracleId, copy.oracleId)
        assertEquals(Finish.FOIL, copy.finish)
        assertEquals(item.id, corrected.id)
        assertEquals(1, corrected.batchIds.size)
        assertEquals(listOf("Scan Lightning Bolt", "Undo: Scan Sol Ring", "Scan Sol Ring"), ledger.history().map { it.label })
    }

    @Test
    fun choosingThePrintingAnItemAlreadyHasChangesNothing() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        assertEquals(item, session.choose(item.id, sol))
        assertEquals(1, store.commits)
    }

    @Test
    fun theFinishChipEditsTheCommittedCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val foil = session.setFinish(item.id, Finish.FOIL)

        assertEquals(Finish.FOIL, foil.finish)
        assertEquals(Finish.FOIL, copies().getValue(item.copyId!!).finish)
        assertEquals(2, foil.batchIds.size)
        assertFailsWith<CollectionError.InvalidFinish> { session.setFinish(item.id, Finish.ETCHED) }
    }

    @Test
    fun moreOptionsEditTheCommittedCopy() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))

        val edited = session.edit(item.id) { it.copy(language = Language("de"), flags = setOf(CopyFlag.SIGNED)) }

        assertEquals(Language("de"), edited.language)
        assertEquals(setOf(CopyFlag.SIGNED), copies().getValue(item.copyId!!).flags)
    }

    @Test
    fun moreOptionsAndTheFinishNeedACardFirst() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val unreadable = session.add(ScanReading.UNREADABLE)
        val unresolved = session.add(unsure(sol))

        assertFailsWith<CollectionError.InvalidOperation> { session.setFinish(unreadable.id, Finish.FOIL) }
        assertFailsWith<CollectionError.InvalidOperation> { session.edit(unresolved.id) { it.copy(notes = "x") } }
    }

    @Test
    fun anItemThatIsGoneIsReported() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)

        assertFailsWith<CollectionError.NotFound> { session.choose(TrayItemId("item-99"), sol) }
    }

    // --- Undo and discard --------------------------------------------------------------------------------------

    @Test
    fun undoingAnItemTakesTheCardOutWithAllItsEdits() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val kept = session.add(sure(bolt))
        val item = session.add(sure(sol))
        session.setFinish(item.id, Finish.FOIL)

        session.undo(item.id)

        assertEquals(listOf(kept.id), session.state.value.items.map { it.id })
        assertEquals(listOf(kept.copyId), copies().keys.toList())
    }

    @Test
    fun undoLastTakesTheNewestCommittedCardsAndSkipsThoseNeedingReview() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val first = session.add(sure(sol))
        session.add(sure(bolt))
        val review = session.add(unsure(sol))
        session.add(sure(sol))

        val undone = session.undoLast(2)

        assertEquals(2, undone)
        assertEquals(listOf(review.id, first.id), session.state.value.items.map { it.id })
        assertEquals(1, copies().size)
        assertEquals(1, session.undoLast(5))
        assertEquals(0, session.undoLast(1))
    }

    @Test
    fun anUndoBlockedByALaterChangeKeepsTheItem() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        // The user moved the card from another screen in the meantime.
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)

        assertFailsWith<CollectionError.UndoConflict> { session.undo(item.id) }

        assertEquals(listOf(item), session.state.value.items)
        assertEquals(1, copies().size)
    }

    @Test
    fun aCorrectionBlockedPartWayKeepsExactlyTheBatchesThatStand() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)
        val edited = session.setFinish(item.id, Finish.FOIL)

        // The finish edit can be undone; the scan itself can't, because the card has moved since.
        assertFailsWith<CollectionError.UndoConflict> { session.choose(item.id, bolt) }

        val now = session.state.value.items.single()
        assertEquals(edited.batchIds.take(1), now.batchIds)
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(Finish.NONFOIL, copies().getValue(item.copyId!!).finish)
    }

    @Test
    fun aCardUndoneFromAnotherScreenCanStillBeClearedOrCorrected() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val cleared = session.add(sure(sol))
        val corrected = session.add(sure(sol))
        // The user undid both scans from History.
        ledger.undo(cleared.batchIds.single())
        ledger.undo(corrected.batchIds.single())
        assertTrue(copies().isEmpty())

        session.undo(cleared.id)
        val now = session.choose(corrected.id, bolt)

        assertEquals(listOf(corrected.id), session.state.value.items.map { it.id })
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(bolt.id, copies().values.single().printingId)
    }

    @Test
    fun aCardRemovedFromAnotherScreenCanStillBeClearedOrCorrected() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val cleared = session.add(sure(sol))
        val corrected = session.add(sure(sol))
        RemoveCopies(ledger, ids)(listOf(cleared.copyId!!, corrected.copyId!!))

        session.undo(cleared.id)
        val now = session.choose(corrected.id, bolt)

        assertEquals(listOf(corrected.id), session.state.value.items.map { it.id })
        assertEquals(TrayStatus.ADDED, now.status)
        assertEquals(bolt.id, copies().values.single().printingId)
    }

    @Test
    fun anItemTheTrayCanNoLongerUndoCanBeForgotten() = runTest {
        seed(ContainerCreated(binder))
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val item = session.add(sure(sol))
        MoveCopies(ledger, ids)(listOf(item.copyId!!), binder.id)
        assertFailsWith<CollectionError.UndoConflict> { session.undo(item.id) }

        session.forget(item.id)

        assertTrue(session.state.value.items.isEmpty())
        assertEquals(binder.id, copies().getValue(item.copyId!!).containerId)
    }

    @Test
    fun discardingDropsAnItemThatWasNeverCommitted() = runTest {
        val session = start(ContainerId.UNSORTED, ScanIntent.NEW_CARDS)
        val review = session.add(unsure(sol))
        val committed = session.add(sure(sol))

        session.discard(review.id)

        assertEquals(listOf(committed.id), session.state.value.items.map { it.id })
        assertFailsWith<CollectionError.InvalidOperation> { session.discard(committed.id) }
        // And the other way round: a card that was never committed has nothing to undo.
        val anotherReview = session.add(unsure(sol))
        assertFailsWith<CollectionError.InvalidOperation> { session.undo(anotherReview.id) }
    }

    // --- Decks -------------------------------------------------------------------------------------------------

    @Test
    fun aDeckWithoutAListTakesEveryCardWithoutAsking() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck))
        val session = start(deck.id, ScanIntent.NEW_CARDS)

        val item = session.add(sure(sol))

        assertEquals(TrayStatus.ADDED, item.status)
        assertEquals(deck.id, item.containerId)
        assertFalse(session.state.value.asksAboutOffListCards)
        assertEquals(OffListChoice.ADD_TO_MAIN, session.state.value.offListChoice)
    }

    @Test
    fun aDeckWithAListAsksOnceAboutCardsThatAreNotOnIt() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)

        val onList = session.add(sure(sol))
        val offList = session.add(sure(bolt))
        val alsoOffList = session.add(sure(sol)) // the list wants one Sol Ring, and it has it now

        assertEquals(TrayStatus.ADDED, onList.status)
        assertEquals(TrayStatus.NOT_ON_LIST, offList.status)
        assertEquals(TrayStatus.NOT_ON_LIST, alsoOffList.status)
        assertTrue(session.state.value.asksAboutOffListCards)
        assertEquals(1, copies().size)

        session.answerOffList(OffListChoice.SEND_HOME)

        val items = session.state.value.items
        assertFalse(session.state.value.asksAboutOffListCards)
        assertEquals(listOf(TrayStatus.ADDED, TrayStatus.ADDED, TrayStatus.ADDED), items.map { it.status })
        assertEquals(listOf(binder.id, binder.id, deck.id), items.map { it.containerId })
        // Committed oldest first, so the history reads in scan order.
        assertEquals(listOf("Scan Sol Ring", "Scan Lightning Bolt"), ledger.history().take(2).map { it.label })

        // The answer holds for the rest of the session.
        assertEquals(binder.id, session.add(sure(bolt)).containerId)
    }

    @Test
    fun cardsNotOnTheListCanJoinTheMainZoneInstead() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        session.add(sure(bolt))

        session.answerOffList(OffListChoice.ADD_TO_MAIN)

        assertEquals(deck.id, session.state.value.items.single().containerId)
        assertEquals(2, ledger.current().slotsOf(deck.id).size)
    }

    @Test
    fun aCardWaitingForTheAnswerCanBeCorrectedOrDiscarded() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        val session = start(deck.id, ScanIntent.NEW_CARDS)
        val waiting = session.add(sure(bolt))
        val other = session.add(sure(bolt))

        // It was a Sol Ring after all, which is on the list.
        val corrected = session.choose(waiting.id, sol)
        session.discard(other.id)

        assertEquals(TrayStatus.ADDED, corrected.status)
        assertEquals(deck.id, corrected.containerId)
        assertFalse(session.state.value.asksAboutOffListCards)
    }

    @Test
    fun alreadyLoggedMovesTheCopyAndTheTrayShowsThatCopy() = runTest {
        seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = solOld, containerId = binder.id)))
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)

        val moved = session.add(sure(sol, language = Language("ja")))
        val addedAsNew = session.add(sure(bolt))

        assertEquals(TrayStatus.MOVED, moved.status)
        assertEquals(CopyId("copy-1"), moved.copyId)
        // The copy that was found is the older printing, in English: that is what the tray shows.
        assertEquals(solOld, moved.printing)
        assertEquals(Language.ENGLISH, moved.language)
        assertEquals(TrayStatus.ADDED_AS_NEW, addedAsNew.status)
        assertEquals(2, copies().size)
    }

    @Test
    fun correctingAMovedCardPutsItBackAndMovesTheRightOne() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))

        val corrected = session.choose(item.id, bolt)

        assertEquals(TrayStatus.MOVED, corrected.status)
        assertEquals(CopyId("copy-2"), corrected.copyId)
        assertEquals(binder.id, copies().getValue(CopyId("copy-1")).containerId)
        assertEquals(deck.id, copies().getValue(CopyId("copy-2")).containerId)
    }

    @Test
    fun correctingAMovedCardDoesNotCarryTheMovedCopysFinishAndLanguageOver() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id, finish = Finish.FOIL).copy(language = Language("ja"))),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val item = session.add(sure(sol))
        assertEquals(Language("ja"), item.language)

        // It was a Lightning Bolt, which isn't logged: the new copy takes nothing from the Sol Ring that was moved.
        val corrected = session.choose(item.id, bolt)

        assertEquals(TrayStatus.ADDED_AS_NEW, corrected.status)
        val created = copies().getValue(corrected.copyId!!)
        assertEquals(Language.ENGLISH, created.language)
        assertEquals(bolt.defaultFinish(), created.finish)
        assertEquals(binder.id, copies().getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun aSessionPickedUpAgainMovesTheCopiesStillToCome() = runTest {
        val forest = aPrinting(9, name = "Forest", oracle = 9)
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            *(1..4).map { SlotAdded(aSlot(it, deck.id, forest.oracleId)) }.toTypedArray(),
            *(1..4).map { CopyAdded(aCopy(it, printing = forest, containerId = binder.id)) }.toTypedArray(),
        )
        val first = start(deck.id, ScanIntent.ALREADY_LOGGED)
        first.add(sure(forest))
        first.add(sure(forest))

        // The screen was left, or the app killed: the tray is gone. The two Forests still in the pile are scanned.
        val second = start(deck.id, ScanIntent.ALREADY_LOGGED)
        val rest = listOf(second.add(sure(forest)), second.add(sure(forest)))

        assertEquals(listOf(TrayStatus.MOVED, TrayStatus.MOVED), rest.map { it.status })
        assertEquals(4, ledger.current().copiesIn(deck.id).size)
        assertTrue(ledger.current().slotsOf(deck.id).none { it.isMissing })
        assertEquals(4, copies().size)
    }

    @Test
    fun aDeckWithNoListCanAlsoBePickedUpAgain() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = sol, containerId = binder.id)),
        )
        start(deck.id, ScanIntent.ALREADY_LOGGED).add(sure(sol))

        val item = start(deck.id, ScanIntent.ALREADY_LOGGED).add(sure(sol))

        assertEquals(TrayStatus.MOVED, item.status)
        assertEquals(2, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun twoCardsSentToTheDecksHomeAreTwoDifferentCopies() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        session.answerOffList(OffListChoice.SEND_HOME)

        val items = listOf(session.add(sure(bolt)), session.add(sure(bolt)))

        // The first is the copy already in the binder; the second can't be that copy too.
        assertEquals(listOf(TrayStatus.ALREADY_THERE, TrayStatus.ADDED_AS_NEW), items.map { it.status })
        assertEquals(2, items.map { it.copyId }.distinct().size)
        assertEquals(2, ledger.current().copiesIn(binder.id).size)
    }

    @Test
    fun twoCopiesOfACardInOnePileAreTwoDifferentCopies() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = sol, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)

        val items = listOf(session.add(sure(sol)), session.add(sure(sol)), session.add(sure(sol)))

        assertEquals(listOf(TrayStatus.MOVED, TrayStatus.MOVED, TrayStatus.ADDED_AS_NEW), items.map { it.status })
        assertEquals(3, items.map { it.copyId }.distinct().size)
        assertEquals(3, ledger.current().copiesIn(deck.id).size)
    }

    @Test
    fun aCardAlreadyInPlaceIsListedAndUndoingItOnlyRemovesTheItem() = runTest {
        seed(
            ContainerCreated(binder),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, sol.oracleId)),
            CopyAdded(aCopy(1, printing = bolt, containerId = binder.id)),
        )
        val session = start(deck.id, ScanIntent.ALREADY_LOGGED)
        session.answerOffList(OffListChoice.SEND_HOME)
        val commitsBefore = store.commits

        val item = session.add(sure(bolt))

        assertEquals(TrayStatus.ALREADY_THERE, item.status)
        assertEquals(binder.id, item.containerId)
        assertTrue(item.batchIds.isEmpty())

        session.undo(item.id)

        assertTrue(session.state.value.items.isEmpty())
        assertEquals(commitsBefore, store.commits)
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:domain:jvmTest --tests '*ScanSessionTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'StartScanSession'` (and `TrayStatus`, `TrayItemId`, `wasUndone`).

- [ ] **Step 3: Write the tray model and the session**

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanTray.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import kotlin.jvm.JvmInline

/** One scanned card in a session's tray. */
@JvmInline
value class TrayItemId(val value: String) {
    init { require(value.isNotBlank()) { "Tray item id is blank" } }
}

/** Where a scanned card stands (spec §5.8, §6.4). */
enum class TrayStatus {
    /** Recognition wasn't sure, failed, or the commit failed. Nothing is in the collection until the user picks the card. */
    NEEDS_REVIEW,

    /** Recognized, but the deck's list doesn't have it and the user hasn't said yet what happens to such cards. */
    NOT_ON_LIST,

    /** Resolved: a new copy was created. */
    ADDED,

    /** Resolved by "Already logged": an existing copy was moved, so nothing is counted twice. */
    MOVED,

    /** "Already logged" found no copy to move, so a new one was created. */
    ADDED_AS_NEW,

    /** "Already logged" found the copy already where it belongs; nothing changed. */
    ALREADY_THERE;

    /** True once the card is in the collection where the session put it. */
    val isCommitted: Boolean get() = this != NEEDS_REVIEW && this != NOT_ON_LIST
}

/** One card in the scan tray (spec §5.8). */
data class TrayItem(
    val id: TrayItemId,
    val status: TrayStatus,
    /** What recognition made of the card. Its candidates are what "Wrong card" offers first. */
    val reading: ScanReading,
    /** The platform's reference to the captured photo, kept for the session (spec §7.9). */
    val photo: String?,
    /** The copy's printing once committed; before that, the best guess, or null when there is none. */
    val printing: Printing?,
    val finish: Finish?,
    val language: Language?,
    val copyId: CopyId? = null,
    /** Where the copy is now: the target, or the deck's home for a card that isn't on the list. */
    val containerId: ContainerId? = null,
    /** The batches this item made, oldest first. Undoing the item undoes them newest first. */
    val batchIds: List<BatchId> = emptyList(),
    /** Why the last automatic commit failed. The item then needs review, and choosing a card tries again. */
    val error: String? = null,
)

data class ScanSessionState(
    /** Newest first. */
    val items: List<TrayItem> = emptyList(),
    /** What happens to cards that aren't on the deck's list; null until the user has been asked (spec §6.5). */
    val offListChoice: OffListChoice?,
) {
    /** True while a card waits for the user's answer about cards that aren't on the list. Asked once per session. */
    val asksAboutOffListCards: Boolean get() = offListChoice == null && items.any { it.status == TrayStatus.NOT_ON_LIST }
}
```

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/ScanSession.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.scan

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.requireFinish
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Starts scan sessions (spec §6.4): every session has a target container and an intent. */
class StartScanSession(
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val commitScan: CommitScan,
    private val editCopy: EditCopy,
    private val ids: IdGenerator,
) {
    /**
     * Throws [CollectionError] when [target] doesn't exist or "Already logged" is asked for something other than a
     * deck.
     *
     * A deck that has missing entries when the session starts is being built against a list, so the first scanned
     * card that isn't on it raises the question of spec §6.5. A deck without missing entries has no list to be off:
     * every card joins its main zone.
     */
    suspend operator fun invoke(target: ContainerId, intent: ScanIntent): ScanSession {
        val state = ledger.current()
        val container = state.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
        if (intent == ScanIntent.ALREADY_LOGGED && container !is Container.Deck) {
            throw CollectionError.InvalidOperation("\"Already logged\" scans go into a deck.")
        }
        val hasList = container is Container.Deck && state.slotsOf(target).any { it.isMissing }
        return ScanSession(target, intent, if (hasList) null else OffListChoice.ADD_TO_MAIN, ledger, catalog, commitScan, editCopy, ids)
    }
}

/**
 * One scan session's tray (spec §5.8): the cards scanned so far, newest first, and everything the tray can do to
 * them. A card is committed to the target as soon as it is resolved, with no confirmation step; every commit is a
 * batch in the change log, so any card can be undone.
 *
 * It lives as long as the session. Cards that need review stay in it until the user resolves or discards them.
 * Safe to call from several coroutines: actions run one at a time.
 */
class ScanSession internal constructor(
    val target: ContainerId,
    val intent: ScanIntent,
    initialOffListChoice: OffListChoice?,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val commitScan: CommitScan,
    private val editCopy: EditCopy,
    private val ids: IdGenerator,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(ScanSessionState(offListChoice = initialOffListChoice))
    val state: StateFlow<ScanSessionState> = _state.asStateFlow()

    /**
     * Takes one recognized card. A sure reading is committed at once; anything else waits in the tray as needs
     * review. Never throws for a failed commit: the item then needs review and carries the reason, so scanning
     * goes on (spec §11.1).
     */
    suspend fun add(reading: ScanReading, photo: String? = null): TrayItem = mutex.withLock {
        val guess = reading.best?.printing
        val scanned = TrayItem(
            id = TrayItemId(ids.next()),
            status = TrayStatus.NEEDS_REVIEW,
            reading = reading,
            photo = photo,
            printing = guess,
            finish = guess?.defaultFinish(),
            language = reading.language ?: guess?.language,
        )
        val item = if (reading.autoAccept && guess != null) commitOrKeepForReview(scanned, guess) else scanned
        _state.value = _state.value.copy(items = listOf(item) + _state.value.items)
        item
    }

    /**
     * The user picked [printing] for an item: from the candidates, the printing picker or a name search.
     * - An item that isn't committed yet is committed as that printing.
     * - A committed new copy that is the same card just changes printing, keeping its other details.
     * - Anything else (another card, or a copy "Already logged" moved) is undone and committed again.
     */
    suspend fun choose(itemId: TrayItemId, printing: Printing): TrayItem = mutex.withLock {
        val item = item(itemId)
        val updated = when {
            !item.status.isCommitted -> commit(item, printing)
            item.printing?.id == printing.id -> item
            item.isOwnCopyOf(printing) -> {
                val finish = item.finish?.takeIf { it in printing.finishes } ?: printing.defaultFinish()
                val batch = editCopy(item.copyId!!, printing) { it.copy(printingId = printing.id, finish = finish) }
                item.copy(printing = printing, finish = finish, batchIds = item.batchIds + listOfNotNull(batch?.id))
            }
            else -> {
                val undone = undoBatches(item)
                // A copy "Already logged" found brought its own finish and language; they aren't the new card's.
                val foundCopy = item.status == TrayStatus.MOVED || item.status == TrayStatus.ALREADY_THERE
                commit(if (foundCopy) undone.copy(finish = null, language = item.reading.language) else undone, printing)
            }
        }
        replace(updated)
    }

    /** The finish chip: [finish] must be one the item's printing has (spec §5.8). */
    suspend fun setFinish(itemId: TrayItemId, finish: Finish): TrayItem = mutex.withLock {
        val item = item(itemId)
        val printing = item.printing ?: throw CollectionError.InvalidOperation("Pick the card first.")
        printing.requireFinish(finish)
        val copyId = item.copyId
        val updated = if (copyId == null) {
            item.copy(finish = finish)
        } else {
            val batch = editCopy(copyId, printing) { it.copy(finish = finish) }
            item.copy(finish = finish, batchIds = item.batchIds + listOfNotNull(batch?.id))
        }
        replace(updated)
    }

    /** "More options" on a committed item: condition, language, price paid, date acquired, notes and flags. */
    suspend fun edit(itemId: TrayItemId, change: (Copy) -> Copy): TrayItem = mutex.withLock {
        val item = item(itemId)
        val copyId = item.copyId ?: throw CollectionError.InvalidOperation("Pick the card first.")
        val printing = item.printing ?: throw CollectionError.InvalidOperation("Pick the card first.")
        val batch = editCopy(copyId, printing, change)
        val copy = ledger.current().copies.getValue(copyId)
        replace(item.copy(finish = copy.finish, language = copy.language, batchIds = item.batchIds + listOfNotNull(batch?.id)))
    }

    /**
     * The answer to "this card isn't on the deck's list": it applies to every such card for the rest of the
     * session, starting with the ones that were waiting for it, oldest first.
     */
    suspend fun answerOffList(choice: OffListChoice) = mutex.withLock {
        _state.value = _state.value.copy(offListChoice = choice)
        _state.value.items.filter { it.status == TrayStatus.NOT_ON_LIST }.asReversed().forEach { waiting ->
            replace(commitOrKeepForReview(waiting, waiting.printing!!))
        }
    }

    /** Takes a committed card back out of the collection, and the item out of the tray. */
    suspend fun undo(itemId: TrayItemId) = mutex.withLock { undoAndRemove(item(itemId)) }

    /** "Undo last N" (spec §5.8): the [count] most recently committed cards, newest first. Returns how many were undone. */
    suspend fun undoLast(count: Int): Int = mutex.withLock {
        require(count >= 1) { "count must be at least 1" }
        val newest = _state.value.items.filter { it.status.isCommitted }.take(count)
        newest.forEach { undoAndRemove(it) }
        newest.size
    }

    /**
     * Takes an item out of the tray and leaves the collection as it is. This is the way out for an item the tray can
     * no longer undo, because its card was changed from another screen since.
     */
    suspend fun forget(itemId: TrayItemId) = mutex.withLock { remove(item(itemId)) }

    /** Drops an item that was never committed: a misfire, or a card the user decides not to add. */
    suspend fun discard(itemId: TrayItemId) = mutex.withLock {
        val item = item(itemId)
        if (item.status.isCommitted) throw CollectionError.InvalidOperation("That card is already in the collection. Undo it instead.")
        remove(item)
    }

    private suspend fun undoAndRemove(item: TrayItem) {
        if (!item.status.isCommitted) throw CollectionError.InvalidOperation("That card isn't in the collection yet.")
        undoBatches(item)
        remove(item)
    }

    /**
     * Undoes the item's batches, newest first. The tray keeps up with each one, so if a later change elsewhere
     * blocks one of them ([CollectionError.UndoConflict]), the item still lists exactly the batches that stand.
     * A batch the user already undid elsewhere (History, the Undo snackbar) is simply dropped from the item, and so
     * are all of them when the copy itself has been removed since: there is nothing left to take back.
     */
    private suspend fun undoBatches(item: TrayItem): TrayItem {
        var current = item
        val copyIsGone = item.copyId != null && item.copyId !in ledger.current().copies
        for (batchId in item.batchIds.asReversed()) {
            if (!copyIsGone && !ledger.wasUndone(batchId)) ledger.undo(batchId)
            current = replace(current.copy(batchIds = current.batchIds - batchId))
        }
        return replace(current.copy(status = TrayStatus.NEEDS_REVIEW, copyId = null, containerId = null))
    }

    private suspend fun commitOrKeepForReview(item: TrayItem, printing: Printing): TrayItem = try {
        commit(item, printing)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        item.copy(status = TrayStatus.NEEDS_REVIEW, printing = printing, error = e.message ?: "The card couldn't be saved.")
    }

    private suspend fun commit(item: TrayItem, printing: Printing): TrayItem {
        val finish = item.finish?.takeIf { it in printing.finishes } ?: printing.defaultFinish()
        // A language read off the card or set by the user is kept; one that only came from the earlier guess is not.
        val language = item.language?.takeIf { it != item.printing?.language } ?: printing.language
        val pending = item.copy(printing = printing, finish = finish, language = language, error = null)
        val request = CommitScan.Request(printing, finish, language)
        // Copies the tray's other items stand for can't also be this card ("Already logged").
        val claimed = _state.value.items.filter { it.id != item.id }.mapNotNull { it.copyId }.toSet()
        return when (val outcome = commitScan(target, intent, request, _state.value.offListChoice, claimed)) {
            CommitScan.Outcome.NotOnList -> pending.copy(status = TrayStatus.NOT_ON_LIST)
            is CommitScan.Outcome.AlreadyThere -> pending.showing(outcome.copyId, outcome.containerId, TrayStatus.ALREADY_THERE)
            is CommitScan.Outcome.Committed -> {
                val status = when (outcome.kind) {
                    CommitScan.Kind.CREATED -> TrayStatus.ADDED
                    CommitScan.Kind.MOVED -> TrayStatus.MOVED
                    CommitScan.Kind.ADDED_AS_NEW -> TrayStatus.ADDED_AS_NEW
                }
                pending.showing(outcome.copyId, outcome.containerId, status).copy(batchIds = listOf(outcome.batch.id))
            }
        }
    }

    /** The item as committed. A copy that "Already logged" found may be another printing than the one scanned: the tray shows the copy. */
    private suspend fun TrayItem.showing(copyId: CopyId, containerId: ContainerId, status: TrayStatus): TrayItem {
        val copy = ledger.current().copies.getValue(copyId)
        val shown = if (copy.printingId == printing?.id) printing else catalog.printing(copy.printingId) ?: printing
        return copy(status = status, copyId = copyId, containerId = containerId, printing = shown, finish = copy.finish, language = copy.language)
    }

    /** True when the item is a copy this session created and [printing] is another printing of the same card. */
    private fun TrayItem.isOwnCopyOf(printing: Printing): Boolean =
        (status == TrayStatus.ADDED || status == TrayStatus.ADDED_AS_NEW) && this.printing?.oracleId == printing.oracleId

    private fun item(id: TrayItemId): TrayItem =
        _state.value.items.firstOrNull { it.id == id } ?: throw CollectionError.NotFound("That scanned card")

    private fun replace(item: TrayItem): TrayItem {
        _state.value = _state.value.copy(items = _state.value.items.map { if (it.id == item.id) item else it })
        return item
    }

    private fun remove(item: TrayItem) {
        _state.value = _state.value.copy(items = _state.value.items.filterNot { it.id == item.id })
    }
}
```

The ledger learns to say whether a batch was undone:

```diff
diff --git a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt
--- a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt
+++ b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt
@@ -81,6 +81,9 @@ class CollectionLedger(
 
     suspend fun history(limit: Int = 200): List<BatchSummary> = store.history(limit)
 
+    /** True when a later batch has undone [batchId], from wherever: History, the Undo snackbar or a scan tray. */
+    suspend fun wasUndone(batchId: BatchId): Boolean = store.batch(batchId)?.undoneByBatchId != null
+
     /**
      * Runs [replace], which swaps the stored collection for another one (a restore, spec §9), then reads the store
      * again and publishes what it holds now. No commit or undo runs in between, and it doesn't need the current
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:domain:jvmTest --tests '*ScanSessionTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 39 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

```bash
git add shared/domain
git commit -m "Add the scan session and its tray"
```

---

### Task 9: Localized printings in `collection.db`

The first change to `collection.db`'s schema: a table for what a printing looks like in another language (§5.7), the store over it, and backups that carry it.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/LocalizedPrinting.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/LocalizedFakes.kt`
- Create: `shared/data/src/commonMain/collectionSqldelight/migrations/1.sqm`
- Create: `shared/data/src/commonMain/collectionSqldelight/databases/2.db` (generated)
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlLocalizedPrintingStore.kt`
- Modify: `shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt`
- Modify: `docs/hardening-backlog.md` (remove one entry)
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SchemaOneDatabase.kt` (a test helper)
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/CollectionSchemaMigrationTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlLocalizedPrintingStoreTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt` (two new tests, two changed)

**Interfaces:**
- Consumes (M1a, M1c): `CollectionDatabase`, `CollectionDriverFactory.open(path)`, `SqlCollectionStore`, `SqlBackupArchive`, `JdbcCollectionDriverFactory`, the committed snapshot `collectionSqldelight/databases/1.db`.
- Produces:
  - `data class LocalizedPrinting(printingId: PrintingId, language: Language, details: LocalizedPrinting.Details?, checkedAt: Instant)`
  - `LocalizedPrinting.Details(scryfallId: PrintingId, name: String, thumbnailUrl: String?, imageUrl: String?)`
  - `interface LocalizedPrintingStore { suspend fun all(): List<LocalizedPrinting>; suspend fun put(printing: LocalizedPrinting) }`
  - `interface LocalizedPrintingSource { suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details? }`
  - `class SqlLocalizedPrintingStore(database: CollectionDatabase, io: CoroutineDispatcher) : LocalizedPrintingStore`
  - `CollectionDatabase.Schema.version == 2`
  - Test doubles: `InMemoryLocalizedPrintingStore`, `FakeLocalizedPrintingSource(cards: Map<String, LocalizedPrinting.Details>)` keyed `set/number/language`, with `requests` and `failOn`.
  - Test helper: `writeSchemaOneDatabase(path: Path)`.

**Rules these encode:**
- **One row per catalog printing and language.** `details` is null when Scryfall had no such card when it was last asked.
- **Schema 2 is schema 1 plus one table.** The migration only creates it, so nothing that exists is touched. A database made by an M1 build opens with everything in it.
- **A row that can't be read is skipped,** not fatal: it is cache, and the next sync fetches it again.
- **A restore replaces localized printings too.** A backup from schema 1 has none, so none are left over from the collection it replaces.
- **A backup's manifest now says schema 2.** A schema-1 backup is migrated when it is opened for a restore; a schema-3 one is still refused.
- **The snapshot `1.db` carries no version number,** but the app's driver stamped 1 on every database it created. The test helper sets it, so the driver migrates instead of trying to create tables that exist.

- [ ] **Step 1: Write the failing tests**

Create `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SchemaOneDatabase.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.testing.testUuid
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** The committed snapshot of schema 1: what `collection.db` looked like before the first migration. */
private val SCHEMA_ONE_SNAPSHOT = "src/commonMain/collectionSqldelight/databases/1.db".toPath()

/**
 * Writes a schema-1 `collection.db` to [path], as an M1 build of the app left it: a folder "Binder" (`folder-1`)
 * holding one copy (`copy-1`) of printing 1, and a Scryfall migration checkpoint.
 */
fun writeSchemaOneDatabase(path: Path) {
    FileSystem.SYSTEM.copy(SCHEMA_ONE_SNAPSHOT, path)
    // Opened without a schema, so nothing is created or migrated here.
    JdbcSqliteDriver("jdbc:sqlite:$path").use { driver ->
        // The snapshot carries no version; the app's driver stamped 1 on every database it created.
        driver.execute(null, "PRAGMA user_version = 1", 0)
        driver.execute(null, "INSERT INTO container VALUES ('folder-1', 'FOLDER', 'Binder', NULL, NULL, NULL, '2026-11-01T10:00:00Z')", 0)
        driver.execute(
            null,
            "INSERT INTO card_copy VALUES ('copy-1', '${testUuid(1)}', '${testUuid(100_001)}', 'NONFOIL', 'NM', 'de', 'folder-1', NULL, " +
                "NULL, NULL, NULL, '', '', '2026-11-02T10:00:00Z')",
            0,
        )
        driver.execute(null, "INSERT INTO collection_meta VALUES ('scryfall_migration_last_id', 'migration-7')", 0)
    }
}
```

Create `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/CollectionSchemaMigrationTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.QueryResult
import dev.edulpn.cardscanner.data.catalog.newTempDirectory
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Every schema change to `collection.db` must open the databases older builds left behind, with the data intact. */
class CollectionSchemaMigrationTest {
    private val path = newTempDirectory() / "collection.db"

    @Test
    fun aSchemaOneDatabaseOpensWithItsDataAndGainsLocalizedPrintings() = runTest {
        writeSchemaOneDatabase(path)

        val driver = JdbcCollectionDriverFactory().open(path)
        try {
            val database = CollectionDatabase(driver)
            val state = SqlCollectionStore(database, Dispatchers.Unconfined).load()
            state.checkInvariants()
            assertEquals("Binder", state.containers.getValue(ContainerId("folder-1")).name)
            val copy = state.copies.getValue(CopyId("copy-1"))
            assertEquals(aPrinting(1).id, copy.printingId)
            assertEquals(Language("de"), copy.language)
            assertEquals("migration-7", SqlMigrationCheckpoint(database, Dispatchers.Unconfined).lastAppliedId())

            val localized = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
            assertEquals(emptyList(), localized.all())
            val unavailable = LocalizedPrinting(copy.printingId, Language("de"), details = null, checkedAt = Instant.parse("2026-12-01T00:00:00Z"))
            localized.put(unavailable)
            assertEquals(listOf(unavailable), localized.all())

            val version = driver.executeQuery(null, "PRAGMA user_version", { cursor -> QueryResult.Value(cursor.next().value.let { cursor.getLong(0) }) }, 0).value
            assertEquals(CollectionDatabase.Schema.version, version)
        } finally {
            driver.close()
        }
    }

    @Test
    fun openingItASecondTimeChangesNothing() = runTest {
        writeSchemaOneDatabase(path)
        JdbcCollectionDriverFactory().open(path).close()

        val driver = JdbcCollectionDriverFactory().open(path)
        try {
            val state = SqlCollectionStore(CollectionDatabase(driver), Dispatchers.Unconfined).load()
            assertEquals(setOf(CopyId("copy-1")), state.copies.keys)
        } finally {
            driver.close()
        }
    }
}
```

Create `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlLocalizedPrintingStoreTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Localized_printing
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlLocalizedPrintingStoreTest {
    private val database = inMemoryCollectionDatabase()
    private val store = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
    private val checkedAt = Instant.parse("2026-12-01T08:30:00Z")

    private val german = LocalizedPrinting(
        printingId = aPrinting(1).id,
        language = Language("de"),
        details = LocalizedPrinting.Details(
            scryfallId = PrintingId(testUuid(9_001)),
            name = "Llanowarelfen",
            thumbnailUrl = "https://cards.scryfall.io/small/front/a/b/de.jpg",
            imageUrl = "https://cards.scryfall.io/normal/front/a/b/de.jpg",
        ),
        checkedAt = checkedAt,
    )

    @Test
    fun aNewCollectionHasNone() = runTest {
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun readsBackWhatWasSaved() = runTest {
        val japanese = german.copy(language = Language("ja"), details = german.details!!.copy(name = "ラノワールのエルフ", thumbnailUrl = null, imageUrl = null))
        val unavailable = LocalizedPrinting(aPrinting(2).id, Language("ko"), details = null, checkedAt = checkedAt)

        store.put(german)
        store.put(japanese)
        store.put(unavailable)

        assertEquals(setOf(german, japanese, unavailable), SqlLocalizedPrintingStore(database, Dispatchers.Unconfined).all().toSet())
    }

    @Test
    fun savingAgainReplacesTheSamePrintingAndLanguage() = runTest {
        store.put(LocalizedPrinting(german.printingId, german.language, details = null, checkedAt = checkedAt))

        val later = german.copy(checkedAt = Instant.parse("2026-12-09T08:30:00Z"))
        store.put(later)

        assertEquals(listOf(later), store.all())
    }

    @Test
    fun aRowThatCannotBeReadIsSkippedNotFatal() = runTest {
        store.put(german)
        database.collectionQueries.putLocalizedPrinting(Localized_printing("not-an-id", "de", null, null, null, null, checkedAt.toString()))
        database.collectionQueries.putLocalizedPrinting(Localized_printing(aPrinting(3).id.value, "de", null, null, null, null, "not a time"))

        assertEquals(listOf(german), store.all())
    }
}
```

In `SqlBackupArchiveTest.kt`, the manifest now says schema 2, "newer" is schema 3, and two tests are new:

```diff
diff --git a/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt b/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt
--- a/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt
+++ b/shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt
@@ -6,8 +6,13 @@ import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
 import dev.edulpn.cardscanner.data.catalog.newTempDirectory
 import dev.edulpn.cardscanner.data.collection.JdbcCollectionDriverFactory
 import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
+import dev.edulpn.cardscanner.data.collection.SqlLocalizedPrintingStore
 import dev.edulpn.cardscanner.data.collection.SqlMigrationCheckpoint
 import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
+import dev.edulpn.cardscanner.data.collection.writeSchemaOneDatabase
+import dev.edulpn.cardscanner.domain.catalog.Language
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
+import dev.edulpn.cardscanner.domain.catalog.PrintingId
 import dev.edulpn.cardscanner.domain.backup.BackupError
 import dev.edulpn.cardscanner.domain.backup.BackupNames
 import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
@@ -16,6 +21,7 @@ import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
 import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
 import dev.edulpn.cardscanner.domain.collection.CollectionLedger
 import dev.edulpn.cardscanner.domain.collection.ContainerId
+import dev.edulpn.cardscanner.domain.collection.CopyId
 import dev.edulpn.cardscanner.domain.collection.FormatId
 import dev.edulpn.cardscanner.testing.FakeClock
 import dev.edulpn.cardscanner.testing.SequentialIds
@@ -24,6 +30,7 @@ import dev.edulpn.cardscanner.testing.aDeck
 import dev.edulpn.cardscanner.testing.aFolder
 import dev.edulpn.cardscanner.testing.aPrinting
 import dev.edulpn.cardscanner.testing.aSlot
+import dev.edulpn.cardscanner.testing.testUuid
 import kotlinx.coroutines.Dispatchers
 import kotlinx.coroutines.test.runTest
 import okio.FileSystem
@@ -50,6 +57,7 @@ class SqlBackupArchiveTest {
     private val clock = FakeClock()
     private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
     private val checkpoint = SqlMigrationCheckpoint(database, Dispatchers.Unconfined)
+    private val localized = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
     private val archive = SqlBackupArchive(
         driver, database, JdbcCollectionDriverFactory(), FileSystem.SYSTEM, directory, appVersion = "0.1.0-test", io = Dispatchers.Unconfined,
     )
@@ -105,7 +113,7 @@ class SqlBackupArchiveTest {
             assertTrue(entries.all { it.method == ZipEntry.STORED })
             val manifest = zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
             assertTrue("\"formatVersion\": 1" in manifest, manifest)
-            assertTrue("\"schemaVersion\": 1" in manifest, manifest)
+            assertTrue("\"schemaVersion\": 2" in manifest, manifest)
             assertTrue("\"appVersion\": \"0.1.0-test\"" in manifest, manifest)
             assertTrue("\"createdAt\": \"2026-11-30T02:15:00Z\"" in manifest, manifest)
             val databaseBytes = zip.getInputStream(zip.getEntry("collection.db")).readBytes()
@@ -210,13 +218,66 @@ class SqlBackupArchiveTest {
         seed()
         archive.create(name, at)
 
-        rewriteManifest { it.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2") }
+        rewriteManifest { it.replace("\"schemaVersion\": 2", "\"schemaVersion\": 3") }
         assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }
 
-        rewriteManifest { it.replace("\"schemaVersion\": 2", "\"schemaVersion\": 1").replace("\"formatVersion\": 1", "\"formatVersion\": 2") }
+        rewriteManifest { it.replace("\"schemaVersion\": 3", "\"schemaVersion\": 2").replace("\"formatVersion\": 1", "\"formatVersion\": 2") }
         assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }
     }
 
+    @Test
+    fun localizedPrintingsTravelWithTheBackup() = runTest {
+        seed()
+        val german = LocalizedPrinting(
+            sol.id, Language("de"), LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Sonnenring", null, "https://cards.scryfall.io/normal/de.jpg"), at,
+        )
+        localized.put(german)
+        archive.create(name, at)
+        // Fetched after the backup was made: a restore takes the collection back to before it.
+        localized.put(german.copy(language = Language("ja"), details = null))
+
+        ledger.reloadAfter { archive.restore(archive.open(name)) }
+
+        assertEquals(listOf(german), localized.all())
+    }
+
+    @Test
+    fun aBackupFromSchemaOneIsMigratedAndRestored() = runTest {
+        seed()
+        localized.put(LocalizedPrinting(sol.id, Language("de"), details = null, checkedAt = at))
+        val old = File((directory / "old.db").toString())
+        FileSystem.SYSTEM.createDirectories(directory)
+        writeSchemaOneDatabase(directory / "old.db")
+        val bytes = old.readBytes()
+        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
+        val manifest = """{"formatVersion": 1, "schemaVersion": 1, "appVersion": "0.1.0", "createdAt": "2026-11-20T10:00:00Z",
+            "counts": {"copies": 1, "containers": 2, "slots": 0, "batches": 0}, "sha256": "$sha256"}"""
+        ZipOutputStream(javaFile().outputStream()).use { out ->
+            out.putNextEntry(ZipEntry("manifest.json"))
+            out.write(manifest.encodeToByteArray())
+            out.closeEntry()
+            out.putNextEntry(ZipEntry("collection.db"))
+            out.write(bytes)
+            out.closeEntry()
+        }
+        old.delete()
+
+        val staged = archive.open(name)
+        assertEquals(1, staged.info.schemaVersion)
+        ledger.reloadAfter { archive.restore(staged) }
+
+        val state = ledger.current()
+        assertEquals("Binder", state.containers.getValue(ContainerId("folder-1")).name)
+        assertEquals(Language("de"), state.copies.getValue(CopyId("copy-1")).language)
+        assertEquals("migration-7", checkpoint.lastAppliedId())
+        // The old backup has no localized printings, so none are left over from the collection it replaced.
+        assertEquals(emptyList(), localized.all())
+        assertEquals(listOf(name), filesLeft())
+        // And the restored collection takes new changes.
+        ledger.commit("Add later") { listOf(CopyAdded(aCopy(3))) }
+        assertEquals(2, ledger.current().copies.size)
+    }
+
     @Test
     fun aCompressedZipWithExtraManifestFieldsStillOpens() = runTest {
         seed()
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:data:jvmTest --tests '*CollectionSchemaMigrationTest*' --tests '*SqlLocalizedPrintingStoreTest*' --tests '*SqlBackupArchiveTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'LocalizedPrinting'` (and `SqlLocalizedPrintingStore`, `Localized_printing`).

- [ ] **Step 3: Add the domain types and the test doubles**

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/LocalizedPrinting.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.catalog

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * A printing in a language the catalog doesn't carry (spec §5.7). The catalog holds English printings, so a copy
 * of a German card points at the English printing and records its own language; this is what Scryfall says that
 * printing looks like in German. It is stored with the collection, so it survives catalog refreshes and backups.
 */
data class LocalizedPrinting(
    /** The catalog printing the copies point at. */
    val printingId: PrintingId,
    val language: Language,
    /** Null when Scryfall had no card for this printing in this language at [checkedAt]. */
    val details: Details?,
    val checkedAt: Instant,
) {
    data class Details(
        /** Scryfall's own id for the card in this language. */
        val scryfallId: PrintingId,
        /** The name as printed on the card. */
        val name: String,
        val thumbnailUrl: String?,
        val imageUrl: String?,
    )
}

/** Localized printings kept in `collection.db`. */
interface LocalizedPrintingStore {
    suspend fun all(): List<LocalizedPrinting>

    /** Saves [printing], replacing what was stored for the same printing and language. */
    suspend fun put(printing: LocalizedPrinting)
}

/** Where localized printings come from: Scryfall's `/cards/:set/:number/:lang`, one call per card (spec §5.7). */
interface LocalizedPrintingSource {
    /** Null when Scryfall has no such card in [language]. Throws when Scryfall can't be reached. */
    suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details?
}
```

Create `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/LocalizedFakes.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode

class InMemoryLocalizedPrintingStore : LocalizedPrintingStore {
    private val stored = LinkedHashMap<Pair<PrintingId, Language>, LocalizedPrinting>()

    override suspend fun all(): List<LocalizedPrinting> = stored.values.toList()

    override suspend fun put(printing: LocalizedPrinting) {
        stored[printing.printingId to printing.language] = printing
    }
}

/** Answers from [cards], keyed `set/number/language` such as `dom/168/de`. A key that is missing is a card Scryfall doesn't have. */
class FakeLocalizedPrintingSource(
    var cards: Map<String, LocalizedPrinting.Details> = emptyMap(),
) : LocalizedPrintingSource {
    val requests = mutableListOf<String>()

    /** When set, the request with this key throws it, like a connection that drops. */
    var failOn: Pair<String, Exception>? = null

    override suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details? {
        val key = "${setCode.value}/${collectorNumber.value}/${language.code}"
        requests += key
        failOn?.let { (failingKey, error) -> if (failingKey == key) throw error }
        return cards[key]
    }
}
```

- [ ] **Step 4: Add the table, its queries and the migration**

```diff
diff --git a/shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq b/shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq
--- a/shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq
+++ b/shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq
@@ -63,6 +63,19 @@ CREATE TABLE collection_meta (
   meta_value TEXT NOT NULL
 );
 
+-- Printings in languages the catalog doesn't carry (spec §5.7), keyed by the catalog printing a copy points at.
+-- scryfall_id is NULL when Scryfall had no card for that language at checked_at. Added by migrations/1.sqm.
+CREATE TABLE localized_printing (
+  printing_id TEXT NOT NULL,
+  lang TEXT NOT NULL,
+  scryfall_id TEXT,
+  name TEXT,
+  image_small TEXT,
+  image_normal TEXT,
+  checked_at TEXT NOT NULL,
+  PRIMARY KEY (printing_id, lang)
+);
+
 INSERT INTO container(id, kind, name, parent_id, format, home_id, created_at)
 VALUES ('unsorted', 'UNSORTED', 'Unsorted', NULL, NULL, NULL, '1970-01-01T00:00:00Z');
 
@@ -182,3 +195,14 @@ DELETE FROM batch_event;
 
 deleteAllMeta:
 DELETE FROM collection_meta;
+
+-- Localized printings (spec §5.7).
+
+allLocalizedPrintings:
+SELECT * FROM localized_printing ORDER BY printing_id, lang;
+
+putLocalizedPrinting:
+INSERT OR REPLACE INTO localized_printing VALUES ?;
+
+deleteAllLocalizedPrintings:
+DELETE FROM localized_printing;
```

Create `shared/data/src/commonMain/collectionSqldelight/migrations/1.sqm`:

```sql
-- Schema 2: printings in languages the catalog doesn't carry (spec §5.7).
CREATE TABLE localized_printing (
  printing_id TEXT NOT NULL,
  lang TEXT NOT NULL,
  scryfall_id TEXT,
  name TEXT,
  image_small TEXT,
  image_normal TEXT,
  checked_at TEXT NOT NULL,
  PRIMARY KEY (printing_id, lang)
);
```

- [ ] **Step 5: Generate the schema-2 snapshot and verify the migration**

Run these as two separate Gradle invocations. The snapshot is written into the SQLDelight source folder, and Gradle refuses to run the two tasks together.

Run: `./gradlew :shared:data:generateCommonMainCollectionDatabaseSchema --console=plain`
Expected: BUILD SUCCESSFUL, and `shared/data/src/commonMain/collectionSqldelight/databases/2.db` exists.

Run: `./gradlew :shared:data:verifyCommonMainCollectionDatabaseMigration --console=plain`
Expected: BUILD SUCCESSFUL. It applies `1.sqm` to `1.db` and compares the result with `Collection.sq`.

(With a cherry-picked commit, `2.db` is already there; run only the verification.)

- [ ] **Step 6: Write the store, and make a restore copy the table**

Create `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlLocalizedPrintingStore.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.data.collection.db.Localized_printing
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Localized printings in `collection.db` (spec §5.7). */
class SqlLocalizedPrintingStore(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : LocalizedPrintingStore {

    /** A row this version can't read (a bad id, say) is skipped: it is fetched again rather than failing every read. */
    override suspend fun all(): List<LocalizedPrinting> = withContext(io) {
        database.collectionQueries.allLocalizedPrintings().executeAsList().mapNotNull { row ->
            try {
                row.toDomain()
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override suspend fun put(printing: LocalizedPrinting) {
        withContext(io) {
            database.collectionQueries.putLocalizedPrinting(
                Localized_printing(
                    printing_id = printing.printingId.value,
                    lang = printing.language.code,
                    scryfall_id = printing.details?.scryfallId?.value,
                    name = printing.details?.name,
                    image_small = printing.details?.thumbnailUrl,
                    image_normal = printing.details?.imageUrl,
                    checked_at = printing.checkedAt.toString(),
                ),
            )
        }
    }

    private fun Localized_printing.toDomain(): LocalizedPrinting {
        val scryfallId = scryfall_id
        val printedName = name
        return LocalizedPrinting(
            printingId = PrintingId(printing_id),
            language = Language(lang),
            details = if (scryfallId != null && printedName != null) {
                LocalizedPrinting.Details(PrintingId(scryfallId), printedName, image_small, image_normal)
            } else {
                null
            },
            checkedAt = Instant.parse(checked_at),
        )
    }
}
```

```diff
diff --git a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt
--- a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt
+++ b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt
@@ -113,6 +113,7 @@ class SqlBackupArchive(
                 to.deleteAllCopies()
                 to.deleteAllContainers()
                 to.deleteAllMeta()
+                to.deleteAllLocalizedPrintings()
                 from.allContainers().executeAsList().forEach { to.insertContainer(it) }
                 from.allCopies().executeAsList().forEach { to.insertCopy(it) }
                 from.allSlots().executeAsList().forEach { to.insertSlot(it) }
@@ -123,6 +124,8 @@ class SqlBackupArchive(
                 }
                 // The Scryfall migration checkpoint travels with the data it describes.
                 from.allMeta().executeAsList().forEach { to.putMeta(it.meta_key, it.meta_value) }
+                // Localized printings belong to the copies in the backup. A backup from before they existed has none.
+                from.allLocalizedPrintings().executeAsList().forEach { to.putLocalizedPrinting(it) }
             }
         }
     }
```

- [ ] **Step 7: Run the tests to see them pass**

Run: `./gradlew :shared:data:jvmTest --tests '*CollectionSchemaMigrationTest*' --tests '*SqlLocalizedPrintingStoreTest*' --tests '*SqlBackupArchiveTest*' --console=plain`
Expected: BUILD SUCCESSFUL, with the 2 migration tests, the 4 store tests, and `localizedPrintingsTravelWithTheBackup` and `aBackupFromSchemaOneIsMigratedAndRestored` among them.

- [ ] **Step 8: Run every unit test, close the backlog entry and commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL.

In `docs/hardening-backlog.md`, delete the entry that starts "**Restoring an older schema is untested until a second schema exists.**"

```bash
git add shared/domain shared/data shared/testing docs/hardening-backlog.md
git commit -m "Store localized printings in collection.db (schema 2)"
```

---

### Task 10: Fetching localized printings during sync

The Scryfall lookup, the use case that finds which printings are still pending and fetches them, and its place at the end of the card-data sync.

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallLocalizedPrintingSource.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/ResolveLocalizedPrintings.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt`
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallLocalizedPrintingSourceTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/ResolveLocalizedPrintingsTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt` (three new tests, new wiring)
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt` (new wiring only)

**Interfaces:**
- Consumes:
  - Task 1: `aPrinting(…, language = …)`.
  - Task 9: `LocalizedPrinting`, `LocalizedPrintingStore`, `LocalizedPrintingSource`, `SqlLocalizedPrintingStore`, `InMemoryLocalizedPrintingStore`, `FakeLocalizedPrintingSource`.
  - M0, M1c: `ScryfallClient` (its private `getJson`), `ScryfallLane.CARD_LOOKUP`, `ScryfallException.Http`, `ImageUrisDto`, `SyncCardData`, `CollectionLedger.current()`, `CatalogStore.printings(ids)`.
- Produces:
  - `suspend fun ScryfallClient.localizedCard(setCode: String, collectorNumber: String, language: String): LocalizedCardDto?`
  - `data class LocalizedCardDto(id, lang, name, printedName: String?, imageUris: ImageUrisDto?, cardFaces: List<LocalizedFaceDto>?)`
  - `class ScryfallLocalizedPrintingSource(client: ScryfallClient) : LocalizedPrintingSource`
  - `class ResolveLocalizedPrintings(ledger: CollectionLedger, catalog: CatalogStore, store: LocalizedPrintingStore, source: LocalizedPrintingSource, clock: Clock)` with `suspend operator fun invoke(limit: Int = DEFAULT_LIMIT): Result`
  - `ResolveLocalizedPrintings.Result(fetched: Int, unavailable: Int, remaining: Int)`, `DEFAULT_LIMIT = 50`, `RETRY_UNAVAILABLE_AFTER = 7.days`
  - `SyncCardData(refresh, migrations, catalog, localized: ResolveLocalizedPrintings)`: a fourth constructor parameter.
  - `SyncCardData.LocalizedOutcome`: `Resolved(result)`, `Skipped`, `Failed(error)`; `SyncCardData.Result(catalog, migrations, localized)`.

**Rules these encode:**
- **Pending is derived.** A copy is pending when its language differs from its catalog printing's and no localized printing is stored for the pair. One request covers every copy of the same printing and language.
- **A copy whose printing the catalog lacks is left alone;** "needs attention" (M1b) already covers it.
- **404 means Scryfall doesn't have it.** That is stored, and asked again after 7 days. An answer in another language, or with an id that isn't one, counts the same. Any other failure is thrown, never stored.
- **A request that fails doesn't stop the ones after it,** so one printing Scryfall keeps failing on can't hold up the rest. After three failures in a row the run gives up: then Scryfall itself is unreachable. What was fetched stays stored either way, and the first failure is thrown once the run is over.
- **At most 50 requests a run,** in a stable order, on the one-a-second lookup lane (§7.6).
- **The printed name:** the card's own `printed_name`; for a two-faced card, its faces' printed names joined with ` // `; else the English name.
- **In the sync, localized printings come last,** after the migrations, so a copy the migrations just moved is looked up under its new printing. They are skipped offline and without a catalog. A failure leaves the catalog and migration outcomes standing and makes the scheduled run ask for a retry.
- **A collector number is escaped in the address** (`180★`).

- [ ] **Step 1: Write the failing tests**

Create `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallLocalizedPrintingSourceTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.ScryfallException
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.testing.testUuid
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScryfallLocalizedPrintingSourceTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val requested = mutableListOf<String>()

    private fun TestScope.source(status: HttpStatusCode = HttpStatusCode.OK, body: String): ScryfallLocalizedPrintingSource {
        val engine = MockEngine { request ->
            requested += request.url.toString()
            respond(body, status, jsonHeaders)
        }
        val client = ScryfallClient(scryfallHttpClient(engine, appVersion = "test", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
        return ScryfallLocalizedPrintingSource(client)
    }

    private val dom = SetCode.of("dom")
    private val german = Language("de")

    @Test
    fun readsThePrintedNameAndImagesOfTheCardInThatLanguage() = runTest {
        val source = source(
            body = """
                {"object":"card","id":"${testUuid(9_001)}","lang":"de","name":"Llanowar Elves","printed_name":"Llanowarelfen",
                 "set":"dom","collector_number":"168","oracle_text":"ignored",
                 "image_uris":{"small":"https://cards.scryfall.io/small/de.jpg","normal":"https://cards.scryfall.io/normal/de.jpg"}}
            """.trimIndent(),
        )

        val details = source.fetch(dom, CollectorNumber("168"), german)

        assertEquals(
            LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Llanowarelfen", "https://cards.scryfall.io/small/de.jpg", "https://cards.scryfall.io/normal/de.jpg"),
            details,
        )
        assertEquals(listOf("https://api.scryfall.com/cards/dom/168/de"), requested)
    }

    @Test
    fun aCardScryfallDoesNotHaveInThatLanguageIsNull() = runTest {
        val source = source(HttpStatusCode.NotFound, """{"object":"error","code":"not_found","status":404,"details":"No card found"}""")

        assertNull(source.fetch(dom, CollectorNumber("168"), Language("ko")))
    }

    @Test
    fun otherFailuresAreNotMistakenForAMissingCard() = runTest {
        val source = source(HttpStatusCode.InternalServerError, "oops")

        val error = assertFailsWith<ScryfallException.Http> { source.fetch(dom, CollectorNumber("168"), german) }

        assertEquals(500, error.status)
    }

    @Test
    fun aTwoFacedCardJoinsItsFacesPrintedNamesAndUsesTheFrontImage() = runTest {
        val source = source(
            body = """
                {"id":"${testUuid(9_002)}","lang":"ja","name":"Delver of Secrets // Insectile Aberration",
                 "card_faces":[
                   {"name":"Delver of Secrets","printed_name":"秘密を掘り下げる者","image_uris":{"small":"https://cards.scryfall.io/small/front.jpg","normal":"https://cards.scryfall.io/normal/front.jpg"}},
                   {"name":"Insectile Aberration","printed_name":"昆虫の逸脱者","image_uris":{"small":"https://cards.scryfall.io/small/back.jpg"}}
                 ]}
            """.trimIndent(),
        )

        val details = source.fetch(SetCode.of("isd"), CollectorNumber("51"), Language("ja"))!!

        assertEquals("秘密を掘り下げる者 // 昆虫の逸脱者", details.name)
        assertEquals("https://cards.scryfall.io/normal/front.jpg", details.imageUrl)
    }

    @Test
    fun withoutAPrintedNameTheEnglishNameStands() = runTest {
        val source = source(body = """{"id":"${testUuid(9_003)}","lang":"de","name":"Llanowar Elves"}""")

        val details = source.fetch(dom, CollectorNumber("168"), german)!!

        assertEquals("Llanowar Elves", details.name)
        assertNull(details.imageUrl)
    }

    @Test
    fun anAnswerInAnotherLanguageOrWithABadIdCountsAsMissing() = runTest {
        assertNull(source(body = """{"id":"${testUuid(9_004)}","lang":"en","name":"Llanowar Elves"}""").fetch(dom, CollectorNumber("168"), german))
        assertNull(source(body = """{"id":"not-an-id","lang":"de","name":"Llanowar Elves"}""").fetch(dom, CollectorNumber("168"), german))
    }

    @Test
    fun collectorNumbersWithSymbolsAreEscapedInTheAddress() = runTest {
        val source = source(HttpStatusCode.NotFound, "{}")

        source.fetch(SetCode.of("war"), CollectorNumber("180★"), Language("ja"))

        assertTrue(requested.single().startsWith("https://api.scryfall.com/cards/war/180%E2%98%85/ja"), requested.single())
    }

    @Test
    fun lookupsArePacedAtOneASecond() = runTest {
        val source = source(HttpStatusCode.NotFound, "{}")

        repeat(3) { source.fetch(dom, CollectorNumber("${it + 1}"), german) }

        assertTrue(testScheduler.currentTime >= 2_000, "took ${testScheduler.currentTime} ms")
    }
}
```

Create `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/ResolveLocalizedPrintingsTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings.Result
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCatalogMeta
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime

class ResolveLocalizedPrintingsTest {
    private val elves = aPrinting(1, name = "Llanowar Elves", oracle = 1, setCode = "dom", collectorNumber = "168")
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, setCode = "2x2", collectorNumber = "117")
    private val japaneseOnly = aPrinting(3, name = "Jace", oracle = 3, setCode = "war", collectorNumber = "54★", language = Language("ja"))
    private val german = Language("de")
    private val japanese = Language("ja")

    private val collection = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(collection, clock, SequentialIds("batch"))
    private val catalog = FakeCatalogStore(meta = aCatalogMeta(), printings = listOf(elves, bolt, japaneseOnly))
    private val store = InMemoryLocalizedPrintingStore()
    private val source = FakeLocalizedPrintingSource(
        mapOf(
            "dom/168/de" to details(9_001, "Llanowarelfen"),
            "dom/168/ja" to details(9_002, "ラノワールのエルフ"),
            "2x2/117/de" to details(9_003, "Blitzschlag"),
        ),
    )
    private val resolve = ResolveLocalizedPrintings(ledger, catalog, store, source, clock)

    private fun details(n: Int, name: String) =
        LocalizedPrinting.Details(PrintingId(testUuid(n)), name, "https://cards.scryfall.io/small/$n.jpg", "https://cards.scryfall.io/normal/$n.jpg")

    private suspend fun own(n: Int, printing: Printing, language: Language) {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(n, printing = printing).copy(language = language))) }
    }

    @Test
    fun aCopyInAnotherLanguageThanItsPrintingGetsItsLocalizedPrinting() = runTest {
        own(1, elves, german)

        val result = resolve()

        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), result)
        assertEquals(listOf(LocalizedPrinting(elves.id, german, details(9_001, "Llanowarelfen"), clock.now)), store.all())
    }

    @Test
    fun copiesInTheirPrintingsOwnLanguageNeedNothing() = runTest {
        own(1, elves, Language.ENGLISH)
        own(2, japaneseOnly, japanese)

        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(emptyList(), source.requests)
    }

    @Test
    fun severalCopiesOfOnePrintingAndLanguageAreOneRequest() = runTest {
        own(1, elves, german)
        own(2, elves, german)
        own(3, elves, japanese)
        own(4, bolt, german)

        val result = resolve()

        assertEquals(Result(fetched = 3, unavailable = 0, remaining = 0), result)
        assertEquals(listOf("dom/168/de", "dom/168/ja", "2x2/117/de"), source.requests)
    }

    @Test
    fun whatIsStoredIsNotFetchedAgain() = runTest {
        own(1, elves, german)
        resolve()
        own(2, bolt, german)

        val second = resolve()

        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), second)
        assertEquals(listOf("dom/168/de", "2x2/117/de"), source.requests)
    }

    @Test
    fun aCardScryfallDoesNotHaveIsRememberedAndAskedAboutAgainAfterAWeek() = runTest {
        own(1, bolt, japanese)

        assertEquals(Result(fetched = 0, unavailable = 1, remaining = 0), resolve())
        assertNull(store.all().single().details)

        clock.now += 7.days - 1.hours
        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(1, source.requests.size)

        // By now Scryfall has added the Japanese card.
        source.cards = source.cards + ("2x2/117/ja" to details(9_004, "稲妻"))
        clock.now += 1.hours
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve())
        assertEquals("稲妻", store.all().single().details?.name)
    }

    @Test
    fun aRunStopsAtItsLimitAndTheNextRunCarriesOn() = runTest {
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)

        assertEquals(Result(fetched = 2, unavailable = 0, remaining = 1), resolve(limit = 2))
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve(limit = 2))
        assertEquals(3, store.all().size)
    }

    @Test
    fun aFailurePartWayKeepsWhatWasFetchedAndIsThrown() = runTest {
        own(1, elves, german)
        own(2, bolt, german)
        // Requests go in printing-id order: the elves first, then the bolt.
        source.failOn = "2x2/117/de" to IllegalStateException("connection lost")

        val error = assertFailsWith<IllegalStateException> { resolve() }

        assertEquals("connection lost", error.message)
        assertEquals(listOf(elves.id), store.all().map { it.printingId })

        source.failOn = null
        assertEquals(Result(fetched = 1, unavailable = 0, remaining = 0), resolve())
    }

    @Test
    fun onePrintingThatKeepsFailingDoesNotHoldUpTheOnesAfterIt() = runTest {
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)
        // The first request in the stable order fails on every run.
        source.failOn = "dom/168/de" to IllegalStateException("HTTP 500")

        assertFailsWith<IllegalStateException> { resolve() }

        assertEquals(listOf("dom/168/de", "dom/168/ja", "2x2/117/de"), source.requests)
        assertEquals(setOf(elves.id to japanese, bolt.id to german), store.all().map { it.printingId to it.language }.toSet())
    }

    @Test
    fun aRunGivesUpAfterThreeFailuresInARow() = runTest {
        val unreachable = FakeLocalizedPrintingSource()
        val failing = object : LocalizedPrintingSource {
            override suspend fun fetch(
                setCode: SetCode,
                collectorNumber: CollectorNumber,
                language: Language,
            ): LocalizedPrinting.Details? {
                unreachable.fetch(setCode, collectorNumber, language)
                throw IllegalStateException("no connection")
            }
        }
        own(1, elves, german)
        own(2, elves, japanese)
        own(3, bolt, german)
        own(4, bolt, japanese)

        assertFailsWith<IllegalStateException> { ResolveLocalizedPrintings(ledger, catalog, store, failing, clock)() }

        assertEquals(3, unreachable.requests.size)
        assertEquals(emptyList(), store.all())
    }

    @Test
    fun aCopyWhosePrintingTheCatalogLacksIsLeftAlone() = runTest {
        own(1, aPrinting(77, setCode = "old", collectorNumber = "7"), german)

        assertEquals(Result(0, 0, 0), resolve())
        assertEquals(emptyList(), source.requests)
    }

    @Test
    fun anEmptyCollectionAsksForNothing() = runTest {
        assertEquals(Result(0, 0, 0), resolve())
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsReported() = runTest {
        collection.failLoad = IllegalStateException("damaged")

        assertFailsWith<CollectionError.Unreadable> { resolve() }
    }
}
```

`SyncCardData` gains a constructor parameter, so the two tests that build one change, and three tests are new:

```diff
diff --git a/shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt b/shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt
--- a/shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt
+++ b/shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt
@@ -9,6 +9,9 @@ import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
 import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
 import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
 import dev.edulpn.cardscanner.domain.catalog.InstallProgress
+import dev.edulpn.cardscanner.domain.catalog.Language
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
+import dev.edulpn.cardscanner.domain.catalog.PrintingId
 import dev.edulpn.cardscanner.domain.catalog.Recommendation
 import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
 import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
@@ -18,19 +21,23 @@ import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
 import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
 import dev.edulpn.cardscanner.domain.collection.CollectionLedger
 import dev.edulpn.cardscanner.domain.collection.CopyId
+import dev.edulpn.cardscanner.domain.sync.SyncCardData.LocalizedOutcome
 import dev.edulpn.cardscanner.domain.sync.SyncCardData.MigrationOutcome
 import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
 import dev.edulpn.cardscanner.testing.FakeCatalogStore
 import dev.edulpn.cardscanner.testing.FakeClock
 import dev.edulpn.cardscanner.testing.FakeFreshnessSource
+import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
 import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
 import dev.edulpn.cardscanner.testing.FakeMigrationSource
 import dev.edulpn.cardscanner.testing.FakeNetworkStatus
 import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
+import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
 import dev.edulpn.cardscanner.testing.SequentialIds
 import dev.edulpn.cardscanner.testing.aCatalogMeta
 import dev.edulpn.cardscanner.testing.aCopy
 import dev.edulpn.cardscanner.testing.aPrinting
+import dev.edulpn.cardscanner.testing.testUuid
 import kotlinx.coroutines.CompletableDeferred
 import kotlinx.coroutines.ExperimentalCoroutinesApi
 import kotlinx.coroutines.async
@@ -67,10 +74,16 @@ class SyncCardDataTest {
         override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> = throw IllegalStateException("Scryfall is down")
     }
 
+    private val localizedStore = InMemoryLocalizedPrintingStore()
+    private val localizedSource = FakeLocalizedPrintingSource(
+        mapOf("tst/2/de" to LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Sonnenring", null, null)),
+    )
+
     private fun sync(installer: CatalogInstaller = this.installer, source: CardMigrationSource = this.source) = SyncCardData(
         RefreshCatalog(store, freshness, installer, FakeNetworkStatus(), CatalogFreshnessPolicy(7.days, 7.days)),
         ApplyScryfallMigrations(ledger, source, checkpoint, store),
         store,
+        ResolveLocalizedPrintings(ledger, store, localizedStore, localizedSource, FakeClock()),
     )
 
     @Test
@@ -109,6 +122,44 @@ class SyncCardDataTest {
         assertEquals("Scryfall is down", assertIs<MigrationOutcome.Failed>(result.migrations).error.message)
     }
 
+    @Test
+    fun localizedPrintingsAreFetchedAfterTheMigrationsUnderTheNewPrinting() = runTest {
+        // A German copy of the old printing: the migration moves it to the merged one first.
+        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old).copy(language = Language("de")))) }
+
+        val result = sync().invoke()
+
+        assertEquals(LocalizedOutcome.Resolved(ResolveLocalizedPrintings.Result(fetched = 1, unavailable = 0, remaining = 0)), result.localized)
+        assertEquals(listOf("tst/2/de"), localizedSource.requests)
+        assertEquals("Sonnenring", localizedStore.all().single().details?.name)
+    }
+
+    @Test
+    fun localizedPrintingsAreSkippedOfflineAndWithoutACatalog() = runTest {
+        ledger.commit("seed") { listOf(CopyAdded(aCopy(2, printing = merged).copy(language = Language("de")))) }
+        freshness.manifest = null
+
+        assertEquals(LocalizedOutcome.Skipped, sync().invoke().localized)
+
+        store.meta = installed
+        assertEquals(LocalizedOutcome.Skipped, sync().invoke().localized)
+        assertEquals(emptyList(), localizedSource.requests)
+    }
+
+    @Test
+    fun aLocalizedFailureLeavesTheOtherOutcomesStandingAndAsksForARetry() = runTest {
+        store.meta = installed
+        ledger.commit("seed") { listOf(CopyAdded(aCopy(2, printing = merged).copy(language = Language("de")))) }
+        localizedSource.failOn = "tst/2/de" to IllegalStateException("Scryfall is down")
+
+        val result = sync().invoke()
+
+        assertIs<RefreshOutcome.UpToDate>(result.catalog)
+        assertIs<MigrationOutcome.Applied>(result.migrations)
+        assertEquals("Scryfall is down", assertIs<LocalizedOutcome.Failed>(result.localized).error.message)
+        assertFalse(sync().inBackground())
+    }
+
     @Test
     fun twoRunsAtOnceInstallTheCatalogOnce() = runTest {
         val gate = CompletableDeferred<Unit>()
diff --git a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt
--- a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt
+++ b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt
@@ -12,16 +12,19 @@ import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
 import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
 import dev.edulpn.cardscanner.domain.collection.CardMigration
 import dev.edulpn.cardscanner.domain.collection.CollectionLedger
+import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
 import dev.edulpn.cardscanner.domain.sync.SyncCardData
 import dev.edulpn.cardscanner.features.ui.ViewState
 import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
 import dev.edulpn.cardscanner.testing.FakeCatalogStore
 import dev.edulpn.cardscanner.testing.FakeClock
 import dev.edulpn.cardscanner.testing.FakeFreshnessSource
+import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
 import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
 import dev.edulpn.cardscanner.testing.FakeMigrationSource
 import dev.edulpn.cardscanner.testing.FakeNetworkStatus
 import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
+import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
 import dev.edulpn.cardscanner.testing.SequentialIds
 import dev.edulpn.cardscanner.testing.aCatalogMeta
 import dev.edulpn.cardscanner.testing.aPrinting
@@ -62,10 +65,12 @@ class CatalogViewModelTest {
     private val refresh = RefreshCatalog(store, freshness, installer, network, CatalogFreshnessPolicy(7.days, 7.days))
     private val migrations = FakeMigrationSource()
     private val checkpoint = FakeMigrationCheckpoint()
+    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
     private val sync = SyncCardData(
         refresh,
-        ApplyScryfallMigrations(CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch")), migrations, checkpoint, store),
+        ApplyScryfallMigrations(ledger, migrations, checkpoint, store),
         store,
+        ResolveLocalizedPrintings(ledger, store, InMemoryLocalizedPrintingStore(), FakeLocalizedPrintingSource(), FakeClock()),
     )
 
     @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --tests '*LocalizedPrinting*' --tests '*SyncCardDataTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'ResolveLocalizedPrintings'` (and `ScryfallLocalizedPrintingSource`, `LocalizedOutcome`).

- [ ] **Step 3: Add the Scryfall lookup and the source**

```diff
diff --git a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt
--- a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt
+++ b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt
@@ -7,6 +7,7 @@ import io.ktor.client.request.prepareGet
 import io.ktor.client.statement.bodyAsChannel
 import io.ktor.http.HttpStatusCode
 import io.ktor.http.contentLength
+import io.ktor.http.encodeURLPathPart
 import io.ktor.http.isSuccess
 import io.ktor.utils.io.readAvailable
 import okio.FileSystem
@@ -25,6 +26,19 @@ class ScryfallClient(
     /** One page of Scryfall's card migrations, newest first (spec §7.3 step 5). */
     suspend fun migrations(page: Int = 1): ListDto<MigrationDto> = getJson("/migrations?page=$page", ScryfallLane.GENERAL)
 
+    /**
+     * One card in one language (spec §5.7), or null when Scryfall has none. This is the rate-limited lookup lane:
+     * one request a second.
+     */
+    suspend fun localizedCard(setCode: String, collectorNumber: String, language: String): LocalizedCardDto? {
+        val path = listOf("cards", setCode, collectorNumber, language).joinToString("/", prefix = "/") { it.encodeURLPathPart() }
+        return try {
+            getJson<LocalizedCardDto>(path, ScryfallLane.CARD_LOOKUP)
+        } catch (e: ScryfallException.Http) {
+            if (e.status == HttpStatusCode.NotFound.value) null else throw e
+        }
+    }
+
     /** Streams a `*.scryfall.io` file to [destination]. File hosts have no rate limit, so this skips the limiter. */
     suspend fun download(
         url: String,
diff --git a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt
--- a/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt
+++ b/shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt
@@ -42,3 +42,21 @@ data class MigrationDto(
     @SerialName("new_scryfall_id") val newId: String? = null,
     @SerialName("performed_at") val performedAt: String? = null,
 )
+
+/** The fields of a card object that differ by language: what `/cards/:set/:number/:lang` is asked for (spec §5.7). */
+@Serializable
+data class LocalizedCardDto(
+    val id: String,
+    val lang: String,
+    val name: String,
+    @SerialName("printed_name") val printedName: String? = null,
+    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
+    @SerialName("card_faces") val cardFaces: List<LocalizedFaceDto>? = null,
+)
+
+@Serializable
+data class LocalizedFaceDto(
+    val name: String,
+    @SerialName("printed_name") val printedName: String? = null,
+    @SerialName("image_uris") val imageUris: ImageUrisDto? = null,
+)
```

Create `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallLocalizedPrintingSource.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.LocalizedCardDto
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.catalog.SetCode

/** Scryfall's `/cards/:set/:number/:lang` (spec §5.7). */
class ScryfallLocalizedPrintingSource(private val client: ScryfallClient) : LocalizedPrintingSource {

    override suspend fun fetch(setCode: SetCode, collectorNumber: CollectorNumber, language: Language): LocalizedPrinting.Details? {
        val card = client.localizedCard(setCode.value, collectorNumber.value, language.code) ?: return null
        // Anything but the language asked for, or an id that isn't one, is treated as "Scryfall doesn't have it".
        if (card.lang != language.code) return null
        val id = try {
            PrintingId(card.id)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val images = card.imageUris ?: card.cardFaces?.firstOrNull()?.imageUris
        return LocalizedPrinting.Details(id, card.printedName(), images?.small, images?.normal)
    }

    /** The name as printed: the card's own, else its faces' joined like Scryfall joins English ones, else the English name. */
    private fun LocalizedCardDto.printedName(): String =
        printedName
            ?: cardFaces?.takeIf { faces -> faces.any { it.printedName != null } }?.joinToString(" // ") { it.printedName ?: it.name }
            ?: name
}
```

- [ ] **Step 4: Write the use case and add it to the sync**

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/ResolveLocalizedPrintings.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * Fetches the localized printing of every copy whose language isn't its catalog printing's (spec §5.7).
 *
 * Nothing marks a copy as "pending": a copy is pending when its language differs from its printing's and no
 * localized printing is stored for the pair. So a card scanned offline, a language changed under "More options"
 * and a restored backup are all picked up by the next run, with nothing to keep in step.
 */
class ResolveLocalizedPrintings(
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val store: LocalizedPrintingStore,
    private val source: LocalizedPrintingSource,
    private val clock: Clock,
) {
    data class Result(
        /** Localized printings fetched and stored by this run. */
        val fetched: Int,
        /** Pairs Scryfall has no card for; they are asked about again after [RETRY_UNAVAILABLE_AFTER]. */
        val unavailable: Int,
        /** Pairs left for a later run because of [limit]. */
        val remaining: Int,
    )

    /**
     * Fetches at most [limit] printings, one request a second. A request that fails doesn't stop the ones after it,
     * so one printing Scryfall keeps failing on can't hold up the rest; after [MAX_FAILURES_IN_A_ROW] the run gives
     * up, because then Scryfall itself is unreachable. What was fetched stays stored either way, and the first
     * failure is thrown once the run is over.
     */
    suspend operator fun invoke(limit: Int = DEFAULT_LIMIT): Result {
        val pending = pending()
        val now = clock.now()
        var fetched = 0
        var unavailable = 0
        var firstFailure: Exception? = null
        var failuresInARow = 0
        for ((printing, language) in pending.take(limit)) {
            val details = try {
                source.fetch(printing.setCode, printing.collectorNumber, language)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (firstFailure == null) firstFailure = e
                if (++failuresInARow >= MAX_FAILURES_IN_A_ROW) break
                continue
            }
            failuresInARow = 0
            store.put(LocalizedPrinting(printing.id, language, details, now))
            if (details != null) fetched++ else unavailable++
        }
        firstFailure?.let { throw it }
        return Result(fetched, unavailable, remaining = pending.size - fetched - unavailable)
    }

    /** In a stable order, so every run asks for the same pairs first. */
    private suspend fun pending(): List<Pair<Printing, Language>> {
        val wanted: Set<Pair<PrintingId, Language>> = ledger.current().copies.values.map { it.printingId to it.language }.toSet()
        if (wanted.isEmpty()) return emptyList()
        // A printing the catalog doesn't have can't be looked up by set and number; "needs attention" covers it.
        val printings = catalog.printings(wanted.map { it.first }.toSet())
        val known = store.all().associateBy { it.printingId to it.language }
        val retryBefore = clock.now() - RETRY_UNAVAILABLE_AFTER
        return wanted
            .sortedWith(compareBy({ it.first.value }, { it.second.code }))
            .mapNotNull { (printingId, language) ->
                val printing = printings[printingId] ?: return@mapNotNull null
                if (printing.language == language) return@mapNotNull null
                val stored = known[printingId to language]
                val due = stored == null || (stored.details == null && stored.checkedAt <= retryBefore)
                if (due) printing to language else null
            }
    }

    companion object {
        /** One run's share of the one-request-a-second lane: under a minute, well inside a background job's time. */
        const val DEFAULT_LIMIT = 50

        const val MAX_FAILURES_IN_A_ROW = 3

        /** Scryfall adds a new set's other languages over its first weeks, so "not there" is asked again. */
        val RETRY_UNAVAILABLE_AFTER: Duration = 7.days
    }
}
```

```diff
diff --git a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt
--- a/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt
+++ b/shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt
@@ -10,8 +10,9 @@ import kotlinx.coroutines.sync.Mutex
 import kotlinx.coroutines.sync.withLock
 
 /**
- * One pass over Scryfall's data (spec §7.3): refresh the catalog when it is due, then apply Scryfall's card migrations
- * to the collection (step 5). The app runs it on launch and from "Sync now"; the scheduler runs [inBackground].
+ * One pass over Scryfall's data (spec §7.3): refresh the catalog when it is due, apply Scryfall's card migrations to
+ * the collection (step 5), then fetch the localized printings that are still pending (spec §5.7). The app runs it on
+ * launch and from "Sync now"; the scheduler runs [inBackground].
  *
  * Runs never overlap: a second caller waits for the first, then checks freshness again and usually finds nothing left
  * to do. Without that, the app and the scheduler could both build `catalog_next.db` at once.
@@ -20,6 +21,7 @@ class SyncCardData(
     private val refresh: RefreshCatalog,
     private val migrations: ApplyScryfallMigrations,
     private val catalog: CatalogStore,
+    private val localized: ResolveLocalizedPrintings,
 ) {
     sealed interface MigrationOutcome {
         data class Applied(val result: ApplyScryfallMigrations.Result) : MigrationOutcome
@@ -31,7 +33,17 @@ class SyncCardData(
         data class Failed(val error: Exception) : MigrationOutcome
     }
 
-    data class Result(val catalog: RefreshOutcome, val migrations: MigrationOutcome)
+    sealed interface LocalizedOutcome {
+        data class Resolved(val result: ResolveLocalizedPrintings.Result) : LocalizedOutcome
+
+        /** There is no catalog to look printings up in, or the device is offline. */
+        data object Skipped : LocalizedOutcome
+
+        /** Scryfall couldn't be read or the collection couldn't be opened. What was fetched before that is kept. */
+        data class Failed(val error: Exception) : LocalizedOutcome
+    }
+
+    data class Result(val catalog: RefreshOutcome, val migrations: MigrationOutcome, val localized: LocalizedOutcome)
 
     private val mutex = Mutex()
 
@@ -47,7 +59,8 @@ class SyncCardData(
     ): Result = mutex.withLock {
         val outcome = refresh(force, allowMetered, onProgress)
         onCatalog(outcome)
-        Result(outcome, migrate(outcome))
+        // After the migrations: a copy they moved to another printing is looked up under its new one.
+        Result(outcome, migrate(outcome), localize(outcome))
     }
 
     /**
@@ -57,7 +70,9 @@ class SyncCardData(
     suspend fun inBackground(): Boolean {
         if (catalog.meta() == null) return true
         val result = invoke()
-        return result.catalog !is RefreshOutcome.Failed && result.migrations !is MigrationOutcome.Failed
+        return result.catalog !is RefreshOutcome.Failed &&
+            result.migrations !is MigrationOutcome.Failed &&
+            result.localized !is LocalizedOutcome.Failed
     }
 
     private suspend fun migrate(outcome: RefreshOutcome): MigrationOutcome {
@@ -70,4 +85,15 @@ class SyncCardData(
             MigrationOutcome.Failed(e)
         }
     }
+
+    private suspend fun localize(outcome: RefreshOutcome): LocalizedOutcome {
+        if (outcome is RefreshOutcome.Offline || catalog.meta() == null) return LocalizedOutcome.Skipped
+        return try {
+            LocalizedOutcome.Resolved(localized())
+        } catch (e: CancellationException) {
+            throw e
+        } catch (e: Exception) {
+            LocalizedOutcome.Failed(e)
+        }
+    }
 }
```

- [ ] **Step 5: Give Koin what `SyncCardData` now needs**

```diff
diff --git a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
--- a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
+++ b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
@@ -14,8 +14,10 @@ import dev.edulpn.cardscanner.data.catalog.ScryfallCardMapper
 import dev.edulpn.cardscanner.data.catalog.ScryfallCatalogInstaller
 import dev.edulpn.cardscanner.data.catalog.SqlCatalogStore
 import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
+import dev.edulpn.cardscanner.data.collection.ScryfallLocalizedPrintingSource
 import dev.edulpn.cardscanner.data.collection.ScryfallMigrationSource
 import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
+import dev.edulpn.cardscanner.data.collection.SqlLocalizedPrintingStore
 import dev.edulpn.cardscanner.data.collection.SqlMigrationCheckpoint
 import dev.edulpn.cardscanner.data.collection.UuidIdGenerator
 import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
@@ -34,6 +36,8 @@ import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
 import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
 import dev.edulpn.cardscanner.domain.catalog.CatalogStore
 import dev.edulpn.cardscanner.domain.catalog.FreshnessSource
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingSource
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
 import dev.edulpn.cardscanner.domain.catalog.OracleId
 import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
 import dev.edulpn.cardscanner.domain.collection.AddCopies
@@ -55,6 +59,7 @@ import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
 import dev.edulpn.cardscanner.domain.collection.MoveCopies
 import dev.edulpn.cardscanner.domain.collection.RemoveCopies
 import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
+import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
 import dev.edulpn.cardscanner.domain.sync.SyncCardData
 import dev.edulpn.cardscanner.features.attention.NeedsAttentionViewModel
 import dev.edulpn.cardscanner.features.backup.BackupViewModel
@@ -126,6 +131,7 @@ private val domainModule = module {
     factoryOf(::CreateBackup)
     factoryOf(::RestoreBackup)
     factoryOf(::GetBackupOverview)
+    factoryOf(::ResolveLocalizedPrintings)
 }
 
 private fun dataModule(config: AppConfig) = module {
@@ -158,6 +164,8 @@ private fun dataModule(config: AppConfig) = module {
     single<CollectionStore> { SqlCollectionStore(database = get(), io = get(Qualifiers.Io)) }
     single<CardMigrationSource> { ScryfallMigrationSource(client = get()) }
     single<MigrationCheckpoint> { SqlMigrationCheckpoint(database = get(), io = get(Qualifiers.Io)) }
+    single<LocalizedPrintingStore> { SqlLocalizedPrintingStore(database = get(), io = get(Qualifiers.Io)) }
+    single<LocalizedPrintingSource> { ScryfallLocalizedPrintingSource(client = get()) }
     single<BackupArchive> {
         SqlBackupArchive(
             driver = get(Qualifiers.CollectionDriver),
```

- [ ] **Step 6: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --tests '*LocalizedPrinting*' --tests '*SyncCardDataTest*' --console=plain`
Expected: BUILD SUCCESSFUL: 8 tests in `ScryfallLocalizedPrintingSourceTest`, 12 in `ResolveLocalizedPrintingsTest`, and `localizedPrintingsAreFetchedAfterTheMigrationsUnderTheNewPrinting`, `localizedPrintingsAreSkippedOfflineAndWithoutACatalog` and `aLocalizedFailureLeavesTheOtherOutcomesStandingAndAsksForARetry` in `SyncCardDataTest`.

- [ ] **Step 7: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL, `KoinModulesVerificationTest` and `CatalogViewModelTest` included (520 JVM tests once every earlier task is merged).

```bash
git add shared/domain shared/data shared/features shared/app
git commit -m "Fetch localized printings from Scryfall during the card-data sync"
```

---

### Task 11: Koin wiring and the upgrade flows

The scan use cases join the composition root, the whole build is checked, and the update from an M1 build is run by hand on the emulator.

**Files:**
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`

**Interfaces:**
- Consumes: Task 6's `CommitScan`; Task 8's `StartScanSession`; Task 10's Koin definitions.
- Produces: `factoryOf(::CommitScan)` and `factoryOf(::StartScanSession)` in the domain module.

**Rules these encode:**
- **Only what can be built from the graph is wired now.** `CommitScan` and `StartScanSession` take the ledger, the catalog, the clock and the id generator, which are all there. A `ScanSession` is made by `StartScanSession` with a target and an intent; M2b gives it a Koin scan-session scope (§4.3).
- **The recognition classes aren't wired yet.** The name reader and the collector-line parser are built from the installed catalog and rebuilt after a swap, like the search matcher; M2b adds the class that does that, together with the text reader they need.

- [ ] **Step 1: Add the two definitions**

```diff
diff --git a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
--- a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
+++ b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
@@ -59,6 +59,8 @@ import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
 import dev.edulpn.cardscanner.domain.collection.MoveCopies
 import dev.edulpn.cardscanner.domain.collection.RemoveCopies
 import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
+import dev.edulpn.cardscanner.domain.scan.CommitScan
+import dev.edulpn.cardscanner.domain.scan.StartScanSession
 import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
 import dev.edulpn.cardscanner.domain.sync.SyncCardData
 import dev.edulpn.cardscanner.features.attention.NeedsAttentionViewModel
@@ -132,6 +134,8 @@ private val domainModule = module {
     factoryOf(::RestoreBackup)
     factoryOf(::GetBackupOverview)
     factoryOf(::ResolveLocalizedPrintings)
+    factoryOf(::CommitScan)
+    factoryOf(::StartScanSession)
 }
 
 private fun dataModule(config: AppConfig) = module {
```

- [ ] **Step 2: Build and run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL: 520 JVM tests, 391 iOS simulator tests, `KoinModulesVerificationTest`, the SQLDelight migration check and lint.

- [ ] **Step 3: Commit**

```bash
git add shared/app
git commit -m "Wire CommitScan and StartScanSession into Koin"
```

- [ ] **Step 4: Read the backlog once more**

Check that `docs/hardening-backlog.md` has every `[M2a Task N]` finding the reviews left unfixed, and that the entry Task 9 closes is gone.

- [ ] **Step 5: Manual flows on the emulator (orchestrator, after Wave C merges)**

Use the project's own emulator (`mtg_pixel10pro_api37`), never the owner's work emulator or work device, and pass `-s <serial>` to every `adb` call. Check each flow and note what you saw.

M2a adds no screen, so these flows are about what an update does to a collection that an M1 build made. The emulator may still carry the build this plan was prototyped with, whose database is already schema 2; flow 1 puts an M1 build back first.

**Reading the database.** Force-stop the app first, then list `adb shell run-as dev.edulpn.cardscanner ls databases/`. If a `collection.db-wal` is there, pull it too and keep it beside the pulled `collection.db` under the same name, or `sqlite3` reads a stale file. In what follows, "read the database" means this.

1. **Back to an M1 build.** Build `main` as it was before this branch (`git worktree add ../mtg-wt/m1 dc7d0e6`, copy `local.properties`, `./gradlew :androidApp:assembleDebug` there). Uninstall the app (Android won't open a newer database with an older build), install that APK, start it and let it download card data.
    - Pick an M1 backup: pull the `collection-….mtgbackup` files from `/sdcard/Download/` and check with `unzip -p <file> manifest.json` that the one you use says `"schemaVersion": 1`. The M1 build refuses a schema-2 backup.
    - Settings → Manage backups → **Restore from a file…** and pick it: the home shows its cards.
    - Read the database: `sqlite3 before.db "pragma user_version; select count(*) from card_copy; select count(*) from batch"`. Expected: `1`, then the counts to compare with below.
    - Take Android's own backup of this schema-1 collection, for flow 9: start the app once (a force-stopped app isn't backed up), then `adb shell bmgr enable true`. `adb shell bmgr list transports` marks the current transport with `*`; if none is marked, select one (`adb shell bmgr transport com.google.android.gms/.backup.BackupTransportService`, or `com.android.localtransport/.LocalTransport` as M1c's flows did). Then `adb shell bmgr backupnow dev.edulpn.cardscanner`. Expected: "Package dev.edulpn.cardscanner with result: Success". If Backup Manager isn't available on this image, say so in the report and skip flow 9.
2. **Update in place.** `adb install -r` the new build's APK and start the app. The home shows the same cards, and `adb logcat -d | grep -c "FATAL EXCEPTION"` is 0. Read the database again: `pragma user_version` is `2`, both counts are unchanged, `select count(*) from localized_printing` is `0`, and `pragma integrity_check` says `ok`.
3. **Restore an M1 backup on the new build.** Add a card first (Add cards → search → Add), so the collection differs. Then Settings → Manage backups → Restore from a file… with the same M1 backup. The dialog gives the backup's date and counts. **Restore** brings the collection back without the new card, "Kept before a restore" lists one copy, and More → History lists the restored changes; Undo on one works.
4. **A new backup says schema 2.** **Save a copy to…** in Downloads, pull it and run `unzip -p <file> manifest.json`: `"schemaVersion": 2`. Restoring that file works.
5. **Localized printings.** Force-stop the app. On the host, mark one copy as German and push the database back. (If "Reading the database" found a `-wal` file, pull the database with it and run `sqlite3 german.db "pragma wal_checkpoint(truncate)"` first, so the one file pushed back is complete.)
    ```bash
    adb exec-out run-as dev.edulpn.cardscanner cat databases/collection.db > /tmp/german.db
    sqlite3 /tmp/german.db "update card_copy set language = 'de' where rowid = (select min(rowid) from card_copy)"
    adb push /tmp/german.db /data/local/tmp/german.db && adb shell chmod 644 /data/local/tmp/german.db
    adb shell run-as dev.edulpn.cardscanner cp /data/local/tmp/german.db databases/collection.db
    adb shell run-as dev.edulpn.cardscanner rm -f databases/collection.db-journal databases/collection.db-wal databases/collection.db-shm
    ```
    Start the app, wait about 20 seconds (the launch sync checks the catalog, reads migrations, then fetches), force-stop, and read `select printing_id, lang, name, checked_at from localized_printing`. Expected: one row with the card's German name. Start the app again, wait, and read it again: `checked_at` hasn't changed, because what is stored isn't fetched twice.
6. **A card Scryfall doesn't have.** The same way, set that copy's language to `la` (Latin, which almost no printing has). After a launch there is a second row for the printing with an empty `name`. After another launch its `checked_at` is unchanged. Then put the copy's language back to `en` the same way.
7. **Sync now.** Settings → Sync now finishes with no crash and no `FATAL EXCEPTION`.
8. **The scheduled sync.** Move the emulator's clock 13 hours ahead (`adb shell settings put global auto_time 0`, then `adb shell cmd alarm set-time <epoch ms>`), find the job's id with `adb shell dumpsys jobscheduler | grep -B2 -A12 "dev.edulpn.cardscanner/androidx.work.impl.background.systemjob.SystemJobService"`, and run `adb shell cmd jobscheduler run -f -n androidx.work.systemjobscheduler dev.edulpn.cardscanner <id>`. Logcat shows `Worker result SUCCESS` for `CardDataSyncWorker`. Put the clock back (`set-time $(( $(date +%s) * 1000 ))`, `auto_time 1`).
9. **Android's own backup across the update.** The backup from flow 1 holds a schema-1 `collection.db`. Uninstall the app and install the **new** build; while Backup Manager is on, the install restores that backup by itself. Start the app: after card data has downloaded, the home shows the collection as it was in flow 1. Read the database: `pragma user_version` is `2` and the copy and batch counts are flow 1's. So a phone restored from a backup made before the update opens on the new build. Then, on the new build, `adb shell bmgr backupnow dev.edulpn.cardscanner` again: "Success" (a schema-2 collection backs up too).
10. **Force-stop and reopen.** Everything is as it was.

Fix anything that fails before the PR. Then push `m2a/scan-core` and open the PR (Execution → Stops for the owner).

---

## Done when

- Every task is merged into `m2a/scan-core`, and `./gradlew check :androidApp:assembleDebug` passes. That includes the Koin verification, the SQLDelight migration check and lint.
- The manual flows in Task 11 Step 5 work on the project emulator, or the report says which one couldn't be run and why.
- In code, with tests:
  - text read off a name bar and a collector line resolves to ranked printings, and is accepted without asking only in the two cases the **Decisions** table names;
  - a scan session commits sure cards at once into a folder, a deck or Unsorted, under either intent, keeps unsure ones for review, and can correct, undo or discard any card;
  - the capture trigger, frame-difference energy and the glare score behave as §5.3 and §5.4 describe.
- In the app:
  - a collection made by an M1 build opens after the update with everything in it, and M1 backups still restore;
  - a copy whose language isn't its printing's gets its localized printing on the next sync.
- The PR's CI is green and the PR is merged. `docs/hardening-backlog.md` lists every review finding left unfixed.
- The final report lists every deviation from the plan's code and anything left unverified.

M2 itself (spec §12: "scanning into a deck and into Unsorted works end to end; the §5.9 latency target is met") is done when M2c is.

## Spec coverage (M2a's part of §12 M2)

| Spec | Where |
|---|---|
| §4.2 `CommitScan` as a use case; pure domain and recognition | Tasks 6, 8; every recognition task |
| §5.3 the trigger: states, two thresholds, `settleMs`, manual capture from any state, constructor parameters | Task 3 |
| §5.3 frame-difference energy inside the card area | Task 2 |
| §5.4 glare score per region; text from several frames combined by agreement weighted by confidence; a clue is simply missing when every frame is glared | Tasks 2, 5, 7 |
| §5.5 `NameClue`, `CollectorClue` (set code, number, language, rarity); `ArtClue` as a seam | Tasks 4, 5, 7 |
| §5.6 candidates from every clue, weights per clue type, `autoAcceptThreshold`, top 5, the default order between equal candidates | Task 7 |
| §5.7 language from the collector line; localized printings fetched through the rate limiter and stored in `collection.db`; offline handling | Tasks 4, 6, 9, 10 |
| §5.8 the tray's states, the printing and finish changes, wrong card, more options, commit on resolve, undo and "undo last N", the session inbox | Task 8 (the model; screens are M2b) |
| §6.4 both scan intents; nothing counted twice; the tray says which happened | Tasks 6, 8 |
| §6.5 scan into deck: fill matching slots; cards not on the list asked about once per session | Tasks 6, 8 |
| §7.5 the fuzzy matcher feeds the name clue | Task 5 |
| §7.6 `/cards/:set/:number/:lang` at one request a second | Task 10 |
| §11.1 scanning never blocks on an error | Tasks 7, 8 |
| §11.2 trigger tested with frame-difference sequences; resolver and matcher tested with committed clue fixtures; migrations and backup round-trips tested | Tasks 3, 7, 9 |

**Left for M2b and M2c** (see **Scope**): §4.1 `CameraSource` and `TextReader`, §5.1 scan modes, §5.2 card regions and layout variants, the 180° retry of §5.1, §5.3 feedback on capture, §5.4 focus and the exposure-bracketed burst, §5.8's screens, §5.9's latency target, §7.9 keeping and discarding photos, and §11.2's UI tests for scan → tray → commit.

**Where this plan departs from the spec.** Each is in the backlog under "Spec and code alignment":
- §5.7 "stored against the English printing … with a 'localized details pending' flag": the copy always points at the catalog's printing, online or not, and pending is derived instead of flagged.
- §6.5 "if the deck came from an imported list": the rule is "the deck has missing entries when the session starts".
- §5.6 "scored by how many clues agree with it, using weights per clue type": the weights are there, plus the rule that the only printing fitting an exactly read name counts as collector agreement.

## Backlog

**Entries this plan closes:**
- "Restoring an older schema is untested until a second schema exists." [M1c plan] → Task 9 deletes it.
- "§4.1 `FilePicker` and the backup location." [M1c plan] → closed by the spec §4.4 update in this plan's own PR.

**Gaps this plan knows it leaves.** They are in `docs/hardening-backlog.md`, tagged `[M2a plan]`, from the same PR as this plan:
- The clue fixtures and the trigger's sequences are written by hand, not recorded from real cards.
- The resolver's weights, the trigger's thresholds and the glare limits are untuned defaults.
- A card with several printings and no readable collector line always needs review until M3's art clue; so does a card in a language whose name the matcher can't read.
- The resolver doesn't use the collector line's rarity letter.
- Cards from before 2014 print their number at the bottom centre; nothing reads it yet.
- Needs-review items and their photos don't survive the app being killed.
- "Already logged" ignores language and finish when it picks the copy to move.
- Scanning an "Already logged" pile a second time moves or adds its cards again.
- A scan undone and then redone from History can be cleared from the tray while its card stays in the collection.
- Localized printings are never pruned once no copy needs them.
- A sync now lasts up to about 50 seconds longer while it fetches localized printings, and "Sync now" pressed meanwhile is ignored.
- Cards from The List and Mystery Booster, and stamped promos, print the original set code and number, so they resolve as the original printing.
- `CommitScan` and the scan session aren't in the property-test generator yet.
- A localized printing isn't fetched right after a scan; it waits for the next sync (M2b can call the use case from the scan screen).
- The app-wide Undo snackbar would fire for every scanned card; the scan screen must show the tray's undo instead (M2b).
- The recognition classes aren't in Koin until M2b builds them from the installed catalog.
- No test restores a backup through the Android driver; the JVM driver stands in for it.
