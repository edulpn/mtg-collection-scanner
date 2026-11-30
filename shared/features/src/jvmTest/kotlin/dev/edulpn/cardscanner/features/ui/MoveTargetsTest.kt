package dev.edulpn.cardscanner.features.ui

import dev.edulpn.cardscanner.domain.collection.CollectionEvent.ContainerCreated
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.testing.aDeck
import dev.edulpn.cardscanner.testing.aFolder
import kotlin.test.Test
import kotlin.test.assertEquals

class MoveTargetsTest {
    private val binders = aFolder(1, name = "Binders")
    private val rares = aFolder(2, name = "Rares", parentId = binders.id)
    private val deck = aDeck(1, name = "Atraxa")
    private val state = CollectionState.EMPTY.applyAll(listOf(ContainerCreated(binders), ContainerCreated(rares), ContainerCreated(deck)))

    @Test
    fun unsortedComesFirstThenFoldersAndDecksDepthFirstByName() {
        assertEquals(
            listOf("Unsorted" to 0, "Atraxa" to 0, "Binders" to 0, "Rares" to 1),
            moveTargets(state).map { it.container.name to it.depth },
        )
    }

    @Test
    fun theSourceIsLeftOut() {
        assertEquals(
            listOf("Atraxa", "Binders", "Rares"),
            moveTargets(state, excluding = setOf(ContainerId.UNSORTED)).map { it.container.name },
        )
    }
}
