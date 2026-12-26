package app.soniq.player

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import android.os.Handler
import android.os.Looper
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Song(val id: String, val title: String, val artist: String, val uri: Uri, val length: Int, val art: String? = null)

val Night = Color(0xFF000000)
val Card = Color(0xFF09090B)
val Raised = Color(0xFF16171B)
val Muted = Color(0xFF9AA8C0)
val Accents = listOf(Color(0xFF3D91FF), Color(0xFF4CC3FF), Color(0xFF7C4DFF), Color(0xFF6A9E6A), Color(0xFFE0507A))

class ServerError(val code: Int) : Exception(code.toString())

// 350 sample entries that share six short original loops bundled inside the app
fun demoSongs(context: Context): List<Song> {
    val first = listOf("Midnight", "Neon", "Golden", "Silent", "Electric", "Ocean", "Paper", "Velvet", "Crimson", "Lunar")
    val second = listOf("Drive", "Skies", "Echo", "Garden", "Signal", "Rain", "Horizon")
    val artists = listOf("Demo Aria", "The Placeholders", "Sample Waves", "Mock Avenue", "Test Pilots", "Loop Theory", "Blue Draft")
    return List(350) { i ->
        val name = first[i % 10] + " " + second[i / 10 % 7] + if (i >= 70) " ${i / 70 + 1}" else ""
        Song("demo$i", name, artists[i % 7], Uri.parse("android.resource://${context.packageName}/raw/demo_${i % 6}"), 24000)
    }
}

class Player(private val context: Context) {
    private val media = MediaPlayer()
    private val prefs = context.getSharedPreferences("soniq", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    var songs by mutableStateOf(listOf<Song>())
    var current by mutableStateOf<Song?>(null)
    var playing by mutableStateOf(false)
    var position by mutableIntStateOf(0)
    var duration by mutableIntStateOf(0)
    var shuffle by mutableStateOf(false)
    var repeat by mutableStateOf(false)
    var liked by mutableStateOf(prefs.getStringSet("liked", emptySet())!!.toSet())
    var accent by mutableIntStateOf(prefs.getInt("accent", 0))
    var server by mutableStateOf(BuildConfig.SERVER_URL.ifBlank { prefs.getString("server", "")!! })
    var token by mutableStateOf(prefs.getString("token", null))
    var message by mutableStateOf<String?>(null)
    var email by mutableStateOf(prefs.getString("email", "")!!)
    var busy by mutableStateOf(false)

    val signedIn get() = BuildConfig.DEMO || token != null

    private fun request(path: String, body: JSONObject? = null): String {
        val c = URL(server + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw ServerError(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    fun signIn(address: String, email: String, password: String, create: Boolean) {
        val url = address.trim().trimEnd('/')
        if (!url.startsWith("https://")) { message = "Server address must start with https://"; return }
        server = url
        busy = true
        message = null
        thread {
            val result = runCatching {
                val reply = request(if (create) "/register" else "/login", JSONObject().put("email", email.trim()).put("password", password))
                JSONObject(reply).getString("token")
            }
            main.post {
                busy = false
                result.onSuccess {
                    token = it
                    prefs.edit().putString("token", it).putString("server", url).putString("email", email.trim()).apply()
                    this.email = email.trim()
                    load()
                }.onFailure {
                    message = when ((it as? ServerError)?.code) {
                        401, 403 -> "Wrong email or password"
                        409 -> "That email already has an account"
                        null -> "Can't reach the server"
                        else -> "Server error ${it.message}"
                    }
                }
            }
        }
    }

    fun signOut() {
        media.reset()
        ready = false
        playing = false
        current = null
        songs = emptyList()
        token = null
        prefs.edit().remove("token").apply()
    }

    fun load() {
        if (BuildConfig.DEMO) { songs = demoSongs(context); return }
        if (token == null) return
        busy = true
        message = null
        thread {
            val result = runCatching {
                val list = JSONArray(request("/songs"))
                List(list.length()) { i ->
                    val o = list.getJSONObject(i)
                    Song(o.getString("id"), o.getString("title"), o.optString("artist", "Unknown artist"),
                        Uri.parse(URL(URL("$server/"), o.getString("url")).toString()), o.optInt("duration") * 1000,
                        o.optString("art").takeIf { it.isNotBlank() }?.let { URL(URL("$server/"), it).toString() })
                }
            }
            main.post {
                busy = false
                result.onSuccess { songs = it }.onFailure {
                    if ((it as? ServerError)?.code == 401) signOut()
                    message = "Couldn't load songs from the server"
                }
            }
        }
    }

    // Streams the song: nothing is saved as a download
    fun play(song: Song) {
        media.reset()
        ready = false
        current = song
        position = 0
        duration = 0
        playing = true
        message = null
        runCatching {
            if (song.uri.scheme == "https") {
                // The login token only goes to our own server, never to another host
                val own = song.uri.host == Uri.parse(server).host
                val headers = if (own && token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()
                media.setDataSource(context, song.uri, headers)
            } else media.setDataSource(context, song.uri)
            media.setOnPreparedListener { ready = true; duration = it.duration; if (playing) it.start() }
            media.setOnCompletionListener { if (repeat) play(song) else step(1) }
            media.setOnErrorListener { _, _, _ -> ready = false; playing = false; message = "Can't play this song"; true }
            media.prepareAsync()
        }.onFailure { playing = false; message = "Can't play this song" }
    }
    fun toggle() {
        val song = current ?: return
        if (!ready) { if (!playing) play(song) else playing = false; return }
        if (playing) media.pause() else media.start()
        playing = !playing
    }
    fun step(by: Int) {
        if (songs.isEmpty()) return
        val i = songs.indexOfFirst { it.id == current?.id }
        play(if (shuffle) songs.random() else songs[(i + by + songs.size) % songs.size])
    }
    fun seek(ms: Int) { if (ready) { media.seekTo(ms); position = ms } }
    fun tick() { if (ready && playing) position = media.currentPosition }
    fun like(song: Song) {
        val id = song.id
        liked = if (id in liked) liked - id else liked + id
        prefs.edit().putStringSet("liked", liked).apply()
    }
    fun pickAccent(i: Int) { accent = i; prefs.edit().putInt("accent", i).apply() }
    fun release() = media.release()
}

class MainActivity : ComponentActivity() {
    private lateinit var player: Player
    private lateinit var spotify: Spotify
    private lateinit var premium: Premium
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = Player(applicationContext)
        spotify = Spotify(applicationContext)
        if (savedInstanceState == null) spotify.finish(intent?.data)
        spotify.load()
        premium = Premium(applicationContext)
        setContent {
            val base = Typography()
            MaterialTheme(
                colorScheme = darkColorScheme(primary = Accents[player.accent], onPrimary = Color.White, background = Night, surface = Night, surfaceContainer = Card, onSurface = Color.White),
                typography = base.copy(
                    bodyLarge = base.bodyLarge.copy(fontFamily = Figtree),
                    bodyMedium = base.bodyMedium.copy(fontFamily = Figtree),
                    bodySmall = base.bodySmall.copy(fontFamily = Figtree),
                    titleMedium = base.titleMedium.copy(fontFamily = Figtree),
                    labelLarge = base.labelLarge.copy(fontFamily = Figtree),
                    labelMedium = base.labelMedium.copy(fontFamily = Figtree)
                )
            ) {
                Surface(color = Night, contentColor = Color.White) { App(player, spotify, premium) }
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); spotify.finish(intent.data) }
    override fun onDestroy() { player.release(); super.onDestroy() }
}

@OptIn(ExperimentalTextApi::class)
val Figtree = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
        Font(R.font.figtree, weight = it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    }
)

val Tabs = listOf("Home" to Icons.Rounded.Home, "Library" to Icons.Rounded.LibraryMusic, "Settings" to Icons.Rounded.Settings)

@Composable
fun App(p: Player, sp: Spotify, pay: Premium) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var full by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { p.load() }
    LaunchedEffect(Unit) { while (true) { p.tick(); delay(500) } }

    if (!p.signedIn && !sp.connected) { Login(p, sp); return }
    val tabs = if (BuildConfig.DEMO) Tabs else Tabs + ("Spotify" to Icons.Rounded.QueueMusic) + ("Premium" to Icons.Rounded.Star)
    if (full && p.current != null) {
        BackHandler { full = false }
        NowPlaying(p) { full = false }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val wide = maxWidth >= 700.dp
        Column {
            Row(Modifier.weight(1f)) {
                if (wide) Sidebar(tabs, tab) { tab = it }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (tab) {
                        0 -> Home(p)
                        1 -> Library(p)
                        3 -> SpotifyPage(sp)
                        4 -> PremiumPage(pay, if (p.token != null) p.email else "")
                        else -> SettingsPage(p, sp, pay)
                    }
                }
            }
            p.current?.let { MiniPlayer(p, it, wide) { full = true } }
            if (!wide) NavigationBar(containerColor = Card, windowInsets = WindowInsets(0)) {
                tabs.forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, name) }, label = { Text(name) })
                }
            }
        }
    }
}

@Composable
fun Sidebar(tabs: List<Pair<String, ImageVector>>, tab: Int, pick: (Int) -> Unit) {
    Column(Modifier.width(220.dp).fillMaxHeight().background(Card).verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("SONIQ", fontWeight = FontWeight.Bold, letterSpacing = 3.sp, modifier = Modifier.padding(12.dp))
        tabs.forEachIndexed { i, (name, icon) ->
            val on = tab == i
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Raised else Color.Transparent).clickable { pick(i) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = if (on) MaterialTheme.colorScheme.primary else Muted)
                Spacer(Modifier.width(14.dp))
                Text(name, color = if (on) Color.White else Muted)
            }
        }
    }
}

@Composable
fun Title(text: String) {
    Column(Modifier.padding(16.dp)) {
        Text(text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Box(Modifier.padding(top = 4.dp).size(38.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
fun Section(text: String) = Text(text, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))

@Composable
fun Home(p: Player) {
    var likedOnly by rememberSaveable { mutableStateOf(false) }
    val liked = p.songs.filter { it.id in p.liked }
    val list = if (likedOnly) liked else p.songs.take(20)
    val shuffleAll = { if (p.songs.isNotEmpty()) { p.shuffle = true; p.play(p.songs.random()) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        item { Title("For you") }
        if (BuildConfig.DEMO) item { Text("Demo version · sample songs", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, bottom = 12.dp)) }
        if (p.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        if (!p.signedIn) item { Text("Spotify is connected. To play SONIQ songs, sign out in Settings and sign in with email.", color = Muted, modifier = Modifier.padding(16.dp)) }
        p.message?.let { item { Text(it, color = Muted, modifier = Modifier.padding(16.dp)) } }
        p.songs.firstOrNull()?.let { song ->
            item {
                Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Raised).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Art(song, Modifier.size(112.dp))
                    Column(Modifier.padding(start = 16.dp)) {
                        Text("JUST ADDED", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp)
                        Text(song.title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artist, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Button({ p.play(song) }, Modifier.padding(top = 8.dp)) { Icon(Icons.Rounded.PlayArrow, null); Text("Play") }
                    }
                }
            }
        }
        item { Section("Quick access") }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile("Recently added", Icons.Rounded.Schedule, Color(0xFF1565C0), Modifier.weight(1f)) { likedOnly = false }
                Tile("Liked songs", Icons.Rounded.Favorite, Color(0xFF00695C), Modifier.weight(1f)) { likedOnly = true }
                Tile("Shuffle all", Icons.Rounded.Shuffle, Color(0xFFAD1F3B), Modifier.weight(1f)) { shuffleAll() }
            }
        }
        if (p.songs.isNotEmpty()) {
            item { Section("Discover") }
            item {
                val picks = remember(p.songs) { p.songs.shuffled().take(12) }
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(picks) { song ->
                        Column(Modifier.width(140.dp).clickable { p.play(song) }) {
                            Art(song, Modifier.size(140.dp))
                            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            Text(song.artist, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item { Section(if (likedOnly) "Liked songs" else "Recently added") }
        if (list.isEmpty()) item { Text("No songs here yet.", color = Muted, modifier = Modifier.padding(16.dp)) }
        items(list) { SongRow(p, it) }
    }
}

@Composable
fun Tile(name: String, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(100.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(color, color.copy(alpha = .4f)))).clickable(onClick = onClick).padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Icon(icon, null)
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Library(p: Player) {
    var query by rememberSaveable { mutableStateOf("") }
    val list = p.songs.filter { it.title.contains(query, true) || it.artist.contains(query, true) }
    Column {
        Title("Your library")
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search songs or artists") }, leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = CircleShape, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Text("${list.size} songs", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize()) { itemsIndexed(list) { i, song -> SongRow(p, song, i + 1) } }
    }
}

val artCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

fun loadArt(song: Song, px: Int): Bitmap? {
    val key = "${song.id}:$px"
    artCache.get(key)?.let { return it }
    return runCatching {
        if (BuildConfig.DEMO) demoCover(song, px) else song.art?.let { address ->
            val bytes = URL(address).openStream().use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / px) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }.getOrNull()?.also { artCache.put(key, it) }
}

fun demoCover(song: Song, px: Int): Bitmap {
    val n = song.id.removePrefix("demo").toInt()
    val hue = (n * 47 % 360).toFloat()
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f, 0f, px.toFloat(), px.toFloat(),
        android.graphics.Color.HSVToColor(floatArrayOf(hue, .7f, .9f)),
        android.graphics.Color.HSVToColor(floatArrayOf((hue + 70) % 360, .8f, .3f)), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, px.toFloat(), px.toFloat(), paint)
    paint.shader = null
    paint.color = 0x40FFFFFF
    canvas.drawCircle(px * (.25f + n % 3 * .25f), px * .35f, px * .28f, paint)
    return bitmap
}

@Composable
fun rememberArt(song: Song, px: Int): Bitmap? {
    val art by produceState<Bitmap?>(null, song.id, px) {
        value = null
        value = withContext(Dispatchers.IO) { loadArt(song, px) }
    }
    return art
}

@Composable
fun Art(song: Song, modifier: Modifier, px: Int = 320) {
    val art = rememberArt(song, px)
    val shaped = modifier.clip(RoundedCornerShape(14.dp))
    if (art != null) Image(art.asImageBitmap(), null, shaped, contentScale = ContentScale.Crop)
    else Image(painterResource(R.drawable.ic_cd), null, shaped, contentScale = ContentScale.Crop)
}

@Composable
fun Names(song: Song, modifier: Modifier) {
    Column(modifier.padding(horizontal = 12.dp)) {
        Text(song.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(song.artist, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun LikeButton(p: Player, song: Song) = IconButton({ p.like(song) }) {
    val on = song.id in p.liked
    Icon(if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, "Like", tint = if (on) MaterialTheme.colorScheme.primary else Muted)
}

@Composable
fun SongRow(p: Player, song: Song, number: Int? = null) {
    val on = p.current?.id == song.id
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Raised else Color.Transparent).clickable { p.play(song) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (number != null) Text("%02d".format(number), color = if (on) MaterialTheme.colorScheme.primary else Muted, fontSize = 13.sp, modifier = Modifier.widthIn(min = 34.dp))
        Art(song, Modifier.size(50.dp), 160)
        Names(song, Modifier.weight(1f))
        Text(time(song.length), color = Muted, fontSize = 13.sp)
        LikeButton(p, song)
    }
}

fun progress(p: Player) = if (p.duration > 0) p.position.toFloat() / p.duration else 0f

@Composable
fun MiniPlayer(p: Player, song: Song, wide: Boolean, open: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(Raised).border(1.dp, Color.White.copy(alpha = .2f), RoundedCornerShape(40.dp)).clickable(onClick = open)) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(song, Modifier.size(48.dp), 160)
                Names(song, Modifier.weight(1f))
                if (wide) IconButton({ p.step(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous") }
                FilledIconButton({ p.toggle() }) { Icon(if (p.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play or pause") }
                IconButton({ p.step(1) }) { Icon(Icons.Rounded.SkipNext, "Next") }
            }
            LinearProgressIndicator(progress = { progress(p) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 30.dp).height(3.dp))
        }
    }
}

fun time(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

@Composable
fun NowPlaying(p: Player, close: () -> Unit) {
    val song = p.current ?: return
    val art = rememberArt(song, 720)
    // Average colour of the cover, darkened so white text stays readable
    val tint = remember(art) {
        art?.let {
            val c = Color(Bitmap.createScaledBitmap(it.copy(Bitmap.Config.ARGB_8888, false), 1, 1, true).getPixel(0, 0))
            Color(c.red * .5f, c.green * .5f, c.blue * .5f)
        } ?: Raised
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint, Night))).safeDrawingPadding()) {
        val wide = maxWidth > maxHeight
        val side = if (wide) minOf(maxHeight - 120.dp, maxWidth * .4f) else minOf(maxWidth - 48.dp, 360.dp)
        IconButton(close, Modifier.padding(8.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Close") }
        Text("NOW PLAYING", color = Muted, fontSize = 12.sp, letterSpacing = 2.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 22.dp))
        if (wide) {
            Row(Modifier.fillMaxSize().padding(start = 40.dp, end = 40.dp, top = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Art(song, Modifier.size(side), 720)
                Spacer(Modifier.width(40.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Controls(p, song) }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(top = 64.dp).verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Art(song, Modifier.size(side), 720)
                Spacer(Modifier.height(28.dp))
                Controls(p, song)
            }
        }
    }
}

@Composable
fun Controls(p: Player, song: Song) {
    val accent = MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically) { Names(song, Modifier.weight(1f)); LikeButton(p, song) }
    Slider(p.position.toFloat(), { p.seek(it.toInt()) }, valueRange = 0f..p.duration.coerceAtLeast(1).toFloat())
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(time(p.position), color = Muted, fontSize = 13.sp); Text(time(p.duration), color = Muted, fontSize = 13.sp)
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        OutlinedIconButton({ p.step(-1) }) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White) }
        OutlinedButton({ p.toggle() }, Modifier.height(52.dp).widthIn(min = 130.dp)) {
            Icon(if (p.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White)
            Spacer(Modifier.width(8.dp))
            Text(if (p.playing) "Pause" else "Play", color = Color.White)
        }
        OutlinedIconButton({ p.step(1) }) { Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White) }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton({ p.shuffle = !p.shuffle }, Modifier.weight(1f)) { Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (p.shuffle) accent else Muted) }
        OutlinedButton({ p.repeat = !p.repeat }, Modifier.weight(1f)) { Icon(Icons.Rounded.Repeat, "Repeat", tint = if (p.repeat) accent else Muted) }
    }
}

@Composable
fun SettingRow(name: String, icon: ImageVector, detail: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).clip(RoundedCornerShape(18.dp)).background(Card).clickable(enabled = onClick != null) { onClick?.invoke() }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Raised), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Muted) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name)
            Text(detail, color = Muted, fontSize = 13.sp)
        }
        if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
}

@Composable
fun SettingsPage(p: Player, sp: Spotify, pay: Premium) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Title("Settings")
        Section("Appearance")
        SettingRow("Accent colour", Icons.Rounded.Palette, "Pick a colour below")
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accents.forEachIndexed { i, c ->
                Box(Modifier.size(44.dp).clip(CircleShape).background(c).clickable { p.pickAccent(i) }, contentAlignment = Alignment.Center) {
                    if (i == p.accent) Icon(Icons.Rounded.Check, "Selected", tint = Color.White)
                }
            }
        }
        Section("Library")
        SettingRow("Reload songs", Icons.Rounded.Refresh, "${p.songs.size} songs") { p.load() }
        if (!BuildConfig.DEMO) {
            Section("Account")
            SettingRow("Sign out", Icons.Rounded.Person, "Sign out of SONIQ and Spotify") { sp.signOut(); pay.clear(); p.signOut() }
        }
        Section("System & About")
        SettingRow("SONIQ 0.2", Icons.Rounded.Info, if (BuildConfig.DEMO) "Demo with sample songs" else "Streams from your SONIQ server")
    }
}

@Composable
fun Login(p: Player, sp: Spotify) {
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf(p.server) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.ic_cd), null, Modifier.size(96.dp).clip(CircleShape))
            Text("SONIQ", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
            Text(if (create) "Create your account" else "Sign in to listen", color = Muted)
            if (BuildConfig.SERVER_URL.isBlank()) OutlinedTextField(address, { address = it }, label = { Text("Server address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            p.message?.let { Text(it, color = Color(0xFFFF8A8A)) }
            Button({ p.signIn(address, email, password, create) }, enabled = !p.busy && email.isNotBlank() && password.length >= 6, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (p.busy) "Please wait…" else if (create) "Create account" else "Sign in")
            }
            OutlinedButton({ sp.signIn(context) }, Modifier.fillMaxWidth().height(52.dp)) { Text("Continue with Spotify", color = Color.White) }
            sp.message?.let { Text(it, color = Muted) }
            TextButton({ create = !create; p.message = null }) { Text(if (create) "I already have an account" else "Create an account") }
        }
    }
}
