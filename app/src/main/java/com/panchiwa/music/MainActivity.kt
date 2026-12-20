package com.panchiwa.music

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

// ---------- MODELOS ----------
data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val imageUrl: String?,
    val accentColor: Color
)

data class LyricLine(
    val timeMs: Long,
    val text: String
)

enum class ScreenMode { HOME, NOW_PLAYING, LYRICS }

// ---------- CLIENTE RED ----------
private val httpClient = OkHttpClient()

private fun generateCodeVerifier(): String {
    val bytes = ByteArray(64)
    SecureRandom().nextBytes(bytes)
    return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}

private fun generateCodeChallenge(verifier: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
    return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}

private suspend fun exchangeCodeForToken(code: String, verifier: String): String? =
    withContext(Dispatchers.IO) {
        try {
            val form = FormBody.Builder()
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
                .add("code_verifier", verifier)
                .build()
            val req = Request.Builder()
                .url("https://accounts.spotify.com/api/token")
                .post(form)
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val json = JSONObject(res.body?.string() ?: "{}")
                json.optString("access_token").takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

private suspend fun fetchSpotifyRecent(token: String): List<TrackItem> =
    withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.spotify.com/v1/me/player/recently-played?limit=15")
                .addHeader("Authorization", "Bearer $token")
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val items = JSONObject(res.body?.string() ?: "{}").optJSONArray("items") ?: return@withContext emptyList()
                val palette = listOf(Color(0xFFB38B3A), Color(0xFF2E5C9A), Color(0xFF3A7D44), Color(0xFF7B4B94), Color(0xFFA84A4A))
                val out = mutableListOf<TrackItem>()
                for (i in 0 until items.length()) {
                    val t = items.getJSONObject(i).optJSONObject("track") ?: continue
                    val artistsArr = t.optJSONArray("artists")
                    val artistNames = buildString {
                        if (artistsArr != null) {
                            for (j in 0 until artistsArr.length()) {
                                if (j > 0) append(", ")
                                append(artistsArr.getJSONObject(j).optString("name"))
                            }
                        }
                    }
                    val albumObj = t.optJSONObject("album")
                    val imgs = albumObj?.optJSONArray("images")
                    val imgUrl = if (imgs != null && imgs.length() > 0) imgs.getJSONObject(0).optString("url") else null
                    out.add(
                        TrackItem(
                            id = t.optString("id"),
                            title = t.optString("name"),
                            artist = artistNames,
                            album = albumObj?.optString("name") ?: "Spotify",
                            durationMs = t.optLong("duration_ms", 200000L),
                            imageUrl = imgUrl,
                            accentColor = palette[i % palette.size]
                        )
                    )
                }
                out
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

private suspend fun spotifyPlayerAction(token: String, method: String, path: String) =
    withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder()
                .url("https://api.spotify.com/v1/me/player/$path")
                .addHeader("Authorization", "Bearer $token")
            val emptyBody = "".toRequestBody("application/json".toMediaType())
            when (method) {
                "POST" -> builder.post(emptyBody)
                "PUT" -> builder.put(emptyBody)
            }
            httpClient.newCall(builder.build()).execute().close()
        } catch (_: Exception) {
        }
    }

private suspend fun fetchLrclibLyrics(title: String, artist: String): List<LyricLine> =
    withContext(Dispatchers.IO) {
        try {
            val cleanArtist = artist.substringBefore(",").trim()
            val qTitle = URLEncoder.encode(title, "UTF-8")
            val qArtist = URLEncoder.encode(cleanArtist, "UTF-8")
            val req = Request.Builder()
                .url("https://lrclib.net/api/get?track_name=$qTitle&artist_name=$qArtist")
                .addHeader("User-Agent", "PanchiwaMusic/1.0")
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext emptyList()
                val json = JSONObject(res.body?.string() ?: "{}")
                val synced = json.optString("syncedLyrics")
                if (synced.isNotBlank()) return@withContext parseLrc(synced)
                val plain = json.optString("plainLyrics")
                if (plain.isNotBlank()) {
                    return@withContext plain.lines().filter { it.isNotBlank() }.mapIndexed { idx, line ->
                        LyricLine(idx * 4000L, line.trim())
                    }
                }
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

private fun parseLrc(lrc: String): List<LyricLine> {
    val regex = Regex("""\[(\d{2}):(\d{2})\.(\d{2,3})](.*)""")
    return lrc.lines().mapNotNull { line ->
        val m = regex.find(line) ?: return@mapNotNull null
        val min = m.groupValues[1].toLongOrNull() ?: 0L
        val sec = m.groupValues[2].toLongOrNull() ?: 0L
        val fracStr = m.groupValues[3]
        val ms = if (fracStr.length == 2) (fracStr.toLongOrNull() ?: 0L) * 10 else fracStr.toLongOrNull() ?: 0L
        val text = m.groupValues[4].trim()
        if (text.isBlank()) null else LyricLine(min * 60000L + sec * 1000L + ms, text)
    }
}

private suspend fun loadNetworkBitmap(url: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val bytes = res.body?.bytes() ?: return@withContext null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
        } catch (_: Exception) {
            null
        }
    }

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

// ---------- MODIFICADOR LIQUID GLASS ----------
private fun Modifier.liquidGlass(shape: Shape): Modifier = this
    .clip(shape)
    .background(
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.22f),
                Color.White.copy(alpha = 0.08f)
            )
        )
    )
    .border(
        width = 1.dp,
        brush = Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.48f),
                Color.White.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.04f)
            )
        ),
        shape = shape
    )

// ---------- ACTIVITY ----------
class MainActivity : ComponentActivity() {
    private val authCodeState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PanchiwaApp(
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
        val verifier = generateCodeVerifier()
        getSharedPreferences("panchiwa", Context.MODE_PRIVATE)
            .edit().putString("pkce_verifier", verifier).apply()
        val challenge = generateCodeChallenge(verifier)

        val uri = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter(
                "scope",
                "user-read-recently-played user-library-read playlist-read-private user-read-playback-state user-modify-playback-state"
            )
            .build()
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
}

// ---------- UI PRINCIPAL ----------
@Composable
fun PanchiwaApp(
    authCode: String?,
    onConsumeAuthCode: () -> Unit,
    onConnectSpotify: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("panchiwa", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    val demoTracks = remember {
        listOf(
            TrackItem("1", "La Bebe (Remix)", "Yng Lvcas, Peso Pluma", "Top Canciones", 222000L, null, Color(0xFFD49A3A)),
            TrackItem("2", "Safaera", "Bad Bunny, Jowell & Randy", "YHLQMDLG", 295000L, null, Color(0xFF2B6CB0)),
            TrackItem("3", "EoO", "Bad Bunny", "DeBÍ TiRAR MáS FOToS", 204000L, null, Color(0xFF2F855A)),
            TrackItem("4", "INTOCABLE", "Tombochio, Peso Pluma", "Single", 178000L, null, Color(0xFF7B4B94))
        )
    }

    var token by remember { mutableStateOf(prefs.getString("spotify_token", null)) }
    var tracks by remember { mutableStateOf(demoTracks) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var screen by remember { mutableStateOf(ScreenMode.HOME) }
    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var lyrics by remember { mutableStateOf<List<LyricLine>>(emptyList()) }
    var lyricsLoading by remember { mutableStateOf(false) }

    val currentTrack = tracks.getOrElse(currentIndex) { demoTracks.first() }
    val animatedAccent by animateColorAsState(
        targetValue = currentTrack.accentColor,
        animationSpec = tween(700),
        label = "accent"
    )

    // Intercambio PKCE cuando regresa el navegador
    LaunchedEffect(authCode) {
        if (authCode != null) {
            val verifier = prefs.getString("pkce_verifier", "") ?: ""
            val newToken = exchangeCodeForToken(authCode, verifier)
            if (newToken != null) {
                prefs.edit().putString("spotify_token", newToken).apply()
                token = newToken
            }
            onConsumeAuthCode()
        }
    }

    // Cargar recientes reales de Spotify
    LaunchedEffect(token) {
        val t = token ?: return@LaunchedEffect
        val recent = fetchSpotifyRecent(t)
        if (recent.isNotEmpty()) {
            tracks = recent
            currentIndex = 0
        }
    }

    // Cargar letras reales desde LRCLIB cada que cambia la canción
    LaunchedEffect(currentTrack.title, currentTrack.artist) {
        lyricsLoading = true
        positionMs = 0L
        lyrics = fetchLrclibLyrics(currentTrack.title, currentTrack.artist)
        lyricsLoading = false
    }

    // Reloj de progreso fluido para sincronizar letras
    LaunchedEffect(isPlaying, currentTrack.id) {
        while (isPlaying) {
            delay(250L)
            positionMs = (positionMs + 250L).coerceAtMost(currentTrack.durationMs)
        }
    }

    // Animación de orbes difuminados para efecto Liquid Glass
    val infinite = rememberInfiniteTransition(label = "orbs")
    val orbShift by infinite.animateFloat(
        initialValue = -40f,
        targetValue = 60f,
        animationSpec = infiniteRepeatable(tween(9000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "orbShift"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
    ) {
        // Fondo líquido animado
        Box(
            modifier = Modifier
                .size(340.dp)
                .offset(x = orbShift.dp, y = (-30).dp)
                .blur(95.dp)
                .background(animatedAccent.copy(alpha = 0.65f), CircleShape)
        )
        Box(
            modifier = Modifier
                .size(280.dp)
                .align(Alignment.BottomEnd)
                .offset(x = (-orbShift).dp, y = 40.dp)
                .blur(90.dp)
                .background(animatedAccent.copy(alpha = 0.35f), CircleShape)
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xFF0A0A0D).copy(alpha = 0.65f), Color(0xFF0A0A0D))
                    )
                )
        )

        Box(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
            AnimatedContent(targetState = screen, label = "screen") { mode ->
                when (mode) {
                    ScreenMode.HOME -> HomeScreen(
                        tracks = tracks,
                        currentTrack = currentTrack,
                        isPlaying = isPlaying,
                        isConnected = token != null,
                        onSelectTrack = { idx ->
                            currentIndex = idx
                            isPlaying = true
                        },
                        onTogglePlay = {
                            isPlaying = !isPlaying
                            token?.let { t ->
                                scope.launch {
                                    spotifyPlayerAction(t, "PUT", if (isPlaying) "play" else "pause")
                                }
                            }
                        },
                        onNext = {
                            currentIndex = (currentIndex + 1) % tracks.size
                            token?.let { t -> scope.launch { spotifyPlayerAction(t, "POST", "next") } }
                        },
                        onOpenPlayer = { screen = ScreenMode.NOW_PLAYING },
                        onConnectSpotify = onConnectSpotify
                    )

                    ScreenMode.NOW_PLAYING -> NowPlayingScreen(
                        track = currentTrack,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        onSeek = { positionMs = it },
                        onTogglePlay = {
                            isPlaying = !isPlaying
                            token?.let { t ->
                                scope.launch { spotifyPlayerAction(t, "PUT", if (isPlaying) "play" else "pause") }
                            }
                        },
                        onNext = {
                            currentIndex = (currentIndex + 1) % tracks.size
                            token?.let { t -> scope.launch { spotifyPlayerAction(t, "POST", "next") } }
                        },
                        onPrev = {
                            currentIndex = (currentIndex - 1 + tracks.size) % tracks.size
                            token?.let { t -> scope.launch { spotifyPlayerAction(t, "POST", "previous") } }
                        },
                        onBack = { screen = ScreenMode.HOME },
                        onOpenLyrics = { screen = ScreenMode.LYRICS }
                    )

                    ScreenMode.LYRICS -> LyricsScreen(
                        track = currentTrack,
                        lyrics = lyrics,
                        isLoading = lyricsLoading,
                        positionMs = positionMs,
                        isPlaying = isPlaying,
                        onSeek = { positionMs = it },
                        onTogglePlay = { isPlaying = !isPlaying },
                        onClose = { screen = ScreenMode.NOW_PLAYING }
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverArtwork(track: TrackItem, modifier: Modifier, iconSize: Int = 24) {
    var bitmap by remember(track.imageUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(track.imageUrl) {
        bitmap = track.imageUrl?.let { loadNetworkBitmap(it) }
    }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(listOf(track.accentColor, Color(0xFF18181C)))
        ),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap!!,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(iconSize.dp)
            )
        }
    }
}

@Composable
private fun HomeScreen(
    tracks: List<TrackItem>,
    currentTrack: TrackItem,
    isPlaying: Boolean,
    isConnected: Boolean,
    onSelectTrack: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onOpenPlayer: () -> Unit,
    onConnectSpotify: () -> Unit
) {
    var selectedMood by remember { mutableStateOf("Todo") }
    val moods = listOf("Todo", "Relax", "Para dormir", "Fiesta")

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 175.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Escuchar ahora", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Box(
                        modifier = Modifier
                            .liquidGlass(CircleShape)
                            .clickable { onConnectSpotify() }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (isConnected) "Conectado" else "Spotify",
                            color = if (isConnected) Color(0xFF4ADE80) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(moods) { mood ->
                        val active = mood == selectedMood
                        Box(
                            modifier = Modifier
                                .then(
                                    if (active) Modifier.clip(CircleShape).background(Color(0xFF7B61FF))
                                    else Modifier.liquidGlass(CircleShape)
                                )
                                .clickable { selectedMood = mood }
                                .padding(horizontal = 18.dp, vertical = 9.dp)
                        ) {
                            Text(mood, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            item {
                Text("Recientes", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }

            itemsIndexed(tracks) { idx, track ->
                val isCurrent = track.id == currentTrack.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectTrack(idx) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArtwork(
                        track = track,
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            track.title,
                            color = if (isCurrent) Color(0xFFFF6B81) else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            track.artist,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Default.MoreVert, null, tint = Color.White.copy(alpha = 0.45f))
                }
            }
        }

        // Mini-reproductor + Navbar Liquid Glass
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(28.dp))
                    .clickable { onOpenPlayer() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CoverArtwork(
                    track = currentTrack,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                    iconSize = 20
                )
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
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(CircleShape)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Home, null, tint = Color.White)
                    Text("Inicio", color = Color.White, fontSize = 11.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Color.White.copy(alpha = 0.65f))
                    Text("Replay", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.LibraryMusic, null, tint = Color.White.copy(alpha = 0.65f))
                    Text("Biblioteca", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                }
                Box(
                    modifier = Modifier.size(40.dp).liquidGlass(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Search, null, tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    track: TrackItem,
    isPlaying: Boolean,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onBack: () -> Unit,
    onOpenLyrics: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .width(42.dp).height(5.dp)
                .clip(CircleShape).background(Color.White.copy(alpha = 0.35f))
                .clickable { onBack() }
        )
        Spacer(Modifier.height(10.dp))
        Text("Sonando desde \"${track.album}\"", color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(22.dp))

        CoverArtwork(
            track = track,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = if (isPlaying) 1f else 0.94f
                    scaleY = if (isPlaying) 1f else 0.94f
                }
                .clip(RoundedCornerShape(24.dp)),
            iconSize = 96
        )

        Spacer(Modifier.height(24.dp))

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(modifier = Modifier.size(42.dp).liquidGlass(CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.FavoriteBorder, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(16.dp))

        Slider(
            value = (positionMs.toFloat() / track.durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f),
            onValueChange = { onSeek((it * track.durationMs).toLong()) },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.25f)
            )
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatMs(positionMs), color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
            Text("Spotify Premium", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
            Text(formatMs(track.durationMs), color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPrev, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Default.FastRewind, null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(72.dp)) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(56.dp))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Default.FastForward, null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
        }

        Spacer(Modifier.weight(1f))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Box(modifier = Modifier.size(46.dp).liquidGlass(CircleShape).clickable { onOpenLyrics() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.FormatQuote, null, tint = Color.White)
            }
            Box(modifier = Modifier.size(46.dp).liquidGlass(CircleShape).clickable { onBack() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PhoneAndroid, null, tint = Color.White)
            }
            Box(modifier = Modifier.size(46.dp).liquidGlass(CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.QueueMusic, null, tint = Color.White)
            }
        }
    }
}

@Composable
private fun LyricsScreen(
    track: TrackItem,
    lyrics: List<LyricLine>,
    isLoading: Boolean,
    positionMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit
) {
    val activeIdx = remember(positionMs, lyrics) {
        lyrics.indexOfLast { it.timeMs <= positionMs }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIdx) {
        if (lyrics.isNotEmpty()) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp)) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(42.dp).height(5.dp)
                .clip(CircleShape).background(Color.White.copy(alpha = 0.35f))
                .clickable { onClose() }
        )
        Spacer(Modifier.height(16.dp))

        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CoverArtwork(track = track, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), iconSize = 20)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(modifier = Modifier.size(38.dp).liquidGlass(CircleShape).clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(24.dp))

        Box(modifier = Modifier.weight(1f)) {
            when {
                isLoading -> Text("Buscando letra en LRCLIB...", color = Color.White.copy(alpha = 0.6f), fontSize = 20.sp)
                lyrics.isEmpty() -> Text("No se encontró letra sincronizada para esta rola.", color = Color.White.copy(alpha = 0.6f), fontSize = 20.sp)
                else -> LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(vertical = 24.dp)
                ) {
                    itemsIndexed(lyrics) { idx, line ->
                        val active = idx == activeIdx
                        Text(
                            text = line.text,
                            color = if (active) Color.White else Color.White.copy(alpha = 0.32f),
                            fontSize = if (active) 28.sp else 23.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 34.sp,
                            modifier = Modifier
                                .blur(if (active) 0.dp else 0.7.dp)
                                .clickable { onSeek(line.timeMs) }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier.size(62.dp).liquidGlass(CircleShape).clickable { onTogglePlay() },
                contentAlignment = Alignment.Center
            ) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}
