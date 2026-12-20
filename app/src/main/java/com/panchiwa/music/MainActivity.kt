package com.panchiwa.music

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class DemoTrack(
    val title: String,
    val artist: String,
    val album: String,
    val accentColor: Color,
    val durationText: String
)

enum class ScreenMode { HOME, NOW_PLAYING, LYRICS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PanchiwaApp(
                    onConnectSpotify = { openSpotifyAuth() }
                )
            }
        }
    }

    private fun openSpotifyAuth() {
        val uri = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter(
                "scope",
                "user-read-recently-played user-library-read playlist-read-private user-read-playback-state user-modify-playback-state"
            )
            .build()
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }
}

@Composable
fun PanchiwaApp(onConnectSpotify: () -> Unit) {
    val demoTracks = remember {
        listOf(
            DemoTrack("La Bebe (Remix)", "Yng Lvcas, Peso Pluma", "Top Canciones", Color(0xFFB38B3A), "3:42"),
            DemoTrack("Safaera", "Bad Bunny, Jowell & Randy", "YHLQMDLG", Color(0xFF2E5C9A), "4:55"),
            DemoTrack("EoO", "Bad Bunny", "DeBÍ TiRAR MáS FOToS", Color(0xFF3A7D44), "3:24"),
            DemoTrack("INTOCABLE", "Tombochio, Peso Pluma", "Single", Color(0xFF5A5A5E), "2:58")
        )
    }

    var screen by remember { mutableStateOf(ScreenMode.HOME) }
    var currentTrack by remember { mutableStateOf(demoTracks.first()) }
    var isPlaying by remember { mutableStateOf(true) }
    var selectedMood by remember { mutableStateOf("Todo") }

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            currentTrack.accentColor.copy(alpha = 0.55f),
            Color(0xFF1A1916),
            Color(0xFF0D0D0F)
        )
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .systemBarsPadding()
    ) {
        AnimatedContent(targetState = screen, label = "screen") { mode ->
            when (mode) {
                ScreenMode.HOME -> HomeScreen(
                    tracks = demoTracks,
                    currentTrack = currentTrack,
                    selectedMood = selectedMood,
                    isPlaying = isPlaying,
                    onSelectMood = { selectedMood = it },
                    onSelectTrack = {
                        currentTrack = it
                        isPlaying = true
                    },
                    onTogglePlay = { isPlaying = !isPlaying },
                    onOpenPlayer = { screen = ScreenMode.NOW_PLAYING },
                    onConnectSpotify = onConnectSpotify
                )

                ScreenMode.NOW_PLAYING -> NowPlayingScreen(
                    track = currentTrack,
                    isPlaying = isPlaying,
                    onTogglePlay = { isPlaying = !isPlaying },
                    onBack = { screen = ScreenMode.HOME },
                    onOpenLyrics = { screen = ScreenMode.LYRICS }
                )

                ScreenMode.LYRICS -> LyricsScreen(
                    track = currentTrack,
                    isPlaying = isPlaying,
                    onTogglePlay = { isPlaying = !isPlaying },
                    onClose = { screen = ScreenMode.NOW_PLAYING }
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    tracks: List<DemoTrack>,
    currentTrack: DemoTrack,
    selectedMood: String,
    isPlaying: Boolean,
    onSelectMood: (String) -> Unit,
    onSelectTrack: (DemoTrack) -> Unit,
    onTogglePlay: () -> Unit,
    onOpenPlayer: () -> Unit,
    onConnectSpotify: () -> Unit
) {
    val moods = listOf("Todo", "Relax", "Para dormir", "Fiesta")

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 170.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Escuchar ahora",
                        color = Color.White,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(
                        onClick = onConnectSpotify,
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = Color.White.copy(alpha = 0.14f),
                            contentColor = Color.White
                        ),
                        shape = CircleShape
                    ) {
                        Text("Spotify", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(moods) { mood ->
                        val active = mood == selectedMood
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (active) Color(0xFF7B61FF) else Color.White.copy(alpha = 0.12f)
                                )
                                .clickable { onSelectMood(mood) }
                                .padding(horizontal = 18.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = mood,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Recientes",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            items(tracks) { track ->
                val isCurrent = track.title == currentTrack.title
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectTrack(track) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(track.accentColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            color = if (isCurrent) Color(0xFFFF6B81) else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.artist,
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.5f)
                    )
                }
            }
        }

        // Mini-reproductor flotante + barra de navegación estilo liquid glass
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
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.White.copy(alpha = 0.16f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
                    .clickable { onOpenPlayer() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(currentTrack.accentColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.MusicNote, null, tint = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        currentTrack.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        currentTrack.artist,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color.White
                    )
                }
                IconButton(onClick = {}) {
                    Icon(Icons.Default.FastForward, null, tint = Color.White)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(Color(0xFF141416).copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), CircleShape)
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
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f)),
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
    track: DemoTrack,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onBack: () -> Unit,
    onOpenLyrics: () -> Unit
) {
    var progress by remember { mutableFloatStateOf(0.18f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .width(42.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.35f))
                .clickable { onBack() }
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Sonando desde \"${track.album}\"",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 13.sp
        )
        Spacer(Modifier.height(22.dp))

        // Portada grande
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.linearGradient(
                        listOf(track.accentColor, track.accentColor.copy(alpha = 0.45f), Color(0xFF1F1F22))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Album,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(120.dp)
            )
        }

        Spacer(Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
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
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = {},
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Outlined.FavoriteBorder, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(16.dp))

        Slider(
            value = progress,
            onValueChange = { progress = it },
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
            Text("0:41", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
            Text("Spotify Premium", color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
            Text(track.durationText, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp)
        }

        Spacer(Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {}, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Default.FastRewind, null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(72.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(56.dp)
                )
            }
            IconButton(onClick = {}, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Default.FastForward, null, tint = Color.White, modifier = Modifier.size(40.dp))
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onOpenLyrics,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Default.FormatQuote, null, tint = Color.White)
            }
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Default.PhoneAndroid, null, tint = Color.White)
            }
            IconButton(
                onClick = {},
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Default.QueueMusic, null, tint = Color.White)
            }
        }
    }
}

@Composable
private fun LyricsScreen(
    track: DemoTrack,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit
) {
    val lines = listOf(
        "Conectando con LRCLIB en vivo...",
        "Las letras sincronizadas aparecerán aquí",
        "con animación fluida al ritmo de tu rola",
        "y el fondo tomando el color de tu portada"
    )
    var activeIndex by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(42.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.35f))
                .clickable { onClose() }
        )
        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(track.accentColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.MusicNote, null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(track.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(32.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            lines.forEachIndexed { idx, line ->
                val active = idx == activeIndex
                Text(
                    text = line,
                    color = if (active) Color.White else Color.White.copy(alpha = 0.35f),
                    fontSize = if (active) 28.sp else 24.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 34.sp,
                    modifier = Modifier.clickable { activeIndex = idx }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            IconButton(onClick = onTogglePlay, modifier = Modifier.size(64.dp)) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(46.dp)
                )
            }
        }
    }
}
