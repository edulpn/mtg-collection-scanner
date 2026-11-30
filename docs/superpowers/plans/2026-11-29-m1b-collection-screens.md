# M1b Collection Screens Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** The screens that make the collection usable by hand: the collection home, folders, decks, card detail with "add copy", the move sheet, Return, Fill missing and Dismantle, the Undo snackbar, History, and the list of cards that need attention.

**Architecture:**
- **Screens:** each screen is a Compose `…Screen` plus a `…ViewModel` in `:shared:features`. A ViewModel exposes exactly one `StateFlow<ViewState<T>>`, and its actions call the M1a use cases. It never writes the collection any other way.
- **Reads:** ViewModels watch `CollectionLedger.state`, so every committed batch (an undo included) redraws every open screen. Names and images come from the catalog through `CardLookup`, which resolves printings in bulk.
- **Undo:** the ledger publishes every committed batch on `CollectionLedger.committed`. One app-level `UndoViewModel` turns each into a snackbar with Undo.
- **Navigation:** type-safe routes that carry ids as strings. Each screen task adds a `NavGraphBuilder` extension for its destinations, and the last task wires them all into `App.kt` and Koin.

**Tech stack:** unchanged from M1a (Kotlin 2.4.21, Compose Multiplatform 1.12.2, Material 3 1.9.0, JetBrains Navigation 2.10.0, Lifecycle 2.11.0, Koin 4.2.2, Coil 3.6.3). New for tests only: `org.jetbrains.compose.ui:ui-test` 1.12.2 and the Compose desktop runtime for JVM UI tests.

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §6.5 refer to it.

**Scope:** the rest of spec §12 M1 is split into two plans. Each one produces working, tested software on its own.
- **M1b (this plan):** the collection screens and the reads behind them.
- **M1c (next plan):**
  - Backup and restore (§9).
  - WorkManager scheduling of catalog refresh, Scryfall migrations and daily backup (§7.3, §7.4), with the fix for the migration checkpoint that never advances when a merge target never reaches the catalog.
  - A recovery path when `collection.db` fails its invariants on load.

## Global constraints

- **Package and modules.** Package root `dev.edulpn.cardscanner`. New domain code lives in `dev.edulpn.cardscanner.domain.collection`. New screens live in `dev.edulpn.cardscanner.features.<screen>` (`collection`, `deck`, `card`, `changes`, `attention`), shared UI in `dev.edulpn.cardscanner.features.ui`.
- **Targets and tests.** Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`. Unit tests run with `jvmTest`. Build with JDK 21 (`export JAVA_HOME=$(/usr/libexec/java_home -v 21)`), bytecode target 17.
- **Framework-free modules.** `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines (§4.2).
- **ViewModels (§4.2).** Each exposes exactly one `StateFlow<ViewState<T>>`, where `ViewState` is `Loading | Loaded | Empty | Error`. `Empty` is its own case, never `Loaded` of an empty list. One-off messages (an action that failed, nothing to return) travel inside the loaded value as a `message: String?` that the screen shows once and then clears with `messageShown()`.
- **Koin (§4.3).** Referenced only in `:shared:app`, `:androidApp` and screen entry points (`koinViewModel()` calls in navigation destinations). Every class takes its dependencies as constructor parameters, with no `get()` or `inject()` inside classes. Navigation arguments reach ViewModels as Koin parameters (`parametersOf`).
- **Navigation (§4.2).** Routes are `@Serializable` and carry ids as `String`, never models.
- **Writes.** Screens change the collection only through the M1a use cases (`AddCopies`, `EditCopy`, `RemoveCopies`, `MoveCopies`, `ReturnToOrigin`, `FillMissingSlots`, `DismantleDeck`, `ManageContainers`, `ManageSlots`) or `CollectionLedger.undo`. Each user action is one call, so it is one batch with one Undo (§6.6).
- **Finishes.** A finish picker offers only the selected printing's `finishes` (§6.2). The domain still checks it.
- **Images (§7.9).** Full card images are shown uncropped and undistorted (`ContentScale.Fit`, card aspect ratio 63:88). No `art_crop` in M1b.
- **Rule warnings never block (§6.3).** Deck warnings are shown, never enforced.
- **Copy.** Sentence case for every label and title. Buttons say what they do ("Move", "Return", "Fill missing", "Dismantle"). Errors say what happened and what to do.
- **Commits.** Authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- **Branch.** Work happens on branch `m1b/collection-screens`, created from `main`. Never commit to `main`.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Card lookup and collection views | — | `domain/catalog/CatalogPorts.kt`, `domain/collection/` (`CardLookup`, `CollectionViews`, `CopiesNeedingAttention`), `data/catalog/` (`Catalog.sq`, `SqlCatalogStore`), `testing/Fakes.kt` |
| 2 App shell pieces | — | `domain/collection/CollectionLedger.kt`, `features/Routes.kt`, `features/ui/` (`MoveSheet`, `Dialogs`, `ScreenMessage`), `features/changes/` (`UndoViewModel`, `HistoryViewModel`, `HistoryScreen`) |
| 3 Collection and folder screen | 1, 2 | `features/collection/` |
| 4 Card detail | 1, 2 | `features/card/` |
| 5 Deck screen and Fill missing | 1, 2 | `features/deck/` |
| 6 Search to card, needs attention | 1, 2 | `features/search/CardSearchScreen.kt`, `features/attention/` |
| 7 Wiring | 3, 4, 5, 6 | `features/App.kt`, `app/AppModules.kt`, `androidApp` Koin test |
| 8 UI tests | 3, 5 | `features/build.gradle.kts`, `gradle/libs.versions.toml`, `features/src/jvmTest/…/ui/` |

Two of these dependencies aren't obvious:
- Task 6 changes `CardSearchScreen`'s parameters only by adding ones with defaults, so `App.kt` keeps compiling until Task 7 rewires it.
- Task 8 drives the real screens and ViewModels over an in-memory store, so it needs Tasks 3 and 5 but not the wiring.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Tasks 1, 2.
2. **Wave B:** Tasks 3, 4, 5, 6.
3. **Wave C:** Tasks 7, 8.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m1b/collection-screens`. Copy `local.properties` (`sdk.dir=/Users/edulpn/Library/Android/sdk`) into each worktree. Scratch files go in a per-task directory, never a shared one.
- **Implementers run on a smaller model** (`model: "sonnet"`): the plan is the code. Reviewers stay on the main model.
- **The implementing agent follows the task's steps exactly, test first.**
  - It writes the failing test, sees it fail for the stated reason, implements, then sees it pass.
  - If plan code doesn't compile as written (a library API differs), it makes the smallest fix and says so in the commit message, under "Deviations from the plan:".
  - It never weakens or deletes a test.
- **Opt-ins.** Adding `@OptIn(ExperimentalTime::class)`, `@OptIn(ExperimentalMaterial3Api::class)`, `@OptIn(ExperimentalTestApi::class)` or `@OptIn(ExperimentalCoroutinesApi::class)` wherever the compiler asks is an allowed minimal fix.
- **Test counts.** In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **Review gate before merging.**
  - A separate reviewer agent reads the task's diff against this plan and the spec sections it cites.
  - It reports every finding as blocking or minor. Blocking findings go back to the implementer.
  - Minor findings that aren't fixed are written up in `docs/hardening-backlog.md` before the task is marked complete.
- **Merging.**
  - Each passed task is merged into `m1b/collection-screens` with `git merge --no-ff`.
  - Then `./gradlew jvmTest` runs on the merged tip before the next wave.
  - The orchestrator resolves conflicts on the branch. Only `testing/` files, `features/Routes.kt` and `docs/hardening-backlog.md` are likely to conflict.
- **Commits** stay authored as edulpn, with no trailers. Worktrees are removed after their task is merged.

### Stops for the owner

- **The end:**
  1. Run the manual flows on the emulator (Task 7, Step 6) and fix what they find.
  2. Push `m1b/collection-screens` and open the PR.
  3. A reviewer agent reviews the PR; fix its findings.
  4. Once CI is green, merge without asking (standing rule). Use a local `git merge --no-ff` pushed to `main`, rather than `gh pr merge`, unless the owner has made their email private on GitHub. GitHub's merge would author the merge commit with the owner's real email.

### Usage pacing

Check the 5-hour plan limit before dispatching each wave. Going past 90% is fine, but no agent may still be running when the limit is reached: start a wave only if its estimated cost leaves headroom. Otherwise wait for running agents, update the local `HANDOVER.md`, and resume after the reset.

### Done when

The **Done when** list at the end of this plan is met. The final report lists every deviation from the plan's code, anything left unverified, and the backlog entries added.

---

## File map

```
shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/
    catalog/CatalogPorts.kt          + CatalogStore.printings(ids)                          (Task 1)
    collection/CardLookup.kt         CardInfo, CardLookup                                   (Task 1)
    collection/CollectionViews.kt    CardGroup, SlotRow, DeckZone, CollectionViews          (Task 1)
    collection/CopiesNeedingAttention.kt                                                    (Task 1)
    collection/CollectionLedger.kt   + committed flow, "Redo:" labels                       (Task 2)
shared/data/src/commonMain/
    sqldelight/.../catalog/db/Catalog.sq   + printingsByIds                                 (Task 1)
    kotlin/.../data/catalog/SqlCatalogStore.kt + printings(ids)                             (Task 1)
shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/
    Fakes.kt                         + FakeCatalogStore.printings(ids)                      (Task 1)
shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/
    Routes.kt                        all M1b routes, SearchRoute with a context (Task 2)
    App.kt                           app shell, snackbar host, nav graph                   (Task 7)
    ui/MoveSheet.kt                  MoveTarget, moveTargets(), MoveSheet                   (Task 2)
    ui/Dialogs.kt                    TextInputDialog, ConfirmDialog, NewDeckDialog          (Task 2)
    ui/ScreenMessage.kt              LocalSnackbars, ScreenMessage                          (Task 2)
    ui/CollectionComponents.kt       CardImage, SectionHeader, ChoicePicker                 (Task 2)
    changes/UndoViewModel.kt, HistoryViewModel.kt, HistoryScreen.kt, ChangesDestinations.kt (Task 2)
    collection/ContainerViewModel.kt, ContainerScreen.kt, CollectionDestinations.kt         (Task 3)
    card/CardViewModel.kt, CardScreen.kt, CardDestinations.kt                               (Task 4)
    deck/DeckViewModel.kt, DeckScreen.kt, FillMissingViewModel.kt, FillMissingScreen.kt,
         DeckComponents.kt, DeckWarningText.kt, DeckDestinations.kt                         (Task 5)
    search/CardSearchScreen.kt       + onOpenCard, onBack                                   (Task 6)
    attention/NeedsAttentionViewModel.kt, NeedsAttentionScreen.kt, AttentionDestinations.kt (Task 6)
shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/
    changes/, collection/, card/, deck/, attention/   ViewModel tests                       (Tasks 2–6)
    ui/MoveAndReturnUiTest.kt, ui/DeckFillAndDismantleUiTest.kt, ui/TestHost.kt        (Task 8)
shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt   + view models, lookups (Task 7)
androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt  + extra types (Task 7)
```

---

### Task 1: Card lookup and collection views

Screens show names, sets and images, but a `Copy` carries only ids. This task adds a bulk catalog lookup, the read models lists are drawn from, the list of copies that need attention, and a test kit that the screen tasks share.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt`
- Modify: `shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CardLookup.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionViews.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopiesNeedingAttention.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CardLookupTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionViewsTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CopiesNeedingAttentionTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt` (add one test)

**Interfaces:**
- Consumes (M0/M1a): `CatalogStore`, `Printing`, `PrintingId`, `OracleId`, `CollectionState` (`copiesIn`, `slotsOf`, `deck`), `Copy`, `DeckSlot`, `Zone`, `Format.of(FormatId).zones`, `Format.commanderCount`, `CollectionLedger.current()`, and the testing fixtures `aPrinting`, `aCopy`, `aDeck`, `aSlot`, `aCatalogMeta`, `FakeCatalogStore`, `InMemoryCollectionStore`, `FakeClock`, `SequentialIds`.
- Produces:
  - `CatalogStore.printings(ids: Collection<PrintingId>): Map<PrintingId, Printing>`: the ids the catalog has; unknown ids are absent.
  - `data class CardInfo(printings: Map<PrintingId, Printing>, newestByOracle: Map<OracleId, Printing>)` with `printingOf(copy: Copy): Printing?`, `printingFor(slot: DeckSlot, filler: Copy?): Printing?` and `CardInfo.EMPTY`.
  - `class CardLookup(catalog: CatalogStore)` with `suspend fun lookUp(copies: Collection<Copy>, slots: Collection<DeckSlot> = emptyList()): CardInfo`.
  - `const val UNKNOWN_CARD = "Unknown card"`.
  - `data class CardGroup(oracleId: OracleId, printing: Printing?, copies: List<Copy>)` with `count: Int` and `name: String`.
  - `data class SlotRow(slot: DeckSlot, copy: Copy?, printing: Printing?)` with `name: String` and `isMissing: Boolean`.
  - `data class DeckZone(zone: Zone, rows: List<SlotRow>)` with `missing: Int`.
  - `object CollectionViews` with `groupByCard(copies: Collection<Copy>, info: CardInfo): List<CardGroup>` and `deckZones(state: CollectionState, deckId: ContainerId, info: CardInfo): List<DeckZone>`.
  - `class CopiesNeedingAttention(ledger: CollectionLedger, catalog: CatalogStore)` with `suspend operator fun invoke(): List<Copy>`.
  - `class TestCollection(printings: List<Printing> = emptyList())` in `:shared:testing`, with public `clock`, `ids`, `store`, `ledger`, `catalog`, `lookup`, `needsAttention`, `addCopies`, `editCopy`, `removeCopies`, `moveCopies`, `returnToOrigin`, `dismantle`, `fillMissing`, `containers`, `slots`, `checkDeck`, plus `suspend fun seed(vararg events: CollectionEvent)` and `suspend fun state(): CollectionState`.

**Rules these encode:**
- **Lookups are bulk.** A screen resolves every printing it shows in one call. SQLite on API 30 allows 999 bound variables, so the store queries in chunks of 500.
- **What a group shows.** A container's copies are grouped by card. A group shows the printing most of its copies are, breaking ties by printing id. Groups sort by name, and cards the catalog doesn't know sort last as "Unknown card".
- **What a deck entry shows.** Its copy's printing; otherwise its preferred printing; otherwise the card's newest printing.
- **Which zones a deck lists.** Main always, and the commander zone in formats with commanders. Every other zone appears only when it holds entries. Zones follow the format's order; a zone the format doesn't use but that holds entries comes last.
- **Needs attention.** A copy needs attention when an installed catalog doesn't have its printing (Scryfall deleted it, or merged it into a card the catalog filters out). With no catalog installed, nothing does.

- [ ] **Step 1: Create the branch**

```bash
git switch main && git pull --ff-only && git switch -c m1b/collection-screens
```

(The orchestrator does this once before Wave A; a task agent skips it.)

- [ ] **Step 2: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CardLookupTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardLookupTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val newerSol = aPrinting(2, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01")
    private val bolt = aPrinting(3, name = "Lightning Bolt")
    private val lookup = CardLookup(FakeCatalogStore(printings = listOf(sol, newerSol, bolt)))
    private val deck = aDeck(1)

    @Test
    fun resolvesCopiesAndPreferredPrintingsInBulk() = runTest {
        val copy = aCopy(1, printing = sol)
        val slot = aSlot(1, deck.id, bolt.oracleId, preferred = bolt.id)

        val info = lookup.lookUp(listOf(copy), listOf(slot))

        assertEquals(sol, info.printingOf(copy))
        assertEquals(bolt, info.printingFor(slot, filler = null))
    }

    @Test
    fun aMissingEntryWithNoPreferenceShowsTheNewestPrinting() = runTest {
        val slot = aSlot(1, deck.id, sol.oracleId)

        assertEquals(newerSol, lookup.lookUp(emptyList(), listOf(slot)).printingFor(slot, filler = null))
    }

    @Test
    fun aFilledEntryShowsItsCopysPrinting() = runTest {
        val copy = aCopy(1, printing = sol, containerId = deck.id)
        val slot = aSlot(1, deck.id, sol.oracleId, preferred = newerSol.id, copyId = copy.id)

        val info = lookup.lookUp(listOf(copy), listOf(slot))

        assertEquals(sol, info.printingFor(slot, copy))
        assertEquals(emptyMap(), info.newestByOracle)
    }

    @Test
    fun printingsTheCatalogLacksResolveToNull() = runTest {
        val copy = aCopy(9) // aPrinting(9) isn't in the catalog

        assertNull(lookup.lookUp(listOf(copy)).printingOf(copy))
    }

    @Test
    fun nothingToLookUpIsEmpty() = runTest {
        assertEquals(CardInfo.EMPTY, lookup.lookUp(emptyList()))
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionViewsTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CollectionViewsTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val otherSol = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(3, name = "lightning Bolt")
    private val info = CardInfo(listOf(sol, otherSol, bolt).associateBy { it.id }, emptyMap())

    @Test
    fun copiesGroupByCardSortedByNameShowingTheMostCommonPrinting() {
        val copies = listOf(aCopy(1, printing = sol), aCopy(2, printing = otherSol), aCopy(3, printing = otherSol), aCopy(4, printing = bolt))

        val groups = CollectionViews.groupByCard(copies, info)

        assertEquals(listOf("lightning Bolt", "Sol Ring"), groups.map { it.name })
        assertEquals(otherSol, groups[1].printing)
        assertEquals(3, groups[1].count)
        assertEquals(listOf(CopyId("copy-1"), CopyId("copy-2"), CopyId("copy-3")), groups[1].copies.map { it.id })
    }

    @Test
    fun cardsTheCatalogDoesNotKnowSortLast() {
        val groups = CollectionViews.groupByCard(listOf(aCopy(9), aCopy(4, printing = bolt)), info)

        assertEquals(listOf("lightning Bolt", UNKNOWN_CARD), groups.map { it.name })
        assertNull(groups[1].printing)
    }

    @Test
    fun aCommanderDeckListsItsCommanderAndMainZonesWithMissingEntries() {
        val deck = aDeck(1, format = FormatId.COMMANDER)
        val commander = aCopy(1, printing = sol, containerId = deck.id, origin = ContainerId.UNSORTED)
        val state = CollectionState.EMPTY.applyAll(
            listOf(
                ContainerCreated(deck),
                SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.COMMANDER)),
                CopyAdded(commander),
                SlotFilled(SlotId("slot-1"), commander.id),
                SlotAdded(aSlot(2, deck.id, bolt.oracleId, preferred = bolt.id)),
            ),
        )

        val zones = CollectionViews.deckZones(state, deck.id, info)

        assertEquals(listOf(Zone.COMMANDER, Zone.MAIN), zones.map { it.zone })
        assertEquals(listOf("Sol Ring"), zones[0].rows.map { it.name })
        assertEquals(commander, zones[0].rows.single().copy)
        assertEquals(0, zones[0].missing)
        assertEquals(1, zones[1].missing)
        assertEquals(bolt, zones[1].rows.single().printing)
    }

    @Test
    fun aZoneTheFormatDoesNotUseComesLastWhenItHoldsEntries() {
        val deck = aDeck(1, format = FormatId.PAUPER)
        val state = CollectionState.EMPTY.applyAll(
            listOf(ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, sol.oracleId, zone = Zone.COMMANDER))),
        )

        val zones = CollectionViews.deckZones(state, deck.id, info)

        assertEquals(listOf(Zone.MAIN, Zone.COMMANDER), zones.map { it.zone })
        assertEquals(emptyList(), zones[0].rows)
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CopiesNeedingAttentionTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CopiesNeedingAttentionTest {
    private val sol = aPrinting(1, name = "Sol Ring")
    private val app = TestCollection(listOf(sol))

    @Test
    fun copiesOnPrintingsTheCatalogLacksNeedAttention() = runTest {
        app.seed(CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2))) // aPrinting(2) isn't in the catalog

        assertEquals(listOf(CopyId("copy-2")), app.needsAttention().map { it.id })
    }

    @Test
    fun nothingNeedsAttentionWithoutACatalog() = runTest {
        app.catalog.meta = null
        app.seed(CopyAdded(aCopy(2)))

        assertEquals(emptyList(), app.needsAttention())
    }
}
```

Add this test inside `class SqlCatalogStoreTest` in `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt`:

```kotlin
    @Test
    fun looksUpManyPrintingsAtOnce() = runTest {
        val rows = listOf(row(1), row(2), row(3))
        buildCandidate(rows, meta)
        holder.swapIn(files.next)
        // More ids than one query takes, most of them unknown.
        val asked = listOf(rows[0].printing.id, rows[2].printing.id) + (100 until 700).map { aPrinting(it).id }

        assertEquals(
            mapOf(rows[0].printing.id to rows[0].printing, rows[2].printing.id to rows[2].printing),
            store.printings(asked),
        )
        assertEquals(emptyMap(), store.printings(emptyList()))
    }
```

- [ ] **Step 3: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CardLookup`, `CardInfo`, `CollectionViews`, `UNKNOWN_CARD`, `TestCollection` and `printings`.

- [ ] **Step 4: Add the bulk lookup to the catalog port, the store and the fake**

In `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/CatalogPorts.kt`, add to `interface CatalogStore`, after `printing(id)`:

```kotlin
    /** The printings among [ids] that the catalog has. Ids it doesn't have are absent from the map. */
    suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing>
```

In `shared/data/src/commonMain/sqldelight/dev/edulpn/cardscanner/data/catalog/db/Catalog.sq`, add after `printingById`:

```sql
printingsByIds:
SELECT * FROM printing WHERE id IN ?;
```

In `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStore.kt`, add after `printing(id)`:

```kotlin
    override suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing> = withContext(io) {
        if (ids.isEmpty()) return@withContext emptyMap()
        holder.read { db ->
            ids.map { it.value }.distinct().chunked(MAX_IDS_PER_QUERY).flatMap { chunk ->
                db.catalogQueries.printingsByIds(chunk).executeAsList().map { it.toDomain() }
            }.associateBy { it.id }
        }.orEmpty()
    }
```

and at the end of the class:

```kotlin
    private companion object {
        /** SQLite before 3.32 (Android 11 ships 3.28) allows 999 bound variables per statement. */
        const val MAX_IDS_PER_QUERY = 500
    }
```

In `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fakes.kt`, add to `class FakeCatalogStore`, after `printing(id)`:

```kotlin
    override suspend fun printings(ids: Collection<PrintingId>): Map<PrintingId, Printing> =
        printings.filter { it.id in ids }.associateBy { it.id }
```

- [ ] **Step 5: Write the lookup, the views and the attention check**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CardLookup.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Printings resolved for display. A copy or deck entry the catalog doesn't know resolves to null. */
data class CardInfo(
    val printings: Map<PrintingId, Printing>,
    /** The newest printing of each card whose deck entries have no copy and no preferred printing to show. */
    val newestByOracle: Map<OracleId, Printing>,
) {
    fun printingOf(copy: Copy): Printing? = printings[copy.printingId]

    /** What a deck entry shows: its copy's printing, else its preferred printing, else the card's newest printing. */
    fun printingFor(slot: DeckSlot, filler: Copy?): Printing? =
        filler?.let { printings[it.printingId] }
            ?: slot.preferredPrintingId?.let { printings[it] }
            ?: newestByOracle[slot.oracleId]

    companion object {
        val EMPTY = CardInfo(emptyMap(), emptyMap())
    }
}

/** Resolves, in bulk, the printings a screen shows (spec §4.2: a simple read, straight to the catalog). */
class CardLookup(private val catalog: CatalogStore) {
    /** [copies] must include the copies filling [slots], so filled entries show the copy's printing. */
    suspend fun lookUp(copies: Collection<Copy>, slots: Collection<DeckSlot> = emptyList()): CardInfo {
        val wanted = copies.map { it.printingId } + slots.mapNotNull { it.preferredPrintingId }
        val printings = if (wanted.isEmpty()) emptyMap() else catalog.printings(wanted.toSet())
        val fillers = copies.associateBy { it.id }
        val newest = slots
            .filter { slot ->
                val fromCopy = slot.copyId?.let { fillers[it] }?.let { printings[it.printingId] }
                val fromPreference = slot.preferredPrintingId?.let { printings[it] }
                fromCopy == null && fromPreference == null
            }
            .map { it.oracleId }
            .distinct()
            .mapNotNull { oracleId -> catalog.printingsOf(oracleId).firstOrNull()?.let { oracleId to it } }
            .toMap()
        return CardInfo(printings, newest)
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionViews.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** The name shown for a card the catalog doesn't know. */
const val UNKNOWN_CARD = "Unknown card"

/** Every copy of one card in one container, for lists. The count is derived from the copies (spec §6.2). */
data class CardGroup(
    val oracleId: OracleId,
    /** The printing the group shows: the one most of its copies are. Null when the catalog knows none of them. */
    val printing: Printing?,
    val copies: List<Copy>,
) {
    val count: Int get() = copies.size
    val name: String get() = printing?.name ?: UNKNOWN_CARD
}

/** One deck entry for display: the slot, the copy filling it (null when missing), and the printing to show. */
data class SlotRow(val slot: DeckSlot, val copy: Copy?, val printing: Printing?) {
    val name: String get() = printing?.name ?: UNKNOWN_CARD
    val isMissing: Boolean get() = copy == null
}

/** A deck zone's entries, sorted by name. */
data class DeckZone(val zone: Zone, val rows: List<SlotRow>) {
    val missing: Int get() = rows.count { it.isMissing }
}

/** Read models for the collection screens. */
object CollectionViews {
    /** Groups [copies] by card, sorted by name, with cards the catalog doesn't know last. */
    fun groupByCard(copies: Collection<Copy>, info: CardInfo): List<CardGroup> =
        copies.groupBy { it.oracleId }
            .map { (oracleId, group) ->
                val shown = group.groupingBy { it.printingId }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<PrintingId, Int>> { it.value }.thenBy { it.key.value })
                    .firstNotNullOfOrNull { info.printings[it.key] }
                CardGroup(oracleId, shown, group.sortedBy { it.id.value })
            }
            .sortedWith(compareBy<CardGroup>({ it.printing == null }, { it.name.lowercase() }, { it.oracleId.value }))

    /**
     * A deck's entries by zone, in the format's zone order. Main is always listed, and so is the commander zone in
     * formats with commanders. Other zones appear only when they hold entries; one the format doesn't use comes last.
     */
    fun deckZones(state: CollectionState, deckId: ContainerId, info: CardInfo): List<DeckZone> {
        val deck = state.deck(deckId) ?: return emptyList()
        val format = Format.of(deck.format)
        val byZone = state.slotsOf(deckId)
            .map { slot ->
                val copy = slot.copyId?.let { state.copies[it] }
                SlotRow(slot, copy, info.printingFor(slot, copy))
            }
            .groupBy { it.slot.zone }
        val alwaysListed = buildSet {
            add(Zone.MAIN)
            if (Zone.COMMANDER in format.zones && format.commanderCount != null) add(Zone.COMMANDER)
        }
        val order = format.zones + Zone.entries.filter { it !in format.zones }
        return order
            .filter { it in alwaysListed || byZone[it].orEmpty().isNotEmpty() }
            .map { zone ->
                DeckZone(zone, byZone[zone].orEmpty().sortedWith(compareBy<SlotRow>({ it.name.lowercase() }, { it.slot.id.value })))
            }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopiesNeedingAttention.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore

/**
 * Copies whose printing the installed catalog doesn't have: Scryfall deleted it, or merged it into a card the catalog
 * filters out (spec §7.3 step 5). The user picks another printing or removes the copy. Empty when no catalog is
 * installed, because then every printing would look unknown.
 */
class CopiesNeedingAttention(private val ledger: CollectionLedger, private val catalog: CatalogStore) {
    suspend operator fun invoke(): List<Copy> {
        if (catalog.meta() == null) return emptyList()
        val copies = ledger.current().copies.values
        if (copies.isEmpty()) return emptyList()
        val known = catalog.printings(copies.map { it.printingId }.toSet())
        return copies.filter { it.printingId !in known }.sortedBy { it.id.value }
    }
}
```

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionTestKit.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CheckDeck
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import kotlin.time.ExperimentalTime

/**
 * What a screen test drives: a ledger over an in-memory store, every M1a use case over it, and a fake catalog holding
 * [printings]. Copies, folders and slots made by the use cases get ids `id-1`, `id-2`, …; batches get `batch-1`, ….
 */
class TestCollection(printings: List<Printing> = emptyList()) {
    val clock = FakeClock()
    val ids = SequentialIds("id")
    val store = InMemoryCollectionStore()
    val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    val catalog = FakeCatalogStore(meta = aCatalogMeta(), printings = printings)
    val lookup = CardLookup(catalog)
    val needsAttention = CopiesNeedingAttention(ledger, catalog)
    val addCopies = AddCopies(ledger, clock, ids)
    val editCopy = EditCopy(ledger)
    val removeCopies = RemoveCopies(ledger, ids)
    val moveCopies = MoveCopies(ledger, ids)
    val returnToOrigin = ReturnToOrigin(ledger, ids)
    val dismantle = DismantleDeck(ledger, ids)
    val fillMissing = FillMissingSlots(ledger, ids)
    val containers = ManageContainers(ledger, clock, ids)
    val slots = ManageSlots(ledger, ids)
    val checkDeck = CheckDeck(ledger, catalog)

    /** Commits [events] as one batch labelled "seed". */
    suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    /** The current state; the ledger loads it on first use. */
    suspend fun state(): CollectionState = ledger.current()
}
```

- [ ] **Step 6: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL. `CardLookupTest` 5, `CollectionViewsTest` 4, `CopiesNeedingAttentionTest` 2, and `SqlCatalogStoreTest` gains `looksUpManyPrintingsAtOnce`.

Then run `./gradlew jvmTest :shared:data:compileKotlinIosSimulatorArm64 --console=plain`. Expected: BUILD SUCCESSFUL (the new SQL query compiles for iOS too).

- [ ] **Step 7: Commit**

```bash
git add shared/domain shared/data shared/testing
git commit -m "Look up printings in bulk and add the read models the collection screens draw from"
```

---

### Task 2: App shell pieces: routes, shared UI, Undo and History

The pieces every screen shares: routes, the move sheet, dialogs, the app's one snackbar host, and the change log's two screens. The Undo snackbar is driven by a new `committed` flow on the ledger.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`
- Modify: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt` (add two tests)
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt` (one line)
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/ScreenMessage.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/CollectionComponents.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Dialogs.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/MoveSheet.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/HistoryViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/HistoryScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/ChangesDestinations.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/HistoryViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveTargetsTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/LabelsTest.kt`

**Interfaces:**
- Consumes (M0/M1a): `CollectionLedger` (`commit`, `undo`, `history`, `current`), `Batch`, `BatchSummary`, `BatchId`, `CollectionError`, `CollectionState.childrenOf`, `Container`, `Zone`, `Format.of`, `FormatId`, `Finish`, `ViewState`, `CenteredMessage`, `ErrorMessage`, and the testing fixtures `InMemoryCollectionStore`, `FakeClock`, `SequentialIds`, `aCopy`, `aFolder`, `aDeck`.
- Produces:
  - `CollectionLedger.committed: SharedFlow<Batch>`. Undoing an undo is labelled "Redo: …" (and undoing a redo "Undo: …").
  - Routes: `SearchRoute(contextContainerId: String? = null)`, `SettingsRoute`, `ContainerRoute(containerId: String)`, `DeckRoute(deckId: String)`, `CardRoute(oracleId: String, contextContainerId: String? = null)`, `FillMissingRoute(deckId: String)`, `HistoryRoute`, `NeedsAttentionRoute`.
  - `ui`: `LocalSnackbars`, `@Composable ScreenMessage(message: String?, onShown: () -> Unit)`, `@Composable CardImage(url: String?, contentDescription: String, modifier)`, `@Composable SectionHeader(text: String, modifier)`, `@Composable <T> ChoicePicker(label, selected: T, options: List<T>, display: (T) -> String, onSelect: (T) -> Unit, modifier)`, `@Composable TextInputDialog(title, label, initial, confirmLabel, onConfirm: (String) -> Unit, onDismiss)`, `@Composable ConfirmDialog(title, text, confirmLabel, onConfirm, onDismiss)`, `@Composable NewDeckDialog(onConfirm: (String, FormatId) -> Unit, onDismiss)`.
  - `ui`: `data class MoveTarget(container: Container, depth: Int)`, `fun moveTargets(state: CollectionState, excluding: Set<ContainerId> = emptySet()): List<MoveTarget>`, `@Composable MoveSheet(title: String, targets: List<MoveTarget>, onMove: (ContainerId, Zone) -> Unit, onDismiss: () -> Unit)`, `fun kindOf(container: Container): String`, `fun zoneName(zone: Zone): String`.
  - `ui/Formatters.kt`: `cardCount(count: Int): String`, `finishName(finish: Finish): String`, `formatInstant(instant: Instant): String`.
  - Test tags: move sheet rows are tagged `move-to-<containerId>`, zone rows `zone-<ZONE>`, and every dialog's confirm button `confirm`.
  - `changes`: `data class Snack(text: String, batchId: BatchId?)`, `UndoViewModel(ledger)` with `state: StateFlow<ViewState<Snack>>`, `undo(batchId)`, `dismissed(shown: Snack)`; `data class HistoryState(batches: List<BatchSummary>, message: String? = null)`, `HistoryViewModel(ledger)` with `state`, `undo(batchId)`, `messageShown()`, `retry()`; `@Composable HistoryScreen(viewModel, onBack)`; `fun NavGraphBuilder.changesDestinations(navController: NavController)`.

**Rules these encode:**
- **Every change offers Undo (§6.6).** Each committed batch replaces the snackbar's content. Undoing an undo is a redo, labelled as one, and offers Undo again.
- **One snackbar host.** Screens show their one-off messages in the same host as the Undo snackbar, through `LocalSnackbars`, so two snackbars never stack.
- **History** lists batches newest first, refreshes on every commit, and marks undone ones. A refused undo explains why once.
- **Move targets.** Unsorted first, then folders and decks depth-first by name. The source container is left out. Picking a deck asks which zone, from the deck's format.

- [ ] **Step 1: Write the failing tests**

Add these two tests inside `class CollectionLedgerTest` in `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt`, and add the imports `kotlinx.coroutines.CoroutineStart` (and `kotlinx.coroutines.launch` and `kotlinx.coroutines.test.runCurrent` if they aren't there yet):

```kotlin
    @Test
    fun committedBatchesArePublishedInOrder() = runTest {
        val seen = mutableListOf<String>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { ledger.committed.collect { seen += it.label } }

        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!
        ledger.undo(add.id)
        runCurrent()
        job.cancel()

        assertEquals(listOf("Add Sol Ring", "Undo: Add Sol Ring"), seen)
    }

    @Test
    fun undoingAnUndoIsARedo() = runTest {
        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!
        val undo = ledger.undo(add.id)
        val redo = ledger.undo(undo.id)

        assertEquals("Redo: Add Sol Ring", redo.label)
        assertEquals("Undo: Add Sol Ring", ledger.undo(redo.id).label)
    }
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class UndoViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun shown(vm: UndoViewModel): Snack = (vm.state.value as ViewState.Loaded).value

    @Test
    fun eachChangeOffersUndo() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        assertEquals(ViewState.Empty, vm.state.value)

        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        assertEquals(Snack("Add Sol Ring", BatchId("batch-1")), shown(vm))
    }

    @Test
    fun undoRevertsTheChangeAndOffersRedo() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(Snack("Undo: Add Sol Ring", BatchId("batch-2")), shown(vm))
    }

    @Test
    fun aRefusedUndoExplainsWhy() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1))) }
        ledger.undo(BatchId("batch-1"))
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        assertEquals(Snack("Can't undo this: it was already undone.", batchId = null), shown(vm))
    }

    @Test
    fun dismissingClearsOnlyTheSnackThatWasShown() = runTest(dispatcher) {
        val vm = UndoViewModel(ledger)
        runCurrent()
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        runCurrent()
        val first = shown(vm)
        ledger.commit("Second") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()

        vm.dismissed(first)
        assertEquals("Second", shown(vm).text)

        vm.dismissed(shown(vm))
        assertEquals(ViewState.Empty, vm.state.value)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/changes/HistoryViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun loaded(vm: HistoryViewModel): HistoryState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun listsChangesNewestFirstAndRefreshesOnEachChange() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        val vm = HistoryViewModel(ledger)
        runCurrent()
        assertEquals(listOf("First"), loaded(vm).batches.map { it.label })

        ledger.commit("Second") { listOf(CopyAdded(aCopy(2))) }
        runCurrent()

        assertEquals(listOf("Second", "First"), loaded(vm).batches.map { it.label })
    }

    @Test
    fun undoFromHistoryMarksTheChangeUndone() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        val vm = HistoryViewModel(ledger)
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()

        val batches = loaded(vm).batches
        assertEquals(listOf("Undo: First", "First"), batches.map { it.label })
        assertEquals(BatchId("batch-2"), batches[1].undoneByBatchId)
    }

    @Test
    fun aRefusedUndoShowsWhyOnce() = runTest(dispatcher) {
        ledger.commit("First") { listOf(CopyAdded(aCopy(1))) }
        ledger.undo(BatchId("batch-1"))
        val vm = HistoryViewModel(ledger)
        runCurrent()

        vm.undo(BatchId("batch-1"))
        runCurrent()
        assertEquals("Can't undo this: it was already undone.", loaded(vm).message)

        vm.messageShown()
        assertNull(loaded(vm).message)
    }

    @Test
    fun noChangesIsEmpty() = runTest(dispatcher) {
        val vm = HistoryViewModel(ledger)
        runCurrent()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveTargetsTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import kotlin.test.Test
import kotlin.test.assertEquals

class MoveTargetsTest {
    private val binders = aFolder(1, name = "Binders")
    private val rares = aFolder(2, name = "Rares", parentId = binders.id)
    private val deck = aDeck(1, name = "Atraxa")
    private val state = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(binders), ContainerCreated(rares), ContainerCreated(deck)))

    @Test
    fun unsortedComesFirstThenFoldersAndDecksDepthFirstByName() {
        assertEquals(
            listOf("Unsorted" to 0, "Atraxa" to 0, "Binders" to 0, "Rares" to 1),
            moveTargets(state).map { it.container.name to it.depth },
        )
    }

    @Test
    fun theSourceIsLeftOut() {
        assertEquals(
            listOf("Atraxa", "Binders", "Rares"),
            moveTargets(state, excluding = setOf(ContainerId.UNSORTED)).map { it.container.name },
        )
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/LabelsTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class LabelsTest {
    @Test
    fun countsReadNaturally() {
        assertEquals("1 card", cardCount(1))
        assertEquals("0 cards", cardCount(0))
        assertEquals("4 cards", cardCount(4))
    }

    @Test
    fun finishesAndZonesHaveSentenceCaseNames() {
        assertEquals(listOf("Nonfoil", "Foil", "Etched"), listOf(Finish.NONFOIL, Finish.FOIL, Finish.ETCHED).map(::finishName))
        assertEquals("Signature spell", zoneName(Zone.SIGNATURE_SPELL))
    }

    @Test
    fun containersSayWhatKindTheyAre() {
        assertEquals("Unsorted", kindOf(Container.Unsorted))
        assertEquals("Folder", kindOf(aFolder(1)))
        assertEquals("Pauper deck", kindOf(aDeck(1, format = FormatId.PAUPER)))
    }

    @Test
    fun timesShowTheMinuteInUtc() {
        assertEquals("2026-11-29 14:03 UTC", formatInstant(Instant.parse("2026-11-29T14:03:27Z")))
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `committed`, `UndoViewModel`, `Snack`, `HistoryViewModel`, `HistoryState`, `moveTargets`, `cardCount`, `finishName`, `zoneName`, `kindOf` and `formatInstant`.

- [ ] **Step 3: Publish committed batches and label redos**

In `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`:

Add the imports `kotlinx.coroutines.flow.MutableSharedFlow`, `kotlinx.coroutines.flow.SharedFlow` and `kotlinx.coroutines.flow.asSharedFlow`.

Add after `val state`:

```kotlin
    private val _committed = MutableSharedFlow<Batch>(extraBufferCapacity = 64)

    /**
     * Every batch committed from now on, undos included, each once it is saved and published. The Undo snackbar and
     * History listen here (spec §6.6). Nothing is replayed to collectors that start later.
     */
    val committed: SharedFlow<Batch> = _committed.asSharedFlow()
```

In `undo`, replace `"Undo: ${target.label}"` with `undoLabel(target.label)`.

Replace `persist` with:

```kotlin
    /**
     * Writes [batch], publishes [next] and announces the batch. All three run even if the caller is cancelled: a write
     * can finish after the caller's scope is gone (a screen closed), and the published state must never fall behind
     * what was saved.
     */
    private suspend fun persist(batch: Batch, next: CollectionState) {
        withContext(NonCancellable) {
            store.commit(batch)
            _state.value = next
            _committed.tryEmit(batch)
        }
    }
```

Add at the end of the file, after the class:

```kotlin
private const val UNDO_PREFIX = "Undo: "
private const val REDO_PREFIX = "Redo: "

/** "Undo: Move 3 cards"; undoing that gives "Redo: Move 3 cards" rather than "Undo: Undo: Move 3 cards". */
internal fun undoLabel(label: String): String = when {
    label.startsWith(UNDO_PREFIX) -> REDO_PREFIX + label.removePrefix(UNDO_PREFIX)
    label.startsWith(REDO_PREFIX) -> UNDO_PREFIX + label.removePrefix(REDO_PREFIX)
    else -> UNDO_PREFIX + label
}
```

- [ ] **Step 4: Add the routes**

Replace `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt` with:

```kotlin
package dev.edulpn.cardscanner.features

import kotlinx.serialization.Serializable

// Every destination. Routes carry ids as strings, never models (spec §4.2).

/** Card search. Opened from a folder or deck, [contextContainerId] is where the found card's "Add copy" puts copies. */
@Serializable
data class SearchRoute(val contextContainerId: String? = null)

@Serializable
data object SettingsRoute

/** Unsorted (the collection home) or a folder. */
@Serializable
data class ContainerRoute(val containerId: String)

@Serializable
data class DeckRoute(val deckId: String)

/** A card's copies and printings. [contextContainerId] is where "Add copy" puts new copies unless the user picks. */
@Serializable
data class CardRoute(val oracleId: String, val contextContainerId: String? = null)

@Serializable
data class FillMissingRoute(val deckId: String)

@Serializable
data object HistoryRoute

@Serializable
data object NeedsAttentionRoute
```

In `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`, change `startDestination = SearchRoute` to `startDestination = SearchRoute()`. (Task 7 rewrites this file.)

- [ ] **Step 5: Add the shared UI pieces**

Replace `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Formatters.kt` with:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Money
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

fun formatMoney(money: Money): String {
    val symbol = when (money.currency) {
        Currency.USD -> "$"
        Currency.EUR -> "€"
    }
    val cents = (money.minorUnits % 100).toString().padStart(2, '0')
    return "$symbol${money.minorUnits / 100}.$cents"
}

fun cardCount(count: Int): String = if (count == 1) "1 card" else "$count cards"

fun finishName(finish: Finish): String = when (finish) {
    Finish.NONFOIL -> "Nonfoil"
    Finish.FOIL -> "Foil"
    Finish.ETCHED -> "Etched"
}

/** A UTC time to the minute, such as "2026-11-29 14:03 UTC". */
fun formatInstant(instant: Instant): String {
    val text = instant.toString()
    return "${text.substring(0, 10)} ${text.substring(11, 16)} UTC"
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/ScreenMessage.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf

/** The app's one snackbar host. The Undo snackbar and every screen's messages share it, so they never stack. */
val LocalSnackbars = staticCompositionLocalOf<SnackbarHostState> {
    error("No snackbar host: show screens inside the app shell, which provides one.")
}

/** Shows [message] in the app's snackbar, then reports it shown so the ViewModel clears it. */
@Composable
fun ScreenMessage(message: String?, onShown: () -> Unit) {
    val snackbars = LocalSnackbars.current
    LaunchedEffect(message) {
        if (message != null) {
            snackbars.showSnackbar(message)
            onShown()
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/CollectionComponents.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

private const val CARD_ASPECT_RATIO = 63f / 88f

/** A full card image, uncropped and undistorted (spec §7.9). Nothing is drawn while it loads or when [url] is null. */
@Composable
fun CardImage(url: String?, contentDescription: String, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = modifier.aspectRatio(CARD_ASPECT_RATIO),
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** A button reading "[label]: [selected]" that opens a menu of [options]. */
@Composable
fun <T> ChoicePicker(
    label: String,
    selected: T,
    options: List<T>,
    display: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: ${display(selected)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(display(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/Dialogs.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.collection.FormatId

/** Asks for one line of text, such as a folder name. Confirm is off while the text is blank. */
@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initial: String = "",
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank(), modifier = Modifier.testTag("confirm")) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("confirm")) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Name and format for a new deck (spec §6.3). */
@Composable
fun NewDeckDialog(onConfirm: (name: String, format: FormatId) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var format by remember { mutableStateOf(FormatId.COMMANDER) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New deck") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                ChoicePicker("Format", format, FormatId.entries, { it.displayName }, { format = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim(), format) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("confirm")) {
                Text("Create")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/ui/MoveSheet.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Format
import dev.edulpn.cardscanner.domain.collection.Zone

/** A place copies can go, indented [depth] levels under its folder. */
data class MoveTarget(val container: Container, val depth: Int)

/** Unsorted, then every folder and deck depth-first by name (spec §6.5). [excluding] drops the source. */
fun moveTargets(state: CollectionState, excluding: Set<ContainerId> = emptySet()): List<MoveTarget> {
    val targets = mutableListOf(MoveTarget(Container.Unsorted, 0))
    fun visit(parentId: ContainerId?, depth: Int) {
        state.childrenOf(parentId).forEach { child ->
            targets += MoveTarget(child, depth)
            if (child is Container.Folder) visit(child.id, depth + 1)
        }
    }
    visit(null, 0)
    return targets.filter { it.container.id !in excluding }
}

/** Where copies go: a folder or Unsorted moves at once; a deck first asks which of its zones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveSheet(title: String, targets: List<MoveTarget>, onMove: (ContainerId, Zone) -> Unit, onDismiss: () -> Unit) {
    var deck by remember { mutableStateOf<Container.Deck?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val chosenDeck = deck
        if (chosenDeck == null) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn {
                items(targets, key = { it.container.id.value }) { target ->
                    ListItem(
                        headlineContent = { Text(target.container.name) },
                        supportingContent = { Text(kindOf(target.container)) },
                        modifier = Modifier
                            .testTag("move-to-${target.container.id.value}")
                            .clickable {
                                when (val container = target.container) {
                                    is Container.Deck -> deck = container
                                    else -> onMove(container.id, Zone.MAIN)
                                }
                            }
                            .padding(start = (16 * target.depth).dp),
                    )
                }
            }
        } else {
            Text(
                "Which part of ${chosenDeck.name}?",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Format.of(chosenDeck.format).zones.forEach { zone ->
                ListItem(
                    headlineContent = { Text(zoneName(zone)) },
                    modifier = Modifier.testTag("zone-${zone.name}").clickable { onMove(chosenDeck.id, zone) },
                )
            }
            TextButton(onClick = { deck = null }, modifier = Modifier.padding(16.dp)) { Text("Back") }
        }
    }
}

fun kindOf(container: Container): String = when (container) {
    Container.Unsorted -> "Unsorted"
    is Container.Folder -> "Folder"
    is Container.Deck -> "${container.format.displayName} deck"
}

fun zoneName(zone: Zone): String = when (zone) {
    Zone.COMMANDER -> "Commander"
    Zone.SIGNATURE_SPELL -> "Signature spell"
    Zone.MAIN -> "Main"
    Zone.SIDEBOARD -> "Sideboard"
    Zone.MAYBEBOARD -> "Maybeboard"
}
```

- [ ] **Step 6: Add Undo and History**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/UndoViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the app's snackbar shows: the latest change, with Undo when [batchId] is set. */
data class Snack(val text: String, val batchId: BatchId?)

/** Every change offers Undo (spec §6.6): each committed batch becomes the snackbar's content. */
class UndoViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<Snack>>(ViewState.Empty)
    val state: StateFlow<ViewState<Snack>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ledger.committed.collect { batch -> _state.value = ViewState.Loaded(Snack(batch.label, batch.id)) }
        }
    }

    fun undo(batchId: BatchId) {
        _state.value = ViewState.Empty
        viewModelScope.launch {
            try {
                ledger.undo(batchId)
            } catch (e: CollectionError) {
                _state.value = ViewState.Loaded(Snack(e.message ?: "Couldn't undo that.", batchId = null))
            }
        }
    }

    /** [shown] was dismissed or timed out. A newer snack that replaced it stays. */
    fun dismissed(shown: Snack) {
        if ((_state.value as? ViewState.Loaded)?.value == shown) _state.value = ViewState.Empty
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/HistoryViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch

data class HistoryState(val batches: List<BatchSummary>, val message: String? = null)

/** More → History (spec §6.6): every change, newest first, each undoable unless a later change depends on it. */
class HistoryViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<HistoryState>>(ViewState.Loading)
    val state: StateFlow<ViewState<HistoryState>> = _state.asStateFlow()

    private var message: String? = null

    init {
        viewModelScope.launch {
            ledger.committed.onSubscription { reload() }.collect { reload() }
        }
    }

    fun undo(batchId: BatchId) {
        viewModelScope.launch {
            try {
                ledger.undo(batchId)
            } catch (e: CollectionError) {
                message = e.message
                reload()
            }
        }
    }

    fun messageShown() {
        message = null
        val current = _state.value
        if (current is ViewState.Loaded) _state.value = ViewState.Loaded(current.value.copy(message = null))
    }

    fun retry() {
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        _state.value = try {
            val batches = ledger.history()
            if (batches.isEmpty()) ViewState.Empty else ViewState.Loaded(HistoryState(batches, message))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/HistoryScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.formatInstant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(viewModel: HistoryViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ScreenMessage((state as? ViewState.Loaded)?.value?.message, viewModel::messageShown)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("History") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("No changes yet. Everything you change shows up here, and you can undo it.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    items(current.value.batches, key = { it.id.value }) { batch ->
                        HistoryRow(batch, onUndo = { viewModel.undo(batch.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(batch: BatchSummary, onUndo: () -> Unit) {
    val undone = batch.undoneByBatchId != null
    ListItem(
        headlineContent = { Text(batch.label) },
        supportingContent = { Text(formatInstant(batch.createdAt) + if (undone) " · Undone" else "") },
        trailingContent = { if (!undone) TextButton(onClick = onUndo) { Text("Undo") } },
    )
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/changes/ChangesDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.changes

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.HistoryRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.changesDestinations(navController: NavController) {
    composable<HistoryRoute> {
        HistoryScreen(viewModel = koinViewModel(), onBack = { navController.popBackStack() })
    }
}
```

- [ ] **Step 7: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL. `CollectionLedgerTest` gains 2, `UndoViewModelTest` 4, `HistoryViewModelTest` 4, `MoveTargetsTest` 2, `LabelsTest` 4. The existing `FormattersTest` still passes.

Then run `./gradlew jvmTest :androidApp:assembleDebug --console=plain`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 8: Commit**

```bash
git add shared/domain shared/features
git commit -m "Add the routes, move sheet, dialogs, Undo snackbar model and History screen the collection screens share"
```

---

### Task 3: The collection home and folder screen

One screen serves Unsorted (the collection home) and every folder. It lists the folders and decks inside, and the cards grouped by card with their counts. A long press selects a card, and the selection bar moves, returns or removes every copy of it here.

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/collection/ContainerViewModelTest.kt`

**Interfaces:**
- Consumes:
  - Task 1: `CardLookup.lookUp`, `CollectionViews.groupByCard`, `CardGroup`, `CopiesNeedingAttention`, `TestCollection`.
  - Task 2: `ContainerRoute`, `DeckRoute`, `CardRoute`, `SearchRoute`, `HistoryRoute`, `SettingsRoute`, `NeedsAttentionRoute`, `MoveTarget`, `moveTargets`, `MoveSheet`, `kindOf`, `cardCount`, `CardImage`, `SectionHeader`, `ScreenMessage`, `TextInputDialog`, `ConfirmDialog`, `NewDeckDialog`.
  - M1a: `CollectionLedger`, `ManageContainers` (`createFolder`, `createDeck`, `rename`, `delete`), `MoveCopies`, `ReturnToOrigin`, `RemoveCopies`, `CollectionState` (`copiesIn`, `childrenOf`, `containers`).
- Produces:
  - `data class ChildRow(container: Container, copyCount: Int)`.
  - `data class ContainerScreenState(container, children: List<ChildRow>, groups: List<CardGroup>, selected: Set<OracleId>, moveTargets: List<MoveTarget>, needsAttention: Int, message: String? = null)` with `isHome: Boolean` and `selectedCopies: List<CopyId>`.
  - `class ContainerViewModel(containerId: ContainerId, ledger: CollectionLedger, lookup: CardLookup, needsAttention: CopiesNeedingAttention, containers: ManageContainers, moveCopies: MoveCopies, returnToOrigin: ReturnToOrigin, removeCopies: RemoveCopies)` with `state: StateFlow<ViewState<ContainerScreenState>>`, `retry()`, `toggle(oracleId)`, `clearSelection()`, `moveSelected(target, zone)`, `returnSelected()`, `removeSelected()`, `createFolder(name)`, `createDeck(name, format)`, `rename(name)`, `delete(onDeleted: () -> Unit)`, `messageShown()`.
  - `@Composable ContainerScreen(viewModel, onOpenFolder: (ContainerId) -> Unit, onOpenDeck: (ContainerId) -> Unit, onOpenCard: (OracleId, ContainerId) -> Unit, onAddCards: (ContainerId) -> Unit, onOpenHistory: () -> Unit, onOpenSettings: () -> Unit, onOpenNeedsAttention: () -> Unit, onBack: (() -> Unit)?)`.
  - `fun NavGraphBuilder.collectionDestinations(navController: NavController)`. Its `koinViewModel` call passes `parametersOf(route.containerId)`; Task 7 registers the factory.

**Rules these encode:**
- **The home is Unsorted.** It lists the top-level folders and decks, then the cards in Unsorted. It also shows how many cards need attention, when any do.
- **Selecting a card selects every copy of it in this container.** Move, Return and Remove act on all of them as one batch, so one Undo reverts the whole action.
- **Return** says so when none of the selected cards has anywhere to go. Cards created here have no origin.
- **New folders and decks** are created inside the folder on screen, or at the top level from the home.
- **Every action that fails** shows its error as a one-off message. Nothing is retried silently.

- [ ] **Step 1: Write the failing test**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/collection/ContainerViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContainerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(id: ContainerId = ContainerId.UNSORTED) = ContainerViewModel(
        id, app.ledger, app.lookup, app.needsAttention, app.containers, app.moveCopies, app.returnToOrigin, app.removeCopies,
    )

    private fun loaded(vm: ContainerViewModel): ContainerScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun theHomeListsTopLevelFoldersAndDecksThenTheCardsInUnsorted() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder), ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol)), CopyAdded(aCopy(3, printing = bolt)),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertTrue(state.isHome)
        assertEquals(listOf("Atraxa", "Binder"), state.children.map { it.container.name })
        assertEquals(listOf("Lightning Bolt" to 1, "Sol Ring" to 2), state.groups.map { it.name to it.count })
        assertEquals(listOf("Atraxa", "Binder"), state.moveTargets.map { it.container.name })
    }

    @Test
    fun movingASelectedCardMovesEveryCopyOfItInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol)), CopyAdded(aCopy(3, printing = bolt)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(sol.oracleId)
        advanceUntilIdle()
        assertEquals(listOf(CopyId("copy-1"), CopyId("copy-2")), loaded(vm).selectedCopies)
        val commitsBefore = app.store.commits
        vm.moveSelected(binder.id, Zone.MAIN)
        advanceUntilIdle()

        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(2, app.state().copiesIn(binder.id).size)
        assertEquals(listOf("Lightning Bolt"), loaded(vm).groups.map { it.name })
        assertEquals(emptySet(), loaded(vm).selected)
    }

    @Test
    fun returnSendsCardsBackAndSaysSoWhenThereIsNowhereToGo() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-1")), binder.id)
        val inBinder = viewModel(binder.id)
        advanceUntilIdle()

        inBinder.toggle(sol.oracleId)
        advanceUntilIdle()
        inBinder.returnSelected()
        advanceUntilIdle()
        assertEquals(ContainerId.UNSORTED, app.state().copies.getValue(CopyId("copy-1")).containerId)

        val home = viewModel()
        advanceUntilIdle()
        home.toggle(bolt.oracleId) // created in Unsorted, so it has no origin
        advanceUntilIdle()
        home.returnSelected()
        advanceUntilIdle()
        assertEquals("These cards have nowhere to return to.", loaded(home).message)

        home.messageShown()
        advanceUntilIdle()
        assertNull(loaded(home).message)
    }

    @Test
    fun aFolderListsWhatIsInsideAndCreatesNewFoldersAndDecksThere() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()

        vm.createFolder("Rares")
        vm.createDeck("Pauper elves", FormatId.PAUPER)
        advanceUntilIdle()

        assertEquals(listOf("Pauper elves", "Rares"), loaded(vm).children.map { it.container.name })
        assertTrue(app.state().childrenOf(null).none { it.name == "Rares" })
    }

    @Test
    fun theHomeCountsCardsThatNeedAttention() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(9))) // aPrinting(9) isn't in the catalog

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(1, loaded(vm).needsAttention)
        assertEquals(listOf("Sol Ring", "Unknown card"), loaded(vm).groups.map { it.name })
    }

    @Test
    fun deletingAFolderReportsBack() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()
        var deleted = false

        vm.delete { deleted = true }
        advanceUntilIdle()

        assertTrue(deleted)
        assertNull(app.state().containers[binder.id])
    }

    @Test
    fun aFailedActionBecomesAMessage() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(binder.id)
        advanceUntilIdle()

        vm.rename("   ")
        advanceUntilIdle()

        assertNotNull(loaded(vm).message)
        assertEquals("Binder", app.state().containers.getValue(binder.id).name)
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `ContainerViewModel` and `ContainerScreenState`.

- [ ] **Step 3: Write the ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CardGroup
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionViews
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.moveTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A folder or deck inside the container on screen, with how many copies sit directly in it. */
data class ChildRow(val container: Container, val copyCount: Int)

data class ContainerScreenState(
    val container: Container,
    /** The folders and decks directly inside; for Unsorted, the top-level ones. */
    val children: List<ChildRow>,
    val groups: List<CardGroup>,
    /** Cards selected for Move, Return or Remove. Selecting a card selects every copy of it here. */
    val selected: Set<OracleId>,
    val moveTargets: List<MoveTarget>,
    /** On the collection home only: how many copies have a printing the catalog lacks. */
    val needsAttention: Int,
    val message: String? = null,
) {
    val isHome: Boolean get() = container is Container.Unsorted
    val selectedCopies: List<CopyId>
        get() = groups.filter { it.oracleId in selected }.flatMap { group -> group.copies.map { it.id } }
}

/** Unsorted (the collection home) or a folder: what's inside, and moving cards out of it (spec §6.2, §6.5). */
class ContainerViewModel(
    private val containerId: ContainerId,
    private val ledger: CollectionLedger,
    private val lookup: CardLookup,
    private val needsAttention: CopiesNeedingAttention,
    private val containers: ManageContainers,
    private val moveCopies: MoveCopies,
    private val returnToOrigin: ReturnToOrigin,
    private val removeCopies: RemoveCopies,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<ContainerScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<ContainerScreenState>> = _state.asStateFlow()

    private val selection = MutableStateFlow<Set<OracleId>>(emptySet())
    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun toggle(oracleId: OracleId) {
        selection.update { if (oracleId in it) it - oracleId else it + oracleId }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun moveSelected(target: ContainerId, zone: Zone) = onSelection { moveCopies(it, target, zone) }

    fun returnSelected() = onSelection { copies ->
        if (returnToOrigin(copies) == null) message.value = "These cards have nowhere to return to."
    }

    fun removeSelected() = onSelection { removeCopies(it) }

    fun createFolder(name: String) = act { containers.createFolder(name, parentId = parentForNew()) }

    fun createDeck(name: String, format: FormatId) = act { containers.createDeck(name, format, parentId = parentForNew()) }

    fun rename(name: String) = act { containers.rename(containerId, name) }

    fun delete(onDeleted: () -> Unit) = act {
        containers.delete(containerId)
        onDeleted()
    }

    fun messageShown() {
        message.value = null
    }

    private fun parentForNew(): ContainerId? = containerId.takeUnless { it == ContainerId.UNSORTED }

    private fun onSelection(block: suspend (List<CopyId>) -> Unit) {
        val copies = (_state.value as? ViewState.Loaded)?.value?.selectedCopies.orEmpty()
        if (copies.isEmpty()) return
        act {
            block(copies)
            selection.value = emptySet()
        }
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "That didn't work. Try again."
            }
        }
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            try {
                ledger.current()
                combine(ledger.state.filterNotNull(), selection, message) { collection, selected, note -> Triple(collection, selected, note) }
                    .collectLatest { (collection, selected, note) -> _state.value = build(collection, selected, note) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    private suspend fun build(collection: CollectionState, selected: Set<OracleId>, note: String?): ViewState<ContainerScreenState> {
        val container = collection.containers[containerId] ?: return ViewState.Error(CollectionError.NotFound("This folder"))
        val copies = collection.copiesIn(containerId)
        val groups = CollectionViews.groupByCard(copies, lookup.lookUp(copies))
        val childParent = containerId.takeUnless { container is Container.Unsorted }
        return ViewState.Loaded(
            ContainerScreenState(
                container = container,
                children = collection.childrenOf(childParent).map { ChildRow(it, collection.copiesIn(it.id).size) },
                groups = groups,
                selected = selected.filterTo(mutableSetOf()) { id -> groups.any { it.oracleId == id } },
                moveTargets = moveTargets(collection, excluding = setOf(containerId)),
                needsAttention = if (container is Container.Unsorted) needsAttention().size else 0,
                message = note,
            ),
        )
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `ContainerViewModelTest` 7 tests.

- [ ] **Step 5: Write the screen and its destination**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/ContainerScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.collection

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.NewDeckDialog
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.TextInputDialog
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.kindOf

private enum class ContainerDialog { NEW_FOLDER, NEW_DECK, RENAME, DELETE, REMOVE_SELECTED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContainerScreen(
    viewModel: ContainerViewModel,
    onOpenFolder: (ContainerId) -> Unit,
    onOpenDeck: (ContainerId) -> Unit,
    onOpenCard: (OracleId, ContainerId) -> Unit,
    onAddCards: (ContainerId) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNeedsAttention: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<ContainerDialog?>(null) }
    var moving by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let { if (it.isHome) "Collection" else it.container.name }.orEmpty()) },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (loaded != null) {
                        TextButton(onClick = { onAddCards(loaded.container.id) }) { Text("Add cards") }
                        ContainerMenu(
                            isFolder = loaded.container is Container.Folder,
                            isHome = loaded.isHome,
                            onPick = { dialog = it },
                            onOpenHistory = onOpenHistory,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null && loaded.selected.isNotEmpty()) {
                SelectionBar(
                    count = loaded.selectedCopies.size,
                    onMove = { moving = true },
                    onReturn = viewModel::returnSelected,
                    onRemove = { dialog = ContainerDialog.REMOVE_SELECTED },
                    onCancel = viewModel::clearSelection,
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing here.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> ContainerContent(
                    state = current.value,
                    onToggle = viewModel::toggle,
                    onOpenChild = { child -> if (child is Container.Deck) onOpenDeck(child.id) else onOpenFolder(child.id) },
                    onOpenCard = { onOpenCard(it, current.value.container.id) },
                    onOpenNeedsAttention = onOpenNeedsAttention,
                )
            }
        }
    }

    if (moving && loaded != null) {
        MoveSheet(
            title = "Move ${cardCount(loaded.selectedCopies.size)} to…",
            targets = loaded.moveTargets,
            onMove = { target, zone ->
                moving = false
                viewModel.moveSelected(target, zone)
            },
            onDismiss = { moving = false },
        )
    }
    when (dialog) {
        ContainerDialog.NEW_FOLDER -> TextInputDialog(
            title = "New folder",
            label = "Name",
            confirmLabel = "Create",
            onConfirm = {
                dialog = null
                viewModel.createFolder(it)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.NEW_DECK -> NewDeckDialog(
            onConfirm = { name, format ->
                dialog = null
                viewModel.createDeck(name, format)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.RENAME -> TextInputDialog(
            title = "Rename folder",
            label = "Name",
            initial = loaded?.container?.name.orEmpty(),
            confirmLabel = "Rename",
            onConfirm = {
                dialog = null
                viewModel.rename(it)
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.DELETE -> ConfirmDialog(
            title = "Delete ${loaded?.container?.name.orEmpty()}?",
            text = "Its cards, folders and decks move up into the folder it's in. You can undo this.",
            confirmLabel = "Delete",
            onConfirm = {
                dialog = null
                viewModel.delete(onDeleted = { onBack?.invoke() })
            },
            onDismiss = { dialog = null },
        )
        ContainerDialog.REMOVE_SELECTED -> ConfirmDialog(
            title = "Remove ${cardCount(loaded?.selectedCopies?.size ?: 0)}?",
            text = if ((loaded?.selectedCopies?.size ?: 0) == 1) "It's removed from your collection. You can undo this." else "They're removed from your collection. You can undo this.",
            confirmLabel = "Remove",
            onConfirm = {
                dialog = null
                viewModel.removeSelected()
            },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun ContainerMenu(
    isFolder: Boolean,
    isHome: Boolean,
    onPick: (ContainerDialog) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("New folder") }, onClick = { open = false; onPick(ContainerDialog.NEW_FOLDER) })
            DropdownMenuItem(text = { Text("New deck") }, onClick = { open = false; onPick(ContainerDialog.NEW_DECK) })
            if (isFolder) {
                DropdownMenuItem(text = { Text("Rename folder") }, onClick = { open = false; onPick(ContainerDialog.RENAME) })
                DropdownMenuItem(text = { Text("Delete folder") }, onClick = { open = false; onPick(ContainerDialog.DELETE) })
            }
            DropdownMenuItem(text = { Text("History") }, onClick = { open = false; onOpenHistory() })
            if (isHome) DropdownMenuItem(text = { Text("Settings") }, onClick = { open = false; onOpenSettings() })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContainerContent(
    state: ContainerScreenState,
    onToggle: (OracleId) -> Unit,
    onOpenChild: (Container) -> Unit,
    onOpenCard: (OracleId) -> Unit,
    onOpenNeedsAttention: () -> Unit,
) {
    val selecting = state.selected.isNotEmpty()
    LazyColumn(Modifier.fillMaxSize()) {
        if (state.needsAttention > 0) {
            item(key = "attention") {
                ListItem(
                    headlineContent = { Text(if (state.needsAttention == 1) "1 card needs attention" else "${state.needsAttention} cards need attention") },
                    supportingContent = { Text("Scryfall no longer lists their printing.") },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.clickable(onClick = onOpenNeedsAttention),
                )
            }
        }
        if (state.children.isNotEmpty()) {
            item(key = "children-header") { SectionHeader("Folders and decks") }
            items(state.children, key = { "child-" + it.container.id.value }) { child ->
                ListItem(
                    headlineContent = { Text(child.container.name) },
                    supportingContent = { Text("${kindOf(child.container)} · ${cardCount(child.copyCount)}") },
                    modifier = Modifier.clickable { onOpenChild(child.container) },
                )
            }
        }
        item(key = "cards-header") { SectionHeader(if (state.isHome) "Unsorted" else "Cards") }
        if (state.groups.isEmpty()) {
            item(key = "no-cards") {
                Text("No cards here yet. Use Add cards to find one.", modifier = Modifier.padding(16.dp))
            }
        }
        items(state.groups, key = { "card-" + it.oracleId.value }) { group ->
            val selected = group.oracleId in state.selected
            ListItem(
                leadingContent = {
                    if (selecting) {
                        Checkbox(checked = selected, onCheckedChange = { onToggle(group.oracleId) })
                    } else {
                        CardImage(group.printing?.thumbnailUrl, group.name, Modifier.width(40.dp))
                    }
                },
                headlineContent = { Text(group.name) },
                supportingContent = { group.printing?.let { Text("${it.setName} · #${it.collectorNumber.value}") } },
                trailingContent = { Text("${group.count}×") },
                colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
                modifier = Modifier.combinedClickable(
                    onClick = { if (selecting) onToggle(group.oracleId) else onOpenCard(group.oracleId) },
                    onLongClick = { onToggle(group.oracleId) },
                ),
            )
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onMove: () -> Unit, onReturn: () -> Unit, onRemove: () -> Unit, onCancel: () -> Unit) {
    BottomAppBar {
        Text(cardCount(count), modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
        TextButton(onClick = onMove) { Text("Move") }
        TextButton(onClick = onReturn) { Text("Return") }
        TextButton(onClick = onRemove) { Text("Remove") }
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/collection/CollectionDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.collection

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.ContainerRoute
import dev.edulpn.cardscanner.features.DeckRoute
import dev.edulpn.cardscanner.features.HistoryRoute
import dev.edulpn.cardscanner.features.NeedsAttentionRoute
import dev.edulpn.cardscanner.features.SearchRoute
import dev.edulpn.cardscanner.features.SettingsRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.collectionDestinations(navController: NavController) {
    composable<ContainerRoute> { entry ->
        val route = entry.toRoute<ContainerRoute>()
        val isHome = route.containerId == ContainerId.UNSORTED.value
        ContainerScreen(
            viewModel = koinViewModel<ContainerViewModel> { parametersOf(route.containerId) },
            onOpenFolder = { navController.navigate(ContainerRoute(it.value)) },
            onOpenDeck = { navController.navigate(DeckRoute(it.value)) },
            onOpenCard = { oracleId, context -> navController.navigate(CardRoute(oracleId.value, context.value)) },
            onAddCards = { navController.navigate(SearchRoute(contextContainerId = it.value)) },
            onOpenHistory = { navController.navigate(HistoryRoute) },
            onOpenSettings = { navController.navigate(SettingsRoute) },
            onOpenNeedsAttention = { navController.navigate(NeedsAttentionRoute) },
            onBack = if (isHome) null else ({ navController.popBackStack() }),
        )
    }
}
```

- [ ] **Step 6: Build**

Run: `./gradlew jvmTest :shared:features:compileKotlinIosSimulatorArm64 :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Add the collection home and folder screen: cards grouped by card, folders and decks, and move, return and remove"
```

---

### Task 4: Card detail with "add copy"

A card's screen: its printings, every copy the user owns and where each one is, and a panel for adding copies. Opened from a folder or deck, the panel adds there by default. Opened from a deck, it can also put the card on the deck's list without a copy.

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardDestinations.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt`

**Interfaces:**
- Consumes:
  - Task 1: `UNKNOWN_CARD`, `TestCollection`.
  - Task 2: `CardRoute`, `MoveTarget`, `moveTargets`, `MoveSheet`, `CardImage`, `SectionHeader`, `ChoicePicker`, `ConfirmDialog`, `ScreenMessage`, `finishName`.
  - M1a: `CollectionLedger`, `AddCopies` (`Request`), `EditCopy`, `MoveCopies`, `RemoveCopies`, `ManageSlots.addMissing`, `Condition`, `Copy`; M0: `CatalogStore.printingsOf` (newest first), `Printing`, `Finish`.
- Produces:
  - `data class CopyRow(copy: Copy, printing: Printing?, location: Container)`.
  - `data class CardScreenState(oracleId, name: String, printings: List<Printing>, copies: List<CopyRow>, addTarget: Container, deck: Container.Deck?, targets: List<MoveTarget>, message: String? = null)`.
  - `class CardViewModel(oracleId: OracleId, contextContainerId: ContainerId?, ledger: CollectionLedger, catalog: CatalogStore, addCopies: AddCopies, editCopy: EditCopy, moveCopies: MoveCopies, removeCopies: RemoveCopies, slots: ManageSlots)` with `state`, `retry()`, `add(printing, finish, condition, count, target)`, `addToDeckList(printing)`, `edit(copyId, printing, finish, condition)`, `move(copyId, target, zone)`, `remove(copyId)`, `messageShown()`.
  - `@Composable CardScreen(viewModel, onBack)`, `fun printingLabel(printing: Printing): String`.
  - `fun NavGraphBuilder.cardDestinations(navController: NavController)`. Its `koinViewModel` call passes `parametersOf(route.oracleId, route.contextContainerId)`.

**Rules these encode:**
- **The finish picker offers only the chosen printing's finishes (§6.2).** Changing the printing resets the finish to that printing's first. A finish the domain refuses shows as a message, and nothing changes.
- **Add puts copies in the context container by default:** the folder or deck the screen was opened from, else Unsorted. The user can pick anywhere else. Adding several copies is one batch. A copy added to a deck fills a matching missing entry first (M1a's `AddCopies`).
- **"Add to the deck's list"** adds a missing entry that prefers the chosen printing, for a card the user doesn't own yet (§6.5).
- **Editing** changes printing (same card only), finish and condition. Language, price and notes wait for the scan tray (M2).
- **A card the catalog no longer lists** still shows its copies, which can be moved or removed, but new copies can't be added.

- [ ] **Step 1: Write the failing test**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/card/CardViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.card

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CardViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring", releasedAt = "2020-01-01", finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val newerSol = aPrinting(2, name = "Sol Ring", oracle = 1, releasedAt = "2025-01-01")
    private val app = TestCollection(listOf(sol, newerSol))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(context: ContainerId? = null, oracleId: OracleId = sol.oracleId) = CardViewModel(
        oracleId, context, app.ledger, app.catalog, app.addCopies, app.editCopy, app.moveCopies, app.removeCopies, app.slots,
    )

    private fun loaded(vm: CardViewModel): CardScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun listsPrintingsNewestFirstAndEveryCopyOfTheCardWithWhereItIs() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder),
            CopyAdded(aCopy(1, printing = sol)),
            CopyAdded(aCopy(2, printing = newerSol, containerId = binder.id)),
            CopyAdded(aCopy(3, printing = aPrinting(3))), // another card
        )

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertEquals("Sol Ring", state.name)
        assertEquals(listOf(newerSol, sol), state.printings)
        assertEquals(listOf(CopyId("copy-1") to "Unsorted", CopyId("copy-2") to "Binder"), state.copies.map { it.copy.id to it.location.name })
        assertEquals(Container.Unsorted, state.addTarget)
        assertNull(state.deck)
    }

    @Test
    fun addPutsCopiesWhereTheScreenWasOpenedFromInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder))
        val vm = viewModel(context = binder.id)
        advanceUntilIdle()
        assertEquals(binder, loaded(vm).addTarget)
        val commitsBefore = app.store.commits

        vm.add(sol, Finish.FOIL, Condition.LP, count = 2, target = binder.id)
        advanceUntilIdle()

        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(listOf(Finish.FOIL to Condition.LP, Finish.FOIL to Condition.LP), app.state().copiesIn(binder.id).map { it.finish to it.condition })
        assertEquals(2, loaded(vm).copies.size)
    }

    @Test
    fun fromADeckTheCardCanGoOnTheListAndACopyFillsThatEntry() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel(context = deck.id)
        advanceUntilIdle()
        assertEquals(deck, loaded(vm).deck)

        vm.addToDeckList(newerSol)
        advanceUntilIdle()
        val entry = app.state().slotsOf(deck.id).single()
        assertTrue(entry.isMissing)
        assertEquals(newerSol.id, entry.preferredPrintingId)

        vm.add(sol, Finish.NONFOIL, Condition.NM, count = 1, target = deck.id)
        advanceUntilIdle()
        assertEquals(app.state().copiesIn(deck.id).single().id, app.state().slotsOf(deck.id).single().copyId)
    }

    @Test
    fun editChangesPrintingFinishAndCondition() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol, finish = Finish.FOIL)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit(CopyId("copy-1"), newerSol, Finish.NONFOIL, Condition.MP)
        advanceUntilIdle()

        val copy = app.state().copies.getValue(CopyId("copy-1"))
        assertEquals(Triple(newerSol.id, Finish.NONFOIL, Condition.MP), Triple(copy.printingId, copy.finish, copy.condition))
    }

    @Test
    fun aFinishThePrintingLacksIsRefusedWithAMessage() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)))
        val vm = viewModel()
        advanceUntilIdle()

        vm.edit(CopyId("copy-1"), newerSol, Finish.FOIL, Condition.NM) // newerSol is nonfoil only
        advanceUntilIdle()

        assertEquals("That printing doesn't come in foil.", loaded(vm).message)
        assertEquals(sol.id, app.state().copies.getValue(CopyId("copy-1")).printingId)
    }

    @Test
    fun aCardNobodyKnowsAndNobodyOwnsIsEmpty() = runTest(dispatcher) {
        val vm = viewModel(oracleId = aPrinting(9).oracleId)
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CardViewModel` and `CardScreenState`.

- [ ] **Step 3: Write the ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.card

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.moveTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** One owned copy and where it is. [printing] is null when the catalog no longer lists it. */
data class CopyRow(val copy: Copy, val printing: Printing?, val location: Container)

data class CardScreenState(
    val oracleId: OracleId,
    val name: String,
    /** Newest first. Empty when the catalog no longer lists the card. */
    val printings: List<Printing>,
    val copies: List<CopyRow>,
    /** Where Add puts new copies unless the user picks another place: the container the screen was opened from. */
    val addTarget: Container,
    /** Set when the screen was opened from a deck, so the card can go on that deck's list without a copy. */
    val deck: Container.Deck?,
    /** Every place copies can go: Add's choices, and the move sheet's (minus the copy's own container). */
    val targets: List<MoveTarget>,
    val message: String? = null,
)

/** A card's printings and the user's copies of it, with Add (spec §12 M1: card detail with "add copy"). */
class CardViewModel(
    private val oracleId: OracleId,
    private val contextContainerId: ContainerId?,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
    private val addCopies: AddCopies,
    private val editCopy: EditCopy,
    private val moveCopies: MoveCopies,
    private val removeCopies: RemoveCopies,
    private val slots: ManageSlots,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<CardScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<CardScreenState>> = _state.asStateFlow()

    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun add(printing: Printing, finish: Finish, condition: Condition, count: Int, target: ContainerId) = act {
        addCopies(target, listOf(AddCopies.Request(printing, finish, count = count, condition = condition)))
    }

    fun addToDeckList(printing: Printing) = act {
        val deckId = contextContainerId ?: return@act
        slots.addMissing(deckId, oracleId, preferredPrintingId = printing.id)
    }

    fun edit(copyId: CopyId, printing: Printing, finish: Finish, condition: Condition) = act {
        editCopy(copyId, printing) { it.copy(printingId = printing.id, finish = finish, condition = condition) }
    }

    fun move(copyId: CopyId, target: ContainerId, zone: Zone) = act { moveCopies(listOf(copyId), target, zone) }

    fun remove(copyId: CopyId) = act { removeCopies(listOf(copyId)) }

    fun messageShown() {
        message.value = null
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "That didn't work. Try again."
            }
        }
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            val printings = try {
                ledger.current()
                catalog.printingsOf(oracleId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
                return@launch
            }
            combine(ledger.state.filterNotNull(), message) { collection, note -> collection to note }
                .collect { (collection, note) -> _state.value = build(collection, printings, note) }
        }
    }

    private fun build(collection: CollectionState, printings: List<Printing>, note: String?): ViewState<CardScreenState> {
        val copies = collection.copies.values.filter { it.oracleId == oracleId }.sortedBy { it.id.value }
        if (printings.isEmpty() && copies.isEmpty()) return ViewState.Empty
        val byId = printings.associateBy { it.id }
        val context = contextContainerId?.let { collection.containers[it] }
        return ViewState.Loaded(
            CardScreenState(
                oracleId = oracleId,
                name = printings.firstOrNull()?.name ?: UNKNOWN_CARD,
                printings = printings,
                copies = copies.map { CopyRow(it, byId[it.printingId], collection.containers.getValue(it.containerId)) },
                addTarget = context ?: Container.Unsorted,
                deck = context as? Container.Deck,
                targets = moveTargets(collection),
                message = note,
            ),
        )
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `CardViewModelTest` 6 tests.

- [ ] **Step 5: Write the screen and its destination**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.finishName

/** "Commander Masters #1 · 2023", the line that tells printings apart. */
fun printingLabel(printing: Printing): String =
    "${printing.setName} #${printing.collectorNumber.value} · ${printing.releasedAt.take(4)}"

private sealed interface CopyDialog {
    val row: CopyRow

    data class Edit(override val row: CopyRow) : CopyDialog
    data class Move(override val row: CopyRow) : CopyDialog
    data class Remove(override val row: CopyRow) : CopyDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(viewModel: CardViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<CopyDialog?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.name.orEmpty()) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Scryfall doesn't list this card, and you don't have a copy of it.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "add") { AddCopyPanel(current.value, onAdd = viewModel::add, onAddToDeckList = viewModel::addToDeckList) }
                    item(key = "copies-header") { SectionHeader("Your copies (${current.value.copies.size})") }
                    if (current.value.copies.isEmpty()) {
                        item(key = "no-copies") { Text("You don't have this card yet.", Modifier.padding(16.dp)) }
                    }
                    items(current.value.copies, key = { it.copy.id.value }) { row ->
                        CopyRowItem(
                            row,
                            onEdit = { dialog = CopyDialog.Edit(row) },
                            onMove = { dialog = CopyDialog.Move(row) },
                            onRemove = { dialog = CopyDialog.Remove(row) },
                        )
                    }
                }
            }
        }
    }

    when (val open = dialog) {
        is CopyDialog.Edit -> EditCopyDialog(
            row = open.row,
            printings = loaded?.printings.orEmpty(),
            onSave = { printing, finish, condition ->
                dialog = null
                viewModel.edit(open.row.copy.id, printing, finish, condition)
            },
            onDismiss = { dialog = null },
        )
        is CopyDialog.Move -> MoveSheet(
            title = "Move this card to…",
            targets = loaded?.targets.orEmpty().filter { it.container.id != open.row.copy.containerId },
            onMove = { target, zone ->
                dialog = null
                viewModel.move(open.row.copy.id, target, zone)
            },
            onDismiss = { dialog = null },
        )
        is CopyDialog.Remove -> ConfirmDialog(
            title = "Remove this card?",
            text = "It's removed from your collection. You can undo this.",
            confirmLabel = "Remove",
            onConfirm = {
                dialog = null
                viewModel.remove(open.row.copy.id)
            },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun AddCopyPanel(
    state: CardScreenState,
    onAdd: (Printing, Finish, Condition, Int, ContainerId) -> Unit,
    onAddToDeckList: (Printing) -> Unit,
) {
    if (state.printings.isEmpty()) {
        Text("Scryfall no longer lists this card, so new copies can't be added.", Modifier.padding(16.dp))
        return
    }
    var printing by remember(state.printings) { mutableStateOf(state.printings.first()) }
    var finish by remember(printing) { mutableStateOf(printing.finishes.minBy { it.ordinal }) }
    var condition by remember { mutableStateOf(Condition.NM) }
    var count by remember { mutableStateOf(1) }
    var target by remember(state.addTarget) { mutableStateOf(state.addTarget) }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CardImage(printing.imageUrl, printing.name, Modifier.width(220.dp).align(Alignment.CenterHorizontally))
        ChoicePicker("Printing", printing, state.printings, ::printingLabel, { printing = it })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            printing.finishes.sortedBy { it.ordinal }.forEach { option ->
                FilterChip(selected = option == finish, onClick = { finish = option }, label = { Text(finishName(option)) })
            }
        }
        ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("How many", Modifier.weight(1f))
            TextButton(onClick = { if (count > 1) count-- }) { Text("−") }
            Text("$count", Modifier.testTag("count"))
            TextButton(onClick = { count++ }) { Text("+") }
        }
        ChoicePicker("Add to", target, state.targets.map { it.container }, { it.name }, { target = it })
        Button(
            onClick = { onAdd(printing, finish, condition, count, target.id) },
            modifier = Modifier.fillMaxWidth().testTag("add-copies"),
        ) {
            Text(if (count == 1) "Add a copy" else "Add $count copies")
        }
        state.deck?.let { deck ->
            OutlinedButton(onClick = { onAddToDeckList(printing) }, modifier = Modifier.fillMaxWidth()) {
                Text("Add to ${deck.name}'s list without a copy")
            }
        }
    }
}

@Composable
private fun CopyRowItem(row: CopyRow, onEdit: () -> Unit, onMove: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(row.printing?.let(::printingLabel) ?: "A printing Scryfall no longer lists") },
        supportingContent = { Text("${finishName(row.copy.finish)} · ${row.copy.condition.name} · in ${row.location.name}") },
        trailingContent = {
            Box {
                TextButton(onClick = { menu = true }) { Text("Change") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Move") }, onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; onRemove() })
                }
            }
        },
    )
}

@Composable
private fun EditCopyDialog(
    row: CopyRow,
    printings: List<Printing>,
    onSave: (Printing, Finish, Condition) -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = row.printing ?: printings.firstOrNull()
    if (initial == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Can't edit this copy") },
            text = { Text("Scryfall no longer lists any printing of this card. You can still move or remove it.") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        )
        return
    }
    var printing by remember { mutableStateOf(initial) }
    var finish by remember(printing) {
        mutableStateOf(if (row.copy.finish in printing.finishes) row.copy.finish else printing.finishes.minBy { it.ordinal })
    }
    var condition by remember { mutableStateOf(row.copy.condition) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit copy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Printing", printing, printings, ::printingLabel, { printing = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    printing.finishes.sortedBy { it.ordinal }.forEach { option ->
                        FilterChip(selected = option == finish, onClick = { finish = option }, label = { Text(finishName(option)) })
                    }
                }
                ChoicePicker("Condition", condition, Condition.entries, { it.name }, { condition = it })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(printing, finish, condition) }, modifier = Modifier.testTag("confirm")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/card/CardDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.card

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.CardRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.cardDestinations(navController: NavController) {
    composable<CardRoute> { entry ->
        val route = entry.toRoute<CardRoute>()
        CardScreen(
            viewModel = koinViewModel<CardViewModel> { parametersOf(route.oracleId, route.contextContainerId) },
            onBack = { navController.popBackStack() },
        )
    }
}
```

- [ ] **Step 6: Build**

Run: `./gradlew jvmTest :shared:features:compileKotlinIosSimulatorArm64 :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Add card detail: printings, every owned copy and where it is, add copies, and edit, move or remove one"
```

---

### Task 5: The deck screen and Fill missing

A deck's screen: its zones and entries, filled or missing, the format warnings, and the deck actions. Long-pressed entries can be moved, returned or taken off the list. Dismantle sends every card back. Fill missing has its own screen, which suggests the best owned copy for each missing entry.

**Files:**
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckComponents.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckWarningText.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/DeckViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/DeckWarningTextTest.kt`

**Interfaces:**
- Consumes:
  - Task 1: `CardLookup`, `CardInfo`, `CollectionViews.deckZones`, `DeckZone`, `SlotRow`, `UNKNOWN_CARD`, `TestCollection`.
  - Task 2: `DeckRoute`, `FillMissingRoute`, `CardRoute`, `SearchRoute`, `HistoryRoute`, `MoveTarget`, `moveTargets`, `MoveSheet`, `zoneName`, `kindOf`, `cardCount`, `CardImage`, `SectionHeader`, `ChoicePicker`, `TextInputDialog`, `ConfirmDialog`, `ScreenMessage`.
  - M1a: `CollectionLedger`, `CheckDeck`, `DeckWarning`, `ManageContainers` (`rename`, `updateDeck`, `delete`), `ManageSlots.remove`, `MoveCopies`, `ReturnToOrigin`, `DismantleDeck`, `FillMissingSlots` (`suggest`, `fill`, `Suggestion`), `Legality`.
- Produces:
  - `data class DeckScreenState(deck: Container.Deck, zones: List<DeckZone>, warnings: List<DeckWarning>, selected: Set<SlotId>, moveTargets: List<MoveTarget>, folders: List<MoveTarget>, message: String? = null)` with `entryCount`, `missingCount` and `selectedRows`.
  - `class DeckViewModel(deckId: ContainerId, ledger, lookup: CardLookup, checkDeck: CheckDeck, containers: ManageContainers, slots: ManageSlots, moveCopies: MoveCopies, returnToOrigin: ReturnToOrigin, dismantleDeck: DismantleDeck)` with `state`, `retry()`, `toggle(slotId)`, `clearSelection()`, `moveSelected(target, zone)`, `returnSelected()`, `removeSelectedFromList()`, `dismantle(destination: ContainerId?)`, `updateSettings(format, home)`, `rename(name)`, `delete(onDeleted)`, `messageShown()`.
  - `data class FillOption(copy: Copy, location: Container, printing: Printing?)` with `inAnotherDeck`, `data class FillRow(slot: DeckSlot, name: String, options: List<FillOption>, chosen: CopyId?)`, `data class FillMissingState(deck: Container.Deck, rows: List<FillRow>, message: String? = null)` with `chosenCount`.
  - `class FillMissingViewModel(deckId: ContainerId, ledger: CollectionLedger, fillMissing: FillMissingSlots, lookup: CardLookup)` with `state`, `retry()`, `choose(slotId, copyId: CopyId?)`, `confirm(onDone: () -> Unit)`, `messageShown()`.
  - `@Composable DeckScreen(viewModel, onOpenCard: (OracleId) -> Unit, onAddCards: () -> Unit, onFillMissing: () -> Unit, onOpenHistory: () -> Unit, onBack: () -> Unit)`, `@Composable FillMissingScreen(viewModel, onDone: () -> Unit, onBack: () -> Unit)`, `fun describe(warning: DeckWarning): String`.
  - Test tags: the deck menu's button is tagged `deck-menu` and its items `menu-fill-missing`, `menu-dismantle`, `menu-settings`, `menu-rename`, `menu-delete`, `menu-history`; the Fill button `fill`; dialog confirm buttons `confirm`.
  - `fun NavGraphBuilder.deckDestinations(navController: NavController)`. Its `koinViewModel` calls pass `parametersOf(route.deckId)`.

**Rules these encode:**
- **A deck shows its whole list (§6.5).** Every entry appears, filled or missing, with counts. The format's warnings show and never block (§6.3).
- **Selection is by entry.** Move and Return act on the selected entries' copies; missing entries have none, and saying so is the only effect. "Remove from list" drops the entries, and any card in them goes back where it came from first (M1a's `ManageSlots.remove`).
- **Dismantle (§6.5)** sends every card back to its origin, or to one folder the user picks (Unsorted included). The list stays as missing entries. Dismantling a deck with no cards says so.
- **Deck settings** change the format and the home container. The home is where cards added straight into the deck go back to.
- **Fill missing (§6.5)** suggests, for each missing entry, the best free copy (M1a's `FillMissingSlots.suggest` order) and lists copies in other decks separately. Taking one from another deck leaves that deck's entry missing. One copy can fill one entry: choosing it for a second entry takes it off the first. Confirming fills every chosen entry in one batch.

- [ ] **Step 1: Write the failing tests**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/DeckViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DeckViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Atraxa", format = FormatId.COMMANDER)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = DeckViewModel(
        deck.id, app.ledger, app.lookup, app.checkDeck, app.containers, app.slots, app.moveCopies, app.returnToOrigin, app.dismantle,
    )

    private fun loaded(vm: DeckViewModel): DeckScreenState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun showsItsZonesWithMissingEntriesCountsAndWarnings() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, sol.oracleId, sol.id, zone = Zone.COMMANDER)
        app.slots.addMissing(deck.id, bolt.oracleId)
        app.addCopies(deck.id, listOf(AddCopies.Request(sol, Finish.NONFOIL, zone = Zone.COMMANDER)))

        val vm = viewModel()
        advanceUntilIdle()

        val state = loaded(vm)
        assertEquals(listOf(Zone.COMMANDER, Zone.MAIN), state.zones.map { it.zone })
        assertEquals(listOf("Sol Ring"), state.zones[0].rows.map { it.name })
        assertEquals(2, state.entryCount)
        assertEquals(1, state.missingCount)
        assertTrue(state.warnings.any { it is DeckWarning.DeckSize })
    }

    @Test
    fun returnSendsSelectedCardsBackAndLeavesTheirEntriesMissing() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol, containerId = binder.id)))
        app.moveCopies(listOf(CopyId("copy-1")), deck.id)
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(app.state().slotsOf(deck.id).single().id)
        advanceUntilIdle()
        vm.returnSelected()
        advanceUntilIdle()

        assertEquals(binder.id, app.state().copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(1, loaded(vm).missingCount)
        assertEquals(emptySet(), loaded(vm).selected)
    }

    @Test
    fun selectingOnlyMissingEntriesHasNothingToMove() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck))
        app.slots.addMissing(deck.id, bolt.oracleId)
        val vm = viewModel()
        advanceUntilIdle()

        vm.toggle(app.state().slotsOf(deck.id).single().id)
        advanceUntilIdle()
        vm.moveSelected(binder.id, Zone.MAIN)
        advanceUntilIdle()

        assertEquals("Missing entries have no card to move or return.", loaded(vm).message)
    }

    @Test
    fun removingEntriesFromTheListDropsThem() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        app.slots.addMissing(deck.id, bolt.oracleId, count = 2)
        val vm = viewModel()
        advanceUntilIdle()

        app.state().slotsOf(deck.id).forEach { vm.toggle(it.id) }
        advanceUntilIdle()
        vm.removeSelectedFromList()
        advanceUntilIdle()

        assertEquals(emptyList(), app.state().slotsOf(deck.id))
        assertEquals(0, loaded(vm).entryCount)
    }

    @Test
    fun dismantleSendsEveryCardBackAndKeepsTheListAsMissing() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder), ContainerCreated(deck),
            CopyAdded(aCopy(1, printing = sol, containerId = binder.id)), CopyAdded(aCopy(2, printing = bolt, containerId = binder.id)),
        )
        app.moveCopies(listOf(CopyId("copy-1"), CopyId("copy-2")), deck.id)
        val vm = viewModel()
        advanceUntilIdle()

        vm.dismantle(destination = null)
        advanceUntilIdle()

        assertEquals(2, app.state().copiesIn(binder.id).size)
        assertEquals(emptyList(), app.state().copiesIn(deck.id))
        assertEquals(2, loaded(vm).missingCount)
    }

    @Test
    fun dismantlingADeckWithNoCardsSaysSo() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()

        vm.dismantle(destination = null)
        advanceUntilIdle()

        assertEquals("There are no cards in this deck to send back.", loaded(vm).message)
    }

    @Test
    fun settingsChangeTheFormatAndTheHome() = runTest(dispatcher) {
        app.seed(ContainerCreated(binder), ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf("Unsorted", "Binder"), loaded(vm).folders.map { it.container.name })

        vm.updateSettings(FormatId.PAUPER, binder.id)
        advanceUntilIdle()

        val updated = app.state().deck(deck.id)!!
        assertEquals(FormatId.PAUPER to binder.id, updated.format to updated.homeContainerId)
        assertEquals(FormatId.PAUPER, loaded(vm).deck.format)
    }

    @Test
    fun deletingTheDeckReportsBack() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()
        var deleted = false

        vm.delete { deleted = true }
        advanceUntilIdle()

        assertTrue(deleted)
        assertEquals(null, app.state().deck(deck.id))
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FillMissingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val bolt = aPrinting(2, name = "Lightning Bolt")
    private val app = TestCollection(listOf(sol, bolt))
    private val deck = aDeck(1, name = "Atraxa")
    private val otherDeck = aDeck(2, name = "Elves")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = FillMissingViewModel(deck.id, app.ledger, app.fillMissing, app.lookup)

    private fun loaded(vm: FillMissingViewModel): FillMissingState = (vm.state.value as ViewState.Loaded).value

    @Test
    fun suggestsTheBestFreeCopyAndListsCopiesInOtherDecks() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), ContainerCreated(otherDeck), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-2")), otherDeck.id)
        app.slots.addMissing(deck.id, sol.oracleId)
        app.slots.addMissing(deck.id, bolt.oracleId)

        val vm = viewModel()
        advanceUntilIdle()

        val rows = loaded(vm).rows
        assertEquals(listOf("Sol Ring" to CopyId("copy-1"), "Lightning Bolt" to null), rows.map { it.name to it.chosen })
        assertTrue(rows[1].options.single().inAnotherDeck)
        assertEquals("Elves", rows[1].options.single().location.name)
    }

    @Test
    fun oneCopyFillsOneEntry() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), ContainerCreated(otherDeck), CopyAdded(aCopy(2, printing = bolt)))
        app.moveCopies(listOf(CopyId("copy-2")), otherDeck.id)
        app.slots.addMissing(deck.id, bolt.oracleId, count = 2)
        val vm = viewModel()
        advanceUntilIdle()
        val (first, second) = loaded(vm).rows.map { it.slot.id }

        vm.choose(first, CopyId("copy-2"))
        vm.choose(second, CopyId("copy-2"))

        assertEquals(listOf(null, CopyId("copy-2")), loaded(vm).rows.map { it.chosen })
    }

    @Test
    fun confirmFillsTheChosenEntriesInOneBatch() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = viewModel()
        advanceUntilIdle()
        val commitsBefore = app.store.commits
        var done = false

        vm.confirm { done = true }
        advanceUntilIdle()

        assertTrue(done)
        assertEquals(commitsBefore + 1, app.store.commits)
        assertEquals(CopyId("copy-1"), app.state().slotsOf(deck.id).single().copyId)
    }

    @Test
    fun confirmingWithNothingChosenAsksForAChoice() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)))
        app.slots.addMissing(deck.id, sol.oracleId)
        val vm = viewModel()
        advanceUntilIdle()

        vm.choose(loaded(vm).rows.single().slot.id, null)
        vm.confirm { }
        advanceUntilIdle()

        assertEquals("Choose at least one card to fill.", loaded(vm).message)
    }

    @Test
    fun aDeckWithNothingMissingIsEmpty() = runTest(dispatcher) {
        app.seed(ContainerCreated(deck))
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/deck/DeckWarningTextTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.test.Test
import kotlin.test.assertEquals

class DeckWarningTextTest {
    @Test
    fun warningsSayWhatIsWrongInPlainWords() {
        assertEquals("2 cards; this format needs 100.", describe(DeckWarning.DeckSize(2, 100..100)))
        assertEquals("30 cards; this format needs at least 60.", describe(DeckWarning.DeckSize(30, 60..Int.MAX_VALUE)))
        assertEquals("5 copies of Lightning Bolt; the limit is 4.", describe(DeckWarning.TooManyCopies("Lightning Bolt", 5, 4)))
        assertEquals("Sol Ring is banned in this format.", describe(DeckWarning.NotLegal("Sol Ring", Legality.BANNED)))
        assertEquals("Sol Ring is not legal in this format.", describe(DeckWarning.NotLegal("Sol Ring", Legality.NOT_LEGAL)))
        assertEquals("3 commanders; this format allows 1–2.", describe(DeckWarning.CommanderCount(3, 1..2)))
        assertEquals("2 cards in Sideboard, which this format doesn't use.", describe(DeckWarning.ZoneNotInFormat(Zone.SIDEBOARD, 2)))
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `DeckViewModel`, `DeckScreenState`, `FillMissingViewModel`, `FillMissingState` and `describe`.

- [ ] **Step 3: Write the ViewModels and the warning text**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CheckDeck
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionViews
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.domain.collection.DeckZone
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.SlotRow
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.moveTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeckScreenState(
    val deck: Container.Deck,
    val zones: List<DeckZone>,
    val warnings: List<DeckWarning>,
    val selected: Set<SlotId>,
    val moveTargets: List<MoveTarget>,
    /** Unsorted and every folder: the choices for the deck's home and for Dismantle's destination. */
    val folders: List<MoveTarget>,
    val message: String? = null,
) {
    val entryCount: Int get() = zones.sumOf { it.rows.size }
    val missingCount: Int get() = zones.sumOf { it.missing }
    val selectedRows: List<SlotRow> get() = zones.flatMap { it.rows }.filter { it.slot.id in selected }
}

/** A deck's list, filled and missing, its format warnings, and the deck operations (spec §6.3, §6.5). */
class DeckViewModel(
    private val deckId: ContainerId,
    private val ledger: CollectionLedger,
    private val lookup: CardLookup,
    private val checkDeck: CheckDeck,
    private val containers: ManageContainers,
    private val slots: ManageSlots,
    private val moveCopies: MoveCopies,
    private val returnToOrigin: ReturnToOrigin,
    private val dismantleDeck: DismantleDeck,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<DeckScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<DeckScreenState>> = _state.asStateFlow()

    private val selection = MutableStateFlow<Set<SlotId>>(emptySet())
    private val message = MutableStateFlow<String?>(null)
    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    fun toggle(slotId: SlotId) {
        selection.update { if (slotId in it) it - slotId else it + slotId }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    fun moveSelected(target: ContainerId, zone: Zone) = onSelectedCopies { moveCopies(it, target, zone) }

    fun returnSelected() = onSelectedCopies { copies ->
        if (returnToOrigin(copies) == null) message.value = "These cards have nowhere to return to."
    }

    fun removeSelectedFromList() {
        val entries = (_state.value as? ViewState.Loaded)?.value?.selected.orEmpty().toList()
        if (entries.isEmpty()) return
        act {
            slots.remove(entries)
            selection.value = emptySet()
        }
    }

    fun dismantle(destination: ContainerId?) = act {
        if (dismantleDeck(deckId, destination) == null) message.value = "There are no cards in this deck to send back."
    }

    fun updateSettings(format: FormatId, home: ContainerId) = act { containers.updateDeck(deckId, format, home) }

    fun rename(name: String) = act { containers.rename(deckId, name) }

    fun delete(onDeleted: () -> Unit) = act {
        containers.delete(deckId)
        onDeleted()
    }

    fun messageShown() {
        message.value = null
    }

    private fun onSelectedCopies(block: suspend (List<CopyId>) -> Unit) {
        val rows = (_state.value as? ViewState.Loaded)?.value?.selectedRows.orEmpty()
        if (rows.isEmpty()) return
        val copies = rows.mapNotNull { it.copy?.id }
        if (copies.isEmpty()) {
            message.value = "Missing entries have no card to move or return."
            return
        }
        act {
            block(copies)
            selection.value = emptySet()
        }
    }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "That didn't work. Try again."
            }
        }
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            try {
                ledger.current()
                combine(ledger.state.filterNotNull(), selection, message) { collection, selected, note -> Triple(collection, selected, note) }
                    .collectLatest { (collection, selected, note) -> _state.value = build(collection, selected, note) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    private suspend fun build(collection: CollectionState, selected: Set<SlotId>, note: String?): ViewState<DeckScreenState> {
        val deck = collection.deck(deckId) ?: return ViewState.Error(CollectionError.NotFound("This deck"))
        val entries = collection.slotsOf(deckId)
        val fillers = entries.mapNotNull { entry -> entry.copyId?.let { collection.copies[it] } }
        val info = lookup.lookUp(fillers, entries)
        val warnings = try {
            checkDeck(deckId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val targets = moveTargets(collection)
        return ViewState.Loaded(
            DeckScreenState(
                deck = deck,
                zones = CollectionViews.deckZones(collection, deckId, info),
                warnings = warnings,
                selected = selected.filterTo(mutableSetOf()) { id -> entries.any { it.id == id } },
                moveTargets = targets.filter { it.container.id != deckId },
                folders = targets.filter { it.container !is Container.Deck },
                message = note,
            ),
        )
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** An owned copy that could fill a missing entry, and where it is now. */
data class FillOption(val copy: Copy, val location: Container, val printing: Printing?) {
    /** Taking it leaves that deck's entry missing (spec §6.5). */
    val inAnotherDeck: Boolean get() = location is Container.Deck
}

/** One missing entry, the copies that could fill it (the suggested one first), and the user's choice. */
data class FillRow(val slot: DeckSlot, val name: String, val options: List<FillOption>, val chosen: CopyId?)

data class FillMissingState(val deck: Container.Deck, val rows: List<FillRow>, val message: String? = null) {
    val chosenCount: Int get() = rows.count { it.chosen != null }
}

/** Fill missing (spec §6.5): pick an owned copy for each missing entry, then fill them all in one batch. */
class FillMissingViewModel(
    private val deckId: ContainerId,
    private val ledger: CollectionLedger,
    private val fillMissing: FillMissingSlots,
    private val lookup: CardLookup,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<FillMissingState>>(ViewState.Loading)
    val state: StateFlow<ViewState<FillMissingState>> = _state.asStateFlow()

    init {
        load()
    }

    fun retry() = load()

    /** Chooses [copyId] (or nothing) for [slotId]. A copy chosen for another entry is taken off it. */
    fun choose(slotId: SlotId, copyId: CopyId?) {
        val current = loadedValue() ?: return
        _state.value = ViewState.Loaded(
            current.copy(
                rows = current.rows.map { row ->
                    when {
                        row.slot.id == slotId -> row.copy(chosen = copyId)
                        copyId != null && row.chosen == copyId -> row.copy(chosen = null)
                        else -> row
                    }
                },
            ),
        )
    }

    fun confirm(onDone: () -> Unit) {
        val current = loadedValue() ?: return
        val choices = current.rows.mapNotNull { row -> row.chosen?.let { row.slot.id to it } }.toMap()
        if (choices.isEmpty()) {
            _state.value = ViewState.Loaded(current.copy(message = "Choose at least one card to fill."))
            return
        }
        viewModelScope.launch {
            try {
                fillMissing.fill(deckId, choices)
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadedValue()?.let { _state.value = ViewState.Loaded(it.copy(message = e.message ?: "That didn't work. Try again.")) }
            }
        }
    }

    fun messageShown() {
        loadedValue()?.let { _state.value = ViewState.Loaded(it.copy(message = null)) }
    }

    private fun loadedValue(): FillMissingState? = (_state.value as? ViewState.Loaded)?.value

    private fun load() {
        _state.value = ViewState.Loading
        viewModelScope.launch {
            _state.value = try {
                val collection = ledger.current()
                val deck = collection.deck(deckId) ?: throw CollectionError.NotFound("This deck")
                val suggestions = fillMissing.suggest(deckId)
                if (suggestions.isEmpty()) {
                    ViewState.Empty
                } else {
                    val copies = suggestions.flatMap { listOfNotNull(it.best) + it.inOtherDecks }
                    val info = lookup.lookUp(copies, suggestions.map { it.slot })
                    val rows = suggestions.map { suggestion ->
                        FillRow(
                            slot = suggestion.slot,
                            name = info.printingFor(suggestion.slot, filler = null)?.name ?: UNKNOWN_CARD,
                            options = (listOfNotNull(suggestion.best) + suggestion.inOtherDecks).map { copy ->
                                FillOption(copy, collection.containers[copy.containerId] ?: Container.Unsorted, info.printingOf(copy))
                            },
                            chosen = suggestion.best?.id,
                        )
                    }
                    ViewState.Loaded(FillMissingState(deck, rows))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ViewState.Error(e)
            }
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckWarningText.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import dev.edulpn.cardscanner.domain.collection.DeckWarning
import dev.edulpn.cardscanner.features.ui.zoneName

/** A deck warning in plain words (spec §6.3). Warnings never block anything. */
fun describe(warning: DeckWarning): String = when (warning) {
    is DeckWarning.DeckSize -> "${warning.count} cards; this format needs ${needs(warning.allowed)}."
    is DeckWarning.TooManyCopies -> "${warning.count} copies of ${warning.name}; the limit is ${warning.limit}."
    is DeckWarning.NotLegal -> "${warning.name} is ${warning.legality.scryfallName.replace('_', ' ')} in this format."
    is DeckWarning.SideboardTooBig -> "The sideboard has ${warning.count} cards; the limit is ${warning.limit}."
    is DeckWarning.CommanderCount -> "${warning.count} commanders; this format allows ${allows(warning.allowed)}."
    is DeckWarning.SignatureSpellCount -> "${warning.count} signature spells; this format allows ${allows(warning.allowed)}."
    is DeckWarning.OutsideColorIdentity -> "${warning.name} is outside the commander's colors."
    is DeckWarning.ZoneNotInFormat -> "${warning.count} cards in ${zoneName(warning.zone)}, which this format doesn't use."
}

private fun needs(range: IntRange): String = when {
    range.first == range.last -> "${range.first}"
    range.last == Int.MAX_VALUE -> "at least ${range.first}"
    else -> "${range.first}–${range.last}"
}

private fun allows(range: IntRange): String = needs(range)
```

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL. `DeckViewModelTest` 8, `FillMissingViewModelTest` 5, `DeckWarningTextTest` 1.

- [ ] **Step 5: Write the screens and their destinations**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckComponents.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** One choice in a list of radio buttons; the whole row is the touch target. */
@Composable
internal fun ChoiceRow(label: String, selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(label)
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.SlotRow
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ChoicePicker
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.MoveSheet
import dev.edulpn.cardscanner.features.ui.MoveTarget
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.SectionHeader
import dev.edulpn.cardscanner.features.ui.TextInputDialog
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.kindOf
import dev.edulpn.cardscanner.features.ui.zoneName

private enum class DeckDialog { DISMANTLE, SETTINGS, RENAME, DELETE, REMOVE_FROM_LIST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeckScreen(
    viewModel: DeckViewModel,
    onOpenCard: (OracleId) -> Unit,
    onAddCards: () -> Unit,
    onFillMissing: () -> Unit,
    onOpenHistory: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    var dialog by remember { mutableStateOf<DeckDialog?>(null) }
    var moving by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.deck?.name.orEmpty()) },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (loaded != null) {
                        TextButton(onClick = onAddCards) { Text("Add cards") }
                        DeckMenu(onPick = { dialog = it }, onFillMissing = onFillMissing, onOpenHistory = onOpenHistory)
                    }
                },
            )
        },
        bottomBar = {
            if (loaded != null && loaded.selected.isNotEmpty()) {
                BottomAppBar {
                    Text(cardCount(loaded.selectedRows.size), modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
                    TextButton(onClick = { moving = true }) { Text("Move") }
                    TextButton(onClick = viewModel::returnSelected) { Text("Return") }
                    TextButton(onClick = { dialog = DeckDialog.REMOVE_FROM_LIST }) { Text("Remove from list") }
                    TextButton(onClick = viewModel::clearSelection) { Text("Cancel") }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing here.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> DeckContent(current.value, onToggle = viewModel::toggle, onOpenCard = onOpenCard)
            }
        }
    }

    if (moving && loaded != null) {
        MoveSheet(
            title = "Move ${cardCount(loaded.selectedRows.count { !it.isMissing })} to…",
            targets = loaded.moveTargets,
            onMove = { target, zone ->
                moving = false
                viewModel.moveSelected(target, zone)
            },
            onDismiss = { moving = false },
        )
    }
    if (loaded != null) {
        when (dialog) {
            DeckDialog.DISMANTLE -> DismantleDialog(
                deckName = loaded.deck.name,
                folders = loaded.folders,
                onConfirm = { destination ->
                    dialog = null
                    viewModel.dismantle(destination)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.SETTINGS -> DeckSettingsDialog(
                deck = loaded.deck,
                folders = loaded.folders,
                onSave = { format, home ->
                    dialog = null
                    viewModel.updateSettings(format, home)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.RENAME -> TextInputDialog(
                title = "Rename deck",
                label = "Name",
                initial = loaded.deck.name,
                confirmLabel = "Rename",
                onConfirm = {
                    dialog = null
                    viewModel.rename(it)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.DELETE -> ConfirmDialog(
                title = "Delete ${loaded.deck.name}?",
                text = "Its cards go back where they came from, then the deck and its list are deleted. You can undo this.",
                confirmLabel = "Delete",
                onConfirm = {
                    dialog = null
                    viewModel.delete(onDeleted = onBack)
                },
                onDismiss = { dialog = null },
            )
            DeckDialog.REMOVE_FROM_LIST -> ConfirmDialog(
                title = "Remove ${cardCount(loaded.selectedRows.size)} from the list?",
                text = "Cards you have in these entries go back where they came from. You can undo this.",
                confirmLabel = "Remove",
                onConfirm = {
                    dialog = null
                    viewModel.removeSelectedFromList()
                },
                onDismiss = { dialog = null },
            )
            null -> Unit
        }
    }
}

@Composable
private fun DeckMenu(onPick: (DeckDialog) -> Unit, onFillMissing: () -> Unit, onOpenHistory: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("deck-menu")) { Text("More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Fill missing") }, onClick = { open = false; onFillMissing() }, modifier = Modifier.testTag("menu-fill-missing"))
            DropdownMenuItem(text = { Text("Dismantle") }, onClick = { open = false; onPick(DeckDialog.DISMANTLE) }, modifier = Modifier.testTag("menu-dismantle"))
            DropdownMenuItem(text = { Text("Deck settings") }, onClick = { open = false; onPick(DeckDialog.SETTINGS) }, modifier = Modifier.testTag("menu-settings"))
            DropdownMenuItem(text = { Text("Rename deck") }, onClick = { open = false; onPick(DeckDialog.RENAME) }, modifier = Modifier.testTag("menu-rename"))
            DropdownMenuItem(text = { Text("Delete deck") }, onClick = { open = false; onPick(DeckDialog.DELETE) }, modifier = Modifier.testTag("menu-delete"))
            DropdownMenuItem(text = { Text("History") }, onClick = { open = false; onOpenHistory() }, modifier = Modifier.testTag("menu-history"))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeckContent(state: DeckScreenState, onToggle: (SlotId) -> Unit, onOpenCard: (OracleId) -> Unit) {
    val selecting = state.selected.isNotEmpty()
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "summary") {
            Text(
                "${kindOf(state.deck)} · ${cardCount(state.entryCount)} · ${state.missingCount} missing",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        }
        items(state.warnings.map(::describe)) { text ->
            ListItem(
                headlineContent = { Text(text) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            )
        }
        state.zones.forEach { zone ->
            item(key = "zone-${zone.zone.name}") { SectionHeader("${zoneName(zone.zone)} (${zone.rows.size})") }
            if (zone.rows.isEmpty()) {
                item(key = "zone-${zone.zone.name}-empty") { Text("Nothing here yet.", Modifier.padding(horizontal = 16.dp)) }
            }
            items(zone.rows, key = { it.slot.id.value }) { row ->
                SlotRowItem(row, selected = row.slot.id in state.selected, selecting = selecting, onToggle = onToggle, onOpenCard = onOpenCard)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SlotRowItem(
    row: SlotRow,
    selected: Boolean,
    selecting: Boolean,
    onToggle: (SlotId) -> Unit,
    onOpenCard: (OracleId) -> Unit,
) {
    ListItem(
        leadingContent = {
            if (selecting) {
                Checkbox(checked = selected, onCheckedChange = { onToggle(row.slot.id) })
            } else {
                CardImage(row.printing?.thumbnailUrl, row.name, Modifier.width(40.dp))
            }
        },
        headlineContent = { Text(row.name) },
        supportingContent = {
            if (row.isMissing) {
                Text("Missing", color = MaterialTheme.colorScheme.error)
            } else {
                row.printing?.let { Text("${it.setName} · #${it.collectorNumber.value}") }
            }
        },
        colors = if (selected) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else ListItemDefaults.colors(),
        modifier = Modifier.combinedClickable(
            onClick = { if (selecting) onToggle(row.slot.id) else onOpenCard(row.slot.oracleId) },
            onLongClick = { onToggle(row.slot.id) },
        ),
    )
}

@Composable
private fun DismantleDialog(deckName: String, folders: List<MoveTarget>, onConfirm: (ContainerId?) -> Unit, onDismiss: () -> Unit) {
    var destination by remember { mutableStateOf<ContainerId?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dismantle $deckName?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("The list stays, with every card missing, so you can rebuild the deck later.")
                ChoiceRow("Send each card back where it came from", destination == null, onSelect = { destination = null })
                folders.forEach { target ->
                    ChoiceRow(
                        "Move every card to ${target.container.name}",
                        destination == target.container.id,
                        onSelect = { destination = target.container.id },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(destination) }, modifier = Modifier.testTag("confirm")) { Text("Dismantle") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun DeckSettingsDialog(
    deck: Container.Deck,
    folders: List<MoveTarget>,
    onSave: (FormatId, ContainerId) -> Unit,
    onDismiss: () -> Unit,
) {
    var format by remember { mutableStateOf(deck.format) }
    var home by remember {
        mutableStateOf<Container>(folders.firstOrNull { it.container.id == deck.homeContainerId }?.container ?: Container.Unsorted)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Deck settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChoicePicker("Format", format, FormatId.entries, { it.displayName }, { format = it })
                ChoicePicker("Home", home, folders.map { it.container }, { it.name }, { home = it })
                Text(
                    "Cards added straight into this deck go back to its home when you return or dismantle them.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(format, home.id) }, modifier = Modifier.testTag("confirm")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/FillMissingScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FillMissingScreen(viewModel: FillMissingViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let { "Fill missing in ${it.deck.name}" } ?: "Fill missing") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
        bottomBar = {
            if (loaded != null) {
                BottomAppBar {
                    Text("${cardCount(loaded.chosenCount)} chosen", modifier = Modifier.padding(horizontal = 16.dp).weight(1f))
                    Button(
                        onClick = { viewModel.confirm(onDone) },
                        enabled = loaded.chosenCount > 0,
                        modifier = Modifier.padding(end = 16.dp).testTag("fill"),
                    ) {
                        Text("Fill ${cardCount(loaded.chosenCount)}")
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Looking for your copies…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Nothing is missing from this deck.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    items(current.value.rows, key = { it.slot.id.value }) { row ->
                        FillRowItem(row, onChoose = { viewModel.choose(row.slot.id, it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FillRowItem(row: FillRow, onChoose: (CopyId?) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(row.name, style = MaterialTheme.typography.titleMedium)
        if (row.options.isEmpty()) {
            Text("You don't have a copy.", style = MaterialTheme.typography.bodySmall)
        } else {
            row.options.forEach { option ->
                ChoiceRow(optionLabel(option), row.chosen == option.copy.id, onSelect = { onChoose(option.copy.id) })
            }
            ChoiceRow("Leave it missing", row.chosen == null, onSelect = { onChoose(null) })
        }
    }
}

private fun optionLabel(option: FillOption): String {
    val printing = option.printing?.let { "${it.setName} #${it.collectorNumber.value}" } ?: "a printing Scryfall no longer lists"
    return if (option.inAnotherDeck) {
        "Take from ${option.location.name}, leaving it missing there · $printing"
    } else {
        "From ${option.location.name} · $printing"
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/deck/DeckDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.deck

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.DeckRoute
import dev.edulpn.cardscanner.features.FillMissingRoute
import dev.edulpn.cardscanner.features.HistoryRoute
import dev.edulpn.cardscanner.features.SearchRoute
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

fun NavGraphBuilder.deckDestinations(navController: NavController) {
    composable<DeckRoute> { entry ->
        val route = entry.toRoute<DeckRoute>()
        DeckScreen(
            viewModel = koinViewModel<DeckViewModel> { parametersOf(route.deckId) },
            onOpenCard = { navController.navigate(CardRoute(it.value, contextContainerId = route.deckId)) },
            onAddCards = { navController.navigate(SearchRoute(contextContainerId = route.deckId)) },
            onFillMissing = { navController.navigate(FillMissingRoute(route.deckId)) },
            onOpenHistory = { navController.navigate(HistoryRoute) },
            onBack = { navController.popBackStack() },
        )
    }
    composable<FillMissingRoute> { entry ->
        val route = entry.toRoute<FillMissingRoute>()
        FillMissingScreen(
            viewModel = koinViewModel<FillMissingViewModel> { parametersOf(route.deckId) },
            onDone = { navController.popBackStack() },
            onBack = { navController.popBackStack() },
        )
    }
}
```

- [ ] **Step 6: Build**

Run: `./gradlew jvmTest :shared:features:compileKotlinIosSimulatorArm64 :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Add the deck screen with zones, missing entries and warnings, Dismantle and deck settings, and Fill missing"
```

---

### Task 6: Search to card, and the cards that need attention

Search becomes the way into a card: tapping a result opens its card screen, carrying the folder or deck the search was opened from. The "needs attention" screen lists copies whose printing Scryfall no longer lists, and each one opens its card so the user can pick another printing or remove the copy.

**Files:**
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/AttentionDestinations.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionViewModelTest.kt`

**Interfaces:**
- Consumes:
  - Task 1: `CopiesNeedingAttention`, `UNKNOWN_CARD`, `TestCollection`.
  - Task 2: `NeedsAttentionRoute`, `CardRoute`.
  - M0: `CardSearchViewModel`, `CatalogBanner`, `CatalogStatus`, `CatalogStore.printingsOf`; M1a: `CollectionLedger`, `EditCopy` (in the test).
- Produces:
  - `CardSearchScreen(viewModel, catalogStatus, onOpenSettings, onOpenCard: (OracleId) -> Unit = {}, onBack: (() -> Unit)? = null)`: the two new parameters have defaults, so `App.kt` still compiles until Task 7.
  - `data class AttentionRow(copy: Copy, name: String, location: Container, otherPrintings: Int)`.
  - `class NeedsAttentionViewModel(needsAttention: CopiesNeedingAttention, ledger: CollectionLedger, catalog: CatalogStore)` with `state: StateFlow<ViewState<List<AttentionRow>>>` and `retry()`.
  - `@Composable NeedsAttentionScreen(viewModel, onOpenCard: (OracleId) -> Unit, onBack: () -> Unit)`.
  - `fun NavGraphBuilder.attentionDestinations(navController: NavController)`.

**Rules these encode:**
- **A copy needs attention while the catalog lacks its printing** (Task 1). The list redraws on every change, so a copy leaves it as soon as it gets another printing or is removed.
- **Each row says what can be done.** When the card still has printings in the catalog, the user picks one. When it has none, the copy can only be moved or removed.
- **Search results are the way to a card.** The search screen keeps its M0 behaviour and gains a Back button when it was pushed from another screen.

- [ ] **Step 1: Write the failing test**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionViewModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.attention

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class NeedsAttentionViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sol = aPrinting(1, name = "Sol Ring")
    private val deletedSol = aPrinting(2, name = "Sol Ring", oracle = 1) // not in the catalog
    private val orphan = aPrinting(3, name = "Gone Card") // not in the catalog, and neither is any printing of its card
    private val app = TestCollection(listOf(sol))
    private val binder = aFolder(1, name = "Binder")

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = NeedsAttentionViewModel(app.needsAttention, app.ledger, app.catalog)

    @Test
    fun listsCopiesOnPrintingsTheCatalogLacksWithTheCardsName() = runTest(dispatcher) {
        app.seed(
            ContainerCreated(binder),
            CopyAdded(aCopy(1, printing = sol)),
            CopyAdded(aCopy(2, printing = deletedSol, containerId = binder.id)),
            CopyAdded(aCopy(3, printing = orphan)),
        )

        val vm = viewModel()
        advanceUntilIdle()

        val rows = (vm.state.value as ViewState.Loaded).value
        assertEquals(
            listOf(Triple("Sol Ring", "Binder", 1), Triple(UNKNOWN_CARD, "Unsorted", 0)),
            rows.map { Triple(it.name, it.location.name, it.otherPrintings) },
        )
    }

    @Test
    fun pickingAnotherPrintingTakesTheCopyOffTheList() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(2, printing = deletedSol)))
        val vm = viewModel()
        advanceUntilIdle()

        app.editCopy(CopyId("copy-2"), sol) { it.copy(printingId = sol.id) }
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }

    @Test
    fun nothingNeedingAttentionIsEmpty() = runTest(dispatcher) {
        app.seed(CopyAdded(aCopy(1, printing = sol)))
        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(ViewState.Empty, vm.state.value)
    }
}
```

- [ ] **Step 2: Run the test to see it fail**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `NeedsAttentionViewModel` and `AttentionRow`.

- [ ] **Step 3: Write the ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.attention

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.UNKNOWN_CARD
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** A copy whose printing Scryfall no longer lists. [otherPrintings] is how many printings of its card remain. */
data class AttentionRow(val copy: Copy, val name: String, val location: Container, val otherPrintings: Int)

/** Copies on printings the catalog lacks (spec §7.3 step 5): the user picks another printing or removes them. */
class NeedsAttentionViewModel(
    private val needsAttention: CopiesNeedingAttention,
    private val ledger: CollectionLedger,
    private val catalog: CatalogStore,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<List<AttentionRow>>>(ViewState.Loading)
    val state: StateFlow<ViewState<List<AttentionRow>>> = _state.asStateFlow()

    private var watching: Job? = null

    init {
        watch()
    }

    fun retry() {
        if (_state.value is ViewState.Error) watch()
    }

    private fun watch() {
        watching?.cancel()
        _state.value = ViewState.Loading
        watching = viewModelScope.launch {
            try {
                ledger.current()
                ledger.state.filterNotNull().collectLatest { collection -> _state.value = build(collection) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ViewState.Error(e)
            }
        }
    }

    private suspend fun build(collection: CollectionState): ViewState<List<AttentionRow>> {
        val copies = needsAttention()
        if (copies.isEmpty()) return ViewState.Empty
        val remaining = copies.map { it.oracleId }.distinct().associateWith { catalog.printingsOf(it) }
        val rows = copies.map { copy ->
            val printings = remaining[copy.oracleId].orEmpty()
            AttentionRow(copy, printings.firstOrNull()?.name ?: UNKNOWN_CARD, collection.containers[copy.containerId] ?: Container.Unsorted, printings.size)
        }
        return ViewState.Loaded(rows.sortedWith(compareBy({ it.name == UNKNOWN_CARD }, { it.name.lowercase() }, { it.copy.id.value })))
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `NeedsAttentionViewModelTest` 3 tests.

- [ ] **Step 5: Write the screen, its destination, and the search change**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/NeedsAttentionScreen.kt`:

```kotlin
package dev.edulpn.cardscanner.features.attention

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ViewState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NeedsAttentionScreen(viewModel: NeedsAttentionViewModel, onOpenCard: (OracleId) -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Needs attention") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading -> CenteredMessage("Loading…", showProgress = true)
                ViewState.Empty -> CenteredMessage("Every card's printing is in Scryfall's data.")
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "explanation") {
                        Text(
                            "Scryfall no longer lists the printing of these cards. Open one to pick another printing, or remove it.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    items(current.value, key = { it.copy.id.value }) { row ->
                        ListItem(
                            headlineContent = { Text(row.name) },
                            supportingContent = {
                                Text(
                                    "In ${row.location.name} · " +
                                        if (row.otherPrintings > 0) "pick another printing" else "no printing left; you can remove it",
                                )
                            },
                            modifier = Modifier.clickable { onOpenCard(row.copy.oracleId) },
                        )
                    }
                }
            }
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/attention/AttentionDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.attention

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.CardRoute
import dev.edulpn.cardscanner.features.NeedsAttentionRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.attentionDestinations(navController: NavController) {
    composable<NeedsAttentionRoute> {
        NeedsAttentionScreen(
            viewModel = koinViewModel(),
            onOpenCard = { navController.navigate(CardRoute(it.value)) },
            onBack = { navController.popBackStack() },
        )
    }
}
```

In `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/search/CardSearchScreen.kt`:

1. Add the imports `androidx.compose.foundation.clickable` and `dev.edulpn.cardscanner.domain.catalog.OracleId`.
2. Replace the `CardSearchScreen` signature and its `TopAppBar` with:

```kotlin
fun CardSearchScreen(
    viewModel: CardSearchViewModel,
    catalogStatus: CatalogStatus,
    onOpenSettings: () -> Unit,
    onOpenCard: (OracleId) -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
```

```kotlin
            TopAppBar(
                title = { Text("Card search") },
                navigationIcon = { if (onBack != null) TextButton(onClick = onBack) { Text("Back") } },
                actions = { TextButton(onClick = onOpenSettings) { Text("Settings") } },
            )
```

3. Change `is ViewState.Loaded -> SearchResults(current.value)` to `is ViewState.Loaded -> SearchResults(current.value, onOpenCard)`.
4. Replace `SearchResults` and the first line of `SearchResultRow` with:

```kotlin
@Composable
private fun SearchResults(results: List<CardSearchResult>, onOpenCard: (OracleId) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(results, key = { it.oracleId.value }) { SearchResultRow(it, onOpenCard) }
    }
}

@Composable
private fun SearchResultRow(result: CardSearchResult, onOpenCard: (OracleId) -> Unit) {
    val printing = result.printing
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onOpenCard(result.oracleId) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
```

The rest of `SearchResultRow` stays as it is.

- [ ] **Step 6: Build**

Run: `./gradlew jvmTest :shared:features:compileKotlinIosSimulatorArm64 :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL. `CardSearchViewModelTest` still passes unchanged.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Open a card from search, and list the cards whose printing Scryfall no longer lists"
```

---

### Task 7: Wiring: the app shell, navigation and Koin

The collection home becomes the start screen. Every destination from Tasks 2–6 joins one nav graph, the Undo snackbar runs at app level, and Koin learns every new ViewModel and lookup.

**Files:**
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Modify: `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`

**Interfaces:**
- Consumes: every `…Destinations` function (Tasks 2–6), `UndoViewModel`, `Snack`, `LocalSnackbars`, `CardSearchScreen`'s new parameters, `CatalogGate`, `CatalogViewModel`, `SettingsScreen`, and the ViewModel constructors listed in each task's **Produces**.
- Produces: the running app. Its start destination is `ContainerRoute(ContainerId.UNSORTED.value)`.

**Rules these encode:**
- **One snackbar host for the whole app,** above every screen and clear of bottom bars. The Undo snackbar offers Undo for each change. Choosing it undoes that batch; letting it time out dismisses it.
- **Navigation arguments reach ViewModels as Koin parameters** (§4.3): `parametersOf(id)` in the destination, and `viewModel { (id: String) -> … }` in the module.
- **The catalog gate still comes first.** No screen opens before a catalog is usable (M0 behaviour), so names and images resolve.

- [ ] **Step 1: Rewrite the app shell**

Replace `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt` with:

```kotlin
package dev.edulpn.cardscanner.features

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.attention.attentionDestinations
import dev.edulpn.cardscanner.features.card.cardDestinations
import dev.edulpn.cardscanner.features.catalog.CatalogGate
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.changes.UndoViewModel
import dev.edulpn.cardscanner.features.changes.changesDestinations
import dev.edulpn.cardscanner.features.collection.collectionDestinations
import dev.edulpn.cardscanner.features.deck.deckDestinations
import dev.edulpn.cardscanner.features.search.CardSearchScreen
import dev.edulpn.cardscanner.features.settings.SettingsScreen
import dev.edulpn.cardscanner.features.ui.LocalSnackbars
import dev.edulpn.cardscanner.features.ui.ViewState
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun App() {
    MaterialTheme {
        val snackbars = remember { SnackbarHostState() }
        CompositionLocalProvider(LocalSnackbars provides snackbars) {
            Box(Modifier.fillMaxSize()) {
                val catalogViewModel = koinViewModel<CatalogViewModel>()
                val catalogState by catalogViewModel.state.collectAsStateWithLifecycle()
                CatalogGate(
                    state = catalogState,
                    onDownload = catalogViewModel::downloadNow,
                    onRetry = catalogViewModel::retry,
                ) { status ->
                    AppNavHost(catalogStatus = status, onSyncNow = catalogViewModel::syncNow)
                }
                UndoSnackbar(viewModel = koinViewModel(), snackbars = snackbars)
                // Above bottom bars (selection bars, Fill), which are about 80 dp tall.
                SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
            }
        }
    }
}

/** Shows each change with Undo (spec §6.6). Choosing Undo undoes that batch; anything else dismisses it. */
@Composable
private fun UndoSnackbar(viewModel: UndoViewModel, snackbars: SnackbarHostState) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snack = (state as? ViewState.Loaded)?.value ?: return
    LaunchedEffect(snack) {
        val batchId = snack.batchId
        val result = snackbars.showSnackbar(
            message = snack.text,
            actionLabel = if (batchId != null) "Undo" else null,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && batchId != null) viewModel.undo(batchId) else viewModel.dismissed(snack)
    }
}

@Composable
private fun AppNavHost(catalogStatus: CatalogStatus, onSyncNow: () -> Unit) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = ContainerRoute(ContainerId.UNSORTED.value)) {
        collectionDestinations(navController)
        deckDestinations(navController)
        cardDestinations(navController)
        changesDestinations(navController)
        attentionDestinations(navController)
        composable<SearchRoute> { entry ->
            val route = entry.toRoute<SearchRoute>()
            CardSearchScreen(
                viewModel = koinViewModel(),
                catalogStatus = catalogStatus,
                onOpenSettings = { navController.navigate(SettingsRoute) },
                onOpenCard = { navController.navigate(CardRoute(it.value, route.contextContainerId)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(catalogStatus = catalogStatus, onSyncNow = onSyncNow, onBack = { navController.popBackStack() })
        }
    }
}
```

- [ ] **Step 2: Register the ViewModels and lookups**

In `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`:

Add the imports:

```kotlin
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CardLookup
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopiesNeedingAttention
import dev.edulpn.cardscanner.features.attention.NeedsAttentionViewModel
import dev.edulpn.cardscanner.features.card.CardViewModel
import dev.edulpn.cardscanner.features.changes.HistoryViewModel
import dev.edulpn.cardscanner.features.changes.UndoViewModel
import dev.edulpn.cardscanner.features.collection.ContainerViewModel
import dev.edulpn.cardscanner.features.deck.DeckViewModel
import dev.edulpn.cardscanner.features.deck.FillMissingViewModel
```

Add to the end of `domainModule`:

```kotlin
    factoryOf(::CardLookup)
    factoryOf(::CopiesNeedingAttention)
```

Replace `featuresModule` with:

```kotlin
private val featuresModule = module {
    viewModelOf(::CatalogViewModel)
    viewModel { CardSearchViewModel(search = get(), debounce = 250.milliseconds) }
    viewModelOf(::UndoViewModel)
    viewModelOf(::HistoryViewModel)
    viewModelOf(::NeedsAttentionViewModel)
    // Navigation arguments arrive as Koin parameters (spec §4.3).
    viewModel { (containerId: String) ->
        ContainerViewModel(ContainerId(containerId), get(), get(), get(), get(), get(), get(), get())
    }
    viewModel { (deckId: String) ->
        DeckViewModel(ContainerId(deckId), get(), get(), get(), get(), get(), get(), get(), get())
    }
    viewModel { (deckId: String) -> FillMissingViewModel(ContainerId(deckId), get(), get(), get()) }
    viewModel { (oracleId: String, contextContainerId: String?) ->
        CardViewModel(OracleId(oracleId), contextContainerId?.let(::ContainerId), get(), get(), get(), get(), get(), get(), get())
    }
}
```

- [ ] **Step 3: Teach the Koin check about navigation arguments**

In `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`, add the imports `dev.edulpn.cardscanner.domain.catalog.OracleId` and `dev.edulpn.cardscanner.domain.collection.ContainerId`, and add to `extraTypes`:

```kotlin
                ContainerId::class, OracleId::class, // navigation arguments, passed with parametersOf
```

If `verify()` then names another type that is a navigation argument or a compiler-generated constructor parameter, add it here the same way and record it as a deviation.

- [ ] **Step 4: Build and run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL, including `KoinModulesVerificationTest` and the iOS simulator tests.

- [ ] **Step 5: Commit**

```bash
git add shared/features shared/app androidApp
git commit -m "Wire the collection screens: the collection home as start screen, one nav graph, the Undo snackbar and Koin"
```

- [ ] **Step 6: Manual flows on the emulator (orchestrator, after Wave C merges)**

Start the AVD (`~/Library/Android/sdk/emulator/emulator -avd m0_pixel10pro_api37 -no-snapshot-save`), install the debug build (`./gradlew :androidApp:installDebug`), and drive it over adb (`uiautomator dump`, `input tap`, `input text`, `screencap`). Check each flow and note what you saw:

1. The app opens on **Collection**, with an empty Unsorted section, once the catalog is ready.
2. **More → New folder** "Binder" and **More → New deck** "Test deck" (Commander) both appear under "Folders and decks".
3. **Add cards → search "sol ring" → tap the result.** Card detail shows the printings. Pick a foil printing if there is one, and **Add** 2 copies. The snackbar says so, with Undo. **Undo** removes them, and the next snackbar's **Undo** brings them back.
4. On the home, **long-press Sol Ring → Move → Binder**. Both copies leave Unsorted and Binder shows "2 cards".
5. In Binder, **long-press → Return**. The copies go back to Unsorted.
6. In Test deck: **Add cards → search "lightning bolt" → "Add to Test deck's list without a copy"**. Back in the deck, the entry shows as Missing, and the warnings mention the deck size.
7. Add a Lightning Bolt copy to Unsorted from its card screen. Then, in the deck, **More → Fill missing**: the Unsorted copy is suggested. **Fill 1 card** fills the entry.
8. **More → Dismantle → Dismantle.** The card goes back to Unsorted and the entry is Missing again.
9. **More → History** lists every change, newest first. Undoing an old one either works or explains why it can't.
10. Force-stop the app and reopen it. Everything is as it was.

Fix anything that fails before the PR. Then push `m1b/collection-screens` and open the PR (Execution → Stops for the owner).

---

### Task 8: Compose UI tests for move, return, fill and dismantle

Spec §11.2 asks for Compose UI tests of "move and return" and "deck fill and dismantle". These drive the real screens and ViewModels on the JVM (Compose Desktop), over an in-memory collection.

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `shared/features/build.gradle.kts`
- Create: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/TestHost.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt`

**Interfaces:**
- Consumes:
  - Task 3: `ContainerScreen`, `ContainerViewModel`.
  - Task 5: `DeckScreen`, `DeckViewModel`, `FillMissingScreen`, `FillMissingViewModel`, the tags `deck-menu`, `menu-dismantle` and `fill`.
  - Task 2: `LocalSnackbars`, the tags `move-to-<id>` and `confirm`.
  - Task 1: `TestCollection`.
- Produces: `@Composable TestHost(content)` and `Printing.withoutImages()` for later UI tests.

**Rules these encode:**
- **UI tests drive what the user does:** long-press, the selection bar, the move sheet, the deck menu, the dialog's confirm. They assert on the collection itself, not on screen text alone.
- **No network in UI tests.** Test printings drop their image URLs, so no image loader runs.

- [ ] **Step 1: Add the UI test dependencies**

In `gradle/libs.versions.toml`, under `[libraries]`, add:

```toml
compose-ui-test = { module = "org.jetbrains.compose.ui:ui-test", version.ref = "compose-multiplatform" }
kotlinx-coroutines-swing = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-swing", version.ref = "kotlinx-coroutines" }
```

In `shared/features/build.gradle.kts`, add to `jvmTest.dependencies`:

```kotlin
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.coroutines.swing) // Dispatchers.Main for viewModelScope on the desktop
```

- [ ] **Step 2: Write the test host and the failing UI tests**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/TestHost.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.edulpn.cardscanner.domain.catalog.Printing

/** Wraps a screen the way the app shell does: the Material theme, the shared snackbar host and a resumed lifecycle. */
@Composable
fun TestHost(content: @Composable () -> Unit) {
    val owner = remember { ResumedLifecycleOwner() }
    val snackbars = remember { SnackbarHostState() }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalSnackbars provides snackbars) {
        MaterialTheme { content() }
    }
}

private class ResumedLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry.createUnsafe(this)
    override val lifecycle: Lifecycle get() = registry

    init {
        registry.currentState = Lifecycle.State.RESUMED
    }
}

/** The same printing without image URLs, so UI tests never start an image download. */
fun Printing.withoutImages(): Printing = copy(thumbnailUrl = null, imageUrl = null)
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/MoveAndReturnUiTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.features.collection.ContainerScreen
import dev.edulpn.cardscanner.features.collection.ContainerViewModel
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class MoveAndReturnUiTest {
    private val sol = aPrinting(1, name = "Sol Ring").withoutImages()
    private val app = TestCollection(listOf(sol))
    private val binder = aFolder(1, name = "Binder")

    private fun viewModel(id: ContainerId) = ContainerViewModel(
        id, app.ledger, app.lookup, app.needsAttention, app.containers, app.moveCopies, app.returnToOrigin, app.removeCopies,
    )

    @Test
    fun aLongPressSelectsACardAndTheMoveSheetMovesEveryCopyOfIt() = runComposeUiTest {
        runBlocking { app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = sol))) }
        val home = viewModel(ContainerId.UNSORTED)
        setContent {
            TestHost {
                ContainerScreen(
                    home,
                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {},
                    onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = null,
                )
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithText("Sol Ring").performTouchInput { longClick() }
        waitUntilExactlyOneExists(hasText("Move"))
        onNodeWithText("Move").performClick()
        waitUntilExactlyOneExists(hasTestTag("move-to-${binder.id.value}"))
        onNodeWithTag("move-to-${binder.id.value}").performClick()

        waitUntil(timeoutMillis = 5_000) { app.ledger.state.value?.copiesIn(binder.id)?.size == 2 }
        waitUntilDoesNotExist(hasText("Sol Ring"))
    }

    @Test
    fun returnSendsTheSelectedCardsBackWhereTheyCameFrom() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(binder), CopyAdded(aCopy(1, printing = sol)))
            app.moveCopies(listOf(CopyId("copy-1")), binder.id)
        }
        val inBinder = viewModel(binder.id)
        setContent {
            TestHost {
                ContainerScreen(
                    inBinder,
                    onOpenFolder = {}, onOpenDeck = {}, onOpenCard = { _, _ -> }, onAddCards = {},
                    onOpenHistory = {}, onOpenSettings = {}, onOpenNeedsAttention = {}, onBack = {},
                )
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithText("Sol Ring").performTouchInput { longClick() }
        waitUntilExactlyOneExists(hasText("Return"))
        onNodeWithText("Return").performClick()

        waitUntil(timeoutMillis = 5_000) {
            app.ledger.state.value?.copies?.get(CopyId("copy-1"))?.containerId == ContainerId.UNSORTED
        }
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/DeckFillAndDismantleUiTest.kt`:

```kotlin
package dev.edulpn.cardscanner.features.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilExactlyOneExists
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.features.deck.DeckScreen
import dev.edulpn.cardscanner.features.deck.DeckViewModel
import dev.edulpn.cardscanner.features.deck.FillMissingScreen
import dev.edulpn.cardscanner.features.deck.FillMissingViewModel
import dev.edulpn.cardscanner.testing.TestCollection
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DeckFillAndDismantleUiTest {
    private val sol = aPrinting(1, name = "Sol Ring").withoutImages()
    private val bolt = aPrinting(2, name = "Lightning Bolt").withoutImages()
    private val app = TestCollection(listOf(sol, bolt))
    private val deck = aDeck(1, name = "Atraxa")

    @Test
    fun fillMissingSuggestsOwnedCopiesAndFillsTheDeck() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(deck), CopyAdded(aCopy(1, printing = sol)), CopyAdded(aCopy(2, printing = bolt)))
            app.slots.addMissing(deck.id, sol.oracleId)
            app.slots.addMissing(deck.id, bolt.oracleId)
        }
        val viewModel = FillMissingViewModel(deck.id, app.ledger, app.fillMissing, app.lookup)
        var done = false
        setContent { TestHost { FillMissingScreen(viewModel, onDone = { done = true }, onBack = {}) } }

        waitUntilExactlyOneExists(hasText("Fill 2 cards"))
        onNodeWithTag("fill").performClick()

        waitUntil(timeoutMillis = 5_000) { done }
        val state = runBlocking { app.state() }
        assertTrue(state.slotsOf(deck.id).none { it.isMissing })
        assertEquals(emptyList(), state.copiesIn(ContainerId.UNSORTED))
    }

    @Test
    fun dismantleSendsEveryCardBackAndKeepsTheListAsMissing() = runComposeUiTest {
        runBlocking {
            app.seed(ContainerCreated(deck))
            app.addCopies(deck.id, listOf(AddCopies.Request(sol, Finish.NONFOIL), AddCopies.Request(bolt, Finish.NONFOIL)))
        }
        val viewModel = DeckViewModel(
            deck.id, app.ledger, app.lookup, app.checkDeck, app.containers, app.slots, app.moveCopies, app.returnToOrigin, app.dismantle,
        )
        setContent {
            TestHost {
                DeckScreen(viewModel, onOpenCard = {}, onAddCards = {}, onFillMissing = {}, onOpenHistory = {}, onBack = {})
            }
        }

        waitUntilExactlyOneExists(hasText("Sol Ring"))
        onNodeWithTag("deck-menu").performClick()
        waitUntilExactlyOneExists(hasTestTag("menu-dismantle"))
        onNodeWithTag("menu-dismantle").performClick()
        waitUntilExactlyOneExists(hasTestTag("confirm"))
        onNodeWithTag("confirm").performClick()

        waitUntil(timeoutMillis = 5_000) { app.ledger.state.value?.copiesIn(deck.id)?.isEmpty() == true }
        val state = runBlocking { app.state() }
        assertEquals(2, state.copiesIn(ContainerId.UNSORTED).size) // created in the deck, so its home is their origin
        assertEquals(2, state.slotsOf(deck.id).count { it.isMissing })
        waitUntilAtLeastOneExists(hasText("Missing"))
    }
}
```

- [ ] **Step 3: Run the UI tests**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `MoveAndReturnUiTest` 2 and `DeckFillAndDismantleUiTest` 2.

These are the first UI tests in the repo. If they fail for a harness reason rather than app behaviour, make the smallest change to the harness (`TestHost`, the test dependencies) and record it as a deviation. Examples: no Main dispatcher, no lifecycle owner, a test API that differs in this Compose version. Never weaken the assertions on the collection.

Then run `./gradlew jvmTest --console=plain`. Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add gradle/libs.versions.toml shared/features
git commit -m "Add Compose UI tests for move, return, fill missing and dismantle"
```

---

## Done when

- Every task is merged into `m1b/collection-screens`, and `./gradlew check :androidApp:assembleDebug` passes. That includes the Koin verification and the UI tests.
- The manual flows in Task 7 Step 6 work on the emulator.
- The app opens on the collection home, and every M1 flow is reachable from it:
  - folders and decks;
  - card detail with "add copy";
  - move, Return, Fill missing and Dismantle;
  - Undo from the snackbar and from History;
  - the cards that need attention.
- The PR's CI is green and the PR is merged. `docs/hardening-backlog.md` lists every review finding left unfixed.
- The final report lists every deviation from the plan's code and anything left unverified.

## Spec coverage (M1b's part of §12 M1)

| Spec | Where |
|---|---|
| §4.2 one `StateFlow<ViewState<T>>` per ViewModel; routes carry ids | Tasks 2–7 |
| §4.3 navigation arguments as Koin parameters; `verify()` | Task 7 |
| §6.2 copies in one place, origin, finishes limited to the printing | Tasks 3, 4 |
| §6.3 format warnings shown, never blocking | Task 5 |
| §6.5 fill missing, dismantle, move between decks | Tasks 2 (move sheet), 5 |
| §6.6 Undo snackbar on every change; History with undo | Task 2, Task 7 |
| §7.3 step 5 copies on deleted printings ("needs attention") | Tasks 1, 6 |
| §7.9 full card images uncropped | Tasks 2–5 |
| §11.1 errors shown with an action | Tasks 3–6 (messages, Try again) |
| §11.2 UI tests for move and return, deck fill and dismantle | Task 8 |

**M1c** covers the rest of §12 M1:
- Backup and restore (§9).
- WorkManager scheduling of catalog refresh, migrations and daily backup, with the fix for the migration checkpoint that never advances.
- Recovery when `collection.db` fails its invariants on load.
- The Android auto-backup decision (`allowBackup="false"` today).
