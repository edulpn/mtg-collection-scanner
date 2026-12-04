package dev.edulpn.cardscanner.platform.camera

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ViewfinderLifecycleTest {
    @Test
    fun leavingTheForegroundClosesTheCameraAndReturningReopensIt() = runTest {
        val started = MutableStateFlow(true)
        val events = mutableListOf<String>()
        val binding = launch {
            runCameraWhileStarted(started, open = { events += "open" }, close = { events += "close" })
        }
        runCurrent()
        assertEquals(listOf("open"), events)

        started.value = false
        runCurrent()
        assertEquals(listOf("open", "close"), events)

        started.value = true
        runCurrent()
        assertEquals(listOf("open", "close", "open"), events)

        binding.cancelAndJoin()
        assertEquals(listOf("open", "close", "open", "close"), events)
    }
}
