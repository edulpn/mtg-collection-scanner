package dev.edulpn.cardscanner.recognition.trigger

import dev.edulpn.cardscanner.recognition.trigger.CaptureTrigger.State
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Replays frame-difference sequences (spec §11.2): one energy value per preview frame, 33 ms apart, as a 30 fps
 * camera gives them. The sequences here are written by hand; recorded ones from the stand join them in M2c.
 */
class CaptureTriggerTest {
    private val trigger = CaptureTrigger(motionThreshold = 0.04, settleThreshold = 0.015, settleMs = 250, cooldownMs = 300)

    private val still = 0.003
    private val quiet = List(10) { still }

    /** A card landing: a sharp rise, a few frames of sliding, then stillness. */
    private val drop = listOf(0.02, 0.21, 0.35, 0.18, 0.09, 0.05, 0.03, 0.012, 0.006) + List(12) { still }

    /**
     * Feeds [energies] one frame every 33 ms and returns the times of the captures. Each capture's burst takes
     * [burstMs], during which the exposure changes make the frames differ a lot.
     */
    private fun replay(energies: List<Double>, startMs: Long = 0, burstMs: Long = 200): List<Long> {
        val captures = mutableListOf<Long>()
        var burstEndsAt: Long? = null
        energies.forEachIndexed { index, energy ->
            val time = startMs + index * 33L
            val ending = burstEndsAt
            if (ending != null && time >= ending) {
                trigger.onCaptureFinished(ending)
                burstEndsAt = null
            }
            val seen = if (burstEndsAt != null) 0.5 else energy
            if (trigger.onFrame(time, seen)) {
                captures += time
                burstEndsAt = time + burstMs
            }
        }
        return captures
    }

    @Test
    fun aDroppedCardIsCapturedOnceItHasBeenStillForTheSettleTime() {
        val captures = replay(quiet + drop + quiet)

        // Frame 17 (561 ms) is the first one below the settle threshold; 250 ms later is frame 25 (825 ms).
        assertEquals(listOf(825L), captures)
    }

    @Test
    fun nothingHappensWhileNothingMoves() {
        assertEquals(emptyList(), replay(List(300) { still }))
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun noiseBetweenTheTwoThresholdsNeverStartsMotion() {
        // Camera noise and a flickering lamp: above the settle threshold, below the motion one.
        val noise = List(300) { if (it % 2 == 0) 0.03 else 0.01 }

        assertEquals(emptyList(), replay(noise))
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun twoIdenticalCardsDroppedOneAfterTheOtherAreCapturedTwice() {
        val captures = replay(quiet + drop + quiet + drop + quiet)

        assertEquals(2, captures.size)
    }

    @Test
    fun aCardThatKeepsSlidingRestartsTheWait() {
        // Still for 200 ms, a nudge, then still for good.
        val energies = listOf(0.3, 0.2) + List(6) { still } + listOf(0.02) + List(12) { still }

        val captures = replay(energies)

        // The nudge at frame 8 is above the settle threshold, so the 250 ms start again at frame 9 (297 ms).
        assertEquals(listOf(561L), captures)
    }

    @Test
    fun theBurstsOwnFlickerIsNotMistakenForACard() {
        // After the capture the card just lies there: the only movement is the burst's exposure changes.
        val captures = replay(quiet + drop + List(60) { still })

        assertEquals(1, captures.size)
        assertEquals(State.EMPTY, trigger.state)
    }

    @Test
    fun aCardArrivingDuringTheCooldownIsStillCaptured() {
        trigger.onFrame(0, 0.3)
        trigger.onFrame(33, still)
        assertTrue(trigger.onFrame(300, still))
        trigger.onCaptureFinished(500)
        assertEquals(State.COOLDOWN, trigger.state)

        // The next card lands while the trigger is still cooling down, and is moving when the cooldown ends.
        assertFalse(trigger.onFrame(600, 0.3))
        assertEquals(State.COOLDOWN, trigger.state)
        assertFalse(trigger.onFrame(800, 0.2))
        assertEquals(State.MOTION, trigger.state)
        assertFalse(trigger.onFrame(833, still))
        assertTrue(trigger.onFrame(1100, still))
    }

    @Test
    fun theShutterCapturesFromAnyState() {
        assertEquals(State.EMPTY, trigger.state)
        assertTrue(trigger.onManualCapture())
        assertEquals(State.CAPTURE, trigger.state)
        trigger.onCaptureFinished(100)

        trigger.onFrame(500, 0.3)
        assertEquals(State.MOTION, trigger.state)
        assertTrue(trigger.onManualCapture())
        trigger.onCaptureFinished(600)

        assertEquals(State.COOLDOWN, trigger.state)
        assertTrue(trigger.onManualCapture())
    }

    @Test
    fun aSecondPressDuringACaptureTakesNoSecondPicture() {
        assertTrue(trigger.onManualCapture())

        assertFalse(trigger.onManualCapture())
        assertFalse(trigger.onFrame(10, 0.5))
        assertEquals(State.CAPTURE, trigger.state)
    }

    @Test
    fun framesAreIgnoredUntilTheCaptureIsReportedFinished() {
        trigger.onManualCapture()

        repeat(100) { assertFalse(trigger.onFrame(it * 33L, 0.4)) }

        assertEquals(State.CAPTURE, trigger.state)
    }

    @Test
    fun finishingWithoutACaptureChangesNothing() {
        trigger.onFrame(0, 0.3)

        trigger.onCaptureFinished(10)

        assertEquals(State.MOTION, trigger.state)
    }

    @Test
    fun aSettleTimeOfZeroCapturesOnTheFirstStillFrame() {
        val instant = CaptureTrigger(settleMs = 0)
        instant.onFrame(0, 0.3)

        assertTrue(instant.onFrame(33, 0.001))
    }

    @Test
    fun theSettleThresholdMustBeBelowTheMotionThreshold() {
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(motionThreshold = 0.02, settleThreshold = 0.02) }
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(settleThreshold = 0.0) }
        assertFailsWith<IllegalArgumentException> { CaptureTrigger(settleMs = -1) }
    }
}
