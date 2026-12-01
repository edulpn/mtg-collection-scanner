package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.recognition.image.PixelImage

/**
 * The photos of one scan session (spec §7.9): each captured card's picture is kept while the session lasts, so the
 * tray can show it next to a card that needs review, and all of them are deleted when the session ends.
 */
interface ScanPhotos {
    /** Saves [image] and returns a reference an image loader can show: a file path on Android. */
    suspend fun save(image: PixelImage): String

    /** Deletes every photo of the session. */
    fun clear()
}
