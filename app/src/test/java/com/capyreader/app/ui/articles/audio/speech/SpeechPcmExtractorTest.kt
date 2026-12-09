package com.capyreader.app.ui.articles.audio.speech

import android.app.Application
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Base64

/** The path a streamed Passage takes: events, through the data source, into the extractor. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
// A bare Application: the app's own starts Koin, which a second test class in the same JVM trips over.
@Config(application = Application::class)
class SpeechPcmExtractorTest {
    // A little over a second of audio, in uneven chunks, one of them an odd number of bytes.
    private val chunks = listOf(10_001, 30_000, 9_999).map { size -> ByteArray(size) { (it % 251).toByte() } }
    private val pcm = chunks.reduce(ByteArray::plus)

    @Test
    fun dataSource_decodesEventsBehindTheStreamingHeader() {
        val bytes = readAll(decodingDataSource(), DataSpec(PASSAGE_URI))

        assertArrayEquals(SpeechPcm.streamingWavHeader + pcm, bytes)
    }

    @Test
    fun dataSource_startsAtTheRequestedPositionOfTheDecodedAudio() {
        val bytes = readAll(decodingDataSource(), DataSpec.Builder().setUri(PASSAGE_URI).setPosition(1_000).build())

        assertArrayEquals((SpeechPcm.streamingWavHeader + pcm).copyOfRange(1_000, 44 + pcm.size), bytes)
    }

    @Test
    fun dataSource_passesOtherRequestsThrough() {
        val raw = byteArrayOf(1, 2, 3)
        SpeechPassageRegistry.register(emptyMap())

        val bytes = readAll(SpeechEventStreamDataSource(ByteArrayDataSource(raw)), DataSpec(PASSAGE_URI))

        assertArrayEquals(raw, bytes)
    }

    @Test
    fun sniff_claimsOnlyTheStreamingHeader() {
        assertTrue(SpeechPcmExtractor().sniff(input(SpeechPcm.streamingWavHeader + pcm)))
        // A finished WAV with real sizes is Media3's to play, not ours.
        assertFalse(SpeechPcmExtractor().sniff(input(SpeechPcm.wavHeader(pcm.size.toLong()) + pcm)))
        assertFalse(SpeechPcmExtractor().sniff(input(byteArrayOf(1, 2, 3))))
    }

    @Test
    fun read_emitsEveryByteAsWholeFramesInOrder() {
        val output = extract(SpeechPcm.streamingWavHeader + pcm, length = C.LENGTH_UNSET.toLong())

        assertArrayEquals(pcm, output.track.data.toByteArray())
        assertEquals(pcm.size, output.track.samples.sumOf { it.size })
        output.track.samples.forEach { assertEquals(0, it.size % SpeechPcm.BYTES_PER_FRAME) }

        // Each sample starts where the audio before it ends.
        output.track.samples.fold(0L) { start, sample ->
            assertEquals(start * C.MICROS_PER_SECOND / SpeechPcm.BYTES_PER_SECOND, sample.timeUs)
            start + sample.size
        }
    }

    @Test
    fun seekMap_reportsNoLengthWhileStreaming() {
        val output = extract(SpeechPcm.streamingWavHeader + pcm, length = C.LENGTH_UNSET.toLong())

        assertEquals(C.TIME_UNSET, output.seekMap.durationUs)
        // A seek back lands in audio the cache already holds, so it stays allowed.
        assertTrue(output.seekMap.isSeekable)
    }

    @Test
    fun seekMap_reportsTheLengthOnceTheWholePassageIsCached() {
        val bytes = SpeechPcm.streamingWavHeader + pcm
        val output = extract(bytes, length = bytes.size.toLong())

        assertEquals(pcm.size * C.MICROS_PER_SECOND / SpeechPcm.BYTES_PER_SECOND, output.seekMap.durationUs)
    }

    private fun decodingDataSource(): SpeechEventStreamDataSource {
        SpeechPassageRegistry.register(
            mapOf(PASSAGE_URI.toString() to SpeechPassageRequest("https://example.com", emptyMap(), ByteArray(0), eventStream = true))
        )

        val events = chunks.joinToString(separator = "") { chunk ->
            """data: {"event_type":"step.delta","delta":{"type":"audio","data":"${Base64.getEncoder().encodeToString(chunk)}"}}""" + "\n\n"
        }

        return SpeechEventStreamDataSource(ByteArrayDataSource(events.toByteArray()))
    }

    private fun readAll(source: SpeechEventStreamDataSource, spec: DataSpec): ByteArray {
        source.open(spec)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4_096)

        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        source.close()

        return out.toByteArray()
    }

    private fun input(bytes: ByteArray, length: Long = bytes.size.toLong()): DefaultExtractorInput {
        val source = ByteArrayDataSource(bytes).apply { open(DataSpec(PASSAGE_URI)) }

        return DefaultExtractorInput(source, 0, length)
    }

    private fun extract(bytes: ByteArray, length: Long): FakeOutput {
        val output = FakeOutput()
        val extractor = SpeechPcmExtractor().apply { init(output) }
        val input = input(bytes, length)

        while (extractor.read(input, PositionHolder()) == Extractor.RESULT_CONTINUE) Unit

        return output
    }

    private class FakeOutput : ExtractorOutput {
        val track = FakeTrack()
        lateinit var seekMap: SeekMap

        override fun track(id: Int, type: Int) = track
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) {
            this.seekMap = seekMap
        }
    }

    private class FakeTrack : TrackOutput {
        data class Sample(val timeUs: Long, val size: Int)

        val data = ByteArrayOutputStream()
        val samples = mutableListOf<Sample>()

        override fun format(format: Format) = Unit

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val buffer = ByteArray(length)
            val read = input.read(buffer, 0, length)
            if (read != C.RESULT_END_OF_INPUT) data.write(buffer, 0, read)
            return read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            this.data.write(data.data, data.position, length)
            data.skipBytes(length)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            samples += Sample(timeUs, size)
        }
    }
}

private val PASSAGE_URI: Uri = Uri.parse("capytts://passage")
