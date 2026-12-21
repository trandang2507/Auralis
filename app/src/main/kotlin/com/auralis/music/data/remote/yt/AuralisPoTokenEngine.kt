package com.auralis.music.data.remote.yt

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AuralisPoToken(
    val playerRequestPoToken: String,
    val streamingDataPoToken: String
)

/**
 * On-device Google BotGuard PoToken minter using a hidden Android WebView + assets/po_token.html.
 * Unlocks full-length, non-403 YouTube Music streaming (WEB_REMIX / TVHTML5_SIMPLY) on Android devices.
 */
class AuralisPoTokenEngine(
    private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val lock = Mutex()
    private val webViewSupported by lazy { runCatching { CookieManager.getInstance() }.isSuccess }
    @Volatile private var webViewBroken = false

    private var cachedSessionId: String? = null
    private var cachedStreamingPot: String? = null
    private var activeWebView: BotGuardWebView? = null

    suspend fun getWebClientPoToken(videoId: String, sessionId: String): AuralisPoToken? {
        if (!webViewSupported || webViewBroken || sessionId.isBlank()) return null
        return try {
            withTimeout(10_000L) {
                mintInternal(videoId, sessionId, forceRecreate = false)
            }
        } catch (_: TimeoutCancellationException) {
            clear()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun clear() {
        lock.withLock {
            runCatching {
                withContext(Dispatchers.Main) { activeWebView?.close() }
            }
            activeWebView = null
            cachedStreamingPot = null
            cachedSessionId = null
        }
    }

    private suspend fun mintInternal(
        videoId: String,
        sessionId: String,
        forceRecreate: Boolean
    ): AuralisPoToken {
        val (wv, sessionPot, recreated) = lock.withLock {
            val needNew = forceRecreate ||
                activeWebView == null ||
                activeWebView!!.isExpired ||
                activeWebView!!.isDead ||
                cachedSessionId != sessionId

            if (needNew) {
                withContext(Dispatchers.Main) { activeWebView?.close() }
                activeWebView = null
                cachedStreamingPot = null
                cachedSessionId = null

                val created = BotGuardWebView.create(context.applicationContext, okHttpClient)
                val mintedSessionPot = try {
                    created.mintToken(sessionId)
                } catch (t: Throwable) {
                    runCatching { created.close() }
                    throw t
                }
                activeWebView = created
                cachedStreamingPot = mintedSessionPot
                cachedSessionId = sessionId
            }
            Triple(activeWebView!!, cachedStreamingPot!!, needNew)
        }

        val contentPot = try {
            wv.mintToken(videoId)
        } catch (t: Throwable) {
            if (recreated) throw t
            return mintInternal(videoId, sessionId, forceRecreate = true)
        }

        return AuralisPoToken(
            playerRequestPoToken = sessionPot,
            streamingDataPoToken = contentPot
        )
    }

    private class BotGuardWebView private constructor(
        context: Context,
        private val httpClient: OkHttpClient,
        private val initCont: Continuation<BotGuardWebView>
    ) {
        private val webView = WebView(context)
        private val scope = MainScope()
        private val initResumed = AtomicBoolean(false)
        @Volatile private var closed = false
        @Volatile var isDead = false
            private set

        private val pendingTokens = Collections.synchronizedMap(HashMap<String, Continuation<String>>())
        private val counter = AtomicLong(0L)
        private lateinit var expiresAt: Instant

        private val errorHandler = CoroutineExceptionHandler { _, t ->
            failInit(t)
        }

        val isExpired: Boolean
            get() = !::expiresAt.isInitialized || Instant.now().isAfter(expiresAt)

        init {
            val s = webView.settings
            @Suppress("SetJavaScriptEnabled")
            s.javaScriptEnabled = true
            s.userAgentString = USER_AGENT
            s.blockNetworkLoads = true

            webView.addJavascriptInterface(this, JS_BRIDGE)
            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    val msg = m.message()
                    if (msg.contains("Uncaught")) {
                        isDead = true
                        val err = IllegalStateException("BotGuard JS error: $msg")
                        if (!initResumed.get()) failInit(err)
                        failAllPending(err)
                    }
                    return super.onConsoleMessage(m)
                }
            }
            webView.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    isDead = true
                    val err = IllegalStateException("BotGuard WebView renderer gone")
                    failInit(err)
                    failAllPending(err)
                    return true
                }
            }
        }

        fun start() {
            scope.launch(errorHandler) {
                val html = withContext(Dispatchers.IO) {
                    webView.context.assets.open("po_token.html").bufferedReader().use { it.readText() }
                }
                val patched = html.replaceFirst("</script>", "\n$JS_BRIDGE.downloadAndRunBotguard()</script>")
                webView.loadDataWithBaseURL("https://www.youtube.com", patched, "text/html", "utf-8", null)
            }
        }

        @JavascriptInterface
        fun downloadAndRunBotguard() {
            postBotguard(
                "https://www.youtube.com/api/jnn/v1/Create",
                """[ "$REQUEST_KEY" ]"""
            ) { body ->
                val parsedChallenge = parseChallengeData(body)
                webView.evaluateJavascript(
                    """try {
                        data = $parsedChallenge
                        runBotGuard(data).then(function(result) {
                            this.webPoSignalOutput = result.webPoSignalOutput
                            $JS_BRIDGE.onRunBotguardResult(result.botguardResponse)
                        }, function(err) {
                            $JS_BRIDGE.onJsInitError(String(err))
                        })
                    } catch (err) {
                        $JS_BRIDGE.onJsInitError(String(err))
                    }""",
                    null
                )
            }
        }

        @JavascriptInterface
        fun onRunBotguardResult(botguardResponse: String) {
            postBotguard(
                "https://www.youtube.com/api/jnn/v1/GenerateIT",
                """[ "$REQUEST_KEY", "$botguardResponse" ]"""
            ) { body ->
                val (integrityU8, ttlSec) = parseIntegrityTokenData(body)
                expiresAt = Instant.now().plusSeconds(ttlSec).minus(10, ChronoUnit.MINUTES)
                webView.evaluateJavascript(
                    """try {
                        this.integrityToken = $integrityU8
                        createPoTokenMinter(webPoSignalOutput, integrityToken).then(function() {
                            $JS_BRIDGE.onMinterCreated()
                        }).catch(function(err) {
                            $JS_BRIDGE.onJsInitError(String(err))
                        })
                    } catch (err) {
                        $JS_BRIDGE.onJsInitError(String(err))
                    }""",
                    null
                )
            }
        }

        @JavascriptInterface
        fun onMinterCreated() {
            if (initResumed.compareAndSet(false, true)) {
                initCont.resume(this)
            }
        }

        @JavascriptInterface
        fun onJsInitError(error: String) {
            failInit(IllegalStateException(error))
        }

        suspend fun mintToken(identifier: String): String {
            if (isDead || closed) throw IllegalStateException("BotGuard WebView closed")
            val reqKey = "$identifier#${counter.incrementAndGet()}"
            return try {
                withTimeout(8_000L) {
                    withContext(Dispatchers.Main) {
                        suspendCancellableCoroutine { cont ->
                            pendingTokens[reqKey] = cont
                            val u8 = stringToU8(identifier)
                            webView.evaluateJavascript(
                                """(function() {
                                    var rk = "$reqKey";
                                    try {
                                        var idU8 = $u8;
                                        obtainPoToken(idU8).then(function(tokU8) {
                                            $JS_BRIDGE.onTokenResult(rk, tokU8.join(","));
                                        }).catch(function(e) {
                                            $JS_BRIDGE.onTokenError(rk, String(e));
                                        });
                                    } catch (e) {
                                        $JS_BRIDGE.onTokenError(rk, String(e));
                                    }
                                })()""",
                                null
                            )
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                isDead = true
                pendingTokens.remove(reqKey)
                throw e
            }
        }

        @JavascriptInterface
        fun onTokenResult(reqKey: String, poTokenU8: String) {
            val cont = pendingTokens.remove(reqKey) ?: return
            runCatching { u8ToBase64(poTokenU8) }
                .onSuccess { cont.resume(it) }
                .onFailure { cont.resumeWithException(it) }
        }

        @JavascriptInterface
        fun onTokenError(reqKey: String, error: String) {
            pendingTokens.remove(reqKey)?.resumeWithException(IllegalStateException(error))
        }

        private fun postBotguard(url: String, body: String, onSuccess: (String) -> Unit) {
            scope.launch(errorHandler) {
                val req = Request.Builder()
                    .url(url)
                    .post(body.toRequestBody())
                    .headers(
                        mapOf(
                            "User-Agent" to USER_AGENT,
                            "Accept" to "application/json",
                            "Content-Type" to "application/json+protobuf",
                            "x-goog-api-key" to GOOGLE_API_KEY,
                            "x-user-agent" to "grpc-web-javascript/0.1"
                        ).toHeaders()
                    )
                    .build()

                val respBody = withContext(Dispatchers.IO) {
                    httpClient.newCall(req).execute().use { r ->
                        if (r.code == 200) r.body?.string() else null
                    }
                }
                if (respBody.isNullOrEmpty()) {
                    failInit(IllegalStateException("BotGuard HTTP failure"))
                } else {
                    onSuccess(respBody)
                }
            }
        }

        private fun failInit(t: Throwable) {
            close()
            if (initResumed.compareAndSet(false, true)) {
                runCatching { initCont.resumeWithException(t) }
            }
        }

        private fun failAllPending(t: Throwable) {
            val copy = synchronized(pendingTokens) {
                val m = pendingTokens.toMap()
                pendingTokens.clear()
                m
            }
            copy.values.forEach { runCatching { it.resumeWithException(t) } }
        }

        fun close() {
            if (closed) return
            closed = true
            scope.cancel()
            val destroy = {
                runCatching {
                    webView.clearHistory()
                    webView.clearCache(true)
                    webView.loadUrl("about:blank")
                    webView.onPause()
                    webView.removeAllViews()
                    webView.destroy()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) destroy()
            else Handler(Looper.getMainLooper()).post { destroy() }
        }

        companion object {
            private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
            private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
            private const val USER_AGENT =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
            private const val JS_BRIDGE = "AuralisPoTokenBridge"

            suspend fun create(context: Context, httpClient: OkHttpClient): BotGuardWebView {
                var instance: BotGuardWebView? = null
                return try {
                    withTimeout(20_000L) {
                        withContext(Dispatchers.Main) {
                            suspendCancellableCoroutine { cont ->
                                val wv = BotGuardWebView(context, httpClient, cont)
                                instance = wv
                                wv.start()
                            }
                        }
                    }
                } catch (e: Throwable) {
                    withContext(NonCancellable + Dispatchers.Main) {
                        instance?.initResumed?.set(true)
                        instance?.close()
                    }
                    throw e
                }
            }

            private fun parseChallengeData(raw: String): String {
                val scrambled = Json.parseToJsonElement(raw).jsonArray
                val data = if (scrambled.size > 1 && scrambled[1].jsonPrimitive.isString) {
                    val descrambled = decodeBase64Url(scrambled[1].jsonPrimitive.content)
                        .map { (it + 97).toByte() }
                        .toByteArray()
                        .decodeToString()
                    Json.parseToJsonElement(descrambled).jsonArray
                } else {
                    scrambled[0].jsonArray
                }
                val safeScript = data[1].takeIf { it !is JsonNull }?.jsonArray?.find { it.jsonPrimitive.isString }
                val trustedUrl = data[2].takeIf { it !is JsonNull }?.jsonArray?.find { it.jsonPrimitive.isString }
                return Json.encodeToString(
                    JsonObject.serializer(),
                    JsonObject(
                        mapOf(
                            "messageId" to JsonPrimitive(data[0].jsonPrimitive.content),
                            "interpreterJavascript" to JsonObject(
                                mapOf(
                                    "privateDoNotAccessOrElseSafeScriptWrappedValue" to (safeScript ?: JsonNull),
                                    "privateDoNotAccessOrElseTrustedResourceUrlWrappedValue" to (trustedUrl ?: JsonNull)
                                )
                            ),
                            "interpreterHash" to JsonPrimitive(data[3].jsonPrimitive.content),
                            "program" to JsonPrimitive(data[4].jsonPrimitive.content),
                            "globalName" to JsonPrimitive(data[5].jsonPrimitive.content),
                            "clientExperimentsStateBlob" to JsonPrimitive(data[7].jsonPrimitive.content)
                        )
                    )
                )
            }

            private fun parseIntegrityTokenData(raw: String): Pair<String, Long> {
                val arr = Json.parseToJsonElement(raw).jsonArray
                val u8 = bytesToJsUint8Array(decodeBase64Url(arr[0].jsonPrimitive.content))
                return u8 to arr[1].jsonPrimitive.long
            }

            private fun stringToU8(str: String): String = bytesToJsUint8Array(str.toByteArray())

            private fun bytesToJsUint8Array(bytes: ByteArray): String =
                "new Uint8Array([" + bytes.joinToString(",") { it.toUByte().toString() } + "])"

            private fun decodeBase64Url(b64: String): ByteArray {
                val norm = b64.replace('-', '+').replace('_', '/').replace('.', '=')
                return norm.decodeBase64()?.toByteArray() ?: throw IllegalStateException("Bad base64")
            }

            private fun u8ToBase64(commaNums: String): String =
                commaNums.split(",")
                    .map { it.toUByte().toByte() }
                    .toByteArray()
                    .toByteString()
                    .base64()
                    .replace("+", "-")
                    .replace("/", "_")
        }
    }
}
