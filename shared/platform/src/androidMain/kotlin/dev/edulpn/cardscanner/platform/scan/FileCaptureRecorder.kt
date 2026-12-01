package dev.edulpn.cardscanner.platform.scan

import android.graphics.Bitmap
import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Debug builds only: writes each capture's picture and what was read from it into [directory], as
 * `capture-<time>.jpg` and `capture-<time>.json`. Pull them with adb to make clue fixtures (spec §11.2). The JSON
 * holds text and numbers only and can be committed; the pictures show card art and stay local.
 */
class FileCaptureRecorder(private val directory: File, private val io: CoroutineDispatcher) : CaptureRecorder {
    override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) = withContext(io) {
        directory.mkdirs()
        val name = "capture-${System.currentTimeMillis()}"
        val bitmap = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
        File(directory, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        File(directory, "$name.json").writeText(json(image, lines, recognition).toString(1))
    }

    private fun json(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition): JSONObject {
        val extraction = recognition.extraction
        val reading = recognition.reading
        return JSONObject()
            .put("width", image.width)
            .put("height", image.height)
            .put(
                "lines",
                JSONArray(
                    lines.sortedWith(compareBy({ it.box.top }, { it.box.left })).map { line ->
                        JSONObject()
                            .put("text", line.text)
                            .put("confidence", line.confidence)
                            .put("box", JSONArray(listOf(line.box.left, line.box.top, line.box.right, line.box.bottom)))
                    },
                ),
            )
            .put("template", extraction?.template?.id)
            .put("upsideDown", extraction?.upsideDown)
            .put("nameText", extraction?.clues?.name?.text)
            .put("set", extraction?.clues?.collector?.setCode?.value)
            .put("number", extraction?.clues?.collector?.collectorNumber?.value)
            .put("language", extraction?.clues?.collector?.language?.code)
            .put("autoAccept", reading.autoAccept)
            .put("confidence", reading.confidence)
            .put(
                "candidates",
                JSONArray(
                    reading.candidates.map { candidate ->
                        JSONObject()
                            .put("name", candidate.printing.name)
                            .put("set", candidate.printing.setCode.value)
                            .put("number", candidate.printing.collectorNumber.value)
                            .put("score", candidate.score)
                    },
                ),
            )
    }

    private companion object {
        const val JPEG_QUALITY = 85
    }
}
