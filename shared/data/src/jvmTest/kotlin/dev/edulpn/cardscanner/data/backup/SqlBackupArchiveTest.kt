@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.backup

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dev.edulpn.cardscanner.data.catalog.newTempDirectory
import dev.edulpn.cardscanner.data.collection.JdbcCollectionDriverFactory
import dev.edulpn.cardscanner.data.collection.SqlCollectionStore
import dev.edulpn.cardscanner.data.collection.SqlLocalizedPrintingStore
import dev.edulpn.cardscanner.data.collection.SqlMigrationCheckpoint
import dev.edulpn.cardscanner.data.collection.db.CollectionDatabase
import dev.edulpn.cardscanner.data.collection.writeSchemaOneDatabase
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.LocalizedPrinting
import dev.edulpn.cardscanner.domain.catalog.PrintingId
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotAdded
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.SlotFilled
import dev.edulpn.cardscanner.domain.collection.BatchId
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.CopyId
import dev.edulpn.cardscanner.domain.collection.FormatId
import dev.edulpn.cardscanner.domain.collection.SlotId
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.aSlot
import dev.edulpn.cardscanner.testing.testUuid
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
    private val localized = SqlLocalizedPrintingStore(database, Dispatchers.Unconfined)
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
            assertTrue("\"schemaVersion\": 2" in manifest, manifest)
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

        rewriteManifest { it.replace("\"schemaVersion\": 2", "\"schemaVersion\": 3") }
        assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }

        rewriteManifest { it.replace("\"schemaVersion\": 3", "\"schemaVersion\": 2").replace("\"formatVersion\": 1", "\"formatVersion\": 2") }
        assertFailsWith<BackupError.FromNewerVersion> { archive.open(name) }
    }

    @Test
    fun localizedPrintingsTravelWithTheBackup() = runTest {
        seed()
        val german = LocalizedPrinting(
            sol.id, Language("de"), LocalizedPrinting.Details(PrintingId(testUuid(9_001)), "Sonnenring", null, "https://cards.scryfall.io/normal/de.jpg"), at,
        )
        localized.put(german)
        archive.create(name, at)
        // Fetched after the backup was made: a restore takes the collection back to before it.
        localized.put(german.copy(language = Language("ja"), details = null))

        ledger.reloadAfter { archive.restore(archive.open(name)) }

        assertEquals(listOf(german), localized.all())
    }

    @Test
    fun aBackupFromSchemaOneIsMigratedAndRestored() = runTest {
        seed()
        localized.put(LocalizedPrinting(sol.id, Language("de"), details = null, checkedAt = at))
        val old = File((directory / "old.db").toString())
        FileSystem.SYSTEM.createDirectories(directory)
        writeSchemaOneDatabase(directory / "old.db")
        val bytes = old.readBytes()
        val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val manifest = """{"formatVersion": 1, "schemaVersion": 1, "appVersion": "0.1.0", "createdAt": "2026-11-20T10:00:00Z",
            "counts": {"copies": 2, "containers": 3, "slots": 1, "batches": 2}, "sha256": "$sha256"}"""
        ZipOutputStream(javaFile().outputStream()).use { out ->
            out.putNextEntry(ZipEntry("manifest.json"))
            out.write(manifest.encodeToByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("collection.db"))
            out.write(bytes)
            out.closeEntry()
        }
        old.delete()

        val staged = archive.open(name)
        assertEquals(1, staged.info.schemaVersion)
        ledger.reloadAfter { archive.restore(staged) }

        val state = ledger.current()
        assertEquals("Binder", state.containers.getValue(ContainerId("folder-1")).name)
        assertEquals(Language("de"), state.copies.getValue(CopyId("copy-1")).language)
        assertEquals("migration-7", checkpoint.lastAppliedId())
        assertEquals(CopyId("copy-2"), state.slots.getValue(SlotId("slot-1")).copyId)
        assertEquals(ContainerId("deck-1"), state.copies.getValue(CopyId("copy-2")).containerId)
        // The restored change log reads back, events included, and replaces the one it came over.
        assertEquals(listOf("Add binder", "Fill deck"), ledger.history().map { it.label }.reversed())
        assertEquals(listOf(2, 4), ledger.history().map { it.eventCount }.reversed())
        assertEquals(4, store.batch(BatchId("old-batch-2"))!!.events.size)
        // The old backup has no localized printings, so none are left over from the collection it replaced.
        assertEquals(emptyList(), localized.all())
        assertEquals(listOf(name), filesLeft())
        // And the restored collection takes new changes.
        ledger.commit("Add later") { listOf(CopyAdded(aCopy(3))) }
        assertEquals(3, ledger.current().copies.size)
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
