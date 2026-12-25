package com.tiss.replaycam.ui.pose

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import android.graphics.Paint as AndroidPaint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.tiss.replaycam.pose.PoseResult
import com.tiss.replaycam.pose.skeletonEdges
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.layout.ContentScale
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx .compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.tiss.replaycam.export.decodeVideoFrames
import com.tiss.replaycam.pose.*
import com.tiss.replaycam.store.ClipStore
import com.tiss.replaycam.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PoseResultScreen(
    clipId: String,
    navController: NavController,
    clipStore: ClipStore
) {
    val context = LocalContext.current
    val clips by clipStore.clips.collectAsState()
    val clip = clips.find { it.id == clipId } ?: return

    var isAnalyzing by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf(0f) }
    // frames[i] = (bitmap, pose?) — 同一 index 保證對應同一幀，不會因偵測失敗而錯位
    var frames by remember { mutableStateOf<List<Pair<Bitmap, PoseResult?>>>(emptyList()) }
    var selectedJoint by remember { mutableStateOf<JointAngle?>(null) }

    LaunchedEffect(clip.path) {
        withContext(Dispatchers.IO) {
            val detector = PoseDetector(context)
            val collected = mutableListOf<Pair<Bitmap, PoseResult?>>()
            try {
                decodeVideoFrames(clip.path, targetShortSide = 480, sampleFPS = 10.0) { frameIdx, total, bmp, timeMs ->
                    val result = detector.detect(bmp)
                    collected.add(Pair(bmp, result?.copy(timestampMs = timeMs)))
                    withContext(Dispatchers.Main) { progress = (frameIdx + 1f) / total }
                }
            } finally {
                detector.close()
            }
            withContext(Dispatchers.Main) {
                frames = collected
                isAnalyzing = false
            }
        }
    }

    if (isAnalyzing) {
        LoadingScreen(progress = progress, onDismiss = { navController.popBackStack() })
        return
    }

    val thumbnails = frames.map { it.first }
    val poseResults = frames.mapNotNull { it.second }

    var currentFrameIdx by remember { mutableStateOf(0) }
    val currentFrame = currentFrameIdx.coerceIn(0, frames.lastIndex)
    val currentPose = frames.getOrNull(currentFrame)?.second

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // 播放狀態：依照 fps 自動推進幀
    var isPlaying by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf(0f) }
    val scope = rememberCoroutineScope()
    // 估算每幀間隔（ms）：用總幀數 / 影片時長
    val frameIntervalMs = if (frames.size > 1 && clip.durationMs > 0)
        (clip.durationMs / frames.size).coerceAtLeast(16L) else 33L

    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isPlaying) {
            kotlinx.coroutines.delay(frameIntervalMs)
            val next = currentFrameIdx + 1
            if (next >= frames.size) {
                currentFrameIdx = 0
                isPlaying = false
                controlsVisible = true  // 播完顯示控制列
            } else {
                currentFrameIdx = next
            }
        }
    }

    // 影像區（含骨架、返回、分享、播放按鈕）
    @Composable
    fun VideoPanel(modifier: Modifier = Modifier) {
        Box(modifier = modifier.clickable { controlsVisible = !controlsVisible }) {
            if (thumbnails.isNotEmpty()) {
                Image(
                    bitmap = thumbnails[currentFrame].asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            currentPose?.let { pose ->
                val bmp = thumbnails.getOrNull(currentFrame)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (bmp != null) drawSkeletonFit(pose, size.width, size.height,
                        bmp.width.toFloat(), bmp.height.toFloat())
                }
            }
            // 頂部：返回 + 匯出骨架影片
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))
                    ) { Icon(Icons.Default.Close, contentDescription = "返回", tint = Color.White, modifier = Modifier.size(18.dp)) }
                    IconButton(
                        enabled = !isExporting,
                        onClick = {
                            scope.launch {
                                isExporting = true
                                exportProgress = 0f
                                try {
                                    val outFile = exportSkeletonVideo(
                                        context = context,
                                        frames = frames,
                                        onProgress = { exportProgress = it }
                                    )
                                    saveVideoToGallery(context, outFile)
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(context, "骨架影片已儲存到相簿", Toast.LENGTH_SHORT).show()
                                    }
                                } finally {
                                    isExporting = false
                                }
                            }
                        },
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "匯出骨架影片",
                            tint = Color.White
                        )
                    }
                }
            }
            // 匯出中全螢幕進度遮罩（和 iOS 一樣）
            if (isExporting) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.15f))
                            .padding(horizontal = 32.dp, vertical = 20.dp)
                    ) {
                        LinearProgressIndicator(
                            progress = { exportProgress },
                            modifier = Modifier.width(200.dp),
                            color = Color(0xFFCC44FF)
                        )
                        Text(
                            "匯出骨架影片… ${(exportProgress * 100).toInt()}%",
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }
            // 中央播放/暫停鍵
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable {
                            if (currentFrameIdx >= frames.lastIndex) currentFrameIdx = 0
                            isPlaying = !isPlaying
                            controlsVisible = false
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "暫停" else "播放",
                        tint = Color.Black,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            // Scrubber 貼在影像底部
            if (thumbnails.isNotEmpty()) {
                FrameScrubber(
                    thumbnails = thumbnails,
                    currentIndex = currentFrame,
                    onIndexChange = { currentFrameIdx = it; isPlaying = false },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                )
            }
        }
    }

    // 角度面板
    @Composable
    fun AnglePanel(modifier: Modifier = Modifier) {
        if (selectedJoint == null) {
            AngleGrid(
                poseResults = poseResults,
                currentPose = currentPose,
                modifier = modifier,
                onSelectJoint = { selectedJoint = it },
                isLandscape = isLandscape
            )
        } else {
            JointDetailPanel(
                joint = selectedJoint!!,
                frames = frames,
                currentFrameIdx = currentFrame,
                modifier = modifier,
                onDismiss = { selectedJoint = null },
                onFrameChange = { currentFrameIdx = it }
            )
        }
    }

    if (isLandscape) {
        // 橫向：左影像 右角度
        Row(modifier = Modifier.fillMaxSize().background(DarkSurface)) {
            VideoPanel(modifier = Modifier.weight(1f).fillMaxHeight())
            AnglePanel(modifier = Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        // 直向：上影像 下角度
        Column(modifier = Modifier.fillMaxSize().background(DarkSurface)) {
            VideoPanel(modifier = Modifier.fillMaxWidth().weight(0.45f))
            AnglePanel(modifier = Modifier.fillMaxWidth().weight(0.55f))
        }
    }
}

@Composable
private fun LoadingScreen(progress: Float, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(top = 8.dp, start = 16.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.2f))
        ) {
            Icon(Icons.Default.Close, contentDescription = "返回", tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SkeletonScanAnimation(modifier = Modifier.size(120.dp))
            Text("分析中...", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.width(240.dp),
                color = PurpleLine,
                trackColor = Color.White.copy(alpha = 0.2f)
            )
            Text("${(progress * 100).toInt()}%", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
        }
    }
}

// iOS RunningFigureView 移植：骨架掃描動畫（掃描線上下來回，靠近的節點/骨骼發紫光）
@Composable
private fun SkeletonScanAnimation(modifier: Modifier = Modifier) {
    val joints = listOf(
        0.50f to 0.08f,  // 0 head
        0.50f to 0.22f,  // 1 neck
        0.35f to 0.25f,  // 2 left shoulder
        0.65f to 0.25f,  // 3 right shoulder
        0.28f to 0.42f,  // 4 left elbow
        0.72f to 0.42f,  // 5 right elbow
        0.23f to 0.58f,  // 6 left wrist
        0.77f to 0.58f,  // 7 right wrist
        0.40f to 0.55f,  // 8 left hip
        0.60f to 0.55f,  // 9 right hip
        0.37f to 0.73f,  // 10 left knee
        0.63f to 0.73f,  // 11 right knee
        0.35f to 0.92f,  // 12 left ankle
        0.65f to 0.92f,  // 13 right ankle
    )
    val edges = listOf(
        0 to 1, 1 to 2, 1 to 3,
        2 to 4, 4 to 6,
        3 to 5, 5 to 7,
        2 to 8, 3 to 9, 8 to 9,
        8 to 10, 10 to 12,
        9 to 11, 11 to 13,
    )

    val infinite = rememberInfiniteTransition(label = "skeleton")
    // cycle 0→1 反覆，period = 2200ms
    val cycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cycle"
    )

    // sweep line flicker（閃爍感）
    val flicker by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 333, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "flicker"
    )

    val purpleBase = Color(0x8C, 0x59, 0xF2)
    val purpleLight = Color(0xBF, 0x8C, 0xFF)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // sweep 0→h→0 (pingpong)
        val sweepNorm = if (cycle < 0.5f) cycle * 2f else (1f - cycle) * 2f
        val sweepY = sweepNorm * h

        fun pt(idx: Int) = Offset(joints[idx].first * w, joints[idx].second * h)

        // 骨骼連線
        for ((a, b) in edges) {
            val pa = pt(a); val pb = pt(b)
            val midY = (pa.y + pb.y) / 2f
            val dist = kotlin.math.abs(midY - sweepY)
            val glow = (1f - dist / (h * 0.25f)).coerceIn(0f, 1f)
            val alpha = 0.15f + 0.55f * glow
            drawLine(
                color = purpleBase.copy(alpha = alpha),
                start = pa,
                end = pb,
                strokeWidth = 1.5.dp.toPx()
            )
        }

        // 關節點
        for ((i, joint) in joints.withIndex()) {
            val p = Offset(joint.first * w, joint.second * h)
            val dist = kotlin.math.abs(p.y - sweepY)
            val glow = (1f - dist / (h * 0.20f)).coerceIn(0f, 1f)
            val r = if (i == 0) 6.dp.toPx() else 4.dp.toPx()  // 頭較大

            // 外光暈
            if (glow > 0.1f) {
                drawCircle(
                    color = Color.Black.copy(alpha = 0f).copy(
                        red = purpleBase.red, green = purpleBase.green, blue = purpleBase.blue,
                        alpha = 0.18f * glow
                    ),
                    radius = r * 2f,
                    center = p
                )
            }
            // 核心點
            val dotAlpha = 0.25f + 0.75f * glow
            drawCircle(color = purpleLight.copy(alpha = dotAlpha), radius = r, center = p)
        }

        // 掃描線（虛線效果：用短線段模擬）
        val lineAlpha = 0.45f * (0.6f + 0.4f * flicker)
        val dashLen = 4.dp.toPx()
        val gapLen = 3.dp.toPx()
        var x = 0f
        while (x < w) {
            drawLine(
                color = purpleLight.copy(alpha = lineAlpha),
                start = Offset(x, sweepY),
                end = Offset((x + dashLen).coerceAtMost(w), sweepY),
                strokeWidth = 1.dp.toPx()
            )
            x += dashLen + gapLen
        }
    }
}

@Composable
private fun FrameScrubber(
    thumbnails: List<Bitmap>,
    currentIndex: Int,
    onIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    displayCount: Int = 30
) {
    // 從全部幀等間隔取 displayCount 張顯示，避免縮圖太密
    val displayThumbnails = remember(thumbnails, displayCount) {
        if (thumbnails.size <= displayCount) thumbnails
        else (0 until displayCount).map { i ->
            thumbnails[i * (thumbnails.size - 1) / (displayCount - 1)]
        }
    }
    var totalWidth by remember { mutableStateOf(1f) }
    val fraction = currentIndex.toFloat() / (thumbnails.size - 1).coerceAtLeast(1)

    Box(
        modifier = modifier
            .height(52.dp)
            .background(Color.Black)
            .pointerInput(thumbnails.size) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitPointerEvent()
                        val pos = down.changes.firstOrNull()?.position ?: continue
                        totalWidth = size.width.toFloat()
                        val idx = ((pos.x / totalWidth) * (thumbnails.size - 1))
                            .toInt().coerceIn(0, thumbnails.lastIndex)
                        onIndexChange(idx)
                        down.changes.forEach { it.consume() }

                        // 追蹤後續移動直到手指抬起
                        var dragging = true
                        while (dragging) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                dragging = false
                            } else {
                                totalWidth = size.width.toFloat()
                                val newIdx = ((change.position.x / totalWidth) * (thumbnails.size - 1))
                                    .toInt().coerceIn(0, thumbnails.lastIndex)
                                onIndexChange(newIdx)
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        // 縮圖列：Canvas 連續繪製，無縫隙（顯示用縮圖，最多 displayCount 張）
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (displayThumbnails.isNotEmpty()) {
                val slotW = size.width / displayThumbnails.size
                drawIntoCanvas { canvas ->
                    displayThumbnails.forEachIndexed { i, bmp ->
                        val bmpAspect = bmp.width.toFloat() / bmp.height
                        val slotAspect = slotW / size.height
                        val (drawW, drawH, drawX, drawY) = if (bmpAspect > slotAspect) {
                            val h = size.height; val w = h * bmpAspect
                            arrayOf(w, h, i * slotW + (slotW - w) / 2, 0f)
                        } else {
                            val w = slotW; val h = w / bmpAspect
                            arrayOf(w, h, i * slotW, (size.height - h) / 2)
                        }
                        val src = android.graphics.Rect(0, 0, bmp.width, bmp.height)
                        val dst = android.graphics.RectF(drawX, drawY, drawX + drawW, drawY + drawH)
                        canvas.nativeCanvas.save()
                        canvas.nativeCanvas.clipRect(android.graphics.RectF(i * slotW, 0f, (i + 1) * slotW, size.height))
                        canvas.nativeCanvas.drawBitmap(bmp, src, dst, null)
                        canvas.nativeCanvas.restore()
                    }
                }
            }
        }
        // 右側暗色遮罩
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(1f - fraction)
                .align(Alignment.CenterEnd)
                .background(Color.Black.copy(alpha = 0.5f))
        )
        // 位置指示線
        val density = androidx.compose.ui.platform.LocalDensity.current
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = with(density) { (fraction * totalWidth).toDp() - 1.dp })
                .width(2.dp)
                .fillMaxHeight()
                .background(Color(0xFFCC44FF))
        )
    }
}

@Composable
private fun AngleGrid(
    poseResults: List<PoseResult>,
    currentPose: PoseResult?,
    modifier: Modifier = Modifier,
    onSelectJoint: (JointAngle) -> Unit,
    isLandscape: Boolean = false
) {
    fun poseAngle(pose: PoseResult?, joint: JointAngle): Float? = pose?.let {
        val a = it.keypoints.getOrNull(joint.a.idx) ?: return@let null
        val b = it.keypoints.getOrNull(joint.b.idx) ?: return@let null
        val c = it.keypoints.getOrNull(joint.c.idx) ?: return@let null
        if (a.worldX != 0f || b.worldX != 0f || c.worldX != 0f)
            calcAngle3D(a, b, c) else calcAngle(a, b, c)
    }

    val joints = JointAngle.entries.toTypedArray()
    val columns = if (isLandscape) 4 else 2

    if (isLandscape) {
        // 橫向：固定 2 列 4 欄，不可滾動，填滿高度
        Column(
            modifier = modifier.background(DarkSurface).padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(joints.take(4), joints.drop(4)).forEach { row ->
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    row.forEach { joint ->
                        val currentAngle = poseAngle(currentPose, joint)
                        val allAngles = poseResults.mapNotNull { poseAngle(it, joint) }
                        AngleCard(
                            label = joint.label,
                            angle = currentAngle,
                            minAngle = allAngles.minOrNull(),
                            maxAngle = allAngles.maxOrNull(),
                            onClick = { onSelectJoint(joint) },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = modifier.background(DarkSurface).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(joints) { joint ->
                val currentAngle = poseAngle(currentPose, joint)
                val allAngles = poseResults.mapNotNull { poseAngle(it, joint) }
                AngleCard(
                    label = joint.label,
                    angle = currentAngle,
                    minAngle = allAngles.minOrNull(),
                    maxAngle = allAngles.maxOrNull(),
                    onClick = { onSelectJoint(joint) }
                )
            }
        }
    }
}

@Composable
private fun AngleCard(
    label: String,
    angle: Float?,
    minAngle: Float?,
    maxAngle: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val color = angle?.let {
        when {
            it > 150f -> AngleGreen
            it > 100f -> AngleOrange
            it > 50f -> AngleBlue
            else -> AngleRed
        }
    } ?: Color.White.copy(alpha = 0.3f)

    val baseModifier = if (modifier == Modifier) Modifier.fillMaxWidth().aspectRatio(1.6f) else modifier

    Box(
        modifier = baseModifier
            .clip(RoundedCornerShape(12.dp))
            .background(DarkCard)
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = Color.White.copy(alpha = 0.6f))
            Text(
                text = if (angle != null) "${angle.toInt()}°" else "--",
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = color
            )
            if (minAngle != null && maxAngle != null) {
                Text(
                    "${minAngle.toInt()}° – ${maxAngle.toInt()}°",
                    fontSize = 10.sp,
                    color = Color.White.copy(alpha = 0.35f)
                )
            }
        }
    }
}

@Composable
private fun JointDetailPanel(
    joint: JointAngle,
    frames: List<Pair<Bitmap, PoseResult?>>,
    currentFrameIdx: Int,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onFrameChange: (Int) -> Unit
) {
    // 每幀對應的角度（null = 該幀無偵測到人）
    val frameAngles: List<Float?> = frames.map { (_, pose) ->
        pose?.let {
            val a = it.keypoints.getOrNull(joint.a.idx) ?: return@let null
            val b = it.keypoints.getOrNull(joint.b.idx) ?: return@let null
            val c = it.keypoints.getOrNull(joint.c.idx) ?: return@let null
            if (a.worldX != 0f || b.worldX != 0f || c.worldX != 0f)
                calcAngle3D(a, b, c) else calcAngle(a, b, c)
        }
    }

    val currentAngle = frameAngles.getOrNull(currentFrameIdx)
    val validAngles = frameAngles.filterNotNull()
    val minAngle = validAngles.minOrNull() ?: 0f
    val maxAngle = validAngles.maxOrNull() ?: 0f
    val avgAngle = if (validAngles.isNotEmpty()) validAngles.average().toFloat() else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(joint.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            TextButton(onClick = onDismiss) { Text("返回", color = AccentBlue) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("最小", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
                Text("${minAngle.toInt()}°", fontSize = 18.sp, color = AngleRed, fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("目前", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
                Text(
                    if (currentAngle != null) "${currentAngle.toInt()}°" else "${avgAngle.toInt()}°",
                    fontSize = 28.sp, color = Color(0xFFCC44FF), fontWeight = FontWeight.Bold
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("最大", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
                Text("${maxAngle.toInt()}°", fontSize = 18.sp, color = AccentBlue, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (frameAngles.isNotEmpty()) {
            AngleLineChart(
                frameAngles = frameAngles,
                currentIdx = currentFrameIdx,
                modifier = Modifier.fillMaxWidth().weight(1f),
                onSeek = onFrameChange
            )
        }
    }
}

@Composable
private fun AngleLineChart(
    frameAngles: List<Float?>,
    currentIdx: Int,
    modifier: Modifier = Modifier,
    onSeek: ((Int) -> Unit)? = null
) {
    var chartWidth by remember { mutableStateOf(1f) }
    val density = LocalDensity.current

    fun xToIdx(x: Float) = ((x / chartWidth) * (frameAngles.size - 1))
        .toInt().coerceIn(0, frameAngles.lastIndex)

    val gestureModifier = if (onSeek != null) {
        modifier.pointerInput(frameAngles.size) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent()
                    val pos = down.changes.firstOrNull()?.position ?: continue
                    chartWidth = size.width.toFloat()
                    onSeek(xToIdx(pos.x))
                    down.changes.forEach { it.consume() }
                    var dragging = true
                    while (dragging) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull()
                        if (change == null || !change.pressed) {
                            dragging = false
                        } else {
                            chartWidth = size.width.toFloat()
                            onSeek(xToIdx(change.position.x))
                            change.consume()
                        }
                    }
                }
            }
        }
    } else modifier

    val validAngles = frameAngles.filterNotNull()
    val maxVal = 300f
    val minVal = 0f
    val range = 300f

    // y-axis labels (4 marks)
    val yLabels = (0..3).map { i ->
        val v = maxVal - (range * i / 3)
        "${v.toInt()}°"
    }
    val xAxisPaddingPx = with(density) { 28.dp.toPx() }
    val yAxisPaddingPx = with(density) { 36.dp.toPx() }
    val purpleColor = Color(0xFFCC44FF)

    Canvas(modifier = gestureModifier) {
        chartWidth = size.width
        val w = size.width - yAxisPaddingPx
        val h = size.height - xAxisPaddingPx
        val total = (frameAngles.size - 1).coerceAtLeast(1)

        // 背景格線 + y 軸標籤
        val labelPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.argb(128, 255, 255, 255)
            textSize = with(density) { 10.sp.toPx() }
            isAntiAlias = true
        }
        for (i in 0..3) {
            val y = h * i / 3
            drawLine(Color.White.copy(alpha = 0.1f), Offset(0f, y), Offset(w, y), strokeWidth = 0.5.dp.toPx())
            // y-axis label on the right
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(yLabels[i], w + 4.dp.toPx(), y + with(density) { 4.sp.toPx() }, labelPaint)
            }
        }

        // x 軸時間標籤（5 個）
        val xLabelCount = 5
        for (i in 0 until xLabelCount) {
            val x = w * i / (xLabelCount - 1)
            val secVal = frameAngles.size.toFloat() / 10f * i / (xLabelCount - 1)
            drawIntoCanvas { canvas ->
                val label = String.format("%.1fs", secVal)
                val tw = labelPaint.measureText(label)
                canvas.nativeCanvas.drawText(label, x - tw / 2, h + with(density) { 16.sp.toPx() }, labelPaint)
            }
        }

        // 填充漸層區域
        val fillPath = Path()
        var started = false
        var firstX = 0f
        var lastX = 0f
        frameAngles.forEachIndexed { idx, angle ->
            val x = w * idx / total
            if (angle != null) {
                val y = h - (h * (angle - minVal) / range)
                if (!started) { fillPath.moveTo(x, h); fillPath.lineTo(x, y); started = true; firstX = x }
                else fillPath.lineTo(x, y)
                lastX = x
            } else if (started) {
                fillPath.lineTo(lastX, h); fillPath.close()
                started = false
            }
        }
        if (started) { fillPath.lineTo(lastX, h); fillPath.close() }
        drawPath(
            fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(purpleColor.copy(alpha = 0.25f), Color.Transparent),
                startY = 0f, endY = h
            )
        )

        // 折線
        val linePath = Path()
        var penDown = false
        frameAngles.forEachIndexed { idx, angle ->
            val x = w * idx / total
            if (angle != null) {
                val y = h - (h * (angle - minVal) / range)
                if (!penDown) { linePath.moveTo(x, y); penDown = true } else linePath.lineTo(x, y)
            } else { penDown = false }
        }
        drawPath(linePath, color = purpleColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))

        // 當前幀游標線 + 圓點
        val cx = w * currentIdx / total
        val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
        drawLine(
            Color.White.copy(alpha = 0.6f), Offset(cx, 0f), Offset(cx, h),
            strokeWidth = 1.5.dp.toPx(), pathEffect = dashEffect
        )
        frameAngles.getOrNull(currentIdx)?.let { angle ->
            val cy = h - (h * (angle - minVal) / range)
            drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(cx, cy))
            drawCircle(purpleColor, radius = 3.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

private fun DrawScope.drawSkeleton(
    pose: PoseResult,
    canvasW: Float,
    canvasH: Float,
    bitmapW: Float,
    bitmapH: Float
) {
    // ContentScale.Crop：等比縮放到填滿，置中裁切
    val scale = maxOf(canvasW / bitmapW, canvasH / bitmapH)
    val offsetX = (canvasW - bitmapW * scale) / 2f
    val offsetY = (canvasH - bitmapH * scale) / 2f

    fun toScreen(kp: Keypoint) = Offset(
        x = kp.x * bitmapW * scale + offsetX,
        y = kp.y * bitmapH * scale + offsetY
    )

    skeletonEdges.forEach { (from, to) ->
        val kpA = pose.keypoints.getOrNull(from.idx) ?: return@forEach
        val kpB = pose.keypoints.getOrNull(to.idx) ?: return@forEach
        if (kpA.confidence < 0.3f || kpB.confidence < 0.3f) return@forEach
        drawLine(
            color = Color.White,
            start = toScreen(kpA),
            end = toScreen(kpB),
            strokeWidth = 2.dp.toPx()
        )
    }
    pose.keypoints.forEach { kp ->
        if (kp.confidence < 0.3f) return@forEach
        drawCircle(Color.White, radius = 4.dp.toPx(), center = toScreen(kp))
    }
}

// ContentScale.Fit：等比縮放到完整顯示（不裁切），置中
private fun DrawScope.drawSkeletonFit(
    pose: PoseResult, canvasW: Float, canvasH: Float, bitmapW: Float, bitmapH: Float
) {
    val scale = minOf(canvasW / bitmapW, canvasH / bitmapH)
    val offsetX = (canvasW - bitmapW * scale) / 2f
    val offsetY = (canvasH - bitmapH * scale) / 2f

    fun toScreen(kp: Keypoint) = Offset(kp.x * bitmapW * scale + offsetX, kp.y * bitmapH * scale + offsetY)

    skeletonEdges.forEach { (from, to) ->
        val kpA = pose.keypoints.getOrNull(from.idx) ?: return@forEach
        val kpB = pose.keypoints.getOrNull(to.idx) ?: return@forEach
        if (kpA.confidence < 0.3f || kpB.confidence < 0.3f) return@forEach
        drawLine(Color.White, toScreen(kpA), toScreen(kpB), strokeWidth = 2.dp.toPx())
    }
    pose.keypoints.forEach { kp ->
        if (kp.confidence < 0.3f) return@forEach
        drawCircle(Color.White, radius = 4.dp.toPx(), center = toScreen(kp))
    }
}

private fun scaledBitmap(src: Bitmap, shortSide: Int): Bitmap {
    val (w, h) = src.width to src.height
    if (minOf(w, h) <= shortSide) return src
    return if (w < h) {
        Bitmap.createScaledBitmap(src, shortSide, h * shortSide / w, true)
    } else {
        Bitmap.createScaledBitmap(src, w * shortSide / h, shortSide, true)
    }
}

// 將骨架疊加在 bitmap 上，產生新的 bitmap
private fun drawSkeletonOnBitmap(src: Bitmap, pose: PoseResult?): Bitmap {
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    if (pose == null) return out
    val canvas = android.graphics.Canvas(out)
    val w = out.width.toFloat()
    val h = out.height.toFloat()

    val linePaint = AndroidPaint().apply {
        color = android.graphics.Color.argb(200, 0, 255, 120)
        strokeWidth = w * 0.008f
        isAntiAlias = true
        style = AndroidPaint.Style.STROKE
    }
    val dotPaint = AndroidPaint().apply {
        color = android.graphics.Color.argb(230, 255, 255, 255)
        isAntiAlias = true
        style = AndroidPaint.Style.FILL
    }
    val dotRadius = w * 0.012f

    for ((a, b) in skeletonEdges) {
        val kpA = pose.keypoints.getOrNull(a.idx) ?: continue
        val kpB = pose.keypoints.getOrNull(b.idx) ?: continue
        if (kpA.confidence < 0.3f || kpB.confidence < 0.3f) continue
        canvas.drawLine(kpA.x * w, kpA.y * h, kpB.x * w, kpB.y * h, linePaint)
    }
    for (kp in pose.keypoints) {
        if (kp.confidence < 0.3f) continue
        canvas.drawCircle(kp.x * w, kp.y * h, dotRadius, dotPaint)
    }
    return out
}

// 將含骨架的幀序列匯出為 MP4
private suspend fun exportSkeletonVideo(
    context: Context,
    frames: List<Pair<Bitmap, PoseResult?>>,
    onProgress: (Float) -> Unit
): java.io.File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val first = frames.first().first
    val vidW = if (first.width % 2 == 0) first.width else first.width + 1
    val vidH = if (first.height % 2 == 0) first.height else first.height + 1
    val fps = 10
    val bitrate = 5_000_000

    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(Date())
    val outFile = java.io.File(context.cacheDir, "skeleton_$timestamp.mp4")

    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, vidW, vidH).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    val surface = codec.createInputSurface()
    codec.start()

    val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var trackIndex = -1
    var muxerStarted = false
    val bufInfo = MediaCodec.BufferInfo()
    val frameIntervalUs = 1_000_000L / fps

    fun drain(eos: Boolean) {
        val timeout = if (eos) 10_000L else 0L
        var done = false
        while (!done) {
            val idx = codec.dequeueOutputBuffer(bufInfo, timeout)
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start(); muxerStarted = true
                }
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null && bufInfo.size > 0 && muxerStarted &&
                        bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(trackIndex, buf, bufInfo)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                }
                else -> if (!eos) done = true
            }
        }
    }

    frames.forEachIndexed { i, (bmp, pose) ->
        val skeletonBmp = drawSkeletonOnBitmap(bmp, pose)
        val c = surface.lockCanvas(null)
        if (c != null) {
            c.drawBitmap(
                Bitmap.createScaledBitmap(skeletonBmp, vidW, vidH, true),
                0f, 0f, null
            )
            surface.unlockCanvasAndPost(c)
        }
        skeletonBmp.recycle()
        drain(false)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            onProgress((i + 1f) / frames.size)
        }
    }

    codec.signalEndOfInputStream()
    drain(true)
    codec.stop(); codec.release(); surface.release()
    if (muxerStarted) muxer.stop()
    muxer.release()

    outFile
}

private suspend fun saveVideoToGallery(context: android.content.Context, file: java.io.File) =
    withContext(Dispatchers.IO) {
        val fileName = "skeleton_${System.currentTimeMillis()}.mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ReplayCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            val dest = java.io.File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                fileName
            )
            file.copyTo(dest, overwrite = true)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
        }
    }

