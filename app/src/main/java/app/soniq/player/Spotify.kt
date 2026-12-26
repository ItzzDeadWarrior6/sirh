package app.soniq.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

data class SpotifyItem(val id: String, val name: String, val detail: String, val image: String?, val link: String)

private class SpotifyError(val code: Int) : Exception(code.toString())

// Login uses PKCE: the app never holds a client secret
class Spotify(context: Context) {
    private val prefs = context.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    var connected by mutableStateOf(prefs.contains("refresh"))
    var playlists by mutableStateOf(listOf<SpotifyItem>())
    var artists by mutableStateOf(listOf<SpotifyItem>())
    var opened by mutableStateOf<SpotifyItem?>(null)
    var tracks by mutableStateOf(listOf<SpotifyItem>())
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    private fun random(): String {
        val bytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun signIn(context: Context) {
        if (BuildConfig.SPOTIFY_CLIENT_ID.isBlank()) { message = "Spotify isn't set up in this build yet"; return }
        val verifier = random()
        val state = random()
        prefs.edit().putString("verifier", verifier).putString("state", state).apply()
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val url = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT)
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", "playlist-read-private playlist-read-collaborative user-follow-read")
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .build()
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url)) }.onFailure { message = "No browser found" }
    }

    // Called when the website sends the user back into the app
    fun finish(data: Uri?) {
        if (data?.host != "spotify") return
        val expected = prefs.getString("state", null) ?: return
        if (data.getQueryParameter("state") != expected) return
        val code = data.getQueryParameter("code")
        val verifier = prefs.getString("verifier", null)
        prefs.edit().remove("state").remove("verifier").apply()
        if (code == null || verifier == null) { message = "Spotify sign-in was cancelled"; return }
        run("Spotify sign-in failed") {
            token(mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to BuildConfig.SPOTIFY_REDIRECT, "code_verifier" to verifier))
            main.post { connected = true }
            fetch()
        }
    }

    fun load() { if (connected) run("Couldn't load Spotify. Is this account on the app's user list?") { fetch() } }

    fun open(playlist: SpotifyItem) {
        opened = playlist
        tracks = emptyList()
        run("Spotify only shows songs for playlists you own or collaborate on") {
            val found = pages("https://api.spotify.com/v1/playlists/${playlist.id}/items?limit=50", null) { row ->
                val t = row.optJSONObject("item") ?: row.optJSONObject("track") ?: return@pages null
                val album = t.optJSONObject("album")
                SpotifyItem(t.optString("id"), t.optString("name"), t.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: "",
                    image(album), t.optString("uri"))
            }
            main.post { if (opened == playlist) tracks = found }
        }
    }

    fun signOut() {
        prefs.edit().clear().apply()
        connected = false
        playlists = emptyList()
        artists = emptyList()
        opened = null
        message = null
    }

    private fun run(failure: String, work: () -> Unit) {
        busy = true
        message = null
        thread {
            val result = runCatching(work)
            main.post { busy = false; if (result.isFailure) message = failure }
        }
    }

    private fun fetch() {
        val lists = pages("https://api.spotify.com/v1/me/playlists?limit=50", null) { p ->
            SpotifyItem(p.getString("id"), p.getString("name"), p.optJSONObject("owner")?.optString("display_name") ?: "", image(p), p.getString("uri"))
        }
        val followed = pages("https://api.spotify.com/v1/me/following?type=artist&limit=50", "artists") { a ->
            SpotifyItem(a.getString("id"), a.getString("name"), "Artist", image(a), a.getString("uri"))
        }
        main.post { playlists = lists; artists = followed }
    }

    private fun image(o: JSONObject?) = o?.optJSONArray("images")?.optJSONObject(0)?.optString("url")

    private fun pages(start: String, wrapper: String?, read: (JSONObject) -> SpotifyItem?): List<SpotifyItem> {
        val found = mutableListOf<SpotifyItem>()
        var next: String? = start
        while (next != null && found.size < 500) {
            var page = JSONObject(get(next))
            if (wrapper != null) page = page.getJSONObject(wrapper)
            val rows = page.getJSONArray("items")
            for (i in 0 until rows.length()) rows.optJSONObject(i)?.let { row -> read(row)?.let { found += it } }
            next = if (page.isNull("next")) null else page.getString("next")
        }
        return found
    }

    private fun get(url: String, retry: Boolean = true): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Authorization", "Bearer ${prefs.getString("access", "")}")
        try {
            if (c.responseCode == 401 && retry) {
                token(mapOf("grant_type" to "refresh_token", "refresh_token" to prefs.getString("refresh", "")!!))
                return get(url, false)
            }
            if (c.responseCode != 200) throw SpotifyError(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun token(fields: Map<String, String>) {
        val body = (fields + ("client_id" to BuildConfig.SPOTIFY_CLIENT_ID)).entries.joinToString("&") { "${it.key}=${Uri.encode(it.value)}" }
        val c = URL("https://accounts.spotify.com/api/token").openConnection() as HttpURLConnection
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode != 200) throw SpotifyError(c.responseCode)
            val reply = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val edit = prefs.edit().putString("access", reply.getString("access_token"))
            if (reply.has("refresh_token")) edit.putString("refresh", reply.getString("refresh_token"))
            edit.apply()
        } finally { c.disconnect() }
    }
}

@Composable
fun SpotifyPage(s: Spotify) {
    val context = LocalContext.current
    val opened = s.opened
    fun openInSpotify(link: String) {
        val parts = link.split(":")
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }.onFailure {
            if (parts.size == 3) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/${parts[1]}/${parts[2]}"))) }
        }
    }
    if (opened != null) BackHandler { s.opened = null }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Title(opened?.name ?: "Spotify") }
        if (s.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        s.message?.let { item { Text(it, color = Muted, modifier = Modifier.padding(16.dp)) } }
        if (!s.connected) {
            item { Button({ s.signIn(context) }, Modifier.padding(16.dp)) { Text("Continue with Spotify") } }
        } else if (opened != null) {
            item { TextButton({ openInSpotify(opened.link) }, Modifier.padding(horizontal = 8.dp)) { Text("Play in Spotify") } }
            items(s.tracks) { SpotifyRow(it) { openInSpotify(it.link) } }
        } else {
            item { Section("Your playlists") }
            items(s.playlists) { SpotifyRow(it) { s.open(it) } }
            item { Section("Artists you follow") }
            items(s.artists) { SpotifyRow(it) { openInSpotify(it.link) } }
        }
    }
}

@Composable
fun SpotifyRow(item: SpotifyItem, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Art(Song("sp${item.id}", item.name, item.detail, Uri.EMPTY, 0, item.image), Modifier.size(52.dp), 160)
        Column(Modifier.padding(horizontal = 12.dp)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.detail, color = Muted, maxLines = 1)
        }
    }
}
