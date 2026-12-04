package dev.edulpn.cardscanner.platform.text

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.image.Region
import dev.edulpn.cardscanner.recognition.regions.TextLine
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ML Kit Text Recognition v2 with the Latin model bundled in the app (spec §4.1): it reads on first launch with no
 * network and no download through Play services.
 */
class MlKitTextReader : TextReader {
    private val recognizer: TextRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override suspend fun read(image: PixelImage): List<TextLine> {
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        val text = recognizer.process(InputImage.fromBitmap(bitmap, 0)).await()
        return text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val left = (box.left.toDouble() / image.width).coerceIn(0.0, 1.0)
            val top = (box.top.toDouble() / image.height).coerceIn(0.0, 1.0)
            val right = (box.right.toDouble() / image.width).coerceIn(0.0, 1.0)
            val bottom = (box.bottom.toDouble() / image.height).coerceIn(0.0, 1.0)
            if (left >= right || top >= bottom) null else TextLine(line.text, Region(left, top, right, bottom), line.confidence.toDouble().coerceIn(0.0, 1.0))
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
    }
}
