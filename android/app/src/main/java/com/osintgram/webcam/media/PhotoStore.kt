package com.osintgram.webcam.media

import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Photos taken from the home screen.
 *
 * Saved into the app's own pictures folder, which needs no permission, and on
 * Android 10+ also published to the system gallery so they appear in Photos.
 */
object PhotoStore {

    private const val FOLDER = "Wireless Webcam"

    data class Shot(val file: File, val takenAt: Long)

    private fun directory(context: Context): File =
        File(
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
            FOLDER,
        ).apply { mkdirs() }

    /** Writes one JPEG and returns the file, or null when there was no frame. */
    fun save(context: Context, jpeg: ByteArray?): File? {
        if (jpeg == null || jpeg.isEmpty()) return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(directory(context), "webcam-$stamp.jpg")
        runCatching { file.writeBytes(jpeg) }.getOrNull() ?: return null
        publishToGallery(context, file)
        return file
    }

    /** Newest first. */
    fun recent(context: Context, limit: Int = 24): List<Shot> =
        directory(context).listFiles { file -> file.extension.equals("jpg", true) }
            ?.sortedByDescending { it.lastModified() }
            ?.take(limit)
            ?.map { Shot(it, it.lastModified()) }
            ?: emptyList()

    fun decode(file: File, maxSize: Int = 512) =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
                sample *= 2
            }
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull()

    /** Android 10+ only: copy into the shared Pictures collection. */
    private fun publishToGallery(context: Context, file: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$FOLDER",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri: Uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return
            resolver.openOutputStream(uri)?.use { output -> file.inputStream().use { it.copyTo(output) } }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }
}
