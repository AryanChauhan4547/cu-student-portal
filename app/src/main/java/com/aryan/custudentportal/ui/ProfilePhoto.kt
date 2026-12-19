package com.aryan.custudentportal.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A user-selected portrait, stored privately and excluded from Android automatic backup. */
internal object ProfilePhotoFiles {
    private fun directory(context: Context) = File(context.noBackupFilesDir, "student-photos")

    suspend fun save(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") return@withContext null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
                bounds.outWidth.toLong() * bounds.outHeight > 64_000_000L) return@runCatching null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 720) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return@runCatching null
            var candidate: File? = null
            try {
                val dir = directory(context).apply { mkdirs() }
                candidate = File.createTempFile("portrait-", ".jpg", dir)
                val written = candidate.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (written) candidate.absolutePath else {
                    candidate.delete()
                    null
                }
            } catch (exception: Exception) {
                candidate?.delete()
                throw exception
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    private fun allowedFile(context: Context, path: String): File? {
        if (path.isBlank()) return null
        val file = File(path).canonicalFile
        val currentDir = directory(context).canonicalFile
        val old = File(context.filesDir, "profile_photo.jpg").canonicalFile
        return if (file.parentFile == currentDir || file == old) file else null
    }

    suspend fun read(context: Context, path: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val file = allowedFile(context, path)?.takeIf { it.isFile && it.length() in 1..4_000_000 }
                ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
                bounds.outWidth.toLong() * bounds.outHeight > 64_000_000L) return@runCatching null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 720) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }

    suspend fun removeOwnedCopy(context: Context, path: String) = withContext(Dispatchers.IO) {
        runCatching { allowedFile(context, path)?.delete() }
        Unit
    }

    fun removeAllOwnedCopies(context: Context) {
        directory(context).deleteRecursively()
    }
}

@Composable
internal fun rememberStudentPhoto(path: String): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    return produceState<ImageBitmap?>(null, path, context) {
        value = null
        value = ProfilePhotoFiles.read(context, path)
    }.value
}
