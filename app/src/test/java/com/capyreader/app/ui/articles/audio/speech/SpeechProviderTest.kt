package com.capyreader.app.ui.articles.audio.speech

import com.capyreader.app.R
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechProviderTest {
    @Test
    fun registerPassages_differsByProvider() {
        val gemini = GeminiSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(),
        )
        val elevenLabs = ElevenLabsSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(),
        )

        assertNotEquals(gemini, elevenLabs)
    }

    @Test
    fun registerPassages_repeatsUnderTheSameProvider() {
        val first = GeminiSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(),
        )
        val second = GeminiSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(apiKey = "another key"),
        )

        // The key is not part of the audio, so rotating it must not re-synthesize.
        assertEquals(first, second)
    }

    @Test
    fun registerPassages_differsByVoice() {
        val alloy = GeminiSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(voice = "alloy"),
        )
        val echo = GeminiSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(voice = "echo"),
        )

        assertNotEquals(alloy, echo)
    }

    @Test
    fun registerPassages_differsByBaseUrl() {
        val local = OpenAICompatibleSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(baseUrl = "http://localhost:8880/v1"),
        )
        val remote = OpenAICompatibleSpeechProvider.registerPassages(
            passages = listOf(PASSAGE),
            settings = settings(baseUrl = "https://speech.example.com/v1"),
        )

        // Two servers, two different voices under the same name: neither may replay the other's.
        assertNotEquals(local, remote)
    }

    @Test
    fun registerPassages_resolvesEveryPassage() {
        val uris = ElevenLabsSpeechProvider.registerPassages(
            passages = listOf(PASSAGE, "A second passage."),
            settings = settings(voice = "voice-id"),
        )

        assertEquals(2, uris.size)
        uris.forEach {
            assertTrue(it.startsWith("capytts://"))
            assertNotEquals(null, SpeechPassageRegistry.resolve(it))
        }
    }

    @Test
    fun geminiRequest_streamsWithTheKeyInItsOwnHeader() {
        val request = GeminiSpeechProvider.request(PASSAGE, settings(voice = "Kore", apiKey = "g-key"))
        val body = request.body.decodeToString()

        assertEquals("https://generativelanguage.googleapis.com/v1beta/interactions", request.url)
        assertEquals("g-key", request.headers["x-goog-api-key"])
        assertEquals(null, request.headers["Authorization"])
        assertTrue(request.eventStream)
        assertTrue(body.contains("\"text\":\"$PASSAGE\""))
        assertTrue(body.contains("\"stream\":true"))
        assertTrue(body.contains("\"voice\":\"Kore\""))
        assertTrue(body.contains("\"mime_type\":\"audio/l16\""))
    }

    @Test
    fun otherProviders_answerWithAudioRatherThanEvents() {
        assertEquals(false, ElevenLabsSpeechProvider.request(PASSAGE, settings()).eventStream)
        assertEquals(false, OpenAICompatibleSpeechProvider.request(PASSAGE, settings()).eventStream)
    }

    @Test
    fun elevenLabsRequest_authenticatesWithItsOwnHeaderAndVoiceInThePath() {
        val request = ElevenLabsSpeechProvider.request(PASSAGE, settings(voice = "abc123", apiKey = "el-key"))

        assertEquals("https://api.elevenlabs.io/v1/text-to-speech/abc123", request.url)
        assertEquals("el-key", request.headers["xi-api-key"])
        assertEquals(null, request.headers["Authorization"])
        assertTrue(request.body.decodeToString().contains("\"text\":\"$PASSAGE\""))
    }

    @Test
    fun openAICompatibleRequest_postsToTheConfiguredEndpoint() {
        val request = OpenAICompatibleSpeechProvider.request(
            PASSAGE,
            settings(baseUrl = "http://localhost:8880/v1/", apiKey = "key"),
        )

        assertEquals("http://localhost:8880/v1/audio/speech", request.url)
        assertEquals("Bearer key", request.headers["Authorization"])
        assertTrue(request.body.decodeToString().contains("\"input\":\"$PASSAGE\""))
    }

    @Test
    fun openAICompatibleRequest_sendsNoAuthorizationWithoutAKey() {
        val request = OpenAICompatibleSpeechProvider.request(
            PASSAGE,
            settings(baseUrl = "http://localhost:8880/v1", apiKey = ""),
        )

        assertEquals(null, request.headers["Authorization"])
    }

    @Test
    fun openAICompatible_treatsAnEmptyKeyAsConfigured() {
        assertNull(
            OpenAICompatibleSpeechProvider.configurationError(
                settings(baseUrl = "http://localhost:8880/v1", apiKey = "")
            )
        )
    }

    @Test
    fun openAICompatible_rejectsAMissingOrMalformedBaseUrl() {
        assertEquals(
            R.string.listen_error_invalid_base_url,
            OpenAICompatibleSpeechProvider.configurationError(settings(baseUrl = ""))
        )
        assertEquals(
            R.string.listen_error_invalid_base_url,
            OpenAICompatibleSpeechProvider.configurationError(settings(baseUrl = "localhost:8880"))
        )
    }

    @Test
    fun namedProviders_stillRequireAKey() {
        assertEquals(
            R.string.listen_error_missing_credentials,
            GeminiSpeechProvider.configurationError(settings(apiKey = ""))
        )
    }

    @Test
    fun elevenLabsVoices_readsNamesOutOfTheList() {
        val voices = ElevenLabsSpeechProvider.parseVoices(
            """
            {"voices": [
              {"voice_id": "abc123", "name": "Rachel", "preview_url": "https://storage.example/a.mp3", "category": "premade"},
              {"voice_id": "def456", "name": "", "labels": {}}
            ]}
            """
        )

        assertEquals(2, voices.size)
        assertEquals(SpeechVoice("abc123", "Rachel"), voices.first())
        // A nameless voice is still selectable: the identifier is the only label left to show.
        assertEquals(SpeechVoice("def456", "def456"), voices.last())
    }

    @Test
    fun elevenLabsVoices_survivesAResponseWithoutVoices() {
        assertEquals(emptyList<SpeechVoice>(), ElevenLabsSpeechProvider.parseVoices("""{"detail": "nope"}"""))
        // An entry with no identifier cannot be played, so it is dropped rather than shown.
        assertEquals(
            emptyList<SpeechVoice>(),
            ElevenLabsSpeechProvider.parseVoices("""{"voices": [{"name": "Nameless"}]}"""),
        )
    }

    @Test
    fun geminiVoices_areListedWithoutAKey() = runTest {
        val voices = GeminiSpeechProvider.voices(settings(apiKey = ""), OkHttpClient())

        assertEquals(30, voices.size)
        assertTrue(voices.any { it.id == "Kore" && it.name == "Kore" })
    }

    @Test
    fun openAICompatibleVoices_acceptsBareStrings() {
        assertEquals(
            listOf(SpeechVoice(id = "af_bella", name = "af_bella")),
            OpenAICompatibleSpeechProvider.parseVoices("""{"voices": ["af_bella"]}"""),
        )
        assertEquals(
            listOf(SpeechVoice(id = "am_adam", name = "am_adam")),
            OpenAICompatibleSpeechProvider.parseVoices("""["am_adam"]"""),
        )
    }

    @Test
    fun openAICompatibleVoices_acceptsObjectsWithAnIdAndAName() {
        assertEquals(
            listOf(SpeechVoice(id = "en-US-AvaNeural", name = "Ava")),
            OpenAICompatibleSpeechProvider.parseVoices(
                """{"data": [{"id": "en-US-AvaNeural", "name": "Ava"}]}"""
            ),
        )
    }

    @Test
    fun openAICompatibleVoices_fallBackToNothingOnAnUnknownShape() {
        // A server with no route, a reverse proxy answering in HTML, and a shape nobody
        // recognizes are one thing to the reader: no list, and the text field still works.
        listOf("", "<html><body>404 not found</body></html>", """{"error": "nope"}""", "[[]]")
            .forEach { body ->
                assertEquals(
                    emptyList<SpeechVoice>(),
                    OpenAICompatibleSpeechProvider.parseVoices(body),
                )
            }
    }

    @Test
    fun openAICompatible_listsOnAnAddressRatherThanAKey() {
        assertTrue(OpenAICompatibleSpeechProvider.listsVoices)
        assertTrue(
            OpenAICompatibleSpeechProvider.canListVoices(settings(apiKey = "")),
        )
        assertEquals(
            false,
            OpenAICompatibleSpeechProvider.canListVoices(settings(baseUrl = "not an address")),
        )
    }

    @Test
    fun from_fallsBackToTheDefault() {
        assertEquals(GeminiSpeechProvider, SpeechProvider.from("gemini"))
        assertEquals(ElevenLabsSpeechProvider, SpeechProvider.from("elevenlabs"))
        assertEquals(OpenAICompatibleSpeechProvider, SpeechProvider.from("openai_compatible"))
        assertEquals(SpeechProvider.default, SpeechProvider.from("a provider since removed"))
    }

    @Test
    fun from_movesReadersOfTheRetiredOpenAIProviderToGemini() {
        assertEquals(GeminiSpeechProvider, SpeechProvider.from("openai"))
    }
}

private fun settings(
    voice: String = "alloy",
    apiKey: String = "key",
    baseUrl: String = "http://localhost:8880/v1",
) = SpeechSettings(voice = voice, apiKey = apiKey, baseUrl = baseUrl)

private const val PASSAGE = "The quick brown fox."
