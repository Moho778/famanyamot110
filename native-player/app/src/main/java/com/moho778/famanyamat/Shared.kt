package com.moho778.famanyamat

import android.content.SharedPreferences

const val STATE_PREFS = "فمن یمت_state"
const val KEY_TITLE = "widget_title"
const val KEY_ARTIST = "widget_artist"
const val KEY_PLAYING = "widget_playing"
const val KEY_SLEEP_END = "sleep_end"
const val KEY_SLEEP_EOT = "sleep_eot"
const val ACTION_SLEEP = "com.moho778.famanyamat.SLEEP"
const val ACTION_EQ_QUERY = "com.moho778.famanyamat.EQ_QUERY"
const val ACTION_EQ_SET = "com.moho778.famanyamat.EQ_SET"
const val KEY_EQ_SETTINGS = "eq_settings_v1"
const val KEY_EQ_USER_PRESETS = "eq_user_presets_v1"

/** دقیقه‌های باقی‌مانده از تایمر خواب (که داخل سرویس اجرا می‌شود). */
fun remainingSleepMinutes(prefs: SharedPreferences): Int =
    sleepRemainingMinutes(prefs.getLong(KEY_SLEEP_END, 0L), System.currentTimeMillis())
