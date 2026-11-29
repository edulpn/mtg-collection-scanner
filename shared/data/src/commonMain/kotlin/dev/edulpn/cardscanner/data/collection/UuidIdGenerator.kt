package dev.edulpn.cardscanner.data.collection

import dev.edulpn.cardscanner.domain.collection.IdGenerator
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Random v4 UUIDs for copies, containers, slots and batches. */
@OptIn(ExperimentalUuidApi::class)
class UuidIdGenerator : IdGenerator {
    override fun next(): String = Uuid.random().toString()
}
