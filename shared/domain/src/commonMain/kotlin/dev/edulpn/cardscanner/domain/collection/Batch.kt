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
