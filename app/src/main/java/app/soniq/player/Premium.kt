package app.soniq.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

// The server decides what is paid; the app only shows it
class Premium(context: Context) {
    private val prefs = context.getSharedPreferences("premium", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    var checkout by mutableStateOf<String?>(null)
    var order by mutableStateOf(prefs.getString("order", null))
    var until by mutableLongStateOf(prefs.getLong("until", 0))
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    private fun call(path: String, body: JSONObject? = null): JSONObject {
        val c = URL(BuildConfig.PAYMENTS_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 25000
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val reply = JSONObject(stream.bufferedReader().use { it.readText() })
            if (c.responseCode !in 200..299) error(reply.optString("error", "Payment server error"))
            return reply
        } finally { c.disconnect() }
    }

    fun buy(email: String, method: String) {
        if (BuildConfig.PAYMENTS_URL.isBlank()) { message = "Payments aren't set up in this build yet"; return }
        busy = true
        message = null
        thread {
            val result = runCatching { call("/checkout", JSONObject().put("email", email).put("method", method)) }
            main.post {
                busy = false
                result.onSuccess {
                    order = it.getString("order")
                    prefs.edit().putString("order", order).apply()
                    checkout = it.getString("url")
                }.onFailure { message = it.message ?: "Couldn't start the payment" }
            }
        }
    }

    fun refresh() {
        val id = order ?: return
        thread {
            val reply = runCatching { call("/status?order=${Uri.encode(id)}") }.getOrNull() ?: return@thread
            if (reply.optBoolean("paid")) main.post {
                if (order != id) return@post
                until = reply.getLong("until")
                order = null
                checkout = null
                message = "Payment received"
                prefs.edit().putLong("until", until).remove("order").apply()
            }
        }
    }

    fun clear() {
        prefs.edit().clear().apply()
        order = null
        checkout = null
        until = 0
        message = null
    }
}

@Composable
fun PremiumPage(pay: Premium, email: String) {
    LaunchedEffect(pay.order) { while (pay.order != null) { pay.refresh(); delay(5000) } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Title("Premium")
        val active = pay.until > System.currentTimeMillis()
        Text(if (active) "Active until ${DateFormat.getDateInstance().format(Date(pay.until))}" else "30 days of SONIQ Premium", color = Muted, modifier = Modifier.padding(16.dp))
        if (email.isBlank()) Text("Sign out and sign in with email to buy Premium.", color = Muted, modifier = Modifier.padding(16.dp))
        else {
            Button({ pay.buy(email, "upi") }, enabled = !pay.busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(52.dp)) { Text("Pay with UPI") }
            OutlinedButton({ pay.buy(email, "crypto") }, enabled = !pay.busy, modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp)) { Text("Pay with crypto", color = Color.White) }
        }
        if (pay.busy || pay.order != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        if (pay.order != null) Text("Waiting for payment confirmation…", color = Muted, modifier = Modifier.padding(horizontal = 16.dp))
        pay.message?.let { Text(it, color = Muted, modifier = Modifier.padding(16.dp)) }
    }
    pay.checkout?.let { Checkout(it) { pay.checkout = null } }
}

// Payment page shown inside the app; UPI and wallet links open their own apps
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Checkout(url: String, close: () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Night) {
            Column(Modifier.safeDrawingPadding()) {
                TextButton(close) { Text("Close payment") }
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val target = request.url
                                if (target.scheme == "https") return false
                                runCatching {
                                    val intent = if (target.scheme == "intent") Intent.parseUri(target.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, target)
                                    intent.addCategory(Intent.CATEGORY_BROWSABLE)
                                    intent.component = null
                                    intent.selector = null
                                    context.startActivity(intent)
                                }
                                return true
                            }
                        }
                        loadUrl(url)
                    }
                }, onRelease = { it.destroy() })
            }
        }
    }
}
