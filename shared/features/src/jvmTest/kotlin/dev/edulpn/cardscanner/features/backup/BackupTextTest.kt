@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.features.backup

import dev.edulpn.cardscanner.domain.backup.BackupInfo
import dev.edulpn.cardscanner.domain.backup.StagedBackup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupTextTest {
    private fun backup(copies: Long, containers: Long) = StagedBackup(
        "incoming-x.mtgbackup",
        BackupInfo(1, 1, "0.1.0", Instant.parse("2026-11-01T09:30:00Z"), copies, containers, slots = 0, batches = 0, sha256 = "x"),
    )

    @Test
    fun theRestoreQuestionSaysWhenTheBackupWasMadeAndWhatItHolds() {
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 312 cards in 4 folders and decks. It replaces your whole collection.",
            restoreQuestion(backup(copies = 312, containers = 5)),
        )
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 1 card in 1 folder or deck. It replaces your whole collection.",
            restoreQuestion(backup(copies = 1, containers = 2)),
        )
        assertEquals(
            "It was made on 2026-11-01 09:30 UTC and holds 0 cards in 0 folders and decks. It replaces your whole collection.",
            restoreQuestion(backup(copies = 0, containers = 1)),
        )
    }
}
