package com.example.api

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.api.ui.theme.ApiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.*
import androidx.compose.ui.text.TextStyle

// ─── COLORES ────────────────────────────────────────────────────────────────
val BgDeep      = Color(0xFF0A0A0F)
val BgCard      = Color(0xFF12121A)
val BgElevated  = Color(0xFF1C1C28)
val AccentGold  = Color(0xFFFFD166)
val AccentCoral = Color(0xFFFF6B6B)
val AccentTeal  = Color(0xFF06D6A0)
val TextPrimary = Color(0xFFF2F2F7)
val TextSecondary = Color(0xFF8E8EA0)
val GlowGold    = Color(0x40FFD166)

// ─── ESTADO DE LA UI ────────────────────────────────────────────────────────
sealed class LyricsState {
    object Idle : LyricsState()
    object Loading : LyricsState()
    data class Success(
        val title: String,
        val artist: String,
        val lyrics: String,
        val coverUrl: String?
    ) : LyricsState()
    data class Error(val message: String) : LyricsState()
}

// ─── VIEWMODEL ──────────────────────────────────────────────────────────────
class LyricsViewModel : ViewModel() {

    // ⚠️  Reemplaza con tu token de Genius (https://genius.com/api-clients)
    private val GENIUS_TOKEN = "Y5VmhRLdCONFCiHEfleZLrZO4s9nER_ercgwgsmdx9rrzbiMD0b-yzOHnkNAuq53"

    private val _state = MutableStateFlow<LyricsState>(LyricsState.Idle)
    val state: StateFlow<LyricsState> = _state

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _state.value = LyricsState.Loading
            try {
                val result = fetchLyrics(query)
                _state.value = result
            } catch (e: Exception) {
                _state.value = LyricsState.Error("Error: ${e.message}")
            }
        }
    }

    private suspend fun fetchLyrics(query: String): LyricsState = withContext(Dispatchers.IO) {
        // 1. Buscar canción en Genius
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchUrl = URL("https://api.genius.com/search?q=$encoded")
        val searchConn = searchUrl.openConnection() as HttpURLConnection
        searchConn.setRequestProperty("Authorization", "Bearer $GENIUS_TOKEN")
        searchConn.connectTimeout = 10_000
        searchConn.readTimeout = 10_000

        val searchJson = searchConn.inputStream.bufferedReader().readText()
        searchConn.disconnect()

        val hits = JSONObject(searchJson)
            .getJSONObject("response")
            .getJSONArray("hits")

        if (hits.length() == 0) return@withContext LyricsState.Error("No se encontró la canción \"$query\"")

        val firstHit   = hits.getJSONObject(0).getJSONObject("result")
        val songId     = firstHit.getInt("id")
        val title      = firstHit.getString("title")
        val artist     = firstHit.getJSONObject("primary_artist").getString("name")
        val coverUrl   = firstHit.optString("song_art_image_thumbnail_url").takeIf { it.isNotBlank() }
        val songPath   = firstHit.getString("path")   // e.g. /songs/378195

        // 2. Scraping de la letra (Genius no la da en JSON; usamos el endpoint embed)
        val lyricsUrl = URL("https://genius.com$songPath")
        val lyricsConn = lyricsUrl.openConnection() as HttpURLConnection
        lyricsConn.setRequestProperty("User-Agent",
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
        lyricsConn.connectTimeout = 15_000
        lyricsConn.readTimeout = 15_000

        val html = lyricsConn.inputStream.bufferedReader().readText()
        lyricsConn.disconnect()

        // Extraer letras del HTML (contenedor data-lyrics-container)
        val lyrics = parseLyricsFromHtml(html)

        LyricsState.Success(title, artist, lyrics, coverUrl)
    }

    private fun parseLyricsFromHtml(html: String): String {
        val results = mutableListOf<String>()
        var startIndex = 0

        while (true) {
            // Encontrar inicio del contenedor
            val attrIndex = html.indexOf("""data-lyrics-container="true"""", startIndex)
            if (attrIndex == -1) break

            // Encontrar el '>' que cierra el tag de apertura
            val tagEnd = html.indexOf('>', attrIndex)
            if (tagEnd == -1) break

            // Contar divs anidados para encontrar el cierre correcto
            var depth = 1
            var i = tagEnd + 1
            while (i < html.length && depth > 0) {
                when {
                    html.startsWith("<div", i, ignoreCase = true) -> {
                        depth++
                        i += 4
                    }
                    html.startsWith("</div", i, ignoreCase = true) -> {
                        depth--
                        if (depth > 0) i += 5
                    }
                    else -> i++
                }
            }

            val block = html.substring(tagEnd + 1, i)
            results.add(block)
            startIndex = i
        }

        if (results.isEmpty())
            return "No se pudo obtener la letra.\n\nAbre la canción en el navegador para leerla."

        return results.joinToString("\n\n") { block ->
            block
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&#x27;", "'")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .trim()
        }
    }
}

// ─── ACTIVIDAD PRINCIPAL ─────────────────────────────────────────────────────
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ApiTheme {
                LyricsApp()
            }
        }
    }
}

// ─── ROOT COMPOSABLE ─────────────────────────────────────────────────────────
@Composable
fun LyricsApp(vm: LyricsViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    var query by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // Fondo animado con ondas
        AnimatedBackground()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            // Header
            AppHeader()

            // Barra de búsqueda
            SearchBar(
                query = query,
                onQueryChange = { query = it },
                onSearch = {
                    keyboard?.hide()
                    vm.search(query)
                }
            )

            // Contenido
            Box(modifier = Modifier.weight(1f)) {
                when (val s = state) {
                    is LyricsState.Idle    -> IdleScreen()
                    is LyricsState.Loading -> LoadingScreen()
                    is LyricsState.Error   -> ErrorScreen(s.message)
                    is LyricsState.Success -> LyricsScreen(s)
                }
            }
        }
    }
}

// ─── FONDO ANIMADO ───────────────────────────────────────────────────────────
@Composable
fun AnimatedBackground() {
    val infiniteTransition = rememberInfiniteTransition(label = "bg")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f, targetValue = 2 * PI.toFloat(),
        animationSpec = infiniteRepeatable(
            tween(12_000, easing = LinearEasing), RepeatMode.Restart
        ), label = "phase"
    )

    Canvas(modifier = Modifier.fillMaxSize()) {
        // Orbe superior izquierdo (dorado)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(GlowGold, Color.Transparent),
                center = Offset(size.width * 0.15f, size.height * 0.1f),
                radius = size.width * 0.55f
            ),
            radius = size.width * 0.55f,
            center = Offset(
                size.width * 0.15f + sin(phase) * 20f,
                size.height * 0.1f + cos(phase * 0.7f) * 15f
            )
        )
        // Orbe inferior derecho (coral)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color(0x25FF6B6B), Color.Transparent),
                center = Offset(size.width * 0.85f, size.height * 0.85f),
                radius = size.width * 0.5f
            ),
            radius = size.width * 0.5f,
            center = Offset(
                size.width * 0.85f + cos(phase * 1.3f) * 20f,
                size.height * 0.85f + sin(phase) * 15f
            )
        )
    }
}

// ─── HEADER ──────────────────────────────────────────────────────────────────
@Composable
fun AppHeader() {
    val infiniteTransition = rememberInfiniteTransition(label = "header")
    val shimmer by infiniteTransition.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2500, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmer"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Icono musical
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(56.dp)
                .background(
                    Brush.linearGradient(listOf(AccentGold, AccentCoral)),
                    CircleShape
                )
        ) {
            Text("🎵", fontSize = 24.sp)
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "LYRICS",
            fontSize = 32.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 8.sp,
            style = TextStyle( // <-- Debes envolver el brush dentro de un TextStyle
                brush = Brush.linearGradient(
                    colors = listOf(AccentGold, AccentCoral, AccentGold),
                    start = Offset(shimmer * 300f - 150f, 0f),
                    end   = Offset(shimmer * 300f + 150f, 0f)
                )
            )
        )

        Text(
            text = "Powered by Genius",
            fontSize = 11.sp,
            color = TextSecondary,
            letterSpacing = 2.sp
        )
    }
}

// ─── BARRA DE BÚSQUEDA ───────────────────────────────────────────────────────
@Composable
fun SearchBar(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .background(BgElevated, RoundedCornerShape(50))
            .border(
                1.dp,
                Brush.linearGradient(listOf(AccentGold.copy(alpha = 0.5f), AccentCoral.copy(alpha = 0.3f))),
                RoundedCornerShape(50)
            )
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = {
                Text("Artista – Canción…", color = TextSecondary, fontSize = 15.sp)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = AccentGold
            ),
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onSearch) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .background(
                        Brush.linearGradient(listOf(AccentGold, AccentCoral)), CircleShape
                    )
            ) {
                Icon(Icons.Default.Search, contentDescription = "Buscar",
                    tint = Color.Black, modifier = Modifier.size(18.dp))
            }
        }
    }
}

// ─── PANTALLA IDLE ───────────────────────────────────────────────────────────
@Composable
fun IdleScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val infiniteTransition = rememberInfiniteTransition(label = "idle")
        val scale by infiniteTransition.animateFloat(
            0.9f, 1.1f,
            infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "scale"
        )
        Text("🎶", fontSize = (64 * scale).sp)
        Spacer(Modifier.height(16.dp))
        Text("Busca tu canción favorita", color = TextSecondary,
            fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}

// ─── PANTALLA CARGANDO ───────────────────────────────────────────────────────
@Composable
fun LoadingScreen() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            color = AccentGold,
            strokeWidth = 3.dp,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("Buscando letra…", color = TextSecondary, fontSize = 14.sp)
    }
}

// ─── PANTALLA ERROR ───────────────────────────────────────────────────────────
@Composable
fun ErrorScreen(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("😕", fontSize = 48.sp)
        Spacer(Modifier.height(16.dp))
        Text(message, color = AccentCoral, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

// ─── PANTALLA LETRA ───────────────────────────────────────────────────────────
@Composable
fun LyricsScreen(data: LyricsState.Success) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(data) { visible = true }

    Column(modifier = Modifier.fillMaxSize()) {
        // Card de información de la canción
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(initialOffsetY = { -it }) + fadeIn()
        ) {
            SongInfoCard(data)
        }

        // Letra
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(800, delayMillis = 200))
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                contentPadding = PaddingValues(vertical = 16.dp)
            ) {
                item {
                    Text(
                        text = data.lyrics,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 26.sp,
                        fontFamily = FontFamily.Default
                    )
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }
}

@Composable
fun SongInfoCard(data: LyricsState.Success) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .background(BgCard, RoundedCornerShape(16.dp))
            .border(
                1.dp,
                Brush.linearGradient(listOf(AccentGold.copy(0.4f), AccentCoral.copy(0.2f))),
                RoundedCornerShape(16.dp)
            )
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Miniatura artística (placeholder con gradiente)
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(
                        Brush.linearGradient(listOf(AccentGold.copy(0.3f), AccentCoral.copy(0.3f))),
                        RoundedCornerShape(12.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text("🎵", fontSize = 28.sp)
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = data.title,
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = data.artist,
                    color = AccentGold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Línea decorativa inferior
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, AccentGold, AccentCoral, Color.Transparent)
                    )
                )
        )
    }
}