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
