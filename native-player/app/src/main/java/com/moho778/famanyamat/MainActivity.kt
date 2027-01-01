package com.moho778.famanyamat

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.MediaStore
import android.os.Bundle
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** انتخاب فایل با درخواست مجوز خواندن و نوشتن (برای ذخیره‌ی تگ داخل فایل). */
class OpenAudioDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
}

/** با هر تغییر تگ/جلد زیاد می‌شود تا تصویرهای نمایش‌داده‌شده دوباره بارگذاری شوند */
private var coverRevision by mutableStateOf(0)

private val Bg = Color(0xFF0E0809)
private val Surface = Color(0xFF1E1417)
private val Surface2 = Color(0xFF2A1B20)
private val Red = Color(0xFFE63946)
private val Gold = Color(0xFFE0B65C)
private val TextMuted = Color(0xFFAA9C9E)

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val controllerState = mutableStateOf<MediaController?>(null)
    private val resumeTick = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Bg, surface = Surface, primary = Red, secondary = Gold,
                    onBackground = Color.White, onSurface = Color.White
                )
            ) {
                // رابط فارسی است؛ جهت چیدمان مستقل از زبان سیستم همیشه راست‌به‌چپ است
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    FayaApp(controllerState.value, resumeTick.value)
                }
            }
        }
    }

    // اتصال به سرویس پخش؛ خود پخش با بسته شدن Activity قطع نمی‌شود.
    override fun onStart() {
        super.onStart()
        resumeTick.value += 1 // هر بار برنامه باز می‌شود موسیقی‌های جدید گوشی دوباره بررسی می‌شوند
        // اتصال سرویس اختیاری است؛ خطای راه‌اندازی MediaSession نباید خود Activity را ببندد.
        runCatching {
            val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
            val future = MediaController.Builder(this, token).buildAsync()
            controllerFuture = future
            future.addListener(
                { runCatching { controllerState.value = future.get() } },
                ContextCompat.getMainExecutor(this)
            )
        }.onFailure {
            controllerFuture = null
            controllerState.value = null
        }
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controllerState.value = null
        super.onStop()
    }
}

private val Speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
private val SpeedLabels = listOf("0.75", "1", "1.25", "1.5", "2")
private fun speedIndex(s: Float) = Speeds.indices.minByOrNull { kotlin.math.abs(Speeds[it] - s) } ?: 1
private fun sortLabel(mode: Int) = when (mode) {
    1 -> "الفبایی"
    2 -> "پرپخش‌ترین"
    else -> "جدیدترین"
}

private fun repeatLabel(mode: Int) = when (mode) {
    Player.REPEAT_MODE_ONE -> "تکرار یک آهنگ"
    Player.REPEAT_MODE_ALL -> "تکرار همه"
    else -> "خاموش"
}

@Composable
private fun FayaApp(player: MediaController?, resumeTick: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("فمن یمت_library", Context.MODE_PRIVATE) }
    var welcomeVisible by remember { mutableStateOf(!prefs.getBoolean("native_welcome_seen_v1", false)) }
    val brandArtwork = remember(context) { loadBrandArtwork(context)?.asImageBitmap() }

    LaunchedEffect(welcomeVisible) {
        if (welcomeVisible) {
            delay(2_000)
            prefs.edit().putBoolean("native_welcome_seen_v1", true).apply()
            welcomeVisible = false
        }
    }

    var tracks by remember { mutableStateOf(loadTracks(prefs)) }
    var playlists by remember { mutableStateOf(loadPlaylists(prefs)) }
    var tab by remember { mutableStateOf("خانه") }
    var searchText by remember { mutableStateOf("") }

    // وضعیت پخش؛ منبع حقیقت خود پلیر داخل سرویس است
    var currentUri by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf(false) }
    var shuffleOn by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableStateOf(Player.REPEAT_MODE_OFF) }
    var speed by remember { mutableStateOf(1f) }
    var stats by remember { mutableStateOf(loadStats(prefs)) }
    var sortMode by remember { mutableStateOf(0) }
    var audioGranted by remember { mutableStateOf(true) }
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }
    val current = tracks.firstOrNull { it.uri.toString() == currentUri }

    val statePrefs = remember { context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE) }
    var sleepMinutes by remember { mutableStateOf(remainingSleepMinutes(statePrefs)) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var sleepEot by remember { mutableStateOf(statePrefs.getBoolean(KEY_SLEEP_EOT, false)) }
    var sleepDialog by remember { mutableStateOf(false) }

    var expanded by remember { mutableStateOf(false) }
    var openPlaylistId by remember { mutableStateOf<String?>(null) }
    var showNewPlaylist by remember { mutableStateOf(false) }
    var playlistInput by remember { mutableStateOf("") }
    var renameDialog by remember { mutableStateOf(false) }
    var deleteDialog by remember { mutableStateOf(false) }
    var pickTracksDialog by remember { mutableStateOf(false) }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }

    var editingTrack by remember { mutableStateOf<Track?>(null) }

    var showEqualizer by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var queueVersion by remember { mutableStateOf(0) }
    var currentIndex by remember { mutableStateOf(0) }
    var notifEnabled by remember { mutableStateOf(true) }
    var notifHintDismissed by remember { mutableStateOf(false) }
    var eqSnapshot by remember { mutableStateOf<EqSnapshot?>(null) }
    var eqUserPresets by remember {
        mutableStateOf(EqCodec.decodePresets(statePrefs.getString(KEY_EQ_USER_PRESETS, null)))
    }
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }

    // ---- همگام‌سازی با پلیر سرویس ----
    DisposableEffect(player) {
        if (player == null) {
            onDispose { }
        } else {
            fun sync() {
                playing = player.isPlaying
                currentUri = player.currentMediaItem?.mediaId
                shuffleOn = player.shuffleModeEnabled
                repeatMode = player.repeatMode
                speed = player.playbackParameters.speed
                currentIndex = player.currentMediaItemIndex
            }
            sync()
            val listener = object : Player.Listener {
                override fun onEvents(p: Player, events: Player.Events) {
                    if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueVersion += 1
                    sync()
                }
            }
            player.addListener(listener)
            onDispose { player.removeListener(listener) }
        }
    }

    // اسکن خودکار موسیقی‌های گوشی
    val audioPermission = if (Build.VERSION.SDK_INT >= 33)
        Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun openAppSettings() {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun syncDevice() {
        audioGranted = ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        if (!audioGranted) return
        scope.launch {
            val found = withContext(Dispatchers.IO) { scanDeviceAudio(context) }
            val hidden = loadHidden(prefs)
            val existing = tracks.associateBy { it.uri }
            val manual = tracks.filter { !it.auto }
            val auto = found.filter { it.uri.toString() !in hidden }.map { existing[it.uri] ?: it }
            val merged = (manual + auto).distinctBy { it.uri }
            if (merged != tracks) tracks = merged
        }
    }

    // مجوز موسیقی + اعلان (اندروید ۱۳+) در یک درخواست
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        syncDevice()
    }
    LaunchedEffect(Unit) {
        val needed = buildList {
            add(audioPermission)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) permissionLauncher.launch(needed.toTypedArray())
    }
    LaunchedEffect(resumeTick) { syncDevice() }

    // ذخیره‌ی کتابخانه با هزاران آهنگ نباید رابط کاربری را قفل کند
    LaunchedEffect(tracks, playlists) {
        val t = tracks
        val p = playlists
        withContext(Dispatchers.IO) { saveLibrary(prefs, t, p) }
    }
    // تایمر خواب داخل سرویس اجرا می‌شود؛ وضعیتش را فقط هنگام نیاز می‌خوانیم
    // (بازشدن برنامه، صفحه‌ی تنظیمات یا دیالوگ تایمر) نه با یک حلقه‌ی همیشه‌روشن.
    LaunchedEffect(resumeTick, tab, sleepDialog) {
        do {
            sleepMinutes = remainingSleepMinutes(statePrefs)
            sleepEot = statePrefs.getBoolean(KEY_SLEEP_EOT, false)
            if (tab != "تنظیمات") break
            delay(15_000)
        } while (true)
    }
    // اگر اعلان‌ها خاموش باشند، کنترل پخش در اعلان و صفحه‌ی قفل دیده نمی‌شود
    LaunchedEffect(resumeTick) {
        notifEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
    // با باز شدن صفحه‌ی اکولایزر، توانایی دستگاه و تنظیمات فعلی از سرویس خوانده می‌شود
    LaunchedEffect(showEqualizer, player) {
        if (showEqualizer && player != null) EqBridge.query(player, mainExecutor) { eqSnapshot = it }
    }
    // آمار پخش را (که سرویس می‌نویسد) با عوض شدن آهنگ دوباره می‌خوانیم
    LaunchedEffect(currentUri, resumeTick) {
        delay(600)
        stats = loadStats(prefs)
    }
    // موقعیت پخش برای نوار پیشرفت؛ فقط هنگام پخش هر نیم‌ثانیه، در مکث یک بار
    LaunchedEffect(player, currentUri, playing) {
        if (player != null) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf { it > 0 } ?: 0L
            while (playing) {
                delay(500)
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.takeIf { it > 0 } ?: 0L
            }
        }
    }

    fun setSleep(minutes: Int) {
        // بدون اتصال به سرویس، تایمر واقعاً تنظیم نمی‌شود؛ پس وضعیت نمایشی را هم عوض نکن
        val p = player ?: return
        p.sendCustomCommand(
            SessionCommand(ACTION_SLEEP, Bundle.EMPTY),
            Bundle().apply { putInt("minutes", minutes) }
        )
        sleepEot = minutes == SLEEP_END_OF_TRACK
        sleepMinutes = if (minutes > 0) minutes else 0
    }

    // ---- عملیات پخش ----
    fun playQueue(queue: List<Track>, start: Track) {
        val p = player ?: return
        if (queue.isEmpty()) return
        val index = queue.indexOfFirst { it.uri == start.uri }.coerceAtLeast(0)
        p.setMediaItems(queue.map { it.toMediaItem() }, index, 0L)
        p.shuffleModeEnabled = shuffleOn
        p.repeatMode = repeatMode
        p.prepare()
        p.play()
    }

    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) p.pause()
        else if (p.mediaItemCount > 0) {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            p.play()
        }
    }

    // ---- صف پخش ----
    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun playNext(t: Track) {
        val p = player ?: return
        if (p.mediaItemCount == 0) { playQueue(listOf(t), t); return }
        p.addMediaItem(playNextInsertIndex(p.currentMediaItemIndex, p.mediaItemCount), t.toMediaItem())
        toast("بعد از آهنگ جاری پخش می‌شود")
    }

    fun enqueue(t: Track) {
        val p = player ?: return
        if (p.mediaItemCount == 0) { playQueue(listOf(t), t); return }
        p.addMediaItem(t.toMediaItem())
        toast("به انتهای صف اضافه شد")
    }

    // ---- اکولایزر ----
    fun applyEq(settings: EqSettings) {
        val p = player ?: return
        eqSnapshot = eqSnapshot?.copy(settings = settings)
        EqBridge.apply(p, settings, mainExecutor) { /* وضعیت محلی منبع حقیقت است تا اسلایدر نپرد */ }
    }

    fun saveEqUserPresets(list: List<UserEqPreset>) {
        eqUserPresets = list
        statePrefs.edit().putString(KEY_EQ_USER_PRESETS, EqCodec.encodePresets(list)).apply()
    }

    fun openNotificationSettings() {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // ---- عملیات پلی‌لیست ----
    fun updatePlaylist(id: String, change: (Playlist) -> Playlist) {
        playlists = playlists.map { if (it.id == id) change(it) else it }
    }

    fun addToPlaylist(id: String, uris: Collection<String>) = updatePlaylist(id) { pl ->
        pl.copy(trackUris = addDistinct(pl.trackUris, uris))
    }

    fun removeFromPlaylist(id: String, uri: String) = updatePlaylist(id) { pl ->
        pl.copy(trackUris = removeItem(pl.trackUris, uri))
    }

    fun moveInPlaylist(id: String, uri: String, delta: Int) = updatePlaylist(id) { pl ->
        pl.copy(trackUris = moveItem(pl.trackUris, uri, delta))
    }

    val favoriteUris = playlists.firstOrNull { it.id == FAVORITES_ID }?.trackUris ?: emptyList()
    fun isFavorite(t: Track) = t.uri.toString() in favoriteUris
    fun toggleFavorite(t: Track) = updatePlaylist(FAVORITES_ID) { pl ->
        pl.copy(trackUris = toggleItem(pl.trackUris, t.uri.toString()))
    }

    fun removeFromLibrary(track: Track) {
        val u = track.uri.toString()
        if (track.auto) saveHidden(prefs, loadHidden(prefs) + u)
        player?.let { p ->
            for (i in p.mediaItemCount - 1 downTo 0) {
                if (p.getMediaItemAt(i).mediaId == u) p.removeMediaItem(i)
            }
        }
        tracks = tracks.filter { it.uri != track.uri }
        playlists = playlists.map { it.copy(trackUris = it.trackUris - u) }
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                track.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    val picker = rememberLauncherForActivityResult(OpenAudioDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val added = withContext(Dispatchers.IO) {
                uris.map { uri ->
                    val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    val ok = runCatching { context.contentResolver.takePersistableUriPermission(uri, rw) }.isSuccess
                    if (!ok) runCatching {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    readTrack(context, uri)
                }
            }
            val existing = tracks.map { it.uri }.toSet()
            val firstNew = added.firstOrNull { it.uri !in existing } ?: added.first()
            tracks = (added + tracks).distinctBy { it.uri }
            playQueue(tracks, firstNew)
        }
    }
    val openPicker = { picker.launch(arrayOf("audio/*")) }

    val byUri = tracks.associateBy { it.uri.toString() }
    val recentTracks = recentlyPlayed(stats, 5).mapNotNull { byUri[it] }
    val topTracks = mostPlayed(stats, 5).mapNotNull { byUri[it] }
    val sortedTracks = when (sortMode) {
        1 -> tracks.sortedBy { it.title.lowercase() }
        2 -> tracks.sortedByDescending { stats[it.uri.toString()]?.count ?: 0 }
        else -> tracks
    }
    val visibleTracks = sortedTracks.filter { matchesQuery(searchText, it.title, it.artist, it.album) }
    val queueRows = remember(showQueue, queueVersion, player) {
        if (!showQueue || player == null) emptyList()
        else (0 until player.mediaItemCount).map { i ->
            val md = player.getMediaItemAt(i).mediaMetadata
            QueueRow(md.title?.toString() ?: "آهنگ", md.artist?.toString() ?: "")
        }
    }
    val openPlaylist = playlists.firstOrNull { it.id == openPlaylistId }
    val openPlaylistTracks = openPlaylist?.trackUris?.mapNotNull { byUri[it] } ?: emptyList()

    BackHandler(enabled = tab == "پلی‌لیست" && openPlaylist != null) { openPlaylistId = null }
    LaunchedEffect(current == null) { if (current == null) expanded = false }
    BackHandler(enabled = expanded) { expanded = false }
    BackHandler(enabled = showQueue) { showQueue = false }
    BackHandler(enabled = showEqualizer) { showEqualizer = false }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Surface, tonalElevation = 0.dp) {
                val items = listOf(
                    "خانه" to Icons.Default.Home, "پلی‌لیست" to Icons.Default.QueueMusic,
                    "کتابخانه" to Icons.Default.LibraryMusic, "آنلاین" to Icons.Default.CloudQueue, "تنظیمات" to Icons.Default.Settings
                )
                items.forEach { (label, icon) ->
                    NavigationBarItem(
                        selected = tab == label, onClick = { tab = label },
                        icon = { Icon(icon, null) }, label = { Text(label, fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Gold, selectedTextColor = Gold,
                            indicatorColor = Gold.copy(alpha = .15f),
                            unselectedIconColor = TextMuted, unselectedTextColor = TextMuted
                        )
                    )
                }
            }
        }
    ) { insets ->
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.Image(
                painter = painterResource(id = R.drawable.devotional_background),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().alpha(0.72f),
                contentScale = ContentScale.Crop
            )
            Column(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xB33A0C14), Color(0xE60E0809))))
                    .padding(insets)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.foundation.Image(
                        painter = painterResource(id = R.drawable.ic_logo),
                        contentDescription = "فمن یمت",
                        modifier = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("فمن یمت", fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
                            Spacer(Modifier.width(6.dp))
                            Text("پلیر", color = Red, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        }
                        Text("پلیر موسیقی و مداحی", color = TextMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { openPicker() }) {
                        Icon(Icons.Default.Add, "افزودن آهنگ", tint = Red)
                    }
                }

                Box(Modifier.weight(1f)) {
                    when (tab) {
                        "خانه" -> HomeScreen(
                            tracks, playlists, current, playing,
                            onAdd = { openPicker() },
                            onPlay = { playQueue(tracks, it) },
                            onToggle = { toggle() },
                            onTab = { tab = it },
                            onCreatePlaylist = { showNewPlaylist = true },
                            onOpenPlaylist = { openPlaylistId = it; tab = "پلی‌لیست" },
                            recent = recentTracks, top = topTracks,
                            audioDenied = !audioGranted, onOpenAppSettings = { openAppSettings() },
                            showNotifHint = !notifEnabled && !notifHintDismissed && tracks.isNotEmpty(),
                            onNotifSettings = { openNotificationSettings() },
                            onDismissNotifHint = { notifHintDismissed = true }
                        )
                        "آنلاین" -> OnlineFeatureScreen()
                        "کتابخانه" -> LibraryScreen(
                            visibleTracks,
                            tracks.size, current, searchText, { searchText = it },
                            onPlay = { t -> playQueue(visibleTracks, t) },
                            onAdd = { openPicker() },
                            onEdit = { track -> editingTrack = track },
                            onAddToPlaylist = { addToPlaylistTrack = it },
                            onRemove = { removeFromLibrary(it) },
                            isFavorite = { isFavorite(it) },
                            onToggleFavorite = { toggleFavorite(it) },
                            onPlayNext = { playNext(it) },
                            onEnqueue = { enqueue(it) },
                            sortText = sortLabel(sortMode),
                            onSort = { sortMode = (sortMode + 1) % 3 },
                            audioDenied = !audioGranted, onOpenAppSettings = { openAppSettings() }
                        )
                        "پلی‌لیست" -> if (openPlaylist == null) {
                            PlaylistScreen(playlists, onCreate = { showNewPlaylist = true },
                                onOpen = { openPlaylistId = it })
                        } else {
                            PlaylistDetailScreen(
                                openPlaylist, openPlaylistTracks, current,
                                onBack = { openPlaylistId = null },
                                onPlayAll = { openPlaylistTracks.firstOrNull()?.let { playQueue(openPlaylistTracks, it) } },
                                onPlayTrack = { playQueue(openPlaylistTracks, it) },
                                onAddTracks = { pickTracksDialog = true },
                                onRemove = { removeFromPlaylist(openPlaylist.id, it.uri.toString()) },
                                onMove = { t, d -> moveInPlaylist(openPlaylist.id, t.uri.toString(), d) },
                                onRename = { playlistInput = openPlaylist.name; renameDialog = true },
                                onDelete = { deleteDialog = true },
                                isSystem = openPlaylist.id == FAVORITES_ID
                            )
                        }
                        else -> SettingsScreen(
                            shuffleOn, repeatMode,
                            if (sleepEot) "پایان آهنگ" else if (sleepMinutes > 0) "$sleepMinutes دقیقه" else "تنظیم نشده",
                            versionName,
                            onShuffle = { player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                            onRepeat = {
                                player?.let {
                                    it.repeatMode = when (it.repeatMode) {
                                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                        else -> Player.REPEAT_MODE_OFF
                                    }
                                }
                            },
                            onSleep = { sleepDialog = true },
                            onBattery = {
                                runCatching {
                                    context.startActivity(
                                        Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            onUnhide = { saveHidden(prefs, emptySet()); syncDevice() },
                            onEqualizer = { showEqualizer = true },
                            onNotifSettings = { openNotificationSettings() }
                        )
                    }
                }

                if (!expanded) {
                    current?.let { track ->
                        MiniPlayer(
                            track, playing, positionMs, durationMs,
                            onToggle = { toggle() },
                            onPrev = { player?.seekToPrevious() },
                            onNext = { player?.seekToNext() },
                            onSeek = { player?.seekTo(it); positionMs = it },
                            onExpand = { expanded = true }
                        )
                    }
                }
            }
            if (expanded && current != null) {
                NowPlayingScreen(
                    current, playing, positionMs, durationMs, shuffleOn, repeatMode,
                    isFavorite = isFavorite(current), speed = speed,
                    onFavorite = { toggleFavorite(current) },
                    onSpeed = { player?.setPlaybackSpeed(Speeds[(speedIndex(speed) + 1) % Speeds.size]) },
                    onQueue = { showQueue = true },
                    onEqualizer = { showEqualizer = true },
                    onCollapse = { expanded = false },
                    onToggle = { toggle() },
                    onPrev = { player?.seekToPrevious() },
                    onNext = { player?.seekToNext() },
                    onSeek = { player?.seekTo(it); positionMs = it },
                    onShuffle = { player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } },
                    onRepeat = {
                        player?.let {
                            it.repeatMode = when (it.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                        }
                    },
                    onEdit = { editingTrack = current },
                    modifier = Modifier.fillMaxSize().padding(insets)
                )
            }
            if (showQueue) {
                QueueScreen(
                    queueRows, currentIndex,
                    onClose = { showQueue = false },
                    onJump = { i -> player?.seekToDefaultPosition(i); player?.play() },
                    onMove = { i, d -> queueMoveTarget(i, d, queueRows.size)?.let { player?.moveMediaItem(i, it) } },
                    onRemove = { i -> player?.removeMediaItem(i) },
                    modifier = Modifier.fillMaxSize().padding(insets)
                )
            }
            if (showEqualizer) {
                EqualizerScreen(
                    snapshot = eqSnapshot, connected = player != null, userPresets = eqUserPresets,
                    onChange = { applyEq(it) },
                    onSaveUserPresets = { saveEqUserPresets(it) },
                    onClose = { showEqualizer = false },
                    modifier = Modifier.fillMaxSize().padding(insets)
                )
            }
        }
    }

    // ---------------- دیالوگ‌ها ----------------

    if (sleepDialog) {
        AlertDialog(
            onDismissRequest = { sleepDialog = false },
            title = { Text("تایمر خواب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("پس از چند دقیقه پخش متوقف شود؟")
                    listOf(15, 30, 45, 60).forEach { mins ->
                        TextButton(onClick = { setSleep(mins); sleepDialog = false }) { Text("$mins دقیقه", color = Red) }
                    }
                    TextButton(onClick = { setSleep(SLEEP_END_OF_TRACK); sleepDialog = false }) { Text("پایان آهنگ جاری", color = Red) }
                    TextButton(onClick = { setSleep(0); sleepDialog = false }) { Text("لغو تایمر", color = TextMuted) }
                }
            },
            confirmButton = { TextButton(onClick = { sleepDialog = false }) { Text("بستن") } },
            containerColor = Surface
        )
    }

    if (showNewPlaylist) {
        AlertDialog(
            onDismissRequest = { showNewPlaylist = false },
            title = { Text("ساخت پلی‌لیست") },
            text = { OutlinedTextField(playlistInput, { playlistInput = it }, label = { Text("نام پلی‌لیست") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (playlistInput.isNotBlank()) playlists = playlists + Playlist(name = playlistInput.trim())
                    playlistInput = ""; showNewPlaylist = false
                }) { Text("ایجاد", color = Red) }
            },
            dismissButton = { TextButton(onClick = { playlistInput = ""; showNewPlaylist = false }) { Text("انصراف") } },
            containerColor = Surface
        )
    }

    if (renameDialog && openPlaylist != null) {
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            title = { Text("تغییر نام پلی‌لیست") },
            text = { OutlinedTextField(playlistInput, { playlistInput = it }, label = { Text("نام جدید") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (playlistInput.isNotBlank()) updatePlaylist(openPlaylist.id) { it.copy(name = playlistInput.trim()) }
                    playlistInput = ""; renameDialog = false
                }) { Text("ذخیره", color = Red) }
            },
            dismissButton = { TextButton(onClick = { playlistInput = ""; renameDialog = false }) { Text("انصراف") } },
            containerColor = Surface
        )
    }

    if (deleteDialog && openPlaylist != null) {
        AlertDialog(
            onDismissRequest = { deleteDialog = false },
            title = { Text("حذف پلی‌لیست") },
            text = { Text("«${openPlaylist.name}» حذف شود؟ فایل‌های صوتی از کتابخانه پاک نمی‌شوند.") },
            confirmButton = {
                TextButton(onClick = {
                    playlists = playlists.filter { it.id != openPlaylist.id }
                    openPlaylistId = null; deleteDialog = false
                }) { Text("حذف", color = Red) }
            },
            dismissButton = { TextButton(onClick = { deleteDialog = false }) { Text("انصراف") } },
            containerColor = Surface
        )
    }

    if (pickTracksDialog && openPlaylist != null) {
        val candidates = tracks.filter { it.uri.toString() !in openPlaylist.trackUris }
        PickTracksDialog(
            candidates,
            onConfirm = { chosen -> addToPlaylist(openPlaylist.id, chosen); pickTracksDialog = false },
            onDismiss = { pickTracksDialog = false }
        )
    }

    addToPlaylistTrack?.let { track ->
        val u = track.uri.toString()
        AlertDialog(
            onDismissRequest = { addToPlaylistTrack = null },
            title = { Text("افزودن به پلی‌لیست") },
            text = {
                if (playlists.isEmpty()) {
                    Text("هنوز پلی‌لیستی نساخته‌ای.", color = TextMuted)
                } else {
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(playlists, key = { it.id }) { pl ->
                            val inList = u in pl.trackUris
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        if (inList) removeFromPlaylist(pl.id, u) else addToPlaylist(pl.id, listOf(u))
                                    }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = inList, onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(checkedColor = Red)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(pl.name)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { addToPlaylistTrack = null }) { Text("تمام", color = Red) } },
            containerColor = Surface
        )
    }

    editingTrack?.let { target ->
        TagEditorDialog(
            track = target,
            // فایلی که همین الان پخش می‌شود نباید هنگام بازنویسی خوانده شود
            onBeforeWrite = { if (currentUri == target.uri.toString()) player?.pause() },
            onDismiss = { editingTrack = null },
            onSaved = { updated ->
                TagEditor.invalidateCover(updated.uri)
                coverRevision += 1
                tracks = tracks.map { if (it.uri == updated.uri) updated else it }
                player?.let { p ->
                    for (i in 0 until p.mediaItemCount) {
                        if (i != p.currentMediaItemIndex && p.getMediaItemAt(i).mediaId == updated.uri.toString()) {
                            p.replaceMediaItem(i, updated.toMediaItem())
                        }
                    }
                }
                editingTrack = null
            }
        )
    }

    if (welcomeVisible) {
        Dialog(onDismissRequest = { }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF2E8D5), RoundedCornerShape(28.dp))
                    .padding(horizontal = 28.dp, vertical = 38.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (brandArtwork != null) {
                    Image(
                        bitmap = brandArtwork,
                        contentDescription = "نشان فمن یمت",
                        modifier = Modifier.size(144.dp),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_logo),
                        contentDescription = "نشان فمن یمت",
                        tint = Color.Unspecified,
                        modifier = Modifier.size(112.dp)
                    )
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "خوش آمدید",
                    color = Color(0xFF23442D),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "فمن یمت",
                    color = Color(0xFF536B42),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun TagEditorDialog(
    track: Track, onBeforeWrite: () -> Unit, onDismiss: () -> Unit, onSaved: (Track) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(track.title) }
    var artist by remember { mutableStateOf(if (track.artist == DEFAULT_ARTIST) "" else track.artist) }
    var album by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    var coverChanged by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // مقدارهای اولیه‌ی فایل؛ فقط تفاوت با این‌ها نوشته می‌شود
    var origTitle by remember { mutableStateOf(track.title) }
    var origArtist by remember { mutableStateOf(if (track.artist == DEFAULT_ARTIST) "" else track.artist) }
    var origAlbum by remember { mutableStateOf("") }

    LaunchedEffect(track.uri) {
        val data = withContext(Dispatchers.IO) { TagEditor.read(context, track.uri) }
        if (data != null) {
            if (data.title.isNotBlank()) title = data.title
            if (data.artist.isNotBlank()) artist = data.artist
            album = data.album
            cover = data.cover
            origTitle = title
            origArtist = artist
            origAlbum = album
        } else {
            error = "تگ فعلی فایل خوانده نشد؛ فقط فیلدهایی که خودت عوض کنی نوشته می‌شوند."
        }
        loading = false
    }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { TagEditor.prepareCover(context, uri) }
            if (bytes != null) { cover = bytes; coverChanged = true; error = null }
            else error = "خواندن تصویر ممکن نشد."
        }
    }
    val preview = remember(cover) {
        cover?.let { TagEditor.decodeSampled(it, 300)?.asImageBitmap() }
    }
    val newTitle = changedField(origTitle, title)
    val newArtist = changedField(origArtist, artist)
    val newAlbum = changedField(origAlbum, album)
    val hasChanges = newTitle != null || newArtist != null || newAlbum != null || coverChanged

    fun doSave() {
        saving = true; error = null
        onBeforeWrite()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                TagEditor.write(context, track.uri, newTitle, newArtist, newAlbum, cover, coverChanged)
            }
            saving = false
            result.onSuccess {
                onSaved(track.copy(
                    title = (newTitle ?: origTitle).ifBlank { track.title },
                    artist = (newArtist ?: origArtist).ifBlank { DEFAULT_ARTIST },
                    album = newAlbum ?: track.album
                ))
            }.onFailure {
                error = if (it is SecurityException)
                    "برنامه اجازه‌ی نوشتن روی این فایل را ندارد."
                else "ذخیره نشد: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    // برای آهنگ‌های خودکار گوشی، اندروید یک‌بار از کاربر اجازه‌ی ویرایش می‌گیرد
    val writeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) { doSave() } else { error = "اجازه‌ی ویرایش داده نشد." }
    }

    fun save() {
        val needsGrant = Build.VERSION.SDK_INT >= 30 && track.uri.authority == "media" &&
            context.checkUriPermission(
                track.uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ) != PackageManager.PERMISSION_GRANTED
        if (needsGrant) {
            val sender = MediaStore.createWriteRequest(context.contentResolver, listOf(track.uri)).intentSender
            writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            doSave()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("ویرایش مشخصات آهنگ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF321316)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (preview != null) {
                            androidx.compose.foundation.Image(
                                bitmap = preview, contentDescription = "عکس جلد",
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                            )
                        } else {
                            Icon(Icons.Default.MusicNote, null, tint = Red, modifier = Modifier.size(32.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        TextButton(onClick = { coverPicker.launch("image/*") }, enabled = !saving) {
                            Text("انتخاب عکس جلد", color = Red, fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { cover = null; coverChanged = true },
                            enabled = !saving && cover != null
                        ) { Text("حذف عکس جلد", color = TextMuted, fontSize = 12.sp) }
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("عنوان آهنگ") }, singleLine = true, enabled = !saving)
                OutlinedTextField(artist, { artist = it }, label = { Text("مداح / خواننده") }, singleLine = true, enabled = !saving)
                OutlinedTextField(album, { album = it }, label = { Text("آلبوم") }, singleLine = true, enabled = !saving)
                error?.let { Text(it, color = Red, fontSize = 11.sp) }
                if (saving) Text("در حال ذخیره داخل فایل…", color = TextMuted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { save() },
                enabled = !saving && !loading && hasChanges
            ) { Text("ذخیره در فایل", color = Red) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("انصراف") } },
        containerColor = Surface
    )
}

@Composable
private fun PickTracksDialog(candidates: List<Track>, onConfirm: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val selected = remember { mutableStateListOf<String>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن آهنگ به پلی‌لیست") },
        text = {
            if (candidates.isEmpty()) {
                Text("همه‌ی آهنگ‌های کتابخانه در این پلی‌لیست هستند، یا کتابخانه خالی است.", color = TextMuted)
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(candidates, key = { it.uri.toString() }) { t ->
                        val u = t.uri.toString()
                        val checked = u in selected
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { if (checked) selected.remove(u) else selected.add(u) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null,
                                colors = CheckboxDefaults.colors(checkedColor = Red))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(t.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = TextMuted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected.toList()) }, enabled = selected.isNotEmpty()) {
                Text("افزودن (${selected.size})", color = if (selected.isNotEmpty()) Red else TextMuted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
        containerColor = Surface
    )
}

@Composable
private fun HomeScreen(
    tracks: List<Track>, playlists: List<Playlist>, current: Track?, playing: Boolean,
    onAdd: () -> Unit, onPlay: (Track) -> Unit, onToggle: () -> Unit,
    onTab: (String) -> Unit, onCreatePlaylist: () -> Unit, onOpenPlaylist: (String) -> Unit,
    recent: List<Track>, top: List<Track>, audioDenied: Boolean, onOpenAppSettings: () -> Unit,
    showNotifHint: Boolean, onNotifSettings: () -> Unit, onDismissNotifHint: () -> Unit
) {
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 14.dp)
    ) {
        if (showNotifHint) {
            item {
                HintCard(
                    "اعلان‌ها برای این برنامه خاموش است؛ کنترل پخش در پرده‌ی اعلان و صفحه‌ی قفل دیده نمی‌شود.",
                    "باز کردن تنظیمات اعلان", onNotifSettings, onDismissNotifHint
                )
            }
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Surface),
                shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Box(
                        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF281012)), contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.MusicNote, null, tint = Red, modifier = Modifier.size(42.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("یا حسین", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                            Text("موسیقی و نواهای آیینی", color = Color(0xFFCC9999), fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("در حال پخش", color = TextMuted, fontSize = 11.sp)
                    Text(current?.title ?: "هنوز آهنگی انتخاب نشده", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(current?.artist ?: "از کتابخانه یک آهنگ انتخاب کن", color = TextMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onToggle, enabled = current != null) {
                            Icon(
                                if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                                null, tint = Red, modifier = Modifier.size(42.dp)
                            )
                        }
                        Text(if (playing) "در حال پخش" else "پخش", color = TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { onTab("کتابخانه") }) { Text("کتابخانه", color = Red) }
                    }
                }
            }
        }
        item { SectionHeader("دسترسی سریع") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashboardTile("افزودن آهنگ", Icons.Default.Add, Modifier.weight(1f), onAdd)
                DashboardTile("ویرایش تگ", Icons.Default.Edit, Modifier.weight(1f)) { onTab("کتابخانه") }
                DashboardTile("پلی‌لیست جدید", Icons.Default.QueueMusic, Modifier.weight(1f), onCreatePlaylist)
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader("پلی‌لیست‌های من")
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onTab("پلی‌لیست") }) { Text("همه", color = Red) }
            }
        }
        items(playlists.take(3), key = { it.id }) { pl ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
                    .clickable { onOpenPlaylist(pl.id) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF321316)),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Default.QueueMusic, null, tint = Red) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(pl.name, fontWeight = FontWeight.Medium)
                    Text("${pl.trackUris.size} آهنگ", color = TextMuted, fontSize = 11.sp)
                }
                Icon(Icons.Default.ChevronRight, null, tint = TextMuted)
            }
        }
        if (recent.isNotEmpty()) {
            item { SectionHeader("اخیراً پخش‌شده") }
            items(recent, key = { "r" + it.uri.toString() }) { track ->
                TrackItem(track, current?.uri == track.uri, onClick = { onPlay(track) })
            }
        }
        if (top.isNotEmpty()) {
            item { SectionHeader("پرپخش‌ترین‌ها") }
            items(top, key = { "t" + it.uri.toString() }) { track ->
                TrackItem(track, current?.uri == track.uri, onClick = { onPlay(track) })
            }
        }
        item { SectionHeader("آخرین آهنگ‌ها") }
        if (tracks.isEmpty()) {
            if (audioDenied) {
                item {
                    EmptyCard(
                        "دسترسی به موسیقی داده نشده",
                        "اجازه‌ی «موسیقی و صدا» را در تنظیمات برنامه روشن کن تا آهنگ‌های گوشی خودکار بیایند.",
                        "باز کردن تنظیمات برنامه", onOpenAppSettings
                    )
                }
            } else {
                item { EmptyCard("کتابخانه‌ات خالیه", "آهنگی در گوشی پیدا نشد. می‌توانی فایلی را دستی هم اضافه کنی.", "افزودن موسیقی", onAdd) }
            }
        } else {
            items(tracks.take(4), key = { "l" + it.uri.toString() }) { track ->
                TrackItem(track, current?.uri == track.uri, onClick = { onPlay(track) })
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    tracks: List<Track>, totalCount: Int, current: Track?, searchText: String, onSearch: (String) -> Unit,
    onPlay: (Track) -> Unit, onAdd: () -> Unit, onEdit: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit, onRemove: (Track) -> Unit,
    isFavorite: (Track) -> Boolean, onToggleFavorite: (Track) -> Unit,
    onPlayNext: (Track) -> Unit, onEnqueue: (Track) -> Unit,
    sortText: String, onSort: () -> Unit,
    audioDenied: Boolean, onOpenAppSettings: () -> Unit
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("کتابخانه", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("$totalCount فایل صوتی", color = TextMuted, fontSize = 12.sp)
            }
            TextButton(onClick = onSort) { Text("مرتب‌سازی: $sortText", color = Gold, fontSize = 12.sp) }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            searchText, onSearch, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("جست‌وجوی آهنگ، مداح یا آلبوم") }, singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) }
        )
        Spacer(Modifier.height(12.dp))
        if (totalCount == 0) {
            if (audioDenied) {
                EmptyCard(
                    "دسترسی به موسیقی داده نشده",
                    "اجازه‌ی «موسیقی و صدا» را در تنظیمات برنامه روشن کن.",
                    "باز کردن تنظیمات برنامه", onOpenAppSettings
                )
            } else {
                EmptyCard("هنوز آهنگی نداری", "آهنگی در گوشی پیدا نشد؛ فایل را دستی اضافه کن.", "افزودن آهنگ", onAdd)
            }
        } else if (tracks.isEmpty()) {
            Text("نتیجه‌ای پیدا نشد.", color = TextMuted, fontSize = 13.sp)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tracks, key = { it.uri.toString() }) { track ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { TrackItem(track, current?.uri == track.uri) { onPlay(track) } }
                        TrackMenu(
                            listOf(
                                (if (isFavorite(track)) "حذف از علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی‌ها") to { onToggleFavorite(track) },
                                "پخش بعدی" to { onPlayNext(track) },
                                "افزودن به صف" to { onEnqueue(track) },
                                "افزودن به پلی‌لیست" to { onAddToPlaylist(track) },
                                "ویرایش تگ" to { onEdit(track) },
                                "حذف از کتابخانه" to { onRemove(track) }
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistScreen(playlists: List<Playlist>, onCreate: () -> Unit, onOpen: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("پلی‌لیست‌ها", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("${playlists.size} لیست", color = TextMuted, fontSize = 12.sp)
            }
            IconButton(onClick = onCreate) { Icon(Icons.Default.AddCircle, "پلی‌لیست جدید", tint = Red) }
        }
        Spacer(Modifier.height(10.dp))
        if (playlists.isEmpty()) {
            EmptyCard("پلی‌لیستی نداری", "یک پلی‌لیست بساز و آهنگ‌هایت را مرتب کن.", "ساخت پلی‌لیست", onCreate)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(playlists, key = { it.id }) { pl ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
                            .clickable { onOpen(pl.id) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Favorite, null, tint = Red)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, fontWeight = FontWeight.SemiBold)
                            Text("${pl.trackUris.size} آهنگ", color = TextMuted, fontSize = 11.sp)
                        }
                        Icon(Icons.Default.ChevronLeft, null, tint = TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistDetailScreen(
    playlist: Playlist, items: List<Track>, current: Track?,
    onBack: () -> Unit, onPlayAll: () -> Unit, onPlayTrack: (Track) -> Unit,
    onAddTracks: () -> Unit, onRemove: (Track) -> Unit, onMove: (Track, Int) -> Unit,
    onRename: () -> Unit, onDelete: () -> Unit, isSystem: Boolean
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "بازگشت") }
            Column(Modifier.weight(1f)) {
                Text(playlist.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${items.size} آهنگ", color = TextMuted, fontSize = 12.sp)
            }
            if (!isSystem) TrackMenu(listOf("تغییر نام" to onRename, "حذف پلی‌لیست" to onDelete))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onPlayAll, enabled = items.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Red)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("پخش همه")
            }
            OutlinedButton(onClick = onAddTracks) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp), tint = Red)
                Spacer(Modifier.width(4.dp))
                Text("افزودن آهنگ", color = Red)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (items.isEmpty()) {
            EmptyCard("این پلی‌لیست خالیه", "آهنگ‌هایی از کتابخانه به آن اضافه کن.", "افزودن آهنگ", onAddTracks)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.uri.toString() }) { track ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { TrackItem(track, current?.uri == track.uri) { onPlayTrack(track) } }
                        TrackMenu(
                            listOf(
                                "انتقال به بالا" to { onMove(track, -1) },
                                "انتقال به پایین" to { onMove(track, 1) },
                                "حذف از پلی‌لیست" to { onRemove(track) }
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackMenu(actions: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, "گزینه‌ها", tint = TextMuted) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    shuffleOn: Boolean, repeatMode: Int, sleepText: String, versionName: String,
    onShuffle: () -> Unit, onRepeat: () -> Unit, onSleep: () -> Unit,
    onBattery: () -> Unit, onUnhide: () -> Unit,
    onEqualizer: () -> Unit, onNotifSettings: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("تنظیمات", fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Text("ظاهر و رفتار برنامه", color = TextMuted, fontSize = 12.sp)
        SettingRow("پخش تصادفی", if (shuffleOn) "فعال" else "خاموش", onShuffle)
        SettingRow("حالت تکرار", repeatLabel(repeatMode), onRepeat)
        SettingRow("تایمر خواب", sleepText, onSleep)
        SettingRow("اکولایزر", "تنظیم صدا", onEqualizer)
        SettingRow("اعلان‌ها", "تنظیمات اعلان", onNotifSettings)
        SettingRow("پخش در پس‌زمینه", "تنظیم باتری", onBattery)
        SettingRow("آهنگ‌های حذف‌شده", "نمایش دوباره", onUnhide)
        SettingRow("نسخه‌ی برنامه", "فمن یمت پلیر · $versionName") {}
        Text("کتابخانه و پلی‌لیست‌ها روی همین دستگاه ذخیره می‌شوند.", color = TextMuted, fontSize = 11.sp)
    }
}

@Composable
private fun SettingRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Surface)
            .clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f))
        Text(value, color = Red, fontSize = 12.sp)
    }
}

@Composable
private fun TrackItem(track: Track, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color(0xFF281114) else Surface)
            .clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF321316)),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.MusicNote, null, tint = Red) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextMuted, fontSize = 11.sp)
        }
        if (selected) Icon(Icons.Default.VolumeUp, null, tint = Gold)
    }
}

@Composable
private fun rememberCover(uri: Uri?, maxSide: Int = 900): ImageBitmap? {
    val context = LocalContext.current
    val revision = coverRevision
    val state = produceState<ImageBitmap?>(initialValue = null, uri, revision) {
        value = if (uri == null) null
        else withContext(Dispatchers.IO) { TagEditor.coverBitmap(context, uri, maxSide)?.asImageBitmap() }
    }
    return state.value
}

@Composable
private fun CoverBox(cover: ImageBitmap?, modifier: Modifier, radius: Dp, iconSize: Dp) {
    Box(
        modifier.clip(RoundedCornerShape(radius))
            .background(Brush.linearGradient(listOf(Color(0xFF5A1620), Color(0xFF2A0D12)))),
        contentAlignment = Alignment.Center
    ) {
        if (cover != null) {
            androidx.compose.foundation.Image(
                bitmap = cover, contentDescription = "عکس جلد",
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        } else {
            Icon(Icons.Default.MusicNote, null, tint = Gold, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val max = maxOf(durationMs, 1L).toFloat()
    // زمان و نوار پیشرفت در همه‌ی زبان‌ها چپ‌به‌راست‌اند (شروع آهنگ سمت چپ)
    Ltr { Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(dragging?.toLong() ?: positionMs), fontSize = 10.sp, color = TextMuted)
        Slider(
            value = (dragging ?: positionMs.toFloat()).coerceIn(0f, max),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { onSeek(it.toLong()) }; dragging = null },
            valueRange = 0f..max,
            enabled = durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Color(0x33FFFFFF)
            ),
            modifier = Modifier.weight(1f).height(28.dp).padding(horizontal = 8.dp)
        )
        Text(formatTime(durationMs), fontSize = 10.sp, color = TextMuted)
    } }
}

@Composable
private fun MiniPlayer(
    track: Track, playing: Boolean, positionMs: Long, durationMs: Long,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit,
    onSeek: (Long) -> Unit, onExpand: () -> Unit
) {
    val cover = rememberCover(track.uri, 160) // تصویر کوچک برای نوار پخش، نه ۹۰۰ پیکسل
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = Surface2),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // با زدن روی این بخش، پخش‌کننده‌ی بزرگ باز می‌شود
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onExpand),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverBox(cover, Modifier.size(44.dp), 10.dp, 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp, color = TextMuted)
                    }
                    Icon(Icons.Default.KeyboardArrowUp, "باز کردن پخش‌کننده", tint = TextMuted)
                }
                Ltr {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onPrev) { Icon(Icons.Default.SkipPrevious, "قبلی", tint = Color.White) }
                        IconButton(onClick = onToggle) {
                            Icon(
                                if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                                if (playing) "مکث" else "پخش", tint = Red, modifier = Modifier.size(32.dp)
                            )
                        }
                        IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "بعدی", tint = Color.White) }
                    }
                }
            }
            SeekBar(positionMs, durationMs, onSeek, Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun NowPlayingScreen(
    track: Track, playing: Boolean, positionMs: Long, durationMs: Long,
    shuffleOn: Boolean, repeatMode: Int,
    isFavorite: Boolean, speed: Float,
    onFavorite: () -> Unit, onSpeed: () -> Unit,
    onQueue: () -> Unit, onEqualizer: () -> Unit,
    onCollapse: () -> Unit, onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit,
    onSeek: (Long) -> Unit, onShuffle: () -> Unit, onRepeat: () -> Unit, onEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cover = rememberCover(track.uri)
    Column(
        modifier
            .background(Brush.verticalGradient(listOf(Color(0xFF3F1019), Color(0xFF160B0E), Bg)))
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCollapse) {
                Icon(Icons.Default.KeyboardArrowDown, "کوچک کردن", tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text("در حال پخش", Modifier.weight(1f), textAlign = TextAlign.Center, color = TextMuted, fontSize = 13.sp)
            IconButton(onClick = onFavorite) {
                Icon(
                    if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    if (isFavorite) "حذف از علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی‌ها",
                    tint = if (isFavorite) Red else TextMuted
                )
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "ویرایش مشخصات", tint = TextMuted) }
        }
        Spacer(Modifier.weight(1f))
        CoverBox(cover, Modifier.fillMaxWidth(0.8f).aspectRatio(1f), 28.dp, 72.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            track.title, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(track.artist, color = Gold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(20.dp))
        SeekBar(positionMs, durationMs, onSeek, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Ltr { Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onShuffle) {
                Icon(Icons.Default.Shuffle, "پخش تصادفی", tint = if (shuffleOn) Gold else TextMuted)
            }
            IconButton(onClick = onPrev) {
                Icon(Icons.Default.SkipPrevious, "قبلی", tint = Color.White, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = onToggle, modifier = Modifier.size(76.dp)) {
                Icon(
                    if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled,
                    if (playing) "مکث" else "پخش", tint = Red, modifier = Modifier.size(72.dp)
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Default.SkipNext, "بعدی", tint = Color.White, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = onRepeat) {
                Icon(
                    if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    "حالت تکرار",
                    tint = if (repeatMode != Player.REPEAT_MODE_OFF) Gold else TextMuted
                )
            }
        } }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSpeed) {
                Text("سرعت ${SpeedLabels[speedIndex(speed)]}×", color = TextMuted, fontSize = 12.sp)
            }
            TextButton(onClick = onQueue) {
                Icon(Icons.Default.QueueMusic, null, tint = TextMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("صف پخش", color = TextMuted, fontSize = 12.sp)
            }
            TextButton(onClick = onEqualizer) {
                Icon(Icons.Default.Equalizer, null, tint = TextMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("اکولایزر", color = TextMuted, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Ltr(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

private data class QueueRow(val title: String, val artist: String)

@Composable
private fun HintCard(text: String, button: String, onClick: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF3A1419)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Info, null, tint = Gold)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 12.sp)
            TextButton(onClick = onClick) { Text(button, color = Gold, fontSize = 12.sp) }
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, "بستن", tint = TextMuted) }
    }
}

@Composable
private fun PresetChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) Gold.copy(alpha = .25f) else Surface2)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 12.sp, color = if (selected) Gold else Color.White)
    }
}

private fun bandLabel(hz: Int): String = when {
    hz < 1000 -> "$hz Hz"
    hz % 1000 == 0 -> "${hz / 1000} kHz"
    else -> "${hz / 1000f} kHz"
}

private fun levelLabel(milliBel: Int): String {
    val db = (milliBel / 10f).roundToInt() / 10f
    return (if (db > 0f) "+" else "") + db.toString() + " dB"
}

@Composable
private fun EqualizerScreen(
    snapshot: EqSnapshot?, connected: Boolean, userPresets: List<UserEqPreset>,
    onChange: (EqSettings) -> Unit, onSaveUserPresets: (List<UserEqPreset>) -> Unit,
    onClose: () -> Unit, modifier: Modifier = Modifier
) {
    var saveDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    val anySupported = snapshot != null &&
        (snapshot.caps.equalizer || snapshot.caps.bassBoost || snapshot.caps.virtualizer)

    Column(modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A0C12), Bg)))) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "بازگشت", tint = Color.White) }
            Text("اکولایزر", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (snapshot != null && anySupported) {
                Switch(
                    checked = snapshot.settings.enabled,
                    onCheckedChange = { onChange(snapshot.settings.copy(enabled = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = Gold, checkedTrackColor = Gold.copy(alpha = .4f))
                )
                Spacer(Modifier.width(8.dp))
            }
        }
        if (!connected) {
            Text("در حال اتصال به پخش‌کننده…", Modifier.padding(20.dp), color = TextMuted)
        } else if (snapshot == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp), color = Gold)
        } else {
            val caps = snapshot.caps
            val s = snapshot.settings
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!anySupported) {
                    Text(
                        "این دستگاه هیچ‌یک از افکت‌های صوتی (اکولایزر، تقویت باس، فضاسازی) را برای این پخش‌کننده پشتیبانی نمی‌کند.",
                        color = TextMuted
                    )
                } else if (!s.enabled) {
                    Text("اکولایزر خاموش است؛ برای شنیدن تغییرات آن را روشن کن.", color = Gold, fontSize = 12.sp)
                }
                if (caps.equalizer) {
                    Text("پریست‌ها", fontWeight = FontWeight.Bold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EqPresets.forEach { p ->
                            PresetChip(p.label, s.presetId == p.id) {
                                onChange(
                                    s.copy(
                                        enabled = true, presetId = p.id,
                                        levels = presetLevels(p.gainsDb, caps.bandFreqsHz, caps.minLevel, caps.maxLevel)
                                    )
                                )
                            }
                        }
                        userPresets.filter { it.levels.size == caps.bandFreqsHz.size }.forEach { u ->
                            PresetChip(u.name, s.presetId == "user:" + u.name) {
                                onChange(
                                    s.copy(
                                        enabled = true, presetId = "user:" + u.name,
                                        levels = normalizeLevels(u.levels, caps.bandFreqsHz.size, caps.minLevel, caps.maxLevel)
                                    )
                                )
                            }
                        }
                    }
                    val selectedUser = userPresets.firstOrNull { s.presetId == "user:" + it.name }
                    if (selectedUser != null) {
                        TextButton(onClick = { onSaveUserPresets(userPresets - selectedUser) }) {
                            Text("حذف پریست «${selectedUser.name}»", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Text("باندها", fontWeight = FontWeight.Bold)
                    caps.bandFreqsHz.forEachIndexed { i, hz ->
                        val level = s.levels.getOrElse(i) { 0 }
                        Ltr {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(bandLabel(hz), Modifier.width(70.dp), fontSize = 11.sp, color = TextMuted)
                                Slider(
                                    value = level.toFloat().coerceIn(caps.minLevel.toFloat(), caps.maxLevel.toFloat()),
                                    onValueChange = { v ->
                                        val newLevels = s.levels.toMutableList()
                                        while (newLevels.size <= i) newLevels.add(0)
                                        newLevels[i] = v.roundToInt()
                                        onChange(s.copy(levels = newLevels, presetId = "custom"))
                                    },
                                    valueRange = caps.minLevel.toFloat()..caps.maxLevel.toFloat(),
                                    enabled = s.enabled,
                                    colors = SliderDefaults.colors(
                                        thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Color(0x33FFFFFF)
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Text(levelLabel(level), Modifier.width(64.dp), fontSize = 11.sp, color = TextMuted, textAlign = TextAlign.End)
                            }
                        }
                    }
                    OutlinedButton(onClick = { presetName = ""; saveDialog = true }) {
                        Text("ذخیره به‌عنوان پریست من", color = Gold)
                    }
                }
                if (caps.bassBoost) {
                    Text("تقویت باس", fontWeight = FontWeight.Bold)
                    if (caps.bassStrengthSupported) {
                        Ltr {
                            Slider(
                                value = s.bassStrength.toFloat(),
                                onValueChange = { onChange(s.copy(bassStrength = clampStrength(it.roundToInt()))) },
                                valueRange = 0f..1000f, enabled = s.enabled,
                                colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Color(0x33FFFFFF))
                            )
                        }
                    } else {
                        Text("قدرت باس در این دستگاه قابل تنظیم نیست.", color = TextMuted, fontSize = 12.sp)
                    }
                }
                if (caps.virtualizer) {
                    Text("فضاسازی صدا (Virtualizer)", fontWeight = FontWeight.Bold)
                    if (caps.virtualizerStrengthSupported) {
                        Ltr {
                            Slider(
                                value = s.virtualizerStrength.toFloat(),
                                onValueChange = { onChange(s.copy(virtualizerStrength = clampStrength(it.roundToInt()))) },
                                valueRange = 0f..1000f, enabled = s.enabled,
                                colors = SliderDefaults.colors(thumbColor = Gold, activeTrackColor = Gold, inactiveTrackColor = Color(0x33FFFFFF))
                            )
                        }
                    } else {
                        Text("قدرت فضاسازی در این دستگاه قابل تنظیم نیست.", color = TextMuted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
            if (saveDialog) {
                AlertDialog(
                    onDismissRequest = { saveDialog = false },
                    title = { Text("ذخیره‌ی پریست") },
                    text = { OutlinedTextField(presetName, { presetName = it }, label = { Text("نام پریست") }, singleLine = true) },
                    confirmButton = {
                        TextButton(onClick = {
                            val name = presetName.trim()
                            if (name.isNotEmpty() && caps.equalizer) {
                                onSaveUserPresets(userPresets.filter { it.name != name } + UserEqPreset(name, s.levels))
                                onChange(s.copy(presetId = "user:$name"))
                            }
                            saveDialog = false
                        }) { Text("ذخیره", color = Red) }
                    },
                    dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("انصراف") } },
                    containerColor = Surface
                )
            }
        }
    }
}

@Composable
private fun QueueScreen(
    rows: List<QueueRow>, currentIndex: Int,
    onClose: () -> Unit, onJump: (Int) -> Unit, onMove: (Int, Int) -> Unit, onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.background(Brush.verticalGradient(listOf(Color(0xFF2A0C12), Bg)))) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "بازگشت", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text("صف پخش", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("${rows.size} آهنگ", color = TextMuted, fontSize = 12.sp)
            }
        }
        if (rows.isEmpty()) {
            Text("صف خالی است. از کتابخانه یک آهنگ پخش کن.", Modifier.padding(20.dp), color = TextMuted)
        } else {
            val listState = rememberLazyListState()
            LaunchedEffect(Unit) { if (currentIndex in rows.indices) listState.scrollToItem(currentIndex) }
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(rows) { index, row ->
                    val isCurrent = index == currentIndex
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) Color(0xFF3A1419) else Surface)
                            .clickable { onJump(index) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${index + 1}", Modifier.width(30.dp), color = if (isCurrent) Gold else TextMuted, fontSize = 12.sp)
                        Column(Modifier.weight(1f)) {
                            Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            if (row.artist.isNotBlank()) {
                                Text(row.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextMuted, fontSize = 11.sp)
                            }
                        }
                        if (isCurrent) Icon(Icons.Default.VolumeUp, null, tint = Gold)
                        TrackMenu(
                            listOf(
                                "انتقال به بالا" to { onMove(index, -1) },
                                "انتقال به پایین" to { onMove(index, 1) },
                                "حذف از صف" to { onRemove(index) }
                            )
                        )
                    }
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
private fun DashboardTile(
    title: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Surface).clickable(onClick = onClick)
            .padding(vertical = 16.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = Red, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun SectionHeader(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(Gold))
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EmptyCard(title: String, subtitle: String, button: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Surface).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Default.MusicNote, null, tint = Red, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text(title, fontWeight = FontWeight.Bold)
        Text(subtitle, color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text(button) }
    }
}


@Composable
private fun OnlineFeatureScreen() {
    val context = LocalContext.current
    var canGoBack by remember { mutableStateOf(false) }
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    canGoBack = view.canGoBack()
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: android.webkit.WebResourceRequest
                ): Boolean {
                    val uri = request.url
                    if (uri.scheme == "https" && (uri.host == "t.me" || uri.host == "telegram.me")) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        return true
                    }
                    return false
                }
            }
            setBackgroundColor(android.graphics.Color.BLACK)
            loadUrl("https://moho778.github.io/famanyamot110/")
        }
    }
    BackHandler(enabled = canGoBack) {
        if (webView.canGoBack()) webView.goBack()
    }
    DisposableEffect(webView) {
        onDispose {
            runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
        }
    }
    AndroidView(
        factory = { webView },
        update = { if (it.url == null) it.loadUrl("https://moho778.github.io/famanyamot110/") },
        modifier = Modifier.fillMaxSize()
    )
}
