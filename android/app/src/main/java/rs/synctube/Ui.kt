// Compose UI: connect screen and room screen.
package rs.synctube

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal val CardShape = RoundedCornerShape(20.dp)

/** Extracts a vibrant accent colour from a thumbnail bitmap (mirrors desktop `thumbs.rs`). */
private fun sampleAccent(bmp: Bitmap): Color {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return Pal.ACCENT
    var bestScore = -1f
    var bestR = 0
    var bestG = 0
    var bestB = 0
    val stepX = maxOf(1, w / 20)
    val stepY = maxOf(1, h / 20)
    val hsv = FloatArray(3)
    var y = h / 8
    while (y < h - h / 8) {
        var x = w / 8
        while (x < w - w / 8) {
            val px = bmp.getPixel(x, y)
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            android.graphics.Color.RGBToHSV(r, g, b, hsv)
            val sat = hsv[1]
            val v = hsv[2]
            if (sat > 0.22f && v in 0.18f..0.95f) {
                val score = sat * sat * (0.4f + 0.6f * v)
                if (score > bestScore) {
                    bestScore = score
                    bestR = r; bestG = g; bestB = b
                }
            }
            x += stepX
        }
        y += stepY
    }
    return if (bestScore > 0f) accentFromRgb(bestR, bestG, bestB) else Pal.ACCENT
}

@Composable
fun AppRoot(engine: Engine, shared: String?, onSharedTaken: () -> Unit) {
    val s by engine.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val trackId = s.room?.currentTrack()?.youtubeId
    var targetAccent by remember { mutableStateOf(Pal.ACCENT) }
    LaunchedEffect(trackId) {
        if (trackId == null) {
            targetAccent = Pal.ACCENT
            return@LaunchedEffect
        }
        val color = withContext(Dispatchers.IO) {
            runCatching {
                val loader = ImageLoader(ctx)
                val req = ImageRequest.Builder(ctx)
                    .data(YouTubeUrl.thumbUrl(trackId))
                    .size(96, 54)
                    .allowHardware(false)
                    .build()
                val res = loader.execute(req) as? SuccessResult ?: return@runCatching null
                val bmp = (res.drawable as? BitmapDrawable)?.bitmap ?: return@runCatching null
                sampleAccent(bmp)
            }.getOrNull()
        }
        targetAccent = color ?: Pal.ACCENT
    }
    val accent by animateColorAsState(targetAccent, animationSpec = tween(550), label = "accent")

    LaunchedEffect(s.joined, shared) {
        if (s.joined && shared != null) {
            engine.submit(shared)
            onSharedTaken()
        }
    }
    SyncTubeTheme(accent = accent) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Pal.BG)
                .safeDrawingPadding(),
        ) {
            if (s.room != null) RoomScreen(engine, s) else ConnectScreen(engine, s)
            Toasts(
                engine,
                s.toasts,
                Modifier.align(Alignment.BottomCenter).padding(bottom = if (s.room != null) 76.dp else 0.dp),
            )
        }
    }
}

// ----- connect ------------------------------------------------------------------

@Composable
internal fun ConnectScreen(engine: Engine, s: UiState) {
    val prefs = engine.prefs
    var server by rememberSaveable { mutableStateOf(prefs.serverUrl) }
    var room by rememberSaveable { mutableStateOf(prefs.room) }
    var nick by rememberSaveable { mutableStateOf(prefs.nickname) }
    var password by rememberSaveable { mutableStateOf(prefs.password) }
    var advanced by rememberSaveable { mutableStateOf(prefs.serverUrl.isBlank()) }
    var error by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val busy = engine.inRoom
    val focus = LocalFocusManager.current
    val accent = LocalAccent.current

    fun go() {
        focus.clearFocus()
        val u = server.trim()
        val r = room.trim()
        val n = nick.trim()
        error = when {
            u.isEmpty() || r.isEmpty() || n.isEmpty() -> { if (u.isEmpty()) advanced = true; S.FILL_ALL }
            !(u.startsWith("ws://") || u.startsWith("wss://")) -> { advanced = true; S.BAD_SERVER_URL }
            else -> null
        }
        if (error != null) return
        prefs.serverUrl = u
        prefs.room = r
        prefs.nickname = n
        prefs.password = password
        prefs.rememberRoom(r)
        engine.connect(u, r, password, n)
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Logo()
                Spacer(Modifier.width(10.dp))
                Text(S.APP_TITLE, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Pal.TEXT)
                Spacer(Modifier.weight(1f))
                SettingsButton(s.ytSignedIn) { showSettings = true }
            }
            Spacer(Modifier.height(if (LocalConfiguration.current.screenHeightDp >= 740) 32.dp else 16.dp))
            Text(
                S.CONNECT_HEADING, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Pal.TEXT,
                letterSpacing = (-0.5).sp, modifier = Modifier.fillMaxWidth(),
            )
            if (s.ytSignedIn) {
                Spacer(Modifier.height(8.dp))
                val isPrem = (s.loginCheck as? LoginCheck.Ok)?.premium == true || prefs.ytPremium
                val badgeColor = if (isPrem) Pal.WARN else Pal.GOOD
                val label = if (isPrem) S.LOGIN_OK_PREMIUM else (s.ytAccountName?.let { S.loginAs(it) } ?: S.LOGIN_OK)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .clickable { showSettings = true }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(badgeColor, 7)
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = badgeColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                UpdateBar()
                Field(room, { room = it }, S.ROOM, S.ROOM_HINT, Icons.Rounded.Tag, enabled = !busy)
                val recent = prefs.recentRooms.filter { !it.equals(room.trim(), ignoreCase = true) }
                if (recent.isNotEmpty() && !busy) {
                    RecentRooms(recent) { room = it }
                }
                Field(nick, { nick = it }, S.NICKNAME, S.NICK_HINT, Icons.Rounded.PersonOutline, enabled = !busy)
                Field(
                    password, { password = it }, S.PASSWORD, null, Icons.Rounded.Lock, enabled = !busy, password = true,
                    ime = ImeAction.Go, onIme = { go() },
                )
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { advanced = !advanced }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Pal.TEXT_DIM)
                    Text(S.ADVANCED, color = Pal.TEXT_DIM, fontSize = 14.sp)
                }
                if (advanced) {
                    Field(server, { server = it }, S.SERVER_URL, S.SERVER_URL_HINT, Icons.Rounded.Dns, enabled = !busy, keyboard = KeyboardType.Uri)
                }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                        Spacer(Modifier.width(10.dp))
                        Text(connText(s.conn), color = Pal.TEXT_DIM, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                    OutlinedButton(onClick = { engine.leave() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                        Text(S.CANCEL)
                    }
                } else {
                    val shown = error ?: when (val c = s.conn) {
                        is ConnState.Rejected -> c.reason
                        is ConnState.Failed -> c.reason
                        else -> null
                    }
                    if (shown != null) Text(shown, color = Pal.BAD, fontSize = 14.sp)
                    Button(
                        onClick = { go() },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(S.CONNECT, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HorizontalDivider(Modifier.weight(1f), color = Pal.BORDER)
                        Text(S.OR_DIVIDER, color = Pal.TEXT_FAINT, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp))
                        HorizontalDivider(Modifier.weight(1f), color = Pal.BORDER)
                    }
                    OutlinedButton(
                        onClick = {
                            focus.clearFocus()
                            engine.startSolo()
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Pal.PANEL,
                            contentColor = Pal.TEXT,
                        ),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Pal.BORDER),
                    ) {
                        Icon(Icons.Rounded.Headphones, null, tint = accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(S.SOLO_BUTTON, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("${S.APP_TITLE} ${BuildConfig.VERSION_NAME}", color = Pal.TEXT_FAINT, fontSize = 12.sp)
        }
    }
    if (showSettings) SettingsDialog(engine, s) { showSettings = false }
}

/** "New version" bar above the connect form: one tap downloads it and opens the installer. */
@Composable
private fun UpdateBar(manual: Boolean = false) {
    val updater = (LocalContext.current.applicationContext as? App)
        ?.takeIf { runCatching { it.updater }.isSuccess }?.updater ?: return
    val phase by updater.phase.collectAsState()
    val uri = LocalUriHandler.current
    @Composable
    fun row(text: String, label: String = S.UPDATE_BUTTON, button: (() -> Unit)?) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Pal.TEXT, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (button != null) {
                Spacer(Modifier.width(10.dp))
                Button(onClick = button, shape = RoundedCornerShape(12.dp)) { Text(label) }
            }
        }
    }
    when (val p = phase) {
        UpdatePhase.Checking -> if (manual) row(S.UPDATE_CHECKING, button = null) else return
        UpdatePhase.UpToDate -> if (manual) row(S.UPDATE_CURRENT, S.UPDATE_CHECK, updater::check) else return
        is UpdatePhase.Available -> row(S.updateAvailable(p.update.tag)) { updater.install(p.update) }
        is UpdatePhase.NeedsPermission -> row(S.UPDATE_PERMISSION) { updater.install(p.update) }
        is UpdatePhase.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val frac = p.total?.takeIf { it > 0 }?.let { p.done.toFloat() / it }
            Text(S.updateDownloading(p.tag, frac?.let { (it * 100).toInt() }), color = Pal.TEXT_DIM, fontSize = 14.sp)
            if (frac != null) {
                LinearProgressIndicator(progress = { frac }, color = Pal.ACCENT, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(color = Pal.ACCENT, modifier = Modifier.fillMaxWidth())
            }
        }
        is UpdatePhase.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.message, color = Pal.BAD, fontSize = 14.sp)
            TextButton(onClick = { if (p.update == null) updater.check() else updater.install(p.update) }) {
                Text(S.UPDATE_RETRY)
            }
            Text(
                S.UPDATE_MANUAL,
                color = Pal.ACCENT,
                fontSize = 14.sp,
                modifier = Modifier.clickable { uri.openUri(Updater.RELEASES_PAGE) },
            )
        }
    }
    HorizontalDivider(color = Pal.BORDER)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentRooms(rooms: List<String>, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(S.RECENT_ROOMS, color = Pal.TEXT_FAINT, fontSize = 12.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            rooms.forEach { r ->
                Text(
                    r,
                    color = Pal.TEXT,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Pal.CARD)
                        .border(1.dp, Pal.BORDER, RoundedCornerShape(50))
                        .clickable { onPick(r) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun Logo() {
    // The tiles occupy 52 of the launcher's 108 units. Remove its mask padding.
    Box(Modifier.size(30.dp)) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(62.dp))
    }
}

@Composable
private fun SettingsButton(signedIn: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Box {
            Icon(Icons.Rounded.Tune, S.SETTINGS, tint = Pal.TEXT_DIM)
            if (signedIn) Dot(Pal.GOOD, 7, Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    hint: String?,
    icon: ImageVector,
    enabled: Boolean = true,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    ime: ImeAction = ImeAction.Next,
    onIme: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        leadingIcon = { Icon(icon, null, modifier = Modifier.size(20.dp)) },
        placeholder = hint?.let { { Text(it, color = Pal.TEXT_FAINT) } },
        singleLine = true,
        enabled = enabled,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboard,
            imeAction = ime,
        ),
        keyboardActions = KeyboardActions(onGo = { onIme?.invoke() }),
        shape = RoundedCornerShape(12.dp),
        colors = fieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = Pal.FIELD,
    unfocusedContainerColor = Pal.FIELD,
    disabledContainerColor = Pal.FIELD,
    focusedLeadingIconColor = LocalAccent.current,
    unfocusedLeadingIconColor = Pal.TEXT_FAINT,
    focusedBorderColor = LocalAccent.current,
    unfocusedBorderColor = Pal.BORDER,
    focusedLabelColor = LocalAccent.current,
    unfocusedLabelColor = Pal.TEXT_DIM,
    cursorColor = LocalAccent.current,
)

private fun connText(c: ConnState) = when (c) {
    is ConnState.Connecting -> if (c.waking) S.WAKING_SERVER else S.CONNECTING
    is ConnState.Reconnecting -> S.reconnectingIn(c.retryInS)
    ConnState.Connected -> S.CONNECTED
    is ConnState.Rejected -> c.reason
    is ConnState.Failed -> c.reason
    ConnState.Idle -> ""
}

// ----- room ---------------------------------------------------------------------

@Composable
internal fun RoomScreen(
    engine: Engine,
    s: UiState,
    lib: LibraryUiState = rememberSaveable(saver = LibraryUiState.Saver) { LibraryUiState() },
) {
    val room = s.room ?: return
    var showMembers by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The big player is item 1..3 (after the top bar and banners): once it is
    // scrolled away, a small one stays at the bottom.
    val nowIndex = 1 + (if (s.conn !is ConnState.Connected) 1 else 0) + (if (s.focusLost) 1 else 0)
    val showMini by remember(nowIndex) {
        derivedStateOf {
            val first = list.firstVisibleItemIndex
            val playerHeight = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == nowIndex }?.size ?: 0
            first > nowIndex || (first == nowIndex && list.firstVisibleItemScrollOffset > playerHeight * 0.8f)
        }
    }
    val opened = s.library.playlists.firstOrNull { lib.forYou && it.id == lib.playlist }
    // "add" comes right after the player, then the tabs.
    val tabsIndex = nowIndex + 2
    // Ask for recommendations when the tab comes into view, and when the first
    // song to go by turns up meanwhile. Fresh ones are kept.
    val forYouShown = lib.forYou && !s.search.active && opened == null
    val source = s.library.hasHistory || room.queue.isNotEmpty() || s.library.playlists.any { it.tracks.isNotEmpty() }
    LaunchedEffect(forYouShown, source) { if (forYouShown) engine.showRecs() }
    LaunchedEffect(opened?.id) {
        // Another list starts at its top, not where the one before was scrolled to.
        if (list.firstVisibleItemIndex > tabsIndex) list.scrollToItem(tabsIndex)
    }
    BackHandler(enabled = s.search.active) { engine.clearSearch() }
    BackHandler(enabled = opened != null && !s.search.active) { lib.playlist = null }
    val queued = remember(room.queue) { room.queue.mapTo(HashSet()) { it.youtubeId } }
    val saved = remember(s.library.playlists) { s.library.playlists.flatMapTo(HashSet()) { p -> p.tracks.map { it.youtubeId } } }
    val columns = (LocalConfiguration.current.screenWidthDp / 190).coerceAtLeast(2)

    val haptics = LocalHapticFeedback.current
    val drag = remember(list, scope) { QueueDrag(list, scope) }
    drag.onMove = { id, to -> engine.move(id, to) }
    val queueIds = remember(room.queue) { room.queue.map { it.id } }
    // Keep the local order until the server's queue matches it (or give up).
    LaunchedEffect(queueIds, drag.id, drag.order) {
        val o = drag.order
        if (drag.id == null && o != null) {
            if (o != queueIds) delay(2500)
            drag.order = null
        }
    }
    LaunchedEffect(drag.active) { if (drag.active) drag.autoScroll() }
    val display = remember(room.queue, drag.order) {
        val o = drag.order ?: return@remember room.queue
        val byId = room.queue.associateBy { it.id }
        val inOrder = o.toHashSet()
        o.mapNotNull { byId[it] } + room.queue.filter { it.id !in inOrder }
    }
    drag.shown = if (s.search.active || lib.forYou) emptyList() else display.map { it.id }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().queueDrag(drag, haptics),
        state = list,
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "top") {
            TopBar(engine, s, room, onMembers = { showMembers = true }, onClear = { confirmClear = true }, onSettings = { showSettings = true })
        }
        if (s.conn !is ConnState.Connected) {
            item(key = "conn") { Banner(connText(s.conn), Pal.WARN) }
        }
        if (s.focusLost) {
            item(key = "focus") { Banner(S.FOCUS_LOST, Pal.WARN) { engine.onAppVisible() } }
        }
        item(key = "now") { NowPlaying(engine, s, room, saved, lib) }
        item(key = "add") { AddField(engine, s) }
        if (s.search.active) {
            searchItems(engine, s.search, queued, saved, lib)
        } else {
            item(key = "tabs") { RoomTabs(lib) }
            when {
                opened != null -> playlistItems(engine, opened, lib, queued)
                lib.forYou -> forYouItems(engine, s.library, lib, queued, saved, columns)
                else -> queueItems(engine, room, display, drag, lib)
            }
        }
    }
        AnimatedVisibility(
            visible = showMini && room.currentTrack() != null,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            MiniPlayer(engine, s, room) { scope.launch { list.animateScrollToItem(0) } }
        }
    }

    LibraryDialogs(engine, s.library, lib)
    if (showMembers) MembersDialog(s) { showMembers = false }
    if (showSettings) SettingsDialog(engine, s) { showSettings = false }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(S.CLEAR_TITLE) },
            text = { Text(S.clearExplain(room.queue.size)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; engine.clearQueue() }) {
                    Text(S.CLEAR_CONFIRM, color = Pal.BAD)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(S.CANCEL) } },
            containerColor = Pal.CARD,
        )
    }
}

@Composable
private fun TopBar(
    engine: Engine,
    s: UiState,
    room: RoomState,
    onMembers: () -> Unit,
    onClear: () -> Unit,
    onSettings: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val accent = LocalAccent.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(room.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Pal.TEXT, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.solo) {
                    Dot(accent)
                    Spacer(Modifier.width(6.dp))
                    Text(S.SOLO_SUBTITLE, color = Pal.TEXT_DIM, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    val ok = s.conn is ConnState.Connected
                    Dot(if (ok) Pal.GOOD else Pal.WARN)
                    Spacer(Modifier.width(6.dp))
                    val text = if (ok) {
                        listOfNotNull(S.CONNECTED, s.rttMs?.let { S.rtt(it) }, if (!s.clockSynced) S.CLOCK_SYNCING else null).joinToString(" · ")
                    } else {
                        connText(s.conn)
                    }
                    Text(text, color = Pal.TEXT_DIM, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (!s.solo) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Pal.CARD)
                    .clickable(onClick = onMembers)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Group, S.MEMBERS, tint = Pal.TEXT_DIM, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("${s.members.size}", color = Pal.TEXT, fontSize = 14.sp)
            }
        }
        SettingsButton(s.ytSignedIn, onSettings)
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, S.MORE, tint = Pal.TEXT_DIM) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Pal.CARD) {
                MenuItem(if (s.shuffleLeft != null) "${S.SHUFFLE} (${s.shuffleLeft})" else S.SHUFFLE, Icons.Rounded.Shuffle) {
                    menu = false; engine.shuffleUpcoming()
                }
                MenuItem(if (s.clearLeft != null) "${S.CLEAR_QUEUE} (${s.clearLeft})" else S.CLEAR_QUEUE, Icons.Rounded.DeleteSweep, Pal.BAD) {
                    menu = false
                    if (s.clearLeft != null) engine.clearQueue() else onClear()
                }
                MenuItem(S.SETTINGS, Icons.Rounded.Tune) { menu = false; onSettings() }
                HorizontalDivider(color = Pal.BORDER)
                MenuItem(S.LEAVE, Icons.AutoMirrored.Rounded.Logout) { menu = false; engine.leave() }
            }
        }
    }
}

@Composable
internal fun MenuItem(text: String, icon: ImageVector, tint: Color = Pal.TEXT, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = tint) },
        leadingIcon = { Icon(icon, null, tint = tint) },
        onClick = onClick,
    )
}

@Composable
private fun Banner(text: String, color: Color, onClick: (() -> Unit)? = null) {
    Text(
        text,
        color = color,
        fontSize = 13.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.10f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

@Composable
private fun Dot(color: Color, size: Int = 8, modifier: Modifier = Modifier) {
    Box(modifier.size(size.dp).clip(CircleShape).background(color))
}

private fun statusOf(s: UiState, accent: Color = Pal.ACCENT): Pair<String, Color> {
    val room = s.room
    return when (val p = s.phase) {
        Phase.Idle -> if (room?.playback?.status == PlayStatus.Stopped || room?.currentTrack() == null) {
            S.PHASE_STOPPED to Pal.TEXT_FAINT
        } else {
            S.IDLE to Pal.TEXT_DIM
        }
        Phase.Resolving -> S.PHASE_RESOLVING to accent
        Phase.Buffering -> S.PHASE_BUFFERING to accent
        Phase.Waiting -> if (room?.waitingForReady == true) S.PHASE_WAITING to Pal.WARN else S.PHASE_STARTING to accent
        Phase.Paused -> S.PHASE_PAUSED to Pal.TEXT_DIM
        Phase.Playing -> {
            if (s.solo) {
                S.SOLO_STATUS to Pal.GOOD
            } else if (s.isSolo) {
                S.SOLO_IN_ROOM to Pal.GOOD
            } else {
                val d = s.driftMs
                when {
                    d != null && abs(d) > Sync.DRIFT_IGNORE_MS -> S.SYNCING to Pal.WARN
                    d != null && s.lowLatency -> S.syncedMs(d) to Pal.GOOD
                    else -> S.SYNCED to Pal.GOOD
                }
            }
        }
        is Phase.Error -> p.message to Pal.BAD
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowPlaying(engine: Engine, s: UiState, room: RoomState, saved: Set<String>, lib: LibraryUiState) {
    val track = room.currentTrack()
    val accent = LocalAccent.current
    val wash = Brush.linearGradient(listOf(accent.copy(alpha = 0.21f), Color.Transparent))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(Pal.PANEL)
            .background(wash)
            .border(1.dp, accent.copy(alpha = 0.24f), CardShape)
            .padding(14.dp),
    ) {
        Box(
            Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp)),
        ) {
            val vinyl = painterResource(R.drawable.vinyl)
            AsyncImage(
                model = track?.let { YouTubeUrl.thumbUrl(it.youtubeId) },
                contentDescription = null,
                placeholder = vinyl, error = vinyl, fallback = vinyl,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(12.dp))
        if (track == null) {
            Text(S.NOTHING_PLAYING_TITLE, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Pal.TEXT)
            Text(S.NOTHING_PLAYING_HINT, fontSize = 14.sp, color = Pal.TEXT_DIM)
        } else {
            Text(track.title, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.35).sp, fontWeight = FontWeight.SemiBold, color = Pal.TEXT, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (track.addedBy.isNotEmpty()) {
                    Text(
                        "${S.ADDED_BY} ${track.addedBy}",
                        fontSize = 13.sp, color = Pal.TEXT_DIM, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                room.playback.trackIndex?.let { idx ->
                    Text("${idx + 1} / ${room.queue.size}", fontSize = 12.sp, color = Pal.TEXT_FAINT)
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(s)
                    s.audioQuality?.let { q -> QualityPill(q) }
                }
                val upcoming = room.queue.size - (room.playback.trackIndex?.let { it + 1 } ?: 0)
                if (upcoming >= 2 || s.shuffleLeft != null) {
                    IconButton(onClick = { engine.shuffleUpcoming() }) {
                        if (s.shuffleLeft != null) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = accent)
                        } else {
                            Icon(Icons.Rounded.Shuffle, S.SHUFFLE, tint = Pal.TEXT_DIM, modifier = Modifier.size(21.dp))
                        }
                    }
                }
                room.radio?.let { on -> RadioButton(on) { engine.setRadio(!on) } }
                SaveButton(track.youtubeId in saved) { lib.pick(track.toSong()) }
            }
        }
        Spacer(Modifier.height(4.dp))
        SeekBar(engine, track)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { engine.previous() }, enabled = track != null, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.SkipPrevious, S.PREVIOUS, tint = if (track != null) Pal.TEXT else Pal.TEXT_FAINT, modifier = Modifier.size(34.dp))
            }
            val playing = s.isPlaying || room.waitingForReady
            val loading = s.phase == Phase.Resolving || s.phase == Phase.Buffering
            FilledIconButton(
                onClick = { engine.togglePlay() },
                enabled = track != null || room.queue.isNotEmpty(),
                modifier = Modifier.size(64.dp)
                    .border(4.dp, if (track != null) accent.copy(alpha = 0.18f) else Color.Transparent, CircleShape)
                    .padding(4.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = Pal.ON_ACCENT),
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.8.dp, color = Pal.ON_ACCENT)
                } else {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) S.PAUSE else S.PLAY, modifier = Modifier.size(38.dp))
                }
            }
            IconButton(onClick = { engine.next() }, enabled = track != null, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.SkipNext, S.NEXT, tint = if (track != null) Pal.TEXT else Pal.TEXT_FAINT, modifier = Modifier.size(34.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (s.volume == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                S.VOLUME, tint = Pal.TEXT_DIM, modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            ThinSlider(
                value = s.volume.toFloat(),
                onValueChange = { engine.setVolume(it.toInt()) },
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f).height(32.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("${s.volume}%", fontSize = 12.sp, color = Pal.TEXT_DIM, modifier = Modifier.width(38.dp))
        }
    }
}

/** Audio format / Premium quality pill shown next to the playback status. */
@Composable
private fun QualityPill(q: AudioQuality) {
    val bg = if (q.premium) Pal.WARN.copy(alpha = 0.16f) else Pal.CARD
    val fg = if (q.premium) Pal.WARN else Pal.TEXT_DIM
    val borderCol = if (q.premium) Pal.WARN.copy(alpha = 0.45f) else Pal.BORDER
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, borderCol, RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (q.premium) {
            Dot(Pal.WARN, 6)
            Spacer(Modifier.width(5.dp))
        }
        Text(q.label(), fontSize = 11.5.sp, color = fg, fontWeight = if (q.premium) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
    }
}

/** The room's radio switch: lit in the accent while on. */
@Composable
private fun RadioButton(on: Boolean, onClick: () -> Unit) {
    val accent = LocalAccent.current
    IconButton(onClick = onClick) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (on) accent.copy(alpha = 0.18f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Radio,
                if (on) S.RADIO_ON else S.RADIO_OFF,
                tint = if (on) accent else Pal.TEXT_DIM,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun StatusPill(s: UiState) {
    val accent = LocalAccent.current
    val (st, col) = statusOf(s, accent)
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(col.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(col, 7)
        Spacer(Modifier.width(6.dp))
        Text(st, fontSize = 12.5.sp, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Small player pinned to the bottom while the big one is scrolled away. */
@Composable
private fun MiniPlayer(engine: Engine, s: UiState, room: RoomState, onOpen: () -> Unit) {
    val track = room.currentTrack() ?: return
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(track.id) {
        while (true) {
            pos = engine.positionMs() ?: 0L
            delay(500)
        }
    }
    val accent = LocalAccent.current
    val dur = track.durationMs ?: 0L
    val frac by animateFloatAsState(if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f, label = "mini")
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(Pal.RAISED)
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(YouTubeUrl.thumbUrl(track.youtubeId), Modifier.width(64.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, color = Pal.TEXT, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val (st, col) = statusOf(s, accent)
                Text(st, color = col, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val playing = s.isPlaying || room.waitingForReady
            IconButton(onClick = { engine.togglePlay() }) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) S.PAUSE else S.PLAY, tint = Pal.TEXT, modifier = Modifier.size(30.dp))
            }
            IconButton(onClick = { engine.next() }) {
                Icon(Icons.Rounded.SkipNext, S.NEXT, tint = Pal.TEXT_DIM, modifier = Modifier.size(28.dp))
            }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Pal.BORDER)) {
            Box(Modifier.fillMaxWidth(frac).height(3.dp).background(accent))
        }
    }
}

/** Slim slider (thin track, round thumb) that fits a phone better. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val accent = LocalAccent.current
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.height(32.dp),
        enabled = enabled,
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(
                Modifier
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(if (enabled) accent else Pal.TEXT_FAINT),
            )
        },
        track = { st ->
            val f = ((st.value - valueRange.start) / span).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Pal.BORDER)) {
                Box(Modifier.fillMaxWidth(f).height(4.dp).background(if (enabled) accent else Pal.TEXT_FAINT))
            }
        },
    )
}

@Composable
private fun SeekBar(engine: Engine, track: Track?) {
    var pos by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(track?.id) {
        while (true) {
            pos = engine.positionMs() ?: 0L
            delay(250)
        }
    }
    val dur = track?.durationMs ?: 0L
    val shown = if (dragging) dragValue.toLong() else pos
    Column {
        ThinSlider(
            value = if (dur > 0) shown.coerceIn(0, dur).toFloat() else 0f,
            onValueChange = { dragging = true; dragValue = it },
            onValueChangeFinished = {
                if (dragging) engine.seek(dragValue.toLong())
                dragging = false
            },
            valueRange = 0f..(if (dur > 0) dur.toFloat() else 1f),
            enabled = track != null && dur > 0,
            modifier = Modifier.height(32.dp),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(if (track != null) fmt(shown) else "", color = Pal.TEXT_DIM, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(if (dur > 0) fmt(dur) else "", color = Pal.TEXT_DIM, fontSize = 12.sp)
        }
    }
}

fun fmt(ms: Long): String {
    val t = (ms.coerceAtLeast(0) / 1000)
    val h = t / 3600
    val m = (t % 3600) / 60
    val sec = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@Composable
private fun AddField(engine: Engine, s: UiState) {
    var text by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    fun go(t: String) {
        if (t.isBlank()) return
        engine.submit(t)
        if (YouTubeUrl.parse(t.trim()) != null) text = ""
        focus.clearFocus()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(S.PASTE_LINK, color = Pal.TEXT_FAINT, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Pal.TEXT_DIM) },
            trailingIcon = {
                if (text.isEmpty()) {
                    IconButton(onClick = {
                        val clip = clipboard.getText()?.text?.trim().orEmpty()
                        if (clip.isNotEmpty()) {
                            if (YouTubeUrl.parse(clip) != null) go(clip) else text = clip
                        }
                    }) { Icon(Icons.Rounded.ContentPaste, S.PASTE, tint = Pal.TEXT_DIM) }
                } else {
                    Row {
                        IconButton(onClick = { text = "" }) { Icon(Icons.Rounded.Close, S.CLEAR_TEXT, tint = Pal.TEXT_DIM) }
                        IconButton(onClick = { go(text) }) { Icon(Icons.AutoMirrored.Rounded.Send, S.SEND, tint = LocalAccent.current) }
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, keyboardType = KeyboardType.Uri),
            keyboardActions = KeyboardActions(onSearch = { go(text) }),
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (s.pendingAdds.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalAccent.current)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (s.pendingAdds.size > 1) "${S.ADDING} (${s.pendingAdds.size})" else S.ADDING,
                    color = Pal.TEXT_DIM, fontSize = 13.sp,
                )
            }
        }
        if (s.library.importing > 0) Working(S.IMPORTING, Modifier.padding(start = 4.dp))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.searchItems(
    engine: Engine,
    sv: SearchView,
    queued: Set<String>,
    saved: Set<String>,
    lib: LibraryUiState,
) {
    item(key = "search-head") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = { engine.clearSearch() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, S.BACK, tint = Pal.TEXT_DIM)
            }
            Chip(S.SEARCH_SONGS, !sv.playlists) { if (sv.playlists) engine.search(sv.query, false) }
            Chip(S.SEARCH_PLAYLISTS, sv.playlists) { if (!sv.playlists) engine.search(sv.query, true) }
        }
    }
    when {
        sv.loading -> item(key = "search-loading") {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalAccent.current)
                Spacer(Modifier.width(10.dp))
                Text(S.SEARCHING, color = Pal.TEXT_DIM)
            }
        }
        sv.error != null -> item(key = "search-error") {
            Text(sv.error, color = Pal.TEXT_DIM, modifier = Modifier.padding(12.dp))
        }
        else -> items(sv.results, key = { "hit-" + (it.youtubeId ?: it.playlistId) }) { h ->
            SearchRow(h, h.youtubeId in queued, h.youtubeId in saved, onSave = { lib.pick(h) }) { engine.addHit(h) }
        }
    }
}

@Composable
internal fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = LocalAccent.current.copy(alpha = 0.2f),
            selectedLabelColor = Pal.TEXT,
            labelColor = Pal.TEXT_DIM,
        ),
    )
}

@Composable
internal fun SearchRow(h: SearchHit, queued: Boolean, saved: Boolean, onSave: () -> Unit, onAdd: () -> Unit) {
    var tapped by remember { mutableStateOf(false) }
    fun add() {
        tapped = true
        onAdd()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Pal.PANEL)
            .clickable(onClickLabel = S.ADD) { add() }
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(h.thumb, Modifier.width(88.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(h.title, color = Pal.TEXT, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                h.uploader.takeIf { it.isNotEmpty() },
                h.durationMs?.let { fmt(it) },
                h.count?.let { "${S.PLAYLIST_TAG} · ${S.songs(it.toInt())}" } ?: if (h.playlistId != null) S.PLAYLIST_TAG else null,
            ).joinToString(" · ")
            Text(meta, color = Pal.TEXT_DIM, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SaveButton(saved, Modifier.size(42.dp), onSave)
        QueueButton(queued || tapped, Modifier.size(42.dp)) { add() }
    }
}

@Composable
internal fun Thumb(url: String?, modifier: Modifier) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(6.dp))
            .background(Pal.CARD),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MusicNote, null, tint = Pal.TEXT_FAINT, modifier = Modifier.size(18.dp))
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.queueItems(
    engine: Engine,
    room: RoomState,
    display: List<Track>,
    drag: QueueDrag,
    lib: LibraryUiState,
) {
    if (room.queue.isNotEmpty()) item(key = "queue-head") {
        val totalMs = remember(room.queue) { room.queue.sumOf { it.durationMs ?: 0L } }
        val summary = if (totalMs > 0L) "${S.songs(room.queue.size)} · ${fmt(totalMs)}" else S.songs(room.queue.size)
        Column(Modifier.padding(start = 4.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Pal.TEXT_DIM, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(summary, color = Pal.TEXT_DIM, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            if (room.queue.size > 1) {
                Text(S.QUEUE_DRAG_HINT, color = Pal.TEXT_FAINT, fontSize = 12.sp, modifier = Modifier.padding(start = 26.dp))
            }
        }
    }
    if (room.queue.isEmpty()) {
        item(key = "queue-empty") {
            Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = LocalAccent.current, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(8.dp))
                Text(S.QUEUE_EMPTY_TITLE, color = Pal.TEXT, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(S.QUEUE_EMPTY_HINT, color = Pal.TEXT_DIM, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        return
    }
    val currentId = room.playback.trackIndex?.let { room.queue.getOrNull(it) }?.id
    val currentPos = display.indexOfFirst { it.id == currentId }
    itemsIndexed(display, key = { _, t -> t.id }) { i, t ->
        val dragging = drag.id == t.id
        val shape = RoundedCornerShape(10.dp)
        QueueRow(
            engine,
            drag,
            t,
            i,
            current = i == currentPos,
            size = display.size,
            past = currentPos >= 0 && i < currentPos,
            lifted = dragging,
            onSave = { lib.pick(t.toSong()) },
            modifier = Modifier
                .zIndex(if (dragging) 1f else 0f)
                .animateItem(
                    placementSpec = if (dragging) null else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, IntOffset.VisibilityThreshold),
                )
                .graphicsLayer {
                    translationY = drag.translation(t.id)
                    if (dragging) {
                        shadowElevation = 10.dp.toPx()
                        this.shape = shape
                        scaleX = 1.03f
                        scaleY = 1.03f
                    }
                },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueRow(
    engine: Engine,
    drag: QueueDrag,
    t: Track,
    index: Int,
    current: Boolean,
    size: Int,
    past: Boolean,
    lifted: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccent.current
    val menu = drag.menu == t.id
    val close = { drag.menu = null }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(
                    when {
                        lifted -> Pal.RAISED
                        current -> accent.copy(alpha = 0.14f)
                        else -> Color.Transparent
                    },
                )
                .then(if (lifted) Modifier.border(1.dp, accent.copy(alpha = 0.55f), shape) else Modifier)
                .clickable { engine.playTrack(t.id) }
                .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                if (current) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = accent, modifier = Modifier.size(18.dp))
                } else {
                    Text("${index + 1}", color = Pal.TEXT_FAINT, fontSize = 12.sp)
                }
            }
            Thumb(YouTubeUrl.thumbUrl(t.youtubeId), Modifier.width(72.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    t.title,
                    color = if (past) Pal.TEXT_DIM else Pal.TEXT,
                    lineHeight = 19.sp,
                    fontSize = 14.sp,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(t.addedBy.takeIf { it.isNotEmpty() }, t.durationMs?.let { fmt(it) }).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, color = Pal.TEXT_FAINT, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { drag.menu = t.id }) { Icon(Icons.Rounded.MoreVert, S.MORE, tint = Pal.TEXT_FAINT) }
        }
        DropdownMenu(expanded = menu, onDismissRequest = close, containerColor = Pal.CARD) {
            MenuItem(S.PLAY_THIS, Icons.Rounded.PlayArrow) { close(); engine.playTrack(t.id) }
            if (!current) MenuItem(S.PLAY_NEXT, Icons.AutoMirrored.Rounded.PlaylistPlay) { close(); engine.playNext(t.id) }
            if (index > 0) MenuItem(S.MOVE_UP, Icons.Rounded.KeyboardArrowUp) { close(); engine.move(t.id, index - 1) }
            if (index < size - 1) MenuItem(S.MOVE_DOWN, Icons.Rounded.KeyboardArrowDown) { close(); engine.move(t.id, index + 1) }
            MenuItem(S.SAVE_TO_PLAYLIST, Icons.AutoMirrored.Rounded.PlaylistAdd) { close(); onSave() }
            MenuItem(S.REMOVE, Icons.Rounded.Delete, Pal.BAD) { close(); engine.remove(t.id) }
        }
    }
}

// ----- members ----------------------------------------------------------------------

private fun memberDot(m: Member, playing: Boolean): Pair<Color, String?> {
    val s = m.sync ?: return Pal.TEXT_FAINT to null
    if (s.loading) return Pal.WARN to S.DOT_LOADING
    val d = s.driftMs
    return when {
        d != null && abs(d) > Sync.DRIFT_IGNORE_MS -> (if (abs(d) > 250) Pal.BAD else Pal.WARN) to S.dotDrift(d)
        d != null -> Pal.GOOD to S.DOT_SYNCED
        playing -> Pal.TEXT_FAINT to S.DOT_WAITING
        else -> Pal.TEXT_FAINT to null
    }
}

@Composable
internal fun SettingsDialog(engine: Engine, s: UiState, onClose: () -> Unit) {
    var offset by remember { mutableStateOf(s.audioOffsetMs.toFloat()) }
    var showLogin by remember { mutableStateOf(false) }
    val accent = LocalAccent.current
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Tune, null, tint = accent)
                Spacer(Modifier.width(10.dp))
                Text(S.SETTINGS, style = MaterialTheme.typography.titleLarge)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // YouTube account (Premium) card
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Pal.PANEL)
                        .border(1.dp, Pal.BORDER, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (s.ytSignedIn) Icons.Rounded.CheckCircle else Icons.Rounded.AccountCircle,
                            null,
                            tint = if (s.ytSignedIn) Pal.GOOD else accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(S.LOGIN_TITLE, color = Pal.TEXT, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(S.LOGIN_EXPLAIN, color = Pal.TEXT_DIM, fontSize = 12.5.sp)
                    if (!s.ytSignedIn) {
                        Button(
                            onClick = { showLogin = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(S.LOGIN_SIGN_IN, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        s.ytAccountName?.takeIf { it.isNotBlank() }?.let { name ->
                            Text(S.loginAs(name), color = Pal.TEXT, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }
                        when (val c = s.loginCheck) {
                            LoginCheck.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = accent)
                                Spacer(Modifier.width(8.dp))
                                Text(S.LOGIN_CHECKING, color = Pal.TEXT_DIM, fontSize = 12.5.sp)
                            }
                            is LoginCheck.Ok -> {
                                val (lbl, col) = when (c.premium) {
                                    true -> S.LOGIN_OK_PREMIUM to Pal.WARN
                                    false -> S.LOGIN_OK_STANDARD to Pal.GOOD
                                    null -> S.LOGIN_OK to Pal.GOOD
                                }
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(col.copy(alpha = 0.14f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Dot(col, 7)
                                    Spacer(Modifier.width(6.dp))
                                    Text(lbl, color = col, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            is LoginCheck.Failed -> Text(c.reason, color = Pal.BAD, fontSize = 12.5.sp)
                            LoginCheck.Unknown -> {}
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { engine.checkYouTubeLogin() },
                                enabled = s.loginCheck !is LoginCheck.Checking,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) { Text(S.LOGIN_CHECK, fontSize = 13.sp) }
                            OutlinedButton(
                                onClick = { engine.clearYouTubeLogin() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Pal.BAD),
                            ) { Text(S.LOGIN_SIGN_OUT, fontSize = 13.sp) }
                        }
                    }
                }
                HorizontalDivider(color = Pal.BORDER, modifier = Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(S.NORMALIZE, color = Pal.TEXT, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = s.normalize,
                        onCheckedChange = { engine.setNormalize(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent),
                    )
                }
                Text(S.NORMALIZE_EXPLAIN, color = Pal.TEXT_DIM, fontSize = 13.sp)
                HorizontalDivider(color = Pal.BORDER, modifier = Modifier.padding(vertical = 8.dp))
                if (s.solo) {
                    Text(
                        S.SOLO_SYNC_NOTE,
                        color = Pal.TEXT_DIM,
                        fontSize = 12.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Pal.PANEL)
                            .padding(10.dp),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(S.LOW_LATENCY_TITLE, color = Pal.TEXT, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Switch(
                        checked = s.lowLatency,
                        onCheckedChange = { engine.setLowLatency(it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = accent),
                    )
                }
                Text(S.LOW_LATENCY_EXPLAIN, color = Pal.TEXT_DIM, fontSize = 13.sp)
                HorizontalDivider(color = Pal.BORDER, modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(S.AUDIO_OFFSET_TITLE, color = Pal.TEXT, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Text(S.offset(offset.toInt()), color = Pal.TEXT, fontSize = 14.sp)
                }
                ThinSlider(
                    value = offset,
                    onValueChange = { offset = (Math.round(it / 5f) * 5).toFloat() },
                    onValueChangeFinished = { engine.setAudioOffset(offset.toInt()) },
                    valueRange = -300f..300f,
                )
                Text(S.AUDIO_OFFSET_EXPLAIN, color = Pal.TEXT_DIM, fontSize = 13.sp)
                HorizontalDivider(color = Pal.BORDER, modifier = Modifier.padding(vertical = 8.dp))
                Text("${S.APP_TITLE} ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.SemiBold, color = Pal.TEXT)
                UpdateBar(manual = true)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
        containerColor = Pal.CARD,
    )
    if (showLogin) {
        YouTubeLoginDialog(
            onSignedIn = { creds ->
                showLogin = false
                engine.setYouTubeLogin(creds)
            },
            onDismiss = { showLogin = false },
        )
    }
}

/** Embedded WebView dialog for signing in to YouTube Music and capturing session cookies. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeLoginDialog(
    onSignedIn: (YouTubeCredentials) -> Unit,
    onDismiss: () -> Unit,
) {
    var progress by remember { mutableStateOf(0) }
    var captured by remember { mutableStateOf(false) }
    val accent = LocalAccent.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Pal.BG)
                .safeDrawingPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Pal.PANEL)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, S.CLOSE, tint = Pal.TEXT)
                }
                Column(Modifier.weight(1f)) {
                    Text(S.LOGIN_DIALOG_TITLE, color = Pal.TEXT, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(S.LOGIN_DIALOG_HINT, color = Pal.TEXT_DIM, fontSize = 12.sp, maxLines = 2)
                }
            }
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    color = accent,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.setSupportZoom(true)
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            private fun tryCapture(view: WebView?, url: String?) {
                                if (captured || url == null) return
                                val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
                                val onYoutube = host.endsWith("youtube.com") && !host.startsWith("accounts.")
                                if (!onYoutube) return
                                cm.flush()
                                val c1 = cm.getCookie(YouTubeAuth.MUSIC_ORIGIN).orEmpty()
                                val c2 = cm.getCookie(YouTubeAuth.YT_ORIGIN).orEmpty()
                                val merged = listOf(c2, c1).filter { it.isNotBlank() }.joinToString("; ")
                                val creds = YouTubeAuth.extractCredentials(merged) ?: return
                                captured = true
                                view?.evaluateJavascript(
                                    "(function(){try{return window.ytcfg&&window.ytcfg.get('VISITOR_DATA')||'';}catch(e){return '';}})()",
                                ) { raw ->
                                    val visitor = raw?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
                                    onSignedIn(creds.copy(visitorData = visitor))
                                } ?: onSignedIn(creds)
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                tryCapture(view, request?.url?.toString())
                                return false
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                tryCapture(view, url)
                            }
                        }
                        loadUrl(YouTubeAuth.LOGIN_URL)
                    }
                },
            )
        }
    }
}

@Composable
private fun MembersDialog(s: UiState, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(S.membersTitle(s.members.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                s.members.forEach { m ->
                    val (color, label) = memberDot(m, s.isPlaying)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(color, 10)
                        Spacer(Modifier.width(10.dp))
                        Text(m.name, color = Pal.TEXT, fontSize = 15.sp)
                        if (m.id == s.me?.id) Text(" ${S.YOU}", color = Pal.TEXT_FAINT, fontSize = 15.sp)
                        Spacer(Modifier.weight(1f))
                        if (label != null) Text(label, color = Pal.TEXT_DIM, fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
        containerColor = Pal.CARD,
    )
}

// ----- toasts -------------------------------------------------------------------------

@Composable
private fun Toasts(engine: Engine, toasts: List<ToastMsg>, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        toasts.takeLast(3).forEach { t ->
            androidx.compose.runtime.key(t.id) {
                var visible by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    visible = true
                    delay(if (t.error) 5000 else 3500)
                    visible = false
                    delay(250)
                    engine.dismissToast(t.id)
                }
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    Surface(
                        color = Pal.CARD,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (t.error) Pal.BAD.copy(alpha = 0.6f) else Pal.BORDER, RoundedCornerShape(12.dp))
                            .clickable { engine.dismissToast(t.id) },
                    ) {
                        Text(
                            t.text,
                            color = if (t.error) Pal.BAD else Pal.TEXT,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        )
                    }
                }
            }
        }
    }
}
