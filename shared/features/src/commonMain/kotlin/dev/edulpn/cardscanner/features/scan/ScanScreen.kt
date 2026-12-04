package dev.edulpn.cardscanner.features.scan

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.edulpn.cardscanner.domain.collection.Container
import dev.edulpn.cardscanner.domain.scan.CameraStatus
import dev.edulpn.cardscanner.domain.scan.FrameArea
import dev.edulpn.cardscanner.domain.scan.OffListChoice
import dev.edulpn.cardscanner.domain.scan.ScanIntent
import dev.edulpn.cardscanner.features.ui.CardImage
import dev.edulpn.cardscanner.features.ui.CenteredMessage
import dev.edulpn.cardscanner.features.ui.ConfirmDialog
import dev.edulpn.cardscanner.features.ui.ErrorMessage
import dev.edulpn.cardscanner.features.ui.ScreenMessage
import dev.edulpn.cardscanner.features.ui.ViewState
import dev.edulpn.cardscanner.features.ui.cardCount
import dev.edulpn.cardscanner.features.ui.finishName

/** The scan screen (spec §5.8): the viewfinder with its guide, the shutter, and the tray of what was scanned. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ScanScreen(viewModel: ScanViewModel, onDone: () -> Unit) {
    val host = LocalCameraHost.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val loaded = (state as? ViewState.Loaded)?.value
    ScreenMessage(loaded?.message, viewModel::messageShown)

    var granted by remember { mutableStateOf(host.hasCameraAccess()) }
    LaunchedEffect(host) {
        if (!granted) host.requestCameraAccess { granted = it }
    }
    // Volume keys scan, so the root holds the focus whenever no dialog or sheet has it.
    val focus = remember { FocusRequester() }
    // A held key repeats its key-down: only the press itself scans, so a long press is still one card. The host
    // says which key-downs are repeats where the platform knows; the keys that are down are also kept here, for
    // hosts that can't tell. A key let go while a dialog had the keys stays here until it is pressed again, which
    // costs that key's next press and nothing else.
    val heldKeys = remember { mutableSetOf<Key>() }
    // The user may come back from the system settings with the camera allowed. Coming back from anywhere, the
    // focus is taken again, and a key let go while the app was away isn't waited for.
    LifecycleResumeEffect(host) {
        granted = host.hasCameraAccess()
        heldKeys.clear()
        runCatching { focus.requestFocus() }
        onPauseOrDispose {}
    }

    var undoing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val needsReview = loaded?.needsReview ?: 0
    val capturing = loaded?.capturing == true
    fun leaveNow(current: ScanState?) {
        if ((current?.needsReview ?: 0) > 0) leaving = true else onDone()
    }
    // The card being read isn't in the tray yet, and leaving now would drop it without a word: leaving waits for it.
    var leaveAfterCapture by remember { mutableStateOf(false) }
    fun leave() {
        // The shutter updates this state before the screen has recomposed.
        val current = (viewModel.state.value as? ViewState.Loaded)?.value
        if (current?.capturing == true) {
            // A message still showing from before is no reason to stay: only one this capture leaves is.
            viewModel.messageShown()
            leaveAfterCapture = true
        } else {
            leaveAfterCapture = false
            leaveNow(current)
        }
    }
    BackHandler(onBack = ::leave)
    LaunchedEffect(capturing, leaveAfterCapture) {
        val current = (viewModel.state.value as? ViewState.Loaded)?.value
        if (leaveAfterCapture && current?.capturing != true) {
            leaveAfterCapture = false
            // A capture that failed left a message and no card: the user stays to read it, and to scan again.
            if (current?.message == null) leaveNow(current)
        }
    }

    val overlay = loaded != null && (loaded.open != null || loaded.asksAboutOffListCards || undoing || leaving)
    LaunchedEffect(overlay, granted) {
        if (!overlay) runCatching { focus.requestFocus() }
    }
    val canScan = granted && loaded?.camera == CameraStatus.Ready

    Scaffold(
        modifier = Modifier
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.key == Key.VolumeUp || event.key == Key.VolumeDown) {
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            val wasUp = heldKeys.add(event.key)
                            if (wasUp && !host.isKeyRepeat(event) && canScan) viewModel.capture()
                        }
                        KeyEventType.KeyUp -> heldKeys.remove(event.key)
                    }
                    true
                } else {
                    false
                }
            },
        topBar = {
            TopAppBar(
                title = { Text(loaded?.let(::scanTitle).orEmpty()) },
                navigationIcon = { TextButton(onClick = ::leave, modifier = Modifier.testTag("scan-done")) { Text("Done") } },
                actions = {
                    if (loaded != null && loaded.committed > 0) {
                        TextButton(onClick = { undoing = true }, modifier = Modifier.testTag("undo-last")) { Text("Undo last…") }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                ViewState.Loading, ViewState.Empty -> CenteredMessage("Starting…", showProgress = true)
                is ViewState.Error -> ErrorMessage(current.error, onRetry = viewModel::retry)
                is ViewState.Loaded -> ScanContent(current.value, host, granted, viewModel, onAskCamera = { host.requestCameraAccess { granted = it } })
            }
        }
    }

    if (loaded != null) {
        if (undoing) {
            UndoLastDialog(
                committed = loaded.committed,
                onPick = {
                    if (undoing) {
                        undoing = false
                        viewModel.undoLast(it)
                    }
                },
                onDismiss = { undoing = false },
            )
        }
        if (loaded.asksAboutOffListCards) {
            OffListDialog(onAnswer = viewModel::answerOffList)
        }
        loaded.open?.let { open ->
            key(open.card.item.id) {
                CardSheet(
                    open = open,
                    onChoose = { viewModel.choose(open.card.item.id, it) },
                    onSearch = viewModel::search,
                    onEdit = { viewModel.edit(open.card.item.id, it) },
                    onRemove = { viewModel.remove(open.card.item.id) },
                    onForget = { viewModel.forget(open.card.item.id) },
                    onDismiss = viewModel::close,
                )
            }
        }
    }
    if (leaving) {
        ConfirmDialog(
            title = "Leave these cards?",
            text = (if (needsReview == 1) "1 card still needs review. It isn't" else "$needsReview cards still need review. They aren't") +
                " in the collection, and leaving drops " + (if (needsReview == 1) "it." else "them."),
            confirmLabel = "Leave",
            onConfirm = {
                leaving = false
                onDone()
            },
            onDismiss = { leaving = false },
        )
    }
}

private fun scanTitle(state: ScanState): String {
    val name = if (state.target is Container.Unsorted) "Collection" else state.target.name
    return when (state.intent) {
        ScanIntent.NEW_CARDS -> "Scan into $name"
        ScanIntent.ALREADY_LOGGED -> "Already logged: $name"
    }
}

@Composable
private fun ScanContent(state: ScanState, host: CameraHost, granted: Boolean, viewModel: ScanViewModel, onAskCamera: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (granted) {
                Viewfinder(state, host, onZoom = viewModel::zoomBy)
            } else {
                CameraDenied(host, onAskCamera)
            }
        }
        Button(
            onClick = viewModel::capture,
            enabled = granted && state.camera == CameraStatus.Ready && !state.capturing,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("shutter"),
        ) { Text(if (state.capturing) "Scanning…" else "Scan") }
        Tray(state, onOpen = { viewModel.open(it.item.id) }, onCycleFinish = { viewModel.cycleFinish(it.item.id) })
    }
}

@Composable
private fun CameraDenied(host: CameraHost, onAskCamera: () -> Unit) {
    Column(
        Modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Card Scanner needs the camera to scan cards.", style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onAskCamera, modifier = Modifier.testTag("allow-camera")) { Text("Allow camera") }
        OutlinedButton(onClick = host::openAppSettings) { Text("Open settings") }
    }
}

@Composable
private fun Viewfinder(state: ScanState, host: CameraHost, onZoom: (Float) -> Unit) {
    Box(
        Modifier
            .aspectRatio(3f / 4f)
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ -> if (zoom != 1f) onZoom(zoom) }
            },
    ) {
        host.Viewfinder(Modifier.fillMaxSize())
        Guide(state.guide)
        when (val camera = state.camera) {
            CameraStatus.Starting -> Text("Starting the camera…", Modifier.align(Alignment.Center), color = Color.White)
            is CameraStatus.Unavailable -> Text(
                camera.reason,
                Modifier.align(Alignment.Center).padding(24.dp).testTag("camera-unavailable"),
                color = Color.White,
            )
            CameraStatus.Ready -> Unit
        }
    }
}

/** The guide the card has to fill: its outline, with everything outside it dimmed. */
@Composable
private fun Guide(guide: FrameArea) {
    Canvas(Modifier.fillMaxSize()) {
        val topLeft = Offset((guide.left * size.width).toFloat(), (guide.top * size.height).toFloat())
        val frame = Size(((guide.right - guide.left) * size.width).toFloat(), ((guide.bottom - guide.top) * size.height).toFloat())
        val corner = CornerRadius(12.dp.toPx())
        val dim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(Offset.Zero, size))
            addRoundRect(RoundRect(Rect(topLeft, frame), corner))
        }
        drawPath(dim, Color.Black.copy(alpha = 0.5f))
        drawRoundRect(Color.White, topLeft, frame, corner, Stroke(width = 2.dp.toPx()))
    }
}

@Composable
private fun Tray(state: ScanState, onOpen: (TrayCard) -> Unit, onCycleFinish: (TrayCard) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        if (state.cards.isEmpty()) {
            Text(
                "Fit the card in the frame and tap Scan. The volume keys scan too. Pinch to zoom.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            Text(
                cardCount(state.cards.size) + if (state.needsReview > 0) " · ${state.needsReview} needs review" else "",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.cards, key = { it.item.id.value }) { card ->
                    TrayCardView(card, onOpen = { onOpen(card) }, onCycleFinish = { onCycleFinish(card) })
                }
            }
        }
    }
}

@Composable
private fun TrayCardView(card: TrayCard, onOpen: () -> Unit, onCycleFinish: () -> Unit) {
    val item = card.item
    val printing = item.printing
    Column(
        Modifier.width(96.dp).clickable(onClick = onOpen).testTag("tray-${item.id.value}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CardImage(card.image, card.name, Modifier.width(72.dp))
        Text(card.name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (printing != null) {
            Text("${printing.setCode.value.uppercase()} ${printing.collectorNumber.value}", style = MaterialTheme.typography.labelSmall)
        }
        Text(
            trayStatusLabel(item.status),
            style = MaterialTheme.typography.labelSmall,
            color = if (item.status.isCommitted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        if (printing != null && item.finish != null) {
            AssistChip(onClick = onCycleFinish, label = { Text(finishName(item.finish!!)) }, modifier = Modifier.testTag("finish-${item.id.value}"))
        }
    }
}

@Composable
private fun OffListDialog(onAnswer: (OffListChoice) -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Not on this deck's list") },
        text = { Text("This card isn't on the deck's list. What should happen to cards like it for the rest of this scan?") },
        confirmButton = {
            TextButton(onClick = { onAnswer(OffListChoice.ADD_TO_MAIN) }, modifier = Modifier.testTag("off-list-add")) { Text("Add to the deck") }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(OffListChoice.SEND_HOME) }, modifier = Modifier.testTag("off-list-home")) {
                Text("Send to the deck's home")
            }
        },
    )
}
