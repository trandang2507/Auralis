package com.auralis.music.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient

/**
 * Mochy-inspired ChunkedRangeDataSource wrapping Media3's native OkHttpDataSource.
 *
 * Key upgrades over v1.1/v1.2:
 * 1. Automatically fetches ALL `googlevideo.com` URLs in 512KB bounded HTTP Ranges
 *    (defeating YouTube CDN throttling, 1MB caps, and abrupt TCP connection resets!).
 * 2. Uses [StreamRangeReader] to silently retry transient Socket/EOF/Protocol drops up to 3x
 *    from the exact byte offset instead of crashing ExoPlayer with ERROR_CODE_IO_UNSPECIFIED.
 * 3. Preserves native Media3 [HttpDataSource.InvalidResponseCodeException] so HTTP 403/410
 *    always surfaces cleanly as ERROR_CODE_IO_BAD_HTTP_STATUS for immediate multi-client recovery.
 */
@OptIn(UnstableApi::class)
class ChunkedRangeDataSource(
    private val upstream: DataSource,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
) : DataSource {

    companion object {
        const val HEADER_BOUNDED_RANGE = "X-Auralis-Bounded-Range"
        const val HEADER_CONTENT_LENGTH = "X-Auralis-Content-Length"
        const val DEFAULT_CHUNK_BYTES = 512L * 1024L

        internal fun extractTotalLength(uri: Uri, headerLength: Long?): Long? {
            val isGoogleVideo = uri.isHierarchical &&
                (uri.host == "googlevideo.com" || uri.host?.endsWith(".googlevideo.com") == true)
            if (!isGoogleVideo && headerLength == null) return null

            val fromQuery = runCatching {
                uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
            }.getOrNull()
            return fromQuery ?: headerLength?.takeIf { it > 0L }
        }
    }

    private var cleanBaseSpec: DataSpec? = null
    private var passthrough = false

    private val rangeReader = StreamRangeReader(
        chunkBytes = chunkSizeBytes,
        openRange = { position, length ->
            val spec = checkNotNull(cleanBaseSpec)
                .buildUpon()
                .setPosition(position)
                .setLength(length)
                .build()
            upstream.open(spec)
        },
        readRange = upstream::read,
        closeRange = upstream::close
    )

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val headers = dataSpec.httpRequestHeaders.toMutableMap()
        val forcedBounded = headers.remove(HEADER_BOUNDED_RANGE) == "1"
        val headerContentLength = headers.remove(HEADER_CONTENT_LENGTH)?.toLongOrNull()

        val strippedSpec = dataSpec.buildUpon()
            .setHttpRequestHeaders(headers)
            .build()
        cleanBaseSpec = strippedSpec

        val totalLength = extractTotalLength(
            uri = strippedSpec.uri,
            headerLength = if (forcedBounded || isGoogleVideo(strippedSpec.uri)) headerContentLength else null
        )

        if (totalLength == null || strippedSpec.position >= totalLength) {
            passthrough = true
            return upstream.open(strippedSpec)
        }

        passthrough = false
        return rangeReader.open(strippedSpec.position, strippedSpec.length, totalLength)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return if (passthrough) {
            upstream.read(buffer, offset, length)
        } else {
            val n = rangeReader.read(buffer, offset, length)
            if (n < 0) C.RESULT_END_OF_INPUT else n
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: cleanBaseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        try {
            if (passthrough) upstream.close() else rangeReader.close()
        } finally {
            cleanBaseSpec = null
            passthrough = false
        }
    }

    private fun isGoogleVideo(uri: Uri): Boolean =
        uri.isHierarchical && (uri.host == "googlevideo.com" || uri.host?.endsWith(".googlevideo.com") == true)

    class Factory(
        private val okHttpClient: OkHttpClient,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
    ) : DataSource.Factory {
        private val okHttpFactory = OkHttpDataSource.Factory(okHttpClient)
        override fun createDataSource(): DataSource =
            ChunkedRangeDataSource(okHttpFactory.createDataSource(), chunkSizeBytes)
    }
}
