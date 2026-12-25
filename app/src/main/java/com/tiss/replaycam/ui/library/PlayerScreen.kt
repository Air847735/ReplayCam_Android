package com.tiss.replaycam.ui.library

import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import android.media.MediaMetadataRetriever
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import com.tiss.replaycam.store.ClipStore
import com.tiss.replaycam.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerScreen(
    clipId: String,
    navController: NavController,
    clipStore: ClipStore
) {
    val clips by clipStore.clips.collectAsState()
    val clip = clips.find { it.id == clipId } ?: return
    val context = LocalContext.current
    val favoriteIDs by clipStore.favoriteIDs.collectAsState()
    val isFavorite = favoriteIDs.contains(clip.id)

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(clip.path))))
            prepare()
            playWhenReady = true
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    val scope = rememberCoroutineScope()
    var speed by remember { mutableStateOf(1f) }
    var isPlaying by remember { mutableStateOf(true) }
    var controlsVisible by remember { mutableStateOf(false) }
    var playbackFraction by remember { mutableStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableStateOf(0f) }
    var thumbnails by remember { mutableStateOf<List<Bitmap>>(emptyList()) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    DisposableEffect(Unit) { onDispose { exoPlayer.release() } }

    LaunchedEffect(speed) { exoPlayer.setPlaybackSpeed(speed) }

    // 播放中每 200ms 同步進度
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            val duration = exoPlayer.duration
            if (duration > 0) playbackFraction = (exoPlayer.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
            kotlinx.coroutines.delay(200)
        }
    }

    // 背景載入縮圖（不阻擋播放）
    LaunchedEffect(clip.path) {
        withContext(Dispatchers.IO) {
            val cached = ThumbnailCache.load(clip.path)
            if (cached != null) {
                withContext(Dispatchers.Main) { thumbnails = cached }
                return@withContext
            }
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(clip.path)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val thumbs = mutableListOf<Bitmap>()
            val count = ThumbnailCache.COUNT
            for (i in 0 until count) {
                val timeUs = durationMs * 1000L * i / count
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)?.let {
                    thumbs.add(it)
                    val snapshot = thumbs.toList()
                    withContext(Dispatchers.Main) { thumbnails = snapshot }
                }
            }
            retriever.release()
            ThumbnailCache.save(clip.path, thumbs)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { controlsVisible = !controlsVisible }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // 拖曳時疊縮圖，讓畫面即時跟著手指
        if (isScrubbing && thumbnails.isNotEmpty()) {
            val thumbIdx = (scrubFraction * (thumbnails.size - 1)).toInt().coerceIn(0, thumbnails.lastIndex)
            Image(
                bitmap = thumbnails[thumbIdx].asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 頂部列：返回
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
            IconButton(
                onClick = { navController.popBackStack() },
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 8.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.2f))
            ) {
                Icon(Icons.Default.Close, contentDescription = "返回", tint = Color.White, modifier = Modifier.size(20.dp))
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
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable {
                        if (isPlaying) exoPlayer.pause() else exoPlayer.play()
                        controlsVisible = false
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "暫停" else "播放",
                    tint = Color.Black,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        // 下方控制列
        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        ) {
            Surface(color = DarkSurface) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .navigationBarsPadding()
                ) {
                    ThumbnailScrubber(
                        thumbnails = thumbnails,
                        playbackFraction = playbackFraction,
                        onDragStart = {
                            isScrubbing = true
                            exoPlayer.pause()
                        },
                        onDragEnd = { fraction ->
                            isScrubbing = false
                            val duration = exoPlayer.duration
                            if (duration > 0) exoPlayer.seekTo((duration * fraction).toLong())
                            exoPlayer.play()
                        },
                        onScrub = { fraction ->
                            scrubFraction = fraction
                            playbackFraction = fraction
                        }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(0.25f to "¼×", 0.5f to "½×", 1f to "1×").forEach { (s, label) ->
                            FilterChip(
                                selected = speed == s,
                                onClick = { speed = s },
                                label = { Text(label, fontSize = 13.sp) },
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val favoriteScale by animateFloatAsState(
                            targetValue = if (isFavorite) 1.3f else 1f,
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                            label = "favoriteScale"
                        )
                        IconButton(
                            onClick = { clipStore.toggleFavorite(clip) },
                            modifier = Modifier.scale(favoriteScale)
                        ) {
                            Text(if (isFavorite) "⭐" else "☆", fontSize = 24.sp)
                        }
                        Spacer(modifier = Modifier.size(48.dp))
                        IconButton(onClick = {
                            scope.launch {
                                saveVideoToGallery(context, File(clip.path))
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(context, "影片已儲存到相簿", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(Icons.Default.Download, contentDescription = "儲存到相簿", tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThumbnailScrubber(
    thumbnails: List<Bitmap>,
    playbackFraction: Float,
    onDragStart: () -> Unit = {},
    onDragEnd: (Float) -> Unit = {},
    onScrub: (Float) -> Unit = {}
) {
    var totalWidth by remember { mutableStateOf(1f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val displayFraction = if (isDragging) dragFraction else playbackFraction

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitPointerEvent()
                        val pos = down.changes.firstOrNull()?.position ?: continue
                        totalWidth = size.width.toFloat()
                        isDragging = true
                        dragFraction = (pos.x / totalWidth).coerceIn(0f, 1f)
                        onDragStart()
                        onScrub(dragFraction)
                        down.changes.forEach { it.consume() }
                        var dragging = true
                        while (dragging) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                dragging = false
                                isDragging = false
                                onDragEnd(dragFraction)
                            } else {
                                totalWidth = size.width.toFloat()
                                dragFraction = (change.position.x / totalWidth).coerceIn(0f, 1f)
                                onScrub(dragFraction)
                                change.consume()
                            }
                        }
                    }
                }
            }
    ) {
        // 縮圖列：Canvas 連續繪製
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (thumbnails.isNotEmpty()) {
                val slotW = size.width / thumbnails.size
                drawIntoCanvas { canvas ->
                    thumbnails.forEachIndexed { i, bmp ->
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
        // 暗色遮罩
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(1f - displayFraction)
                .align(Alignment.CenterEnd)
                .background(Color.Black.copy(alpha = 0.5f))
        )
        // 進度線
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset(x = with(density) { (displayFraction * totalWidth).toDp() - 1.dp })
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White)
        )
    }
}

private suspend fun saveVideoToGallery(context: android.content.Context, file: File) =
    withContext(Dispatchers.IO) {
        val fileName = "replaycam_${System.currentTimeMillis()}.mp4"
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
            val dest = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), fileName)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("video/mp4"), null)
        }
    }
