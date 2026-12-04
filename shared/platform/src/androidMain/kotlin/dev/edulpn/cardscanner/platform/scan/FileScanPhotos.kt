package dev.edulpn.cardscanner.platform.scan

import android.graphics.Bitmap
import dev.edulpn.cardscanner.recognition.image.PixelImage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A scan session's photos as JPEG files in a folder of their own under [root], in the app's cache (spec §7.9).
 * [clear] deletes that folder. Card art is Wizards' property, so the photos never leave the app's own storage.
 *
 * The folder's name is new every time: an image loader that caches by path would otherwise show an earlier session's
 * `card-1.jpg` for this session's first card.
 */
class FileScanPhotos(private val root: File, private val io: CoroutineDispatcher) : ScanPhotos {
    private val directory = File(root, UUID.randomUUID().toString())
    private val counter = AtomicInteger()

    private val leftoversCleared = AtomicBoolean(false)

    override suspend fun save(image: PixelImage): String = withContext(io) {
        // What earlier sessions left under the root goes first: a killed app never closed its session.
        if (leftoversCleared.compareAndSet(false, true)) root.listFiles()?.filter { it != directory }?.forEach { it.deleteRecursively() }
        directory.mkdirs()
        val file = File(directory, "card-${counter.incrementAndGet()}.jpg")
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        try {
            val saved = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            check(saved) { "The scan photo could not be saved." }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        file.absolutePath
    }

    override fun clear() {
        directory.deleteRecursively()
    }

    private companion object {
        const val JPEG_QUALITY = 85
    }
}
