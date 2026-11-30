package dev.edulpn.cardscanner.domain.collection

import dev.edulpn.cardscanner.domain.catalog.Finish
import dev.edulpn.cardscanner.domain.catalog.PrintingId

/** Domain failures the UI shows with an action the user can take (spec §11.1). */
sealed class CollectionError(message: String) : Exception(message) {
    class InvalidFinish(val printingId: PrintingId, val finish: Finish) :
        CollectionError("That printing doesn't come in ${finish.scryfallName}.")

    class NotFound(what: String) : CollectionError("$what no longer exists.")

    /** The action would break a rule of the collection model; the message says which. */
    class InvalidOperation(reason: String) : CollectionError(reason)

    class UndoConflict(reason: String) : CollectionError("Can't undo this: $reason")

    /** The stored collection doesn't load or breaks a rule of the model. The app then offers a restore (spec §9). */
    class Unreadable(reason: String) : CollectionError("The collection couldn't be opened: $reason")
}
