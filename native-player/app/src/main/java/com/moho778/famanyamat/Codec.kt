package com.moho778.famanyamat

import org.json.JSONArray
import org.json.JSONObject

/*
 * رمزگذاری/رمزگشایی داده‌های ماندگار (صف پخش، پلی‌لیست‌ها، آمار پخش).
 * بدون هیچ کلاس Android جز org.json تا با تست واحد روی JVM آزمایش شود.
 */

const val MAX_SAVED_QUEUE = 3000
const val FAVORITES_NAME = "علاقه‌مندی‌ها"
val DefaultPlaylistNames = listOf("مداحی‌های مورد علاقه", "محرم", "روضه‌های آرام")

data class SavedQueueItem(val id: String, val title: String, val artist: String)

object QueueCodec {
    fun encode(items: List<SavedQueueItem>): String {
        val arr = JSONArray()
        items.take(MAX_SAVED_QUEUE).forEach {
            arr.put(JSONObject().put("u", it.id).put("t", it.title).put("a", it.artist))
        }
        return arr.toString()
    }

    /** ورودی خراب یا خالی همیشه به فهرست خالی می‌رسد، نه خطا. */
    fun decode(raw: String?): List<SavedQueueItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("u")
                if (id.isBlank()) null else SavedQueueItem(id, o.optString("t"), o.optString("a"))
            }
        }.getOrDefault(emptyList())
    }
}

object PlaylistCodec {
    fun encode(playlists: List<Playlist>): String {
        val arr = JSONArray()
        playlists.forEach { p ->
            val uris = JSONArray()
            p.trackUris.forEach { uris.put(it) }
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("tracks", uris))
        }
        return arr.toString()
    }

    fun decode(raw: String): List<Playlist> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val uris = o.optJSONArray("tracks")
            Playlist(
                id = o.getString("id"),
                name = o.getString("name"),
                trackUris = if (uris == null) emptyList() else (0 until uris.length()).map { uris.getString(it) }
            )
        }
    }.getOrDefault(emptyList())

    /** مهاجرت از نسخه‌ی ۰.۵ که فقط نام پلی‌لیست‌ها را نگه می‌داشت. null یعنی کاربر جدید. */
    fun migrateLegacy(legacyRaw: String?): List<Playlist> {
        val names = if (legacyRaw == null) DefaultPlaylistNames else runCatching {
            val arr = JSONArray(legacyRaw)
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
        return names.map { Playlist(name = it) }
    }
}

object StatsCodec {
    fun encode(stats: Map<String, PlayStat>): String {
        val o = JSONObject()
        stats.forEach { (k, v) -> o.put(k, JSONObject().put("c", v.count).put("l", v.lastPlayed)) }
        return o.toString()
    }

    fun decode(raw: String?): Map<String, PlayStat> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { k ->
                val e = o.getJSONObject(k)
                PlayStat(e.optInt("c"), e.optLong("l"))
            }
        }.getOrDefault(emptyMap())
    }
}

/** پلی‌لیست «علاقه‌مندی‌ها» همیشه باید وجود داشته باشد و اول لیست بیاید. */
fun ensureFavorites(list: List<Playlist>): List<Playlist> =
    if (list.any { it.id == FAVORITES_ID }) list
    else listOf(Playlist(id = FAVORITES_ID, name = FAVORITES_NAME)) + list

data class UserEqPreset(val name: String, val levels: List<Int>)

object EqCodec {
    fun encodeSettings(s: EqSettings): String {
        val levels = JSONArray()
        s.levels.forEach { levels.put(it) }
        return JSONObject()
            .put("enabled", s.enabled).put("levels", levels)
            .put("bass", s.bassStrength).put("virt", s.virtualizerStrength)
            .put("preset", s.presetId).toString()
    }

    /** داده‌ی خراب یا خالی همیشه به تنظیمات پیش‌فرض (خاموش) برمی‌گردد. */
    fun decodeSettings(raw: String?): EqSettings {
        if (raw.isNullOrBlank()) return EqSettings()
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("levels")
            EqSettings(
                enabled = o.optBoolean("enabled", false),
                levels = if (arr == null) emptyList() else (0 until arr.length()).map { arr.getInt(it) },
                bassStrength = clampStrength(o.optInt("bass", 0)),
                virtualizerStrength = clampStrength(o.optInt("virt", 0)),
                presetId = o.optString("preset", "normal").ifBlank { "normal" }
            )
        }.getOrDefault(EqSettings())
    }

    fun encodePresets(list: List<UserEqPreset>): String {
        val arr = JSONArray()
        list.forEach { p ->
            val levels = JSONArray()
            p.levels.forEach { levels.put(it) }
            arr.put(JSONObject().put("name", p.name).put("levels", levels))
        }
        return arr.toString()
    }

    fun decodePresets(raw: String?): List<UserEqPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name")
                val levels = o.optJSONArray("levels")
                if (name.isBlank() || levels == null) null
                else UserEqPreset(name, (0 until levels.length()).map { levels.getInt(it) })
            }
        }.getOrDefault(emptyList())
    }
}
