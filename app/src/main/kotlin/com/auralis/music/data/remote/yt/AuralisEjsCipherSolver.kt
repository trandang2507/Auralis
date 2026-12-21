package com.auralis.music.data.remote.yt

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device AST-based YouTube signature & n-parameter cipher solver using
 * bundled meriyah.js + astring.js + yt.solver.core.js in a hidden WebView.
 */
class AuralisEjsCipherSolver(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val mutex = Mutex()
    private var activeWebView: SolverWebView? = null
    private var activeHash: String? = null
    @Volatile private var cachedPlayerJs: Pair<String, String>? = null
    @Volatile private var cachedPlayerAtMs: Long = 0L
    @Volatile private var cachedSts: Pair<String, Int>? = null

    companion object {
        private const val IFRAME_API = "https://www.youtube.com/iframe_api"
        private const val PLAYER_TEMPLATE = "https://www.youtube.com/s/player/%s/player_ias.vflset/en_GB/base.js"
        private const val TTL_MS = 6L * 60L * 60L * 1000L
        private val HASH_REGEX = Regex("""\\?/s\\?/player\\?/([a-zA-Z0-9_-]+)\\?/""")
        private val STS_REGEX = Regex("""signatureTimestamp[=:](\d+)""")
    }

    suspend fun getSignatureTimestamp(): Int? {
        val (js, hash) = getPlayerJs() ?: return null
        cachedSts?.let { (h, sts) -> if (h == hash) return sts }
        val sts = STS_REGEX.find(js)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (sts != null) cachedSts = hash to sts
        return sts
    }

    suspend fun deobfuscateSignatureCipher(signatureCipher: String): String? = mutex.withLock {
        val params = parseQueryParams(signatureCipher)
        val s = params["s"] ?: return@withLock null
        val sp = params["sp"] ?: "sig"
        val baseUrl = params["url"] ?: return@withLock null

        val solver = getOrCreateSolver() ?: return@withLock null
        if (!solver.sigReady) return@withLock null
        val decodedSig = runCatching { solver.solveSig(s) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@withLock null
        val sep = if ('?' in baseUrl) '&' else '?'
        "$baseUrl$sep$sp=${URLEncoder.encode(decodedSig, "UTF-8")}"
    }

    suspend fun transformNParam(url: String): String = mutex.withLock {
        val match = Regex("""[?&]n=([^&]+)""").find(url) ?: return@withLock url
        val nVal = Uri.decode(match.groupValues[1])
        val solver = getOrCreateSolver() ?: return@withLock url
        if (!solver.nReady) return@withLock url
        val solved = runCatching { solver.solveN(nVal) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return@withLock url
        url.replaceFirst(Regex("""([?&])n=[^&]+"""), "$1n=${URLEncoder.encode(solved, "UTF-8")}")
    }

    suspend fun prewarm() {
        mutex.withLock {
            runCatching { getOrCreateSolver() }
        }
    }

    private suspend fun getOrCreateSolver(): SolverWebView? {
        val (playerJs, hash) = getPlayerJs() ?: return null
        activeWebView?.let { existing ->
            if (activeHash == hash) return existing
            withContext(Dispatchers.Main + NonCancellable) { existing.close() }
            activeWebView = null
        }
        return try {
            withTimeout(15_000L) {
                SolverWebView.create(context.applicationContext, playerJs)
            }.also {
                activeWebView = it
                activeHash = hash
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun getPlayerJs(): Pair<String, String>? = withContext(Dispatchers.IO) {
        cachedPlayerJs?.let {
            if (System.currentTimeMillis() - cachedPlayerAtMs < TTL_MS) return@withContext it
        }
        val cacheDir = File(context.cacheDir, "auralis_player_js").apply { mkdirs() }
        val metaFile = File(cacheDir, "meta.txt")
        if (metaFile.exists()) {
            val parts = metaFile.readText().split("\n")
            val h = parts.getOrNull(0).orEmpty()
            val ts = parts.getOrNull(1)?.toLongOrNull() ?: 0L
            val jsFile = File(cacheDir, "player_$h.js")
            if (h.isNotBlank() && System.currentTimeMillis() - ts < TTL_MS && jsFile.exists()) {
                val pair = jsFile.readText() to h
                cachedPlayerJs = pair
                cachedPlayerAtMs = ts
                return@withContext pair
            }
        }

        val iframeBody = runCatching {
            okHttpClient.newCall(
                Request.Builder().url(IFRAME_API).header("User-Agent", "Mozilla/5.0").build()
            ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: return@withContext null

        val hash = HASH_REGEX.find(iframeBody)?.groupValues?.getOrNull(1) ?: return@withContext null
        val js = runCatching {
            okHttpClient.newCall(
                Request.Builder().url(PLAYER_TEMPLATE.format(hash)).header("User-Agent", "Mozilla/5.0").build()
            ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: return@withContext null

        runCatching {
            cacheDir.listFiles()?.forEach { it.delete() }
            File(cacheDir, "player_$hash.js").writeText(js)
            metaFile.writeText("$hash\n${System.currentTimeMillis()}")
        }
        val pair = js to hash
        cachedPlayerJs = pair
        cachedPlayerAtMs = System.currentTimeMillis()
        pair
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                out[Uri.decode(pair.substring(0, idx))] = Uri.decode(pair.substring(idx + 1))
            }
        }
        return out
    }

    private class SolverWebView private constructor(
        context: Context,
        private val playerJs: String,
        private val initCont: Continuation<SolverWebView>
    ) {
        private val webView = WebView(context)
        private var pendingCont: Continuation<String>? = null
        @Volatile var sigReady = false
            private set
        @Volatile var nReady = false
            private set

        init {
            val s = webView.settings
            @Suppress("SetJavaScriptEnabled")
            s.javaScriptEnabled = true
            s.allowFileAccess = true
            @Suppress("DEPRECATION")
            s.allowFileAccessFromFileURLs = true
            s.blockNetworkLoads = true
            webView.addJavascriptInterface(this, "AuralisEjsBridge")
        }

        fun load() {
            val dir = File(webView.context.cacheDir, "auralis_ejs_assets").apply { mkdirs() }
            val am = webView.context.assets
            for (f in listOf("meriyah.js", "astring.js", "yt.solver.core.js")) {
                val target = File(dir, f)
                if (!target.exists() || target.length() == 0L) {
                    am.open("solver/$f").use { inp -> target.outputStream().use { inp.copyTo(it) } }
                }
            }
            File(dir, "player.js").writeText(playerJs)

            val html = """<!DOCTYPE html><html><head>
<script src="meriyah.js"></script>
<script src="astring.js"></script>
<script>
function require(name) {
  if (name === 'meriyah') return meriyah;
  if (name === 'astring') return astring;
  throw new Error('Unknown: ' + name);
}
</script>
<script src="yt.solver.core.js"></script>
<script>
var _sigFn = null, _nFn = null;
function initSolver() {
  try {
    var xhr = new XMLHttpRequest();
    xhr.open('GET', 'player.js', true);
    xhr.onload = function() {
      try {
        var code = xhr.responseText;
        var jscFn = typeof jsc === 'function' ? jsc : jsc.default;
        var res = jscFn({ type: 'player', player: code, requests: [], output_preprocessed: true });
        if (res.type === 'error') { AuralisEjsBridge.onInitErr(String(res.error)); return; }
        var obj = { n: null, sig: null };
        (new Function('_result', res.preprocessed_player))(obj);
        _sigFn = obj.sig;
        _nFn = obj.n;
        AuralisEjsBridge.onReady((typeof _sigFn === 'function').toString(), (typeof _nFn === 'function').toString());
      } catch (e) { AuralisEjsBridge.onInitErr(String(e)); }
    };
    xhr.onerror = function() { AuralisEjsBridge.onInitErr('XHR failed'); };
    xhr.send();
  } catch (e) { AuralisEjsBridge.onInitErr(String(e)); }
}
function solveSig(v) {
  try { AuralisEjsBridge.onResult(String(_sigFn(v))); } catch (e) { AuralisEjsBridge.onErr(String(e)); }
}
function solveN(v) {
  try { AuralisEjsBridge.onResult(String(_nFn(v))); } catch (e) { AuralisEjsBridge.onErr(String(e)); }
}
</script></head><body onload="initSolver()"></body></html>"""

            webView.loadDataWithBaseURL("file://${dir.absolutePath}/", html, "text/html", "utf-8", null)
        }

        @JavascriptInterface
        fun onReady(sigOk: String, nOk: String) {
            sigReady = sigOk == "true"
            nReady = nOk == "true"
            initCont.resume(this)
        }

        @JavascriptInterface
        fun onInitErr(err: String) {
            initCont.resumeWithException(IllegalStateException(err))
        }

        @JavascriptInterface
        fun onResult(res: String) {
            pendingCont?.resume(res)
            pendingCont = null
        }

        @JavascriptInterface
        fun onErr(err: String) {
            pendingCont?.resumeWithException(IllegalStateException(err))
            pendingCont = null
        }

        suspend fun solveSig(sig: String): String = evalCall("solveSig", sig)
        suspend fun solveN(n: String): String = evalCall("solveN", n)

        private suspend fun evalCall(fn: String, value: String): String {
            val escaped = value.replace("\\", "\\\\").replace("'", "\\'")
            return withTimeout(6_000L) {
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        pendingCont = cont
                        webView.evaluateJavascript("$fn('$escaped')", null)
                    }
                }
            }
        }

        fun close() {
            val destroy = {
                runCatching {
                    webView.loadUrl("about:blank")
                    webView.destroy()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) destroy()
            else Handler(Looper.getMainLooper()).post { destroy() }
        }

        companion object {
            suspend fun create(context: Context, playerJs: String): SolverWebView =
                withContext(Dispatchers.Main) {
                    suspendCancellableCoroutine { cont ->
                        val wv = SolverWebView(context, playerJs, cont)
                        wv.load()
                    }
                }
        }
    }
}
