package dev.edulpn.cardscanner.features.catalog

import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.edulpn.cardscanner.domain.catalog.InstallProgress
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.testing.aCatalogMeta
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class CatalogGateUiTest {
    @Test
    fun aBackgroundUpdateKeepsTheContentAndWhateverItRemembers() = runComposeUiTest {
        val meta = aCatalogMeta()
        var state by mutableStateOf<ViewState<CatalogStatus>>(ViewState.Loaded(CatalogStatus.Ready(meta)))
        var disposals = 0
        setContent {
            CatalogGate(state, onDownload = {}, onRetry = {}) {
                DisposableEffect(Unit) { onDispose { disposals++ } }
                Text("content")
            }
        }
        waitForIdle()

        state = ViewState.Loaded(CatalogStatus.Installing(InstallProgress.Downloading(1, 2), meta))
        waitForIdle()
        state = ViewState.Loaded(CatalogStatus.Ready(meta))
        waitForIdle()

        onNodeWithText("content").assertExists()
        assertEquals(0, disposals, "the content, and with it the navigation back stack, was thrown away")
    }
}
