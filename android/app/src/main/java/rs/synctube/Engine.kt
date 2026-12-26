// The client core: connection, clock sync, stream resolving and the sync loop
// that keeps the local player on the shared timeline. Mirrors client/src/engine.rs.
// Everything runs on the main thread; slow work hops to IO and comes back.
package rs.synctube

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import kotlin.math.abs

sealed class ConnState {
    data object Idle : ConnState()
    data class Connecting(val waking: Boolean) : ConnState()
    data object Connected : ConnState()
    data class Reconnecting(val retryInS: Long) : ConnState()
    data class Rejected(val reason: String) : ConnState()
    data class Failed(val reason: String) : ConnState()
}

sealed class Phase {
    data object Idle : Phase()
    data object Resolving : Phase()
    data object Buffering : Phase()
    /** Loaded and positioned, waiting for the scheduled start / other clients. */
    data object Waiting : Phase()
    data object Playing : Phase()
    data object Paused : Phase()
    data class Error(val message: String) : Phase()
}

data class PendingAdd(val id: Long, val playlist: Boolean)

data class SearchView(
    val query: String = "",
    val playlists: Boolean = false,
    val loading: Boolean = false,
    val results: List<SearchHit> = emptyList(),
    val error: String? = null,
) {
    val active: Boolean get() = query.isNotEmpty()
}

/** The user's playlists and recommendations. */
data class LibraryView(
    val playlists: List<Playlist> = emptyList(),
    val recs: List<Song> = emptyList(),
    val recsLoading: Boolean = false,
    val recsError: String? = null,
    val hasHistory: Boolean = false,
    /** YouTube playlists being read to be saved. */
    val importing: Int = 0,
)

data class ToastMsg(val id: Long, val text: String, val error: Boolean)

sealed class LoginCheck {
    data object Unknown : LoginCheck()
    data object Checking : LoginCheck()
    data class Ok(val accountName: String?, val premium: Boolean?) : LoginCheck()
    data class Failed(val reason: String) : LoginCheck()
}

data class UiState(
    val conn: ConnState = ConnState.Idle,
    val joined: Boolean = false,
    val solo: Boolean = false,
    val room: RoomState? = null,
    val members: List<Member> = emptyList(),
    val me: Member? = null,
    val rttMs: Long? = null,
    val clockSynced: Boolean = false,
    val phase: Phase = Phase.Idle,
    val driftMs: Long? = null,
    val audioQuality: AudioQuality? = null,
    val pendingAdds: List<PendingAdd> = emptyList(),
    val search: SearchView = SearchView(),
    val library: LibraryView = LibraryView(),
    val toasts: List<ToastMsg> = emptyList(),
    val volume: Int = 100,
    val shuffleLeft: Int? = null,
    val clearLeft: Int? = null,
    val focusLost: Boolean = false,
    val lowLatency: Boolean = false,
    val audioOffsetMs: Int = 0,
    val normalize: Boolean = true,
    val ytSignedIn: Boolean = false,
    val ytAccountName: String? = null,
    val loginCheck: LoginCheck = LoginCheck.Unknown,
    val download: DownloadView? = null,
) {
    val isPlaying: Boolean get() = room?.playback?.status == PlayStatus.Playing
    val isSolo: Boolean get() = solo || (joined && members.size == 1)
}

class Engine(
    private val ctx: Context,
    private val http: OkHttpClient,
    val prefs: Prefs,
    libraryDir: File? = ctx.filesDir,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private val library = Library.load(libraryDir)
    private var recsError: String? = null
    private var recsJob: Job? = null
    /** Songs listened to since the recommendations were last refreshed. */
    private var listensSinceRecs = 0
    private var importing = 0
    private var libraryView = LibraryView(library.playlists, library.recs, hasHistory = library.hasHistory)
    /** Files are written one at a time, in order. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _state = MutableStateFlow(
        UiState(
            volume = prefs.volume, lowLatency = prefs.lowLatency, audioOffsetMs = prefs.audioOffsetMs,
            normalize = prefs.normalize, library = libraryView,
        ),
    )
    val state: StateFlow<UiState> = _state
    /** Called after every state change (the media session listens). */
    val listeners = ArrayList<() -> Unit>()

    val resolver = Resolver(http).apply {
        setCredentials(prefs.loadYouTubeCredentials())
    }
    private val clock = Clock().apply { lowLatency = prefs.lowLatency }
    private var ytSignedIn = resolver.currentCredentials() != null
    private var ytAccountName: String? = prefs.ytAccountName.takeIf { it.isNotBlank() }
    private var loginCheck: LoginCheck = if (ytSignedIn && prefs.ytPremium) {
        LoginCheck.Ok(ytAccountName, true)
    } else {
        LoginCheck.Unknown
    }
    private var loginCheckSeq = 0L
    private var lowLatency = prefs.lowLatency
    private var audioOffsetMs = prefs.audioOffsetMs
    private var normalize = prefs.normalize
    private val scanner = LoudnessScanner(http)
    private val downloader = AudioDownloader(ctx, http, resolver)
    private val loudness = prefs.loadLoudness()
    private val measureFailed = HashSet<String>()
    private var measureJob: Job? = null
    private var net: Net? = null
    private var player: AudioPlayer? = null

    private enum class CurPhase { Resolving, Loading, Seeking, Active, Failed }

    private class Cur(
        val trackId: String,
        val youtubeId: String,
        var durationMs: Long?,
        var phase: CurPhase = CurPhase.Resolving,
        var entry: Long = 0,
        var paused: Boolean = true,
        var speed: Double = 1.0,
        var reresolved: Boolean = false,
        var resolveRetried: Boolean = false,
        var audioQuality: AudioQuality? = null,
    )

    private class AddJob(
        val id: Long,
        val url: String,
        val playlist: Boolean,
        var requestId: Long?,
        var result: Result<List<TrackInfo>>? = null,
        /** A batch of one of the user's playlists (see [bulk]). */
        val batch: Boolean = false,
        val started: Long = now(),
    )

    private class Shuffle(val order: List<String>, var done: Int = 0, var prev: String? = null, var sent: Pair<Long, Long>? = null)
    private class Clear(val ids: List<String>, var done: Int = 0, var sent: Pair<Long, Long>? = null)

    private var room: RoomState? = null
    private var cur: Cur? = null
    private var appliedVersion: Long? = null
    private var readySent: Long? = null
    private var endedSent: Long? = null
    private var unpauseAt: Long? = null
    private var unpauseJob: Job? = null
    private var driftJob: Job? = null
    private var pingJob: Job? = null
    private var stepJob: Job? = null
    private var alignAttempts = 0
    private var loadCompMs = 1500L
    private var seekCompMs = 300L
    private var opStarted: Long? = null
    private val adds = ArrayList<AddJob>()
    private var nextAddId = 0L
    /** Batches of the user's playlists on their way to the queue; each goes when the one before it was sent. */
    private val bulk = ArrayList<List<TrackInfo>>()
    private val listen = ListenTimer()
    private var searchSeq = 0L
    private var statusOk = false
    private var statusSent: Pair<MemberSync, Long>? = null
    private var shuffle: Shuffle? = null
    private var clear: Clear? = null

    private var conn: ConnState = ConnState.Idle
    private var joined = false
    private var solo = false
    private var soloRadioFor: String? = null
    private var soloRadioSeq = 1_000_000L
    private var members = emptyList<Member>()
    private var me: Member? = null
    private var driftMs: Long? = null
    private var search = SearchView()
    private val toasts = ArrayList<ToastMsg>()
    private var toastSeq = 0L
    private var downloadView: DownloadView? = null
    private var downloadJob: Job? = null
    private val downloadQueue = ArrayDeque<DownloadBatch>()

    private sealed class DownloadBatch {
        data class Single(val item: DownloadItem) : DownloadBatch()
        data class Playlist(val name: String, val songs: List<DownloadItem>) : DownloadBatch()
        data class YoutubePlaylist(val name: String, val playlistId: String) : DownloadBatch()
    }
    private var volume = prefs.volume

    /** In a room (or trying to get in), or in offline solo mode. */
    val inRoom: Boolean get() = net != null || solo

    /** True when listening alone: offline solo or sole member in a room. */
    private val isSolo: Boolean get() = solo || (joined && members.size == 1)

    // ----- public commands (main thread) ---------------------------------------

    fun connect(url: String, roomName: String, password: String, name: String) {
        net?.close()
        net = null
        resetSession()
        val join = ClientMsg.Join(roomName, password.ifEmpty { null }, name)
        conn = ConnState.Connecting(false)
        lateinit var n: Net
        n = Net(url, join, scope) { ev -> scope.launch { if (net === n) { onNet(ev); publish() } } }
        net = n
        ensurePlayer()
        acquireLocks()
        requestFocus()
        publish()
    }

    /** Enters offline local solo mode immediately (no server, no sync). */
    fun startSolo() {
        net?.close()
        net = null
        resetSession()
        solo = true
        joined = true
        conn = ConnState.Connected
        room = RoomState(
            name = S.SOLO_ROOM_NAME,
            queue = emptyList(),
            playback = PlaybackState(),
            revision = 1,
            waitingForReady = false,
            radio = false,
        )
        ensurePlayer()
        acquireLocks()
        requestFocus()
        publish()
    }

    fun leave() {
        net?.close()
        net = null
        resetSession()
        conn = ConnState.Idle
        releaseLocks()
        publish()
    }

    fun setYouTubeLogin(creds: YouTubeCredentials) {
        prefs.saveYouTubeCredentials(creds)
        resolver.setCredentials(creds)
        ytSignedIn = true
        ytAccountName = creds.accountName ?: ytAccountName
        measureFailed.clear()
        toast(S.LOGIN_SIGNED_IN_TOAST, false)
        checkYouTubeLogin()
        publish()
    }

    fun checkYouTubeLogin() {
        if (!ytSignedIn) {
            loginCheck = LoginCheck.Failed(S.LOGIN_NOT_SIGNED_IN)
            publish()
            return
        }
        val seq = ++loginCheckSeq
        loginCheck = LoginCheck.Checking
        publish()
        scope.launch {
            val res = resolver.checkLogin()
            if (seq != loginCheckSeq) return@launch
            res.fold(
                { r ->
                    if (!r.accountName.isNullOrBlank()) {
                        ytAccountName = r.accountName
                        prefs.ytAccountName = r.accountName
                    }
                    if (r.premium != null) prefs.ytPremium = r.premium
                    loginCheck = LoginCheck.Ok(ytAccountName, r.premium)
                },
                { e ->
                    loginCheck = LoginCheck.Failed(e.message ?: S.LOGIN_CHECK_FAILED)
                },
            )
            publish()
        }
    }

    fun clearYouTubeLogin() {
        loginCheckSeq++
        prefs.clearYouTubeLogin()
        resolver.setCredentials(null)
        ytSignedIn = false
        ytAccountName = null
        loginCheck = LoginCheck.Unknown
        runCatching {
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.CookieManager.getInstance().flush()
        }
        toast(S.LOGIN_SIGNED_OUT_TOAST, false)
        publish()
    }

    fun togglePlay() = user {
        val r = room
        if (solo) {
            if (r?.playback?.status == PlayStatus.Playing) soloPause() else soloPlay()
        } else if (r?.playback?.status == PlayStatus.Playing || r?.waitingForReady == true) {
            send(ClientMsg.Pause)
        } else {
            send(ClientMsg.Play)
        }
    }

    fun play() = user { if (solo) soloPlay() else send(ClientMsg.Play) }
    fun pause() = user { if (solo) soloPause() else send(ClientMsg.Pause) }
    fun next() = user {
        countSkip()
        if (solo) soloAdvance() else send(ClientMsg.Next(room?.playback?.version))
    }
    fun previous() = user { if (solo) soloPrevious() else send(ClientMsg.Previous(room?.playback?.version)) }
    fun seek(ms: Long) = user {
        val target = ms.coerceAtLeast(0)
        if (solo) soloSeek(target) else send(ClientMsg.Seek(target))
    }

    /** Seeks forward or backward by [deltaMs] from [fromMs] (or current position), clamped to track bounds. */
    fun seekBy(deltaMs: Long, fromMs: Long? = null): Long? {
        val track = room?.currentTrack() ?: return null
        val base = fromMs ?: positionMs() ?: 0L
        val target = clampSeek(base + deltaMs, track.durationMs)
        seek(target)
        return target
    }
    fun playTrack(id: String) = user { if (solo) soloPlayTrack(id) else send(ClientMsg.PlayTrack(id)) }
    fun remove(id: String) = user { if (solo) soloRemove(id) else send(ClientMsg.Remove(id)) }
    fun move(id: String, newIndex: Int) = user {
        val target = newIndex.coerceAtLeast(0)
        if (solo) soloMove(id, target) else send(ClientMsg.Move(id, target))
    }

    /** Moves a song right after the current one. */
    fun playNext(id: String) = user {
        val r = room ?: return@user
        val idx = r.queue.indexOfFirst { it.id == id }
        if (idx < 0) return@user
        val target = (r.playback.trackIndex ?: -1) + 1
        val newIndex = if (idx < target) target - 1 else target
        if (newIndex != idx) {
            if (solo) soloMove(id, newIndex) else send(ClientMsg.Move(id, newIndex))
        }
    }

    /** A link is added; anything else is searched for. */
    fun submit(text: String) = user {
        val t = text.trim()
        if (t.isEmpty()) return@user
        val ref = YouTubeUrl.parse(t)
        if (ref != null) {
            if (solo) {
                startAddJob(ref, nextAddId + 1)
            } else {
                val url = startAddJob(ref, null)
                send(ClientMsg.Add(url))
            }
            search = SearchView().also { searchSeq++ }
        } else if (t.contains("://") || t.startsWith("www.")) {
            toast(S.NOT_YOUTUBE, true)
        } else {
            startSearch(t, search.playlists)
        }
    }

    fun search(query: String, playlists: Boolean) = user { startSearch(query, playlists) }

    fun addHit(h: SearchHit) = user {
        val ref = h.youtubeId?.let { YoutubeRef.Video(it) } ?: h.playlistId?.let { YoutubeRef.Playlist(it) } ?: return@user
        if (solo) {
            startAddJob(ref, nextAddId + 1)
        } else {
            val url = startAddJob(ref, null)
            send(ClientMsg.Add(url))
        }
    }

    fun clearSearch() = user {
        searchSeq++
        search = SearchView()
    }

    fun shuffleUpcoming() = user { if (solo) soloShuffle() else startShuffle() }
    fun clearQueue() = user { if (solo) soloClear() else startClear() }

    /** Room radio, for everyone in the room (or locally in solo mode). */
    fun setRadio(on: Boolean) = user {
        if (solo) {
            room = room?.let { it.copy(radio = on, revision = it.revision + 1) }
            soloRadioFor = null
            if (on) soloMaybeFillRadio()
        } else {
            send(ClientMsg.SetRadio(on))
        }
    }

    fun setVolume(v: Int) {
        volume = v.coerceIn(0, 100)
        prefs.volume = volume
        player?.setVolume(volume)
        publish()
    }

    /** Low-latency mode: constant pings, 5 drift checks a second, fixes from 3 ms. */
    fun setLowLatency(on: Boolean) {
        lowLatency = on
        prefs.lowLatency = on
        clock.lowLatency = on
        if (net != null) startPings()
        if (driftJob != null) scheduleDrift()
        if (!on) setSpeed(1.0)
        publish()
    }

    /** How late this device's sound comes out (Bluetooth); it plays that much ahead. */
    fun setAudioOffset(ms: Int) {
        audioOffsetMs = ms.coerceIn(-500, 500)
        prefs.audioOffsetMs = audioOffsetMs
        if (driftJob != null) scheduleDrift()
        publish()
    }

    /** Every song at about the same volume (one fixed gain per song). */
    fun setNormalize(on: Boolean) {
        normalize = on
        prefs.normalize = on
        applyGain()
        measureNext()
        publish()
    }

    fun addSong(youtubeId: String) = user {
        if (solo) {
            startAddJob(YoutubeRef.Video(youtubeId), nextAddId + 1)
        } else {
            send(ClientMsg.Add(startAddJob(YoutubeRef.Video(youtubeId), null)))
        }
    }

    /** Adds a whole playlist of the user to the room's queue. */
    fun queuePlaylist(id: String) = user {
        val p = library.get(id) ?: return@user
        if (solo) {
            soloAddTracks(p.tracks.map { TrackInfo(it.youtubeId, it.title, it.durationMs) }, fromRadio = false)
        } else {
            bulk += Library.batches(p.tracks)
            sendBatch()
        }
    }

    /** Saves songs to one of the user's playlists. */
    fun save(to: SaveTo, item: SaveItem) {
        val id = when (to) {
            is SaveTo.Existing -> to.id
            is SaveTo.New -> library.create(to.name) ?: return
        }
        when (item) {
            is SaveItem.Songs -> saveSongs(id, item.songs)
            is SaveItem.YoutubePlaylist -> importPlaylist(id, item.id)
        }
        publish()
    }

    fun createPlaylist(name: String) = edit { library.create(name) }
    fun renamePlaylist(id: String, name: String) = edit { library.rename(id, name) }
    fun deletePlaylist(id: String) = edit { library.delete(id) }
    /** Removes a song from a playlist. */
    fun unsave(id: String, youtubeId: String) = edit { library.remove(id, youtubeId) }
    fun moveSaved(id: String, youtubeId: String, to: Int) = edit { library.moveSong(id, youtubeId, to) }

    private inline fun edit(block: () -> Unit) {
        block()
        playlistsChanged()
        publish()
    }

    /** The recommendations are on screen: fetch them if they are old. */
    fun showRecs() {
        if (library.recsStale(Library.unixNow())) refreshRecs()
    }

    fun refreshRecs() {
        startRecs()
        publish()
    }

    fun clearHistory() {
        recsJob?.cancel()
        recsJob = null
        recsError = null
        library.clearHistory()
        historyChanged()
        mixesChanged()
        publish()
    }

    fun dismissToast(id: Long) {
        toasts.removeAll { it.id == id }
        publish()
    }

    /** The app came to the front: take audio back if another app had it. */
    fun onAppVisible() {
        if (inRoom && !focusHeld) requestFocus()
        publish()
    }

    fun serverNow(): Long = clock.serverNow()

    /** Timeline position of the current track (what everyone hears now). */
    fun positionMs(): Long? {
        val r = room ?: return null
        val t = r.currentTrack() ?: return null
        if (solo) {
            val ph = phase()
            if (ph == Phase.Resolving || ph == Phase.Buffering || ph == Phase.Waiting) {
                return r.playback.anchorPositionMs
            }
            if (ph == Phase.Playing) {
                player?.position()?.first?.let { return it.coerceIn(0, t.durationMs ?: Long.MAX_VALUE) }
            }
        }
        return Sync.expectedPositionClamped(r.playback, serverNow(), t.durationMs)
    }

    private inline fun user(block: () -> Unit) {
        if (inRoom && !focusHeld) requestFocus()
        block()
        publish()
    }

    // ----- view -----------------------------------------------------------------

    private fun publish() {
        reportStatus()
        countListening()
        val t = now()
        adds.removeAll { it.requestId == null && t - it.started > ADD_ANSWER_TIMEOUT_MS }
        // The server never answered, so the rest will not get through either.
        if (adds.none { it.batch }) bulk.clear()
        while (toasts.size > MAX_TOASTS) toasts.removeAt(0)
        _state.value = UiState(
            conn = conn,
            joined = joined,
            solo = solo,
            room = room,
            members = members,
            me = me,
            rttMs = clock.rttMs,
            clockSynced = clock.synced,
            phase = phase(),
            driftMs = driftMs,
            audioQuality = cur?.audioQuality,
            lowLatency = lowLatency,
            audioOffsetMs = audioOffsetMs,
            normalize = normalize,
            pendingAdds = adds.map { PendingAdd(it.id, it.playlist) },
            search = search,
            library = libraryView,
            toasts = toasts.toList(),
            volume = volume,
            shuffleLeft = shuffle?.let { it.order.size - it.done },
            clearLeft = clear?.let { it.ids.size - it.done },
            focusLost = inRoom && !focusHeld,
            ytSignedIn = ytSignedIn,
            ytAccountName = ytAccountName,
            loginCheck = loginCheck,
            download = downloadView,
        )
        schedulePaced()
        listeners.forEach { it() }
    }

    private fun phase(): Phase {
        val r = room ?: return Phase.Idle
        val c = cur ?: return Phase.Idle
        return when (c.phase) {
            CurPhase.Resolving -> Phase.Resolving
            CurPhase.Loading, CurPhase.Seeking -> Phase.Buffering
            CurPhase.Failed -> Phase.Error(S.RESOLVE_FAILED)
            CurPhase.Active -> when (r.playback.status) {
                PlayStatus.Playing -> if (unpauseAt != null || c.paused) Phase.Waiting else Phase.Playing
                PlayStatus.Paused -> if (r.waitingForReady) Phase.Waiting else Phase.Paused
                PlayStatus.Stopped -> Phase.Idle
            }
        }
    }

    /** Tells the room how this player is doing, when that changes. */
    private fun reportStatus() {
        if (solo || !statusOk || !joined) return
        val ph = phase()
        val drift = if (ph == Phase.Playing) driftMs?.coerceIn(-10_000, 10_000)?.toInt() else null
        val nowSync = MemberSync(
            loading = ph == Phase.Resolving || ph == Phase.Buffering,
            driftMs = drift?.let {
                when {
                    lowLatency -> if (abs(it) <= Sync.LOW_DEADBAND_MS) 0 else it
                    abs(it) <= Sync.DRIFT_IGNORE_MS -> 0
                    else -> it / 20 * 20
                }
            },
        )
        statusSent?.let { (last, at) ->
            val sameKind = last.loading == nowSync.loading && (last.driftMs != null) == (nowSync.driftMs != null)
            if (last == nowSync || (sameKind && now() - at < STATUS_MIN_GAP_MS)) return
        }
        statusSent = nowSync to now()
        send(ClientMsg.Status(nowSync.loading, nowSync.driftMs))
    }

    fun notify(text: String) {
        toast(text, false)
        publish()
    }

    fun downloadSong(youtubeId: String, title: String, channel: String? = null) {
        enqueueDownload(DownloadBatch.Single(DownloadItem(youtubeId, title, channel)))
    }

    fun downloadPlaylist(playlistId: String) {
        val p = library.get(playlistId) ?: return
        if (p.tracks.isEmpty()) return
        val items = p.tracks.map { DownloadItem(it.youtubeId, it.title, it.channel) }
        enqueueDownload(DownloadBatch.Playlist(p.name, items))
    }

    fun downloadQueue() {
        val r = room ?: return
        if (r.queue.isEmpty()) return
        val name = if (solo || r.name.isBlank()) S.QUEUE else r.name
        val items = r.queue.map { DownloadItem(it.youtubeId, it.title, null) }
        enqueueDownload(DownloadBatch.Playlist(name, items))
    }

    fun downloadYoutubePlaylist(name: String, playlistId: String) {
        enqueueDownload(DownloadBatch.YoutubePlaylist(name, playlistId))
    }

    fun cancelDownload() {
        downloadQueue.clear()
        downloadJob?.cancel()
    }

    fun dismissDownload() {
        if (downloadView?.active == false) {
            downloadView = null
            publish()
        }
    }

    private fun enqueueDownload(batch: DownloadBatch) {
        if (downloadJob?.isActive == true) {
            downloadQueue.addLast(batch)
            toast(S.DOWNLOAD_QUEUED, false)
            publish()
        } else {
            startDownload(batch)
        }
    }

    private fun startDownload(batch: DownloadBatch) {
        val titleStr: String
        val folder: String?
        val initialTotal: Int
        val initialSong: String?
        when (batch) {
            is DownloadBatch.Single -> {
                titleStr = batch.item.title
                folder = null
                initialTotal = 1
                initialSong = batch.item.title
            }
            is DownloadBatch.Playlist -> {
                titleStr = batch.name
                folder = batch.name
                initialTotal = batch.songs.size
                initialSong = null
            }
            is DownloadBatch.YoutubePlaylist -> {
                titleStr = batch.name
                folder = batch.name
                initialTotal = 0
                initialSong = null
            }
        }
        val folderHint = AudioDownloader.folderHint(folder)
        var state = DownloadView(
            active = true,
            label = titleStr,
            currentSong = initialSong,
            stage = DownloadStage.RESOLVING,
            done = 0,
            total = initialTotal,
            failed = 0,
            skipped = 0,
            fileProgress = null,
            folderHint = folderHint,
        )
        downloadView = state
        publish()

        downloadJob = scope.launch {
            var cancelled = false
            var downloaded = 0
            var skipped = 0
            var failed = 0
            var lastErr: String? = null
            val isPlaylist = batch !is DownloadBatch.Single

            try {
                val songs: List<DownloadItem> = when (batch) {
                    is DownloadBatch.Single -> listOf(batch.item)
                    is DownloadBatch.Playlist -> batch.songs
                    is DownloadBatch.YoutubePlaylist -> {
                        val tracks = resolver.metadata(YoutubeRef.Playlist(batch.playlistId))
                        val items = tracks.map { DownloadItem(it.youtubeId, it.title, null) }
                        state = state.copy(total = items.size)
                        downloadView = state
                        publish()
                        items
                    }
                }
                if (songs.isNotEmpty()) {
                    for ((i, item) in songs.withIndex()) {
                        ensureActive()
                        state = state.copy(
                            currentSong = item.title,
                            stage = DownloadStage.RESOLVING,
                            fileProgress = null,
                        )
                        downloadView = state
                        publish()

                        val pos = if (isPlaylist) i to songs.size else null
                        try {
                            val wrote = downloader.downloadOne(item, folder, pos) { stage, frac ->
                                main.post {
                                    if (downloadJob?.isActive == true) {
                                        state = state.copy(stage = stage, fileProgress = frac)
                                        downloadView = state
                                        publish()
                                    }
                                }
                            }
                            if (wrote) {
                                downloaded++
                            } else {
                                skipped++
                            }
                            state = state.copy(done = downloaded + skipped, skipped = skipped)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.w(TAG, "download failed for ${item.youtubeId}", e)
                            failed++
                            lastErr = e.message ?: S.RESOLVE_FAILED
                            state = state.copy(failed = failed)
                        }
                        downloadView = state
                        publish()
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancelled = true
            } catch (e: Throwable) {
                Log.w(TAG, "playlist download failed", e)
                failed++
                lastErr = e.message ?: S.RESOLVE_FAILED
            } finally {
                downloadJob = null
                val (summary, error) = when {
                    cancelled -> S.DOWNLOAD_CANCELLED to false
                    !isPlaylist && downloaded == 1 -> S.downloadSingleDone(titleStr, folderHint) to false
                    !isPlaylist && failed > 0 -> "${S.DOWNLOAD_FAILED} ${lastErr.orEmpty()}".trim() to true
                    downloaded == 0 && skipped == 0 && failed == 0 -> S.NOTHING_FOUND to true
                    else -> S.downloadBatchDone(downloaded, skipped, failed, folderHint) to
                        (downloaded == 0 && skipped == 0 && failed > 0)
                }
                downloadView = state.copy(
                    active = false,
                    stage = DownloadStage.DONE,
                    currentSong = null,
                    fileProgress = 1f,
                    summary = summary,
                    hadError = error,
                )
                toast(summary, error)
                publish()
                if (!cancelled && downloadQueue.isNotEmpty()) {
                    startDownload(downloadQueue.removeFirst())
                }
            }
        }
    }

    private fun toast(text: String, error: Boolean) {
        Log.i(TAG, "toast: $text")
        toasts.add(ToastMsg(++toastSeq, text, error))
    }

    private fun send(m: ClientMsg) {
        net?.send(m)
    }

    private fun resetSession() {
        solo = false
        soloRadioFor = null
        room = null
        joined = false
        members = emptyList()
        me = null
        adds.clear()
        bulk.clear()
        shuffle = null
        clear = null
        clock.reset()
        pingJob?.cancel()
        pingJob = null
        unload()
    }

    // ----- offline solo mode helpers --------------------------------------------

    private fun soloStartTrack(idx: Int) {
        val r = room ?: return
        if (idx !in r.queue.indices) return
        room = r.copy(
            playback = PlaybackState(
                trackIndex = idx,
                status = PlayStatus.Playing,
                anchorServerMs = Clock.localMs(),
                anchorPositionMs = 0L,
                version = r.playback.version + 1,
            ),
            revision = r.revision + 1,
        )
        reconcile()
        soloMaybeFillRadio()
    }

    private fun soloPlay() {
        val r = room ?: return
        when (r.playback.status) {
            PlayStatus.Paused -> if (r.playback.trackIndex != null) {
                room = r.copy(
                    playback = r.playback.copy(
                        status = PlayStatus.Playing,
                        anchorServerMs = Clock.localMs(),
                        version = r.playback.version + 1,
                    ),
                    revision = r.revision + 1,
                )
                reconcile()
            }
            PlayStatus.Stopped -> if (r.queue.isNotEmpty()) soloStartTrack(0)
            PlayStatus.Playing -> {}
        }
    }

    private fun soloPause() {
        val r = room ?: return
        if (r.playback.status != PlayStatus.Playing) return
        val dur = r.currentTrack()?.durationMs
        val pos = player?.position()?.first ?: Sync.expectedPositionClamped(r.playback, Clock.localMs(), dur)
        room = r.copy(
            playback = r.playback.copy(
                status = PlayStatus.Paused,
                anchorPositionMs = pos,
                anchorServerMs = Clock.localMs(),
                version = r.playback.version + 1,
            ),
            revision = r.revision + 1,
        )
        reconcile()
    }

    private fun soloSeek(positionMs: Long) {
        val r = room ?: return
        val track = r.currentTrack() ?: return
        val pos = track.durationMs?.let { positionMs.coerceIn(0, it) } ?: positionMs.coerceAtLeast(0)
        val nextVer = r.playback.version + 1
        room = r.copy(
            playback = r.playback.copy(
                anchorPositionMs = pos,
                anchorServerMs = Clock.localMs(),
                version = nextVer,
            ),
            revision = r.revision + 1,
        )
        if (cur?.phase == CurPhase.Active) {
            appliedVersion = nextVer
            localSeek(pos)
        } else {
            reconcile()
        }
    }

    private fun soloAdvance() {
        val r = room ?: return
        val next = r.playback.trackIndex?.let { i -> if (i + 1 < r.queue.size) i + 1 else null }
        if (next != null) {
            soloStartTrack(next)
        } else {
            room = r.copy(
                playback = PlaybackState(
                    trackIndex = null,
                    status = PlayStatus.Stopped,
                    anchorServerMs = Clock.localMs(),
                    anchorPositionMs = 0L,
                    version = r.playback.version + 1,
                ),
                revision = r.revision + 1,
            )
            reconcile()
            soloMaybeFillRadio()
        }
    }

    private fun soloPrevious() {
        val r = room ?: return
        val pos = player?.position()?.first ?: 0L
        val target = when (val i = r.playback.trackIndex) {
            null -> if (r.queue.isNotEmpty()) r.queue.lastIndex else return
            else -> if (pos > 3000 || i == 0) i else i - 1
        }
        if (r.playback.trackIndex == target) {
            soloSeek(0)
            if (r.playback.status != PlayStatus.Playing) soloPlay()
        } else {
            soloStartTrack(target)
        }
    }

    private fun soloPlayTrack(trackId: String) {
        val idx = room?.queue?.indexOfFirst { it.id == trackId }?.takeIf { it >= 0 } ?: return
        soloStartTrack(idx)
    }

    private fun soloRemove(trackId: String) {
        val r = room ?: return
        val idx = r.queue.indexOfFirst { it.id == trackId }.takeIf { it >= 0 } ?: return
        val newQueue = r.queue.toMutableList().apply { removeAt(idx) }
        val curIdx = r.playback.trackIndex
        when {
            curIdx != null && idx < curIdx -> {
                room = r.copy(
                    queue = newQueue,
                    playback = r.playback.copy(trackIndex = curIdx - 1),
                    revision = r.revision + 1,
                )
            }
            curIdx != null && idx == curIdx -> {
                room = r.copy(queue = newQueue, revision = r.revision + 1)
                if (idx < newQueue.size) {
                    soloStartTrack(idx)
                } else {
                    room = room?.copy(
                        playback = PlaybackState(
                            trackIndex = null,
                            status = PlayStatus.Stopped,
                            anchorServerMs = Clock.localMs(),
                            anchorPositionMs = 0L,
                            version = r.playback.version + 1,
                        ),
                        revision = r.revision + 2,
                    )
                    reconcile()
                }
            }
            else -> room = r.copy(queue = newQueue, revision = r.revision + 1)
        }
    }

    private fun soloMove(trackId: String, newIndex: Int) {
        val r = room ?: return
        val idx = r.queue.indexOfFirst { it.id == trackId }.takeIf { it >= 0 } ?: return
        val target = newIndex.coerceIn(0, r.queue.lastIndex)
        if (idx == target) return
        val curId = r.currentTrack()?.id
        val newQueue = r.queue.toMutableList()
        val item = newQueue.removeAt(idx)
        newQueue.add(target, item)
        val nextIdx = curId?.let { id -> newQueue.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        room = r.copy(
            queue = newQueue,
            playback = r.playback.copy(trackIndex = nextIdx),
            revision = r.revision + 1,
        )
    }

    private fun soloShuffle() {
        val r = room ?: return
        val from = r.playback.trackIndex?.let { it + 1 } ?: 0
        if (r.queue.size - from < 2) return
        val head = r.queue.take(from)
        val tail = r.queue.drop(from).shuffled()
        room = r.copy(queue = head + tail, revision = r.revision + 1)
        toast(S.SHUFFLED, false)
    }

    private fun soloClear() {
        val r = room ?: return
        if (r.queue.isEmpty()) return
        room = r.copy(
            queue = emptyList(),
            playback = PlaybackState(
                trackIndex = null,
                status = PlayStatus.Stopped,
                anchorServerMs = Clock.localMs(),
                anchorPositionMs = 0L,
                version = r.playback.version + 1,
            ),
            revision = r.revision + 1,
        )
        soloRadioFor = null
        unload()
        toast(S.QUEUE_CLEARED, false)
    }

    private fun soloAddTracks(tracks: List<TrackInfo>, fromRadio: Boolean) {
        val r = room ?: return
        val left = (Resolver.MAX_QUEUE - r.queue.size).coerceAtLeast(0)
        val addedBy = if (fromRadio) "Radio" else ""
        val added = tracks.take(left).map { t ->
            Track(
                id = java.util.UUID.randomUUID().toString(),
                youtubeId = t.youtubeId,
                title = t.title,
                durationMs = t.durationMs,
                addedBy = addedBy,
            )
        }
        if (added.isEmpty()) return
        val firstNew = r.queue.size
        val wasStopped = r.playback.status == PlayStatus.Stopped
        room = r.copy(queue = r.queue + added, revision = r.revision + 1)
        if (wasStopped) soloStartTrack(firstNew)
    }

    private fun soloSetDuration(youtubeId: String, durationMs: Long) {
        val r = room ?: return
        var changed = false
        val updated = r.queue.map { t ->
            if (t.youtubeId == youtubeId && t.durationMs == null) {
                changed = true
                t.copy(durationMs = durationMs)
            } else t
        }
        if (changed) {
            room = r.copy(queue = updated, revision = r.revision + 1)
            if (library.learnDurations(updated)) playlistsChanged()
        }
    }

    private fun soloMaybeFillRadio() {
        val r = room ?: return
        if (!solo || r.radio != true || r.queue.size >= Resolver.MAX_QUEUE) return
        val last = r.queue.lastOrNull()?.id ?: return
        val atEnd = r.playback.trackIndex?.let { it + 1 >= r.queue.size } ?: (r.playback.status == PlayStatus.Stopped)
        if (!atEnd || soloRadioFor == last) return
        soloRadioFor = last
        val seeds = r.queue.takeLast(RADIO_VIBE_MIXES).map { it.youtubeId }
        val avoid = r.queue.map { it.youtubeId }
        val reqId = ++soloRadioSeq
        startRadio(ServerMsg.RadioRequest(reqId, seeds, emptyList(), avoid), localSolo = true)
    }

    // ----- network --------------------------------------------------------------

    private fun onNet(ev: NetEvent) {
        when (ev) {
            is NetEvent.Connecting -> conn = ConnState.Connecting(ev.waking)
            NetEvent.Connected -> {}
            is NetEvent.Disconnected -> {
                conn = ConnState.Reconnecting(ev.retryInS)
                pingJob?.cancel()
                pingJob = null
            }
            is NetEvent.Rejected -> {
                net = null
                resetSession()
                conn = ConnState.Rejected(ev.reason)
                releaseLocks()
            }
            is NetEvent.Failed -> {
                Log.w(TAG, "connection failed: ${ev.reason}")
                net = null
                resetSession()
                conn = ConnState.Failed(S.SERVER_UNREACHABLE)
                releaseLocks()
            }
            is NetEvent.Msg -> onServer(ev.msg, ev.atLocalMs)
        }
    }

    private fun onServer(m: ServerMsg, atLocal: Long) {
        when (m) {
            is ServerMsg.Welcome -> {
                conn = ConnState.Connected
                joined = true
                statusOk = m.you.sync != null
                statusSent = null
                me = m.you
                clock.setRough(m.serverMs)
                startPings()
                // Fresh state after (re)connect: re-apply everything.
                appliedVersion = null
                readySent = null
                room = m.roomState
                reconcile()
            }
            is ServerMsg.State -> {
                val old = room
                if (old != null && m.roomState.revision < old.revision) return
                cur?.let { c ->
                    if (c.durationMs == null) c.durationMs = m.roomState.queue.find { it.id == c.trackId }?.durationMs
                }
                room = m.roomState
                if (library.learnDurations(m.roomState.queue)) playlistsChanged()
                reconcile()
            }
            is ServerMsg.Members -> {
                val wasSolo = isSolo
                members = m.list
                val nowSolo = isSolo
                if (nowSolo && !wasSolo) {
                    // Entered auto-solo: stop all sync/drift adjustments.
                    driftJob?.cancel()
                    driftJob = null
                    cancelUnpause()
                    driftMs = null
                    setSpeed(1.0)
                    if (room?.playback?.status == PlayStatus.Playing && cur?.phase == CurPhase.Active && cur?.paused == true) {
                        unpauseNow()
                    }
                } else if (!nowSolo && wasSolo) {
                    // Someone else joined: resume group sync cleanly.
                    if (room?.playback?.status == PlayStatus.Playing && cur?.phase == CurPhase.Active) {
                        alignPlaying()
                    }
                }
            }
            is ServerMsg.Pong -> clock.addSample(m.clientMs, m.serverMs, atLocal)
            is ServerMsg.ResolveRequest -> {
                val job = adds.firstOrNull { it.url == m.url && it.requestId == null }
                if (job != null) {
                    job.requestId = m.requestId
                    tryFinishAdd(job)
                } else {
                    val ref = YouTubeUrl.parse(m.url)
                    if (ref != null) startAddJob(ref, m.requestId) else toast(S.NOT_YOUTUBE, true)
                }
            }
            is ServerMsg.Toast -> if (!m.message.contains(" je dodao/la")) toast(m.message, false)
            is ServerMsg.Error -> {
                // Queue full, too many pending...: the oldest unanswered add will
                // never be resolved, nor would the rest of a playlist.
                adds.firstOrNull { it.requestId == null }?.let { adds.remove(it) }
                bulk.clear()
                toast(m.message, true)
            }
            is ServerMsg.Rejected -> conn = ConnState.Rejected(m.message)
            is ServerMsg.RadioRequest -> startRadio(m)
        }
    }

    /**
     * Radio: suggests songs for the room. Looks up the mixes of the room's
     * songs the server handed this member (the vibe) and of the user's own
     * favourites, then blends them with the user's taste (Library.radioRank).
     * Mixes looked up lately come from the cache.
     */
    private fun startRadio(m: ServerMsg.RadioRequest, localSolo: Boolean = false) {
        val now = Library.unixNow()
        val vibeServer = m.vibe.isNotEmpty()
        val vibeSeeds: List<Pair<Double, String>> = if (vibeServer) {
            m.vibe.take(RADIO_VIBE_MIXES).map { it.weight.coerceIn(1, 1000) / 1000.0 to it.youtubeId }
        } else {
            // An old server: newest seed last, and it counts most.
            m.seeds.asReversed().take(RADIO_VIBE_MIXES).mapIndexed { k, id -> Math.pow(0.85, k.toDouble()) to id }
        }
        val avoid = HashSet(m.avoid)
        room?.queue?.forEach { avoid += it.youtubeId }
        val own = library.seeds(emptyList(), now)
            .filter { s -> vibeSeeds.none { it.second == s.song.youtubeId } }
            .take(RADIO_OWN_MIXES)
            .mapIndexed { i, s -> (1.0 - 0.2 * i) to s.song.youtubeId }
        val recs = library.recs
        scope.launch {
            suspend fun mixes(seeds: List<Pair<Double, String>>): List<Mix> = seeds.map { (w, id) ->
                async {
                    val songs = library.cachedMix(id, now) ?: withTimeoutOrNull(RADIO_MIX_TIMEOUT_MS) {
                        runCatching { resolver.mix(id) }
                            .onFailure { Log.w(TAG, "radio mix failed for $id", it) }
                            .getOrNull()
                    }?.also { library.storeMix(id, it, now) }
                    songs?.let { Mix(w, it) }
                }
            }.awaitAll().filterNotNull()
            val vibe = mixes(vibeSeeds)
            val personal = mixes(own) + if (recs.isNotEmpty()) listOf(Mix(1.0, recs)) else emptyList()
            mixesChanged()
            val ranked = library.radioRank(vibe, personal, avoid, Library.unixNow())
            Log.i(TAG, "radio answer ${m.requestId} (solo=$localSolo): ${vibe.size} mixes, ${personal.size} own, ${ranked.size} songs")
            if (localSolo) {
                if (solo && room?.radio == true) {
                    soloAddTracks(
                        ranked.take(RADIO_BATCH).map { (s, _) -> TrackInfo(s.youtubeId, s.title, s.durationMs) },
                        fromRadio = true,
                    )
                    publish()
                }
                return@launch
            }
            if (vibeServer) {
                send(
                    ClientMsg.RadioCandidates(
                        m.requestId,
                        ranked.map { (s, score) -> RadioCandidate(TrackInfo(s.youtubeId, s.title, s.durationMs), s.channel, score) },
                    ),
                )
            } else {
                send(ClientMsg.AddResolved(m.requestId, ranked.take(RADIO_BATCH).map { (s, _) -> TrackInfo(s.youtubeId, s.title, s.durationMs) }))
            }
        }
    }

    private fun startPings() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                if (lowLatency) {
                    send(ClientMsg.Ping(Clock.localMs()))
                    delay(LOW_PING_EVERY_MS)
                    continue
                }
                repeat(PING_BURST) {
                    send(ClientMsg.Ping(Clock.localMs()))
                    delay(PING_SPACING_MS)
                }
                delay(RESYNC_EVERY_MS)
            }
        }
    }

    // ----- adding links and search ---------------------------------------------------

    private fun startAddJob(r: YoutubeRef, requestId: Long?): String {
        val id = ++nextAddId
        val url = YouTubeUrl.canonical(r)
        adds.add(AddJob(id, url, r is YoutubeRef.Playlist, requestId))
        scope.launch {
            val res = runCatching { resolver.metadata(r) }
            res.exceptionOrNull()?.let { Log.w(TAG, "metadata failed for $url", it) }
            adds.firstOrNull { it.id == id }?.let {
                it.result = res
                tryFinishAdd(it)
            }
            publish()
        }
        return url
    }

    /** Sends AddResolved once both the server's request id and the metadata are known. */
    private fun tryFinishAdd(j: AddJob) {
        val rid = j.requestId ?: return
        val res = j.result ?: return
        adds.remove(j)
        res.fold(
            { tracks ->
                when {
                    tracks.isEmpty() -> toast(S.NOTHING_FOUND, true)
                    solo -> soloAddTracks(tracks, fromRadio = false)
                    else -> send(ClientMsg.AddResolved(rid, tracks))
                }
            },
            { toast(S.RESOLVE_FAILED, true) },
        )
        if (j.batch) sendBatch()
    }

    /**
     * Sends the next batch of a playlist, unless one is on its way. The server
     * only takes links, so the batch goes as the answer to its first song's link.
     */
    private fun sendBatch() {
        if (bulk.isEmpty() || adds.any { it.batch }) return
        val tracks = bulk.removeAt(0)
        val url = YouTubeUrl.watchUrl(tracks.first().youtubeId)
        adds.add(AddJob(++nextAddId, url, playlist = true, requestId = null, result = Result.success(tracks), batch = true))
        send(ClientMsg.Add(url))
    }

    // ----- the user's playlists, history and recommendations ---------------------------

    private fun libraryChanged() {
        libraryView = LibraryView(
            library.playlists, library.recs, recsJob != null, recsError, library.hasHistory, importing,
        )
    }

    private fun playlistsChanged() {
        libraryChanged()
        val snapshot = library.playlists
        scope.launch {
            val r = runCatching { withContext(disk) { library.savePlaylists(snapshot) } }
            r.onFailure {
                Log.w(TAG, "cannot save playlists", it)
                toast(S.PLAYLIST_SAVE_FAILED, true)
                publish()
            }
        }
    }

    private fun mixesChanged() {
        val snapshot = library.mixes
        scope.launch {
            runCatching { withContext(disk) { library.saveMixes(snapshot) } }
                .onFailure { Log.w(TAG, "cannot save mixes", it) }
        }
    }

    private fun historyChanged() {
        libraryChanged()
        val snapshot = library.history
        scope.launch {
            runCatching { withContext(disk) { library.saveHistory(snapshot) } }
                .onFailure { Log.w(TAG, "cannot save history", it) }
        }
    }

    private fun saveSongs(id: String, songs: List<Song>) {
        val a = library.add(id, songs) ?: return
        playlistsChanged()
        val name = library.get(id)?.name ?: return
        toast(S.savedTo(name, a.added, a.noRoom), a.noRoom > 0)
    }

    /** Copies a YouTube playlist into one of the user's. */
    private fun importPlaylist(id: String, youtubePlaylist: String) {
        importing++
        playlistsChanged()
        scope.launch {
            val res = runCatching { resolver.metadata(YoutubeRef.Playlist(youtubePlaylist)) }
            importing--
            libraryChanged()
            res.fold(
                { tracks -> if (tracks.isEmpty()) toast(S.NOTHING_FOUND, true) else saveSongs(id, tracks.map { it.toSong() }) },
                {
                    Log.w(TAG, "playlist import failed for $youtubePlaylist", it)
                    toast(S.RESOLVE_FAILED, true)
                },
            )
            publish()
        }
    }

    /** Remembers the playing song once enough of it was heard. */
    private fun countListening() {
        val c = cur
        if (!listen.tick(c?.trackId, phase() == Phase.Playing, c?.durationMs, now())) return
        val t = room?.queue?.firstOrNull { it.id == c?.trackId } ?: return
        val now = Library.unixNow()
        library.record(t.toSong(), own = t.addedBy == me?.name, now = now)
        historyChanged()
        // Recommendations grow with what is heard, a few songs at a time.
        if (++listensSinceRecs >= 10 || library.recsStale(now)) startRecs()
    }

    /** This user skips the playing song before it counted as heard. */
    private fun countSkip() {
        val c = cur ?: return
        if (listen.heard(c.trackId)) return
        val t = room?.queue?.firstOrNull { it.id == c.trackId } ?: return
        library.recordSkip(t.toSong(), Library.unixNow())
        historyChanged()
    }

    /** Looks for similar songs, one mix at a time (no-op while already looking). */
    private fun startRecs() {
        if (recsJob != null) return
        val seeds = library.seeds(room?.queue.orEmpty(), Library.unixNow())
        recsError = null
        listensSinceRecs = 0
        if (seeds.isNotEmpty()) recsJob = scope.launch { fetchRecs(seeds) }
        libraryChanged()
    }

    private suspend fun fetchRecs(seeds: List<Seed>) {
        val mixes = ArrayList<Mix>()
        for (s in seeds) {
            val id = s.song.youtubeId
            val cached = library.cachedMix(id, Library.unixNow())
            val res = if (cached != null) Result.success(cached) else runCatching { resolver.mix(id) }
            currentCoroutineContext().ensureActive() // the history may have been cleared
            val songs = res.getOrElse {
                Log.w(TAG, "mix failed for $id", it)
                null
            } ?: continue
            if (cached == null) {
                library.storeMix(id, songs, Library.unixNow())
                mixesChanged()
            }
            mixes += Mix(s.weight, songs)
            val now = Library.unixNow()
            library.setRecs(library.rank(seeds, mixes, room?.queue.orEmpty(), now), now)
            libraryChanged()
            publish()
        }
        if (mixes.isEmpty()) recsError = S.RECS_FAILED
        recsJob = null
        historyChanged()
        publish()
    }

    private fun startSearch(q: String, playlists: Boolean) {
        val query = q.trim()
        if (query.isEmpty()) return
        val seq = ++searchSeq
        search = SearchView(query = query, playlists = playlists, loading = true)
        scope.launch {
            val r = runCatching { resolver.search(query, playlists) }
            if (seq != searchSeq) return@launch
            r.exceptionOrNull()?.let { Log.w(TAG, "search failed", it) }
            search = r.fold(
                { if (it.isEmpty()) search.copy(loading = false, error = S.SEARCH_NOTHING) else search.copy(loading = false, results = it) },
                { search.copy(loading = false, error = S.SEARCH_FAILED) },
            )
            publish()
        }
    }

    // ----- shuffle / clear (one message at a time, paced) ----------------------------

    private fun startShuffle() {
        if (shuffle != null) {
            shuffle = null; return
        }
        if (clear != null) return
        val r = room ?: return
        val from = r.playback.trackIndex?.plus(1) ?: 0
        val order = r.queue.drop(from).map { it.id }.shuffled()
        if (order.size < 2) return
        shuffle = Shuffle(order)
    }

    private fun startClear() {
        if (clear != null) {
            clear = null; return
        }
        val r = room ?: return
        val current = r.currentTrack()?.id
        val ids = r.queue.reversed().map { it.id }.filter { it != current } + listOfNotNull(current)
        if (ids.isEmpty()) return
        shuffle = null
        clear = Clear(ids)
    }

    private fun paced(sent: Pair<Long, Long>?): Long {
        val (rev, at) = sent ?: return now()
        val answered = (room?.revision ?: 0) > rev
        return at + if (answered) SHUFFLE_GAP_MS else SHUFFLE_WAIT_MS
    }

    private fun schedulePaced() {
        stepJob?.cancel()
        stepJob = null
        val at = clear?.let { paced(it.sent) } ?: shuffle?.let { paced(it.sent) } ?: return
        stepJob = scope.launch {
            delay((at - now()).coerceAtLeast(0))
            stepJob = null
            if (clear != null) clearStep() else shuffleStep()
            publish()
        }
    }

    private fun clearStep() {
        val r = room
        val c = clear
        if (r == null || c == null) {
            clear = null; return
        }
        while (c.done < c.ids.size) {
            val id = c.ids[c.done++]
            if (r.queue.any { it.id == id }) {
                c.sent = r.revision to now()
                send(ClientMsg.Remove(id))
                return
            }
        }
        clear = null
        toast(S.QUEUE_CLEARED, false)
    }

    private fun shuffleStep() {
        val r = room
        val s = shuffle
        if (r == null || s == null) {
            shuffle = null; return
        }
        fun pos(id: String) = r.queue.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        while (s.done < s.order.size) {
            val id = s.order[s.done++]
            val idx = pos(id) ?: continue
            val anchor = s.prev?.let(::pos) ?: r.playback.trackIndex
            s.prev = id
            val target = anchor?.plus(1) ?: 0
            if (idx == target) continue
            val newIndex = if (idx < target) target - 1 else target
            s.sent = r.revision to now()
            send(ClientMsg.Move(id, newIndex))
            return
        }
        shuffle = null
        toast(S.SHUFFLED, false)
    }

    // ----- player -------------------------------------------------------------------

    private fun ensurePlayer() {
        if (player != null) return
        player = AudioPlayer(ctx, http) { ev ->
            onPlayer(ev)
            publish()
        }.also {
            it.setVolume(volume)
            it.setFocusFactor(focusFactor)
        }
    }

    private fun unload() {
        if (cur != null) {
            player?.stop()
            player?.setSpeed(1.0)
            cur = null
        }
        appliedVersion = null
        cancelUnpause()
        driftJob?.cancel()
        driftJob = null
        driftMs = null
    }

    private fun onPlayer(ev: PlayerEvent) {
        when (ev) {
            PlayerEvent.Positioned -> onPositioned()
            is PlayerEvent.Eof -> {
                val c = cur ?: return
                if (c.entry != ev.entry || c.phase != CurPhase.Active) return
                driftJob?.cancel()
                driftJob = null
                if (solo) {
                    soloAdvance()
                    return
                }
                room?.playback?.version?.let { v ->
                    if (endedSent != v) {
                        endedSent = v
                        send(ClientMsg.Ended(v))
                    }
                }
            }
            is PlayerEvent.Failed -> {
                val c = cur ?: return
                if (c.entry != ev.entry) return
                Log.w(TAG, "playback failed (${c.youtubeId}): ${ev.error}")
                if (!c.reresolved) {
                    // The cached URL may have expired: resolve again once.
                    c.reresolved = true
                    c.phase = CurPhase.Resolving
                    resolver.invalidate(c.youtubeId)
                    spawnResolve(c.trackId, c.youtubeId)
                } else {
                    giveUpTrack()
                }
            }
        }
    }

    /** Tells the group to move on from a track this client cannot play. */
    private fun giveUpTrack() {
        val title = room?.currentTrack()?.title ?: ""
        toast("${S.SKIPPING_BROKEN} $title", true)
        cur?.phase = CurPhase.Failed
        if (solo) {
            soloAdvance()
            return
        }
        room?.playback?.version?.let { v ->
            if (endedSent != v) {
                endedSent = v
                send(ClientMsg.Ended(v))
            }
        }
    }

    private fun spawnResolve(trackId: String, youtubeId: String) {
        scope.launch {
            val r = runCatching { resolver.stream(youtubeId) }
            r.exceptionOrNull()?.let { Log.w(TAG, "resolve failed for $youtubeId", it) }
            onStream(trackId, r)
            publish()
        }
    }

    private fun onStream(trackId: String, result: Result<StreamUrl>) {
        val c = cur ?: return
        if (c.trackId != trackId || c.phase != CurPhase.Resolving) return
        val info = result.getOrElse {
            if (!c.resolveRetried) {
                c.resolveRetried = true
                resolver.invalidate(c.youtubeId)
                spawnResolve(c.trackId, c.youtubeId)
            } else {
                giveUpTrack()
            }
            return
        }
        c.audioQuality = info.quality
        if (c.durationMs == null && info.durationMs != null) {
            // Track was added without a duration: tell everyone (or update locally in solo).
            c.durationMs = info.durationMs
            if (solo) soloSetDuration(c.youtubeId, info.durationMs)
            else send(ClientMsg.Duration(c.youtubeId, info.durationMs))
        }
        ensurePlayer()
        val r = room ?: return
        val pb = r.playback
        val nowS = serverNow()
        var start = if (solo) {
            pb.anchorPositionMs
        } else if (pb.status == PlayStatus.Playing && nowS >= pb.anchorServerMs) {
            // Late joiner: aim where the timeline will be once loaded.
            pb.positionAt(nowS) + loadCompMs
        } else {
            pb.anchorPositionMs
        }
        c.durationMs?.let { start = minOf(start, (it - 1000).coerceAtLeast(0)) }
        val p = player ?: return
        c.entry = p.load(info.url, start)
        applyGain()
        c.phase = CurPhase.Loading
        c.paused = true
        c.speed = 1.0
        opStarted = now()
    }

    private fun onPositioned() {
        val c = cur ?: return
        val took = opStarted?.let { now() - it }
        opStarted = null
        when (c.phase) {
            CurPhase.Loading -> took?.let { loadCompMs = ewma(loadCompMs, it.coerceIn(200, 8000)) }
            CurPhase.Seeking -> took?.let { seekCompMs = ewma(seekCompMs, it.coerceIn(20, 5000)) }
            else -> return
        }
        c.phase = CurPhase.Active
        measureNext()
        continuePositioned()
    }

    /** After a load or seek finished: report ready or join the timeline. */
    private fun continuePositioned() {
        val version = room?.playback?.version
        if (appliedVersion != version) {
            reconcile(); return
        }
        when (room?.playback?.status) {
            PlayStatus.Paused -> sendReady()
            PlayStatus.Playing -> alignPlaying()
            else -> {}
        }
    }

    private fun sendReady() {
        val v = room?.playback?.version ?: return
        if (readySent != v) {
            readySent = v
            send(ClientMsg.Ready(v))
        }
    }

    // ----- sync -------------------------------------------------------------------------

    /** Brings the player in line with the room state. */
    private fun reconcile() {
        val r = room
        val track = r?.currentTrack()
        if (r == null || track == null || r.playback.status == PlayStatus.Stopped) {
            unload(); return
        }
        // The next song's URL is ready before it is needed.
        r.playback.trackIndex?.let { r.queue.getOrNull(it + 1) }?.let { next ->
            if (resolver.cachedStream(next.youtubeId) == null) scope.launch { resolver.prefetch(next.youtubeId) }
        }
        val c = cur
        if (c == null || c.trackId != track.id) {
            unload()
            endedSent = null
            readySent = null
            alignAttempts = 0
            cur = Cur(track.id, track.youtubeId, track.durationMs)
            spawnResolve(track.id, track.youtubeId)
            return
        }
        if (c.phase == CurPhase.Failed) {
            // Version changed but same broken track (e.g. seek): tell again.
            if (appliedVersion != r.playback.version) {
                appliedVersion = r.playback.version
                giveUpTrack()
            }
            return
        }
        if (c.phase != CurPhase.Active) return
        if (appliedVersion == r.playback.version) return
        appliedVersion = r.playback.version
        alignAttempts = 0
        cancelUnpause()
        when (r.playback.status) {
            PlayStatus.Paused -> {
                driftJob?.cancel()
                driftJob = null
                setPaused(true)
                setSpeed(1.0)
                val pos = player?.position()?.first
                val target = r.playback.anchorPositionMs
                if (pos == null || abs(pos - target) > 30) localSeek(target) else sendReady()
            }
            PlayStatus.Playing -> alignPlaying()
            PlayStatus.Stopped -> {}
        }
    }

    /** Waits (paused) if ahead, unpauses if slightly behind, seeks if far off. */
    private fun alignPlaying() {
        if (isSolo) {
            if (solo) {
                val pb = room?.playback
                val pos = player?.position()?.first
                if (pb != null && pos != null && cur?.paused != false &&
                    abs(pos - pb.anchorPositionMs) > 1500 && alignAttempts == 0
                ) {
                    alignAttempts = 1
                    localSeek(pb.anchorPositionMs)
                    return
                }
            }
            setSpeed(1.0)
            unpauseNow()
            return
        }
        val r = room ?: return
        val pb = r.playback
        val (pos, atLocal) = player?.position() ?: return
        val serverAt = timelineAt(atLocal)
        val reach = pb.anchorServerMs + (pos - pb.anchorPositionMs)
        val wait = reach - serverAt
        val paused = cur?.paused ?: true
        // Within these the drift check fixes it with the speed (no pause/seek).
        val aheadOk = if (lowLatency) Sync.LOW_SEEK_MS else Sync.DRIFT_IGNORE_MS
        val behindOk = if (lowLatency) Sync.LOW_SEEK_MS else Sync.DRIFT_SEEK_MS
        if (wait in 0..MAX_WAIT_MS) {
            if (!paused) {
                if (wait <= aheadOk) {
                    scheduleDrift(); return
                }
                setPaused(true)
            }
            setSpeed(1.0)
            if (wait < 2) unpauseNow() else scheduleUnpause(atLocal + wait)
        } else if (wait < 0 && -wait <= behindOk) {
            if (paused) unpauseNow() else scheduleDrift()
        } else {
            alignAttempts++
            if (alignAttempts > 3) {
                Log.w(TAG, "cannot align after 3 seeks, playing anyway")
                unpauseNow(); return
            }
            val nowS = timelineAt(Clock.localMs())
            var target = if (nowS < pb.anchorServerMs) pb.anchorPositionMs else pb.positionAt(nowS) + seekCompMs
            cur?.durationMs?.let { target = minOf(target, (it - 500).coerceAtLeast(0)) }
            setPaused(true)
            setSpeed(1.0)
            localSeek(target)
        }
    }

    private fun scheduleUnpause(localTarget: Long) {
        cancelUnpause()
        unpauseAt = localTarget
        // Handler timing is far finer than the coroutine-dispatch path.
        val delayMs = (localTarget - Clock.localMs()).coerceAtLeast(0)
        val run = Runnable {
            unpauseNow()
            publish()
        }
        main.postAtTime(run, UNPAUSE_TOKEN, SystemClock.uptimeMillis() + delayMs)
    }

    private fun cancelUnpause() {
        unpauseAt = null
        main.removeCallbacksAndMessages(UNPAUSE_TOKEN)
        unpauseJob?.cancel()
        unpauseJob = null
    }

    private fun unpauseNow() {
        cancelUnpause()
        val playing = room?.playback?.status == PlayStatus.Playing
        val active = cur?.phase == CurPhase.Active
        if (playing && active) {
            if (solo) {
                val pos = player?.position()?.first
                room?.let { r ->
                    room = r.copy(
                        playback = r.playback.copy(
                            anchorPositionMs = pos ?: r.playback.anchorPositionMs,
                            anchorServerMs = Clock.localMs(),
                        ),
                    )
                }
            }
            setPaused(false)
            if (!isSolo) scheduleDrift()
        }
    }

    private fun scheduleDrift() {
        driftJob?.cancel()
        driftJob = scope.launch {
            delay(if (lowLatency) LOW_DRIFT_EVERY_MS else DRIFT_EVERY_MS)
            driftJob = null
            driftCheck()
            publish()
        }
    }

    /** The room's timeline at a local time, as this device should play it. */
    private fun timelineAt(atLocal: Long): Long =
        (Sync.toServerMs(atLocal, clock.offsetMs) + audioOffsetMs).coerceAtLeast(0)

    private fun driftCheck() {
        if (isSolo) return
        val r = room ?: return
        val pb = r.playback
        val c = cur
        val ok = pb.status == PlayStatus.Playing && unpauseAt == null && c != null && c.phase == CurPhase.Active && !c.paused
        if (!ok) return
        val (pos, atLocal) = player?.position() ?: run { scheduleDrift(); return }
        val serverAt = timelineAt(atLocal)
        if (serverAt < pb.anchorServerMs) {
            scheduleDrift(); return
        }
        val duration = c!!.durationMs
        val expected = Sync.expectedPositionClamped(pb, serverAt, duration)
        if (duration != null && expected + 1500 >= duration) return // near the end: let it finish
        val drift = pos - expected
        driftMs = drift
        when (val a = if (lowLatency) Sync.decideDriftLow(drift) else Sync.decideDrift(drift, c.speed)) {
            DriftAction.None -> scheduleDrift()
            is DriftAction.SetSpeed -> {
                setSpeed(a.speed); scheduleDrift()
            }
            DriftAction.Seek -> {
                Log.i(TAG, "drift $drift ms, re-aligning")
                alignAttempts = 0
                alignPlaying()
            }
        }
    }

    // ----- loudness ---------------------------------------------------------------------

    /** The current song's normalization gain (a typical one until it is measured). */
    private fun applyGain() {
        val c = cur
        val db = when {
            !normalize || c == null -> 0.0
            else -> loudness[c.youtubeId]?.gainDb() ?: LoudnessInfo.typicalGain(loudness.values.map { it.gainDb() })
        }
        player?.setGainDb(db)
    }

    /** Measures the current song and the next few, one at a time, once each. */
    private fun measureNext() {
        if (!normalize || measureJob != null) return
        val r = room ?: return
        val i = r.playback.trackIndex ?: return
        // Not while a song is starting: it gets the bandwidth first.
        if (cur?.phase != CurPhase.Active) return
        val id = r.queue.drop(i).take(MEASURE_AHEAD + 1).map { it.youtubeId }
            .firstOrNull { it !in loudness && it !in measureFailed } ?: return
        measureJob = scope.launch {
            val res = runCatching { scanner.measure(resolver.stream(id).url) }
            measureJob = null
            res.onSuccess {
                Log.i(TAG, "loudness $id: ${it.integratedLufs} LUFS, gain ${it.gainDb()} dB")
                loudness.remove(id)
                loudness[id] = it
                prefs.saveLoudness(loudness)
            }.onFailure {
                Log.w(TAG, "loudness scan failed for $id", it)
                measureFailed += id
            }
            if (cur?.youtubeId == id) applyGain()
            measureNext()
        }
    }

    private fun setPaused(paused: Boolean) {
        val c = cur ?: return
        val p = player ?: return
        if (c.paused != paused) {
            p.setPaused(paused)
            c.paused = paused
        }
    }

    private fun setSpeed(speed: Double) {
        val c = cur ?: return
        val p = player ?: return
        if (abs(c.speed - speed) > 1e-6) {
            p.setSpeed(speed)
            c.speed = speed
        }
    }

    private fun localSeek(posMs: Long) {
        val c = cur ?: return
        val p = player ?: return
        p.seek(posMs)
        c.phase = CurPhase.Seeking
        opStarted = now()
        driftJob?.cancel()
        driftJob = null
    }

    // ----- audio focus, wake and wifi locks ---------------------------------------------

    private val audio = ctx.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null
    private var focusHeld = false
    private var focusFactor = 1f

    private fun setFocus(held: Boolean, factor: Float) {
        focusHeld = held
        focusFactor = factor
        player?.setFocusFactor(factor)
    }

    private fun requestFocus() {
        val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            // Tell Android not to auto-duck at the system mixer level on notifications;
            // instead deliver AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK here so volume stays at 100%.
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                val (held, factor, pauseSolo) = focusOutcome(change, solo)
                if (pauseSolo) soloPause()
                setFocus(held, factor)
                publish()
            }, main)
            .build().also { focusRequest = it }
        val granted = audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        setFocus(granted, if (granted) 1f else 0f)
    }

    private fun abandonFocus() {
        focusRequest?.let { audio.abandonAudioFocusRequest(it) }
        setFocus(false, 1f)
    }

    private val wake = ctx.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "synctube:room").apply { setReferenceCounted(false) }

    @Suppress("DEPRECATION")
    private val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "synctube:room").apply { setReferenceCounted(false) }

    // Timers and the socket must keep running with the screen off while in a room.
    @android.annotation.SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        if (!wake.isHeld) wake.acquire()
        if (!wifi.isHeld) wifi.acquire()
    }

    private fun releaseLocks() {
        if (wake.isHeld) wake.release()
        if (wifi.isHeld) wifi.release()
        abandonFocus()
    }

    companion object {
        private const val TAG = "SyncTube"
        private const val PING_BURST = 8
        private const val PING_SPACING_MS = 100L
        private const val RESYNC_EVERY_MS = 30_000L
        private const val DRIFT_EVERY_MS = 1_000L
        private const val LOW_PING_EVERY_MS = 250L
        private const val MEASURE_AHEAD = 3
        private const val LOW_DRIFT_EVERY_MS = 200L
        private const val STATUS_MIN_GAP_MS = 400L
        private const val MAX_WAIT_MS = 6_000L
        private const val MAX_TOASTS = 20
        private const val ADD_ANSWER_TIMEOUT_MS = 20_000L
        private const val SHUFFLE_GAP_MS = 70L
        private const val SHUFFLE_WAIT_MS = 1_000L
        private val UNPAUSE_TOKEN = Any()

        private fun now() = SystemClock.elapsedRealtime()
        private fun ewma(old: Long, sample: Long) = (old * 3 + sample) / 4

        internal fun clampSeek(targetMs: Long, durationMs: Long?): Long {
            val nonNeg = targetMs.coerceAtLeast(0L)
            return if (durationMs != null && durationMs > 0L) nonNeg.coerceAtMost(durationMs) else nonNeg
        }

        internal data class FocusOutcome(val held: Boolean, val factor: Float, val pauseSolo: Boolean)

        /**
         * Maps an Android audio-focus change to local player behavior:
         * - Transient ducking (notifications on headphones/Bluetooth) keeps full volume (1f).
         * - Transient full focus loss (calls, voice notes) mutes temporarily while staying in sync.
         * - Permanent focus loss pauses in solo mode and mutes in group rooms.
         */
        internal fun focusOutcome(change: Int, solo: Boolean): FocusOutcome = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> FocusOutcome(held = true, factor = 1f, pauseSolo = false)
            AudioManager.AUDIOFOCUS_LOSS -> FocusOutcome(held = false, factor = 0f, pauseSolo = solo)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> FocusOutcome(held = true, factor = 0f, pauseSolo = false)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusOutcome(held = true, factor = 1f, pauseSolo = false)
            else -> FocusOutcome(held = true, factor = 1f, pauseSolo = false)
        }
    }
}

/** An old server takes at most this many songs per radio answer. */
internal const val RADIO_BATCH = 5
/** Most of the room's seeds whose mixes one radio answer looks up. */
private const val RADIO_VIBE_MIXES = 4
/** How many of the user's favourites' mixes go into a radio answer. */
private const val RADIO_OWN_MIXES = 2
/** One mix lookup for the radio may take this long. */
private const val RADIO_MIX_TIMEOUT_MS = 15_000L
