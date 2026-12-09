package com.capyreader.app.ui.articles.audio.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class SpeechEventStreamTest {
    @Test
    fun nextAudio_readsOnlyTheAudioDeltasInOrder() {
        val stream = SpeechEventStream(
            """
            data: {"event_type":"interaction.created","interaction":{"id":"i1"}}

            data: {"event_type":"step.start","index":0}

            data: {"event_type":"step.delta","delta":{"type":"audio","data":"${b64(1, 2, 3, 4)}"}}

            data: {"event_type":"step.delta","delta":{"type":"text","text":"ignored"}}

            data: {"event_type":"step.delta","delta":{"type":"audio","data":"${b64(5, 6)}"}}

            data: {"event_type":"interaction.completed","interaction":{"usage":{}}}

            """.trimIndent().byteInputStream()
        )

        assertArrayEquals(byteArrayOf(1, 2, 3, 4), stream.nextAudio())
        assertArrayEquals(byteArrayOf(5, 6), stream.nextAudio())
        assertNull(stream.nextAudio())
    }

    @Test
    fun nextAudio_endsAtTheDoneSentinel() {
        // Seen from Gemini on a phone: the last event is `[DONE]`, which is not JSON.
        val stream = SpeechEventStream(
            """
            data: {"event_type":"step.delta","delta":{"type":"audio","data":"${b64(1, 2)}"}}

            data: {"event_type":"interaction.completed","interaction":{"usage":{}}}

            data: [DONE]

            """.trimIndent().byteInputStream()
        )

        assertArrayEquals(byteArrayOf(1, 2), stream.nextAudio())
        assertNull(stream.nextAudio())
    }

    @Test
    fun nextAudio_readsAnEventWithoutATrailingBlankLine() {
        val stream = SpeechEventStream(
            """data: {"event_type":"step.delta","delta":{"type":"audio","data":"${b64(7)}"}}"""
                .byteInputStream()
        )

        assertArrayEquals(byteArrayOf(7), stream.nextAudio())
        assertNull(stream.nextAudio())
    }

    @Test
    fun nextAudio_acceptsCarriageReturnsAndIgnoresComments() {
        val stream = SpeechEventStream(
            (": keep-alive\r\n\r\n" +
                "event: step.delta\r\n" +
                "data: {\"event_type\":\"step.delta\",\"delta\":{\"type\":\"audio\",\"data\":\"${b64(9)}\"}}\r\n\r\n")
                .byteInputStream()
        )

        assertArrayEquals(byteArrayOf(9), stream.nextAudio())
        assertNull(stream.nextAudio())
    }

    @Test(expected = IOException::class)
    fun nextAudio_failsOnAnErrorEvent() {
        SpeechEventStream(
            """
            data: {"event_type":"error","error":{"code":"resource_exhausted","message":"quota"}}

            """.trimIndent().byteInputStream()
        ).nextAudio()
    }

    @Test(expected = IOException::class)
    fun nextAudio_failsOnSomethingThatIsNotJson() {
        SpeechEventStream("data: <html>502 Bad Gateway</html>\n\n".byteInputStream()).nextAudio()
    }

    @Test
    fun wavHeader_describesMonoSixteenBitAt24kHz() {
        val header = ByteBuffer.wrap(SpeechPcm.wavHeader(dataSize = 4_800)).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(44, header.capacity())
        assertEquals(36 + 4_800, header.getInt(4))
        assertEquals(1, header.getShort(22).toInt())
        assertEquals(24_000, header.getInt(24))
        assertEquals(48_000, header.getInt(28))
        assertEquals(16, header.getShort(34).toInt())
        assertEquals(4_800, header.getInt(40))
    }

    @Test
    fun streamingWavHeader_marksBothSizesUnknown() {
        val header = ByteBuffer.wrap(SpeechPcm.streamingWavHeader).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(-1, header.getInt(4))
        assertEquals(-1, header.getInt(40))
    }
}

private fun b64(vararg bytes: Byte): String = Base64.getEncoder().encodeToString(bytes)
