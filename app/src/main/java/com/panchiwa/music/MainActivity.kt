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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panchiwa.music.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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

private suspend fun seekSpotify(token: String, positionMs: Long) {
    withContext(Dispatchers.IO) {
        try {
            val url = URL("https://api.spotify.com/v1/me/player/seek?position_ms=${positionMs.coerceAtLeast(0L)}")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "PUT"
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Content-Length", "0")
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.responseCode
            conn.disconnect()
        } catch (_: Exception) { }
    }
}

private data class SearchResponse(
    val tracks: List<PanchiwaTrack>,
    val error: String? = null
)

private suspend fun searchTracksDirect(token: String, query: String): SearchResponse {
    return withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://api.spotify.com/v1/search?q=$encoded&type=track&limit=15")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.connectTimeout = 7000
            conn.readTimeout = 7000

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = try {
                    conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Exception) { "" }
                conn.disconnect()
                val hint = when (code) {
                    401 -> "Sesión expirada (401). Reconecta Spotify."
                    403 -> "Spotify bloqueó la búsqueda (403)."
                    429 -> "Demasiadas búsquedas seguidas (429). Espera unos segundos."
                    else -> "Error HTTP $code ${errBody.take(60)}"
                }
                return@withContext SearchResponse(emptyList(), hint)
            }

            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val items = JSONObject(body).optJSONObject("tracks")?.optJSONArray("items")
                ?: return@withContext SearchResponse(emptyList(), null)

            val list = mutableListOf<PanchiwaTrack>()
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val uri = obj.optString("uri")
                val title = obj.optString("name")
                val duration = obj.optLong("duration_ms", 0L)

                val artistsArr = obj.optJSONArray("artists")
                val artistNames = buildList {
                    if (artistsArr != null) {
                        for (j in 0 until artistsArr.length()) {
                            val name = artistsArr.optJSONObject(j)?.optString("name")
                            if (!name.isNullOrBlank()) add(name)
                        }
                    }
                }.joinToString(", ").ifBlank { "Desconocido" }

                val albumObj = obj.optJSONObject("album")
                val albumName = albumObj?.optString("name").orEmpty().ifBlank { "Single" }
                val imagesArr = albumObj?.optJSONArray("images")
                val imgUrl = if (imagesArr != null && imagesArr.length() > 0) {
                    imagesArr.optJSONObject(0)?.optString("url")
                } else null

                list.add(
                    PanchiwaTrack(
                        id = id,
                        uri = uri,
                        title = title,
                        artist = artistNames,
                        album = albumName,
                        durationMs = duration,
                        imageUrl = imgUrl,
                        accentColor = Color(0xFF7B61FF),
                        secondaryColor = Color(0xFF2C1838)
                    )
                )
            }
            SearchResponse(list, null)
        } catch (e: Exception) {
            SearchResponse(emptyList(), "Error de red: ${e.message ?: "desconocido"}")
        }
    }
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
    var onboardingDone by remember { mutableStateOf(prefs.getBoolean("onboarding_done", false)) }
    var dynamicColors by remember { mutableStateOf(prefs.getBoolean("dynamic_colors", true)) }
    var automixEnabled by remember { mutableStateOf(prefs.getBoolean("automix_enabled", true)) }

    var activeTab by remember { mutableStateOf(AppTab.HOME) }
    var showNowPlaying by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf(SheetType.NONE) }

    var recentTracks by remember { mutableStateOf(demoTracks) }
    var playlists by remember { mutableStateOf<List<PanchiwaPlaylist>>(emptyList()) }
    var topTracks by remember { mutableStateOf(demoTracks) }
    var topArtists by remember { mutableStateOf<List<PanchiwaArtist>>(emptyList()) }
    var queue by remember { mutableStateOf<List<PanchiwaTrack>>(emptyList()) }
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

    val targetPrimary = if (dynamicColors) primaryColor else Color(0xFF7B61FF)
    val targetSecondary = if (dynamicColors) secondaryColor else Color(0xFF1F1638)
    val animPrimary by animateColorAsState(targetPrimary, tween(750), label = "c1")
    val animSecondary by animateColorAsState(targetSecondary, tween(750), label = "c2")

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
                    .putBoolean("onboarding_done", true)
                    .apply()
                token = pair.first
                refreshToken = pair.second
                onboardingDone = true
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
            queue = recent.drop(1)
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
            if (!onboardingDone) {
                OnboardingFlow(
                    dynamicColors = dynamicColors,
                    automixEnabled = automixEnabled,
                    onToggleDynamic = {
                        dynamicColors = it
                        prefs.edit().putBoolean("dynamic_colors", it).apply()
                    },
                    onToggleAutomix = {
                        automixEnabled = it
                        prefs.edit().putBoolean("automix_enabled", it).apply()
                    },
                    onConnectSpotify = { onConnectSpotify() },
                    onFinish = {
                        prefs.edit().putBoolean("onboarding_done", true).apply()
                        onboardingDone = true
                    }
                )
            } else {
                AnimatedContent(targetState = showNowPlaying, label = "rootMode") { inPlayer ->
                    if (inPlayer) {
                        NowPlayingView(
                            track = currentTrack,
                            bitmap = currentBitmap,
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            lyricsPreview = lyricsPayload.lines.lastOrNull { it.timeMs <= (positionMs + eqSettings.lyricsOffsetMs) }?.text,
                            onSeek = { positionMs = it },
                            onSeekFinished = { ms ->
                                token?.let { t -> scope.launch { seekSpotify(t, ms) } }
                            },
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
                onSeek = { ms ->
                    positionMs = ms
                    token?.let { t -> scope.launch { seekSpotify(t, ms) } }
                },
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

        // Toast flotante (abajo sobre el mini-reproductor)
        statusToast?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 190.dp)
                    .background(Color(0xFF14141A).copy(alpha = 0.94f), CircleShape)
                    .panchiwaGlass(CircleShape)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Text(msg, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------- ONBOARDING ESTILO VOXTRONA ----------
@Composable
private fun OnboardingFlow(
    dynamicColors: Boolean,
    automixEnabled: Boolean,
    onToggleDynamic: (Boolean) -> Unit,
    onToggleAutomix: (Boolean) -> Unit,
    onConnectSpotify: () -> Unit,
    onFinish: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Indicador de pasos
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { idx ->
                Box(
                    modifier = Modifier
                        .height(5.dp)
                        .width(if (idx == step) 28.dp else 10.dp)
                        .clip(CircleShape)
                        .background(if (idx == step) Color.White else Color.White.copy(alpha = 0.25f))
                )
            }
        }

        AnimatedContent(targetState = step, label = "onboardingStep", modifier = Modifier.weight(1f)) { currentStep ->
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (currentStep) {
                    0 -> {
                        Box(
                            modifier = Modifier
                                .size(110.dp)
                                .clip(RoundedCornerShape(32.dp))
                                .background(
                                    Brush.linearGradient(listOf(Color(0xFF7B61FF), Color(0xFFD49A3A)))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(54.dp))
                        }
                        Spacer(Modifier.height(28.dp))
                        Text(
                            "Te damos la bienvenida\na Panchiwa",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            lineHeight = 36.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Tu música con cristal líquido, colores dinámicos y letras sincronizadas.",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    1 -> {
                        Text(
                            "Hazla tuya",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Personaliza cómo se ve y se siente el reproductor.",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(28.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                            OnboardingSwitchRow(
                                title = "Colores dinámicos",
                                subtitle = "El fondo cambia según la portada",
                                checked = dynamicColors,
                                onCheckedChange = onToggleDynamic
                            )
                            OnboardingSwitchRow(
                                title = "Automix",
                                subtitle = "Transiciones suaves entre canciones",
                                checked = automixEnabled,
                                onCheckedChange = onToggleAutomix
                            )
                        }
                    }
                    else -> {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1DB954).copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.LibraryMusic, null, tint = Color(0xFF1DB954), modifier = Modifier.size(44.dp))
                        }
                        Spacer(Modifier.height(24.dp))
                        Text(
                            "Trae tu biblioteca",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Conecta tu cuenta de Spotify para ver tus playlists, Replay y controlar tu música.",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (step < 2) {
                Button(
                    onClick = { step++ },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text(if (step == 0) "Empezar" else "Continuar", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Button(
                    onClick = { onConnectSpotify() },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text("Conectar Spotify", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onFinish) {
                    Text("Ahora no", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun OnboardingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .panchiwaGlass(RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF7B61FF)
            )
        )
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

        // Degradado oscuro inferior para evitar que las listas se trasluzcan
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(210.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color(0xFF08080B).copy(alpha = 0.82f),
                            Color(0xFF08080B).copy(alpha = 0.96f)
                        )
                    )
                )
        )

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
                    .background(Color(0xFF111116).copy(alpha = 0.88f), RoundedCornerShape(26.dp))
                    .panchiwaGlass(RoundedCornerShape(26.dp))
                    .clickable { onOpenPlayer() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackThumb(currentBitmap, currentTrack.accentColor, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(currentTrack.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(currentTrack.artist, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        .background(Color(0xFF111116).copy(alpha = 0.90f), CircleShape)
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
                            else Modifier.background(Color(0xFF111116).copy(alpha = 0.90f), CircleShape).panchiwaGlass(CircleShape)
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

private val thumbCache = mutableMapOf<String, ImageBitmap>()

@Composable
private fun NetworkTrackThumb(imageUrl: String?, color: Color, modifier: Modifier) {
    var bmp by remember(imageUrl) { mutableStateOf(imageUrl?.let { thumbCache[it] }) }

    LaunchedEffect(imageUrl) {
        if (imageUrl != null && bmp == null) {
            val (loaded, _, _) = PanchiwaNetwork.loadBitmapAndPalette(imageUrl)
            if (loaded != null) {
                val img = loaded.asImageBitmap()
                thumbCache[imageUrl] = img
                bmp = img
            }
        }
    }

    TrackThumb(bitmap = bmp, color = color, modifier = modifier)
}

// ---------- TAB 1: INICIO ----------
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
        contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 175.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Inicio",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                if (!isConnected) {
                    Box(
                        modifier = Modifier
                            .panchiwaGlass(CircleShape)
                            .clickable { onConnectSpotify() }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            "Conectar Spotify",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(moods) { mood ->
                    val selected = mood == selectedMood
                    Box(
                        modifier = Modifier
                            .then(
                                if (selected) Modifier.clip(CircleShape).background(Color.White)
                                else Modifier.panchiwaGlass(CircleShape)
                            )
                            .clickable { selectedMood = mood }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            mood,
                            color = if (selected) Color.Black else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        if (playlists.isNotEmpty()) {
            item {
                Text(
                    "Tus Playlists",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            items(playlists.take(4)) { pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panchiwaGlass(RoundedCornerShape(16.dp))
                        .clickable { onSelectPlaylist(pl) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF7B61FF).copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.QueueMusic, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        pl.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = 0.7f))
                }
            }
        }

        item {
            Text(
                "Escuchado recientemente",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        items(recentTracks) { track ->
            val isCurrent = track.id == currentTrack.id
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .panchiwaGlass(RoundedCornerShape(18.dp))
                    .clickable { onSelectTrack(track) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NetworkTrackThumb(
                    imageUrl = track.imageUrl,
                    color = track.accentColor,
                    modifier = Modifier.size(50.dp).clip(RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = if (isCurrent) Color(0xFFB5A4FF) else Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${track.artist} · ${track.album}",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    formatMs(track.durationMs),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp
                )
            }
        }
    }
}

// ---------- TAB 2: REPLAY ----------
@Composable
private fun ReplayTab(
    topTracks: List<PanchiwaTrack>,
    topArtists: List<PanchiwaArtist>,
    selectedRange: TimeRange,
    onSelectRange: (TimeRange) -> Unit,
    onSelectTrack: (PanchiwaTrack) -> Unit,
    onSaveTopPlaylist: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 175.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Replay",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .panchiwaGlass(CircleShape)
                        .clickable { onSaveTopPlaylist() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        "Guardar Playlist",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TimeRange.values().toList()) { range ->
                    val active = range == selectedRange
                    Box(
                        modifier = Modifier
                            .then(
                                if (active) Modifier.clip(CircleShape).background(Color(0xFF7B61FF))
                                else Modifier.panchiwaGlass(CircleShape)
                            )
                            .clickable { onSelectRange(range) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            range.label,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        if (topArtists.isNotEmpty()) {
            item {
                Text(
                    "Top Artistas",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(topArtists) { artist ->
                        Box(
                            modifier = Modifier
                                .panchiwaGlass(RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                artist.name,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Top Canciones",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }

        itemsIndexed(topTracks) { index, track ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .panchiwaGlass(RoundedCornerShape(16.dp))
                    .clickable { onSelectTrack(track) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${index + 1}",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(28.dp)
                )
                NetworkTrackThumb(
                    imageUrl = track.imageUrl,
                    color = track.accentColor,
                    modifier = Modifier.size(46.dp).clip(RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        track.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        track.artist,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ---------- TAB 3: BIBLIOTECA ----------
@Composable
private fun LibraryTab(
    playlists: List<PanchiwaPlaylist>,
    topArtistName: String,
    onSelectPlaylist: (PanchiwaPlaylist) -> Unit,
    onConnectSpotify: () -> Unit,
    isConnected: Boolean
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 175.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                "Biblioteca",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .panchiwaGlass(RoundedCornerShape(20.dp))
                    .padding(16.dp)
            ) {
                Text(
                    "Artista destacado",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    topArtistName,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (!isConnected) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panchiwaGlass(RoundedCornerShape(18.dp))
                        .clickable { onConnectSpotify() }
                        .padding(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Conecta tu cuenta de Spotify para ver tus playlists",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else if (playlists.isEmpty()) {
            item {
                Text(
                    "Aún no tienes playlists cargadas.",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 14.sp
                )
            }
        } else {
            items(playlists) { pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panchiwaGlass(RoundedCornerShape(16.dp))
                        .clickable { onSelectPlaylist(pl) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.LibraryMusic, null, tint = Color.White.copy(alpha = 0.85f))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        pl.name,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = 0.65f))
                }
            }
        }
    }
}

// ---------- TAB 4: BUSCAR (CON TARJETAS DE ÁNIMO + BÚSQUEDA DIRECTA) ----------
@Composable
private fun SearchTab(
    token: String?,
    onSelectTrack: (PanchiwaTrack) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<PanchiwaTrack>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isSearching by remember { mutableStateOf(false) }

    LaunchedEffect(query, token) {
        val t = token ?: return@LaunchedEffect
        val q = query.trim()
        if (q.length < 2) {
            results = emptyList()
            errorMsg = null
            isSearching = false
            return@LaunchedEffect
        }
        isSearching = true
        errorMsg = null
        delay(450L)
        val res = searchTracksDirect(t, q)
        results = res.tracks
        errorMsg = res.error
        isSearching = false
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp, 16.dp, 18.dp, 175.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Buscar",
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Buscar canción o artista...", color = Color.White.copy(alpha = 0.5f)) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.White.copy(alpha = 0.7f)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, null, tint = Color.White.copy(alpha = 0.7f))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = Color(0xFF7B61FF),
                    unfocusedBorderColor = Color.White.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (token == null) {
            item {
                Text(
                    "Conecta Spotify para buscar en el catálogo completo.",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp
                )
            }
        } else if (isSearching) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF7B61FF), modifier = Modifier.size(28.dp))
                }
            }
        } else if (errorMsg != null) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panchiwaGlass(RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Text(
                        errorMsg!!,
                        color = Color(0xFFFFB4A2),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        } else if (query.trim().length >= 2 && results.isEmpty()) {
            item {
                Text(
                    "No encontré resultados para \"${query.trim()}\".",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp
                )
            }
        } else if (results.isEmpty()) {
            val moodCards = listOf(
                "Calma" to Pair(Color(0xFF1E3A5F), Color(0xFF3A7CA5)),
                "Concentración" to Pair(Color(0xFF2D1E4E), Color(0xFF6B4E9B)),
                "Ejercicio" to Pair(Color(0xFF6B1D1D), Color(0xFFC0392B)),
                "Energía" to Pair(Color(0xFF7D4E00), Color(0xFFD68910)),
                "Fiesta" to Pair(Color(0xFF4A1942), Color(0xFF9B59B6)),
                "Triste" to Pair(Color(0xFF1B2631), Color(0xFF4A607A))
            )
            item {
                Text(
                    "Explorar por ánimo",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            items(moodCards.chunked(2)) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    pair.forEach { (mood, colors) ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(92.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Brush.linearGradient(listOf(colors.first, colors.second)))
                                .clickable { query = mood }
                                .padding(14.dp),
                            contentAlignment = Alignment.BottomStart
                        ) {
                            Text(
                                mood,
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        } else {
            items(results) { track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .panchiwaGlass(RoundedCornerShape(16.dp))
                        .clickable { onSelectTrack(track) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NetworkTrackThumb(
                        imageUrl = track.imageUrl,
                        color = track.accentColor,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            track.title,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            track.artist,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        formatMs(track.durationMs),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

// ---------- REPRODUCTOR COMPLETO ----------
@Composable
private fun NowPlayingView(
    track: PanchiwaTrack,
    bitmap: ImageBitmap?,
    isPlaying: Boolean,
    positionMs: Long,
    lyricsPreview: String?,
    onSeek: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onBack: () -> Unit,
    onOpenSheet: (SheetType) -> Unit
) {
    val maxMs = track.durationMs.coerceAtLeast(1L)
    var isDragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    val sliderValue = if (isDragging) dragPosition else (positionMs.toFloat() / maxMs.toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Text(
                track.album,
                color = Color.White.copy(alpha = 0.8f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
            )
            IconButton(onClick = { onOpenSheet(SheetType.TRACK_MENU) }) {
                Icon(Icons.Default.MoreHoriz, null, tint = Color.White)
            }
        }

        TrackThumb(
            bitmap = bitmap,
            color = track.accentColor,
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(28.dp))
        )

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                track.title,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                track.artist,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!lyricsPreview.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    lyricsPreview,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenSheet(SheetType.LYRICS) }
                )
            }

            Spacer(Modifier.height(14.dp))

            Slider(
                value = sliderValue,
                onValueChange = {
                    isDragging = true
                    dragPosition = it
                    onSeek((it * maxMs).toLong())
                },
                onValueChangeFinished = {
                    val targetMs = (dragPosition * maxMs).toLong()
                    isDragging = false
                    onSeek(targetMs)
                    onSeekFinished(targetMs)
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatMs(positionMs), color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
                Text(formatMs(track.durationMs), color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrev) {
                    Icon(Icons.Default.SkipPrevious, null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { onTogglePlay() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        null,
                        tint = Color.Black,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(onClick = onNext) {
                    Icon(Icons.Default.SkipNext, null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .panchiwaGlass(CircleShape)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Lyrics,
                    null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.clickable { onOpenSheet(SheetType.LYRICS) }
                )
                Icon(
                    Icons.Default.Equalizer,
                    null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.clickable { onOpenSheet(SheetType.SOUND) }
                )
                Icon(
                    Icons.Default.Devices,
                    null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.clickable { onOpenSheet(SheetType.DEVICES) }
                )
                Icon(
                    Icons.Default.QueueMusic,
                    null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.clickable { onOpenSheet(SheetType.QUEUE) }
                )
            }
        }
    }
}
