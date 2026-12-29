package com.controltv.remote.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.controltv.remote.scrcpy.AppPicture
import java.io.File

/** App artwork from the TV, kept so that tiles appear complete the moment the remote opens. */
class AppPictures(context: Context) {
    private val dir = File(context.noBackupFilesDir, "apps").apply { mkdirs() }

    fun load(packages: List<String>): Map<String, AppPicture> = packages.mapNotNull { name ->
        val file = listOf(true, false).map { file(name, it) }.firstOrNull(File::exists) ?: return@mapNotNull null
        BitmapFactory.decodeFile(file.path)?.let { name to AppPicture(it, file.name.endsWith(WIDE)) }
    }.toMap()

    /** Apps redesign their artwork now and then, so old copies are fetched again. */
    fun missing(packages: List<String>) = packages.filter { name ->
        listOf(true, false).none { System.currentTimeMillis() - file(name, it).lastModified() < MAX_AGE_MS }
    }

    fun save(name: String, picture: AppPicture) {
        file(name, !picture.wide).delete()
        file(name, picture.wide).outputStream().use { picture.bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }
    }

    private fun file(name: String, wide: Boolean) = File(dir, name.filter { it.isLetterOrDigit() || it in "._" } + if (wide) WIDE else ICON)

    private companion object {
        const val WIDE = "-wide.webp"
        const val ICON = "-icon.webp"
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
