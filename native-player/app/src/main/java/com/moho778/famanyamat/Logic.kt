package com.moho778.famanyamat

import kotlin.math.ln
import kotlin.math.roundToInt

/*
 * منطق خالص (بدون وابستگی به Android) برای پلی‌لیست، آمار پخش و تایمر خواب.
 * این فایل عمداً هیچ کلاس Android ندارد تا با تست واحد ساده بررسی شود.
 */

const val FAVORITES_ID = "favorites"
const val SLEEP_END_OF_TRACK = -1

data class PlayStat(val count: Int = 0, val lastPlayed: Long = 0L)

fun addDistinct(list: List<String>, items: Collection<String>): List<String> =
    (list + items).distinct()

fun removeItem(list: List<String>, item: String): List<String> = list.filter { it != item }

fun toggleItem(list: List<String>, item: String): List<String> =
    if (item in list) removeItem(list, item) else list + item

/** آیتم را delta جایگاه جابه‌جا می‌کند؛ اگر خارج از محدوده شود لیست بدون تغییر برمی‌گردد. */
fun moveItem(list: List<String>, item: String, delta: Int): List<String> {
    val from = list.indexOf(item)
    val to = from + delta
    if (from < 0 || to !in list.indices) return list
    val result = list.toMutableList()
    result.removeAt(from)
    result.add(to, item)
    return result
}

fun recordPlay(stats: Map<String, PlayStat>, id: String, now: Long): Map<String, PlayStat> {
    val old = stats[id] ?: PlayStat()
    return stats + (id to PlayStat(old.count + 1, now))
}

fun recentlyPlayed(stats: Map<String, PlayStat>, limit: Int): List<String> =
    stats.entries.filter { it.value.lastPlayed > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, PlayStat>> { it.value.lastPlayed }.thenBy { it.key })
        .take(limit).map { it.key }

fun mostPlayed(stats: Map<String, PlayStat>, limit: Int): List<String> =
    stats.entries.filter { it.value.count > 0 }
        .sortedWith(
            compareByDescending<Map.Entry<String, PlayStat>> { it.value.count }
                .thenByDescending { it.value.lastPlayed }.thenBy { it.key }
        )
        .take(limit).map { it.key }

/** دقیقه‌های باقی‌مانده تایمر خواب (گرد به بالا)؛ 0 یعنی تایمر فعال نیست. */
fun sleepRemainingMinutes(endMs: Long, nowMs: Long): Int {
    val left = endMs - nowMs
    return if (left > 0) ((left + 59_999) / 60_000).toInt() else 0
}

/** اگر آهنگ تقریباً تمام شده بود، ادامه از ابتدا؛ مقدار منفی هم صفر می‌شود. */
fun safeResumePosition(positionMs: Long, durationMs: Long): Long = when {
    positionMs <= 0 -> 0L
    durationMs > 0 && positionMs >= durationMs - 3_000 -> 0L
    else -> positionMs
}

/** فیلتر جست‌وجو روی عنوان، خواننده و آلبوم (بدون حساسیت به حروف). */
fun matchesQuery(query: String, vararg fields: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return fields.any { it.contains(q, ignoreCase = true) }
}

/** حالت تکرار نامعتبر (مثلاً از داده‌ی خراب) به «خاموش» برمی‌گردد. 0=خاموش 1=یک آهنگ 2=همه */
fun sanitizeRepeatMode(mode: Int): Int = if (mode in 0..2) mode else 0

/** اندیس آهنگ جاری همیشه داخل صف می‌ماند؛ برای صف خالی 0. */
fun sanitizeIndex(index: Int, count: Int): Int = if (count <= 0) 0 else index.coerceIn(0, count - 1)

/**
 * ویرایش تگ: فقط فیلدهایی که کاربر واقعاً عوض کرده باید نوشته شوند.
 * null یعنی «دست نزن». این از پاک شدن ناخواسته‌ی تگ‌های موجود جلوگیری می‌کند
 * (مثلاً وقتی خواندن تگ شکست خورده و فیلد خالی نمایش داده شده است).
 */
fun changedField(original: String, edited: String): String? {
    val e = edited.trim()
    return if (e == original.trim()) null else e
}

// ====================== اکولایزر (منطق خالص) ======================

/** تنظیمات اکولایزر؛ سطح هر باند به میلی‌بل (۱۰۰ = یک دسی‌بل). */
data class EqSettings(
    val enabled: Boolean = false,
    val levels: List<Int> = emptyList(),
    val bassStrength: Int = 0,          // 0..1000
    val virtualizerStrength: Int = 0,   // 0..1000
    val presetId: String = "normal"
)

/** آنچه دستگاه واقعاً پشتیبانی می‌کند؛ هرچه false باشد در رابط نمایش داده نمی‌شود. */
data class EqCaps(
    val equalizer: Boolean = false,
    val bandFreqsHz: List<Int> = emptyList(),
    val minLevel: Int = 0,
    val maxLevel: Int = 0,
    val bassBoost: Boolean = false,
    val bassStrengthSupported: Boolean = false,
    val virtualizer: Boolean = false,
    val virtualizerStrengthSupported: Boolean = false
)

data class EqPreset(val id: String, val label: String, val gainsDb: List<Int>)

/** فرکانس‌های مرجع پریست‌ها؛ برای هر تعداد باند دستگاه، روی مقیاس لگاریتمی درون‌یابی می‌شود. */
val EqReferenceFreqs = listOf(60, 230, 910, 3600, 14000)

val EqPresets = listOf(
    EqPreset("normal", "عادی", listOf(0, 0, 0, 0, 0)),
    EqPreset("rock", "راک", listOf(4, 2, -2, 2, 4)),
    EqPreset("pop", "پاپ", listOf(-1, 2, 4, 2, -1)),
    EqPreset("jazz", "جاز", listOf(3, 1, -1, 2, 3)),
    EqPreset("classical", "کلاسیک", listOf(3, 0, 0, 0, 3)),
    EqPreset("electronic", "الکترونیک", listOf(5, 3, 0, 1, 4)),
    EqPreset("acoustic", "آکوستیک", listOf(4, 3, 1, 2, 2)),
    EqPreset("bass", "تقویت باس", listOf(6, 4, 0, 0, 0))
)

private fun interpolateGainDb(gains: List<Int>, freqHz: Int): Double {
    val ref = EqReferenceFreqs
    if (freqHz <= ref.first()) return gains.first().toDouble()
    if (freqHz >= ref.last()) return gains.last().toDouble()
    val i = ref.indexOfLast { it <= freqHz }
    val t = (ln(freqHz.toDouble()) - ln(ref[i].toDouble())) /
        (ln(ref[i + 1].toDouble()) - ln(ref[i].toDouble()))
    return gains[i] + (gains[i + 1] - gains[i]) * t
}

/** سطح هر باند دستگاه برای یک پریست، محدود به بازه‌ی مجاز سخت‌افزار. */
fun presetLevels(gainsDb: List<Int>, freqsHz: List<Int>, minLevel: Int, maxLevel: Int): List<Int> {
    if (minLevel > maxLevel) return freqsHz.map { 0 }
    if (gainsDb.size != EqReferenceFreqs.size) return freqsHz.map { 0.coerceIn(minLevel, maxLevel) }
    return freqsHz.map { f ->
        (interpolateGainDb(gainsDb, f) * 100.0).roundToInt().coerceIn(minLevel, maxLevel)
    }
}

/** تعداد سطح‌ها را با تعداد باند دستگاه یکی می‌کند (کم = صفر، زیاد = حذف) و داخل بازه نگه می‌دارد. */
fun normalizeLevels(levels: List<Int>, bandCount: Int, minLevel: Int, maxLevel: Int): List<Int> {
    if (bandCount <= 0 || minLevel > maxLevel) return emptyList()
    return List(bandCount) { i -> (levels.getOrNull(i) ?: 0).coerceIn(minLevel, maxLevel) }
}

fun clampStrength(value: Int): Int = value.coerceIn(0, 1000)

// ====================== صف پخش (منطق خالص) ======================

/** اندیس مقصد برای جابه‌جایی یک آیتم صف؛ null اگر حرکت ممکن نباشد. */
fun queueMoveTarget(index: Int, delta: Int, size: Int): Int? {
    val target = index + delta
    return if (delta != 0 && index in 0 until size && target in 0 until size) target else null
}

/** محل درج «پخش بعدی»: درست بعد از آهنگ جاری، همیشه داخل صف. */
fun playNextInsertIndex(currentIndex: Int, count: Int): Int =
    if (count <= 0) 0 else (currentIndex + 1).coerceIn(0, count)
