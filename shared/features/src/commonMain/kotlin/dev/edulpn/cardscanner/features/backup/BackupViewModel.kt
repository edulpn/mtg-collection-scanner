@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.edulpn.cardscanner.domain.backup.BackupError
import dev.edulpn.cardscanner.domain.backup.BackupFolder
import dev.edulpn.cardscanner.domain.backup.BackupNames
import dev.edulpn.cardscanner.domain.backup.BackupOverview
import dev.edulpn.cardscanner.domain.backup.CreateBackup
import dev.edulpn.cardscanner.domain.backup.GetBackupOverview
import dev.edulpn.cardscanner.domain.backup.RestoreBackup
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.formatInstant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class BackupScreenState(
    val overview: BackupOverview,
    /** What is running now; every action is off until it ends. */
    val working: Work? = null,
    /** A backup that passed its checks and waits for the user to confirm the restore. */
    val pendingRestore: StagedBackup? = null,
    val message: String? = null,
) {
    enum class Work { BACKING_UP, READING_BACKUP, RESTORING }
}

/** Settings → Backups (spec §9), and the same actions on the recovery screen. */
class BackupViewModel(
    private val getOverview: GetBackupOverview,
    private val folder: BackupFolder,
    private val createBackup: CreateBackup,
    private val restoreBackup: RestoreBackup,
    private val clock: Clock,
) : ViewModel() {
    private val _state = MutableStateFlow<ViewState<BackupScreenState>>(ViewState.Loading)
    val state: StateFlow<ViewState<BackupScreenState>> = _state.asStateFlow()

    private var working: BackupScreenState.Work? = null
    private var pendingRestore: StagedBackup? = null
    private var message: String? = null

    init {
        viewModelScope.launch { reload() }
    }

    /** The name offered for "Save a copy to…". */
    fun newBackupName(): String = BackupNames.regular(clock.now())

    fun folderPicked(reference: String?) {
        if (reference == null) return
        run(BackupScreenState.Work.READING_BACKUP) {
            folder.choose(reference)
            null
        }
    }

    fun backUpNow() = run(BackupScreenState.Work.BACKING_UP) {
        createBackup.toFolder(CreateBackup.Trigger.MANUAL)
        "Backup saved."
    }

    fun saveCopyTo(reference: String?) {
        if (reference == null) return
        run(BackupScreenState.Work.BACKING_UP) {
            createBackup.toDocument(reference)
            "Copy saved."
        }
    }

    /** Reads and checks the backup. When it passes, the screen asks the user to confirm. */
    fun restoreFrom(source: RestoreBackup.Source) = run(BackupScreenState.Work.READING_BACKUP) {
        pendingRestore = restoreBackup.prepare(source)
        null
    }

    fun restoreFromFile(reference: String?) {
        if (reference != null) restoreFrom(RestoreBackup.Source.Document(reference))
    }

    fun confirmRestore() {
        val backup = pendingRestore ?: return
        run(BackupScreenState.Work.RESTORING) {
            pendingRestore = null
            val info = restoreBackup.restore(backup)
            "Restored the backup from ${formatInstant(info.createdAt)}: ${cardCount(info.copies.toInt())}."
        }
    }

    fun cancelRestore() {
        val backup = pendingRestore ?: return
        pendingRestore = null
        publish()
        viewModelScope.launch { restoreBackup.cancel(backup) }
    }

    fun messageShown() {
        message = null
        publish()
    }

    fun retry() {
        viewModelScope.launch { reload() }
    }

    /** One action at a time. [action] returns the message to show, if any; a failure becomes the message. */
    private fun run(work: BackupScreenState.Work, action: suspend () -> String?) {
        if (working != null) return
        working = work
        publish()
        viewModelScope.launch {
            try {
                action()?.let { message = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BackupError) {
                message = e.message
            } catch (e: Exception) { // a platform failure no use case wrapped: say so, never crash the screen
                message = "That didn't work (${e.message ?: "unknown error"}). Try again."
            } finally {
                working = null
            }
            reload()
        }
    }

    private suspend fun reload() {
        _state.value = try {
            ViewState.Loaded(BackupScreenState(getOverview(), working, pendingRestore, message))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ViewState.Error(e)
        }
    }

    /** Shows the in-memory flags on the overview already loaded. */
    private fun publish() {
        val current = _state.value
        if (current is ViewState.Loaded) {
            _state.value = ViewState.Loaded(current.value.copy(working = working, pendingRestore = pendingRestore, message = message))
        }
    }
}
