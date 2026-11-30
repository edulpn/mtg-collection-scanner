@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.data.catalog

import dev.edulpn.cardscanner.data.catalog.db.CatalogDatabase
import dev.edulpn.cardscanner.data.scryfall.SetDto
import dev.edulpn.cardscanner.domain.catalog.CardName
import dev.edulpn.cardscanner.domain.catalog.CatalogMeta
import dev.edulpn.cardscanner.domain.catalog.CollectorNumber
import dev.edulpn.cardscanner.domain.catalog.Language
import dev.edulpn.cardscanner.domain.catalog.Legality
import dev.edulpn.cardscanner.domain.catalog.ManaColor
import dev.edulpn.cardscanner.domain.catalog.Printing
import dev.edulpn.cardscanner.domain.catalog.SetCode
import dev.edulpn.cardscanner.testing.aPrinting
import dev.edulpn.cardscanner.testing.oracleIdOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class SqlCatalogStoreTest {
    private val files = CatalogFiles(FileSystem.SYSTEM, newTempDirectory())
    private val factory = JdbcCatalogDriverFactory()
    private val holder = CatalogDatabaseHolder(files, factory)
    private val store = SqlCatalogStore(holder, Dispatchers.Unconfined)
    private val meta = CatalogMeta(Instant.parse("2026-11-29T10:06:25.324Z"), "sha256:abc", printingCount = 3)

    private fun row(n: Int, oracle: Int = n, releasedAt: String = "2024-01-01", names: Set<String>? = null, isArtSeries: Boolean = false) = aPrinting(n = n, oracle = oracle, releasedAt = releasedAt, isArtSeries = isArtSeries).let { printing ->
        CatalogRow(
            printing = printing, layout = if (isArtSeries) "art_series" else "normal", frame = "2015", manaCost = "{1}", manaValue = 1.0, colorIdentity = "",
            legalitiesJson = "{}", imageLarge = null, imageArtCrop = null,
            faces = emptyList(), names = names ?: setOf(printing.name),
        )
    }

    private fun buildCandidate(rows: List<CatalogRow>, meta: CatalogMeta?) {
        files.prepare()
        val driver = factory.open(files.next)
        val writer = CatalogWriter(CatalogDatabase(driver))
        writer.insertSets(listOf(SetDto(code = "tst", name = "Test Set", setType = "expansion")))
        writer.insert(rows)
        meta?.let(writer::writeMeta)
        driver.close()
    }

    @Test
    fun emptyWithoutACatalog() = runTest {
        assertNull(store.meta())
        assertEquals(emptyList(), store.allNames())
    }

    @Test
    fun readsBackWhatWasWritten() = runTest {
        val rows = listOf(row(1), row(2, oracle = 1, releasedAt = "2025-06-01"), row(3, names = setOf("Delver of Secrets // Insectile Aberration", "Delver of Secrets")))
        buildCandidate(rows, meta)
        holder.swapIn(files.next)

        assertEquals(meta, store.meta())
        assertEquals(rows[0].printing, store.printing(rows[0].printing.id))
        assertEquals(listOf(rows[1].printing, rows[0].printing), store.printingsOf(oracleIdOf(1)))
        assertEquals(
            setOf(CardName(oracleIdOf(1), "Test Card 1"), CardName(oracleIdOf(1), "Test Card 2"), CardName(oracleIdOf(3), "Delver of Secrets // Insectile Aberration"), CardName(oracleIdOf(3), "Delver of Secrets")),
            store.allNames().toSet(),
        )
        assertEquals(1L, holder.version.value)
        assertFalse(FileSystem.SYSTEM.exists(files.next))
    }

    @Test
    fun aCatalogWithoutSchemaVersionIsDiscarded() = runTest {
        buildCandidate(listOf(row(1)), meta = null)
        holder.swapIn(files.next)

        assertNull(store.meta())
        assertFalse(FileSystem.SYSTEM.exists(files.current))
    }

    @Test
    fun swappingReplacesTheInstalledCatalog() = runTest {
        buildCandidate(listOf(row(1)), meta)
        holder.swapIn(files.next)
        assertEquals("Test Card 1", store.printing(row(1).printing.id)?.name)

        val newer = meta.copy(gameplayHash = "sha256:def")
        buildCandidate(listOf(row(5)), newer)
        holder.swapIn(files.next)

        assertEquals(newer, store.meta())
        assertNull(store.printing(row(1).printing.id))
        assertEquals(2L, holder.version.value)
    }

    @Test
    fun artSeriesSurvivesTheRoundTrip() = runTest {
        val rows = listOf(row(1), row(2, isArtSeries = true))
        buildCandidate(rows, meta)
        holder.swapIn(files.next)

        assertEquals(rows[1].printing, store.printing(rows[1].printing.id))
        assertFalse(store.printing(rows[0].printing.id)!!.isArtSeries)
    }

    @Test
    fun anUnreadableCatalogIsDiscardedInsteadOfCrashing() = runTest {
        files.prepare()
        FileSystem.SYSTEM.write(files.current) { writeUtf8("this is not a SQLite database, just junk bytes ".repeat(200)) }

        assertNull(store.meta())
        assertEquals(emptyList(), store.allNames())
        assertFalse(FileSystem.SYSTEM.exists(files.current))
    }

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

    @Test
    fun findsThePrintingACollectorLineNames() = runTest {
        val bolt = aPrinting(n = 1, setCode = "dmu", collectorNumber = "137")
        val japaneseOnly = aPrinting(n = 2, setCode = "war", collectorNumber = "180★", language = Language("ja"))
        val english = aPrinting(n = 4, setCode = "war", collectorNumber = "180")
        // The same number in two languages: the English printing is the one the catalog stands for.
        val german = aPrinting(n = 3, setCode = "war", collectorNumber = "180", language = Language("de"))
        buildCandidate(listOf(bolt, japaneseOnly, german, english).map(::rowOf), meta)
        holder.swapIn(files.next)

        assertEquals(bolt, store.printingAt(SetCode.of("DMU"), CollectorNumber("137")))
        assertEquals(japaneseOnly, store.printingAt(SetCode.of("war"), CollectorNumber("180★")))
        assertEquals(english, store.printingAt(SetCode.of("war"), CollectorNumber("180")))
        assertNull(store.printingAt(SetCode.of("dmu"), CollectorNumber("138")))
        assertNull(store.printingAt(SetCode.of("xyz"), CollectorNumber("137")))
    }

    @Test
    fun listsEverySetCodeOnce() = runTest {
        val rows = listOf(
            aPrinting(n = 1, setCode = "dmu", collectorNumber = "1"),
            aPrinting(n = 2, setCode = "dmu", collectorNumber = "2"),
            aPrinting(n = 3, setCode = "2x2", collectorNumber = "1"),
        ).map(::rowOf)
        buildCandidate(rows, meta)
        holder.swapIn(files.next)

        assertEquals(setOf(SetCode.of("dmu"), SetCode.of("2x2")), store.setCodes())
    }

    @Test
    fun noCatalogMeansNoSetCodesAndNoPrintingAt() = runTest {
        assertEquals(emptySet(), store.setCodes())
        assertNull(store.printingAt(SetCode.of("dmu"), CollectorNumber("137")))
    }

    private fun rowOf(printing: Printing) = CatalogRow(
        printing = printing, layout = "normal", frame = "2015", manaCost = "{1}", manaValue = 1.0, colorIdentity = "",
        legalitiesJson = "{}", imageLarge = null, imageArtCrop = null,
        faces = emptyList(), names = setOf(printing.name),
    )
}
