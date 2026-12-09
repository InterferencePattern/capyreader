package com.capyreader.app.ui.articles.audio.speech

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.capyreader.app.common.SPOKEN_ARTICLE_SCHEME

/**
 * Turns a Passage whose provider streams events ([SpeechPassageRequest.eventStream]) into bytes
 * the player can read: [SpeechPcm.streamingWavHeader], then the PCM as it arrives. Every other
 * request -- other providers, podcast enclosures -- passes through untouched.
 *
 * Sits between the cache and the [SpeechDataSourceResolver], so the cache stores the decoded
 * audio and a replay never sees an event.
 */
@UnstableApi
class SpeechEventStreamDataSource(private val upstream: DataSource) : DataSource {
    private var events: SpeechEventStream? = null
    private var pending = ByteArray(0)
    private var pendingOffset = 0

    override fun addTransferListener(transferListener: TransferListener) =
        upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val decodes = dataSpec.uri.scheme == SPOKEN_ARTICLE_SCHEME &&
            SpeechPassageRegistry.resolve(dataSpec.uri.toString())?.eventStream == true

        if (!decodes) {
            return upstream.open(dataSpec)
        }

        // An event stream cannot start partway, and a server that ignores the Range header would
        // have the HTTP source skip bytes of JSON. So the request always starts at the top, and
        // the bytes before [DataSpec.position] are skipped once decoded. Only a seek past what
        // has arrived lands here, which streaming 3-6x faster than playback makes rare.
        val whole = dataSpec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build()
        // Opened here rather than on first read, so a rejected key fails in open() as a status
        // code PlaybackError can name.
        val input = DataSourceInputStream(upstream, whole).apply { open() }

        events = SpeechEventStream(input)
        pending = SpeechPcm.streamingWavHeader
        pendingOffset = 0
        skip(dataSpec.position)

        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val stream = events ?: return upstream.read(buffer, offset, length)

        if (length == 0) {
            return 0
        }

        while (pendingOffset == pending.size) {
            pending = stream.nextAudio() ?: return C.RESULT_END_OF_INPUT
            pendingOffset = 0
        }

        val count = minOf(length, pending.size - pendingOffset)
        pending.copyInto(buffer, offset, pendingOffset, pendingOffset + count)
        pendingOffset += count

        return count
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        events = null
        pending = ByteArray(0)
        pendingOffset = 0
        upstream.close()
    }

    private fun skip(bytes: Long) {
        val scratch = ByteArray(8 * 1024)
        var remaining = bytes

        while (remaining > 0) {
            val read = read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())

            if (read == C.RESULT_END_OF_INPUT) {
                return
            }
            remaining -= read
        }
    }

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource() = SpeechEventStreamDataSource(upstream.createDataSource())
    }
}
