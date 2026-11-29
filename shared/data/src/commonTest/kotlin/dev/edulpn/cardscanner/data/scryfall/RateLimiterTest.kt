package dev.edulpn.cardscanner.data.scryfall

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RateLimiterTest {
    @Test
    fun spacesCallsInTheSameLane() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        repeat(3) { limiter.acquire(ScryfallLane.GENERAL) }
        assertEquals(400, testScheduler.currentTime)
    }

    @Test
    fun lanesAreIndependent() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        limiter.acquire(ScryfallLane.CARD_LOOKUP)
        limiter.acquire(ScryfallLane.GENERAL)
        assertEquals(0, testScheduler.currentTime)
        limiter.acquire(ScryfallLane.CARD_LOOKUP)
        assertEquals(1_000, testScheduler.currentTime)
    }

    @Test
    fun pauseHoldsEveryLane() = runTest {
        val limiter = RateLimiter(testScheduler.timeSource)
        limiter.pauseAll(30.seconds)
        limiter.acquire(ScryfallLane.GENERAL)
        assertTrue(testScheduler.currentTime >= 30_000)
    }
}
