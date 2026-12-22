package com.oldlauncher.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Keeps small private copies of photos, so they still show if the original is deleted. */
class Photos(private val context: Context) {
    private val dir = File(context.filesDir, "photos").apply { mkdirs() }

    /** Copies the picture and returns its file name, or null if it can't be read. */
    suspend fun import(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val name = "${UUID.randomUUID()}.jpg"
            val bitmap = decode(uri)
            File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            name
        }.onFailure { Log.w("Photos", "Could not import photo", it) }.getOrNull()
    }

    /** Keeps a picture made by the app, such as a web site's icon, and returns its file name. */
    suspend fun save(bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        runCatching {
            val name = "${UUID.randomUUID()}.png"
            File(dir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            name
        }.onFailure { Log.w("Photos", "Could not save picture", it) }.getOrNull()
    }

    suspend fun load(name: String): Bitmap? = withContext(Dispatchers.IO) {
        BitmapFactory.decodeFile(File(dir, name).path)
    }

    /** Removes pictures that nothing on the page uses any more. */
    fun prune(config: Config) {
        val used = config.items.flatMap {
            when (it) {
                is Person -> listOfNotNull(it.photo)
                is WebLink -> listOfNotNull(it.photo, it.icon)
                is WidgetButton -> listOfNotNull(it.picture)
                is AppLink, is Widget, is Controls, is MediaButtons, AllApps -> emptyList()
            }
        }.toSet()
        dir.listFiles()?.filterNot { it.name in used }?.forEach { it.delete() }
    }

    private fun decode(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(sampleSize(info.size.width, info.size.height))
            }
        }
        fun open() = checkNotNull(context.contentResolver.openInputStream(uri))
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, options) }
        options.inSampleSize = sampleSize(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        val bitmap = checkNotNull(open().use { BitmapFactory.decodeStream(it, null, options) })
        val degrees = when (open().use { ExifInterface(it) }.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bitmap
        }
        val turn = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, turn, true)
    }

    private fun sampleSize(width: Int, height: Int): Int = (minOf(width, height) / TARGET_PX).coerceAtLeast(1)

    private companion object {
        const val TARGET_PX = 600
    }
}
