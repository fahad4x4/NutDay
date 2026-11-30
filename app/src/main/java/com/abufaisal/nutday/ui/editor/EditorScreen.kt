@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.abufaisal.nutday.ui.editor

import android.animation.ValueAnimator
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.abufaisal.nutday.R
import com.abufaisal.nutday.domain.motion.CameraPath
import com.abufaisal.nutday.domain.model.LabelColor
import com.abufaisal.nutday.domain.model.LabelFont
import com.abufaisal.nutday.domain.model.LabelStyle
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.overlay.FontProvider
import com.abufaisal.nutday.overlay.OverlayRenderer
import com.abufaisal.nutday.overlay.StickerCatalog
import com.abufaisal.nutday.overlay.StickerRenderer
import com.abufaisal.nutday.overlay.StickerCategory
import com.abufaisal.nutday.overlay.StickerSpec
import com.abufaisal.nutday.stickers.ImportedSticker
import com.abufaisal.nutday.stickers.ImportedStickerRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import com.abufaisal.nutday.stickers.StickerKind
import com.abufaisal.nutday.stickers.SvgArtwork
import com.abufaisal.nutday.ui.theme.BrandInk
import com.abufaisal.nutday.ui.theme.BrandYellow
import com.abufaisal.nutday.ui.theme.Dimens
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    onBack: () -> Unit,
    onExport: (Long) -> Unit,
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val player = remember { ExoPlayer.Builder(context).build() }
    val renderer = remember { OverlayRenderer(context, viewModel::importedArtwork, viewModel::importedFlipbook) }
    val snackbar = remember { SnackbarHostState() }
    var positionMs by remember { mutableLongStateOf(0L) }
    var isPlaying by remember { mutableStateOf(false) }
    var showTrash by remember { mutableStateOf(false) }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importStickerZip)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::importStickerFolder)
    }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                positionMs = newPosition.positionMs.coerceAtLeast(0L)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    val shot = state.selectedShotWindow
    DisposableEffect(shot?.startMs, shot?.endMs, state.project?.videoPath) {
        val project = state.project
        val currentShot = shot
        if (project != null && currentShot != null) {
            val mediaItem = MediaItem.Builder()
                .setUri(Uri.fromFile(File(project.videoPath)))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(currentShot.startMs)
                        .setEndPositionMs(currentShot.endMs)
                        .build(),
                )
                .build()
            player.setMediaItem(mediaItem)
            player.prepare()
            // The movie plays a shot at SHOT_PLAYBACK_SPEED, so the preview does too; otherwise the
            // editor would feel faster than the exported file.
            player.setPlaybackSpeed(TimingConfig.SHOT_PLAYBACK_SPEED)
            player.pause()
            player.seekTo(0)
            positionMs = 0
        }
        onDispose { player.pause() }
    }

    // Player.Listener (above) drives isPlaying and discrete position changes; this lightweight
    // poll only runs while playing so the scrubber keeps moving without a constant 33 ms loop.
    LaunchedEffect(player, isPlaying) {
        while (isActive && isPlaying) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            delay(33)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is EditorEvent.OpenExport -> onExport(event.projectId)
                is EditorEvent.Message -> snackbar.showSnackbar(resources.getString(event.resId))
            }
        }
    }

    BackHandler(enabled = state.sheet != EditorSheet.NONE) {
        viewModel.closeSheet()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
    ) { padding ->
        if (state.loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.CircularProgressIndicator(color = BrandYellow)
            }
        } else if (state.project == null || state.timeline == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(state.errorRes ?: R.string.editor_missing_project))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                EditorTopBar(
                    onBack = onBack,
                    onExport = viewModel::requestExport,
                )
                PreviewArea(
                    state = state,
                    player = player,
                    renderer = renderer,
                    positionMs = positionMs,
                    showTrash = showTrash,
                    onShowTrash = { showTrash = it },
                    onPause = { player.pause() },
                    viewModel = viewModel,
                    reducedMotion = reducedMotion,
                    isPlaying = isPlaying,
                    modifier = Modifier.weight(1f),
                )
                ShotTabs(
                    state = state,
                    onSelect = viewModel::selectShot,
                )
                EditorToolbar(
                    state = state,
                    onAddLabel = viewModel::addLabel,
                    onAddSticker = viewModel::openStickerPicker,
                    onDuplicate = viewModel::duplicateSelected,
                    onDelete = viewModel::deleteSelected,
                    onToggleTracking = viewModel::toggleSelectedCameraTracking,
                    onUndo = viewModel::undo,
                    onRedo = viewModel::redo,
                )
                PlaybackBar(
                    player = player,
                    positionMs = positionMs,
                    isPlaying = isPlaying,
                    shotDurationMs = shot?.let { it.endMs - it.startMs } ?: 0L,
                    onPositionChange = { positionMs = it },
                )
            }
        }
    }

    if (state.sheet == EditorSheet.LABEL) {
        LabelEditorSheet(
            overlay = state.selectedOverlay,
            onDismiss = viewModel::closeSheet,
            onLabelChange = viewModel::updateLabel,
        )
    }
    if (state.sheet == EditorSheet.STICKER) {
        StickerPickerSheet(
            state = state,
            onDismiss = viewModel::closeSheet,
            onPickBuiltin = viewModel::addSticker,
            onPickImported = viewModel::addImportedSticker,
            onPreview = viewModel::previewSticker,
            onTint = viewModel::setStickerTint,
            artworkProvider = viewModel::importedArtwork,
            flipbookProvider = viewModel::importedFlipbook,
            onEnsureArtwork = viewModel::ensureStickerArt,
            onImportZip = {
                zipPicker.launch(arrayOf("application/zip", "application/octet-stream"))
            },
            onImportFolder = { folderPicker.launch(null) },
        )
    }
    state.stickerPreviewKey?.let { key ->
        StickerAnimationDialog(
            key = key,
            state = state,
            artworkProvider = viewModel::importedArtwork,
            flipbookProvider = viewModel::importedFlipbook,
            onEnsureArtwork = viewModel::ensureStickerArt,
            onDismiss = viewModel::dismissStickerPreview,
        )
    }
}

@Composable
private fun EditorTopBar(onBack: () -> Unit, onExport: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(Dimens.MinTouchTarget)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        Text(
            text = stringResource(R.string.editor_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = onExport,
            colors = ButtonDefaults.buttonColors(
                containerColor = BrandYellow,
                contentColor = BrandInk,
            ),
        ) {
            Text(stringResource(R.string.export))
        }
    }
}

@Composable
private fun PreviewArea(
    state: EditorUiState,
    player: ExoPlayer,
    renderer: OverlayRenderer,
    positionMs: Long,
    showTrash: Boolean,
    onShowTrash: (Boolean) -> Unit,
    onPause: () -> Unit,
    viewModel: EditorViewModel,
    reducedMotion: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    val latestOverlays by rememberUpdatedState(state.overlays)
    val latestShot by rememberUpdatedState(state.selectedShot)
    val latestTimeline by rememberUpdatedState(state.timeline)
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestCameraPath by rememberUpdatedState(state.project?.cameraPath)
    val latestTracking by rememberUpdatedState(state.cameraTrackingEnabled)
    val previewDescription = stringResource(R.string.editor_preview_description, positionMs / 1000f)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.ScreenHorizontal, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight)
        Box(
            modifier = Modifier
                .size(side)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        this.player = player
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { it.player = player },
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = previewDescription },
            )
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(state.selectedShot) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val candidate = hitTest(
                                x = down.position.x / size.width,
                                y = down.position.y / size.height,
                                overlays = latestOverlays,
                                shotIndex = latestShot,
                                renderer = renderer,
                                timeline = latestTimeline,
                                localTimeMs = latestPositionMs,
                                cameraPath = latestCameraPath,
                                cameraTrackingEnabled = latestTracking,
                            )
                            if (candidate == null) {
                                viewModel.selectOverlay(null)
                                return@awaitEachGesture
                            }
                            viewModel.selectOverlay(candidate.id)
                            onPause()
                            var began = false
                            var currentX = candidate.x
                            var currentY = candidate.y
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                val rotation = event.calculateRotation()
                                if (!began && (pan != Offset.Zero || zoom != 1f || rotation != 0f)) {
                                    viewModel.beginOverlayGesture(candidate.id)
                                    began = true
                                    onShowTrash(true)
                                }
                                if (began) {
                                    viewModel.transformOverlay(
                                        id = candidate.id,
                                        dx = pan.x / size.width,
                                        dy = pan.y / size.height,
                                        zoom = zoom,
                                        rotation = rotation,
                                    )
                                    currentX += pan.x / size.width
                                    currentY += pan.y / size.height
                                    event.changes.forEach { it.consume() }
                                }
                            }
                            if (began) {
                                onShowTrash(false)
                                viewModel.endOverlayGesture(
                                    deleteOverlay = currentX in 0.25f..0.75f && currentY > 0.8f,
                                )
                            }
                        }
                    },
            ) {
                renderer.setStory(
                    timeline = state.timeline,
                    overlays = state.overlays,
                    storyDurationMs = state.timeline?.durationMs ?: 0L,
                    watermarkEnabled = false,
                    reducedMotion = reducedMotion,
                    cameraPath = state.project?.cameraPath,
                    cameraTrackingEnabled = state.cameraTrackingEnabled,
                )
                drawIntoCanvas { canvas ->
                    renderer.drawShotPreview(
                        canvas = canvas.nativeCanvas,
                        shotIndex = state.selectedShot,
                        // The player reports source time; the overlay lives on the composition
                        // clock, which runs 1/speed slower than the source.
                        localTimeMs = (positionMs / TimingConfig.SHOT_PLAYBACK_SPEED).toLong(),
                        width = size.width.toInt(),
                        height = size.height.toInt(),
                        animate = isPlaying,
                    )
                }
                val selected = state.selectedOverlay
                if (selected != null) {
                    val offset = renderer.cameraOffsetAt(
                        shotIndex = state.selectedShot,
                        localTimeMs = positionMs,
                        overlay = selected,
                    )
                    val bounds = renderer.overlayBounds(selected, offset)
                    drawRoundRect(
                        color = BrandYellow,
                        topLeft = Offset(bounds[0] * size.width, bounds[1] * size.height),
                        size = Size(bounds[2] * size.width, bounds[3] * size.height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()),
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(12f, 8f),
                            ),
                        ),
                    )
                }
            }
            if (showTrash) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 18.dp)
                        .size(78.dp)
                        .clip(CircleShape)
                        .background(Color(0xCCE4665C)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.trash_zone_description),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

private fun hitTest(
    x: Float,
    y: Float,
    overlays: List<Overlay>,
    shotIndex: Int,
    renderer: OverlayRenderer,
    timeline: StoryTimeline?,
    localTimeMs: Long,
    cameraPath: CameraPath?,
    cameraTrackingEnabled: Boolean,
): Overlay? {
    renderer.setStory(
        timeline = timeline,
        overlays = overlays,
        watermarkEnabled = false,
        cameraPath = cameraPath,
        cameraTrackingEnabled = cameraTrackingEnabled,
    )
    return overlays.asReversed().firstOrNull { overlay ->
        if (overlay.shotIndex != shotIndex) return@firstOrNull false
        val offset = renderer.cameraOffsetAt(shotIndex, localTimeMs, overlay)
        val bounds = renderer.overlayBounds(overlay, offset)
        x >= bounds[0] - 0.02f && x <= bounds[0] + bounds[2] + 0.02f &&
            y >= bounds[1] - 0.02f && y <= bounds[1] + bounds[3] + 0.02f
    }
}

@Composable
private fun ShotTabs(state: EditorUiState, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.ScreenHorizontal, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(3) { index ->
            val selected = state.selectedShot == index
            val description = stringResource(R.string.shot_tab_description, index + 1)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
                        else MaterialTheme.colorScheme.surfaceContainer,
                    )
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) BrandYellow else Color.Transparent,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .clickable { onSelect(index) }
                    .padding(6.dp)
                    .semantics { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black),
                ) {
                    val thumb = state.shotThumbnails.getOrNull(index)
                    if (thumb != null) {
                        androidx.compose.foundation.Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.shot_tab, index + 1),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) BrandYellow else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EditorToolbar(
    state: EditorUiState,
    onAddLabel: () -> Unit,
    onAddSticker: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onToggleTracking: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Dimens.ScreenHorizontal),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ToolButton(
            icon = { Icon(Icons.Rounded.TextFields, contentDescription = null) },
            label = stringResource(R.string.add_label),
            onClick = onAddLabel,
        )
        ToolButton(
            icon = { Icon(Icons.Rounded.EmojiEmotions, contentDescription = null) },
            label = stringResource(R.string.add_sticker),
            onClick = onAddSticker,
        )
        ToolButton(
            icon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
            label = stringResource(R.string.duplicate),
            enabled = state.selectedOverlay != null,
            onClick = onDuplicate,
        )
        ToolButton(
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
            label = stringResource(R.string.delete),
            enabled = state.selectedOverlay != null,
            onClick = onDelete,
        )
        ToolButton(
            icon = {
                Icon(
                    imageVector = if (state.selectedOverlay?.trackCamera == true) {
                        Icons.Rounded.Link
                    } else {
                        Icons.Rounded.LinkOff
                    },
                    contentDescription = null,
                )
            },
            label = if (state.selectedOverlay?.trackCamera == true) {
                stringResource(R.string.track_camera_on)
            } else {
                stringResource(R.string.track_camera_off)
            },
            enabled = state.selectedOverlay != null && state.cameraTrackingEnabled,
            onClick = onToggleTracking,
        )
        ToolButton(
            icon = { Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null) },
            label = stringResource(R.string.undo),
            enabled = state.canUndo,
            onClick = onUndo,
        )
        ToolButton(
            icon = { Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = null) },
            label = stringResource(R.string.redo),
            enabled = state.canRedo,
            onClick = onRedo,
        )
    }
}

@Composable
private fun ToolButton(
    icon: @Composable () -> Unit,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = Dimens.MinTouchTarget),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Text(text = label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun PlaybackBar(
    player: ExoPlayer,
    positionMs: Long,
    isPlaying: Boolean,
    shotDurationMs: Long,
    onPositionChange: (Long) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                if (isPlaying) {
                    player.pause()
                } else {
                    if (positionMs >= shotDurationMs - 40) player.seekTo(0)
                    player.play()
                }
            },
            modifier = Modifier.size(Dimens.MinTouchTarget),
        ) {
            Icon(
                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = stringResource(if (isPlaying) R.string.pause else R.string.play),
            )
        }
        Slider(
            value = positionMs.coerceIn(0L, shotDurationMs.coerceAtLeast(1L)).toFloat(),
            onValueChange = { value ->
                player.pause()
                player.seekTo(value.toLong())
                onPositionChange(value.toLong())
            },
            valueRange = 0f..shotDurationMs.coerceAtLeast(1L).toFloat(),
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = BrandYellow,
                activeTrackColor = BrandYellow,
            ),
        )
        Text(
            text = stringResource(
                R.string.playback_time,
                DateUtils.formatElapsedTime(positionMs / 1000L),
                DateUtils.formatElapsedTime(shotDurationMs / 1000L),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabelEditorSheet(
    overlay: Overlay?,
    onDismiss: () -> Unit,
    onLabelChange: (com.abufaisal.nutday.domain.model.LabelData) -> Unit,
) {
    val label = overlay?.label ?: return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = stringResource(R.string.add_label),
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = label.text,
                onValueChange = { onLabelChange(label.copy(text = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.label_text_hint)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.label_style),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelStyle.entries.forEach { style ->
                    FilterChip(
                        selected = label.style == style,
                        onClick = { onLabelChange(label.copy(style = style)) },
                        label = {
                            Text(
                                stringResource(
                                    when (style) {
                                        LabelStyle.SOLID -> R.string.label_style_solid
                                        LabelStyle.STACKED -> R.string.label_style_stacked
                                        LabelStyle.SIGNPOST -> R.string.label_style_signpost
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.label_font),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelFont.entries.forEach { font ->
                    FilterChip(
                        selected = label.font == font,
                        onClick = { onLabelChange(label.copy(font = font)) },
                        label = {
                            Text(
                                stringResource(
                                    when (font) {
                                        LabelFont.LATIN -> R.string.label_font_latin
                                        LabelFont.ARABIC -> R.string.label_font_arabic
                                        LabelFont.SCRIPT -> R.string.label_font_script
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.label_color),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LabelColor.entries.forEach { color ->
                    FilterChip(
                        selected = label.color == color,
                        onClick = { onLabelChange(label.copy(color = color)) },
                        label = {
                            Text(
                                stringResource(
                                    when (color) {
                                        LabelColor.YELLOW -> R.string.label_yellow
                                        LabelColor.WHITE -> R.string.label_white
                                        LabelColor.INK -> R.string.label_black
                                    },
                                ),
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.label_size_percent, (label.fontSize * 100).toInt()),
                style = MaterialTheme.typography.titleSmall,
            )
            Slider(
                value = label.fontSize,
                onValueChange = { onLabelChange(label.copy(fontSize = it)) },
                valueRange = 0.7f..1.8f,
                colors = SliderDefaults.colors(
                    thumbColor = BrandYellow,
                    activeTrackColor = BrandYellow,
                ),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandYellow,
                    contentColor = BrandInk,
                ),
            ) { Text(stringResource(R.string.done)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun StickerPickerSheet(
    state: EditorUiState,
    onDismiss: () -> Unit,
    onPickBuiltin: (String) -> Unit,
    onPickImported: (String) -> Unit,
    onPreview: (String) -> Unit,
    onTint: (Int) -> Unit,
    artworkProvider: (String) -> SvgArtwork?,
    flipbookProvider: (String) -> ImportedStickerRenderer.FlipbookArt?,
    onEnsureArtwork: (String) -> Unit,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val stickerRenderer = remember { StickerRenderer(FontProvider(context)) }
    val importedRenderer = remember(artworkProvider, flipbookProvider) {
        ImportedStickerRenderer(artworkProvider, flipbookProvider)
    }
    var selectedCategory by rememberSaveable { mutableStateOf("all") }
    var query by rememberSaveable { mutableStateOf("") }
    var importMenu by remember { mutableStateOf(false) }
    val builtins = StickerCatalog.stickers.map { spec ->
        PickerEntry(
            key = "builtin:${spec.id}",
            name = resources.getString(spec.nameRes),
            category = when (spec.category) {
                StickerCategory.FACES -> "faces"
                StickerCategory.CELEBRATE -> "celebrate"
                StickerCategory.LOVE -> "love"
                StickerCategory.EXTRA -> "extra"
            },
            tags = emptyList(),
            builtin = spec,
        )
    }
    val imported = state.importedStickers.map { sticker ->
        PickerEntry(
            key = ImportedStickerRepository.PREFIX + sticker.id,
            name = sticker.name,
            category = sticker.category,
            tags = sticker.tags,
            imported = sticker,
        )
    }
    val allEntries = builtins + imported
    val categories = allEntries.map { it.category }.distinct().sortedWith(
        compareBy<String> {
            CATEGORY_ORDER.indexOf(it).let { index -> if (index < 0) Int.MAX_VALUE else index }
        }.thenBy { it },
    )
    val hasTintable = imported.any { it.imported?.tintable == true }
    val recent = state.recentStickerKeys.mapNotNull { key -> allEntries.firstOrNull { it.key == key } }.take(8)
    val filtered = allEntries.filter { entry ->
        val categoryMatch = selectedCategory == "all" ||
            (selectedCategory == "recent" && recent.any { it.key == entry.key }) ||
            entry.category == selectedCategory
        val queryMatch = query.isBlank() ||
            entry.name.contains(query, ignoreCase = true) ||
            entry.key.contains(query, ignoreCase = true) ||
            entry.tags.any { it.contains(query, ignoreCase = true) }
        categoryMatch && queryMatch
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp, max = 680.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.sticker_picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    IconButton(onClick = { importMenu = true }) {
                        Icon(
                            Icons.Rounded.FileDownload,
                            contentDescription = stringResource(R.string.sticker_import),
                        )
                    }
                    DropdownMenu(expanded = importMenu, onDismissRequest = { importMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sticker_import_zip)) },
                            onClick = {
                                importMenu = false
                                onImportZip()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sticker_import_folder)) },
                            onClick = {
                                importMenu = false
                                onImportFolder()
                            },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = null)
                },
                placeholder = { Text(stringResource(R.string.sticker_search_hint)) },
            )
            if (state.importingStickers) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = BrandYellow)
                Text(
                    text = stringResource(R.string.sticker_importing),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.importedStickers.isEmpty() && !state.importingStickers) {
                StickerImportCard(onImportZip = onImportZip, onImportFolder = onImportFolder)
            }
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = selectedCategory == "all",
                        onClick = { selectedCategory = "all" },
                        label = { Text(stringResource(R.string.sticker_category_all)) },
                    )
                }
                if (recent.isNotEmpty()) {
                    item {
                        FilterChip(
                            selected = selectedCategory == "recent",
                            onClick = { selectedCategory = "recent" },
                            label = { Text(stringResource(R.string.sticker_category_recent)) },
                        )
                    }
                }
                items(categories) { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { selectedCategory = category },
                        label = { Text(categoryLabel(category)) },
                    )
                }
            }
            if (recent.isNotEmpty() && query.isBlank() && selectedCategory == "all") {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.sticker_category_recent),
                    style = MaterialTheme.typography.titleSmall,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recent, key = { it.key }) { entry ->
                        StickerTile(
                            entry = entry,
                            builtinRenderer = stickerRenderer,
                            importedRenderer = importedRenderer,
                            artworkProvider = artworkProvider,
                            flipbookProvider = flipbookProvider,
                            onEnsureArtwork = onEnsureArtwork,
                            onClick = { pick(entry, onPickBuiltin, onPickImported) },
                            onLongClick = { onPreview(entry.key) },
                            compact = true,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.sticker_no_results),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    items(filtered, key = { it.key }) { entry ->
                        StickerTile(
                            entry = entry,
                            builtinRenderer = stickerRenderer,
                            importedRenderer = importedRenderer,
                            artworkProvider = artworkProvider,
                            flipbookProvider = flipbookProvider,
                            onEnsureArtwork = onEnsureArtwork,
                            onClick = { pick(entry, onPickBuiltin, onPickImported) },
                            onLongClick = { onPreview(entry.key) },
                        )
                    }
                }
            }
            if (hasTintable) {
                Text(
                    text = stringResource(R.string.sticker_tint),
                    style = MaterialTheme.typography.titleSmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TintOption.entries.forEach { option ->
                        TintSwatch(
                            option = option,
                            selected = state.stickerTintArgb == option.argb,
                            onClick = { onTint(option.argb) },
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.sticker_preview_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

private fun pick(entry: PickerEntry, onBuiltin: (String) -> Unit, onImported: (String) -> Unit) {
    if (entry.builtin != null) onBuiltin(entry.builtin.id) else entry.imported?.let { onImported(it.id) }
}

private data class PickerEntry(
    val key: String,
    val name: String,
    val category: String,
    val tags: List<String>,
    val builtin: StickerSpec? = null,
    val imported: ImportedSticker? = null,
)

private val CATEGORY_ORDER = listOf(
    "faces", "reactions", "objects", "nature", "food_drink", "decor",
    "characters", "symbols", "lettering", "misc", "celebrate", "love", "extra",
)

@Composable
private fun categoryLabel(category: String): String = stringResource(
    when (category) {
        "faces" -> R.string.sticker_category_faces
        "reactions" -> R.string.sticker_category_reactions
        "objects" -> R.string.sticker_category_objects
        "nature" -> R.string.sticker_category_nature
        "food_drink" -> R.string.sticker_category_food_drink
        "decor" -> R.string.sticker_category_decor
        "characters" -> R.string.sticker_category_characters
        "symbols" -> R.string.sticker_category_symbols
        "lettering" -> R.string.sticker_category_lettering
        "misc" -> R.string.sticker_category_misc
        "celebrate" -> R.string.sticker_category_celebrate
        "love" -> R.string.sticker_category_love
        "extra" -> R.string.sticker_category_extra
        else -> R.string.sticker_category_misc
    },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerTile(
    entry: PickerEntry,
    builtinRenderer: StickerRenderer,
    importedRenderer: ImportedStickerRenderer,
    artworkProvider: (String) -> SvgArtwork?,
    flipbookProvider: (String) -> ImportedStickerRenderer.FlipbookArt?,
    onEnsureArtwork: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    compact: Boolean = false,
) {
    val imported = entry.imported
    // Line art is drawn white, so every tile gets the dark sticker-sheet background; a light card
    // made imported artwork invisible.
    Column(
        modifier = Modifier
            .then(if (compact) Modifier.width(78.dp) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(16.dp))
            .background(TileBackground)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(6.dp)
            .semantics { contentDescription = entry.name },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 54.dp else 66.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(TileArtBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (imported != null) {
                val artworkId = entry.key.removePrefix(ImportedStickerRepository.PREFIX)
                val artwork = artworkProvider(artworkId)
                val flipbook = flipbookProvider(artworkId)
                // Parse or decode on demand: the pack may be large and only visible tiles compose.
                LaunchedEffect(artworkId, artwork == null, flipbook == null) {
                    if (artwork == null && flipbook == null) onEnsureArtwork(artworkId)
                }
                if (artwork == null && flipbook == null) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = BrandYellow,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawCentredSticker(
                            spanFraction = ImportedStickerRenderer.ART_SPAN_FRACTION,
                        ) { nativeCanvas ->
                            importedRenderer.draw(
                                canvas = nativeCanvas,
                                overlay = Overlay(
                                    id = "tile-${entry.key}",
                                    type = OverlayType.STICKER,
                                    shotIndex = 0,
                                    x = 0.5f,
                                    y = 0.5f,
                                    scale = 1f,
                                    rotationDeg = 0f,
                                    stickerId = entry.key,
                                    tintArgb = if (imported.tintable) {
                                        Color.White.toArgb()
                                    } else {
                                        null
                                    },
                                ),
                                // Past every reveal mode, so the tile shows the finished artwork.
                                ageMs = 10_000L,
                                alpha = 1f,
                            )
                        }
                    }
                }
            } else {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCentredSticker(
                        spanFraction = StickerRenderer.ART_SPAN_FRACTION,
                    ) { nativeCanvas ->
                        builtinRenderer.draw(
                            canvas = nativeCanvas,
                            overlay = Overlay(
                                id = "preview-${entry.key}",
                                type = OverlayType.STICKER,
                                shotIndex = 0,
                                x = 0.5f,
                                y = 0.5f,
                                scale = 1f,
                                rotationDeg = 0f,
                                stickerId = entry.builtin?.id,
                            ),
                            ageMs = 3_000L,
                            alpha = 1f,
                        )
                    }
                }
            }
        }
        Text(
            text = entry.name,
            style = MaterialTheme.typography.labelSmall,
            color = TileLabelColor,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

/** Sticker-sheet colours: white line art needs a dark bed to read at thumbnail size. */
private val TileBackground = Color(0xFF2A2519)
private val TileArtBackground = Color(0xFF17140D)
private val TileLabelColor = Color(0xFFEDE6D6)

/** Share of the tile box the artwork occupies, leaving a small margin on every side. */
private const val TILE_ART_FILL = 0.80f

/**
 * Maps the 1080-unit design space onto a tile so the artwork is centred and fills [TILE_ART_FILL]
 * of the box. Both sticker renderers centre their art on the design centre at the given span, so a
 * single translate-then-scale keeps that centre pinned to the middle of the tile.
 */
private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCentredSticker(
    spanFraction: Float,
    crossinline draw: (android.graphics.Canvas) -> Unit,
) {
    val design = StickerRenderer.DESIGN
    val span = design * spanFraction
    val k = size.minDimension * TILE_ART_FILL / span
    withTransform({
        translate(size.width / 2f - design / 2f * k, size.height / 2f - design / 2f * k)
        scale(k, k, androidx.compose.ui.geometry.Offset.Zero)
    }) {
        drawIntoCanvas { canvas -> draw(canvas.nativeCanvas) }
    }
}

@Composable
private fun StickerImportCard(onImportZip: () -> Unit, onImportFolder: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(12.dp),
    ) {
        Text(
            text = stringResource(R.string.sticker_import_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onImportZip) {
                Text(stringResource(R.string.sticker_import_zip))
            }
            OutlinedButton(onClick = onImportFolder) {
                Text(stringResource(R.string.sticker_import_folder))
            }
        }
    }
}

private enum class TintOption(val argb: Int, val labelRes: Int, val color: Color) {
    WHITE(android.graphics.Color.WHITE, R.string.sticker_tint_white, Color.White),
    YELLOW(0xFFF5C400.toInt(), R.string.sticker_tint_yellow, BrandYellow),
    PINK(0xFFFF7A90.toInt(), R.string.sticker_tint_pink, Color(0xFFFF7A90)),
    BLUE(0xFF66C7FF.toInt(), R.string.sticker_tint_blue, Color(0xFF66C7FF)),
    INK(0xFF17140D.toInt(), R.string.sticker_tint_black, Color(0xFF17140D)),
}

@Composable
private fun TintSwatch(option: TintOption, selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(option.labelRes)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(option.color)
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) BrandYellow else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
    )
}

@Composable
private fun StickerAnimationDialog(
    key: String,
    state: EditorUiState,
    artworkProvider: (String) -> com.abufaisal.nutday.stickers.SvgArtwork?,
    flipbookProvider: (String) -> ImportedStickerRenderer.FlipbookArt?,
    onEnsureArtwork: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isImported = key.startsWith(ImportedStickerRepository.PREFIX)
    val importedId = key.removePrefix(ImportedStickerRepository.PREFIX)
    val imported = if (isImported) state.importedStickers.firstOrNull { it.id == importedId } else null
    val builtin = if (!isImported) StickerCatalog.find(key.removePrefix("builtin:")) else null
    val name = if (imported != null) imported.name else if (builtin != null) stringResource(builtin.nameRes) else key
    val stickerRenderer = remember { StickerRenderer(FontProvider(context)) }
    val importedRenderer = remember { ImportedStickerRenderer(artworkProvider, flipbookProvider) }
    val ready = artworkProvider(importedId) != null || flipbookProvider(importedId) != null
    LaunchedEffect(importedId, ready) {
        if (isImported && !ready) onEnsureArtwork(importedId)
    }
    val transition = rememberInfiniteTransition(label = "sticker-preview")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3_600),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sticker-preview-progress",
    )
    val ageMs = (phase * 3_600L).toLong()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.sticker_preview_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .size(240.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(if (isImported) Color.White else Color(0xFF211E16)),
                contentAlignment = Alignment.Center,
            ) {
                if (isImported && imported != null && !ready) {
                    androidx.compose.material3.CircularProgressIndicator(color = BrandYellow)
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val scale = size.minDimension / 1080f
                        withTransform({ scale(scale, scale) }) {
                            drawIntoCanvas { canvas ->
                                val overlay = Overlay(
                                    id = "sticker-preview",
                                    type = OverlayType.STICKER,
                                    shotIndex = 0,
                                    x = 0.5f,
                                    y = 0.5f,
                                    scale = 1.7f,
                                    stickerId = if (isImported) key else builtin?.id,
                                    tintArgb = if (isImported && imported?.tintable == true) {
                                        android.graphics.Color.WHITE
                                    } else {
                                        null
                                    },
                                )
                                if (isImported) {
                                    importedRenderer.draw(canvas.nativeCanvas, overlay, ageMs, 1f)
                                } else {
                                    stickerRenderer.draw(canvas.nativeCanvas, overlay, ageMs, 1f)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    }
}
