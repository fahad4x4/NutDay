package com.abufaisal.nutday.ui.capture

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abufaisal.nutday.R
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.ui.theme.BrandDark
import com.abufaisal.nutday.ui.theme.BrandInk
import com.abufaisal.nutday.ui.theme.BrandYellow
import com.abufaisal.nutday.ui.theme.Dimens
import com.abufaisal.nutday.util.findActivity
import kotlin.math.ceil

@Composable
fun CaptureScreen(
    onOpenEditor: (Long) -> Unit,
    onClose: () -> Unit,
    viewModel: CaptureViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = context.findActivity()
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            setBackgroundColor(android.graphics.Color.BLACK)
        }
    }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var hasRequestedPermissions by rememberSaveable { mutableStateOf(false) }
    val flashAlpha = remember { Animatable(0f) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val camera = result[Manifest.permission.CAMERA] == true
        val mic = result[Manifest.permission.RECORD_AUDIO] == true
        val permanentlyDenied = !camera && hasRequestedPermissions &&
            activity?.shouldShowRequestPermissionRationale(
                Manifest.permission.CAMERA,
            ) == false
        viewModel.onPermissionsChecked(camera, mic, permanentlyDenied)
    }

    LaunchedEffect(Unit) {
        val camera = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionsChecked(camera, mic, false)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is CaptureEvent.OpenEditor -> onOpenEditor(event.projectId)
                CaptureEvent.Closed -> onClose()
                is CaptureEvent.Message -> snackbarHostState.showSnackbar(
                    resources.getString(event.resId),
                )
                is CaptureEvent.ShotMarked -> {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    flashAlpha.snapTo(0.28f)
                    flashAlpha.animateTo(0f, tween(220))
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.onBackgrounded()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(state.cameraPermission, previewView) {
        if (state.cameraPermission) {
            viewModel.attachPreview(lifecycleOwner, previewView)
        }
        onDispose { viewModel.detachPreview() }
    }

    BackHandler {
        if (state.phase == CapturePhase.RECORDING ||
            state.phase == CapturePhase.STARTING ||
            state.phase == CapturePhase.FINALIZING
        ) {
            showDiscardDialog = true
        } else {
            viewModel.discard()
        }
    }

    Scaffold(
        containerColor = BrandDark,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(BrandDark),
        ) {
            if (!state.cameraPermission) {
                PermissionGate(
                    permanentlyDenied = state.permanentlyDenied,
                    onAllow = {
                        hasRequestedPermissions = true
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                        )
                    },
                    onOpenSettings = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        context.startActivity(intent)
                    },
                    onClose = onClose,
                )
            } else {
                CaptureContent(
                    state = state,
                    previewView = previewView,
                    flashAlpha = flashAlpha.value,
                    onShutter = viewModel::onShutter,
                    onSwitchCamera = viewModel::switchCamera,
                    onToggleTorch = viewModel::toggleTorch,
                    onClose = {
                        if (state.phase == CapturePhase.RECORDING ||
                            state.phase == CapturePhase.STARTING ||
                            state.phase == CapturePhase.FINALIZING
                        ) {
                            showDiscardDialog = true
                        } else {
                            viewModel.discard()
                        }
                    },
                    onRetryCamera = viewModel::retryCamera,
                )
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.capture_discard_title)) },
            text = { Text(stringResource(R.string.capture_discard_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        viewModel.discard()
                    },
                ) { Text(stringResource(R.string.capture_discard)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(stringResource(R.string.capture_keep_recording))
                }
            },
        )
    }
}

@Composable
private fun PermissionGate(
    permanentlyDenied: Boolean,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .statusBarsPadding()
                .padding(8.dp)
                .size(Dimens.MinTouchTarget)
                .align(Alignment.TopStart),
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.close),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(R.drawable.ic_splash),
                contentDescription = null,
                modifier = Modifier.size(88.dp),
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(
                    if (permanentlyDenied) R.string.permission_denied_title else R.string.camera_permission_title,
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(
                    if (permanentlyDenied) R.string.permission_denied_body else R.string.camera_permission_body,
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.microphone_permission_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = if (permanentlyDenied) onOpenSettings else onAllow,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Dimens.MinTouchTarget),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandYellow,
                    contentColor = BrandInk,
                ),
            ) {
                Text(
                    text = stringResource(
                        if (permanentlyDenied) R.string.permission_open_settings else R.string.permission_allow,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.permission_not_now))
            }
        }
    }
}

@Composable
private fun CaptureContent(
    state: CaptureUiState,
    previewView: PreviewView,
    flashAlpha: Float,
    onShutter: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleTorch: () -> Unit,
    onClose: () -> Unit,
    onRetryCamera: () -> Unit,
) {
    val previewDescription = stringResource(R.string.cd_preview)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(Dimens.MinTouchTarget)) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.capture_discard),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = stringResource(R.string.capture_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
            IconButton(
                onClick = onSwitchCamera,
                enabled = state.hasFrontCamera &&
                    state.phase != CapturePhase.RECORDING &&
                    state.phase != CapturePhase.STARTING &&
                    state.phase != CapturePhase.FINALIZING &&
                    state.phase != CapturePhase.SAVING,
                modifier = Modifier.size(Dimens.MinTouchTarget),
            ) {
                Icon(
                    Icons.Rounded.Cameraswitch,
                    contentDescription = stringResource(R.string.capture_switch_camera),
                    tint = if (state.hasFrontCamera) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = Dimens.ScreenHorizontal),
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
                    factory = { previewView },
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = previewDescription },
                )
                ViewfinderGuides()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = flashAlpha)),
                )
                if (state.phase == CapturePhase.RECORDING) {
                    RecordingBadge(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                        elapsedMs = state.elapsedMs,
                    )
                }
                if (state.hasFlash) {
                    CameraRoundButton(
                        icon = if (state.torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                        description = stringResource(
                            if (state.torchOn) R.string.capture_torch_off else R.string.capture_torch_on,
                        ),
                        onClick = onToggleTorch,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                    )
                }
                if (state.phase == CapturePhase.ERROR) {
                    CameraErrorPanel(onRetry = onRetryCamera)
                }
                if (state.phase == CapturePhase.FINALIZING || state.phase == CapturePhase.SAVING) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = BrandYellow)
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = when {
                    state.phase == CapturePhase.FINALIZING -> stringResource(R.string.capture_hint_final)
                    state.phase == CapturePhase.SAVING -> stringResource(R.string.capture_saved)
                    state.phase == CapturePhase.STARTING -> stringResource(R.string.capture_recording)
                    state.phase == CapturePhase.RECORDING && state.shotCount >= 3 ->
                        stringResource(R.string.capture_hint_final)
                    state.phase == CapturePhase.RECORDING && state.cooldownRemainingMs > 0 ->
                        stringResource(R.string.capture_hint_move)
                    state.phase == CapturePhase.RECORDING ->
                        stringResource(R.string.capture_hint_ready, state.nextShot)
                    state.phase == CapturePhase.ERROR -> stringResource(R.string.capture_failed)
                    else -> stringResource(R.string.capture_hint_start)
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            if (state.microphoneDenied && state.cameraPermission) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.MicOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.permission_microphone_denied),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Box(contentAlignment = Alignment.Center) {
                ShutterButton(
                    state = state,
                    onClick = onShutter,
                )
            }
            Spacer(Modifier.height(12.dp))
            ShotProgress(state = state)
        }
    }
}

@Composable
private fun ShotProgress(state: CaptureUiState) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { index ->
            val done = index < state.shotCount
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        if (done) BrandYellow else MaterialTheme.colorScheme.surfaceVariant,
                    ),
            )
        }
    }
    Spacer(Modifier.height(4.dp))
    Text(
        text = stringResource(R.string.capture_shot_counter, state.shotCount.coerceAtLeast(1)),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ShutterButton(state: CaptureUiState, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val enabled = state.canTapShutter && state.phase != CapturePhase.STARTING
    val cooldownFraction = if (state.phase == CapturePhase.RECORDING && state.shotCount < 3) {
        1f - (state.cooldownRemainingMs.toFloat() / TimingConfig.SHUTTER_COOLDOWN_MS).coerceIn(0f, 1f)
    } else {
        0f
    }
    val description = stringResource(R.string.capture_shutter_description, state.nextShot)
    Box(
        modifier = Modifier
            .size(Dimens.Shutter)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = size.minDimension * 0.055f
            drawCircle(
                color = Color.White.copy(alpha = 0.18f),
                radius = size.minDimension / 2f - stroke,
                style = Stroke(width = stroke),
            )
            if (state.phase == CapturePhase.RECORDING && state.shotCount < 3) {
                drawArc(
                    color = BrandYellow,
                    startAngle = -90f,
                    sweepAngle = 360f * cooldownFraction,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
            repeat(3) { index ->
                val done = index < state.shotCount
                drawArc(
                    color = if (done) BrandYellow else Color.White.copy(alpha = 0.35f),
                    startAngle = -90f + index * 120f + 3f,
                    sweepAngle = 114f,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke * 1.8f, stroke * 1.8f),
                    size = androidx.compose.ui.geometry.Size(
                        size.width - stroke * 3.6f,
                        size.height - stroke * 3.6f,
                    ),
                    style = Stroke(width = stroke * 0.62f, cap = StrokeCap.Round),
                )
            }
            drawCircle(
                color = when {
                    !enabled -> Color.White.copy(alpha = 0.12f)
                    state.phase == CapturePhase.RECORDING -> Color.White.copy(alpha = 0.92f)
                    else -> BrandYellow
                },
                radius = size.minDimension * 0.35f,
            )
        }
        val centerText = when {
            state.phase == CapturePhase.RECORDING && state.cooldownRemainingMs > 0 ->
                ceil(state.cooldownRemainingMs / 1000.0).toInt().toString()
            state.phase == CapturePhase.RECORDING && state.shotCount >= 3 -> ""
            else -> state.nextShot.toString()
        }
        if (centerText.isNotEmpty()) {
            Text(
                text = centerText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black,
                color = if (state.phase == CapturePhase.RECORDING) BrandInk else BrandInk,
            )
        }
    }
}

@Composable
private fun RecordingBadge(modifier: Modifier = Modifier, elapsedMs: Long) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(Color(0xFFE4665C)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.capture_rec),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = DateUtils.formatElapsedTime(elapsedMs / 1000L),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.85f),
        )
    }
}

@Composable
private fun CameraRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.MinTouchTarget,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun CameraErrorPanel(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.error_camera),
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.capture_camera_in_use),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(
                containerColor = BrandYellow,
                contentColor = BrandInk,
            ),
        ) {
            Text(stringResource(R.string.capture_retry_camera))
        }
    }
}

@Composable
private fun ViewfinderGuides() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val color = Color.White.copy(alpha = 0.16f)
        val third = size.width / 3f
        drawLine(color, androidx.compose.ui.geometry.Offset(third, 0f), androidx.compose.ui.geometry.Offset(third, size.height), 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(third * 2, 0f), androidx.compose.ui.geometry.Offset(third * 2, size.height), 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(0f, third), androidx.compose.ui.geometry.Offset(size.width, third), 1f)
        drawLine(color, androidx.compose.ui.geometry.Offset(0f, third * 2), androidx.compose.ui.geometry.Offset(size.width, third * 2), 1f)
        drawRect(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = androidx.compose.ui.geometry.Offset(1f, 1f),
            size = androidx.compose.ui.geometry.Size(size.width - 2f, size.height - 2f),
            style = Stroke(width = 1.5f),
        )
    }
}
