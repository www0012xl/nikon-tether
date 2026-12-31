package com.tether.d7100.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tether.d7100.camera.CameraRepository
import com.tether.d7100.camera.ConnectionState
import com.tether.d7100.camera.ShotGroup
import com.tether.d7100.camera.objectsForSave

private const val TAB_CAMERA = 0
private const val TAB_LIBRARY = 1
private const val TAB_TRANSFERS = 2

@Composable
fun AppRoot(repo: CameraRepository) {
    val device by repo.device.collectAsStateWithLifecycle()
    val connection by repo.connection.collectAsStateWithLifecycle()
    val lens by repo.lens.collectAsStateWithLifecycle()
    val objects by repo.objects.collectAsStateWithLifecycle()
    val catalog by repo.catalog.collectAsStateWithLifecycle()
    val transfers by repo.transfers.collectAsStateWithLifecycle()
    val logs by repo.logs.collectAsStateWithLifecycle()
    val storage by repo.storage.collectAsStateWithLifecycle()
    val deviceInfo by repo.deviceInfo.collectAsStateWithLifecycle()
    val saveMode by repo.saveMode.collectAsStateWithLifecycle()
    val savedTotals by repo.savedTotals.collectAsStateWithLifecycle()
    val cameraSettings by repo.cameraSettings.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(TAB_CAMERA) }
    var viewer by remember { mutableStateOf<ViewerTarget?>(null) }
    var saveRequest by remember { mutableStateOf<List<ShotGroup>?>(null) }
    var sheetGroups by remember { mutableStateOf<List<ShotGroup>>(emptyList()) }
    var liveOpen by remember { mutableStateOf(false) }
    var logsOpen by remember { mutableStateOf(false) }
    // the 3D stage entrance animation plays once right after connecting; switching tabs
    // (gallery -> camera) must not replay it, otherwise the GL view looks black for a moment
    var stageIntroPlayed by remember { mutableStateOf(false) }

    val connected = connection is ConnectionState.Connected
    val model = (connection as? ConnectionState.Connected)?.model ?: "Nikon D7100"
    val brand = (connection as? ConnectionState.Connected)?.manufacturer.orEmpty()

    LaunchedEffect(connected) {
        if (!connected) {
            viewer = null
            saveRequest = null
            liveOpen = false
            stageIntroPlayed = false
        }
    }

    BackHandler(enabled = logsOpen) { logsOpen = false }
    BackHandler(enabled = viewer != null) { viewer = null }
    BackHandler(enabled = saveRequest != null) { saveRequest = null }

    Box(
        Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        AnimatedContent(
            targetState = connected,
            transitionSpec = {
                (fadeIn(tween(340)) + scaleIn(initialScale = 0.985f, animationSpec = tween(340))) togetherWith
                    (fadeOut(tween(220)) + scaleOut(targetScale = 1.015f, animationSpec = tween(220)))
            },
            label = "root"
        ) { isConnected ->
            if (!isConnected) {
                ConnectScreen(
                    device = device,
                    connection = connection,
                    onConnect = { repo.connect() },
                    onRescan = {
                        repo.note("重新扫描 USB 设备")
                        repo.refreshDevice()
                    },
                    onDemo = { repo.enterDemoMode() },
                    onOpenLogs = { logsOpen = true }
                )
            } else {
                Box(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            // Any transition involving the camera tab uses a plain cross-fade: the
                            // 3D GL surface cannot follow slide transforms and would smear.
                            if (initialState == TAB_CAMERA || targetState == TAB_CAMERA) {
                                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            } else {
                                val dir = if (targetState > initialState) 1 else -1
                                (slideInHorizontally(
                                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
                                ) { it * dir / 5 } + fadeIn(tween(240))) togetherWith
                                    (slideOutHorizontally(animationSpec = tween(200)) { -it * dir / 6 } + fadeOut(tween(160)))
                            }
                        },
                        label = "tabs"
                    ) { t ->
                        when (t) {
                            TAB_CAMERA -> CameraScreen(
                                model = model,
                                brand = brand,
                                lens = lens,
                                storage = storage,
                                objectCount = objects.size,
                                firmware = deviceInfo?.deviceVersion.orEmpty(),
                                onDisconnect = { repo.disconnect() },
                                onDemoCycleLens = { repo.demoCycleLens() },
                                onOpenLiveView = { liveOpen = true },
                                settings = cameraSettings,
                                onHomeVisible = { repo.setHomePollActive(it) },
                                onOpenLogs = { logsOpen = true },
                                playStageIntro = !stageIntroPlayed,
                                onStageIntroPlayed = { stageIntroPlayed = true },
                                tabActive = tab == TAB_CAMERA
                            )

                            TAB_LIBRARY -> LibraryScreen(
                                objects = objects,
                                catalog = catalog,
                                onRefresh = { repo.refreshCatalog() },
                                onOpenViewer = { groups, index ->
                                    viewer = ViewerTarget(groups, index)
                                },
                                onRequestSave = { groups ->
                                    sheetGroups = groups
                                    saveRequest = groups
                                },
                                repo = repo
                            )

                            else -> TransfersScreen(
                                transfers = transfers,
                                savedTotals = savedTotals,
                                onCancel = { h -> repo.cancelTransfer(h) },
                                onRetry = { h -> repo.retryTransfer(h) },
                                onRetryAll = { repo.retryAllFailed() },
                                onDismiss = { h -> repo.dismissTransfer(h) },
                                onClearFailed = { repo.clearFailedTransfers() },
                                onClearFinished = { repo.clearFinishedTransfers() }
                            )
                        }
                    }

                    BottomTabBar(
                        tab = tab,
                        activeTransfers = transfers.count { it.isActive },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 10.dp),
                        onSelect = { tab = it }
                    )
                }
            }
        }

        // ---- full-screen viewer overlay
        val shownViewer = viewer
        AnimatedVisibility(
            visible = shownViewer != null,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize()
        ) {
            var lastViewer by remember { mutableStateOf<ViewerTarget?>(null) }
            if (shownViewer != null) lastViewer = shownViewer
            val tgt = shownViewer ?: lastViewer
            if (tgt != null) {
                ViewerScreen(
                    target = tgt,
                    repo = repo,
                    transfers = transfers,
                    onBack = { viewer = null },
                    onSave = { objs -> repo.enqueueTransfer(objs) }
                )
            }
        }

        // ---- live view overlay (full screen, above tabs)
        AnimatedVisibility(
            visible = liveOpen,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize()
        ) {
            LiveViewScreen(
                repo = repo,
                lens = lens,
                onClose = {
                    repo.stopLiveView()
                    liveOpen = false
                }
            )
        }

        // ---- batch save sheet (kept above the tab bar and viewer)
        if (sheetGroups.isNotEmpty()) {
            SaveOptionsSheet(
                visible = saveRequest != null,
                groups = sheetGroups,
                preferred = saveMode,
                onDismiss = { saveRequest = null },
                onChoose = { mode ->
                    val objs = objectsForSave(sheetGroups, mode)
                    saveRequest = null
                    if (objs.isNotEmpty()) {
                        repo.setSaveMode(mode)
                        repo.enqueueTransfer(objs)
                        tab = TAB_TRANSFERS
                    }
                }
            )
        }

        // ---- unified operation log sheet (top-most overlay, animated up from the bottom)
        LogSheet(visible = logsOpen, logs = logs, onClose = { logsOpen = false })
    }
}

private data class TabItem(val label: String, val icon: ImageVector)

private val tabs = listOf(
    TabItem("相机", Icons.Rounded.CameraAlt),
    TabItem("图库", Icons.Rounded.PhotoLibrary),
    TabItem("传输", Icons.Rounded.SwapVert)
)

@Composable
private fun BottomTabBar(
    tab: Int,
    activeTransfers: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit
) {
    val shape = RoundedCornerShape(33.dp)
    Box(
        modifier = modifier
            .padding(horizontal = 22.dp)
            .widthIn(max = ContentMaxWidth)
            .fillMaxWidth()
            .height(64.dp)
            .shadow(
                elevation = 20.dp,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.14f)
            )
            .clip(shape)
            .background(Card)
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val count = tabs.size
            val itemWidth = maxWidth / count
            val offset by animateDpAsState(
                targetValue = itemWidth * tab,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
                label = "tabIndicator"
            )
            // sliding pill (lambda offset keeps the slide on the layout phase only)
            Box(
                Modifier
                    .offset { IntOffset(offset.roundToPx(), 0) }
                    .padding(6.dp)
                    .width(itemWidth - 12.dp)
                    .fillMaxHeight()
                    .background(Ink, RoundedCornerShape(27.dp))
            )
            Row(Modifier.fillMaxSize()) {
                tabs.forEachIndexed { i, item ->
                    val selected = i == tab
                    val fg by animateColorAsState(
                        targetValue = if (selected) Color.White else Sub,
                        animationSpec = tween(220),
                        label = "tabFg"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(i) },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = item.label,
                                    tint = fg,
                                    modifier = Modifier.size(21.dp)
                                )
                                if (i == TAB_TRANSFERS && activeTransfers > 0) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 6.dp, y = (-4).dp)
                                            .size(8.dp)
                                            .background(if (selected) Color.White else Blue, CircleShape)
                                    )
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = item.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = fg
                            )
                        }
                    }
                }
            }
        }
    }
}
