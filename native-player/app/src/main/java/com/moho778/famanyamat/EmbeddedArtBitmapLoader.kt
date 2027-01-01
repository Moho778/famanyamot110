package com.moho778.famanyamat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * عکس جلد اعلان و صفحه‌ی قفل را از داخل خود فایل صوتی می‌خواند.
 * (artworkUri هر آهنگ همان URI فایل است.) اگر جلد نداشت، اعلان بدون عکس می‌ماند.
 */
class EmbeddedArtBitmapLoader(private val context: Context) : BitmapLoader {
    private val executor = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        executor.submit(Callable<Bitmap> {
            BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw IllegalStateException("decode failed")
        })

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        executor.submit(Callable<Bitmap> {
            TagEditor.coverBitmap(context, uri, 512) ?: loadBrandArtwork(context) ?: throw IllegalStateException("no artwork available")
        })
}
