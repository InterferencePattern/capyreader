package com.capyreader.app.ui.articles.audio.speech

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ConstantBitrateSeekMap
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.TrackOutput
import java.io.EOFException

/**
 * Plays the PCM [SpeechEventStreamDataSource] produces. Media3's WAV extractor would take the
 * header's unknown size at face value and report a Passage about a day long, and the player
 * queues the next Passage from the current one's length. This one reports no length while the
 * Passage streams in. Media3 sets the length itself once the download completes, from the last
 * sample it read, and a replay from the cache knows it from the start.
 *
 * Claims only [SpeechPcm.streamingWavHeader], byte for byte, so every other WAV still goes to
 * Media3's own extractor.
 */
@UnstableApi
class SpeechPcmExtractor : Extractor {
    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput
    private var seekMapSent = false

    // Bytes written to the track but not yet committed as a sample.
    private var pendingBytes = 0

    override fun sniff(input: ExtractorInput): Boolean {
        val header = ByteArray(HEADER_SIZE)

        // Ends before a whole header: peekFully only returns false when nothing at all is left.
        val complete = try {
            input.peekFully(header, 0, HEADER_SIZE, true)
        } catch (e: EOFException) {
            false
        }

        return complete && header.contentEquals(SpeechPcm.streamingWavHeader)
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        track = output.track(0, C.TRACK_TYPE_AUDIO)
        track.format(
            Format.Builder()
                .setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setChannelCount(SpeechPcm.CHANNELS)
                .setSampleRate(SpeechPcm.SAMPLE_RATE)
                .setPcmEncoding(C.ENCODING_PCM_16BIT)
                .setAverageBitrate(BITRATE)
                .setPeakBitrate(BITRATE)
                .setMaxInputSize(SAMPLE_SIZE)
                .build()
        )
        output.endTracks()
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (!seekMapSent) {
            // The input's length is known only when the whole Passage is already here: from the
            // cache. Streaming, it is unset, which leaves the duration unknown rather than wrong.
            // Seeks are allowed regardless, since a seek back lands in audio already cached.
            output.seekMap(
                ConstantBitrateSeekMap(
                    input.length,
                    HEADER_SIZE.toLong(),
                    BITRATE,
                    SpeechPcm.BYTES_PER_FRAME,
                    true,
                )
            )
            seekMapSent = true
        }

        if (input.position < HEADER_SIZE) {
            input.skipFully((HEADER_SIZE - input.position).toInt())
        }

        val read = track.sampleData(input, SAMPLE_SIZE - pendingBytes, true)
        val ended = read == C.RESULT_END_OF_INPUT

        if (!ended) {
            pendingBytes += read
        }

        if (pendingBytes >= SAMPLE_SIZE || (ended && pendingBytes > 0)) {
            commit(input.position)
        }

        return if (ended) Extractor.RESULT_END_OF_INPUT else Extractor.RESULT_CONTINUE
    }

    override fun seek(position: Long, timeUs: Long) {
        pendingBytes = 0
    }

    override fun release() = Unit

    /** Commits whole frames only; a trailing half frame waits for the rest of its bytes. */
    private fun commit(position: Long) {
        val size = pendingBytes - pendingBytes % SpeechPcm.BYTES_PER_FRAME

        if (size == 0) {
            return
        }

        val remainder = pendingBytes - size
        val sampleStart = position - pendingBytes - HEADER_SIZE
        val timeUs = sampleStart * C.MICROS_PER_SECOND / SpeechPcm.BYTES_PER_SECOND

        track.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, size, remainder, null)
        pendingBytes = remainder
    }

    /** Media3's extractors, with this one asked first. */
    class Factory : ExtractorsFactory {
        private val defaults = DefaultExtractorsFactory()

        override fun createExtractors() = arrayOf<Extractor>(SpeechPcmExtractor()) +
            defaults.createExtractors()

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>) =
            arrayOf<Extractor>(SpeechPcmExtractor()) +
                defaults.createExtractors(uri, responseHeaders)
    }

    private companion object {
        val HEADER_SIZE = SpeechPcm.streamingWavHeader.size
        const val BITRATE = SpeechPcm.BYTES_PER_SECOND * 8

        // 100 ms of audio per sample, as Media3's own WAV extractor targets.
        const val SAMPLE_SIZE = SpeechPcm.BYTES_PER_SECOND / 10
    }
}
