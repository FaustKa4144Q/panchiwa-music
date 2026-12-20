package com.panchiwa.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.panchiwa.music.core.*

fun Modifier.panchiwaGlass(shape: Shape): Modifier = this
    .clip(shape)
    .background(
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.20f),
                Color.White.copy(alpha = 0.07f)
            )
        )
    )
    .border(
        width = 1.dp,
        brush = Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.45f),
                Color.White.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.04f)
            )
        ),
        shape = shape
    )

@Composable
fun SheetHandle(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(42.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.35f))
                .clickable { onClick() }
        )
    }
}

// ---------- 1. HOJA DE LETRAS CON AJUSTE ±MS ----------
@Composable
fun LyricsSheet(
    track: PanchiwaTrack,
    payload: LyricsPayload,
    isLoading: Boolean,
    positionMs: Long,
    offsetMs: Long,
    isPlaying: Boolean,
    onOffsetChange: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit
) {
    val adjustedPos = (positionMs + offsetMs).coerceAtLeast(0L)
    val activeIdx = remember(adjustedPos, payload.lines) {
        payload.lines.indexOfLast { it.timeMs <= adjustedPos }.coerceAtLeast(0)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(activeIdx) {
        if (payload.lines.isNotEmpty() && payload.isSynced) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F).copy(alpha = 0.90f))
            .systemBarsPadding()
            .padding(horizontal = 22.dp, vertical = 10.dp)
    ) {
        SheetHandle(onClose)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${track.artist} · ${payload.source}", color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                modifier = Modifier.size(38.dp).panchiwaGlass(CircleShape).clickable { onClose() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(12.dp))

        // Ajuste rápido de sincronización en vivo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .panchiwaGlass(CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Sync: ${if (offsetMs >= 0) "+" else ""}${offsetMs / 1000f}s",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "-0.5s",
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable { onOffsetChange(offsetMs - 500L) }.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Text(
                    "0s",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f)).clickable { onOffsetChange(0L) }.padding(horizontal = 10.dp, vertical = 4.dp)
                )
                Text(
                    "+0.5s",
                    color = Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable { onOffsetChange(offsetMs + 500L) }.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Box(modifier = Modifier.weight(1f)) {
            when {
                isLoading -> Text("Buscando letra en LRCLIB...", color = Color.White.copy(alpha = 0.6f), fontSize = 20.sp)
                payload.lines.isEmpty() -> Text("No se encontró letra para esta canción.", color = Color.White.copy(alpha = 0.6f), fontSize = 20.sp)
                else -> LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(vertical = 24.dp)
                ) {
                    itemsIndexed(payload.lines) { idx, line ->
                        val active = !payload.isSynced || idx == activeIdx
                        Text(
                            text = line.text,
                            color = if (active) Color.White else Color.White.copy(alpha = 0.30f),
                            fontSize = if (active) 27.sp else 22.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 33.sp,
                            modifier = Modifier
                                .blur(if (active) 0.dp else 0.7.dp)
                                .clickable { onSeek((line.timeMs - offsetMs).coerceAtLeast(0L)) }
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier.size(60.dp).panchiwaGlass(CircleShape).clickable { onTogglePlay() },
                contentAlignment = Alignment.Center
            ) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
        }
    }
}

// ---------- 2. HOJA DE COLA ----------
@Composable
fun QueueSheet(
    currentTrack: PanchiwaTrack,
    queue: List<PanchiwaTrack>,
    onSelectTrack: (PanchiwaTrack) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F).copy(alpha = 0.92f))
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SheetHandle(onClose)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Cola de reproducción", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Box(modifier = Modifier.size(36.dp).panchiwaGlass(CircleShape).clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, null, tint = Color.White)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("Sonando ahora", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().panchiwaGlass(RoundedCornerShape(16.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.GraphicEq, null, tint = Color(0xFFFF6B81))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(currentTrack.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(currentTrack.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(Modifier.height(18.dp))
        Text("A continuación (${queue.size})", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            itemsIndexed(queue) { idx, t ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .clickable { onSelectTrack(t) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.DragHandle, null, tint = Color.White.copy(alpha = 0.45f))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(t.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onRemoveFromQueue(idx) }) {
                        Icon(Icons.Default.Close, null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

// ---------- 3. HOJA DE SONIDO / EQ 10 BANDAS + AUDIO 3D ----------
@Composable
fun SoundEqSheet(
    eq: EqSettings,
    onUpdateEq: (EqSettings) -> Unit,
    onClose: () -> Unit
) {
    val presets = listOf("Plano", "Bajos", "Vocal", "Clásica", "Dance")
    val profiles = listOf("Dolby Resonance", "Dolby Atmos", "Dirac Live", "dts:X", "THX")
    val freqs = listOf("32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F).copy(alpha = 0.94f))
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SheetHandle(onClose)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Sonido y Audio 3D", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Box(modifier = Modifier.size(36.dp).panchiwaGlass(CircleShape).clickable { onClose() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, null, tint = Color.White)
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("Perfil espacial", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(profiles) { p ->
                val active = p == eq.spatialProfile
                Box(
                    modifier = Modifier
                        .then(if (active) Modifier.clip(CircleShape).background(Color(0xFF7B61FF)) else Modifier.panchiwaGlass(CircleShape))
                        .clickable { onUpdateEq(eq.copy(spatialProfile = p)) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(p, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(18.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Posición 3D (arrastra)", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Órbita 8D", color = Color.White, fontSize = 12.sp)
                Switch(checked = eq.orbit8D, onCheckedChange = { onUpdateEq(eq.copy(orbit8D = it)) })
            }
        }
        Spacer(Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .panchiwaGlass(RoundedCornerShape(22.dp))
                .pointerInput(eq) {
                    detectDragGestures { change, _ ->
                        val nx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ny = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onUpdateEq(eq.copy(spatialWidth = nx, spatialDepth = ny))
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                drawCircle(Color.White.copy(alpha = 0.14f), radius = size.minDimension * 0.42f, center = center, style = Stroke(2f))
                drawCircle(Color.White.copy(alpha = 0.22f), radius = size.minDimension * 0.22f, center = center, style = Stroke(2f))
                val node = Offset(eq.spatialWidth * size.width, eq.spatialDepth * size.height)
                drawCircle(Color(0xFF7B61FF), radius = 22f, center = node)
                drawCircle(Color.White, radius = 9f, center = node)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Presets de Ecualizador", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(presets) { preset ->
                val active = preset == eq.preset
                Box(
                    modifier = Modifier
                        .then(if (active) Modifier.clip(CircleShape).background(Color.White) else Modifier.panchiwaGlass(CircleShape))
                        .clickable {
                            val newBands = when (preset) {
                                "Bajos" -> listOf(6f, 5f, 4f, 2f, 0f, 0f, 1f, 2f, 2f, 1f)
                                "Vocal" -> listOf(-2f, -1f, 0f, 2f, 4f, 5f, 4f, 2f, 0f, -1f)
                                "Clásica" -> listOf(4f, 3f, 2f, 0f, -1f, -1f, 0f, 2f, 3f, 4f)
                                "Dance" -> listOf(5f, 4f, 2f, 0f, 1f, 3f, 4f, 4f, 3f, 2f)
                                else -> List(10) { 0f }
                            }
                            onUpdateEq(eq.copy(preset = preset, bandsDb = newBands))
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(preset, color = if (active) Color.Black else Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(freqs) { idx, label ->
                val db = eq.bandsDb.getOrElse(idx) { 0f }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.width(34.dp))
                    Slider(
                        value = db,
                        valueRange = -12f..12f,
                        onValueChange = { v ->
                            val copy = eq.bandsDb.toMutableList()
                            copy[idx] = v
                            onUpdateEq(eq.copy(preset = "Custom", bandsDb = copy))
                        },
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color(0xFF7B61FF))
                    )
                    Text("${db.toInt()} dB", color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp, modifier = Modifier.width(42.dp))
                }
            }
        }
    }
}

// ---------- 4. HOJA DE DISPOSITIVOS SPOTIFY CONNECT ----------
@Composable
fun DevicesSheet(
    devices: List<SpotifyDevice>,
    onSelectDevice: (SpotifyDevice) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F).copy(alpha = 0.92f))
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SheetHandle(onClose)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Spotify Connect", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.size(36.dp).panchiwaGlass(CircleShape).clickable { onRefresh() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Refresh, null, tint = Color.White)
                }
                Box(modifier = Modifier.size(36.dp).panchiwaGlass(CircleShape).clickable { onClose() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, null, tint = Color.White)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (devices.isEmpty()) {
            Text(
                "No se detectaron dispositivos activos. Abre Spotify en tu celular o compu y toca actualizar.",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 14.sp
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(devices) { d ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .panchiwaGlass(RoundedCornerShape(18.dp))
                            .clickable { onSelectDevice(d) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = when (d.type.lowercase()) {
                                "computer" -> Icons.Default.Computer
                                "speaker" -> Icons.Default.Speaker
                                else -> Icons.Default.Smartphone
                            },
                            contentDescription = null,
                            tint = if (d.isActive) Color(0xFF4ADE80) else Color.White
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(if (d.isActive) "Reproduciendo aquí · ${d.volumePercent}%" else d.type, color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

// ---------- 5. MENÚ RÁPIDO (...) ----------
@Composable
fun TrackMenuSheet(
    track: PanchiwaTrack,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onOpenSound: () -> Unit,
    onOpenLyrics: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F).copy(alpha = 0.90f))
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        SheetHandle(onClose)
        Spacer(Modifier.weight(1f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .panchiwaGlass(RoundedCornerShape(28.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(track.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist, color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Divider(color = Color.White.copy(alpha = 0.14f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MenuQuickBtn(Icons.Default.QueuePlayNext, "Siguiente") { onPlayNext(); onClose() }
                MenuQuickBtn(Icons.Default.AddToQueue, "A la cola") { onAddToQueue(); onClose() }
                MenuQuickBtn(Icons.Default.Equalizer, "Sonido EQ") { onOpenSound() }
                MenuQuickBtn(Icons.Default.FormatQuote, "Letras") { onOpenLyrics() }
            }

            MenuRowItem(Icons.Default.Radio, "Iniciar radio de la canción") { onClose() }
            MenuRowItem(Icons.Default.Bedtime, "Temporizador de sueño") { onClose() }
            MenuRowItem(Icons.Default.Share, "Compartir canción") { onClose() }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun MenuQuickBtn(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onClick() }) {
        Box(modifier = Modifier.size(48.dp).panchiwaGlass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
    }
}

@Composable
private fun MenuRowItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.85f))
        Spacer(Modifier.width(14.dp))
        Text(label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}
