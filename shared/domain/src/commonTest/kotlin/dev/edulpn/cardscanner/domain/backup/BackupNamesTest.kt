@file:OptIn(ExperimentalTime::class)

package dev.edulpn.cardscanner.domain.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class BackupNamesTest {
    private val at = Instant.parse("2026-11-30T02:15:09.123Z")

    @Test
    fun namesCarryTheUtcTimeToTheSecond() {
        assertEquals("collection-20261130T021509Z.mtgbackup", BackupNames.regular(at))
        assertEquals("before-restore-20261130T021509Z.mtgbackup", BackupNames.beforeRestore(at))
        assertEquals("incoming-20261130T021509Z.mtgbackup", BackupNames.incoming(at))
        assertEquals("collection-copy-20261130T021509Z.mtgbackup", BackupNames.copy(at))
    }

    @Test
    fun theTimeIsReadBackFromEveryKindOfName() {
        val second = Instant.parse("2026-11-30T02:15:09Z")
        assertEquals(second, BackupNames.createdAt(BackupNames.regular(at)))
        assertEquals(second, BackupNames.createdAt(BackupNames.beforeRestore(at)))
        assertEquals(second, BackupNames.createdAt(BackupNames.copy(at)))
        assertEquals(second, StoredBackup("id", BackupNames.incoming(at), sizeBytes = null).createdAt)
    }

    @Test
    fun namesThisAppDidNotMakeHaveNoTime() {
        assertNull(BackupNames.createdAt("holiday.jpg"))
        assertNull(BackupNames.createdAt("collection-20261130T021509Z (1).mtgbackup"))
        assertNull(BackupNames.createdAt("collection-2026113XT021509Z.mtgbackup"))
        assertNull(BackupNames.createdAt("collection-20261130T021509Z.zip"))
    }

    @Test
    fun newerNamesSortAfterOlderOnes() {
        assertTrue(BackupNames.regular(at) > BackupNames.regular(Instant.parse("2026-11-29T23:59:59Z")))
    }
}
