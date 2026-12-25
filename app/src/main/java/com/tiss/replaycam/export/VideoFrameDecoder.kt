package com.tiss.replaycam.export

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat

suspend fun decodeVideoFrames(
    path: String,
    targetShortSide: Int,
    sampleFPS: Double = 0.0,
    onFrame: suspend (frameIdx: Int, total: Int, bmp: Bitmap, timeMs: Long) -> Unit
) {
    val extractor = MediaExtractor()
    extractor.setDataSource(path)

    val trackIdx = (0 until extractor.trackCount).firstOrNull { i ->
        extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
    } ?: run { extractor.release(); return }

    extractor.selectTrack(trackIdx)
    val format = extractor.getTrackFormat(trackIdx)
    val mime = format.getString(MediaFormat.KEY_MIME)!!
    val srcW = format.getInteger(MediaFormat.KEY_WIDTH)
    val srcH = format.getInteger(MediaFormat.KEY_HEIGHT)
    val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION))
        format.getLong(MediaFormat.KEY_DURATION) else 0L

    val scaleF = targetShortSide.toFloat() / minOf(srcW, srcH)
    val outW = ((srcW * scaleF).toInt()).let { if (it % 2 != 0) it + 1 else it }
    val outH = ((srcH * scaleF).toInt()).let { if (it % 2 != 0) it + 1 else it }

    format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)

    val codec = MediaCodec.createDecoderByType(mime)
    codec.configure(format, null, null, 0)
    codec.start()

    val bufInfo = MediaCodec.BufferInfo()
    var frameIdx = 0
    val fpsHint = if (format.containsKey(MediaFormat.KEY_FRAME_RATE))
        format.getInteger(MediaFormat.KEY_FRAME_RATE) else 30
    val estimatedTotal = ((durationUs / 1_000_000.0) * fpsHint).toInt().coerceAtLeast(1)

    val sampleIntervalMs = if (sampleFPS > 0) (1000.0 / sampleFPS).toLong() else 0L
    var lastSampledMs = -sampleIntervalMs

    var inputDone = false
    var outputDone = false

    try {
        while (!outputDone) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(5_000L)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outIdx = codec.dequeueOutputBuffer(bufInfo, 5_000L)
            if (outIdx >= 0) {
                if (bufInfo.size > 0 && bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val image = codec.getOutputImage(outIdx)
                    val timeMs = bufInfo.presentationTimeUs / 1000L
                    if (image != null) {
                        val shouldSample = sampleIntervalMs <= 0 || (timeMs - lastSampledMs) >= sampleIntervalMs
                        if (shouldSample) {
                            val bmp = yuvImageToBitmap(image, outW, outH)
                            lastSampledMs = timeMs
                            image.close()
                            val sampledTotal = if (sampleFPS > 0 && durationUs > 0)
                                (durationUs / 1000.0 / 1000.0 * sampleFPS).toInt().coerceAtLeast(1)
                            else estimatedTotal
                            onFrame(frameIdx, sampledTotal, bmp, timeMs)
                            frameIdx++
                        } else {
                            image.close()
                        }
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
    } finally {
        codec.stop()
        codec.release()
        extractor.release()
    }
}

fun yuvImageToBitmap(image: android.media.Image, outW: Int, outH: Int): Bitmap {
    val w = image.width
    val h = image.height
    val planes = image.planes
    val yBuf = planes[0].buffer
    val uBuf = planes[1].buffer
    val vBuf = planes[2].buffer
    val yStride = planes[0].rowStride
    val uvStride = planes[1].rowStride
    val uvPixelStride = planes[1].pixelStride

    val argb = IntArray(w * h)
    for (row in 0 until h) {
        for (col in 0 until w) {
            val yVal = yBuf.get(row * yStride + col).toInt() and 0xFF
            val uvRow = row / 2
            val uvCol = col / 2
            val uvIdx = uvRow * uvStride + uvCol * uvPixelStride
            val uVal = (uBuf.get(uvIdx).toInt() and 0xFF) - 128
            val vVal = (vBuf.get(uvIdx).toInt() and 0xFF) - 128
            val r = (yVal + 1.370705f * vVal).toInt().coerceIn(0, 255)
            val g = (yVal - 0.698001f * vVal - 0.337633f * uVal).toInt().coerceIn(0, 255)
            val b = (yVal + 1.732446f * uVal).toInt().coerceIn(0, 255)
            argb[row * w + col] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    val full = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
    if (w == outW && h == outH) return full
    val scaled = Bitmap.createScaledBitmap(full, outW, outH, true)
    full.recycle()
    return scaled
}
