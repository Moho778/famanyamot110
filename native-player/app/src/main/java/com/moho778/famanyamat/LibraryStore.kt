package com.moho778.famanyamat

import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val DEFAULT_ARTIST = "اطلاعات خواننده در دسترس نیست"

data class Track(
    val uri: Uri,
    val title: String,
    val artist: String = DEFAULT_ARTIST,
    /** true = خودکار از حافظه‌ی گوشی (MediaStore) پیدا شده، نه دستی اضافه شده */
    val auto: Boolean = false,
    val album: String = ""
)

/** پلی‌لیست واقعی: نام + فهرست مرتب‌شده‌ی URI آهنگ‌ها. */
data class Playlist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val trackUris: List<String> = emptyList()
)

fun Track.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setUri(uri)
        .setMediaId(uri.toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist.takeIf { it.isNotBlank() && it != DEFAULT_ARTIST })
                .setArtworkUri(uri) // اعلان/صفحه‌ی قفل جلد را از خود فایل می‌خوانند
                .build()
        )
        .build()

/** عنوان و خواننده را از تگ فایل می‌خواند؛ اگر نشد از نام فایل استفاده می‌کند. */
fun readTrack(context: Context, uri: Uri): Track {
    val fallback = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
        ?.takeIf { it.isNotBlank() } ?: "آهنگ جدید"
    return runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() } ?: fallback
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_ARTIST
            Track(uri, title, artist)
        } finally {
            retriever.release()
        }
    }.getOrElse { Track(uri, fallback) }
}

fun loadTracks(prefs: SharedPreferences): List<Track> {
    val raw = prefs.getString("tracks", null) ?: return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Track(
                Uri.parse(o.getString("uri")),
                o.optString("title"),
                o.optString("artist", "").ifBlank { DEFAULT_ARTIST },
                o.optBoolean("auto", false),
                o.optString("album", "")
            )
        }
    }.getOrDefault(emptyList())
}

fun loadPlaylists(prefs: SharedPreferences): List<Playlist> {
    val v2 = prefs.getString("playlists_v2", null)
    val list = if (v2 != null) PlaylistCodec.decode(v2)
    else PlaylistCodec.migrateLegacy(prefs.getString("playlists", null))
    return ensureFavorites(list)
}

fun saveLibrary(prefs: SharedPreferences, tracks: List<Track>, playlists: List<Playlist>) {
    val trackArray = JSONArray()
    tracks.forEach { t ->
        trackArray.put(
            JSONObject().put("uri", t.uri.toString()).put("title", t.title)
                .put("artist", t.artist).put("auto", t.auto).put("album", t.album)
        )
    }
    prefs.edit()
        .putString("tracks", trackArray.toString())
        .putString("playlists_v2", PlaylistCodec.encode(playlists))
        .apply()
}


/** همه‌ی فایل‌های صوتی گوشی (به‌جز زنگ، اعلان و کلیپ‌های خیلی کوتاه) را از MediaStore می‌خواند. */
fun scanDeviceAudio(context: Context): List<Track> = runCatching {
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM
    )
    val selection = "${MediaStore.Audio.Media.DURATION} >= 30000 AND " +
        "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND " +
        "${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND " +
        "${MediaStore.Audio.Media.IS_ALARM} = 0"
    val out = mutableListOf<Track>()
    context.contentResolver.query(
        collection, projection, selection, null,
        "${MediaStore.Audio.Media.DATE_ADDED} DESC"
    )?.use { c ->
        val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        while (c.moveToNext()) {
            val id = c.getLong(idCol)
            val title = c.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "آهنگ"
            val artist = c.getString(artistCol)
                ?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: DEFAULT_ARTIST
            val album = c.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
            out += Track(ContentUris.withAppendedId(collection, id), title, artist, auto = true, album = album)
        }
    }
    out
}.getOrDefault(emptyList())

/** آهنگ‌های خودکاری که کاربر از کتابخانه حذف کرده تا دوباره اضافه نشوند. */
fun loadHidden(prefs: SharedPreferences): Set<String> = runCatching {
    val arr = JSONArray(prefs.getString("hidden_v1", "[]"))
    (0 until arr.length()).map { arr.getString(it) }.toSet()
}.getOrDefault(emptySet())

fun saveHidden(prefs: SharedPreferences, hidden: Set<String>) {
    val arr = JSONArray()
    hidden.forEach { arr.put(it) }
    prefs.edit().putString("hidden_v1", arr.toString()).apply()
}


fun loadStats(prefs: SharedPreferences): Map<String, PlayStat> =
    StatsCodec.decode(prefs.getString("stats_v1", null))

fun saveStats(prefs: SharedPreferences, stats: Map<String, PlayStat>) {
    prefs.edit().putString("stats_v1", StatsCodec.encode(stats)).apply()
}
