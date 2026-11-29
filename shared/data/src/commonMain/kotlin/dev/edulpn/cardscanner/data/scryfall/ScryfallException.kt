package dev.edulpn.cardscanner.data.scryfall

sealed class ScryfallException(message: String) : Exception(message) {
    class Http(val status: Int, val path: String) : ScryfallException("Scryfall returned HTTP $status for $path")
    class RateLimited(val path: String) : ScryfallException("Scryfall kept rate-limiting $path")
}
