package com.auralis.music.playback

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * Resilient range-chunked stream reader synthesized from Mochy-Music's StreamRangeReader.
 *
 * Keeps logical playback byte position decoupled from individual 512KB HTTP requests so
 * YouTube CDN throttling, truncated bodies, or sudden socket resets transparently resume
 * from the exact byte offset without surfacing ERROR_CODE_IO_UNSPECIFIED to ExoPlayer.
 */
internal class StreamRangeReader(
    private val chunkBytes: Long,
    private val openRange: (position: Long, length: Long) -> Unit,
    private val readRange: (buffer: ByteArray, offset: Int, length: Int) -> Int,
    private val closeRange: () -> Unit
) {
    private companion object {
        const val MAX_READ_ATTEMPTS = 3
    }

    private var position = 0L
    private var remaining = 0L
    private var rangeRemaining = 0L
    private var opened = false

    fun open(start: Long, length: Long, total: Long): Long {
        position = start
        remaining = if (length < 0L) (total - start).coerceAtLeast(0L) else minOf(length, (total - start).coerceAtLeast(0L))
        if (remaining > 0L) openNext()
        return remaining
    }

    private fun openNext() {
        close()
        rangeRemaining = minOf(chunkBytes, remaining)
        opened = true
        openRange(position, rangeRemaining)
    }

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return -1
        repeat(MAX_READ_ATTEMPTS) { attempt ->
            if (rangeRemaining == 0L) openNext()
            val count = try {
                readRange(buffer, offset, minOf(length.toLong(), rangeRemaining).toInt())
            } catch (error: IOException) {
                if (attempt == MAX_READ_ATTEMPTS - 1 || !error.isResumable()) throw error
                -1
            }
            if (count >= 0) {
                position += count
                rangeRemaining -= count
                remaining -= count
                return count
            }
            // Force next chunk reopen from current exact logical byte offset
            rangeRemaining = 0L
        }
        throw EOFException("Stream truncated at byte $position with $remaining bytes remaining")
    }

    private fun IOException.isResumable(): Boolean {
        if (Thread.currentThread().isInterrupted) return false
        for (cause in generateSequence<Throwable>(this) { it.cause }) {
            when (cause) {
                is SocketTimeoutException,
                is EOFException,
                is ProtocolException,
                is SocketException -> return true
                is InterruptedIOException -> return false
            }
        }
        return false
    }

    fun close() {
        if (opened) {
            opened = false
            closeRange()
        }
    }
}
