package dev.edulpn.cardscanner.data.catalog

import okio.FileSystem
import okio.Path
import kotlin.random.Random

/** A fresh directory under the system temp dir; SQLite needs real files. */
fun newTempDirectory(): Path {
    val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "cardscanner-test-${Random.nextLong().toULong()}"
    FileSystem.SYSTEM.createDirectories(dir)
    return dir
}
