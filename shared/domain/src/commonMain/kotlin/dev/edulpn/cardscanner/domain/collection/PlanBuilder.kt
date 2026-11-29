package dev.edulpn.cardscanner.domain.collection

/** Builds one batch step by step against a working state, so every event is checked against the state it applies to. */
internal class PlanBuilder(start: CollectionState, private val ids: IdGenerator) {
    var state: CollectionState = start
        private set
    private val emitted = mutableListOf<CollectionEvent>()
    val events: List<CollectionEvent> get() = emitted

    fun emit(event: CollectionEvent) {
        state = state.apply(event)
        emitted += event
    }

    fun newId(): String = ids.next()
}

/** Runs [build] from [start] and returns the events it emitted: the usual body of a ledger plan. */
internal fun plan(start: CollectionState, ids: IdGenerator, build: PlanBuilder.() -> Unit): List<CollectionEvent> =
    PlanBuilder(start, ids).apply(build).events
