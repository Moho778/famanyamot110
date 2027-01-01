package com.moho778.famanyamat

import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import java.util.concurrent.Executor

/** وضعیت کامل اکولایزر: توانایی دستگاه + تنظیمات فعلی. */
data class EqSnapshot(val caps: EqCaps, val settings: EqSettings)

fun EqSnapshot.toBundle(): Bundle = Bundle().apply {
    putBoolean("eq", caps.equalizer)
    putIntArray("freqs", caps.bandFreqsHz.toIntArray())
    putInt("min", caps.minLevel)
    putInt("max", caps.maxLevel)
    putBoolean("bass", caps.bassBoost)
    putBoolean("bassStr", caps.bassStrengthSupported)
    putBoolean("virt", caps.virtualizer)
    putBoolean("virtStr", caps.virtualizerStrengthSupported)
    putAll(settings.toBundle())
}

fun EqSettings.toBundle(): Bundle = Bundle().apply {
    putBoolean("enabled", enabled)
    putIntArray("levels", levels.toIntArray())
    putInt("bassLevel", bassStrength)
    putInt("virtLevel", virtualizerStrength)
    putString("preset", presetId)
}

fun Bundle.toEqSettings(): EqSettings = EqSettings(
    enabled = getBoolean("enabled", false),
    levels = getIntArray("levels")?.toList() ?: emptyList(),
    bassStrength = clampStrength(getInt("bassLevel", 0)),
    virtualizerStrength = clampStrength(getInt("virtLevel", 0)),
    presetId = getString("preset") ?: "normal"
)

fun Bundle.toEqSnapshot(): EqSnapshot = EqSnapshot(
    EqCaps(
        equalizer = getBoolean("eq", false),
        bandFreqsHz = getIntArray("freqs")?.toList() ?: emptyList(),
        minLevel = getInt("min", 0),
        maxLevel = getInt("max", 0),
        bassBoost = getBoolean("bass", false),
        bassStrengthSupported = getBoolean("bassStr", false),
        virtualizer = getBoolean("virt", false),
        virtualizerStrengthSupported = getBoolean("virtStr", false)
    ),
    toEqSettings()
)

/** ارتباط رابط کاربری با افکت‌های صوتیِ داخل سرویس پخش (از طریق دستورهای MediaSession). */
object EqBridge {
    fun query(controller: MediaController, executor: Executor, callback: (EqSnapshot?) -> Unit) =
        send(controller, ACTION_EQ_QUERY, Bundle.EMPTY, executor, callback)

    fun apply(controller: MediaController, settings: EqSettings, executor: Executor, callback: (EqSnapshot?) -> Unit) =
        send(controller, ACTION_EQ_SET, settings.toBundle(), executor, callback)

    private fun send(
        controller: MediaController, action: String, args: Bundle,
        executor: Executor, callback: (EqSnapshot?) -> Unit
    ) {
        val future = controller.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
        future.addListener({
            val snapshot = runCatching {
                val result = future.get()
                if (result.resultCode == SessionResult.RESULT_SUCCESS) result.extras.toEqSnapshot() else null
            }.getOrNull()
            callback(snapshot)
        }, executor)
    }
}
