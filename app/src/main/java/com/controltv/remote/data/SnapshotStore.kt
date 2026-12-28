package com.controltv.remote.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import java.io.File
import java.io.IOException

class SnapshotStore(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "snapshots").apply { mkdirs() }
    private fun file(tvId: String) = File(dir, "$tvId.jpg")

    fun load(tvId: String): Bitmap? = file(tvId).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
    fun save(tvId: String, bitmap: Bitmap) {
        file(tvId).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
    }
    fun delete(tvId: String) { file(tvId).delete() }

    fun saveToGallery(bitmap: Bitmap) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "TV_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Control TV")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Gallery unavailable")
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
