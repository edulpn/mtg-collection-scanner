# M1c Backup, Restore and Scheduling Implementation Plan

> **For agentic workers:** Run this plan as an Ultracode dynamic workflow, following **Execution** below. Don't use the Superpowers execution skills (`subagent-driven-development`, `executing-plans`) for it: the workflow is the only orchestrator. Steps use checkbox (`- [ ]`) syntax; tick each one as it's done.

**Goal:** The collection survives a lost phone, a bad edit and a damaged database, and card data stays fresh without opening the app: backups to a folder or a file, restore, a recovery screen, scheduled catalog refresh with Scryfall migrations, and a daily backup.

**Architecture:**
- **Backup files:** a `.mtgbackup` is a zip holding `collection.db` (a `VACUUM INTO` snapshot) and `manifest.json`. `:shared:data` builds and reads it in the app's own backup directory. The platform only copies finished files between that directory and the documents the user picked.
- **Restore:** two steps. `prepare` copies the backup in and checks all of it. `restore` keeps a copy of the current collection on the phone, then copies the backup's rows into the live database in one transaction and has the ledger read the store again. No database file is ever swapped under the open connection.
- **Recovery:** the ledger reports a collection that doesn't load as `CollectionError.Unreadable`. A gate around the whole app then shows a recovery screen with the same backup actions as Settings → Backups.
- **Scheduling:** `SyncCardData` runs the catalog refresh and then Scryfall's migrations, one run at a time. The app calls it on launch and from "Sync now"; a WorkManager worker calls it every 12 hours. A second worker makes the daily backup. Koin builds both workers.

**Tech stack:** unchanged from M1b (Kotlin 2.4.21, Compose Multiplatform 1.12.2, Koin 4.2.2, SQLDelight 2.4.1, Okio 3.18.2, kotlinx-serialization 1.13.0). New, Android only: `androidx.work:work-runtime` 2.12.0 and `io.insert-koin:koin-androidx-workmanager` 4.2.2. Zip files are read with Okio's `openZip` and written by a small writer of our own, because Okio has none.

**Spec:** `docs/superpowers/specs/2026-11-29-mtg-collection-scanner-design.md`. Section numbers like §9 refer to it.

**Scope:** this is the last of the three plans for spec §12 M1.
- **In:** backup and restore (§9), scheduled refresh and migrations (§7.3, §7.4), the recovery path, and four backlog entries (see **Backlog** at the end).
- **Out:**
  - The backup after an import of 50 or more rows (§9). Imports arrive in M4; `CreateBackup.Trigger.IMPORT` is ready for it.
  - iOS implementations of the folder, the file picker and scheduling (M5). Everything shared compiles for iOS.

## Decisions

Each of these was open when the plan was written. The reason is recorded so a reviewer can disagree with it.

| Decision | Choice | Why |
|---|---|---|
| Android's own backup (`allowBackup`) | **On, for `collection.db` only.** Google's backup and phone-to-phone transfer carry the collection; nothing else is included. | The owner's answer (2026-11-29): it should "not conflict with anything and not give people headaches", with no "custom backup routine". With this, a new phone gets the collection with no setup. The card catalog and the backup settings sit in the no-backup directory, so a restored phone re-downloads card data and never inherits a folder permission that didn't move with it. |
| Google Drive | Daily backups go to a **picked folder**; **"Save a copy to…"** and **"Restore from a file…"** use the file picker, which works with Drive. | Drive offers single files but not folders to Android's folder picker, so the folder in §9 can't be a Drive folder. This departs from §9's "so Google Drive works" for the automatic backup only. |
| How a restore replaces data | Copy rows into the live database in one transaction. | Swapping the file under an open connection can corrupt it, and every open query would have to be rebuilt. A transaction is all-or-nothing by itself. |
| The copy taken before a restore | Kept in the app's own storage, newest 5, listed as "Kept before a restore". | It must work when no folder is picked and when the folder can't be reached, which is exactly when people restore. If it can't be made, nothing is restored. Five, so that trying several backups in a row doesn't push out the copy of the collection the user started with. |
| Daily backup of an unchanged collection | Skipped, unless another folder was picked since. | Ten identical daily backups would push every older, different one out of the folder (§9 keeps 10). A newly picked folder still gets its first backup. |
| Backups from a newer app | A newer **file format** or **database schema** is refused, with "update the app". A newer **kind of change** in the log is kept: it is listed in History, and undoing it is refused with a reason. | Rows the app can't read must never be loaded. The log is different: the current-state tables don't depend on it, so one unknown entry shouldn't block a restore. |
| How long a merge waits for the catalog | Until the catalog is 3 days newer than the migration. | Scryfall lists a merge before its bulk file has the new printing, so waiting is right at first. A printing the catalog filters out never arrives; today that stalls every later migration forever. After the wait the copy stays on its old id and shows under "needs attention". |
| Overlapping syncs | One at a time; a second caller waits, then checks freshness again. | The app and the scheduler would otherwise both build `catalog_next.db`. |
| The first catalog download | Never in the background. | It is about 80 MB; the first launch shows progress and asks before using mobile data. |
| Schedule | Sync every 12 hours on an unmetered network with battery not low, first run 12 hours after install. Backup every 24 hours with battery not low. | §7.3 gives the conditions. Scryfall's bulk data changes about daily and the manifest every 6 hours, so 12 hours is at most one wasted check a day. |
| Long downloads in the background | A plain worker, no foreground service. | A refresh fits WorkManager's 10 minutes. A foreground service needs a notification, a permission and a channel for something that can simply run again at the next period. |
| Where the folder setting lives | A small JSON file in the no-backup directory. | A restore replaces everything in `collection.db`, and the setting belongs to the phone, not to the collection. |
| How shared screens open system pickers | A `FilePicker` interface the host passes to `App`. | §4.1 names it as a platform interface, and §4.3 has hosts register platform implementations. No `expect`/`actual` is needed. |
| Android classes without unit tests | `AndroidBackupFolder`, the two workers, `ActivityFilePicker` and the scheduling are compiled, wired through Koin's `verify()`, and checked by hand on the emulator (Task 7). | The repo has no Robolectric or instrumented tests yet. The classes are kept thin: every rule sits in a use case that is tested on the JVM. |

**How this plan's code was checked.** Every code block below was built in a throwaway worktree on top of `main` (`f48e7f2`) before the plan was written, in task order. `./gradlew check :androidApp:assembleDebug` passed there: 327 JVM tests, 209 iOS simulator tests, the Koin check and lint. On the project emulator the build started WorkManager through Koin, ran the daily backup worker, saved a copy through the system file picker (`VACUUM INTO` through `AndroidSqliteDriver`), saved over an existing file, backed up into a picked folder, and restored from the folder and from a file. The scheduled sync worker, the recovery screen on a device, saving to Google Drive and Android's own backup were not run; Task 7's manual flows cover them. So a block that doesn't compile during execution means `main` moved or a step was skipped, not that the plan guessed an API.

## Global constraints

- **Package and modules.** Package root `dev.edulpn.cardscanner`. New domain code lives in `domain.backup` and `domain.sync`; ledger changes stay in `domain.collection`. New data code lives in `data.backup`. New screens live in `features.backup` and `features.recovery`. Android scheduling lives in `app.work` (`:shared:app`, `androidMain`).
- **Targets and tests.** Every shared module targets `android`, `jvm`, `iosArm64`, `iosSimulatorArm64`. Unit tests run with `jvmTest`. Gradle's daemon runs on the Temurin 21 the repo pins (`gradle/gradle-daemon-jvm.properties`); launch Gradle with any JDK 17 or newer. On a machine with no system JDK: `export JAVA_HOME=$(ls -d ~/.gradle/jdks/eclipse_adoptium-17-*/*/Contents/Home | head -1)`. Bytecode target 17.
- **Framework-free modules.** `:shared:domain` and `:shared:recognition` depend only on the Kotlin stdlib and kotlinx-coroutines (§4.2). No Okio, SQLDelight or Android type appears in a domain signature: backups are known to the domain by file name and by the platform's reference string.
- **ViewModels (§4.2).** Each exposes exactly one `StateFlow<ViewState<T>>`. One-off messages travel inside the loaded value as `message: String?`, shown once and cleared with `messageShown()`.
- **Koin (§4.3).** Referenced only in `:shared:app`, `:androidApp` and screen entry points. Every class, workers included, takes its dependencies as constructor parameters. `KoinModulesVerificationTest` must pass after every task.
- **The collection has one writer.** Only `CollectionLedger` changes what screens see. A restore goes through `CollectionLedger.reloadAfter`, which holds the ledger's lock.
- **Nothing is deleted on failure.** A backup that fails a check is refused and the collection is untouched. A restore that fails leaves the collection as it was.
- **Android backup scope.** Only `collection.db` (with its `-wal` and `-journal` files) is in Android's backup. Anything else the app stores must go in the no-backup directory or be added to both rules files on purpose.
- **Copy.** Sentence case for every label and title. Buttons say what they do ("Back up now", "Restore", "Save a copy to…"). Errors say what happened and what to do.
- **Commits.** Authored as `edulpn <4682317+edulpn@users.noreply.github.com>` (already set in the repo's git config). **No trailers of any kind** in commit messages.
- **Branch.** Work happens on branch `m1c/backup-restore-scheduling`, created from `main`. Never commit to `main`.

## Review focus

The failures most likely to hurt someone using this, and where each is pinned down. A reviewer should look hardest here.

1. **A backup damaged or cut short on its way** (a half-synced file, a bad download). It must be refused with the collection untouched. Tests: `aChangedByteFailsTheChecksum`, `aBackupCutShortInTransitIsRefused`, `filesThatAreNotBackupsAreRefused` (Task 4); `aBackupThatFailsItsChecksIsRefusedAndRemoved` (Task 3).
2. **A restore that fails part-way.** The collection must be exactly as before. And if the failure comes after the data is in place, the app must show what is really stored. Tests: `aRestoreThatFailsLeavesTheCollectionAsItWas` (Task 4); `nothingIsRestoredWhenTheCurrentCollectionCannotBeBackedUpFirst`, `aReplacementThatChangedNothingLeavesThePublishedStateAlone` and `aReplacementThatFailsAfterItsDataIsInPlaceStillPublishesWhatTheStoreHolds` (Task 3).
3. **A collection that can't be opened.** The user must still be able to save what's there and restore over it, and a scheduled backup must not push a good backup out with a damaged one. Tests: `aCollectionThatCannotBeOpenedCanStillBeReplaced`, `onlyAManualBackupSavesACollectionThatCannotBeOpened` (Task 3); `aDamagedCollectionCanBeBackedUpButNotRestored` (Task 4); `aCollectionThatCannotBeOpenedIsRecoveredByRestoringABackup` (Task 5).
4. **A folder that stops working** (permission revoked, card removed). Backups must fail visibly, not silently. Tests at the use-case level: `aFailedBackupIsRememberedAndLeavesNoStagedFile` (Task 3), `aFailedBackupShowsWhatToDo` and `aFolderThatCannotBeTakenShowsAMessageInsteadOfCrashing` (Task 5). The Android folder code itself has no automated test; Task 7's manual flows cover it.
5. **A backup from an older schema.** The restore migrates it by opening it with the schema-aware driver. There is only schema version 1 today, so no test can exercise a migration yet. **The first change to `Collection.sq` must add a restore test from `collectionSqldelight/databases/1.db`.** This is in the backlog.

---

## Execution

### Dependency graph

| Task | Needs | Touches |
|---|---|---|
| 1 Migrations stop waiting forever | — | `domain/collection/ScryfallMigrations.kt`, `data/collection/ScryfallMigrationSource.kt`, their tests |
| 2 One card-data sync | — | `domain/sync/`, `features/catalog/CatalogViewModel.kt`, `app/AppModules.kt` |
| 3 Ledger reload and the backup domain | — | `domain/collection/` (`CollectionLedger`, `CollectionError`), `domain/backup/`, `data/collection/SqlCollectionStore.kt`, `testing/` (`CollectionFakes`, `BackupFakes`) |
| 4 Backup files | 3 | `data/backup/`, `data/collection/` (driver factory), `Collection.sq` |
| 5 Backups screen and recovery gate | 3 | `features/backup/`, `features/recovery/`, `features/Routes.kt`, `features/settings/SettingsScreen.kt` |
| 6 Android: folder, workers, Android backup, Koin | 2, 3, 4 | `data/backup/AndroidBackupFolder.kt`, `app/work/`, `app/AppModules.kt`, `app/AndroidPlatformModule.kt`, `androidApp` (manifest, rules, `Application`, Koin test), `gradle/libs.versions.toml` |
| 7 App wiring and manual flows | 5, 6 | `features/App.kt`, `app/AppModules.kt`, `androidApp` (`MainActivity`, `ActivityFilePicker`) |

Three of these dependencies aren't obvious:
- Task 2's test builds `CardMigration` with four arguments, which compiles with or without Task 1's fifth, defaulted one.
- Task 5 adds `SettingsScreen`'s new parameter with a default, so `App.kt` keeps compiling until Task 7 rewires it.
- Tasks 2, 6 and 7 all edit `AppModules.kt`, each in a different module block. They are in different waves, so they never run at once.

### Waves

Run each wave's tasks in parallel. Start a wave only after every task in the previous one is merged.

1. **Wave A:** Tasks 1, 2, 3.
2. **Wave B:** Tasks 4, 5.
3. **Wave C:** Task 6.
4. **Wave D:** Task 7.

### How each task runs

- **One agent per task, in its own git worktree,** branched from the current tip of `m1c/backup-restore-scheduling`. Copy `local.properties` from the main checkout into each worktree. Scratch files go in a per-task directory, never a shared one.
- **Implementers run on a smaller model** (`model: "sonnet"`): the plan is the code. Reviewers stay on the main model.
- **The implementing agent follows the task's steps exactly, test first.**
  - It writes the failing test, sees it fail for the stated reason, implements, then sees it pass.
  - If plan code doesn't compile as written, it makes the smallest fix and says so in the commit message, under "Deviations from the plan:".
  - It never weakens or deletes a test.
- **Opt-ins.** Adding `@OptIn(ExperimentalTime::class)`, `@OptIn(ExperimentalMaterial3Api::class)`, `@OptIn(ExperimentalTestApi::class)` or `@OptIn(ExperimentalCoroutinesApi::class)` wherever the compiler asks is an allowed minimal fix.
- **Test counts.** In a parallel wave, the check is "all tests pass and this task's new tests are among them".
- **Review gate before merging.**
  - A separate reviewer agent reads the task's diff against this plan and the spec sections it cites.
  - It reports every finding as blocking or minor. Blocking findings go back to the implementer.
  - Minor findings that aren't fixed are written up in `docs/hardening-backlog.md`, tagged `[M1c Task N]`, before the task is marked complete.
- **Merging.**
  - Each passed task is merged into `m1c/backup-restore-scheduling` with `git merge --no-ff`.
  - Then `./gradlew jvmTest :androidApp:testDebugUnitTest` runs on the merged tip before the next wave.
  - The orchestrator resolves conflicts on the branch. Only `docs/hardening-backlog.md` is likely to conflict.
- **Commits** stay authored as edulpn, with no trailers. Worktrees are removed after their task is merged.

### Stops for the owner

- **The end:**
  1. Run the manual flows on the emulator (Task 7, Step 6) and fix what they find.
  2. Push `m1c/backup-restore-scheduling` and open the PR.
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
    collection/ScryfallMigrations.kt   + CardMigration.performedAt, the 3-day wait                  (Task 1)
    collection/CollectionError.kt      + Unreadable                                                 (Task 3)
    collection/CollectionLedger.kt     + reloadAfter, load failures become Unreadable               (Task 3)
    sync/SyncCardData.kt               catalog refresh, then migrations; one run at a time          (Task 2)
    backup/Backup.kt                   BackupInfo, StagedBackup, StoredBackup, BackupStatus,
                                       BackupNames, BackupError                                     (Task 3)
    backup/BackupPorts.kt              BackupArchive, BackupFolder, BackupDocuments, BackupSettings (Task 3)
    backup/CreateBackup.kt, RestoreBackup.kt, GetBackupOverview.kt                                  (Task 3)
shared/data/src/commonMain/
    collectionSqldelight/.../db/Collection.sq  + counts, whole-table reads and deletes              (Task 4)
    kotlin/.../data/collection/ScryfallMigrationSource.kt  + performed_at                           (Task 1)
    kotlin/.../data/collection/SqlCollectionStore.kt       + unreadable events can't be undone      (Task 3)
    kotlin/.../data/collection/CollectionDriverFactory.kt  + open(path)                             (Task 4)
    kotlin/.../data/backup/Crc32.kt, StoredZipWriter.kt, BackupManifest.kt,
                           SqlBackupArchive.kt, FileBackupSettings.kt                               (Task 4)
shared/data/src/androidMain/kotlin/.../data/
    collection/AndroidCollectionDriverFactory.kt  + open(path)                                      (Task 4)
    backup/AndroidBackupFolder.kt                 BackupFolder and BackupDocuments over SAF         (Task 6)
shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/
    CollectionFakes.kt                 + InMemoryCollectionStore.failLoad, replaceWith              (Task 3)
    BackupFakes.kt                     FakeBackups                                                  (Task 3)
shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/
    catalog/CatalogViewModel.kt        uses SyncCardData                                            (Task 2)
    Routes.kt                          + BackupRoute                                                (Task 5)
    settings/SettingsScreen.kt         + Backups row                                                (Task 5)
    backup/FilePicker.kt, BackupViewModel.kt, BackupScreen.kt, BackupDestinations.kt                (Task 5)
    recovery/CollectionHealthViewModel.kt, CollectionGate.kt                                        (Task 5)
    App.kt                             App(filePicker), the collection gate, the Backups route      (Task 7)
shared/app/src/
    commonMain/kotlin/.../app/AppModules.kt          + sync (Task 2), backup (Task 6), view models  (Task 7)
    androidMain/kotlin/.../app/AndroidPlatformModule.kt  + backup directory, folder, workers        (Task 6)
    androidMain/kotlin/.../app/work/Workers.kt, BackgroundWork.kt                                   (Task 6)
androidApp/src/main/
    AndroidManifest.xml                Android backup on, WorkManager's own startup off             (Task 6)
    res/xml/data_extraction_rules.xml, backup_rules.xml                                             (Task 6)
    kotlin/.../CardScannerApplication.kt   + startBackgroundWork()                                  (Task 6)
    kotlin/.../ActivityFilePicker.kt, MainActivity.kt                                               (Task 7)
gradle/libs.versions.toml              + androidx-work, koin-androidx-workmanager                   (Task 6)
```

Tests sit beside what they test: `shared/domain/src/commonTest/.../domain/{collection,sync,backup}/`, `shared/data/src/{commonTest,jvmTest}/.../data/{collection,backup}/`, `shared/features/src/jvmTest/.../features/{catalog,backup,recovery,ui}/`.

---

### Task 1: Migrations stop waiting forever

`ApplyScryfallMigrations` has never run in the app. Before Task 2 schedules it, fix the stall in the backlog: a merge whose new printing never reaches the catalog keeps the checkpoint where it was, so every run reads the same migrations again and none after it is ever recorded.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ScryfallMigrations.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSource.kt`
- Modify: `docs/hardening-backlog.md` (remove one entry)
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ApplyScryfallMigrationsTest.kt` (add five tests)
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSourceTest.kt` (add one test)

**Interfaces:**
- Consumes (M0/M1a): `CatalogStore.meta()`, `CatalogMeta.bulkUpdatedAt`, `CollectionLedger`, `MigrationDto.performedAt`, and the testing fixtures `FakeCatalogStore`, `FakeMigrationSource`, `FakeMigrationCheckpoint`, `aCatalogMeta`.
- Produces:
  - `CardMigration(id, strategy, oldPrintingId, newPrintingId, performedAt: Instant? = null)`. `performedAt` is the day Scryfall performed the migration, at midnight UTC.
  - `ApplyScryfallMigrations.MERGE_WAIT: Duration` (3 days). The constructor and `Result` are unchanged.

**Rules these encode:**
- **A merge waits for the catalog only while the catalog could still catch up.** The checkpoint stays put while a referenced merge's new printing is missing **and** the installed catalog is less than 3 days newer than the migration.
- **After that the merge is given up.** The checkpoint moves on. The copy keeps its old printing id, which the catalog lacks too, so `CopiesNeedingAttention` (M1b) lists it and the user picks a printing.
- **Several merges into one printing** wait by the newest of them.
- **No catalog installed:** wait, since there is nothing to compare with. **No date on the migration:** don't wait, since the wait couldn't be bounded.
- **`performed_at`** is a day (`2026-11-12`) on Scryfall today. A full timestamp is accepted; anything else reads as no date.

- [ ] **Step 1: Create the branch**

```bash
git switch main && git pull --ff-only && git switch -c m1c/backup-restore-scheduling
```

(The orchestrator does this once before Wave A; a task agent skips it.)

- [ ] **Step 2: Write the failing tests**

In `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/ApplyScryfallMigrationsTest.kt`:

Add as the first line of the file, above `package`:

```kotlin
@file:OptIn(ExperimentalTime::class)
```

Add the imports `dev.edulpn.cardscanner.testing.aCatalogMeta`, `kotlin.time.ExperimentalTime` and `kotlin.time.Instant`.

Replace the `merge` helper with:

```kotlin
    private fun merge(id: String, from: Int, to: Int, performedAt: String? = null) =
        CardMigration(id, CardMigration.Strategy.MERGE, aPrinting(from).id, aPrinting(to).id, performedAt?.let(Instant::parse))
```

Add these tests at the end of the class:

```kotlin
    @Test
    fun aMergeIsStillWaitedForWhileTheCatalogIsLessThanThreeDaysNewer() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-14T23:59:59Z")
        source.migrations = listOf(merge("m1", from = 1, to = 99, performedAt = "2026-11-12T00:00:00Z"))

        apply()

        assertEquals(null, checkpoint.lastId)
        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
    }

    @Test
    fun aMergeWhoseTargetNeverReachesTheCatalogStopsBeingWaitedFor() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-15T00:00:00Z")
        source.migrations = listOf(merge("m1", from = 1, to = 99, performedAt = "2026-11-12T00:00:00Z"))

        val result = apply()

        assertEquals("m1", checkpoint.lastId)
        assertEquals(old.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(ApplyScryfallMigrations.Result(0, 0, emptyList()), result)
        assertEquals(listOf("seed"), ledger.history().map { it.label })
    }

    @Test
    fun anAbandonedMergeDoesNotHoldBackTheOnesThatApply() = runTest {
        ledger.commit("seed") {
            listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL)), CopyAdded(aCopy(2, printing = chainStart)))
        }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-20T10:00:00Z")
        source.migrations = listOf(
            merge("m1", from = 5, to = 99, performedAt = "2026-11-12T00:00:00Z"),
            merge("m2", from = 1, to = 2, performedAt = "2026-11-19T00:00:00Z"),
        )

        apply()

        assertEquals("m2", checkpoint.lastId)
        assertEquals(merged.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(chainStart.id, ledger.current().copies.getValue(CopyId("copy-2")).printingId)
    }

    @Test
    fun aMergeWithNoDateIsNotWaitedForOnceACatalogIsInstalled() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta()
        source.migrations = listOf(merge("m1", from = 1, to = 99))

        apply()

        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun theNewestMergeIntoAPrintingDecidesHowLongToWait() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old, finish = Finish.FOIL))) }
        catalog.meta = aCatalogMeta(bulkUpdatedAt = "2026-11-16T00:00:00Z")
        source.migrations = listOf(
            merge("m1", from = 1, to = 99, performedAt = "2026-11-10T00:00:00Z"),
            merge("m2", from = 7, to = 99, performedAt = "2026-11-15T00:00:00Z"),
        )

        apply()

        assertEquals(null, checkpoint.lastId)
    }
```

Replace `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSourceTest.kt` with (the fixture now varies `performed_at`, the `m3` assertion expects its date, and one test is new):

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.RateLimiter
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.data.scryfall.scryfallHttpClient
import dev.edulpn.cardscanner.data.scryfall.scryfallJson
import dev.edulpn.cardscanner.domain.catalog.PrintingId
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
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class ScryfallMigrationSourceTest {
    private val requested = mutableListOf<String>()

    private fun migration(id: String, strategy: String, old: Int, new: Int?, performedAt: String = "2026-11-12") =
        """{"object":"migration","id":"$id","performed_at":"$performedAt","migration_strategy":"$strategy",
            "old_scryfall_id":"${testUuid(old)}","new_scryfall_id":${new?.let { "\"${testUuid(it)}\"" } ?: "null"},"note":null}"""

    private val pages = mapOf(
        "1" to """{"object":"list","has_more":true,"next_page":"https://api.scryfall.com/migrations?page=2","data":[
            ${migration("m4", "merge", 7, 8)},${migration("m3", "delete", 5, null)}]}""",
        "2" to """{"object":"list","has_more":false,"data":[
            ${migration("m2", "merge", 3, 4, performedAt = "2026-11-10T08:30:00Z")},${migration("m1", "merge", 1, 2, performedAt = "soon")}]}""",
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
        assertEquals(
            CardMigration("m3", CardMigration.Strategy.DELETE, PrintingId(testUuid(5)), null, Instant.parse("2026-11-12T00:00:00Z")),
            all[2],
        )
        assertEquals(listOf("https://api.scryfall.com/migrations?page=1", "https://api.scryfall.com/migrations?page=2"), requested)
    }

    @Test
    fun stopsAtTheLastAppliedMigration() = runTest {
        val newer = source().migrationsAfter("m3")
        assertEquals(listOf("m4"), newer.map { it.id })
        assertEquals(1, requested.size)
    }

    @Test
    fun readsTheDayAMigrationWasPerformed() = runTest {
        val byId = source().migrationsAfter(null).associateBy { it.id }
        assertEquals(Instant.parse("2026-11-12T00:00:00Z"), byId.getValue("m4").performedAt)
        assertEquals(Instant.parse("2026-11-10T08:30:00Z"), byId.getValue("m2").performedAt)
        assertNull(byId.getValue("m1").performedAt)
    }
}
```

- [ ] **Step 3: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: compilation fails. `CardMigration` takes four arguments, not five, and has no `performedAt`.

- [ ] **Step 4: Give migrations a date and bound the wait**

Replace `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/ScryfallMigrations.kt` with:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyEdited
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotEdited
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** A Scryfall card migration (spec §7.3 step 5): an old card id merged into a new one, or deleted. */
data class CardMigration(
    val id: String,
    val strategy: Strategy,
    val oldPrintingId: PrintingId,
    val newPrintingId: PrintingId?,
    /** The day Scryfall performed it, at midnight UTC. Null when Scryfall gave no date. */
    val performedAt: Instant? = null,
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
 * Deleted ids are left alone and reported, so the UI can ask the user to pick a printing.
 *
 * A merge to a printing the catalog doesn't have yet is retried on the next run, but only while the catalog could
 * still catch up: once the catalog is [MERGE_WAIT] newer than the migration and still lacks the printing, the catalog
 * filters that printing out and never will have it. The copy then stays on its old id, which the catalog lacks too, so
 * it shows up under "needs attention".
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
        val mergeMigrations = migrations.filter { it.strategy == CardMigration.Strategy.MERGE && it.newPrintingId != null }
        val merges = mergeMigrations.associate { it.oldPrintingId to it.newPrintingId!! }
        // Several old ids can merge into one new id; the newest of those merges decides how long to wait for it.
        val performedAt = mergeMigrations.groupBy({ it.newPrintingId!! }, { it.performedAt })
            .mapValues { (_, days) -> days.filterNotNull().maxOrNull() }
        val deleted = migrations.filter { it.strategy == CardMigration.Strategy.DELETE }.map { it.oldPrintingId }.toSet()

        val before = ledger.current()
        val meta = catalog.meta()
        val referenced = before.copies.values.map { it.printingId } + before.slots.values.mapNotNull { it.preferredPrintingId }
        val replacements = mutableMapOf<PrintingId, Printing>()
        var waitingForCatalog = false
        referenced.toSet().forEach { old ->
            val target = resolve(old, merges) ?: return@forEach
            val printing = catalog.printing(target)
            when {
                printing != null -> replacements[old] = printing
                catalogMayStillGet(performedAt[target], meta) -> waitingForCatalog = true
            }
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
        // Scryfall lists a merge before its bulk file (and so our catalog) has the new printing. While a merge is still
        // worth waiting for, keep the checkpoint where it was, so the next run reads these migrations again. Re-running
        // is safe: merges already applied no longer match any copy.
        if (!waitingForCatalog) checkpoint.setLastAppliedId(migrations.last().id)
        val onDeleted = ledger.current().copies.values.filter { it.printingId in deleted }.map { it.id }.sortedBy { it.value }
        return Result(updatedCopies, updatedSlots, onDeleted)
    }

    /**
     * Whether a later catalog could still bring a merge's new printing. With no catalog installed there is nothing to
     * compare against, so it waits. A migration with no date can't be waited for with a bound, so it doesn't wait.
     */
    private fun catalogMayStillGet(performedAt: Instant?, meta: CatalogMeta?): Boolean =
        meta == null || (performedAt != null && meta.bulkUpdatedAt - performedAt < MERGE_WAIT)

    /** Follows merge chains (A→B, B→C gives C). Null when [id] wasn't merged. */
    private fun resolve(id: PrintingId, merges: Map<PrintingId, PrintingId>): PrintingId? {
        var current = id
        repeat(merges.size) { current = merges[current] ?: return current.takeIf { it != id } }
        return current.takeIf { it != id }
    }

    companion object {
        /** How much newer than a merge the catalog must be before its new printing is given up on. */
        val MERGE_WAIT = 3.days
    }
}
```

Replace `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/ScryfallMigrationSource.kt` with:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.data.scryfall.MigrationDto
import dev.edulpn.cardscanner.data.scryfall.ScryfallClient
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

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
    return CardMigration(id, kind, old, new, performedAt?.let(::parseDay))
}

/** Scryfall gives `performed_at` as a day (`2026-11-12`); a full timestamp is accepted too. Null when it is neither. */
private fun parseDay(text: String): Instant? =
    runCatching { Instant.parse(if (text.length == 10) "${text}T00:00:00Z" else text) }.getOrNull()
```

- [ ] **Step 5: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `ApplyScryfallMigrationsTest` 11 and `ScryfallMigrationSourceTest` 3.

The existing test `aMergeToAPrintingTheCatalogLacksIsRetriedOnceTheCatalogHasIt` passes unchanged: its fake catalog has no meta, which is the "no catalog installed" case.

- [ ] **Step 6: Close the backlog entry and commit**

In `docs/hardening-backlog.md`, delete the entry that starts "**A merge whose target never reaches the catalog stalls migrations forever.**"

```bash
git add shared/domain shared/data docs/hardening-backlog.md
git commit -m "Stop waiting for a merged printing once the catalog is three days newer than the migration"
```

---

### Task 2: One card-data sync, for the app and the scheduler

Spec §7.3 makes Scryfall's migrations step 5 of a catalog refresh, and §7.4 has "Sync now" force all of it. Today the app only refreshes the catalog; nothing calls `ApplyScryfallMigrations`. This task adds the one use case that does both, makes the app use it, and gives the scheduler (Task 6) its entry point.

**Files:**
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModel.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt` (rewire, add one test)

**Interfaces:**
- Consumes (M0/M1a): `RefreshCatalog` (`invoke(force, allowMetered, onProgress): RefreshOutcome`), `RefreshOutcome`, `InstallProgress`, `CatalogStore.meta()`, `ApplyScryfallMigrations` (`invoke(): Result`), and the testing fakes for both.
- Produces:
  - `class SyncCardData(refresh: RefreshCatalog, migrations: ApplyScryfallMigrations, catalog: CatalogStore)`.
  - `suspend operator fun invoke(force: Boolean = false, allowMetered: Boolean = false, onProgress: (InstallProgress) -> Unit = {}, onCatalog: (RefreshOutcome) -> Unit = {}): SyncCardData.Result`.
  - `suspend fun inBackground(): Boolean`: false when the run failed and is worth retrying soon.
  - `data class SyncCardData.Result(catalog: RefreshOutcome, migrations: MigrationOutcome)`; `sealed interface MigrationOutcome { Applied(result), Skipped, Failed(error: Exception) }`.
  - `CatalogViewModel(catalog: CatalogStore, sync: SyncCardData)`. Its state and its public functions are unchanged.
  - Koin: `SyncCardData` is a `single`.

**Rules these encode:**
- **Catalog first, then migrations** (§7.3 step 5), so merges are checked against the newest catalog.
- **One run at a time.** A second caller waits for the first, then checks freshness again; it usually finds the catalog up to date.
- **Migrations are skipped** when the device is offline or no catalog is installed. A failure reading or applying them never changes the catalog outcome.
- **The screen doesn't wait for migrations.** `onCatalog` reports the catalog outcome as soon as it is known.
- **The scheduled run never downloads the first catalog.** That belongs to the first launch, which shows progress and asks before using mobile data.

- [ ] **Step 1: Write the failing tests**

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardDataTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogAction
import dev.edulpn.cardscanner.domain.catalog.CatalogError
import dev.edulpn.cardscanner.domain.catalog.CatalogFreshnessPolicy
import dev.edulpn.cardscanner.domain.catalog.CatalogInstaller
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.FreshnessManifest
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.Recommendation
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CardMigrationSource
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.sync.SyncCardData.MigrationOutcome
import dev.edulpn.cardscanner.testing.FakeCatalogInstaller
import dev.edulpn.cardscanner.testing.FakeCatalogStore
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeFreshnessSource
import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
import dev.edulpn.cardscanner.testing.FakeMigrationSource
import dev.edulpn.cardscanner.testing.FakeNetworkStatus
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCatalogMeta
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aPrinting
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SyncCardDataTest {
    private val old = aPrinting(1, name = "Old Sol", oracle = 1)
    private val merged = aPrinting(2, name = "Sol Ring", oracle = 1)
    private val installed = aCatalogMeta(bulkUpdatedAt = "2026-11-29T10:00:00Z", gameplayHash = "sha256:new")
    private val store = FakeCatalogStore(printings = listOf(merged))
    private val freshness = FakeFreshnessSource(
        manifest = FreshnessManifest(
            bulkUpdatedAt = Instant.parse("2026-11-29T10:00:00Z"),
            downloadUri = "https://data.scryfall.io/default-cards/x.jsonl.gz",
            compressedSizeBytes = 81_000_000,
            gameplayHash = "sha256:new",
            recommendation = Recommendation.FULL,
        ),
    )
    private val installer = FakeCatalogInstaller(store) { installed }
    private val ledger = CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch"))
    private val source = FakeMigrationSource(listOf(CardMigration("m1", CardMigration.Strategy.MERGE, old.id, merged.id)))
    private val checkpoint = FakeMigrationCheckpoint()
    private val failingSource = object : CardMigrationSource {
        override suspend fun migrationsAfter(lastAppliedId: String?): List<CardMigration> = throw IllegalStateException("Scryfall is down")
    }

    private fun sync(installer: CatalogInstaller = this.installer, source: CardMigrationSource = this.source) = SyncCardData(
        RefreshCatalog(store, freshness, installer, FakeNetworkStatus(), CatalogFreshnessPolicy(7.days, 7.days)),
        ApplyScryfallMigrations(ledger, source, checkpoint, store),
        store,
    )

    @Test
    fun migrationsRunAfterTheCatalogRefresh() = runTest {
        ledger.commit("seed") { listOf(CopyAdded(aCopy(1, printing = old))) }
        val order = mutableListOf<String>()

        val result = sync().invoke(onCatalog = { order += "catalog: ${checkpoint.lastId}" })

        assertIs<RefreshOutcome.Installed>(result.catalog)
        assertEquals(MigrationOutcome.Applied(ApplyScryfallMigrations.Result(1, 0, emptyList())), result.migrations)
        assertEquals(merged.id, ledger.current().copies.getValue(CopyId("copy-1")).printingId)
        assertEquals(listOf("catalog: null"), order) // reported before the migrations ran
        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun migrationsAreSkippedOfflineAndWithoutACatalog() = runTest {
        freshness.manifest = null

        assertEquals(MigrationOutcome.Skipped, sync().invoke().migrations) // nothing installed, nothing reachable

        store.meta = installed
        val offline = sync().invoke()
        assertIs<RefreshOutcome.Offline>(offline.catalog)
        assertEquals(MigrationOutcome.Skipped, offline.migrations)
        assertEquals("never called", source.lastRequestedAfter)
    }

    @Test
    fun aMigrationFailureLeavesTheCatalogOutcomeStanding() = runTest {
        store.meta = installed
        val result = sync(source = failingSource).invoke()

        assertIs<RefreshOutcome.UpToDate>(result.catalog)
        assertEquals("Scryfall is down", assertIs<MigrationOutcome.Failed>(result.migrations).error.message)
    }

    @Test
    fun twoRunsAtOnceInstallTheCatalogOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val installs = mutableListOf<CatalogAction.Download>()
        val slow = object : CatalogInstaller {
            override suspend fun install(download: CatalogAction.Download, onProgress: (InstallProgress) -> Unit): CatalogMeta {
                installs += download
                gate.await()
                return installed.also { store.meta = it }
            }
        }
        val sync = sync(installer = slow)

        val first = async { sync() }
        val second = async { sync() }
        runCurrent()
        assertEquals(1, installs.size) // the second run is waiting, not downloading
        gate.complete(Unit)

        assertIs<RefreshOutcome.Installed>(first.await().catalog)
        assertIs<RefreshOutcome.UpToDate>(second.await().catalog)
        assertEquals(1, installs.size)
    }

    @Test
    fun theScheduledRunNeverDownloadsTheFirstCatalog() = runTest {
        assertTrue(sync().inBackground())

        assertEquals(0, installer.installs.size)
        assertEquals("never called", source.lastRequestedAfter)
    }

    @Test
    fun theScheduledRunRefreshesAnInstalledCatalogAndMigrates() = runTest {
        store.meta = aCatalogMeta(gameplayHash = "sha256:old")

        assertTrue(sync().inBackground())

        assertEquals(CatalogAction.Download.Reason.GAMEPLAY_CHANGED, installer.installs.single().reason)
        assertEquals("m1", checkpoint.lastId)
    }

    @Test
    fun theScheduledRunAsksForARetryWhenTheDownloadOrTheMigrationsFail() = runTest {
        store.meta = aCatalogMeta(gameplayHash = "sha256:old")
        installer.result = { throw CatalogError.ValidationFailed("too small") }
        assertFalse(sync().inBackground())

        installer.result = { installed }
        assertFalse(sync(source = failingSource).inBackground())
    }
}
```

In `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModelTest.kt`:

Add the imports:

```kotlin
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import dev.edulpn.cardscanner.domain.collection.CardMigration
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.sync.SyncCardData
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.FakeMigrationCheckpoint
import dev.edulpn.cardscanner.testing.FakeMigrationSource
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aPrinting
```

Add after the `refresh` property:

```kotlin
    private val migrations = FakeMigrationSource()
    private val checkpoint = FakeMigrationCheckpoint()
    private val sync = SyncCardData(
        refresh,
        ApplyScryfallMigrations(CollectionLedger(InMemoryCollectionStore(), FakeClock(), SequentialIds("batch")), migrations, checkpoint, store),
        store,
    )
```

Replace every `CatalogViewModel(store, refresh)` with `CatalogViewModel(store, sync)` (six places).

Add this test at the end of the class:

```kotlin
    @Test
    fun everyCheckAlsoAppliesScryfallMigrations() = runTest(dispatcher) {
        store.meta = installed
        migrations.migrations = listOf(CardMigration("m1", CardMigration.Strategy.DELETE, aPrinting(9).id, newPrintingId = null))

        val vm = CatalogViewModel(store, sync)
        runCurrent()

        assertEquals(ready(installed), vm.state.value)
        assertEquals("m1", checkpoint.lastId)
    }
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved reference `SyncCardData`.

- [ ] **Step 3: Write the use case**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/sync/SyncCardData.kt`:

```kotlin
package dev.edulpn.cardscanner.domain.sync

import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.domain.catalog.RefreshCatalog
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.domain.collection.ApplyScryfallMigrations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One pass over Scryfall's data (spec §7.3): refresh the catalog when it is due, then apply Scryfall's card migrations
 * to the collection (step 5). The app runs it on launch and from "Sync now"; the scheduler runs [inBackground].
 *
 * Runs never overlap: a second caller waits for the first, then checks freshness again and usually finds nothing left
 * to do. Without that, the app and the scheduler could both build `catalog_next.db` at once.
 */
class SyncCardData(
    private val refresh: RefreshCatalog,
    private val migrations: ApplyScryfallMigrations,
    private val catalog: CatalogStore,
) {
    sealed interface MigrationOutcome {
        data class Applied(val result: ApplyScryfallMigrations.Result) : MigrationOutcome

        /** There is no catalog to check merges against, or the device is offline. */
        data object Skipped : MigrationOutcome

        /** Scryfall couldn't be read or the collection couldn't be opened. The catalog outcome stands. */
        data class Failed(val error: Exception) : MigrationOutcome
    }

    data class Result(val catalog: RefreshOutcome, val migrations: MigrationOutcome)

    private val mutex = Mutex()

    /**
     * [onCatalog] is called as soon as the catalog part is decided, before the migrations are read, so a screen
     * doesn't wait on them.
     */
    suspend operator fun invoke(
        force: Boolean = false,
        allowMetered: Boolean = false,
        onProgress: (InstallProgress) -> Unit = {},
        onCatalog: (RefreshOutcome) -> Unit = {},
    ): Result = mutex.withLock {
        val outcome = refresh(force, allowMetered, onProgress)
        onCatalog(outcome)
        Result(outcome, migrate(outcome))
    }

    /**
     * The scheduled run. It never downloads the first catalog: that belongs to the app's first launch, which shows
     * progress and asks before using mobile data. Returns false when the run failed and is worth retrying soon.
     */
    suspend fun inBackground(): Boolean {
        if (catalog.meta() == null) return true
        val result = invoke()
        return result.catalog !is RefreshOutcome.Failed && result.migrations !is MigrationOutcome.Failed
    }

    private suspend fun migrate(outcome: RefreshOutcome): MigrationOutcome {
        if (outcome is RefreshOutcome.Offline || catalog.meta() == null) return MigrationOutcome.Skipped
        return try {
            MigrationOutcome.Applied(migrations())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MigrationOutcome.Failed(e)
        }
    }
}
```

- [ ] **Step 4: Make the catalog ViewModel use it**

Replace `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/catalog/CatalogViewModel.kt` with:

```kotlin
package dev.edulpn.cardscanner.features.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CatalogStore
import dev.edulpn.cardscanner.domain.catalog.RefreshOutcome
import dev.edulpn.cardscanner.domain.sync.SyncCardData
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the app-wide catalog state. On creation it shows any installed catalog right away, then
 * checks freshness in the background (spec §7.4). Every check also applies Scryfall's card migrations
 * to the collection (spec §7.3 step 5); the state doesn't wait for them.
 */
class CatalogViewModel(
    private val catalog: CatalogStore,
    private val sync: SyncCardData,
) : ViewModel() {

    private val _state = MutableStateFlow<ViewState<CatalogStatus>>(ViewState.Loading)
    val state: StateFlow<ViewState<CatalogStatus>> = _state.asStateFlow()

    private var current: CatalogMeta? = null
    private var job: Job? = null

    init {
        launchRefresh(force = false, allowMetered = false) {
            current = catalog.meta()
            current?.let { _state.value = ViewState.Loaded(CatalogStatus.Ready(it)) }
        }
    }

    /** The user agreed to download the first catalog over mobile data. */
    fun downloadNow() = launchRefresh(force = false, allowMetered = true)

    /** Settings → Sync now: re-download whatever the freshness check says. */
    fun syncNow() = launchRefresh(force = true, allowMetered = true)

    fun retry() = launchRefresh(force = false, allowMetered = false)

    private fun launchRefresh(force: Boolean, allowMetered: Boolean, before: suspend () -> Unit = {}) {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            before()
            if (current == null) _state.value = ViewState.Loading
            sync(
                force = force,
                allowMetered = allowMetered,
                onProgress = { progress -> _state.value = ViewState.Loaded(CatalogStatus.Installing(progress, current)) },
                onCatalog = { outcome ->
                    _state.value = outcome.toState()
                    ((_state.value as? ViewState.Loaded)?.value as? CatalogStatus.Ready)?.let { current = it.meta }
                },
            )
        }
    }
}

internal fun RefreshOutcome.toState(): ViewState<CatalogStatus> = when (this) {
    is RefreshOutcome.UpToDate -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Installed -> ViewState.Loaded(CatalogStatus.Ready(meta))
    is RefreshOutcome.Offline -> ViewState.Loaded(CatalogStatus.Ready(meta, CatalogStatus.Note.OFFLINE))
    is RefreshOutcome.WaitingForUnmetered -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_WAITING_FOR_WIFI)) }
        ?: ViewState.Loaded(CatalogStatus.NeedsDownloadConsent(pending.compressedSizeBytes))
    is RefreshOutcome.Failed -> current
        ?.let { ViewState.Loaded(CatalogStatus.Ready(it, CatalogStatus.Note.UPDATE_FAILED)) }
        ?: ViewState.Error(error)
}
```

In `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`, add the import `dev.edulpn.cardscanner.domain.sync.SyncCardData`, and add to `domainModule`, after `factoryOf(::ApplyScryfallMigrations)`:

```kotlin
    singleOf(::SyncCardData) // one instance, so the app and the scheduler share its lock
```

- [ ] **Step 5: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:features:jvmTest :androidApp:testDebugUnitTest --console=plain`
Expected: BUILD SUCCESSFUL, with `SyncCardDataTest` 7, `CatalogViewModelTest` 7 and `KoinModulesVerificationTest` 1.

- [ ] **Step 6: Commit**

```bash
git add shared/domain shared/features shared/app
git commit -m "Apply Scryfall migrations after every catalog check, one sync at a time"
```

---

### Task 3: Ledger reload, unreadable collections and the backup domain

Everything about backups that is a rule and not a file format: what a backup is called, when one is made, what is kept, and how a restore proceeds. It also gives the ledger the two things a restore needs: a way to read the store again, and a named error for a collection that doesn't load.

**Files:**
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionError.kt`
- Modify: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStore.kt`
- Modify: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFakes.kt`
- Modify: `docs/hardening-backlog.md` (remove one entry)
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/Backup.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/BackupPorts.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/CreateBackup.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/RestoreBackup.kt`
- Create: `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/GetBackupOverview.kt`
- Create: `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/BackupFakes.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt` (add six tests)
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStoreTest.kt` (add one test)
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/BackupNamesTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/CreateBackupTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/RestoreBackupTest.kt`
- Test: `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/GetBackupOverviewTest.kt`

**Interfaces:**
- Consumes (M1a/M1b): `CollectionLedger` (`current`, `commit`, `undo`, `history`, `state`), `CollectionStore`, `CollectionState.checkInvariants`, `CollectionError`, `decodeEvent`, and the testing fixtures `InMemoryCollectionStore`, `FakeClock`, `SequentialIds`, `aCopy`, `aFolder`.
- Produces:
  - `CollectionError.Unreadable(reason: String)`, message "The collection couldn't be opened: …".
  - `CollectionLedger.current()` (and so `commit` and `undo`) throws `Unreadable` when the store doesn't load or breaks an invariant; `state` stays null.
  - `suspend fun CollectionLedger.reloadAfter(replace: suspend () -> Unit): CollectionState`. It reads the store again whether or not `replace` threw, publishes what it holds, then rethrows `replace`'s failure.
  - `SqlCollectionStore.batch(id)` throws `CollectionError.InvalidOperation` for a batch holding an event this version can't read.
  - `data class BackupInfo(formatVersion: Int, schemaVersion: Long, appVersion: String, createdAt: Instant, copies: Long, containers: Long, slots: Long, batches: Long, sha256: String)`.
  - `data class StagedBackup(name: String, info: BackupInfo)`; `data class StoredBackup(id: String, name: String, sizeBytes: Long?)` with `createdAt: Instant?`.
  - `data class BackupStatus(folder: String? = null, lastBackupAt: Instant? = null, lastFingerprint: String? = null, lastError: String? = null)`.
  - `object BackupNames` with `EXTENSION`, `REGULAR_PREFIX`, `BEFORE_RESTORE_PREFIX`, `INCOMING_PREFIX`, `regular(at)`, `beforeRestore(at)`, `incoming(at)`, `createdAt(name): Instant?`.
  - `sealed class BackupError`: `NotABackup`, `Damaged`, `FromNewerVersion`, `Unreadable(reason)`, `NoFolder`, `FolderUnavailable(cause)`, `Failed(what, cause)`.
  - Ports: `BackupArchive` (`create(name, createdAt)`, `open(name)`, `restore(backup)`, `kept()`, `discard(name)`), `BackupFolder` (`name()`, `choose(reference)`, `list()`, `save(backup)`, `fetch(backup, stagedName)`, `delete(backup)`), `BackupDocuments` (`export(backup, document)`, `import(document, stagedName)`), `BackupSettings` (`read()`, `update(change)`).
  - `class CreateBackup(archive, folder, documents, settings, ledger, clock)` with `suspend fun toFolder(trigger: Trigger): Outcome` and `suspend fun toDocument(document: String): BackupInfo`; `enum Trigger { MANUAL, DAILY, IMPORT }`; `sealed interface Outcome { Saved(info), NoFolder, NothingNew }`; `CreateBackup.KEEP = 10`.
  - `class RestoreBackup(archive, folder, documents, settings, ledger, clock)` with `suspend fun prepare(source: Source): StagedBackup`, `suspend fun restore(backup: StagedBackup): BackupInfo`, `suspend fun cancel(backup: StagedBackup)`; `sealed interface Source { InFolder(backup), OnPhone(backup), Document(reference) }`; `RestoreBackup.KEEP_BEFORE_RESTORE = 5`.
  - `data class BackupOverview(folderName: String?, inFolder: List<StoredBackup>, onPhone: List<StoredBackup>, lastBackupAt: Instant?, lastError: String?, folderProblem: String? = null)`; `class GetBackupOverview(archive, folder, settings)` with `suspend operator fun invoke(): BackupOverview`.
  - Testing: `InMemoryCollectionStore.failLoad: Exception?` and `replaceWith(newState)`; `class FakeBackups(store: InMemoryCollectionStore)` with `archive`, `folder`, `documents`, `settings`, and the test hooks `staged`, `inFolder`, `picked`, `folderName`, `status`, `failNextCreate`, `folderFailure` (thrown by every folder call except `name()`), `content(state, createdAt, problem)`.

**Rules these encode:**
- **Names carry the time.** `collection-20261130T021500Z.mtgbackup`, UTC to the second, so names sort by time and the list needs no file to be opened. `before-restore-…` is the copy taken before a restore; `incoming-…` is a backup copied in to be read.
- **A backup into the folder** stages the file, copies it into the folder, deletes this app's backups beyond the newest 10 (files it didn't name are left alone), records the time, and removes the staged file.
- **The daily backup is skipped when nothing changed** since the last backup. The fingerprint is the folder plus the newest change in the log, so a newly picked folder gets a backup even of an unchanged collection.
- **A scheduled backup never saves a collection that can't be opened.** A manual one does: on the recovery screen that is how the damaged data gets saved.
- **A failed backup is remembered** in the settings and thrown as a `BackupError` whose message says what to do. Whatever goes wrong, the caller only ever sees a `BackupError`.
- **No staged file outlives its use,** even when the caller is cancelled (a worker stopped mid-save) or the restore fails.
- **A restore is two steps.** `prepare` checks everything and changes nothing. `restore` makes the before-restore copy and replaces the collection, both under the ledger's lock so no change can land between them and be in neither. It then keeps the newest 5 before-restore copies and clears the fingerprint so the next daily backup runs.
- **If the before-restore copy can't be made, nothing is restored.**
- **A restore works when the current collection can't be opened.** `reloadAfter` doesn't load the current state first.
- **What is published always matches what is stored.** `reloadAfter` reads the store again even when the replacement threw, because a replacement can fail after its data is in place.
- **A change the app can't read can't be undone,** and says so; it never crashes History (backlog, M1a Task 9).

- [ ] **Step 1: Write the failing tests**

Add these six tests at the end of `class CollectionLedgerTest` in `shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedgerTest.kt`:

```kotlin
    @Test
    fun aCollectionThatCannotBeLoadedIsUnreadableAndNothingIsPublished() = runTest {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")

        val error = assertFailsWith<CollectionError.Unreadable> { ledger.current() }

        assertEquals("The collection couldn't be opened: Unknown container kind: BOX", error.message)
        assertNull(ledger.state.value)
        assertFailsWith<CollectionError.Unreadable> { ledger.commit("Add") { listOf(CopyAdded(sol)) } }
    }

    @Test
    fun aStoredCollectionThatBreaksTheRulesIsUnreadable() = runTest {
        val stray = aCopy(2, containerId = binder.id) // its folder doesn't exist
        val broken = CollectionLedger(
            InMemoryCollectionStore(CollectionState.EMPTY.copy(copies = mapOf(stray.id to stray))),
            clock,
            SequentialIds("batch"),
        )

        val error = assertFailsWith<CollectionError.Unreadable> { broken.current() }

        assertEquals("The collection couldn't be opened: Card copy-2 is in a container that doesn't exist.", error.message)
    }

    @Test
    fun reloadAfterPublishesWhatTheStoreHoldsNow() = runTest {
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }
        val restored = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(binder)))

        val published = ledger.reloadAfter { store.replaceWith(restored) }

        assertEquals(restored, published)
        assertEquals(restored, ledger.state.value)
        assertEquals(restored, ledger.current())
        assertEquals(emptyList(), ledger.history())
    }

    @Test
    fun reloadAfterWorksWhenTheCollectionCouldNotBeLoaded() = runTest {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        assertFailsWith<CollectionError.Unreadable> { ledger.current() }

        ledger.reloadAfter { store.replaceWith(CollectionState.EMPTY) }

        assertEquals(CollectionState.EMPTY, ledger.current())
    }

    @Test
    fun aReplacementThatChangedNothingLeavesThePublishedStateAlone() = runTest {
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }
        val before = ledger.current()

        assertFailsWith<IllegalStateException> { ledger.reloadAfter { error("the backup vanished") } }

        assertEquals(before, ledger.state.value)
    }

    @Test
    fun aReplacementThatFailsAfterItsDataIsInPlaceStillPublishesWhatTheStoreHolds() = runTest {
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(sol)) }
        val restored = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(binder)))

        assertFailsWith<IllegalStateException> {
            ledger.reloadAfter {
                store.replaceWith(restored)
                error("couldn't delete the extracted file")
            }
        }

        assertEquals(restored, ledger.state.value)
        ledger.commit("Add after") { listOf(CopyAdded(sol)) } // later changes build on what is really stored
        assertEquals(store.state, ledger.state.value)
    }
```

In `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStoreTest.kt`, add the imports `dev.edulpn.cardscanner.domain.collection.CollectionError` and `kotlin.test.assertFailsWith`, and add this test at the end of the class:

```kotlin
    @Test
    fun aChangeFromANewerVersionIsListedButCannotBeUndone() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(looseSol)) }
        val queries = database.collectionQueries
        queries.insertBatch("batch-from-the-future", "Teleport a card", "2027-01-01T00:00:00Z", null)
        queries.insertEvent("batch-from-the-future", 0, """{"type":"copy_teleported","copyId":"copy-1"}""")
        queries.insertBatch("batch-with-a-new-finish", "Add a card", "2027-01-02T00:00:00Z", null)
        queries.insertEvent("batch-with-a-new-finish", 0, encodeEvent(CopyAdded(looseSol)).replace("NONFOIL", "HOLOGRAPHIC"))

        assertEquals(listOf("Add a card", "Teleport a card", "Add"), store.history(10).map { it.label })
        val error = assertFailsWith<CollectionError.InvalidOperation> { ledger.undo(BatchId("batch-from-the-future")) }
        assertEquals(
            "This change was recorded by a newer version of the app, so this version can't undo it. Update the app to undo it.",
            error.message,
        )
        assertFailsWith<CollectionError.InvalidOperation> { store.batch(BatchId("batch-with-a-new-finish")) }
        assertEquals(1, ledger.current().copies.size)
    }
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/BackupNamesTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupNamesTest {
    private val at = Instant.parse("2026-11-30T02:15:09.123Z")

    @Test
    fun namesCarryTheUtcTimeToTheSecond() {
        assertEquals("collection-20261130T021509Z.mtgbackup", BackupNames.regular(at))
        assertEquals("before-restore-20261130T021509Z.mtgbackup", BackupNames.beforeRestore(at))
        assertEquals("incoming-20261130T021509Z.mtgbackup", BackupNames.incoming(at))
    }

    @Test
    fun theTimeIsReadBackFromEveryKindOfName() {
        val second = Instant.parse("2026-11-30T02:15:09Z")
        assertEquals(second, BackupNames.createdAt(BackupNames.regular(at)))
        assertEquals(second, BackupNames.createdAt(BackupNames.beforeRestore(at)))
        assertEquals(second, StoredBackup("id", BackupNames.incoming(at), sizeBytes = null).createdAt)
    }

    @Test
    fun namesThisAppDidNotMakeHaveNoTime() {
        assertNull(BackupNames.createdAt("holiday.jpg"))
        assertNull(BackupNames.createdAt("collection-20261130T021509Z (1).mtgbackup"))
        assertNull(BackupNames.createdAt("collection-2026113XT021509Z.mtgbackup"))
        assertNull(BackupNames.createdAt("collection-20261130T021509Z.zip"))
    }

    @Test
    fun newerNamesSortAfterOlderOnes() {
        assertTrue(BackupNames.regular(at) > BackupNames.regular(Instant.parse("2026-11-29T23:59:59Z")))
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/CreateBackupTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.backup.CreateBackup.Outcome
import dev.edulpn.cardscanner.domain.backup.CreateBackup.Trigger
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class CreateBackupTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val create = CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock)

    @Test
    fun aBackupLandsInTheFolderAndTheStagedFileIsRemoved() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }

        val outcome = create.toFolder(Trigger.MANUAL)

        val info = assertIs<Outcome.Saved>(outcome).info
        assertEquals(1, info.copies)
        assertEquals(listOf("collection-20261130T021500Z.mtgbackup"), backups.inFolder.keys.toList())
        assertEquals(store.state, backups.inFolder.values.single().state)
        assertEquals(emptyMap(), backups.staged)
        assertEquals(clock.now, backups.status.lastBackupAt)
        assertNull(backups.status.lastError)
    }

    @Test
    fun onlyTheNewestTenOfThisAppsBackupsAreKept() = runTest {
        backups.inFolder["holiday.jpg"] = backups.content(CollectionState.EMPTY, clock.now)
        backups.inFolder["before-restore-20200101T000000Z.mtgbackup"] = backups.content(CollectionState.EMPTY, clock.now)
        repeat(12) {
            create.toFolder(Trigger.MANUAL)
            clock.now += 1.days
        }

        val ours = backups.inFolder.keys.filter { it.startsWith("collection-") }.sorted()
        assertEquals(10, ours.size)
        assertEquals("collection-20261202T021500Z.mtgbackup", ours.first()) // the two oldest are gone
        assertEquals("collection-20261211T021500Z.mtgbackup", ours.last())
        assertEquals(12, backups.inFolder.size) // files this app didn't name are left alone
    }

    @Test
    fun theDailyBackupIsSkippedWhenNothingChangedSinceTheLastOne() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        clock.now += 1.days

        assertEquals(Outcome.NothingNew, create.toFolder(Trigger.DAILY))
        assertEquals(1, backups.inFolder.size)

        ledger.commit("Add another") { listOf(CopyAdded(aCopy(2))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        assertEquals(2, backups.inFolder.size)
    }

    @Test
    fun pickingAnotherFolderMakesTheNextDailyBackupRun() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        clock.now += 1.days
        backups.inFolder.clear() // the new folder starts empty

        backups.folder.choose("content://tree/another")

        assertIs<Outcome.Saved>(create.toFolder(Trigger.DAILY))
        assertEquals(1, backups.inFolder.size)
        assertEquals(Outcome.NothingNew, create.toFolder(Trigger.DAILY))
    }

    @Test
    fun aManualBackupRunsEvenWhenNothingChanged() = runTest {
        create.toFolder(Trigger.MANUAL)
        clock.now += 1.days

        assertIs<Outcome.Saved>(create.toFolder(Trigger.MANUAL))
        assertEquals(2, backups.inFolder.size)
    }

    @Test
    fun withNoFolderScheduledBackupsAreOffAndAManualOneSaysWhatToDo() = runTest {
        backups.folderName = null

        assertEquals(Outcome.NoFolder, create.toFolder(Trigger.DAILY))
        assertEquals(Outcome.NoFolder, create.toFolder(Trigger.IMPORT))
        val error = assertFailsWith<BackupError.NoFolder> { create.toFolder(Trigger.MANUAL) }
        assertEquals("Pick a backup folder first.", error.message)
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aFailedBackupIsRememberedAndLeavesNoStagedFile() = runTest {
        backups.folderFailure = BackupError.FolderUnavailable()

        assertFailsWith<BackupError.FolderUnavailable> { create.toFolder(Trigger.DAILY) }

        assertEquals("The backup folder can't be reached. Pick it again.", backups.status.lastError)
        assertNull(backups.status.lastBackupAt)
        assertEquals(emptyMap(), backups.staged)

        backups.folderFailure = null
        create.toFolder(Trigger.DAILY)
        assertNull(backups.status.lastError)
    }

    @Test
    fun anUnexpectedFailureBecomesABackupError() = runTest {
        backups.failNextCreate = IllegalStateException("disk full")

        val error = assertFailsWith<BackupError.Failed> { create.toFolder(Trigger.MANUAL) }

        assertEquals("Couldn't save the backup: disk full.", error.message)
        assertEquals(error.message, backups.status.lastError)
    }

    @Test
    fun aCopyGoesToThePickedDocumentWithoutTouchingTheFolder() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        backups.folderName = null

        val info = create.toDocument("content://drive/doc-1")

        assertEquals(1, info.copies)
        assertEquals(store.state, backups.picked.getValue("content://drive/doc-1").state)
        assertEquals(emptyMap(), backups.staged)
        assertEquals(emptyMap(), backups.inFolder)
        assertNull(backups.status.lastBackupAt)
    }

    @Test
    fun onlyAManualBackupSavesACollectionThatCannotBeOpened() = runTest {
        ledger.commit("Add") { listOf(CopyAdded(aCopy(1))) }
        val unopened = CollectionLedger(store, clock, SequentialIds("other"))
        val create = CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, unopened, clock)
        store.failLoad = IllegalStateException("Unknown container kind: BOX")

        val error = assertFailsWith<BackupError.Failed> { create.toFolder(Trigger.DAILY) }

        assertEquals("Couldn't save the backup: The collection couldn't be opened: Unknown container kind: BOX.", error.message)
        assertEquals(emptyMap(), backups.inFolder)
        assertEquals(error.message, backups.status.lastError)

        assertIs<Outcome.Saved>(create.toFolder(Trigger.MANUAL))
        assertEquals(1, backups.inFolder.size)
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/RestoreBackupTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.backup.RestoreBackup.Source
import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class RestoreBackupTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val restore = RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock)

    private val oneCard = CollectionState.EMPTY.applyAll(listOf(CopyAdded(aCopy(1))))
    private val inFolder = StoredBackup("folder:collection-20261101T000000Z.mtgbackup", "collection-20261101T000000Z.mtgbackup", null)

    private fun seedFolder(problem: BackupError? = null) {
        backups.inFolder[inFolder.name] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"), problem)
    }

    @Test
    fun preparingChecksTheBackupAndChangesNothing() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()

        val prepared = restore.prepare(Source.InFolder(inFolder))

        assertEquals("incoming-20261130T021500Z.mtgbackup", prepared.name)
        assertEquals(1, prepared.info.copies)
        assertEquals(before, ledger.current())
        assertEquals(before, store.state)
    }

    @Test
    fun restoringReplacesTheCollectionAndPublishesIt() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        backups.status = backups.status.copy(lastFingerprint = "batch-1")
        val prepared = restore.prepare(Source.InFolder(inFolder))

        val info = restore.restore(prepared)

        assertEquals(1, info.copies)
        assertEquals(oneCard, ledger.state.value)
        assertEquals(oneCard, ledger.current())
        assertEquals(oneCard, store.state)
        // The collection as it was is kept on the phone; the copied-in file is gone.
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), backups.staged.keys.toList())
        assertEquals(before, backups.staged.values.single().state)
        assertNull(backups.status.lastFingerprint)
    }

    @Test
    fun aRestoreCanBeTakenBackFromTheCopyOnThePhone() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        restore.restore(restore.prepare(Source.InFolder(inFolder)))
        clock.now += 1.hours

        val kept = backups.archive.kept().single()
        restore.restore(restore.prepare(Source.OnPhone(kept)))

        assertEquals(before, ledger.current())
        assertEquals(
            listOf("before-restore-20261130T021500Z.mtgbackup", "before-restore-20261130T031500Z.mtgbackup"),
            backups.staged.keys.sorted(),
        )
    }

    @Test
    fun onlyTheNewestFiveBeforeRestoreCopiesAreKept() = runTest {
        seedFolder()
        repeat(7) {
            restore.restore(restore.prepare(Source.InFolder(inFolder)))
            clock.now += 1.hours
        }

        assertEquals(
            (4..8).map { hour -> "before-restore-20261130T0${hour}1500Z.mtgbackup" }, // the two oldest, 02:15 and 03:15, are gone
            backups.staged.keys.sorted(),
        )
    }

    @Test
    fun aBackupThatFailsItsChecksIsRefusedAndRemoved() = runTest {
        seedFolder(problem = BackupError.Damaged())

        assertFailsWith<BackupError.Damaged> { restore.prepare(Source.InFolder(inFolder)) }

        assertEquals(emptyMap(), backups.staged)
        assertEquals(CollectionState.EMPTY, ledger.current())
    }

    @Test
    fun aPickedFileThatIsNotABackupIsRefused() = runTest {
        val error = assertFailsWith<BackupError.NotABackup> { restore.prepare(Source.Document("content://drive/photo")) }

        assertEquals("That file isn't a Card Scanner backup.", error.message)
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aPickedBackupFileRestores() = runTest {
        backups.picked["content://drive/doc-1"] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"))

        restore.restore(restore.prepare(Source.Document("content://drive/doc-1")))

        assertEquals(oneCard, ledger.current())
    }

    @Test
    fun nothingIsRestoredWhenTheCurrentCollectionCannotBeBackedUpFirst() = runTest {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val before = ledger.current()
        val prepared = restore.prepare(Source.InFolder(inFolder))
        backups.failNextCreate = IllegalStateException("disk full")

        val error = assertFailsWith<BackupError.Failed> { restore.restore(prepared) }

        assertEquals("Couldn't restore the backup: disk full.", error.message)
        assertEquals(before, ledger.current())
        assertEquals(before, store.state)
        assertEquals(emptyMap(), backups.staged) // the copied-in backup doesn't linger after a failed restore
    }

    @Test
    fun aCollectionThatCannotBeOpenedCanStillBeReplaced() = runTest {
        seedFolder()
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        assertFailsWith<CollectionError.Unreadable> { ledger.current() }

        restore.restore(restore.prepare(Source.InFolder(inFolder)))

        assertEquals(oneCard, ledger.current())
    }

    @Test
    fun cancellingDropsTheCopiedInFileButNeverACopyKeptOnThePhone() = runTest {
        seedFolder()
        val prepared = restore.prepare(Source.InFolder(inFolder))
        restore.cancel(prepared)
        assertEquals(emptyMap(), backups.staged)

        restore.restore(restore.prepare(Source.InFolder(inFolder)))
        val kept = restore.prepare(Source.OnPhone(backups.archive.kept().single()))
        restore.cancel(kept)
        assertEquals(1, backups.staged.size)
    }
}
```

`shared/domain/src/commonTest/kotlin/dev/edulpn/cardscanner/domain/backup/GetBackupOverviewTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class GetBackupOverviewTest {
    private val backups = FakeBackups(InMemoryCollectionStore())
    private val overview = GetBackupOverview(backups.archive, backups.folder, backups.settings)
    private val at = Instant.parse("2026-11-30T02:15:00Z")
    private val file = backups.content(CollectionState.EMPTY, at)

    @Test
    fun listsThisAppsBackupsNewestFirstAndTheCopiesOnThePhone() = runTest {
        backups.inFolder["collection-20261129T021500Z.mtgbackup"] = file
        backups.inFolder["collection-20261130T021500Z.mtgbackup"] = file
        backups.inFolder["holiday.jpg"] = file
        backups.staged["before-restore-20261128T000000Z.mtgbackup"] = file
        backups.staged["incoming-20261130T000000Z.mtgbackup"] = file
        backups.status = backups.status.copy(lastBackupAt = at, lastError = "The last one failed.")

        val result = overview()

        assertEquals("Backups", result.folderName)
        assertEquals(
            listOf("collection-20261130T021500Z.mtgbackup", "collection-20261129T021500Z.mtgbackup"),
            result.inFolder.map { it.name },
        )
        assertEquals(listOf("before-restore-20261128T000000Z.mtgbackup"), result.onPhone.map { it.name })
        assertEquals(at, result.lastBackupAt)
        assertEquals("The last one failed.", result.lastError)
        assertNull(result.folderProblem)
    }

    @Test
    fun withNoFolderPickedThereIsNothingInIt() = runTest {
        backups.folderName = null

        val result = overview()

        assertNull(result.folderName)
        assertEquals(emptyList(), result.inFolder)
    }

    @Test
    fun aFolderThatCannotBeListedIsReportedNotThrown() = runTest {
        backups.folderFailure = IllegalStateException("permission revoked")

        val result = overview()

        assertEquals("The backup folder can't be reached. Pick it again.", result.folderProblem)
        assertEquals(emptyList(), result.inFolder)
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `failLoad`, `replaceWith`, `reloadAfter`, `CollectionError.Unreadable`, `FakeBackups` and the `domain.backup` package.

- [ ] **Step 3: Report unreadable collections and add `reloadAfter`**

In `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionError.kt`, add inside the class, after `UndoConflict`:

```kotlin
    /** The stored collection doesn't load or breaks a rule of the model. The app then offers a restore (spec §9). */
    class Unreadable(reason: String) : CollectionError("The collection couldn't be opened: $reason")
```

In `shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/collection/CollectionLedger.kt`:

Add the import `kotlinx.coroutines.CancellationException`.

Replace the comment above `current()` with:

```kotlin
    /**
     * The current state, loading it on first use. Throws [CollectionError.Unreadable] when the stored collection
     * can't be loaded or breaks the model's rules; nothing is published then, and the next call tries again.
     */
```

Add after `history`:

```kotlin
    /**
     * Runs [replace], which swaps the stored collection for another one (a restore, spec §9), then reads the store
     * again and publishes what it holds now. No commit or undo runs in between, and it doesn't need the current
     * collection to be readable.
     *
     * The store is read again even when [replace] throws, because a replacement can fail after its data is already
     * in place. So the published state always matches the store: unchanged if nothing was replaced, the new
     * collection if it was. [replace]'s failure is then thrown. If the store can't be read afterwards, nothing is
     * published, and the next access tries again.
     */
    suspend fun reloadAfter(replace: suspend () -> Unit): CollectionState = mutex.withLock {
        withContext(NonCancellable) {
            var failure: Throwable? = null
            try {
                replace()
            } catch (e: Throwable) {
                failure = e
            }
            val stored = try {
                read()
            } catch (e: CollectionError.Unreadable) {
                if (failure == null) failure = e
                null
            }
            _state.value = stored
            failure?.let { throw it }
            checkNotNull(stored)
        }
    }
```

Replace `loaded` with:

```kotlin
    private suspend fun loaded(): CollectionState = _state.value ?: read().also { _state.value = it }

    /** Loads the store and checks the §6.2 invariants, so one bad row is reported, not half-loaded. */
    private suspend fun read(): CollectionState = try {
        store.load().also { it.checkInvariants() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw CollectionError.Unreadable(e.message ?: "its data is damaged.")
    }
```

- [ ] **Step 4: Write the backup domain**

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/Backup.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** What a backup's `manifest.json` says about it (spec §9). */
data class BackupInfo(
    val formatVersion: Int,
    val schemaVersion: Long,
    val appVersion: String,
    val createdAt: Instant,
    val copies: Long,
    val containers: Long,
    val slots: Long,
    val batches: Long,
    /** SHA-256 of the `collection.db` inside the backup, in lowercase hex. */
    val sha256: String,
)

/** A `.mtgbackup` file in the app's own backup directory that has been read: [name] is its file name there. */
data class StagedBackup(val name: String, val info: BackupInfo)

/**
 * A backup file listed for the user. In the backup folder, [id] is the platform's reference to the file; for the
 * copies kept on the phone, it is the file name.
 */
data class StoredBackup(val id: String, val name: String, val sizeBytes: Long?) {
    /** When it was made, read from its name. Null for a file this app didn't name. */
    val createdAt: Instant? get() = BackupNames.createdAt(name)
}

/** The backup folder setting and the outcome of the last backup. Kept in a small file, not in `collection.db`. */
data class BackupStatus(
    /** The platform's reference to the picked folder; null when none is picked. */
    val folder: String? = null,
    val lastBackupAt: Instant? = null,
    /** What the collection looked like at the last backup, so an unchanged collection isn't backed up again. */
    val lastFingerprint: String? = null,
    val lastError: String? = null,
)

/** File names carry the time they were made, in UTC: `collection-20261130T021500Z.mtgbackup`. */
object BackupNames {
    const val EXTENSION = ".mtgbackup"
    const val REGULAR_PREFIX = "collection-"

    /** The copy of the collection taken just before a restore replaces it. */
    const val BEFORE_RESTORE_PREFIX = "before-restore-"

    /** A backup copied into the app to be read: from the folder or from a picked file. */
    const val INCOMING_PREFIX = "incoming-"

    fun regular(at: Instant): String = REGULAR_PREFIX + stamp(at) + EXTENSION

    fun beforeRestore(at: Instant): String = BEFORE_RESTORE_PREFIX + stamp(at) + EXTENSION

    fun incoming(at: Instant): String = INCOMING_PREFIX + stamp(at) + EXTENSION

    fun createdAt(name: String): Instant? {
        val prefix = listOf(REGULAR_PREFIX, BEFORE_RESTORE_PREFIX, INCOMING_PREFIX).firstOrNull { name.startsWith(it) } ?: return null
        if (!name.endsWith(EXTENSION)) return null
        val stamp = name.substring(prefix.length, name.length - EXTENSION.length)
        if (stamp.length != STAMP_LENGTH) return null
        val iso = "${stamp.substring(0, 4)}-${stamp.substring(4, 6)}-${stamp.substring(6, 11)}:${stamp.substring(11, 13)}:${stamp.substring(13)}"
        return runCatching { Instant.parse(iso) }.getOrNull()
    }

    /** `2026-11-30T02:15:00.123Z` becomes `20261130T021500Z`: whole seconds, safe in a file name, sorts by time. */
    private fun stamp(at: Instant): String = at.toString().substring(0, 19).replace("-", "").replace(":", "") + "Z"

    private const val STAMP_LENGTH = 16
}

/** Why a backup or restore didn't happen. Each message says what to do next (spec §11.1). */
sealed class BackupError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotABackup : BackupError("That file isn't a Card Scanner backup.")

    class Damaged : BackupError("This backup is damaged, so it can't be restored. Try another backup.")

    class FromNewerVersion :
        BackupError("This backup was made by a newer version of Card Scanner. Update the app, then restore it.")

    /** The backup's own data doesn't load or breaks a rule of the collection model. */
    class Unreadable(reason: String) : BackupError("This backup can't be restored: $reason")

    class NoFolder : BackupError("Pick a backup folder first.")

    class FolderUnavailable(cause: Throwable? = null) :
        BackupError("The backup folder can't be reached. Pick it again.", cause)

    /** Anything else: [what] completes "Couldn't …". */
    class Failed(what: String, cause: Throwable) : BackupError("Couldn't $what: ${cause.message ?: "unknown error"}.", cause)
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/BackupPorts.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Builds, reads and applies `.mtgbackup` files in the app's own backup directory (spec §9). Every file there is
 * known by its name.
 */
interface BackupArchive {
    /** Snapshots the stored collection, as it is on disk, into a new file called [name]. */
    suspend fun create(name: String, createdAt: Instant): StagedBackup

    /**
     * Reads the file called [name] and checks all of it: that it is a backup, its versions, its checksum, and that its
     * collection loads and keeps the model's rules. Throws [BackupError]; a backup it returns is safe to restore.
     */
    suspend fun open(name: String): StagedBackup

    /**
     * Replaces the stored collection with [backup]'s, all or nothing. Call it only inside
     * [dev.edulpn.cardscanner.domain.collection.CollectionLedger.reloadAfter], which keeps other writers out.
     */
    suspend fun restore(backup: StagedBackup)

    /** The before-restore copies kept on the phone, newest first. */
    suspend fun kept(): List<StoredBackup>

    /** Deletes the file called [name]. Does nothing when there is none. */
    suspend fun discard(name: String)
}

/** The folder the user picked for backups (spec §9), reached through the platform's document API. */
interface BackupFolder {
    /**
     * The picked folder's display name; null when no folder is picked. A picked folder that can't be reached right now
     * still has a name: using it is what fails, with [BackupError.FolderUnavailable].
     */
    suspend fun name(): String?

    /** Remembers the folder the platform's picker returned as [reference], and keeps access to it. */
    suspend fun choose(reference: String)

    /** The `.mtgbackup` files in the folder, newest name first. Empty when no folder is picked. */
    suspend fun list(): List<StoredBackup>

    /** Copies [backup] from the app's backup directory into the folder, under the same name. */
    suspend fun save(backup: StagedBackup)

    /** Copies [backup] from the folder into the app's backup directory as [stagedName]. */
    suspend fun fetch(backup: StoredBackup, stagedName: String)

    suspend fun delete(backup: StoredBackup)
}

/** Single documents the user picks with the system file picker: "Save a copy to…" and "Restore from a file…". */
interface BackupDocuments {
    /** Writes [backup] to the document the picker created as [document]. */
    suspend fun export(backup: StagedBackup, document: String)

    /** Copies the picked [document] into the app's backup directory as [stagedName]. */
    suspend fun import(document: String, stagedName: String)
}

interface BackupSettings {
    suspend fun read(): BackupStatus

    /** Applies [change] to the stored status and saves it, one update at a time. */
    suspend fun update(change: (BackupStatus) -> BackupStatus)
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/CreateBackup.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Makes a backup of the collection (spec §9): into the picked folder, where the newest [KEEP] are kept, or into one
 * document the user picked.
 */
class CreateBackup(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val documents: BackupDocuments,
    private val settings: BackupSettings,
    private val ledger: CollectionLedger,
    private val clock: Clock,
) {
    /** What asked for the backup. [IMPORT] is for imports of 50 or more rows (spec §9), which arrive in M4. */
    enum class Trigger { MANUAL, DAILY, IMPORT }

    sealed interface Outcome {
        data class Saved(val info: BackupInfo) : Outcome

        /** No folder is picked, so scheduled backups are off. */
        data object NoFolder : Outcome

        /** Nothing changed since the last backup, so the daily one was skipped. */
        data object NothingNew : Outcome
    }

    /**
     * Backs up into the picked folder. With no folder picked, a [Trigger.MANUAL] backup throws
     * [BackupError.NoFolder] and the others return [Outcome.NoFolder]. A failure is remembered in the settings, so
     * the Backups screen can show that the last backup failed, and is thrown as a [BackupError]. A collection that
     * can't be opened is such a failure for every trigger except [Trigger.MANUAL].
     */
    suspend fun toFolder(trigger: Trigger): Outcome = asBackupError("save the backup") {
        if (folder.name() == null) {
            if (trigger == Trigger.MANUAL) throw BackupError.NoFolder()
            return@asBackupError Outcome.NoFolder
        }
        try {
            val status = settings.read()
            val fingerprint = fingerprint(status.folder)
            // Ten identical daily backups would push every older, different one out of the folder.
            if (trigger == Trigger.DAILY && status.lastFingerprint == fingerprint) return@asBackupError Outcome.NothingNew
            // An unattended backup of a collection that can't be opened would push a good backup out of the folder.
            // A manual one is allowed: on the recovery screen it is how the damaged data gets saved.
            if (trigger != Trigger.MANUAL) ledger.current()
            val now = clock.now()
            val staged = archive.create(BackupNames.regular(now), now)
            try {
                folder.save(staged)
                prune()
            } finally {
                // Even when the caller was cancelled (a worker stopped mid-save), so no staged file is left behind.
                withContext(NonCancellable) { archive.discard(staged.name) }
            }
            settings.update { it.copy(lastBackupAt = now, lastFingerprint = fingerprint, lastError = null) }
            Outcome.Saved(staged.info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = e as? BackupError ?: BackupError.Failed("save the backup", e)
            settings.update { it.copy(lastError = error.message) }
            throw error
        }
    }

    /** "Save a copy to…": writes one backup to the document the user just created with the system file picker. */
    suspend fun toDocument(document: String): BackupInfo = asBackupError("save the copy") {
        val now = clock.now()
        val staged = archive.create(BackupNames.regular(now), now)
        try {
            documents.export(staged, document)
        } finally {
            withContext(NonCancellable) { archive.discard(staged.name) }
        }
        staged.info
    }

    /** Deletes this app's backups in the folder beyond the newest [KEEP]. Files it didn't name are left alone. */
    private suspend fun prune() {
        folder.list()
            .filter { it.name.startsWith(BackupNames.REGULAR_PREFIX) && it.createdAt != null }
            .sortedByDescending { it.name }
            .drop(KEEP)
            .forEach { folder.delete(it) }
    }

    /**
     * The folder and the newest change in the log. It differs whenever the collection has changed, and whenever
     * another folder was picked: a new folder gets a backup even of an unchanged collection.
     */
    private suspend fun fingerprint(folderReference: String?): String =
        "$folderReference|${ledger.history(limit = 1).firstOrNull()?.id?.value ?: NO_CHANGES}"

    /** Whatever goes wrong, the caller gets a [BackupError] with a message it can show. */
    private suspend fun <T> asBackupError(what: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: BackupError) {
        throw e
    } catch (e: Exception) {
        throw BackupError.Failed(what, e)
    }

    companion object {
        /** Spec §9: the app keeps the last 10. */
        const val KEEP = 10
        private const val NO_CHANGES = "no-changes"
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/RestoreBackup.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Restores a backup in two steps (spec §9), so the user confirms with the backup's details in front of them:
 * [prepare] brings the file into the app and checks all of it; [restore] backs up the current collection on the
 * phone and then replaces it. It works even when the current collection can't be opened.
 */
class RestoreBackup(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val documents: BackupDocuments,
    private val settings: BackupSettings,
    private val ledger: CollectionLedger,
    private val clock: Clock,
) {
    sealed interface Source {
        /** A backup listed from the picked folder. */
        data class InFolder(val backup: StoredBackup) : Source

        /** A before-restore copy kept on the phone. */
        data class OnPhone(val backup: StoredBackup) : Source

        /** A file picked with the system file picker. */
        data class Document(val reference: String) : Source
    }

    /** Throws [BackupError] when the backup can't be fetched or fails a check. Nothing is changed. */
    suspend fun prepare(source: Source): StagedBackup = wrapping("read the backup") {
        when (source) {
            is Source.OnPhone -> archive.open(source.backup.name)
            is Source.InFolder -> incoming { name -> folder.fetch(source.backup, name) }
            is Source.Document -> incoming { name -> documents.import(source.reference, name) }
        }
    }

    /**
     * Replaces the collection with [backup]'s and publishes it, after taking a before-restore copy of the current
     * one. If that copy can't be made, nothing is restored. The newest [KEEP_BEFORE_RESTORE] copies are kept.
     * Whether it works or not, a backup that was copied in to be read is removed afterwards.
     */
    suspend fun restore(backup: StagedBackup): BackupInfo = wrapping("restore the backup") {
        try {
            // Both steps hold the ledger's lock, so no change can land between the copy and the replacement and be
            // missing from both.
            ledger.reloadAfter {
                val now = clock.now()
                archive.create(BackupNames.beforeRestore(now), now)
                archive.restore(backup)
            }
            archive.kept().drop(KEEP_BEFORE_RESTORE).forEach { archive.discard(it.name) }
            // The next daily backup must run even if the restored log ends in the change that was last backed up.
            settings.update { it.copy(lastFingerprint = null) }
            backup.info
        } finally {
            withContext(NonCancellable) { discardIncoming(backup) }
        }
    }

    /** Drops a prepared backup the user decided not to restore. */
    suspend fun cancel(backup: StagedBackup) = discardIncoming(backup)

    private suspend fun incoming(copyIn: suspend (String) -> Unit): StagedBackup {
        val name = BackupNames.incoming(clock.now())
        try {
            copyIn(name)
            return archive.open(name)
        } catch (e: Exception) {
            withContext(NonCancellable) { archive.discard(name) }
            throw e
        }
    }

    /** Before-restore copies stay; anything copied in to be read is temporary. */
    private suspend fun discardIncoming(backup: StagedBackup) {
        if (backup.name.startsWith(BackupNames.INCOMING_PREFIX)) archive.discard(backup.name)
    }

    private suspend fun <T> wrapping(what: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: BackupError) {
        throw e
    } catch (e: Exception) {
        throw BackupError.Failed(what, e)
    }

    companion object {
        /**
         * Enough that trying several backups in a row doesn't push out the copy of the collection the user started
         * with.
         */
        const val KEEP_BEFORE_RESTORE = 5
    }
}
```

`shared/domain/src/commonMain/kotlin/dev/edulpn/cardscanner/domain/backup/GetBackupOverview.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlinx.coroutines.CancellationException
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Everything the Backups screen lists. */
data class BackupOverview(
    /** Null when no folder is picked. */
    val folderName: String?,
    /** This app's backups in the folder, newest first. */
    val inFolder: List<StoredBackup>,
    /** The before-restore copies kept on the phone, newest first. */
    val onPhone: List<StoredBackup>,
    val lastBackupAt: Instant?,
    val lastError: String?,
    /** Set when a folder is picked but couldn't be listed. */
    val folderProblem: String? = null,
)

class GetBackupOverview(
    private val archive: BackupArchive,
    private val folder: BackupFolder,
    private val settings: BackupSettings,
) {
    suspend operator fun invoke(): BackupOverview {
        val status = settings.read()
        val name = folder.name()
        var problem: String? = null
        val inFolder = try {
            folder.list().filter { it.createdAt != null }.sortedByDescending { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = (e as? BackupError ?: BackupError.FolderUnavailable(e)).message
            emptyList()
        }
        return BackupOverview(name, inFolder, archive.kept(), status.lastBackupAt, status.lastError, problem)
    }
}
```

- [ ] **Step 5: Add the fakes**

In `shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/CollectionFakes.kt`, replace `override suspend fun load(): CollectionState = state` in `InMemoryCollectionStore` with:

```kotlin
    /** While set, [load] throws it, like a store whose rows can't be read. [replaceWith] clears it. */
    var failLoad: Exception? = null

    override suspend fun load(): CollectionState {
        failLoad?.let { throw it }
        return state
    }

    /** Swaps everything stored for [newState] with an empty log, like a restore does. */
    fun replaceWith(newState: CollectionState) {
        state = newState
        batches.clear()
        failLoad = null
    }
```

`shared/testing/src/commonMain/kotlin/dev/edulpn/cardscanner/testing/BackupFakes.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.testing

import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.BackupStatus
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.domain.collection.CollectionState
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Every backup port in memory, over one [InMemoryCollectionStore]. A backup file is the state it was made from, so a
 * restore puts exactly that state back. Tests read and seed [staged], [inFolder] and [picked] directly.
 */
class FakeBackups(private val store: InMemoryCollectionStore) {
    /** One backup file. A [problem] makes [BackupArchive.open] refuse it. */
    data class Content(val info: BackupInfo, val state: CollectionState, val problem: BackupError? = null)

    /** The app's own backup directory, by file name. */
    val staged = linkedMapOf<String, Content>()

    /** The picked folder, by file name. */
    val inFolder = linkedMapOf<String, Content>()

    /** Documents picked one at a time, by reference. Exports land here too. */
    val picked = mutableMapOf<String, Content>()

    /** Null when no folder is picked. */
    var folderName: String? = "Backups"
    var status = BackupStatus()

    /** When set, the next [BackupArchive.create] throws it. */
    var failNextCreate: Exception? = null

    /** While set, every folder call except [BackupFolder.name] throws it. */
    var folderFailure: Exception? = null

    fun content(state: CollectionState, createdAt: Instant, problem: BackupError? = null) = Content(
        BackupInfo(
            formatVersion = 1,
            schemaVersion = 1,
            appVersion = "test",
            createdAt = createdAt,
            copies = state.copies.size.toLong(),
            containers = state.containers.size.toLong(),
            slots = state.slots.size.toLong(),
            batches = 0,
            sha256 = "sha-of-${state.copies.size}-copies",
        ),
        state,
        problem,
    )

    val archive: BackupArchive = object : BackupArchive {
        override suspend fun create(name: String, createdAt: Instant): StagedBackup {
            failNextCreate?.let {
                failNextCreate = null
                throw it
            }
            val made = content(store.state, createdAt)
            staged[name] = made
            return StagedBackup(name, made.info)
        }

        override suspend fun open(name: String): StagedBackup {
            val file = staged[name] ?: throw BackupError.NotABackup()
            file.problem?.let { throw it }
            return StagedBackup(name, file.info)
        }

        override suspend fun restore(backup: StagedBackup) = store.replaceWith(staged.getValue(backup.name).state)

        override suspend fun kept(): List<StoredBackup> =
            staged.keys.filter { it.startsWith(BackupNames.BEFORE_RESTORE_PREFIX) }.sortedDescending().map { StoredBackup(it, it, null) }

        override suspend fun discard(name: String) {
            staged.remove(name)
        }
    }

    val folder: BackupFolder = object : BackupFolder {
        override suspend fun name(): String? = folderName

        override suspend fun choose(reference: String) {
            folderFailure?.let { throw it }
            folderName = reference
            status = status.copy(folder = reference)
        }

        override suspend fun list(): List<StoredBackup> {
            folderFailure?.let { throw it }
            if (folderName == null) return emptyList()
            return inFolder.keys.sortedDescending().map { StoredBackup("folder:$it", it, null) }
        }

        override suspend fun save(backup: StagedBackup) {
            folderFailure?.let { throw it }
            inFolder[backup.name] = staged.getValue(backup.name)
        }

        override suspend fun fetch(backup: StoredBackup, stagedName: String) {
            folderFailure?.let { throw it }
            staged[stagedName] = inFolder.getValue(backup.name)
        }

        override suspend fun delete(backup: StoredBackup) {
            folderFailure?.let { throw it }
            inFolder.remove(backup.name)
        }
    }

    val documents: BackupDocuments = object : BackupDocuments {
        override suspend fun export(backup: StagedBackup, document: String) {
            picked[document] = staged.getValue(backup.name)
        }

        override suspend fun import(document: String, stagedName: String) {
            staged[stagedName] = picked[document] ?: throw BackupError.NotABackup()
        }
    }

    val settings: BackupSettings = object : BackupSettings {
        override suspend fun read(): BackupStatus = status

        override suspend fun update(change: (BackupStatus) -> BackupStatus) {
            status = change(status)
        }
    }
}
```

- [ ] **Step 6: Refuse to undo a change the app can't read**

In `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/SqlCollectionStore.kt`:

Add the import `dev.edulpn.cardscanner.domain.collection.CollectionError`.

In `batch`, replace `.map(::decodeEvent)` with `.map(::decodeStored)`.

Add above `write`:

```kotlin
    /**
     * A log restored from a backup can hold events a newer version of the app wrote (spec §9). They can't be read
     * here, so the batch can't be undone here; the current-state tables don't depend on them.
     */
    private fun decodeStored(payload: String): CollectionEvent = try {
        decodeEvent(payload)
    } catch (_: IllegalArgumentException) { // unknown event type or enum value (SerializationException is one)
        throw CollectionError.InvalidOperation(NEWER_VERSION_CHANGE)
    } catch (_: IllegalStateException) {
        throw CollectionError.InvalidOperation(NEWER_VERSION_CHANGE)
    }
```

Add at the end of the class:

```kotlin
    private companion object {
        const val NEWER_VERSION_CHANGE =
            "This change was recorded by a newer version of the app, so this version can't undo it. Update the app to undo it."
    }
```

- [ ] **Step 7: Run the tests to see them pass**

Run: `./gradlew :shared:domain:jvmTest :shared:data:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `CollectionLedgerTest` 18, `SqlCollectionStoreTest` 6, `BackupNamesTest` 4, `CreateBackupTest` 10, `RestoreBackupTest` 10 and `GetBackupOverviewTest` 3.

Then run `./gradlew jvmTest --console=plain`. Expected: BUILD SUCCESSFUL. No existing test relied on the raw exception a failed load used to throw.

- [ ] **Step 8: Close the backlog entry and commit**

In `docs/hardening-backlog.md`, delete the entry that starts "**Unknown event types fail to decode.**"

```bash
git add shared/domain shared/data shared/testing docs/hardening-backlog.md
git commit -m "Add the backup domain: create, restore in two steps, and a ledger that can reload"
```

---
### Task 4: Backup files: snapshot, zip, checks and row-by-row restore

The data layer behind `BackupArchive` and `BackupSettings`: how a `.mtgbackup` is written, how every check on one is made, and how its rows replace the live ones.

**Files:**
- Modify: `shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq`
- Modify: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDriverFactory.kt`
- Modify: `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/collection/AndroidCollectionDriverFactory.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/Crc32.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/StoredZipWriter.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/BackupManifest.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt`
- Create: `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/FileBackupSettings.kt`
- Create: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/JdbcCollectionDriverFactory.kt` (test helper)
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/Crc32Test.kt`
- Test: `shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt`
- Test: `shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/backup/FileBackupSettingsTest.kt`

**Interfaces:**
- Consumes: Task 3's `BackupArchive`, `BackupSettings`, `BackupInfo`, `StagedBackup`, `StoredBackup`, `BackupStatus`, `BackupNames`, `BackupError` and `CollectionLedger.reloadAfter`; M1a's `SqlCollectionStore`, `SqlMigrationCheckpoint`, `CollectionDatabase` and its queries; `newTempDirectory()` from the data tests.
- Produces:
  - `interface CollectionDriverFactory { fun open(): SqlDriver; fun open(path: Path): SqlDriver }`. It is no longer a `fun interface`.
  - `class SqlBackupArchive(driver: SqlDriver, database: CollectionDatabase, drivers: CollectionDriverFactory, fileSystem: FileSystem, directory: Path, appVersion: String, io: CoroutineDispatcher) : BackupArchive`.
  - `class FileBackupSettings(fileSystem: FileSystem, file: Path, io: CoroutineDispatcher) : BackupSettings`.
  - `const val BACKUP_FORMAT_VERSION = 1`.
  - New queries: `countContainers`, `countCopies`, `countSlots`, `countBatches`, `allBatches`, `eventRowsOf`, `allMeta`, `insertBatchRow`, `insertEventRow`, `deleteAllContainers`, `deleteAllCopies`, `deleteAllSlots`, `deleteAllBatches`, `deleteAllEvents`, `deleteAllMeta`. The schema doesn't change, so there is no migration and `databases/1.db` stays as it is.

**Rules these encode:**
- **Format (§9).** A zip with two stored (uncompressed) entries: `manifest.json`, then `collection.db`. The manifest holds the backup format version, the schema version, the app version, the time, the counts, and the SHA-256 of `collection.db`.
- **A consistent snapshot.** `VACUUM INTO` copies the live database in one read transaction, so a write in progress is either all in or all out. It works on a collection whose rows no longer make sense, which is what "save the damaged data" needs.
- **The counts come from the snapshot,** not the live database, so they describe exactly what the file holds.
- **Checks, in order:** it opens as a zip with a manifest we understand, or it "isn't a Card Scanner backup"; its format and schema versions aren't newer than the app's; the SHA-256 of its database matches; its collection loads and keeps every invariant.
- **A failure while copying the database out** (a full disk, say) is not "not a backup": it reaches the use case as it is and is reported as "Couldn't read the backup".
- **Older schemas** are migrated in the extracted file by opening it with the schema-aware driver, before any row is read.
- **Restore** empties every table and copies the backup's rows in, inside one transaction on the live connection. The change log is copied one batch at a time. The Scryfall migration checkpoint is copied too: it describes how far the restored data had been migrated.
- **Nothing is left behind.** Extracted databases and partial files are deleted whatever happens.
- **The settings file** is written to a partial file and moved into place, so a crash never leaves half a file. A file that can't be read counts as no settings.

- [ ] **Step 1: Write the failing tests**

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/collection/JdbcCollectionDriverFactory.kt`:

```kotlin
package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import okio.Path
import java.util.Properties

/** Collection databases for JVM tests: the app's own in memory, others as real files. */
class JdbcCollectionDriverFactory : CollectionDriverFactory {
    override fun open(): SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), CollectionDatabase.Schema)

    override fun open(path: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:$path", Properties(), CollectionDatabase.Schema)
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/Crc32Test.kt`:

```kotlin
package dev.edulpn.cardscanner.data.backup

import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class Crc32Test {
    @Test
    fun matchesTheStandardCheckValue() {
        val crc = Crc32().apply { update("123456789".encodeToByteArray()) }

        assertEquals(0xCBF43926L, crc.value)
    }

    @Test
    fun feedingInPiecesGivesTheSameValueAsTheJdk() {
        val bytes = Random(7).nextBytes(100_000)
        val expected = CRC32().apply { update(bytes) }.value

        val crc = Crc32()
        crc.update(bytes, 0, 1)
        crc.update(bytes, 1, 65_535)
        crc.update(bytes, 65_536, bytes.size - 65_536)

        assertEquals(expected, crc.value)
        assertEquals(0L, Crc32().value)
    }
}
```

`shared/data/src/jvmTest/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchiveTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.catalog.newTempDirectory
import dev.edulpn.cardscanner.data.collection.JdbcCollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
import dev.edulpn.cardscanner.data.collection.SqlMigrationCheckpoint
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlBackupArchiveTest {
    private val directory = newTempDirectory() / "backup"
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), CollectionDatabase.Schema)
    private val database = CollectionDatabase(driver)
    private val store = SqlCollectionStore(database, Dispatchers.Unconfined)
    private val clock = FakeClock()
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val checkpoint = SqlMigrationCheckpoint(database, Dispatchers.Unconfined)
    private val archive = SqlBackupArchive(
        driver, database, JdbcCollectionDriverFactory(), FileSystem.SYSTEM, directory, appVersion = "0.1.0-test", io = Dispatchers.Unconfined,
    )
    private val at = Instant.parse("2026-11-30T02:15:00Z")
    private val name = BackupNames.regular(at)

    private val sol = aPrinting(1, name = "Sol Ring", oracle = 1)
    private val binder = aFolder(1, name = "Binder")
    private val deck = aDeck(1, name = "Burn", format = FormatId.MODERN, home = binder.id)
    private val deckSol = aCopy(2, printing = sol, containerId = deck.id, origin = binder.id)

    private suspend fun seed() {
        ledger.commit("Set up") {
            listOf(
                ContainerCreated(binder),
                ContainerCreated(deck),
                CopyAdded(aCopy(1, printing = sol)),
                CopyAdded(deckSol),
                SlotAdded(aSlot(1, deck.id, sol.oracleId)),
                SlotFilled(aSlot(1, deck.id, sol.oracleId).id, deckSol.id),
            )
        }
        checkpoint.setLastAppliedId("migration-7")
    }

    private fun javaFile(fileName: String = name) = File((directory / fileName).toString())

    private fun filesLeft(): List<String> = FileSystem.SYSTEM.list(directory).map { it.name }

    /** Rewrites the backup with its manifest changed by [edit], compressed the way an ordinary zip tool would. */
    private fun rewriteManifest(edit: (String) -> String) {
        val entries = ZipFile(javaFile()).use { zip ->
            zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes() }
        }
        ZipOutputStream(javaFile().outputStream()).use { out ->
            entries.forEach { (entryName, bytes) ->
                out.putNextEntry(ZipEntry(entryName))
                out.write(if (entryName == "manifest.json") edit(bytes.decodeToString()).encodeToByteArray() else bytes)
                out.closeEntry()
            }
        }
    }

    @Test
    fun aBackupIsAnOrdinaryZipOfTheDatabaseAndAManifest() = runTest {
        seed()

        val staged = archive.create(name, at)

        ZipFile(javaFile()).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("manifest.json", "collection.db"), entries.map { it.name })
            assertTrue(entries.all { it.method == ZipEntry.STORED })
            val manifest = zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
            assertTrue("\"formatVersion\": 1" in manifest, manifest)
            assertTrue("\"schemaVersion\": 1" in manifest, manifest)
            assertTrue("\"appVersion\": \"0.1.0-test\"" in manifest, manifest)
            assertTrue("\"createdAt\": \"2026-11-30T02:15:00Z\"" in manifest, manifest)
            val databaseBytes = zip.getInputStream(zip.getEntry("collection.db")).readBytes()
            assertEquals("SQLite format 3", databaseBytes.decodeToString(0, 15))
            val sha256 = MessageDigest.getInstance("SHA-256").digest(databaseBytes).joinToString("") { "%02x".format(it) }
            assertEquals(sha256, staged.info.sha256)
        }
        // ZipInputStream checks each stored entry's CRC-32 as it reads.
        ZipInputStream(javaFile().inputStream()).use { zip ->
            while (zip.nextEntry != null) zip.readBytes()
        }
        assertEquals(2, staged.info.copies)
        assertEquals(3, staged.info.containers) // Unsorted, the binder and the deck
        assertEquals(1, staged.info.slots)
        assertEquals(1, staged.info.batches)
        assertEquals(listOf(name), filesLeft())
    }

    @Test
    fun restoringBringsBackTheStateTheLogAndTheMigrationCheckpoint() = runTest {
        seed()
        val before = ledger.current()
        archive.create(name, at)
        ledger.commit("Add later") { listOf(CopyAdded(aCopy(3))) }
        ledger.commit("And more") { listOf(CopyAdded(aCopy(4))) }
        checkpoint.setLastAppliedId("migration-9")

        val staged = archive.open(name)
        ledger.reloadAfter { archive.restore(staged) }

        assertEquals(before, ledger.current())
        assertEquals(before, SqlCollectionStore(database, Dispatchers.Unconfined).load())
        assertEquals(listOf("Set up"), ledger.history().map { it.label })
        assertEquals("migration-7", checkpoint.lastAppliedId())
        assertEquals(listOf(name), filesLeft())
    }

    @Test
    fun theRestoredLogStillUndoesAndTakesNewChanges() = runTest {
        ledger.commit("Create binder") { listOf(ContainerCreated(binder)) }
        ledger.commit("Add Sol Ring") { listOf(CopyAdded(aCopy(1, printing = sol))) }
        archive.create(name, at)
        ledger.commit("Add later") { listOf(CopyAdded(aCopy(3))) }
        ledger.reloadAfter { archive.restore(archive.open(name)) }

        ledger.undo(ledger.history().first { it.label == "Add Sol Ring" }.id)
        ledger.commit("After the restore") { listOf(CopyAdded(aCopy(5))) }

        assertEquals(listOf("After the restore", "Undo: Add Sol Ring", "Add Sol Ring", "Create binder"), ledger.history().map { it.label })
        assertEquals(listOf(aCopy(5)), ledger.current().copiesIn(ContainerId.UNSORTED))
    }

    @Test
    fun aChangedByteFailsTheChecksum() = runTest {
        seed()
        archive.create(name, at)
        RandomAccessFile(javaFile(), "rw").use { file ->
            val middle = file.length() / 2 // inside collection.db, which is nearly all of the file
            file.seek(middle)
            val byte = file.read()
            file.seek(middle)
            file.write(byte xor 0xFF)
        }

        assertFailsWith<BackupError.Damaged> { archive.open(name) }
        assertEquals(listOf(name), filesLeft())
    }

    @Test
    fun aBackupCutShortInTransitIsRefused() = runTest {
        seed()
        archive.create(name, at)
        RandomAccessFile(javaFile(), "rw").use { it.setLength(it.length() - 200) } // the end of the zip is missing

        assertFailsWith<BackupError.NotABackup> { archive.open(name) }

        RandomAccessFile(javaFile(), "rw").use { it.setLength(0) }
        assertFailsWith<BackupError.NotABackup> { archive.open(name) }
    }

    @Test
    fun filesThatAreNotBackupsAreRefused() = runTest {
        FileSystem.SYSTEM.createDirectories(directory)
        javaFile("incoming-photo.mtgbackup").writeText("not a zip at all")
        ZipOutputStream(javaFile("incoming-zip.mtgbackup").outputStream()).use { out ->
            out.putNextEntry(ZipEntry("holiday.txt"))
            out.write("hello".encodeToByteArray())
            out.closeEntry()
        }
        seed()
        archive.create(name, at)
        rewriteManifest { "{\"hello\": \"world\"}" }

        assertFailsWith<BackupError.NotABackup> { archive.open("incoming-photo.mtgbackup") }
        assertFailsWith<BackupError.NotABackup> { archive.open("incoming-zip.mtgbackup") }
        assertFailsWith<BackupError.NotABackup> { archive.open(name) }
        assertFailsWith<BackupError.NotABackup> { archive.open("no-such-file.mtgbackup") }
    }

    @Test
    fun aBackupFromANewerSchemaOrFormatIsRefused() = runTest {
        seed()
        archive.create(name, at)

        rewriteManifest { it.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2") }
        assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }

        rewriteManifest { it.replace("\"schemaVersion\": 2", "\"schemaVersion\": 1").replace("\"formatVersion\": 1", "\"formatVersion\": 2") }
        assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }
    }

    @Test
    fun aCompressedZipWithExtraManifestFieldsStillOpens() = runTest {
        seed()
        val made = archive.create(name, at)

        rewriteManifest { it.replace("\"formatVersion\": 1", "\"formatVersion\": 1, \"madeOn\": \"Pixel\"") }

        assertEquals(made.info, archive.open(name).info)
    }

    @Test
    fun aDamagedCollectionCanBeBackedUpButNotRestored() = runTest {
        seed()
        val stray = aCopy(9, containerId = ContainerId("nowhere"))
        database.collectionQueries.insertCopy(
            database.collectionQueries.allCopies().executeAsList().first().copy(id = stray.id.value, container_id = "nowhere"),
        )

        val staged = archive.create(name, at) // "export the raw data": the snapshot doesn't need the rows to make sense
        assertEquals(3, staged.info.copies)

        val error = assertFailsWith<BackupError.Unreadable> { archive.open(name) }
        assertEquals("This backup can't be restored: Card copy-9 is in a container that doesn't exist.", error.message)
    }

    @Test
    fun aRestoreThatFailsLeavesTheCollectionAsItWas() = runTest {
        seed()
        val staged = archive.create(name, at)
        ledger.commit("Add later") { listOf(CopyAdded(aCopy(3))) }
        val before = ledger.current()
        javaFile().writeText("gone bad after it was checked")

        assertFailsWith<BackupError.NotABackup> { ledger.reloadAfter { archive.restore(staged) } }

        assertEquals(before, ledger.current())
        assertEquals(before, SqlCollectionStore(database, Dispatchers.Unconfined).load())
    }

    @Test
    fun onlyBeforeRestoreCopiesAreListedAsKeptNewestFirst() = runTest {
        archive.create(BackupNames.beforeRestore(at), at)
        archive.create(BackupNames.beforeRestore(Instant.parse("2026-12-01T02:15:00Z")), at)
        archive.create(BackupNames.incoming(at), at)
        archive.create(name, at)

        val kept = archive.kept()

        assertEquals(
            listOf("before-restore-20261201T021500Z.mtgbackup", "before-restore-20261130T021500Z.mtgbackup"),
            kept.map { it.name },
        )
        assertEquals(kept.map { it.name }, kept.map { it.id })
        assertEquals(javaFile(kept.first().name).length(), kept.first().sizeBytes)

        archive.discard(kept.first().name)
        archive.discard("never-existed.mtgbackup")
        assertEquals(1, archive.kept().size)
    }

    @Test
    fun withNoBackupDirectoryNothingIsKept() = runTest {
        assertEquals(emptyList(), archive.kept())
    }
}
```

`shared/data/src/commonTest/kotlin/dev/edulpn/cardscanner/data/backup/FileBackupSettingsTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class FileBackupSettingsTest {
    private val fileSystem = FakeFileSystem()
    private val file = "/data/backup/settings.json".toPath()

    private fun settings() = FileBackupSettings(fileSystem, file, Dispatchers.Unconfined)

    @Test
    fun withNoFileThereAreNoSettings() = runTest {
        assertEquals(BackupStatus(), settings().read())
    }

    @Test
    fun updatesAreSavedAndReadBackByALaterInstance() = runTest {
        val at = Instant.parse("2026-11-30T02:15:00Z")

        settings().update { it.copy(folder = "content://tree/backups") }
        settings().update { it.copy(lastBackupAt = at, lastFingerprint = "batch-9", lastError = "The folder can't be reached.") }

        assertEquals(
            BackupStatus("content://tree/backups", at, "batch-9", "The folder can't be reached."),
            settings().read(),
        )
        assertEquals(listOf(file), fileSystem.list(file.parent!!)) // no partial file left behind
    }

    @Test
    fun aFileThatCannotBeReadCountsAsNoSettings() = runTest {
        fileSystem.createDirectories(file.parent!!)
        fileSystem.write(file) { writeUtf8("{ this is not json") }
        assertEquals(BackupStatus(), settings().read())

        fileSystem.write(file) { writeUtf8("{\"lastBackupAt\": \"yesterday\"}") }
        assertEquals(BackupStatus(), settings().read())

        settings().update { it.copy(folder = "content://tree/new") }
        assertEquals("content://tree/new", settings().read().folder)
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:data:jvmTest --console=plain`
Expected: compilation fails. `open(path)` overrides nothing, and `Crc32`, `SqlBackupArchive` and `FileBackupSettings` are unresolved.

- [ ] **Step 3: Open collection databases by path**

Replace `shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/collection/CollectionDriverFactory.kt` with:

```kotlin
package dev.edulpn.cardscanner.data.collection

import app.cash.sqldelight.db.SqlDriver
import okio.Path

/** Opens collection databases, creating them or migrating them to the current schema as needed. */
interface CollectionDriverFactory {
    /** The app's own `collection.db`. */
    fun open(): SqlDriver

    /**
     * A collection database in a file of its own: a backup's, extracted to [path] (spec §9). A file with an older
     * schema is migrated in place, which is how a restore reads old backups.
     */
    fun open(path: Path): SqlDriver
}
```

Replace `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/collection/AndroidCollectionDriverFactory.kt` with:

```kotlin
package dev.edulpn.cardscanner.data.collection

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import okio.Path

class AndroidCollectionDriverFactory(private val context: Context) : CollectionDriverFactory {
    override fun open(): SqlDriver = AndroidSqliteDriver(CollectionDatabase.Schema, context, DATABASE_NAME)

    /** Android accepts an absolute path as a database name. */
    override fun open(path: Path): SqlDriver = AndroidSqliteDriver(CollectionDatabase.Schema, context, path.toString())

    private companion object {
        const val DATABASE_NAME = "collection.db"
    }
}
```

- [ ] **Step 4: Add the backup queries**

Append to `shared/data/src/commonMain/collectionSqldelight/dev/edulpn/cardscanner/data/collection/db/Collection.sq`:

```sql
-- Backup and restore (spec §9). A restore empties every table and copies the backup's rows in, in one transaction.

countContainers:
SELECT count(*) FROM container;

countCopies:
SELECT count(*) FROM card_copy;

countSlots:
SELECT count(*) FROM deck_slot;

countBatches:
SELECT count(*) FROM batch;

allBatches:
SELECT * FROM batch ORDER BY seq;

eventRowsOf:
SELECT * FROM batch_event WHERE batch_id = ? ORDER BY position;

allMeta:
SELECT * FROM collection_meta;

insertBatchRow:
INSERT INTO batch VALUES ?;

insertEventRow:
INSERT INTO batch_event VALUES ?;

deleteAllContainers:
DELETE FROM container;

deleteAllCopies:
DELETE FROM card_copy;

deleteAllSlots:
DELETE FROM deck_slot;

deleteAllBatches:
DELETE FROM batch;

deleteAllEvents:
DELETE FROM batch_event;

deleteAllMeta:
DELETE FROM collection_meta;
```

- [ ] **Step 5: Write the zip writer and the manifest**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/Crc32.kt`:

```kotlin
package dev.edulpn.cardscanner.data.backup

/** CRC-32 as zip files use it (polynomial 0xEDB88320). Okio keeps its own implementation internal. */
internal class Crc32 {
    private var crc = -1

    fun update(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size) {
        for (index in offset until offset + count) {
            crc = TABLE[(crc xor bytes[index].toInt()) and 0xFF] xor (crc ushr 8)
        }
    }

    /** The checksum of everything passed to [update] so far, as an unsigned 32-bit value. */
    val value: Long get() = crc.inv().toLong() and 0xFFFFFFFFL

    private companion object {
        val TABLE = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
            c
        }
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/StoredZipWriter.kt`:

```kotlin
package dev.edulpn.cardscanner.data.backup

import okio.BufferedSink
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.Source

/**
 * Writes a zip file whose entries are stored uncompressed. Okio reads zip files but doesn't write them, and a backup
 * needs nothing more: SQLite files are small, and a plain copy of the database inside the zip is easy to check by
 * hand. Each entry's size and CRC-32 must be known before it is written, so nothing is buffered. No zip64: entries
 * and the whole file stay under 4 GiB.
 */
internal class StoredZipWriter(private val sink: BufferedSink) {
    private class Entry(val name: ByteString, val crc: Long, val size: Long, val offset: Long)

    private val entries = mutableListOf<Entry>()
    private var offset = 0L

    /** Appends an entry of exactly [size] bytes read from [content], whose CRC-32 is [crc]. */
    fun entry(name: String, size: Long, crc: Long, content: Source) {
        val encodedName = name.encodeUtf8()
        require(size <= MAX_BYTES && offset + size <= MAX_BYTES) { "$name is too large for a backup file." }
        entries += Entry(encodedName, crc, size, offset)
        sink.writeIntLe(LOCAL_HEADER_SIGNATURE)
        writeCommonFields(encodedName, crc, size)
        sink.writeShortLe(0) // extra field length
        sink.write(encodedName)
        val written = sink.writeAll(content)
        check(written == size) { "$name changed size while it was being written." }
        offset += LOCAL_HEADER_BYTES + encodedName.size + size
    }

    /** Writes the central directory. Call once, after the last entry. */
    fun finish() {
        val directoryStart = offset
        var directoryBytes = 0L
        entries.forEach { entry ->
            sink.writeIntLe(CENTRAL_HEADER_SIGNATURE)
            sink.writeShortLe(ZIP_VERSION) // version made by
            writeCommonFields(entry.name, entry.crc, entry.size)
            sink.writeShortLe(0) // extra field length
            sink.writeShortLe(0) // comment length
            sink.writeShortLe(0) // disk number
            sink.writeShortLe(0) // internal attributes
            sink.writeIntLe(0) // external attributes
            sink.writeIntLe(entry.offset.toInt())
            sink.write(entry.name)
            directoryBytes += CENTRAL_HEADER_BYTES + entry.name.size
        }
        sink.writeIntLe(END_SIGNATURE)
        sink.writeShortLe(0) // this disk
        sink.writeShortLe(0) // disk with the directory
        sink.writeShortLe(entries.size)
        sink.writeShortLe(entries.size)
        sink.writeIntLe(directoryBytes.toInt())
        sink.writeIntLe(directoryStart.toInt())
        sink.writeShortLe(0) // comment length
        sink.flush()
    }

    /** The fields the local header and the central directory share, from "version needed" to "name length". */
    private fun writeCommonFields(name: ByteString, crc: Long, size: Long) {
        sink.writeShortLe(ZIP_VERSION) // version needed to extract
        sink.writeShortLe(UTF8_NAMES)
        sink.writeShortLe(METHOD_STORED)
        sink.writeShortLe(0) // time: midnight
        sink.writeShortLe(DOS_DATE_1980_01_01) // a fixed date, so equal contents give equal files
        sink.writeIntLe(crc.toInt())
        sink.writeIntLe(size.toInt()) // compressed size
        sink.writeIntLe(size.toInt()) // uncompressed size
        sink.writeShortLe(name.size)
    }

    private companion object {
        const val LOCAL_HEADER_SIGNATURE = 0x04034b50
        const val CENTRAL_HEADER_SIGNATURE = 0x02014b50
        const val END_SIGNATURE = 0x06054b50
        const val ZIP_VERSION = 20
        const val UTF8_NAMES = 0x0800
        const val METHOD_STORED = 0
        const val DOS_DATE_1980_01_01 = 0x21
        const val LOCAL_HEADER_BYTES = 30L
        const val CENTRAL_HEADER_BYTES = 46L
        const val MAX_BYTES = 0xFFFFFFFEL
    }
}
```

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/BackupManifest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Bump when the layout of a `.mtgbackup` file changes in a way older versions of the app can't read. */
const val BACKUP_FORMAT_VERSION = 1

internal const val MANIFEST_ENTRY = "manifest.json"
internal const val DATABASE_ENTRY = "collection.db"

/** `manifest.json` (spec §9). Field names are stable: every later version reads manifests written by this one. */
@Serializable
internal data class BackupManifestDto(
    val formatVersion: Int,
    val schemaVersion: Long,
    val appVersion: String,
    val createdAt: String,
    val counts: CountsDto,
    val sha256: String,
)

@Serializable
internal data class CountsDto(val copies: Long, val containers: Long, val slots: Long, val batches: Long)

internal val backupJson = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
}

internal fun BackupInfo.toDto() = BackupManifestDto(
    formatVersion = formatVersion,
    schemaVersion = schemaVersion,
    appVersion = appVersion,
    createdAt = createdAt.toString(),
    counts = CountsDto(copies, containers, slots, batches),
    sha256 = sha256,
)

internal fun BackupManifestDto.toDomain() = BackupInfo(
    formatVersion = formatVersion,
    schemaVersion = schemaVersion,
    appVersion = appVersion,
    createdAt = Instant.parse(createdAt),
    copies = counts.copies,
    containers = counts.containers,
    slots = counts.slots,
    batches = counts.batches,
    sha256 = sha256,
)
```

- [ ] **Step 6: Write the archive**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/SqlBackupArchive.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.FileSystem
import okio.HashingSink
import okio.HashingSource
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.openZip
import okio.use
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * `.mtgbackup` files in [directory] (spec §9): a zip holding `collection.db`, a consistent snapshot taken with
 * `VACUUM INTO`, and `manifest.json`.
 *
 * A restore never swaps database files under the open connection. It extracts the backup's database, opens it by
 * path (which migrates an older schema), and copies its rows into the live database in one transaction.
 */
class SqlBackupArchive(
    /** The live `collection.db`: [driver] for `VACUUM INTO`, [database] for the restore's writes. */
    private val driver: SqlDriver,
    private val database: CollectionDatabase,
    private val drivers: CollectionDriverFactory,
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val appVersion: String,
    private val io: CoroutineDispatcher,
) : BackupArchive {

    override suspend fun create(name: String, createdAt: Instant): StagedBackup = withContext(io) {
        fileSystem.createDirectories(directory)
        val snapshot = file("$name.db")
        val partial = file("$name.part")
        deleteDatabase(snapshot)
        try {
            // VACUUM INTO refuses to overwrite a file and can't run in a transaction. The path is ours, never user text.
            driver.execute(null, "VACUUM INTO '${snapshot.toString().replace("'", "''")}'", 0)
            val counts = openDatabase(snapshot) { it.collectionQueries.run {
                CountsDto(countCopies().executeAsOne(), countContainers().executeAsOne(), countSlots().executeAsOne(), countBatches().executeAsOne())
            } }
            // Digest only now: opening the snapshot above may have touched its header.
            val digest = digest(snapshot)
            val info = BackupInfo(
                formatVersion = BACKUP_FORMAT_VERSION,
                schemaVersion = CollectionDatabase.Schema.version,
                appVersion = appVersion,
                createdAt = createdAt,
                copies = counts.copies,
                containers = counts.containers,
                slots = counts.slots,
                batches = counts.batches,
                sha256 = digest.sha256,
            )
            val manifest = backupJson.encodeToString(BackupManifestDto.serializer(), info.toDto()).encodeToByteArray()
            fileSystem.sink(partial).buffer().use { sink ->
                val zip = StoredZipWriter(sink)
                zip.entry(MANIFEST_ENTRY, manifest.size.toLong(), Crc32().apply { update(manifest) }.value, Buffer().write(manifest))
                fileSystem.source(snapshot).use { zip.entry(DATABASE_ENTRY, digest.size, digest.crc32, it) }
                zip.finish()
            }
            fileSystem.atomicMove(partial, file(name))
            StagedBackup(name, info)
        } finally {
            deleteDatabase(snapshot)
            fileSystem.delete(partial, mustExist = false)
        }
    }

    override suspend fun open(name: String): StagedBackup = withContext(io) {
        val info = readManifest(name)
        if (info.formatVersion > BACKUP_FORMAT_VERSION || info.schemaVersion > CollectionDatabase.Schema.version) {
            throw BackupError.FromNewerVersion()
        }
        withExtractedDatabase(name, info) { backup ->
            try {
                SqlCollectionStore(backup, io).load().checkInvariants()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw BackupError.Unreadable(e.message ?: "its data is damaged.")
            }
        }
        StagedBackup(name, info)
    }

    override suspend fun restore(backup: StagedBackup) = withContext(io) {
        withExtractedDatabase(backup.name, backup.info) { source ->
            val from = source.collectionQueries
            val to = database.collectionQueries
            database.transaction {
                to.deleteAllEvents()
                to.deleteAllBatches()
                to.deleteAllSlots()
                to.deleteAllCopies()
                to.deleteAllContainers()
                to.deleteAllMeta()
                from.allContainers().executeAsList().forEach { to.insertContainer(it) }
                from.allCopies().executeAsList().forEach { to.insertCopy(it) }
                from.allSlots().executeAsList().forEach { to.insertSlot(it) }
                // One batch's events at a time, so a long change log is never all in memory.
                from.allBatches().executeAsList().forEach { batch ->
                    to.insertBatchRow(batch)
                    from.eventRowsOf(batch.id).executeAsList().forEach { to.insertEventRow(it) }
                }
                // The Scryfall migration checkpoint travels with the data it describes.
                from.allMeta().executeAsList().forEach { to.putMeta(it.meta_key, it.meta_value) }
            }
        }
    }

    override suspend fun kept(): List<StoredBackup> = withContext(io) {
        if (!fileSystem.exists(directory)) return@withContext emptyList()
        fileSystem.list(directory)
            .filter { it.name.startsWith(BackupNames.BEFORE_RESTORE_PREFIX) && it.name.endsWith(BackupNames.EXTENSION) }
            .sortedByDescending { it.name }
            .map { StoredBackup(id = it.name, name = it.name, sizeBytes = fileSystem.metadataOrNull(it)?.size) }
    }

    override suspend fun discard(name: String) {
        withContext(io) {
            fileSystem.delete(file(name), mustExist = false)
            deleteDatabase(file("$name.db"))
            fileSystem.delete(file("$name.part"), mustExist = false)
        }
    }

    private fun readManifest(name: String): BackupInfo = try {
        val text = fileSystem.openZip(file(name)).read(MANIFEST_ENTRY.toPath()) { readUtf8() }
        backupJson.decodeFromString(BackupManifestDto.serializer(), text).toDomain()
    } catch (_: IOException) { // not a zip, or no manifest in it
        throw BackupError.NotABackup()
    } catch (_: IllegalArgumentException) { // not our manifest (SerializationException is one)
        throw BackupError.NotABackup()
    }

    /**
     * Extracts the backup's database next to it, checks it against the manifest's SHA-256, and runs [block] on it.
     * Opening it migrates an older schema in the extracted file. The extracted file is always deleted.
     */
    private suspend fun <T> withExtractedDatabase(name: String, info: BackupInfo, block: suspend (CollectionDatabase) -> T): T {
        val extracted = file("$name.db")
        deleteDatabase(extracted)
        try {
            val entry = try {
                fileSystem.openZip(file(name)).source(DATABASE_ENTRY.toPath())
            } catch (_: IOException) { // not a zip any more, or no database in it
                throw BackupError.NotABackup()
            }
            // A failure while copying (a full disk, say) is not "not a backup": it goes to the caller as it is.
            val sha256 = entry.use { source ->
                val hashing = HashingSink.sha256(fileSystem.sink(extracted))
                hashing.buffer().use { it.writeAll(source) }
                hashing.hash.hex()
            }
            if (sha256 != info.sha256) throw BackupError.Damaged()
            return openDatabase(extracted) { block(it) }
        } finally {
            deleteDatabase(extracted)
        }
    }

    private inline fun <T> openDatabase(path: Path, block: (CollectionDatabase) -> T): T {
        val opened = try {
            drivers.open(path)
        } catch (e: Exception) {
            throw BackupError.Unreadable(e.message ?: "its database can't be opened.")
        }
        try {
            return block(CollectionDatabase(opened))
        } finally {
            opened.close()
        }
    }

    private class Digest(val size: Long, val crc32: Long, val sha256: String)

    /** One pass over [path] for everything the zip entry and the manifest need. */
    private fun digest(path: Path): Digest {
        val crc = Crc32()
        var size = 0L
        val hashing = HashingSource.sha256(fileSystem.source(path))
        hashing.buffer().use { source ->
            val chunk = ByteArray(CHUNK_BYTES)
            while (true) {
                val read = source.read(chunk)
                if (read == -1) break
                crc.update(chunk, 0, read)
                size += read
            }
        }
        return Digest(size, crc.value, hashing.hash.hex())
    }

    /** Deletes a database file and the `-wal`, `-shm` and `-journal` files SQLite may leave beside it. */
    private fun deleteDatabase(path: Path) {
        fileSystem.delete(path, mustExist = false)
        SIDECAR_SUFFIXES.forEach { fileSystem.delete(file(path.name + it), mustExist = false) }
    }

    /** A file directly inside [directory]. Names come from [BackupNames], never from user text. */
    private fun file(name: String): Path {
        require('/' !in name && '\\' !in name && name != "..") { "Not a file name: $name" }
        return directory / name
    }

    private companion object {
        const val CHUNK_BYTES = 64 * 1024
        val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")
    }
}
```

- [ ] **Step 7: Write the settings file**

`shared/data/src/commonMain/kotlin/dev/edulpn/cardscanner/data/backup/FileBackupSettings.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.BackupStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The backup folder setting and the last backup's outcome, in one small JSON file. It is not in `collection.db`
 * because a restore replaces everything in there, and the setting belongs to this phone, not to the collection.
 * A file that can't be read counts as no settings: the user picks the folder again.
 */
class FileBackupSettings(
    private val fileSystem: FileSystem,
    private val file: Path,
    private val io: CoroutineDispatcher,
) : BackupSettings {
    private val mutex = Mutex()

    override suspend fun read(): BackupStatus = mutex.withLock { withContext(io) { load() } }

    override suspend fun update(change: (BackupStatus) -> BackupStatus) {
        mutex.withLock { withContext(io) { save(change(load())) } }
    }

    private fun load(): BackupStatus {
        if (!fileSystem.exists(file)) return BackupStatus()
        return try {
            val dto = backupJson.decodeFromString(SettingsDto.serializer(), fileSystem.read(file) { readUtf8() })
            BackupStatus(dto.folder, dto.lastBackupAt?.let(Instant::parse), dto.lastFingerprint, dto.lastError)
        } catch (_: IllegalArgumentException) { // not our JSON, or a date that doesn't parse
            BackupStatus()
        } catch (_: IOException) {
            BackupStatus()
        }
    }

    private fun save(status: BackupStatus) {
        val dto = SettingsDto(status.folder, status.lastBackupAt?.toString(), status.lastFingerprint, status.lastError)
        file.parent?.let { fileSystem.createDirectories(it) }
        val partial = file.parent!! / (file.name + ".part")
        fileSystem.write(partial) { writeUtf8(backupJson.encodeToString(SettingsDto.serializer(), dto)) }
        fileSystem.atomicMove(partial, file)
    }

    @Serializable
    private data class SettingsDto(
        val folder: String? = null,
        val lastBackupAt: String? = null,
        val lastFingerprint: String? = null,
        val lastError: String? = null,
    )
}
```

- [ ] **Step 8: Run the tests to see them pass**

Run: `./gradlew :shared:data:jvmTest :shared:data:compileAndroidMain :shared:data:compileKotlinIosSimulatorArm64 --console=plain`
Expected: BUILD SUCCESSFUL, with `SqlBackupArchiveTest` 12, `Crc32Test` 2 and `FileBackupSettingsTest` 3. The Android and iOS compiles prove `openZip` and the hashing sinks resolve on every target.

Then run `git status --short`. Expected: `databases/1.db` is not listed. Queries don't change the schema snapshot.

- [ ] **Step 9: Commit**

```bash
git add shared/data
git commit -m "Write, check and restore .mtgbackup files"
```

---

### Task 5: The Backups screen and the recovery gate

Settings → Backups: pick the folder, back up, save a copy, and restore with a confirmation that says what the backup holds. The same panel is the way out when the collection can't be opened.

**Files:**
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt`
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/settings/SettingsScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/FilePicker.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupScreen.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupDestinations.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionHealthViewModel.kt`
- Create: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionGate.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/backup/BackupViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/backup/BackupTextTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionHealthViewModelTest.kt`
- Test: `shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/RecoveryUiTest.kt`

**Interfaces:**
- Consumes: Task 3's `GetBackupOverview`, `BackupOverview`, `BackupFolder`, `CreateBackup`, `RestoreBackup`, `StagedBackup`, `StoredBackup`, `BackupNames`, `BackupError`, `CollectionLedger.reloadAfter`, `CollectionError.Unreadable`, `FakeBackups`, `InMemoryCollectionStore.failLoad`; M1b's `ViewState`, `ScreenMessage`, `ConfirmDialog` (its confirm button is tagged `confirm`), `CenteredMessage`, `ErrorMessage`, `formatInstant`, `cardCount`, `TestHost`.
- Produces:
  - `interface FilePicker { fun pickBackupFolder(onPicked: (String?) -> Unit); fun pickBackupFile(onPicked: (String?) -> Unit); fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit) }` and `val LocalFilePicker`.
  - `data class BackupScreenState(overview: BackupOverview, working: Work? = null, pendingRestore: StagedBackup? = null, message: String? = null)` with `enum Work { BACKING_UP, READING_BACKUP, RESTORING }`.
  - `class BackupViewModel(getOverview: GetBackupOverview, folder: BackupFolder, createBackup: CreateBackup, restoreBackup: RestoreBackup, clock: Clock)` with `state: StateFlow<ViewState<BackupScreenState>>`, `newBackupName()`, `folderPicked(reference: String?)`, `backUpNow()`, `saveCopyTo(reference: String?)`, `restoreFrom(source)`, `restoreFromFile(reference: String?)`, `confirmRestore()`, `cancelRestore()`, `messageShown()`, `retry()`.
  - `@Composable BackupScreen(viewModel, onBack)`, `@Composable BackupPanel(viewModel, modifier)`, `fun NavGraphBuilder.backupDestinations(navController)`, `BackupRoute`.
  - `SettingsScreen(catalogStatus, onSyncNow, onBack, onOpenBackups: () -> Unit = {})`.
  - `data object CollectionReady`; `class CollectionHealthViewModel(ledger: CollectionLedger)` with `state: StateFlow<ViewState<CollectionReady>>` and `retry()`.
  - `@Composable CollectionGate(state, recovery: @Composable (Throwable) -> Unit, content: @Composable () -> Unit)`; `@Composable RecoveryScreen(error: Throwable, backupViewModel: BackupViewModel, onRetry: () -> Unit)`.
  - Test tags: each backup row's Restore button is tagged `restore-<file name>`.

**Rules these encode:**
- **One action at a time.** While a backup, a check or a restore runs, every button is off and a second tap does nothing.
- **A restore always asks first,** with the backup's date and what it holds, and says it replaces the whole collection.
- **Backing out of a picker changes nothing.** A null result is ignored.
- **A refused backup says why once** and is never offered for restore.
- **A failure never crashes the screen.** A `BackupError` is shown as it is; anything else is shown as "That didn't work (…). Try again."
- **The screen is never `Empty`.** It always has the folder and the actions to show, like the folder screen in M1b.
- **The collection opens before anything else.** If it can't, the recovery screen says what failed, that nothing was deleted, and offers the two ways out: restore a backup, or first save a copy of what is there.
- **The gate opens by itself** when a restore publishes a collection.

- [ ] **Step 1: Write the failing tests**

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/backup/BackupViewModelTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.backup

import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aFolder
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
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)

    private val oneCardInABinder = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(aFolder(1)), CopyAdded(aCopy(1))))
    private val older = StoredBackup("folder:collection-20261101T000000Z.mtgbackup", "collection-20261101T000000Z.mtgbackup", null)

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = BackupViewModel(
        GetBackupOverview(backups.archive, backups.folder, backups.settings),
        backups.folder,
        CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
        RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
        clock,
    )

    private fun loaded(vm: BackupViewModel): BackupScreenState = (vm.state.value as ViewState.Loaded).value

    private fun seedFolder(problem: BackupError? = null) {
        backups.inFolder[older.name] = backups.content(oneCardInABinder, Instant.parse("2026-11-01T00:00:00Z"), problem)
    }

    @Test
    fun showsTheFolderAndItsBackups() = runTest(dispatcher) {
        seedFolder()

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals("Backups", loaded(vm).overview.folderName)
        assertEquals(listOf(older.name), loaded(vm).overview.inFolder.map { it.name })
        assertNull(loaded(vm).working)
        assertNull(loaded(vm).message)
    }

    @Test
    fun pickingAFolderRemembersItAndBackingOutChangesNothing() = runTest(dispatcher) {
        backups.folderName = null
        val vm = viewModel()
        advanceUntilIdle()

        vm.folderPicked(null)
        advanceUntilIdle()
        assertNull(loaded(vm).overview.folderName)

        vm.folderPicked("content://tree/cards")
        advanceUntilIdle()
        assertEquals("content://tree/cards", loaded(vm).overview.folderName)
    }

    @Test
    fun aFolderThatCannotBeTakenShowsAMessageInsteadOfCrashing() = runTest(dispatcher) {
        backups.folderName = null
        backups.folderFailure = SecurityException("no permission for this folder")
        val vm = viewModel()
        advanceUntilIdle()

        vm.folderPicked("content://tree/cards")
        advanceUntilIdle()

        assertEquals("That didn't work (no permission for this folder). Try again.", loaded(vm).message)
        assertNull(loaded(vm).overview.folderName)
        assertNull(loaded(vm).working)
    }

    @Test
    fun backUpNowSavesToTheFolderAndSaysSoOnce() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        vm.backUpNow()
        assertEquals(BackupScreenState.Work.BACKING_UP, loaded(vm).working)
        vm.backUpNow() // a second tap while it runs does nothing
        advanceUntilIdle()

        assertEquals(listOf("collection-20261130T021500Z.mtgbackup"), loaded(vm).overview.inFolder.map { it.name })
        assertEquals(clock.now, loaded(vm).overview.lastBackupAt)
        assertEquals("Backup saved.", loaded(vm).message)
        assertNull(loaded(vm).working)

        vm.messageShown()
        assertNull(loaded(vm).message)
    }

    @Test
    fun aFailedBackupShowsWhatToDo() = runTest(dispatcher) {
        backups.folderFailure = BackupError.FolderUnavailable()
        val vm = viewModel()
        advanceUntilIdle()

        vm.backUpNow()
        advanceUntilIdle()

        assertEquals("The backup folder can't be reached. Pick it again.", loaded(vm).message)
        assertEquals("The backup folder can't be reached. Pick it again.", loaded(vm).overview.folderProblem)
    }

    @Test
    fun savingACopyWritesToThePickedFile() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("collection-20261130T021500Z.mtgbackup", vm.newBackupName())

        vm.saveCopyTo(null)
        vm.saveCopyTo("content://drive/doc-1")
        advanceUntilIdle()

        assertEquals(setOf("content://drive/doc-1"), backups.picked.keys)
        assertEquals("Copy saved.", loaded(vm).message)
    }

    @Test
    fun aRestoreAsksFirstAndThenReplacesTheCollection() = runTest(dispatcher) {
        seedFolder()
        ledger.commit("Add two") { listOf(CopyAdded(aCopy(2)), CopyAdded(aCopy(3))) }
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        val pending = assertNotNull(loaded(vm).pendingRestore)
        assertEquals(1, pending.info.copies)
        assertEquals(2, ledger.current().copies.size) // nothing replaced yet

        vm.confirmRestore()
        advanceUntilIdle()

        assertEquals(oneCardInABinder, ledger.current())
        assertNull(loaded(vm).pendingRestore)
        assertEquals("Restored the backup from 2026-11-01 00:00 UTC: 1 card.", loaded(vm).message)
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), loaded(vm).overview.onPhone.map { it.name })
    }

    @Test
    fun cancellingARestoreChangesNothingAndDropsTheCopiedFile() = runTest(dispatcher) {
        seedFolder()
        val vm = viewModel()
        advanceUntilIdle()
        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        vm.cancelRestore()
        advanceUntilIdle()

        assertNull(loaded(vm).pendingRestore)
        assertEquals(CollectionState.EMPTY, ledger.current())
        assertEquals(emptyMap(), backups.staged)
    }

    @Test
    fun aBackupThatFailsItsChecksIsNotOfferedForRestore() = runTest(dispatcher) {
        seedFolder(problem = BackupError.FromNewerVersion())
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFrom(RestoreBackup.Source.InFolder(older))
        advanceUntilIdle()

        assertNull(loaded(vm).pendingRestore)
        assertEquals("This backup was made by a newer version of Card Scanner. Update the app, then restore it.", loaded(vm).message)
    }

    @Test
    fun aPickedFileIsCheckedLikeAnyOtherBackup() = runTest(dispatcher) {
        backups.picked["content://drive/doc-1"] = backups.content(oneCardInABinder, Instant.parse("2026-11-01T00:00:00Z"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.restoreFromFile(null)
        vm.restoreFromFile("content://drive/photo")
        advanceUntilIdle()
        assertEquals("That file isn't a Card Scanner backup.", loaded(vm).message)

        vm.restoreFromFile("content://drive/doc-1")
        advanceUntilIdle()
        assertNotNull(loaded(vm).pendingRestore)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/backup/BackupTextTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupTextTest {
    private fun backup(copies: Long, containers: Long) = StagedBackup(
        "incoming-x.mtgbackup",
        BackupInfo(1, 1, "0.1.0", Instant.parse("2026-11-01T09:30:00Z"), copies, containers, slots = 0, batches = 0, sha256 = "x"),
    )

    @Test
    fun theRestoreQuestionSaysWhenTheBackupWasMadeAndWhatItHolds() {
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 312 cards in 4 folders and decks. It replaces your whole collection.",
            restoreQuestion(backup(copies = 312, containers = 5)),
        )
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 1 card in 1 folder or deck. It replaces your whole collection.",
            restoreQuestion(backup(copies = 1, containers = 2)),
        )
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 0 cards in 0 folders and decks. It replaces your whole collection.",
            restoreQuestion(backup(copies = 0, containers = 1)),
        )
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionHealthViewModelTest.kt`:

```kotlin
@file:OptIn(ExperimentalCoroutinesApi::class)

package dev.edulpn.cardscanner.features.recovery

import dev.edulpn.cardscanner.domain.collection.CollectionError
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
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
import kotlin.test.assertIs

class CollectionHealthViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = InMemoryCollectionStore()
    private val ledger = CollectionLedger(store, FakeClock(), SequentialIds("batch"))

    @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun aCollectionThatOpensIsReady() = runTest(dispatcher) {
        val vm = CollectionHealthViewModel(ledger)
        assertEquals(ViewState.Loading, vm.state.value)

        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsAnErrorUntilARestorePublishesOne() = runTest(dispatcher) {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        val vm = CollectionHealthViewModel(ledger)
        advanceUntilIdle()

        val error = assertIs<ViewState.Error>(vm.state.value).error
        assertIs<CollectionError.Unreadable>(error)
        assertEquals("The collection couldn't be opened: Unknown container kind: BOX", error.message)

        ledger.reloadAfter { store.replaceWith(CollectionState.EMPTY) }
        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }

    @Test
    fun tryAgainOpensTheCollectionOnceItCanBeRead() = runTest(dispatcher) {
        store.failLoad = IllegalStateException("disk error")
        val vm = CollectionHealthViewModel(ledger)
        advanceUntilIdle()

        vm.retry()
        advanceUntilIdle()
        assertIs<ViewState.Error>(vm.state.value)

        store.failLoad = null
        vm.retry()
        advanceUntilIdle()

        assertEquals(ViewState.Loaded(CollectionReady), vm.state.value)
    }
}
```

`shared/features/src/jvmTest/kotlin/dev/edulpn/cardscanner/features/ui/RecoveryUiTest.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.backup.BackupViewModel
import dev.edulpn.cardscanner.features.backup.FilePicker
import dev.edulpn.cardscanner.features.backup.LocalFilePicker
import dev.edulpn.cardscanner.features.recovery.CollectionGate
import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
import dev.edulpn.cardscanner.features.recovery.RecoveryScreen
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class RecoveryUiTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val oneCard = CollectionState.EMPTY.applyAll(listOf(CopyAdded(aCopy(1))))
    private val backupName = "collection-20261101T000000Z.mtgbackup"

    private val noPicker = object : FilePicker {
        override fun pickBackupFolder(onPicked: (String?) -> Unit) = onPicked(null)
        override fun pickBackupFile(onPicked: (String?) -> Unit) = onPicked(null)
        override fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit) = onPicked(null)
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsRecoveredByRestoringABackup() = runComposeUiTest {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        backups.inFolder[backupName] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"))
        val health = CollectionHealthViewModel(ledger)
        val backup = BackupViewModel(
            GetBackupOverview(backups.archive, backups.folder, backups.settings),
            backups.folder,
            CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
            RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
            clock,
        )
        setContent {
            TestHost {
                CompositionLocalProvider(LocalFilePicker provides noPicker) {
                    val state by health.state.collectAsStateWithLifecycle()
                    CollectionGate(
                        state = state,
                        recovery = { error -> RecoveryScreen(error, backup, onRetry = health::retry) },
                    ) { Text("The collection home") }
                }
            }
        }

        waitUntilExactlyOneExists(hasText("The collection couldn't be opened: Unknown container kind: BOX"))
        onNodeWithText("The collection home").assertDoesNotExist()
        waitUntilExactlyOneExists(hasTestTag("restore-$backupName"))
        onNodeWithTag("restore-$backupName").performScrollTo().performClick()
        waitUntilExactlyOneExists(hasText("Restore this backup?"))
        onNodeWithTag("confirm").performClick()

        waitUntilExactlyOneExists(hasText("The collection home"), timeoutMillis = 5_000)
        assertEquals(oneCard, ledger.state.value)
        // The damaged collection was kept on the phone before it was replaced.
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), backups.staged.keys.toList())
    }
}
```

- [ ] **Step 2: Run the tests to see them fail**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: compilation fails with unresolved references to `BackupViewModel`, `BackupScreenState`, `restoreQuestion`, `FilePicker`, `LocalFilePicker`, `CollectionHealthViewModel`, `CollectionReady`, `CollectionGate` and `RecoveryScreen`.

- [ ] **Step 3: Write the file picker interface and the ViewModel**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/FilePicker.kt`:

```kotlin
package dev.edulpn.cardscanner.features.backup

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The platform's document pickers (spec §4.1). The host app provides one to `App`. Each result is the platform's own
 * reference to what was picked (a content URI on Android), or null when the user backed out.
 */
interface FilePicker {
    /** Asks for the folder backups go to. */
    fun pickBackupFolder(onPicked: (String?) -> Unit)

    /** Asks for an existing backup file to restore. */
    fun pickBackupFile(onPicked: (String?) -> Unit)

    /** Asks where to save a new backup file, offering [suggestedName]. */
    fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit)
}

val LocalFilePicker = staticCompositionLocalOf<FilePicker> {
    error("No file picker: show screens inside the app shell, which provides one.")
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupViewModel.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupOverview
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.formatInstant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class BackupScreenState(
    val overview: BackupOverview,
    /** What is running now; every action is off until it ends. */
    val working: Work? = null,
    /** A backup that passed its checks and waits for the user to confirm the restore. */
    val pendingRestore: StagedBackup? = null,
    val message: String? = null,
) {
    enum class Work { BACKING_UP, READING_BACKUP, RESTORING }
}

/** Settings → Backups (spec §9), and the same actions on the recovery screen. */
class BackupViewModel(
    private val getOverview: GetBackupOverview,
    private val folder: BackupFolder,
    private val createBackup: CreateBackup,
    private val restoreBackup: RestoreBackup,
    private val clock: Clock,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<BackupScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<BackupScreenState>> = _state.asStateFlow()

    private var working: BackupScreenState.Work? = null
    private var pendingRestore: StagedBackup? = null
    private var message: String? = null

    init {
        viewModelScope.launch { reload() }
    }

    /** The name offered for "Save a copy to…". */
    fun newBackupName(): String = BackupNames.regular(clock.now())

    fun folderPicked(reference: String?) {
        if (reference == null) return
        run(BackupScreenState.Work.READING_BACKUP) {
            folder.choose(reference)
            null
        }
    }

    fun backUpNow() = run(BackupScreenState.Work.BACKING_UP) {
        createBackup.toFolder(CreateBackup.Trigger.MANUAL)
        "Backup saved."
    }

    fun saveCopyTo(reference: String?) {
        if (reference == null) return
        run(BackupScreenState.Work.BACKING_UP) {
            createBackup.toDocument(reference)
            "Copy saved."
        }
    }

    /** Reads and checks the backup. When it passes, the screen asks the user to confirm. */
    fun restoreFrom(source: RestoreBackup.Source) = run(BackupScreenState.Work.READING_BACKUP) {
        pendingRestore = restoreBackup.prepare(source)
        null
    }

    fun restoreFromFile(reference: String?) {
        if (reference != null) restoreFrom(RestoreBackup.Source.Document(reference))
    }

    fun confirmRestore() {
        val backup = pendingRestore ?: return
        run(BackupScreenState.Work.RESTORING) {
            pendingRestore = null
            val info = restoreBackup.restore(backup)
            "Restored the backup from ${formatInstant(info.createdAt)}: ${cardCount(info.copies.toInt())}."
        }
    }

    fun cancelRestore() {
        val backup = pendingRestore ?: return
        pendingRestore = null
        publish()
        viewModelScope.launch { restoreBackup.cancel(backup) }
    }

    fun messageShown() {
        message = null
        publish()
    }

    fun retry() {
        viewModelScope.launch { reload() }
    }

    /** One action at a time. [action] returns the message to show, if any; a failure becomes the message. */
    private fun run(work: BackupScreenState.Work, action: suspend () -> String?) {
        if (working != null) return
        working = work
        publish()
        viewModelScope.launch {
            try {
                action()?.let { message = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupError) {
                message = e.message
            } catch (e: Exception) { // a platform failure no use case wrapped: say so, never crash the screen
                message = "That didn't work (${e.message ?: "unknown error"}). Try again."
            } finally {
                working = null
            }
            reload()
        }
    }

    private suspend fun reload() {
        _state.value = try {
            ViewState.Loaded(BackupScreenState(getOverview(), working, pendingRestore, message))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }

    /** Shows the in-memory flags on the overview already loaded. */
    private fun publish() {
        val current = _state.value
        if (current is ViewState.Loaded) {
            _state.value = ViewState.Loaded(current.value.copy(working = working, pendingRestore = pendingRestore, message = message))
        }
    }
}
```

- [ ] **Step 4: Write the screen, its route and the Settings row**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupScreen.kt`:

```kotlin
@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.formatInstant
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(viewModel: BackupViewModel, onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backups") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            BackupPanel(viewModel, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
}

/** Everything about backups in one column: the folder, backing up, and restoring. The recovery screen shows it too. */
@Composable
fun BackupPanel(viewModel: BackupViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = LocalFilePicker.current
    ScreenMessage((state as? ViewState.Loaded)?.value?.message, viewModel::messageShown)
    when (val current = state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Loading…", showProgress = true)
        is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
        is ViewState.Loaded -> {
            val screen = current.value
            val overview = screen.overview
            val idle = screen.working == null
            Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                screen.working?.let { work ->
                    Text(workText(work), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    "If Android backup is on for this phone, your collection is part of it. " +
                        "The backups here are extra copies that you keep yourself.",
                    style = MaterialTheme.typography.bodyMedium,
                )

                Text("Backup folder", style = MaterialTheme.typography.titleMedium)
                Text(
                    overview.folderName?.let { "Backups go to $it: one each day the collection changed, keeping the newest 10." }
                        ?: "No folder picked. Pick one and Card Scanner saves a backup there each day the collection changed, " +
                        "keeping the newest 10.",
                )
                overview.lastBackupAt?.let { Text("Last backup: ${formatInstant(it)}", style = MaterialTheme.typography.bodySmall) }
                (overview.folderProblem ?: overview.lastError?.let { "The last backup failed. $it" })?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { picker.pickBackupFolder(viewModel::folderPicked) }, enabled = idle) {
                    Text(if (overview.folderName == null) "Choose folder" else "Change folder")
                }
                if (overview.folderName != null) {
                    Button(onClick = viewModel::backUpNow, enabled = idle) { Text("Back up now") }
                }
                OutlinedButton(
                    onClick = { picker.createBackupFile(viewModel.newBackupName(), viewModel::saveCopyTo) },
                    enabled = idle,
                ) { Text("Save a copy to…") }

                HorizontalDivider()
                Text("Restore", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Restoring replaces your whole collection with the backup. " +
                        "The collection as it is now is kept on this phone first, so you can go back.",
                )
                OutlinedButton(onClick = { picker.pickBackupFile(viewModel::restoreFromFile) }, enabled = idle) {
                    Text("Restore from a file…")
                }
                if (overview.inFolder.isNotEmpty()) {
                    Text("In the backup folder", style = MaterialTheme.typography.titleSmall)
                    overview.inFolder.forEach { backup ->
                        BackupRow(backup, idle) { viewModel.restoreFrom(RestoreBackup.Source.InFolder(backup)) }
                    }
                }
                if (overview.onPhone.isNotEmpty()) {
                    Text("Kept before a restore", style = MaterialTheme.typography.titleSmall)
                    overview.onPhone.forEach { backup ->
                        BackupRow(backup, idle) { viewModel.restoreFrom(RestoreBackup.Source.OnPhone(backup)) }
                    }
                }
            }
            screen.pendingRestore?.let { backup ->
                ConfirmDialog(
                    title = "Restore this backup?",
                    text = restoreQuestion(backup),
                    confirmLabel = "Restore",
                    onConfirm = viewModel::confirmRestore,
                    onDismiss = viewModel::cancelRestore,
                )
            }
        }
    }
}

@Composable
private fun BackupRow(backup: StoredBackup, enabled: Boolean, onRestore: () -> Unit) {
    ListItem(
        headlineContent = { Text(backup.createdAt?.let(::formatInstant) ?: backup.name) },
        trailingContent = {
            TextButton(onClick = onRestore, enabled = enabled, modifier = Modifier.testTag("restore-${backup.name}")) { Text("Restore") }
        },
    )
}

internal fun workText(work: BackupScreenState.Work): String = when (work) {
    BackupScreenState.Work.BACKING_UP -> "Backing up…"
    BackupScreenState.Work.READING_BACKUP -> "Checking…"
    BackupScreenState.Work.RESTORING -> "Restoring…"
}

/** What the confirmation says, so the user can tell which backup this is before it replaces anything. */
internal fun restoreQuestion(backup: StagedBackup): String {
    val info = backup.info
    val places = info.containers - 1 // every collection has Unsorted
    val placesText = if (places == 1L) "1 folder or deck" else "$places folders and decks"
    return "It was made on ${formatInstant(info.createdAt)} and holds ${cardCount(info.copies.toInt())} in $placesText. " +
        "It replaces your whole collection."
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/backup/BackupDestinations.kt`:

```kotlin
package dev.edulpn.cardscanner.features.backup

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import dev.edulpn.cardscanner.features.BackupRoute
import org.koin.compose.viewmodel.koinViewModel

fun NavGraphBuilder.backupDestinations(navController: NavController) {
    composable<BackupRoute> {
        BackupScreen(viewModel = koinViewModel(), onBack = { navController.popBackStack() })
    }
}
```

Append to `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/Routes.kt`:

```kotlin
/** Settings → Backups: the backup folder, backing up and restoring (spec §9). */
@Serializable
data object BackupRoute
```

In `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/settings/SettingsScreen.kt`, replace the function's signature with:

```kotlin
fun SettingsScreen(catalogStatus: CatalogStatus, onSyncNow: () -> Unit, onBack: () -> Unit, onOpenBackups: () -> Unit = {}) {
```

and add after the first `HorizontalDivider()`, above `Text("About", …)`:

```kotlin
            Text("Backups", style = MaterialTheme.typography.titleMedium)
            Text("Save copies of your collection, or restore one.")
            Button(onClick = onOpenBackups) { Text("Backups") }
            HorizontalDivider()
```

- [ ] **Step 5: Write the recovery gate**

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionHealthViewModel.kt`:

```kotlin
package dev.edulpn.cardscanner.features.recovery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.features.ui.ViewState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The collection opened. */
data object CollectionReady

/**
 * Opens the collection once at startup. When it can't be opened (a row that doesn't load, or a broken rule of the
 * model), the state is an error and the app shows the recovery screen instead of its screens. A restore publishes a
 * collection, which makes the state ready again.
 */
class CollectionHealthViewModel(private val ledger: CollectionLedger) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<CollectionReady>>(ViewState.Loading)
    val state: StateFlow<ViewState<CollectionReady>> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ledger.state.filterNotNull().first()
            _state.value = ViewState.Loaded(CollectionReady)
        }
        open()
    }

    fun retry() {
        if (_state.value !is ViewState.Error) return
        _state.value = ViewState.Loading
        open()
    }

    private fun open() {
        viewModelScope.launch {
            try {
                ledger.current()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ledger.state.value == null) _state.value = ViewState.Error(e)
            }
        }
    }
}
```

`shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/recovery/CollectionGate.kt`:

```kotlin
package dev.edulpn.cardscanner.features.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.features.backup.BackupPanel
import dev.edulpn.cardscanner.features.backup.BackupViewModel
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ViewState

/** Shows [content] once the collection has opened, and [recovery] when it can't be. */
@Composable
fun CollectionGate(
    state: ViewState<CollectionReady>,
    recovery: @Composable (Throwable) -> Unit,
    content: @Composable () -> Unit,
) {
    when (state) {
        ViewState.Loading, ViewState.Empty -> CenteredMessage("Opening your collection…", showProgress = true)
        is ViewState.Error -> recovery(state.error)
        is ViewState.Loaded -> content()
    }
}

/**
 * What the user sees when the collection can't be opened: what went wrong, and the two ways out. Restoring a backup
 * replaces the damaged data; "Save a copy to…" keeps the damaged data as it is, for a later repair.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryScreen(error: Throwable, backupViewModel: BackupViewModel, onRetry: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Your collection needs a repair") }) }) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(error.message ?: "The collection couldn't be opened.", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Nothing has been deleted. Restore a backup to replace the collection. " +
                    "To keep what is there now, use \"Save a copy to…\" first: the copy holds the data exactly as it is.",
            )
            OutlinedButton(onClick = onRetry) { Text("Try again") }
            HorizontalDivider()
            BackupPanel(backupViewModel)
        }
    }
}
```

- [ ] **Step 6: Run the tests to see them pass**

Run: `./gradlew :shared:features:jvmTest --console=plain`
Expected: BUILD SUCCESSFUL, with `BackupViewModelTest` 10, `BackupTextTest` 1, `CollectionHealthViewModelTest` 3 and `RecoveryUiTest` 1.

If `RecoveryUiTest` fails for a harness reason rather than app behaviour, make the smallest change to the harness and record it as a deviation, as in M1b's UI tests. Never weaken the assertions on the collection.

- [ ] **Step 7: Commit**

```bash
git add shared/features
git commit -m "Add the Backups screen and a recovery screen for a collection that can't be opened"
```

---

### Task 6: Android: the backup folder, scheduled work, Android's own backup, and Koin

The Android half: documents through the Storage Access Framework, two WorkManager workers that Koin builds, the manifest changes for both kinds of backup, and every Koin definition the backup and sync code needs. After this task the daily backup and the background sync run; the screens arrive in Task 7.

**Files:**
- Modify: `gradle/libs.versions.toml`
- Modify: `shared/app/build.gradle.kts`
- Modify: `androidApp/build.gradle.kts`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Modify: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt`
- Modify: `androidApp/src/main/AndroidManifest.xml`
- Modify: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt`
- Modify: `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`
- Modify: `docs/hardening-backlog.md` (trim one entry)
- Create: `shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/backup/AndroidBackupFolder.kt`
- Create: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/work/Workers.kt`
- Create: `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/work/BackgroundWork.kt`
- Create: `androidApp/src/main/res/xml/data_extraction_rules.xml`
- Create: `androidApp/src/main/res/xml/backup_rules.xml`

**Interfaces:**
- Consumes: Task 2's `SyncCardData.inBackground()`; Task 3's `CreateBackup`, `RestoreBackup`, `GetBackupOverview`, `BackupArchive`, `BackupFolder`, `BackupDocuments`, `BackupSettings`, `BackupError`, `BackupNames`, `StagedBackup`, `StoredBackup`; Task 4's `SqlBackupArchive`, `FileBackupSettings`, `CollectionDriverFactory.open(path)`.
- Produces:
  - `class AndroidBackupFolder(context: Context, settings: BackupSettings, fileSystem: FileSystem, directory: Path, io: CoroutineDispatcher) : BackupFolder, BackupDocuments`. References are content URIs as strings.
  - `class CardDataSyncWorker(context, parameters, sync: SyncCardData)` and `class DailyBackupWorker(context, parameters, createBackup: CreateBackup)`, both `CoroutineWorker`s.
  - `object BackgroundWork` with `schedule(context: Context)`, `CARD_DATA_SYNC` and `DAILY_BACKUP`; `fun KoinApplication.startBackgroundWork()`.
  - `Qualifiers.BackupDirectory` and `Qualifiers.CollectionDriver`.
  - Koin: `SqlDriver` (named `CollectionDriver`), `BackupArchive`, `BackupSettings`, `CreateBackup`, `RestoreBackup`, `GetBackupOverview`, and from the Android module `BackupFolder`, `BackupDocuments`, the backup directory and both workers.
  - Library aliases `libs.androidx.work.runtime` and `libs.koin.androidx.workmanager`.

**Rules these encode:**
- **The picked folder is still the picked folder when it can't be reached.** `name()` keeps answering; listing or saving fails with `BackupError.FolderUnavailable`, which the use cases record and show.
- **Files cross the document boundary whole.** SQLite and the zip reader need real files, so documents are copied to and from the app's backup directory; nothing is parsed from a stream.
- **A document is written in truncating mode (`"wt"`).** Plain `"w"` keeps the old bytes past the new end when the user saves over a larger file, and a zip is read from its end.
- **A half-written file is deleted from the folder.** It has a backup's name, so it would be listed and counted among the newest 10.
- **Workers hold no rules.** Each calls one use case and maps the result: success, or retry up to three attempts and then wait for the next period.
- **Koin builds the workers** (`workerOf`), so WorkManager's own startup entry is removed from the manifest and `startBackgroundWork()` starts it with Koin's factory.
- **Scheduling again changes nothing that is running.** `ExistingPeriodicWorkPolicy.UPDATE` keeps each job's place in its period.
- **Android's backup carries `collection.db` and nothing else** (see **Decisions**). `-wal` and `-journal` go along so SQLite can finish or undo a write that was cut off. The same rule is written twice: `data_extraction_rules.xml` for Android 12 and later, `backup_rules.xml` for Android 11.
- **The backup directory is outside Android's backup.** It holds the folder setting, whose permission doesn't move to another phone.

- [ ] **Step 1: Add the libraries**

In `gradle/libs.versions.toml`, add to `[versions]`, after `androidx-activity`:

```toml
androidx-work = "2.12.0"
```

Add to `[libraries]`, after `koin-android`:

```toml
koin-androidx-workmanager = { module = "io.insert-koin:koin-androidx-workmanager", version.ref = "koin" }
```

and after `androidx-activity-compose`:

```toml
androidx-work-runtime = { module = "androidx.work:work-runtime", version.ref = "androidx-work" }
```

In `shared/app/build.gradle.kts`, add to `androidMain.dependencies`, after `implementation(libs.koin.android)`:

```kotlin
            implementation(libs.koin.androidx.workmanager)
            implementation(libs.androidx.work.runtime)
```

In `androidApp/build.gradle.kts`, add to `dependencies`, after `implementation(libs.koin.android)`:

```kotlin
    // The manifest switches off WorkManager's own startup entry, which lint checks against this module's classpath.
    implementation(libs.androidx.work.runtime)
```

`koin-androidx-workmanager` 4.2.2 asks for `work-runtime-ktx` 2.11.1; the explicit `work-runtime` 2.12.0 raises both to 2.12.0.

- [ ] **Step 2: Write the folder and document access**

`shared/data/src/androidMain/kotlin/dev/edulpn/cardscanner/data/backup/AndroidBackupFolder.kt`:

```kotlin
package dev.edulpn.cardscanner.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.domain.backup.StoredBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.sink
import okio.source
import okio.use
import java.io.IOException

/**
 * The backup folder and single backup documents through the Storage Access Framework (spec §4.1, §9). The folder is
 * a tree URI the user picked once; the app keeps a persisted permission to it. Files move between documents and
 * [directory], the app's own backup directory, because SQLite and the zip reader need real files.
 *
 * Google Drive offers single documents but not folders to this API, so Drive works with "Save a copy to…" and
 * "Restore from a file…", not as the backup folder.
 */
class AndroidBackupFolder(
    private val context: Context,
    private val settings: BackupSettings,
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val io: CoroutineDispatcher,
) : BackupFolder, BackupDocuments {
    private val resolver get() = context.contentResolver

    override suspend fun name(): String? = withContext(io) {
        val tree = tree() ?: return@withContext null
        // A folder that can't be reached right now is still the picked folder: it keeps a name, and using it fails.
        runCatching { displayName(folderDocument(tree)) }.getOrNull() ?: tree.lastPathSegment ?: tree.toString()
    }

    override suspend fun choose(reference: String) {
        inFolder { previous ->
            val picked = Uri.parse(reference)
            resolver.takePersistableUriPermission(picked, PERMISSIONS)
            settings.update { it.copy(folder = reference, lastError = null) }
            if (previous != null && previous != picked) {
                runCatching { resolver.releasePersistableUriPermission(previous, PERMISSIONS) }
            }
        }
    }

    override suspend fun list(): List<StoredBackup> = inFolder { tree ->
        if (tree == null) return@inFolder emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = mutableListOf<StoredBackup>()
        resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE), null, null, null)
            ?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (!name.endsWith(BackupNames.EXTENSION)) continue
                    val document = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    found += StoredBackup(document.toString(), name, if (cursor.isNull(2)) null else cursor.getLong(2))
                }
            }
            ?: throw IOException("The folder gave no listing.")
        found.sortedByDescending { it.name }
    }

    override suspend fun save(backup: StagedBackup) {
        inFolder { tree ->
            tree ?: throw BackupError.NoFolder()
            val created = DocumentsContract.createDocument(resolver, folderDocument(tree), MIME_TYPE, backup.name)
                ?: throw IOException("The folder refused a new file.")
            try {
                copyOut(backup.name, created)
            } catch (e: Exception) {
                // A half-written file has a backup's name: it would be listed, and counted among the newest 10.
                runCatching { DocumentsContract.deleteDocument(resolver, created) }
                throw e
            }
        }
    }

    override suspend fun fetch(backup: StoredBackup, stagedName: String) {
        inFolder { copyIn(Uri.parse(backup.id), stagedName) }
    }

    override suspend fun delete(backup: StoredBackup) {
        inFolder { DocumentsContract.deleteDocument(resolver, Uri.parse(backup.id)) }
    }

    override suspend fun export(backup: StagedBackup, document: String) {
        withContext(io) { copyOut(backup.name, Uri.parse(document)) }
    }

    override suspend fun import(document: String, stagedName: String) {
        withContext(io) { copyIn(Uri.parse(document), stagedName) }
    }

    private suspend fun tree(): Uri? = settings.read().folder?.let(Uri::parse)

    private fun folderDocument(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun displayName(document: Uri): String? =
        resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun copyOut(stagedName: String, document: Uri) {
        // "wt" truncates. Plain "w" keeps the old bytes past the new end when the user picked an existing, larger
        // file to overwrite, and a zip is read from its end.
        val output = resolver.openOutputStream(document, "wt") ?: throw IOException("The file can't be written.")
        output.sink().buffer().use { sink -> fileSystem.source(directory / stagedName).use { sink.writeAll(it) } }
    }

    private fun copyIn(document: Uri, stagedName: String) {
        val input = resolver.openInputStream(document) ?: throw IOException("The file can't be read.")
        fileSystem.createDirectories(directory)
        input.source().use { source -> fileSystem.sink(directory / stagedName).buffer().use { it.writeAll(source) } }
    }

    /**
     * Runs a folder operation off the main thread. Document providers fail in their own ways (a revoked permission, a
     * removed SD card, a file deleted behind our back), so every failure here means the folder can't be used now.
     */
    private suspend fun <T> inFolder(block: suspend (Uri?) -> T): T = withContext(io) {
        try {
            block(tree())
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupError) {
            throw e
        } catch (e: Exception) {
            throw BackupError.FolderUnavailable(e)
        }
    }

    private companion object {
        const val MIME_TYPE = "application/octet-stream"
        const val PERMISSIONS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
```

- [ ] **Step 3: Write the workers and their schedule**

`shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/work/Workers.kt`:

```kotlin
package dev.edulpn.cardscanner.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.sync.SyncCardData

/** A failed run is retried with WorkManager's backoff this many times; after that it waits for the next period. */
private const val MAX_ATTEMPTS = 3

/** Refreshes the catalog and applies Scryfall's card migrations in the background (spec §7.3). */
class CardDataSyncWorker(
    context: Context,
    parameters: WorkerParameters,
    private val sync: SyncCardData,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (sync.inBackground() || runAttemptCount + 1 >= MAX_ATTEMPTS) Result.success() else Result.retry()
}

/** The daily backup into the picked folder (spec §9). With no folder picked it does nothing. */
class DailyBackupWorker(
    context: Context,
    parameters: WorkerParameters,
    private val createBackup: CreateBackup,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        createBackup.toFolder(CreateBackup.Trigger.DAILY)
        Result.success()
    } catch (_: BackupError) {
        // The failure is already recorded for the Backups screen.
        if (runAttemptCount + 1 >= MAX_ATTEMPTS) Result.failure() else Result.retry()
    }
}
```

`shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/work/BackgroundWork.kt`:

```kotlin
package dev.edulpn.cardscanner.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.KoinApplication
import java.util.concurrent.TimeUnit

/** The app's two scheduled jobs. Scheduling again keeps each job's place in its period and updates its settings. */
object BackgroundWork {
    const val CARD_DATA_SYNC = "card-data-sync"
    const val DAILY_BACKUP = "daily-backup"

    /** Scryfall's bulk data changes about once a day and the freshness manifest every 6 hours (spec §7.4). */
    private const val SYNC_HOURS = 12L
    private const val BACKUP_HOURS = 24L

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        // Spec §7.3: an unmetered network, and charging or a good battery level.
        val sync = PeriodicWorkRequestBuilder<CardDataSyncWorker>(SYNC_HOURS, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
            )
            // Not at install time: the first catalog download belongs to the app's first launch.
            .setInitialDelay(SYNC_HOURS, TimeUnit.HOURS)
            .build()
        manager.enqueueUniquePeriodicWork(CARD_DATA_SYNC, ExistingPeriodicWorkPolicy.UPDATE, sync)

        val backup = PeriodicWorkRequestBuilder<DailyBackupWorker>(BACKUP_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        manager.enqueueUniquePeriodicWork(DAILY_BACKUP, ExistingPeriodicWorkPolicy.UPDATE, backup)
    }
}

/**
 * Hands worker creation to Koin and schedules the jobs. Call inside `startKoin`, after `androidContext` and `modules`.
 * The app's manifest must remove WorkManager's default initializer, or WorkManager starts without Koin's factory.
 */
fun KoinApplication.startBackgroundWork() {
    workManagerFactory()
    BackgroundWork.schedule(koin.get<Context>())
}
```

- [ ] **Step 4: Register everything with Koin**

In `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`:

Add the imports:

```kotlin
import app.cash.sqldelight.db.SqlDriver
import dev.edulpn.cardscanner.data.backup.FileBackupSettings
import dev.edulpn.cardscanner.data.backup.SqlBackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupArchive
import dev.edulpn.cardscanner.domain.backup.BackupSettings
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import okio.Path
```

Add to `object Qualifiers`, after `CatalogDirectory`:

```kotlin
    /** The app's own backup directory: staged `.mtgbackup` files, before-restore copies and the backup settings. */
    val BackupDirectory = named("backupDirectory")

    /** The one open connection to `collection.db`. */
    val CollectionDriver = named("collectionDriver")
```

Replace the last line of the comment above `appModules` (the one that ends "and `NetworkStatus`.") with:

```kotlin
 * [Qualifiers.CatalogDirectory] and [Qualifiers.BackupDirectory], `CatalogDriverFactory`, `CollectionDriverFactory`,
 * `NetworkStatus`, `BackupFolder` and `BackupDocuments`.
```

Add to the end of `domainModule`:

```kotlin
    factoryOf(::CreateBackup)
    factoryOf(::RestoreBackup)
    factoryOf(::GetBackupOverview)
```

In `dataModule`, replace `single { CollectionDatabase(get<CollectionDriverFactory>().open()) }` with:

```kotlin
    single<SqlDriver>(Qualifiers.CollectionDriver) { get<CollectionDriverFactory>().open() }
    single { CollectionDatabase(get<SqlDriver>(Qualifiers.CollectionDriver)) }
```

and add to the end of `dataModule`:

```kotlin
    single<BackupArchive> {
        SqlBackupArchive(
            driver = get(Qualifiers.CollectionDriver),
            database = get(),
            drivers = get(),
            fileSystem = get(),
            directory = get(Qualifiers.BackupDirectory),
            appVersion = config.appVersion,
            io = get(Qualifiers.Io),
        )
    }
    single<BackupSettings> {
        FileBackupSettings(fileSystem = get(), file = get<Path>(Qualifiers.BackupDirectory) / "settings.json", io = get(Qualifiers.Io))
    }
```

Replace `shared/app/src/androidMain/kotlin/dev/edulpn/cardscanner/app/AndroidPlatformModule.kt` with:

```kotlin
package dev.edulpn.cardscanner.app

import dev.edulpn.cardscanner.app.work.CardDataSyncWorker
import dev.edulpn.cardscanner.app.work.DailyBackupWorker
import dev.edulpn.cardscanner.data.AndroidNetworkStatus
import dev.edulpn.cardscanner.data.backup.AndroidBackupFolder
import dev.edulpn.cardscanner.data.catalog.AndroidCatalogDriverFactory
import dev.edulpn.cardscanner.data.catalog.CatalogDriverFactory
import dev.edulpn.cardscanner.data.collection.AndroidCollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.CollectionDriverFactory
import dev.edulpn.cardscanner.domain.backup.BackupDocuments
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.catalog.NetworkStatus
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.workmanager.dsl.workerOf
import org.koin.dsl.binds
import org.koin.dsl.module

val androidPlatformModule = module {
    single<HttpClientEngine> { OkHttp.create() }
    single<FileSystem> { FileSystem.SYSTEM }
    // noBackupFilesDir: the catalog is disposable and must not go into Android's auto-backup.
    single<Path>(Qualifiers.CatalogDirectory) { androidContext().noBackupFilesDir.toOkioPath() / "catalog" }
    // Also outside Android's backup: the folder setting holds a permission that doesn't move to another phone.
    single<Path>(Qualifiers.BackupDirectory) { androidContext().noBackupFilesDir.toOkioPath() / "backup" }
    single<CatalogDriverFactory> { AndroidCatalogDriverFactory(androidContext()) }
    single<CollectionDriverFactory> { AndroidCollectionDriverFactory(androidContext()) }
    single<NetworkStatus> { AndroidNetworkStatus(androidContext()) }
    single {
        AndroidBackupFolder(
            context = androidContext(),
            settings = get(),
            fileSystem = get(),
            directory = get(Qualifiers.BackupDirectory),
            io = get(Qualifiers.Io),
        )
    } binds arrayOf(BackupFolder::class, BackupDocuments::class)
    workerOf(::CardDataSyncWorker)
    workerOf(::DailyBackupWorker)
}
```

- [ ] **Step 5: Turn on Android's backup for the collection, and hand WorkManager to Koin**

`androidApp/src/main/res/xml/data_extraction_rules.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!--
  Android 12 and later. Android's own backup and phone-to-phone transfer carry the collection and nothing else:
  the card catalog is re-downloaded, and the backup folder setting belongs to the old phone (both live in the
  no-backup directory). The -wal and -journal files go along so SQLite can finish or undo a write that was cut off.
-->
<data-extraction-rules>
    <cloud-backup>
        <include domain="database" path="collection.db" />
        <include domain="database" path="collection.db-wal" />
        <include domain="database" path="collection.db-journal" />
    </cloud-backup>
    <device-transfer>
        <include domain="database" path="collection.db" />
        <include domain="database" path="collection.db-wal" />
        <include domain="database" path="collection.db-journal" />
    </device-transfer>
</data-extraction-rules>
```

`androidApp/src/main/res/xml/backup_rules.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Android 11 (the minimum this app supports): the same rule as data_extraction_rules.xml, in the older format. -->
<full-backup-content>
    <include domain="database" path="collection.db" />
    <include domain="database" path="collection.db-wal" />
    <include domain="database" path="collection.db-journal" />
</full-backup-content>
```

Replace `androidApp/src/main/AndroidManifest.xml` with:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <!-- Android's own backup carries collection.db and nothing else; see the two rules files. -->
    <application
        android:name=".CardScannerApplication"
        android:allowBackup="true"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:fullBackupContent="@xml/backup_rules"
        android:label="Card Scanner"
        android:theme="@android:style/Theme.Material.Light.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <!-- WorkManager is started by Koin (startBackgroundWork), so its workers get their dependencies injected. -->
        <provider
            android:name="androidx.startup.InitializationProvider"
            android:authorities="${applicationId}.androidx-startup"
            android:exported="false"
            tools:node="merge">
            <meta-data
                android:name="androidx.work.WorkManagerInitializer"
                android:value="androidx.startup"
                tools:node="remove" />
        </provider>
    </application>
</manifest>
```

In `androidApp/src/main/kotlin/dev/edulpn/cardscanner/CardScannerApplication.kt`, add the import `dev.edulpn.cardscanner.app.work.startBackgroundWork`, and add as the last line inside `startKoin { … }`, after `modules(…)`:

```kotlin
            startBackgroundWork()
```

- [ ] **Step 6: Teach the Koin check about worker parameters**

In `androidApp/src/test/kotlin/dev/edulpn/cardscanner/KoinModulesVerificationTest.kt`, add the import `androidx.work.WorkerParameters`, and add to `extraTypes`:

```kotlin
                WorkerParameters::class,             // passed by Koin's worker factory when WorkManager builds a worker
```

- [ ] **Step 7: Build and run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL, including `KoinModulesVerificationTest`, lint and the iOS simulator tests. Lint no longer reports `DataExtractionRules`; `MissingApplicationIcon` is still a warning.

Then check the merged manifest:

```bash
grep -c "androidx.work.WorkManagerInitializer" "$(find androidApp/build/intermediates/merged_manifests -name AndroidManifest.xml | head -1)"
```

Expected: `0`. If WorkManager's own startup entry were still there, WorkManager would start without Koin's factory and no worker could be built.

- [ ] **Step 8: Trim the backlog entry and commit**

In `docs/hardening-backlog.md`, under "**Android lint warnings** in `androidApp`", delete the `DataExtractionRules` bullet and keep `MissingApplicationIcon`.

```bash
git add gradle/libs.versions.toml shared/app shared/data androidApp docs/hardening-backlog.md
git commit -m "Add the Android backup folder, scheduled sync and daily backup, and Android backup of the collection"
```

---

### Task 7: App wiring and the manual flows

The collection gate goes around the whole app, the Backups screen joins the nav graph, and the activity provides the system pickers.

**Files:**
- Modify: `shared/features/src/commonMain/kotlin/dev/edulpn/cardscanner/features/App.kt`
- Modify: `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`
- Modify: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt`
- Modify: `docs/hardening-backlog.md` (remove one entry)
- Create: `androidApp/src/main/kotlin/dev/edulpn/cardscanner/ActivityFilePicker.kt`

**Interfaces:**
- Consumes: Task 5's `FilePicker`, `LocalFilePicker`, `backupDestinations`, `BackupRoute`, `BackupViewModel`, `CollectionGate`, `CollectionHealthViewModel`, `RecoveryScreen`, and `SettingsScreen`'s `onOpenBackups`; Task 6's Koin definitions.
- Produces: `@Composable fun App(filePicker: FilePicker)`; `class ActivityFilePicker(activity: ComponentActivity) : FilePicker`; the running app.

**Rules these encode:**
- **The collection gate is outermost.** No screen, no catalog check and no Undo snackbar runs over a collection that can't be opened. The catalog gate (M0) comes next.
- **Pickers are registered before the activity starts,** so `ActivityFilePicker` is a field of the activity. One picker is open at a time, so it keeps one pending callback.
- **The file picker takes any file type.** Document providers don't know the `.mtgbackup` extension, so a type filter would hide backups. A wrong file is refused by the checks in Task 4.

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
import dev.edulpn.cardscanner.features.backup.FilePicker
import dev.edulpn.cardscanner.features.backup.LocalFilePicker
import dev.edulpn.cardscanner.features.backup.backupDestinations
import dev.edulpn.cardscanner.features.card.cardDestinations
import dev.edulpn.cardscanner.features.catalog.CatalogGate
import dev.edulpn.cardscanner.features.catalog.CatalogStatus
import dev.edulpn.cardscanner.features.catalog.CatalogViewModel
import dev.edulpn.cardscanner.features.changes.UndoViewModel
import dev.edulpn.cardscanner.features.changes.changesDestinations
import dev.edulpn.cardscanner.features.collection.collectionDestinations
import dev.edulpn.cardscanner.features.deck.deckDestinations
import dev.edulpn.cardscanner.features.recovery.CollectionGate
import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
import dev.edulpn.cardscanner.features.recovery.RecoveryScreen
import dev.edulpn.cardscanner.features.search.CardSearchScreen
import dev.edulpn.cardscanner.features.settings.SettingsScreen
import dev.edulpn.cardscanner.features.ui.LocalSnackbars
import dev.edulpn.cardscanner.features.ui.ViewState
import org.koin.compose.viewmodel.koinViewModel

/**
 * The whole app. [filePicker] is the host's document pickers (spec §4.1): the Android activity provides one over the
 * Storage Access Framework.
 */
@Composable
fun App(filePicker: FilePicker) {
    MaterialTheme {
        val snackbars = remember { SnackbarHostState() }
        CompositionLocalProvider(LocalSnackbars provides snackbars, LocalFilePicker provides filePicker) {
            Box(Modifier.fillMaxSize()) {
                val health = koinViewModel<CollectionHealthViewModel>()
                val healthState by health.state.collectAsStateWithLifecycle()
                // The collection opens before anything else: no screen, and no catalog check, runs over one that can't.
                CollectionGate(
                    state = healthState,
                    recovery = { error -> RecoveryScreen(error, backupViewModel = koinViewModel(), onRetry = health::retry) },
                ) {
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
                }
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
        backupDestinations(navController)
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
            SettingsScreen(
                catalogStatus = catalogStatus,
                onSyncNow = onSyncNow,
                onBack = { navController.popBackStack() },
                onOpenBackups = { navController.navigate(BackupRoute) },
            )
        }
    }
}
```

- [ ] **Step 2: Register the ViewModels**

In `shared/app/src/commonMain/kotlin/dev/edulpn/cardscanner/app/AppModules.kt`, add the imports `dev.edulpn.cardscanner.features.backup.BackupViewModel` and `dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel`, and add to `featuresModule`, after `viewModelOf(::NeedsAttentionViewModel)`:

```kotlin
    viewModelOf(::BackupViewModel)
    viewModelOf(::CollectionHealthViewModel)
```

- [ ] **Step 3: Provide the pickers from the activity**

`androidApp/src/main/kotlin/dev/edulpn/cardscanner/ActivityFilePicker.kt`:

```kotlin
package dev.edulpn.cardscanner

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import dev.edulpn.cardscanner.features.backup.FilePicker

/**
 * The Storage Access Framework's pickers behind [FilePicker] (spec §4.1). Results are content URIs as strings.
 * One picker is open at a time, so one pending callback is enough. If Android recreates the activity while a picker
 * is open, the callback is gone and the result is dropped: the user picks again.
 */
class ActivityFilePicker(activity: ComponentActivity) : FilePicker {
    private var pending: ((String?) -> Unit)? = null

    private val folder = activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { deliver(it) }
    private val existingFile = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { deliver(it) }
    private val newFile = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { deliver(it) }

    override fun pickBackupFolder(onPicked: (String?) -> Unit) {
        pending = onPicked
        folder.launch(null)
    }

    override fun pickBackupFile(onPicked: (String?) -> Unit) {
        pending = onPicked
        // Document providers don't know the .mtgbackup extension, so no type filter would match it.
        existingFile.launch(arrayOf("*/*"))
    }

    override fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit) {
        pending = onPicked
        newFile.launch(suggestedName)
    }

    private fun deliver(uri: Uri?) {
        val callback = pending
        pending = null
        callback?.invoke(uri?.toString())
    }

    private companion object {
        const val BACKUP_MIME_TYPE = "application/octet-stream"
    }
}
```

Replace `androidApp/src/main/kotlin/dev/edulpn/cardscanner/MainActivity.kt` with:

```kotlin
package dev.edulpn.cardscanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.edulpn.cardscanner.features.App

class MainActivity : ComponentActivity() {
    // A field, not a local: the pickers must be registered before the activity starts.
    private val filePicker = ActivityFilePicker(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App(filePicker) }
    }
}
```

- [ ] **Step 4: Build and run every check**

Run: `./gradlew check :androidApp:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL: 327 JVM tests, 209 iOS simulator tests, `KoinModulesVerificationTest` and lint.

- [ ] **Step 5: Close the backlog entry and commit**

In `docs/hardening-backlog.md`, delete the entry that starts "**No recovery when `collection.db` fails its invariants on load.**"

```bash
git add shared/features shared/app androidApp docs/hardening-backlog.md
git commit -m "Wire backups into the app: the collection gate, the Backups screen and the system file pickers"
```

- [ ] **Step 6: Manual flows on the emulator (orchestrator, after Wave D merges)**

Use the project's own emulator, never the owner's work emulator, and pass `-s <serial>` to every `adb` call. Install the debug build (`./gradlew :androidApp:installDebug`, or `adb -s <serial> install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk`) and drive it over adb (`uiautomator dump`, `input tap`, `screencap`). Check each flow and note what you saw:

1. **Start.** The app opens on Collection as before. `adb logcat -d | grep WM-` shows both workers scheduled and `Worker result SUCCESS` for `DailyBackupWorker` (no folder is picked yet, so it does nothing). No `FATAL EXCEPTION`.
2. **More → Settings → Backups.** The screen says no folder is picked and offers "Choose folder", "Save a copy to…" and "Restore from a file…".
3. **Save a copy to… → SAVE** in Downloads. The snackbar says "Copy saved.", and `adb shell ls -la /sdcard/Download/` shows a `collection-….mtgbackup`. Pull it and check it on the host: `unzip -l` lists `manifest.json` and `collection.db`, and `unzip -p <file> manifest.json` shows the counts. Save a second copy over the first (pick the existing file, "Replace"): it is still a valid zip. If a Google account with Drive is signed in on the emulator, also save a copy to Drive and restore it from there with flow 6; if not, say in the report that Drive is unverified.
4. **Choose folder.** Make a new folder under Downloads or Documents, "Use this folder", "Allow". The screen names the folder. **Back up now** says "Backup saved." and the backup appears under "In the backup folder".
5. **Restore from the folder.** Add a card first (Add cards → search → Add). Then Backups → Restore on the folder's backup. The dialog gives the backup's date and counts. **Restore** says "Restored the backup from …", the home shows the collection without the new card, and "Kept before a restore" lists one copy. Restoring that copy brings the new card back.
6. **Restore from a file… .** Pick the copy saved in flow 3: the dialog appears and the restore works. Pick any other file (take a screenshot first, so Downloads or Pictures has one): the snackbar says "That file isn't a Card Scanner backup." and nothing changes.
7. **History after a restore.** More → History lists the restored changes, and Undo on one works.
8. **Sync now.** Settings → Sync now finishes with no crash. Wait about ten seconds (the first run reads several pages of migrations), force-stop the app so no write is in flight, then read the migration checkpoint on the host: `adb exec-out run-as dev.edulpn.cardscanner cat databases/collection.db > /tmp/collection.db && sqlite3 /tmp/collection.db "select * from collection_meta"`. Expected: a `scryfall_migration_last_id` row. This is the first time the app has read Scryfall's `/migrations`.
9. **The scheduled sync.** `adb shell dumpsys jobscheduler | grep -c dev.edulpn.cardscanner` is above 0. The sync's first run is 12 hours after install, and WorkManager won't run periodic work before its time even when the job is forced. So first move the emulator's clock 13 hours ahead (Settings → System → Date & time, automatic time off). Then find the job's id with `adb shell dumpsys jobscheduler | grep -B2 -A12 "dev.edulpn.cardscanner/androidx.work.impl.background.systemjob.SystemJobService"` and run `adb shell cmd jobscheduler run -f dev.edulpn.cardscanner <id>`. Logcat shows `Worker result SUCCESS` for `CardDataSyncWorker`. Put the clock back afterwards. If the clock can't be changed on this image, say so in the report as unverified.
10. **Recovery.** Force-stop the app, so the database file is complete by itself. Damage the collection on the host and push it back:
    ```bash
    adb exec-out run-as dev.edulpn.cardscanner cat databases/collection.db > /tmp/damaged.db
    sqlite3 /tmp/damaged.db "update card_copy set container_id = 'nowhere' where rowid = (select min(rowid) from card_copy)"
    adb push /tmp/damaged.db /data/local/tmp/damaged.db && adb shell chmod 644 /data/local/tmp/damaged.db
    adb shell run-as dev.edulpn.cardscanner cp /data/local/tmp/damaged.db databases/collection.db
    adb shell run-as dev.edulpn.cardscanner rm -f databases/collection.db-journal databases/collection.db-wal
    ```
    Start the app. It shows "Your collection needs a repair" with "The collection couldn't be opened: Card … is in a container that doesn't exist." **Save a copy to…** works. **Restore** on the folder's backup, then confirm: the home opens with the collection from the backup, and "Kept before a restore" has the damaged copy.
11. **Android's own backup.** On the emulator: `adb shell bmgr enable true`, `adb shell bmgr transport com.android.localtransport/.LocalTransport`, `adb shell bmgr backupnow dev.edulpn.cardscanner`. Expected: "Package dev.edulpn.cardscanner with result: Success". Then uninstall, install again, and before the first launch run `adb shell bmgr restore dev.edulpn.cardscanner` (or let the install restore it). Start the app: it downloads card data again, and after that the collection is there and Backups shows no folder picked. If the local transport isn't available on this emulator image, say so in the report as unverified.
12. **Force-stop and reopen.** Everything is as it was.

Fix anything that fails before the PR. Then push `m1c/backup-restore-scheduling` and open the PR (Execution → Stops for the owner).

---

## Done when

- Every task is merged into `m1c/backup-restore-scheduling`, and `./gradlew check :androidApp:assembleDebug` passes. That includes the Koin verification, lint and the UI tests.
- The manual flows in Task 7 Step 6 work on the emulator, or the report says which one couldn't be run and why.
- From the app:
  - a backup can be saved to a picked folder and to a single file, and the folder keeps the newest 10;
  - a backup can be restored from the folder, from a file, and from the copy kept before the last restore, each after a confirmation;
  - a collection that can't be opened shows the recovery screen, from which it can be saved and replaced;
  - card data and Scryfall migrations refresh in the background, and "Sync now" runs both.
- The PR's CI is green and the PR is merged. `docs/hardening-backlog.md` lists every review finding left unfixed.
- The final report lists every deviation from the plan's code and anything left unverified.

## Spec coverage (M1c's part of §12 M1)

| Spec | Where |
|---|---|
| §4.1 `FilePicker` and the backup location over the Storage Access Framework, with a persisted URI | Tasks 5, 6, 7 |
| §4.2 `CreateBackup` and `RestoreBackup` use cases; one `StateFlow<ViewState<T>>` per ViewModel | Tasks 3, 5 |
| §4.3 constructor injection everywhere, workers included; `verify()` | Tasks 6, 7 |
| §7.1 `VACUUM INTO` for backups | Task 4 |
| §7.3 step 5 migrations applied after a refresh; later refreshes through WorkManager on an unmetered network with a good battery | Tasks 1, 2, 6 |
| §7.4 scheduling and migrations start in M1; "Sync now" forces all of it | Tasks 2, 6 |
| §9 format: zip, `VACUUM INTO` snapshot, manifest with versions, counts and SHA-256 | Task 4 |
| §9 when: daily, on demand, to a picked folder; keep the last 10 | Tasks 3, 6 |
| §9 when: after imports of 50 or more rows | `CreateBackup.Trigger.IMPORT` (Task 3); called from M4 |
| §9 restore: verify checksum and versions, migrate the schema, back up the current one first | Tasks 3, 4 |
| §11.1 errors shown with an action; a failure keeps what was there | Tasks 3, 4, 5 |
| §11.2 backup round-trips, Scryfall migration remapping and Koin `verify()` tested | Tasks 1, 4, 6 |
| §12 M1 "backup and restore"; manual flows work on the device | Task 7 |

**Where this plan departs from the spec.** Each is in the backlog under "Spec and code alignment":
- §9 "so Google Drive works": true for single files, not for the daily folder (see **Decisions**).
- §9 "swap the restored database in": rows are copied in one transaction instead; the result is the same.
- §9 doesn't mention Android's own backup, which is now on for `collection.db`.

## Backlog

**Entries this plan closes** (each task deletes its entry from `docs/hardening-backlog.md`):
- "A merge whose target never reaches the catalog stalls migrations forever." [M1a Task 10] → Task 1.
- "Unknown event types fail to decode." [M1a Task 9] → Task 3.
- "No recovery when `collection.db` fails its invariants on load." [M1a PR review] → Tasks 3, 5, 7.
- The `DataExtractionRules` lint warning. [Task 1] → Task 6.

**Gaps this plan knows it leaves.** They are in `docs/hardening-backlog.md`, tagged `[M1c plan]`, from the same PR as this plan:
- Android's backup stops without a word once `collection.db` passes 25 MB.
- A `collection.db` from a newer app version can't be opened, saved or replaced.
- Android deletes a database file it finds corrupt.
- No automated test for the Android folder code, the workers, the schedule or the activity's pickers.
- A picker result is dropped if Android recreates the activity while the picker is open.
- `incoming-…` files left by a crash are never swept.
- A backup the folder renamed ("… (1).mtgbackup") isn't listed or pruned.
- Restoring an older schema is untested until a second schema exists.
- Nothing tests a restore that fails inside its transaction.
- The Undo snackbar can offer Undo for a change a restore removed.
- A clock set back makes a new backup sort as old.
- The first sync reads Scryfall's whole migration history.
- The Backups screen shows times in UTC.
- "Sync now" does nothing while migrations from an earlier check are still running.
- A failed daily backup shows only on the Backups screen.
