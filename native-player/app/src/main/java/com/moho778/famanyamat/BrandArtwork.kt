package com.moho778.famanyamat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64

/** تصویر برند اصلی نسخه‌ی قبلی؛ در صفحه‌ی خوش‌آمد و جلد پیش‌فرض اعلان استفاده می‌شود. */
fun loadBrandArtwork(context: Context): Bitmap? = runCatching {
    val encoded = context.assets.open("brand-art.webp.b64").bufferedReader().use { it.readText() }
    val bytes = Base64.decode(encoded, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()
