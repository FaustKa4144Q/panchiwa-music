package com.panchiwa.music

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panchiwa.music.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val authCodeState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PanchiwaRoot(
                    authCode = authCodeState.value,
                    onConsumeAuthCode = { authCodeState.value = null },
                    onConnectSpotify = { startSpotifyPkce() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "panchiwa" && data.host == "callback") {
            authCodeState.value = data.getQueryParameter("code")
        }
    }

    private fun startSpotifyPkce() {
        val verifier = PanchiwaNetwork.generateVerifier()
        getSharedPreferences("panchiwa", Context.MODE_PRIVATE)
            .edit().putString("pkce_verifier", verifier).apply()
        val challenge = PanchiwaNetwork.generateChallenge(verifier)

        val uri = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter(
                "scope",
                "user-read-recently-played user-top-read user-library-read playlist-read-private playlist-modify-private user-read-playback-state user-modify-playback-state"
            )
            .build()
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

@Composable
fun PanchiwaRoot(
    authCode: String?,
    onConsumeAuthCode: () -> Unit,
    onConnectSpotify: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("panchiwa", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    val demoTracks = remember {
        listOf(
            PanchiwaTrack("1", "", "La Bebe (Remix)", "Yng Lvcas, Peso Pluma", "Top Canciones", 222000L, null, Color(0xFFD49A3A), Color(0xFF423015)),
            PanchiwaTrack("2", "", "Safaera", "Bad Bunny, Jowell & Randy", "YHLQMDLG", 295000L, null, Color(0xFF2B6CB0), Color(0xFF142A45)),
            PanchiwaTrack("3", "", "EoO", "Bad Bunny", "DeBÍ TiRAR MáS FOToS", 204000L, null, Color(0xFF2F855A), Color(0xFF122E21)),
            PanchiwaTrack("4", "", "INTOCABLE", "Tombochio, Peso Pluma", "Single", 178000L, null, Color(0xFF7B4B94), Color(0xFF2C1838))
        )
    }

    var token by remember { mutableStateOf(prefs.getString("spotify_token", null)) }
    var refreshToken by remember { mutableStateOf(prefs.getString("spotify_refresh", null)) }
    var activeTab by remember { mutableStateOf(AppTab.HOME) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf(SheetType.NONE) }

    var recentTracks by remember { mutableStateOf(demoTracks) }
    var playlists by remember { mutableStateOf<List<PanchiwaPlaylist>>(emptyList()) }
    var topTracks by remember { mutableStateOf(demoTracks) }
    var topArtists by remember { mutableStateOf<List<PanchiwaArtist>>(emptyList()) }
    var queue by remember { mutableStateOf(demoTracks.drop(1)) }
    var devices by remember { mutableStateOf<List<SpotifyDevice>>(emptyList()) }
    var selectedRange by remember { mutableStateOf(TimeRange.SHORT) }

    var currentTrack by remember { mutableStateOf(demoTracks.first()) }
    var currentBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var primaryColor by remember { mutableStateOf(Color(0xFFD49A3A)) }
    var secondaryColor by remember { mutableStateOf(Color(0xFF3A2812)) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }

    var lyricsPayload by remember { mutableStateOf(LyricsPayload(emptyList(), false, "LRCLIB")) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var eqSettings by remember { mutableStateOf(EqSettings()) }
    var statusToast by remember { mutableStateOf<String?>(null) }

    val animPrimary by animateColorAsState(primaryColor, tween(750), label = "c1")
    val animSecondary by animateColorAsState(secondaryColor, tween(750), label = "c2")

    // PKCE exchange
    LaunchedEffect(authCode) {
        if (authCode != null) {
            val verifier = prefs.getString("pkce_verifier", "") ?: ""
            val pair = PanchiwaNetwork.exchangeToken(
                BuildConfig.SPOTIFY_CLIENT_ID,
                BuildConfig.SPOTIFY_REDIRECT_URI,
                authCode,
                verifier
            )
            if (pair != null) {
                prefs.edit()
                    .putString("spotify_token", pair.first)
                    .putString("spotify_refresh", pair.second)
                    .apply()
                token = pair.first
                refreshToken = pair.second
                statusToast = "Spotify conectado"
            }
            onConsumeAuthCode()
        }
    }

    // Cargar datos reales de Spotify
    LaunchedEffect(token) {
        val t = token ?: return@LaunchedEffect
        val recent = PanchiwaNetwork.fetchRecentlyPlayed(t, 20)
        if (recent.isNotEmpty()) {
            recentTracks = recent
            currentTrack = recent.first()
        }
        val pls = PanchiwaNetwork.fetchUserPlaylists(t, 30)
        if (pls.isNotEmpty()) playlists = pls

        val snap = PanchiwaNetwork.fetchCurrentPlayback(t)
        if (snap?.track != null) {
            currentTrack = snap.track
            isPlaying = snap.isPlaying
            positionMs = snap.progressMs
        }
        val q = PanchiwaNetwork.fetchQueue(t)
        if (q.isNotEmpty()) queue = q

        devices = PanchiwaNetwork.fetchDevices(t)

        // Si falló todo por token expirado y tenemos refresh_token
        if (recent.isEmpty() && pls.isEmpty() && !refreshToken.isNullOrBlank()) {
            val refreshed = PanchiwaNetwork.refreshToken(BuildConfig.SPOTIFY_CLIENT_ID, refreshToken!!)
            if (refreshed != null) {
                prefs.edit().putString("spotify_token", refreshed).apply()
                token = refreshed
            }
        }
    }

    // Cargar Replay (Top tracks / artists)
    LaunchedEffect(token, selectedRange) {
        val t = token ?: return@LaunchedEffect
        val tt = PanchiwaNetwork.fetchTopTracks(t, selectedRange, 20)
        if (tt.isNotEmpty()) topTracks = tt
        val ta = PanchiwaNetwork.fetchTopArtists(t, selectedRange, 12)
        if (ta.isNotEmpty()) topArtists = ta
    }

    // Extraer paleta líquida real desde la portada + buscar letras en LRCLIB
    LaunchedEffect(currentTrack.id, currentTrack.imageUrl, currentTrack.title) {
        if (currentTrack.imageUrl != null) {
            val (bmp, c1, c2) = PanchiwaNetwork.loadBitmapAndPalette(currentTrack.imageUrl!!)
            currentBitmap = bmp?.asImageBitmap()
            primaryColor = c1
            secondaryColor = c2
        } else {
            currentBitmap = null
            primaryColor = currentTrack.accentColor
            secondaryColor = currentTrack.secondaryColor
        }
        lyricsLoading = true
        lyricsPayload = PanchiwaNetwork.fetchBestLyrics(
            currentTrack.title,
            currentTrack.artist,
            currentTrack.durationMs
        )
        lyricsLoading = false
    }

    // Reloj de reproducción fluido
    LaunchedEffect(isPlaying, currentTrack.id) {
        while (isPlaying) {
            delay(250L)
            positionMs = (positionMs + 250L).coerceAtMost(currentTrack.durationMs)
        }
    }

    // Auto-ocultar toast
    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(2500L)
            statusToast = null
        }
    }

    fun playTrack(track: PanchiwaTrack) {
        currentTrack = track
        positionMs = 0L
        isPlaying = true
        val t = token
        if (t != null && track.uri.isNotBlank()) {
            scope.launch { PanchiwaNetwork.playUri(t, track.uri) }
        }
    }

    fun togglePlay() {
        isPlaying = !isPlaying
        token?.let { t ->
            scope.launch { PanchiwaNetwork.playerCommand(t, "PUT", if (isPlaying) "play" else "pause") }
        }
    }

    fun nextTrack() {
        val next = queue.firstOrNull() ?: recentTracks.getOrNull(
            (recentTracks.indexOfFirst { it.id == currentTrack.id } + 1) % recentTracks.size.coerceAtLeast(1)
        )
        if (next != null) {
            if (queue.isNotEmpty()) queue = queue.drop(1)
            playTrack(next)
        }
        token?.let { t -> scope.launch { PanchiwaNetwork.playerCommand(t, "POST", "next") } }
    }

    fun prevTrack() {
        val idx = recentTracks.indexOfFirst { it.id == currentTrack.id }
        val prev = recentTracks.getOrNull((idx - 1 + recentTracks.size) % recentTracks.size.coerceAtLeast(1))
        if (prev != null) playTrack(prev)
        token?.let { t -> scope.launch { PanchiwaNetwork.playerCommand(t, "POST", "previous") } }
    }

    // Orbes líquidos animados detrás del cristal
    val infinite = rememberInfiniteTransition(label = "liquid")
    val shift by infinite.animateFloat(
        initialValue = -40f,
        targetValue = 60f,
        animationSpec = infiniteRepeatable(tween(9500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "shift"
    )

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF08080B))) {
        Box(
            modifier = Modifier
                .size(360.dp)
                .offset(x = shift.dp, y = (-40).dp)
                .blur(100.dp)
                .background(animPrimary.copy(alpha = 0.65f), CircleShape)
        )
        Box(
            modifier = Modifier
                .size(300.dp)
                .align(Alignment.BottomEnd)
                .offset(x = (-shift).dp, y = 40.dp)
                .blur(95.dp)
                .background(animSecondary.copy(alpha = 0.55f), CircleShape)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xFF08080B).copy(alpha = 0.62f), Color(0xFF08080B))
                    )
                )
        )

        Box(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            AnimatedContent(targetState = showNowPlaying, label = "rootMode") { inPlayer ->
                if (inPlayer) {
                    NowPlayingView(
                        track = currentTrack,
                        bitmap = currentBitmap,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        lyricsPreview = lyricsPayload.lines.lastOrNull { it.timeMs <= (positionMs + eqSettings.lyricsOffsetMs) }?.text,
                        onSeek = { positionMs = it },
                        onTogglePlay = { togglePlay() },
                        onNext = { nextTrack() },
                        onPrev = { prevTrack() },
                        onBack = { showNowPlaying = false },
                        onOpenSheet = { activeSheet = it }
                    )
                } else {
                    MainTabsShell(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                        isConnected = token != null,
                        token = token,
                        recentTracks = recentTracks,
                        playlists = playlists,
                        topTracks = topTracks,
                        topArtists = topArtists,
                        selectedRange = selectedRange,
                        onSelectRange = { selectedRange = it },
                        onSaveTopPlaylist = {
                            val t = token
                            if (t == null) {
                                onConnectSpotify()
                            } else {
                                scope.launch {
                                    val ok = PanchiwaNetwork.saveTracksAsPlaylist(
                                        t,
                                        "Panchiwa Replay · ${selectedRange.label}",
                                        topTracks
                                    )
                                    statusToast = if (ok) "Playlist guardada en Spotify" else "No se pudo guardar"
                                }
                            }
                        },
                        currentTrack = currentTrack,
                        currentBitmap = currentBitmap,
                        isPlaying = isPlaying,
                        onSelectTrack = { playTrack(it) },
                        onSelectPlaylist = { pl ->
                            token?.let { t ->
                                scope.launch {
                                    PanchiwaNetwork.playUri(t, pl.uri)
                                    statusToast = "Reproduciendo ${pl.name}"
                                }
                            }
                        },
                        onTogglePlay = { togglePlay() },
                        onNext = { nextTrack() },
                        onOpenPlayer = { showNowPlaying = true },
                        onConnectSpotify = onConnectSpotify
                    )
                }
            }
        }

        // Hojas modales Liquid Glass
        when (activeSheet) {
            SheetType.LYRICS -> LyricsSheet(
                track = currentTrack,
                payload = lyricsPayload,
                isLoading = lyricsLoading,
                positionMs = positionMs,
                offsetMs = eqSettings.lyricsOffsetMs,
                isPlaying = isPlaying,
                onOffsetChange = { eqSettings = eqSettings.copy(lyricsOffsetMs = it) },
                onSeek = { positionMs = it },
                onTogglePlay = { togglePlay() },
                onClose = { activeSheet = SheetType.NONE }
            )
            SheetType.QUEUE -> QueueSheet(
                currentTrack = currentTrack,
                queue = queue,
                onSelectTrack = {
                    playTrack(it)
                    activeSheet = SheetType.NONE
                },
                onRemoveFromQueue = { idx ->
                    queue = queue.toMutableList().apply { removeAt(idx) }
                },
                onClose = { activeSheet = SheetType.NONE }
            )
            SheetType.SOUND -> SoundEqSheet(
                eq = eqSettings,
                onUpdateEq = { eqSettings = it },
                onClose = { activeSheet = SheetType.NONE }
            )
            SheetType.DEVICES -> DevicesSheet(
                devices = devices,
                onSelectDevice = { d ->
                    token?.let { t ->
                        scope.launch {
                            PanchiwaNetwork.transferDevice(t, d.id)
                            statusToast = "Audio enviado a ${d.name}"
                        }
                    }
                    activeSheet = SheetType.NONE
                },
                onRefresh = {
                    token?.let { t -> scope.launch { devices = PanchiwaNetwork.fetchDevices(t) } }
                },
                onClose = { activeSheet = SheetType.NONE }
            )
            SheetType.TRACK_MENU -> TrackMenuSheet(
                track = currentTrack,
                onPlayNext = { queue = listOf(currentTrack) + queue; statusToast = "Añadida como siguiente" },
                onAddToQueue = { queue = queue + currentTrack; statusToast = "Añadida a la cola" },
                onOpenSound = { activeSheet = SheetType.SOUND },
                onOpenLyrics = { activeSheet = SheetType.LYRICS },
                onClose = { activeSheet = SheetType.NONE }
            )
            SheetType.NONE -> {}
        }

        // Toast flotante
        statusToast?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 54.dp)
                    .panchiwaGlass(CircleShape)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(msg, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun MainTabsShell(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit,
    isConnected: Boolean,
    token: String?,
    recentTracks: List<PanchiwaTrack>,
    playlists: List<PanchiwaPlaylist>,
    topTracks: List<PanchiwaTrack>,
    topArtists: List<PanchiwaArtist>,
    selectedRange: TimeRange,
    onSelectRange: (TimeRange) -> Unit,
    onSaveTopPlaylist: () -> Unit,
    currentTrack: PanchiwaTrack,
    currentBitmap: ImageBitmap?,
    isPlaying: Boolean,
    onSelectTrack: (PanchiwaTrack) -> Unit,
    onSelectPlaylist: (PanchiwaPlaylist) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenPlayer: () -> Unit,
    onConnectSpotify: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (activeTab) {
            AppTab.HOME -> HomeTab(
                isConnected = isConnected,
                recentTracks = recentTracks,
                playlists = playlists,
                currentTrack = currentTrack,
                onSelectTrack = onSelectTrack,
                onSelectPlaylist = onSelectPlaylist,
                onConnectSpotify = onConnectSpotify
            )
            AppTab.REPLAY -> ReplayTab(
                topTracks = topTracks,
                topArtists = topArtists,
                selectedRange = selectedRange,
                onSelectRange = onSelectRange,
                onSelectTrack = onSelectTrack,
                onSaveTopPlaylist = onSaveTopPlaylist
            )
            AppTab.LIBRARY -> LibraryTab(
                playlists = playlists,
                topArtistName = topArtists.firstOrNull()?.name ?: "Tu música",
                onSelectPlaylist = onSelectPlaylist,
                onConnectSpotify = onConnectSpotify,
                isConnected = isConnected
            )
            AppTab.SEARCH -> SearchTab(
                token = token,
                onSelectTrack = onSelectTrack
            )
        }

        // Mini-reproductor flotante + Barra Liquid Glass con Buscar separado
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .panchiwaGlass(RoundedCornerShape(26.dp))
                    .clickable { onOpenPlayer() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackThumb(currentBitmap, currentTrack.accentColor, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(currentTrack.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(currentTrack.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onTogglePlay) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White)
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Default.FastForward, null, tint = Color.White)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .panchiwaGlass(CircleShape)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NavTabItem(Icons.Default.Home, "Inicio", activeTab == AppTab.HOME) { onSelectTab(AppTab.HOME) }
                    NavTabItem(Icons.Default.AutoAwesome, "Replay", activeTab == AppTab.REPLAY) { onSelectTab(AppTab.REPLAY) }
                    NavTabItem(Icons.Default.LibraryMusic, "Biblioteca", activeTab == AppTab.LIBRARY) { onSelectTab(AppTab.LIBRARY) }
                }

                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .then(
                            if (activeTab == AppTab.SEARCH) Modifier.clip(CircleShape).background(Color(0xFF7B61FF))
                            else Modifier.panchiwaGlass(CircleShape)
                        )
                        .clickable { onSelectTab(AppTab.SEARCH) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Search, null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun NavTabItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onClick() }) {
        Icon(icon, null, tint = if (active) Color.White else Color.White.copy(alpha = 0.55f))
        Text(label, color = if (active) Color.White else Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
    }
}

@Composable
private fun TrackThumb(bitmap: ImageBitmap?, color: Color, modifier: Modifier) {
    Box(
        modifier = modifier.background(Brush.linearGradient(listOf(color, Color(0xFF1A1A1E)))),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Default.MusicNote, null, tint = Color.White.copy(alpha = 0.85f))
        }
    }
}

// ---------- TAB 1: INICIO (2x4 SPOTIFY + RECIENTES VOXTRONA) ----------
@Composable
private fun HomeTab(
    isConnected: Boolean,
    recentTracks: List<PanchiwaTrack>,
    playlists: List<PanchiwaPlaylist>,
    currentTrack: PanchiwaTrack,
    onSelectTrack: (PanchiwaTrack) -> Unit,
    onSelectPlaylist: (PanchiwaPlaylist) -> Unit,
    onConnectSpotify: () -> Unit
) {
    val moods = listOf("Todo", "Relax", "Para dormir", "Fiesta")
    var selectedMood by remember { mutableStateOf("Todo") }

        LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 175.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
