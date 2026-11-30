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
