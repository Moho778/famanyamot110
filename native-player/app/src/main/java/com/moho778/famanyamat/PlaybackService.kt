package com.moho778.famanyamat

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * سرویس پخش پس‌زمینه. ExoPlayer اینجا زندگی می‌کند؛ Media3 اعلان کنترل پخش
 * و صفحه قفل را مدیریت می‌کند. تایمر خواب، آمار پخش، ذخیره‌ی صف و جای توقف هم اینجاست.
 */
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var exo: ExoPlayer? = null
    private var effects: AudioEffectsController? = null
    private val handler = Handler(Looper.getMainLooper())
    private val sleepCommand = SessionCommand(ACTION_SLEEP, Bundle.EMPTY)
    private val eqQueryCommand = SessionCommand(ACTION_EQ_QUERY, Bundle.EMPTY)
    private val eqSetCommand = SessionCommand(ACTION_EQ_SET, Bundle.EMPTY)

    private var lastCountedId: String? = null
    private var consecutiveErrors = 0

    private fun statePrefs(): SharedPreferences = getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
    private fun libraryPrefs(): SharedPreferences = getSharedPreferences("فمن یمت_library", Context.MODE_PRIVATE)

    // ---------- تایمر خواب ----------
    private val sleepRunnable = Runnable {
        exo?.pause()
        statePrefs().edit().putLong(KEY_SLEEP_END, 0L).putBoolean(KEY_SLEEP_EOT, false).apply()
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepRunnable)
        exo?.pauseAtEndOfMediaItems = false
        val edit = statePrefs().edit()
        when {
            minutes > 0 -> {
                handler.postDelayed(sleepRunnable, minutes * 60_000L)
                edit.putLong(KEY_SLEEP_END, System.currentTimeMillis() + minutes * 60_000L)
                    .putBoolean(KEY_SLEEP_EOT, false)
            }
            minutes == SLEEP_END_OF_TRACK -> {
                // ExoPlayer خودش در پایان آهنگ جاری مکث می‌کند
                exo?.pauseAtEndOfMediaItems = true
                edit.putLong(KEY_SLEEP_END, 0L).putBoolean(KEY_SLEEP_EOT, true)
            }
            else -> edit.putLong(KEY_SLEEP_END, 0L).putBoolean(KEY_SLEEP_EOT, false)
        }
        edit.apply()
    }

    /** بعد از راه‌اندازی مجدد سرویس، تایمر نیمه‌تمام را از نو برقرار می‌کند. */
    private fun restoreSleepTimer() {
        val prefs = statePrefs()
        val end = prefs.getLong(KEY_SLEEP_END, 0L)
        val left = end - System.currentTimeMillis()
        if (left > 0) {
            handler.postDelayed(sleepRunnable, left)
        } else if (end != 0L) {
            prefs.edit().putLong(KEY_SLEEP_END, 0L).apply()
        }
        if (prefs.getBoolean(KEY_SLEEP_EOT, false)) exo?.pauseAtEndOfMediaItems = true
    }

    // ---------- آمار پخش ----------
    private fun countCurrent(p: Player) {
        val id = p.currentMediaItem?.mediaId ?: return
        if (id == lastCountedId) return
        lastCountedId = id
        val prefs = libraryPrefs()
        saveStats(prefs, recordPlay(loadStats(prefs), id, System.currentTimeMillis()))
    }

    // ---------- ذخیره‌ی وضعیت ----------
    private val queueSaver = Runnable { exo?.let { PlaybackStateStore.saveQueue(statePrefs(), it) } }
    private val positionSaver = object : Runnable {
        override fun run() {
            exo?.let { PlaybackStateStore.savePosition(statePrefs(), it) }
            handler.postDelayed(this, 5_000)
        }
    }

    private fun publishWidgetState(p: Player) {
        val md = p.mediaMetadata
        statePrefs().edit()
            .putString(KEY_TITLE, md.title?.toString() ?: "")
            .putString(KEY_ARTIST, md.artist?.toString() ?: "")
            .putBoolean(KEY_PLAYING, p.isPlaying)
            .apply()
        FayaWidgetProvider.refresh(this)
    }

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        exo = player
        effects = AudioEffectsController(statePrefs()).also { it.attach(player.audioSessionId) }

        // آخرین صف و جای توقف را (بدون پخش خودکار) برمی‌گردانیم
        PlaybackStateStore.restore(statePrefs())?.let { r ->
            player.setMediaItems(r.items, r.index, safeResumePosition(r.positionMs, 0L))
            player.shuffleModeEnabled = r.shuffle
            player.repeatMode = r.repeatMode
            player.prepare()
        }
        restoreSleepTimer()

        player.addListener(object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                publishWidgetState(p)
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    handler.removeCallbacks(queueSaver)
                    handler.postDelayed(queueSaver, 500)
                } else {
                    PlaybackStateStore.savePosition(statePrefs(), p)
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                effects?.attach(audioSessionId)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                handler.removeCallbacks(positionSaver)
                if (isPlaying) {
                    consecutiveErrors = 0
                    countCurrent(player)
                    handler.postDelayed(positionSaver, 5_000)
                } else {
                    PlaybackStateStore.savePosition(statePrefs(), player)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && player.playWhenReady) {
                    countCurrent(player)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // تایمر «پایان آهنگ» کارش را کرد
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    player.pauseAtEndOfMediaItems = false
                    statePrefs().edit().putBoolean(KEY_SLEEP_EOT, false).apply()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // فایل خراب یا حذف‌شده: به آهنگ بعدی برو؛ بعد از چند خطای پیاپی توقف کن
                consecutiveErrors++
                if (consecutiveErrors <= 5 && player.hasNextMediaItem()) {
                    val resume = player.playWhenReady
                    player.seekToNextMediaItem()
                    player.prepare()
                    if (resume) player.play()
                } else {
                    player.pause()
                }
            }
        })

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val callback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession, controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon().add(sleepCommand).add(eqQueryCommand).add(eqSetCommand).build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(commands).build()
            }

            override fun onCustomCommand(
                session: MediaSession, controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand, args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    ACTION_SLEEP -> setSleepTimer(args.getInt("minutes", 0))
                    ACTION_EQ_SET -> effects?.update(args.toEqSettings())
                }
                val extras =
                    if (customCommand.customAction == ACTION_EQ_QUERY || customCommand.customAction == ACTION_EQ_SET)
                        (effects?.snapshot()?.toBundle() ?: Bundle.EMPTY)
                    else Bundle.EMPTY
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS, extras))
            }
        }

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(callback)
            .setBitmapLoader(EmbeddedArtBitmapLoader(this))
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        exo?.let {
            // Persist the queue as well as position, including an explicitly empty queue.
            PlaybackStateStore.saveQueue(statePrefs(), it)
            PlaybackStateStore.savePosition(statePrefs(), it)
        }
        effects?.release()
        effects = null
        statePrefs().edit().putBoolean(KEY_PLAYING, false).apply()
        FayaWidgetProvider.refresh(this)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exo = null
        super.onDestroy()
    }
}
