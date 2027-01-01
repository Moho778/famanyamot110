package com.moho778.famanyamat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.max

data class TagData(val title: String, val artist: String, val album: String, val cover: ByteArray?)

object TagEditor {

    fun read(context: Context, uri: Uri): TagData? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            TagData(
                title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: "",
                artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "",
                album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "",
                cover = r.embeddedPicture
            )
        } finally {
            r.release()
        }
    }.getOrNull()

    /** عکس جلد داخل فایل (اگر باشد) به‌صورت Bitmap کوچک‌شده. */
    // کش بر اساس حجم واقعی بیت‌مپ‌ها (نه تعداد) و حداکثر یک‌هشتم حافظه‌ی مجاز برنامه
    private val coverCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8L).coerceIn(4L shl 20, 48L shl 20).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** همه‌ی اندازه‌های ذخیره‌شده‌ی جلد این فایل را پاک می‌کند (بعد از تغییر تگ). */
    fun invalidateCover(uri: Uri) {
        val prefix = uri.toString() + "@"
        coverCache.snapshot().keys.filter { it.startsWith(prefix) }.forEach { coverCache.remove(it) }
    }

    fun coverBitmap(context: Context, uri: Uri, maxSide: Int = 900): Bitmap? {
        val key = uri.toString() + "@" + maxSide
        coverCache.get(key)?.let { return it }
        val bmp = loadCover(context, uri, maxSide)
        if (bmp != null) coverCache.put(key, bmp)
        return bmp
    }

    private fun loadCover(context: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val bytes = r.embeddedPicture ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample })
        } finally {
            r.release()
        }
    }.getOrNull()

    private fun extensionFor(context: Context, uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        val ext = name?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..5 }
        if (ext != null) return ext
        return when (context.contentResolver.getType(uri)) {
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "m4a"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/wav", "audio/x-wav" -> "wav"
            else -> "mp3"
        }
    }

    private fun setOrDelete(tag: Tag, key: FieldKey, value: String) {
        if (value.isBlank()) tag.deleteField(key) else tag.setField(key, value)
    }

    /**
     * فایل را به حافظه‌ی موقت کپی می‌کند، تگ را با jaudiotagger می‌نویسد
     * و نتیجه را روی همان URI برمی‌گرداند. نیازمند مجوز نوشتن روی URI است.
     * coverChanged=true و cover=null یعنی حذف جلد.
     */
    fun write(
        context: Context, uri: Uri, title: String?, artist: String?, album: String?,
        cover: ByteArray?, coverChanged: Boolean
    ): Result<Unit> = runCatching {
        // فقط فیلدهای تغییرکرده (null = دست‌نخورده)؛ بدون تغییر هیچ‌چیز روی فایل نوشته نمی‌شود
        require(title != null || artist != null || album != null || coverChanged) { "تغییری برای ذخیره وجود ندارد" }
        val suffix = "." + extensionFor(context, uri)
        val originalBackup = File.createTempFile("faya_original_", suffix, context.cacheDir)
        val editedFile = File(context.cacheDir, "faya_edited_" + originalBackup.name)
        val verificationFile = File(context.cacheDir, "faya_verify_" + originalBackup.name)
        var destinationWriteStarted = false
        var preserveBackupForRecovery = false
        try {
            // Keep a byte-for-byte backup before making any change to the user file.
            context.contentResolver.openInputStream(uri)?.use { input ->
                originalBackup.outputStream().use { output -> input.copyTo(output) }
            } ?: error("امکان خواندن فایل اصلی وجود ندارد")
            require(originalBackup.length() > 0L) { "فایل صوتی خالی است یا قابل خواندن نیست" }

            // Edit only the temporary copy. The original URI remains untouched up to this point.
            originalBackup.inputStream().use { input ->
                editedFile.outputStream().use { output -> input.copyTo(output) }
            }
            val audio = AudioFileIO.read(editedFile)
            val tag = audio.tagOrCreateAndSetDefault
            title?.let { setOrDelete(tag, FieldKey.TITLE, it) }
            artist?.let { setOrDelete(tag, FieldKey.ARTIST, it) }
            album?.let { setOrDelete(tag, FieldKey.ALBUM, it) }
            if (coverChanged) {
                tag.deleteArtworkField()
                if (cover != null) {
                    val art = ArtworkFactory.getNew()
                    art.binaryData = cover
                    art.mimeType = "image/jpeg"
                    art.pictureType = 3
                    art.description = ""
                    tag.setField(art)
                }
            }
            AudioFileIO.write(audio)
            require(editedFile.isFile && editedFile.length() > 0L) { "فایل ویرایش‌شده معتبر نیست" }
            // Re-open the edited file before touching the original URI.
            AudioFileIO.read(editedFile)

            // rwt requests read/write access and truncation. If the provider rejects it,
            // the operation fails before reporting success and the backup remains available.
            val destination = context.contentResolver.openOutputStream(uri, "rwt")
                ?: error("امکان نوشتن روی فایل اصلی وجود ندارد")
            destinationWriteStarted = true
            destination.use { output ->
                editedFile.inputStream().use { input -> input.copyTo(output) }
                output.flush()
            }

            // Verify the actual destination, not just the temporary file.
            context.contentResolver.openInputStream(uri)?.use { input ->
                verificationFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("امکان بررسی فایل ذخیره‌شده وجود ندارد")
            require(verificationFile.length() == editedFile.length() &&
                sha256(verificationFile) == sha256(editedFile)) {
                "بررسی فایل ذخیره‌شده ناموفق بود"
            }
            AudioFileIO.read(verificationFile)
            invalidateCover(uri)
        } catch (failure: Throwable) {
            if (destinationWriteStarted && originalBackup.exists() && originalBackup.length() > 0L) {
                try {
                    context.contentResolver.openOutputStream(uri, "rwt")?.use { output ->
                        originalBackup.inputStream().use { input -> input.copyTo(output) }
                        output.flush()
                    } ?: error("provider returned null while restoring backup")
                } catch (restoreFailure: Throwable) {
                    failure.addSuppressed(restoreFailure)
                    preserveBackupForRecovery = true
                    throw IllegalStateException(
                        "ذخیره ناموفق بود و بازیابی خودکار فایل نیز کامل نشد. نسخه پشتیبان بازیابی در حافظه موقت برنامه نگه داشته شد: ${originalBackup.name}",
                        failure
                    )
                }
            }
            throw failure
        } finally {
            if (!preserveBackupForRecovery) originalBackup.delete()
            editedFile.delete()
            verificationFile.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** بایت‌های عکس را کوچک‌شده (نه اندازه‌ی کامل) به Bitmap تبدیل می‌کند تا حافظه پر نشود. */
    fun decodeSampled(bytes: ByteArray, maxSide: Int = 600): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    /** تصویر انتخابی را کوچک و به JPEG تبدیل می‌کند تا فایل صوتی حجیم نشود. */
    fun prepareCover(context: Context, uri: Uri, maxSide: Int = 1000): ByteArray? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("decode failed")
        val big = max(bmp.width, bmp.height)
        val scaled = if (big > maxSide) {
            val ratio = maxSide.toFloat() / big
            Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
        } else bmp
        ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }.getOrNull()
}
