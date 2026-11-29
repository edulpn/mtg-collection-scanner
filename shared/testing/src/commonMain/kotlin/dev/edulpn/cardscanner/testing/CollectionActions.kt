package dev.edulpn.cardscanner.testing

import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull

/**
 * One random user action. Indices pick from the current lists (containers, copies, slots, printings, finishes)
 * modulo their size when the action runs, so every generated action is meaningful whatever happened before it.
 */
sealed interface CollectionAction {
    data class Add(val printing: Int, val finish: Int, val target: Int, val count: Int, val zone: Int) : CollectionAction
    data class Move(val copy: Int, val target: Int, val zone: Int) : CollectionAction
    data class Return(val copy: Int) : CollectionAction
    data class Remove(val copy: Int) : CollectionAction
    data class Edit(val copy: Int, val printing: Int, val finish: Int) : CollectionAction
    data class CreateFolder(val parent: Int?) : CollectionAction
    data class CreateDeck(val parent: Int?, val home: Int) : CollectionAction
    data class Delete(val container: Int) : CollectionAction
    data class AddMissing(val deck: Int, val printing: Int, val zone: Int) : CollectionAction
    data class RemoveSlot(val slot: Int) : CollectionAction
    data class Dismantle(val deck: Int, val toFolder: Int?) : CollectionAction
    data class FillMissing(val deck: Int) : CollectionAction
    data class Undo(val back: Int) : CollectionAction
}

private val index = Arb.int(0..50)

val collectionActions: Arb<CollectionAction> = Arb.choice(
    Arb.bind(index, index, index, Arb.int(1..3), index) { p, f, t, c, z -> CollectionAction.Add(p, f, t, c, z) },
    Arb.bind(index, index, index) { c, t, z -> CollectionAction.Move(c, t, z) },
    index.map { CollectionAction.Return(it) },
    index.map { CollectionAction.Remove(it) },
    Arb.bind(index, index, index) { c, p, f -> CollectionAction.Edit(c, p, f) },
    index.orNull(0.5).map { CollectionAction.CreateFolder(it) },
    Arb.bind(index.orNull(0.5), index) { p, h -> CollectionAction.CreateDeck(p, h) },
    index.map { CollectionAction.Delete(it) },
    Arb.bind(index, index, index) { d, p, z -> CollectionAction.AddMissing(d, p, z) },
    index.map { CollectionAction.RemoveSlot(it) },
    Arb.bind(index, index.orNull(0.5)) { d, f -> CollectionAction.Dismantle(d, f) },
    index.map { CollectionAction.FillMissing(it) },
    Arb.int(0..3).map { CollectionAction.Undo(it) },
)
