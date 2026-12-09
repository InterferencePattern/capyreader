package com.capyreader.app.ui.articles.audio.speech

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * The audio a Speech Provider streams as Server-Sent Events: mono 16-bit little-endian PCM at
 * 24 kHz, with no container. Gemini sends it this way; Media3 cannot play it as it arrives, so
 * [SpeechEventStreamDataSource] puts [streamingWavHeader] in front.
 */
object SpeechPcm {
    const val SAMPLE_RATE = 24_000
    const val CHANNELS = 1
    const val BYTES_PER_FRAME = 2
    const val BYTES_PER_SECOND = SAMPLE_RATE * CHANNELS * BYTES_PER_FRAME

    /** What a WAV header says for a size it cannot know yet. */
    private const val UNKNOWN_SIZE = 0xFFFFFFFFL

    /**
     * The header for audio still arriving. Media3's own WAV extractor would read the unknown size
     * as a Passage roughly a day long, so [SpeechPcmExtractor] claims exactly these bytes first.
     */
    val streamingWavHeader: ByteArray = wavHeader(dataSize = UNKNOWN_SIZE)

    /** A complete WAV header for [dataSize] bytes of PCM, for audio that has finished arriving. */
    fun wavHeader(dataSize: Long): ByteArray {
        val riffSize = if (dataSize == UNKNOWN_SIZE) UNKNOWN_SIZE else 36 + dataSize

        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(riffSize.toInt())
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(CHANNELS.toShort())
            putInt(SAMPLE_RATE)
            putInt(BYTES_PER_SECOND)
            putShort(BYTES_PER_FRAME.toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(dataSize.toInt())
        }.array()
    }
}

/**
 * Reads the audio out of a Gemini Interactions stream: `text/event-stream`, one JSON event per
 * `data:` block. Audio arrives as base64 PCM in `step.delta` events whose `delta.type` is
 * `audio`; everything else -- created, status, start, stop, completed -- carries nothing to play.
 */
class SpeechEventStream(input: InputStream) {
    private val reader = input.bufferedReader()

    /** The next chunk of PCM, or null once the stream ends. Throws on an `error` event. */
    fun nextAudio(): ByteArray? {
        while (true) {
            val event = nextEvent() ?: return null

            audio(event)?.let { return it }
        }
    }

    private fun nextEvent(): JsonObject? {
        val data = StringBuilder()

        while (true) {
            val line = reader.readLine()

            if (line == null || line.isEmpty()) {
                // The stream closes with a bare `[DONE]` sentinel rather than a JSON event.
                if (data.toString() == DONE) {
                    return null
                }
                if (data.isNotEmpty()) {
                    return parse(data.toString())
                }
                if (line == null) {
                    return null
                }
                continue
            }

            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) {
                    data.append('\n')
                }
                data.append(line.removePrefix("data:").trimStart())
            }
        }
    }

    private fun parse(data: String): JsonObject {
        val event = try {
            Json.parseToJsonElement(data).jsonObject
        } catch (e: IllegalArgumentException) {
            throw IOException("Unreadable speech event: ${data.take(300)}", e)
        }

        // A failure partway through arrives as an event rather than a status code. Its text is
        // the provider's, so it goes to the log and never to the screen -- see PlaybackError.
        if (event.string("event_type") == "error" || event.string("type") == "error") {
            throw IOException("Speech provider error: $data")
        }

        return event
    }

    private fun audio(event: JsonObject): ByteArray? {
        if (event.string("event_type") != "step.delta") {
            return null
        }

        val delta = event["delta"] as? JsonObject ?: return null

        if (delta.string("type") != "audio") {
            return null
        }

        return delta.string("data")?.let { Base64.getDecoder().decode(it) }
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        const val DONE = "[DONE]"
    }
}
