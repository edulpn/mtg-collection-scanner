package dev.edulpn.cardscanner.platform.camera

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CameraOwnershipTest {
    @Test
    fun aDisposingViewfinderCannotCloseItsReplacement() {
        val ownership = CameraOwnership<Any>()
        val first = ownership.begin(Any())
        val second = ownership.begin(Any())

        assertFalse(ownership.isCurrent(first))
        assertFalse(ownership.end(first.owner))
        assertSame(second.owner, ownership.opening.value?.owner)
        assertTrue(ownership.end(second.owner))
        assertNull(ownership.opening.value)
    }

    @Test
    fun aLateOpenOrPreviewFromAnEarlierAttemptIsStaleEvenForTheSameViewfinder() {
        val ownership = CameraOwnership<Any>()
        val viewfinder = Any()
        val first = ownership.begin(viewfinder)
        val second = ownership.begin(viewfinder)

        assertFalse(ownership.isCurrent(first))
        assertTrue(ownership.isCurrent(second))
        assertTrue(ownership.end(viewfinder))
        assertFalse(ownership.isCurrent(second))
    }
}
