# M2b Camera and Scan Screens Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** A card can be scanned on the phone: the scan screen shows the camera, the shutter takes a picture, ML Kit reads it, M2a's resolver says what the card is, and the card lands in the tray and in the collection. By hand or lying in the stand, into Unsorted, a folder or a deck, under either scan intent.

**Architecture:**
- **The text reader reads the whole picture once.** ML Kit returns every line of text with its box. Which line is the name and which the collector line is decided afterwards, in pure Kotlin (`recognition.regions`), by card templates: bands placed inside the rectangle the card's text covers. So the same recorded lines can be replayed in tests, and no template costs another pass of the text reader.
- **`:shared:platform` holds the camera, the text reader and the capture pipeline.** `CameraSource` and `TextReader` are its interfaces (spec §4.1), implemented over CameraX and ML Kit in `androidMain`. `CardScanner` joins them to M2a's recognition and implements the domain's `CardCapture` port.
- **Screens see only the domain.** `ScanViewModel` takes a `CardCapture` and M2a's `StartScanSession`. The camera's live picture and the camera permission come from the host app through `CameraHost`, the way `FilePicker` does.
- **A Koin scope lives as long as one scan session** (spec §4.3). It holds the capture pipeline, the trigger and the session's photos, and is closed when the scan screen's ViewModel is cleared.
- **Nothing here finds the card's outline or triggers by itself.** The scan screen draws a guide to aim at, and the shutter button or a volume key takes the picture. M2c adds stand calibration, outline detection, the live trigger, bursts and the latency target.

**Tech stack:** as M2a, plus CameraX 1.7.0 (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-compose`), ML Kit Text Recognition 16.0.1 with the bundled Latin model (`com.google.mlkit:text-recognition`), and Compose Multiplatform's `ui-backhandler` 1.12.2.

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §5.6 refer to it.

**Scope:** this is the second of three plans for spec §12 M2.
- **In (M2b):** `:shared:platform`, `CameraSource` over CameraX, `TextReader` over ML Kit (§4.1); card templates and the clue extractor (§5.2, and the 180° case of §5.1); manual capture by the shutter button and the volume keys (§5.3); one autofocus per capture (§5.4); the scan screen, the tray and its sheets (§5.8); entry points with a target and an intent (§6.4); the Koin scan-session scope (§4.3); session photos (§7.9); the printed name and image of non-English cards (§5.7); fixtures recorded from the owner's cards (§11.2); and the resolver and parser changes those recordings and M2a's reviews called for.
- **Out, to M2c (stand automation):** stand calibration (§5.1), the card outline and flattening, the trigger wired to live frames, the exposure-bracketed burst, glare scoring per region, choosing the lens in the stand, haptic and sound feedback, tuned thresholds, and the §5.9 latency target.
- **Out, to M3:** the art clue. Until then a card with several printings and no readable collector line needs review.

## What the hardware said

Measured on the owner's Pixel 10 Pro in the owner's stand on 2026-11-30, under the light the owner scans in. These numbers are why the decisions below are what they are, and M2c starts from them.

| Question | Measured |
|---|---|
| How close does the main lens focus? | 10.5 cm (the camera reports 9.52 dioptres). The ultrawide focuses from 2 cm, the telephoto from 30 cm. One logical back camera covers 0.51× to 30× and switches lens by itself: below 1× it is the ultrawide. |
| How large is a card on the tray floor (14 cm)? | About 53 % of the picture's width at 1×: 24 pixels per millimetre in the 3072 × 4080 still, so the card is about 1,530 × 2,160 pixels. |
| How small can the card be and still be read? | A foil card in a perfect-fit sleeve kept its name and both collector lines down to about 850 pixels on its long side, and lost the collector line at 680. |
| Does a full tray work? | The tray takes 50 double-sleeved cards, which puts the top card about 9.5 cm from the lens. The main lens still gave a sharp, fully read card there, but at 1× the card ran off the picture's right edge. At 0.7× (the ultrawide) the whole card was in the picture and read the same; autofocus there took 2.2 s and reported no lock. |
| Is the lens over the middle of the tray? | No. The stand centres another lens of the camera bar than the main one, so at 1× a card's centre is at 54–64 % of the picture's width, and it moves further out as the pile grows. |
| What does a capture cost? | Autofocus 140–600 ms; the still 95–165 ms; turning and cutting it about 200 ms; ML Kit 330–380 ms for a picture 1,000–1,600 pixels long, 530 ms at 2,000 and 610–690 ms for the whole still. |
| What does ML Kit return for a card? | Lines with boxes, upright, sideways (a split card's names) or upside down, all read correctly. `R 0179` usually comes back as `RO179`. The brush before the artist is `>`, `~` or nothing; a foil's star is `*`. A number and its rarity can be two "lines" side by side. Mana costs come back as `3`, `30`, `3e0`, as a line of their own, or not at all. The copyright year is often a line of its own. |

Fourteen captures of eleven cards are committed as fixtures (Task 4): 2018, 2023, 2025 and 2026 layouts, a 2004 frame, a card from The List, an expedition frame, a foil borderless card, a split card, a full-art basic land, a stamped promo, a card lying upside down with art printed over its name, and one card held by hand. Eight of the eleven cards were accepted without asking, each as the right printing. Three went to review with the right printing offered: The List's card (its old-frame number wasn't read), the basic land (three Plains share its number, and it prints no set) and the promo (its line names no real set). None was accepted as a printing it isn't. The owner had no non-English, adventure or double-faced card at hand.

## Decisions

Each of these was open when the plan was written. The reason is recorded so a reviewer can disagree with it.

| Decision | Choice | Why |
|---|---|---|
| How the text reader is used | **Once per capture, on the whole cut-out picture.** Templates then pick lines by where they are. | §5.2 describes cutting regions out and reading each. One ML Kit pass costs 330–530 ms whatever it reads, so reading each region of each template would cost seconds. Lines with boxes also make the fixtures of §11.2 exact: the test replays what ML Kit returned. |
| Where the card is, until M2c finds its outline | **Wherever its text is.** Template regions are measured inside the rectangle all the text in the picture covers, not inside the picture. | A card's text runs from its name to its collector line, so that rectangle is the card's printed area. In the stand the card lies up to a quarter of the picture off the middle and changes size with the pile; held by hand it is never exactly in the guide. Fixed regions in the picture read the first cards wrong (the collector line fell outside its band); this read all of them. When M2c flattens the card, the same regions apply to the flattened picture. |
| The guide on the scan screen | **Something to aim at, 55 % of the picture's width, at 1× zoom.** The picture is cut to its middle 82 % × 85 %, not to the guide. | At 1× a card fills that guide about 13 cm from the lens, inside the main lens's focus range, and it is the size of a card on the tray floor. A guide the card had to fill at 1× would ask for 10 cm, where the lens no longer focuses. |
| Zoom | **Pinch on the viewfinder**, from the camera's minimum (0.51×) to 4×; the app remembers it while it runs. | A full tray needs less than 1× (see the measurements), and that is the user's only way to get it before M2c picks the zoom itself. |
| Which camera | **The default back camera**, which is the logical camera on the Pixel. | It focuses at every tray height on its main lens and reaches the ultrawide by zooming out. Choosing the lens that sits over the tray's middle is stand calibration: M2c. |
| Stills or preview frames | **Full-resolution stills** (`ImageCapture`, "minimize latency"), one per capture. | A preview frame gives about 9 pixels per millimetre at the tray floor, under what the collector line needs. A still costs 95–165 ms. The exposure-bracketed burst is M2c's. |
| The picture's size for the text reader | The cut-out is scaled so its longer side is **2,000 pixels**. | A card on the tray floor is then about 1,240 pixels long, comfortably above the 850 where a foil's collector line stopped reading. Larger only costs time. |
| Focus | One autofocus on the middle of the cut-out before each still. A focus that fails doesn't stop the capture. | §5.4. The distance changes with every card dropped on the pile. The picture is taken anyway: an unsharp card becomes a needs-review item, not a blocked scan (§11.1). |
| A set code read without its number (backlog, `[M2a plan review]`) | **It confirms nothing.** Only a set and number that together name a printing can choose between a card's printings. "The only printing that fits" now means the card was printed once. | One misread character turns a set code into its sibling (`C13` into `C18`), and much-reprinted cards sit in many sibling sets. The recordings gave no case where the set was read and the number wasn't, so the rule costs nothing measured, and it closes the route through the artist's credit too (`RAVEN` read as `RAV` + `EN`). A number without its set already confirmed nothing. |
| Set codes and languages in lower case | Not read: a word counts as a set code or a language only when the text reader saw no lower-case letter in it. | They are printed in capitals. Rules text that strays into the collector line's band holds "it", "de" and "All"; none of those is Italian, German or Alliances. |
| A short name one letter from another card's (backlog, `[M2a Task 7]`) | A name alone accepts a card only when no other card's name is one edit away, and the whole name index is asked. | "Blight" misread as "Flight" is an exact name of the wrong card. The margin between name scores can't see that for short names; counting edits between the two names can. Asking only the matcher's best few wasn't enough: ten names begin with "Vex", all rank above "Hex", and the plan review got Vex accepted with Hex's number in the picture. |
| Which end of the card is up (§5.1) | Decided by what stands at a card's bottom: the collector line with its set code, an old frame's `51/306`, the copyright line, an old frame's "Illus." credit. Never by how well a line fits a card's name. With none of them read, both ways are tried and the name can't be accepted alone. | The first version kept whichever way gave the surer clues. The plan review changed one line of a recorded card's text box into a card's name, as a flavour text's attribution is, and the card was accepted upside down as that card. The copyright line alone isn't enough to go by: it was legible in 3 of the 14 recordings. |
| Two cards' text in one picture | The extractor checks what a single card can't show. A card prints its name, its language line, its number with the rarity and its copyright line once each, and has a bottom at one end only, at most three rows deep, with at most its set row under the copyright line and nothing at its bottom standing left of all its text: any of these broken accepts nothing (`crowded`). And its text runs from its name to its bottom line, with the art in between and only the mana cost beside the name: otherwise the name isn't accepted alone (`placed`). | By hand over cards spread on a desk, or over a binder page, a neighbour's text is in the cut-out, and until M2c finds the card's outline nothing knows where the card ends. A test plants a second card's name, bottom edge and collector rows above, below and beside every recording. **What text alone can't promise:** these checks catch a second card by what it adds that one card can't show. A neighbour whose visible text fits inside what one card looks like is not caught: for example a strip of another printing of the same card whose rows land in the card's own collector band without duplicating a line, or a neighbour's name bar where the card's own name wasn't read. Three review rounds each found such a placement just outside the previous guard, and the sweep test now holds the ones found; more exist. So M2b's promise is for one card in the picture, which is what the stand shows; the owner confirmed this limit on 2026-11-30. By hand over other cards, a wrong printing can still be accepted in rare placements; the tray shows what was added, and M2c's outline, which knows where the card ends, is what closes it (backlog). |
| A card and its Art Series twin, or a token's | When the collector line names one of them, the other isn't a rival reading of the name. Cards that share a name also count once among the name's three candidates. | Both go by the same name, so the name can't pick one out and M2a's rule sent every such card with a misread name to review. The recorded card had art printed over its name; its collector line read cleanly and names the real card. |
| The resolver's weights and threshold (backlog, `[M2a plan]`) | **Unchanged**: 0.4 name, 0.6 collector, accept at 0.85. | Every recorded card that should be accepted scored 0.90 or more, and nothing that shouldn't scored above 0.70. Eleven captures can't justify moving a number; M3's corpus of 300 photos can. |
| Burst voting that drops a number two frames missed (backlog, `[M2a Task 7]`) | Left for M2c. | M2b takes one frame per capture, so nothing votes. M2c brings the bursts to measure it with. |
| Rarity glued to the number, the copyright year, the old frame's number, a mana cost read as a word (backlog, `[M2a Task 4]`, `[M2a Task 5]`, `[M2a plan]`) | Fixed in the parser and the name reader, each with the recorded text as its test. | They are what ML Kit really returned. |
| Where the camera and the text reader's interfaces live | `:shared:platform`, with `CardScanner`. `:shared:features` doesn't depend on it: the screen takes the domain's `CardCapture`. | §4.1 and §4.4 put the interfaces in `platform/`; §4.2 keeps screens on the domain. `CardScanner` needs both platform interfaces and recognition, and `:shared:platform` is the one module that may see both. |
| The viewfinder and the camera permission | A `CameraHost` the host app passes to `App`, like `FilePicker`: `hasCameraAccess`, `requestCameraAccess`, `openAppSettings` and a `Viewfinder` composable. | The permission needs the activity. The viewfinder needs CameraX's composable, which must not reach `:shared:features`. The camera is open exactly while the viewfinder is on screen, so it follows the lifecycle and is released in the background. |
| The camera's lifetime | One `CameraXCamera` for the app, opened and closed by the viewfinder. | The device has one back camera, and the host's viewfinder and the session's pipeline must share it. Opening is tied to the screen, not to the session, so nothing can leave it open. |
| The scan-session scope (§4.3) | A named Koin scope created with the scan screen's ViewModel and closed with it. It holds `CardCapture` (the pipeline), `CaptureTrigger` and `ScanPhotos`. **The tray isn't in it**: the ViewModel starts M2a's `ScanSession` itself. | Starting a session is a suspend call that can fail with a message for the screen (a deck that was deleted), which a Koin definition can't show. The ViewModel and the scope live exactly as long as each other, so the tray's lifetime is the scope's. |
| Manual capture and the trigger | `CardScanner.capture` goes through M2a's `CaptureTrigger.onManualCapture` and always reports `onCaptureFinished` in a `finally`. | A second press during a capture takes no second picture, and M2c's live frames can drive the same trigger. M2a's review asked for the `finally`. |
| Volume keys (§5.3) | Handled in the scan screen with Compose key events; both keys scan, once per press however long the key is held, and neither changes the volume while the screen has the focus. | No host code is needed. While a sheet or dialog is open the keys go to it, so nothing scans behind a sheet. A held key repeats its key-down, and without the once-per-press rule a two-second hold committed the same card thirty times (plan review). |
| The app-wide Undo snackbar (backlog, `[M2a plan]`) | Silent while the scan screen is open. | It fires for every committed batch, which would be one snackbar per card. The tray has its own undo. |
| Photos (§7.9) | A JPEG per capture in the app's cache, shown in the tray while the card has no printing to show, and in the card's sheet beside the guess until the card is in the collection. All of a session's photos are deleted when the session's scope closes, and any left by a killed app when the next session starts. | §7.9 keeps a photo "per tray item for the session". Nothing keeps a photo after that yet: needs-review items don't outlive the session either. |
| Leaving with cards still needing review (backlog, `[M2a plan]`) | The screen asks first, for "Done" and for the system's back gesture. Persisting them stays in the backlog. | They are lost with the session. Persisting them needs the photos and candidates on disk and a place to show them outside a session: a feature of its own. |
| A non-English card's printed name (§5.7, backlog `[M2a plan]`) | Fetched right after the scan and shown in the tray with its image; card detail shows it per copy. Lists keep the catalog's names. | The tray is where a wrong language is noticed. Lists group copies by card, and a card's copies can be in several languages. |
| Scanning an "Already logged" pile twice (backlog, `[M2a plan review]`) | Unchanged; stays in the backlog. | Telling a rescan from a continuation needs the deck's list to bound the count. The tray shows "moved" and "added as new" and can undo either. |
| Recording fixtures | Debug builds write every capture's picture and JSON (the lines, and what recognition made of them) to the app's external files folder. The JSON is turned into `RecordedCaptures.kt` by hand or by a script kept outside the repo. Only text and positions are committed. | §11.2: fixtures come from the owner's photos, and the photos themselves are never committed. Release builds record nothing. |
| The prototype branch | Kept as `scratch/m2b-prototype`: one commit per task, in task order, holding exactly this plan's code. | As for M2a: an executor may cherry-pick a task's commit instead of retyping it; see **Execution**. |

**How this plan's code was checked.** Every code block below was built in a throwaway worktree on top of `main` (`7a9599d`) before the plan was written, and the blocks are taken from that branch's commits by a script, so they can't differ from what was built.
- `./gradlew check :androidApp:assembleDebug` passed on the finished branch: 648 JVM tests, 471 iOS simulator tests, the Koin check and lint.
- `./gradlew jvmTest :androidApp:testDebugUnitTest` passed at each of the eleven commits in order (548, 556, 580, 592, 592, 600, 600, 626, 644, 645 and 648 JVM tests).
- The finished build ran on the owner's Pixel 10 Pro in the stand: the first install, the catalog download, and scans of the cards listed above through the real screen, with the tray, the review sheet and the collection checked on the phone. What that didn't cover is Task 12's to check.
- Two main-model reviewers then read the plan and probed the prototype with throwaway tests, one on recognition and one on the pipeline, the screens and the wiring. Their blocking findings were fixed in the prototype, with tests, before this version of the plan was generated:
  - Round 1: an upright card was read as upside down and a flavour text's attribution accepted as its name (now: which end is up is decided by what stands at a card's bottom, Task 3); a neighbouring card's collector line or name bar was accepted (Tasks 2 and 3); the one-letter-neighbour rule only saw the neighbours the matcher happened to return (now: the whole name index is asked, Task 1); a held volume key scanned the same card thirty times in two seconds (now: one scan per press, Task 9).
  - Round 2: a neighbour's text just outside the places round 1's guards looked was still accepted (now: the extractor checks that the text looks like one card from its name to its bottom line, Task 3, and a test plants a second card's text around every recording, Task 4); leaving while a card was being read dropped it silently (now: leaving waits for the capture, Task 9); a later session showed an earlier session's photo, and a scan screen opened while the last one faded out got no camera (Tasks 7 and 11).
  - Round 3: the pipeline lens passed. The recognition lens found a neighbour's rows beside the card still accepted, and one of round 2's checks sending every 2015+ card without a power and toughness to review whenever its copyright line was read whole (now: one row is allowed under the copyright line, and text left of the card at its bottom is a second card, Task 3). After three rounds of neighbour placements the limit was stated instead of chased: see "Two cards' text in one picture" in Decisions.
  - Round 4 passed on both lenses. The recognition reviewer tried 94,482 variants of the fourteen recordings (every drop of one to three lines, every single-character misread on every line) with no wrong accept, and a dozen single-card frames the recordings don't have (planeswalker, saga, adventure, double-faced front, token, Universes Beyond, full-art land) without one being taken for two cards. Its minor findings and the pipeline reviewer's were fixed or put in the backlog.

So a block that doesn't compile during execution means `main` moved or a step was skipped, not that the plan guessed an API.

## Global constraints

- **Package and modules.** Package root `dev.edulpn.cardscanner`. New recognition code lives in `recognition.regions` and `recognition` (`CardRecognizer`). The capture port is `domain.scan`. `:shared:platform` uses `platform.camera`, `platform.text` and `platform.scan`. The screen is `features.scan`.
- **Targets and tests.** Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`, the new module included; its camera and text reader exist on Android only until M5. Unit tests run with `jvmTest`. Gradle's daemon runs on the Temurin 21 the repo pins; launch Gradle with any JDK 17 or newer. On a machine with no system JDK: `export JAVA_HOME=$(ls -d ~/.gradle/jdks/eclipse_adoptium-17-*/*/Contents/Home | head -1)`. Bytecode target 17.
- **Framework-free modules.** `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines. No camera, bitmap or Android type appears in either: a picture is a `PixelImage`, a line of text a `TextLine`, a photo a reference string.
- **CameraX and ML Kit stay in `:shared:platform`'s `androidMain`.** `:shared:features` doesn't depend on `:shared:platform`; `:androidApp` and `:shared:app` do.
- **Scanning never blocks on an error (§11.1).** Once a picture exists, nothing fails the capture: a text reader that throws, a photo that can't be saved and text that is no card all give a tray item that needs review. Only "no picture could be taken" is an error, and it is a message, after which the shutter works again.
- **Never guess a printing into the collection.** A card is committed without asking only at or above the resolver's threshold. Nothing in this plan lowers what that takes; two changes raise it.
- **The collection has one writer.** The scan screen changes the collection only through M2a's `ScanSession`.
- **Card art stays on the device.** Photos are written to the app's cache or, in debug builds, its external files folder. Nothing uploads them, and nothing commits them: fixtures hold text and positions only.
- **Views stay dumb (§4.2).** `ScanViewModel` exposes one `StateFlow<ViewState<ScanState>>`. Composables hold only what is on screen right now: which dialog is open, the text being typed.
- **Koin (§4.3).** Referenced only in `:shared:app`, `:androidApp` and screen entry points. Every class takes its dependencies as constructor parameters. `KoinModulesVerificationTest` must pass after every task.
- **Commits.** Authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- **Branch.** Work happens on branch `m2b/camera-scan-screens`, created from `main`. Never commit to `main`.
- **Devices.** Hardware checks run on the owner's Pixel 10 Pro, with `-s <serial>` on every `adb` call; ask the owner for the serial (the handover may record it). Never touch the owner's work emulator (`emulator-5554`) or work device. Nothing in this plan needs the project emulator: its virtual camera can't show a card.

## Review focus

The failures most likely to hurt someone using this, and where each is pinned down. A reviewer should look hardest here.

1. **A wrong printing accepted without asking.** The recordings changed three resolver rules and several parser rules; each change must only ever make acceptance harder, except the Art Series one, which must not let a different card through. Tests: `nothingRecordedIsAcceptedAsTheWrongPrinting`, `everyRecordedCaptureResolvesAsItSays`, `aCardNamedInTheTextBoxOfARecordedCardIsNotTakenForItsName`, `aSecondCardsCollectorLineUnderARecordedCardsAcceptsNothing`, `aSecondCardsTextAboveOrBelowARecordedCardIsNeverAcceptedForIt`, `aNeighboursBottomEdgeAboveDoesNotTurnARecordedCardRound`, `aCopyrightLineReadWholeBesideTheNumberIsStillOneCard`, `aCardNumberedWithOneDigitReadOnItsOwnIsStillOneCard` (Task 4); `aSetWithoutItsNumberNeverPicksAPrintingByItself`, `anArtistCreditReadAsASetCodeAcceptsNothing`, `aNameOneLetterFromAnotherCardsIsNotAcceptedOnTheNameAlone`, `aNearTwinTheNameIndexKnowsOfBlocksTheNameAlone`, `aNameThatWasNotPlacedIsNotAcceptedAlone`, `twoCardsCollectorLinesInThePictureAcceptNothing`, `cardsThatShareANameDoNotCrowdOutAnotherNameTheTextCouldBe`, `aCardAndItsArtSeriesTwinAreToldApartByTheCollectorLineEvenWhenTheNameIsMisread`, and M2a's `aNameThatFitsTwoCardsEquallyDoesNotAcceptTheOneTheCollectorLineNames`, which must still pass (Task 2); `wordsWithLowerCaseLettersAreNeitherSetCodesNorLanguages`, `aWordOfLookAlikeLettersIsNotAGluedNumber`, `theCopyrightYearIsNotTakenForTheNumber` (Task 1).
2. **Text taken for the wrong clue.** Rules text that names another card, a sleeve's logo, the copyright line, a split card's sideways names and a card lying upside down all put text where another clue is looked for. Tests, all in Task 3: `rulesTextThatNamesAnotherCardIsNotTheName`, `anUprightCardsRulesTextIsNeverASplitCardsName`, `sidewaysTextIsNeverAnUprightCardsName`, `theCopyrightLineOnTheRightIsNotPartOfTheCollectorLine`, `theLineThatIsACardsNameWinsOverOtherTextInTheNameBand`, `aCardLyingUpsideDownIsReadTurnedRound`, `aCardThatIsSmallAndOffCentreIsReadTheSame`, `aFlavourTextsAttributionIsNotAnUpsideDownCardsName`, `withNothingAtEitherEndToGoByTheNameIsNotPlaced`, `aSecondCardsCollectorLineInThePictureIsSaid`, `aSecondCardsNameInTheNameBarJoinsTheCandidates`, `whatACardPrintsOnceStandingThereTwiceIsTwoCards`, `aCopyrightLineBesideTheNumberWithTheSetRowUnderItIsOneCard`, `aManaCostOrRulesLineThatReadsLikeANumberAndRarityIsNotASecondCard`, `moreRowsAtTheBottomThanACardHasAreTwoCards`, `textAboveTheNameOrWhereTheArtIsMeansTheNameIsNotPlaced`, `aSecondCardsNameFarAboveTheNameIsTwoCards`.
3. **A capture that fails half-way.** The camera failing, the text reader throwing, the photo not saving, a second press while one capture runs: each must leave the shutter working and never lose or double a card. Tests: `aCameraFailureIsReportedAndTheNextCaptureStillWorks`, `aTextReaderThatFailsLeavesTheCardUnreadable`, `aPhotoThatCannotBeSavedDoesNotLoseTheCard`, `aSecondPressDuringACaptureTakesNoSecondPicture` (Task 6); `aCameraFailureIsAMessageAndScanningGoesOn`, `aSecondPressWhileCapturingScansTheCardOnce` (Task 8).
4. **The tray saying something the collection doesn't.** The screen only relays M2a's `ScanSession`, whose own tests cover this; what M2b adds is the sheet following its card, "undo last", the off-list question, and leaving with cards waiting. Tests: `removingACommittedCardTakesItBackOutAndAnUncommittedOneIsJustDropped`, `aCardChangedElsewhereCanStillBeTakenOutOfTheTray`, `undoLastTakesTheNewestCardsBackOut`, `aCardThatIsNotOnTheDecksListAsksOnce` (Task 8); `ScanUiTest` (Task 9).
5. **The camera left open, or photos left behind.** The camera must close when the viewfinder leaves the screen, and a session's photos must go when its scope closes. `leavingTheScreenClosesTheSessionScope` (Task 8) covers the ViewModel's side; the rest is Android code that only the phone can check: flows 6 (the photos) and 11 (the camera) of Task 12.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Collector lines and names as the text reader returns them | — | `recognition/clues/CollectorLineParser.kt`, `NameClue.kt`, `recognition/names/TrigramNameMatcher.kt`, `recognition/resolver/Clues.kt` |
| 2 A set without its number, a name one letter off | 1 | `recognition/resolver/Resolver.kt` |
| 3 Card templates and the clue extractor | 1 | `recognition/regions/`, `recognition/clues/BurstReadings.kt` |
| 4 The recognizer and the recorded captures | 1, 2, 3 | `recognition/CardRecognizer.kt`, `recognition/regions/` (tests) |
| 5 The capture port | — | `domain/scan/CardCapture.kt`, `testing/` (`ScanFakes`, `CollectionTestKit`) |
| 6 `:shared:platform` and the capture pipeline | 4, 5 | `shared/platform/`, `settings.gradle.kts`, `gradle/libs.versions.toml` |
| 7 CameraX, ML Kit, photos and the capture recorder | 6 | `shared/platform/src/androidMain/` |
| 8 The scan ViewModel | 5 | `features/scan/ScanViewModel.kt` |
| 9 The scan screen and its sheets | 8 | `features/scan/`, `features/ui/Formatters.kt`, `shared/features/build.gradle.kts`, `gradle/libs.versions.toml` |
| 10 Printed names on card detail | 9 | `features/card/`, `app/AppModules.kt` |
| 11 Entry points, the scan-session scope and the Android host | 7, 9, 10 | `features/` (`App.kt`, `Routes.kt`, `scan/ScanDestinations.kt`, the folder and deck screens, `changes/UndoViewModel.kt`), `app/`, `androidApp/` |
| 12 Hardware flows | 11 | nothing (the orchestrator runs them on the phone) |

Five of these dependencies aren't obvious:
- Task 2 needs Task 1 for `NameClue.bestHasNearTwin`, `Clues.placed` and `Clues.crowded`, which its rules obey, and for one test that parses a recorded collector line (`MO363`) M2a's parser can't read.
- Task 3 needs Task 1 for `CollectorLineParser.parseNumberOfTotal` and for the two `Clues` fields, which it sets. Tasks 2 and 3 don't need each other: that is why the fields are added in Task 1.
- Task 4's recorded captures need all of Tasks 1 to 3: each fixture is a card one of those changes made readable.
- Task 10 needs Task 9 only for `languageName`, which Task 9 puts in `Formatters.kt`.
- Tasks 6 and 9 both add lines to `gradle/libs.versions.toml`, and Tasks 10 and 11 both edit `AppModules.kt`: they are in different waves.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Tasks 1, 5.
2. **Wave B:** Tasks 2, 3, 8.
3. **Wave C:** Tasks 4, 9.
4. **Wave D:** Tasks 6, 10.
5. **Wave E:** Task 7.
6. **Wave F:** Task 11.
7. **The end:** Task 12, by the orchestrator, with the owner at the stand.

With each wave merged, `./gradlew jvmTest :androidApp:testDebugUnitTest` passes on the branch tip. Its JVM test count is 548 after Wave A, 606 after Wave B, 636 after Wave C, 645 after Wave D, 645 after Wave E and 648 after Wave F (`main` has 537). The totals in each task's last step are for task order, as on the prototype branch; in wave order only these can be observed.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m2b/camera-scan-screens`. Copy `local.properties` from the main checkout into each worktree. Scratch files go in a per-task directory, never a shared one.
- **Implementers run on a smaller model** (`model: "sonnet"`): the plan is the code. Reviewers stay on the main model.
- **The task's code already exists.** Branch `scratch/m2b-prototype` has one commit per task, in task order, with exactly the code in this plan. There are two ways to produce a task's code, and the owner chooses one for the whole plan before Wave A (the choice is recorded in the handover; for M2a the owner chose cherry-picking):
  - **Retype it,** test first, as the steps say: write the failing test, see it fail for the stated reason, implement, see it pass.
  - **Cherry-pick it:** `git cherry-pick <the task's commit>` (the table below), then run the task's test commands. The cherry-pick is the commit, so the `git add` and `git commit` of the task's last step are skipped, and so are the steps' "see it fail" runs, because the code was built test-first when the prototype was made. Task 11's Step 8 (the backlog) is still done by hand and committed. The review gate is unchanged.
- **If plan code doesn't compile as written,** the agent makes the smallest fix and says so in the commit message, under "Deviations from the plan:". It never weakens or deletes a test.
- **Opt-ins.** Adding `@OptIn(ExperimentalTime::class)` or `@OptIn(ExperimentalCoroutinesApi::class)` wherever the compiler asks is an allowed minimal fix.
- **Test counts.** In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **No agent touches a device.** Tasks 1 to 11 need none. Only the orchestrator runs Task 12, on the owner's phone, with the owner there.
- **Review gate before merging.**
  - A separate reviewer agent reads the task's diff against this plan and the spec sections it cites.
  - It reports every finding as blocking or minor. Blocking findings go back to the implementer.
  - Minor findings that aren't fixed are written up in `docs/hardening-backlog.md`, tagged `[M2b Task N]`, before the task is marked complete.
- **Merging.**
  - Each passed task is merged into `m2b/camera-scan-screens` with `git merge --no-ff`.
  - Then `./gradlew jvmTest :androidApp:testDebugUnitTest` runs on the merged tip before the next wave.
  - The orchestrator resolves conflicts on the branch. Only `docs/hardening-backlog.md` is likely to conflict.
- **Commits** stay authored as edulpn, with no trailers. Worktrees are removed after their task is merged.

| Task | Prototype commit (`scratch/m2b-prototype`) |
|---|---|
| 1 | "Read collector lines and names as the text reader returns them" |
| 2 | "A set code without its number confirms nothing, and a name one letter off isn't enough" |
| 3 | "Add card templates and the clue extractor" |
| 4 | "Add the card recognizer and captures recorded from real cards" |
| 5 | "Add the capture port" |
| 6 | "Add :shared:platform with the camera, the text reader and the capture pipeline" |
| 7 | "Implement the camera over CameraX and the text reader over ML Kit" |
| 8 | "Add the scan ViewModel" |
| 9 | "Add the scan screen, its tray and its sheets" |
| 10 | "Show a copy's printed name on card detail" |
| 11 | "Wire scanning into the app: entry points, the scan-session scope, the Android host" |

Find a commit with `git log --format='%h %s' main..scratch/m2b-prototype`. The prototype doesn't touch `docs/`: the spec and backlog changes that belong to this plan are in the plan's own PR.

### Stops for the owner

- **Before Wave A:** retype or cherry-pick (above), unless the handover already records the answer.
- **Before Task 12:** the phone's adb serial, the phone connected over adb and seated in the stand, the cards of Task 12's list, and about 30 minutes at the stand.
- **The end:**
  1. Run the hardware flows (Task 12) and fix what they find.
  2. Push `m2b/camera-scan-screens` and open the PR.
  3. A reviewer agent reviews the PR; fix its findings.
  4. Once CI is green, merge without asking (standing rule). Use a local `git merge --no-ff` pushed to `main`, rather than `gh pr merge`, unless the owner has made their email private on GitHub.

### Usage pacing

Check the 5-hour plan limit before dispatching each wave. Going past 90% is fine, but no agent may still be running when the limit is reached: start a wave only if its estimated cost leaves headroom. Otherwise wait for running agents, update the local `HANDOVER.md`, and resume after the reset.

### Done when

The **Done when** list at the end of this plan is met. The final report lists every deviation from the plan's code, anything left unverified, and the backlog entries added.

---

## File map

```
shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/
    clues/CollectorLineParser.kt       + glued rarity, capitals only, the year last, parseNumberOfTotal   (Task 1)
    clues/NameClue.kt                  + a mana cost read as one word is dropped, bestHasNearTwin          (Task 1)
    names/TrigramNameMatcher.kt        + hasNameOneEditFrom: a neighbour one letter away, in every name    (Task 1)
    resolver/Clues.kt                  + placed, crowded                                                   (Task 1)
    clues/BurstReadings.kt             + frames vote on an old frame's number                              (Task 3)
    resolver/Resolver.kt               a set without its number, one-letter neighbours, same-named cards,
                                       names that weren't placed, crowded pictures                         (Task 2)
    regions/TextLine.kt                a line of text and where it is in the picture                       (Task 3)
    regions/CardTemplate.kt            CardTemplate, CollectorStyle, CardTemplates                         (Task 3)
    regions/ClueExtractor.kt           lines → Clues: which end is up, then the template that reads most   (Task 3)
    CardRecognizer.kt                  extractor + resolver, rebuilt after a catalog swap                  (Task 4)
shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/
    scan/CardCapture.kt                FrameArea, CameraStatus, CapturedCard, CaptureFailed, CardCapture   (Task 5)
shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/
    ScanFakes.kt                       FakeCardCapture                                                     (Task 5)
    CollectionTestKit.kt               + commitScan, startScanSession                                      (Task 5)
shared/platform/                       the new module                                                      (Task 6)
    src/commonMain/.../platform/camera/CameraSource.kt     CameraSource, CameraFailure                     (Task 6)
    src/commonMain/.../platform/text/TextReader.kt         TextReader                                      (Task 6)
    src/commonMain/.../platform/scan/ScanPhotos.kt         ScanPhotos                                      (Task 6)
    src/commonMain/.../platform/scan/CaptureRecorder.kt    CaptureRecorder, CaptureRecorder.None           (Task 6)
    src/commonMain/.../platform/scan/CardScanner.kt        the capture pipeline: CardCapture               (Task 6)
    src/androidMain/.../platform/camera/CameraXCamera.kt   the back camera over CameraX                    (Task 7)
    src/androidMain/.../platform/camera/CameraViewfinder.kt  the live picture; opens and closes the camera (Task 7)
    src/androidMain/.../platform/text/MlKitTextReader.kt   ML Kit, bundled Latin model                     (Task 7)
    src/androidMain/.../platform/scan/FileScanPhotos.kt    a session's photos, in a folder of their own    (Task 7)
    src/androidMain/.../platform/scan/FileCaptureRecorder.kt  debug builds: pictures and JSON              (Task 7)
shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/
    scan/ScanViewModel.kt              ScanState, TrayCard, OpenCard, CopyDetails, ScanViewModel           (Task 8)
    scan/CameraHost.kt                 CameraHost, LocalCameraHost                                         (Task 9)
    scan/ScanScreen.kt                 viewfinder, guide, shutter, tray, the questions                     (Task 9)
    scan/ScanSheets.kt                 the card sheet, "More options", "Undo last"                         (Task 9)
    ui/Formatters.kt                   + CARD_LANGUAGES, languageName                                      (Task 9)
    card/CardViewModel.kt, CardScreen.kt   + a copy's printed name                                         (Task 10)
    scan/ScanDestinations.kt           the scan route's destination                                        (Task 11)
    Routes.kt                          + ScanRoute                                                         (Task 11)
    App.kt                             + cameraHost, the scan destination, the muted Undo snackbar         (Task 11)
    collection/, deck/                 + the Scan buttons                                                  (Task 11)
    changes/UndoViewModel.kt           + mute                                                              (Task 11)
shared/app/src/
    commonMain/.../app/AppModules.kt   + the recognizer, the scan-session scope, ScanViewModel             (Tasks 10, 11)
    androidMain/.../app/AndroidPlatformModule.kt   + camera, text reader, recorder, photos                 (Task 11)
androidApp/
    src/main/AndroidManifest.xml       + the camera permission                                             (Task 11)
    src/main/.../ActivityCameraHost.kt the permission and the viewfinder                                   (Task 11)
    src/main/.../MainActivity.kt, CardScannerApplication.kt                                                (Task 11)
```

Tests sit beside what they test: `shared/recognition/src/commonTest/.../recognition/{clues,resolver,regions}/`, `shared/platform/src/commonTest/.../platform/scan/`, `shared/features/src/jvmTest/.../features/{scan,card,changes}/`.

Where a step shows a `diff`, apply it with `git apply` or make the same edits by hand; the lines around each change are there to place it.

---

### Task 1: Collector lines and names as the text reader returns them

M2a's parser and name reader were written from how cards are printed. This task makes them read what ML Kit actually returned for the owner's cards.

**Files:**
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt`
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt`
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt`
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt` (add seven tests)
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt` (add four tests)

**Interfaces:**
- Consumes (M2a): `CollectorLineParser`, `CollectorClue`, `NameClueReader`.
- Produces:
  - `fun CollectorLineParser.parseNumberOfTotal(text: String, confidence: Double = 1.0): CollectorClue?`
  - `CollectorLineParser.parse` and `NameClueReader.read` keep their signatures and read more.
  - `fun TrigramNameMatcher.hasNameOneEditFrom(name: String): Boolean`
  - `NameClue.bestHasNearTwin: Boolean = false`, set by `NameClueReader.read`
  - `Clues.placed: Boolean = true` and `Clues.crowded: Boolean = false`. Task 3 sets them and Task 2 obeys them; they are added here so that neither task waits for the other.

**Rules these encode:**
- **A rarity glued to its number is both.** `R 0179` comes back as `RO179`: a rarity letter and four digits, one of them read as a letter. It is taken apart only when at least two of the four were read as digits, so a word of look-alike letters (`SOLID`, `LOIS`) isn't a number.
- **Set codes and languages are printed in capitals.** A word the text reader saw a lower-case letter in is neither. That keeps "it" and "All" in strayed rules text, and an artist's name in ordinary letters, from being read as a language or a set. Numbers are exempt: `l68` is still 168.
- **The copyright year is the last choice for the number.** A number with a slash comes first, then any number that isn't a bare year from 1900 to 2099, then a bare year. So `2025` on its own line never beats `RO147`, and Secret Lair's `R 1993` is still read.
- **An old frame's number is the one with its total.** Before 2015 a card prints `51/306` after the artist or the copyright line, and no set code or language. `parseNumberOfTotal` reads only that, so the years of `© 1993-2004` are never the number.
- **A mana cost read as one word is dropped from the name.** A trailing word of up to six characters with a digit in it (`3e0`, `1UUU`) is stray, like M2a's words of up to two characters. A number inside a name ("Borrowing 100,000 Arrows") isn't the last word, and stays.
- **The name index says when a name has a neighbour one letter away.** "Vex" and "Hex", "Flight" and "Blight": one misread letter is an exact name of the wrong card. The matcher's best few can't be trusted to include the neighbour, because every name that begins with the text ranks above it (ten names begin with "Vex"), so the reader asks the whole index and puts the answer on the clue. It asks only for a name read at 0.9 or better; the scan over about thirty thousand names costs a few milliseconds. The same name under two cards (a card and its Art Series twin) is no neighbour.

- [ ] **Step 1: Create the branch**

```bash
git switch main && git pull --ff-only && git switch -c m2b/camera-scan-screens
```

(The orchestrator does this once before Wave A; a task agent skips it.)

- [ ] **Step 2: Write the failing tests**

```diff
diff --git a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt
--- a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt
+++ b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParserTest.kt
@@ -10,7 +10,7 @@ import kotlin.test.assertNull
 
 class CollectorLineParserTest {
     private val parser = CollectorLineParser(
-        listOf("m15", "dom", "znr", "mom", "fdn", "war", "one", "2x2", "40k", "plst", "sld", "all", "rav", "eve").map(SetCode::of).toSet(),
+        listOf("m15", "dom", "znr", "mom", "fdn", "war", "one", "2x2", "40k", "plst", "sld", "all", "rav", "eve", "eoc", "iko").map(SetCode::of).toSet(),
     )
 
     private fun clue(set: String?, number: String?, language: String?, rarity: Rarity?, confidence: Double = 1.0) = CollectorClue(
@@ -163,4 +163,55 @@ class CollectorLineParserTest {
     fun aParserWithNoSetCodesStillReadsTheRest() {
         assertEquals(clue(null, "100", "en", Rarity.COMMON), CollectorLineParser(emptySet()).parse("C 0100\nMOM • EN"))
     }
+
+    // The cases below are what ML Kit returned for the owner's cards in the stand (recorded 2026-11-30).
+
+    @Test
+    fun aRarityGluedToTheNumberIsReadAsBoth() {
+        assertEquals(clue("eoc", "147", "en", Rarity.RARE), parser.parse("RO147\nEOC• EN >PITR DURA"))
+        assertEquals(clue("eoc", "179", "en", Rarity.RARE), parser.parse("RO179\nEOC• EN >ANDREW MAR"))
+        assertEquals(clue("mom", "100", "en", Rarity.COMMON), parser.parse("C0100\nMOM • EN"))
+    }
+
+    @Test
+    fun aPromosLineIsReadWithoutARarity() {
+        // "P 0004 Promo" over "PRM ★ EN": PRM is no set the catalog has, so only the number and the language are read.
+        assertEquals(clue(null, "4", "en", null), parser.parse("P O004 Promo\nPRM *EN >loIN TeDRICK"))
+    }
+
+    @Test
+    fun aWordOfLookAlikeLettersIsNotAGluedNumber() {
+        assertEquals(clue("dom", null, "en", null), parser.parse("DOM • EN > SOLID"))
+        assertEquals(clue("dom", null, "en", null), parser.parse("DOM • EN > LOIS"))
+    }
+
+    @Test
+    fun wordsWithLowerCaseLettersAreNeitherSetCodesNorLanguages() {
+        // Rules text that strayed into the collector line's region: "it" isn't Italian and "All" isn't Alliances.
+        assertNull(parser.parse("Put it into your hand.\nAll creatures get"))
+        // An artist's name in ordinary letters isn't the set RAV glued to EN, or the set EVE.
+        assertNull(parser.parse("> Raven Mimura"))
+        assertNull(parser.parse("Eve Something"))
+        // In capitals, as the card prints them, they are read as before.
+        assertEquals(clue("dom", null, "it", null), parser.parse("DOM • IT"))
+    }
+
+    @Test
+    fun theCopyrightYearIsNotTakenForTheNumber() {
+        assertEquals(clue("eoc", "147", "en", Rarity.RARE), parser.parse("2025\nRO147\nEOC• EN >PITR DURA"))
+        assertEquals(clue("eoc", "147", "en", null), parser.parse("TM & 2025 Wizards\n0147\nEOC • EN"))
+    }
+
+    @Test
+    fun aNumberThatLooksLikeAYearIsStillReadWhenItIsTheOnlyOne() {
+        assertEquals(clue("sld", "1993", "en", Rarity.RARE), parser.parse("R 1993\nSLD • EN"))
+    }
+
+    @Test
+    fun anOldFramesNumberIsTheOneWithItsTotal() {
+        val text = "Illus. Christopher Rush\n™ & © 1993-2010 Wizards of the Coast LLC 146/249"
+        assertEquals(clue(null, "146", null, null, confidence = 0.8), parser.parseNumberOfTotal(text, 0.8))
+        assertNull(parser.parseNumberOfTotal("Illus. Christopher Rush\n© 1995 Wizards of the Coast"))
+        assertNull(parser.parseNumberOfTotal("M15 • EN"))
+    }
 }
diff --git a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt
--- a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt
+++ b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClueReaderTest.kt
@@ -43,6 +43,18 @@ class NameClueReaderTest {
         assertEquals("Forest", read("Forest 2 GG")!!.candidates.first().name)
     }
 
+    @Test
+    fun aManaCostReadAsOneWordIsDroppedToo() {
+        // Recorded from the owner's cards: three mana symbols came back as "3e0".
+        assertEquals(NameCandidate(oracle.getValue("Go for the Throat"), "Go for the Throat", 0.995), read("Go for the Throat 3e0")!!.candidates.first())
+        assertEquals(NameCandidate(oracle.getValue("Lightning Helix"), "Lightning Helix", 0.995), read("Lightning Helix 1UUU")!!.candidates.first())
+    }
+
+    @Test
+    fun aNumberThatBelongsToTheNameIsKept() {
+        assertEquals(1.0, read("Borrowing 100,000 Arrows")!!.candidates.first().score)
+    }
+
     @Test
     fun aNameReadInFullBeatsItsOwnBeginning() {
         val clue = read("Fire // Ice")!!
@@ -103,4 +115,27 @@ class NameClueReaderTest {
         assertNull(read("Zzzzqqq Xxxxwww"))
         assertNull(read("12 //"))
     }
+
+    @Test
+    fun aNameOneLetterFromAnotherCardsIsFlaggedEvenWhenThatCardIsNotACandidate() {
+        // Ten names begin with "Vex"; each ranks above "Hex", so the matcher's best few never include it.
+        val crowded = listOf("Vex", "Hex") + (1..10).map { "Vex${'a' + it}ing Devil" }
+        val vexes = NameClueReader(TrigramNameMatcher(crowded.mapIndexed { index, name -> CardName(oracleIdOf(index + 1), name) }))
+
+        val clue = vexes.read(TextReading("Vex", 0.9))!!
+
+        assertEquals("Vex", clue.candidates.first().name)
+        assertTrue(clue.candidates.none { it.name == "Hex" })
+        assertTrue(clue.bestHasNearTwin)
+    }
+
+    @Test
+    fun aNameWithNoNeighbourOneLetterAwayIsNotFlagged() {
+        assertEquals(false, read("Sol Ring")!!.bestHasNearTwin)
+        // "Forest Bear" starts with "Forest" but is five letters longer.
+        assertEquals(false, read("Forest")!!.bestHasNearTwin)
+        // The same name under two cards (a card and its Art Series twin) is no neighbour.
+        val twins = NameClueReader(TrigramNameMatcher(listOf(CardName(oracleIdOf(1), "Sol Ring"), CardName(oracleIdOf(2), "Sol Ring"))))
+        assertEquals(false, twins.read(TextReading("Sol Ring", 0.9))!!.bestHasNearTwin)
+    }
 }
```

- [ ] **Step 3: Run the tests to see them fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CollectorLineParserTest*' --tests '*NameClueReaderTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'parseNumberOfTotal'` and `'bestHasNearTwin'`.

- [ ] **Step 4: Teach the parser and the name reader**

```diff
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/CollectorLineParser.kt
@@ -36,19 +36,31 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
     private val bySkeleton: Map<String, String?> =
         known.groupBy(::skeleton).mapValues { (_, codes) -> codes.singleOrNull() }
 
-    private class Token(val line: Int, val position: Int, val text: String)
+    /**
+     * One word of the text, upper-cased. [printedInCapitals] is false when the text reader saw a lower-case letter in
+     * it: set codes and languages are printed in capitals, so "it" in a rules text that strayed into the collector
+     * line's region isn't Italian, and "Raven" isn't the set RAV.
+     */
+    private class Token(val line: Int, val position: Int, val text: String, val printedInCapitals: Boolean) {
+        fun isLanguage() = printedInCapitals && text in PRINTED_LANGUAGES
+    }
 
     /** Returns null when [text] holds no set code, collector number or language. */
     fun parse(text: String, confidence: Double = 1.0): CollectorClue? {
-        val tokens = text.uppercase().lines().flatMapIndexed { line, content ->
-            content.split(SEPARATORS).filter { it.isNotEmpty() }.mapIndexed { position, token -> Token(line, position, token) }
+        val tokens = text.lines().flatMapIndexed { line, content ->
+            content.split(WORD_SEPARATORS).filter { it.isNotEmpty() }.mapIndexed { position, word ->
+                Token(line, position, word.uppercase(), printedInCapitals = word.none { it.isLowerCase() })
+            }
         }
         if (tokens.isEmpty()) return null
 
         val (setToken, set, languageToken) = findSetAndLanguage(tokens)
         val used = setOfNotNull(setToken, languageToken)
+        // The copyright line's year ("™ & © 2025 Wizards of the Coast") is a number too: it is taken only as a last resort.
         val numberToken = tokens.filter { it !in used }.let { free ->
-            free.firstOrNull { '/' in it.text && numberOf(it.text) != null } ?: free.firstOrNull { numberOf(it.text) != null }
+            free.firstOrNull { '/' in it.text && numberOf(it.text) != null }
+                ?: free.firstOrNull { numberOf(it.text) != null && !YEAR.matches(it.text) }
+                ?: free.firstOrNull { numberOf(it.text) != null }
         }
         val number = numberToken?.let { numberOf(it.text) }
         val language = languageToken?.let { token -> PRINTED_LANGUAGES[token.text] ?: PRINTED_LANGUAGES[token.text.takeLast(2)] }
@@ -58,11 +70,21 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
             setCode = set?.let(SetCode::of),
             collectorNumber = number?.let(::CollectorNumber),
             language = language,
-            rarity = numberToken?.let { rarityNextTo(it, tokens) },
+            rarity = numberToken?.let { gluedRarity(it.text) ?: rarityNextTo(it, tokens) },
             confidence = confidence,
         )
     }
 
+    /**
+     * Cards from before 2015 print no set code and no language, only `141/350` after the artist or the copyright
+     * line. Returns null when [text] holds no number of that shape.
+     */
+    fun parseNumberOfTotal(text: String, confidence: Double = 1.0): CollectorClue? {
+        val number = text.uppercase().split(SEPARATORS).firstNotNullOfOrNull { token -> if ('/' in token) numberOf(token) else null }
+            ?: return null
+        return CollectorClue(setCode = null, collectorNumber = CollectorNumber(number), language = null, rarity = null, confidence = confidence)
+    }
+
     private data class SetAndLanguage(val setToken: Token?, val set: String?, val languageToken: Token?)
 
     /**
@@ -70,22 +92,23 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
      * happens to spell a set code. Without that pair, each is looked for separately.
      */
     private fun findSetAndLanguage(tokens: List<Token>): SetAndLanguage {
-        val pairs = tokens.zipWithNext().filter { (first, second) -> first.line == second.line && second.text in PRINTED_LANGUAGES }
+        val pairs = tokens.zipWithNext().filter { (first, second) -> first.line == second.line && first.printedInCapitals && second.isLanguage() }
         pairs.firstOrNull { (first, _) -> first.text in known }?.let { (first, second) -> return SetAndLanguage(first, first.text, second) }
         // Right before the language, a word is the set code even if it could also pass for a number ("5LD").
         pairs.firstOrNull { (first, _) -> fuzzySet(first.text, mayLookLikeANumber = true) != null }
             ?.let { (first, second) -> return SetAndLanguage(first, fuzzySet(first.text, mayLookLikeANumber = true), second) }
-        val languageToken = tokens.firstOrNull { it.text in PRINTED_LANGUAGES }
+        val languageToken = tokens.firstOrNull { it.isLanguage() }
         if (languageToken == null) {
             // The dot between them was lost and the two were read as one word: "DOMEN". Whichever comes first wins,
             // a set code standing alone or this: the one that opens the line, not an artist's name after it
             // ("Allen" is the set ALL followed by EN, "Eve" a set code).
-            val first = tokens.firstOrNull { it.text in known || isGluedSetAndLanguage(it) }
+            val first = tokens.firstOrNull { it.printedInCapitals && (it.text in known || isGluedSetAndLanguage(it)) }
             if (first != null && first.text !in known) return SetAndLanguage(first, first.text.dropLast(2), first)
         }
 
         // What follows the language on its own line is the artist's name, never the set.
-        val candidates = tokens.filterNot { languageToken != null && it.line == languageToken.line && it.position > languageToken.position }
+        val candidates = tokens.filter { it.printedInCapitals }
+            .filterNot { languageToken != null && it.line == languageToken.line && it.position > languageToken.position }
         val setToken = candidates.firstOrNull { it.text in known } ?: candidates.firstOrNull { it !== languageToken && fuzzySet(it.text) != null }
         return SetAndLanguage(setToken, setToken?.let { if (it.text in known) it.text else fuzzySet(it.text) }, languageToken)
     }
@@ -105,6 +128,7 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
      * are both `100`. Look-alike letters are read as digits when that makes the whole token a number (`O1OO`).
      */
     private fun numberOf(token: String): String? {
+        glued(token)?.let { (_, digits) -> return digits.trimStart('0').ifEmpty { "0" } }
         val match = NUMBER.matchEntire(token) ?: run {
             if (token.none { it.isDigit() }) return null
             // Only when every character then is a digit: with a letter left over, "D0M" would pass as "00m".
@@ -114,6 +138,20 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
         return digits + match.groupValues[2].lowercase()
     }
 
+    /**
+     * Since 2020 the line starts `R 0179`, and a text reader often returns it as one word with the zero as a letter:
+     * `RO179`. That is a rarity letter and four digits, at least two of which were read as digits, so an artist's
+     * name made of look-alike letters ("SOLID") isn't taken for one.
+     */
+    private fun glued(token: String): Pair<Char, String>? {
+        if (token.length != 5 || token[0] !in GLUED_RARITY_LETTERS) return null
+        val digits = token.drop(1).map { DIGIT_LOOKALIKES[it] ?: it }.joinToString("")
+        if (digits.any { !it.isDigit() } || token.drop(1).count { it.isDigit() } < 2) return null
+        return token[0] to digits
+    }
+
+    private fun gluedRarity(token: String): Rarity? = glued(token)?.let { (letter, _) -> RARITY_LETTERS[letter.toString()] }
+
     /** The rarity letter stands next to the number: after it on older cards, before it on newer ones. */
     private fun rarityNextTo(number: Token, tokens: List<Token>): Rarity? =
         tokens.filter { it.line == number.line && (it.position == number.position - 1 || it.position == number.position + 1) }
@@ -124,11 +162,20 @@ class CollectorLineParser(knownSetCodes: Set<SetCode>) {
         /** Everything that separates words on a collector line: spaces, the dot or foil star, and what a brush icon is read as. */
         val SEPARATORS = Regex("[^A-Z0-9/]+")
 
+        /** The same, before the text is upper-cased. */
+        val WORD_SEPARATORS = Regex("[^A-Za-z0-9/]+")
+
         /** Digits, an optional letter suffix (`123a`), an optional card count after a slash. */
         val NUMBER = Regex("(\\d{1,5})([A-Z]?)(?:/\\d{1,5})?")
 
         val DIGITS_ONLY = Regex("(\\d{1,5})()(?:/\\d{1,5})?")
 
+        /** A bare year, as the copyright line prints it. */
+        val YEAR = Regex("(19|20)\\d\\d")
+
+        /** The letters a 2020+ collector line can start with: the rarities, and P (promo) and T (token). */
+        const val GLUED_RARITY_LETTERS = "CURMLSPT"
+
         val DIGIT_LOOKALIKES = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8', 'Z' to '2')
 
         /** Folds characters a text reader mixes up onto one of them, so `M0M` and `MOM` compare equal. */
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/NameClue.kt
@@ -14,6 +14,11 @@ data class NameClue(
     val candidates: List<NameCandidate>,
     /** How sure the text reader was of [text], 0.0 to 1.0. */
     val confidence: Double,
+    /**
+     * True when another card's name is one edit from the best candidate's ("Vex" and "Hex"), whether or not that
+     * card is among [candidates]: one misread letter is then all that separates two cards.
+     */
+    val bestHasNearTwin: Boolean = false,
 )
 
 /**
@@ -38,25 +43,29 @@ class NameClueReader(private val matcher: TrigramNameMatcher) {
         }
         if (best.isEmpty()) return null
         val candidates = best.values.sortedWith(compareByDescending<NameCandidate> { it.score }.thenBy { it.name }).take(MAX_CANDIDATES)
-        return NameClue(reading.text, candidates, reading.confidence)
+        val top = candidates.first()
+        val nearTwin = top.score >= NEAR_TWIN_ASKED_FROM && matcher.hasNameOneEditFrom(top.name)
+        return NameClue(reading.text, candidates, reading.confidence, nearTwin)
     }
 
     /**
      * The text as read, then with one, two and three trailing words dropped. A name bar ends in the mana cost, which
-     * a text reader turns into stray characters ("Sol Ring 1", "Lightning Bolt R"). Only short words are dropped, so
-     * a real last word never is.
+     * a text reader turns into stray characters ("Sol Ring 1", "Lightning Bolt R", "The Balrog, Flame of Udûn 3e0").
+     * Only short words and words with a digit in them are dropped, so a real last word never is.
      */
     private fun variants(text: String): List<String> {
         val words = text.lines().firstOrNull { it.isNotBlank() }.orEmpty().split(WHITESPACE).filter { it.isNotEmpty() }
         val variants = mutableListOf(words.joinToString(" "))
         var kept = words
-        while (kept.size > 1 && variants.size <= MAX_DROPPED_WORDS && kept.last().length <= MAX_STRAY_WORD_LENGTH) {
+        while (kept.size > 1 && variants.size <= MAX_DROPPED_WORDS && kept.last().looksStray()) {
             kept = kept.dropLast(1)
             variants += kept.joinToString(" ")
         }
         return variants
     }
 
+    private fun String.looksStray() = length <= MAX_STRAY_WORD_LENGTH || (length <= MAX_STRAY_COST_LENGTH && any { it.isDigit() })
+
     private fun similarity(a: String, b: String): Double =
         if (a == b) 1.0 else 1.0 - osaDistance(a, b).toDouble() / maxOf(a.length, b.length)
 
@@ -67,9 +76,15 @@ class NameClueReader(private val matcher: TrigramNameMatcher) {
         const val MATCHES_PER_VARIANT = 8
         const val MAX_CANDIDATES = 5
         const val MIN_SCORE = 0.5
+
+        /** Below this the name isn't near enough to exact for a near twin to matter, and the whole index isn't asked. */
+        const val NEAR_TWIN_ASKED_FROM = 0.9
         const val MAX_DROPPED_WORDS = 3
         const val MAX_STRAY_WORD_LENGTH = 2
 
+        /** A mana cost read as one word: a digit among other characters, such as "3e0" or "1UUU". */
+        const val MAX_STRAY_COST_LENGTH = 6
+
         /** Keeps a name read in full ahead of the same text with a word dropped; small enough to still count as exact. */
         const val DROPPED_WORD_PENALTY = 0.005
     }
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/names/TrigramNameMatcher.kt
@@ -36,6 +36,17 @@ class TrigramNameMatcher(names: List<CardName>) {
             .map { (entry, score) -> Match(entry.oracleId, entry.name, score) }
     }
 
+    /**
+     * True when another card's name is one edit from [name]: a letter added, missing, changed, or swapped with the
+     * one next to it ("Flight" and "Blight", "Vex" and "Hex"). Every name is asked, not [match]'s best few: a short
+     * name has more names beginning with it than [match] returns, and those rank above a one-letter neighbour.
+     */
+    fun hasNameOneEditFrom(name: String): Boolean {
+        val key = NameNormalizer.matchKey(name)
+        if (key.isEmpty()) return false
+        return entries.any { it.key.length - key.length in -1..1 && it.key != key && osaDistance(key, it.key) <= 1 }
+    }
+
     private fun prefixCandidates(key: String): Set<Int> {
         var low = 0
         var high = sortedByKey.size
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Clues.kt
@@ -18,4 +18,19 @@ data class Clues(
     val name: NameClue? = null,
     val collector: CollectorClue? = null,
     val art: ArtClue? = null,
+    /**
+     * True when the name was found where one card's name is. False when nothing showed which way up the card lies,
+     * when the picture held too little text to tell where the name bar is, when the names run sideways, and when the
+     * text doesn't look like one card's from top to bottom: something stands above the name's line, beside it (more
+     * than a mana cost), under it where a card has its art, or below the last bottom line. The name is then only
+     * the line that looked most like a card's name (it may be a flavour text's attribution, or a neighbouring card's
+     * name), and it can't be accepted without a collector line that agrees.
+     */
+    val placed: Boolean = true,
+    /**
+     * True when the picture showed more than one card can: something a card prints once standing there twice, a
+     * bottom at both ends, or bottom lines deeper or further left than a card's. Nothing is accepted without asking
+     * then.
+     */
+    val crowded: Boolean = false,
 )
```

- [ ] **Step 5: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*CollectorLineParserTest*' --tests '*NameClueReaderTest*' --console=plain`
Expected: BUILD SUCCESSFUL, with `aRarityGluedToTheNumberIsReadAsBoth`, `wordsWithLowerCaseLettersAreNeitherSetCodesNorLanguages`, `anOldFramesNumberIsTheOneWithItsTotal`, `aManaCostReadAsOneWordIsDroppedToo` and `aNameOneLetterFromAnotherCardsIsFlaggedEvenWhenThatCardIsNotACandidate` among the tests. Every M2a test in both classes still passes unchanged.

- [ ] **Step 6: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (548 JVM tests when this task is alone on the branch; `main` has 537).

```bash
git add shared/recognition
git commit -m "Read collector lines and names as the text reader returns them"
```

---

### Task 2: A set without its number, a name one letter off

Changes to when the resolver accepts a card without asking. Two close gaps M2a's reviews left in the backlog, one stops a class of cards from always needing review, and three came out of this plan's own review: each of those only ever sends a card to review.

**Files:**
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt` (one test reversed, eight added)
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt` (two fixtures now need review)

**Interfaces:**
- Consumes (M2a): `Resolver`, `Clues`, `NameClue`, `CollectorClue`, `NameNormalizer.matchKey`, `osaDistance`; Task 1's `NameClue.bestHasNearTwin`, `Clues.placed` and `Clues.crowded`.
- Produces: `Resolver.resolve` keeps its signature. What changes is which readings have `autoAccept`.

**Rules these encode:**
- **"The only printing that fits" means the card was printed once.** M2a also counted a card's one printing in the set that was read. That let a set code alone choose between a card's printings: `C13` misread as `C18`, or the artist's credit `RAVEN` read as the set RAV and the language EN. Now only a set and number that together name a printing can do that. A card printed once is still accepted on an exact name, unless the set that was read isn't its set.
- **Two fixtures change with it,** and say so: "number unreadable, one printing in the set" and "a number the set doesn't have, name clean" now need review. Both still put the right printing first.
- **A name one edit from another card's can't accept a card by itself.** "Flight" and "Blight" were each printed once; one misread letter is an exact name of the wrong card. The name index says whether such a neighbour exists (`bestHasNearTwin`, Task 1); the clue's own candidates are compared as well, for clues built without an index. A long name with a distant neighbour is unaffected.
- **A name that wasn't placed can't accept a card by itself** (`Clues.placed`, set by Task 3). When nothing showed which end of the card is up, the "name" may be a flavour text's attribution. A collector line that names a printing of the same card still confirms it.
- **A picture that shows more than one card can accepts nothing** (`Clues.crowded`, set by Task 3). The name fits both printings of a card lying side by side, and each of their lines names a real printing.
- **Cards that share a name count once among the name's candidates.** The best three names are considered, with every card that goes by one of them. Before, three cards of one name (a card and two tokens) filled all three places, and the other card the text could be was never weighed as a rival.
- **A card that goes by the same name isn't a rival** (an Art Series card, a token's twin). When the collector line names a printing and the name's other candidates tie with it, M2a refused to let the line choose: right for "Talisman of Conviction" beside "Talisman of Creativity", wrong for a card and its Art Series twin, which have the same name. Candidates whose matched name is the named card's are no longer counted as rivals. Candidates with any other name still are.

- [ ] **Step 1: Change the fixtures and write the failing tests**

```diff
diff --git a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt
--- a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt
+++ b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ClueFixtures.kt
@@ -72,7 +72,7 @@ val clueFixtures: List<ClueFixture> = listOf(
     ClueFixture("collector line glared out, card printed once", "Aven Mindcensor Seer", null, "dom/55", autoAccept = true),
     ClueFixture("collector line glared out, card printed many times", "Lightning Bolt", null, "2x2/117", autoAccept = false),
     ClueFixture("old frame: no collector line at all", "Lightning Bolt", "Illus. Christopher Rush", "2x2/117", autoAccept = false),
-    ClueFixture("number unreadable, one printing in the set", "Llanowar Elves", "DOM • EN ✎ Chris Rahn", "dom/168", autoAccept = true, language = "en"),
+    ClueFixture("number unreadable, one printing in the set: the set alone confirms nothing", "Llanowar Elves", "DOM • EN ✎ Chris Rahn", "dom/168", autoAccept = false, language = "en"),
     ClueFixture("number unreadable, two printings in the set", "Invasion of Zendikar", "MOM • EN ✎ Someone", "mom/194", autoAccept = false, language = "en"),
     ClueFixture("set unreadable: the number puts its printing first, for review", "Llanowar Elves", "314/280 C", "m19/314", autoAccept = false),
     ClueFixture("collector line says another card than the name", "Lightning Helix", "168/269 C\nDOM • EN", "2x2/240", autoAccept = false, language = "en"),
@@ -82,7 +82,7 @@ val clueFixtures: List<ClueFixture> = listOf(
     ClueFixture("the name fits a card that isn't in the set that was read", "Aven Mindcensor Seer", "MOM • EN", "dom/55", autoAccept = false, language = "en"),
     ClueFixture("only half the name", "Lightning", null, "soi/170", autoAccept = false),
     ClueFixture("a split card read in full", "Fire // Ice", "290/303 U\nMH2 • EN", "mh2/290", autoAccept = true, language = "en"),
-    ClueFixture("a collector line the catalog doesn't know, name clean", "Llanowar Elves", "999/999 C\nDOM • EN", "dom/168", autoAccept = true, language = "en"),
+    ClueFixture("a number the set doesn't have, name clean", "Llanowar Elves", "999/999 C\nDOM • EN", "dom/168", autoAccept = false, language = "en"),
     ClueFixture("nothing legible", null, null, null, autoAccept = false),
     ClueFixture("text that is no card", "Zzzzqqq Xxxxwww", "™ & © Wizards", null, autoAccept = false),
 )
diff --git a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt
--- a/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt
+++ b/shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/resolver/ResolverTest.kt
@@ -176,6 +176,23 @@ class ResolverTest {
         assertEquals(setOf(ikoria, ixalan), reading.candidates.map { it.printing }.toSet())
     }
 
+    @Test
+    fun aCardAndItsArtSeriesTwinAreToldApartByTheCollectorLineEvenWhenTheNameIsMisread() = runTest {
+        // Recorded: art printed over the name gave "The Tieorisrce Beleren"; the Art Series card has the same name.
+        val jace = aPrinting(90, name = "The Theorist, Jace Beleren", oracle = 90, setCode = "fra", collectorNumber = "363")
+        val jaceRegular = aPrinting(91, name = "The Theorist, Jace Beleren", oracle = 90, setCode = "fra", collectorNumber = "43")
+        val artCard = aPrinting(92, name = "The Theorist, Jace Beleren // The Theorist, Jace Beleren", oracle = 91, setCode = "afra", collectorNumber = "47", isArtSeries = true)
+        val names = listOf(CardName(jace.oracleId, jace.name), CardName(artCard.oracleId, artCard.name), CardName(artCard.oracleId, "The Theorist, Jace Beleren"))
+        val store = FakeCatalogStore(printings = listOf(jace, jaceRegular, artCard), names = names)
+        val reader = NameClueReader(TrigramNameMatcher(names))
+        val parser = CollectorLineParser(setOf(SetCode.of("fra"), SetCode.of("afra")))
+
+        val reading = Resolver(store).resolve(Clues(reader.read(TextReading("The Tieorisrce Beleren", 0.74)), parser.parse("MO363\nFRA EN MILES loHNSTON", 0.68)))
+
+        assertEquals(jace, reading.best?.printing)
+        assertTrue(reading.autoAccept)
+    }
+
     @Test
     fun aTieByNameIsNotBrokenByTheCollectorLine() = runTest {
         val name = nameClue(ikoria to 0.722, ixalan to 0.722)
@@ -234,8 +251,12 @@ class ResolverTest {
     }
 
     @Test
-    fun theSetAloneAcceptsWhenTheCardHasOnePrintingInIt() = runTest {
-        assertTrue(resolve("Llanowar Elves", "DOM • EN").autoAccept)
+    fun aSetWithoutItsNumberNeverPicksAPrintingByItself() = runTest {
+        // Llanowar Elves has one printing in DOM, but one misread character makes a set code its sibling's.
+        val oneInTheSet = resolve("Llanowar Elves", "DOM • EN")
+        assertFalse(oneInTheSet.autoAccept)
+        assertEquals(FixtureCatalog.elves, oneInTheSet.best?.printing)
+        assertEquals(0.7, oneInTheSet.confidence, absoluteTolerance = 1e-9)
 
         val twoInTheSet = resolve("Invasion of Zendikar", "MOM • EN")
         assertFalse(twoInTheSet.autoAccept)
@@ -243,6 +264,44 @@ class ResolverTest {
         assertEquals(listOf(FixtureCatalog.invasion, FixtureCatalog.invasionShowcase), twoInTheSet.candidates.map { it.printing })
     }
 
+    @Test
+    fun anArtistCreditReadAsASetCodeAcceptsNothing() = runTest {
+        // Only the artist's credit is legible. Credits are in small capitals, so "RAVEN" reads as the set RAV glued to
+        // EN, where Remand has one printing.
+        val remandRav = aPrinting(70, name = "Remand", oracle = 70, setCode = "rav", collectorNumber = "63", releasedAt = "2005-10-07")
+        val remandMm2 = aPrinting(71, name = "Remand", oracle = 70, setCode = "mm2", collectorNumber = "56", releasedAt = "2015-05-22")
+        val store = FakeCatalogStore(printings = listOf(remandRav, remandMm2), names = listOf(CardName(remandRav.oracleId, "Remand")))
+        val parser = CollectorLineParser(setOf(SetCode.of("rav"), SetCode.of("mm2")))
+        val reader = NameClueReader(TrigramNameMatcher(store.names))
+
+        val reading = Resolver(store).resolve(Clues(reader.read(TextReading("Remand", 0.9)), parser.parse("> RAVEN MIMURA", 0.9)))
+
+        assertEquals(remandRav, reading.best?.printing)
+        assertFalse(reading.autoAccept)
+    }
+
+    @Test
+    fun aCardPrintedOnceIsStillAcceptedWhenItsSetWasReadWithoutTheNumber() = runTest {
+        assertTrue(resolve("Aven Mindcensor Seer", "DOM • EN").autoAccept)
+    }
+
+    @Test
+    fun aNameOneLetterFromAnotherCardsIsNotAcceptedOnTheNameAlone() = runTest {
+        // Both cards were printed once. "Blight" misread as "Flight" is an exact name of the wrong card.
+        val flight = aPrinting(80, name = "Flight", oracle = 80, setCode = "lea", collectorNumber = "58", releasedAt = "1993-08-05")
+        val blight = aPrinting(81, name = "Blight", oracle = 81, setCode = "leg", collectorNumber = "89", releasedAt = "1994-06-01")
+        val seer = FixtureCatalog.seer
+        val store = FakeCatalogStore(printings = listOf(flight, blight, seer), names = listOf(flight, blight, seer).map { CardName(it.oracleId, it.name) })
+        val reader = NameClueReader(TrigramNameMatcher(store.names))
+
+        val short = Resolver(store).resolve(Clues(name = reader.read(TextReading("Flight", 0.9))))
+        assertEquals(flight, short.best?.printing)
+        assertFalse(short.autoAccept)
+
+        // A name with no such neighbour is accepted as before.
+        assertTrue(Resolver(store).resolve(Clues(name = reader.read(TextReading("Aven Mindcensor Seer", 0.9)))).autoAccept)
+    }
+
     @Test
     fun aSetTheCardIsNotInIsAContradictionNotAConfirmation() = runTest {
         val reading = resolve("Aven Mindcensor Seer", "MOM • EN")
@@ -371,4 +430,55 @@ class ResolverTest {
         assertFalse(strict.resolve(Clues(name = nameClue(FixtureCatalog.bolt2x2 to 1.0), collector = collectorClue("2x2", "117"))).autoAccept)
         assertFailsWith<IllegalArgumentException> { Resolver.Config(nameWeight = 0.0, collectorWeight = 0.0) }
     }
+
+    @Test
+    fun aNameThatWasNotPlacedIsNotAcceptedAlone() = runTest {
+        // Printed once and read exactly, but nothing showed the line is the card's name and not a flavour text's attribution.
+        val name = nameReader.read(TextReading("Aven Mindcensor Seer", 0.9))
+
+        val alone = resolver.resolve(Clues(name = name, placed = false))
+        assertFalse(alone.autoAccept)
+        assertEquals("dom/55", alone.best?.printing?.key)
+        // A collector line that names the same printing still confirms it.
+        assertTrue(resolver.resolve(Clues(name = name, collector = collectorClue("dom", "55"), placed = false)).autoAccept)
+    }
+
+    @Test
+    fun twoCardsCollectorLinesInThePictureAcceptNothing() = runTest {
+        val name = nameReader.read(TextReading("Aven Mindcensor Seer", 0.9))
+
+        val reading = resolver.resolve(Clues(name = name, collector = collectorClue("dom", "55"), crowded = true))
+
+        assertFalse(reading.autoAccept)
+        assertEquals("dom/55", reading.best?.printing?.key)
+    }
+
+    @Test
+    fun aNearTwinTheNameIndexKnowsOfBlocksTheNameAlone() = runTest {
+        // "Hex" isn't among the candidates: the index said it exists.
+        val vex = aPrinting(90, name = "Vex", oracle = 90, setCode = "inv", collectorNumber = "84", releasedAt = "2000-10-02")
+        val invasion = Resolver(FakeCatalogStore(printings = listOf(vex)))
+        val name = NameClue("Vex", listOf(NameCandidate(vex.oracleId, "Vex", 1.0)), 0.9)
+
+        assertTrue(invasion.resolve(Clues(name = name)).autoAccept)
+        assertFalse(invasion.resolve(Clues(name = name.copy(bestHasNearTwin = true))).autoAccept)
+    }
+
+    @Test
+    fun cardsThatShareANameDoNotCrowdOutAnotherNameTheTextCouldBe() = runTest {
+        // The card is Creativity, #238; its number was read as 237, which is Conviction. Conviction has two tokens
+        // of the same name, and the three of them must not fill every place the name's candidates have.
+        val conviction = aPrinting(91, name = "Conviction", oracle = 91, setCode = "cmm", collectorNumber = "237")
+        val tokenA = aPrinting(92, name = "Conviction", oracle = 92, setCode = "tcmm", collectorNumber = "1")
+        val tokenB = aPrinting(93, name = "Conviction", oracle = 93, setCode = "acmm", collectorNumber = "1")
+        val creativity = aPrinting(94, name = "Creativity", oracle = 94, setCode = "cmm", collectorNumber = "238")
+        val masters = Resolver(FakeCatalogStore(printings = listOf(conviction, tokenA, tokenB, creativity)))
+
+        val reading = masters.resolve(
+            Clues(name = nameClue(conviction to 0.8, tokenA to 0.8, tokenB to 0.8, creativity to 0.8), collector = collectorClue("cmm", "237")),
+        )
+
+        assertFalse(reading.autoAccept)
+        assertTrue(creativity in reading.candidates.map { it.printing })
+    }
 }
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ResolverTest*' --console=plain`
Expected: FAIL. `everyFixtureResolvesAsItSays` names the two changed fixtures, and `aSetWithoutItsNumberNeverPicksAPrintingByItself`, `anArtistCreditReadAsASetCodeAcceptsNothing`, `aNameOneLetterFromAnotherCardsIsNotAcceptedOnTheNameAlone`, `aCardAndItsArtSeriesTwinAreToldApartByTheCollectorLineEvenWhenTheNameIsMisread`, `aNameThatWasNotPlacedIsNotAcceptedAlone`, `twoCardsCollectorLinesInThePictureAcceptNothing`, `aNearTwinTheNameIndexKnowsOfBlocksTheNameAlone` and `cardsThatShareANameDoNotCrowdOutAnotherNameTheTextCouldBe` fail: nine tests in all. `aCardPrintedOnceIsStillAcceptedWhenItsSetWasReadWithoutTheNumber` already passes: it pins what must not change.

- [ ] **Step 3: Change the resolver**

```diff
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/resolver/Resolver.kt
@@ -7,7 +7,10 @@ import dev.edulpn.cardscanner.domain.catalog.PrintingId
 import dev.edulpn.cardscanner.domain.scan.ScanCandidate
 import dev.edulpn.cardscanner.domain.scan.ScanReading
 import dev.edulpn.cardscanner.recognition.clues.CollectorClue
+import dev.edulpn.cardscanner.recognition.clues.NameCandidate
 import dev.edulpn.cardscanner.recognition.clues.NameClue
+import dev.edulpn.cardscanner.recognition.names.NameNormalizer
+import dev.edulpn.cardscanner.recognition.names.osaDistance
 
 /**
  * Turns the clues read off one card into ranked printings (spec §5.6).
@@ -22,16 +25,19 @@ import dev.edulpn.cardscanner.recognition.clues.NameClue
  *   printing's card out**: sets number their cards alphabetically, so one misread digit usually names a neighbour with
  *   a similar name. The name picks a card out when it is the name's best card and either the name was read exactly
  *   (a tie then counts: cards that share a name, such as Unstable's variants, are told apart only by the collector
- *   line) or every other card the name could be scores clearly lower. Otherwise, and for a printing
+ *   line) or every other card the name could be scores clearly lower. A card that goes by the same name as the
+ *   line's card (an Art Series card, a token's twin) isn't another card the name could be. Otherwise, and for a printing
  *   that matches only the set or only the number, it is [Config.partialAgreement]. It is also 1.0 when the name is
- *   read exactly and this is the **only printing that fits** what was read: then there is nothing left for a
- *   collector line to tell apart. Not when the collector line names a printing of another card than the name's:
- *   then each has half support and both go to review.
+ *   read exactly and the card was **printed only once**: then there is nothing left for a collector line to tell
+ *   apart. Not when the collector line speaks against that printing, not when
+ *   another card's name is one character away, and not when the name wasn't found where a card's name is
+ *   ([Clues.placed]).
  *
- * So a card is accepted without asking in two cases: the collector line names a printing of the card the name picks
- * out, or the name is exact and only one printing fits. A name alone can't choose between a card's printings, and a
- * collector line alone may be one misread digit away from another card; both go to review with the best guesses
- * first.
+ * So a card is accepted without asking in two cases: the collector line's set and number name a printing of the card
+ * the name picks out, or the name is exact and the card has a single printing. A name alone can't choose between a
+ * card's printings, a set without its number or a number without its set can't either, and a collector line alone
+ * may be one misread digit away from another card; all of those go to review with the best guesses first. So does
+ * everything read off a picture that showed more than one card can ([Clues.crowded]).
  */
 class Resolver(
     private val catalog: CatalogStore,
@@ -75,7 +81,13 @@ class Resolver(
         val named: Printing? = collector?.let { clue ->
             if (clue.setCode != null && clue.collectorNumber != null) catalog.printingAt(clue.setCode, clue.collectorNumber) else null
         }
-        val nameScores: Map<OracleId, Double> = name?.candidates.orEmpty().take(config.maxNameCards).associate { it.oracleId to it.score }
+        // The best few names, with every card that goes by one of them: an Art Series card or a token shares its
+        // card's name, and must not take the place of another name the text could be.
+        val nameCards: List<NameCandidate> = name?.candidates.orEmpty().let { all ->
+            val considered = all.map { it.name }.distinct().take(config.maxNameCards)
+            all.filter { it.name in considered }
+        }
+        val nameScores: Map<OracleId, Double> = nameCards.associate { it.oracleId to it.score }
         val printingsByCard: Map<OracleId, List<Printing>> = nameScores.keys.associateWith { catalog.printingsOf(it) }
 
         val pool = LinkedHashMap<PrintingId, Printing>()
@@ -83,15 +95,18 @@ class Resolver(
         printingsByCard.values.forEach { printings -> printings.forEach { pool.getOrPut(it.id) { it } } }
         if (pool.isEmpty()) return ScanReading(emptyList(), 0.0, collector?.language, autoAccept = false)
 
-        val onlyFit = onlyPrintingThatFits(name, collector, named, printingsByCard)
+        val onlyFit = if (clues.placed) onlyPrintingThatFits(name, collector, named, printingsByCard) else null
         // The collector line's printing only counts as confirmed when the name picks its card out: it is the name's best
         // card, and either the name was read exactly or every other card the name could be trails clearly. Otherwise a
         // number one digit off could be naming a neighbour the name fits just as well.
         val namePicksNamedOut = named == null || name == null || run {
             val top = nameScores.values.maxOrNull() ?: 0.0
             val namedScore = nameScores[named.oracleId] ?: 0.0
-            namedScore == top && (top >= config.exactName ||
-                nameScores.all { (card, score) -> card == named.oracleId || score < top - config.nameMargin })
+            // A card that goes by the very same name (an Art Series card and the card it shows, a token and its twin)
+            // is no rival reading of the text: between those two only the collector line can tell, and it has.
+            val namedAs = name.candidates.firstOrNull { it.oracleId == named.oracleId }?.name
+            val rivals = nameCards.filter { it.oracleId != named.oracleId && it.name != namedAs }
+            namedScore == top && (top >= config.exactName || rivals.all { it.score < top - config.nameMargin })
         }
         val weightSum = config.nameWeight + config.collectorWeight
         val ranked = pool.values.map { printing ->
@@ -109,19 +124,22 @@ class Resolver(
 
         val candidates = withEveryCard(ranked)
         val confidence = candidates.first().score
-        return ScanReading(candidates, confidence, collector?.language, autoAccept = confidence >= config.autoAcceptThreshold)
+        return ScanReading(candidates, confidence, collector?.language, autoAccept = !clues.crowded && confidence >= config.autoAcceptThreshold)
     }
 
     /**
-     * When the name was read exactly: the card's one printing, or its one printing in the set that was read. Null
-     * when several fit, when the card isn't in the set that was read (then the clues contradict each other), or when
-     * the collector line (set and number) names a printing of another card than the name's: a name misread into a
-     * card that happens to have one printing in the set must not overrule a line that reads cleanly.
+     * When the name was read exactly and its card was printed only once: that printing. Then there is nothing for a
+     * collector line to tell apart. Null when the card has several printings, when the collector line speaks against
+     * the printing (it names a set the card isn't in, or a printing of another card: a name misread into a card
+     * that happens to be printed once must not overrule a line that reads cleanly), or when another card's name is
+     * one character away ("Flight" and "Blight"): then one misread letter is all that
+     * separates two cards, and nothing here would notice it. The name index is asked for such a neighbour
+     * ([NameClue.bestHasNearTwin]); the candidates are checked too, for clues built without one.
      *
-     * The number can't confirm a printing here. With the set, a number that named one of these printings is already
-     * the collector line's printing; without the set it proves nothing, because much-reprinted cards have printings
-     * a digit apart. It can only speak against: a number that is another printing's of the same card means the set
-     * was misread (a sibling set, such as one Commander year for another), so nothing fits.
+     * A set code read without its number confirms nothing, and neither does a number read without its set. A card
+     * with several printings in different sets has one printing in the set that was read, but one misread character
+     * turns a set code into its sibling (`C13` into `C18`), and much-reprinted cards sit in many sibling sets. Only a
+     * set and number that together name a printing can choose between a card's printings.
      */
     private fun onlyPrintingThatFits(
         name: NameClue?,
@@ -133,16 +151,14 @@ class Resolver(
         val top = candidates.firstOrNull() ?: return null
         if (top.score < config.exactName) return null
         if (candidates.size > 1 && candidates[1].score > top.score - config.nameMargin) return null
+        val topKey = NameNormalizer.matchKey(top.name)
+        if (name?.bestHasNearTwin == true || candidates.drop(1).any { osaDistance(topKey, NameNormalizer.matchKey(it.name)) <= 1 }) return null
         // A line that names a printing of another card than the name's is half support each, not a confirmation.
         if (named != null && named.oracleId != top.oracleId) return null
 
-        val printings = printingsByCard[top.oracleId].orEmpty()
-        val fitting = collector?.setCode?.let { set -> printings.filter { it.setCode == set } } ?: printings
-        val only = fitting.singleOrNull() ?: return null
-        val numberIsAnotherPrintings = collector?.collectorNumber?.let { number ->
-            only.collectorNumber != number && printings.any { it.collectorNumber == number }
-        } ?: false
-        return if (numberIsAnotherPrintings) null else only.id
+        val only = printingsByCard[top.oracleId].orEmpty().singleOrNull() ?: return null
+        if (collector?.setCode != null && collector.setCode != only.setCode) return null
+        return only.id
     }
 
     /**
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ResolverTest*' --console=plain`
Expected: BUILD SUCCESSFUL, every M2a resolver test included. In particular `aNameThatFitsTwoCardsEquallyDoesNotAcceptTheOneTheCollectorLineNames`, `aNumberOneDigitOffNeverBringsInTheNeighbouringCard` and `aTieByNameIsNotBrokenByTheCollectorLine` still pass: the Art Series rule let nothing else through.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (556 JVM tests once Task 1 is merged).

```bash
git add shared/recognition
git commit -m "A set code without its number confirms nothing, and a name one letter off isn't enough"
```

---

### Task 3: Card templates and the clue extractor

The text reader returns every line in the picture. This task decides which line is the name and which the collector line (spec §5.2), for a card lying either way up (§5.1).

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/TextLine.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/CardTemplate.kt`
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/ClueExtractor.kt`
- Modify: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/ClueExtractorTest.kt`

**Interfaces:**
- Consumes: M2a's `Region`, `NameClueReader`, `CollectorLineParser`, `TextReading`, `Clues` (with Task 1's `placed` and `crowded`), and the burst votes `NameClueReader.read(List<TextReading>)` and `CollectorLineParser.parse(List<TextReading>)`; Task 1's `parseNumberOfTotal`.
- Produces:
  - `data class TextLine(val text: String, val box: Region, val confidence: Double)`
  - `data class CardTemplate(id, nameBars, sidewaysNames, collectorLine, collectorStyle, art)`, `enum class CollectorStyle { SET_AND_NUMBER, NUMBER_OF_TOTAL }`, `object CardTemplates { STANDARD, OLD_FRAME, SPLIT, ALL }`
  - `class ClueExtractor(names: NameClueReader, collectorLines: CollectorLineParser, templates: List<CardTemplate> = CardTemplates.ALL)` with `fun extract(frames: List<List<TextLine>>): Extraction?` and `data class Extraction(clues, template, upsideDown, score)`
  - `fun CollectorLineParser.parseNumberOfTotal(readings: List<TextReading>): CollectorClue?`

**Rules these encode:**
- **Regions are measured inside the text, not inside the picture.** Each frame's lines are re-measured inside the rectangle they cover together. On a card that is the printed area from the name down to the collector line, wherever the card lies and however large it is. This is what makes one set of regions work for a card held to the guide by hand, a card on the tray floor a quarter of the picture off the middle, and a card on a full tray.
- **Too little text can't be placed.** When the text covers less than a quarter of the picture's height (glare left one or two lines), nothing says where on the card a line is. Every line is then tried as the name and as the collector line, and what it says decides.
- **Three templates cover the five frames of §5.2,** as measured on the owner's cards:
  - `standard`: the name in the top 12 %, the collector line in the bottom 8 % on the left. It read the 2018, 2020, 2025 and 2026 layouts, a borderless card, an expedition frame with its type line at the bottom, a showcase card with art over its name, and a full-art land. Adventure and double-faced cards print the same two places.
  - `old-frame`: the same name band; the collector band runs the whole width and is read as `141/350` only.
  - `split`: names running up the left side, the first half's below the second's. Only sideways lines are names.
- **Which end is up is decided first, and only by what stands at a card's bottom (§5.1):** a collector line with its set code or an old frame's `51/306` in a template's collector band, and the copyright line ("Wizards of the Coast") or an old frame's "Illus." credit in the lower half. The way with more of these is the way the card lies. How well a line fits a card's name never decides it: a flavour text's attribution at the bottom of an upright card names a card too (a recorded card's is "Meloku the Clouded Mirror"), and read as an upside-down card's name it was accepted in the plan review's probe.
- **With nothing at either end to go by, both ways are tried and the clues say `placed = false`.** That is also what text covering less than a quarter of the picture gets. The resolver then won't accept the name alone (Task 2).
- **A name is placed only when the text looks like one card from top to bottom.** The regions are measured inside the rectangle all the text covers, and that rectangle is the card's only if the text begins with the name and ends with a bottom line. So `placed` also needs: nothing wholly above the name's line (a sleeve's logo, a neighbour's bottom edge), nothing beside it but a mana cost (six characters at most: a neighbour's name bar, or the card's own name half read beside a neighbour's), nothing under it where a card has its art, down to 30 % of the text's height (a second name bar), and nothing wholly below the lowest bottom line (a neighbour's name bar). A split card's sideways names are never placed.
- **Within the way up that was decided, every template is tried;** the reading whose clues say most wins: the name's fit times the reader's confidence, plus the share of set, number and language that was read. Between equal readings the earlier template wins.
- **Which line in the name band is the name is decided by what it says.** A sleeve's logo, a mana cost read as its own line and a token's type are in the band too. The line that fits a card name best is the name. A second line that fits a card's name at 0.9 or better (another card's name bar in the picture) adds its card to the candidates, so two names that fit equally well are never settled by the order the lines came in.
- **What a card prints once, standing there twice, is two cards (`crowded = true`),** and the resolver then accepts nothing (Task 2). Counted per line: a line with a language (`EOC • EN`, and `PRM ★ EN` though PRM is no set), a number with its rarity on a short line in the bottom band (`R 0147`; elsewhere the mana cost and short rules lines can read `1 R`, `U 1` or `1/1 R`), the copyright line, and in the upper half the names of two different cards.
- **A bottom that is too much for one card is two cards as well:** a bottom at both ends (a neighbour's bottom edge above the name, or a card lying the other way round); a line wholly below the set-and-language line, which is a card's last; more than one row below the copyright line (frames since 2015 print it level with the number, above the set row, on cards without a power and toughness, so one row is allowed); more than three rows of text from the first bottom line down; and a line at the bottom standing wholly to the left of everything above it, where a card has no text (a neighbour's rows beside this card's). Pieces of three characters or fewer are left out of that last check: the card's own number read on its own (`3`, `322`) can start a digit's width left of the text above it when the card lies a little turned.
- **What these checks can't promise** is in the Decisions table: they catch what a second card adds that one card can't show, not a neighbour whose visible text fits inside what one card looks like. M2b's promise is for one card in the picture.
- **Text running the wrong way is never a name.** An upright card's rules text may name another card low on the left, where a split card's name runs, and a split card's sideways names land in the name band when the card is tried turned round. Upright templates take only lines wider than tall, the split template only lines taller than wide.
- **The collector band's lines are put back into rows.** `311` and `R` come back as two boxes side by side; they are joined left to right, so the parser sees `311 R`.

- [ ] **Step 1: Write the failing test**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/ClueExtractorTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Rarity
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClueExtractorTest {
    private val names = listOf("Sol Ring", "Lightning Bolt", "Fire // Ice", "Fire", "Ice", "Island", "Solemn Simulacrum")
        .mapIndexed { i, name -> CardName(oracleIdOf(if (name == "Fire" || name == "Ice") 3 else i + 1), name) }
    private val extractor = ClueExtractor(
        NameClueReader(TrigramNameMatcher(names)),
        CollectorLineParser(setOf("c21", "clb", "mh2", "m10").map(SetCode::of).toSet()),
    )

    private fun line(text: String, left: Double, top: Double, right: Double, bottom: Double, confidence: Double = 0.9) =
        TextLine(text, Region(left, top, right, bottom), confidence)

    /** A 2020+ card as the guide's cut-out shows it: the name at the top, rules text, the collector line at the bottom left. */
    private val solRing = listOf(
        line("Sol Ring 1", 0.15, 0.13, 0.6, 0.16),
        line("Artifact", 0.15, 0.55, 0.3, 0.58),
        line("Add two colorless mana.", 0.15, 0.65, 0.7, 0.68),
        line("U 0263", 0.13, 0.86, 0.25, 0.875),
        line("C21 • EN > Mike Bierek", 0.13, 0.88, 0.45, 0.895),
        line("TM & © 2021 Wizards of the Coast", 0.55, 0.88, 0.9, 0.895),
    )

    @Test
    fun readsTheNameAndTheCollectorLineOffAModernCard() {
        val extraction = assertNotNull(extractor.extract(listOf(solRing)))

        assertEquals("standard", extraction.template.id)
        assertEquals(false, extraction.upsideDown)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
        assertEquals(Language("en"), extraction.clues.collector?.language)
        assertTrue(extraction.clues.placed)
        assertEquals(false, extraction.clues.crowded)
    }

    @Test
    fun theCopyrightLineOnTheRightIsNotPartOfTheCollectorLine() {
        // Without the number line, the only number on the card is the copyright year.
        val extraction = assertNotNull(extractor.extract(listOf(solRing.filterNot { it.text == "U 0263" })))

        assertEquals("standard", extraction.template.id)
        assertNull(extraction.clues.collector?.collectorNumber)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
    }

    @Test
    fun aNumberAndItsRarityReadAsTwoPiecesAreOneLine() {
        val pieces = solRing.filterNot { it.text == "U 0263" } + listOf(line("263", 0.13, 0.86, 0.18, 0.875), line("U", 0.22, 0.861, 0.235, 0.874))

        val collector = assertNotNull(extractor.extract(listOf(pieces))).clues.collector

        assertEquals(CollectorNumber("263"), collector?.collectorNumber)
        assertEquals(Rarity.UNCOMMON, collector?.rarity)
    }

    @Test
    fun aCardLyingUpsideDownIsReadTurnedRound() {
        val turned = solRing.map { it.copy(box = Region(1 - it.box.right, 1 - it.box.bottom, 1 - it.box.left, 1 - it.box.top)) }

        val extraction = assertNotNull(extractor.extract(listOf(turned)))

        assertTrue(extraction.upsideDown)
        assertTrue(extraction.clues.placed)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
    }

    /** The flavour text's attribution, in the part of an upright card that is an upside-down card's name bar. */
    private val attribution = line("—Solemn Simulacrum", 0.3, 0.81, 0.7, 0.83)

    @Test
    fun aFlavourTextsAttributionIsNotAnUpsideDownCardsName() {
        // The collector line wasn't read and the name bar only poorly; the attribution reads perfectly. The copyright
        // line still says which end is the bottom.
        val glared = solRing.filterNot { it.text == "U 0263" || it.text.startsWith("C21") }
            .map { if (it.text == "Sol Ring 1") it.copy(confidence = 0.6) else it }

        val extraction = assertNotNull(extractor.extract(listOf(glared + attribution)))

        assertEquals(false, extraction.upsideDown)
        assertTrue(extraction.clues.placed)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun withNothingAtEitherEndToGoByTheNameIsNotPlaced() {
        // Neither the collector line nor the copyright line was read, so the attribution may be taken for the name.
        // What matters is that the clues say so, which keeps the resolver from accepting the name alone.
        val bare = solRing.filterNot { it.text == "U 0263" || it.text.startsWith("C21") || it.text.startsWith("TM") }

        val extraction = assertNotNull(extractor.extract(listOf(bare + attribution)))

        assertEquals(false, extraction.clues.placed)
    }

    @Test
    fun aSecondCardsCollectorLineInThePictureIsSaid() {
        val neighbour = line("CLB • EN > Someone Else", 0.13, 0.93, 0.45, 0.945)

        assertTrue(assertNotNull(extractor.extract(listOf(solRing + neighbour))).clues.crowded)
    }

    @Test
    fun whatACardPrintsOnceStandingThereTwiceIsTwoCards() {
        val second = mapOf(
            "the same set and language again" to line("C21 • EN > Someone Else", 0.13, 0.93, 0.45, 0.945),
            "a line with a language and no known set" to line("PRM ★ EN", 0.13, 0.93, 0.3, 0.945),
            "a number with its rarity" to line("R 0100", 0.13, 0.84, 0.25, 0.855),
            "a copyright line" to line("TM & © 2020 Wizards of the Coast", 0.55, 0.86, 0.9, 0.875),
            "a number row left of the card" to line("R 0100", 0.0, 0.86, 0.1, 0.875),
            "a set row left of the card" to line("C21 •", 0.0, 0.88, 0.1, 0.895),
            "a bottom at the other end" to line("124/269", 0.6, 0.1, 0.7, 0.115),
            "a line under the card's last" to line("Enchantment", 0.13, 0.93, 0.3, 0.945),
        )

        second.forEach { (what, extra) ->
            assertTrue(assertNotNull(extractor.extract(listOf(solRing + extra))).clues.crowded, what)
        }
    }

    @Test
    fun aCopyrightLineBesideTheNumberWithTheSetRowUnderItIsOneCard() {
        // Frames since 2015 print the copyright line level with the number on cards without a power and toughness.
        val level = solRing.map { if (it.text.startsWith("TM")) it.copy(box = Region(0.55, 0.86, 0.9, 0.875)) else it }

        val clues = assertNotNull(extractor.extract(listOf(level))).clues

        assertEquals(false, clues.crowded)
        assertTrue(clues.placed)
    }

    @Test
    fun aManaCostOrRulesLineThatReadsLikeANumberAndRarityIsNotASecondCard() {
        val cost = line("1 R", 0.75, 0.13, 0.85, 0.16)
        val rules = line("U 1", 0.15, 0.7, 0.22, 0.73)

        listOf(cost, rules).forEach { extra ->
            assertEquals(false, assertNotNull(extractor.extract(listOf(solRing + extra))).clues.crowded, extra.text)
        }
    }

    @Test
    fun moreRowsAtTheBottomThanACardHasAreTwoCards() {
        // No copyright line and no set code here: only the depth of the bottom says a second card's rows are there.
        val bottom = listOf(line("Illus. Mark Tedin", 0.3, 0.86, 0.6, 0.875), line("TM 1993 Wizards", 0.3, 0.88, 0.6, 0.895))
        val old = solRing.take(3) + bottom

        assertEquals(false, assertNotNull(extractor.extract(listOf(old))).clues.crowded)
        val deeper = old + listOf(line("Something", 0.13, 0.91, 0.3, 0.925), line("Something else", 0.13, 0.93, 0.3, 0.945))
        assertTrue(assertNotNull(extractor.extract(listOf(deeper))).clues.crowded)
    }

    @Test
    fun textAboveTheNameOrWhereTheArtIsMeansTheNameIsNotPlaced() {
        val logoAbove = line("ULTRA PRO", 0.3, 0.09, 0.5, 0.11)
        val underTheName = line("Somebody's", 0.15, 0.2, 0.4, 0.23)
        val besideTheName = line("Somebody's", 0.65, 0.13, 0.9, 0.16)

        listOf(logoAbove, underTheName, besideTheName).forEach { extra ->
            val clues = assertNotNull(extractor.extract(listOf(solRing + extra))).clues
            assertEquals(false, clues.placed, extra.text)
            assertEquals(false, clues.crowded, extra.text)
        }
    }

    @Test
    fun aSecondCardsNameFarAboveTheNameIsTwoCards() {
        // Too far above for both to be in the name bar: the card's own name is then outside it, and still a name.
        val farAbove = line("Lightning Bolt", 0.15, 0.03, 0.5, 0.06)

        assertTrue(assertNotNull(extractor.extract(listOf(solRing + farAbove))).clues.crowded)
    }

    @Test
    fun aSecondCardsNameInTheNameBarJoinsTheCandidates() {
        // Another card's name bar just above this card's: both lines are names, and neither may win by coming first.
        val above = line("Lightning Bolt", 0.15, 0.09, 0.5, 0.12)

        listOf(solRing + above, listOf(above) + solRing).forEach { lines ->
            val name = assertNotNull(assertNotNull(extractor.extract(listOf(lines))).clues.name)
            assertEquals(setOf("Lightning Bolt", "Sol Ring"), name.candidates.take(2).map { it.name }.toSet())
            assertTrue(name.candidates[1].score > 0.99)
        }
    }

    @Test
    fun aCardThatIsSmallAndOffCentreIsReadTheSame() {
        // The same card at 60 % of the size, in the picture's lower right: zoomed out in the stand.
        val small = solRing.map { it.copy(box = Region(0.35 + it.box.left * 0.6, 0.3 + it.box.top * 0.6, 0.35 + it.box.right * 0.6, 0.3 + it.box.bottom * 0.6)) }

        val extraction = assertNotNull(extractor.extract(listOf(small)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(CollectorNumber("263"), extraction.clues.collector?.collectorNumber)
        assertEquals(SetCode.of("c21"), extraction.clues.collector?.setCode)
    }

    @Test
    fun withOnlyOneLegibleLineWhatItSaysDecides() {
        // Glare left one line. Nothing says where on the card it is, so it is tried as the name and as the collector line.
        assertEquals("Sol Ring", assertNotNull(extractor.extract(listOf(listOf(line("Sol Ring", 0.4, 0.5, 0.6, 0.53))))).clues.name?.text)
        val collector = assertNotNull(extractor.extract(listOf(listOf(line("C21 • EN", 0.4, 0.5, 0.6, 0.53))))).clues.collector
        assertEquals(SetCode.of("c21"), collector?.setCode)
        assertEquals(false, assertNotNull(extractor.extract(listOf(listOf(line("Sol Ring", 0.4, 0.5, 0.6, 0.53))))).clues.placed)
    }

    @Test
    fun anOldFramesNumberIsReadFromAnywhereAlongTheBottom() {
        val bolt = listOf(
            line("Lightning Bolt", 0.15, 0.13, 0.5, 0.16),
            line("Instant", 0.15, 0.55, 0.3, 0.58),
            line("Christopher Moeller", 0.48, 0.86, 0.66, 0.88),
            line("TM & © 1993-2009 Wizards of the Coast LLC 146/249", 0.42, 0.89, 0.86, 0.905),
        )

        val extraction = assertNotNull(extractor.extract(listOf(bolt)))

        assertEquals("old-frame", extraction.template.id)
        assertEquals(CollectorNumber("146"), extraction.clues.collector?.collectorNumber)
        assertNull(extraction.clues.collector?.setCode)
    }

    @Test
    fun aSplitCardsNamesRunUpItsLeftEdge() {
        val fireIce = listOf(
            line("Fire", 0.14, 0.7, 0.19, 0.85),
            line("Ice", 0.14, 0.27, 0.19, 0.4),
            line("Fire deals 2 damage divided as you choose", 0.3, 0.55, 0.36, 0.9),
            line("U 0290", 0.13, 0.86, 0.25, 0.875),
            line("MH2 • EN", 0.13, 0.88, 0.3, 0.895),
        )

        val extraction = assertNotNull(extractor.extract(listOf(fireIce)))

        assertEquals("split", extraction.template.id)
        assertEquals("Fire", extraction.clues.name?.candidates?.first()?.name)
        assertEquals(SetCode.of("mh2"), extraction.clues.collector?.setCode)
    }

    @Test
    fun sidewaysTextIsNeverAnUprightCardsName() {
        // What ML Kit read off a split card lying well right of the guide: turned half round, "Fire" lands in the top band.
        val fireIce = listOf(line("Fire", 0.4, 0.74, 0.45, 0.88), line("Ice", 0.4, 0.34, 0.45, 0.47), line("MH2 • EN", 0.38, 0.94, 0.6, 0.955))

        val extraction = assertNotNull(extractor.extract(listOf(fireIce)))

        assertEquals("split", extraction.template.id)
        assertEquals(false, extraction.upsideDown)
    }

    @Test
    fun anUprightCardsRulesTextIsNeverASplitCardsName() {
        // The rules text names another card, low on the left: where a split card's first name runs.
        val tutor = solRing + line("Sol Ring", 0.15, 0.7, 0.4, 0.73)
        val named = tutor.map { if (it.text == "Sol Ring 1") it.copy(text = "Lightning Bolt") else it }

        val extraction = assertNotNull(extractor.extract(listOf(named)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Lightning Bolt", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun rulesTextThatNamesAnotherCardIsNotTheName() {
        // "Sol Ring" appears in the text box of a card whose own name bar was glared out.
        val glared = listOf(
            line("Search your library for Sol Ring", 0.15, 0.65, 0.8, 0.68),
            line("C 0146", 0.13, 0.86, 0.25, 0.875),
            line("M10 • EN", 0.13, 0.88, 0.3, 0.895),
        )

        val extraction = assertNotNull(extractor.extract(listOf(glared)))

        assertNull(extraction.clues.name)
        assertEquals(CollectorNumber("146"), extraction.clues.collector?.collectorNumber)
    }

    @Test
    fun theLineThatIsACardsNameWinsOverOtherTextInTheNameBand() {
        // A sleeve's logo just above the name and the mana cost read as a line of its own, both inside the name bar.
        val sleeved = solRing.map { if (it.text == "Sol Ring 1") it.copy(text = "Sol Ring") else it } +
            listOf(line("ULTRA PRO", 0.3, 0.115, 0.5, 0.128), line("3e0", 0.75, 0.13, 0.85, 0.16))

        val extraction = assertNotNull(extractor.extract(listOf(sleeved)))

        assertEquals("standard", extraction.template.id)
        assertEquals("Sol Ring", extraction.clues.name?.text)
    }

    @Test
    fun aBurstsFramesVoteOnWhatTheySay() {
        val misread = solRing.map { if (it.text == "Sol Ring 1") it.copy(text = "Solemn Simulacrum") else it }

        val extraction = assertNotNull(extractor.extract(listOf(solRing, misread, solRing)))

        assertEquals("Sol Ring", extraction.clues.name?.candidates?.first()?.name)
    }

    @Test
    fun aPictureWithNoCardTextGivesNothing() {
        assertNull(extractor.extract(listOf(emptyList())))
        assertNull(extractor.extract(listOf(listOf(line("zzzz qqqq", 0.2, 0.4, 0.6, 0.45)))))
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ClueExtractorTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'ClueExtractor'` and `Unresolved reference 'TextLine'`.

- [ ] **Step 3: Write the line type, the templates and the extractor**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/TextLine.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.image.Region

/**
 * One line of text a text reader found in a picture of a card, and where: [box] is in fractions of the picture, like
 * every [Region].
 */
data class TextLine(
    val text: String,
    val box: Region,
    /** How sure the text reader was of [text], 0.0 to 1.0. */
    val confidence: Double,
)
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/CardTemplate.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.image.Region

/**
 * Where one kind of card frame prints what recognition reads (spec §5.2).
 *
 * The regions are measured inside the rectangle the card's text covers, from the top of its first line to the bottom
 * of its last: on a card that is the printed area from the name down to the collector line. Until the card's outline
 * is detected (M2c) nothing else says where the card is in the picture; the guide on the scan screen only gets it
 * roughly there. The regions are bands, not tight boxes: which line in a band is the name is decided by what the line
 * says.
 */
data class CardTemplate(
    val id: String,
    /** Where the card's name can be. A frame with two names (a split card's halves) has two. */
    val nameBars: List<Region>,
    /** True when the names are printed sideways, running up the card: then only lines taller than wide are names. */
    val sidewaysNames: Boolean = false,
    /** Where the collector line is printed; null on frames that have none. */
    val collectorLine: Region?,
    val collectorStyle: CollectorStyle,
    /** The art box: nothing reads it until the art clue (M3), but glare is measured there too (spec §5.4). */
    val art: Region,
)

/** What a frame's collector line holds. */
enum class CollectorStyle {
    /** 2015 and later: the number and rarity over the set code and language, at the bottom left. */
    SET_AND_NUMBER,

    /** Before 2015: only `141/350`, after the artist or the copyright line. No set code, no language. */
    NUMBER_OF_TOTAL,
}

/** The frames of spec §5.2. Between templates that read a card equally well, the first wins. */
object CardTemplates {
    /**
     * 2015 and later, and every frame built on it: borderless and showcase cards, full-art lands, adventure cards
     * and the faces of double-faced cards all print the name on top and the collector line at the bottom left.
     */
    val STANDARD = CardTemplate(
        id = "standard",
        nameBars = listOf(Region(0.0, 0.0, 1.0, 0.12)),
        collectorLine = Region(0.0, 0.92, 0.62, 1.0),
        collectorStyle = CollectorStyle.SET_AND_NUMBER,
        art = Region(0.0, 0.07, 1.0, 0.55),
    )

    /** Before 2015: the name on top; the collector number, where there is one, somewhere along the bottom. */
    val OLD_FRAME = CardTemplate(
        id = "old-frame",
        nameBars = listOf(Region(0.0, 0.0, 1.0, 0.12)),
        collectorLine = Region(0.0, 0.9, 1.0, 1.0),
        collectorStyle = CollectorStyle.NUMBER_OF_TOTAL,
        art = Region(0.0, 0.07, 1.0, 0.55),
    )

    /**
     * Split cards: two halves printed sideways, each with its name running up the left side of the card. The first
     * half's name (the one the card is filed under) is the lower one.
     */
    val SPLIT = CardTemplate(
        id = "split",
        nameBars = listOf(Region(0.0, 0.5, 0.3, 1.0), Region(0.0, 0.0, 0.3, 0.5)),
        sidewaysNames = true,
        collectorLine = Region(0.0, 0.92, 0.62, 1.0),
        collectorStyle = CollectorStyle.SET_AND_NUMBER,
        art = Region(0.2, 0.0, 0.6, 1.0),
    )

    val ALL: List<CardTemplate> = listOf(STANDARD, OLD_FRAME, SPLIT)
}
```

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/regions/ClueExtractor.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.clues.CollectorClue
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClue
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.clues.TextReading
import dev.edulpn.cardscanner.recognition.clues.parse
import dev.edulpn.cardscanner.recognition.clues.parseNumberOfTotal
import dev.edulpn.cardscanner.recognition.clues.read
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.resolver.Clues

/**
 * Reads the clues off a card's text (spec §5.2, §5.5). The text reader read the whole picture; this decides which
 * lines are the name and which the collector line, by trying every template and keeping the reading the clues are
 * surest of.
 *
 * Which way up the card lies (spec §5.1) is decided first, and only by what stands at a card's bottom: a collector
 * line with its set code, an old frame's "number/total", the copyright line, or an old frame's "Illus." credit. How well a line fits a card's name
 * never decides it: a flavour text's attribution at the bottom of an upright card names a card too ("—Meloku the
 * Clouded Mirror"), and read as an upside-down card's name it would be accepted. With nothing at either end to go
 * by, both ways are tried and the clues say so ([Clues.placed]), which keeps the name from being accepted alone.
 *
 * Until the card's outline is found (M2c), nothing here knows where the card ends, so another card's text in the
 * picture is told only by what a single card can't show ([Clues.crowded]): a card prints its name, its language
 * line, its number with the rarity and its copyright line once each; it has a bottom at one end only, at most
 * [MAX_BOTTOM_ROWS] rows deep, with at most its set row under the copyright line and nothing under the set row; and
 * nothing at its bottom stands left of all its other text. And a card's text runs from its name to its bottom line,
 * with only the mana cost beside the name and the art under it: when anything stands above, beside or under the
 * name, or below the bottom line, the name isn't taken as placed ([Clues.placed]).
 *
 * Build a new extractor, with a new name reader and parser, after a catalog swap.
 */
class ClueExtractor(
    private val names: NameClueReader,
    private val collectorLines: CollectorLineParser,
    private val templates: List<CardTemplate> = CardTemplates.ALL,
) {
    /** What one template made of the card. */
    data class Extraction(val clues: Clues, val template: CardTemplate, val upsideDown: Boolean, val score: Double)

    /**
     * One line of text, placed for the templates: [box] is measured inside the rectangle the card's text covers
     * (see [CardTemplate]), or null when the picture held too little text to tell where the card is.
     */
    private class Placed(val text: String, val confidence: Double, val box: Region?, val sideways: Boolean) {
        fun turnedHalfRound() = Placed(text, confidence, box?.let { Region(1.0 - it.right, 1.0 - it.bottom, 1.0 - it.left, 1.0 - it.top) }, sideways)

        /** True when the line's middle is inside [region]. A line that couldn't be placed fits every region. */
        fun fits(region: Region): Boolean {
            val box = box ?: return true
            val x = (box.left + box.right) / 2
            val y = (box.top + box.bottom) / 2
            return x >= region.left && x <= region.right && y >= region.top && y <= region.bottom
        }
    }

    /** [frames] holds each frame of one capture's burst: the lines the text reader found in it. Null when no template reads anything. */
    fun extract(frames: List<List<TextLine>>): Extraction? {
        val asItLies = frames.map(::place)
        val turned = asItLies.map { lines -> lines.map { it.turnedHalfRound() } }
        val uprightAnchors = bottomAnchors(asItLies)
        val turnedAnchors = bottomAnchors(turned)
        // Equal counts say nothing: none either way, lines that couldn't be placed, or two cards lying head to foot.
        val known = uprightAnchors != turnedAnchors
        val orientations = listOfNotNull(
            (false to asItLies).takeIf { !known || uprightAnchors > turnedAnchors },
            (true to turned).takeIf { !known || turnedAnchors > uprightAnchors },
        )
        var best: Extraction? = null
        for ((upsideDown, orientation) in orientations) {
            for (template in templates) {
                val extraction = read(orientation, template, upsideDown) ?: continue
                if (best == null || extraction.score > best.score) best = extraction
            }
        }
        if (best == null) return null
        val lines = if (best.upsideDown) turned else asItLies
        // A bottom at both ends is two cards: one lying the other way round, or a neighbour's bottom edge above this card.
        val crowded = (uprightAnchors > 0 && turnedAnchors > 0) || lines.any(::holdsTwoCards)
        val placed = known && !best.template.sidewaysNames && lines.all { runsFromNameToBottom(it, best.clues.name) }
        return best.copy(clues = best.clues.copy(placed = placed, crowded = crowded))
    }

    /**
     * How much of what stands at a card's bottom is at the bottom of [frames]: a collector line that names a set (or
     * an old frame's "number/total") in a template's collector region, and the copyright line or an old frame's
     * artist credit in the lower half.
     */
    private fun bottomAnchors(frames: List<List<Placed>>): Int {
        val collectorLine = templates.any { template -> collectorIn(frames, template)?.let { it.setCode != null || template.collectorStyle == CollectorStyle.NUMBER_OF_TOTAL } == true }
        val bottomLine = frames.any { lines ->
            lines.any { line -> !line.sideways && line.box != null && (line.box.top + line.box.bottom) / 2 > 0.5 && BOTTOM_LINE.containsMatchIn(line.text) }
        }
        return (if (collectorLine) 1 else 0) + (if (bottomLine) 1 else 0)
    }

    /**
     * True when [lines] hold something a card prints once, twice: a line with its language (`EOC • EN`, `PRM ★ EN`),
     * a number with its rarity (`R 0147`) in the bottom band, the copyright line, or, in the upper half, the names of
     * two different cards. Also when the bottom is too deep or too wide for one card: a line stands wholly below the
     * set-and-language line, which is a card's last; more than one row stands below the copyright line (frames since
     * 2015 print it beside the number, above the set, on cards without a power and toughness); more than
     * [MAX_BOTTOM_ROWS] rows of text begin at the first bottom line; or a line in the bottom band stands wholly to
     * the left of everything above it, where a card has no text (a neighbour's collector rows beside this card's).
     * A piece of a few characters is left out of that last check: the card's own number, read on its own, can start
     * a digit's width left of the text above it when the card lies a little turned.
     */
    private fun holdsTwoCards(lines: List<Placed>): Boolean {
        val upright = lines.filterNot { it.sideways }
        val languageLines = upright.filter { collectorLines.parse(it.text)?.language != null }
        val copyrightLines = upright.filter { COPYRIGHT.containsMatchIn(it.text) }
        // Only in the bottom band: the mana cost and short rules lines can read like one (`1 R`, `U 1`, `1/1 R`).
        val numberLines = upright.filter { (it.box == null || (it.box.top + it.box.bottom) / 2 >= BOTTOM_STARTS) && isNumberWithRarity(it) }
        if (languageLines.size > 1 || copyrightLines.size > 1 || numberLines.size > 1) return true
        val lastLines = languageLines.filter(::namesSetAndLanguage).mapNotNull { it.box }
        if (lastLines.any { last -> upright.any { line -> line.box != null && line.box.top >= last.bottom } }) return true
        val boxes = upright.mapNotNull { it.box }
        // Under the copyright line a card has its set row at most.
        if (copyrightLines.mapNotNull { it.box }.any { copyright -> rows(boxes.filter { it.top >= copyright.bottom }) > 1 }) return true
        val leftMargin = boxes.filter { (it.top + it.bottom) / 2 < BOTTOM_STARTS }.minOfOrNull { it.left }
        val leftOfTheCard = upright.filter { line ->
            val box = line.box ?: return@filter false
            leftMargin != null && (box.top + box.bottom) / 2 >= BOTTOM_STARTS && box.right <= leftMargin && line.text.trim().length > MAX_PIECE_LENGTH
        }
        if (leftOfTheCard.isNotEmpty()) return true
        val firstBottomLine = (languageLines + copyrightLines + numberLines + upright.filter { BOTTOM_LINE.containsMatchIn(it.text) })
            .mapNotNull { it.box }.minByOrNull { it.top }
        if (firstBottomLine != null && rows(boxes.filter { it.top >= firstBottomLine.top }) > MAX_BOTTOM_ROWS) return true
        val named = upright.filter { it.box != null && (it.box.top + it.box.bottom) / 2 < 0.5 }
            .mapNotNull { line -> names.read(TextReading(line.text, line.confidence))?.candidates?.first() }
            .filter { it.score >= ALSO_A_NAME }
        return named.distinctBy { it.oracleId }.size > 1 && named.distinctBy { it.name }.size > 1
    }

    /** How many rows [boxes] stand in: boxes side by side are one row. */
    private fun rows(boxes: List<Region>): Int {
        var count = 0
        var rowBottom = Double.NEGATIVE_INFINITY
        for (box in boxes.sortedBy { it.top }) {
            if ((box.top + box.bottom) / 2 > rowBottom) count++
            rowBottom = maxOf(rowBottom, box.bottom)
        }
        return count
    }

    private fun namesSetAndLanguage(line: Placed): Boolean = collectorLines.parse(line.text)?.let { it.setCode != null && it.language != null } == true

    private fun isNumberWithRarity(line: Placed): Boolean =
        line.text.length <= MAX_NUMBER_ROW_LENGTH && collectorLines.parse(line.text)?.let { it.collectorNumber != null && it.rarity != null } == true

    /** A line only a card's bottom has: see [bottomAnchors]. */
    private fun isBottomLine(line: Placed): Boolean =
        BOTTOM_LINE.containsMatchIn(line.text) || namesSetAndLanguage(line) || isNumberWithRarity(line) || collectorLines.parseNumberOfTotal(line.text) != null

    /**
     * True when the text of [lines] begins with the line [name] was read from and ends with a bottom line: nothing
     * stands wholly above the name's line, nothing wholly below the lowest bottom line, nothing under the name
     * where a card has its art (a second name bar would), and nothing beside the name but its mana cost (a second
     * name bar, half read, would). The regions are measured inside the rectangle all the text covers, which is the
     * card's only if this holds.
     */
    private fun runsFromNameToBottom(lines: List<Placed>, name: NameClue?): Boolean {
        val boxes = lines.filterNot { it.sideways }.mapNotNull { it.box }
        val nameLine = lines.filter { !it.sideways && it.box != null && it.text == name?.text }.minByOrNull { it.box!!.top } ?: return false
        val nameBox = nameLine.box!!
        val besideTheName = lines.filter { it !== nameLine && !it.sideways && it.box != null && it.box.top < nameBox.bottom && it.box.bottom > nameBox.top }
        if (besideTheName.any { it.text.trim().length > MAX_MANA_COST_LENGTH }) return false
        val lastBottom = lines.filter { !it.sideways && it.box != null && isBottomLine(it) }.maxOfOrNull { it.box!!.bottom } ?: return false
        return boxes.none { it.bottom <= nameBox.top } &&
            boxes.none { it.top >= lastBottom } &&
            boxes.none { it.top >= nameBox.bottom && (it.top + it.bottom) / 2 < ART_ENDS }
    }

    /**
     * Measures each line inside the rectangle all the text covers, instead of inside the picture. A card's text runs
     * from its name to its collector line, so that rectangle is the card's printed area wherever the card lies in
     * the picture and however large it is there: zoomed out, off the guide, or beside the middle of the stand. With
     * too little text to span a card (a glared card with one legible line), the lines can't be placed, and what
     * they say has to decide.
     */
    private fun place(lines: List<TextLine>): List<Placed> {
        if (lines.isEmpty()) return emptyList()
        val left = lines.minOf { it.box.left }
        val top = lines.minOf { it.box.top }
        val width = lines.maxOf { it.box.right } - left
        val height = lines.maxOf { it.box.bottom } - top
        val spansACard = height >= MIN_TEXT_HEIGHT && width > 0.0
        return lines.map { line ->
            val box = line.box
            val placed = if (!spansACard) {
                null
            } else {
                Region(
                    left = ((box.left - left) / width).coerceIn(0.0, 1.0),
                    top = ((box.top - top) / height).coerceIn(0.0, 1.0),
                    right = ((box.right - left) / width).coerceIn(0.0, 1.0),
                    bottom = ((box.bottom - top) / height).coerceIn(0.0, 1.0),
                ).takeIf { it.left < it.right && it.top < it.bottom }
            }
            // Sideways text: its box in the picture is taller than wide.
            Placed(line.text, line.confidence, placed, sideways = box.bottom - box.top > box.right - box.left)
        }
    }

    private fun read(frames: List<List<Placed>>, template: CardTemplate, upsideDown: Boolean): Extraction? {
        val name = template.nameBars.firstNotNullOfOrNull { bar -> nameIn(frames, bar, template.sidewaysNames) }
        val collector = collectorIn(frames, template)
        if (name == null && collector == null) return null
        return Extraction(Clues(name, collector), template, upsideDown, score(name, collector))
    }

    private fun collectorIn(frames: List<List<Placed>>, template: CardTemplate): CollectorClue? {
        val region = template.collectorLine ?: return null
        val readings = frames.mapNotNull { lines -> textIn(lines, region) }
        return when (template.collectorStyle) {
            CollectorStyle.SET_AND_NUMBER -> collectorLines.parse(readings)
            CollectorStyle.NUMBER_OF_TOTAL -> collectorLines.parseNumberOfTotal(readings)
        }
    }

    /**
     * The name in [bar]: every line there is tried, because the bar also catches a sleeve's logo or the mana cost
     * read as a line of its own, and the line that is a card's name says so itself. Text running the other way than
     * the frame prints its names is never one: a split card's sideways names aren't an upright card's name, and an
     * upright card's rules text isn't a split card's.
     *
     * When a second line in the bar is a card's name as well (another card's name bar is in the picture), that card
     * joins the candidates: two names that fit equally well must not be settled by the order the lines came in.
     */
    private fun nameIn(frames: List<List<Placed>>, bar: Region, sideways: Boolean): NameClue? {
        val perLine = frames.map { lines ->
            lines.filter { it.fits(bar) && it.sideways == sideways }
                .mapNotNull { line -> names.read(TextReading(line.text, line.confidence))?.let { line to it } }
        }
        val chosen = perLine.map { read -> read.maxByOrNull { (_, clue) -> clue.candidates.first().score } }
        val clue = names.read(chosen.filterNotNull().map { (line, _) -> TextReading(line.text, line.confidence) }) ?: return null
        // Only the other lines of a frame: what the frames of a burst read differently is settled by their vote.
        val alsoNames = perLine.flatMapIndexed { frame, read -> read.filter { it !== chosen[frame] } }
            .map { (_, other) -> other.candidates.first() }
            .filter { it.score >= ALSO_A_NAME }
        // Best first; between equal scores the chosen line's own candidates stay ahead.
        val candidates = (clue.candidates + alsoNames).groupBy { it.oracleId }.map { (_, same) -> same.maxBy { it.score } }.sortedByDescending { it.score }
        return clue.copy(candidates = candidates)
    }

    /**
     * The upright lines in [region] as the text of one block, top to bottom. Pieces the text reader returned
     * separately though they stand side by side (`311` and `R`) are put back on one line, left to right.
     */
    private fun textIn(lines: List<Placed>, region: Region): TextReading? {
        val inside = lines.filter { it.fits(region) && !it.sideways }
        if (inside.isEmpty()) return null
        val unplaced = inside.filter { it.box == null }
        val rows = mutableListOf<MutableList<Placed>>()
        for (line in inside.filter { it.box != null }.sortedBy { it.box!!.top }) {
            val box = line.box!!
            val middle = (box.top + box.bottom) / 2
            val row = rows.lastOrNull()?.takeIf { row -> row.any { middle >= it.box!!.top && middle <= it.box.bottom } }
            if (row != null) row += line else rows += mutableListOf(line)
        }
        val text = (rows.map { row -> row.sortedBy { it.box!!.left }.joinToString(" ") { it.text } } + unplaced.map { it.text }).joinToString("\n")
        return TextReading(text, inside.minOf { it.confidence })
    }

    /** How much the clues say: the name's fit, and how much of the collector line was read. Each is worth up to 1. */
    private fun score(name: NameClue?, collector: CollectorClue?): Double {
        val nameScore = name?.let { it.candidates.first().score * it.confidence } ?: 0.0
        val collectorScore = collector?.let {
            listOfNotNull(it.setCode, it.collectorNumber, it.language).size / 3.0 * it.confidence
        } ?: 0.0
        return nameScore + collectorScore
    }

    private companion object {
        /** Text covering less of the picture's height than this isn't a whole card's text. */
        const val MIN_TEXT_HEIGHT = 0.25

        /** A second line in the name bar that fits a card's name at least this well is taken for a name too. */
        const val ALSO_A_NAME = 0.9

        /** From its first bottom line down a card has two rows (three with a second legal line), never more. */
        const val MAX_BOTTOM_ROWS = 3

        /** Under the name bar a card has its art, and no text, down to at least this share of the text's height. */
        const val ART_ENDS = 0.3

        /** Where a card's bottom lines begin, as a share of the text's height: the collector rows are the last 8 %. */
        const val BOTTOM_STARTS = 0.85

        /** A piece of the collector line read on its own: `322`, `R`. */
        const val MAX_PIECE_LENGTH = 3

        /** A mana cost read as text beside the name is short: `3e0`, `1UUU`. */
        const val MAX_MANA_COST_LENGTH = 6

        /** A number with its rarity is a short line: `R 0147`, `238/280 R`. Rules text with a number in it is longer. */
        const val MAX_NUMBER_ROW_LENGTH = 12

        val COPYRIGHT = Regex("wizards\\s+of\\s+the\\s+coast", RegexOption.IGNORE_CASE)

        /**
         * Lines only a card's bottom has: the copyright line ("TM & © 2026 Wizards of the Coast", whatever its symbols
         * were read as), and the artist credit of the frames before 2003 ("Illus. Greg Staples", also read "Ilus,").
         */
        val BOTTOM_LINE = Regex("wizards\\s+of\\s+the\\s+coast|^\\s*Il{1,2}us\\b", RegexOption.IGNORE_CASE)
    }
}
```

Add the burst vote for an old frame's number:

```diff
diff --git a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt
--- a/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt
+++ b/shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/clues/BurstReadings.kt
@@ -21,3 +21,9 @@ fun CollectorLineParser.parse(readings: List<TextReading>): CollectorClue? {
     }
     return winner?.let { parse(it.text, it.confidence) }
 }
+
+/** The old-frame collector number most frames agree on. */
+fun CollectorLineParser.parseNumberOfTotal(readings: List<TextReading>): CollectorClue? {
+    val winner = TextAgreement.combine(readings) { text -> parseNumberOfTotal(text)?.collectorNumber?.value ?: text.trim().uppercase() }
+    return winner?.let { parseNumberOfTotal(it.text, it.confidence) }
+}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*ClueExtractorTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 24 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (580 JVM tests once Tasks 1 and 2 are merged).

```bash
git add shared/recognition
git commit -m "Add card templates and the clue extractor"
```

---

### Task 4: The recognizer and the recorded captures

One class goes from a capture's text lines to a `ScanReading`, and keeps itself in step with the catalog. The captures recorded from the owner's cards become the test of the whole text path (spec §11.2).

**Files:**
- Create: `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/CardRecognizer.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/CardRecognizerTest.kt`
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/RecordedCaptures.kt` (the fixtures)
- Test: `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/RecordedCapturesTest.kt`

**Interfaces:**
- Consumes: Task 3's `ClueExtractor` and `TextLine`; M2a's `Resolver`, `NameClueReader`, `CollectorLineParser`; M0's `TrigramNameMatcher`, `CatalogStore.allNames`; M2a's `CatalogStore.setCodes`.
- Produces:
  - `class CardRecognizer(catalog: CatalogStore, catalogVersion: StateFlow<Long>, compute: CoroutineDispatcher)` with `suspend fun recognize(frames: List<List<TextLine>>): Recognition`, `suspend fun warmUp()` and `data class Recognition(val reading: ScanReading, val extraction: ClueExtractor.Extraction?)`
  - test fixtures `recordedCaptures`, `RecordedCapture`, `RecordedCatalog`

**Rules these encode:**
- **The name index follows the catalog.** The matcher and the set codes are built from the installed catalog on first use and again when `catalogVersion` changes, the way `DefaultCardSearchRepository` rebuilds its matcher. This is the class the backlog entry "The recognition classes aren't in Koin yet" was waiting for; Task 11 wires it.
- **No catalog, or nothing legible, is `ScanReading.UNREADABLE`,** never an exception: the capture still becomes a tray item (§11.1).
- **The fixtures are what ML Kit returned, to three decimals.** Each holds the lines of one capture as the debug build's recorder wrote them, the printing that card really is, and whether it may be accepted without asking. `RecordedCatalog` holds the printings the catalog offered for those cards on 2026-11-30, so sibling printings and same-named cards are in it.
- **Every recording is also tried with a second card's text added** (`aSecondCardsTextAboveOrBelowARecordedCardIsNeverAcceptedForIt`): the name of a card printed once, a card's bottom edge, and the collector rows of every other printing of the recorded card, with and without their language. Each is placed above and below the recording's own text at ten distances from 0.005 to 0.2 of the picture, and to the left and right of its first and last lines at three. Nothing may be accepted as anything but the recorded card. Five more tests repeat the plan review's probes one by one, among them a copyright line read whole beside the number and a one-digit number read on its own, which must both stay one card.
- **`nothingRecordedIsAcceptedAsTheWrongPrinting` is the test that matters most.** It is the §5.9 target a text-only scanner can already be held to. Adding a capture that fails it means a rule must change, not the fixture.
- **What the fixtures don't cover,** because the owner had no such card at hand: a non-English card, an adventure card, a double-faced card, a card in an outer sleeve with a printed back showing at the edges. Task 12 records what it can; the rest stays in the backlog.

- [ ] **Step 1: Write the fixtures and the failing tests**

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/RecordedCaptures.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.testing.aPrinting

/**
 * Captures recorded from the owner's cards (spec §11.2): what ML Kit read off each card on a Pixel 10 Pro, in the
 * stand or held by hand, as the debug build's capture recorder wrote it. Only text and positions are here; the
 * photos stay on the owner's machine. Generated from the recorder's JSON; add a capture by adding its lines in the
 * same shape.
 */
data class RecordedCapture(
    val description: String,
    /** The best candidate, as `set/number`; null when there should be none. */
    val expected: String?,
    val autoAccept: Boolean,
    /** The template that should read it, and whether the card lay upside down. */
    val template: String?,
    val upsideDown: Boolean,
    val lines: List<TextLine>,
)

private fun line(text: String, left: Double, top: Double, right: Double, bottom: Double, confidence: Double) =
    TextLine(text, Region(left, top, right, bottom), confidence)

/** The printings Scryfall lists for the recorded cards and the cards their names resemble, as the catalog had them on 2026-11-30. */
object RecordedCatalog {
    val printings: List<Printing> = listOf(
        aPrinting(1, name = "Adarkar Wastes", oracle = 1, setCode = "eoc", collectorNumber = "147"),
        aPrinting(2, name = "Llanowar Wastes", oracle = 2, setCode = "eoc", collectorNumber = "165"),
        aPrinting(3, name = "Adarkar Wastes", oracle = 1, setCode = "plst", collectorNumber = "DMU-243"),
        aPrinting(4, name = "Adarkar Wastes", oracle = 1, setCode = "plst", collectorNumber = "M3C-316"),
        aPrinting(5, name = "Adarkar Wastes", oracle = 1, setCode = "tdc", collectorNumber = "338"),
        aPrinting(6, name = "Magistrate's Scepter", oracle = 3, setCode = "m19", collectorNumber = "238"),
        aPrinting(7, name = "Magistrate's Scepter", oracle = 3, setCode = "mmq", collectorNumber = "304"),
        aPrinting(8, name = "Magistrate's Scepter", oracle = 3, setCode = "pm19", collectorNumber = "238s"),
        aPrinting(9, name = "Magistrate's Veto", oracle = 4, setCode = "mmq", collectorNumber = "204"),
        aPrinting(10, name = "Gustha's Scepter", oracle = 5, setCode = "all", collectorNumber = "120"),
        aPrinting(11, name = "Aura of Dominion", oracle = 6, setCode = "chk", collectorNumber = "51"),
        aPrinting(12, name = "Staff of Domination", oracle = 7, setCode = "brr", collectorNumber = "56"),
        aPrinting(13, name = "Staff of Domination", oracle = 7, setCode = "brr", collectorNumber = "119"),
        aPrinting(14, name = "Staff of Domination", oracle = 7, setCode = "brr", collectorNumber = "119z"),
        aPrinting(15, name = "Staff of Domination", oracle = 7, setCode = "plst", collectorNumber = "5DN-156"),
        aPrinting(16, name = "Pemmin's Aura", oracle = 8, setCode = "plst", collectorNumber = "SCG-45", releasedAt = "2023-02-03"),
        aPrinting(17, name = "Pemmin's Aura", oracle = 8, setCode = "scg", collectorNumber = "45", releasedAt = "2003-05-26"),
        aPrinting(18, name = "Arenson's Aura", oracle = 9, setCode = "5ed", collectorNumber = "6"),
        aPrinting(19, name = "Arenson's Aura", oracle = 9, setCode = "ptc", collectorNumber = "shr3sb"),
        aPrinting(20, name = "Arenson's Aura", oracle = 9, setCode = "ice", collectorNumber = "3"),
        aPrinting(21, name = "Sea of Clouds", oracle = 10, setCode = "zne", collectorNumber = "16"),
        aPrinting(22, name = "Sea of Clouds", oracle = 10, setCode = "trc", collectorNumber = "399"),
        aPrinting(23, name = "Sea of Clouds", oracle = 10, setCode = "trc", collectorNumber = "555"),
        aPrinting(24, name = "Sea of Clouds", oracle = 10, setCode = "plst", collectorNumber = "BBD-84"),
        aPrinting(25, name = "Sea of Clouds", oracle = 10, setCode = "clb", collectorNumber = "360"),
        aPrinting(26, name = "Inspirit, Flagship Vessel", oracle = 11, setCode = "eoc", collectorNumber = "2"),
        aPrinting(27, name = "Expansion // Explosion", oracle = 12, setCode = "tdc", collectorNumber = "287"),
        aPrinting(28, name = "Expansion // Explosion", oracle = 12, setCode = "plst", collectorNumber = "GRN-224"),
        aPrinting(29, name = "Expansion // Explosion", oracle = 12, setCode = "rvr", collectorNumber = "243"),
        aPrinting(30, name = "Expansion // Explosion", oracle = 12, setCode = "grn", collectorNumber = "224"),
        aPrinting(31, name = "Expansion // Explosion", oracle = 12, setCode = "pgrn", collectorNumber = "224p"),
        aPrinting(32, name = "The Theorist, Jace Beleren", oracle = 13, setCode = "fra", collectorNumber = "43"),
        aPrinting(33, name = "The Theorist, Jace Beleren", oracle = 13, setCode = "fra", collectorNumber = "363"),
        aPrinting(34, name = "The Theorist, Jace Beleren", oracle = 13, setCode = "fra", collectorNumber = "405"),
        aPrinting(35, name = "The Theorist, Jace Beleren", oracle = 13, setCode = "fra", collectorNumber = "415"),
        aPrinting(36, name = "The Theorist, Jace Beleren // The Theorist, Jace Beleren", oracle = 14, setCode = "afra", collectorNumber = "47"),
        aPrinting(37, name = "Jace Beleren", oracle = 15, setCode = "mb2", collectorNumber = "29"),
        aPrinting(38, name = "Jace Beleren // Jace Beleren", oracle = 16, setCode = "sld", collectorNumber = "746"),
        aPrinting(39, name = "Jace Beleren // Jace Beleren", oracle = 16, setCode = "sld", collectorNumber = "1454"),
        aPrinting(40, name = "Reason // Believe", oracle = 17, setCode = "hou", collectorNumber = "154"),
        aPrinting(41, name = "Space Beleren", oracle = 18, setCode = "plst", collectorNumber = "UNF-178"),
        aPrinting(42, name = "The Theorist, Jace Beleren", oracle = 13, setCode = "fra", collectorNumber = "443"),
        aPrinting(43, name = "Plains", oracle = 19, setCode = "pca", collectorNumber = "136", releasedAt = "2016-11-25"),
        aPrinting(44, name = "Plains", oracle = 19, setCode = "pc2", collectorNumber = "136", releasedAt = "2012-06-01"),
        aPrinting(45, name = "Plains", oracle = 19, setCode = "unh", collectorNumber = "136", releasedAt = "2004-11-19"),
        aPrinting(46, name = "Plains", oracle = 19, setCode = "mdd", collectorNumber = "292", releasedAt = "2004-01-01"),
        aPrinting(47, name = "Plains", oracle = 19, setCode = "trk", collectorNumber = "307", releasedAt = "2004-01-01"),
        aPrinting(48, name = "The Balrog, Flame of Udûn", oracle = 20, setCode = "pltc", collectorNumber = "4"),
        aPrinting(49, name = "The Balrog, Flame of Udûn", oracle = 20, setCode = "ltr", collectorNumber = "297"),
        aPrinting(50, name = "The Balrog, Flame of Udûn", oracle = 20, setCode = "ltr", collectorNumber = "395"),
        aPrinting(51, name = "The Balrog, Flame of Udûn // The Balrog, Flame of Udûn", oracle = 21, setCode = "altr", collectorNumber = "36"),
        aPrinting(52, name = "The Balrog of Moria", oracle = 22, setCode = "ltc", collectorNumber = "449"),
        aPrinting(53, name = "Ovika, Enigma Goliath", oracle = 23, setCode = "one", collectorNumber = "322"),
        aPrinting(54, name = "Ovika, Enigma Goliath", oracle = 23, setCode = "one", collectorNumber = "213"),
        aPrinting(55, name = "Ovika, Enigma Goliath", oracle = 23, setCode = "one", collectorNumber = "474"),
        aPrinting(56, name = "Ovika, Enigma Goliath", oracle = 23, setCode = "fdn", collectorNumber = "663"),
        aPrinting(57, name = "Ovika, Enigma Goliath", oracle = 23, setCode = "pone", collectorNumber = "213p"),
    )

    /** Like the catalog's `names`: every card name, and each face of a card with two. */
    val names: List<CardName> =
        printings.flatMap { printing -> (listOf(printing.name) + printing.name.split(" // ")).map { CardName(printing.oracleId, it) } }.distinct()
}

val recordedCaptures: List<RecordedCapture> = listOf(
    RecordedCapture(
        description = "2025 card in the stand, well to the right of the guide: rarity glued to the number (RO147)",
        expected = "eoc/147",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Adarkar Wastes", 0.38, 0.149, 0.689, 0.174, 0.91),
            line("Land", 0.386, 0.59, 0.465, 0.613, 0.89),
            line(": Add", 0.434, 0.655, 0.532, 0.682, 0.81),
            line(":Add * or 6.This land deals", 0.426, 0.692, 0.973, 0.722, 0.81),
            line("damage to you.", 0.388, 0.725, 0.664, 0.756, 0.86),
            line("Left barren by the Brothers War,", 0.404, 0.775, 0.937, 0.809, 0.85),
            line("as a stark reminder of Dominariu's", 0.403, 0.806, 0.992, 0.837, 0.83),
            line("fate should the Coalition fail.", 0.382, 0.838, 0.875, 0.868, 0.81),
            line("2023 W vard", 0.89, 0.897, 0.996, 0.909, 0.59),
            line("RO147", 0.371, 0.898, 0.445, 0.91, 0.78),
            line("EOC• EN PIOTR DuRA", 0.372, 0.912, 0.618, 0.929, 0.64),
        ),
    ),
    RecordedCapture(
        description = "the same card with its collector line on the picture's bottom edge and the copyright year read on its own",
        expected = "eoc/147",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Adarkar Wastes", 0.36, 0.092, 0.721, 0.121, 0.89),
            line("Land", 0.366, 0.606, 0.459, 0.631, 0.9),
            line(":Add.", 0.407, 0.679, 0.611, 0.71, 0.71),
            line(":Add # or 6.This land de", 0.374, 0.723, 0.99, 0.755, 0.78),
            line("damage to you.", 0.369, 0.764, 0.691, 0.795, 0.88),
            line("Left barren by the Brothers'War", 0.369, 0.819, 0.999, 0.857, 0.85),
            line("as a stark reminder of Domin", 0.371, 0.856, 0.953, 0.892, 0.87),
            line("fate should the Coalition fail.", 0.363, 0.891, 0.939, 0.927, 0.84),
            line("2025", 0.956, 0.963, 0.998, 0.975, 0.83),
            line("RO147", 0.349, 0.965, 0.438, 0.978, 0.78),
            line("EOC• EN >PITR DURA", 0.356, 0.978, 0.641, 0.998, 0.66),
        ),
    ),
    RecordedCapture(
        description = "2018 layout: 238/280 R over M19 • EN",
        expected = "m19/238",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Magistrate's Scepter", 0.382, 0.149, 0.778, 0.184, 0.89),
            line("Artifact", 0.387, 0.599, 0.517, 0.62, 0.88),
            line("4, : Put a charge counter", 0.411, 0.686, 0.909, 0.715, 0.89),
            line("Magistrate's Scepter.", 0.392, 0.717, 0.781, 0.749, 0.9),
            line("e, Remove three charge counter", 0.399, 0.754, 1.0, 0.788, 0.83),
            line("from Magistrate's Scepter: Take", 0.394, 0.784, 0.99, 0.82, 0.88),
            line("extra turn after this one.", 0.396, 0.816, 0.849, 0.846, 0.9),
            line("2018 Wzsr", 0.9, 0.904, 0.996, 0.914, 0.51),
            line("238/28O R", 0.378, 0.906, 0.495, 0.921, 0.84),
            line("M19- EN >ADAM REX", 0.379, 0.919, 0.606, 0.938, 0.69),
        ),
    ),
    RecordedCapture(
        description = "2004 frame: no set code, 51/306 after the copyright line (near enough the left for the standard template to read it); the card was printed once",
        expected = "chk/51",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Aura of Dominion", 0.404, 0.152, 0.763, 0.188, 0.92),
            line("Enchant Creature", 0.411, 0.601, 0.709, 0.623, 0.91),
            line("1,Tap an untapped creature y", 0.424, 0.682, 0.994, 0.716, 0.87),
            line("control: Untap enchanted crea", 0.435, 0.711, 0.992, 0.746, 0.88),
            line("\"Lies and deceit do yield results, but legir", 0.425, 0.753, 0.992, 0.787, 0.81),
            line("authority is the ultimate form of control.", 0.42, 0.781, 0.987, 0.812, 0.8),
            line("Meloku the Clouded Mirror", 0.488, 0.807, 0.851, 0.837, 0.86),
            line("Randy Gallegos", 0.484, 0.893, 0.658, 0.916, 0.89),
            line("MSC1993-2004 \\Wizards of the Coast, Inc 51/306", 0.418, 0.914, 0.856, 0.934, 0.65),
        ),
    ),
    RecordedCapture(
        description = "a card from The List: the old frame's number unread, so both printings are offered and nothing is accepted",
        expected = "plst/SCG-45",
        autoAccept = false,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("1", 0.978, 0.129, 0.997, 0.158, 0.8),
            line("Pemmin's Aura", 0.399, 0.135, 0.71, 0.166, 0.71),
            line("Enchant Creature", 0.412, 0.584, 0.741, 0.609, 0.81),
            line("6:Untap enchanted creature.", 0.437, 0.627, 0.92, 0.661, 0.86),
            line("6: Enchanted creature gains flying", 0.432, 0.664, 0.998, 0.697, 0.84),
            line("until end of turn.", 0.43, 0.696, 0.707, 0.723, 0.87),
            line("6: Enchanted creature can't be thc", 0.437, 0.729, 1.0, 0.762, 0.85),
            line("target of spells or abilities this turn", 0.431, 0.755, 1.0, 0.794, 0.86),
            line("D:Enchanted creature gets +1/-", 0.435, 0.796, 0.967, 0.828, 0.82),
            line("-1/+1 until end of turn.", 0.437, 0.826, 0.815, 0.856, 0.85),
            line("Ilus, Greg Staples", 0.626, 0.871, 0.895, 0.899, 0.71),
            line("TM &&T993-2003 Vordstute Cetst fn45143", 0.534, 0.896, 0.985, 0.917, 0.39),
        ),
    ),
    RecordedCapture(
        description = "Zendikar Expedition frame (type line at the bottom): 016/030 M over ZNE • EN",
        expected = "zne/16",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Sea of Clouds", 0.394, 0.139, 0.655, 0.174, 0.91),
            line("Sea of Clouds enters the battle", 0.425, 0.629, 0.99, 0.662, 0.88),
            line("tapped unless you have two or", 0.405, 0.662, 0.981, 0.696, 0.86),
            line("opponents.", 0.403, 0.701, 0.608, 0.729, 0.72),
            line("C:Add * or", 0.419, 0.736, 0.649, 0.766, 0.66),
            line("Land", 0.396, 0.824, 0.477, 0.846, 0.92),
            line("H& 2020 Wiza", 0.857, 0.908, 0.997, 0.922, 0.7),
            line("O16/03o M", 0.379, 0.911, 0.501, 0.926, 0.72),
            line("ZNE• EN >SAM BURLEY", 0.379, 0.924, 0.631, 0.944, 0.71),
        ),
    ),
    RecordedCapture(
        description = "foil borderless card with dense rules text and a foil star in the collector line",
        expected = "eoc/2",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Inspirit, Flagship Vessel", 0.392, 0.132, 0.857, 0.176, 0.85),
            line("Legendary Artifact - Spacecraft", 0.4, 0.591, 0.96, 0.626, 0.87),
            line("Station (Tap another creatire you control: Pa", 0.402, 0.643, 1.0, 0.672, 0.62),
            line("cOunters cqual to s potver on ths Spacecraft.", 0.402, 0.667, 0.982, 0.696, 0.58),
            line("0nly as a sorcery. It's a11 arifact creatttre at 8-", 0.403, 0.69, 1.0, 0.717, 0.55),
            line("At the beginning of combat on your tur", 0.448, 0.729, 0.998, 0.755, 0.8),
            line("1+) your choice of a +1+1 conter or (wo c", 0.376, 0.751, 0.992, 0.779, 0.68),
            line("COunters on up to one other target artita", 0.432, 0.775, 0.998, 0.801, 0.69),
            line("Flving", 0.435, 0.818, 0.518, 0.837, 0.69),
            line("8+ Oher artifacts vou control have hesproo", 0.379, 0.844, 0.997, 0.87, 0.75),
            line("and indestructible.", 0.435, 0.868, 0.694, 0.894, 0.77),
            line("2025 1WL", 0.922, 0.908, 0.994, 0.921, 0.53),
            line("M O002", 0.387, 0.915, 0.472, 0.927, 0.53),
            line("EOC*EN ~TITUS LUNTER", 0.387, 0.927, 0.648, 0.943, 0.62),
        ),
    ),
    RecordedCapture(
        description = "a split card: both names read sideways, the collector line upright",
        expected = "tdc/287",
        autoAccept = true,
        template = "split",
        upsideDown = false,
        lines = listOf(
            line("damage to any target.", 0.974, 0.201, 1.0, 0.474, 0.8),
            line("Explosion deals X", 0.921, 0.241, 0.967, 0.471, 0.89),
            line("Explosion", 0.385, 0.342, 0.436, 0.473, 0.88),
            line("Instant", 0.807, 0.413, 0.831, 0.482, 0.75),
            line("mana", 0.951, 0.579, 0.984, 0.629, 0.86),
            line("Copy target ins tant or", 0.91, 0.596, 0.947, 0.871, 0.87),
            line("spell with", 0.952, 0.657, 0.985, 0.778, 0.87),
            line("Expansion", 0.388, 0.738, 0.436, 0.879, 0.88),
            line("SOrcery", 0.952, 0.794, 0.986, 0.885, 0.59),
            line("Instant", 0.805, 0.82, 0.833, 0.884, 0.77),
            line("MA 2025 V", 0.859, 0.923, 0.978, 0.939, 0.56),
            line("R0287", 0.378, 0.929, 0.46, 0.94, 0.82),
            line("TDC•EN DERUCHENKO ALEXANDER", 0.379, 0.942, 0.749, 0.956, 0.74),
        ),
    ),
    RecordedCapture(
        description = "upside down and zoomed out, with art printed over the name: the name is misread, the collector line (FRA, M 0363 read as MO363) decides",
        expected = "fra/363",
        autoAccept = true,
        template = "standard",
        upsideDown = true,
        lines = listOf(
            line("M & O2026 W'izards of he Coast", 0.282, 0.219, 0.484, 0.233, 0.75),
            line("FRA EN MILES loHNSTON", 0.621, 0.221, 0.827, 0.236, 0.69),
            line("MO363", 0.772, 0.235, 0.828, 0.247, 0.68),
            line("number of cards in your hand.", 0.452, 0.269, 0.749, 0.288, 0.89),
            line("-6on each creature you control, where X is the", 0.316, 0.286, 0.814, 0.302, 0.84),
            line("Draw three cards. Then put X +1/+1 counters", 0.296, 0.299, 0.742, 0.32, 0.88),
            line("owner's hand.", 0.618, 0.337, 0.753, 0.354, 0.79),
            line("-2artifact or creature that player controls to its", 0.315, 0.352, 0.81, 0.369, 0.86),
            line("For each opponent, return up to one target", 0.329, 0.365, 0.747, 0.385, 0.88),
            line("+1:Create a 1/1 blue lusion creature token.", 0.346, 0.401, 0.812, 0.422, 0.84),
            line("you draw a card.", 0.619, 0.442, 0.779, 0.46, 0.87),
            line("At the beginning of each opponent's draw step,", 0.314, 0.455, 0.773, 0.476, 0.87),
            line("Legendary Planeswalker Jace", 0.422, 0.494, 0.811, 0.519, 0.87),
            line("200", 0.271, 0.781, 0.363, 0.813, 0.38),
            line("The Tieorisrce Beleren", 0.423, 0.786, 0.801, 0.813, 0.74),
        ),
    ),
    RecordedCapture(
        description = "the same card upside down with its left edge outside the picture: no collector line, half a name, so it is left for review",
        expected = "mb2/29",
        autoAccept = false,
        template = "standard",
        upsideDown = true,
        lines = listOf(
            line("TH &O2026 Wizards of the Coast", 0.386, 0.105, 0.681, 0.126, 0.73),
            line("ILES ToUNSTON", 0.863, 0.108, 0.993, 0.126, 0.63),
            line("nber of cards in your hand.", 0.628, 0.178, 0.993, 0.201, 0.88),
            line("cach creature you control, where X is che", 0.431, 0.199, 0.999, 0.221, 0.82),
            line("w three cards. Then put X +1/+1 counters", 0.404, 0.219, 0.974, 0.245, 0.85),
            line("er's hand.", 0.856, 0.271, 0.981, 0.294, 0.87),
            line("fact or creature that player controls to its", 0.434, 0.291, 0.998, 0.314, 0.86),
            line("each opponent, return up to one target", 0.45, 0.311, 0.978, 0.336, 0.86),
            line("-ate a l/1 blue lusion creature token.", 0.481, 0.361, 1.0, 0.386, 0.81),
            line("aw a card.", 0.856, 0.419, 0.987, 0.439, 0.87),
            line("beginning of each opponent's draw step,", 0.427, 0.437, 0.98, 0.463, 0.89),
            line("ary Planeswa lker - Jace", 0.577, 0.492, 0.997, 0.522, 0.78),
            line("20", 0.417, 0.895, 0.501, 0.934, 0.49),
            line("Beleren", 0.579, 0.899, 0.721, 0.934, 0.88),
            line("Teoris", 0.881, 0.902, 0.995, 0.933, 0.59),
        ),
    ),
    RecordedCapture(
        description = "the same card pinched out past 1×, where the phone uses its ultrawide lens: smaller in the picture, read the same",
        expected = "fra/363",
        autoAccept = true,
        template = "standard",
        upsideDown = true,
        lines = listOf(
            line("TM &O2026 W'izards of the Coast", 0.422, 0.217, 0.632, 0.232, 0.79),
            line("FRA EN >MILES loHNSTON", 0.759, 0.22, 0.967, 0.235, 0.68),
            line("MO363", 0.915, 0.235, 0.969, 0.246, 0.79),
            line("3", 0.452, 0.243, 0.465, 0.262, 0.86),
            line("number of cards in your hand.", 0.595, 0.268, 0.89, 0.288, 0.89),
            line("-6on each creature you control, where X is the", 0.453, 0.282, 0.957, 0.304, 0.86),
            line("Draw three cards. Then put X +1/+1 counters", 0.437, 0.298, 0.882, 0.32, 0.88),
            line("owner's hand.", 0.762, 0.338, 0.891, 0.353, 0.81),
            line("-2: artifact or creature that player controls to its", 0.453, 0.349, 0.95, 0.369, 0.88),
            line("For each opponent, return up to one target", 0.465, 0.364, 0.886, 0.385, 0.87),
            line("+1:Create a 1/1 blue llusion creature token.", 0.484, 0.401, 0.952, 0.421, 0.83),
            line("you draw a card.", 0.757, 0.444, 0.918, 0.458, 0.9),
            line("At the beginning of each opponent's draw step,", 0.45, 0.454, 0.909, 0.475, 0.88),
            line("Legendary Planeswalker Jace", 0.56, 0.493, 0.946, 0.519, 0.89),
            line("The Theorie Beleren", 0.558, 0.785, 0.936, 0.814, 0.8),
        ),
    ),
    RecordedCapture(
        description = "a full-art basic land from 2004: the name and 136 are read (the slash of 136/140 isn't), no set is printed, so the three Plains numbered 136 are offered for review",
        expected = "pca/136",
        autoAccept = false,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Plains", 0.656, 0.211, 0.748, 0.232, 0.91),
            line("John Avon", 0.448, 0.779, 0.558, 0.795, 0.83),
            line("IN &C 1993-2004 Wizards of the Coast, Inc 136 140 Obigatofy", 0.418, 0.793, 0.829, 0.813, 0.71),
        ),
    ),
    RecordedCapture(
        description = "a foil promo in a perfect-fit sleeve: its line says PRM, which is no set code, so the number alone puts the promo first and the card is left for review",
        expected = "pltc/4",
        autoAccept = false,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("The Balrog, Flame of Udûn 30", 0.447, 0.247, 0.967, 0.277, 0.81),
            line("Legendary Creature - Avatar Demon", 0.441, 0.582, 0.879, 0.608, 0.86),
            line("Trample", 0.443, 0.654, 0.559, 0.678, 0.86),
            line("When a legendary creature an", 0.466, 0.684, 0.874, 0.706, 0.84),
            line("opponent controls dies, putThe", 0.444, 0.704, 0.898, 0.733, 0.83),
            line("Balrog, Flame of Udûn on the", 0.461, 0.726, 0.876, 0.753, 0.86),
            line("bottom of its owner's library.", 0.452, 0.75, 0.851, 0.775, 0.86),
            line("WW", 0.852, 0.791, 0.927, 0.814, 0.12),
            line("7/7", 0.922, 0.794, 0.967, 0.815, 0.74),
            line("MEL", 0.799, 0.819, 0.822, 0.827, 0.47),
            line("P O004", 0.432, 0.822, 0.495, 0.831, 0.71),
            line("Promo", 0.513, 0.822, 0.559, 0.831, 0.85),
            line("M&2024 Wzards of the Coast", 0.785, 0.826, 0.988, 0.839, 0.71),
            line("PRM *EN >loN TeDRICK", 0.436, 0.829, 0.629, 0.844, 0.64),
        ),
    ),
    RecordedCapture(
        description = "held by hand over a card on the desk: a foil showcase card whose star was lost (ONEEN), its number and rarity read as two pieces; one of three printings in the set",
        expected = "one/322",
        autoAccept = true,
        template = "standard",
        upsideDown = false,
        lines = listOf(
            line("Ovika, Enigma Goliath", 0.287, 0.244, 0.57, 0.271, 0.85),
            line("60", 0.658, 0.25, 0.736, 0.27, 0.59),
            line("Legendary Creature - Phyrexian Nightmare", 0.279, 0.528, 0.701, 0.547, 0.87),
            line("Flying", 0.279, 0.559, 0.355, 0.578, 0.89),
            line("Ward-0, Pay 3 life.", 0.278, 0.583, 0.527, 0.606, 0.8),
            line("Whenever you cast a noncreature", 0.278, 0.613, 0.683, 0.632, 0.82),
            line("spell, create X 1/1 red Phyrexian", 0.277, 0.63, 0.685, 0.653, 0.83),
            line("Goblin creature tokens, where Xis", 0.276, 0.65, 0.703, 0.673, 0.81),
            line("the mana value of that spellThey", 0.275, 0.669, 0.695, 0.692, 0.85),
            line("gain haste until end of turn.", 0.274, 0.691, 0.618, 0.712, 0.82),
            line("322", 0.261, 0.73, 0.286, 0.737, 0.91),
            line("R", 0.332, 0.731, 0.339, 0.737, 0.8),
            line("ONEEN >DoMINIK MAYER", 0.26, 0.74, 0.446, 0.749, 0.71),
            line("MKO202371zaris of tho (osíN", 0.564, 0.741, 0.748, 0.752, 0.32),
        ),
    ),
)
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/regions/RecordedCapturesTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition.regions

import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.resolver.Resolver
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The whole text path, from what ML Kit read off the owner's cards to a ranked reading (spec §11.2). */
class RecordedCapturesTest {
    private val catalog = FakeCatalogStore(printings = RecordedCatalog.printings, names = RecordedCatalog.names)
    private val extractor = ClueExtractor(
        NameClueReader(TrigramNameMatcher(RecordedCatalog.names)),
        CollectorLineParser(RecordedCatalog.printings.map { it.setCode }.toSet()),
    )
    private val resolver = Resolver(catalog)

    @Test
    fun everyRecordedCaptureResolvesAsItSays() = runTest {
        val failures = recordedCaptures.mapNotNull { capture ->
            val extraction = extractor.extract(listOf(capture.lines))
            val reading = extraction?.let { resolver.resolve(it.clues) }
            val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
            val actual = listOf(best, reading?.autoAccept ?: false, extraction?.template?.id, extraction?.upsideDown ?: false)
            val expected = listOf(capture.expected, capture.autoAccept, capture.template, capture.upsideDown)
            if (actual == expected) null else "${capture.description}: expected $expected but was $actual"
        }

        assertEquals(emptyList(), failures)
    }

    @Test
    fun nothingRecordedIsAcceptedAsTheWrongPrinting() = runTest {
        // The target of spec §5.9 that matters most: a wrong printing is never committed without asking.
        val wronglyAccepted = recordedCaptures.filter { capture ->
            val reading = extractor.extract(listOf(capture.lines))?.let { resolver.resolve(it.clues) }
            val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
            reading?.autoAccept == true && best != capture.expected
        }

        assertEquals(emptyList(), wronglyAccepted.map { it.description })
        assertTrue(recordedCaptures.isNotEmpty())
    }

    @Test
    fun aCardNamedInTheTextBoxOfARecordedCardIsNotTakenForItsName() = runTest {
        // What a flavour text's attribution does: the last line of the List card's text box now names a card that was
        // printed once. Read as an upside-down card's name it would be accepted; the "Illus." line says which end is up.
        val capture = recordedCaptures.single { it.description.startsWith("a card from The List") }
        val lines = capture.lines.map { if (it.text == "-1/+1 until end of turn.") it.copy(text = "Aura of Dominion") else it }

        val extraction = assertNotNull(extractor.extract(listOf(lines)))
        val reading = resolver.resolve(extraction.clues)

        assertEquals(false, extraction.upsideDown)
        assertEquals(false, reading.autoAccept)
        assertEquals(capture.expected, reading.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" })
    }

    @Test
    fun aSecondCardsCollectorLineUnderARecordedCardsAcceptsNothing() = runTest {
        // Another printing of the same card lies just below, its collector line in the picture too. The name fits
        // both and each line names a real printing, so nothing here can tell which line is this card's.
        val capture = recordedCaptures.first { it.expected == "eoc/147" }
        val below = listOf(
            TextLine("R 0338", Region(0.371, 0.958, 0.445, 0.97), 0.78),
            TextLine("TDC • EN SOMEONE ELSE", Region(0.372, 0.972, 0.618, 0.989), 0.64),
        )

        val reading = resolver.resolve(assertNotNull(extractor.extract(listOf(capture.lines + below))).clues)

        assertEquals(false, reading.autoAccept)
    }

    /**
     * What a second card in the picture adds, at several distances above and below a recorded card's own text and
     * to the left and right of its first and last lines: the name of a card that was printed once, the collector
     * rows of every other printing of the recorded card, and a card's bottom edge (its copyright line and a power
     * and toughness).
     */
    private fun neighbours(capture: RecordedCapture): List<Pair<String, List<TextLine>>> {
        val top = capture.lines.minOf { it.box.top }
        val bottom = capture.lines.maxOf { it.box.bottom }
        val left = capture.lines.minOf { it.box.left }
        val right = capture.lines.maxOf { it.box.right }
        val card = RecordedCatalog.printings.firstOrNull { "${it.setCode.value}/${it.collectorNumber.value}" == capture.expected }
        val siblings = RecordedCatalog.printings.filter { it.oracleId == card?.oracleId && it.id != card?.id && it.collectorNumber.value.all(Char::isDigit) }
        val added = mutableListOf<Pair<String, List<TextLine>>>()
        for (gap in listOf(0.005, 0.01, 0.02, 0.03, 0.04, 0.06, 0.08, 0.10, 0.15, 0.20)) {
            // Each block is 0.04 of the picture high; [y] is its upper edge.
            for ((side, y) in listOf("above" to top - gap - 0.04, "below" to bottom + gap)) {
                if (y < 0.0 || y + 0.04 > 1.0) continue
                fun row(text: String, from: Double, to: Double, upper: Boolean) =
                    TextLine(text, Region(left + from, if (upper) y else y + 0.022, left + to, if (upper) y + 0.018 else y + 0.04), 0.85)
                added += "a name $gap $side" to listOf(row("Aura of Dominion", 0.0, 0.3, upper = side == "below"))
                added += "a bottom edge $gap $side" to listOf(row("2/2", 0.4, 0.45, upper = true), row("TM & © 2025 Wizards of the Coast", 0.2, 0.5, upper = false))
                siblings.forEach { sibling ->
                    val number = sibling.collectorNumber.value.padStart(4, '0')
                    val set = sibling.setCode.value.uppercase()
                    added += "$set $number $gap $side" to listOf(row("R $number", 0.0, 0.08, upper = true), row("$set • EN SOMEONE ELSE", 0.0, 0.25, upper = false))
                }
            }
        }
        // Beside the card: level with its first line and with its last, which are its name and its collector rows
        // when the card lies upright, and the other way round when it doesn't.
        for (gap in listOf(0.01, 0.05, 0.1)) {
            for ((level, y) in listOf("first" to top, "last" to bottom - 0.04)) {
                for ((side, x) in listOf("left" to left - gap - 0.3, "right" to right + gap)) {
                    if (x < 0.0 || x + 0.3 > 1.0) continue
                    fun row(text: String, width: Double, upper: Boolean) =
                        TextLine(text, Region(x, if (upper) y else y + 0.022, x + width, if (upper) y + 0.018 else y + 0.04), 0.85)
                    added += "a name $gap $side of the $level line" to listOf(row("Aura of Dominion", 0.3, upper = true))
                    siblings.forEach { sibling ->
                        val number = sibling.collectorNumber.value.padStart(4, '0')
                        val set = sibling.setCode.value.uppercase()
                        added += "$set $number $gap $side of the $level line" to listOf(row("R $number", 0.08, upper = true), row("$set • EN SOMEONE ELSE", 0.25, upper = false))
                        added += "$set $number without its language $gap $side of the $level line" to listOf(row("R $number", 0.08, upper = true), row("$set •", 0.06, upper = false))
                    }
                }
            }
        }
        return added
    }

    @Test
    fun aSecondCardsTextAboveOrBelowARecordedCardIsNeverAcceptedForIt() = runTest {
        val wronglyAccepted = recordedCaptures.flatMap { capture ->
            neighbours(capture).mapNotNull { (what, lines) ->
                val reading = extractor.extract(listOf(capture.lines + lines))?.let { resolver.resolve(it.clues) }
                val best = reading?.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" }
                "${capture.description.take(40)}… with $what: $best".takeIf { reading?.autoAccept == true && best != capture.expected }
            }
        }

        assertEquals(emptyList(), wronglyAccepted)
    }

    @Test
    fun aCopyrightLineReadWholeBesideTheNumberIsStillOneCard() = runTest {
        // The 2025 card's copyright line stands level with its number, above the set row, and the picture's edge cut
        // it down to "2023 W vard". Read whole, it must not look like a second card's bottom.
        val capture = recordedCaptures.first { it.expected == "eoc/147" }
        val whole = capture.lines.map { if (it.text == "2023 W vard") it.copy(text = "TM & © 2025 Wizards of the Coast", box = it.box.copy(left = 0.7)) else it }
        assertTrue(whole != capture.lines)

        val reading = resolver.resolve(assertNotNull(extractor.extract(listOf(whole))).clues)

        assertTrue(reading.autoAccept)
        assertEquals(capture.expected, reading.best?.printing?.let { "${it.setCode.value}/${it.collectorNumber.value}" })
    }

    @Test
    fun aCardNumberedWithOneDigitReadOnItsOwnIsStillOneCard() = runTest {
        // The hand-held card's number came back as its own piece, starting just left of the text above it. With one
        // digit instead of three, that piece stands wholly left of everything above it: it is still the card's own.
        val capture = recordedCaptures.single { it.description.startsWith("held by hand") }
        val oneDigit = capture.lines.map { if (it.text == "322") it.copy(text = "3", box = it.box.copy(right = it.box.left + 0.009)) else it }
        assertTrue(oneDigit != capture.lines)

        assertEquals(false, assertNotNull(extractor.extract(listOf(oneDigit))).clues.crowded)
    }

    @Test
    fun aNeighboursBottomEdgeAboveDoesNotTurnARecordedCardRound() = runTest {
        // The List card with a card's name where its text box ends, and another card's bottom edge above its name:
        // two bottoms in one picture are two cards, not a card lying upside down.
        val capture = recordedCaptures.single { it.description.startsWith("a card from The List") }
        val planted = capture.lines.map { if (it.text == "-1/+1 until end of turn.") it.copy(text = "Aura of Dominion") else it }
        val edge = neighbours(capture).filter { (what, _) -> what.startsWith("a bottom edge") && what.endsWith("above") }
        assertTrue(edge.isNotEmpty())

        edge.forEach { (what, lines) ->
            assertEquals(false, resolver.resolve(assertNotNull(extractor.extract(listOf(planted + lines))).clues).autoAccept, what)
        }
    }
}
```

Create `shared/recognition/src/commonTest/kotlin/dev/edulpn/cardscanner/recognition/CardRecognizerTest.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardRecognizerTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263")
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187")
    private val catalog = FakeCatalogStore(printings = listOf(sol), names = listOf(CardName(sol.oracleId, sol.name)))
    private val version = MutableStateFlow(1L)

    private fun TestScope.recognizer() = CardRecognizer(catalog, version, StandardTestDispatcher(testScheduler))

    private fun card(name: String, number: String, set: String) = listOf(
        listOf(
            TextLine(name, Region(0.15, 0.13, 0.5, 0.16), 0.9),
            TextLine("U $number", Region(0.13, 0.86, 0.25, 0.875), 0.9),
            TextLine("$set • EN", Region(0.13, 0.88, 0.3, 0.895), 0.9),
        ),
    )

    @Test
    fun aCardsTextBecomesAReading() = runTest {
        val recognition = recognizer().recognize(card("Sol Ring", "0263", "C21"))

        assertEquals(sol, recognition.reading.best?.printing)
        assertTrue(recognition.reading.autoAccept)
        assertEquals("standard", recognition.extraction?.template?.id)
    }

    @Test
    fun withNoCatalogInstalledEveryCardIsUnreadable() = runTest {
        catalog.names = emptyList()

        val recognition = recognizer().recognize(card("Sol Ring", "0263", "C21"))

        assertEquals(ScanReading.UNREADABLE, recognition.reading)
        assertNull(recognition.extraction)
    }

    @Test
    fun textThatIsNoCardIsUnreadable() = runTest {
        assertEquals(ScanReading.UNREADABLE, recognizer().recognize(listOf(emptyList())).reading)
    }

    @Test
    fun theMatcherIsBuiltOncePerCatalogAndAgainAfterASwap() = runTest {
        val recognizer = recognizer()
        recognizer.warmUp()
        recognizer.recognize(card("Sol Ring", "0263", "C21"))
        recognizer.recognize(card("Sol Ring", "0263", "C21"))
        assertEquals(1, catalog.allNamesCalls)
        assertEquals(null, recognizer.recognize(card("Lightning Bolt", "0187", "CLB")).reading.best?.printing?.takeIf { it == bolt })

        catalog.printings = listOf(sol, bolt)
        catalog.names = listOf(CardName(sol.oracleId, sol.name), CardName(bolt.oracleId, bolt.name))
        version.value = 2L

        assertEquals(bolt, recognizer.recognize(card("Lightning Bolt", "0187", "CLB")).reading.best?.printing)
        assertEquals(2, catalog.allNamesCalls)
    }
}
```

- [ ] **Step 2: Run the tests to see where they stand**

Run: `./gradlew :shared:recognition:jvmTest --tests '*RecordedCapturesTest*' --tests '*CardRecognizerTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'CardRecognizer'`. (`RecordedCapturesTest` needs nothing new: with `CardRecognizerTest.kt` left out it already passes on Tasks 1 to 3, which is the point of those tasks.)

- [ ] **Step 3: Write the recognizer**

Create `shared/recognition/src/commonMain/kotlin/dev/edulpn/cardscanner/recognition/CardRecognizer.kt`:

```kotlin
package dev.edulpn.cardscanner.recognition

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.recognition.clues.CollectorLineParser
import dev.edulpn.cardscanner.recognition.clues.NameClueReader
import dev.edulpn.cardscanner.recognition.names.TrigramNameMatcher
import dev.edulpn.cardscanner.recognition.regions.ClueExtractor
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.resolver.Resolver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * From the text on a card to what the card is: the clue extractor and the resolver behind one call. The name matcher
 * and the set codes come from the installed catalog, so they are rebuilt when [catalogVersion] changes (a catalog
 * swap), the way the card search rebuilds its matcher.
 */
class CardRecognizer(
    private val catalog: CatalogStore,
    private val catalogVersion: StateFlow<Long>,
    private val compute: CoroutineDispatcher,
) {
    private val resolver = Resolver(catalog)
    private val mutex = Mutex()
    private var cached: Pair<Long, ClueExtractor>? = null

    /** What recognition made of one capture. */
    data class Recognition(val reading: ScanReading, val extraction: ClueExtractor.Extraction?)

    /**
     * [frames] holds the text lines of each frame of one capture. With no catalog installed, or nothing legible,
     * the reading is [ScanReading.UNREADABLE].
     */
    suspend fun recognize(frames: List<List<TextLine>>): Recognition {
        val extractor = extractor() ?: return Recognition(ScanReading.UNREADABLE, null)
        val extraction = withContext(compute) { extractor.extract(frames) } ?: return Recognition(ScanReading.UNREADABLE, null)
        return Recognition(resolver.resolve(extraction.clues), extraction)
    }

    /** Builds the matcher now, so the first capture doesn't wait for it. */
    suspend fun warmUp() {
        extractor()
    }

    private suspend fun extractor(): ClueExtractor? = mutex.withLock {
        val version = catalogVersion.value
        cached?.takeIf { it.first == version }?.second ?: run {
            val names = catalog.allNames()
            if (names.isEmpty()) {
                null
            } else {
                val setCodes = catalog.setCodes()
                withContext(compute) { ClueExtractor(NameClueReader(TrigramNameMatcher(names)), CollectorLineParser(setCodes)) }
                    .also { cached = version to it }
            }
        }
    }
}
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:recognition:jvmTest --tests '*RecordedCapturesTest*' --tests '*CardRecognizerTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 12 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (592 JVM tests once Tasks 1 to 3 are merged).

```bash
git add shared/recognition
git commit -m "Add the card recognizer and captures recorded from real cards"
```

---

### Task 5: The capture port

What a scan session needs from the camera and recognition, as the domain sees it: one call that takes a card's picture and says what the card is.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/CardCapture.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/ScanFakes.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt`

**Interfaces:**
- Consumes (M2a): `ScanReading`, `CommitScan`, `StartScanSession`.
- Produces:
  - `data class FrameArea(left, top, right, bottom)`, `sealed interface CameraStatus { Starting, Ready, Unavailable(reason) }`, `data class CapturedCard(reading: ScanReading, photo: String?)`, `class CaptureFailed(message, cause)`
  - `interface CardCapture { val camera: StateFlow<CameraStatus>; val guide: FrameArea; suspend fun prepare(); suspend fun capture(): CapturedCard?; fun zoomBy(factor: Double) }`
  - `class FakeCardCapture : CardCapture` (`next(vararg ScanReading)`, `captures`, `failure`, `gate`, `zooms`, `prepared`)
  - `TestCollection.commitScan`, `TestCollection.startScanSession`

**Rules these encode:**
- **The port is the domain's, so screens need nothing else.** `:shared:features` depends on the domain only (§4.2); Task 6 implements the port over the camera, the text reader and recognition.
- **`capture` has three outcomes.** A `CapturedCard`, whose reading may be `UNREADABLE`; `null`, when another capture is still running; and `CaptureFailed`, when no picture could be taken. Only the last is an error (§11.1).
- **`CameraStatus.Unavailable` carries the sentence the user reads.** The domain doesn't know why a camera fails; the platform does, and says it in plain words.
- **The fake behaves like the real thing where the screen can tell:** a second `capture` during a gated one returns `null`, and a failure is thrown once.

This task adds no behavior of its own, so it has no test of its own: Task 8's ViewModel tests are the fake's first user.

- [ ] **Step 1: Write the port**

Create `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/scan/CardCapture.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.scan

import kotlinx.coroutines.flow.StateFlow

/** A rectangle in the camera's picture, as fractions of its width and height. `(0, 0)` is the top-left corner. */
data class FrameArea(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        require(left >= 0.0 && top >= 0.0 && right <= 1.0 && bottom <= 1.0 && left < right && top < bottom) {
            "Not an area inside the picture: $left, $top, $right, $bottom"
        }
    }
}

/** Whether the camera can take a picture right now. */
sealed interface CameraStatus {
    /** Not open yet: the viewfinder isn't on screen, or the camera is still starting. */
    data object Starting : CameraStatus

    data object Ready : CameraStatus

    /** The camera can't be used; [reason] is shown to the user as it is (spec §11.1). */
    data class Unavailable(val reason: String) : CameraStatus
}

/** One captured card: what recognition made of it, and the platform's reference to its photo (spec §7.9). */
data class CapturedCard(val reading: ScanReading, val photo: String?)

/** No picture could be taken. A picture nothing could be read from is not a failure: it is [ScanReading.UNREADABLE]. */
class CaptureFailed(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The camera and recognition, as a scan session sees them (spec §5): one call takes a card's picture and says what
 * the card is. One instance serves one scan session.
 */
interface CardCapture {
    val camera: StateFlow<CameraStatus>

    /** The part of the viewfinder the card has to fill. The scan screen draws it; the picture is cut to it. */
    val guide: FrameArea

    /** Gets recognition ready (it builds its name index from the catalog), so the first card doesn't wait for that. */
    suspend fun prepare()

    /**
     * The shutter button or a volume key (spec §5.3). Returns null while another capture is still running, so a
     * double press doesn't scan one card twice. Throws [CaptureFailed] when no picture could be taken.
     */
    suspend fun capture(): CapturedCard?

    /**
     * A pinch on the viewfinder: zooms in ([factor] above 1) or out, within what the camera allows. Held by hand the
     * card is moved to fill the guide; in the stand, zooming does that.
     */
    fun zoomBy(factor: Double)
}
```

- [ ] **Step 2: Write the fake and give the test kit scan sessions**

Create `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/ScanFakes.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CapturedCard
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow

/** A camera that "captures" whatever the test queued with [next], in order. With nothing queued, the card is unreadable. */
class FakeCardCapture : CardCapture {
    override val camera = MutableStateFlow<CameraStatus>(CameraStatus.Ready)
    override val guide = FrameArea(0.225, 0.212, 0.775, 0.788)

    private val queued = ArrayDeque<ScanReading>()
    var captures = 0
        private set

    /** When set, the next capture throws it. */
    var failure: Exception? = null

    /** When set, every capture suspends until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    /** True while a capture is running: a second one then returns null, like a second press of the shutter. */
    private var busy = false

    val zooms = mutableListOf<Double>()
    var prepared = false
        private set

    override suspend fun prepare() {
        prepared = true
    }

    override fun zoomBy(factor: Double) {
        zooms += factor
    }

    fun next(vararg readings: ScanReading) {
        queued += readings
    }

    override suspend fun capture(): CapturedCard? {
        if (busy) return null
        busy = true
        try {
            gate?.await()
            failure?.let { failure = null; throw it }
            captures++
            return CapturedCard(queued.removeFirstOrNull() ?: ScanReading.UNREADABLE, photo = "photo-$captures")
        } finally {
            busy = false
        }
    }
}
```

```diff
diff --git a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt
--- a/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt
+++ b/shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt
@@ -18,10 +18,12 @@ import dev.edulpn.cardscanner.domain.collection.ManageSlots
 import dev.edulpn.cardscanner.domain.collection.MoveCopies
 import dev.edulpn.cardscanner.domain.collection.RemoveCopies
 import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
+import dev.edulpn.cardscanner.domain.scan.CommitScan
+import dev.edulpn.cardscanner.domain.scan.StartScanSession
 import kotlin.time.ExperimentalTime
 
 /**
- * What a screen test drives: a ledger over an in-memory store, every M1a use case over it, and a fake catalog holding
+ * What a screen test drives: a ledger over an in-memory store, every M1a use case and scan sessions over it, and a fake catalog holding
  * [printings]. Copies, folders and slots made by the use cases get ids `id-1`, `id-2`, …; batches get `batch-1`, ….
  */
 class TestCollection(printings: List<Printing> = emptyList()) {
@@ -42,6 +44,8 @@ class TestCollection(printings: List<Printing> = emptyList()) {
     val containers = ManageContainers(ledger, clock, ids)
     val slots = ManageSlots(ledger, ids)
     val checkDeck = CheckDeck(ledger, catalog)
+    val commitScan = CommitScan(ledger, clock, ids)
+    val startScanSession = StartScanSession(ledger, catalog, commitScan, editCopy, ids)
 
     /** Commits [events] as one batch labelled "seed". */
     suspend fun seed(vararg events: CollectionEvent) {
```

- [ ] **Step 3: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL, with the same number of tests as before this task (592 JVM tests once Tasks 1 to 4 are merged).

```bash
git add shared/domain shared/testing
git commit -m "Add the capture port"
```

---

### Task 6: `:shared:platform` and the capture pipeline

The new module (spec §4.4): the camera's and the text reader's interfaces, and `CardScanner`, which joins them to recognition behind the domain's port.

**Files:**
- Create: `shared/platform/build.gradle.kts`
- Create: `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraSource.kt`
- Create: `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/text/TextReader.kt`
- Create: `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/ScanPhotos.kt`
- Create: `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/CaptureRecorder.kt`
- Create: `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/CardScanner.kt`
- Modify: `settings.gradle.kts`
- Modify: `gradle/libs.versions.toml`
- Test: `shared/platform/src/commonTest/kotlin/dev/edulpn/cardscanner/platform/scan/CardScannerTest.kt`

**Interfaces:**
- Consumes: Task 5's `CardCapture`, `CameraStatus`, `FrameArea`, `CapturedCard`, `CaptureFailed`; Task 4's `CardRecognizer`; Task 3's `TextLine`; M2a's `PixelImage` and `CaptureTrigger`.
- Produces:
  - `interface CameraSource { val status: StateFlow<CameraStatus>; suspend fun capture(area: FrameArea, longSide: Int): PixelImage; fun zoomBy(factor: Double) }`, `class CameraFailure(message, cause)`
  - `interface TextReader { suspend fun read(image: PixelImage): List<TextLine> }`
  - `interface ScanPhotos { suspend fun save(image: PixelImage): String; fun clear() }`
  - `interface CaptureRecorder { suspend fun record(image, lines, recognition) }` and `CaptureRecorder.None`
  - `class CardScanner(cameraSource, textReader, recognizer, photos, recorder, trigger, clock = TimeSource.Monotonic) : CardCapture`, with `CardScanner.GUIDE`, `CAPTURE_AREA` and `CARD_LONG_SIDE`
  - version-catalog entries `androidx-camera-core`, `-camera2`, `-lifecycle`, `-compose` (1.7.0) and `mlkit-text-recognition` (16.0.1)

**Rules these encode:**
- **Once the picture exists, nothing fails the capture (§11.1).** The photo is saved, the text read, the card recognized and the capture recorded, each on its own: if one of them throws, the others still run, and the card comes back as far as it got. A text reader that throws gives `UNREADABLE` with its photo.
- **No picture is the one failure.** Whatever the camera throws becomes `CaptureFailed` with the camera's own sentence.
- **Every capture goes through the trigger, and always leaves it.** `onManualCapture` refuses a second capture while one runs, which is where `capture` returns `null`. `onCaptureFinished` is called in a `finally`: without it the trigger would stay in its capture state and the shutter would be dead (the M2a review's finding). The trigger isn't thread-safe, so both calls sit behind one lock.
- **The picture is cut to the middle of the frame, not to the guide.** `CAPTURE_AREA` leaves out only the outer edge; `GUIDE` is what the screen draws. The numbers and their reasons are in **What the hardware said**.
- **The camera owns nothing it returns.** `CameraSource.capture` gives the caller its own pixels, so nothing here can be changed under a reader (the M2a review's point about camera buffers).
- **The module has no Android code yet.** Its build file already lists CameraX and ML Kit for `androidMain`, and the Compose compiler for the viewfinder, so Task 7 only adds files. The Compose runtime is in `commonMain` because the compiler plugin wants it on every target.

- [ ] **Step 1: Create the module**

Create `shared/platform/build.gradle.kts`:

```kotlin
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    android {
        namespace = "dev.edulpn.cardscanner.platform"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(projects.shared.domain)
            api(projects.shared.recognition)
            // The Android viewfinder is a composable, and the Compose compiler needs the runtime on every target.
            implementation(libs.compose.runtime)
        }
        androidMain.dependencies {
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.jb.lifecycle.runtime.compose)
            implementation(libs.androidx.camera.core)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.compose)
            implementation(libs.mlkit.text.recognition)
        }
        commonTest.dependencies {
            implementation(projects.shared.testing)
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
```

```diff
diff --git a/gradle/libs.versions.toml b/gradle/libs.versions.toml
--- a/gradle/libs.versions.toml
+++ b/gradle/libs.versions.toml
@@ -14,6 +14,8 @@ jb-navigation = "2.10.0"
 coil = "3.6.3"
 androidx-activity = "1.13.0"
 androidx-work = "2.12.0"
+androidx-camera = "1.7.0"
+mlkit-text-recognition = "16.0.1"
 kotest = "6.2.7"
 junit = "4.13.2"
 android-compileSdk = "37"
@@ -57,6 +59,11 @@ coil-compose = { module = "io.coil-kt.coil3:coil-compose", version.ref = "coil"
 coil-network-ktor3 = { module = "io.coil-kt.coil3:coil-network-ktor3", version.ref = "coil" }
 androidx-activity-compose = { module = "androidx.activity:activity-compose", version.ref = "androidx-activity" }
 androidx-work-runtime = { module = "androidx.work:work-runtime", version.ref = "androidx-work" }
+androidx-camera-core = { module = "androidx.camera:camera-core", version.ref = "androidx-camera" }
+androidx-camera-camera2 = { module = "androidx.camera:camera-camera2", version.ref = "androidx-camera" }
+androidx-camera-lifecycle = { module = "androidx.camera:camera-lifecycle", version.ref = "androidx-camera" }
+androidx-camera-compose = { module = "androidx.camera:camera-compose", version.ref = "androidx-camera" }
+mlkit-text-recognition = { module = "com.google.mlkit:text-recognition", version.ref = "mlkit-text-recognition" }
 kotest-property = { module = "io.kotest:kotest-property", version.ref = "kotest" }
 junit = { module = "junit:junit", version.ref = "junit" }
 
diff --git a/settings.gradle.kts b/settings.gradle.kts
--- a/settings.gradle.kts
+++ b/settings.gradle.kts
@@ -27,5 +27,6 @@ include(":shared:domain")
 include(":shared:testing")
 include(":shared:recognition")
 include(":shared:data")
+include(":shared:platform")
 include(":shared:features")
 include(":shared:app")
```

- [ ] **Step 2: Write the failing test**

Create `shared/platform/src/commonTest/kotlin/dev/edulpn/cardscanner/platform/scan/CardScannerTest.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.platform.camera.CameraFailure
import dev.edulpn.cardscanner.platform.camera.CameraSource
import dev.edulpn.cardscanner.platform.text.TextReader
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardScannerTest {
    private val sol = aPrinting(1, name = "Sol Ring", setCode = "c21", collectorNumber = "263")
    private val catalog = FakeCatalogStore(printings = listOf(sol), names = listOf(CardName(sol.oracleId, sol.name)))
    private val solRingLines = listOf(
        TextLine("Sol Ring", Region(0.15, 0.12, 0.45, 0.16), 0.95),
        TextLine("U 0263", Region(0.14, 0.86, 0.26, 0.88), 0.9),
        TextLine("C21 • EN", Region(0.14, 0.88, 0.3, 0.9), 0.9),
    )

    private class FakeCamera : CameraSource {
        override val status = MutableStateFlow<CameraStatus>(CameraStatus.Ready)
        var failure: Exception? = null
        var gate: CompletableDeferred<Unit>? = null
        val areas = mutableListOf<FrameArea>()
        val zooms = mutableListOf<Double>()

        override fun zoomBy(factor: Double) {
            zooms += factor
        }

        override suspend fun capture(area: FrameArea, longSide: Int): PixelImage {
            areas += area
            gate?.await()
            failure?.let { throw it }
            return PixelImage(2, 2, IntArray(4))
        }
    }

    private class FakeTextReader(var lines: List<TextLine>, var failure: Exception? = null) : TextReader {
        override suspend fun read(image: PixelImage): List<TextLine> {
            failure?.let { throw it }
            return lines
        }
    }

    private class FakePhotos(var failure: Exception? = null) : ScanPhotos {
        var saved = 0
        var cleared = false

        override suspend fun save(image: PixelImage): String {
            failure?.let { throw it }
            return "photo-${++saved}"
        }

        override fun clear() {
            cleared = true
        }
    }

    private class Recorded : CaptureRecorder {
        val readings = mutableListOf<ScanReading>()
        override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) {
            readings += recognition.reading
        }
    }

    private val camera = FakeCamera()
    private val reader = FakeTextReader(solRingLines)
    private val photos = FakePhotos()
    private val recorder = Recorded()

    private fun TestScope.scanner() = CardScanner(
        camera,
        reader,
        CardRecognizer(catalog, MutableStateFlow(1L), StandardTestDispatcher(testScheduler)),
        photos,
        recorder,
        CaptureTrigger(),
    )

    @Test
    fun aCaptureReadsTheCardAndKeepsItsPhoto() = runTest {
        val captured = scanner().capture()!!

        assertEquals(sol.id, captured.reading.best?.printing?.id)
        assertTrue(captured.reading.autoAccept)
        assertEquals("photo-1", captured.photo)
        assertEquals(listOf(CardScanner.CAPTURE_AREA), camera.areas)
        assertEquals(listOf(captured.reading), recorder.readings)
    }

    @Test
    fun aPictureNothingCanBeReadFromIsStillACapturedCard() = runTest {
        reader.lines = emptyList()

        val captured = scanner().capture()!!

        assertEquals(ScanReading.UNREADABLE, captured.reading)
        assertEquals("photo-1", captured.photo)
    }

    @Test
    fun aTextReaderThatFailsLeavesTheCardUnreadable() = runTest {
        reader.failure = IllegalStateException("model missing")

        assertEquals(ScanReading.UNREADABLE, scanner().capture()!!.reading)
    }

    @Test
    fun aPhotoThatCannotBeSavedDoesNotLoseTheCard() = runTest {
        photos.failure = IllegalStateException("disk full")

        val captured = scanner().capture()!!

        assertNull(captured.photo)
        assertEquals(sol.id, captured.reading.best?.printing?.id)
    }

    @Test
    fun aCameraFailureIsReportedAndTheNextCaptureStillWorks() = runTest {
        val scanner = scanner()
        camera.failure = CameraFailure("The camera isn't ready yet.")

        val failure = assertFailsWith<CaptureFailed> { scanner.capture() }
        assertEquals("The camera isn't ready yet.", failure.message)

        camera.failure = null
        assertEquals(sol.id, scanner.capture()!!.reading.best?.printing?.id)
    }

    @Test
    fun preparingBuildsTheNameIndexBeforeTheFirstCapture() = runTest {
        val scanner = scanner()

        scanner.prepare()
        assertEquals(1, catalog.allNamesCalls)

        scanner.capture()
        assertEquals(1, catalog.allNamesCalls)
    }

    @Test
    fun aPinchZoomsTheCamera() = runTest {
        scanner().zoomBy(1.2)

        assertEquals(listOf(1.2), camera.zooms)
    }

    @Test
    fun aSecondPressDuringACaptureTakesNoSecondPicture() = runTest {
        val scanner = scanner()
        camera.gate = CompletableDeferred()
        val first = async { scanner.capture() }
        runCurrent()

        assertNull(scanner.capture())

        camera.gate!!.complete(Unit)
        assertEquals(sol.id, first.await()!!.reading.best?.printing?.id)
        assertEquals(1, camera.areas.size)
    }
}
```

- [ ] **Step 3: Run the test to see it fail**

Run: `./gradlew :shared:platform:jvmTest --console=plain`
Expected: the build fails with `Unresolved reference 'CardScanner'`, and the same for the module's other new types (`CameraSource`, `TextReader`, `ScanPhotos`, `CaptureRecorder`, `CameraFailure`).

- [ ] **Step 4: Write the interfaces and the pipeline**

Create `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraSource.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.camera

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.flow.StateFlow

/**
 * The device's camera (spec §4.1). The platform opens it while its viewfinder is on screen and closes it when the
 * viewfinder leaves, so nothing here opens or closes it.
 */
interface CameraSource {
    val status: StateFlow<CameraStatus>

    /**
     * Focuses on the middle of [area], takes one picture and returns the part of it inside [area], upright, scaled
     * down so its longer side is at most [longSide] pixels. The pixels are the caller's: nothing else holds on to
     * them. Throws [CameraFailure] when the camera isn't ready or the picture can't be taken.
     */
    suspend fun capture(area: FrameArea, longSide: Int): PixelImage

    /** Multiplies the zoom by [factor], within the camera's limits. Does nothing while the camera isn't open. */
    fun zoomBy(factor: Double)
}

class CameraFailure(message: String, cause: Throwable? = null) : Exception(message, cause)
```

Create `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/text/TextReader.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.text

import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine

/** Reads the text in a picture (spec §4.1). On Android this is ML Kit with its bundled Latin model. */
interface TextReader {
    /** Every line of text found in [image], in no particular order. Empty when there is none. Throws when the engine fails. */
    suspend fun read(image: PixelImage): List<TextLine>
}
```

Create `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/ScanPhotos.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.recognition.image.PixelImage

/**
 * The photos of one scan session (spec §7.9): each captured card's picture is kept while the session lasts, so the
 * tray can show it next to a card that needs review, and all of them are deleted when the session ends.
 */
interface ScanPhotos {
    /** Saves [image] and returns a reference an image loader can show: a file path on Android. */
    suspend fun save(image: PixelImage): String

    /** Deletes every photo of the session. */
    fun clear()
}
```

Create `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/CaptureRecorder.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine

/**
 * Keeps what each capture read, so clue fixtures can be made from real cards (spec §11.2). Only debug builds record;
 * everywhere else this is [None].
 */
interface CaptureRecorder {
    suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition)

    object None : CaptureRecorder {
        override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) = Unit
    }
}
```

Create `shared/platform/src/commonMain/kotlin/dev/edulpn/cardscanner/platform/scan/CardScanner.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.CapturedCard
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.platform.camera.CameraSource
import dev.edulpn.cardscanner.platform.text.TextReader
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.regions.TextLine
import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

/**
 * One scan session's capture pipeline (spec §5): camera → text reader → clues → resolver. The camera cuts the
 * picture to its middle, around the [guide], which stands in for the card outline until stand calibration and outline
 * detection (M2c) find the card themselves.
 *
 * A capture goes through the session's [CaptureTrigger], so a second press while one is running takes no second
 * picture, and the live trigger (M2c) can share it.
 */
class CardScanner(
    private val cameraSource: CameraSource,
    private val textReader: TextReader,
    private val recognizer: CardRecognizer,
    private val photos: ScanPhotos,
    private val recorder: CaptureRecorder,
    private val trigger: CaptureTrigger,
    private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : CardCapture {
    private val start = clock.markNow()

    /** The trigger isn't thread-safe; every call to it goes through this. */
    private val triggerLock = Mutex()

    override val camera: StateFlow<CameraStatus> get() = cameraSource.status
    override val guide: FrameArea get() = GUIDE

    override suspend fun prepare() = recognizer.warmUp()

    override suspend fun capture(): CapturedCard? {
        if (!triggerLock.withLock { trigger.onManualCapture() }) return null
        try {
            val image = try {
                cameraSource.capture(CAPTURE_AREA, CARD_LONG_SIDE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw CaptureFailed(e.message ?: "The camera couldn't take a picture.", e)
            }
            // From here on nothing fails the capture (spec §11.1): the picture exists, so the card gets a tray item.
            val photo = quietly { photos.save(image) }
            val lines: List<TextLine> = quietly { textReader.read(image) }.orEmpty()
            val recognition = quietly { recognizer.recognize(listOf(lines)) } ?: CardRecognizer.Recognition(ScanReading.UNREADABLE, null)
            quietly { recorder.record(image, lines, recognition) }
            return CapturedCard(recognition.reading, photo)
        } finally {
            // Always, or the trigger would stay in its capture state and the shutter would stop working.
            triggerLock.withLock { trigger.onCaptureFinished(start.elapsedNow().inWholeMilliseconds) }
        }
    }

    override fun zoomBy(factor: Double) = cameraSource.zoomBy(factor)

    private inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /**
         * A card-shaped area (63 × 88) in the middle of an upright 3:4 picture, 55 % of its width. At 1× zoom a card
         * fills it about 13 cm from the Pixel 10 Pro's main lens, which focuses from 10.5 cm; that is also about the
         * size of a card on the floor of the stand's tray. It is where to aim, not a frame the card must match:
         * the clue extractor finds the card's text wherever it is in the cut-out.
         */
        val GUIDE = FrameArea(left = 0.225, top = 0.212, right = 0.775, bottom = 0.788)

        /**
         * What is cut out of the picture: everything but its outer edge. In the stand the main lens isn't over the
         * middle of the tray, so a card there lies well to one side of the guide, and it grows as the pile does.
         */
        val CAPTURE_AREA = FrameArea(left = 0.09, top = 0.073, right = 0.91, bottom = 0.927)

        /**
         * The cut-out's longer side in pixels. A card on the tray floor is then about 1,240 pixels long; on the Pixel
         * 10 Pro a foil card's collector line still reads at 850 (measured in the stand, 2026-11-30).
         */
        const val CARD_LONG_SIDE = 2000
    }
}
```

- [ ] **Step 5: Run the test to see it pass**

Run: `./gradlew :shared:platform:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, 8 tests.

- [ ] **Step 6: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (600 JVM tests once Tasks 1 to 5 are merged).

```bash
git add shared/platform settings.gradle.kts gradle/libs.versions.toml
git commit -m "Add :shared:platform with the camera, the text reader and the capture pipeline"
```

---

### Task 7: CameraX, ML Kit, photos and the capture recorder

The Android side of Task 6's interfaces. Nothing here can run in a JVM test: it is compiled now, wired in Task 11 and checked on the phone in Task 12.

**Files:**
- Create: `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraXCamera.kt`
- Create: `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraViewfinder.kt`
- Create: `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/text/MlKitTextReader.kt`
- Create: `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/scan/FileScanPhotos.kt`
- Create: `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/scan/FileCaptureRecorder.kt`

**Interfaces:**
- Consumes: Task 6's `CameraSource`, `CameraFailure`, `TextReader`, `ScanPhotos`, `CaptureRecorder`; Task 5's `CameraStatus`, `FrameArea`; Task 4's `CardRecognizer.Recognition`.
- Produces:
  - `class CameraXCamera(context: Context, compute: CoroutineDispatcher) : CameraSource` with `suspend fun open(owner: LifecycleOwner)`, `fun close()` and `val surfaceRequest: StateFlow<SurfaceRequest?>`
  - `@Composable fun CameraViewfinder(camera: CameraXCamera, modifier: Modifier = Modifier)`
  - `class MlKitTextReader : TextReader`
  - `class FileScanPhotos(root: File, io: CoroutineDispatcher) : ScanPhotos`
  - `class FileCaptureRecorder(directory: File, io: CoroutineDispatcher) : CaptureRecorder`

**Rules these encode:**
- **Only the screen the camera was last opened for can close it, and only that screen's viewfinder shows its picture.** A scan screen that is still fading out when the next one opens (Done, then Scan at once: Android's default transition takes 700 ms) leaves the composition after the new one opened the camera. Its `close(owner)` is then ignored, and it shows nothing meanwhile, because a surface request is answered once; for the same reason `open` forgets the last owner's request.
- **The camera is open exactly while the viewfinder is on screen.** `CameraViewfinder` opens it for the screen's lifecycle owner and closes it when it leaves the composition, so the camera is released when the user leaves the scan screen and, through CameraX's lifecycle binding, when the app goes to the background. It also keeps the screen on: a phone in the stand gets no touches for minutes.
- **A camera that can't open is a status, not a crash.** `open` never throws; `status` becomes `Unavailable` with a sentence that says what to do.
- **Preview and stills are both 4:3.** The scan screen shows the whole 3:4 picture, so a fraction of the viewfinder is the same fraction of the still, and the guide drawn on one is the area of the other.
- **Focus first, then the still (§5.4).** One autofocus on the middle of the cut-out, held three seconds at most. Its result is ignored: out of range or timed out, the picture is taken anyway. The metering point is given in the sensor's orientation, which is a quarter turn from the upright picture.
- **The still is turned upright, cut and scaled off the main thread,** and handed over as plain ARGB pixels the caller owns. A capture cancelled after the camera delivered its image closes that image, or CameraX would stall waiting for it.
- **Zoom is remembered while the app runs,** between the camera's own minimum (below 1× the Pixel switches to its ultrawide lens) and 4×.
- **ML Kit's boxes become fractions of the picture.** A line without a box, or with an empty one, is dropped. The recognizer is created on first use: the bundled model loads in about a second, once.
- **Photos are JPEGs in a folder that belongs to one session, under a new name every time.** `clear` deletes the folder. The names are new because Coil caches a file by its path alone: with `card-1.jpg` in the same folder for every session, the second session's first card showed the first session's photo (plan review, probed). What a killed app left under the root is deleted with the session's first save, off the main thread.
- **The recorder writes a picture and a JSON file per capture.** The JSON holds the lines, the template that read them, the clues and the candidates: enough to write a fixture from, and no art. It is constructed only in debug builds (Task 11).

- [ ] **Step 1: Write the camera and its viewfinder**

Create `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraXCamera.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.common.util.concurrent.ListenableFuture
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * The back camera through CameraX (spec §4.1): a preview for the viewfinder and full-resolution stills for
 * recognition. [CameraViewfinder] opens it with [open] while it is on screen and closes it when it leaves, so the
 * camera follows the screen's lifecycle and is released when the app goes to the background.
 *
 * Call [open], [close] and [zoomBy] from the main thread, as CameraX requires.
 */
class CameraXCamera(
    private val context: Context,
    /** Where pictures are turned upright, cut and scaled. */
    private val compute: CoroutineDispatcher,
) : CameraSource {
    private val _status = MutableStateFlow<CameraStatus>(CameraStatus.Starting)
    override val status: StateFlow<CameraStatus> = _status.asStateFlow()

    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)

    /** What the viewfinder draws the preview into. */
    val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    private val _owner = MutableStateFlow<LifecycleOwner?>(null)

    /** Whom the camera is open for: only that screen's viewfinder shows [surfaceRequest]. */
    val owner: StateFlow<LifecycleOwner?> = _owner.asStateFlow()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null

    /** Kept while the app runs, so the zoom the user pinched to is still there when the camera opens again. */
    private var zoom = INITIAL_ZOOM

    /** Opens the camera for as long as [owner] is started. Never throws: a camera that can't open shows in [status]. */
    suspend fun open(owner: LifecycleOwner) {
        _owner.value = owner
        // The last owner's request was answered already; the new owner's viewfinder waits for its own.
        _surfaceRequest.value = null
        _status.value = CameraStatus.Starting
        try {
            val provider = ProcessCameraProvider.awaitInstance(context).also { this.provider = it }
            // Both use cases are 4:3, so the guide drawn over the preview is the same part of the still.
            val fourByThree = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            val preview = Preview.Builder().setResolutionSelector(fourByThree.build()).build()
            preview.setSurfaceProvider { request -> _surfaceRequest.value = request }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(fourByThree.setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY).build())
                .build()
            provider.unbindAll()
            val bound = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
            bound.cameraControl.setZoomRatio(clampedZoom(bound, zoom))
            camera = bound
            imageCapture = capture
            _status.value = CameraStatus.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _status.value = CameraStatus.Unavailable("The camera couldn't be opened. Close other apps that use it and come back.")
        }
    }

    /**
     * Closes the camera if [owner] is the one it was last opened for. A scan screen that is still fading out when the
     * next one opens closes after that one opened, and must not take the camera away from it.
     */
    fun close(owner: LifecycleOwner) {
        if (_owner.value !== owner) return
        _owner.value = null
        provider?.unbindAll()
        camera = null
        imageCapture = null
        _surfaceRequest.value = null
        _status.value = CameraStatus.Starting
    }

    override fun zoomBy(factor: Double) {
        val camera = camera ?: return
        zoom = clampedZoom(camera, zoom * factor.toFloat())
        camera.cameraControl.setZoomRatio(zoom)
    }

    override suspend fun capture(area: FrameArea, longSide: Int): PixelImage {
        val camera = camera ?: throw CameraFailure("The camera isn't ready yet.")
        val imageCapture = imageCapture ?: throw CameraFailure("The camera isn't ready yet.")
        focusOn(camera, area)
        val proxy = try {
            takePicture(imageCapture)
        } catch (e: ImageCaptureException) {
            throw CameraFailure("The camera couldn't take the picture. Try again.", e)
        }
        // Closed here and not inside the block: a cancellation between the picture and the cut never enters it.
        return try {
            withContext(compute) { cut(proxy, area, longSide) }
        } finally {
            proxy.close()
        }
    }

    /**
     * One autofocus on the middle of [area] before the picture (spec §5.4): the distance to the top card changes as
     * the pile grows. A focus that fails or times out doesn't stop the capture; the picture is taken as it is.
     */
    private suspend fun focusOn(camera: Camera, area: FrameArea) {
        // The factory works in the sensor's own orientation: turned a quarter from the upright picture.
        val rotation = camera.cameraInfo.sensorRotationDegrees
        val x = ((area.left + area.right) / 2).toFloat()
        val y = ((area.top + area.bottom) / 2).toFloat()
        val (sensorX, sensorY) = when (rotation) {
            90 -> y to 1f - x
            180 -> 1f - x to 1f - y
            270 -> 1f - y to x
            else -> x to y
        }
        val point = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(sensorX, sensorY, FOCUS_AREA_SIZE)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(FOCUS_HOLD_SECONDS, TimeUnit.SECONDS)
            .build()
        try {
            camera.cameraControl.startFocusAndMetering(action).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Out of focus range, or the camera is closing: the capture decides what happens next.
        }
    }

    private suspend fun takePicture(capture: ImageCapture): ImageProxy = suspendCancellableCoroutine { continuation ->
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    // Resumed after a cancellation, the picture would never be closed and the camera would stall.
                    continuation.resume(image) { _, proxy, _ -> proxy.close() }
                }

                override fun onError(exception: ImageCaptureException) = continuation.resumeWithException(exception)
            },
        )
    }

    /** The part of the picture inside [area], upright, with its longer side at most [longSide] pixels. */
    private fun cut(proxy: ImageProxy, area: FrameArea, longSide: Int): PixelImage {
        val sensor = proxy.toBitmap()
        val turn = Matrix().apply { postRotate(proxy.imageInfo.rotationDegrees.toFloat()) }
        val upright = if (proxy.imageInfo.rotationDegrees == 0) sensor else Bitmap.createBitmap(sensor, 0, 0, sensor.width, sensor.height, turn, true)
        val left = (area.left * upright.width).roundToInt().coerceIn(0, upright.width - 1)
        val top = (area.top * upright.height).roundToInt().coerceIn(0, upright.height - 1)
        val width = ((area.right - area.left) * upright.width).roundToInt().coerceIn(1, upright.width - left)
        val height = ((area.bottom - area.top) * upright.height).roundToInt().coerceIn(1, upright.height - top)
        val card = Bitmap.createBitmap(upright, left, top, width, height)
        val scale = longSide.toFloat() / maxOf(width, height)
        val sized = if (scale >= 1f) card else Bitmap.createScaledBitmap(card, (width * scale).roundToInt(), (height * scale).roundToInt(), true)
        val pixels = IntArray(sized.width * sized.height)
        sized.getPixels(pixels, 0, sized.width, 0, 0, sized.width, sized.height)
        return PixelImage(sized.width, sized.height, pixels)
    }

    private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addListener(
            {
                try {
                    continuation.resume(get())
                } catch (e: Exception) {
                    continuation.resumeWithException(e.cause ?: e)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun clampedZoom(camera: Camera, ratio: Float): Float {
        val zoom = camera.cameraInfo.zoomState.value
        // Below 1× the phone switches to its ultrawide lens: that is what fits the top card of a full stand in the picture.
        val min = zoom?.minZoomRatio ?: 1f
        val max = minOf(zoom?.maxZoomRatio ?: 1f, MAX_ZOOM)
        return ratio.coerceIn(min, max)
    }

    private companion object {
        /** The main lens as it is: the guide and the cut-out's size are made for it (see `CardScanner`). */
        const val INITIAL_ZOOM = 1f
        const val MAX_ZOOM = 4f
        const val FOCUS_AREA_SIZE = 0.25f
        const val FOCUS_HOLD_SECONDS = 3L
    }
}
```

Create `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/camera/CameraViewfinder.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.camera

import androidx.camera.compose.CameraXViewfinder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * The camera's live picture. The camera is open exactly while this is on screen, and the screen stays on meanwhile:
 * a phone lying in the stand gets no touches for minutes at a time.
 */
@Composable
fun CameraViewfinder(camera: CameraXCamera, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    LaunchedEffect(camera, owner) { camera.open(owner) }
    DisposableEffect(camera, owner, view) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            camera.close(owner)
        }
    }
    val request by camera.surfaceRequest.collectAsStateWithLifecycle()
    val openFor by camera.owner.collectAsStateWithLifecycle()
    // A screen that is fading out while the next one has the camera shows nothing: a surface request is answered once.
    if (openFor === owner) request?.let { CameraXViewfinder(surfaceRequest = it, modifier = modifier) }
}
```

- [ ] **Step 2: Write the text reader**

Create `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/text/MlKitTextReader.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.text

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ML Kit Text Recognition v2 with the Latin model bundled in the app (spec §4.1): it reads on first launch with no
 * network and no download through Play services.
 */
class MlKitTextReader : TextReader {
    private val recognizer: TextRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override suspend fun read(image: PixelImage): List<TextLine> {
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        val text = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val left = (box.left.toDouble() / image.width).coerceIn(0.0, 1.0)
            val top = (box.top.toDouble() / image.height).coerceIn(0.0, 1.0)
            val right = (box.right.toDouble() / image.width).coerceIn(0.0, 1.0)
            val bottom = (box.bottom.toDouble() / image.height).coerceIn(0.0, 1.0)
            if (left >= right || top >= bottom) null else TextLine(line.text, Region(left, top, right, bottom), line.confidence.toDouble().coerceIn(0.0, 1.0))
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
    }
}
```

- [ ] **Step 3: Write the photo store and the recorder**

Create `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/scan/FileScanPhotos.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import android.graphics.Bitmap
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A scan session's photos as JPEG files in a folder of their own under [root], in the app's cache (spec §7.9).
 * [clear] deletes that folder. Card art is Wizards' property, so the photos never leave the app's own storage.
 *
 * The folder's name is new every time: an image loader that caches by path would otherwise show an earlier session's
 * `card-1.jpg` for this session's first card.
 */
class FileScanPhotos(private val root: File, private val io: CoroutineDispatcher) : ScanPhotos {
    private val directory = File(root, UUID.randomUUID().toString())
    private val counter = AtomicInteger()

    private val leftoversCleared = AtomicBoolean(false)

    override suspend fun save(image: PixelImage): String = withContext(io) {
        // What earlier sessions left under the root goes first: a killed app never closed its session.
        if (leftoversCleared.compareAndSet(false, true)) root.listFiles()?.filter { it != directory }?.forEach { it.deleteRecursively() }
        directory.mkdirs()
        val file = File(directory, "card-${counter.incrementAndGet()}.jpg")
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        file.absolutePath
    }

    override fun clear() {
        directory.deleteRecursively()
    }

    private companion object {
        const val JPEG_QUALITY = 85
    }
}
```

Create `shared/platform/src/androidMain/kotlin/dev/edulpn/cardscanner/platform/scan/FileCaptureRecorder.kt`:

```kotlin
package dev.edulpn.cardscanner.platform.scan

import android.graphics.Bitmap
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Debug builds only: writes each capture's picture and what was read from it into [directory], as
 * `capture-<time>.jpg` and `capture-<time>.json`. Pull them with adb to make clue fixtures (spec §11.2). The JSON
 * holds text and numbers only and can be committed; the pictures show card art and stay local.
 */
class FileCaptureRecorder(private val directory: File, private val io: CoroutineDispatcher) : CaptureRecorder {
    override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) = withContext(io) {
        directory.mkdirs()
        val name = "capture-${System.currentTimeMillis()}"
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        File(directory, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        File(directory, "$name.json").writeText(json(image, lines, recognition).toString(1))
    }

    private fun json(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition): JSONObject {
        val extraction = recognition.extraction
        val reading = recognition.reading
        return JSONObject()
            .put("width", image.width)
            .put("height", image.height)
            .put(
                "lines",
                JSONArray(
                    lines.sortedWith(compareBy({ it.box.top }, { it.box.left })).map { line ->
                        JSONObject()
                            .put("text", line.text)
                            .put("confidence", line.confidence)
                            .put("box", JSONArray(listOf(line.box.left, line.box.top, line.box.right, line.box.bottom)))
                    },
                ),
            )
            .put("template", extraction?.template?.id)
            .put("upsideDown", extraction?.upsideDown)
            .put("nameText", extraction?.clues?.name?.text)
            .put("set", extraction?.clues?.collector?.setCode?.value)
            .put("number", extraction?.clues?.collector?.collectorNumber?.value)
            .put("language", extraction?.clues?.collector?.language?.code)
            .put("autoAccept", reading.autoAccept)
            .put("confidence", reading.confidence)
            .put(
                "candidates",
                JSONArray(
                    reading.candidates.map { candidate ->
                        JSONObject()
                            .put("name", candidate.printing.name)
                            .put("set", candidate.printing.setCode.value)
                            .put("number", candidate.printing.collectorNumber.value)
                            .put("score", candidate.score)
                    },
                ),
            )
    }

    private companion object {
        const val JPEG_QUALITY = 85
    }
}
```

- [ ] **Step 4: Compile it**

Run: `./gradlew :shared:platform:compileAndroidMain --console=plain`
Expected: BUILD SUCCESSFUL. This is all that can be checked before Task 11 wires the classes in: they need a device.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL, with the same number of tests as before this task (600 JVM tests once Tasks 1 to 6 are merged).

```bash
git add shared/platform
git commit -m "Implement the camera over CameraX and the text reader over ML Kit"
```

---

### Task 8: The scan ViewModel

Everything the scan screen does, without the screen: capturing, the tray as it is shown, a card's sheet, the answers and the undos (spec §5.8).

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanViewModel.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanViewModelTest.kt`

**Interfaces:**
- Consumes: Task 5's `CardCapture`, `CameraStatus`, `FrameArea`, `FakeCardCapture`, `TestCollection.startScanSession`; M2a's `StartScanSession`, `ScanSession`, `TrayItem`, `TrayStatus`, `OffListChoice`, `ScanIntent`, `ResolveLocalizedPrintings`, `LocalizedPrintingStore`; M0's `CardSearchRepository`, `CatalogStore`; M1's `CollectionLedger`.
- Produces:
  - `data class TrayCard(item: TrayItem, name: String, image: String?)`, `data class OpenCard(card, printings, copy, query, results)`, `data class CopyDetails(condition, language, pricePaid, acquiredOn, notes, flags)`, `data class ScanState(target, intent, camera, guide, capturing, cards, asksAboutOffListCards, open, message)` with `needsReview` and `committed`
  - `class ScanViewModel(targetId, intent, startScanSession, capture, ledger, catalog, search, localizedPrintings, resolveLocalizedPrintings, sessionScope: AutoCloseable) : ViewModel(sessionScope)` with `capture()`, `zoomBy`, `open`, `close`, `choose`, `cycleFinish`, `search`, `edit`, `remove`, `forget`, `undoLast`, `answerOffList`, `messageShown`, `retry`
  - `fun trayStatusLabel(status: TrayStatus): String`

**Rules these encode:**
- **The ViewModel owns the session; the scope is closed with it.** `sessionScope` is passed to `ViewModel`'s own closeables, so the scan-session scope (Task 11) is closed when the ViewModel is cleared, and not when the screen merely rotates.
- **A session that can't start is the screen's error state,** with retry: a target that was deleted, or "Already logged" asked for a folder.
- **One capture at a time.** `capturing` is set before the camera is asked and cleared in a `finally`, in one step with the tray as it then is: the screen waits for that moment when the user leaves during a capture (Task 9), and must see the card that was read. A press while it is set does nothing, and the port's own `null` (another capture running) is silently ignored.
- **A camera failure is a message, and scanning goes on (§11.1).** Nothing joins the tray, because there is no picture.
- **The tray card shows what the card says.** Its name and image are the localized printing's when the card is in another language and that printing is known; else the catalog's; and for a card nothing is known about, "Unknown card" and the captured photo (§7.9).
- **A non-English card's printing is fetched right away (§5.7).** After a commit or an edit that leaves a copy in another language than its printing, `ResolveLocalizedPrintings` runs, one run at a time; a failure (offline, usually) is left to the next sync and shows nothing.
- **The open sheet follows its card.** It is rebuilt from the tray on every change, and closes when its card leaves the tray. Choosing a printing, editing and removing close it, and only it: an action on one card never closes another card's sheet. A failed action leaves it open with the message.
- **One sheet is loading at a time.** Opening a card cancels a sheet that is still loading, and so does closing; a sheet that finishes loading shows the card as the tray has it then, or nothing if the card has left.
- **The off-list answer can commit cards too,** so it also asks for the printed names of the ones in another language.
- **Printed names that can't be read from the store don't stop the session:** it starts with the catalog's names.
- **`remove` does what the card's state allows:** undo for a committed card, discard for one that never went in. `forget` is the way out when undo is refused because the card was changed from another screen.
- **The finish chip cycles only through the printing's finishes (§5.8),** and does nothing for a printing with one.
- **Recognition is warmed up when the session starts,** so the first card doesn't wait for the name index.

- [ ] **Step 1: Write the failing test**

Create `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.lifecycle.ViewModelStore
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.domain.scan.TrayStatus
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeCardCapture
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.testUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ScanViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val solOld = aPrinting(2, name = "Sol Ring", oracle = 1, setCode = "c13", collectorNumber = "259", releasedAt = "2013-11-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187")
    private val app = TestCollection(listOf(sol, solOld, bolt))
    private val deck = aDeck(1, name = "Atraxa")
    private val camera = FakeCardCapture()
    private val search = FakeCardSearchRepository()
    private val localizedStore = InMemoryLocalizedPrintingStore()
    private val localizedSource = FakeLocalizedPrintingSource()
    private var scopeClosed = false

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(
        target: ContainerId = ContainerId.UNSORTED,
        intent: ScanIntent = ScanIntent.NEW_CARDS,
        localized: LocalizedPrintingStore = localizedStore,
    ) = ScanViewModel(
        targetId = target,
        intent = intent,
        startScanSession = app.startScanSession,
        capture = camera,
        ledger = app.ledger,
        catalog = app.catalog,
        search = search,
        localizedPrintings = localized,
        resolveLocalizedPrintings = ResolveLocalizedPrintings(app.ledger, app.catalog, localizedStore, localizedSource, app.clock),
        sessionScope = AutoCloseable { scopeClosed = true },
    )

    private fun sure(printing: Printing, language: Language? = Language.ENGLISH) =
        ScanReading(listOf(ScanCandidate(printing, 1.0)), 1.0, language, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { i, p -> ScanCandidate(p, 0.6 - i * 0.1) }, 0.6, Language.ENGLISH, autoAccept = false)

    private fun loaded(vm: ScanViewModel): ScanState = assertIs<ViewState.Loaded<ScanState>>(vm.state.value).value

    private fun TestScope.started(target: ContainerId = ContainerId.UNSORTED, intent: ScanIntent = ScanIntent.NEW_CARDS): ScanViewModel =
        viewModel(target, intent).also { advanceUntilIdle() }

    private fun TestScope.scan(vm: ScanViewModel, reading: ScanReading) {
        camera.next(reading)
        vm.capture()
        advanceUntilIdle()
    }

    @Test
    fun aSureCardGoesStraightIntoTheTarget() = runTest(dispatcher) {
        val vm = started()

        scan(vm, sure(sol))

        val card = loaded(vm).cards.single()
        assertEquals("Sol Ring", card.name)
        assertEquals(TrayStatus.ADDED, card.item.status)
        assertEquals(sol.thumbnailUrl, card.image)
        assertEquals(listOf(sol.id), app.state().copiesIn(ContainerId.UNSORTED).map { it.printingId })
        assertEquals(1, loaded(vm).committed)
        assertFalse(loaded(vm).capturing)
    }

    @Test
    fun anUnsureCardWaitsUntilTheUserPicksIt() = runTest(dispatcher) {
        val vm = started()

        scan(vm, unsure(bolt, sol))

        val waiting = loaded(vm).cards.single()
        assertEquals(TrayStatus.NEEDS_REVIEW, waiting.item.status)
        assertEquals(1, loaded(vm).needsReview)
        assertTrue(app.state().copies.isEmpty())

        vm.choose(waiting.item.id, sol)
        advanceUntilIdle()

        assertEquals(TrayStatus.ADDED, loaded(vm).cards.single().item.status)
        assertEquals(listOf(sol.id), app.state().copies.values.map { it.printingId })
    }

    @Test
    fun aCardNothingCouldBeReadFromShowsItsPhoto() = runTest(dispatcher) {
        val vm = started()

        scan(vm, ScanReading.UNREADABLE)

        val card = loaded(vm).cards.single()
        assertEquals(ScanViewModel.UNKNOWN_CARD_NAME, card.name)
        assertEquals("photo-1", card.image)
        assertEquals(TrayStatus.NEEDS_REVIEW, card.item.status)
    }

    @Test
    fun aCardThatNeedsReviewKeepsItsPhotoBesideTheGuessUntilItIsIn() = runTest(dispatcher) {
        val vm = started()

        scan(vm, unsure(bolt, sol))
        val waiting = loaded(vm).cards.single()
        assertEquals(bolt.thumbnailUrl, waiting.image)
        assertEquals("photo-1", photoBesideTheGuess(waiting))

        vm.choose(waiting.item.id, bolt)
        advanceUntilIdle()
        assertNull(photoBesideTheGuess(loaded(vm).cards.single()))

        scan(vm, ScanReading.UNREADABLE)
        val unknown = loaded(vm).cards.first()
        assertEquals("photo-2", unknown.image)
        assertNull(photoBesideTheGuess(unknown))
    }

    @Test
    fun aCameraFailureIsAMessageAndScanningGoesOn() = runTest(dispatcher) {
        val vm = started()
        camera.failure = CaptureFailed("The camera isn't ready yet.")

        vm.capture()
        advanceUntilIdle()

        assertEquals("The camera isn't ready yet.", loaded(vm).message)
        assertFalse(loaded(vm).capturing)
        assertTrue(loaded(vm).cards.isEmpty())

        vm.messageShown()
        scan(vm, sure(sol))
        assertNull(loaded(vm).message)
        assertEquals(1, loaded(vm).cards.size)
    }

    @Test
    fun aSecondPressWhileCapturingScansTheCardOnce() = runTest(dispatcher) {
        val vm = started()
        camera.gate = CompletableDeferred()
        camera.next(sure(sol))

        vm.capture()
        advanceUntilIdle()
        assertTrue(loaded(vm).capturing)
        vm.capture()
        advanceUntilIdle()
        camera.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, camera.captures)
        assertEquals(1, loaded(vm).cards.size)
    }

    @Test
    fun theFinishChipCyclesThroughThePrintingsFinishes() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.cycleFinish(id)
        advanceUntilIdle()
        assertEquals(Finish.FOIL, loaded(vm).cards.single().item.finish)
        assertEquals(Finish.FOIL, app.state().copies.values.single().finish)

        vm.cycleFinish(id)
        advanceUntilIdle()
        assertEquals(Finish.NONFOIL, loaded(vm).cards.single().item.finish)
    }

    @Test
    fun aPrintingWithOneFinishKeepsIt() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(bolt))
        val commits = app.store.commits

        vm.cycleFinish(loaded(vm).cards.single().item.id)
        advanceUntilIdle()

        assertEquals(commits, app.store.commits)
    }

    @Test
    fun theSheetOffersTheCardsPrintingsAndChoosingOneChangesTheCopy() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.open(id)
        advanceUntilIdle()

        val open = loaded(vm).open!!
        assertEquals(listOf(sol.id, solOld.id), open.printings.map { it.id })
        assertEquals(sol.id, open.copy?.printingId)

        vm.choose(id, solOld)
        advanceUntilIdle()

        assertNull(loaded(vm).open)
        assertEquals(solOld.id, app.state().copies.values.single().printingId)
        assertEquals(1, app.state().copies.size)
    }

    @Test
    fun aSheetClosedWhileItLoadsStaysClosed() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))

        vm.open(loaded(vm).cards.single().item.id)
        vm.close()
        advanceUntilIdle()

        assertNull(loaded(vm).open)
    }

    @Test
    fun takingOutAnotherCardLeavesTheOpenSheetOpen() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, sure(bolt))
        val (boltId, solId) = loaded(vm).cards.map { it.item.id }
        vm.open(solId)
        advanceUntilIdle()

        vm.remove(boltId)
        advanceUntilIdle()

        assertEquals(solId, loaded(vm).open?.card?.item?.id)
        assertEquals(listOf(solId), loaded(vm).cards.map { it.item.id })
    }

    @Test
    fun wrongCardSearchesNamesAndTheResultReplacesTheCard() = runTest(dispatcher) {
        search.results = { query -> if (query == "bolt") listOf(CardSearchResult(bolt.oracleId, bolt, 1.0)) else emptyList() }
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id
        vm.open(id)
        advanceUntilIdle()

        vm.search("bolt")
        advanceUntilIdle()
        assertEquals("bolt", loaded(vm).open!!.query)
        assertEquals(listOf(bolt.id), loaded(vm).open!!.results.map { it.printing.id })

        vm.choose(id, bolt)
        advanceUntilIdle()

        assertEquals(listOf(bolt.id), app.state().copies.values.map { it.printingId })
        assertEquals("Lightning Bolt", loaded(vm).cards.single().name)
    }

    @Test
    fun removingACommittedCardTakesItBackOutAndAnUncommittedOneIsJustDropped() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, unsure(bolt))
        val (waiting, added) = loaded(vm).cards

        vm.remove(added.item.id)
        advanceUntilIdle()
        assertTrue(app.state().copies.isEmpty())
        assertEquals(listOf(waiting.item.id), loaded(vm).cards.map { it.item.id })

        vm.remove(waiting.item.id)
        advanceUntilIdle()
        assertTrue(loaded(vm).cards.isEmpty())
    }

    @Test
    fun aCardChangedElsewhereCanStillBeTakenOutOfTheTray() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id
        val copy = app.state().copies.values.single()
        app.editCopy(copy.id, sol) { it.copy(notes = "signed at the prerelease") }

        vm.remove(id)
        advanceUntilIdle()
        assertTrue(loaded(vm).message!!.startsWith("Can't undo this"))
        assertEquals(1, loaded(vm).cards.size)

        vm.forget(id)
        advanceUntilIdle()
        assertTrue(loaded(vm).cards.isEmpty())
        assertEquals(1, app.state().copies.size)
    }

    @Test
    fun undoLastTakesTheNewestCardsBackOut() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        scan(vm, sure(bolt))
        scan(vm, sure(sol))

        vm.undoLast(2)
        advanceUntilIdle()

        assertEquals(listOf(sol.id), app.state().copies.values.map { it.printingId })
        assertEquals(1, loaded(vm).cards.size)
        assertEquals("Took 2 cards back out.", loaded(vm).message)
    }

    @Test
    fun aCardThatIsNotOnTheDecksListAsksOnce() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = started(deck.id)

        scan(vm, sure(bolt))
        assertTrue(loaded(vm).asksAboutOffListCards)
        assertEquals(TrayStatus.NOT_ON_LIST, loaded(vm).cards.single().item.status)

        vm.answerOffList(OffListChoice.SEND_HOME)
        advanceUntilIdle()

        assertFalse(loaded(vm).asksAboutOffListCards)
        assertEquals(ContainerId.UNSORTED, app.state().copies.values.single().containerId)

        scan(vm, sure(bolt))
        assertFalse(loaded(vm).asksAboutOffListCards)
        assertEquals(2, app.state().copiesIn(ContainerId.UNSORTED).size)
    }

    @Test
    fun aCardInAnotherLanguageThatWaitedForTheAnswerGetsItsPrintedNameToo() = runTest(dispatcher) {
        localizedSource.cards = mapOf(
            "clb/187/de" to LocalizedPrinting.Details(PrintingId(testUuid(900)), "Blitzschlag", "https://img.test/small-de.jpg", "https://img.test/de.jpg"),
        )
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = started(deck.id)
        scan(vm, sure(bolt, language = Language("de")))
        assertEquals(emptyList(), localizedSource.requests)

        vm.answerOffList(OffListChoice.SEND_HOME)
        advanceUntilIdle()

        assertEquals("Blitzschlag", loaded(vm).cards.single().name)
    }

    @Test
    fun localizedNamesThatCannotBeReadDoNotStopTheSession() = runTest(dispatcher) {
        val broken = object : LocalizedPrintingStore by localizedStore {
            override suspend fun all(): List<LocalizedPrinting> = throw IllegalStateException("disk")
        }
        val vm = viewModel(localized = broken).also { advanceUntilIdle() }

        scan(vm, sure(sol))

        assertEquals(TrayStatus.ADDED, loaded(vm).cards.single().item.status)
    }

    @Test
    fun aCardInAnotherLanguageGetsItsPrintedNameRightAfterTheScan() = runTest(dispatcher) {
        localizedSource.cards = mapOf(
            "clb/187/de" to LocalizedPrinting.Details(PrintingId(testUuid(900)), "Blitzschlag", "https://img.test/small-de.jpg", "https://img.test/de.jpg"),
        )
        val vm = started()

        scan(vm, sure(bolt, language = Language("de")))

        val card = loaded(vm).cards.single()
        assertEquals("Blitzschlag", card.name)
        assertEquals("https://img.test/small-de.jpg", card.image)
        assertEquals(Language("de"), app.state().copies.values.single().language)
        assertEquals(listOf("clb/187/de"), localizedSource.requests)
    }

    @Test
    fun aLocalizedLookupThatFailsLeavesTheCatalogName() = runTest(dispatcher) {
        localizedSource.failOn = "clb/187/de" to IllegalStateException("offline")
        val vm = started()

        scan(vm, sure(bolt, language = Language("de")))

        assertEquals("Lightning Bolt", loaded(vm).cards.single().name)
        assertNull(loaded(vm).message)
    }

    @Test
    fun moreOptionsChangesTheCopy() = runTest(dispatcher) {
        val vm = started()
        scan(vm, sure(sol))
        val id = loaded(vm).cards.single().item.id

        vm.edit(id, CopyDetails(Condition.LP, Language("ja"), pricePaid = null, acquiredOn = "2026-11-30", notes = "from Ana", flags = setOf(CopyFlag.SIGNED)))
        advanceUntilIdle()

        val copy = app.state().copies.values.single()
        assertEquals(Condition.LP, copy.condition)
        assertEquals(Language("ja"), copy.language)
        assertEquals("2026-11-30", copy.acquiredOn)
        assertEquals("from Ana", copy.notes)
        assertEquals(setOf(CopyFlag.SIGNED), copy.flags)
        assertEquals(Language("ja"), loaded(vm).cards.single().item.language)
        assertEquals(listOf("c21/263/ja"), localizedSource.requests)
    }

    @Test
    fun theCameraStatusReachesTheScreen() = runTest(dispatcher) {
        camera.camera.value = CameraStatus.Starting
        val vm = started()
        assertEquals(CameraStatus.Starting, loaded(vm).camera)

        camera.camera.value = CameraStatus.Unavailable("Another app is using the camera.")
        advanceUntilIdle()

        assertEquals(CameraStatus.Unavailable("Another app is using the camera."), loaded(vm).camera)
    }

    @Test
    fun recognitionIsMadeReadyWhenTheSessionStarts() = runTest(dispatcher) {
        started()

        assertTrue(camera.prepared)
    }

    @Test
    fun aPinchZoomsTheCamera() = runTest(dispatcher) {
        started().zoomBy(1.5f)

        assertEquals(listOf(1.5), camera.zooms)
    }

    @Test
    fun aTargetThatIsGoneIsAnErrorAndAlreadyLoggedNeedsADeck() = runTest(dispatcher) {
        assertIs<ViewState.Error>(started(ContainerId("nowhere")).state.value)
        assertIs<ViewState.Error>(started(ContainerId.UNSORTED, ScanIntent.ALREADY_LOGGED).state.value)
    }

    @Test
    fun leavingTheScreenClosesTheSessionScope() = runTest(dispatcher) {
        val store = ViewModelStore()
        store.put("scan", started())

        store.clear()

        assertTrue(scopeClosed)
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:features:jvmTest --tests '*ScanViewModelTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'ScanViewModel'`.

- [ ] **Step 3: Write the ViewModel**

Create `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CardSearchRepository
import dev.edulpn.cardscanner.domain.catalog.CardSearchResult
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.CardCapture
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanSession
import dev.edulpn.cardscanner.domain.scan.StartScanSession
import dev.edulpn.cardscanner.domain.scan.TrayItem
import dev.edulpn.cardscanner.domain.scan.TrayItemId
import dev.edulpn.cardscanner.domain.scan.TrayStatus
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One card in the tray, as the strip shows it (spec §5.8). */
data class TrayCard(
    val item: TrayItem,
    /** The name printed on the card when it is in another language and that printing is known; else the catalog's. */
    val name: String,
    /** The card's image. For a card nothing is known about yet, the captured photo (spec §7.9). */
    val image: String?,
)

/** The card whose sheet is open. */
data class OpenCard(
    val card: TrayCard,
    /** Every printing of the card, newest first: the printing picker (spec §5.8). Empty until the card is known. */
    val printings: List<Printing>,
    /** The copy in the collection, for "More options". Null until the card is committed. */
    val copy: Copy?,
    /** "Wrong card": the name being searched for and what it found. */
    val query: String = "",
    val results: List<CardSearchResult> = emptyList(),
)

/** What "More options" can change on a scanned card (spec §5.8). */
data class CopyDetails(
    val condition: Condition,
    val language: Language,
    val pricePaid: Money?,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val acquiredOn: String?,
    val notes: String,
    val flags: Set<CopyFlag>,
)

data class ScanState(
    val target: Container,
    val intent: ScanIntent,
    val camera: CameraStatus,
    /** The part of the viewfinder the card has to fill. */
    val guide: FrameArea,
    val capturing: Boolean = false,
    /** Newest first. */
    val cards: List<TrayCard> = emptyList(),
    /** A card that isn't on the deck's list waits for the answer that covers the whole session (spec §6.5). */
    val asksAboutOffListCards: Boolean = false,
    val open: OpenCard? = null,
    val message: String? = null,
) {
    val needsReview: Int get() = cards.count { !it.item.status.isCommitted }
    val committed: Int get() = cards.count { it.item.status.isCommitted }
}

/**
 * The scan screen (spec §5.8): the viewfinder, the shutter and the tray of one scan session. The session's camera
 * pipeline and photos live in the scan-session scope, which [sessionScope] closes when the screen is left for good.
 */
class ScanViewModel(
    private val targetId: ContainerId,
    private val intent: ScanIntent,
    private val startScanSession: StartScanSession,
    private val capture: CardCapture,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val search: CardSearchRepository,
    private val localizedPrintings: LocalizedPrintingStore,
    private val resolveLocalizedPrintings: ResolveLocalizedPrintings,
    sessionScope: AutoCloseable,
) : ViewModel(sessionScope) {
    private val _state = MutableStateFlow<ViewState<ScanState>>(ViewState.Loading)
    val state: StateFlow<ViewState<ScanState>> = _state.asStateFlow()

    private var session: ScanSession? = null
    private var localized: Map<Pair<PrintingId, Language>, LocalizedPrinting.Details> = emptyMap()
    private var starting: Job? = null
    private var opening: Job? = null
    private var searching: Job? = null
    private var fetchingLocalized: Job? = null
    private var fetchLocalizedAgain = false

    init {
        start()
    }

    fun retry() {
        if (_state.value is ViewState.Error) start()
    }

    /** The shutter button or a volume key (spec §5.3). */
    fun capture() {
        val session = session ?: return
        val current = loaded() ?: return
        if (current.capturing) return
        update { it.copy(capturing = true) }
        viewModelScope.launch {
            try {
                val captured = capture.capture() ?: return@launch
                val item = session.add(captured.reading, captured.photo)
                if (item.status.isCommitted && item.language != item.printing?.language) fetchLocalized()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "The camera couldn't take a picture.")
            } finally {
                // With the tray as it is now, in one step: a screen waiting for the capture to end must see its card.
                val tray = session.state.value
                update { it.withTray(tray.items, tray.asksAboutOffListCards).copy(capturing = false) }
            }
        }
    }

    /** A pinch on the viewfinder. */
    fun zoomBy(factor: Float) = capture.zoomBy(factor.toDouble())

    /** Opens a card's sheet: its printings, "Wrong card" and "More options". */
    fun open(itemId: TrayItemId) {
        // One sheet at a time: a slower load of an earlier card doesn't replace this one.
        opening?.cancel()
        opening = viewModelScope.launch {
            val card = loaded()?.cards?.firstOrNull { it.item.id == itemId } ?: return@launch
            val (printings, copy) = try {
                card.item.printing?.let { catalog.printingsOf(it.oracleId) }.orEmpty() to card.item.copyId?.let { ledger.current().copies[it] }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList<Printing>() to null
            }
            // The card as the tray has it now: it may have changed, or left the tray, while its sheet loaded.
            update { state ->
                val current = state.cards.firstOrNull { it.item.id == itemId } ?: return@update state
                state.copy(open = OpenCard(current, printings, copy))
            }
        }
    }

    fun close() {
        opening?.cancel()
        searching?.cancel()
        update { it.copy(open = null) }
    }

    /** The printing picker, a "Wrong card" candidate or a search result: the card is (now) [printing]. */
    fun choose(itemId: TrayItemId, printing: Printing) = act(closeSheetOf = itemId) { session ->
        val item = session.choose(itemId, printing)
        if (item.status.isCommitted && item.language != item.printing?.language) fetchLocalized()
    }

    /** The finish chip: the next finish this printing comes in (spec §5.8). */
    fun cycleFinish(itemId: TrayItemId) = act { session ->
        val item = session.state.value.items.firstOrNull { it.id == itemId } ?: return@act
        val finishes = Finish.entries.filter { it in item.printing?.finishes.orEmpty() }
        if (finishes.size < 2) return@act
        session.setFinish(itemId, finishes[(finishes.indexOf(item.finish) + 1) % finishes.size])
    }

    /** "Wrong card": searches card names. */
    fun search(query: String) {
        update { state -> state.copy(open = state.open?.copy(query = query)) }
        searching?.cancel()
        searching = viewModelScope.launch {
            val results = try {
                search.search(query, SEARCH_LIMIT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            update { state -> state.copy(open = state.open?.takeIf { it.query == query }?.copy(results = results) ?: state.open) }
        }
    }

    /** "More options" (spec §5.8). */
    fun edit(itemId: TrayItemId, details: CopyDetails) = act(closeSheetOf = itemId) { session ->
        val item = session.edit(itemId) { copy ->
            copy.copy(
                condition = details.condition,
                language = details.language,
                pricePaid = details.pricePaid,
                acquiredOn = details.acquiredOn,
                notes = details.notes,
                flags = details.flags,
            )
        }
        if (item.language != item.printing?.language) fetchLocalized()
    }

    /** Takes a committed card back out of the collection, or drops one that never went in. */
    fun remove(itemId: TrayItemId) = act(closeSheetOf = itemId) { session ->
        val item = session.state.value.items.firstOrNull { it.id == itemId } ?: return@act
        if (item.status.isCommitted) session.undo(itemId) else session.discard(itemId)
    }

    /**
     * Takes a card out of the tray and leaves the collection as it is: the way out when [remove] is refused because
     * the card was changed from another screen.
     */
    fun forget(itemId: TrayItemId) = act(closeSheetOf = itemId) { session -> session.forget(itemId) }

    /** "Undo last N" (spec §5.8). */
    fun undoLast(count: Int) = act { session ->
        val undone = session.undoLast(count)
        say(if (undone == 1) "Took 1 card back out." else "Took $undone cards back out.")
    }

    /** The answer about cards that aren't on the deck's list; it holds for the rest of the session (spec §6.5). */
    fun answerOffList(choice: OffListChoice) = act { session ->
        session.answerOffList(choice)
        // The answer may have committed the cards that were waiting for it.
        if (session.state.value.items.any { it.status.isCommitted && it.language != it.printing?.language }) fetchLocalized()
    }

    fun messageShown() {
        update { it.copy(message = null) }
    }

    private fun start() {
        starting?.cancel()
        _state.value = ViewState.Loading
        starting = viewModelScope.launch {
            try {
                val started = startScanSession(targetId, intent)
                val target = ledger.current().containers[targetId] ?: throw CollectionError.NotFound("That folder or deck")
                localized = try {
                    storedLocalized()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // English names until the next fetch reads them again.
                    emptyMap()
                }
                session = started
                _state.value = ViewState.Loaded(ScanState(target, intent, capture.camera.value, capture.guide))
                launch { started.state.collect { tray -> update { it.withTray(tray.items, tray.asksAboutOffListCards) } } }
                launch { capture.camera.collect { status -> update { it.copy(camera = status) } } }
                launch {
                    try {
                        capture.prepare()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Then the first capture builds what it needs, or says why it can't.
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    /** Runs [block]; when it worked and [closeSheetOf] is the card whose sheet is open, closes that sheet. */
    private fun act(closeSheetOf: TrayItemId? = null, block: suspend (ScanSession) -> Unit) {
        val session = session ?: return
        viewModelScope.launch {
            try {
                block(session)
                if (closeSheetOf != null && loaded()?.open?.card?.item?.id == closeSheetOf) close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "That didn't work. Try again.")
            }
        }
    }

    /**
     * Fetches the printing as it looks in the card's language right away, instead of at the next sync (spec §5.7).
     * One fetch at a time; a failure (offline, usually) is left to the next sync.
     */
    private fun fetchLocalized() {
        if (fetchingLocalized?.isActive == true) {
            fetchLocalizedAgain = true
            return
        }
        fetchingLocalized = viewModelScope.launch {
            do {
                fetchLocalizedAgain = false
                try {
                    resolveLocalizedPrintings()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The next card-data sync asks again.
                }
                localized = try {
                    storedLocalized()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    localized
                }
                update { it.withTray(session?.state?.value?.items.orEmpty(), it.asksAboutOffListCards) }
            } while (fetchLocalizedAgain)
        }
    }

    private suspend fun storedLocalized(): Map<Pair<PrintingId, Language>, LocalizedPrinting.Details> =
        localizedPrintings.all().mapNotNull { stored -> stored.details?.let { (stored.printingId to stored.language) to it } }.toMap()

    private fun ScanState.withTray(items: List<TrayItem>, asks: Boolean): ScanState {
        val cards = items.map(::trayCard)
        // The open sheet follows its card; a card that left the tray closes it.
        val stillOpen = open?.let { sheet -> cards.firstOrNull { it.item.id == sheet.card.item.id }?.let { sheet.copy(card = it) } }
        return copy(cards = cards, asksAboutOffListCards = asks, open = stillOpen)
    }

    private fun trayCard(item: TrayItem): TrayCard {
        val printing = item.printing
        val inItsLanguage = if (printing != null && item.language != null) localized[printing.id to item.language] else null
        return TrayCard(
            item = item,
            name = inItsLanguage?.name ?: printing?.name ?: UNKNOWN_CARD_NAME,
            image = inItsLanguage?.thumbnailUrl ?: printing?.thumbnailUrl ?: item.photo,
        )
    }

    private fun say(message: String) = update { it.copy(message = message) }

    private fun loaded(): ScanState? = (_state.value as? ViewState.Loaded)?.value

    private inline fun update(change: (ScanState) -> ScanState) {
        loaded()?.let { _state.value = ViewState.Loaded(change(it)) }
    }

    companion object {
        const val UNKNOWN_CARD_NAME = "Unknown card"
        private const val SEARCH_LIMIT = 20
    }
}

/**
 * The photo of the card itself, shown beside the guess until the card is in the collection (spec §5.6): in the stand
 * the card is under the pile by then. Null when the photo already is the card's picture, because there is no guess.
 */
internal fun photoBesideTheGuess(card: TrayCard): String? = card.item.photo?.takeIf { !card.item.status.isCommitted && it != card.image }

/** How the tray names a card's state (spec §5.8, §6.4). */
fun trayStatusLabel(status: TrayStatus): String = when (status) {
    TrayStatus.NEEDS_REVIEW -> "Needs review"
    TrayStatus.NOT_ON_LIST -> "Not on the list"
    TrayStatus.ADDED -> "Added"
    TrayStatus.MOVED -> "Moved"
    TrayStatus.ADDED_AS_NEW -> "Added as new"
    TrayStatus.ALREADY_THERE -> "Already there"
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:features:jvmTest --tests '*ScanViewModelTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 26 tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (626 JVM tests once Tasks 1 to 7 are merged).

```bash
git add shared/features
git commit -m "Add the scan ViewModel"
```

---

### Task 9: The scan screen and its sheets

The screen of spec §5.8: the viewfinder with its guide, the shutter, the tray strip, and a sheet per card with the printing picker, "Wrong card" and "More options".

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/CameraHost.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanSheets.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt`
- Modify: `shared/features/build.gradle.kts`
- Modify: `gradle/libs.versions.toml`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanUiTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanSheetsTest.kt`

**Interfaces:**
- Consumes: Task 8's `ScanViewModel`, `ScanState`, `TrayCard`, `OpenCard`, `CopyDetails`, `trayStatusLabel`; M1b's `CardImage`, `ChoicePicker`, `SectionHeader`, `ConfirmDialog`, `ScreenMessage`, `printingLabel`, `finishName`, `cardCount`.
- Produces:
  - `interface CameraHost { fun hasCameraAccess(): Boolean; fun requestCameraAccess(onResult: (Boolean) -> Unit); fun openAppSettings(); fun isKeyRepeat(event: KeyEvent): Boolean = false; @Composable fun Viewfinder(modifier: Modifier) }` and `val LocalCameraHost`
  - `@Composable fun ScanScreen(viewModel: ScanViewModel, onDone: () -> Unit)`
  - `@Composable fun CardSheet(...)`, `@Composable fun UndoLastDialog(...)`, `fun parsePrice(text: String): Money?`, `fun isPriceText`, `fun isDateText`, `fun undoChoices(committed: Int): List<Int>`
  - `val CARD_LANGUAGES: List<Pair<Language, String>>`, `fun languageName(language: Language): String`
  - version-catalog entry `compose-ui-backhandler`

**Rules these encode:**
- **The screen asks for the camera when it opens,** and again when the user taps "Allow camera". Refused, it says why it needs the camera and offers the system settings; it checks again every time the screen resumes, because that is where the user comes back from. The shutter stays visible and disabled.
- **The viewfinder shows the whole 3:4 picture,** with the guide drawn from `state.guide` and everything outside it dimmed. A pinch zooms.
- **The shutter works only when the camera is ready and no capture is running.** Either volume key does the same (§5.3), and does nothing when the shutter would be disabled for the camera. A held key is one press: the key-downs it repeats are swallowed and scan nothing, so a long press can't commit the same card twice. Two things say what a repeat is. The host does where the platform knows (`CameraHost.isKeyRepeat`; Android counts a key's repeats), and that holds whatever happens to the key-up: a key held through the off-list question scans nothing when its repeats come back. And the screen keeps the keys that are down, for hosts that can't tell: a key is forgotten when it is let go or the screen resumes, so a key let go while a dialog had the keys ignores its own next press, once. Two keys pressed together are one card, because the second press lands while the first is being read; a second key pressed after the card is read, while the first is still held, is a new press and scans the next card. The screen's root takes the focus whenever no sheet or dialog is open and again whenever the screen resumes, and swallows the keys so the volume doesn't change.
- **The tray is a strip, newest first (§5.8):** the image, the name, the set code and number, the state in words (in the error colour while the card isn't in the collection), and the finish as a chip that cycles. Set icons aren't in the app yet; the set code stands in.
- **A card's sheet, top to bottom:** what the card is, with the photo of the card itself beside the guess until the card is in the collection (§5.6: in the stand the card is under the pile by then), and why it failed, if it did; its printings to pick from (headed "Which printing is it?" and with nothing ticked until the card is committed, because until then the printing shown is a guess); the other cards recognition offered, then a search by name; "More options"; and the way to take it out again. For a committed card that is "Undo this card", plus "Remove from the tray only" for when undo is refused.
- **"More options" edits a copy (§5.8):** condition, language, price paid (US dollars; a copy whose price was recorded in euros would be saved in dollars, which is in the backlog), date acquired, notes and the four flags. Save is disabled while the price or the date doesn't parse.
- **The question about cards off the deck's list can't be dismissed (§6.5):** the card it is about waits for the answer.
- **Leaving with cards still waiting asks first,** for "Done" and for the system's back gesture: those cards aren't in the collection and are dropped with the session.
- **Leaving while a card is being read waits for it.** The card isn't in the tray yet, and leaving would cancel the capture: depending on where that lands the card is committed or not, and nothing would say which. So "Done" and back wait until the capture ends, then leave, or ask if that card needs review. If the capture failed, there is no card and a message instead: the screen stays. A message that was still showing when Done was tapped is cleared then, so only this capture's failure keeps the screen.
- **`BackHandler` is deprecated in Compose Multiplatform 1.12** in favour of a navigation-event API. It works and gives one warning; moving to the new API is in the backlog.

- [ ] **Step 1: Add the back handler to the build**

```diff
diff --git a/gradle/libs.versions.toml b/gradle/libs.versions.toml
--- a/gradle/libs.versions.toml
+++ b/gradle/libs.versions.toml
@@ -50,6 +50,7 @@ koin-test = { module = "io.insert-koin:koin-test", version.ref = "koin" }
 compose-runtime = { module = "org.jetbrains.compose.runtime:runtime", version.ref = "compose-multiplatform" }
 compose-foundation = { module = "org.jetbrains.compose.foundation:foundation", version.ref = "compose-multiplatform" }
 compose-ui = { module = "org.jetbrains.compose.ui:ui", version.ref = "compose-multiplatform" }
+compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }
 compose-ui-test = { module = "org.jetbrains.compose.ui:ui-test", version.ref = "compose-multiplatform" }
 compose-material3 = { module = "org.jetbrains.compose.material3:material3", version.ref = "compose-material3" }
 jb-lifecycle-viewmodel-compose = { module = "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose", version.ref = "jb-lifecycle" }
diff --git a/shared/features/build.gradle.kts b/shared/features/build.gradle.kts
--- a/shared/features/build.gradle.kts
+++ b/shared/features/build.gradle.kts
@@ -25,6 +25,7 @@ kotlin {
             implementation(libs.compose.runtime)
             implementation(libs.compose.foundation)
             implementation(libs.compose.ui)
+            implementation(libs.compose.ui.backhandler)
             implementation(libs.compose.material3)
             implementation(libs.jb.lifecycle.viewmodel.compose)
             implementation(libs.jb.lifecycle.runtime.compose)
```

- [ ] **Step 2: Write the failing tests**

Create `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanSheetsTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanSheetsTest {
    @Test
    fun aPriceIsDollarsAndCents() {
        assertEquals(Money(1250, Currency.USD), parsePrice("12.5"))
        assertEquals(Money(1250, Currency.USD), parsePrice("12.50"))
        assertEquals(Money(1200, Currency.USD), parsePrice(" 12 "))
        assertEquals(Money(5, Currency.USD), parsePrice("0.05"))
    }

    @Test
    fun blankTextIsNoPriceAndNotAnError() {
        assertNull(parsePrice(""))
        assertNull(parsePrice("  "))
        assertTrue(isPriceText(""))
        assertTrue(isPriceText("12.50"))
    }

    @Test
    fun textThatIsNotAPriceIsAnError() {
        listOf("abc", "-1", "1.234", "1,50", "$5", "12.").forEach { text ->
            assertNull(parsePrice(text), text)
            assertFalse(isPriceText(text), text)
        }
    }

    @Test
    fun aDateIsYearMonthDay() {
        assertTrue(isDateText(""))
        assertTrue(isDateText("2026-11-30"))
        assertFalse(isDateText("30/11/2026"))
        assertFalse(isDateText("2026-1-3"))
    }

    @Test
    fun undoLastOffersTheFewerCardsAndAllOfThem() {
        assertEquals(emptyList(), undoChoices(0))
        assertEquals(listOf(1), undoChoices(1))
        assertEquals(listOf(1, 2), undoChoices(2))
        assertEquals(listOf(1, 2, 3, 4), undoChoices(4))
        assertEquals(listOf(1, 2, 3, 5, 9), undoChoices(9))
    }
}
```

Create `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/scan/ScanUiTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.scan.CaptureFailed
import dev.edulpn.cardscanner.domain.scan.ScanCandidate
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.domain.scan.ScanReading
import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
import dev.edulpn.cardscanner.features.ui.TestHost
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.withoutImages
import dev.edulpn.cardscanner.testing.FakeCardCapture
import dev.edulpn.cardscanner.testing.FakeCardSearchRepository
import dev.edulpn.cardscanner.testing.FakeLocalizedPrintingSource
import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class FakeCameraHost(private var access: Boolean) : CameraHost {
    var requests = 0
        private set

    override fun hasCameraAccess() = access

    override fun requestCameraAccess(onResult: (Boolean) -> Unit) {
        requests++
        onResult(access)
    }

    override fun openAppSettings() = Unit

    @Composable
    override fun Viewfinder(modifier: Modifier) {
        Box(modifier)
    }
}

@OptIn(ExperimentalTestApi::class)
class ScanUiTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, setCode = "c21", collectorNumber = "263", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
        .withoutImages()
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2, setCode = "clb", collectorNumber = "187").withoutImages()
    private val app = TestCollection(listOf(sol, bolt))
    private val camera = FakeCardCapture()

    private fun viewModel(target: ContainerId = ContainerId.UNSORTED, intent: ScanIntent = ScanIntent.NEW_CARDS): ScanViewModel {
        val localized = InMemoryLocalizedPrintingStore()
        return ScanViewModel(
            targetId = target,
            intent = intent,
            startScanSession = app.startScanSession,
            capture = camera,
            ledger = app.ledger,
            catalog = app.catalog,
            search = FakeCardSearchRepository(),
            localizedPrintings = localized,
            resolveLocalizedPrintings = ResolveLocalizedPrintings(app.ledger, app.catalog, localized, FakeLocalizedPrintingSource(), app.clock),
            sessionScope = AutoCloseable {},
        )
    }

    private fun sure(printing: Printing) = ScanReading(listOf(ScanCandidate(printing, 1.0)), 1.0, Language.ENGLISH, autoAccept = true)

    private fun unsure(vararg printings: Printing) =
        ScanReading(printings.mapIndexed { i, p -> ScanCandidate(p, 0.6 - i * 0.1) }, 0.6, Language.ENGLISH, autoAccept = false)

    private fun cards(vm: ScanViewModel): List<TrayCard> = ((vm.state.value as? ViewState.Loaded)?.value)?.cards.orEmpty()

    private val aTrayCard = SemanticsMatcher("is a tray card") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("tray-") == true
    }

    private fun androidx.compose.ui.test.ComposeUiTest.show(vm: ScanViewModel, host: CameraHost = FakeCameraHost(true), onDone: () -> Unit = {}) {
        setContent {
            TestHost {
                CompositionLocalProvider(LocalCameraHost provides host) { ScanScreen(vm, onDone) }
            }
        }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.scan() {
        waitUntil(timeoutMillis = 5_000) { runCatching { onNodeWithTag("shutter").fetchSemanticsNode() }.isSuccess }
        onNodeWithTag("shutter").performClick()
    }

    @Test
    fun aSureScanLandsInTheTrayAsAddedAndTheCopyIsInTheCollection() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol))
        show(vm)

        scan()

        waitUntilAtLeastOneExists(hasText("Added"), timeoutMillis = 5_000)
        waitUntilAtLeastOneExists(aTrayCard, timeoutMillis = 5_000)
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })
        waitUntilAtLeastOneExists(hasText("1 card"), timeoutMillis = 5_000)
    }

    @Test
    fun anUnsureScanNeedsReviewAndTheOtherCandidateFixesIt() = runComposeUiTest {
        val vm = viewModel()
        camera.next(unsure(bolt, sol))
        show(vm)

        scan()
        waitUntilAtLeastOneExists(hasText("Needs review"), timeoutMillis = 5_000)
        assertTrue(runBlocking { app.state() }.copies.isEmpty())

        onNode(aTrayCard).performClick()
        waitUntilExactlyOneExists(hasTestTag("candidate-${sol.id.value}"), timeoutMillis = 5_000)
        onNodeWithTag("candidate-${sol.id.value}").performScrollTo().performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.values.map { it.printingId } == listOf(sol.id) }
        waitUntilDoesNotExist(hasTestTag("candidate-${sol.id.value}"), timeoutMillis = 5_000)
        waitUntilAtLeastOneExists(hasText("Added"), timeoutMillis = 5_000)
    }

    @Test
    fun aHeldVolumeKeyScansOneCardAndTheNextPressScansAnother() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt), sure(sol))
        show(vm)
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput {
            keyDown(Key.VolumeDown)
            advanceEventTime(2_000) // the key repeats while it is held
            keyUp(Key.VolumeDown)
        }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 }
        waitForIdle()
        assertEquals(1, camera.captures)

        onRoot().performKeyInput { pressKey(Key.VolumeUp) }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 }
        assertEquals(2, camera.captures)
    }

    @Test
    fun twoKeysPressedTogetherScanOneCard() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt), sure(sol))
        show(vm)
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput {
            keyDown(Key.VolumeDown)
            keyDown(Key.VolumeUp)
            keyUp(Key.VolumeDown)
            advanceEventTime(2_000) // the second key repeats on its own now
            keyUp(Key.VolumeUp)
        }
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 }
        waitForIdle()

        // The second key's press landed while the first card was being read, and its repeats are no presses.
        assertEquals(1, camera.captures)
    }

    @Test
    fun aKeyDownTheHostCallsARepeatScansNothing() = runComposeUiTest {
        val vm = viewModel()
        show(vm, object : CameraHost by FakeCameraHost(true) {
            override fun isKeyRepeat(event: androidx.compose.ui.input.key.KeyEvent) = true
        })
        waitUntilExactlyOneExists(hasTestTag("shutter"), timeoutMillis = 5_000)

        onRoot().performKeyInput { pressKey(Key.VolumeDown) }
        waitForIdle()

        assertEquals(0, camera.captures)
    }

    @Test
    fun aCaptureThatFailsWhileLeavingKeepsTheScreenAndSaysWhy() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        val reading = CompletableDeferred<Unit>()
        camera.gate = reading
        camera.failure = CaptureFailed("The camera couldn't take the picture. Try again.")
        show(vm, onDone = { left++ })

        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        reading.complete(Unit)

        waitUntil(timeoutMillis = 5_000) { (vm.state.value as? ViewState.Loaded)?.value?.capturing == false }
        waitForIdle()
        assertEquals(0, left)
        assertTrue(cards(vm).isEmpty())
        assertEquals("The camera couldn't take the picture. Try again.", (vm.state.value as ViewState.Loaded).value.message)

        // A message that was showing before Done was tapped doesn't keep the screen: the next capture succeeds.
        val next = CompletableDeferred<Unit>()
        camera.gate = next
        camera.next(sure(sol))
        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        next.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { left == 1 }
    }

    @Test
    fun leavingWhileACardIsBeingReadWaitsForIt() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        val reading = CompletableDeferred<Unit>()
        camera.gate = reading
        camera.next(sure(sol), unsure(bolt))
        show(vm, onDone = { left++ })

        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        waitForIdle()
        assertEquals(0, left) // the card isn't in the tray yet

        reading.complete(Unit)
        waitUntil(timeoutMillis = 5_000) { left == 1 }
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })

        // A card that turns out to need review asks, like any other that waits.
        val second = CompletableDeferred<Unit>()
        camera.gate = second
        scan()
        waitUntilAtLeastOneExists(hasText("Scanning…"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        second.complete(Unit)
        waitUntilExactlyOneExists(hasText("Leave these cards?"), timeoutMillis = 5_000)
        assertEquals(1, left)
    }

    @Test
    fun aVolumeKeyDoesNotScanWithoutCameraAccess() = runComposeUiTest {
        val vm = viewModel()
        show(vm, FakeCameraHost(false))
        waitUntilExactlyOneExists(hasTestTag("allow-camera"), timeoutMillis = 5_000)

        onRoot().performKeyInput { pressKey(Key.VolumeDown) }
        waitForIdle()

        assertEquals(0, camera.captures)
    }

    @Test
    fun theFinishChipCyclesTheFinish() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).singleOrNull()?.item?.finish != null }
        val id = cards(vm).single().item.id.value

        onNodeWithTag("finish-$id").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.values.single().finish == Finish.FOIL }
        waitUntilAtLeastOneExists(hasText("Foil"), timeoutMillis = 5_000)
    }

    @Test
    fun undoLastTakesTheCommittedCardsBackOut() = runComposeUiTest {
        val vm = viewModel()
        camera.next(sure(sol), sure(bolt))
        show(vm)
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 1 && !(vm.state.value as ViewState.Loaded).value.capturing }
        scan()
        waitUntil(timeoutMillis = 5_000) { cards(vm).size == 2 && !(vm.state.value as ViewState.Loaded).value.capturing }

        onNodeWithTag("undo-last").performClick()
        waitUntilExactlyOneExists(hasTestTag("undo-1"), timeoutMillis = 5_000)
        onNodeWithTag("undo-1").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copies.size == 1 }
        assertEquals(listOf(sol.id), runBlocking { app.state() }.copies.values.map { it.printingId })
    }

    @Test
    fun aCardOffTheDecksListAsksAndSendingItHomeAnswersForTheSession() = runComposeUiTest {
        val deck = aDeck(1, name = "Atraxa")
        runBlocking {
            app.seed(ContainerCreated(deck))
            app.slots.addMissing(deck.id, sol.oracleId)
        }
        val vm = viewModel(deck.id)
        camera.next(sure(bolt))
        show(vm)

        scan()

        waitUntilExactlyOneExists(hasText("Not on this deck's list"), timeoutMillis = 5_000)
        onNodeWithTag("off-list-home").performClick()

        waitUntil(timeoutMillis = 5_000) { runBlocking { app.state() }.copiesIn(ContainerId.UNSORTED).size == 1 }
        waitUntilDoesNotExist(hasText("Not on this deck's list"), timeoutMillis = 5_000)
    }

    @Test
    fun withoutCameraAccessTheScreenSaysSoAndOffersTheCamera() = runComposeUiTest {
        val host = FakeCameraHost(access = false)
        show(viewModel(), host)

        waitUntilExactlyOneExists(hasText("Card Scanner needs the camera to scan cards."), timeoutMillis = 5_000)
        waitUntilExactlyOneExists(hasTestTag("allow-camera"), timeoutMillis = 5_000)
        onNodeWithTag("shutter").assertIsNotEnabled()
        assertEquals(1, host.requests)

        onNodeWithTag("allow-camera").performClick()
        assertEquals(2, host.requests)
        assertEquals(0, camera.captures)
    }

    @Test
    fun doneAsksBeforeDroppingACardThatWaitsAndLeavesAtOnceOtherwise() = runComposeUiTest {
        var left = 0
        val vm = viewModel()
        camera.next(unsure(bolt))
        show(vm, onDone = { left++ })

        onNodeWithTag("scan-done").performClick()
        assertEquals(1, left) // nothing waits

        scan()
        waitUntilAtLeastOneExists(hasText("Needs review"), timeoutMillis = 5_000)
        onNodeWithTag("scan-done").performClick()
        waitUntilExactlyOneExists(hasText("Leave these cards?"), timeoutMillis = 5_000)
        assertEquals(1, left)
        waitUntilAtLeastOneExists(hasText("1 card still needs review. It isn't in the collection, and leaving drops it."))

        onNodeWithTag("confirm").performClick()
        assertEquals(2, left)
    }
}
```

- [ ] **Step 3: Run the tests to see them fail**

Run: `./gradlew :shared:features:jvmTest --tests '*ScanUiTest*' --tests '*ScanSheetsTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'ScanScreen'`, `'CameraHost'` and `'parsePrice'`.

- [ ] **Step 4: Write the host interface, the language names, the screen and the sheets**

Create `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/CameraHost.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent

/** The host's camera pieces (spec §4.1), like FilePicker: the permission to use the camera and the viewfinder. */
interface CameraHost {
    /** True when the app may use the camera. */
    fun hasCameraAccess(): Boolean

    /** Asks the user for the camera. [onResult] gets false when they refuse, or when the system no longer asks. */
    fun requestCameraAccess(onResult: (Boolean) -> Unit)

    /** Opens this app's page in the system settings, where a refused permission can be given after all. */
    fun openAppSettings()

    /**
     * True for a key-down that a held key repeats, where the platform says so (Android does). The scan screen also
     * keeps track itself, so a host that can't tell returns false.
     */
    fun isKeyRepeat(event: KeyEvent): Boolean = false

    /** The live camera picture, filling [modifier]'s bounds with the whole picture (aspect 3:4, upright). */
    @Composable
    fun Viewfinder(modifier: Modifier)
}

val LocalCameraHost = staticCompositionLocalOf<CameraHost> {
    error("No camera host: show screens inside the app shell, which provides one.")
}
```

```diff
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt
@@ -4,6 +4,7 @@ package dev.edulpn.cardscanner.features.ui
 
 import dev.edulpn.cardscanner.domain.catalog.Currency
 import dev.edulpn.cardscanner.domain.catalog.Finish
+import dev.edulpn.cardscanner.domain.catalog.Language
 import dev.edulpn.cardscanner.domain.catalog.Money
 import kotlin.time.ExperimentalTime
 import kotlin.time.Instant
@@ -30,3 +31,22 @@ fun formatInstant(instant: Instant): String {
     val text = instant.toString()
     return "${text.substring(0, 10)} ${text.substring(11, 16)} UTC"
 }
+
+/** The languages Magic is printed in, by Scryfall's codes, with the names the app shows for them. */
+val CARD_LANGUAGES: List<Pair<Language, String>> = listOf(
+    Language("en") to "English",
+    Language("es") to "Spanish",
+    Language("fr") to "French",
+    Language("de") to "German",
+    Language("it") to "Italian",
+    Language("pt") to "Portuguese",
+    Language("ja") to "Japanese",
+    Language("ko") to "Korean",
+    Language("ru") to "Russian",
+    Language("zhs") to "Chinese (Simplified)",
+    Language("zht") to "Chinese (Traditional)",
+    Language("ph") to "Phyrexian",
+)
+
+/** "German" for `de`; a code the list doesn't have is shown as it is. */
+fun languageName(language: Language): String = CARD_LANGUAGES.firstOrNull { it.first == language }?.second ?: language.code
```

Create `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.finishName

/** The scan screen (spec §5.8): the viewfinder with its guide, the shutter, and the tray of what was scanned. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ScanScreen(viewModel: ScanViewModel, onDone: () -> Unit) {
    val host = LocalCameraHost.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)

    var granted by remember { mutableStateOf(host.hasCameraAccess()) }
    LaunchedEffect(host) {
        if (!granted) host.requestCameraAccess { granted = it }
    }
    // Volume keys scan, so the root holds the focus whenever no dialog or sheet has it.
    val focus = remember { FocusRequester() }
    // A held key repeats its key-down: only the press itself scans, so a long press is still one card. The host
    // says which key-downs are repeats where the platform knows; the keys that are down are also kept here, for
    // hosts that can't tell. A key let go while a dialog had the keys stays here until it is pressed again, which
    // costs that key's next press and nothing else.
    val heldKeys = remember { mutableSetOf<Key>() }
    // The user may come back from the system settings with the camera allowed. Coming back from anywhere, the
    // focus is taken again, and a key let go while the app was away isn't waited for.
    LifecycleResumeEffect(host) {
        granted = host.hasCameraAccess()
        heldKeys.clear()
        runCatching { focus.requestFocus() }
        onPauseOrDispose {}
    }

    var undoing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val needsReview = loaded?.needsReview ?: 0
    val capturing = loaded?.capturing == true
    fun leaveNow() = if (needsReview > 0) leaving = true else onDone()
    // The card being read isn't in the tray yet, and leaving now would drop it without a word: leaving waits for it.
    var leaveAfterCapture by remember { mutableStateOf(false) }
    fun leave() = if (capturing) {
        // A message still showing from before is no reason to stay: only one this capture leaves is.
        viewModel.messageShown()
        leaveAfterCapture = true
    } else {
        leaveNow()
    }
    BackHandler(enabled = needsReview > 0 || capturing) { leave() }
    LaunchedEffect(capturing, leaveAfterCapture) {
        if (leaveAfterCapture && !capturing) {
            leaveAfterCapture = false
            // A capture that failed left a message and no card: the user stays to read it, and to scan again.
            if (loaded?.message == null) leaveNow()
        }
    }

    val overlay = loaded != null && (loaded.open != null || loaded.asksAboutOffListCards || undoing || leaving)
    LaunchedEffect(overlay, granted) {
        if (!overlay) runCatching { focus.requestFocus() }
    }
    val canScan = granted && loaded?.camera == CameraStatus.Ready

    Scaffold(
        modifier = Modifier
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.key == Key.VolumeUp || event.key == Key.VolumeDown) {
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            val wasUp = heldKeys.add(event.key)
                            if (wasUp && !host.isKeyRepeat(event) && canScan) viewModel.capture()
                        }
                        KeyEventType.KeyUp -> heldKeys.remove(event.key)
                    }
                    true
                } else {
                    false
                }
            },
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let(::scanTitle).orEmpty()) },
                navigationIcon = { TextButton(onClick = ::leave, modifier = Modifier.testTag("scan-done")) { Text("Done") } },
                actions = {
                    if (loaded != null && loaded.committed > 0) {
                        TextButton(onClick = { undoing = true }, modifier = Modifier.testTag("undo-last")) { Text("Undo last…") }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading, ViewState.Empty -> CenteredMessage("Starting…", showProgress = true)
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> ScanContent(current.value, host, granted, viewModel, onAskCamera = { host.requestCameraAccess { granted = it } })
            }
        }
    }

    if (loaded != null) {
        if (undoing) {
            UndoLastDialog(
                committed = loaded.committed,
                onPick = {
                    undoing = false
                    viewModel.undoLast(it)
                },
                onDismiss = { undoing = false },
            )
        }
        if (loaded.asksAboutOffListCards) {
            OffListDialog(onAnswer = viewModel::answerOffList)
        }
        loaded.open?.let { open ->
            CardSheet(
                open = open,
                onChoose = { viewModel.choose(open.card.item.id, it) },
                onSearch = viewModel::search,
                onEdit = { viewModel.edit(open.card.item.id, it) },
                onRemove = { viewModel.remove(open.card.item.id) },
                onForget = { viewModel.forget(open.card.item.id) },
                onDismiss = viewModel::close,
            )
        }
    }
    if (leaving) {
        ConfirmDialog(
            title = "Leave these cards?",
            text = (if (needsReview == 1) "1 card still needs review. It isn't" else "$needsReview cards still need review. They aren't") +
                " in the collection, and leaving drops " + (if (needsReview == 1) "it." else "them."),
            confirmLabel = "Leave",
            onConfirm = {
                leaving = false
                onDone()
            },
            onDismiss = { leaving = false },
        )
    }
}

private fun scanTitle(state: ScanState): String {
    val name = if (state.target is Container.Unsorted) "Collection" else state.target.name
    return when (state.intent) {
        ScanIntent.NEW_CARDS -> "Scan into $name"
        ScanIntent.ALREADY_LOGGED -> "Already logged: $name"
    }
}

@Composable
private fun ScanContent(state: ScanState, host: CameraHost, granted: Boolean, viewModel: ScanViewModel, onAskCamera: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (granted) {
                Viewfinder(state, host, onZoom = viewModel::zoomBy)
            } else {
                CameraDenied(host, onAskCamera)
            }
        }
        Button(
            onClick = viewModel::capture,
            enabled = granted && state.camera == CameraStatus.Ready && !state.capturing,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("shutter"),
        ) { Text(if (state.capturing) "Scanning…" else "Scan") }
        Tray(state, onOpen = { viewModel.open(it.item.id) }, onCycleFinish = { viewModel.cycleFinish(it.item.id) })
    }
}

@Composable
private fun CameraDenied(host: CameraHost, onAskCamera: () -> Unit) {
    Column(
        Modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Card Scanner needs the camera to scan cards.", style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onAskCamera, modifier = Modifier.testTag("allow-camera")) { Text("Allow camera") }
        OutlinedButton(onClick = host::openAppSettings) { Text("Open settings") }
    }
}

@Composable
private fun Viewfinder(state: ScanState, host: CameraHost, onZoom: (Float) -> Unit) {
    Box(
        Modifier
            .aspectRatio(3f / 4f)
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) onZoom(zoom) }
            },
    ) {
        host.Viewfinder(Modifier.fillMaxSize())
        Guide(state.guide)
        when (val camera = state.camera) {
            CameraStatus.Starting -> Text("Starting the camera…", Modifier.align(Alignment.Center), color = Color.White)
            is CameraStatus.Unavailable -> Text(
                camera.reason,
                Modifier.align(Alignment.Center).padding(24.dp).testTag("camera-unavailable"),
                color = Color.White,
            )
            CameraStatus.Ready -> Unit
        }
    }
}

/** The guide the card has to fill: its outline, with everything outside it dimmed. */
@Composable
private fun Guide(guide: FrameArea) {
    Canvas(Modifier.fillMaxSize()) {
        val topLeft = Offset((guide.left * size.width).toFloat(), (guide.top * size.height).toFloat())
        val frame = Size(((guide.right - guide.left) * size.width).toFloat(), ((guide.bottom - guide.top) * size.height).toFloat())
        val corner = CornerRadius(12.dp.toPx())
        val dim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(Rect(topLeft, frame), corner))
        }
        drawPath(dim, Color.Black.copy(alpha = 0.5f))
        drawRoundRect(Color.White, topLeft, frame, corner, Stroke(width = 2.dp.toPx()))
    }
}

@Composable
private fun Tray(state: ScanState, onOpen: (TrayCard) -> Unit, onCycleFinish: (TrayCard) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (state.cards.isEmpty()) {
            Text(
                "Fit the card in the frame and tap Scan. The volume keys scan too. Pinch to zoom.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            Text(
                cardCount(state.cards.size) + if (state.needsReview > 0) " · ${state.needsReview} needs review" else "",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.cards, key = { it.item.id.value }) { card ->
                    TrayCardView(card, onOpen = { onOpen(card) }, onCycleFinish = { onCycleFinish(card) })
                }
            }
        }
    }
}

@Composable
private fun TrayCardView(card: TrayCard, onOpen: () -> Unit, onCycleFinish: () -> Unit) {
    val item = card.item
    val printing = item.printing
    Column(
        Modifier.width(96.dp).clickable(onClick = onOpen).testTag("tray-${item.id.value}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CardImage(card.image, card.name, Modifier.width(72.dp))
        Text(card.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (printing != null) {
            Text("${printing.setCode.value.uppercase()} ${printing.collectorNumber.value}", style = MaterialTheme.typography.labelSmall)
        }
        Text(
            trayStatusLabel(item.status),
            style = MaterialTheme.typography.labelSmall,
            color = if (item.status.isCommitted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        if (printing != null && item.finish != null) {
            AssistChip(onClick = onCycleFinish, label = { Text(finishName(item.finish!!)) }, modifier = Modifier.testTag("finish-${item.id.value}"))
        }
    }
}

@Composable
private fun OffListDialog(onAnswer: (OffListChoice) -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Not on this deck's list") },
        text = { Text("This card isn't on the deck's list. What should happen to cards like it for the rest of this scan?") },
        confirmButton = {
            TextButton(onClick = { onAnswer(OffListChoice.ADD_TO_MAIN) }, modifier = Modifier.testTag("off-list-add")) { Text("Add to the deck") }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(OffListChoice.SEND_HOME) }, modifier = Modifier.testTag("off-list-home")) {
                Text("Send to the deck's home")
            }
        },
    )
}
```

Create `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanSheets.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.features.card.printingLabel
import dev.edulpn.cardscanner.features.ui.CARD_LANGUAGES
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.SectionHeader

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/** "12.5" or "12.50" as US dollars; null for blank text and for text that isn't a price. See [isPriceText]. */
fun parsePrice(text: String): Money? = Money.parseOrNull(text.trim().ifEmpty { null }, Currency.USD)

/** True for blank text (no price) and for text [parsePrice] understands. */
fun isPriceText(text: String): Boolean = text.isBlank() || parsePrice(text) != null

/** True for blank text (no date) and for `yyyy-MM-dd`. */
fun isDateText(text: String): Boolean = text.isBlank() || ISO_DATE.matches(text.trim())

/** How many of the committed cards "Undo last…" offers to take back: 1, 2, 3 and 5 when fewer than [committed], then all. */
fun undoChoices(committed: Int): List<Int> = (listOf(1, 2, 3, 5).filter { it < committed } + committed).filter { it > 0 }

private fun priceText(money: Money?): String =
    money?.let { "${it.minorUnits / 100}.${(it.minorUnits % 100).toString().padStart(2, '0')}" }.orEmpty()

/** "Undo last…": how many of the committed cards to take back out. */
@Composable
fun UndoLastDialog(committed: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Undo last…") },
        text = {
            Column {
                undoChoices(committed).forEach { count ->
                    val all = count == committed
                    ListItem(
                        headlineContent = { Text(if (all) "All $count" else "Last $count") },
                        modifier = Modifier.clickable { onPick(count) }.testTag(if (all) "undo-all" else "undo-$count"),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The sheet of one tray card (spec §5.8): printing, "Wrong card", "More options" and the way to take it out again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSheet(
    open: OpenCard,
    onChoose: (Printing) -> Unit,
    onSearch: (String) -> Unit,
    onEdit: (CopyDetails) -> Unit,
    onRemove: () -> Unit,
    onForget: () -> Unit,
    onDismiss: () -> Unit,
) {
    val item = open.card.item
    var editing by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CardImage(open.card.image, open.card.name, Modifier.width(96.dp))
                photoBesideTheGuess(open.card)?.let { photo ->
                    CardImage(photo, "Your photo of the card", Modifier.width(96.dp).testTag("scan-photo"))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(open.card.name, style = MaterialTheme.typography.titleMedium)
                    Text(trayStatusLabel(item.status), style = MaterialTheme.typography.bodyMedium)
                    item.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (open.printings.isNotEmpty()) {
                // Until the card is in the collection the printing shown is only a guess, so nothing is ticked yet.
                SectionHeader(if (item.status.isCommitted) "Printing" else "Which printing is it?")
                open.printings.forEach { printing ->
                    val current = item.status.isCommitted && printing.id == item.printing?.id
                    ListItem(
                        headlineContent = { Text((if (current) "✓ " else "") + printingLabel(printing)) },
                        modifier = Modifier.clickable { onChoose(printing) }.testTag("printing-${printing.id.value}"),
                    )
                }
            }
            SectionHeader("Wrong card?")
            item.reading.candidates
                .map { it.printing }
                .distinctBy { it.oracleId }
                .filter { it.oracleId != item.printing?.oracleId }
                .forEach { printing ->
                    ListItem(
                        headlineContent = { Text(printing.name) },
                        supportingContent = { Text(printingLabel(printing)) },
                        modifier = Modifier.clickable { onChoose(printing) }.testTag("candidate-${printing.id.value}"),
                    )
                }
            OutlinedTextField(
                value = open.query,
                onValueChange = onSearch,
                label = { Text("Search by name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("wrong-card-search"),
            )
            open.results.forEach { result ->
                ListItem(
                    headlineContent = { Text(result.printing.name) },
                    supportingContent = { Text(printingLabel(result.printing)) },
                    modifier = Modifier.clickable { onChoose(result.printing) }.testTag("result-${result.printing.id.value}"),
                )
            }
            if (open.copy != null) {
                OutlinedButton(
                    onClick = { editing = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("more-options"),
                ) { Text("More options") }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.status.isCommitted) {
                    Button(onClick = onRemove, modifier = Modifier.fillMaxWidth().testTag("remove-card")) { Text("Undo this card") }
                    OutlinedButton(onClick = onForget, modifier = Modifier.fillMaxWidth().testTag("forget-card")) {
                        Text("Remove from the tray only")
                    }
                } else {
                    Button(onClick = onRemove, modifier = Modifier.fillMaxWidth().testTag("remove-card")) { Text("Discard") }
                }
            }
        }
    }
    if (editing && open.copy != null) {
        CopyDetailsDialog(
            copy = open.copy,
            onSave = {
                editing = false
                onEdit(it)
            },
            onDismiss = { editing = false },
        )
    }
}

/** "More options": condition, language, price paid, date acquired, notes and flags of a scanned copy. */
@Composable
private fun CopyDetailsDialog(copy: Copy, onSave: (CopyDetails) -> Unit, onDismiss: () -> Unit) {
    var condition by remember { mutableStateOf(copy.condition) }
    var language by remember { mutableStateOf(copy.language) }
    var price by remember { mutableStateOf(priceText(copy.pricePaid)) }
    var date by remember { mutableStateOf(copy.acquiredOn.orEmpty()) }
    var notes by remember { mutableStateOf(copy.notes) }
    var flags by remember { mutableStateOf(copy.flags) }
    val languages = if (CARD_LANGUAGES.any { it.first == language }) CARD_LANGUAGES else CARD_LANGUAGES + (language to language.code)
    val valid = isPriceText(price) && isDateText(date)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("More options") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
                ChoicePicker("Language", language, languages.map { it.first }, { code -> languages.first { it.first == code }.second }, { language = it })
                OutlinedTextField(
                    value = price,
                    onValueChange = { price = it },
                    label = { Text("Price paid (USD)") },
                    isError = !isPriceText(price),
                    supportingText = { if (!isPriceText(price)) Text("Use a price such as 12.50.") },
                    singleLine = true,
                    modifier = Modifier.testTag("price-paid"),
                )
                OutlinedTextField(
                    value = date,
                    onValueChange = { date = it },
                    label = { Text("Date acquired (yyyy-MM-dd)") },
                    isError = !isDateText(date),
                    supportingText = { if (!isDateText(date)) Text("Use a date such as 2026-11-30.") },
                    singleLine = true,
                    modifier = Modifier.testTag("acquired-on"),
                )
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.testTag("notes"))
                CopyFlag.entries.forEach { flag ->
                    Row(
                        Modifier.fillMaxWidth().clickable { flags = if (flag in flags) flags - flag else flags + flag },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = flag in flags, onCheckedChange = { flags = if (it) flags + flag else flags - flag })
                        Text(flagName(flag))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        CopyDetails(
                            condition = condition,
                            language = language,
                            pricePaid = parsePrice(price),
                            acquiredOn = date.trim().ifEmpty { null },
                            notes = notes,
                            flags = flags,
                        ),
                    )
                },
                enabled = valid,
                modifier = Modifier.testTag("confirm"),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun flagName(flag: CopyFlag): String = when (flag) {
    CopyFlag.SIGNED -> "Signed"
    CopyFlag.ALTERED -> "Altered"
    CopyFlag.MISPRINT -> "Misprint"
    CopyFlag.PROXY -> "Proxy"
}
```

- [ ] **Step 5: Run the tests to see them pass**

Run: `./gradlew :shared:features:jvmTest --tests '*ScanUiTest*' --tests '*ScanSheetsTest*' --console=plain`
Expected: BUILD SUCCESSFUL, 18 tests.

- [ ] **Step 6: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL (644 JVM tests once Tasks 1 to 8 are merged).

```bash
git add shared/features gradle/libs.versions.toml
git commit -m "Add the scan screen, its tray and its sheets"
```

---

### Task 10: Printed names on card detail

A copy in another language than its catalog printing shows its language on card detail, and the name printed on it once Scryfall's printing in that language is known (spec §5.7).

**Files:**
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt` (add one test)

**Interfaces:**
- Consumes: M2a's `LocalizedPrintingStore`, `InMemoryLocalizedPrintingStore`; Task 9's `languageName`.
- Produces:
  - `CopyRow(copy, printing, location, printedName: String? = null)`
  - `CardViewModel(..., slots: ManageSlots, localizedPrintings: LocalizedPrintingStore)`
  - `fun copyDetails(row: CopyRow): String`

**Rules these encode:**
- **The language shows only when it isn't the printing's own.** An English copy of an English printing reads as before: "Nonfoil · NM · in Unsorted". A German copy reads "Nonfoil · NM · German: Blitzschlag · in Unsorted", or just "German" until the printing has been fetched.
- **The stored names are read each time the collection changes.** They are few, and the read is the store's own. If it fails the catalog's names show: a missing translation never breaks the screen.
- **Lists keep the catalog's names.** A folder groups copies by card, and a card's copies can be in several languages; card detail is where one copy is one row.

- [ ] **Step 1: Write the failing test**

```diff
diff --git a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt
--- a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt
+++ b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt
@@ -1,5 +1,10 @@
 package dev.edulpn.cardscanner.features.card
 
+import dev.edulpn.cardscanner.testing.testUuid
+import dev.edulpn.cardscanner.testing.InMemoryLocalizedPrintingStore
+import dev.edulpn.cardscanner.domain.catalog.PrintingId
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
+import dev.edulpn.cardscanner.domain.catalog.Language
 import dev.edulpn.cardscanner.domain.catalog.Finish
 import dev.edulpn.cardscanner.domain.catalog.OracleId
 import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
@@ -41,9 +46,11 @@ class CardViewModelTest {
     @AfterTest fun tearDown() = Dispatchers.resetMain()
 
     private fun viewModel(context: ContainerId? = null, oracleId: OracleId = sol.oracleId) = CardViewModel(
-        oracleId, context, app.ledger, app.catalog, app.addCopies, app.editCopy, app.moveCopies, app.removeCopies, app.slots,
+        oracleId, context, app.ledger, app.catalog, app.addCopies, app.editCopy, app.moveCopies, app.removeCopies, app.slots, localized,
     )
 
+    private val localized = InMemoryLocalizedPrintingStore()
+
     private fun loaded(vm: CardViewModel): CardScreenState = (vm.state.value as ViewState.Loaded).value
 
     @Test
@@ -133,4 +140,20 @@ class CardViewModelTest {
 
         assertEquals(ViewState.Empty, vm.state.value)
     }
+
+    @Test
+    fun aCopyInAnotherLanguageShowsTheNamePrintedOnIt() = runTest(dispatcher) {
+        val german = Language("de")
+        localized.put(LocalizedPrinting(sol.id, german, LocalizedPrinting.Details(PrintingId(testUuid(900)), "Sonnenring", null, null), app.clock.now()))
+        app.seed(CopyAdded(aCopy(1, printing = sol).copy(language = german)), CopyAdded(aCopy(2, printing = sol).copy(language = Language("ja"))), CopyAdded(aCopy(3, printing = sol)))
+
+        val vm = viewModel()
+        advanceUntilIdle()
+
+        val (inGerman, inJapanese, inEnglish) = loaded(vm).copies
+        assertEquals("Sonnenring", inGerman.printedName)
+        assertEquals("Nonfoil · NM · German: Sonnenring · in Unsorted", copyDetails(inGerman))
+        assertEquals("Nonfoil · NM · Japanese · in Unsorted", copyDetails(inJapanese))
+        assertEquals("Nonfoil · NM · in Unsorted", copyDetails(inEnglish))
+    }
 }
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:features:jvmTest --tests '*CardViewModelTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'printedName'` and `'copyDetails'`, and too many arguments for `CardViewModel`.

- [ ] **Step 3: Read the printed names and show them**

```diff
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt
@@ -46,6 +46,7 @@ import dev.edulpn.cardscanner.features.ui.ScreenMessage
 import dev.edulpn.cardscanner.features.ui.SectionHeader
 import dev.edulpn.cardscanner.features.ui.ViewState
 import dev.edulpn.cardscanner.features.ui.finishName
+import dev.edulpn.cardscanner.features.ui.languageName
 
 /** "Commander Masters #1 · 2023", the line that tells printings apart. */
 fun printingLabel(printing: Printing): String =
@@ -178,12 +179,20 @@ private fun AddCopyPanel(
     }
 }
 
+/** "Nonfoil · NM · German: Blitzschlag · in Unsorted". The language shows only when it isn't the printing's own. */
+fun copyDetails(row: CopyRow): String {
+    val language = row.copy.language.takeIf { it != row.printing?.language }?.let { language ->
+        languageName(language) + row.printedName?.let { ": $it" }.orEmpty()
+    }
+    return listOfNotNull(finishName(row.copy.finish), row.copy.condition.name, language, "in ${row.location.name}").joinToString(" · ")
+}
+
 @Composable
 private fun CopyRowItem(row: CopyRow, onEdit: () -> Unit, onMove: () -> Unit, onRemove: () -> Unit) {
     var menu by remember { mutableStateOf(false) }
     ListItem(
         headlineContent = { Text(row.printing?.let(::printingLabel) ?: "A printing Scryfall no longer lists") },
-        supportingContent = { Text("${finishName(row.copy.finish)} · ${row.copy.condition.name} · in ${row.location.name}") },
+        supportingContent = { Text(copyDetails(row)) },
         trailingContent = {
             Box {
                 TextButton(onClick = { menu = true }) { Text("Change") }
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt
@@ -5,7 +5,10 @@ import androidx.lifecycle.viewModelScope
 import dev.edulpn.cardscanner.domain.catalog.CatalogStore
 import dev.edulpn.cardscanner.domain.catalog.Finish
 import dev.edulpn.cardscanner.domain.catalog.OracleId
+import dev.edulpn.cardscanner.domain.catalog.Language
+import dev.edulpn.cardscanner.domain.catalog.LocalizedPrintingStore
 import dev.edulpn.cardscanner.domain.catalog.Printing
+import dev.edulpn.cardscanner.domain.catalog.PrintingId
 import dev.edulpn.cardscanner.domain.collection.AddCopies
 import dev.edulpn.cardscanner.domain.collection.CollectionLedger
 import dev.edulpn.cardscanner.domain.collection.CollectionState
@@ -32,8 +35,12 @@ import kotlinx.coroutines.flow.combine
 import kotlinx.coroutines.flow.filterNotNull
 import kotlinx.coroutines.launch
 
-/** One owned copy and where it is. [printing] is null when the catalog no longer lists it. */
-data class CopyRow(val copy: Copy, val printing: Printing?, val location: Container)
+/**
+ * One owned copy and where it is. [printing] is null when the catalog no longer lists it. [printedName] is the name
+ * on the card when the copy is in another language than its catalog printing and Scryfall's printing in that
+ * language is known (spec §5.7).
+ */
+data class CopyRow(val copy: Copy, val printing: Printing?, val location: Container, val printedName: String? = null)
 
 data class CardScreenState(
     val oracleId: OracleId,
@@ -61,6 +68,7 @@ class CardViewModel(
     private val moveCopies: MoveCopies,
     private val removeCopies: RemoveCopies,
     private val slots: ManageSlots,
+    private val localizedPrintings: LocalizedPrintingStore,
 ) : ViewModel() {
     private val _state = MutableStateFlow<ViewState<CardScreenState>>(ViewState.Loading)
     val state: StateFlow<ViewState<CardScreenState>> = _state.asStateFlow()
@@ -123,11 +131,25 @@ class CardViewModel(
                 return@launch
             }
             combine(ledger.state.filterNotNull(), message) { collection, note -> collection to note }
-                .collect { (collection, note) -> _state.value = build(collection, printings, note) }
+                .collect { (collection, note) -> _state.value = build(collection, printings, printedNames(), note) }
         }
     }
 
-    private fun build(collection: CollectionState, printings: List<Printing>, note: String?): ViewState<CardScreenState> {
+    /** The names printed on cards in other languages, by printing and language. Without them the catalog's names show. */
+    private suspend fun printedNames(): Map<Pair<PrintingId, Language>, String> = try {
+        localizedPrintings.all().mapNotNull { stored -> stored.details?.let { (stored.printingId to stored.language) to it.name } }.toMap()
+    } catch (e: CancellationException) {
+        throw e
+    } catch (e: Exception) {
+        emptyMap()
+    }
+
+    private fun build(
+        collection: CollectionState,
+        printings: List<Printing>,
+        printedNames: Map<Pair<PrintingId, Language>, String>,
+        note: String?,
+    ): ViewState<CardScreenState> {
         val copies = collection.copies.values.filter { it.oracleId == oracleId }.sortedBy { it.id.value }
         if (printings.isEmpty() && copies.isEmpty()) return ViewState.Empty
         val byId = printings.associateBy { it.id }
@@ -137,7 +159,9 @@ class CardViewModel(
                 oracleId = oracleId,
                 name = printings.firstOrNull()?.name ?: UNKNOWN_CARD,
                 printings = printings,
-                copies = copies.map { CopyRow(it, byId[it.printingId], collection.containers.getValue(it.containerId)) },
+                copies = copies.map { copy ->
+                    CopyRow(copy, byId[copy.printingId], collection.containers.getValue(copy.containerId), printedNames[copy.printingId to copy.language])
+                },
                 addTarget = context ?: Container.Unsorted,
                 deck = context as? Container.Deck,
                 targets = moveTargets(collection),
```

Give Koin's definition the new argument:

```diff
diff --git a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
--- a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
+++ b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
@@ -203,6 +203,6 @@ private val featuresModule = module {
     }
     viewModel { (deckId: String) -> FillMissingViewModel(ContainerId(deckId), get(), get(), get()) }
     viewModel { (oracleId: String, contextContainerId: String?) ->
-        CardViewModel(OracleId(oracleId), contextContainerId?.let(::ContainerId), get(), get(), get(), get(), get(), get(), get())
+        CardViewModel(OracleId(oracleId), contextContainerId?.let(::ContainerId), get(), get(), get(), get(), get(), get(), get(), get())
     }
 }
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:features:jvmTest --tests '*CardViewModelTest*' --console=plain`
Expected: BUILD SUCCESSFUL, with `aCopyInAnotherLanguageShowsTheNamePrintedOnIt` among the tests.

- [ ] **Step 5: Run every unit test, then commit**

Run: `./gradlew jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL, `KoinModulesVerificationTest` included (645 JVM tests once Tasks 1 to 9 are merged).

```bash
git add shared/features shared/app
git commit -m "Show a copy's printed name on card detail"
```

---

### Task 11: Entry points, the scan-session scope and the Android host

Scanning joins the app: a Scan button on every folder and deck, the route, the Koin scope of one scan session, and the activity's camera permission and viewfinder.

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanDestinations.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt`, `CollectionDestinations.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt`, `DeckDestinations.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt`
- Modify: `shared/app/build.gradle.kts`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Modify: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`
- Create: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/ActivityCameraHost.kt`
- Modify: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt`, `CardScannerApplication.kt`
- Modify: `androidApp/src/main/AndroidManifest.xml`, `androidApp/build.gradle.kts`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt` (add two tests)
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt`, `DeckFillAndDismantleUiTest.kt` (the screens' new parameter)
- Test: `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`

**Interfaces:**
- Consumes: Task 9's `ScanScreen`, `CameraHost`, `LocalCameraHost`; Task 8's `ScanViewModel`; Task 7's `CameraXCamera`, `CameraViewfinder`, `MlKitTextReader`, `FileScanPhotos`, `FileCaptureRecorder`; Task 6's `CardScanner`, `CameraSource`, `TextReader`, `ScanPhotos`, `CaptureRecorder`; Task 4's `CardRecognizer`; M2a's `CaptureTrigger`, `ScanIntent`.
- Produces:
  - `@Serializable data class ScanRoute(val targetId: String, val intent: String)`
  - `fun NavGraphBuilder.scanDestinations(navController: NavController, onScanning: (Boolean) -> Unit)`
  - `App(filePicker: FilePicker, cameraHost: CameraHost)`
  - `ContainerScreen(..., onScan: (ContainerId) -> Unit, ...)`, `DeckScreen(..., onScan: (ScanIntent) -> Unit, ...)`
  - `fun UndoViewModel.mute(muted: Boolean)`
  - `AppConfig(appVersion, manifestUrl, recordCaptures: Boolean = false)`, `Qualifiers.ScanSession`
  - `class ActivityCameraHost(activity: ComponentActivity) : CameraHost`, whose `isKeyRepeat` is `event.nativeKeyEvent.repeatCount > 0`

**Rules these encode:**
- **Every scan session has a target and an intent (§6.4).** A folder or Unsorted scans "New cards" into itself. A deck asks first: "New cards" or "Already logged", each with a line saying what it does.
- **Done pops the scan screen once:** only while it is the top entry, so a second tap during the transition doesn't pop the screen under it.
- **A second tap on Scan opens no second scan screen:** both entry points navigate with `launchSingleTop`. Two scan screens would share the one camera, and the first to close would unbind it under the other.
- **The scan-session scope (§4.3)** is a named Koin scope, `Qualifiers.ScanSession`. The ViewModel's definition creates one, takes the session's `CardCapture` from it and hands the ViewModel a closeable that closes it; if the ViewModel can't be built, the definition closes the scope itself. In it: the `CaptureTrigger`, the `CardScanner` and, from the Android module, the session's `ScanPhotos`, whose `onClose` deletes its folder. Photos a killed app left behind are deleted when the next session's store is created.
- **The recognizer is one for the app,** because its name index takes a moment to build and follows the catalog by itself.
- **One camera for the app.** `CameraXCamera` is a singleton bound as `CameraSource` too, so the activity's viewfinder and the session's pipeline use the same one.
- **Captures are recorded only in debug builds:** `AppConfig.recordCaptures` is `BuildConfig.DEBUG`, and without it (or without an external files folder) the recorder is `CaptureRecorder.None`.
- **The Undo snackbar is silent while the scan screen is open.** The scan destination mutes the app's `UndoViewModel` while it is on screen. Muted, a committed batch makes no snackbar and one that was showing goes; un-muting brings nothing back. Mutes are counted, so a scan screen that opens while the last one fades out keeps it muted. The one `UndoViewModel` is created inside the collection gate, as before, and its `mute` is passed down to the navigation graph.
- **The camera permission is asked through the activity,** which registers the request before it starts, like the file pickers. The manifest declares the permission and says the camera isn't required: on a device without one the collection screens still work.
- **`verify()` learns the two new explicit arguments,** `ScanIntent` and `AutoCloseable`. It checks what the root definitions' constructors ask for and nothing inside the scan-session scope: that `CardScanner`'s six dependencies resolve is shown only by a scan on the phone (Task 12, flow 2). A test that resolves the scope on the JVM is in the backlog.

- [ ] **Step 1: Write the failing tests**

```diff
diff --git a/androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt b/androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt
--- a/androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt
+++ b/androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt
@@ -7,6 +7,7 @@ import dev.edulpn.cardscanner.app.androidPlatformModule
 import dev.edulpn.cardscanner.app.appModules
 import dev.edulpn.cardscanner.domain.catalog.OracleId
 import dev.edulpn.cardscanner.domain.collection.ContainerId
+import dev.edulpn.cardscanner.domain.scan.ScanIntent
 import io.ktor.client.HttpClientConfig
 import kotlinx.coroutines.flow.StateFlow
 import kotlinx.serialization.json.JsonConfiguration
@@ -39,6 +40,8 @@ class KoinModulesVerificationTest {
                 ContainerId::class, OracleId::class, // navigation arguments, passed with parametersOf
                 JsonConfiguration::class, SerializersModule::class, // built inside scryfallJson()
                 WorkerParameters::class,             // passed by Koin's worker factory when WorkManager builds a worker
+                ScanIntent::class,                   // a navigation argument, like the ids above
+                AutoCloseable::class,                // the scan-session scope's close, passed to the scan ViewModel
             ),
         )
     }
diff --git a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt
--- a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt
+++ b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt
@@ -87,4 +87,54 @@ class UndoViewModelTest {
         vm.dismissed(shown(vm))
         assertEquals(ViewState.Empty, vm.state.value)
     }
+
+    @Test
+    fun whileMutedChangesMakeNoSnackAndTheOneShowingIsCleared() = runTest(dispatcher) {
+        val vm = UndoViewModel(ledger)
+        runCurrent()
+        ledger.commit("Before") { listOf(CopyAdded(aCopy(1))) }
+        runCurrent()
+
+        vm.mute(true)
+        assertEquals(ViewState.Empty, vm.state.value)
+        ledger.commit("During") { listOf(CopyAdded(aCopy(2))) }
+        runCurrent()
+
+        assertEquals(ViewState.Empty, vm.state.value)
+    }
+
+    @Test
+    fun unmutingShowsNothingFromTheMutedTimeAndLaterChangesShowAgain() = runTest(dispatcher) {
+        val vm = UndoViewModel(ledger)
+        runCurrent()
+        vm.mute(true)
+        ledger.commit("During") { listOf(CopyAdded(aCopy(1))) }
+        runCurrent()
+
+        vm.mute(false)
+        runCurrent()
+        assertEquals(ViewState.Empty, vm.state.value)
+
+        ledger.commit("After") { listOf(CopyAdded(aCopy(2))) }
+        runCurrent()
+        assertEquals("After", shown(vm).text)
+    }
+
+    @Test
+    fun aSecondScanScreenOpeningBeforeTheFirstHasGoneKeepsItMuted() = runTest(dispatcher) {
+        val vm = UndoViewModel(ledger)
+        runCurrent()
+        vm.mute(true) // the first screen
+        vm.mute(true) // the next one opens while the first fades out
+        vm.mute(false) // the first is gone
+
+        ledger.commit("During") { listOf(CopyAdded(aCopy(1))) }
+        runCurrent()
+        assertEquals(ViewState.Empty, vm.state.value)
+
+        vm.mute(false)
+        ledger.commit("After") { listOf(CopyAdded(aCopy(2))) }
+        runCurrent()
+        assertEquals("After", shown(vm).text)
+    }
 }
diff --git a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt
--- a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt
+++ b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt
@@ -64,7 +64,7 @@ class DeckFillAndDismantleUiTest {
         )
         setContent {
             TestHost {
-                DeckScreen(viewModel, onOpenCard = {}, onAddCards = {}, onFillMissing = {}, onOpenHistory = {}, onBack = {})
+                DeckScreen(viewModel, onOpenCard = {}, onAddCards = {}, onScan = {}, onFillMissing = {}, onOpenHistory = {}, onBack = {})
             }
         }
 
diff --git a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt
--- a/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt
+++ b/shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt
@@ -42,7 +42,7 @@ class MoveAndReturnUiTest {
             TestHost {
                 ContainerScreen(
                     home,
-                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {},
+                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {}, onScan = {},
                     onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = null,
                 )
             }
@@ -70,7 +70,7 @@ class MoveAndReturnUiTest {
             TestHost {
                 ContainerScreen(
                     inBinder,
-                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {},
+                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {}, onScan = {},
                     onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = {},
                 )
             }
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:features:jvmTest --tests '*UndoViewModelTest*' --console=plain`
Expected: the build fails with `Unresolved reference 'mute'` and `No parameter with name 'onScan' found`.

- [ ] **Step 3: Add the route, the destination, the Scan buttons and the muted snackbar**

```diff
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt
@@ -25,6 +25,10 @@ data class CardRoute(val oracleId: String, val contextContainerId: String? = nul
 @Serializable
 data class FillMissingRoute(val deckId: String)
 
+/** A scan session into a folder, a deck or Unsorted; [intent] is a `ScanIntent` name. */
+@Serializable
+data class ScanRoute(val targetId: String, val intent: String)
+
 @Serializable
 data object HistoryRoute
 
```

Create `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/scan/ScanDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.scan

import androidx.compose.runtime.DisposableEffect
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.ScanRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** [onScanning] is told when the scan screen is on screen, so the app can keep its own snackbars quiet meanwhile. */
fun NavGraphBuilder.scanDestinations(navController: NavController, onScanning: (Boolean) -> Unit) {
    composable<ScanRoute> { entry ->
        val route = entry.toRoute<ScanRoute>()
        DisposableEffect(Unit) {
            onScanning(true)
            onDispose { onScanning(false) }
        }
        ScanScreen(
            viewModel = koinViewModel<ScanViewModel> { parametersOf(route.targetId, route.intent) },
            // Only while this screen is the top one: a second tap during the transition must not pop the screen under it.
            onDone = { if (navController.currentBackStackEntry?.id == entry.id) navController.popBackStack() },
        )
    }
}
```

```diff
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt
@@ -38,6 +38,9 @@ import dev.edulpn.cardscanner.features.deck.deckDestinations
 import dev.edulpn.cardscanner.features.recovery.CollectionGate
 import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
 import dev.edulpn.cardscanner.features.recovery.RecoveryScreen
+import dev.edulpn.cardscanner.features.scan.CameraHost
+import dev.edulpn.cardscanner.features.scan.LocalCameraHost
+import dev.edulpn.cardscanner.features.scan.scanDestinations
 import dev.edulpn.cardscanner.features.search.CardSearchScreen
 import dev.edulpn.cardscanner.features.settings.SettingsScreen
 import dev.edulpn.cardscanner.features.ui.LocalSnackbars
@@ -46,13 +49,17 @@ import org.koin.compose.viewmodel.koinViewModel
 
 /**
  * The whole app. [filePicker] is the host's document pickers (spec §4.1): the Android activity provides one over the
- * Storage Access Framework.
+ * Storage Access Framework. [cameraHost] is its camera permission and viewfinder.
  */
 @Composable
-fun App(filePicker: FilePicker) {
+fun App(filePicker: FilePicker, cameraHost: CameraHost) {
     MaterialTheme {
         val snackbars = remember { SnackbarHostState() }
-        CompositionLocalProvider(LocalSnackbars provides snackbars, LocalFilePicker provides filePicker) {
+        CompositionLocalProvider(
+            LocalSnackbars provides snackbars,
+            LocalFilePicker provides filePicker,
+            LocalCameraHost provides cameraHost,
+        ) {
             Box(Modifier.fillMaxSize()) {
                 val health = koinViewModel<CollectionHealthViewModel>()
                 val healthState by health.state.collectAsStateWithLifecycle()
@@ -61,6 +68,7 @@ fun App(filePicker: FilePicker) {
                     state = healthState,
                     recovery = { error -> RecoveryScreen(error, backupViewModel = koinViewModel(), onRetry = health::retry) },
                 ) {
+                    val undoViewModel = koinViewModel<UndoViewModel>()
                     val catalogViewModel = koinViewModel<CatalogViewModel>()
                     val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                     CatalogGate(
@@ -68,9 +76,9 @@ fun App(filePicker: FilePicker) {
                         onDownload = catalogViewModel::downloadNow,
                         onRetry = catalogViewModel::retry,
                     ) { status ->
-                        AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow)
+                        AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow, onScanning = undoViewModel::mute)
                     }
-                    UndoSnackbar(viewModel = koinViewModel(), snackbars = snackbars)
+                    UndoSnackbar(viewModel = undoViewModel, snackbars = snackbars)
                 }
                 // Above bottom bars (selection bars, Fill), which are about 80 dp tall.
                 SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
@@ -96,7 +104,7 @@ private fun UndoSnackbar(viewModel: UndoViewModel, snackbars: SnackbarHostState)
 }
 
 @Composable
-private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit) {
+private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit, onScanning: (Boolean) -> Unit) {
     val navController = rememberNavController()
     NavHost(navController = navController, startDestination = ContainerRoute(ContainerId.UNSORTED.value)) {
         collectionDestinations(navController)
@@ -105,6 +113,7 @@ private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit) {
         changesDestinations(navController)
         attentionDestinations(navController)
         backupDestinations(navController)
+        scanDestinations(navController, onScanning)
         composable<SearchRoute> { entry ->
             val route = entry.toRoute<SearchRoute>()
             CardSearchScreen(
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt
@@ -19,12 +19,24 @@ class UndoViewModel(private val ledger: CollectionLedger) : ViewModel() {
     private val _state = MutableStateFlow<ViewState<Snack>>(ViewState.Empty)
     val state: StateFlow<ViewState<Snack>> = _state.asStateFlow()
 
+    private var mutedBy = 0
+
     init {
         viewModelScope.launch {
-            ledger.committed.collect { batch -> _state.value = ViewState.Loaded(Snack(batch.label, batch.id)) }
+            ledger.committed.collect { batch -> if (mutedBy == 0) _state.value = ViewState.Loaded(Snack(batch.label, batch.id)) }
         }
     }
 
+    /**
+     * While [muted] (the scan screen is open: its tray has its own undo), committed batches make no snacks and the one
+     * showing is cleared. Un-muting shows nothing from the time it was muted.
+     */
+    fun mute(muted: Boolean) {
+        // Counted: a scan screen that opens while the last one is still fading out mutes before that one un-mutes.
+        mutedBy = (mutedBy + if (muted) 1 else -1).coerceAtLeast(0)
+        if (muted) _state.value = ViewState.Empty
+    }
+
     fun undo(batchId: BatchId) {
         _state.value = ViewState.Empty
         viewModelScope.launch {
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt
@@ -5,11 +5,13 @@ import androidx.navigation.NavGraphBuilder
 import androidx.navigation.compose.composable
 import androidx.navigation.toRoute
 import dev.edulpn.cardscanner.domain.collection.ContainerId
+import dev.edulpn.cardscanner.domain.scan.ScanIntent
 import dev.edulpn.cardscanner.features.CardRoute
 import dev.edulpn.cardscanner.features.ContainerRoute
 import dev.edulpn.cardscanner.features.DeckRoute
 import dev.edulpn.cardscanner.features.HistoryRoute
 import dev.edulpn.cardscanner.features.NeedsAttentionRoute
+import dev.edulpn.cardscanner.features.ScanRoute
 import dev.edulpn.cardscanner.features.SearchRoute
 import dev.edulpn.cardscanner.features.SettingsRoute
 import org.koin.compose.viewmodel.koinViewModel
@@ -25,6 +27,7 @@ fun NavGraphBuilder.collectionDestinations(navController: NavController) {
             onOpenDeck = { navController.navigate(DeckRoute(it.value)) },
             onOpenCard = { oracleId, context -> navController.navigate(CardRoute(oracleId.value, context.value)) },
             onAddCards = { navController.navigate(SearchRoute(contextContainerId = it.value)) },
+            onScan = { navController.navigate(ScanRoute(it.value, ScanIntent.NEW_CARDS.name)) { launchSingleTop = true } },
             onOpenHistory = { navController.navigate(HistoryRoute) },
             onOpenSettings = { navController.navigate(SettingsRoute) },
             onOpenNeedsAttention = { navController.navigate(NeedsAttentionRoute) },
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt
@@ -27,6 +27,7 @@ import androidx.compose.runtime.mutableStateOf
 import androidx.compose.runtime.remember
 import androidx.compose.runtime.setValue
 import androidx.compose.ui.Modifier
+import androidx.compose.ui.platform.testTag
 import androidx.compose.ui.unit.dp
 import androidx.lifecycle.compose.collectAsStateWithLifecycle
 import dev.edulpn.cardscanner.domain.catalog.OracleId
@@ -55,6 +56,7 @@ fun ContainerScreen(
     onOpenDeck: (ContainerId) -> Unit,
     onOpenCard: (OracleId, ContainerId) -> Unit,
     onAddCards: (ContainerId) -> Unit,
+    onScan: (ContainerId) -> Unit,
     onOpenHistory: () -> Unit,
     onOpenSettings: () -> Unit,
     onOpenNeedsAttention: () -> Unit,
@@ -73,6 +75,7 @@ fun ContainerScreen(
                 navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("Back") } },
                 actions = {
                     if (loaded != null) {
+                        TextButton(onClick = { onScan(loaded.container.id) }, modifier = Modifier.testTag("scan")) { Text("Scan") }
                         TextButton(onClick = { onAddCards(loaded.container.id) }) { Text("Add cards") }
                         ContainerMenu(
                             isFolder = loaded.container is Container.Folder,
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt
@@ -8,6 +8,7 @@ import dev.edulpn.cardscanner.features.CardRoute
 import dev.edulpn.cardscanner.features.DeckRoute
 import dev.edulpn.cardscanner.features.FillMissingRoute
 import dev.edulpn.cardscanner.features.HistoryRoute
+import dev.edulpn.cardscanner.features.ScanRoute
 import dev.edulpn.cardscanner.features.SearchRoute
 import org.koin.compose.viewmodel.koinViewModel
 import org.koin.core.parameter.parametersOf
@@ -19,6 +20,7 @@ fun NavGraphBuilder.deckDestinations(navController: NavController) {
             viewModel = koinViewModel<DeckViewModel> { parametersOf(route.deckId) },
             onOpenCard = { navController.navigate(CardRoute(it.value, contextContainerId = route.deckId)) },
             onAddCards = { navController.navigate(SearchRoute(contextContainerId = route.deckId)) },
+            onScan = { navController.navigate(ScanRoute(route.deckId, it.name)) { launchSingleTop = true } },
             onFillMissing = { navController.navigate(FillMissingRoute(route.deckId)) },
             onOpenHistory = { navController.navigate(HistoryRoute) },
             onBack = { navController.popBackStack() },
diff --git a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt
--- a/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt
+++ b/shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt
@@ -1,6 +1,7 @@
 package dev.edulpn.cardscanner.features.deck
 
 import androidx.compose.foundation.ExperimentalFoundationApi
+import androidx.compose.foundation.clickable
 import androidx.compose.foundation.combinedClickable
 import androidx.compose.foundation.layout.Arrangement
 import androidx.compose.foundation.layout.Box
@@ -40,6 +41,7 @@ import dev.edulpn.cardscanner.domain.collection.ContainerId
 import dev.edulpn.cardscanner.domain.collection.FormatId
 import dev.edulpn.cardscanner.domain.collection.SlotId
 import dev.edulpn.cardscanner.domain.collection.SlotRow
+import dev.edulpn.cardscanner.domain.scan.ScanIntent
 import dev.edulpn.cardscanner.features.ui.CardImage
 import dev.edulpn.cardscanner.features.ui.CenteredMessage
 import dev.edulpn.cardscanner.features.ui.ChoicePicker
@@ -55,7 +57,7 @@ import dev.edulpn.cardscanner.features.ui.cardCount
 import dev.edulpn.cardscanner.features.ui.kindOf
 import dev.edulpn.cardscanner.features.ui.zoneName
 
-private enum class DeckDialog { DISMANTLE, SETTINGS, RENAME, DELETE, REMOVE_FROM_LIST }
+private enum class DeckDialog { SCAN, DISMANTLE, SETTINGS, RENAME, DELETE, REMOVE_FROM_LIST }
 
 @OptIn(ExperimentalMaterial3Api::class)
 @Composable
@@ -63,6 +65,7 @@ fun DeckScreen(
     viewModel: DeckViewModel,
     onOpenCard: (OracleId) -> Unit,
     onAddCards: () -> Unit,
+    onScan: (ScanIntent) -> Unit,
     onFillMissing: () -> Unit,
     onOpenHistory: () -> Unit,
     onBack: () -> Unit,
@@ -80,6 +83,7 @@ fun DeckScreen(
                 navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                 actions = {
                     if (loaded != null) {
+                        TextButton(onClick = { dialog = DeckDialog.SCAN }, modifier = Modifier.testTag("scan")) { Text("Scan") }
                         TextButton(onClick = onAddCards) { Text("Add cards") }
                         DeckMenu(onPick = { dialog = it }, onFillMissing = onFillMissing, onOpenHistory = onOpenHistory)
                     }
@@ -121,6 +125,13 @@ fun DeckScreen(
     }
     if (loaded != null) {
         when (dialog) {
+            DeckDialog.SCAN -> ScanIntentDialog(
+                onPick = { intent ->
+                    dialog = null
+                    onScan(intent)
+                },
+                onDismiss = { dialog = null },
+            )
             DeckDialog.DISMANTLE -> DismantleDialog(
                 deckName = loaded.deck.name,
                 folders = loaded.folders,
@@ -306,3 +317,28 @@ private fun DeckSettingsDialog(
         dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
     )
 }
+
+/** "Scan into this deck" (spec §6.4): are the cards new to the app, or already in the collection? */
+@Composable
+private fun ScanIntentDialog(onPick: (ScanIntent) -> Unit, onDismiss: () -> Unit) {
+    AlertDialog(
+        onDismissRequest = onDismiss,
+        title = { Text("Scan into this deck") },
+        text = {
+            Column {
+                ListItem(
+                    headlineContent = { Text("New cards") },
+                    supportingContent = { Text("Cards the app doesn't have yet. Each scan adds a copy to this deck.") },
+                    modifier = Modifier.clickable { onPick(ScanIntent.NEW_CARDS) }.testTag("scan-new"),
+                )
+                ListItem(
+                    headlineContent = { Text("Already logged") },
+                    supportingContent = { Text("Cards already in your collection. Each scan moves a copy into this deck.") },
+                    modifier = Modifier.clickable { onPick(ScanIntent.ALREADY_LOGGED) }.testTag("scan-logged"),
+                )
+            }
+        },
+        confirmButton = {},
+        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
+    )
+}
```

- [ ] **Step 4: Wire Koin**

```diff
diff --git a/shared/app/build.gradle.kts b/shared/app/build.gradle.kts
--- a/shared/app/build.gradle.kts
+++ b/shared/app/build.gradle.kts
@@ -21,6 +21,7 @@ kotlin {
             api(projects.shared.domain)
             implementation(projects.shared.recognition)
             implementation(projects.shared.data)
+            implementation(projects.shared.platform)
             implementation(projects.shared.features)
             implementation(libs.koin.core)
             implementation(libs.koin.core.viewmodel)
diff --git a/shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt b/shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt
--- a/shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt
+++ b/shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt
@@ -11,6 +11,14 @@ import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
 import dev.edulpn.cardscanner.domain.backup.BackupDocuments
 import dev.edulpn.cardscanner.domain.backup.BackupFolder
 import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
+import dev.edulpn.cardscanner.platform.camera.CameraSource
+import dev.edulpn.cardscanner.platform.camera.CameraXCamera
+import dev.edulpn.cardscanner.platform.scan.CaptureRecorder
+import dev.edulpn.cardscanner.platform.scan.FileCaptureRecorder
+import dev.edulpn.cardscanner.platform.scan.FileScanPhotos
+import dev.edulpn.cardscanner.platform.scan.ScanPhotos
+import dev.edulpn.cardscanner.platform.text.MlKitTextReader
+import dev.edulpn.cardscanner.platform.text.TextReader
 import io.ktor.client.engine.HttpClientEngine
 import io.ktor.client.engine.okhttp.OkHttp
 import okio.FileSystem
@@ -18,8 +26,11 @@ import okio.Path
 import okio.Path.Companion.toOkioPath
 import org.koin.android.ext.koin.androidContext
 import org.koin.androidx.workmanager.dsl.workerOf
+import org.koin.dsl.bind
 import org.koin.dsl.binds
 import org.koin.dsl.module
+import org.koin.dsl.onClose
+import java.io.File
 
 val androidPlatformModule = module {
     single<HttpClientEngine> { OkHttp.create() }
@@ -40,6 +51,23 @@ val androidPlatformModule = module {
             io = get(Qualifiers.Io),
         )
     } binds arrayOf(BackupFolder::class, BackupDocuments::class)
+    // One camera for the app: the viewfinder opens and closes it, the scan session takes pictures with it.
+    single { CameraXCamera(context = androidContext(), compute = get(Qualifiers.Compute)) } bind CameraSource::class
+    single<TextReader> { MlKitTextReader() }
+    single<CaptureRecorder> {
+        val captures = androidContext().getExternalFilesDir(null)
+        if (get<AppConfig>().recordCaptures && captures != null) {
+            FileCaptureRecorder(directory = File(captures, "captures"), io = get(Qualifiers.Io))
+        } else {
+            CaptureRecorder.None
+        }
+    }
+    scope(Qualifiers.ScanSession) {
+        // In the cache, outside Android's backup. Photos a killed app left behind go when this session saves its first.
+        scoped<ScanPhotos> {
+            FileScanPhotos(root = File(androidContext().cacheDir, "scan-photos"), io = get(Qualifiers.Io))
+        } onClose { it?.clear() }
+    }
     workerOf(::CardDataSyncWorker)
     workerOf(::DailyBackupWorker)
 }
diff --git a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
--- a/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
+++ b/shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt
@@ -59,7 +59,9 @@ import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
 import dev.edulpn.cardscanner.domain.collection.MoveCopies
 import dev.edulpn.cardscanner.domain.collection.RemoveCopies
 import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
+import dev.edulpn.cardscanner.domain.scan.CardCapture
 import dev.edulpn.cardscanner.domain.scan.CommitScan
+import dev.edulpn.cardscanner.domain.scan.ScanIntent
 import dev.edulpn.cardscanner.domain.scan.StartScanSession
 import dev.edulpn.cardscanner.domain.sync.ResolveLocalizedPrintings
 import dev.edulpn.cardscanner.domain.sync.SyncCardData
@@ -73,7 +75,11 @@ import dev.edulpn.cardscanner.features.collection.ContainerViewModel
 import dev.edulpn.cardscanner.features.deck.DeckViewModel
 import dev.edulpn.cardscanner.features.deck.FillMissingViewModel
 import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
+import dev.edulpn.cardscanner.features.scan.ScanViewModel
 import dev.edulpn.cardscanner.features.search.CardSearchViewModel
+import dev.edulpn.cardscanner.platform.scan.CardScanner
+import dev.edulpn.cardscanner.recognition.CardRecognizer
+import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger
 import kotlinx.coroutines.CoroutineDispatcher
 import kotlinx.coroutines.Dispatchers
 import kotlinx.coroutines.IO
@@ -90,7 +96,12 @@ import kotlin.time.Duration.Companion.days
 import kotlin.time.Duration.Companion.milliseconds
 import kotlin.time.ExperimentalTime
 
-data class AppConfig(val appVersion: String, val manifestUrl: String)
+data class AppConfig(
+    val appVersion: String,
+    val manifestUrl: String,
+    /** Debug builds keep every capture's picture and text, to make clue fixtures from (spec §11.2). */
+    val recordCaptures: Boolean = false,
+)
 
 object Qualifiers {
     val Io = named("io")
@@ -102,14 +113,22 @@ object Qualifiers {
 
     /** The one open connection to `collection.db`. */
     val CollectionDriver = named("collectionDriver")
+
+    /**
+     * The scan-session scope (spec §4.3): what lives exactly as long as one scan session. It holds the session's
+     * capture pipeline, its trigger state and its photos. The tray is the session's `ScanSession`, which the scan
+     * screen's ViewModel starts and holds for the same lifetime: starting it can fail with a message for the screen.
+     */
+    val ScanSession = named("scanSession")
 }
 
 /**
  * The composition root. Platform modules add: `HttpClientEngine`, `okio.FileSystem`, `okio.Path` named
  * [Qualifiers.CatalogDirectory] and [Qualifiers.BackupDirectory], `CatalogDriverFactory`, `CollectionDriverFactory`,
- * `NetworkStatus`, `BackupFolder` and `BackupDocuments`.
+ * `NetworkStatus`, `BackupFolder`, `BackupDocuments`, `CameraSource`, `TextReader`, `CaptureRecorder` and, in the
+ * [Qualifiers.ScanSession] scope, `ScanPhotos`.
  */
-fun appModules(config: AppConfig): List<Module> = listOf(domainModule, dataModule(config), featuresModule)
+fun appModules(config: AppConfig): List<Module> = listOf(domainModule, dataModule(config), scanModule, featuresModule)
 
 private val domainModule = module {
     single { CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days) }
@@ -139,6 +158,7 @@ private val domainModule = module {
 }
 
 private fun dataModule(config: AppConfig) = module {
+    single { config }
     single<CoroutineDispatcher>(Qualifiers.Io) { Dispatchers.IO }
     single<CoroutineDispatcher>(Qualifiers.Compute) { Dispatchers.Default }
     single { scryfallJson() }
@@ -186,6 +206,17 @@ private fun dataModule(config: AppConfig) = module {
     }
 }
 
+private val scanModule = module {
+    // One for the app: it holds the name matcher built from the catalog, which takes a moment to build.
+    single { CardRecognizer(catalog = get(), catalogVersion = get<CatalogDatabaseHolder>().version, compute = get(Qualifiers.Compute)) }
+    scope(Qualifiers.ScanSession) {
+        scoped { CaptureTrigger() } // not scopedOf: Koin's constructor DSL ignores the default thresholds
+        scoped<CardCapture> {
+            CardScanner(cameraSource = get(), textReader = get(), recognizer = get(), photos = get(), recorder = get(), trigger = get())
+        }
+    }
+}
+
 private val featuresModule = module {
     viewModelOf(::CatalogViewModel)
     viewModel { CardSearchViewModel(search = get(), debounce = 250.milliseconds) }
@@ -205,4 +236,26 @@ private val featuresModule = module {
     viewModel { (oracleId: String, contextContainerId: String?) ->
         CardViewModel(OracleId(oracleId), contextContainerId?.let(::ContainerId), get(), get(), get(), get(), get(), get(), get(), get())
     }
+    // Each scan screen gets its own scan-session scope, closed when its ViewModel is cleared.
+    viewModel { (targetId: String, intent: String) ->
+        val session = getKoin().createScope(scopeId = get<IdGenerator>().next(), qualifier = Qualifiers.ScanSession)
+        try {
+            ScanViewModel(
+                targetId = ContainerId(targetId),
+                intent = ScanIntent.valueOf(intent),
+                startScanSession = get(),
+                capture = session.get(),
+                ledger = get(),
+                catalog = get(),
+                search = get(),
+                localizedPrintings = get(),
+                resolveLocalizedPrintings = get(),
+                sessionScope = AutoCloseable { session.close() },
+            )
+        } catch (e: Exception) {
+            // No ViewModel, so nothing would ever close the scope.
+            session.close()
+            throw e
+        }
+    }
 }
```

- [ ] **Step 5: Give the activity the camera**

Create `androidApp/src/main/kotlin/dev/edulpn/cardscanner/ActivityCameraHost.kt`:

```kotlin
package dev.edulpn.cardscanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.core.content.ContextCompat
import dev.edulpn.cardscanner.features.scan.CameraHost
import dev.edulpn.cardscanner.platform.camera.CameraViewfinder
import dev.edulpn.cardscanner.platform.camera.CameraXCamera
import org.koin.android.ext.android.inject

/** The camera permission and the viewfinder over CameraX. Create it as a field of the activity, like the file picker. */
class ActivityCameraHost(private val activity: ComponentActivity) : CameraHost {
    private val camera: CameraXCamera by activity.inject()
    private var pending: ((Boolean) -> Unit)? = null

    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.invoke(granted)
        pending = null
    }

    override fun hasCameraAccess(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    override fun requestCameraAccess(onResult: (Boolean) -> Unit) {
        if (hasCameraAccess()) {
            onResult(true)
            return
        }
        pending = onResult
        permission.launch(Manifest.permission.CAMERA)
    }

    override fun openAppSettings() {
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }

    override fun isKeyRepeat(event: KeyEvent): Boolean = event.nativeKeyEvent.repeatCount > 0

    @Composable
    override fun Viewfinder(modifier: Modifier) = CameraViewfinder(camera, modifier)
}
```

```diff
diff --git a/androidApp/build.gradle.kts b/androidApp/build.gradle.kts
--- a/androidApp/build.gradle.kts
+++ b/androidApp/build.gradle.kts
@@ -27,6 +27,7 @@ android {
 dependencies {
     implementation(projects.shared.app)
     implementation(projects.shared.features)
+    implementation(projects.shared.platform)
     implementation(libs.androidx.activity.compose)
     implementation(libs.koin.android)
     // The manifest switches off WorkManager's own startup entry, which lint checks against this module's classpath.
diff --git a/androidApp/src/main/AndroidManifest.xml b/androidApp/src/main/AndroidManifest.xml
--- a/androidApp/src/main/AndroidManifest.xml
+++ b/androidApp/src/main/AndroidManifest.xml
@@ -4,6 +4,9 @@
 
     <uses-permission android:name="android.permission.INTERNET" />
     <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
+    <uses-permission android:name="android.permission.CAMERA" />
+    <!-- Not required: on a device without a camera the collection screens still work. -->
+    <uses-feature android:name="android.hardware.camera.any" android:required="false" />
 
     <!-- Android's own backup carries collection.db and nothing else; see the two rules files. -->
     <application
diff --git a/androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt b/androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt
--- a/androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt
+++ b/androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt
@@ -13,7 +13,8 @@ class CardScannerApplication : Application() {
         super.onCreate()
         startKoin {
             androidContext(this@CardScannerApplication)
-            modules(appModules(AppConfig(appVersion = BuildConfig.VERSION_NAME, manifestUrl = MANIFEST_URL)) + androidPlatformModule)
+            val config = AppConfig(appVersion = BuildConfig.VERSION_NAME, manifestUrl = MANIFEST_URL, recordCaptures = BuildConfig.DEBUG)
+            modules(appModules(config) + androidPlatformModule)
             startBackgroundWork()
         }
     }
diff --git a/androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt b/androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt
--- a/androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt
+++ b/androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt
@@ -9,10 +9,11 @@ import dev.edulpn.cardscanner.features.App
 class MainActivity : ComponentActivity() {
     // A field, not a local: the pickers must be registered before the activity starts.
     private val filePicker = ActivityFilePicker(this)
+    private val cameraHost = ActivityCameraHost(this)
 
     override fun onCreate(savedInstanceState: Bundle?) {
         super.onCreate(savedInstanceState)
         enableEdgeToEdge()
-        setContent { App(filePicker) }
+        setContent { App(filePicker, cameraHost) }
     }
 }
```

- [ ] **Step 6: Build and run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL: 648 JVM tests, 471 iOS simulator tests, `KoinModulesVerificationTest` and lint.

- [ ] **Step 7: Commit**

```bash
git add shared/features shared/app androidApp
git commit -m "Wire scanning into the app: entry points, the scan-session scope, the Android host"
```

- [ ] **Step 8: Bring the backlog up to date**

The prototype doesn't touch `docs/`, so this step is done by hand whether the code was retyped or cherry-picked. In `docs/hardening-backlog.md`:
- delete the entries this plan closes and reword the ones it narrows, as the **Backlog** section at the end of this plan lists them;
- check that every `[M2b Task N]` finding the reviews left unfixed is there.

```bash
git add docs/hardening-backlog.md
git commit -m "Close the backlog entries M2b settles"
```

---

### Task 12: Hardware flows (orchestrator, after Wave F merges, with the owner at the stand)

Nothing below can be checked by a test or on the emulator: its camera can't show a card. Use the owner's Pixel 10 Pro (`-s <serial>` on every `adb` call; the owner gives the serial) and never the work emulator or the work device. The phone already holds the build this plan was prototyped with, its catalog and some test cards in Unsorted; `adb install -r` keeps them.

**Ask the owner for:** the phone connected over adb and seated in the stand under the usual light; about ten sleeved cards with a known printing each, among them one from 2020 or later, one from 2015–2019, one from before 2015, a split card, a foil, a creature from a Universes Beyond set (The Lord of the Rings, Doctor Who, Fallout: its licensor line), a saga, a planeswalker, and if they have them a non-English card, an adventure card and a double-faced card; a deck to stack under a card; about 30 minutes.

**The phone's collection is test data.** So far it holds only the test scans of this plan's prototype, and these flows add more, a folder and a deck included. Ask the owner whether that is still so; if they have started their real collection in this build, export a backup first (Settings → Backup) and undo what the flows added.

**Driving the phone.** `adb shell input tap` presses buttons (find them with `adb exec-out uiautomator dump /dev/tty`). The scan screen keeps the display on; the other screens don't, and only the owner can unlock the phone. The debug build writes each capture to `/sdcard/Android/data/dev.edulpn.cardscanner/files/captures/` as `capture-<time>.jpg` and `.json`: pull the JSON to see what was read. The pictures show card art: look at them locally, never commit or upload them.

1. **First run of the permission.** Clear the log first, so flow 13 counts only this run: `adb logcat -c`. Then `adb shell pm revoke dev.edulpn.cardscanner android.permission.CAMERA`, open the app and tap **Scan** on the collection home. Android asks for the camera. Refuse: the screen says "Card Scanner needs the camera to scan cards." with "Allow camera" and "Open settings", and the shutter is disabled. Tap "Allow camera" and allow: the viewfinder appears with its guide.
2. **A scan into Unsorted.** With a 2020+ card on the tray floor, tap **Scan**. Within about two seconds the tray shows the card with its image, set code and number, and "Added". The capture's JSON has `"autoAccept": true` and the card's real set and number. The card is in Unsorted on the collection home. Then make a folder and open it. The owner double-taps **Scan** (two `adb` taps are too far apart to be one): one scan screen opens, and one **Done** goes back to the folder. Scan a card and tap **Done** while the button still says "Scanning…": the screen leaves only once the card is in the tray, and the card is in the folder. Then the owner taps **Done** and **Scan** again at once, before the screen has finished changing: the new scan screen's camera comes up.
3. **The ten cards.** Scan each. For each, note the set and number the JSON gives, whether it was accepted, whether the card is foil and whether the JSON's set line has a `*` (the foil star; this is the evidence the backlog's "Finish is never read off the card" asks for), and compare with the card in hand. Expected: **no card is accepted as a printing it isn't.** A card that goes to review must have its real printing among "Which printing is it?" or reachable by search. Record every card whose capture isn't already among the fixtures as a new `RecordedCapture` (Task 4's format, lines to three decimals) and run `:shared:recognition:jvmTest`; if `nothingRecordedIsAcceptedAsTheWrongPrinting` fails, stop and fix the rule before going on.
4. **Upside down, and nothing to read.** Turn one card half round and scan it: same result, and the JSON says `"upsideDown": true`. Scan a card lying face down: the tray shows "Unknown card" with the photo of its back, and "Needs review"; its sheet finds the card by search.
5. **The review sheet.** Open a card that needs review (the pre-2015 card usually does): beside the guessed printing's image is the photo that was taken. Pick its printing: the tray says "Added". Open an added card, use "Wrong card?" to search another name and pick it: the tray shows the new card, and Unsorted holds it instead of the old one. Open "More options", set the condition and a note, save, and check them on the card's detail screen later.
6. **Undo, and what leaving does.** "Undo last…" → "Last 1": the newest card leaves the tray and Unsorted. Scan a card that needs review and tap **Done**: the screen asks before leaving; "Leave" goes back, and `adb shell run-as dev.edulpn.cardscanner ls cache/scan-photos` lists nothing. In the next session a card that needs review shows its own photo, not one from the session before. No Undo snackbar appeared at any point while scanning; back on the home, a change made there shows one again.
7. **The volume keys and the pinch.** On the scan screen each volume key takes a capture and the volume doesn't change (`adb shell input keyevent KEYCODE_VOLUME_DOWN` works too). A long press is one card: `adb shell input keyevent --longpress KEYCODE_VOLUME_DOWN`, and the owner holding a key for three seconds, each add one card to the tray. Both keys pressed together add one card. Press Home, reopen the app and press a volume key: it scans. Turn the phone on its side and back: the tray keeps its cards and the camera comes back. The owner pinches out and in on the viewfinder: the picture zooms, below 1× included.
8. **A deck, both intents.** Make a deck, add a missing entry for one of the cards in hand (Add cards → the card → "Add to deck list"), then deck → **Scan** → "New cards": scanning that card fills the entry; scanning another raises "Not on this deck's list" once, and the answer holds for the next such card. Leave, then deck → **Scan** → "Already logged" with a card that is in Unsorted: the tray says "Moved" and Unsorted no longer holds it; a card the app has no copy of says "Added as new". While "Not on this deck's list" is open, check the held key: scan one more off-list card by holding a volume key down from the press through tapping the answer. That card is added once: this is the case the Android host's `repeatCount` is there for, and no JVM test can show it.
9. **By hand.** The owner takes the phone out of the stand and holds it about a hand's width above a card on the desk, the card roughly in the guide. Scan three cards this way. Expected: the same results as in the stand.
10. **A full tray.** Stack the deck under a card until the tray is full and scan the top card at 1×, then pinched out until the whole card is in the picture. Note what each gives: this is M2c's starting point, not a pass or fail for M2b, except that nothing may be accepted wrongly.
11. **The camera lets go.** With the scan screen open, press Home: `adb shell dumpsys media.camera | grep -c "Device 0 is open"` goes to 0 within a few seconds (or the dump lists no client for this app). Reopen the app: the viewfinder comes back at the zoom it had. Then open the system camera app over the scan screen and come back, and note what the scan screen shows: a camera taken by another app reports through CameraX's camera state, which the app doesn't watch yet (backlog), so this is recorded, not required. While scanning twenty cards in a row, `adb shell dumpsys meminfo dev.edulpn.cardscanner | grep "TOTAL PSS"` after the first and the last: note both (a capture holds several full-size bitmaps for a moment; backlog).
12. **A non-English card,** if the owner has one: the tray shows its printed name and image a second or two after the scan (with the phone online), and card detail shows "…: ‹printed name›" for that copy. Without such a card, say so in the report.
13. **No crash anywhere:** `adb logcat -d | grep -A2 "FATAL EXCEPTION" | grep -c "dev.edulpn.cardscanner"` is 0 at the end.

Fix anything that fails before the PR. Then push `m2b/camera-scan-screens` and open the PR (Execution → Stops for the owner).

---

## Done when

- Every task is merged into `m2b/camera-scan-screens`, and `./gradlew check :androidApp:assembleDebug` passes. That includes the Koin verification and lint.
- Task 12's flows work on the owner's phone, or the report says which one couldn't be run and why.
- In code, with tests:
  - what ML Kit returned for the owner's cards resolves to the right printing or to review, and never to a wrong printing without asking;
  - a card's text is found wherever the card lies in the picture, either way up, and a split card's names are read;
  - a capture that fails anywhere leaves the shutter working and loses no card;
  - the scan screen relays the tray: scan, review, wrong card, finish, more options, undo, the off-list question, and leaving with cards waiting.
- On the phone: a card is scanned into Unsorted, a folder and a deck, under both intents, in the stand and by hand, with the shutter and with the volume keys.
- The PR's CI is green and the PR is merged. `docs/hardening-backlog.md` lists every review finding left unfixed.
- The final report lists every deviation from the plan's code and anything left unverified.

M2 itself (spec §12: "scanning into a deck and into Unsorted works end to end; the §5.9 latency target is met") is done when M2c is.

## Spec coverage (M2b's part of §12 M2)

| Spec | Where |
|---|---|
| §4.1 `CameraSource` over CameraX, `TextReader` over ML Kit with the bundled Latin model | Tasks 6, 7 |
| §4.2 screens on the domain only; one `StateFlow<ViewState<T>>`; routes carry ids | Tasks 5, 8, 11 |
| §4.3 a scan-session scope; navigation arguments as Koin parameters; `verify()` | Task 11 |
| §4.4 `:shared:platform` | Task 6 |
| §5.1 which end is up, from the card's bottom lines; both ways tried only when none was read | Task 3 |
| §5.2 template regions; layout variants found by trying each template | Task 3 |
| §5.3 manual capture: the shutter button and either volume key, from any state | Tasks 6, 9 |
| §5.4 one autofocus per capture; a clue that can't be read is simply missing | Tasks 3, 7 |
| §5.5 name and collector clues from the text reader | Tasks 1, 3 |
| §5.6 the resolver, tested against committed clue fixtures | Tasks 2, 4 |
| §5.7 language from the collector line; the localized printing fetched and shown | Tasks 8, 10 |
| §5.8 the tray strip, the printing picker, the finish chip, wrong card, more options, commit on resolve, undo and "undo last N", the session inbox | Tasks 8, 9 |
| §6.4 a target and an intent for every session; the tray says what happened | Tasks 8, 9, 11 |
| §6.5 cards off the list asked about once per session | Tasks 8, 9 |
| §7.9 the photo kept per tray item for the session | Tasks 6, 7, 11 |
| §11.1 scanning never blocks; a camera failure is recoverable | Tasks 6, 8, 9 |
| §11.2 fixtures from the owner's cards, photos not committed; a UI test for scan → tray → commit and for wrong-card correction | Tasks 4, 9 |

**Left for M2c** (see **Scope**): §5.1 stand calibration and the outline, §5.3 the live trigger and capture feedback, §5.4 the burst and glare scoring per region, §5.9.

**Where this plan departs from the spec.** The spec is updated in this plan's own PR where the departure is a decision (§4.3, §4.4, §5.1, §5.2, §5.4, §5.6, §15); the rest is in the backlog under "Spec and code alignment":
- §5.2 "trying each template and keeping the one whose regions give the most confident clues": done, but on the lines of one whole-picture pass of the text reader, with regions measured inside the text's extent until M2c supplies the flattened card.
- §5.6: "the only printing that fits" is now "the card was printed once", and a set without its number confirms nothing.
- §5.8 "a set icon": the set code in letters, until set icons are cached (§7.3 step 6 isn't built yet).
- §7.9 "unless the copy is flagged and the user chooses to keep the photo": nothing keeps a photo after the session. Until then every photo is kept, and a card that waits for review shows its own.

## Backlog

**Entries this plan closes.** Task 11 Step 8 deletes them from `docs/hardening-backlog.md` once the code that closes them is on the branch:
- "A set code read without its number picks a printing on its own." `[M2a plan review]` `[M2a PR review]` → Tasks 1, 2.
- "A short name one letter from another card's is accepted on the name alone." `[M2a Task 7]` → Task 2.
- "Cards from before 2014 print their collector number at the bottom centre." `[M2a plan]` → Tasks 1, 3.
- "A localized printing isn't fetched right after a scan." `[M2a plan]` → Task 8.
- "The app-wide Undo snackbar fires for every committed batch." `[M2a plan]` → Task 11.
- "The recognition classes aren't in Koin yet." `[M2a plan]` → Tasks 4, 11.

**Entries this plan narrows.** Task 11 Step 8 rewords them:
- "The collector-line parser still misreads some lines": the glued rarity (`C0100`) and the copyright year are fixed; `100/269R`, a glued set misread (`D0MEN`) and the unchecked confidence remain.
- "Mana costs after a name aren't dropped": a cost with a digit in it is; one read as letters only (`UUU`) still isn't.
- "Clue fixtures and trigger sequences are written by hand": the fixtures are recorded now; the trigger's sequences are M2c's.
- "Needs-review items don't survive the app being killed": the screen now asks before leaving with cards waiting; a killed app still loses them.
- "The resolver's weights, the trigger's thresholds and the glare limits are untuned defaults": the weights were checked against fourteen recordings and kept; the rest is M2c's.
- "Burst voting can drop the number or the whole reading": now marked for M2c, which brings the bursts.

**Gaps this plan knows it leaves.** They are in `docs/hardening-backlog.md`, tagged `[M2b plan]`, from the same PR as this plan:
- In the owner's stand the main lens isn't over the tray's middle, and a full tray puts the card partly outside the picture at 1×. M2b reads the card where it is and lets the user pinch out; choosing the lens and the zoom is M2c's calibration.
- Finish is never read off the card, though a foil's star came back as `*` for two of the three foils recorded and for none of the six non-foils. Task 12 notes star or dot for every card, so the hint can be switched on with numbers behind it.
- A second card's text in the cut-out is caught only by what it adds that one card can't show. A neighbour whose visible text fits inside what one card looks like can still get a wrong printing accepted, by hand over other cards. M2b's promise is for one card in the picture; M2c's outline closes the rest.
- The fixtures have no non-English, adventure or double-faced card.
- Cards from The List print the original set and number, so a modern-frame List card is still accepted as the original printing without asking (the `[M2a plan review]` entry on List, Mystery Booster and stamped cards); an old-frame List card and a stamped promo whose line names no real set go to review.
- A basic land's printings can't be told apart by text: every basic land without a readable set and number needs review until M3.
- `CardRecognizer` and the card search each build their own name index.
- The Android camera, text reader, photo store and recorder have no automated test.
- A scan during a sync fetches localized printings with the same call the sync uses, outside the sync's lock, so both can ask Scryfall for the same card.
- "More options" saves a price in US dollars whatever currency it had.
- `BackHandler` is deprecated in Compose Multiplatform 1.12.
- The tray shows the set code where §5.8 asks for a set icon.
- The scan screen isn't reachable from card search or from the catalog gate; it needs a catalog.
