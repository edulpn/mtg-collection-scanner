package dev.edulpn.cardscanner.data.scryfall

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Each lane is paced at half of Scryfall's published limit for it (spec §7.6). */
enum class ScryfallLane(val minInterval: Duration) {
    /** `/cards/collection` and `/cards/:set/:number/:lang`; Scryfall allows 2/s. */
    CARD_LOOKUP(1.seconds),

    /** Every other api.scryfall.com endpoint; Scryfall allows 10/s. */
    GENERAL(200.milliseconds),
}

/** One instance per app: every api.scryfall.com request acquires a slot first. */
class RateLimiter(private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    private val mutex = Mutex()
    private val nextSlot = mutableMapOf<ScryfallLane, ComparableTimeMark>()
    private var pausedUntil: ComparableTimeMark? = null

    suspend fun acquire(lane: ScryfallLane) {
        val wait = mutex.withLock {
            val now = timeSource.markNow()
            val slot = listOfNotNull(now, nextSlot[lane], pausedUntil).max()
            nextSlot[lane] = slot + lane.minInterval
            slot - now
        }
        if (wait.isPositive()) delay(wait)
    }

    /** Called after an HTTP 429: no lane may send anything until [duration] has passed. */
    suspend fun pauseAll(duration: Duration) {
        mutex.withLock {
            val until = timeSource.markNow() + duration
            pausedUntil = listOfNotNull(pausedUntil, until).max()
        }
    }
}
