package com.panchiwa.music.core

import androidx.compose.ui.graphics.Color

enum class AppTab { HOME, REPLAY, LIBRARY, SEARCH }
enum class SheetType { NONE, LYRICS, QUEUE, SOUND, TRACK_MENU, DEVICES }
enum class TimeRange(val apiValue: String, val label: String) {
    SHORT("short_term", "Último mes"),
    MEDIUM("medium_term", "6 meses"),
    LONG("long_term", "Siempre")
}

data class PanchiwaTrack(
    val id: String,
    val uri: String = "",
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val imageUrl: String?,
    val accentColor: Color = Color(0xFFD49A3A),
    val secondaryColor: Color = Color(0xFF4A3520),
    val isSaved: Boolean = false
)

data class PanchiwaPlaylist(
    val id: String,
    val uri: String,
    val name: String,
    val description: String,
    val imageUrl: String?,
    val trackCount: Int,
    val owner: String
)

data class PanchiwaArtist(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val genres: List<String>,
    val popularity: Int
)

data class SpotifyDevice(
    val id: String,
    val name: String,
    val type: String,
    val isActive: Boolean,
    val volumePercent: Int
)

data class SyncedLyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsPayload(
    val lines: List<SyncedLyricLine>,
    val isSynced: Boolean,
    val source: String
)

data class PlaybackSnapshot(
    val track: PanchiwaTrack?,
    val isPlaying: Boolean,
    val progressMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: String
)

data class EqSettings(
    val preset: String = "Plano",
    val bandsDb: List<Float> = List(10) { 0f },
    val bassBoost: Float = 0f,
    val spatialProfile: String = "Dolby Resonance",
    val spatialWidth: Float = 0.5f,
    val spatialDepth: Float = 0.3f,
    val spatialHeight: Float = 0.2f,
    val orbit8D: Boolean = false,
    val lyricsOffsetMs: Long = 0L
)
