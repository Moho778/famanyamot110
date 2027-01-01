package com.moho778.famanyamat

import android.content.SharedPreferences
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import androidx.media3.common.C

/**
 * افکت‌های صوتی واقعی اندروید روی Audio Session خودِ پلیر.
 * از هر افکت فقط یک نمونه ساخته می‌شود و با عوض شدن Audio Session آزاد و دوباره ساخته می‌شود.
 * هر افکتی که دستگاه پشتیبانی نکند null می‌ماند و در caps «پشتیبانی‌نشده» گزارش می‌شود.
 */
class AudioEffectsController(private val prefs: SharedPreferences) {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var settings: EqSettings = EqCodec.decodeSettings(prefs.getString(KEY_EQ_SETTINGS, null))

    fun attach(sessionId: Int) {
        release()
        // شناسه‌ی 0 یعنی «میکس سراسری»؛ هرگز روی آن افکت نمی‌گذاریم
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()
        bassBoost = runCatching { BassBoost(0, sessionId) }.getOrNull()
        virtualizer = runCatching { Virtualizer(0, sessionId) }.getOrNull()
        applyAll()
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
    }

    fun update(newSettings: EqSettings) {
        settings = newSettings
        applyAll()
        prefs.edit().putString(KEY_EQ_SETTINGS, EqCodec.encodeSettings(settings)).apply()
    }

    fun snapshot(): EqSnapshot = EqSnapshot(caps(), settings)

    fun caps(): EqCaps {
        val eq = equalizer
        var freqs = emptyList<Int>()
        var min = 0
        var max = 0
        if (eq != null) {
            runCatching {
                val bands = eq.numberOfBands.toInt()
                freqs = (0 until bands).map { eq.getCenterFreq(it.toShort()) / 1000 } // میلی‌هرتز ← هرتز
                val range = eq.bandLevelRange
                min = range[0].toInt()
                max = range[1].toInt()
            }
        }
        val usableEq = eq != null && freqs.isNotEmpty() && min < max
        return EqCaps(
            equalizer = usableEq,
            bandFreqsHz = if (usableEq) freqs else emptyList(),
            minLevel = min,
            maxLevel = max,
            bassBoost = bassBoost != null,
            bassStrengthSupported = bassBoost?.let { runCatching { it.strengthSupported }.getOrDefault(false) } ?: false,
            virtualizer = virtualizer != null,
            virtualizerStrengthSupported = virtualizer?.let { runCatching { it.strengthSupported }.getOrDefault(false) } ?: false
        )
    }

    private fun applyAll() {
        val c = caps()
        settings = settings.copy(levels = normalizeLevels(settings.levels, c.bandFreqsHz.size, c.minLevel, c.maxLevel))
        equalizer?.let { e ->
            if (c.equalizer) runCatching {
                settings.levels.forEachIndexed { band, level -> e.setBandLevel(band.toShort(), level.toShort()) }
                e.setEnabled(settings.enabled)
            }
        }
        bassBoost?.let { b ->
            runCatching {
                if (c.bassStrengthSupported) b.setStrength(clampStrength(settings.bassStrength).toShort())
                b.setEnabled(settings.enabled && settings.bassStrength > 0)
            }
        }
        virtualizer?.let { v ->
            runCatching {
                if (c.virtualizerStrengthSupported) v.setStrength(clampStrength(settings.virtualizerStrength).toShort())
                v.setEnabled(settings.enabled && settings.virtualizerStrength > 0)
            }
        }
    }
}
