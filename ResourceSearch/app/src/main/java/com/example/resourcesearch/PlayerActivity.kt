package com.example.resourcesearch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

class PlayerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra("url").orEmpty()
        val title = intent.getStringExtra("title").orEmpty()
        val headers = parseHeaders(intent.getStringExtra("headers"))

        setContent {
            MaterialTheme {
                PlayerScreen(
                    url = url,
                    title = title,
                    headers = headers,
                    onBack = { finish() }
                )
            }
        }
    }

    private fun parseHeaders(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = mutableMapOf<String, String>()
        try {
            val o = JSONObject(raw)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = o.optString(k)
            }
        } catch (_: Exception) {}
        return out
    }

    companion object {
        fun start(
            ctx: Context,
            url: String,
            title: String = "",
            headers: Map<String, String> = emptyMap()
        ) {
            if (url.isBlank()) return
            val i = Intent(ctx, PlayerActivity::class.java).apply {
                putExtra("url", url)
                putExtra("title", title)
                if (headers.isNotEmpty()) {
                    putExtra("headers", JSONObject(headers).toString())
                }
            }
            ctx.startActivity(i)
        }
    }
}

@Composable
private fun PlayerScreen(
    url: String,
    title: String,
    headers: Map<String, String>,
    onBack: () -> Unit
) {
    val isDirect = isDirectVideoUrl(url)
    var useWeb by remember { mutableStateOf(!isDirect) }
    var playUrl by remember { mutableStateOf(url) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title.ifBlank { "播放" }, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = {
                    if (useWeb) {
                        useWeb = false
                    } else {
                        playUrl = url
                        useWeb = true
                    }
                }) {
                    Text(if (useWeb) "切原生播放" else "切网页播放")
                }
                Button(onClick = onBack) { Text("关闭") }
            }
        }

        if (useWeb) {
            WebPlayer(
                url = playUrl,
                onStreamFound = { found ->
                    playUrl = found
                    useWeb = false
                }
            )
        } else {
            NativePlayer(url = playUrl, headers = headers)
        }
    }
}

private fun isDirectVideoUrl(url: String): Boolean {
    val u = url.lowercase()
    return u.contains(".m3u8") || u.contains(".mp4") ||
        u.contains(".webm") || u.contains(".flv")
}

@Composable
private fun NativePlayer(url: String, headers: Map<String, String>) {
    val ctx = LocalContext.current
    val player = remember(url, headers) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        if (headers.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(headers)
        }
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    AndroidView(
        factory = { c ->
            PlayerView(c).apply {
                this.player = player
                useController = true
            }
        },
        update = { view -> view.player = player },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun WebPlayer(url: String, onStreamFound: (String) -> Unit) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val captured = remember { AtomicBoolean(false) }
    val webViewRef = remember { arrayOfNulls<WebView>(1) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef[0]?.destroy()
            webViewRef[0] = null
        }
    }

    AndroidView(
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val u = request?.url?.toString().orEmpty()
                        if (isDirectVideoUrl(u) && captured.compareAndSet(false, true)) {
                            mainHandler.post {
                                if (u.isNotBlank()) onStreamFound(u)
                            }
                        }
                        return super.shouldInterceptRequest(view, request)
                    }
                }
                webChromeClient = WebChromeClient()
                webViewRef[0] = this
                loadUrl(url)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}
