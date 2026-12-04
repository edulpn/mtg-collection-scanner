package dev.edulpn.cardscanner.platform.scan

import dev.edulpn.cardscanner.recognition.CardRecognizer
import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine

/**
 * Keeps what each capture read, so clue fixtures can be made from real cards (spec §11.2). Only debug builds record;
 * everywhere else this is [None].
 */
interface CaptureRecorder {
    suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition)

    object None : CaptureRecorder {
        override suspend fun record(image: PixelImage, lines: List<TextLine>, recognition: CardRecognizer.Recognition) = Unit
    }
}
