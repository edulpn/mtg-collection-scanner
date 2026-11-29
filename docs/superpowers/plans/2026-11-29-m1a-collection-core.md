# M1a Collection Core Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** The collection's domain and storage: copies, containers (Unsorted, folders, decks), deck slots, formats, the change log with undo, the use cases that move cards around (move, return, fill missing, dismantle), `collection.db`, and Scryfall card migrations. All of it is proven by the §11.2 property tests.

**Architecture:**
- **State:** the whole collection lives in memory as a plain `CollectionState` (containers, copies, slots).
- **Events:** every change is a `CollectionEvent`, and `CollectionState.apply` is the only code that changes state. It checks each event's preconditions; the invariants are checked once a whole batch has been applied.
- **Ledger:** `CollectionLedger` is the single writer. It turns one user action into one `Batch`, persists the batch through the `CollectionStore` port, and only then publishes the new state.
- **Undo:** undo applies the batch's inverse events as a new batch. The log is never rewritten.
- **Data:** `SqlCollectionStore` writes each batch's events to `collection.db` tables and appends the batch to the log, all in one transaction.

**Tech stack:** unchanged from M0 (Kotlin 2.4.21, SQLDelight 2.4.1, kotlinx-serialization 1.13.0, coroutines 1.11.0, Koin 4.2.2, Kotest property 6.2.7, Ktor 3.6.2).

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §6.2 refer to it.

**Scope:** spec §12 M1 is split into two plans. Each one produces working, tested software on its own.
- **M1a (this plan):** the domain model, change log, undo, use cases, `collection.db`, Scryfall migrations, and Koin wiring.
- **M1b (next plan):**
  - Screens: collection, folders, decks, card detail with "add copy", the move sheet, Return / Fill missing / Dismantle flows, and the Undo snackbar plus History.
  - Backup and restore (§9).
  - WorkManager scheduling for catalog refresh, Scryfall migrations and daily backup (§7.3, §7.4).

## Global constraints

- **Package and modules.** Package root `dev.edulpn.cardscanner`. New domain code lives in `dev.edulpn.cardscanner.domain.collection`; new data code in `dev.edulpn.cardscanner.data.collection`.
- **Targets and tests.** Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`. Unit tests run with `jvmTest`. Build with JDK 21 (`export JAVA_HOME=$(/usr/libexec/java_home -v 21)`), bytecode target 17.
- **Framework-free modules.** `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines: no Ktor, SQLDelight, Compose, Koin or kotlinx-serialization (§4.2).
- **Koin.** Referenced only in `:shared:app`, `:androidApp` and screen entry points. Every class takes its dependencies as constructor parameters, with no `get()` or `inject()` inside classes (§4.3).
- **Collection invariants (§6.2), enforced by `CollectionState` and never only by the UI:**
  - A copy is in exactly one existing container.
  - A copy fills at most one slot.
  - A copy that fills a slot is inside that slot's deck and is the same card (`oracleId`).
  - Every copy inside a deck fills exactly one of that deck's slots.
  - Folders and decks sit only inside folders, with no cycles.
  - A deck's home is Unsorted or a folder.
- **Finish rule.** A copy's finish is always one of its printing's Scryfall `finishes`. Every path that creates a copy or changes its printing or finish calls `Printing.requireFinish` (§6.2).
- **Quantities.** Quantities are derived from copies and never stored (§6.2).
- **One batch per user action.** Every mutation goes through `CollectionLedger.commit` as exactly one batch. Undo is a new batch of inverse events, and the log is never rewritten (§6.6).
- **Atomic writes.** Database changes for a batch, and the batch's log entry, are written in one transaction (§11.1).
- **`collection.db` is separate from the catalog.** It is never deleted or rebuilt by catalog refreshes. It refers to printings only by id (§7.1).
- **Commits.** Authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- **Branch.** Work happens on branch `m1a/collection-core`, created from `main`. Never commit to `main`.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Collection vocabulary | — | `domain/collection/` (ids, `Copy`, `Container`, `DeckSlot`, `FormatId`, errors), `testing/CollectionFixtures.kt` |
| 2 Events and state | 1 | `domain/collection/CollectionEvent.kt`, `CollectionState.kt` |
| 3 Format rules | 1 | `domain/catalog/` (`Legality`, `ManaColor`, `Printing`), `domain/collection/FormatRules.kt`, `data/catalog/` mappers, `testing/Fixtures.kt` |
| 4 Ledger and undo | 2 | `domain/collection/` (`Batch`, `CollectionPorts`, `CollectionLedger`), `testing/CollectionFakes.kt` |
| 5 Add, edit, remove | 4 | `domain/collection/` (`PlanBuilder`, `MovePlanning`, `AddCopies`, `EditCopy`, `RemoveCopies`) |
| 6 Move, return, fill, dismantle | 5 | `domain/collection/` (`MoveCopies`, `ReturnToOrigin`, `DismantleDeck`, `CopyFinder`, `FillMissingSlots`) |
| 7 Containers, slots, deck check | 3, 5 | `domain/collection/` (`ManageContainers`, `ManageSlots`, `CheckDeck`) |
| 8 Property tests | 6, 7 | `testing/` (`CollectionHarness`, `CollectionActions`), `testing/build.gradle.kts`, `domain/.../CollectionPropertiesTest.kt` |
| 9 `collection.db` store | 4 | `data/build.gradle.kts`, `data/.../collection/` (schema, rows, DTOs, store, driver factory), `androidMain` driver |
| 10 Scryfall migrations | 4, 9 | `domain/collection/ScryfallMigrations.kt`, `data/scryfall/` (client + DTOs), `data/collection/` (source, checkpoint), `testing/MigrationFakes.kt` |
| 11 Wiring and SQL property test | 8, 9, 10 | `data/.../UuidIdGenerator.kt`, `app/` Koin modules, `androidApp` Koin test, `data` jvmTest |

Two of these dependencies aren't obvious:
- Task 7 needs Task 3 because `CheckDeck` uses `DeckRules` and `Printing.legalities`.
- Task 10 needs Task 9 because its checkpoint is stored in `collection.db`.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Task 1.
2. **Wave B:** Tasks 2, 3.
3. **Wave C:** Task 4.
4. **Wave D:** Tasks 5, 9.
5. **Wave E:** Tasks 6, 7, 10.
6. **Wave F:** Task 8.
7. **Wave G:** Task 11.

That's at most three agents at once.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m1a/collection-core`. Copy `local.properties` (`sdk.dir=/Users/edulpn/Library/Android/sdk`) into each worktree. Scratch files go in a per-task directory, never a shared one.
- **The implementing agent follows the task's steps exactly, test first.**
  - It writes the failing test, sees it fail for the stated reason, implements, then sees it pass.
  - If plan code doesn't compile as written (a library API differs), it makes the smallest fix and says so in the commit message, under "Deviations from the plan:".
  - It never weakens or deletes a test.
- **Opt-ins.** Adding `@OptIn(ExperimentalTime::class)` (for `Instant` or `Clock`) or `@OptIn(ExperimentalUuidApi::class)` wherever the compiler asks is an allowed minimal fix.
- **Test counts.** In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **Review gate before merging.**
  - A separate reviewer agent reads the task's diff against this plan and the spec sections it cites.
  - It reports every finding as blocking or minor. Blocking findings go back to the implementer.
  - Minor findings that aren't fixed are written up in `docs/hardening-backlog.md` before the task is marked complete.
- **Merging.**
  - Each passed task is merged into `m1a/collection-core` with `git merge --no-ff`.
  - Then `./gradlew jvmTest` runs on the merged tip before the next wave.
  - The orchestrator resolves conflicts on the branch. Only `testing/` files and `docs/hardening-backlog.md` are likely to conflict.
- **Commits** stay authored as edulpn, with no trailers. Worktrees are removed after their task is merged.

### Stops for the owner

- **The end:**
  1. Push `m1a/collection-core` and open the PR.
  2. A reviewer agent reviews the PR; fix its findings.
  3. Once CI is green, merge without asking (standing rule). Use a local `git merge --no-ff` pushed to `main`, rather than `gh pr merge`, unless the owner has made their email private on GitHub. GitHub's merge would author the merge commit with the owner's real email.

### Usage pacing

Check the 5-hour plan limit before dispatching each wave. If it is near 90%, dispatch nothing new: wait for running agents, update the local `HANDOVER.md`, and resume after the reset.

### Done when

The **Done when** list at the end of this plan is met. The final report lists every deviation from the plan's code, anything left unverified, and the backlog entries added.

---

## File map

```
shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/
    catalog/PrintingAttributes.kt   + Legality, ManaColor                                  (Task 3)
    catalog/Printing.kt             + legalities, colorIdentity                            (Task 3)
    collection/CollectionIds.kt     CopyId, ContainerId, SlotId, BatchId, IdGenerator      (Task 1)
    collection/CopyAttributes.kt    Condition, CopyFlag                                    (Task 1)
    collection/Copy.kt              Copy, Printing.requireFinish                           (Task 1)
    collection/Container.kt         Container (Unsorted, Folder, Deck)                     (Task 1)
    collection/FormatId.kt          FormatId                                               (Task 1)
    collection/DeckSlot.kt          Zone, DeckSlot                                         (Task 1)
    collection/CollectionError.kt   CollectionError                                        (Task 1)
    collection/CollectionEvent.kt   CollectionEvent, inverse()                             (Task 2)
    collection/CollectionState.kt   CollectionState: apply, applyAll, invariants, queries  (Task 2)
    collection/FormatRules.kt       Format, DeckCard, DeckWarning, DeckRules               (Task 3)
    collection/Batch.kt             Batch, BatchSummary                                    (Task 4)
    collection/CollectionPorts.kt   CollectionStore                                        (Task 4)
    collection/CollectionLedger.kt  CollectionLedger                                       (Task 4)
    collection/PlanBuilder.kt       PlanBuilder, plan()                                    (Task 5)
    collection/MovePlanning.kt      moveCopy, fillSlot, bestMissingSlot, returnTarget      (Task 5)
    collection/AddCopies.kt, EditCopy.kt, RemoveCopies.kt                                  (Task 5)
    collection/MoveCopies.kt, ReturnToOrigin.kt, DismantleDeck.kt, CopyFinder.kt,
               FillMissingSlots.kt                                                         (Task 6)
    collection/ManageContainers.kt, ManageSlots.kt, CheckDeck.kt                           (Task 7)
    collection/ScryfallMigrations.kt CardMigration, ports, ApplyScryfallMigrations         (Task 10)
shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/
    CollectionFixtures.kt (Task 1), CollectionFakes.kt (Task 4), CollectionHarness.kt + CollectionActions.kt (Task 8),
    MigrationFakes.kt (Task 10)
shared/data/src/commonMain/
    collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq           (Task 9)
    kotlin/dev/edulpn/cardscanner/data/collection/
        CollectionDriverFactory.kt, CollectionRows.kt, CollectionDtos.kt, SqlCollectionStore.kt   (Task 9)
        ScryfallMigrationSource.kt, SqlMigrationCheckpoint.kt                               (Task 10)
        UuidIdGenerator.kt                                                                  (Task 11)
shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/collection/AndroidCollectionDriverFactory.kt  (Task 9)
```

---
### Task 1: Collection vocabulary

The value objects and entities of §6.1–6.2, without behaviour beyond their own checks. Later tasks build everything on these names.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionIds.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopyAttributes.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Copy.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Container.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FormatId.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/DeckSlot.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionError.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFixtures.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionModelTest.kt`

**Interfaces:**
- Consumes (from M0): `Printing`, `PrintingId`, `OracleId`, `Finish`, `Language`, `Money` in `dev.edulpn.cardscanner.domain.catalog`. Fixture `aPrinting(n, name, oracle, setCode, collectorNumber, releasedAt, isPromo, finishes, isArtSeries)` in `dev.edulpn.cardscanner.testing`.
- Produces:
  - **Ids:** `CopyId(value: String)`, `ContainerId(value: String)` with `ContainerId.UNSORTED`, `SlotId(value: String)`, `BatchId(value: String)`, and `fun interface IdGenerator { fun next(): String }`.
  - **Enums:** `Condition { NM, LP, MP, HP, DMG }`, `CopyFlag { SIGNED, ALTERED, MISPRINT, PROXY }`, `Zone { COMMANDER, SIGNATURE_SPELL, MAIN, SIDEBOARD, MAYBEBOARD }`.
  - **`FormatId`:** `COMMANDER, PAUPER, STANDARD, PIONEER, MODERN, LEGACY, VINTAGE, BRAWL, OATHBREAKER, CASUAL`, each with `displayName: String` and `scryfallKey: String?`.
  - **`Copy`:** `data class Copy(id, printingId, oracleId, finish, condition, language, containerId, originContainerId: ContainerId?, pricePaid: Money?, acquiredOn: String?, notes: String, flags: Set<CopyFlag>, createdAt: Instant)`.
  - **`Printing.requireFinish(finish: Finish): Finish`:** throws `CollectionError.InvalidFinish`.
  - **`Container`:** `sealed interface Container { id; name; parentId: ContainerId?; createdAt: Instant }` with `Container.Unsorted` (data object), `Container.Folder(id, name, parentId, createdAt)` and `Container.Deck(id, name, parentId, createdAt, format: FormatId, homeContainerId: ContainerId = ContainerId.UNSORTED)`.
  - **`DeckSlot`:** `data class DeckSlot(id: SlotId, deckId: ContainerId, zone: Zone, oracleId: OracleId, preferredPrintingId: PrintingId?, copyId: CopyId?)` with `isMissing`.
  - **`CollectionError`:** `sealed class CollectionError : Exception`, with `InvalidFinish(printingId, finish)`, `NotFound(what)`, `InvalidOperation(reason)` and `UndoConflict(reason)`.
  - **Fixtures in `dev.edulpn.cardscanner.testing`:** `aCopy(n, printing, containerId, origin, finish, createdAt)`, `aFolder(n, name, parentId)`, `aDeck(n, name, format, home, parentId)`, `aSlot(n, deckId, oracleId, zone, preferred, copyId)`, `SequentialIds(prefix)` and `FakeClock(now)`.

- [ ] **Step 1: Create the branch**

```bash
git switch main && git pull --ff-only && git switch -c m1a/collection-core
```

- [ ] **Step 2: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionModelTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CollectionModelTest {
    @Test
    fun idsRejectBlankValues() {
        assertFailsWith<IllegalArgumentException> { CopyId(" ") }
        assertFailsWith<IllegalArgumentException> { ContainerId("") }
        assertFailsWith<IllegalArgumentException> { SlotId("") }
        assertFailsWith<IllegalArgumentException> { BatchId("") }
    }

    @Test
    fun unsortedIsTheFixedRoot() {
        assertEquals(ContainerId.UNSORTED, Container.Unsorted.id)
        assertEquals("Unsorted", Container.Unsorted.name)
        assertNull(Container.Unsorted.parentId)
    }

    @Test
    fun containersNeedANameAndCantTakeUnsortedsId() {
        assertFailsWith<IllegalArgumentException> { aFolder(1, name = "  ") }
        assertFailsWith<IllegalArgumentException> { aDeck(1, name = "") }
        assertFailsWith<IllegalArgumentException> {
            Container.Folder(ContainerId.UNSORTED, "Sneaky", parentId = null, createdAt = aFolder(1).createdAt)
        }
    }

    @Test
    fun aDeckGoesHomeToUnsortedByDefault() {
        assertEquals(ContainerId.UNSORTED, aDeck(1).homeContainerId)
    }

    @Test
    fun acquiredDatesMustBeIsoDates() {
        aCopy(1).copy(acquiredOn = "2026-11-29")
        assertFailsWith<IllegalArgumentException> { aCopy(1).copy(acquiredOn = "29/11/2026") }
    }

    @Test
    fun onlyAPrintingsOwnFinishesAreAllowed() {
        val printing = aPrinting(1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
        assertEquals(Finish.FOIL, printing.requireFinish(Finish.FOIL))
        val error = assertFailsWith<CollectionError.InvalidFinish> { printing.requireFinish(Finish.ETCHED) }
        assertEquals(Finish.ETCHED, error.finish)
        assertEquals(printing.id, error.printingId)
    }

    @Test
    fun aSlotWithoutACopyIsMissing() {
        val printing = aPrinting(1)
        val deck = aDeck(1)
        assertTrue(aSlot(1, deck.id, printing.oracleId).isMissing)
        assertFalse(aSlot(2, deck.id, printing.oracleId, copyId = CopyId("copy-1")).isMissing)
    }

    @Test
    fun formatsKnowTheirScryfallLegalityKey() {
        assertEquals("commander", FormatId.COMMANDER.scryfallKey)
        assertEquals("pauper", FormatId.PAUPER.scryfallKey)
        assertNull(FormatId.CASUAL.scryfallKey)
    }
}
```

- [ ] **Step 3: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CopyId`, `Container`, `aCopy` and others.

- [ ] **Step 4: Implement the vocabulary**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionIds.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import kotlin.jvm.JvmInline

/** One physical card the user owns. */
@JvmInline
value class CopyId(val value: String) {
    init { require(value.isNotBlank()) { "Copy id is blank" } }
}

/** Unsorted, a folder or a deck. */
@JvmInline
value class ContainerId(val value: String) {
    init { require(value.isNotBlank()) { "Container id is blank" } }

    companion object {
        /** The single root container, which always exists (spec §6.2). */
        val UNSORTED = ContainerId("unsorted")
    }
}

/** One line of a deck list. */
@JvmInline
value class SlotId(val value: String) {
    init { require(value.isNotBlank()) { "Slot id is blank" } }
}

/** One user action in the change log (spec §6.6). */
@JvmInline
value class BatchId(val value: String) {
    init { require(value.isNotBlank()) { "Batch id is blank" } }
}

/** Source of new unique ids: random UUIDs in the app, a counter in tests. */
fun interface IdGenerator {
    fun next(): String
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopyAttributes.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Card condition, best first. New copies default to [NM] (spec §6.1). */
enum class Condition { NM, LP, MP, HP, DMG }

/** Marks set under "More options" (spec §5.8). */
enum class CopyFlag { SIGNED, ALTERED, MISPRINT, PROXY }
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Copy.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/**
 * One physical card (spec §6.2). Quantities are never stored: they are counts of copies.
 * [oracleId] is copied from the printing, so decks can match copies to slots without the catalog.
 */
data class Copy(
    val id: CopyId,
    val printingId: PrintingId,
    val oracleId: OracleId,
    val finish: Finish,
    val condition: Condition,
    val language: Language,
    val containerId: ContainerId,
    /** Where Return sends it: the container it last moved out of, or its deck's home if it was created in a deck. */
    val originContainerId: ContainerId?,
    val pricePaid: Money?,
    /** ISO-8601 date, `yyyy-MM-dd`. */
    val acquiredOn: String?,
    val notes: String,
    val flags: Set<CopyFlag>,
    val createdAt: Instant,
) {
    init {
        acquiredOn?.let { require(ISO_DATE.matches(it)) { "Copy ${id.value} has a bad acquired date: $it" } }
    }
}

/**
 * Checks that [finish] is one Scryfall lists for this printing (spec §6.2). Every path that creates a copy or changes
 * its printing or finish goes through here, so the rule lives in the domain rather than the UI.
 */
fun Printing.requireFinish(finish: Finish): Finish {
    if (finish !in finishes) throw CollectionError.InvalidFinish(id, finish)
    return finish
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Container.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Where copies live (spec §6.2). */
sealed interface Container {
    val id: ContainerId
    val name: String

    /** The folder this sits in; null at the top level. */
    val parentId: ContainerId?
    val createdAt: Instant

    /** The root. Exactly one exists, and it can't be renamed, moved or deleted. */
    data object Unsorted : Container {
        override val id: ContainerId = ContainerId.UNSORTED
        override val name: String = "Unsorted"
        override val parentId: ContainerId? = null
        override val createdAt: Instant = Instant.fromEpochMilliseconds(0)
    }

    data class Folder(
        override val id: ContainerId,
        override val name: String,
        override val parentId: ContainerId?,
        override val createdAt: Instant,
    ) : Container {
        init { requireValid(id, name) }
    }

    data class Deck(
        override val id: ContainerId,
        override val name: String,
        override val parentId: ContainerId?,
        override val createdAt: Instant,
        val format: FormatId,
        /** Where copies created directly in this deck return to (spec §6.2). */
        val homeContainerId: ContainerId = ContainerId.UNSORTED,
    ) : Container {
        init { requireValid(id, name) }
    }
}

private fun requireValid(id: ContainerId, name: String) {
    require(id != ContainerId.UNSORTED) { "Only Unsorted may use the id ${id.value}" }
    require(name.isNotBlank()) { "Container name is blank" }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FormatId.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** The formats a deck can declare (spec §6.3). [scryfallKey] is the key in Scryfall's `legalities`; Casual has none. */
enum class FormatId(val displayName: String, val scryfallKey: String?) {
    COMMANDER("Commander", "commander"),
    PAUPER("Pauper", "pauper"),
    STANDARD("Standard", "standard"),
    PIONEER("Pioneer", "pioneer"),
    MODERN("Modern", "modern"),
    LEGACY("Legacy", "legacy"),
    VINTAGE("Vintage", "vintage"),
    BRAWL("Brawl", "brawl"),
    OATHBREAKER("Oathbreaker", "oathbreaker"),
    CASUAL("Casual", null),
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/DeckSlot.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Deck zones (spec §6.3). Which ones a deck uses depends on its format. */
enum class Zone { COMMANDER, SIGNATURE_SPELL, MAIN, SIDEBOARD, MAYBEBOARD }

/**
 * One line of a deck list: a card the deck wants, optionally a preferred printing, and the copy filling it.
 * A slot with no copy is **missing** (spec §6.2).
 */
data class DeckSlot(
    val id: SlotId,
    val deckId: ContainerId,
    val zone: Zone,
    val oracleId: OracleId,
    val preferredPrintingId: PrintingId?,
    val copyId: CopyId?,
) {
    val isMissing: Boolean get() = copyId == null
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionError.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Domain failures the UI shows with an action the user can take (spec §11.1). */
sealed class CollectionError(message: String) : Exception(message) {
    class InvalidFinish(val printingId: PrintingId, val finish: Finish) :
        CollectionError("That printing doesn't come in ${finish.scryfallName}.")

    class NotFound(what: String) : CollectionError("$what no longer exists.")

    /** The action would break a rule of the collection model; the message says which. */
    class InvalidOperation(reason: String) : CollectionError(reason)

    class UndoConflict(reason: String) : CollectionError("Can't undo this: $reason")
}
```

- [ ] **Step 5: Add the shared fixtures**

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFixtures.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.IdGenerator
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private val FIXTURE_TIME = Instant.fromEpochSeconds(1_700_000_000)

fun aCopy(
    n: Int,
    printing: Printing = aPrinting(n),
    containerId: ContainerId = ContainerId.UNSORTED,
    origin: ContainerId? = null,
    finish: Finish = printing.finishes.first(),
    createdAt: Instant = Instant.fromEpochSeconds(FIXTURE_TIME.epochSeconds + n),
): Copy = Copy(
    id = CopyId("copy-$n"),
    printingId = printing.id,
    oracleId = printing.oracleId,
    finish = finish,
    condition = Condition.NM,
    language = printing.language,
    containerId = containerId,
    originContainerId = origin,
    pricePaid = null,
    acquiredOn = null,
    notes = "",
    flags = emptySet(),
    createdAt = createdAt,
)

fun aFolder(n: Int, name: String = "Folder $n", parentId: ContainerId? = null): Container.Folder =
    Container.Folder(ContainerId("folder-$n"), name, parentId, FIXTURE_TIME)

fun aDeck(
    n: Int,
    name: String = "Deck $n",
    format: FormatId = FormatId.CASUAL,
    home: ContainerId = ContainerId.UNSORTED,
    parentId: ContainerId? = null,
): Container.Deck = Container.Deck(ContainerId("deck-$n"), name, parentId, FIXTURE_TIME, format, home)

fun aSlot(
    n: Int,
    deckId: ContainerId,
    oracleId: OracleId,
    zone: Zone = Zone.MAIN,
    preferred: PrintingId? = null,
    copyId: CopyId? = null,
): DeckSlot = DeckSlot(SlotId("slot-$n"), deckId, zone, oracleId, preferred, copyId)

/** Ids `prefix-1`, `prefix-2`, … so tests can predict them. */
class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var counter = 0
    override fun next(): String = "$prefix-${++counter}"
}

class FakeClock(var now: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
    override fun now(): Instant = now
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `CollectionModelTest` runs 8 tests with 0 failures, and the 26 earlier domain tests still pass.

- [ ] **Step 7: Commit**

```bash
git add shared/domain/src shared/testing/src
git commit -m "Add the collection vocabulary: copies, containers, deck slots and formats"
```

---

### Task 2: Events and the collection state

`CollectionState` is the only code that changes the collection. Each event carries enough to be inverted (§6.6).

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionEvent.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionState.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionStateTest.kt`

**Interfaces:**
- Consumes: Task 1's types and fixtures.
- Produces:
  - **`sealed interface CollectionEvent`:**
    - `CopyAdded(copy)` and `CopyRemoved(copy)`.
    - `CopyMoved(copyId, from, to, originBefore, originAfter)`.
    - `CopyEdited(before, after)`.
    - `SlotAdded(slot)`, `SlotRemoved(slot)` and `SlotEdited(before, after)`.
    - `SlotFilled(slotId, copyId)` and `SlotCleared(slotId, copyId)`.
    - `ContainerCreated(container)`, `ContainerEdited(before, after)` and `ContainerDeleted(container)`.
    - `fun CollectionEvent.inverse(): CollectionEvent`.
  - **`data class CollectionState(containers: Map<ContainerId, Container>, copies: Map<CopyId, Copy>, slots: Map<SlotId, DeckSlot>)`:**
    - Mutation and checks:
      - `apply(event)` throws `CollectionError.InvalidOperation` on a failed precondition.
      - `applyAll(events)` applies them all, then checks the invariants.
      - `checkInvariants()`.
    - Queries:
      - `copiesIn(containerId): List<Copy>` and `slotsOf(deckId): List<DeckSlot>`.
      - `slotFilledBy(copyId): DeckSlot?`.
      - `childrenOf(parentId: ContainerId?): List<Container>`.
      - `deck(id): Container.Deck?`.
      - `quantitiesIn(containerId): Map<OracleId, Int>`.
    - `CollectionState.EMPTY`, which holds only Unsorted.

**Events beyond the spec's list:** `SlotRemoved` and `SlotEdited` are added to §6.6's list. Without them, `SlotAdded` couldn't be inverted, and a slot's zone or preferred printing couldn't change.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionStateTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CollectionStateTest {
    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Mono-Red")
    private val looseSol = aCopy(1, printing = sol)
    private val deckBolt = aCopy(2, printing = bolt, containerId = deck.id, origin = binder.id)
    private val boltSlot = aSlot(1, deck.id, bolt.oracleId, copyId = deckBolt.id)
    private val missingSol = aSlot(2, deck.id, sol.oracleId)

    /** Unsorted, a folder and a deck; one loose copy; one deck copy filling its slot; one missing slot. */
    private val state = CollectionState.EMPTY.applyAll(
        listOf(
            ContainerCreated(binder),
            ContainerCreated(deck),
            CopyAdded(looseSol),
            CopyAdded(deckBolt),
            SlotAdded(boltSlot.copy(copyId = null)),
            SlotFilled(boltSlot.id, deckBolt.id),
            SlotAdded(missingSol),
        ),
    )

    @Test
    fun theFixtureStateIsValid() {
        state.checkInvariants()
        assertEquals(listOf(looseSol), state.copiesIn(ContainerId.UNSORTED))
        assertEquals(boltSlot, state.slotFilledBy(deckBolt.id))
        assertEquals(deck, state.deck(deck.id))
    }

    @Test
    fun everyEventIsUndoneByItsInverse() {
        val events = listOf(
            CopyAdded(aCopy(3, printing = sol, containerId = binder.id)),
            CopyRemoved(looseSol),
            CopyMoved(looseSol.id, from = ContainerId.UNSORTED, to = binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            CopyEdited(looseSol, looseSol.copy(condition = Condition.LP, notes = "corner wear")),
            SlotAdded(aSlot(3, deck.id, bolt.oracleId)),
            SlotRemoved(missingSol),
            SlotEdited(missingSol, missingSol.copy(zone = Zone.SIDEBOARD)),
            SlotCleared(boltSlot.id, deckBolt.id),
            ContainerCreated(aFolder(2)),
            ContainerEdited(binder, binder.copy(name = "Trade binder")),
        )
        events.forEach { event ->
            assertEquals(state, state.apply(event).apply(event.inverse()), "inverse of $event")
        }
        val filled = state.apply(SlotCleared(boltSlot.id, deckBolt.id))
        assertEquals(filled, filled.apply(SlotFilled(boltSlot.id, deckBolt.id)).apply(SlotFilled(boltSlot.id, deckBolt.id).inverse()))
        val empty = state.apply(ContainerCreated(aFolder(3)))
        assertEquals(empty, empty.apply(ContainerDeleted(aFolder(3))).apply(ContainerDeleted(aFolder(3)).inverse()))
    }

    @Test
    fun staleEventsAreRejected() {
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyMoved(looseSol.id, from = binder.id, to = ContainerId.UNSORTED, originBefore = null, originAfter = binder.id))
        }
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyEdited(looseSol.copy(notes = "not what it is"), looseSol.copy(notes = "x")))
        }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(CopyAdded(looseSol)) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(CopyRemoved(deckBolt)) } // still fills a slot
    }

    @Test
    fun editsCantMoveACopy() {
        assertFailsWith<CollectionError.InvalidOperation> {
            state.apply(CopyEdited(looseSol, looseSol.copy(containerId = binder.id)))
        }
    }

    @Test
    fun aCopyInADeckMustFillOneOfItsSlots() {
        val moveIn = CopyMoved(looseSol.id, from = ContainerId.UNSORTED, to = deck.id, originBefore = null, originAfter = ContainerId.UNSORTED)
        assertFailsWith<CollectionError.InvalidOperation> { state.applyAll(listOf(moveIn)) }
        state.applyAll(listOf(moveIn, SlotFilled(missingSol.id, looseSol.id))).checkInvariants()
    }

    @Test
    fun aCopyFillsAtMostOneSlotAndOnlyForItsOwnCard() {
        val secondBoltSlot = aSlot(4, deck.id, bolt.oracleId)
        val withSlot = state.apply(SlotAdded(secondBoltSlot))
        assertFailsWith<CollectionError.InvalidOperation> { withSlot.apply(SlotFilled(secondBoltSlot.id, deckBolt.id)) }
        val cleared = state.apply(SlotCleared(boltSlot.id, deckBolt.id))
        assertFailsWith<CollectionError.InvalidOperation> { cleared.apply(SlotFilled(missingSol.id, deckBolt.id)) }
    }

    @Test
    fun onlyEmptyContainersCanBeDeleted() {
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerDeleted(deck)) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerDeleted(Container.Unsorted)) }
        val child = aFolder(2, parentId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(child)).apply(ContainerDeleted(binder)) }
    }

    @Test
    fun containerTreesStayValid() {
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(aFolder(2, parentId = deck.id))) }
        val child = aFolder(2, parentId = binder.id)
        val nested = state.apply(ContainerCreated(child))
        assertFailsWith<CollectionError.InvalidOperation> { nested.apply(ContainerEdited(binder, binder.copy(parentId = child.id))) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerCreated(aDeck(2, home = deck.id))) }
        assertFailsWith<CollectionError.InvalidOperation> { state.apply(ContainerEdited(binder, aDeck(9).copy(id = binder.id))) }
        assertEquals(listOf<Container>(binder, deck), state.childrenOf(null))
    }

    @Test
    fun quantitiesAreCountedFromCopies() {
        val more = state.apply(CopyAdded(aCopy(5, printing = sol))).apply(CopyAdded(aCopy(6, printing = bolt)))
        assertEquals(mapOf(sol.oracleId to 2, bolt.oracleId to 1), more.quantitiesIn(ContainerId.UNSORTED))
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CollectionState` and `CollectionEvent`.

- [ ] **Step 3: Implement the events**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionEvent.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Change-log events (spec §6.6). Each carries enough to be inverted, so undo never needs anything else. */
sealed interface CollectionEvent {
    data class CopyAdded(val copy: Copy) : CollectionEvent

    data class CopyRemoved(val copy: Copy) : CollectionEvent

    /** Moves change only container and origin; [originBefore] and [originAfter] make the move invertible. */
    data class CopyMoved(
        val copyId: CopyId,
        val from: ContainerId,
        val to: ContainerId,
        val originBefore: ContainerId?,
        val originAfter: ContainerId?,
    ) : CollectionEvent

    /** Any change except container and origin. */
    data class CopyEdited(val before: Copy, val after: Copy) : CollectionEvent

    /** Slots are always added missing, then filled with [SlotFilled]. */
    data class SlotAdded(val slot: DeckSlot) : CollectionEvent

    /** Only missing slots can be removed. */
    data class SlotRemoved(val slot: DeckSlot) : CollectionEvent

    /** Zone, card or preferred printing; never the deck or the filling copy. */
    data class SlotEdited(val before: DeckSlot, val after: DeckSlot) : CollectionEvent

    data class SlotFilled(val slotId: SlotId, val copyId: CopyId) : CollectionEvent

    data class SlotCleared(val slotId: SlotId, val copyId: CopyId) : CollectionEvent

    data class ContainerCreated(val container: Container) : CollectionEvent

    data class ContainerEdited(val before: Container, val after: Container) : CollectionEvent

    /** Only empty containers can be deleted: no copies, slots, child containers or decks using it as home. */
    data class ContainerDeleted(val container: Container) : CollectionEvent
}

/** The event that exactly reverses this one. Undo applies a batch's inverses in reverse order (spec §6.6). */
fun CollectionEvent.inverse(): CollectionEvent = when (this) {
    is CollectionEvent.CopyAdded -> CollectionEvent.CopyRemoved(copy)
    is CollectionEvent.CopyRemoved -> CollectionEvent.CopyAdded(copy)
    is CollectionEvent.CopyMoved -> CollectionEvent.CopyMoved(copyId, from = to, to = from, originBefore = originAfter, originAfter = originBefore)
    is CollectionEvent.CopyEdited -> CollectionEvent.CopyEdited(before = after, after = before)
    is CollectionEvent.SlotAdded -> CollectionEvent.SlotRemoved(slot)
    is CollectionEvent.SlotRemoved -> CollectionEvent.SlotAdded(slot)
    is CollectionEvent.SlotEdited -> CollectionEvent.SlotEdited(before = after, after = before)
    is CollectionEvent.SlotFilled -> CollectionEvent.SlotCleared(slotId, copyId)
    is CollectionEvent.SlotCleared -> CollectionEvent.SlotFilled(slotId, copyId)
    is CollectionEvent.ContainerCreated -> CollectionEvent.ContainerDeleted(container)
    is CollectionEvent.ContainerEdited -> CollectionEvent.ContainerEdited(before = after, after = before)
    is CollectionEvent.ContainerDeleted -> CollectionEvent.ContainerCreated(container)
}
```

- [ ] **Step 4: Implement the state**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionState.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved

/**
 * The whole collection as plain data, and the only place events change it (spec §6.2, §6.6).
 *
 * [apply] checks one event's preconditions against the current state, so a stale event (one whose "before" no longer
 * matches) is rejected; that is what makes undo refuse when later changes depend on a batch. [applyAll] also checks
 * the invariants, but only after the whole batch, because a batch passes through intermediate states (a copy moved
 * into a deck before it fills a slot).
 */
data class CollectionState(
    val containers: Map<ContainerId, Container>,
    val copies: Map<CopyId, Copy>,
    val slots: Map<SlotId, DeckSlot>,
) {
    fun apply(event: CollectionEvent): CollectionState = when (event) {
        is CopyAdded -> {
            ensure(event.copy.id !in copies) { "Card ${event.copy.id.value} already exists." }
            ensure(event.copy.containerId in containers) { "Container ${event.copy.containerId.value} doesn't exist." }
            copy(copies = copies + (event.copy.id to event.copy))
        }
        is CopyRemoved -> {
            ensure(copies[event.copy.id] == event.copy) { "Card ${event.copy.id.value} changed since." }
            ensure(slotFilledBy(event.copy.id) == null) { "Card ${event.copy.id.value} still fills a deck slot." }
            copy(copies = copies - event.copy.id)
        }
        is CopyMoved -> {
            val current = copies[event.copyId]
            ensure(current != null) { "Card ${event.copyId.value} doesn't exist." }
            current!!
            ensure(current.containerId == event.from && current.originContainerId == event.originBefore) {
                "Card ${event.copyId.value} moved since."
            }
            ensure(event.to in containers) { "Container ${event.to.value} doesn't exist." }
            copy(copies = copies + (event.copyId to current.copy(containerId = event.to, originContainerId = event.originAfter)))
        }
        is CopyEdited -> {
            ensure(copies[event.before.id] == event.before) { "Card ${event.before.id.value} changed since." }
            ensure(
                event.after.id == event.before.id &&
                    event.after.containerId == event.before.containerId &&
                    event.after.originContainerId == event.before.originContainerId,
            ) { "An edit can't move a card." }
            copy(copies = copies + (event.after.id to event.after))
        }
        is SlotAdded -> {
            ensure(event.slot.id !in slots) { "Slot ${event.slot.id.value} already exists." }
            ensure(containers[event.slot.deckId] is Container.Deck) { "Slots belong to decks." }
            ensure(event.slot.isMissing) { "Slots are added empty, then filled." }
            copy(slots = slots + (event.slot.id to event.slot))
        }
        is SlotRemoved -> {
            ensure(slots[event.slot.id] == event.slot) { "Slot ${event.slot.id.value} changed since." }
            ensure(event.slot.isMissing) { "Only missing slots can be removed." }
            copy(slots = slots - event.slot.id)
        }
        is SlotEdited -> {
            ensure(slots[event.before.id] == event.before) { "Slot ${event.before.id.value} changed since." }
            ensure(
                event.after.id == event.before.id &&
                    event.after.deckId == event.before.deckId &&
                    event.after.copyId == event.before.copyId,
            ) { "A slot edit can't change its deck or card copy." }
            event.after.copyId?.let { filler ->
                ensure(copies[filler]?.oracleId == event.after.oracleId) { "The slot's card must match the copy filling it." }
            }
            copy(slots = slots + (event.after.id to event.after))
        }
        is SlotFilled -> {
            val slot = slots[event.slotId]
            ensure(slot != null && slot.isMissing) { "Slot ${event.slotId.value} isn't missing." }
            val filler = copies[event.copyId]
            ensure(filler != null) { "Card ${event.copyId.value} doesn't exist." }
            ensure(slotFilledBy(event.copyId) == null) { "Card ${event.copyId.value} already fills a slot." }
            ensure(filler!!.oracleId == slot!!.oracleId) { "That card can't fill this slot." }
            copy(slots = slots + (slot.id to slot.copy(copyId = event.copyId)))
        }
        is SlotCleared -> {
            val slot = slots[event.slotId]
            ensure(slot != null && slot.copyId == event.copyId) { "Slot ${event.slotId.value} changed since." }
            copy(slots = slots + (slot!!.id to slot.copy(copyId = null)))
        }
        is ContainerCreated -> {
            val container = event.container
            ensure(container !is Container.Unsorted && container.id !in containers) { "Container ${container.id.value} already exists." }
            ensureValidPlacement(container)
            copy(containers = containers + (container.id to container))
        }
        is ContainerEdited -> {
            ensure(containers[event.before.id] == event.before) { "Container ${event.before.id.value} changed since." }
            ensure(event.before !is Container.Unsorted) { "Unsorted can't be changed." }
            ensure(event.after.id == event.before.id && event.after::class == event.before::class) {
                "A folder can't become a deck, or the other way round."
            }
            ensureValidPlacement(event.after)
            copy(containers = containers + (event.after.id to event.after))
        }
        is ContainerDeleted -> {
            val container = event.container
            ensure(container !is Container.Unsorted) { "Unsorted can't be deleted." }
            ensure(containers[container.id] == container) { "Container ${container.id.value} changed since." }
            ensure(copies.values.none { it.containerId == container.id }) { "${container.name} still holds cards." }
            ensure(slots.values.none { it.deckId == container.id }) { "${container.name} still has deck slots." }
            ensure(containers.values.none { it.parentId == container.id }) { "${container.name} still holds folders or decks." }
            ensure(containers.values.none { it is Container.Deck && it.homeContainerId == container.id }) {
                "${container.name} is still a deck's home."
            }
            copy(containers = containers - container.id)
        }
    }

    /** Applies a whole batch, then checks the invariants on the result. */
    fun applyAll(events: List<CollectionEvent>): CollectionState =
        events.fold(this) { state, event -> state.apply(event) }.also { it.checkInvariants() }

    /** The §6.2 invariants. Throws [CollectionError.InvalidOperation] naming the first one broken. */
    fun checkInvariants() {
        ensure(containers[ContainerId.UNSORTED] == Container.Unsorted) { "Unsorted is missing." }
        copies.values.forEach { copy ->
            ensure(copy.containerId in containers) { "Card ${copy.id.value} is in a container that doesn't exist." }
        }
        val fillers = slots.values.mapNotNull { it.copyId }
        ensure(fillers.size == fillers.toSet().size) { "A card fills two deck slots." }
        slots.values.forEach { slot ->
            ensure(containers[slot.deckId] is Container.Deck) { "Slot ${slot.id.value} isn't in a deck." }
            slot.copyId?.let { filler ->
                val copy = copies[filler]
                ensure(copy != null && copy.containerId == slot.deckId && copy.oracleId == slot.oracleId) {
                    "Slot ${slot.id.value} is filled by a card that isn't in its deck."
                }
            }
        }
        val filled = fillers.toSet()
        copies.values.forEach { copy ->
            if (containers[copy.containerId] is Container.Deck) {
                ensure(copy.id in filled) { "Card ${copy.id.value} is in a deck without filling a slot." }
            }
        }
        containers.values.forEach { ensureValidPlacement(it) }
    }

    fun copiesIn(containerId: ContainerId): List<Copy> =
        copies.values.filter { it.containerId == containerId }.sortedBy { it.id.value }

    fun slotsOf(deckId: ContainerId): List<DeckSlot> =
        slots.values.filter { it.deckId == deckId }.sortedBy { it.id.value }

    fun slotFilledBy(copyId: CopyId): DeckSlot? = slots.values.firstOrNull { it.copyId == copyId }

    /** Folders and decks directly inside [parentId] (top level when null), by name. Unsorted is never listed. */
    fun childrenOf(parentId: ContainerId?): List<Container> =
        containers.values.filter { it !is Container.Unsorted && it.parentId == parentId }.sortedBy { it.name.lowercase() }

    fun deck(id: ContainerId): Container.Deck? = containers[id] as? Container.Deck

    /** How many copies of each card [containerId] holds: derived, never stored (spec §6.2). */
    fun quantitiesIn(containerId: ContainerId): Map<OracleId, Int> =
        copiesIn(containerId).groupingBy { it.oracleId }.eachCount()

    private fun ensureValidPlacement(container: Container) {
        container.parentId?.let { parent ->
            ensure(containers[parent] is Container.Folder) { "${container.name} can only sit inside a folder." }
            var ancestor: ContainerId? = parent
            var steps = 0
            while (ancestor != null && steps <= containers.size) {
                ensure(ancestor != container.id) { "A folder can't sit inside itself." }
                ancestor = containers[ancestor]?.parentId
                steps++
            }
        }
        if (container is Container.Deck) {
            val home = containers[container.homeContainerId]
            ensure(home is Container.Folder || home is Container.Unsorted) { "A deck's home must be a folder or Unsorted." }
        }
    }

    companion object {
        /** A new collection: Unsorted and nothing else. */
        val EMPTY = CollectionState(mapOf(ContainerId.UNSORTED to Container.Unsorted), emptyMap(), emptyMap())
    }
}

private inline fun ensure(condition: Boolean, reason: () -> String) {
    if (!condition) throw CollectionError.InvalidOperation(reason())
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `CollectionStateTest` runs 9 tests with 0 failures.

- [ ] **Step 6: Commit**

```bash
git add shared/domain/src
git commit -m "Add collection events and the state they apply to, with the deck and folder invariants"
```

---
### Task 3: Format rules and card legality

Formats are a domain type (§6.3): each declares its zones, deck size, copy limits and legality key. Violations are **warnings** that never block anything. The rules need each card's Scryfall legalities and color identity, which the catalog already stores but `Printing` doesn't expose yet.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/PrintingAttributes.kt` (add `Legality`, `ManaColor`)
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Printing.kt` (add `legalities`, `colorIdentity`)
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapper.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogRowMapping.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt` (`aPrinting` parameters)
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FormatRules.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/DeckRulesTest.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapperTest.kt` (append)
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt` (append)

**Interfaces:**
- Consumes: Task 1's `FormatId` and `Zone`. M0's `Printing`, `ScryfallCardMapper`, `CatalogRowMapping`, `SqlCatalogStoreTest.row()` and `ScryfallFixtures` (`SOL_RING` with legalities `commander: legal`, `vintage: restricted`, `pauper: not_legal`; `DELVER` with color identity `["U"]`).
- Produces:
  - **Catalog types:**
    - `enum class Legality(scryfallName) { LEGAL, NOT_LEGAL, RESTRICTED, BANNED }` with `fromScryfall(name): Legality?`.
    - `enum class ManaColor(symbol: Char) { WHITE, BLUE, BLACK, RED, GREEN }` with `parse(letters: String): Set<ManaColor>`.
    - `Printing.legalities: Map<String, Legality> = emptyMap()` and `Printing.colorIdentity: Set<ManaColor> = emptySet()`.
  - **Rules types:**
    - `data class Format(id, zones, deckSize: IntRange?, countedZones, copyLimit: Int?, sideboardLimit: Int?, commanderCount: IntRange?, signatureSpellCount: IntRange?, checksColorIdentity: Boolean)` with `Format.of(id: FormatId)`.
    - `data class DeckCard(oracleId, name, typeLine, zone, legality: Legality?, colorIdentity: Set<ManaColor>)`.
    - `sealed interface DeckWarning`, with `DeckSize`, `TooManyCopies`, `NotLegal`, `SideboardTooBig`, `CommanderCount`, `SignatureSpellCount`, `OutsideColorIdentity` and `ZoneNotInFormat`.
    - `object DeckRules { fun warnings(format: Format, cards: List<DeckCard>): List<DeckWarning>; fun isBasicLand(typeLine: String): Boolean }`.
  - **Fixture:** `aPrinting(…, legalities: Map<String, Legality> = emptyMap(), colorIdentity: Set<ManaColor> = emptySet())`.

**Format decisions** (§6.3 leaves the numbers to the plan):

| Format | Zones | Deck size (counted zones) | Copies | Sideboard | Commander zone | Color identity |
|---|---|---|---|---|---|---|
| Commander | commander, main, sideboard, maybeboard | exactly 100 (commander + main) | 1 | — | 1–2 | yes |
| Brawl | same as Commander | exactly 100 | 1 | — | 1 | yes |
| Oathbreaker | commander, signature spell, main, sideboard, maybeboard | exactly 60 (all three) | 1 | — | 1, plus 1 signature spell | yes |
| Standard, Pioneer, Modern, Legacy, Vintage, Pauper | main, sideboard, maybeboard | at least 60 (main) | 4 (restricted: 1) | ≤ 15 | — | no |
| Casual | all | no check | no limit | — | — | no |

Some rule details:
- **Basic lands** (type line containing both "Basic" and "Land") are exempt from copy limits.
- **Maybeboard** cards are never counted.
- **Legality** comes from Scryfall's `legalities[format.scryfallKey]`, so Pauper uses Scryfall's `pauper` value rather than rarity. A card with no known legality gets no legality warning.
- **Known gaps**, which go in the backlog:
  - Brawl is modelled as Scryfall's `brawl`, which is 100 cards. Arena's 60-card Standard Brawl isn't modelled.
  - Partner pairs aren't validated beyond "1–2 commanders".
  - Cards that allow any number of copies ("A deck can have any number of cards named…") aren't recognised.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/DeckRulesTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeckRulesTest {
    private fun card(
        oracle: Int,
        name: String = "Card $oracle",
        zone: Zone = Zone.MAIN,
        typeLine: String = "Creature — Goblin",
        legality: Legality? = Legality.LEGAL,
        colors: Set<ManaColor> = setOf(ManaColor.RED),
    ) = DeckCard(oracleIdOf(oracle), name, typeLine, zone, legality, colors)

    private fun commanderDeck(mainCount: Int = 99) =
        listOf(card(0, "Krenko", zone = Zone.COMMANDER)) + (1..mainCount).map { card(it) }

    @Test
    fun aValidCommanderDeckHasNoWarnings() {
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.COMMANDER), commanderDeck()))
    }

    @Test
    fun commanderDecksCountTheCommanderTowardOneHundred() {
        val warnings = DeckRules.warnings(Format.of(FormatId.COMMANDER), commanderDeck(mainCount = 98))
        assertEquals(listOf<DeckWarning>(DeckWarning.DeckSize(99, 100..100)), warnings)
    }

    @Test
    fun singletonFormatsFlagDuplicatesButNotBasicLands() {
        val deck = commanderDeck(96) + card(5) +
            List(2) { card(500, "Mountain", typeLine = "Basic Land — Mountain", colors = emptySet()) }
        val warnings = DeckRules.warnings(Format.of(FormatId.COMMANDER), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.TooManyCopies("Card 5", 2, 1)), warnings)
    }

    @Test
    fun cardsOutsideTheCommandersColorsAreFlagged() {
        val deck = commanderDeck(98) + card(200, "Counterspell", colors = setOf(ManaColor.BLUE))
        assertTrue(DeckWarning.OutsideColorIdentity("Counterspell") in DeckRules.warnings(Format.of(FormatId.COMMANDER), deck))
    }

    @Test
    fun bannedAndNotLegalCardsAreFlaggedOnce() {
        val deck = List(60) { card(it) } + List(2) { card(300, "Banned Thing", legality = Legality.BANNED) }
        val warnings = DeckRules.warnings(Format.of(FormatId.MODERN), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.NotLegal("Banned Thing", Legality.BANNED)), warnings)
    }

    @Test
    fun constructedDecksNeedSixtyAndAtMostFifteenInTheSideboard() {
        val deck = List(59) { card(it) } + List(16) { card(100 + it, zone = Zone.SIDEBOARD) }
        val warnings = DeckRules.warnings(Format.of(FormatId.STANDARD), deck)
        assertEquals(
            listOf(DeckWarning.DeckSize(59, 60..Int.MAX_VALUE), DeckWarning.SideboardTooBig(16, 15)),
            warnings,
        )
    }

    @Test
    fun fourCopiesAreFineButRestrictedCardsAllowOne() {
        val deck = List(56) { card(it) } + List(4) { card(400, "Bolt") } + List(2) { card(401, "Ancestral", legality = Legality.RESTRICTED) }
        val warnings = DeckRules.warnings(Format.of(FormatId.VINTAGE), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.TooManyCopies("Ancestral", 2, 1)), warnings)
    }

    @Test
    fun theMaybeboardIsNeverCounted() {
        val deck = List(60) { card(it) } + List(30) { card(1, zone = Zone.MAYBEBOARD) }
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.PAUPER), deck))
    }

    @Test
    fun oathbreakerNeedsOneOathbreakerAndOneSignatureSpell() {
        val deck = listOf(card(0, "Chandra", zone = Zone.COMMANDER, typeLine = "Legendary Planeswalker — Chandra")) +
            (1..59).map { card(it) }
        val warnings = DeckRules.warnings(Format.of(FormatId.OATHBREAKER), deck)
        assertEquals(listOf<DeckWarning>(DeckWarning.SignatureSpellCount(0, 1..1)), warnings)
    }

    @Test
    fun zonesAFormatDoesntUseAreFlagged() {
        val deck = List(60) { card(it) } + card(900, zone = Zone.COMMANDER)
        assertTrue(DeckWarning.ZoneNotInFormat(Zone.COMMANDER, 1) in DeckRules.warnings(Format.of(FormatId.MODERN), deck))
    }

    @Test
    fun casualChecksNothing() {
        val deck = List(7) { card(1, legality = Legality.BANNED) } + card(2, zone = Zone.COMMANDER)
        assertEquals(emptyList(), DeckRules.warnings(Format.of(FormatId.CASUAL), deck))
    }

    @Test
    fun basicLandsAreRecognisedByTypeLine() {
        assertTrue(DeckRules.isBasicLand("Basic Land — Island"))
        assertTrue(DeckRules.isBasicLand("Basic Snow Land — Forest"))
        assertTrue(!DeckRules.isBasicLand("Land — Island Mountain"))
    }
}
```

Append to `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapperTest.kt` (inside the class, before its closing brace), and add the imports `dev.edulpn.cardscanner.domain.catalog.Legality` and `dev.edulpn.cardscanner.domain.catalog.ManaColor`:

```kotlin
    @Test
    fun mapsLegalitiesAndColorIdentity() {
        val sol = row(ScryfallFixtures.SOL_RING).printing
        assertEquals(
            mapOf("commander" to Legality.LEGAL, "vintage" to Legality.RESTRICTED, "pauper" to Legality.NOT_LEGAL),
            sol.legalities,
        )
        assertEquals(emptySet(), sol.colorIdentity)
        assertEquals(setOf(ManaColor.BLUE), row(ScryfallFixtures.DELVER).printing.colorIdentity)
    }
```

Append to `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/catalog/SqlCatalogStoreTest.kt` (inside the class), and add the imports `dev.edulpn.cardscanner.domain.catalog.Legality` and `dev.edulpn.cardscanner.domain.catalog.ManaColor`:

```kotlin
    @Test
    fun legalitiesAndColorIdentitySurviveTheRoundTrip() = runTest {
        val printing = aPrinting(n = 7, legalities = mapOf("modern" to Legality.LEGAL, "legacy" to Legality.BANNED), colorIdentity = setOf(ManaColor.BLUE, ManaColor.RED))
        val row = CatalogRow(
            printing = printing, layout = "normal", frame = "2015", manaCost = "{U}{R}", manaValue = 2.0, colorIdentity = "UR",
            legalitiesJson = """{"modern":"legal","legacy":"banned","future":"not_a_value"}""", imageLarge = null, imageArtCrop = null,
            faces = emptyList(), names = setOf(printing.name),
        )
        buildCandidate(listOf(row), meta)
        holder.swapIn(files.next)

        assertEquals(printing, store.printing(printing.id))
    }
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `DeckRules`, `Format`, `DeckCard`, `Legality`, `ManaColor`, and the `legalities` and `colorIdentity` parameters.

- [ ] **Step 3: Add legality and color identity to the catalog model**

Append to `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/PrintingAttributes.kt`:

```kotlin

/** A value of Scryfall's per-format `legalities`. */
enum class Legality(val scryfallName: String) {
    LEGAL("legal"),
    NOT_LEGAL("not_legal"),
    RESTRICTED("restricted"),
    BANNED("banned");

    companion object {
        fun fromScryfall(name: String): Legality? = entries.firstOrNull { it.scryfallName == name }
    }
}

/** A color in a card's color identity. */
enum class ManaColor(val symbol: Char) {
    WHITE('W'),
    BLUE('U'),
    BLACK('B'),
    RED('R'),
    GREEN('G');

    companion object {
        /** Parses Scryfall's color letters, e.g. `"UR"`; unknown letters are ignored. */
        fun parse(letters: String): Set<ManaColor> = letters.mapNotNull { letter -> entries.firstOrNull { it.symbol == letter } }.toSet()
    }
}
```

In `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/catalog/Printing.kt`, add two properties after `val prices: Prices,`:

```kotlin
    /** Scryfall's per-format legality, keyed by format name such as `commander` or `pauper` (spec §6.3). */
    val legalities: Map<String, Legality> = emptyMap(),
    val colorIdentity: Set<ManaColor> = emptySet(),
```

- [ ] **Step 4: Fill them in from Scryfall and from `catalog.db`**

In `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/ScryfallCardMapper.kt`, inside the `Printing(...)` call after the `prices = Prices(...)` argument, add:

```kotlin
                legalities = card.legalities.mapNotNull { (format, value) -> Legality.fromScryfall(value)?.let { format to it } }.toMap(),
                colorIdentity = ManaColor.parse(card.colorIdentity.joinToString("")),
```

and add the imports `dev.edulpn.cardscanner.domain.catalog.Legality` and `dev.edulpn.cardscanner.domain.catalog.ManaColor`.

In `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/catalog/CatalogRowMapping.kt`:
- Inside `PrintingRow.toDomain()`, after the `prices = Prices(...)` argument, add:

  ```kotlin
      legalities = parseLegalities(legalities),
      colorIdentity = ManaColor.parse(color_identity),
  ```

- At the end of the file, add:

  ```kotlin
  private val LEGALITIES_SERIALIZER = MapSerializer(String.serializer(), String.serializer())
  private val LEGALITIES_JSON = Json { ignoreUnknownKeys = true }

  /** Reads the stored `legalities` JSON; values Scryfall adds later are skipped, and unreadable JSON means "unknown". */
  private fun parseLegalities(json: String): Map<String, Legality> =
      runCatching { LEGALITIES_JSON.decodeFromString(LEGALITIES_SERIALIZER, json) }.getOrDefault(emptyMap())
          .mapNotNull { (format, value) -> Legality.fromScryfall(value)?.let { format to it } }
          .toMap()
  ```

- Add the imports `dev.edulpn.cardscanner.domain.catalog.Legality`, `dev.edulpn.cardscanner.domain.catalog.ManaColor`, `kotlinx.serialization.builtins.MapSerializer`, `kotlinx.serialization.builtins.serializer` and `kotlinx.serialization.json.Json`.

In `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/Fixtures.kt`, add two parameters to `aPrinting` after `isArtSeries: Boolean = false,`:

```kotlin
    legalities: Map<String, Legality> = emptyMap(),
    colorIdentity: Set<ManaColor> = emptySet(),
```

pass them to the constructor after `prices = Prices(usd = Money(100, Currency.USD)),`:

```kotlin
    legalities = legalities,
    colorIdentity = colorIdentity,
```

and add the imports `dev.edulpn.cardscanner.domain.catalog.Legality` and `dev.edulpn.cardscanner.domain.catalog.ManaColor`.

- [ ] **Step 5: Implement the format rules**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FormatRules.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.domain.catalog.OracleId

/** What a format checks (spec §6.3). Violations are warnings and never block an action. */
data class Format(
    val id: FormatId,
    val zones: List<Zone>,
    /** Allowed card count across [countedZones]; null means no check. */
    val deckSize: IntRange?,
    val countedZones: Set<Zone>,
    /** Copies of one card allowed outside the maybeboard; null means no limit. Basic lands are exempt. */
    val copyLimit: Int?,
    val sideboardLimit: Int?,
    val commanderCount: IntRange?,
    val signatureSpellCount: IntRange?,
    val checksColorIdentity: Boolean,
) {
    companion object {
        private val CONSTRUCTED_ZONES = listOf(Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD)
        private val COMMANDER_ZONES = listOf(Zone.COMMANDER, Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD)

        fun of(id: FormatId): Format = when (id) {
            FormatId.COMMANDER -> commanderStyle(id, commanders = 1..2)
            FormatId.BRAWL -> commanderStyle(id, commanders = 1..1)
            FormatId.OATHBREAKER -> Format(
                id = id,
                zones = listOf(Zone.COMMANDER, Zone.SIGNATURE_SPELL, Zone.MAIN, Zone.SIDEBOARD, Zone.MAYBEBOARD),
                deckSize = 60..60,
                countedZones = setOf(Zone.COMMANDER, Zone.SIGNATURE_SPELL, Zone.MAIN),
                copyLimit = 1,
                sideboardLimit = null,
                commanderCount = 1..1,
                signatureSpellCount = 1..1,
                checksColorIdentity = true,
            )
            FormatId.STANDARD, FormatId.PIONEER, FormatId.MODERN, FormatId.LEGACY, FormatId.VINTAGE, FormatId.PAUPER -> Format(
                id = id,
                zones = CONSTRUCTED_ZONES,
                deckSize = 60..Int.MAX_VALUE,
                countedZones = setOf(Zone.MAIN),
                copyLimit = 4,
                sideboardLimit = 15,
                commanderCount = null,
                signatureSpellCount = null,
                checksColorIdentity = false,
            )
            FormatId.CASUAL -> Format(
                id = id,
                zones = Zone.entries,
                deckSize = null,
                countedZones = setOf(Zone.MAIN),
                copyLimit = null,
                sideboardLimit = null,
                commanderCount = null,
                signatureSpellCount = null,
                checksColorIdentity = false,
            )
        }

        private fun commanderStyle(id: FormatId, commanders: IntRange) = Format(
            id = id,
            zones = COMMANDER_ZONES,
            deckSize = 100..100,
            countedZones = setOf(Zone.COMMANDER, Zone.MAIN),
            copyLimit = 1,
            sideboardLimit = null,
            commanderCount = commanders,
            signatureSpellCount = null,
            checksColorIdentity = true,
        )
    }
}

/** What the rules need to know about one deck-list entry. [legality] is for the deck's format; null when unknown. */
data class DeckCard(
    val oracleId: OracleId,
    val name: String,
    val typeLine: String,
    val zone: Zone,
    val legality: Legality?,
    val colorIdentity: Set<ManaColor>,
)

sealed interface DeckWarning {
    data class DeckSize(val count: Int, val allowed: IntRange) : DeckWarning
    data class TooManyCopies(val name: String, val count: Int, val limit: Int) : DeckWarning
    data class NotLegal(val name: String, val legality: Legality) : DeckWarning
    data class SideboardTooBig(val count: Int, val limit: Int) : DeckWarning
    data class CommanderCount(val count: Int, val allowed: IntRange) : DeckWarning
    data class SignatureSpellCount(val count: Int, val allowed: IntRange) : DeckWarning
    data class OutsideColorIdentity(val name: String) : DeckWarning
    data class ZoneNotInFormat(val zone: Zone, val count: Int) : DeckWarning
}

object DeckRules {
    /** Every rule [cards] break in [format], in a stable order: zones, size, commander, signature spell, sideboard, copies, legality, colors. */
    fun warnings(format: Format, cards: List<DeckCard>): List<DeckWarning> = buildList {
        val byZone = cards.groupBy { it.zone }
        fun countIn(zone: Zone) = byZone[zone].orEmpty().size

        Zone.entries.filter { it !in format.zones && countIn(it) > 0 }.forEach { add(DeckWarning.ZoneNotInFormat(it, countIn(it))) }
        format.deckSize?.let { allowed ->
            val count = format.countedZones.sumOf { countIn(it) }
            if (count !in allowed) add(DeckWarning.DeckSize(count, allowed))
        }
        format.commanderCount?.let { allowed ->
            if (countIn(Zone.COMMANDER) !in allowed) add(DeckWarning.CommanderCount(countIn(Zone.COMMANDER), allowed))
        }
        format.signatureSpellCount?.let { allowed ->
            if (countIn(Zone.SIGNATURE_SPELL) !in allowed) add(DeckWarning.SignatureSpellCount(countIn(Zone.SIGNATURE_SPELL), allowed))
        }
        format.sideboardLimit?.let { limit ->
            if (countIn(Zone.SIDEBOARD) > limit) add(DeckWarning.SideboardTooBig(countIn(Zone.SIDEBOARD), limit))
        }

        val played = cards.filter { it.zone != Zone.MAYBEBOARD }
        played.groupBy { it.oracleId }.values.forEach { same ->
            val card = same.first()
            val limit = when {
                isBasicLand(card.typeLine) -> null
                card.legality == Legality.RESTRICTED -> 1
                else -> format.copyLimit
            }
            if (limit != null && same.size > limit) add(DeckWarning.TooManyCopies(card.name, same.size, limit))
        }
        if (format.id.scryfallKey != null) {
            played.distinctBy { it.oracleId }.forEach { card ->
                val legality = card.legality
                if (legality == Legality.BANNED || legality == Legality.NOT_LEGAL) add(DeckWarning.NotLegal(card.name, legality))
            }
        }
        if (format.checksColorIdentity) {
            val commanders = byZone[Zone.COMMANDER].orEmpty()
            if (commanders.isNotEmpty()) {
                val identity = commanders.flatMap { it.colorIdentity }.toSet()
                played.filter { it.zone != Zone.COMMANDER }.distinctBy { it.oracleId }.forEach { card ->
                    if (!identity.containsAll(card.colorIdentity)) add(DeckWarning.OutsideColorIdentity(card.name))
                }
            }
        }
    }

    fun isBasicLand(typeLine: String): Boolean = "Basic" in typeLine && "Land" in typeLine
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `DeckRulesTest` runs 12 tests, `ScryfallCardMapperTest` gains 1, and `SqlCatalogStoreTest` gains 1. Every earlier test still passes; `readsBackWhatWasWritten` keeps passing because `aPrinting` defaults to empty legalities, matching the row's `"{}"`.

- [ ] **Step 7: Commit**

```bash
git add shared/domain/src shared/data/src shared/testing/src
git commit -m "Add format rules and read card legality and color identity from the catalog"
```

---

### Task 4: The ledger, batches and undo

`CollectionLedger` is the single writer. It holds the current state, commits each user action as one `Batch` through the `CollectionStore` port, and undoes a batch by committing its inverse (§6.6).

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Batch.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionPorts.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFakes.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt`

**Interfaces:**
- Consumes: Task 2's `CollectionState`, `CollectionEvent` and `inverse()`. Task 1's ids, `IdGenerator` and errors, and the fixtures `SequentialIds` and `FakeClock`.
- Produces:
  - **`Batch`:** `data class Batch(id: BatchId, label: String, createdAt: Instant, events: List<CollectionEvent>, undoesBatchId: BatchId? = null, undoneByBatchId: BatchId? = null)`.
  - **`BatchSummary`:** `data class BatchSummary(id, label, createdAt, eventCount: Int, undoesBatchId, undoneByBatchId)`, with `fun Batch.summary(): BatchSummary`.
  - **`CollectionStore` port:** `suspend fun load(): CollectionState`, `suspend fun commit(batch: Batch)`, `suspend fun history(limit: Int): List<BatchSummary>` (newest first) and `suspend fun batch(id: BatchId): Batch?`.
  - **`CollectionLedger(store: CollectionStore, clock: Clock, ids: IdGenerator)`:**
    - `val state: StateFlow<CollectionState?>`.
    - `suspend fun current(): CollectionState`.
    - `suspend fun commit(label: String, plan: (CollectionState) -> List<CollectionEvent>): Batch?`.
    - `suspend fun undo(batchId: BatchId): Batch`.
    - `suspend fun history(limit: Int = 200): List<BatchSummary>`.
  - **`InMemoryCollectionStore(initial: CollectionState = CollectionState.EMPTY)`** in `dev.edulpn.cardscanner.testing`:
    - `val state: CollectionState`.
    - `var failNextCommit: Exception?`.
    - `val commits: Int`.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CollectionLedgerTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val binder = aFolder(1)
    private val sol = aCopy(1)

    @Test
    fun aCommitIsPersistedThenPublished() = runTest {
        val batch = ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }!!

        assertEquals(BatchId("batch-1"), batch.id)
        assertEquals(clock.now, batch.createdAt)
        assertEquals(listOf(sol), ledger.current().copiesIn(ContainerId.UNSORTED))
        assertEquals(store.state, ledger.state.value)
        assertEquals(listOf("Add Sol Ring"), ledger.history().map { it.label })
    }

    @Test
    fun aPlanWithNoEventsWritesNothing() = runTest {
        assertNull(ledger.commit("Nothing") { emptyList() })
        assertEquals(0, store.commits)
    }

    @Test
    fun aRuleBreakingPlanChangesNothing() = runTest {
        val stray = aCopy(2, containerId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { ledger.commit("Bad") { listOf(CopyAdded(stray)) } }
        assertEquals(0, store.commits)
        assertEquals(CollectionState.EMPTY, ledger.current())
    }

    @Test
    fun aFailedWriteChangesNothing() = runTest {
        store.failNextCommit = IllegalStateException("disk full")
        assertFailsWith<IllegalStateException> { ledger.commit("Add") { listOf(CopyAdded(sol)) } }
        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(CollectionState.EMPTY, store.state)
    }

    @Test
    fun undoRestoresThePreviousStateAsANewBatch() = runTest {
        ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }
        val before = ledger.current()
        val move = ledger.commit("Add and file") {
            listOf(
                CopyAdded(sol),
                CopyMoved(sol.id, ContainerId.UNSORTED, binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            )
        }!!

        val undo = ledger.undo(move.id)

        assertEquals(before, ledger.current())
        assertEquals(move.id, undo.undoesBatchId)
        assertEquals("Undo: Add and file", undo.label)
        val history = ledger.history()
        assertEquals(listOf(undo.id, move.id, BatchId("batch-1")), history.map { it.id })
        assertEquals(undo.id, history[1].undoneByBatchId)
    }

    @Test
    fun aBatchCanOnlyBeUndoneOnce() = runTest {
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        ledger.undo(add.id)
        assertFailsWith<CollectionError.UndoConflict> { ledger.undo(add.id) }
    }

    @Test
    fun undoIsRefusedWhenALaterBatchDependsOnIt() = runTest {
        ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        ledger.commit("File") { listOf(CopyMoved(sol.id, ContainerId.UNSORTED, binder.id, null, ContainerId.UNSORTED)) }
        val stateBefore = ledger.current()

        assertFailsWith<CollectionError.UndoConflict> { ledger.undo(add.id) }
        assertEquals(stateBefore, ledger.current())
    }

    @Test
    fun undoingAnUndoRedoesTheChange() = runTest {
        val add = ledger.commit("Add") { listOf(CopyAdded(sol)) }!!
        val after = ledger.current()
        val undo = ledger.undo(add.id)
        ledger.undo(undo.id)
        assertEquals(after, ledger.current())
    }

    @Test
    fun anUnknownBatchCantBeUndone() = runTest {
        assertFailsWith<CollectionError.NotFound> { ledger.undo(BatchId("nope")) }
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CollectionLedger`, `InMemoryCollectionStore` and `BatchId` usages.

- [ ] **Step 3: Implement batches, the port and the ledger**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/Batch.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** One user action and its events (spec §6.6). An undo is a batch too, linked through [undoesBatchId]. */
data class Batch(
    val id: BatchId,
    val label: String,
    val createdAt: Instant,
    val events: List<CollectionEvent>,
    val undoesBatchId: BatchId? = null,
    /** Set once a later batch has undone this one. */
    val undoneByBatchId: BatchId? = null,
)

/** A history row: a batch without its events. */
data class BatchSummary(
    val id: BatchId,
    val label: String,
    val createdAt: Instant,
    val eventCount: Int,
    val undoesBatchId: BatchId?,
    val undoneByBatchId: BatchId?,
)

fun Batch.summary(): BatchSummary = BatchSummary(id, label, createdAt, events.size, undoesBatchId, undoneByBatchId)
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionPorts.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Durable storage for the collection: `collection.db` in the app (spec §7.1). */
interface CollectionStore {
    /** The stored state; a store that was never written returns [CollectionState.EMPTY]. */
    suspend fun load(): CollectionState

    /**
     * Applies [batch]'s events to the stored state and appends the batch to the log, atomically (spec §11.1).
     * When the batch undoes another, that one is marked as undone by it.
     */
    suspend fun commit(batch: Batch)

    /** The most recent batches, newest first. */
    suspend fun history(limit: Int): List<BatchSummary>

    suspend fun batch(id: BatchId): Batch?
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * The single writer of the collection (spec §6.6). It keeps the current state in memory and turns each user action
 * into one [Batch]: plan the events, check them against the domain rules, persist them, and only then publish the new
 * state. A failed check or write leaves both the stored and the published state unchanged.
 */
class CollectionLedger(
    private val store: CollectionStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<CollectionState?>(null)

    /** Null until the collection has been loaded; then always the latest committed state. */
    val state: StateFlow<CollectionState?> = _state.asStateFlow()

    /** The current state, loading it on first use. */
    suspend fun current(): CollectionState = mutex.withLock { loaded() }

    /**
     * Runs [plan] against the current state and commits the events it returns as one batch named [label].
     * Returns null, and writes nothing, when [plan] returns no events. Errors thrown by [plan] propagate unchanged.
     */
    suspend fun commit(label: String, plan: (CollectionState) -> List<CollectionEvent>): Batch? = mutex.withLock {
        val current = loaded()
        val events = plan(current)
        if (events.isEmpty()) return@withLock null
        val next = current.applyAll(events)
        val batch = Batch(BatchId(ids.next()), label, clock.now(), events)
        store.commit(batch)
        _state.value = next
        batch
    }

    /**
     * Undoes [batchId] by committing its inverse events as a new batch (spec §6.6). Throws
     * [CollectionError.UndoConflict] when it was already undone or later changes depend on it.
     */
    suspend fun undo(batchId: BatchId): Batch = mutex.withLock {
        val current = loaded()
        val target = store.batch(batchId) ?: throw CollectionError.NotFound("That change")
        if (target.undoneByBatchId != null) throw CollectionError.UndoConflict("it was already undone.")
        val inverse = target.events.asReversed().map { it.inverse() }
        val next = try {
            current.applyAll(inverse)
        } catch (_: CollectionError.InvalidOperation) {
            throw CollectionError.UndoConflict("later changes depend on it.")
        }
        val batch = Batch(BatchId(ids.next()), "Undo: ${target.label}", clock.now(), inverse, undoesBatchId = target.id)
        store.commit(batch)
        _state.value = next
        batch
    }

    suspend fun history(limit: Int = 200): List<BatchSummary> = store.history(limit)

    private suspend fun loaded(): CollectionState =
        _state.value ?: store.load().also { loadedState ->
            loadedState.checkInvariants()
            _state.value = loadedState
        }
}
```

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFakes.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.summary

/** A [CollectionStore] in memory. It applies batches with the domain's own reducer, like the SQL store's tables do. */
class InMemoryCollectionStore(initial: CollectionState = CollectionState.EMPTY) : CollectionStore {
    var state: CollectionState = initial
        private set
    private val batches = mutableListOf<Batch>()

    /** When set, the next [commit] throws it and stores nothing. */
    var failNextCommit: Exception? = null
    var commits: Int = 0
        private set

    override suspend fun load(): CollectionState = state

    override suspend fun commit(batch: Batch) {
        failNextCommit?.let {
            failNextCommit = null
            throw it
        }
        state = state.applyAll(batch.events)
        batch.undoesBatchId?.let { undone ->
            val index = batches.indexOfFirst { it.id == undone }
            if (index >= 0) batches[index] = batches[index].copy(undoneByBatchId = batch.id)
        }
        batches += batch
        commits++
    }

    override suspend fun history(limit: Int): List<BatchSummary> = batches.asReversed().take(limit).map { it.summary() }

    override suspend fun batch(id: BatchId): Batch? = batches.firstOrNull { it.id == id }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `CollectionLedgerTest` runs 9 tests with 0 failures.

- [ ] **Step 5: Commit**

```bash
git add shared/domain/src shared/testing/src
git commit -m "Add the collection ledger: one batch per action, persisted before it is published, with undo"
```

---
### Task 5: Planning moves, and adding, editing and removing copies

Use cases build a batch step by step against a working state (`PlanBuilder`), so each event is checked against the state it applies to. The move and slot logic lives in one place (`MovePlanning.kt`) because adding, moving, returning, dismantling and deleting all need it.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/PlanBuilder.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/MovePlanning.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/AddCopies.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/EditCopy.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/RemoveCopies.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/AddEditRemoveTest.kt`

**Interfaces:**
- Consumes: Task 4's `CollectionLedger` and `InMemoryCollectionStore`; Task 2's state and events; Task 1's types and fixtures.
- Produces:
  - **Planning (internal):**
    - `class PlanBuilder(start: CollectionState, ids: IdGenerator)` with `state`, `events`, `emit(event)` and `newId()`.
    - `fun plan(start, ids, build: PlanBuilder.() -> Unit): List<CollectionEvent>`.
    - `PlanBuilder.moveCopy(copyId, target, zone = Zone.MAIN, slotId: SlotId? = null, recordOrigin: Boolean = true)`.
    - `PlanBuilder.fillSlot(copyId, deckId, zone, slotId)`.
  - **Public:** `fun CollectionState.returnTarget(copy: Copy): ContainerId?`.
  - **`AddCopies(ledger, clock: Clock, ids)`:**
    - `data class Request(printing, finish, count = 1, condition = NM, language = printing.language, pricePaid = null, acquiredOn = null, notes = "", flags = emptySet(), zone = Zone.MAIN)`.
    - `suspend operator fun invoke(target: ContainerId, requests: List<Request>, label: String? = null): Batch?`.
  - **`EditCopy(ledger)`:** `suspend operator fun invoke(copyId: CopyId, printing: Printing, change: (Copy) -> Copy): Batch?`.
  - **`RemoveCopies(ledger, ids)`:** `suspend operator fun invoke(copyIds: Collection<CopyId>): Batch?`.

**Rules these encode:**
- **Origin.** A copy created in a deck takes the deck's home as its origin; a copy created anywhere else has no origin (§6.2). Moving a copy sets its origin to the container it left, except for relocations caused by deleting a folder (Task 7).
- **Leaving a deck.** A copy leaving a deck clears its slot, which becomes missing.
- **Entering a deck.** A copy entering a deck fills the given slot. Failing that, it fills the best matching missing slot: preferred printing first, then zone order, then slot id. Failing that, it fills a new slot in the requested zone (§6.4 "New cards", §6.5).
- **Removing.** Removing a copy that fills a slot leaves the slot missing, so the deck still lists the card.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/AddEditRemoveTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddEditRemoveTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock()
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val addCopies = AddCopies(ledger, clock, ids)
    private val editCopy = EditCopy(ledger)
    private val removeCopies = RemoveCopies(ledger, ids)

    private val solNonfoil = aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL))
    private val solFoil = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL))
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2)
    private val home = aFolder(1, name = "Binder")
    private val deck = aDeck(1, home = home.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { events.toList() }
    }

    @Test
    fun addsCopiesToUnsortedWithNoOrigin() = runTest {
        val batch = addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL, count = 2)))!!

        assertEquals("Add 2 cards", batch.label)
        val copies = ledger.current().copiesIn(ContainerId.UNSORTED)
        assertEquals(listOf(CopyId("id-1"), CopyId("id-2")), copies.map { it.id })
        assertTrue(copies.all { it.originContainerId == null && it.oracleId == solNonfoil.oracleId && it.createdAt == clock.now })
    }

    @Test
    fun aFinishThePrintingDoesntHaveIsRejected() = runTest {
        assertFailsWith<CollectionError.InvalidFinish> {
            addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.FOIL)))
        }
        assertEquals(0, store.commits)
    }

    @Test
    fun copiesCreatedInADeckFillMissingSlotsThenGetNewOnes() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck), SlotAdded(aSlot(1, deck.id, solNonfoil.oracleId, preferred = solFoil.id)))

        addCopies(deck.id, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL, count = 2)))

        val state = ledger.current()
        val slots = state.slotsOf(deck.id)
        assertEquals(2, slots.size)
        assertEquals(setOf(CopyId("id-1"), CopyId("id-2")), slots.mapNotNull { it.copyId }.toSet())
        assertEquals(CopyId("id-1"), state.slots.getValue(SlotId("slot-1")).copyId)
        assertTrue(state.copiesIn(deck.id).all { it.originContainerId == home.id })
    }

    @Test
    fun aCopyFillsTheSlotThatPrefersItsPrinting() = runTest {
        seed(
            ContainerCreated(home),
            ContainerCreated(deck),
            SlotAdded(aSlot(1, deck.id, solNonfoil.oracleId)),
            SlotAdded(aSlot(2, deck.id, solNonfoil.oracleId, preferred = solFoil.id)),
        )

        addCopies(deck.id, listOf(AddCopies.Request(solFoil, Finish.FOIL)))

        assertEquals(CopyId("id-1"), ledger.current().slots.getValue(SlotId("slot-2")).copyId)
    }

    @Test
    fun newSlotsGoInTheRequestedZone() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck))

        addCopies(deck.id, listOf(AddCopies.Request(bolt, Finish.NONFOIL, zone = Zone.SIDEBOARD)))

        assertEquals(listOf(Zone.SIDEBOARD), ledger.current().slotsOf(deck.id).map { it.zone })
    }

    @Test
    fun editsChangeDetailsAndCanSwitchToAnotherPrintingOfTheSameCard() = runTest {
        addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solNonfoil, Finish.NONFOIL)))
        val id = CopyId("id-1")

        editCopy(id, solNonfoil) { it.copy(condition = Condition.LP, notes = "corner wear") }
        editCopy(id, solFoil) { it.copy(printingId = solFoil.id, finish = Finish.FOIL) }

        val copy = ledger.current().copies.getValue(id)
        assertEquals(Condition.LP, copy.condition)
        assertEquals(solFoil.id, copy.printingId)
        assertEquals(Finish.FOIL, copy.finish)
    }

    @Test
    fun editsAreCheckedAgainstThePrinting() = runTest {
        addCopies(ContainerId.UNSORTED, listOf(AddCopies.Request(solFoil, Finish.FOIL)))
        val id = CopyId("id-1")

        assertFailsWith<CollectionError.InvalidFinish> { editCopy(id, solNonfoil) { it.copy(printingId = solNonfoil.id) } }
        assertFailsWith<CollectionError.InvalidOperation> { editCopy(id, bolt) { it.copy(printingId = bolt.id, oracleId = bolt.oracleId, finish = Finish.NONFOIL) } }
        assertFailsWith<CollectionError.InvalidOperation> { editCopy(id, solFoil) { it.copy(containerId = deck.id) } }
        assertNull(editCopy(id, solFoil) { it })
    }

    @Test
    fun removingACardInADeckLeavesItsSlotMissing() = runTest {
        seed(ContainerCreated(home), ContainerCreated(deck))
        addCopies(deck.id, listOf(AddCopies.Request(bolt, Finish.NONFOIL)))

        removeCopies(listOf(CopyId("id-1")))

        val state = ledger.current()
        assertTrue(state.copies.isEmpty())
        assertEquals(listOf(true), state.slotsOf(deck.id).map { it.isMissing })
    }

    @Test
    fun removingAnUnknownCardFails() = runTest {
        assertFailsWith<CollectionError.NotFound> { removeCopies(listOf(CopyId("ghost"))) }
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `AddCopies`, `EditCopy` and `RemoveCopies`.

- [ ] **Step 3: Implement the planning helpers**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/PlanBuilder.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Builds one batch step by step against a working state, so every event is checked against the state it applies to. */
internal class PlanBuilder(start: CollectionState, private val ids: IdGenerator) {
    var state: CollectionState = start
        private set
    private val emitted = mutableListOf<CollectionEvent>()
    val events: List<CollectionEvent> get() = emitted

    fun emit(event: CollectionEvent) {
        state = state.apply(event)
        emitted += event
    }

    fun newId(): String = ids.next()
}

/** Runs [build] from [start] and returns the events it emitted: the usual body of a ledger plan. */
internal fun plan(start: CollectionState, ids: IdGenerator, build: PlanBuilder.() -> Unit): List<CollectionEvent> =
    PlanBuilder(start, ids).apply(build).events
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/MovePlanning.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled

/**
 * Moves a copy into [target] and keeps deck slots consistent (spec §6.5):
 * - Leaving a deck clears the copy's slot, which stays in the deck list as missing.
 * - Entering a deck fills [slotId] if given, else the best matching missing slot, else a new slot in [zone].
 *
 * [recordOrigin] sets the copy's origin to the container it left. Relocations caused by deleting a folder keep the old
 * origin instead.
 */
internal fun PlanBuilder.moveCopy(
    copyId: CopyId,
    target: ContainerId,
    zone: Zone = Zone.MAIN,
    slotId: SlotId? = null,
    recordOrigin: Boolean = true,
) {
    val copy = state.copies[copyId] ?: throw CollectionError.NotFound("A card")
    if (target !in state.containers) throw CollectionError.NotFound("That folder or deck")
    if (copy.containerId == target) {
        if (slotId != null && state.slotFilledBy(copyId)?.id != slotId) {
            throw CollectionError.InvalidOperation("That card is already in this deck.")
        }
        return
    }
    state.slotFilledBy(copyId)?.let { emit(SlotCleared(it.id, copyId)) }
    emit(
        CopyMoved(
            copyId = copyId,
            from = copy.containerId,
            to = target,
            originBefore = copy.originContainerId,
            originAfter = if (recordOrigin) copy.containerId else copy.originContainerId,
        ),
    )
    if (state.containers[target] is Container.Deck) fillSlot(copyId, target, zone, slotId)
}

/** Makes [copyId], already inside deck [deckId], fill [slotId] or the best matching missing slot, adding one in [zone] if none matches. */
internal fun PlanBuilder.fillSlot(copyId: CopyId, deckId: ContainerId, zone: Zone, slotId: SlotId?) {
    val copy = state.copies.getValue(copyId)
    val slot = if (slotId != null) {
        val chosen = state.slots[slotId] ?: throw CollectionError.NotFound("That deck slot")
        if (chosen.deckId != deckId || !chosen.isMissing || chosen.oracleId != copy.oracleId) {
            throw CollectionError.InvalidOperation("That card can't fill this slot.")
        }
        chosen
    } else {
        bestMissingSlot(deckId, copy)
            ?: DeckSlot(SlotId(newId()), deckId, zone, copy.oracleId, preferredPrintingId = null, copyId = null)
                .also { emit(SlotAdded(it)) }
    }
    emit(SlotFilled(slot.id, copyId))
}

/** The missing slot [copy] should fill: one preferring its printing first, then by zone order, then by slot id. */
private fun PlanBuilder.bestMissingSlot(deckId: ContainerId, copy: Copy): DeckSlot? =
    state.slotsOf(deckId)
        .filter { it.isMissing && it.oracleId == copy.oracleId }
        .minWithOrNull(
            compareBy<DeckSlot>(
                { if (it.preferredPrintingId == copy.printingId) 0 else 1 },
                { it.zone.ordinal },
                { it.id.value },
            ),
        )

/**
 * Where Return sends [copy] (spec §6.2): its origin, or its deck's home when it has none. That's Unsorted if the
 * container no longer exists, and null when the copy is already there or has nowhere to go.
 */
fun CollectionState.returnTarget(copy: Copy): ContainerId? {
    val origin = copy.originContainerId ?: deck(copy.containerId)?.homeContainerId ?: return null
    val target = if (origin in containers) origin else ContainerId.UNSORTED
    return target.takeIf { it != copy.containerId }
}
```

- [ ] **Step 4: Implement the use cases**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/AddCopies.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.Printing
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Creates new copies in a container (spec §6.4 "New cards"). In a deck, each copy fills a matching missing slot or a
 * new one, and takes the deck's home as its origin.
 */
class AddCopies(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    data class Request(
        val printing: Printing,
        val finish: Finish,
        val count: Int = 1,
        val condition: Condition = Condition.NM,
        val language: Language = printing.language,
        val pricePaid: Money? = null,
        val acquiredOn: String? = null,
        val notes: String = "",
        val flags: Set<CopyFlag> = emptySet(),
        /** The zone for new deck slots when no missing slot matches. */
        val zone: Zone = Zone.MAIN,
    ) {
        init { require(count >= 1) { "count must be at least 1" } }
    }

    suspend operator fun invoke(target: ContainerId, requests: List<Request>, label: String? = null): Batch? {
        requests.forEach { it.printing.requireFinish(it.finish) }
        val total = requests.sumOf { it.count }
        val name = label ?: if (total == 1) "Add ${requests.single().printing.name}" else "Add $total cards"
        val now = clock.now()
        return ledger.commit(name) { current ->
            val container = current.containers[target] ?: throw CollectionError.NotFound("That folder or deck")
            val origin = (container as? Container.Deck)?.homeContainerId
            plan(current, ids) {
                requests.forEach { request ->
                    repeat(request.count) {
                        val copy = Copy(
                            id = CopyId(newId()),
                            printingId = request.printing.id,
                            oracleId = request.printing.oracleId,
                            finish = request.finish,
                            condition = request.condition,
                            language = request.language,
                            containerId = target,
                            originContainerId = origin,
                            pricePaid = request.pricePaid,
                            acquiredOn = request.acquiredOn,
                            notes = request.notes,
                            flags = request.flags,
                            createdAt = now,
                        )
                        emit(CollectionEvent.CopyAdded(copy))
                        if (container is Container.Deck) fillSlot(copy.id, target, request.zone, slotId = null)
                    }
                }
            }
        }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/EditCopy.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Printing

/**
 * Changes a copy's details: the tray's printing picker and finish chip, and "More options" (spec §5.8).
 * It can't move the copy or turn it into another card.
 */
class EditCopy(private val ledger: CollectionLedger) {
    /** [printing] is the printing the copy has after the edit; the finish is checked against it. */
    suspend operator fun invoke(copyId: CopyId, printing: Printing, change: (Copy) -> Copy): Batch? =
        ledger.commit("Edit ${printing.name}") { current ->
            val before = current.copies[copyId] ?: throw CollectionError.NotFound("That card")
            val after = change(before)
            if (after.printingId != printing.id) {
                throw CollectionError.InvalidOperation("The edit must use the printing it was checked against.")
            }
            if (printing.oracleId != before.oracleId || after.oracleId != before.oracleId) {
                throw CollectionError.InvalidOperation("A printing change must stay the same card.")
            }
            if (after.createdAt != before.createdAt) throw CollectionError.InvalidOperation("A card's creation time can't change.")
            printing.requireFinish(after.finish)
            if (after == before) emptyList() else listOf(CollectionEvent.CopyEdited(before, after))
        }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/RemoveCopies.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Deletes copies. A copy that filled a deck slot leaves the slot missing, so the deck still lists the card. */
class RemoveCopies(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Remove a card" else "Remove ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) {
                unique.forEach { id ->
                    if (id !in state.copies) throw CollectionError.NotFound("A card")
                    state.slotFilledBy(id)?.let { emit(CollectionEvent.SlotCleared(it.id, id)) }
                    emit(CollectionEvent.CopyRemoved(state.copies.getValue(id)))
                }
            }
        }
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `AddEditRemoveTest` runs 9 tests with 0 failures.

- [ ] **Step 6: Commit**

```bash
git add shared/domain/src
git commit -m "Add copies, edit and remove them, with deck slots kept consistent"
```

---

### Task 6: Move, return, fill missing and dismantle

These are the low-friction moves the owner asked for (§6.5): between containers, back to where a card came from, building a deck from owned copies, and taking a deck apart.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/MoveCopies.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ReturnToOrigin.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/DismantleDeck.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopyFinder.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FillMissingSlots.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/MoveReturnFillDismantleTest.kt`

**Interfaces:**
- Consumes: Task 5's `plan`, `moveCopy` and `returnTarget`, plus the ledger and fixtures.
- Produces:
  - **`MoveCopies(ledger, ids)`:** `suspend operator fun invoke(copyIds: Collection<CopyId>, target: ContainerId, zone: Zone = Zone.MAIN): Batch?`.
  - **`ReturnToOrigin(ledger, ids)`:** `suspend operator fun invoke(copyIds: Collection<CopyId>): Batch?`.
  - **`DismantleDeck(ledger, ids)`:** `suspend operator fun invoke(deckId: ContainerId, destination: ContainerId? = null): Batch?`.
  - **`object CopyFinder`:**
    - `data class Candidates(available: List<Copy>, inOtherDecks: List<Copy>)`.
    - `fun candidates(state, oracleId, preferredPrintingId: PrintingId?, deckId: ContainerId, exclude: Set<CopyId> = emptySet()): Candidates`.
  - **`FillMissingSlots(ledger, ids)`:**
    - `data class Suggestion(slot: DeckSlot, best: Copy?, inOtherDecks: List<Copy>)`.
    - `suspend fun suggest(deckId): List<Suggestion>`.
    - `suspend fun fill(deckId, choices: Map<SlotId, CopyId>): Batch?`.

**Ranking (§6.4, §6.5):**
- **Free copies** (in Unsorted or a folder) rank in this order: in Unsorted before in a folder; then the preferred printing before others; then newest first; then by id.
- **Copies in other decks** are listed separately. Taking one moves it, and its source slot becomes missing.
- **Fill missing** offers each free copy to at most one slot, filling slots in zone order.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/MoveReturnFillDismantleTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoveReturnFillDismantleTest {
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val move = MoveCopies(ledger, ids)
    private val returnToOrigin = ReturnToOrigin(ledger, ids)
    private val dismantle = DismantleDeck(ledger, ids)
    private val fillMissing = FillMissingSlots(ledger, ids)

    private val solA = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val solB = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.FOIL))
    private val bolt = aPrinting(3, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val deckA = aDeck(1, name = "Deck A")
    private val deckB = aDeck(2, name = "Deck B")

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { listOf(ContainerCreated(binder), ContainerCreated(deckA), ContainerCreated(deckB)) + events }
    }

    private suspend fun state() = ledger.current()

    @Test
    fun movingIntoAFolderRecordsWhereTheCardCameFrom() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        move(listOf(CopyId("copy-1")), binder.id)
        val copy = state().copies.getValue(CopyId("copy-1"))
        assertEquals(binder.id, copy.containerId)
        assertEquals(ContainerId.UNSORTED, copy.originContainerId)
    }

    @Test
    fun movingIntoADeckFillsAMatchingMissingSlotOrAddsOneInTheChosenZone() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)), CopyAdded(aCopy(2, printing = bolt)), SlotAdded(aSlot(1, deckA.id, solA.oracleId)))
        move(listOf(CopyId("copy-1"), CopyId("copy-2")), deckA.id, zone = Zone.SIDEBOARD)
        val slots = state().slotsOf(deckA.id)
        assertEquals(CopyId("copy-1"), slots.single { it.id == SlotId("slot-1") }.copyId)
        val boltSlot = slots.single { it.oracleId == bolt.oracleId }
        assertEquals(Zone.SIDEBOARD, boltSlot.zone)
        assertEquals(CopyId("copy-2"), boltSlot.copyId)
    }

    @Test
    fun movingBetweenDecksLeavesTheSourceSlotMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = binder.id)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deckB.id, solA.oracleId)),
        )
        move(listOf(CopyId("copy-1")), deckB.id)
        val s = state()
        assertTrue(s.slots.getValue(SlotId("slot-1")).isMissing)
        assertEquals(CopyId("copy-1"), s.slots.getValue(SlotId("slot-2")).copyId)
        assertEquals(deckA.id, s.copies.getValue(CopyId("copy-1")).originContainerId)
    }

    @Test
    fun movingACardWhereItAlreadyIsDoesNothing() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        assertNull(move(listOf(CopyId("copy-1")), ContainerId.UNSORTED))
    }

    @Test
    fun returnSendsCardsToTheirOriginOrUnsortedWhenThatIsGone() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = binder.id, origin = ContainerId.UNSORTED)),
            CopyAdded(aCopy(2, printing = bolt, containerId = binder.id, origin = ContainerId("deleted-folder"))),
            CopyAdded(aCopy(3, printing = bolt)),
        )
        returnToOrigin(listOf(CopyId("copy-1"), CopyId("copy-2"), CopyId("copy-3")))
        val s = state()
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-2")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-3")).containerId)
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).originContainerId)
    }

    @Test
    fun aCardWithNowhereToGoStaysPut() = runTest {
        seed(CopyAdded(aCopy(1, printing = solA)))
        assertNull(returnToOrigin(listOf(CopyId("copy-1"))))
    }

    @Test
    fun dismantlingSendsCardsBackAndKeepsTheListAsMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = binder.id)),
            CopyAdded(aCopy(2, printing = bolt, containerId = deckA.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deckA.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-2"), CopyId("copy-2")),
        )
        dismantle(deckA.id)
        val s = state()
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
        assertEquals(ContainerId.UNSORTED, s.copies.getValue(CopyId("copy-2")).containerId)
        assertEquals(listOf(true, true), s.slotsOf(deckA.id).map { it.isMissing })
    }

    @Test
    fun dismantlingCanSendEverythingToOneFolderButNotIntoADeck() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA, containerId = deckA.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
        )
        assertFailsWith<CollectionError.InvalidOperation> { dismantle(deckA.id, destination = deckB.id) }
        dismantle(deckA.id, destination = binder.id)
        assertEquals(binder.id, state().copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun candidatesPreferUnsortedThenThePreferredPrintingThenNewest() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solB, containerId = binder.id)),
            CopyAdded(aCopy(2, printing = solA)),
            CopyAdded(aCopy(3, printing = solB)),
            CopyAdded(aCopy(4, printing = solA)),
        )
        val found = CopyFinder.candidates(state(), solA.oracleId, preferredPrintingId = solB.id, deckId = deckA.id)
        assertEquals(listOf("copy-3", "copy-4", "copy-2", "copy-1"), found.available.map { it.id.value })
        assertEquals(emptyList(), found.inOtherDecks)
    }

    @Test
    fun suggestionsOfferEachFreeCopyOnceAndListOtherDecksSeparately() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA)),
            CopyAdded(aCopy(2, printing = solA, containerId = deckB.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(9, deckB.id, solA.oracleId)),
            SlotFilled(SlotId("slot-9"), CopyId("copy-2")),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotAdded(aSlot(2, deckA.id, solA.oracleId)),
        )
        val suggestions = fillMissing.suggest(deckA.id)
        assertEquals(listOf(SlotId("slot-1"), SlotId("slot-2")), suggestions.map { it.slot.id })
        assertEquals(CopyId("copy-1"), suggestions[0].best?.id)
        assertNull(suggestions[1].best)
        assertEquals(listOf(CopyId("copy-2")), suggestions[1].inOtherDecks.map { it.id })
    }

    @Test
    fun fillingTakesChosenCopiesAndLeavesTheirOldDeckSlotMissing() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = solA)),
            CopyAdded(aCopy(2, printing = solA, containerId = deckB.id, origin = ContainerId.UNSORTED)),
            SlotAdded(aSlot(9, deckB.id, solA.oracleId)),
            SlotFilled(SlotId("slot-9"), CopyId("copy-2")),
            SlotAdded(aSlot(1, deckA.id, solA.oracleId)),
            SlotAdded(aSlot(2, deckA.id, solA.oracleId)),
        )
        fillMissing.fill(deckA.id, mapOf(SlotId("slot-1") to CopyId("copy-1"), SlotId("slot-2") to CopyId("copy-2")))
        val s = state()
        assertEquals(CopyId("copy-1"), s.slots.getValue(SlotId("slot-1")).copyId)
        assertEquals(CopyId("copy-2"), s.slots.getValue(SlotId("slot-2")).copyId)
        assertTrue(s.slots.getValue(SlotId("slot-9")).isMissing)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `MoveCopies`, `ReturnToOrigin`, `DismantleDeck`, `CopyFinder` and `FillMissingSlots`.

- [ ] **Step 3: Implement the use cases**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/MoveCopies.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Moves copies anywhere: between folders, into and out of decks, between decks (spec §6.5). */
class MoveCopies(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>, target: ContainerId, zone: Zone = Zone.MAIN): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Move a card" else "Move ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) { unique.forEach { moveCopy(it, target, zone) } }
        }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ReturnToOrigin.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Sends each copy back where it came from (spec §6.2). Copies with nowhere to go are left where they are. */
class ReturnToOrigin(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(copyIds: Collection<CopyId>): Batch? {
        val unique = copyIds.distinct()
        val label = if (unique.size == 1) "Return a card" else "Return ${unique.size} cards"
        return ledger.commit(label) { current ->
            plan(current, ids) {
                unique.forEach { id ->
                    val copy = state.copies[id] ?: throw CollectionError.NotFound("A card")
                    state.returnTarget(copy)?.let { moveCopy(id, it) }
                }
            }
        }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/DismantleDeck.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/**
 * Takes a deck apart (spec §6.5). Every copy goes back to its origin, or to [destination] when given. The slots stay
 * as a missing-only list, so the deck can be rebuilt later. Deleting the deck is a separate action.
 */
class DismantleDeck(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    suspend operator fun invoke(deckId: ContainerId, destination: ContainerId? = null): Batch? {
        val name = ledger.current().deck(deckId)?.name ?: throw CollectionError.NotFound("That deck")
        return ledger.commit("Dismantle $name") { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            if (destination != null) {
                val chosen = current.containers[destination] ?: throw CollectionError.NotFound("That folder")
                if (chosen is Container.Deck) throw CollectionError.InvalidOperation("Choose a folder or Unsorted.")
            }
            plan(current, ids) {
                current.copiesIn(deckId).forEach { copy ->
                    moveCopy(copy.id, destination ?: state.returnTarget(copy) ?: ContainerId.UNSORTED)
                }
            }
        }
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CopyFinder.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Finds owned copies that could go into a deck (spec §6.4, §6.5). */
object CopyFinder {
    /**
     * [available]: copies in Unsorted or a folder, best first. [inOtherDecks]: copies other decks hold, which the user
     * may take deliberately.
     */
    data class Candidates(val available: List<Copy>, val inOtherDecks: List<Copy>)

    fun candidates(
        state: CollectionState,
        oracleId: OracleId,
        preferredPrintingId: PrintingId?,
        deckId: ContainerId,
        exclude: Set<CopyId> = emptySet(),
    ): Candidates {
        val matching = state.copies.values.filter { it.oracleId == oracleId && it.containerId != deckId && it.id !in exclude }
        val (inDecks, free) = matching.partition { state.containers[it.containerId] is Container.Deck }
        val order = compareBy<Copy>(
            { if (it.containerId == ContainerId.UNSORTED) 0 else 1 },
            { if (it.printingId == preferredPrintingId) 0 else 1 },
            { -it.createdAt.toEpochMilliseconds() },
            { it.id.value },
        )
        return Candidates(free.sortedWith(order), inDecks.sortedWith(order))
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/FillMissingSlots.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

/** Builds a deck from owned copies (spec §6.5 "Fill missing"). */
class FillMissingSlots(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    /** [best] is the copy to use, if one is free; [inOtherDecks] are copies the user could take from another deck. */
    data class Suggestion(val slot: DeckSlot, val best: Copy?, val inOtherDecks: List<Copy>)

    /** One suggestion per missing slot, in zone order. Each free copy is offered to one slot at most. */
    suspend fun suggest(deckId: ContainerId): List<Suggestion> {
        val state = ledger.current()
        state.deck(deckId) ?: throw CollectionError.NotFound("That deck")
        val offered = mutableSetOf<CopyId>()
        return state.slotsOf(deckId)
            .filter { it.isMissing }
            .sortedWith(compareBy({ it.zone.ordinal }, { it.id.value }))
            .map { slot ->
                val found = CopyFinder.candidates(state, slot.oracleId, slot.preferredPrintingId, deckId, exclude = offered)
                val best = found.available.firstOrNull()?.also { offered += it.id }
                Suggestion(slot, best, found.inOtherDecks)
            }
    }

    /** Moves each chosen copy into the deck to fill its slot. Copies taken from other decks leave those slots missing. */
    suspend fun fill(deckId: ContainerId, choices: Map<SlotId, CopyId>): Batch? {
        val label = if (choices.size == 1) "Fill a missing card" else "Fill ${choices.size} missing cards"
        return ledger.commit(label) { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            plan(current, ids) { choices.forEach { (slotId, copyId) -> moveCopy(copyId, deckId, slotId = slotId) } }
        }
    }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `MoveReturnFillDismantleTest` runs 11 tests with 0 failures.

- [ ] **Step 5: Commit**

```bash
git add shared/domain/src
git commit -m "Move, return, fill missing and dismantle, keeping every deck slot consistent"
```

---
### Task 7: Containers, deck lists and deck checks

This task covers four things:
- Creating, renaming, moving, configuring and deleting folders and decks.
- Editing a deck's list directly: adding cards it wants but the user doesn't own yet, removing entries, changing zones.
- Changing a deck's format and home.
- `CheckDeck`, which reads a deck's format warnings from the catalog.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ManageContainers.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ManageSlots.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CheckDeck.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ContainersSlotsCheckTest.kt`

**Interfaces:**
- Consumes:
  - From Task 5: `plan`, `moveCopy` and `returnTarget`.
  - From Task 3: `Format`, `DeckCard`, `DeckRules`, `Printing.legalities` and `Printing.colorIdentity`.
  - From M0: `CatalogStore` and `FakeCatalogStore(printings, names)`.
- Produces:
  - **`ManageContainers(ledger, clock: Clock, ids)`:**
    - `createFolder(name: String, parentId: ContainerId? = null): ContainerId`.
    - `createDeck(name: String, format: FormatId, parentId: ContainerId? = null, homeContainerId: ContainerId = ContainerId.UNSORTED): ContainerId`.
    - `rename(id, name): Batch?` and `moveInto(id, parentId: ContainerId?): Batch?`.
    - `updateDeck(id, format: FormatId, homeContainerId: ContainerId): Batch?`.
    - `delete(id): Batch?`.
  - **`ManageSlots(ledger, ids)`:**
    - `addMissing(deckId, oracleId, preferredPrintingId: PrintingId? = null, zone: Zone = Zone.MAIN, count: Int = 1): Batch?`.
    - `remove(slotIds: Collection<SlotId>): Batch?`.
    - `setZone(slotId, zone): Batch?` and `setPreferredPrinting(slotId, printingId: PrintingId?): Batch?`.
  - **`CheckDeck(ledger, catalog: CatalogStore)`:** `suspend operator fun invoke(deckId: ContainerId): List<DeckWarning>`.

**Deletion rules:**
- **Unsorted** can't be deleted.
- **Deleting a folder:**
  - Its cards move to its parent folder, or to Unsorted at the top level. Their origins are kept, because the user didn't move them.
  - Its child folders and decks move up to its parent.
  - Decks whose home was this folder get its parent, or Unsorted, as their home.
- **Deleting a deck:**
  - Its cards return to their origins, like Dismantle, but they keep those origins, because the deck won't exist to return to.
  - Then its slots are removed and the deck is deleted.
- **Undo:** every deletion is one batch, so a single undo restores everything.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ContainersSlotsCheckTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.FakeCatalogStore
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
import kotlin.test.assertTrue

class ContainersSlotsCheckTest {
    private val ids = SequentialIds()
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val containers = ManageContainers(ledger, FakeClock(), ids)
    private val slots = ManageSlots(ledger, ids)

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1, legalities = mapOf("modern" to Legality.BANNED))
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2, legalities = mapOf("modern" to Legality.LEGAL))
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Burn", home = binder.id)

    private suspend fun seed(vararg events: CollectionEvent) {
        ledger.commit("seed") { listOf(ContainerCreated(binder), ContainerCreated(deck)) + events }
    }

    private suspend fun state() = ledger.current()

    @Test
    fun createsFoldersAndDecksWithNewIds() = runTest {
        val folder = containers.createFolder("  Trade binder ", parentId = null)
        val nested = containers.createDeck("Pauper Elves", FormatId.PAUPER, parentId = folder, homeContainerId = folder)
        val s = state()
        assertEquals("Trade binder", s.containers.getValue(folder).name)
        val created = s.deck(nested)!!
        assertEquals(FormatId.PAUPER, created.format)
        assertEquals(folder, created.parentId)
        assertEquals(folder, created.homeContainerId)
    }

    @Test
    fun namesAreRequiredAndUnsortedIsFixed() = runTest {
        assertFailsWith<CollectionError.InvalidOperation> { containers.createFolder(" ") }
        assertFailsWith<CollectionError.InvalidOperation> { containers.rename(ContainerId.UNSORTED, "Inbox") }
        assertFailsWith<CollectionError.InvalidOperation> { containers.delete(ContainerId.UNSORTED) }
    }

    @Test
    fun foldersCanMoveButNotIntoThemselves() = runTest {
        seed()
        val inner = containers.createFolder("Inner", parentId = binder.id)
        assertFailsWith<CollectionError.InvalidOperation> { containers.moveInto(binder.id, inner) }
        containers.moveInto(inner, null)
        assertEquals(null, state().containers.getValue(inner).parentId)
    }

    @Test
    fun deckSettingsChange() = runTest {
        seed()
        containers.updateDeck(deck.id, FormatId.MODERN, ContainerId.UNSORTED)
        val updated = state().deck(deck.id)!!
        assertEquals(FormatId.MODERN, updated.format)
        assertEquals(ContainerId.UNSORTED, updated.homeContainerId)
        assertFailsWith<CollectionError.InvalidOperation> { containers.updateDeck(deck.id, FormatId.MODERN, deck.id) }
    }

    @Test
    fun deletingAFolderMovesEverythingUpAndRepointsDeckHomes() = runTest {
        seed(CopyAdded(aCopy(1, printing = sol, containerId = binder.id, origin = ContainerId("somewhere"))))
        val inner = containers.createFolder("Inner", parentId = binder.id)

        containers.delete(binder.id)

        val s = state()
        assertTrue(binder.id !in s.containers)
        val copy = s.copies.getValue(CopyId("copy-1"))
        assertEquals(ContainerId.UNSORTED, copy.containerId)
        assertEquals(ContainerId("somewhere"), copy.originContainerId)
        assertEquals(null, s.containers.getValue(inner).parentId)
        assertEquals(ContainerId.UNSORTED, s.deck(deck.id)!!.homeContainerId)
    }

    @Test
    fun deletingADeckReturnsItsCardsAndOneUndoBringsItAllBack() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = bolt, containerId = deck.id, origin = binder.id)),
            SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            SlotAdded(aSlot(2, deck.id, sol.oracleId)),
        )
        val before = state()

        val batch = containers.delete(deck.id)!!

        val s = state()
        assertTrue(deck.id !in s.containers)
        assertTrue(s.slots.isEmpty())
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
        ledger.undo(batch.id)
        assertEquals(before, state())
    }

    @Test
    fun deckListsCanWantCardsTheUserDoesntOwn() = runTest {
        seed()
        slots.addMissing(deck.id, sol.oracleId, preferredPrintingId = sol.id, zone = Zone.SIDEBOARD, count = 2)
        val added = state().slotsOf(deck.id)
        assertEquals(2, added.size)
        assertTrue(added.all { it.isMissing && it.zone == Zone.SIDEBOARD && it.preferredPrintingId == sol.id })
    }

    @Test
    fun removingAFilledEntryReturnsItsCard() = runTest {
        seed(
            CopyAdded(aCopy(1, printing = bolt, containerId = deck.id, origin = binder.id)),
            SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
            SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
        )
        slots.remove(listOf(SlotId("slot-1")))
        val s = state()
        assertTrue(s.slots.isEmpty())
        assertEquals(binder.id, s.copies.getValue(CopyId("copy-1")).containerId)
    }

    @Test
    fun entriesCanChangeZoneAndPreferredPrinting() = runTest {
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)))
        slots.setZone(SlotId("slot-1"), Zone.MAYBEBOARD)
        slots.setPreferredPrinting(SlotId("slot-1"), sol.id)
        val slot = state().slots.getValue(SlotId("slot-1"))
        assertEquals(Zone.MAYBEBOARD, slot.zone)
        assertEquals(sol.id, slot.preferredPrintingId)
    }

    @Test
    fun checkDeckReadsLegalityForTheDecksFormat() = runTest {
        seed(SlotAdded(aSlot(1, deck.id, sol.oracleId)), SlotAdded(aSlot(2, deck.id, bolt.oracleId)))
        containers.updateDeck(deck.id, FormatId.MODERN, binder.id)
        val catalog = FakeCatalogStore(
            printings = listOf(sol, bolt),
            names = listOf(CardName(sol.oracleId, sol.name), CardName(bolt.oracleId, bolt.name)),
        )

        val warnings = CheckDeck(ledger, catalog)(deck.id)

        assertEquals(listOf(DeckWarning.DeckSize(2, 60..Int.MAX_VALUE), DeckWarning.NotLegal("Sol Ring", Legality.BANNED)), warnings)
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `ManageContainers`, `ManageSlots` and `CheckDeck`.

- [ ] **Step 3: Implement the use cases**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ManageContainers.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Folders and decks: create, rename, move, configure and delete (spec §6.2). Each action is one undoable batch. */
class ManageContainers(
    private val ledger: CollectionLedger,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    suspend fun createFolder(name: String, parentId: ContainerId? = null): ContainerId {
        val folder = Container.Folder(ContainerId(ids.next()), cleanName(name), parentId, clock.now())
        ledger.commit("Create ${folder.name}") { listOf(ContainerCreated(folder)) }
        return folder.id
    }

    suspend fun createDeck(
        name: String,
        format: FormatId,
        parentId: ContainerId? = null,
        homeContainerId: ContainerId = ContainerId.UNSORTED,
    ): ContainerId {
        val deck = Container.Deck(ContainerId(ids.next()), cleanName(name), parentId, clock.now(), format, homeContainerId)
        ledger.commit("Create ${deck.name}") { listOf(ContainerCreated(deck)) }
        return deck.id
    }

    suspend fun rename(id: ContainerId, name: String): Batch? {
        val clean = cleanName(name)
        return edit(id, "Rename to $clean") { container ->
            when (container) {
                is Container.Folder -> container.copy(name = clean)
                is Container.Deck -> container.copy(name = clean)
                Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be renamed.")
            }
        }
    }

    /** Puts a folder or deck inside [parentId], or at the top level when null. */
    suspend fun moveInto(id: ContainerId, parentId: ContainerId?): Batch? =
        edit(id, "Move folder") { it.withParent(parentId) }

    suspend fun updateDeck(id: ContainerId, format: FormatId, homeContainerId: ContainerId): Batch? =
        edit(id, "Change deck settings") { container ->
            (container as? Container.Deck)?.copy(format = format, homeContainerId = homeContainerId)
                ?: throw CollectionError.InvalidOperation("Only decks have a format and a home.")
        }

    suspend fun delete(id: ContainerId): Batch? {
        if (id == ContainerId.UNSORTED) throw CollectionError.InvalidOperation("Unsorted can't be deleted.")
        val name = ledger.current().containers[id]?.name ?: throw CollectionError.NotFound("That folder or deck")
        return ledger.commit("Delete $name") { current ->
            val container = current.containers[id] ?: throw CollectionError.NotFound("That folder or deck")
            val upward = container.parentId ?: ContainerId.UNSORTED
            plan(current, ids) {
                when (container) {
                    Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be deleted.")
                    is Container.Folder -> {
                        current.copiesIn(id).forEach { moveCopy(it.id, upward, recordOrigin = false) }
                        current.childrenOf(id).forEach { child ->
                            val latest = state.containers.getValue(child.id)
                            emit(ContainerEdited(latest, latest.withParent(container.parentId)))
                        }
                    }
                    is Container.Deck -> {
                        current.copiesIn(id).forEach { copy ->
                            // recordOrigin = false: the deck is gone, so it mustn't become anyone's origin.
                            moveCopy(copy.id, state.returnTarget(copy)?.takeIf { it != id } ?: ContainerId.UNSORTED, recordOrigin = false)
                        }
                        state.slotsOf(id).forEach { emit(SlotRemoved(it)) }
                    }
                }
                state.containers.values.filterIsInstance<Container.Deck>().filter { it.homeContainerId == id }.forEach { deck ->
                    emit(ContainerEdited(deck, deck.copy(homeContainerId = upward)))
                }
                emit(ContainerDeleted(state.containers.getValue(id)))
            }
        }
    }

    private suspend fun edit(id: ContainerId, label: String, change: (Container) -> Container): Batch? =
        ledger.commit(label) { current ->
            val before = current.containers[id] ?: throw CollectionError.NotFound("That folder or deck")
            if (before is Container.Unsorted) throw CollectionError.InvalidOperation("Unsorted can't be changed.")
            val after = change(before)
            if (after == before) emptyList() else listOf(ContainerEdited(before, after))
        }

    private fun cleanName(name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw CollectionError.InvalidOperation("A name is required.")
        return clean
    }
}

private fun Container.withParent(parentId: ContainerId?): Container = when (this) {
    is Container.Folder -> copy(parentId = parentId)
    is Container.Deck -> copy(parentId = parentId)
    Container.Unsorted -> throw CollectionError.InvalidOperation("Unsorted can't be moved.")
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ManageSlots.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved

/** Edits a deck's list directly: entries the user wants but doesn't own yet, removals, zones, preferred printings. */
class ManageSlots(private val ledger: CollectionLedger, private val ids: IdGenerator) {
    /** Adds [count] missing entries for a card (spec §6.5); Fill missing or a scan can satisfy them later. */
    suspend fun addMissing(
        deckId: ContainerId,
        oracleId: OracleId,
        preferredPrintingId: PrintingId? = null,
        zone: Zone = Zone.MAIN,
        count: Int = 1,
    ): Batch? {
        require(count >= 1) { "count must be at least 1" }
        return ledger.commit(if (count == 1) "Add a card to the list" else "Add $count cards to the list") { current ->
            current.deck(deckId) ?: throw CollectionError.NotFound("That deck")
            List(count) { SlotAdded(DeckSlot(SlotId(ids.next()), deckId, zone, oracleId, preferredPrintingId, copyId = null)) }
        }
    }

    /** Removes entries from a deck's list. A filled entry's card goes back to its origin first. */
    suspend fun remove(slotIds: Collection<SlotId>): Batch? {
        val unique = slotIds.distinct()
        return ledger.commit(if (unique.size == 1) "Remove a card from the list" else "Remove ${unique.size} cards from the list") { current ->
            plan(current, ids) {
                unique.forEach { slotId ->
                    val slot = state.slots[slotId] ?: throw CollectionError.NotFound("That deck entry")
                    slot.copyId?.let { copyId ->
                        val copy = state.copies.getValue(copyId)
                        moveCopy(copyId, state.returnTarget(copy) ?: ContainerId.UNSORTED)
                    }
                    emit(SlotRemoved(state.slots.getValue(slotId)))
                }
            }
        }
    }

    suspend fun setZone(slotId: SlotId, zone: Zone): Batch? = edit(slotId) { it.copy(zone = zone) }

    suspend fun setPreferredPrinting(slotId: SlotId, printingId: PrintingId?): Batch? =
        edit(slotId) { it.copy(preferredPrintingId = printingId) }

    private suspend fun edit(slotId: SlotId, change: (DeckSlot) -> DeckSlot): Batch? =
        ledger.commit("Edit deck entry") { current ->
            val before = current.slots[slotId] ?: throw CollectionError.NotFound("That deck entry")
            val after = change(before)
            if (after == before) emptyList() else listOf(SlotEdited(before, after))
        }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CheckDeck.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.Printing

/**
 * A deck's format warnings (spec §6.3). Every entry counts, filled or missing, because the list is the deck.
 * Each entry uses its preferred printing, or else the card's newest printing. Cards the catalog doesn't know are skipped.
 */
class CheckDeck(private val ledger: CollectionLedger, private val catalog: CatalogStore) {
    suspend operator fun invoke(deckId: ContainerId): List<DeckWarning> {
        val state = ledger.current()
        val deck = state.deck(deckId) ?: throw CollectionError.NotFound("That deck")
        val format = Format.of(deck.format)
        val newest = mutableMapOf<OracleId, Printing?>()
        val cards = state.slotsOf(deckId).mapNotNull { slot ->
            val printing = slot.preferredPrintingId?.let { catalog.printing(it) }
                ?: newest.getOrPut(slot.oracleId) { catalog.printingsOf(slot.oracleId).firstOrNull() }
                ?: return@mapNotNull null
            DeckCard(
                oracleId = slot.oracleId,
                name = printing.name,
                typeLine = printing.typeLine,
                zone = slot.zone,
                legality = format.id.scryfallKey?.let { printing.legalities[it] },
                colorIdentity = printing.colorIdentity,
            )
        }
        return DeckRules.warnings(format, cards)
    }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `ContainersSlotsCheckTest` runs 10 tests with 0 failures.

- [ ] **Step 5: Commit**

```bash
git add shared/domain/src
git commit -m "Manage folders, decks and deck lists, and check decks against their format"
```

---

### Task 8: Property tests for the collection invariants

These are the §11.2 domain properties, checked over random sequences of user actions:
- A copy is never in two places, and never fills two slots.
- Derived quantities always equal the number of copies.
- Undo of any batch restores the exact previous state.
- A finish is always legal for its printing.

The action generator and harness live in `:shared:testing`, so Task 11 can run the same actions against SQLite.

**Files:**
- Modify: `shared/testing/build.gradle.kts` (expose Kotest property)
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionHarness.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionActions.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionPropertiesTest.kt`

**Interfaces:**
- Consumes: every use case from Tasks 5–7, Task 4's `CollectionLedger` and `InMemoryCollectionStore`, and M0's `FakeCatalogStore`.
- Produces:
  - **`CollectionHarness(store: CollectionStore = InMemoryCollectionStore())`:** properties `ledger`, `catalog`, `addCopies`, `editCopy`, `removeCopies`, `moveCopies`, `returnToOrigin`, `dismantleDeck`, `fillMissing`, `containers` and `slots`, plus:
    - `suspend fun run(action: CollectionAction): Batch?`. It returns null when the action was rejected (`CollectionError`) or did nothing.
    - `fun assertFinishesLegal(state: CollectionState)`.
  - **Scenario data:** `object CollectionScenario { val printings: List<Printing> }`.
  - **Actions:**
    - `sealed interface CollectionAction`, with one case per user action.
    - `val collectionActions: Arb<CollectionAction>`.

- [ ] **Step 1: Expose Kotest to the shared test helpers**

In `shared/testing/build.gradle.kts`, add to `commonMain.dependencies`:

```kotlin
            api(libs.kotest.property)
```

- [ ] **Step 2: Write the harness and the action generator**

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionActions.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull

/**
 * One random user action. Indices pick from the current lists (containers, copies, slots, printings, finishes)
 * modulo their size when the action runs, so every generated action is meaningful whatever happened before it.
 */
sealed interface CollectionAction {
    data class Add(val printing: Int, val finish: Int, val target: Int, val count: Int, val zone: Int) : CollectionAction
    data class Move(val copy: Int, val target: Int, val zone: Int) : CollectionAction
    data class Return(val copy: Int) : CollectionAction
    data class Remove(val copy: Int) : CollectionAction
    data class Edit(val copy: Int, val printing: Int, val finish: Int) : CollectionAction
    data class CreateFolder(val parent: Int?) : CollectionAction
    data class CreateDeck(val parent: Int?, val home: Int) : CollectionAction
    data class Delete(val container: Int) : CollectionAction
    data class AddMissing(val deck: Int, val printing: Int, val zone: Int) : CollectionAction
    data class RemoveSlot(val slot: Int) : CollectionAction
    data class Dismantle(val deck: Int, val toFolder: Int?) : CollectionAction
    data class FillMissing(val deck: Int) : CollectionAction
    data class Undo(val back: Int) : CollectionAction
}

private val index = Arb.int(0..50)

val collectionActions: Arb<CollectionAction> = Arb.choice(
    Arb.bind(index, index, index, Arb.int(1..3), index) { p, f, t, c, z -> CollectionAction.Add(p, f, t, c, z) },
    Arb.bind(index, index, index) { c, t, z -> CollectionAction.Move(c, t, z) },
    index.map { CollectionAction.Return(it) },
    index.map { CollectionAction.Remove(it) },
    Arb.bind(index, index, index) { c, p, f -> CollectionAction.Edit(c, p, f) },
    index.orNull(0.5).map { CollectionAction.CreateFolder(it) },
    Arb.bind(index.orNull(0.5), index) { p, h -> CollectionAction.CreateDeck(p, h) },
    index.map { CollectionAction.Delete(it) },
    Arb.bind(index, index, index) { d, p, z -> CollectionAction.AddMissing(d, p, z) },
    index.map { CollectionAction.RemoveSlot(it) },
    Arb.bind(index, index.orNull(0.5)) { d, f -> CollectionAction.Dismantle(d, f) },
    index.map { CollectionAction.FillMissing(it) },
    Arb.int(0..3).map { CollectionAction.Undo(it) },
)
```

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionHarness.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.collection.AddCopies
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.DismantleDeck
import dev.edulpn.cardscanner.domain.collection.EditCopy
import dev.edulpn.cardscanner.domain.collection.FillMissingSlots
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.ManageContainers
import dev.edulpn.cardscanner.domain.collection.ManageSlots
import dev.edulpn.cardscanner.domain.collection.MoveCopies
import dev.edulpn.cardscanner.domain.collection.RemoveCopies
import dev.edulpn.cardscanner.domain.collection.ReturnToOrigin
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.domain.collection.ContainerId

/** Three cards, five printings, with deliberately different finishes so finish rules get exercised. */
object CollectionScenario {
    val printings: List<Printing> = listOf(
        aPrinting(1, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL)),
        aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL, Finish.FOIL), releasedAt = "2025-01-01"),
        aPrinting(3, name = "Lightning Bolt", oracle = 2, finishes = setOf(Finish.NONFOIL, Finish.FOIL, Finish.ETCHED)),
        aPrinting(4, name = "Island", oracle = 3, finishes = setOf(Finish.FOIL)),
        aPrinting(5, name = "Island", oracle = 3, finishes = setOf(Finish.NONFOIL)),
    )
}

/** The whole collection domain wired to one store, plus a runner for random [CollectionAction]s. */
class CollectionHarness(val store: CollectionStore = InMemoryCollectionStore()) {
    private val ids = SequentialIds()
    private val clock = FakeClock()
    val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    val catalog = FakeCatalogStore(
        printings = CollectionScenario.printings,
        names = CollectionScenario.printings.map { CardName(it.oracleId, it.name) }.distinct(),
    )
    val addCopies = AddCopies(ledger, clock, ids)
    val editCopy = EditCopy(ledger)
    val removeCopies = RemoveCopies(ledger, ids)
    val moveCopies = MoveCopies(ledger, ids)
    val returnToOrigin = ReturnToOrigin(ledger, ids)
    val dismantleDeck = DismantleDeck(ledger, ids)
    val fillMissing = FillMissingSlots(ledger, ids)
    val containers = ManageContainers(ledger, clock, ids)
    val slots = ManageSlots(ledger, ids)

    /** Runs [action]; returns its batch, or null when the domain rejected it or it changed nothing. */
    suspend fun run(action: CollectionAction): Batch? {
        val state = ledger.current()
        val allContainers = state.containers.values.sortedBy { it.id.value }
        val folders = allContainers.filter { it !is Container.Deck }
        val decks = allContainers.filterIsInstance<Container.Deck>()
        val copies = state.copies.values.sortedBy { it.id.value }
        val slotList = state.slots.values.sortedBy { it.id.value }
        val printings = CollectionScenario.printings
        fun <T> List<T>.pick(i: Int): T? = if (isEmpty()) null else this[i % size]
        fun zone(i: Int) = Zone.entries[i % Zone.entries.size]
        fun finish(i: Int) = Finish.entries[i % Finish.entries.size]
        return try {
            when (action) {
                is CollectionAction.Add -> {
                    val target = allContainers.pick(action.target)!!.id
                    addCopies(target, listOf(AddCopies.Request(printings.pick(action.printing)!!, finish(action.finish), action.count, zone = zone(action.zone))))
                }
                is CollectionAction.Move -> copies.pick(action.copy)?.let { moveCopies(listOf(it.id), allContainers.pick(action.target)!!.id, zone(action.zone)) }
                is CollectionAction.Return -> copies.pick(action.copy)?.let { returnToOrigin(listOf(it.id)) }
                is CollectionAction.Remove -> copies.pick(action.copy)?.let { removeCopies(listOf(it.id)) }
                is CollectionAction.Edit -> copies.pick(action.copy)?.let { copy ->
                    val sameCard = printings.filter { it.oracleId == copy.oracleId }
                    val printing = sameCard.pick(action.printing)!!
                    editCopy(copy.id, printing) { it.copy(printingId = printing.id, finish = finish(action.finish)) }
                }
                is CollectionAction.CreateFolder -> {
                    containers.createFolder("Folder", parentId = action.parent?.let { folders.filterIsInstance<Container.Folder>().pick(it)?.id })
                    latestBatch()
                }
                is CollectionAction.CreateDeck -> {
                    containers.createDeck(
                        "Deck",
                        FormatId.CASUAL,
                        parentId = action.parent?.let { folders.filterIsInstance<Container.Folder>().pick(it)?.id },
                        homeContainerId = folders.pick(action.home)?.id ?: ContainerId.UNSORTED,
                    )
                    latestBatch()
                }
                is CollectionAction.Delete -> allContainers.pick(action.container)?.let { containers.delete(it.id) }
                is CollectionAction.AddMissing -> decks.pick(action.deck)?.let { deck ->
                    val printing = printings.pick(action.printing)!!
                    slots.addMissing(deck.id, printing.oracleId, printing.id, zone(action.zone))
                }
                is CollectionAction.RemoveSlot -> slotList.pick(action.slot)?.let { slots.remove(listOf(it.id)) }
                is CollectionAction.Dismantle -> decks.pick(action.deck)?.let { deck ->
                    dismantleDeck(deck.id, destination = action.toFolder?.let { folders.pick(it)?.id })
                }
                is CollectionAction.FillMissing -> decks.pick(action.deck)?.let { deck ->
                    val choices = fillMissing.suggest(deck.id).mapNotNull { s -> s.best?.let { s.slot.id to it.id } }.toMap()
                    if (choices.isEmpty()) null else fillMissing.fill(deck.id, choices)
                }
                is CollectionAction.Undo -> ledger.history(limit = action.back + 1).getOrNull(action.back)?.let { ledger.undo(it.id) }
            }
        } catch (_: CollectionError) {
            null
        }
    }

    private suspend fun latestBatch(): Batch? = ledger.history(limit = 1).firstOrNull()?.let { store.batch(it.id) }

    /** Every copy's finish is one of its printing's finishes (spec §6.2). */
    fun assertFinishesLegal(state: CollectionState) {
        state.copies.values.forEach { copy ->
            val printing = CollectionScenario.printings.single { it.id == copy.printingId }
            check(copy.finish in printing.finishes) { "Copy ${copy.id.value} has ${copy.finish}, which ${printing.id.value} doesn't come in" }
        }
    }
}
```

- [ ] **Step 3: Write the property tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionPropertiesTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.testing.CollectionHarness
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.collectionActions
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The §11.2 domain properties over random sequences of user actions. */
class CollectionPropertiesTest {
    private val sequences = Arb.list(collectionActions, 1..40)

    @Test
    fun theInvariantsHoldAfterEveryAction() = runTest {
        checkAll(200, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { action ->
                harness.run(action)
                val state = harness.ledger.current()
                state.checkInvariants() // a copy is in one existing container and fills at most one slot, of its own deck
                harness.assertFinishesLegal(state)
                assertEquals((harness.store as InMemoryCollectionStore).state, state, "stored and published state differ after $action")
            }
        }
    }

    @Test
    fun quantitiesAlwaysEqualTheNumberOfCopies() = runTest {
        checkAll(100, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { harness.run(it) }
            val state = harness.ledger.current()
            state.containers.keys.forEach { container ->
                val copies = state.copiesIn(container)
                assertEquals(copies.size, state.quantitiesIn(container).values.sum())
                copies.groupBy { it.oracleId }.forEach { (oracle, same) -> assertEquals(same.size, state.quantitiesIn(container)[oracle]) }
            }
        }
    }

    @Test
    fun undoingABatchRestoresTheExactPreviousStateAndRedoingRestoresTheNext() = runTest {
        checkAll(200, sequences) { actions ->
            val harness = CollectionHarness()
            actions.forEach { action ->
                val before = harness.ledger.current()
                val batch = harness.run(action) ?: return@forEach
                val after = harness.ledger.current()

                val undo = harness.ledger.undo(batch.id)
                assertEquals(before, harness.ledger.current(), "undo of ${batch.label} after $action")
                harness.ledger.undo(undo.id)
                assertEquals(after, harness.ledger.current(), "redo of ${batch.label} after $action")
            }
        }
    }
}
```

- [ ] **Step 4: Run the property tests**

Run: `./gradlew :shared:domain:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `CollectionPropertiesTest` runs 3 tests with 0 failures.
- **If a property fails,** Kotest prints the shrunk action sequence and the seed. Treat it as a real domain bug: find it, then fix the domain code, not the property.
- **Recording a fix:** add the shrunk sequence as a regular unit test in the test file of the task the bug belongs to. Record it in the commit message as a deviation, and add a "Found by property tests" line in `docs/hardening-backlog.md`.

- [ ] **Step 5: Commit**

```bash
git add shared/testing shared/domain/src
git commit -m "Property-test the collection invariants, quantities and undo over random action sequences"
```

---
### Task 9: `collection.db` and the SQL store

This adds the user's own database (§7.1), a second SQLDelight database beside the catalog. `SqlCollectionStore` writes each batch's events to the current-state tables and appends the batch to the log, in one transaction (§11.1).

**Files:**
- Modify: `shared/data/build.gradle.kts` (second database, separate source folders)
- Create: `shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDriverFactory.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionRows.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDtos.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStore.kt`
- Create: `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/collection/AndroidCollectionDriverFactory.kt`
- Create: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/InMemoryCollectionDatabase.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDtosTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStoreTest.kt`

**Interfaces:**
- Consumes: Task 4's `CollectionStore`, `Batch`, `BatchSummary` and `CollectionLedger`; Task 2's events and state; Task 1's types and fixtures.
- Produces:
  - **Generated database:** `dev.edulpn.cardscanner.data.collection.db.CollectionDatabase` (generated), with `collectionQueries` including `putMeta(key, value)` and `metaValue(key)`.
  - **`fun interface CollectionDriverFactory { fun open(): SqlDriver }`.**
  - **`class SqlCollectionStore(database: CollectionDatabase, io: CoroutineDispatcher) : CollectionStore`.**
  - **`class AndroidCollectionDriverFactory(context: Context) : CollectionDriverFactory`**, which opens `collection.db`.
  - **jvmTest helper:** `fun inMemoryCollectionDatabase(): CollectionDatabase`.

**Known risks:**
- **Separate source folders.** Two SQLDelight databases in one module need separate source folders. This plan sets `srcDirs` on each database. If `srcDirs.setFrom(...)` isn't the 2.4.1 DSL, use `srcDirs(...)`; the folder layout stays the same.
- **Generated class names.** Table `container` generates a class `Container`, which clashes with the domain type, so the row is imported as `ContainerRow`. Likewise, `batch` generates `Batch`, imported as `BatchRow`. `card_copy` and `deck_slot` generate `Card_copy` and `Deck_slot`, and the `recentBatches` query generates `RecentBatches`. If SQLDelight names any of them differently, adapt the imports only.

- [ ] **Step 1: Configure the second database**

In `shared/data/build.gradle.kts`, replace the `sqldelight { … }` block with:

```kotlin
sqldelight {
    databases {
        create("CatalogDatabase") {
            packageName.set("dev.edulpn.cardscanner.data.catalog.db")
            srcDirs.setFrom("src/commonMain/sqldelight")
        }
        create("CollectionDatabase") {
            packageName.set("dev.edulpn.cardscanner.data.collection.db")
            srcDirs.setFrom("src/commonMain/collectionSqldelight")
        }
    }
}
```

- [ ] **Step 2: Write the schema**

`shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq`:

```sql
-- collection.db is the user's data: precious, backed up, and it refers to printings only by id (spec §7.1).
-- Current-state tables mirror CollectionState; batch and batch_event are the append-only change log (spec §6.6).

CREATE TABLE container (
  id TEXT NOT NULL PRIMARY KEY,
  kind TEXT NOT NULL,
  name TEXT NOT NULL,
  parent_id TEXT,
  format TEXT,
  home_id TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE card_copy (
  id TEXT NOT NULL PRIMARY KEY,
  printing_id TEXT NOT NULL,
  oracle_id TEXT NOT NULL,
  finish TEXT NOT NULL,
  condition TEXT NOT NULL,
  language TEXT NOT NULL,
  container_id TEXT NOT NULL,
  origin_id TEXT,
  price_paid_minor INTEGER,
  price_paid_currency TEXT,
  acquired_on TEXT,
  notes TEXT NOT NULL,
  flags TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE INDEX card_copy_container ON card_copy(container_id);
CREATE INDEX card_copy_printing ON card_copy(printing_id);

CREATE TABLE deck_slot (
  id TEXT NOT NULL PRIMARY KEY,
  deck_id TEXT NOT NULL,
  zone TEXT NOT NULL,
  oracle_id TEXT NOT NULL,
  preferred_printing_id TEXT,
  copy_id TEXT UNIQUE
);

CREATE INDEX deck_slot_deck ON deck_slot(deck_id);

CREATE TABLE batch (
  seq INTEGER PRIMARY KEY AUTOINCREMENT,
  id TEXT NOT NULL UNIQUE,
  label TEXT NOT NULL,
  created_at TEXT NOT NULL,
  undoes_id TEXT,
  undone_by_id TEXT
);

CREATE TABLE batch_event (
  batch_id TEXT NOT NULL,
  position INTEGER NOT NULL,
  payload TEXT NOT NULL,
  PRIMARY KEY (batch_id, position)
);

CREATE TABLE collection_meta (
  meta_key TEXT NOT NULL PRIMARY KEY,
  meta_value TEXT NOT NULL
);

INSERT INTO container(id, kind, name, parent_id, format, home_id, created_at)
VALUES ('unsorted', 'UNSORTED', 'Unsorted', NULL, NULL, NULL, '1970-01-01T00:00:00Z');

allContainers:
SELECT * FROM container;

allCopies:
SELECT * FROM card_copy;

allSlots:
SELECT * FROM deck_slot;

insertContainer:
INSERT INTO container VALUES ?;

replaceContainer:
INSERT OR REPLACE INTO container VALUES ?;

deleteContainer:
DELETE FROM container WHERE id = ?;

insertCopy:
INSERT INTO card_copy VALUES ?;

replaceCopy:
INSERT OR REPLACE INTO card_copy VALUES ?;

moveCopy:
UPDATE card_copy SET container_id = ?, origin_id = ? WHERE id = ?;

deleteCopy:
DELETE FROM card_copy WHERE id = ?;

insertSlot:
INSERT INTO deck_slot VALUES ?;

replaceSlot:
INSERT OR REPLACE INTO deck_slot VALUES ?;

setSlotCopy:
UPDATE deck_slot SET copy_id = ? WHERE id = ?;

deleteSlot:
DELETE FROM deck_slot WHERE id = ?;

insertBatch:
INSERT INTO batch(id, label, created_at, undoes_id) VALUES (?, ?, ?, ?);

markUndone:
UPDATE batch SET undone_by_id = ? WHERE id = ?;

insertEvent:
INSERT INTO batch_event(batch_id, position, payload) VALUES (?, ?, ?);

recentBatches:
SELECT batch.id, batch.label, batch.created_at, batch.undoes_id, batch.undone_by_id,
  (SELECT count(*) FROM batch_event WHERE batch_event.batch_id = batch.id) AS event_count
FROM batch
ORDER BY batch.seq DESC
LIMIT ?;

batchById:
SELECT * FROM batch WHERE id = ?;

eventsOf:
SELECT payload FROM batch_event WHERE batch_id = ? ORDER BY position;

putMeta:
INSERT OR REPLACE INTO collection_meta(meta_key, meta_value) VALUES (?, ?);

metaValue:
SELECT meta_value FROM collection_meta WHERE meta_key = ?;
```

- [ ] **Step 3: Write the failing tests**

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/InMemoryCollectionDatabase.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import java.util.Properties

/** A fresh `collection.db` in memory, created with the real schema. */
fun inMemoryCollectionDatabase(): CollectionDatabase =
    CollectionDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), CollectionDatabase.Schema))
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDtosTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectionDtosTest {
    private val copy = aCopy(1).copy(pricePaid = Money(250, Currency.EUR), acquiredOn = "2026-11-01", notes = "gift", flags = setOf(CopyFlag.SIGNED, CopyFlag.PROXY))
    private val deck = aDeck(1, format = FormatId.COMMANDER, home = ContainerId("folder-1"), parentId = ContainerId("folder-1"))
    private val slot = aSlot(1, deck.id, aPrinting(1).oracleId, zone = Zone.COMMANDER, preferred = aPrinting(1).id, copyId = copy.id)

    @Test
    fun everyEventSurvivesTheLog() {
        val events = listOf(
            CollectionEvent.CopyAdded(copy),
            CollectionEvent.CopyRemoved(copy),
            CollectionEvent.CopyMoved(copy.id, ContainerId.UNSORTED, deck.id, originBefore = null, originAfter = ContainerId.UNSORTED),
            CollectionEvent.CopyEdited(copy, copy.copy(notes = "")),
            CollectionEvent.SlotAdded(slot.copy(copyId = null)),
            CollectionEvent.SlotRemoved(slot.copy(copyId = null)),
            CollectionEvent.SlotEdited(slot, slot.copy(zone = Zone.MAIN, preferredPrintingId = null)),
            CollectionEvent.SlotFilled(slot.id, copy.id),
            CollectionEvent.SlotCleared(slot.id, copy.id),
            CollectionEvent.ContainerCreated(deck),
            CollectionEvent.ContainerEdited(aFolder(1), aFolder(1, name = "Renamed")),
            CollectionEvent.ContainerDeleted(Container.Unsorted),
        )
        events.forEach { event ->
            val json = encodeEvent(event)
            assertEquals(event, decodeEvent(json), json)
        }
    }
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStoreTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerDeleted
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyMoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotCleared
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotRemoved
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.Zone
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

class SqlCollectionStoreTest {
    private val database = inMemoryCollectionDatabase()
    private val store = SqlCollectionStore(database, Dispatchers.Unconfined)
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))

    private fun reopened() = SqlCollectionStore(database, Dispatchers.Unconfined)

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val bolt = aPrinting(2, name = "Lightning Bolt", oracle = 2)
    private val binder = aFolder(1, name = "Binder")
    private val spare = aFolder(2, name = "Spare")
    private val deck = aDeck(1, name = "Burn", format = FormatId.MODERN, home = binder.id)
    private val looseSol = aCopy(1, printing = sol).copy(pricePaid = Money(250, Currency.USD), acquiredOn = "2026-11-01", notes = "hi", flags = setOf(CopyFlag.SIGNED, CopyFlag.PROXY))
    private val deckBolt = aCopy(2, printing = bolt, containerId = deck.id, origin = binder.id)

    @Test
    fun aNewDatabaseHoldsOnlyUnsorted() = runTest {
        assertEquals(CollectionState.EMPTY, store.load())
    }

    @Test
    fun everyKindOfEventLandsInTheTables() = runTest {
        ledger.commit("Set up") {
            listOf(
                ContainerCreated(binder),
                ContainerCreated(spare),
                ContainerCreated(deck),
                CopyAdded(looseSol),
                CopyAdded(deckBolt),
                SlotAdded(aSlot(1, deck.id, bolt.oracleId)),
                SlotFilled(aSlot(1, deck.id, bolt.oracleId).id, deckBolt.id),
                SlotAdded(aSlot(2, deck.id, sol.oracleId)),
            )
        }
        assertEquals(ledger.current(), reopened().load())

        val moved = looseSol.copy(containerId = binder.id, originContainerId = ContainerId.UNSORTED)
        ledger.commit("Change things") {
            listOf(
                CopyMoved(looseSol.id, ContainerId.UNSORTED, binder.id, originBefore = null, originAfter = ContainerId.UNSORTED),
                CopyEdited(moved, moved.copy(condition = Condition.LP, notes = "")),
                SlotEdited(aSlot(2, deck.id, sol.oracleId), aSlot(2, deck.id, sol.oracleId, zone = Zone.SIDEBOARD, preferred = sol.id)),
                ContainerEdited(binder, binder.copy(name = "Trade binder")),
            )
        }
        assertEquals(ledger.current(), reopened().load())

        ledger.commit("Clean up") { current ->
            listOf(
                SlotCleared(aSlot(1, deck.id, bolt.oracleId).id, deckBolt.id),
                CopyMoved(deckBolt.id, deck.id, ContainerId.UNSORTED, originBefore = binder.id, originAfter = deck.id),
                SlotRemoved(current.slots.getValue(aSlot(1, deck.id, bolt.oracleId).id).copy(copyId = null)),
                SlotRemoved(current.slots.getValue(aSlot(2, deck.id, sol.oracleId).id)),
                CopyRemoved(current.copies.getValue(looseSol.id)),
                ContainerDeleted(spare),
            )
        }
        assertEquals(ledger.current(), reopened().load())
    }

    @Test
    fun historyIsNewestFirstAndRemembersUndo() = runTest {
        val create = ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }!!
        val add = ledger.commit("Add Sol Ring") { listOf(CopyAdded(looseSol)) }!!
        val undo = ledger.undo(add.id)

        val history = reopened().history(limit = 10)

        assertEquals(listOf(undo.id, add.id, create.id), history.map { it.id })
        assertEquals(add.id, history[0].undoesBatchId)
        assertEquals(undo.id, history[1].undoneByBatchId)
        assertEquals(listOf(1, 1, 1), history.map { it.eventCount })
        assertEquals(listOf(undo.id), reopened().history(limit = 1).map { it.id })
    }

    @Test
    fun aBatchComesBackWithItsEventsInOrder() = runTest {
        val batch = ledger.commit("Set up") { listOf(ContainerCreated(binder), CopyAdded(looseSol.copy(containerId = binder.id))) }!!
        assertEquals(batch, reopened().batch(batch.id))
        assertNull(reopened().batch(BatchId("missing")))
    }

    @Test
    fun aFailingBatchLeavesNothingBehind() = runTest {
        val broken = Batch(BatchId("broken"), "Broken", clock.now, listOf(CopyAdded(looseSol), CopyAdded(looseSol)))
        assertFails { store.commit(broken) }
        assertEquals(CollectionState.EMPTY, reopened().load())
        assertEquals(emptyList(), reopened().history(limit = 10))
    }
}
```

- [ ] **Step 4: Run the tests to verify they fail**

Run: `./gradlew :shared:data:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `SqlCollectionStore`, `encodeEvent` and `decodeEvent`. If it fails earlier, while generating `CollectionDatabase`, fix the Step 1 DSL first.

- [ ] **Step 5: Implement rows, the log format and the store**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDriverFactory.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver

/** Opens `collection.db`, creating it with the schema on first use. */
fun interface CollectionDriverFactory {
    fun open(): SqlDriver
}
```

`shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/collection/AndroidCollectionDriverFactory.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase

class AndroidCollectionDriverFactory(private val context: Context) : CollectionDriverFactory {
    override fun open(): SqlDriver = AndroidSqliteDriver(CollectionDatabase.Schema, context, DATABASE_NAME)

    private companion object {
        const val DATABASE_NAME = "collection.db"
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionRows.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Card_copy
import dev.edulpn.cardscanner.data.collection.db.Deck_slot
import dev.edulpn.cardscanner.domain.catalog.Currency
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Money
import dev.edulpn.cardscanner.domain.catalog.OracleId
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.Condition
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyFlag
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.domain.collection.Zone
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import dev.edulpn.cardscanner.data.collection.db.Container as ContainerRow

internal const val KIND_UNSORTED = "UNSORTED"
internal const val KIND_FOLDER = "FOLDER"
internal const val KIND_DECK = "DECK"

internal fun Container.toRow(): ContainerRow = when (this) {
    Container.Unsorted -> ContainerRow(id.value, KIND_UNSORTED, name, null, null, null, createdAt.toString())
    is Container.Folder -> ContainerRow(id.value, KIND_FOLDER, name, parentId?.value, null, null, createdAt.toString())
    is Container.Deck -> ContainerRow(id.value, KIND_DECK, name, parentId?.value, format.name, homeContainerId.value, createdAt.toString())
}

internal fun ContainerRow.toDomain(): Container = when (kind) {
    KIND_UNSORTED -> Container.Unsorted
    KIND_FOLDER -> Container.Folder(ContainerId(id), name, parent_id?.let(::ContainerId), Instant.parse(created_at))
    KIND_DECK -> Container.Deck(
        id = ContainerId(id),
        name = name,
        parentId = parent_id?.let(::ContainerId),
        createdAt = Instant.parse(created_at),
        format = FormatId.valueOf(requireNotNull(format) { "Deck $id has no format" }),
        homeContainerId = ContainerId(requireNotNull(home_id) { "Deck $id has no home" }),
    )
    else -> error("Unknown container kind: $kind")
}

internal fun Copy.toRow(): Card_copy = Card_copy(
    id = id.value,
    printing_id = printingId.value,
    oracle_id = oracleId.value,
    finish = finish.name,
    condition = condition.name,
    language = language.code,
    container_id = containerId.value,
    origin_id = originContainerId?.value,
    price_paid_minor = pricePaid?.minorUnits,
    price_paid_currency = pricePaid?.currency?.name,
    acquired_on = acquiredOn,
    notes = notes,
    flags = flags.sortedBy { it.ordinal }.joinToString(",") { it.name },
    created_at = createdAt.toString(),
)

internal fun Card_copy.toDomain(): Copy = Copy(
    id = CopyId(id),
    printingId = PrintingId(printing_id),
    oracleId = OracleId(oracle_id),
    finish = Finish.valueOf(finish),
    condition = Condition.valueOf(condition),
    language = Language(language),
    containerId = ContainerId(container_id),
    originContainerId = origin_id?.let(::ContainerId),
    pricePaid = price_paid_minor?.let { Money(it, Currency.valueOf(requireNotNull(price_paid_currency))) },
    acquiredOn = acquired_on,
    notes = notes,
    flags = flags.split(',').filter { it.isNotEmpty() }.map(CopyFlag::valueOf).toSet(),
    createdAt = Instant.parse(created_at),
)

internal fun DeckSlot.toRow(): Deck_slot =
    Deck_slot(id.value, deckId.value, zone.name, oracleId.value, preferredPrintingId?.value, copyId?.value)

internal fun Deck_slot.toDomain(): DeckSlot = DeckSlot(
    id = SlotId(id),
    deckId = ContainerId(deck_id),
    zone = Zone.valueOf(zone),
    oracleId = OracleId(oracle_id),
    preferredPrintingId = preferred_printing_id?.let(::PrintingId),
    copyId = copy_id?.let(::CopyId),
)
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDtos.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.Card_copy
import dev.edulpn.cardscanner.data.collection.db.Deck_slot
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Copy
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.DeckSlot
import dev.edulpn.cardscanner.domain.collection.SlotId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import dev.edulpn.cardscanner.data.collection.db.Container as ContainerRow

/** The change log's JSON format. Field names are stable: logs written by one version are read by every later one. */
internal val collectionJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
}

@Serializable
internal data class CopyDto(
    val id: String,
    val printingId: String,
    val oracleId: String,
    val finish: String,
    val condition: String,
    val language: String,
    val containerId: String,
    val originId: String? = null,
    val pricePaidMinor: Long? = null,
    val pricePaidCurrency: String? = null,
    val acquiredOn: String? = null,
    val notes: String = "",
    val flags: String = "",
    val createdAt: String,
)

@Serializable
internal data class ContainerDto(
    val id: String,
    val kind: String,
    val name: String,
    val parentId: String? = null,
    val format: String? = null,
    val homeId: String? = null,
    val createdAt: String,
)

@Serializable
internal data class SlotDto(
    val id: String,
    val deckId: String,
    val zone: String,
    val oracleId: String,
    val preferredPrintingId: String? = null,
    val copyId: String? = null,
)

@Serializable
internal sealed interface EventDto {
    @Serializable @SerialName("copy_added")
    data class CopyAdded(val copy: CopyDto) : EventDto

    @Serializable @SerialName("copy_removed")
    data class CopyRemoved(val copy: CopyDto) : EventDto

    @Serializable @SerialName("copy_moved")
    data class CopyMoved(val copyId: String, val from: String, val to: String, val originBefore: String? = null, val originAfter: String? = null) : EventDto

    @Serializable @SerialName("copy_edited")
    data class CopyEdited(val before: CopyDto, val after: CopyDto) : EventDto

    @Serializable @SerialName("slot_added")
    data class SlotAdded(val slot: SlotDto) : EventDto

    @Serializable @SerialName("slot_removed")
    data class SlotRemoved(val slot: SlotDto) : EventDto

    @Serializable @SerialName("slot_edited")
    data class SlotEdited(val before: SlotDto, val after: SlotDto) : EventDto

    @Serializable @SerialName("slot_filled")
    data class SlotFilled(val slotId: String, val copyId: String) : EventDto

    @Serializable @SerialName("slot_cleared")
    data class SlotCleared(val slotId: String, val copyId: String) : EventDto

    @Serializable @SerialName("container_created")
    data class ContainerCreated(val container: ContainerDto) : EventDto

    @Serializable @SerialName("container_edited")
    data class ContainerEdited(val before: ContainerDto, val after: ContainerDto) : EventDto

    @Serializable @SerialName("container_deleted")
    data class ContainerDeleted(val container: ContainerDto) : EventDto
}

internal fun encodeEvent(event: CollectionEvent): String = collectionJson.encodeToString(EventDto.serializer(), event.toDto())

internal fun decodeEvent(json: String): CollectionEvent = collectionJson.decodeFromString(EventDto.serializer(), json).toDomain()

private fun Copy.toDto(): CopyDto = toRow().let {
    CopyDto(it.id, it.printing_id, it.oracle_id, it.finish, it.condition, it.language, it.container_id, it.origin_id,
        it.price_paid_minor, it.price_paid_currency, it.acquired_on, it.notes, it.flags, it.created_at)
}

private fun CopyDto.toDomain(): Copy = Card_copy(id, printingId, oracleId, finish, condition, language, containerId, originId,
    pricePaidMinor, pricePaidCurrency, acquiredOn, notes, flags, createdAt).toDomain()

private fun Container.toDto(): ContainerDto = toRow().let {
    ContainerDto(it.id, it.kind, it.name, it.parent_id, it.format, it.home_id, it.created_at)
}

private fun ContainerDto.toDomain(): Container = ContainerRow(id, kind, name, parentId, format, homeId, createdAt).toDomain()

private fun DeckSlot.toDto(): SlotDto = toRow().let { SlotDto(it.id, it.deck_id, it.zone, it.oracle_id, it.preferred_printing_id, it.copy_id) }

private fun SlotDto.toDomain(): DeckSlot = Deck_slot(id, deckId, zone, oracleId, preferredPrintingId, copyId).toDomain()

private fun CollectionEvent.toDto(): EventDto = when (this) {
    is CollectionEvent.CopyAdded -> EventDto.CopyAdded(copy.toDto())
    is CollectionEvent.CopyRemoved -> EventDto.CopyRemoved(copy.toDto())
    is CollectionEvent.CopyMoved -> EventDto.CopyMoved(copyId.value, from.value, to.value, originBefore?.value, originAfter?.value)
    is CollectionEvent.CopyEdited -> EventDto.CopyEdited(before.toDto(), after.toDto())
    is CollectionEvent.SlotAdded -> EventDto.SlotAdded(slot.toDto())
    is CollectionEvent.SlotRemoved -> EventDto.SlotRemoved(slot.toDto())
    is CollectionEvent.SlotEdited -> EventDto.SlotEdited(before.toDto(), after.toDto())
    is CollectionEvent.SlotFilled -> EventDto.SlotFilled(slotId.value, copyId.value)
    is CollectionEvent.SlotCleared -> EventDto.SlotCleared(slotId.value, copyId.value)
    is CollectionEvent.ContainerCreated -> EventDto.ContainerCreated(container.toDto())
    is CollectionEvent.ContainerEdited -> EventDto.ContainerEdited(before.toDto(), after.toDto())
    is CollectionEvent.ContainerDeleted -> EventDto.ContainerDeleted(container.toDto())
}

private fun EventDto.toDomain(): CollectionEvent = when (this) {
    is EventDto.CopyAdded -> CollectionEvent.CopyAdded(copy.toDomain())
    is EventDto.CopyRemoved -> CollectionEvent.CopyRemoved(copy.toDomain())
    is EventDto.CopyMoved -> CollectionEvent.CopyMoved(CopyId(copyId), ContainerId(from), ContainerId(to), originBefore?.let(::ContainerId), originAfter?.let(::ContainerId))
    is EventDto.CopyEdited -> CollectionEvent.CopyEdited(before.toDomain(), after.toDomain())
    is EventDto.SlotAdded -> CollectionEvent.SlotAdded(slot.toDomain())
    is EventDto.SlotRemoved -> CollectionEvent.SlotRemoved(slot.toDomain())
    is EventDto.SlotEdited -> CollectionEvent.SlotEdited(before.toDomain(), after.toDomain())
    is EventDto.SlotFilled -> CollectionEvent.SlotFilled(SlotId(slotId), CopyId(copyId))
    is EventDto.SlotCleared -> CollectionEvent.SlotCleared(SlotId(slotId), CopyId(copyId))
    is EventDto.ContainerCreated -> CollectionEvent.ContainerCreated(container.toDomain())
    is EventDto.ContainerEdited -> CollectionEvent.ContainerEdited(before.toDomain(), after.toDomain())
    is EventDto.ContainerDeleted -> CollectionEvent.ContainerDeleted(container.toDomain())
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStore.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.collection.Batch
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.BatchSummary
import dev.edulpn.cardscanner.domain.collection.CollectionEvent
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.CollectionStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * `collection.db` behind the [CollectionStore] port. Each batch updates the current-state tables event by event and is
 * appended to the log in the same transaction, so a failure leaves both untouched (spec §6.6, §11.1).
 */
class SqlCollectionStore(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : CollectionStore {
    private val queries get() = database.collectionQueries

    override suspend fun load(): CollectionState = withContext(io) {
        CollectionState(
            containers = queries.allContainers().executeAsList().map { it.toDomain() }.associateBy { it.id },
            copies = queries.allCopies().executeAsList().map { it.toDomain() }.associateBy { it.id },
            slots = queries.allSlots().executeAsList().map { it.toDomain() }.associateBy { it.id },
        )
    }

    override suspend fun commit(batch: Batch) {
        withContext(io) {
            database.transaction {
                batch.events.forEach(::write)
                queries.insertBatch(batch.id.value, batch.label, batch.createdAt.toString(), batch.undoesBatchId?.value)
                batch.events.forEachIndexed { position, event ->
                    queries.insertEvent(batch.id.value, position.toLong(), encodeEvent(event))
                }
                batch.undoesBatchId?.let { queries.markUndone(batch.id.value, it.value) }
            }
        }
    }

    override suspend fun history(limit: Int): List<BatchSummary> = withContext(io) {
        queries.recentBatches(limit.toLong()).executeAsList().map {
            BatchSummary(
                id = BatchId(it.id),
                label = it.label,
                createdAt = Instant.parse(it.created_at),
                eventCount = it.event_count.toInt(),
                undoesBatchId = it.undoes_id?.let(::BatchId),
                undoneByBatchId = it.undone_by_id?.let(::BatchId),
            )
        }
    }

    override suspend fun batch(id: BatchId): Batch? = withContext(io) {
        queries.batchById(id.value).executeAsOneOrNull()?.let { row ->
            Batch(
                id = BatchId(row.id),
                label = row.label,
                createdAt = Instant.parse(row.created_at),
                events = queries.eventsOf(row.id).executeAsList().map(::decodeEvent),
                undoesBatchId = row.undoes_id?.let(::BatchId),
                undoneByBatchId = row.undone_by_id?.let(::BatchId),
            )
        }
    }

    private fun write(event: CollectionEvent) {
        when (event) {
            is CollectionEvent.CopyAdded -> queries.insertCopy(event.copy.toRow())
            is CollectionEvent.CopyRemoved -> queries.deleteCopy(event.copy.id.value)
            is CollectionEvent.CopyMoved -> queries.moveCopy(event.to.value, event.originAfter?.value, event.copyId.value)
            is CollectionEvent.CopyEdited -> queries.replaceCopy(event.after.toRow())
            is CollectionEvent.SlotAdded -> queries.insertSlot(event.slot.toRow())
            is CollectionEvent.SlotRemoved -> queries.deleteSlot(event.slot.id.value)
            is CollectionEvent.SlotEdited -> queries.replaceSlot(event.after.toRow())
            is CollectionEvent.SlotFilled -> queries.setSlotCopy(event.copyId.value, event.slotId.value)
            is CollectionEvent.SlotCleared -> queries.setSlotCopy(null, event.slotId.value)
            is CollectionEvent.ContainerCreated -> queries.insertContainer(event.container.toRow())
            is CollectionEvent.ContainerEdited -> queries.replaceContainer(event.after.toRow())
            is CollectionEvent.ContainerDeleted -> queries.deleteContainer(event.container.id.value)
        }
    }
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :shared:data:jvmTest :shared:data:compileAndroidMain :shared:data:compileKotlinIosSimulatorArm64 --console=plain`
Expected: `BUILD SUCCESSFUL`. `CollectionDtosTest` runs 1 test and `SqlCollectionStoreTest` runs 5, with 0 failures. Every catalog test still passes, which proves the catalog database still generates from its own folder.

- [ ] **Step 7: Commit**

```bash
git add shared/data
git commit -m "Store the collection in collection.db: state tables plus the change log, one transaction per batch"
```

---

### Task 10: Scryfall card migrations

Scryfall sometimes merges a card id into another or deletes it. §7.3 step 5 says these migrations must be applied to `collection.db`, so copies never point at a merged id.
- **Merges** become one batch of `CopyEdited` and `SlotEdited` events. A merged copy keeps its finish when the new printing has it, and otherwise takes the new printing's first finish.
- **Deletions** leave the copy as it is and report it, so M1b can show it as "needs attention".
- **The checkpoint** records the newest applied migration, so each run only reads what's new.
- **Scheduling** (after each catalog refresh, through WorkManager) is M1b.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ScryfallMigrations.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt` (add `MigrationDto`)
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt` (add `migrations(page)`)
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSource.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlMigrationCheckpoint.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/MigrationFakes.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ApplyScryfallMigrationsTest.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSourceTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlMigrationCheckpointTest.kt`

**Interfaces:**
- Consumes:
  - From Task 4: the ledger.
  - From Task 9: `CollectionDatabase` (`putMeta` and `metaValue`), and the jvmTest helper `inMemoryCollectionDatabase()`.
  - From M0: `ScryfallClient`'s private `getJson(path, lane)`, `ListDto`, `ScryfallLane.GENERAL`, `CatalogStore` and `FakeCatalogStore`.
- Produces:
  - **`CardMigration`:** `data class CardMigration(id: String, strategy: CardMigration.Strategy, oldPrintingId: PrintingId, newPrintingId: PrintingId?)`, with `Strategy { MERGE, DELETE }`.
  - **`interface CardMigrationSource`:** `suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration>`, returned oldest first.
  - **`interface MigrationCheckpoint`:** `suspend fun lastAppliedId(): String?` and `suspend fun setLastAppliedId(id: String)`.
  - **`ApplyScryfallMigrations(ledger, source, checkpoint, catalog: CatalogStore)`:**
    - `suspend operator fun invoke(): ApplyScryfallMigrations.Result`.
    - `data class Result(updatedCopies: Int, updatedSlots: Int, copiesOnDeletedPrintings: List<CopyId>)`.
  - **Data classes:**
    - `ScryfallClient.migrations(page: Int = 1): ListDto<MigrationDto>`.
    - `ScryfallMigrationSource(client: ScryfallClient, maxPages: Int = 200)`.
    - `SqlMigrationCheckpoint(database: CollectionDatabase, io: CoroutineDispatcher)`.
  - **Fakes in `dev.edulpn.cardscanner.testing`:** `FakeMigrationSource(var migrations: List<CardMigration>)` with `lastRequestedAfter`, and `FakeMigrationCheckpoint(var lastId: String?)`.

**API facts** (checked on 2026-11-29):
- `GET https://api.scryfall.com/migrations?page=N` returns a list object. It has `has_more`, `next_page`, and `data` items with these fields: `id`, `performed_at`, `migration_strategy` (`merge` or `delete`), `old_scryfall_id` and `new_scryfall_id` (null for deletes).
- Pages hold 350 entries, newest first.
- Calls go through the GENERAL lane of the rate limiter.

- [ ] **Step 1: Write the failing tests**

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/MigrationFakes.kt`:

```kotlin
package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint

/** Returns [migrations] after the given id, oldest first, like the real source. */
class FakeMigrationSource(var migrations: List<CardMigration> = emptyList()) : CardMigrationSource {
    var lastRequestedAfter: String? = "never called"
        private set

    override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> {
        lastRequestedAfter = lastAppliedId
        val start = migrations.indexOfFirst { it.id == lastAppliedId } + 1
        return migrations.drop(start)
    }
}

class FakeMigrationCheckpoint(var lastId: String? = null) : MigrationCheckpoint {
    override suspend fun lastAppliedId(): String? = lastId
    override suspend fun setLastAppliedId(id: String) {
        lastId = id
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ApplyScryfallMigrationsTest.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
import dev.edulpn.cardscanner.testing.FakeMigrationSource
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplyScryfallMigrationsTest {
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val old = aPrinting(1, name = "Old Sol", oracle = 1, finishes = setOf(Finish.FOIL))
    private val merged = aPrinting(2, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.NONFOIL))
    private val otherCard = aPrinting(3, name = "Renamed Card", oracle = 9)
    private val gone = aPrinting(4, name = "Deleted", oracle = 4)
    private val chainStart = aPrinting(5, name = "Chain", oracle = 5)
    private val catalog = FakeCatalogStore(
        printings = listOf(merged, otherCard),
        names = listOf(CardName(merged.oracleId, merged.name), CardName(otherCard.oracleId, otherCard.name)),
    )
    private val source = FakeMigrationSource()
    private val checkpoint = FakeMigrationCheckpoint()
    private val apply = ApplyScryfallMigrations(ledger, source, checkpoint, catalog)
    private val deck = aDeck(1)

    private fun merge(id: String, from: Int, to: Int) =
        CardMigration(id, CardMigration.Strategy.MERGE, aPrinting(from).id, aPrinting(to).id)

    @Test
    fun mergedCopiesAndSlotsMoveToTheNewPrintingInOneBatch() = runTest {
        ledger.commit("seed") {
            listOf(
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL)),
                CopyAdded(aCopy(2, printing = old, containerId = deck.id, origin = ContainerId.UNSORTED, finish = Finish.FOIL)),
                SlotAdded(aSlot(1, deck.id, old.oracleId, preferred = old.id)),
                SlotFilled(SlotId("slot-1"), CopyId("copy-2")),
            )
        }
        source.migrations = listOf(merge("m1", from = 1, to = 2))

        val result = apply()

        val state = ledger.current()
        val copy = state.copies.getValue(CopyId("copy-1"))
        assertEquals(merged.id, copy.printingId)
        assertEquals(Finish.NONFOIL, copy.finish) // FOIL isn't available on the new printing
        assertEquals(merged.id, state.slots.getValue(SlotId("slot-1")).preferredPrintingId)
        assertEquals(ApplyScryfallMigrations.Result(updatedCopies = 2, updatedSlots = 1, copiesOnDeletedPrintings = emptyList()), result)
        assertEquals("m1", checkpoint.lastId)
        assertEquals(listOf("Scryfall card updates", "seed"), ledger.history().map { it.label })
    }

    @Test
    fun aMergeIntoAnotherCardUpdatesTheSlotItFills() = runTest {
        ledger.commit("seed") {
            listOf(
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = chainStart, containerId = deck.id, origin = ContainerId.UNSORTED)),
                SlotAdded(aSlot(1, deck.id, chainStart.oracleId)),
                SlotFilled(SlotId("slot-1"), CopyId("copy-1")),
            )
        }
        source.migrations = listOf(merge("m1", from = 5, to = 6), merge("m2", from = 6, to = 3))

        apply()

        val state = ledger.current()
        assertEquals(otherCard.id, state.copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(otherCard.oracleId, state.slots.getValue(SlotId("slot-1")).oracleId)
        state.checkInvariants()
    }

    @Test
    fun deletedPrintingsAreReportedNotTouched() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = gone))) }
        source.migrations = listOf(CardMigration("d1", CardMigration.Strategy.DELETE, gone.id, newPrintingId = null))

        val result = apply()

        assertEquals(listOf(CopyId("copy-1")), result.copiesOnDeletedPrintings)
        assertEquals(gone.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals("d1", checkpoint.lastId)
    }

    @Test
    fun onlyNewMigrationsAreRead() = runTest {
        checkpoint.lastId = "m1"
        source.migrations = listOf(merge("m1", 1, 2))

        val result = apply()

        assertEquals("m1", source.lastRequestedAfter)
        assertEquals(ApplyScryfallMigrations.Result(0, 0, emptyList()), result)
        assertEquals(emptyList(), ledger.history())
    }

    @Test
    fun aMergeToAPrintingTheCatalogLacksIsRetriedOnceTheCatalogHasIt() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        source.migrations = listOf(merge("m1", from = 1, to = 99))

        apply()

        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(null, checkpoint.lastId)

        val arrived = aPrinting(99, name = "Sol Ring", oracle = 1, finishes = setOf(Finish.FOIL))
        catalog.printings = listOf(merged, otherCard, arrived)
        apply()

        assertEquals(arrived.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals("m1", checkpoint.lastId)
    }
}
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSourceTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.collection.CardMigration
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

class ScryfallMigrationSourceTest {
    private val requested = mutableListOf<String>()

    private fun migration(id: String, strategy: String, old: Int, new: Int?) =
        """{"object":"migration","id":"$id","performed_at":"2026-11-12","migration_strategy":"$strategy",
            "old_scryfall_id":"${testUuid(old)}","new_scryfall_id":${new?.let { "\"${testUuid(it)}\"" } ?: "null"},"note":null}"""

    private val pages = mapOf(
        "1" to """{"object":"list","has_more":true,"next_page":"https://api.scryfall.com/migrations?page=2","data":[
            ${migration("m4", "merge", 7, 8)},${migration("m3", "delete", 5, null)}]}""",
        "2" to """{"object":"list","has_more":false,"data":[
            ${migration("m2", "merge", 3, 4)},${migration("m1", "merge", 1, 2)}]}""",
    )

    private fun TestScope.source(): ScryfallMigrationSource {
        val engine = MockEngine { request ->
            requested += request.url.toString()
            respond(pages.getValue(request.url.parameters["page"] ?: "1"), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = ScryfallClient(scryfallHttpClient(engine, appVersion = "test", json = scryfallJson()), RateLimiter(testScheduler.timeSource))
        return ScryfallMigrationSource(client)
    }

    @Test
    fun readsEveryPageOnTheFirstRunAndReturnsOldestFirst() = runTest {
        val all = source().migrationsAfter(null)
        assertEquals(listOf("m1", "m2", "m3", "m4"), all.map { it.id })
        assertEquals(CardMigration("m3", CardMigration.Strategy.DELETE, dev.edulpn.cardscanner.domain.catalog.PrintingId(testUuid(5)), null), all[2])
        assertEquals(listOf("https://api.scryfall.com/migrations?page=1", "https://api.scryfall.com/migrations?page=2"), requested)
    }

    @Test
    fun stopsAtTheLastAppliedMigration() = runTest {
        val newer = source().migrationsAfter("m3")
        assertEquals(listOf("m4"), newer.map { it.id })
        assertEquals(1, requested.size)
    }
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlMigrationCheckpointTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SqlMigrationCheckpointTest {
    @Test
    fun remembersTheLastAppliedMigration() = runTest {
        val database = inMemoryCollectionDatabase()
        val checkpoint = SqlMigrationCheckpoint(database, Dispatchers.Unconfined)
        assertNull(checkpoint.lastAppliedId())
        checkpoint.setLastAppliedId("m1")
        checkpoint.setLastAppliedId("m2")
        assertEquals("m2", SqlMigrationCheckpoint(database, Dispatchers.Unconfined).lastAppliedId())
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `CardMigration`, `ApplyScryfallMigrations`, `ScryfallMigrationSource` and `SqlMigrationCheckpoint`.

- [ ] **Step 3: Implement the domain side**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ScryfallMigrations.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited

/** A Scryfall card migration (spec §7.3 step 5): an old card id merged into a new one, or deleted. */
data class CardMigration(
    val id: String,
    val strategy: Strategy,
    val oldPrintingId: PrintingId,
    val newPrintingId: PrintingId?,
) {
    enum class Strategy { MERGE, DELETE }
}

interface CardMigrationSource {
    /** Migrations performed after [lastAppliedId] (every one when null), oldest first. */
    suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration>
}

/** Remembers the newest migration already applied, so each run reads only what's new. */
interface MigrationCheckpoint {
    suspend fun lastAppliedId(): String?
    suspend fun setLastAppliedId(id: String)
}

/**
 * Keeps `collection.db` pointing at live Scryfall ids (spec §7.3 step 5). Merged ids are rewritten in one undoable
 * batch. A copy keeps its finish when the new printing has it, and otherwise takes the new printing's first finish.
 * Deleted ids are left alone and reported, so the UI can ask the user to pick a printing. Merges to printings the
 * catalog doesn't have yet are skipped and retried on the next run.
 */
class ApplyScryfallMigrations(
    private val ledger: CollectionLedger,
    private val source: CardMigrationSource,
    private val checkpoint: MigrationCheckpoint,
    private val catalog: CatalogStore,
) {
    data class Result(val updatedCopies: Int, val updatedSlots: Int, val copiesOnDeletedPrintings: List<CopyId>)

    suspend operator fun invoke(): Result {
        val migrations = source.migrationsAfter(checkpoint.lastAppliedId())
        if (migrations.isEmpty()) return Result(0, 0, emptyList())
        val merges = migrations
            .filter { it.strategy == CardMigration.Strategy.MERGE && it.newPrintingId != null }
            .associate { it.oldPrintingId to it.newPrintingId!! }
        val deleted = migrations.filter { it.strategy == CardMigration.Strategy.DELETE }.map { it.oldPrintingId }.toSet()

        val before = ledger.current()
        val referenced = before.copies.values.map { it.printingId } + before.slots.values.mapNotNull { it.preferredPrintingId }
        val replacements = mutableMapOf<PrintingId, Printing>()
        var waitingForCatalog = false
        referenced.toSet().forEach { old ->
            val target = resolve(old, merges) ?: return@forEach
            val printing = catalog.printing(target)
            if (printing == null) waitingForCatalog = true else replacements[old] = printing
        }

        var updatedCopies = 0
        var updatedSlots = 0
        if (replacements.isNotEmpty()) {
            ledger.commit("Scryfall card updates") { current ->
                val events = mutableListOf<CollectionEvent>()
                val edited = mutableMapOf<CopyId, Copy>()
                current.copies.values.sortedBy { it.id.value }.forEach { copy ->
                    val printing = replacements[copy.printingId] ?: return@forEach
                    val finish = printing.requireFinish(if (copy.finish in printing.finishes) copy.finish else printing.finishes.first())
                    val after = copy.copy(printingId = printing.id, oracleId = printing.oracleId, finish = finish)
                    events += CopyEdited(copy, after)
                    edited[copy.id] = after
                }
                current.slots.values.sortedBy { it.id.value }.forEach { slot ->
                    val filler = slot.copyId?.let { edited[it] ?: current.copies.getValue(it) }
                    val preferred = slot.preferredPrintingId?.let { replacements[it] }
                    val oracle = filler?.oracleId ?: preferred?.oracleId ?: slot.oracleId
                    val preferredId = when {
                        preferred == null -> slot.preferredPrintingId
                        preferred.oracleId == oracle -> preferred.id
                        else -> null // merged into another card than the slot's: drop the dead id
                    }
                    val after = slot.copy(oracleId = oracle, preferredPrintingId = preferredId)
                    if (after != slot) events += SlotEdited(slot, after)
                }
                updatedCopies = edited.size
                updatedSlots = events.size - edited.size
                events
            }
        }
        // Scryfall lists a merge before its bulk file (and so our catalog) has the new printing. Until every merge could
        // be applied, keep the checkpoint where it was, so the next run reads these migrations again. Re-running is safe:
        // merges already applied no longer match any copy.
        if (!waitingForCatalog) checkpoint.setLastAppliedId(migrations.last().id)
        val onDeleted = ledger.current().copies.values.filter { it.printingId in deleted }.map { it.id }.sortedBy { it.value }
        return Result(updatedCopies, updatedSlots, onDeleted)
    }

    /** Follows merge chains (A→B, B→C gives C). Null when [id] wasn't merged. */
    private fun resolve(id: PrintingId, merges: Map<PrintingId, PrintingId>): PrintingId? {
        var current = id
        repeat(merges.size) { current = merges[current] ?: return current.takeIf { it != id } }
        return current.takeIf { it != id }
    }
}
```

- [ ] **Step 4: Implement the data side**

Append to `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallDtos.kt`:

```kotlin

@Serializable
data class MigrationDto(
    val id: String,
    @SerialName("migration_strategy") val strategy: String,
    @SerialName("old_scryfall_id") val oldId: String,
    @SerialName("new_scryfall_id") val newId: String? = null,
    @SerialName("performed_at") val performedAt: String? = null,
)
```

In `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/scryfall/ScryfallClient.kt`, add after `sets()`:

```kotlin
    /** One page of Scryfall's card migrations, newest first (spec §7.3 step 5). */
    suspend fun migrations(page: Int = 1): ListDto<MigrationDto> = getJson("/migrations?page=$page", ScryfallLane.GENERAL)
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSource.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.MigrationDto
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource

/**
 * Reads Scryfall's `/migrations`, newest first, until it reaches the last applied one. Then it returns the newer ones,
 * oldest first. [maxPages] bounds a first run, which reads the whole history.
 */
class ScryfallMigrationSource(
    private val client: ScryfallClient,
    private val maxPages: Int = 200,
) : CardMigrationSource {
    override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> {
        val newestFirst = mutableListOf<MigrationDto>()
        var page = 1
        while (page <= maxPages) {
            val list = client.migrations(page)
            val known = list.data.indexOfFirst { it.id == lastAppliedId }
            if (known >= 0) {
                newestFirst += list.data.take(known)
                break
            }
            newestFirst += list.data
            if (!list.hasMore) break
            page++
        }
        return newestFirst.asReversed().mapNotNull { it.toDomain() }
    }
}

private fun MigrationDto.toDomain(): CardMigration? {
    val kind = when (strategy) {
        "merge" -> CardMigration.Strategy.MERGE
        "delete" -> CardMigration.Strategy.DELETE
        else -> return null
    }
    val old = runCatching { PrintingId(oldId) }.getOrNull() ?: return null
    val new = newId?.let { runCatching { PrintingId(it) }.getOrNull() }
    return CardMigration(id, kind, old, new)
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlMigrationCheckpoint.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.collection.MigrationCheckpoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

class SqlMigrationCheckpoint(
    private val database: CollectionDatabase,
    private val io: CoroutineDispatcher,
) : MigrationCheckpoint {
    override suspend fun lastAppliedId(): String? = withContext(io) {
        database.collectionQueries.metaValue(KEY).executeAsOneOrNull()
    }

    override suspend fun setLastAppliedId(id: String) {
        withContext(io) { database.collectionQueries.putMeta(KEY, id) }
    }

    private companion object {
        const val KEY = "scryfall_migration_last_id"
    }
}
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: `BUILD SUCCESSFUL`. `ApplyScryfallMigrationsTest` runs 5 tests, `ScryfallMigrationSourceTest` runs 2 and `SqlMigrationCheckpointTest` runs 1, with 0 failures.

- [ ] **Step 6: Commit**

```bash
git add shared/domain/src shared/data/src shared/testing/src
git commit -m "Apply Scryfall card migrations to the collection, reading only migrations newer than the last applied"
```

---

### Task 11: Wiring, real ids, and the SQL property test

This wires the collection into Koin, gives the app real UUIDs, and runs the Task 8 random action sequences against SQLite. That proves the tables always match the in-memory state, including after undo.

**Files:**
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/UuidIdGenerator.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Modify: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/UuidIdGeneratorTest.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionPropertiesTest.kt`
- Test: `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt` (existing; it must keep passing)

**Interfaces:**
- Consumes: every earlier task.
- Produces:
  - **`UuidIdGenerator`:** `class UuidIdGenerator : IdGenerator`.
  - **Koin definitions:** `Clock`, `IdGenerator`, `CollectionDatabase`, `CollectionStore`, `CollectionLedger`, every collection use case, `CardMigrationSource` and `MigrationCheckpoint`.
  - **Android platform:** `CollectionDriverFactory`.

**Known risk:** `kotlin.uuid.Uuid` may still need `@OptIn(ExperimentalUuidApi::class)` in Kotlin 2.4. If the opt-in is reported as unnecessary, that's only a warning; keep it.

- [ ] **Step 1: Write the failing tests**

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/UuidIdGeneratorTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UuidIdGeneratorTest {
    @Test
    fun producesDistinctUuids() {
        val generator = UuidIdGenerator()
        val ids = List(1000) { generator.next() }
        assertEquals(1000, ids.toSet().size)
        assertTrue(ids.all { Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(it) })
    }
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionPropertiesTest.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.testing.CollectionHarness
import dev.edulpn.cardscanner.testing.collectionActions
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The same random action sequences as the domain properties, against SQLite: the tables always match the ledger. */
class SqlCollectionPropertiesTest {
    private val sequences = Arb.list(collectionActions, 1..30)

    @Test
    fun theDatabaseAlwaysMatchesTheLedger() = runTest {
        checkAll(60, sequences) { actions ->
            val database = inMemoryCollectionDatabase()
            val harness = CollectionHarness(SqlCollectionStore(database, Dispatchers.Unconfined))
            actions.forEach { action ->
                harness.run(action)
                assertEquals(harness.ledger.current(), SqlCollectionStore(database, Dispatchers.Unconfined).load(), "after $action")
            }
        }
    }

    @Test
    fun undoAndRedoRoundTripThroughTheDatabase() = runTest {
        checkAll(60, sequences) { actions ->
            val database = inMemoryCollectionDatabase()
            val harness = CollectionHarness(SqlCollectionStore(database, Dispatchers.Unconfined))
            actions.forEach { action ->
                val before = harness.ledger.current()
                val batch = harness.run(action) ?: return@forEach
                val after = harness.ledger.current()
                val undo = harness.ledger.undo(batch.id)
                assertEquals(before, SqlCollectionStore(database, Dispatchers.Unconfined).load(), "undo after $action")
                harness.ledger.undo(undo.id)
                assertEquals(after, SqlCollectionStore(database, Dispatchers.Unconfined).load(), "redo after $action")
            }
        }
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew :shared:data:jvmTest --console=plain`
Expected: compilation fails with an unresolved reference to `UuidIdGenerator`. The property tests compile against Tasks 8 and 9, and they run once the generator exists.

- [ ] **Step 3: Implement the generator**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/UuidIdGenerator.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.collection.IdGenerator
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Random v4 UUIDs for copies, containers, slots and batches. */
@OptIn(ExperimentalUuidApi::class)
class UuidIdGenerator : IdGenerator {
    override fun next(): String = Uuid.random().toString()
}
```

- [ ] **Step 4: Wire Koin**

In `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`:
- Add `@file:OptIn(ExperimentalTime::class)` as the first line, and the imports for every new type: `kotlin.time.Clock`, `kotlin.time.ExperimentalTime`, the `dev.edulpn.cardscanner.domain.collection.*` use cases and ports, and `dev.edulpn.cardscanner.data.collection.*` (`CollectionDriverFactory`, `SqlCollectionStore`, `ScryfallMigrationSource`, `SqlMigrationCheckpoint`, `UuidIdGenerator`, `db.CollectionDatabase`).
- Update the KDoc on `appModules` to list `CollectionDriverFactory` among what platform modules add.
- Change `domainModule` to:

```kotlin
private val domainModule = module {
    single { CatalogFreshnessPolicy(priceRefreshInterval = 7.days, fallbackRefreshInterval = 7.days) }
    factoryOf(::RefreshCatalog)
    single<Clock> { Clock.System }
    singleOf(::CollectionLedger)
    factoryOf(::AddCopies)
    factoryOf(::EditCopy)
    factoryOf(::RemoveCopies)
    factoryOf(::MoveCopies)
    factoryOf(::ReturnToOrigin)
    factoryOf(::DismantleDeck)
    factoryOf(::FillMissingSlots)
    factoryOf(::ManageContainers)
    factoryOf(::ManageSlots)
    factoryOf(::CheckDeck)
    factoryOf(::ApplyScryfallMigrations)
}
```

- Add to `dataModule(config)`, after the `CardSearchRepository` definition:

```kotlin
    single<IdGenerator> { UuidIdGenerator() }
    single { CollectionDatabase(get<CollectionDriverFactory>().open()) }
    single<CollectionStore> { SqlCollectionStore(database = get(), io = get(Qualifiers.Io)) }
    single<CardMigrationSource> { ScryfallMigrationSource(client = get()) }
    single<MigrationCheckpoint> { SqlMigrationCheckpoint(database = get(), io = get(Qualifiers.Io)) }
```

In `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`, add this inside the module, with the imports `dev.edulpn.cardscanner.data.collection.AndroidCollectionDriverFactory` and `dev.edulpn.cardscanner.data.collection.CollectionDriverFactory`:

```kotlin
    single<CollectionDriverFactory> { AndroidCollectionDriverFactory(androidContext()) }
```

- [ ] **Step 5: Run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: `BUILD SUCCESSFUL`.
- **New tests:** `UuidIdGeneratorTest` runs 1 test and `SqlCollectionPropertiesTest` runs 2.
- **`KoinModulesVerificationTest`:** it passes. If `verify()` reports a missing type for a value built explicitly inside a definition, add that type to its `extraTypes` with a comment, as M0 did. Add a real definition for anything else.
- **iOS:** the simulator tests run for `:shared:domain`, `:shared:data` and `:shared:recognition`.

- [ ] **Step 6: Commit**

```bash
git add shared/data shared/app androidApp
git commit -m "Wire the collection into Koin with real ids, and property-test collection.db against the ledger"
```

- [ ] **Step 7: Push, open the PR, review, merge**

```bash
git push -u origin m1a/collection-core
gh pr create --base main --head m1a/collection-core --title "M1a Collection core: domain, change log, undo and collection.db" --body-file <the PR body>
```

- **PR body:** what's in M1a, the test results, every deviation, and the backlog entries added. No "Generated with" footer and no trailers.
- **Review:** a reviewer agent reviews the PR, and its findings are fixed. Minor findings not fixed go in `docs/hardening-backlog.md`.
- **Merge:** once CI is green, merge per the Execution section's "Stops for the owner".

---

## Done when

- Every task is merged into `m1a/collection-core`, and `./gradlew check :androidApp:assembleDebug` passes. That includes the property tests and the Koin verification.
- The §11.2 domain properties pass:
  - The invariants hold after every action, so a copy is never in two places or two slots.
  - Quantities always match the copy counts.
  - Undo and redo restore exact states, both in memory and in `collection.db`.
  - Finishes are always legal for their printing.
- `collection.db` is separate from `catalog.db`. A catalog swap never touches it.
- The PR's CI is green and the PR is merged. `docs/hardening-backlog.md` lists every review finding left unfixed.
- The final report lists every deviation from the plan's code and anything left unverified.

## Spec coverage (M1a's part of §12 M1)

| Spec | Where |
|---|---|
| §6.1 value objects (`Condition`, `Format`) | Tasks 1, 3 |
| §6.2 entities and invariants, origin | Tasks 1, 2, 5 |
| §6.3 formats and legality warnings | Tasks 3, 7 |
| §6.4 "New cards" into a deck (slot fill) | Task 5 (scan intents themselves are M2) |
| §6.5 fill missing, dismantle, move between decks | Task 6 |
| §6.6 change log, batches, undo with conflicts | Tasks 2, 4, 9 |
| §7.1 `collection.db` separate from the catalog | Task 9 |
| §7.3 step 5 Scryfall migrations | Task 10 (scheduling is M1b) |
| §11.1 sealed domain errors, transactions with their batch | Tasks 1, 4, 9 |
| §11.2 domain property tests; data round trips | Tasks 8, 9, 11 |
| §4.3 Koin wiring and `verify()` | Task 11 |

**M1b** covers the rest of §12 M1:
- Collection, folder and deck screens, the move sheet, and the Return, Fill missing and Dismantle UI.
- The Undo snackbar and History.
- Card detail with "add copy".
- Backup and restore (§9).
- WorkManager scheduling of catalog refresh, migrations and daily backup.
- Showing copies whose printing Scryfall deleted.
