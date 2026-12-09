package com.capyreader.app.ui.articles.audio.speech

import com.capyreader.app.R
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/**
 * Google's dedicated speech models, which replaced OpenAI here when OpenAI retired every model
 * its speech endpoint accepted (2027-01-06). See `technotes/OpenAI Realtime Speech.md` for the
 * comparison that chose it.
 *
 * Streams: a Passage starts playing about a second after the request, where a whole Passage
 * takes 3-13 seconds to arrive. The stream is Server-Sent Events carrying PCM, which
 * [SpeechEventStreamDataSource] decodes on the way to the player.
 */
object GeminiSpeechProvider : SpeechProvider {
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"

    // Flash-Lite over Flash: both read word for word, and Lite cost about 30% less per Passage
    // and arrived faster. ponytail: Google retires these quickly -- the three TTS models before
    // this one lasted 7 to 19 months -- so expect to change this name.
    private const val MODEL = "gemini-3.8-flash-lite-tts"

    // ponytail: hardcoded like the old OpenAI instructions; a settings field would have to join
    // the audio signature below, or editing the tone would replay the old audio.
    private const val STYLE =
        "Calm, even, professional newscaster tone. No dramatization or emotional emphasis. " +
            "Consistent pace, pitch, and volume."

    override val id = "gemini"

    override val title = R.string.settings_listen_provider_gemini

    override val voiceLabel = R.string.settings_listen_voice_label

    // The prebuilt voices Google documents for the 3.8 TTS models. The extended library behind
    // `GET /v1beta/voices` has hundreds more; thirty is already more than a reader auditions.
    private val VOICES = listOf(
        "Achernar", "Achird", "Algenib", "Algieba", "Alnilam", "Aoede", "Autonoe", "Callirrhoe",
        "Charon", "Despina", "Enceladus", "Erinome", "Fenrir", "Gacrux", "Iapetus", "Kore",
        "Laomedeia", "Leda", "Orus", "Puck", "Pulcherrima", "Rasalgethi", "Sadachbia",
        "Sadaltager", "Schedar", "Sulafat", "Umbriel", "Vindemiatrix", "Zephyr", "Zubenelgenubi",
    )

    override val listsVoices = true

    // Nothing to fetch, and no key needed to see the names -- only to hear them.
    override suspend fun voices(settings: SpeechSettings, client: OkHttpClient) =
        VOICES.map { SpeechVoice(id = it, name = it) }

    override fun audioSignature(settings: SpeechSettings) = "$MODEL|${settings.voice}|$STYLE"

    override fun request(text: String, settings: SpeechSettings): SpeechPassageRequest {
        val body = buildJsonObject {
            put("model", MODEL)
            put("stream", true)
            putJsonArray("input") {
                addJsonObject {
                    put("type", "user_input")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", text)
                            putJsonArray("annotations") {
                                addJsonObject {
                                    put("type", "speech_metadata")
                                    put("style", STYLE)
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("response_format") {
                put("type", "audio")
                put("mime_type", "audio/l16")
                put("sample_rate", SpeechPcm.SAMPLE_RATE)
            }
            putJsonObject("generation_config") {
                putJsonArray("speech_config") {
                    addJsonObject { put("voice", settings.voice) }
                }
            }
        }.toString().toByteArray(Charsets.UTF_8)

        return SpeechPassageRequest(
            url = ENDPOINT,
            headers = mapOf(
                "x-goog-api-key" to settings.apiKey,
                "Content-Type" to "application/json",
            ),
            body = body,
            eventStream = true,
        )
    }
}
