package com.tiss.replaycam.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.tiss.replaycam.camera.CameraManager
import com.tiss.replaycam.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    cameraManager: CameraManager,
    defaultDelay: Double,
    defaultFps: Int,
    defaultLens: Int,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedDelay by remember { mutableStateOf(defaultDelay.toFloat()) }
    var saveDuration by remember { mutableStateOf(10f) }
    var controlsVisible by remember { mutableStateOf(true) }

    var pipOffsetX by remember { mutableStateOf(0f) }
    var pipOffsetY by remember { mutableStateOf(0f) }
    var pipScale by remember { mutableStateOf(1.4f) }

    val realtimeBitmap by cameraManager.realtimeBitmap.collectAsState()
    val delayedBitmap by cameraManager.delayedBitmap.collectAsState()
    val bufferDuration by cameraManager.bufferDuration.collectAsState()
    val isSaving by cameraManager.isSaving.collectAsState()
    val showSuccess by cameraManager.showSuccess.collectAsState()
    val supportedFps by cameraManager.supportedFps.collectAsState()
    var selectedFps by remember { mutableStateOf(defaultFps) }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        cameraManager.delaySeconds = defaultDelay
        cameraManager.targetFps = defaultFps
        cameraManager.lensFacing = defaultLens
    }

    LaunchedEffect(selectedDelay) {
        cameraManager.delaySeconds = selectedDelay.toDouble()
    }

    val saveRange = when (selectedFps) {
        120 -> 3f..20f
        60 -> 3f..30f
        else -> 3f..35f
    }

    val previewView = remember { PreviewView(context) }

    LaunchedEffect(hasCameraPermission) {
        if (hasCameraPermission) {
            cameraManager.startCamera(lifecycleOwner, previewView)
        }
    }

    if (showSuccess) {
        AlertDialog(
            onDismissRequest = { cameraManager.dismissSuccess() },
            title = { Text("儲存成功") },
            text = { Text("影片已儲存到片段庫") },
            confirmButton = {
                TextButton(onClick = { cameraManager.dismissSuccess() }) { Text("確定") }
            }
        )
    }


    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // PreviewView 縮成 0dp 隱藏，CameraX 仍需要它來綁定 Preview use case
        AndroidView(
            factory = { previewView },
            modifier = Modifier.size(0.dp)
        )

        // 延遲畫面：主畫面（N秒前的畫面）
        delayedBitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { if (cameraManager.isMirrored) scaleX = -1f }
                    .clickable { controlsVisible = !controlsVisible },
                contentScale = ContentScale.Crop
            )
        } ?: Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable { controlsVisible = !controlsVisible },
            contentAlignment = Alignment.Center
        ) {
            val remaining = (selectedDelay - bufferDuration).coerceAtLeast(0.0)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "${remaining.toInt() + 1}",
                    fontSize = 80.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "準備延遲畫面中...",
                    fontSize = 14.sp,
                    color = Color.White.copy(alpha = 0.6f)
                )
                LinearProgressIndicator(
                    progress = { (bufferDuration / selectedDelay).coerceIn(0.0, 1.0).toFloat() },
                    modifier = Modifier.width(160.dp),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.2f)
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(start = 20.dp, top = 12.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.15f))
                ) {
                    Text("‹", fontSize = 24.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        AnimatedVisibility(
            visible = !controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.White.copy(alpha = 0.15f)
            ) {
                Text(
                    text = "⏱ ${selectedDelay.roundToInt()}s",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }

        realtimeBitmap?.let { bmp ->
            Box(
                modifier = Modifier
                    .offset { IntOffset(pipOffsetX.roundToInt(), pipOffsetY.roundToInt()) }
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 12.dp)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            pipOffsetX += pan.x
                            pipOffsetY += pan.y
                            pipScale = (pipScale * zoom).coerceIn(0.8f, 3f)
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .size(width = (80 * pipScale).dp, height = (120 * pipScale).dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "即時畫面",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { if (cameraManager.isMirrored) scaleX = -1f },
                        contentScale = ContentScale.Crop
                    )
                    // LIVE 徽章
                    Row(
                        modifier = Modifier
                            .padding(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(Color.Red)
                        )
                        Text("LIVE", fontSize = 8.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ControlPanel(
                selectedDelay = selectedDelay,
                onDelayChange = { selectedDelay = it },
                saveDuration = saveDuration,
                onSaveDurationChange = { saveDuration = it },
                saveRange = saveRange,
                bufferDuration = bufferDuration.toFloat(),
                isMirrored = cameraManager.isMirrored,
                isSaving = isSaving,
                onMirrorToggle = { cameraManager.isMirrored = !cameraManager.isMirrored },
                onSwitchCamera = { cameraManager.switchCamera(lifecycleOwner, previewView) },
                onSave = {
                    val duration = minOf(saveDuration.toDouble(), bufferDuration)
                    cameraManager.saveRecentFrames(duration) {}
                }
            )
        }
    }
}

@Composable
private fun ControlPanel(
    selectedDelay: Float,
    onDelayChange: (Float) -> Unit,
    saveDuration: Float,
    onSaveDurationChange: (Float) -> Unit,
    saveRange: ClosedFloatingPointRange<Float>,
    bufferDuration: Float,
    isMirrored: Boolean,
    isSaving: Boolean,
    onMirrorToggle: () -> Unit,
    onSwitchCamera: () -> Unit,
    onSave: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左側：切換鏡頭 + 鏡像按鈕
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                IconButton(
                    onClick = onSwitchCamera,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.15f))
                ) {
                    Icon(Icons.Default.Cameraswitch, contentDescription = "切換鏡頭", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onMirrorToggle,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (isMirrored) Color.Yellow.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.15f))
                ) {
                    Icon(Icons.Default.Flip, contentDescription = "鏡像", tint = if (isMirrored) Color.Yellow else Color.White, modifier = Modifier.size(18.dp))
                }
            }

            // 中間：延遲滑桿 + 儲存長度滑桿
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SliderRow(
                    icon = Icons.Default.Schedule,
                    label = "延遲",
                    valueText = "${selectedDelay.roundToInt()}s",
                    value = selectedDelay,
                    onValueChange = onDelayChange,
                    valueRange = 1f..30f
                )
                SliderRow(
                    icon = Icons.Default.Replay,
                    label = "儲存",
                    valueText = "${saveDuration.roundToInt()}s",
                    value = saveDuration,
                    onValueChange = onSaveDurationChange,
                    valueRange = saveRange
                )
            }

            // 右側：儲存按鈕（直向卡片，和 iOS 一樣）
            val bufferReady = bufferDuration >= 3f
            val btnColor = when {
                isSaving -> Color(0xFFFF9500)
                bufferReady -> Color(0xFF007AFF)
                else -> Color.White.copy(alpha = 0.2f)
            }
            Button(
                onClick = onSave,
                enabled = bufferReady && !isSaving,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = btnColor,
                    disabledContainerColor = btnColor
                ),
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 10.dp),
                modifier = Modifier.width(44.dp)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.Default.SaveAlt,
                            contentDescription = "儲存",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = when {
                            isSaving -> "儲存中"
                            bufferReady -> "儲存"
                            else -> "準備中"
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.width(56.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
            Text(label, fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f))
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
            )
        )
        Text(
            text = valueText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.width(32.dp)
        )
    }
}
