@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.collection.CollectionEvent.CopyAdded
import dev.edulpn.cardscanner.domain.collection.CollectionLedger
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.features.backup.BackupViewModel
import dev.edulpn.cardscanner.features.backup.FilePicker
import dev.edulpn.cardscanner.features.backup.LocalFilePicker
import dev.edulpn.cardscanner.features.recovery.CollectionGate
import dev.edulpn.cardscanner.features.recovery.CollectionHealthViewModel
import dev.edulpn.cardscanner.features.recovery.RecoveryScreen
import dev.edulpn.cardscanner.testing.FakeBackups
import dev.edulpn.cardscanner.testing.FakeClock
import dev.edulpn.cardscanner.testing.InMemoryCollectionStore
import dev.edulpn.cardscanner.testing.SequentialIds
import dev.edulpn.cardscanner.testing.aCopy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class RecoveryUiTest {
    private val store = InMemoryCollectionStore()
    private val clock = FakeClock(Instant.parse("2026-11-30T02:15:00Z"))
    private val ledger = CollectionLedger(store, clock, SequentialIds("batch"))
    private val backups = FakeBackups(store)
    private val oneCard = CollectionState.EMPTY.applyAll(listOf(CopyAdded(aCopy(1))))
    private val backupName = "collection-20261101T000000Z.mtgbackup"

    private val noPicker = object : FilePicker {
        override fun pickBackupFolder(onPicked: (String?) -> Unit) = onPicked(null)
        override fun pickBackupFile(onPicked: (String?) -> Unit) = onPicked(null)
        override fun createBackupFile(suggestedName: String, onPicked: (String?) -> Unit) = onPicked(null)
    }

    @Test
    fun aCollectionThatCannotBeOpenedIsRecoveredByRestoringABackup() = runComposeUiTest {
        store.failLoad = IllegalStateException("Unknown container kind: BOX")
        backups.inFolder[backupName] = backups.content(oneCard, Instant.parse("2026-11-01T00:00:00Z"))
        val health = CollectionHealthViewModel(ledger)
        val backup = BackupViewModel(
            GetBackupOverview(backups.archive, backups.folder, backups.settings),
            backups.folder,
            CreateBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
            RestoreBackup(backups.archive, backups.folder, backups.documents, backups.settings, ledger, clock),
            clock,
        )
        setContent {
            TestHost {
                CompositionLocalProvider(LocalFilePicker provides noPicker) {
                    val state by health.state.collectAsStateWithLifecycle()
                    CollectionGate(
                        state = state,
                        recovery = { error -> RecoveryScreen(error, backup, onRetry = health::retry) },
                    ) { Text("The collection home") }
                }
            }
        }

        waitUntilExactlyOneExists(hasText("The collection couldn't be opened: Unknown container kind: BOX"))
        onNodeWithText("The collection home").assertDoesNotExist()
        waitUntilExactlyOneExists(hasTestTag("restore-$backupName"))
        onNodeWithTag("restore-$backupName").performScrollTo().performClick()
        waitUntilExactlyOneExists(hasText("Restore this backup?"))
        onNodeWithTag("confirm").performClick()

        waitUntilExactlyOneExists(hasText("The collection home"), timeoutMillis = 5_000)
        assertEquals(oneCard, ledger.state.value)
        // The damaged collection was kept on the phone before it was replaced.
        assertEquals(listOf("before-restore-20261130T021500Z.mtgbackup"), backups.staged.keys.toList())
    }
}
