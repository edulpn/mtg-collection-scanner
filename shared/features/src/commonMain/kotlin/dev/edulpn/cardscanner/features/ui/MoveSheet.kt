package dev.edulpn.cardscanner.features.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.edulpn.cardscanner.domain.collection.CollectionState
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.collection.ContainerId
import dev.edulpn.cardscanner.domain.collection.Format
import dev.edulpn.cardscanner.domain.collection.Zone

/** A place copies can go, indented [depth] levels under its folder. */
data class MoveTarget(val container: Container, val depth: Int)

/** Unsorted, then every folder and deck depth-first by name (spec §6.5). [excluding] drops the source. */
fun moveTargets(state: CollectionState, excluding: Set<ContainerId> = emptySet()): List<MoveTarget> {
    val targets = mutableListOf(MoveTarget(Container.Unsorted, 0))
    fun visit(parentId: ContainerId?, depth: Int) {
        state.childrenOf(parentId).forEach { child ->
            targets += MoveTarget(child, depth)
            if (child is Container.Folder) visit(child.id, depth + 1)
        }
    }
    visit(null, 0)
    return targets.filter { it.container.id !in excluding }
}

/** Where copies go: a folder or Unsorted moves at once; a deck first asks which of its zones. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveSheet(title: String, targets: List<MoveTarget>, onMove: (ContainerId, Zone) -> Unit, onDismiss: () -> Unit) {
    var deck by remember { mutableStateOf<Container.Deck?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val chosenDeck = deck
        if (chosenDeck == null) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            LazyColumn {
                items(targets, key = { it.container.id.value }) { target ->
                    ListItem(
                        headlineContent = { Text(target.container.name) },
                        supportingContent = { Text(kindOf(target.container)) },
                        modifier = Modifier
                            .testTag("move-to-${target.container.id.value}")
                            .clickable {
                                when (val container = target.container) {
                                    is Container.Deck -> deck = container
                                    else -> onMove(container.id, Zone.MAIN)
                                }
                            }
                            .padding(start = (16 * target.depth).dp),
                    )
                }
            }
        } else {
            Text(
                "Which part of ${chosenDeck.name}?",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Format.of(chosenDeck.format).zones.forEach { zone ->
                ListItem(
                    headlineContent = { Text(zoneName(zone)) },
                    modifier = Modifier.testTag("zone-${zone.name}").clickable { onMove(chosenDeck.id, zone) },
                )
            }
            TextButton(onClick = { deck = null }, modifier = Modifier.padding(16.dp)) { Text("Back") }
        }
    }
}

fun kindOf(container: Container): String = when (container) {
    Container.Unsorted -> "Unsorted"
    is Container.Folder -> "Folder"
    is Container.Deck -> "${container.format.displayName} deck"
}

fun zoneName(zone: Zone): String = when (zone) {
    Zone.COMMANDER -> "Commander"
    Zone.SIGNATURE_SPELL -> "Signature spell"
    Zone.MAIN -> "Main"
    Zone.SIDEBOARD -> "Sideboard"
    Zone.MAYBEBOARD -> "Maybeboard"
}
