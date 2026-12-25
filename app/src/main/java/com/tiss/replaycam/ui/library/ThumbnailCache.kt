package com.tiss.replaycam.ui.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

object ThumbnailCache {

    const val COUNT = 30

    private fun thumbDir(clipPath: String): File {
        val parent = File(clipPath).parentFile ?: File(clipPath)
        return File(parent, "thumbs")
    }

    private fun thumbFile(clipPath: String, index: Int): File {
        val base = File(clipPath).nameWithoutExtension
        return File(thumbDir(clipPath), "${base}_$index.jpg")
    }

    fun load(clipPath: String): List<Bitmap>? {
        val files = (0 until COUNT).map { thumbFile(clipPath, it) }
        if (files.any { !it.exists() }) return null
        return files.map { BitmapFactory.decodeFile(it.absolutePath) ?: return null }
    }

    fun save(clipPath: String, bitmaps: List<Bitmap>) {
        thumbDir(clipPath).mkdirs()
        bitmaps.forEachIndexed { i, bmp ->
            val f = thumbFile(clipPath, i)
            if (!f.exists()) {
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 60, it) }
            }
        }
    }

    fun delete(clipPath: String) {
        (0 until COUNT).forEach { thumbFile(clipPath, it).delete() }
    }
}
