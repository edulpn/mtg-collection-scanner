package dev.edulpn.cardscanner.platform.text

import dev.edulpn.cardscanner.recognition.image.PixelImage
import dev.edulpn.cardscanner.recognition.regions.TextLine

/** Reads the text in a picture (spec §4.1). On Android this is ML Kit with its bundled Latin model. */
interface TextReader {
    /** Every line of text found in [image], in no particular order. Empty when there is none. Throws when the engine fails. */
    suspend fun read(image: PixelImage): List<TextLine>
}
