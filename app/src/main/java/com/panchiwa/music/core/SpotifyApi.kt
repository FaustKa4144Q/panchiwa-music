package com.panchiwa.music.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.math.abs

object PanchiwaNetwork {
    val client = OkHttpClient()
    private val jsonMedia = "application/json".toMediaType()

    // ---------- PKCE ----------
    fun generateVerifier(): String {
        val bytes = ByteArray(64)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    suspend fun exchangeToken(clientId: String, redirectUri: String, code: String, verifier: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            try {
                val form = FormBody.Builder()
                    .add("client_id", clientId)
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("redirect_uri", redirectUri)
                    .add("code_verifier", verifier)
                    .build()
                val req = Request.Builder().url("https://accounts.spotify.com/api/token").post(form).build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    val j = JSONObject(res.body?.string() ?: "{}")
                    val access = j.optString("access_token")
                    val refresh = j.optString("refresh_token")
                    if (access.isBlank()) null else access to refresh
                }
            } catch (_: Exception) {
                null
            }
        }

    suspend fun refreshToken(clientId: String, refreshToken: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val form = FormBody.Builder()
                    .add("client_id", clientId)
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .build()
                val req = Request.Builder().url("https://accounts.spotify.com/api/token").post(form).build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    JSONObject(res.body?.string() ?: "{}").optString("access_token").takeIf { it.isNotBlank() }
                }
            } catch (_: Exception) {
                null
            }
        }

    // ---------- HELPERS ----------
    private fun getJson(token: String, url: String): JSONObject? {
        return try {
            val req = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null else JSONObject(res.body?.string() ?: "{}")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTrack(t: JSONObject): PanchiwaTrack {
        val artistsArr = t.optJSONArray("artists")
        val artistNames = buildString {
            if (artistsArr != null) {
                for (i in 0 until artistsArr.length()) {
                    if (i > 0) append(", ")
                    append(artistsArr.getJSONObject(i).optString("name"))
                }
            }
        }
        val albumObj = t.optJSONObject("album")
        val imgs = albumObj?.optJSONArray("images")
        val imgUrl = if (imgs != null && imgs.length() > 0) imgs.getJSONObject(0).optString("url") else null
        return PanchiwaTrack(
            id = t.optString("id"),
            uri = t.optString("uri"),
            title = t.optString("name"),
            artist = artistNames,
            album = albumObj?.optString("name") ?: "Spotify",
            durationMs = t.optLong("duration_ms", 180000L),
            imageUrl = imgUrl
        )
    }

    // ---------- DATOS REALES SPOTIFY ----------
    suspend fun fetchCurrentPlayback(token: String): PlaybackSnapshot? = withContext(Dispatchers.IO) {
        val j = getJson(token, "https://api.spotify.com/v1/me/player") ?: return@withContext null
        val item = j.optJSONObject("item")
        PlaybackSnapshot(
            track = item?.let { parseTrack(it) },
            isPlaying = j.optBoolean("is_playing", false),
            progressMs = j.optLong("progress_ms", 0L),
            shuffleEnabled = j.optBoolean("shuffle_state", false),
            repeatMode = j.optString("repeat_state", "off")
        )
    }

    suspend fun fetchRecentlyPlayed(token: String, limit: Int = 20): List<PanchiwaTrack> = withContext(Dispatchers.IO) {
        val items = getJson(token, "https://api.spotify.com/v1/me/player/recently-played?limit=$limit")
            ?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                items.getJSONObject(i).optJSONObject("track")?.let { add(parseTrack(it)) }
            }
        }
    }

    suspend fun fetchTopTracks(token: String, range: TimeRange, limit: Int = 20): List<PanchiwaTrack> = withContext(Dispatchers.IO) {
        val items = getJson(token, "https://api.spotify.com/v1/me/top/tracks?time_range=${range.apiValue}&limit=$limit")
            ?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) add(parseTrack(items.getJSONObject(i)))
        }
    }

    suspend fun fetchTopArtists(token: String, range: TimeRange, limit: Int = 15): List<PanchiwaArtist> = withContext(Dispatchers.IO) {
        val items = getJson(token, "https://api.spotify.com/v1/me/top/artists?time_range=${range.apiValue}&limit=$limit")
            ?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                val a = items.getJSONObject(i)
                val imgs = a.optJSONArray("images")
                val genres = a.optJSONArray("genres")
                add(
                    PanchiwaArtist(
                        id = a.optString("id"),
                        name = a.optString("name"),
                        imageUrl = if (imgs != null && imgs.length() > 0) imgs.getJSONObject(0).optString("url") else null,
                        genres = buildList {
                            if (genres != null) {
                                for (g in 0 until genres.length()) add(genres.getString(g))
                            }
                        },
                        popularity = a.optInt("popularity", 0)
                    )
                )
            }
        }
    }

    suspend fun fetchUserPlaylists(token: String, limit: Int = 30): List<PanchiwaPlaylist> = withContext(Dispatchers.IO) {
        val items = getJson(token, "https://api.spotify.com/v1/me/playlists?limit=$limit")
            ?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) {
                val p = items.getJSONObject(i)
                val imgs = p.optJSONArray("images")
                add(
                    PanchiwaPlaylist(
                        id = p.optString("id"),
                        uri = p.optString("uri"),
                        name = p.optString("name"),
                        description = p.optString("description"),
                        imageUrl = if (imgs != null && imgs.length() > 0) imgs.getJSONObject(0).optString("url") else null,
                        trackCount = p.optJSONObject("tracks")?.optInt("total", 0) ?: 0,
                        owner = p.optJSONObject("owner")?.optString("display_name") ?: ""
                    )
                )
            }
        }
    }

    suspend fun fetchQueue(token: String): List<PanchiwaTrack> = withContext(Dispatchers.IO) {
        val arr = getJson(token, "https://api.spotify.com/v1/me/player/queue")
            ?.optJSONArray("queue") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) add(parseTrack(arr.getJSONObject(i)))
        }
    }

    suspend fun fetchDevices(token: String): List<SpotifyDevice> = withContext(Dispatchers.IO) {
        val arr = getJson(token, "https://api.spotify.com/v1/me/player/devices")
            ?.optJSONArray("devices") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                add(
                    SpotifyDevice(
                        id = d.optString("id"),
                        name = d.optString("name"),
                        type = d.optString("type"),
                        isActive = d.optBoolean("is_active", false),
                        volumePercent = d.optInt("volume_percent", 50)
                    )
                )
            }
        }
    }

    suspend fun searchTracks(token: String, query: String): List<PanchiwaTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        val items = getJson(token, "https://api.spotify.com/v1/search?q=$q&type=track&limit=20")
            ?.optJSONObject("tracks")?.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.length()) add(parseTrack(items.getJSONObject(i)))
        }
    }

    // ---------- CONTROLES DE REPRODUCCIÓN ----------
    suspend fun playerCommand(token: String, method: String, path: String, bodyJson: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val builder = Request.Builder()
                    .url("https://api.spotify.com/v1/me/player/$path")
                    .addHeader("Authorization", "Bearer $token")
                val body = (bodyJson ?: "").toRequestBody(jsonMedia)
                when (method) {
                    "POST" -> builder.post(body)
                    "PUT" -> builder.put(body)
                }
                client.newCall(builder.build()).execute().use { it.isSuccessful || it.code == 204 }
            } catch (_: Exception) {
                false
            }
        }

    suspend fun playUri(token: String, uri: String) {
        val body = if (uri.startsWith("spotify:track:")) {
            JSONObject().put("uris", JSONArray().put(uri)).toString()
        } else {
            JSONObject().put("context_uri", uri).toString()
        }
        playerCommand(token, "PUT", "play", body)
    }

    suspend fun transferDevice(token: String, deviceId: String) {
        val body = JSONObject().put("device_ids", JSONArray().put(deviceId)).put("play", true).toString()
        playerCommand(token, "PUT", "", body)
    }

    suspend fun saveTracksAsPlaylist(token: String, name: String, tracks: List<PanchiwaTrack>): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val userId = getJson(token, "https://api.spotify.com/v1/me")?.optString("id")
                    ?.takeIf { it.isNotBlank() } ?: return@withContext false
                val createBody = JSONObject()
                    .put("name", name)
                    .put("description", "Creada desde Panchiwa Music Replay")
                    .put("public", false)
                    .toString()
                val createReq = Request.Builder()
                    .url("https://api.spotify.com/v1/users/$userId/playlists")
                    .addHeader("Authorization", "Bearer $token")
                    .post(createBody.toRequestBody(jsonMedia))
                    .build()
                val playlistId = client.newCall(createReq).execute().use { res ->
                    if (!res.isSuccessful) return@withContext false
                    JSONObject(res.body?.string() ?: "{}").optString("id")
                }
                if (playlistId.isBlank()) return@withContext false

                val uris = JSONArray().apply { tracks.mapNotNull { it.uri.takeIf(String::isNotBlank) }.forEach { put(it) } }
                val addReq = Request.Builder()
                    .url("https://api.spotify.com/v1/playlists/$playlistId/tracks")
                    .addHeader("Authorization", "Bearer $token")
                    .post(JSONObject().put("uris", uris).toString().toRequestBody(jsonMedia))
                    .build()
                client.newCall(addReq).execute().use { it.isSuccessful }
            } catch (_: Exception) {
                false
            }
        }

    // ---------- MOTOR DE LETRAS MULTI-PASO (LRCLIB) ----------
    suspend fun fetchBestLyrics(title: String, artist: String, durationMs: Long): LyricsPayload =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.replace(Regex("""\(.*?feat\..*?\)""", RegexOption.IGNORE_CASE), "").trim()
            val cleanArtist = artist.substringBefore(",").trim()
            val qTitle = URLEncoder.encode(cleanTitle, "UTF-8")
            val qArtist = URLEncoder.encode(cleanArtist, "UTF-8")
            val durSec = durationMs / 1000

            // 1) Coincidencia exacta
            val exactReq = Request.Builder()
                .url("https://lrclib.net/api/get?track_name=$qTitle&artist_name=$qArtist")
                .addHeader("User-Agent", "PanchiwaMusic/2.0")
                .build()
            try {
                client.newCall(exactReq).execute().use { res ->
                    if (res.isSuccessful) {
                        val j = JSONObject(res.body?.string() ?: "{}")
                        val synced = j.optString("syncedLyrics")
                        if (synced.isNotBlank()) return@withContext LyricsPayload(parseLrc(synced), true, "LRCLIB · Sincronizada")
                        val plain = j.optString("plainLyrics")
                        if (plain.isNotBlank()) return@withContext LyricsPayload(plainToLines(plain), false, "LRCLIB · Estándar")
                    }
                }
            } catch (_: Exception) {}

            // 2) Búsqueda inteligente por duración (±5s)
            val searchReq = Request.Builder()
                .url("https://lrclib.net/api/search?track_name=$qTitle&artist_name=$qArtist")
                .addHeader("User-Agent", "PanchiwaMusic/2.0")
                .build()
            try {
                client.newCall(searchReq).execute().use { res ->
                    if (res.isSuccessful) {
                        val arr = JSONArray(res.body?.string() ?: "[]")
                        var best: JSONObject? = null
                        var bestDiff = Long.MAX_VALUE
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            if (obj.optString("syncedLyrics").isBlank() && obj.optString("plainLyrics").isBlank()) continue
                            val diff = abs(obj.optLong("duration", durSec) - durSec)
                            if (diff < bestDiff) {
                                bestDiff = diff
                                best = obj
                            }
                        }
                        best?.let {
                            val s = it.optString("syncedLyrics")
                            if (s.isNotBlank()) return@withContext LyricsPayload(parseLrc(s), true, "LRCLIB · Match exacto")
                            val p = it.optString("plainLyrics")
                            if (p.isNotBlank()) return@withContext LyricsPayload(plainToLines(p), false, "LRCLIB · Estándar")
                        }
                    }
                }
            } catch (_: Exception) {}

            LyricsPayload(emptyList(), false, "Sin letra")
        }

    private fun parseLrc(lrc: String): List<SyncedLyricLine> {
        val rx = Regex("""\[(\d{2}):(\d{2})\.(\d{2,3})](.*)""")
        return lrc.lines().mapNotNull { line ->
            val m = rx.find(line) ?: return@mapNotNull null
            val min = m.groupValues[1].toLongOrNull() ?: 0L
            val sec = m.groupValues[2].toLongOrNull() ?: 0L
            val f = m.groupValues[3]
            val ms = if (f.length == 2) (f.toLongOrNull() ?: 0L) * 10 else f.toLongOrNull() ?: 0L
            val text = m.groupValues[4].trim()
            if (text.isBlank()) null else SyncedLyricLine(min * 60000L + sec * 1000L + ms, text)
        }
    }

    private fun plainToLines(plain: String): List<SyncedLyricLine> =
        plain.lines().filter { it.isNotBlank() }.mapIndexed { idx, line ->
            SyncedLyricLine(idx * 4000L, line.trim())
        }

    // ---------- EXTRACCIÓN REAL DE COLORES DESDE PORTADA ----------
    suspend fun loadBitmapAndPalette(url: String): Triple<Bitmap?, Color, Color> =
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext Triple(null, Color(0xFFD49A3A), Color(0xFF282018))
                    val bytes = res.body?.bytes() ?: return@withContext Triple(null, Color(0xFFD49A3A), Color(0xFF282018))
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: return@withContext Triple(null, Color(0xFFD49A3A), Color(0xFF282018))
                    val scaled = Bitmap.createScaledBitmap(bmp, 16, 16, true)
                    var r1 = 0L; var g1 = 0L; var b1 = 0L; var c1 = 0
                    var r2 = 0L; var g2 = 0L; var b2 = 0L; var c2 = 0
                    for (y in 0 until 16) {
                        for (x in 0 until 16) {
                            val px = scaled.getPixel(x, y)
                            val r = (px shr 16) and 0xFF
                            val g = (px shr 8) and 0xFF
                            val b = px and 0xFF
                            if (y < 8) { r1 += r; g1 += g; b1 += b; c1++ }
                            else { r2 += r; g2 += g; b2 += b; c2++ }
                        }
                    }
                    val primary = Color((r1 / c1).toInt(), (g1 / c1).toInt(), (b1 / c1).toInt())
                    val secondary = Color((r2 / c2).toInt(), (g2 / c2).toInt(), (b2 / c2).toInt())
                    Triple(bmp, primary, secondary)
                }
            } catch (_: Exception) {
                Triple(null, Color(0xFFD49A3A), Color(0xFF282018))
            }
        }
}
