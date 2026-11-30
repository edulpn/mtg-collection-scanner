package dev.edulpn.cardscanner.recognition.trigger

/**
 * Decides when to take a card's picture (spec §5.3): a card arriving makes the picture change, and once it has been
 * still for [settleMs] it is captured. One motion-then-settle cycle is one card, so two identical cards dropped one
 * after the other are captured twice.
 *
 * It knows nothing about cameras. The caller feeds it how much each preview frame differs from the one before
 * (`FrameDifference.energy`) with a time in milliseconds from any steady clock, and tells it when a capture is over.
 * Not thread-safe: call it from one thread.
 */
class CaptureTrigger(
    /** Energy at or above this starts [State.MOTION]. */
    private val motionThreshold: Double = 0.04,
    /** Energy below this counts as still. Lower than [motionThreshold], so noise can't flip the state back and forth. */
    private val settleThreshold: Double = 0.015,
    /** How long the picture must stay still before the capture. */
    private val settleMs: Long = 250,
    /** After a capture, frames are ignored this long: the camera's exposure is still coming back from the burst. */
    private val cooldownMs: Long = 300,
) {
    init {
        require(settleThreshold > 0.0 && settleThreshold < motionThreshold) {
            "settleThreshold ($settleThreshold) must be above zero and below motionThreshold ($motionThreshold)"
        }
        require(settleMs >= 0 && cooldownMs >= 0) { "settleMs and cooldownMs can't be negative" }
    }

    enum class State { EMPTY, MOTION, SETTLING, CAPTURE, COOLDOWN }

    var state: State = State.EMPTY
        private set

    private var stillSince = 0L
    private var cooldownUntil = 0L

    /**
     * One preview frame. Returns true when this frame starts a capture; the caller then takes the burst and calls
     * [onCaptureFinished]. Frames that arrive during a capture or its cooldown are ignored.
     */
    fun onFrame(timeMs: Long, energy: Double): Boolean {
        when (state) {
            State.EMPTY -> if (energy >= motionThreshold) state = State.MOTION
            State.MOTION -> if (energy < settleThreshold) {
                state = State.SETTLING
                stillSince = timeMs
                return captureIfSettled(timeMs)
            }
            State.SETTLING -> {
                if (energy >= settleThreshold) {
                    state = State.MOTION
                } else {
                    return captureIfSettled(timeMs)
                }
            }
            State.CAPTURE -> Unit
            State.COOLDOWN -> if (timeMs >= cooldownUntil) {
                // Whatever moved during the capture is judged afresh: the next card may already be on its way.
                state = if (energy >= motionThreshold) State.MOTION else State.EMPTY
            }
        }
        return false
    }

    /**
     * The shutter button or a volume key: captures from any state. Returns false only while a capture is already
     * running, so a double press doesn't take two pictures of one card.
     */
    fun onManualCapture(): Boolean {
        if (state == State.CAPTURE) return false
        state = State.CAPTURE
        return true
    }

    /** The burst is done, or failed. Always call it after a capture, or the trigger stays in [State.CAPTURE]. */
    fun onCaptureFinished(timeMs: Long) {
        if (state != State.CAPTURE) return
        state = State.COOLDOWN
        cooldownUntil = timeMs + cooldownMs
    }

    private fun captureIfSettled(timeMs: Long): Boolean {
        if (timeMs - stillSince < settleMs) return false
        state = State.CAPTURE
        return true
    }
}
