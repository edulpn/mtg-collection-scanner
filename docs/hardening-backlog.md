# Hardening backlog

Review findings (and implementer notes) that were deliberately left unfixed when their task merged. Each entry is written up before the task is marked complete, so the hardening pass has the full list. Source in brackets.

## Correctness edge cases

- **Stale search cache after a schema-mismatch reset.** `CatalogDatabaseHolder` deletes the current catalog when its `schema_version` is missing or wrong, but doesn't bump `version`. `DefaultCardSearchRepository` keys its matcher cache on `version`, so it can keep serving names from the deleted catalog until the next swap. Fix: bump `version` on that reset too, and add a test. [Task 7 review]
- **Candidate sidecar cleanup assumes a clean close.** `swapIn` deletes the candidate's `-wal`/`-shm`/`-journal` files before the atomic move. That's safe only if the builder closed the driver cleanly, which checkpoints the WAL. Consider an explicit `PRAGMA wal_checkpoint(TRUNCATE)` or `journal_mode=DELETE` on the candidate, plus a test. [Task 7 review]

- **Art Series over-fetch is a heuristic.** Search fetches `limit * 2` matches and sorts Art Series last. If more than `limit` Art Series matches outscore every real card, real cards can still drop out of the results. Fix properly by letting the matcher skip or penalise Art Series oracle IDs, so the limit counts real cards only. [PR #1 review]

- **Deleted-printing reports are one-shot, and migration batches can be undone.** `ApplyScryfallMigrations` reports copies on printings Scryfall deleted only once, then moves its checkpoint on. A user can also undo the "Scryfall card updates" batch, and nothing re-applies it. In M1b:
  - Find "needs attention" copies by "printing missing from the catalog", not from the report.
  - Hide or block undo of migration batches.

  [PR #2 review]

- **`Copy.acquiredOn` accepts impossible dates.** `ISO_DATE` checks only the `YYYY-MM-DD` pattern, so `2026-13-45` passes. Check month and day ranges or parse the date. [M1a Task 1]

- **Deck rules gaps** (`DeckRules`): [M1a Task 3]
  - Brawl is Scryfall's 100-card `brawl`; Arena's 60-card Standard Brawl isn't modelled.
  - Partner pairs aren't validated beyond "1–2 commanders".
  - Cards that allow any number of copies ("A deck can have any number of cards named…") get the normal copy limit.

- **`checkInvariants` doesn't check map keys against ids.** A state loaded from the store whose container, copy or slot map key differs from the entity's id goes unnoticed. [M1a Task 2]

- **Redo through History is awkward.** Once an undo is itself undone, the original batch still counts as undone, so only the redo batch can be undone again; labels stack ("Undo: Undo: Add"). Decide the History UX in M1b. [M1a Task 4]

- **`bestMissingSlot` tie with no preference.** A slot with no preferred printing ties with a slot preferring a different printing, so slot id decides. The slot with no preference should probably win. [M1a Task 5]
- **`AddCopies.Request(count < 1)`** throws `IllegalArgumentException`, not a `CollectionError`. [M1a Task 5]

- **`collection.db` has no foreign keys.** `card_copy.container_id`, `deck_slot.deck_id`/`copy_id` and `batch_event.batch_id` are unchecked, so integrity rests on `CollectionState` alone. Add FKs or record the choice. [M1a Task 9]
- **`markUndone` is unguarded.** It silently updates 0 rows for an unknown `undoesBatchId` and overwrites an existing `undone_by_id`; only the ledger prevents both. [M1a Task 9]

- **Deck origins on Dismantle and deck delete.** Deleting deck D moves a copy whose origin is deck E into E with `recordOrigin = false`, so it sits in E with origin E: Return does nothing and Dismantling E sends it to Unsorted. Settle together with the next item: skip deck origins, or record D as the origin. [M1a PR review]
- **Dismantle can send copies into another deck.** A copy whose origin is another deck (moved deck to deck) goes back into that deck on Dismantle, possibly adding a slot there. That follows the spec literally; decide whether Dismantle should skip deck origins. The label's deck name is also read outside the commit. [M1a Task 6]

- **Deleting a folder leaves dangling origins elsewhere.** Copies outside the folder whose origin is the deleted folder keep that origin, so Return sends them to Unsorted rather than the folder's parent. Decide whether delete should repoint those origins. [M1a Task 7]
- **`CheckDeck` undercounts without a catalog.** Entries the catalog doesn't know are skipped, so with no catalog installed the deck size is low. Show this in the M1b deck check UI. [M1a Task 7]

- **`printing.finishes.first()` throws on a printing with no finishes** (`ScryfallMigrations.kt`). Scryfall always lists finishes today. [M1a Task 10]

- **Collection screens rebuild everything on each selection toggle.** `ContainerViewModel` and `DeckViewModel` rerun `build()` (catalog lookups, `needsAttention()` on the home, `checkDeck` with one query per entry on decks) for every toggle and message. Do the heavy part in `ledger.state.mapLatest { … }` and combine its result with selection and message. [M1b plan review]
- **The snackbar after an undo reads "Undo: Add Sol Ring" next to an Undo button that redoes.** Consider "Undone: …" with a Redo action. [M1b plan review]
- **History shows times in UTC.** Local time needs kotlinx-datetime or a platform formatter. [M1b plan review]
- **`CardLookup` asks for newest printings one card at a time.** The newest-printing fallback calls `printingsOf` once per oracle id, so a large unbuilt deck makes N queries. Add a bulk `newestPrintings(oracleIds)` to the port. [M1b Task 1]
- **A deck row whose copy's printing is missing from the catalog shows a different printing.** `CardInfo.printingFor` falls through to the preferred or newest printing, which hides that the copy needs attention. Return null (or flag it) when the filler's printing is unknown. [M1b Task 1]
- **`CollectionLedger.committed` drops batches silently when a collector is 64 behind.** `tryEmit`'s result is ignored. Log it, or suspend with `emit` outside the mutex. [M1b Task 2]
- **Undo and History catch only `CollectionError`.** Any other store exception escapes `viewModelScope` and crashes the app. Catch storage failures and show them as a message. [M1b Task 2]
- **History drops a pending message when `reload()` ends in Error or Empty.** [M1b Task 2]
- **`undoLabel` relabels a user batch whose own label starts with "Undo: " or "Redo: ".** Store an inverse flag on the batch instead of parsing the label. [M1b Task 2]
- **A folder's selection keeps ids of cards that vanished.** `ContainerViewModel` prunes selection only in the shown state, so a card removed (e.g. by an undo from History) and brought back reappears selected. Prune the `selection` flow itself in `build`. [M1b Task 3]
- **An empty folder is `Loaded` with empty lists, never `Empty`.** Defensible (the state carries the container and its actions), but `ContainerScreen`'s `Empty` branch is dead code. Drop it or document the exception to the rule. [M1b Task 3]
- **Deleting a folder can briefly show "This folder" not found** before `onDeleted` pops the screen. [M1b Task 3]
- **Card detail resets a hand-picked "add to" destination when the context container is renamed** (`remember(state.addTarget)` in `CardScreen`). [M1b Task 4]
- **`finishes.minBy` in `CardScreen` throws for a printing with no finishes.** It relies on a catalog invariant; use `minByOrNull` with a fallback. [M1b Task 4]
- **Card detail shows conditions as raw enum names (NM, LP…).** Fine as abbreviations; give them labels when localising. [M1b Task 4]
- **`CardViewModel.addToDeckList` trusts the UI to call it only when the context is a deck.** Guard it in the ViewModel. [M1b Task 4]
- **A second tap on Fill pops two screens.** `FillMissingViewModel.confirm` has no in-flight guard: the second call fills nothing, still calls `onDone()`, and the deck screen is popped along with Fill missing. Ignore `confirm` while a fill is running, or pop `FillMissingRoute` specifically. [M1b Task 5]
- **A deck's selection keeps ids of entries that vanished.** `DeckViewModel` prunes selection only in the shown state, so an entry removed and brought back by an undo reappears selected. Prune the `selection` flow itself (same fix as the folder screen's). [M1b Task 5]
- **Deck and Fill missing show raw exception messages** for failures that aren't a `CollectionError`. Show a plain "couldn't save" message with what to do. [M1b Task 5]
- **A failing `checkDeck` hides the deck's warnings silently.** `DeckViewModel` swallows the failure. Say that the deck couldn't be checked. [M1b Task 5]
- **Moving a selection of only missing entries opens "Move 0 cards to…".** The "nothing to move" message appears only after a target is picked. Check before opening the sheet. Deck actions also read the selection from `_state`, which lags `toggle`. [M1b Task 5]
- **Deleting a deck can briefly show "This deck no longer exists."** before `onDeleted` pops the screen, and `DeckScreen`'s `Empty` branch is never emitted. [M1b Task 5]
- **Fill missing keeps stale rows after a failed fill,** and `retry()` can run while a load is in flight. Reload on failure and guard `retry()`. [M1b Task 5]
- **`ChoiceRow`'s `RadioButton` has its own click inside a `selectable` row** (`DeckComponents.kt`), so screen readers see two targets. Use `onClick = null` with `Role.RadioButton` on the row. [M1b Task 5]
- **A double tap on Back can pop the start destination** and leave a blank screen. Guard each `onBack` with `navController.previousBackStackEntry != null`. [M1b Task 7]
- **A change committed while the Undo snackbar shows replaces it,** so the earlier change's Undo is only in History. After a rotation the retained snackbar shows again for its full duration. [M1b Task 7]
- **Screen messages and the Undo snackbar share one host** and queue behind each other for up to 4 seconds. [M1b Task 7]
- **Screens keep old card data after a catalog update.** `ContainerViewModel`, `NeedsAttentionViewModel` and `CardViewModel` re-read the catalog only when the collection changes, so after an update swaps in, the home's needs-attention banner and card names stay old until the next change or a restart. Also observe the catalog's version (`CatalogDatabaseHolder.version`, through a port). M1c's background sync makes this more likely. [M1b PR review]
- **A card can't be added to a deck's commander zone or sideboard.** Card detail always adds to Main, and `ManageSlots.setZone` has no UI, so a Commander deck gets a commander only by moving a copy in from elsewhere. Add a zone picker on add, or a "change zone" action on deck entries. [M1b PR review]
- **Rotating the screen resets unsaved input.** Card detail's count, finish and condition, the dialogs' text and the move sheet use `remember`; on the emulator a count of 3 went back to 1. Use `rememberSaveable`. [M1b PR review]
- **A screen message can show twice.** Leaving a screen while its message shows cancels `ScreenMessage` before `onShown()`, so the message appears again on return or after a rotation. Clear the message before showing it. [M1b PR review]
- **A double tap on a row opens its screen twice** (`CollectionDestinations.kt`, `DeckDestinations.kt`). One guard can cover this, the double Back and the double Fill above. [M1b PR review]
- **Changing a copy's printing keeps its old language** (`CardViewModel`). Set `language` from the new printing. [M1b PR review]
- **Android's own backup stops without a word once `collection.db` passes 25 MB.** Auto Backup allows 25 MB per app and gives no sign when that is exceeded; phone-to-phone transfer has no such limit. The change log grows with every edit. Compact old log entries, or warn on the Backups screen when the file nears the limit. [M1c plan]
- **A `collection.db` from a newer app version can't be opened, saved or replaced.** Android refuses to open a database whose schema version is higher than the app's, which can happen when Android restores a newer version's backup onto an older install. The recovery screen appears, but "Save a copy to…" and a restore both need that connection. Read the file's schema version before opening it, and say "update the app". [M1c plan]
- **Android deletes a database file it finds corrupt.** `AndroidSqliteDriver`'s callback inherits `onCorruption`, whose default deletes the file (check this against the `androidx.sqlite` version in use). For `collection.db`, pass a callback that moves the file aside, so the recovery screen can still offer it. [M1c plan]
- **A picker result is dropped if Android recreates the activity while the picker is open.** `ActivityFilePicker` keeps its pending callback in memory, so the user has to pick again. Keep the pending action in saved state. [M1c plan]
- **`incoming-…` files left by a crash are never swept.** A backup copied in to be read is deleted when its restore ends or is cancelled, but not if the app dies in between. Sweep old ones when the Backups screen opens; never while a restore is waiting for its confirmation. [M1c plan]
- **A backup the folder renamed isn't listed or pruned.** Two backups made in the same second get the same name, and the document provider renames the second to "… (1).mtgbackup", a name the app can't read a time from. Add a counter to the name instead. [M1c plan]
- **The Undo snackbar can offer Undo for a change a restore removed.** Tapping it says "That change no longer exists." Clear the snackbar when a restore publishes. [M1c plan]
- **A clock set back makes a new backup sort as old,** so pruning to the newest 10 can delete it first. [M1c plan]
- **The first sync reads Scryfall's whole migration history,** several pages, even for an empty collection. With no checkpoint and no copies, record the newest migration id and stop. [M1c plan]
- **The Backups screen shows times in UTC,** like History. [M1c plan]
- **"Sync now" does nothing while migrations from an earlier check are still running.** `CatalogViewModel` ignores a new request while its job is active, and the job now lasts until the migrations are read, though the screen already shows the catalog as ready. Queue the request, or show that a sync is still finishing. [M1c plan review]
- **A failed daily backup shows only on the Backups screen.** Someone who never opens it won't know their backups stopped. Show it on Settings or the collection home, or post a notification. [M1c plan review]
- **A staged backup can still be left behind when the app dies** between making it and removing it (the plan removes it on failure and on cancellation). The same sweep as for `incoming-…` files would cover it. [M1c plan review]

- **A merge with no date is given up at once.** `ApplyScryfallMigrations` waits for a merge's printing only while the catalog is less than 3 days newer than the migration. A merge with no `performed_at` is abandoned as soon as any catalog is installed, even an older one. The plan chose this; Scryfall always sends a date today. [M1c Task 1]

- **"Sync now" is ignored while migrations run.** `CatalogViewModel.launchRefresh` keeps its job active until the migrations finish, so a "Sync now" or "Retry" tapped meanwhile does nothing, though the screen already shows Ready. [M1c Task 2]
- **The scheduled sync checks for a catalog outside the lock.** `SyncCardData.inBackground` reads `catalog.meta()` before taking the lock, so while the app's first download is still running the scheduled run skips instead of waiting. Harmless (it runs again next period) but undocumented. [M1c Task 2]

- **Housekeeping after a restore can report a restore as failed.** In `RestoreBackup.restore`, if pruning the kept copies or `settings.update` throws after `reloadAfter` succeeded, the caller gets "couldn't restore" though the new collection is stored and shown, and `lastFingerprint` stays set. Make the housekeeping best-effort. [M1c Task 3]
- **A failed prune records a saved backup as failed.** In `CreateBackup.toFolder`, if `prune()` throws after `folder.save` succeeded, `lastError` is set and `lastBackupAt` isn't updated. If `settings.update` throws inside the catch, that exception replaces the original error. [M1c Task 3]
- **`folder.name()` is outside the try that records failures** in `CreateBackup`. It's safe only because the port contract says `name()` doesn't throw; nothing enforces that. [M1c Task 3]

- **A crafted backup could open as an empty collection on Android.** `AndroidCollectionDriverFactory.open(path)` is lazy (SQLiteOpenHelper opens the file at the first query), so `SqlBackupArchive`'s "its database can't be opened" mapping never fires there, and Android's default `DatabaseErrorHandler` deletes and recreates a file it finds corrupt. A backup whose SHA-256 matches but whose database is corrupt (only a crafted file; `VACUUM INTO` writes a fresh one) could then be restored as an empty collection. Give `open(path)` a throwing error handler, or check the SQLite header first. [M1c Task 4]

- **The restore dialog stays open during the restore.** `BackupViewModel.confirmRestore` clears `pendingRestore` inside the action, which isn't published until `reload()`, so the confirm dialog stays up with its buttons enabled for the whole restore. Taps are ignored safely. Clear it before `run()`. [M1c Task 5]
- **Cancelling a restore can crash on an I/O error.** `BackupViewModel.cancelRestore` launches `restoreBackup.cancel(backup)` without a try/catch, so an error from `archive.discard` would escape. Catch and ignore non-cancellation exceptions. [M1c Task 5]
- **Taking a folder shows "Checking…".** `folderPicked` uses `Work.READING_BACKUP`. [M1c Task 5]

- **`AndroidBackupFolder.copyIn` can leak a stream.** The document's input stream opens before `createDirectories(directory)`; if that throws, the stream is never closed. Create the directory first. [M1c Task 6]
- **`DailyBackupWorker` retries only on `BackupError`.** `CreateBackup.toFolder` wraps everything else, except `folder.name()` (see the `[M1c Task 3]` entry); anything that escapes ends the run with no retry. [M1c Task 6]

- **The copy taken before a restore isn't synced to disk.** `SqlBackupArchive.create` writes the zip and moves it into place without an fsync, and the restore commits right after. A power loss a few seconds later can leave the restored rows durable but the `before-restore-*` copy empty or truncated. Sync the `.part` (and the directory) before the move, at least for before-restore copies. [M1c PR review]
- **Two phones sharing one backup folder prune each other's backups.** `prune()` and `GetBackupOverview` treat every `collection-<time>` file as this install's. With a synced folder or a moved SD card, each phone deletes the other's backups and the restore list mixes both collections. Add a per-install id to the name or the manifest. [M1c PR review]
- **"Save a copy to…" leaves a partial file on failure, and a failed overwrite loses the old file.** `AndroidBackupFolder.export` has none of the cleanup `save` has: a failed copy, or leaving the screen mid-copy, leaves an empty or truncated `.mtgbackup` at the chosen place. Overwriting an existing backup opens it with `"wt"`, which truncates it before the copy starts. Delete a document the picker just created when the copy fails, and write overwrites to a new document first. Some providers may also reject `"wt"`; fall back to `"w"` for a new, empty document. Saving to Google Drive is still unverified on a device. [M1c PR review]
- **Two backups started in the same second share staging files.** The daily worker and a manual "Back up now" stage under the same `collection-<time>` name, so one can delete the other's snapshot or both can write one `.part`. Stage under a unique name, or serialize `SqlBackupArchive.create`. [M1c PR review]
- **A sync that overlaps a restore can overwrite the restored migration checkpoint.** `ApplyScryfallMigrations` reads and writes the checkpoint outside the ledger lock, so a sync that is fetching when a restore lands writes the newest id over the backup's older one, and the merges in between are never applied to the restored copies. Compare-and-set the checkpoint under the ledger's lock, or have restores and syncs share one lock. [M1c PR review]
- **Manifest counts and date aren't checked against the database.** The SHA-256 covers only `collection.db`, yet the restore dialog and the success message show the manifest's counts and date. Take the counts from the loaded state in `open()`, or refuse a backup whose manifest disagrees. [M1c PR review]
- **Leaving the Backups screen mid-work cancels part of it.** Work runs in the screen's `viewModelScope` and Back stays enabled. Leaving during a restore skips the housekeeping (the fingerprint reset and pruning the kept copies) and the result message; leaving during "Save a copy to…" can leave an empty file. Run the work in an app-level scope or `NonCancellable`, or block Back while working. [M1c PR review]
- **A newer backup format whose manifest no longer decodes says "not a backup".** `readManifest` decodes the whole manifest before checking `formatVersion`, so a later format that changes its fields gets "That file isn't a Card Scanner backup." instead of "update the app". Read `formatVersion` leniently first. [M1c PR review]
- **A collection damaged at the SQLite level can be neither saved nor restored over.** Backups and the before-restore copy use `VACUUM INTO`, which fails on real page corruption, so the recovery screen can't save the data and every restore is refused. On Android the corruption can also reach the default error handler (see "Android deletes a database file it finds corrupt"), and the gate can then open on an empty collection. Fall back to copying the raw file as the before-restore copy, and add a JVM test with a garbled `collection.db`. [M1c PR review]
- **Opening a picker can crash where no document UI exists.** `ActivityFilePicker` doesn't catch `ActivityNotFoundException` from `launch` (some work profiles, kiosk or TV builds), and `pending` stays set. Catch it and tell the user. [M1c PR review]
- **"Sync now" during a scheduled sync waits silently, then downloads again.** While `CardDataSyncWorker` holds the `SyncCardData` lock, Settings still shows Ready, and the forced "Sync now" downloads the 80 MB catalog again right after the worker installed one. Settings also doesn't notice a catalog the worker installed. Skip a forced download when a run finished while waiting, expose "sync running", and watch the catalog version. [M1c PR review]
- **A background refresh may not fit WorkManager's 10 minutes.** The scheduled full download and build weren't measured on a slow phone, and `CatalogBuilder.build` has no cancellation checks, so a stopped worker leaves the build running unattended. Measure; if needed use `setForeground` or split the work, and add `ensureActive()` in the build loop. [M1c PR review]
- **Automatic migrations now show an Undo snackbar.** Since migrations run on every sync, their "Scryfall card updates" batch reaches `UndoViewModel`, and undoing it is permanent because the checkpoint has moved on (see "Deleted-printing reports are one-shot"). Don't offer Undo in the snackbar for system batches, or roll the checkpoint back on undo. [M1c PR review]
- **A restore from the recovery screen shows no result.** The gate swaps the recovery screen for the app as soon as the restored collection is published, so "Restored the backup from …" is never seen. Post it to the app-level snackbar host. [M1c PR review]
- **The collection gate only checks at startup.** `CollectionHealthViewModel` stops watching after the first loaded state. If `reloadAfter` later can't read the store (after a failed restore from Settings), screens keep their last state and every action fails with "couldn't be opened"; the recovery screen never appears. Keep watching, and keep the previous state when nothing was replaced. [M1c PR review]

- **A card with several printings needs review whenever its collector line can't be read,** and so does a card in a language whose name the matcher can't match (Japanese, or a German name unlike the English one). Text alone can't tell printings apart; M3's art clue is what resolves these. Until then they cost a tap each. [M2a plan]
- **The resolver's weights, the trigger's thresholds and the glare limits are untuned defaults.** `Resolver.Config`, `CaptureTrigger` and `GlareScorer` take them as constructor parameters. Tune the resolver against recorded fixtures (M2b) and the other two against frames from the stand (M2c). [M2a plan]
- **A set code read without its number picks a printing on its own.** When the name is read exactly and the card has one printing in the set the line names, the resolver takes that printing as "the only one that fits" and accepts it without asking: "Sol Ring" with `C18 • EN` and the number unread is accepted as C18 even when the card is C13. One misread character in the set code is enough, and nothing cross-checks it. A number read without a set is already sent to review; treat a set without a number the same way, or wait for M3's art clue to cross-check it. Decide when the weights are tuned against recorded fixtures (M2b). The PR review found a route with no misread at all: when only the artist credit is legible (`✎ Raven Mimura`), "Raven" is read as the set RAV glued to EN, and an exact "Remand" with one RAV printing is accepted as RAV. Reading a set only from before the brush or artist credit would close that route; how the text reader returns the brush icon decides how (M2b). [M2a plan review] [M2a PR review]
- **The resolver ignores the collector line's rarity letter.** A number misread onto another printing of the same set could be caught when the rarities differ. [M2a plan]
- **Cards from before 2014 print their collector number at the bottom centre,** next to the artist. The parser reads a bare `141/350`, but no region covers it yet (M2b's templates), so those cards resolve by name only. [M2a plan]
- **Needs-review items don't survive the app being killed.** `ScanSession` keeps the tray in memory, so unresolved cards and their photos are lost with the process. Persist them, or warn before leaving a session with unresolved cards (M2b). [M2a plan]
- **Cards from The List and Mystery Booster, and stamped promos, resolve as the original printing.** They print the original set code and collector number, with only a small symbol or stamp to tell them apart, so name and collector line agree on the wrong printing and the card is accepted without asking. Scryfall files them under their own set codes (`plst`, `mb1`, promo sets). Telling them apart needs the symbol (M3 or later); until then the tray's printing picker is the fix. [M2a plan review]
- **Scanning an "Already logged" pile a second time moves or adds its cards again.** Copies the target deck already holds are never taken for the scanned card, so that a session picked up again can add the deck's further copies of a card. A full rescan therefore moves spare copies in and, when none are left, creates copies marked "added as new". Both show in the tray and can be undone. To tell a rescan from a continuation, let the deck's list bound the count (a card no missing entry wants, which the deck already holds, is a rescan), and give the tray "this is the same card" and "this is another copy" actions (M2b). [M2a plan review]
- **"Already logged" ignores language and finish** when it picks the copy to move: a Japanese foil scanned may move an English nonfoil copy of the same printing. Prefer a matching language, and let the tray swap the copy. [M2a plan]
- **Localized printings are never pruned.** Rows stay after their last copy is removed, moved to another printing by a Scryfall migration, or set back to English. They are small; prune the ones no copy has needed for a while. [M2a plan]
- **A sync lasts up to about 50 seconds longer while it fetches localized printings,** up to 50 at one a second. `CatalogViewModel.launchRefresh` ignores "Sync now" and "Retry" while its job is active, so the window in which they do nothing (see the two M1c entries above) grows by that much. Run the localized step outside the job the screen waits on, or show that a sync is running. [M2a plan]
- **A localized printing isn't fetched right after a scan.** It waits for the next sync (launch, "Sync now" or the 12-hour worker). The scan screen can call `ResolveLocalizedPrintings` after committing a non-English card (M2b). [M2a plan]
- **The app-wide Undo snackbar fires for every committed batch,** which on the scan screen would be one per card. The scan screen must show the tray's own undo instead (M2b). [M2a plan]
- **A card that lands and settles during the trigger's cooldown is never captured.** After the cooldown the first frame is judged afresh, and a card already still then reads as empty, so it never triggers; the same for a card placed during the burst. Compare the first frame after the cooldown with the captured one, and treat a large difference as a new card (M2c). The same check covers the opposite case: one frame at or above the motion threshold right after the cooldown (exposure still recovering, or a hand pausing over the card for `settleMs` and leaving) starts a cycle on the card just captured, which is then captured twice. [M2a Task 3] [M2a PR review]
- **The trigger stays in Capture until the caller reports the burst finished.** If `onCaptureFinished` is never called (the burst throws), auto-capture stops and the shutter button does nothing. M2b's caller must report it in a `finally`, or the trigger needs a timeout. A NaN energy while settling also counts as still. [M2a Task 3]
- **The collector-line parser still misreads some lines.** A rarity letter glued to the number (`C0100`, `100/269R`) loses both; the copyright year (`© 2023 Wizards…`) can be read as the number; a glued set misread (`D0MEN`) is lost, because the glued path only takes exact codes; the clue's `confidence` isn't range-checked. Check each against recorded text-reader output (M2b). [M2a Task 4]
- **Mana costs after a name aren't dropped.** Only words of up to two characters count as stray, so "Cryptic Command 1UUU" scores 0.75 and needs review whenever the collector line is unread. How the text reader returns mana symbols decides the fix (M2b fixtures). A name cut off after a short word ("Forest Be") can also be read as a shorter card's exact name, though no real pair is known. [M2a Task 5]
- **`TextAgreement` doesn't check confidences.** A NaN confidence wins the vote and makes the result's confidence NaN; negative values and values above 1 pass through. [M2a Task 5]
- **A short name one letter from another card's is accepted on the name alone.** `nameMargin` is a score, so for names under about 20 characters a card one letter away already counts as clearly behind: with no collector line, "Flight" read exactly is accepted as Flight even when the card is Blight misread. Measure the margin in edits, or don't accept a name-only reading whose nearest other card is one edit away (decide with the M2b fixtures). [M2a Task 7]
- **Burst voting can drop the number or the whole reading.** Two frames reading `CMM • EN` outvote one reading `U 0243 / CMM • EN`, so the number is dropped (which feeds the "set code read without its number" entry above), and identical junk frames outvote the one frame that read the card. Merge readings that agree instead of voting on whole clues (M2b). [M2a Task 7]
- **A lookup that fails right after an "Already logged" move shows the scanned printing, not the moved copy's.** The commit stands and the item is undoable, but the tray names the printing that was scanned until it's corrected. [M2a Task 8]
- **A "moved" tray item whose move was undone elsewhere still reads as moved,** and choosing its printing again does nothing; only a gone copy is committed afresh. [M2a Task 8]
- **`undoLast` blocked part-way throws.** The cards already undone are gone from the tray, but the count isn't returned. Return how many were undone and the reason the next one couldn't be. [M2a Task 8]
- **Localized fetching always runs in the same order and doesn't remember failures.** Three printings that fail every time make every run give up before anything after them is fetched. Try the last run's failures last, or rotate the order. [M2a Task 10]
- **A sustained 429 keeps a sync running for about 18 minutes.** Each lookup waits about 210 s and the client then pauses every lane for 240 s, so three failures in a row run past WorkManager's 10-minute limit. Stop the localized step at the first `RateLimited`. `LocalizedOutcome.Failed` also drops the counts fetched before the failure. [M2a Task 10]
- **One printing that always fails makes the background sync retry every period.** A failure such as a malformed 200 makes the localized step `Failed`, so `SyncCardData.inBackground()` reports the run as failed and WorkManager spends all three attempts of every 12-hour period on it, although the catalog and migrations succeeded. Count only a run that fetched nothing because of failures as failed, or report localized failures apart. [M2a PR review]

## Test coverage gaps

- **`CatalogViewModel`** has no tests for `RefreshOutcome.Failed` with an existing catalog (`UPDATE_FAILED`) or for `Offline`. [Task 11 review]
- **`AndroidNetworkStatus`** is only compiled, never tested. A Robolectric or instrumented test would cover unmetered detection. [Task 8]
- **`CatalogValidation.PRODUCTION`** (at least 80 000 printings; Island, Sol Ring and Lightning Bolt present) has never run against the real bulk file. Consider an opt-in integration test or a pipeline check that builds a catalog from the real file. [Task 8]
- **`ScryfallClient.download`** is tested only through MockEngine, not a real engine (OkHttp/Darwin) or real chunked or slow responses. [Task 5]

- **Koin `verify()` skips interface-bound definitions.** It checks only the constructor of each definition's declared type and ignores qualifiers. That leaves seven lambda definitions unchecked: `CatalogStore`, `CatalogInstaller`, `FreshnessSource`, `CardSearchRepository`, `HttpClientEngine`, `CatalogDriverFactory` and `NetworkStatus`. As a result the `Context` and `StateFlow` entries in `extraTypes` do nothing. Add a `shared/app` jvmTest that starts Koin with `appModules()` plus a JVM fake platform module and resolves each interface and both ViewModels. [Task 12 review]

- **`aCopy(finish = …)` skips `requireFinish`.** The fixture can build copies with a finish their printing lacks, so a test could pass on state the app forbids. [M1a Task 1]

- **No tests for self-referencing containers.** `CollectionState` rejects a folder that is its own parent and a deck that is its own home (checked by hand in review), but `CollectionStateTest` doesn't assert it. Add the cases to `containerTreesStayValid`. [M1a Task 2]

- **Deck rules and legality parsing tests.** Nothing covers Brawl, a `CommanderCount` warning (zero or three commanders), the color check being skipped without a commander, `parseLegalities` falling back on unreadable JSON, or `ManaColor.parse` with an unknown letter. [M1a Task 3]

- **Ledger tests.** No test checks that concurrent commits are serialized (launch several at once, check history and state). `aFailedWriteChangesNothing` doesn't assert `store.commits == 0` or an empty history. [M1a Task 4]

- **Slot fill tests.** `AddEditRemoveTest` doesn't cover the zone-order or slot-id tie-breaks, or `fillSlot` with an explicit `slotId` and its rejection paths. Check after Task 8 whether the property tests cover `moveCopy` and `returnTarget` directly. [M1a Task 5]

- **Store rollback test.** `aFailingBatchLeavesNothingBehind` fails on a duplicate `CopyAdded`, before the log insert. Add a case where state writes succeed and the log write fails (reused batch id) and assert state is unchanged. [M1a Task 9]

- **Move/return/fill/dismantle tests.** Missing: undo of these batches; Return of a deck copy with no origin (goes to the deck's home); `fill` with a wrong-card copy or one copy chosen for two slots (should throw `InvalidOperation`); Dismantle of an empty deck returning null. [M1a Task 6]

- **Container and slot tests.** `deletingADeckReturnsItsCards…` doesn't assert the origin stays `binder` (a regression to `recordOrigin = true` would pass). Untested: one-step undo of a folder delete, a deck both inside and homed in the deleted folder, `updateDeck` on a folder, moving a deck into a deck, `remove` restoring the origin. [M1a Task 7]

- **Migration tests.** Missing: a migrated copy that keeps its finish, a slot with no filler whose preferred printing merges into another card, invariant checks after the first test. [M1a Task 10]

- **Property tests are weaker than they look** (`CollectionHarness`, `CollectionActions`): [M1a Task 8]
  - `run` treats every `CollectionError` as a rejection. A broken invariant surfaces as `InvalidOperation` from `applyAll`, so a use case that always builds an invalid plan would just look "rejected". Fail on invariant-violation errors, or assert a minimum success rate per action type. (A review probe found every action succeeding sometimes and only expected rejections.)
  - The generator skips `ManageContainers.rename`/`moveInto`/`updateDeck`, `ManageSlots.setZone`/`setPreferredPrinting` and `ApplyScryfallMigrations`, so "no cycles" is never exercised randomly. Move, Return and Remove act on one copy; Add sends one request.
  - `quantitiesAlwaysEqualTheNumberOfCopies` checks only the final state and is built on `copiesIn`, so it can hardly fail.
  - The undo property only undoes the most recent batch.
  - FillMissing and Dismantle succeed rarely under random actions (tens of batches per few hundred tries).

- **SQL property test never restarts the ledger.** `SqlCollectionPropertiesTest` reloads through a fresh `SqlCollectionStore` on the same database, but never builds a second `CollectionLedger` over it to check the log and undo still work after a restart. [M1a Task 11]
- **`UuidIdGeneratorTest` doesn't check the version nibble or variant bits.** [M1a Task 11]

- **`printings(ids)` chunking isn't really tested.** The JVM test's SQLite allows 32,766 variables, so the 602-id test would pass without chunking. Test the chunker on its own, or on a driver with a 999 limit. [M1b plan review]
- **`groupByCard`'s tie-break by printing id and `printings(ids)` de-duplicating ids are untested.** [M1b Task 1]
- **`FakeCatalogStore.printings` scans `ids` linearly.** Convert to a set first; only tests are affected. [M1b Task 1]
- **Nothing tests that `committed` stays silent when `store.commit` fails, or still emits when the caller is cancelled.** [M1b Task 2]
- **`NeedsAttentionViewModel`'s Error and `retry()` path is untested** (e.g. `printingsOf` throwing). [M1b Task 6]
- **Nothing tests the attention row text switching between "pick another printing" and "no printing left; you can remove it".** [M1b Task 6]
- **`ContainerViewModel` lacks tests for selection pruning, the watch-failure Error path and `retry()`, `removeSelected`, and creating a deck from the home.** [M1b Task 3]
- **`CardViewModel` lacks tests for move, remove, Error and `retry()`, and owned copies of a card the catalog no longer lists.** [M1b Task 4]
- **`DeckViewModel` and `FillMissingViewModel` lack tests for a successful move, removing a filled entry, dismantling to a folder, rename, the deck-not-found Error and `retry()`, a failed fill, and taking a copy from another deck. `describe` has three untested warning cases.** [M1b Task 5]
- **Nothing tests the `parametersOf` arity or types of the ViewModel definitions.** `verify()` checks constructors only, so a destination passing the wrong parameters would crash on navigation. Add a test that resolves each ViewModel with its parameters. [M1b Task 7]
- **The UI tests skip some of the flows they are named for.** Fill missing starts on its own screen, so the deck menu's "Fill missing" item is never clicked; the Return test doesn't check what the screen shows afterwards; Move and Return from a deck's selection bar, and Undo from the snackbar, have no UI test. [M1b Task 8]
- **UI tests never clear their ViewModels,** so each one's `viewModelScope` collectors stay alive until the test worker exits. Clear the `ViewModelStore` when a test ends. [M1b Task 8]
- **The Compose UI tests wait with the default 1-second timeout** (`MoveAndReturnUiTest`, `DeckFillAndDismantleUiTest`). They pass on CI's Linux runner, but a cold runner could make them flaky. Give the waits explicit timeouts. [M1b PR review]
- **Every `:shared:features` JVM test now has a real `Dispatchers.Main`** (from `kotlinx-coroutines-swing`, which the UI tests need), so a ViewModel test that forgets `setMain` no longer fails fast. [M1b Task 8]
- **No automated test for the Android backup folder, the workers, the schedule or the activity's pickers.** `AndroidBackupFolder`, `CardDataSyncWorker`, `DailyBackupWorker`, `BackgroundWork` and `ActivityFilePicker` are compiled, wired through Koin's `verify()` and checked by hand on the emulator. Add Robolectric or instrumented tests (`work-testing`'s `TestListenableWorkerBuilder`, a fake `DocumentsProvider`). [M1c plan]
- **Nothing tests a restore that fails inside its transaction.** The tests cover a backup that goes bad before the transaction starts; a failure half-way through the row copy relies on SQLite's rollback. [M1c plan]

- **No test for a dated merge with no catalog installed.** The "no catalog: wait" path in `ApplyScryfallMigrations` is covered only by `aMergeToAPrintingTheCatalogLacksIsRetriedOnceTheCatalogHasIt`, whose fake catalog has no meta. [M1c Task 1]
- **No test for migrations after a failed refresh.** `SyncCardData` still runs migrations against the installed catalog when the refresh fails; that is intended but untested. [M1c Task 2]

- **No test for a double tap on "Restore" in the confirm dialog,** and no UI test that the Backups buttons are disabled while work runs. [M1c Task 5]

- **The folder-failure test checks a path the real folder never takes.** `aFolderThatCannotBeTakenShowsAMessageInsteadOfCrashing` has the fake throw a raw `SecurityException`, but `AndroidBackupFolder.choose` wraps everything in `BackupError.FolderUnavailable`, so users see a different message from the one asserted. Make the fake wrap failures like the real folder. [M1c PR review]

- **Clue fixtures and trigger sequences are written by hand.** `ClueFixtures.kt` was written from how cards are printed (checked against Scryfall's images of six cards from 2014 to 2024), and `CaptureTriggerTest`'s sequences are invented. Add fixtures recorded from the owner's cards through the real text reader (M2b) and frame-difference sequences recorded in the stand (M2c). [M2a plan]
- **No test restores a backup through the Android driver.** `aBackupFromSchemaOneIsMigratedAndRestored` uses the JVM driver; on Android the same path goes through `AndroidSqliteDriver` opening the extracted file by absolute path. It is checked by hand (M2a Task 11, flow 3). [M2a plan]
- **`CommitScan` and `ScanSession` aren't in the property tests.** `CollectionActions.kt` generates every M1a use case but not scans, so §11.2's invariants ("a copy is never in two places", "undo restores the exact previous state") are checked for scans by example tests only. Add scan actions for both intents to the generator. [M2a plan review]
- **The recognition classes aren't in Koin yet,** so `verify()` doesn't see `Resolver`, `NameClueReader` or `CollectorLineParser`. M2b wires them when it adds the class that rebuilds the name reader and the parser after a catalog swap. [M2a plan]
- **Frame measurement edges aren't tested.** No test puts a pixel exactly at the glare limits (brightness 240, chroma 30), sampling (`step > 1`) is only tested on uniform frames, `step < 1` and frames with different row strides aren't tested, the limits aren't validated, and `boundsIn` truncates (0.29 × 100 starts at pixel 28). `LumaFrame` exposes its mutable array, so M2b must own or copy camera buffers. [M2a Task 2]
- **Trigger edges aren't tested:** energy exactly at either threshold, a frame exactly at the end of the cooldown, a manual capture while settling, a negative `cooldownMs`, the clock going backwards, `onCaptureFinished` called twice. [M2a Task 3]
- **Catalog lookups:** `FakeCatalogStore.printingAt` and `setCodes` aren't checked against the SQL (English first, then by id), and collector numbers that differ by case, suffix or surrounding spaces aren't tested; the lookup is exact. [M2a Task 1]
- **Collector-line parser:** the look-alikes Q, D, Z, 2 and 6 the code maps aren't tested (nor named in the plan's rules), nor the languages FR, IT, PT, RU, PH, ES, JA and KO, nor a line with no language and two known codes. [M2a Task 4]
- **Name clue and text agreement:** no test of the five-candidate cap, the three-word drop limit, a full tie in `TextAgreement` (frame order decides), or the 0.5 minimum score; the fixture gives "Fire" and "Ice" their own oracle ids, whereas a real split card's faces share one. [M2a Task 5]
- **`CommitScan`:** the "claimed" set is only tested on the `AlreadyThere` path; "Already logged" off the list with `ADD_TO_MAIN` or no answer, a copy in the deck's home whose card is on the deck's list (moved in to fill its slot), "New cards" into a folder other than Unsorted, `ScanReading.best`/`UNREADABLE`, and undoing `ADDED_AS_NEW` or `SEND_HOME` aren't tested. [M2a Task 6]
- **Resolver:** no test where the named card is outside the name's top three, of the tie-breaks after the release date (set, number, id), or of burst frames that half agree. [M2a Task 7]
- **Scan session:** `scansArrivingTogetherAreAllCommitted` passes with the mutex removed, because `runTest` and the in-memory store never interleave; a commit failing inside `answerOffList`, concurrent "Already logged" or send-home scans, and `edit` after the copy was removed elsewhere aren't tested. [M2a Task 8]
- **Localized printings store:** rows with a bad `lang` or `scryfall_id` (skipped) and a row with an id but no name aren't tested (such a row reads as "Scryfall doesn't have it" and isn't fetched again for 7 days; `put` can't write one, but a restored or hand-edited database could hold it); `SchemaOneDatabase` finds its snapshot by a path relative to the module, which an IDE run may not share. [M2a Task 9]
- **Localized fetching:** `whatIsStoredIsNotFetchedAgain` never moves the clock, so the `stored.details == null` check isn't pinned; the limit counting failed requests, the step after a failed or waiting refresh or failed migrations, and a 429 or malformed 200 in the source test aren't tested. [M2a Task 10]

## Spec and code alignment

- **Accept header.** Spec §7.6 says `Accept: application/json`, but the client sends `application/json;q=0.9,*/*;q=0.8`. Pick one and align the spec or the code. [Task 5 review]

- **Coil image requests skip our headers.** Card images load through Coil's default `coil-network-ktor3` client, without `User-Agent: CardScanner/<version>` or our `Accept` header. Spec §10.1 says "every request". Configure a singleton `ImageLoader` that reuses our HttpClient or headers. [Task 12 review]

- **`acquiredAt` vs `acquiredOn`.** Spec §6.2 names the field `acquiredAt?`; the code uses `acquiredOn` (a date, not an instant). Update the spec wording. [M1a Task 1]

- **Stale-undo rule differs slightly from the spec.** Undo is refused when the inverse's expected state no longer matches, not when "a later batch depends on it": a copy changed and then changed back can still be undone. Write this down in spec §6.6. [M1a Task 4]

- **Dismantle destination.** §6.5 says "a folder the user picks"; the code also accepts Unsorted. Update the spec. [M1a Task 6]

- **§7.3 step 5 wording.** It says copies never point at a deleted id; the code keeps them and reports them ("needs attention" in M1b). Align the spec. [M1a Task 10]

- **§9 and Google Drive.** §9 says the picked folder means "Google Drive works". Drive offers single files but not folders to Android's folder picker, so M1c's daily backups go to a folder elsewhere, and Drive is reached through "Save a copy to…" and "Restore from a file…". Update §9. [M1c plan]
- **§9 "swap the restored database in".** M1c copies the backup's rows into the live database in one transaction instead of swapping files. Update the wording. [M1c plan]
- **§9 doesn't mention Android's own backup.** It is on for `collection.db` only (owner, 2026-11-29), alongside the `.mtgbackup` files. Add it to §9 and to the decision log in §15. [M1c plan]
- **§5.7 says a non-English copy is stored against its localized printing, with a "pending" flag when offline.** M2a keeps every copy on the catalog's printing and attaches the localized printing by printing and language; "pending" is derived from a missing row. Update §5.7. [M2a plan]
- **§6.5 "if the deck came from an imported list".** Nothing records where a deck's list came from. M2a asks about cards that aren't on the list when the deck has missing entries as the scan session starts. Update §6.5, or record a list's origin when imports arrive (M4). [M2a plan]
- **§5.6 scoring.** The resolver uses weights per clue type, plus one rule the spec doesn't state: the only printing that fits an exactly read name counts as collector agreement. Add it to §5.6. [M2a plan]
- **The plan's Decision "A collector line that names another card" is stricter in the code.** After the Task 7 review the line's printing counts as confirmed only when the name picks its card out: it is the name's best card, and either the name was read exactly or every other card scores more than `nameMargin` lower. A name that fits two cards equally no longer lets the line choose between them, unless the name was read exactly (cards that share a name). After the PR review the reverse holds too: an exactly read name no longer overrules a line that names another card, so "the only printing that fits" doesn't apply then and both cards go to review, as the Decision row says; the plan's test `theSameMisreadStillResolvesWhenTheNamedCardHasOnePrintingInTheSet` expected the opposite and is now `anExactNameDoesNotOverruleALineThatNamesAnotherCard`. Add both rules to §5.6 with the entry above. [M2a Task 7] [M2a PR review]

- **Backups can't be reached until the catalog has downloaded.** Settings → Backups sits inside `CatalogGate`, so on a new phone without Android's backup, restoring from a file needs the 80 MB download first, even offline or when mobile data is declined. Offer "Restore a backup" on the catalog gate's screens, or move the route outside it. [M1c PR review]
- **Some backup errors don't say what to do.** `BackupError.Failed` shows the raw exception text with no next step, and the recovery screen's headline embeds the raw driver message. Give `Failed` an action and move technical detail to a secondary line. [M1c PR review]

## Build hygiene

- **Coroutine test opt-ins.** `RateLimiterTest` and `ScryfallClientTest` use `testScheduler.timeSource` and `currentTime` without `@OptIn(ExperimentalCoroutinesApi::class)`, which produces compiler warnings. [Task 5]
- **Android lint warnings** in `androidApp`:
  - `MissingApplicationIcon`.

  [Task 1]
- **Gradle 11 deprecation.** A plugin calls `Configuration.setVisible`, which Gradle 11 removes. Track the AGP, Kotlin and SQLDelight updates that fix it. [Task 1]

- **Duplicate legalities serializer.** `CatalogRowMapping.kt` and `ScryfallCardMapper.kt` each define a private `LEGALITIES_SERIALIZER`; share one internal value. `CatalogRow` also carries color identity twice (`printing.colorIdentity` and the `colorIdentity` string), and only the string is written. [M1a Task 3]

- **`RemoveCopies` takes an unused `ids` parameter.** [M1a Task 5]

- **`ManageContainers.moveInto` labels every batch "Move folder"**, decks included. [M1a Task 7]
- **`CardImage` hands Coil a null model when a printing has no image URL,** so the image loader still runs a (network-free) request. Skip `AsyncImage` when the URL is null. [M1b Task 8]
- **`AppModules.kt`'s new imports are not in alphabetical order.** [M1b Task 7]
- **The pinned JDK's download isn't checksummed or refreshed.** `gradle/gradle-daemon-jvm.properties` points at one fixed Temurin 21 build, fetched without a checksum on machines that lack Temurin 21, and Dependabot doesn't update it. Re-run `./gradlew updateDaemonJvm` now and then, and consider `org.gradle.java.installations.auto-download=false` on CI so a mismatch fails instead of downloading. [M1b PR review]

## Repository settings (owner action)

From the CI security review. These are GitHub settings, so the owner changes them by hand:
- A ruleset on `main` that requires the `android` and `pipeline` checks, requires PRs and blocks force pushes and deletion.
- "Require actions to be pinned to a full-length commit SHA", enabled only after the SHA pins reach `main`.
- Optionally, "Require approval for all external contributors" for fork-PR workflows.
