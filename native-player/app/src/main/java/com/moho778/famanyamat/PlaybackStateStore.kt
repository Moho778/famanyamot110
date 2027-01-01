package com.moho778.famanyamat

import android.content.SharedPreferences
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player

/**
 * ذخیره و بازیابی صف پخش، آهنگ جاری و ثانیه‌ی توقف تا بعد از بستن برنامه ادامه پیدا کند.
 * صف خالی هم عمداً ذخیره می‌شود تا صف قدیمی دوباره برنگردد.
 */
object PlaybackStateStore {
    private const val KEY_QUEUE = "pb_queue"
    private const val KEY_INDEX = "pb_index"
    private const val KEY_POS = "pb_pos"
    private const val KEY_SHUFFLE = "pb_shuffle"
    private const val KEY_REPEAT = "pb_repeat"

    data class Restored(
        val items: List<MediaItem>, val index: Int, val positionMs: Long,
        val shuffle: Boolean, val repeatMode: Int
    )

    fun saveQueue(prefs: SharedPreferences, player: Player) {
        val count = minOf(player.mediaItemCount.coerceAtLeast(0), MAX_SAVED_QUEUE)
        val items = (0 until count).map { i ->
            val item = player.getMediaItemAt(i)
            SavedQueueItem(
                item.mediaId,
                item.mediaMetadata.title?.toString() ?: "",
                item.mediaMetadata.artist?.toString() ?: ""
            )
        }
        prefs.edit().putString(KEY_QUEUE, QueueCodec.encode(items)).apply()
        savePosition(prefs, player)
    }

    fun savePosition(prefs: SharedPreferences, player: Player) {
        val count = player.mediaItemCount
        val edit = prefs.edit()
            .putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)
            .putInt(KEY_REPEAT, sanitizeRepeatMode(player.repeatMode))
        if (count <= 0) {
            edit.putInt(KEY_INDEX, 0).putLong(KEY_POS, 0L)
        } else {
            edit.putInt(KEY_INDEX, sanitizeIndex(player.currentMediaItemIndex, count))
                .putLong(KEY_POS, player.currentPosition.coerceAtLeast(0L))
        }
        edit.apply()
    }

    fun restore(prefs: SharedPreferences): Restored? {
        val saved = QueueCodec.decode(prefs.getString(KEY_QUEUE, null))
        if (saved.isEmpty()) return null
        val items = saved.map {
            Track(Uri.parse(it.id), it.title, it.artist.ifBlank { DEFAULT_ARTIST }).toMediaItem()
        }
        return Restored(
            items,
            sanitizeIndex(prefs.getInt(KEY_INDEX, 0), items.size),
            prefs.getLong(KEY_POS, 0L).coerceAtLeast(0L),
            prefs.getBoolean(KEY_SHUFFLE, false),
            sanitizeRepeatMode(prefs.getInt(KEY_REPEAT, 0))
        )
    }
}
