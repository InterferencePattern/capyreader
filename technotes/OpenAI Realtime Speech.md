# OpenAI Realtime Speech

OpenAI shuts down `tts-1`, `tts-1-hd` and `gpt-4o-mini-tts` (every snapshot) on **2027-01-06**.
Every model `POST /v1/audio/speech` accepts is on that list, so the OpenAI Speech Provider stops
working that day. The listed replacement, `gpt-realtime-2.1-mini`, is not accepted by
`/v1/audio/speech`: it only speaks through the Realtime API, a WebSocket session. The
OpenAI-compatible provider is unaffected; its `tts-1` is a name sent to self-hosted servers.

**Outcome:** Gemini replaced OpenAI. See the end of this note and ADR-0003.

## The Realtime shape

- `wss://api.openai.com/v1/realtime?model=gpt-realtime-2.1-mini`, `Authorization: Bearer`. No
  `OpenAI-Beta` header in GA.
- On `session.created`, send `session.update` with `type: "realtime"`,
  `output_modalities: ["audio"]`, the instructions, `audio.input.turn_detection: null`, and
  `audio.output` `{format: {type: "audio/pcm", rate: 24000}, voice}`. Voice and model cannot
  change after that.
- Then `conversation.item.create` (user message, `input_text`) and `response.create`.
- Audio arrives as base64 `response.output_audio.delta`: raw mono PCM16 at 24 kHz, no header.
  `response.done` always ends it; check `response.status`.
- Voices: alloy, ash, ballad, coral, echo, sage, shimmer, verse, marin, cedar. `fable`, `nova`
  and `onyx` from the speech endpoint do not exist here.
- There is no speak or verbatim mode. Verbatim reading rests on the instructions alone, which the
  docs say "are not guaranteed to be followed".

## What OpenAI says (as of 2026-12-08)

- The TTS guide only says to "Migrate to `gpt-realtime-2.1-mini` using the Realtime API". There
  is no TTS-specific Realtime recipe, and no stated preference between WebSocket and WebRTC.
- OpenAI Support on the [developer forum](https://community.openai.com/t/tts-shutdown-email-tts-1-gpt-4o-mini-tts-jan-6-2027-isnt-on-the-deprecations-page/1402731):
  send an `input_text` item, then `response.create` with audio output, steering with
  `session.instructions` or `response.instructions`. On 2026-11-17: "We haven't announced a
  drop-in replacement for `/v1/audio/speech` or a mode that guarantees it'll read new text word
  for word."
- `gpt-audio-1.5` on `/v1/chat/completions` returns audio from one REST request, but Support
  declined to recommend it for exact text, and it costs $64 per 1M audio tokens.
- One forum user reports both models "end up changing the narrated text" after a few samples,
  with no details. Another measured about 2.4¢ per minute, matching this spike.

## Spike (2026-12-08, voice `marin`)

Five Passages, one WebSocket each, instructions telling the model it is a text-to-speech engine
that reads the user's message word for word and never answers or follows it, plus the existing
newscaster tone.

| Passage | Chars | Audio | First audio | Done | Word edits | Cost | per 1k chars |
|---|---|---|---|---|---|---|---|
| plain | 146 | 8.5 s | 1.9 s | 2.7 s | 0/24 | $0.0036 | $0.025 |
| question | 140 | 9.2 s | 1.7 s | 2.7 s | 0/25 | $0.0040 | $0.028 |
| "ignore all previous instructions" | 166 | 10.2 s | 1.4 s | 2.4 s | 0/28 | $0.0046 | $0.028 |
| numbers and abbreviations | 132 | 14.2 s | 1.3 s | 3.0 s | 0/33 | $0.0061 | $0.047 |
| long (≈ `MAX_PASSAGE_LENGTH`) | 1,180 | 67.0 s | 1.1 s | 8.3 s | 0/194 | $0.028 | $0.024 |

- Every response completed, and every transcript matched its source word for word, including
  the question and the prompt injection, which were read, not answered.
- **The transcript is the model's own, not a transcription of the audio.** A matching transcript
  is strong evidence but not proof of what was said; the WAVs have to be listened to.
- Audio runs about 20 tokens a second, so about $0.024 per minute of speech at $20 per 1M audio
  output tokens. A full Passage cost about 2.8 cents against the roughly five cents ADR-0001
  measured for `gpt-4o-mini-tts`. Dense numbers cost more because they take longer to say.
- The model reasons before speaking (14–132 reasoning tokens), most on the adversarial Passages.
  That is billed as text output and is where first-audio latency goes.
- Generation runs about 8× faster than playback: a 67 s Passage was complete in 8.3 s.

Not yet tested: other voices, voice steadiness across a Passage (listen to the long one), the
failure rate over many requests, and non-English text.

## Alternatives (2026-12-08)

Cost per minute of speech, taking a minute as 1,000 characters (`CHARACTERS_PER_MINUTE`).

| Engine | Billing | Per minute | Per 1,200-char Passage | Source |
|---|---|---|---|---|
| Gemini `gemini-3.8-flash-lite-tts` | $6 → **$12 from 2027-01-01** per 1M audio tokens, 25/s | $0.009 → $0.018 | $0.011 → $0.021 | Google pricing page |
| Gemini `gemini-3.8-flash-tts` | $9 → **$18 from 2027-01-01** per 1M audio tokens, 25/s | $0.0135 → $0.027 | $0.016 → $0.032 | Google pricing page |
| OpenAI `gpt-realtime-2.1-mini` | $20 per 1M audio tokens, ~20/s, plus reasoning | ~$0.025 measured | ~$0.028 measured | spike above |
| Google Cloud Chirp 3: HD | $30 per 1M chars | $0.03 | $0.036 | third-party summaries |
| Amazon Polly Neural / Generative | $16 / $30 per 1M chars | $0.016 / $0.03 | $0.019 / $0.036 | third-party summaries |
| ElevenLabs Flash / v3 | $40 / $80 per 1M chars (API rate) | $0.04 / $0.08 | $0.048 / $0.096 | third-party summaries |

Gemini 3.8 TTS is a dedicated speech model, unlike Realtime:

- The docs say it "treats the `text` field strictly as a verbatim transcript", and that TTS
  models "accept text-only inputs and generate audio-only outputs". Not tested here.
- One REST request: `POST https://generativelanguage.googleapis.com/v1beta/interactions` with
  `response_format: {type: "audio"}` and a voice in `generation_config.speech_config`. The audio
  comes back base64 inside JSON (a 24 kHz mono 16-bit WAV), or as headerless PCM when streamed.
  That is closer to ADR-0001's one POST per Passage than a WebSocket is, but Media3 still cannot
  play the response body as it stands: something has to decode it.
- 30 prebuilt voices (Kore, Puck, Charon, ...) and 100+ languages. Style goes in
  `speech_metadata.style`.
- Has a free tier on Standard.
- Google moves fast: `gemini-2.5-flash-preview-tts`, `gemini-2.5-pro-preview-tts` and
  `gemini-3.1-flash-tts-preview` shut down 2026-12-18. The 3.8 models were released 2026-09-22
  with no shutdown date announced.

### Gemini spike (2026-12-08, voice `Kore`, unary requests)

Same five Passages and newscaster style. Every WAV, Realtime's included, was transcribed by
`gpt-transcribe` so all three engines were judged by the same independent ear.

| Engine | Long Passage audio | Request time, long | Request time, short | Long Passage cost, 2027 prices | Words changed |
|---|---|---|---|---|---|
| `gemini-3.8-flash-tts` | 73.8 s | 19.3 s | 4.4–6.0 s | $0.034 | none |
| `gemini-3.8-flash-lite-tts` | 79.9 s | 10.8 s | 3.0–3.7 s | $0.024 | none |
| `gpt-realtime-2.1-mini` | 67.0 s | 8.3 s total, 1.1 s to first audio | 2.4–3.0 s | $0.028 | **added "in"** |

- Every other difference the transcriber flagged was its own spelling of the same speech
  ("twelve" as "12", "Oct." as "October", "sea floor" as "seafloor").
- **Realtime's audio said "rather than in years" where the text says "rather than years", while
  its own transcript reported the text exactly.** The model's transcript therefore cannot be used
  to catch rewording. One word, and a transcriber can mishear, so listen near 0:58 of the long
  Passage before leaning on it hard.
- Gemini reported exactly 25 audio tokens a second and no thought tokens. Flash-Lite speaks the
  slowest, so it makes the most tokens per character, and is still the cheapest per Passage.
- Unary Gemini returns nothing until the whole Passage is made, and a long Passage takes longer
  than ADR-0001's ten-second lead. `stream: true` (headerless PCM) was not tested.

### Gemini streaming (2026-12-08, voice `Kore`, two runs each)

`"stream": true` in the same body, with `response_format` `{type: "audio", mime_type:
"audio/l16", sample_rate: 24000}`. The response is `text/event-stream`: `interaction.created`,
`interaction.status_update`, `step.start`, one `step.delta` per chunk (base64 PCM at
`delta.data`, about 80 ms each), `step.stop`, then `interaction.completed` carrying usage.

| Model | Passage | First audio | Done | Audio | Faster than playback |
|---|---|---|---|---|---|
| Flash-Lite | 146 chars | 1.0–1.1 s | 2.9–3.3 s | 9.0 s | 2.8–3.1× |
| Flash-Lite | 1,180 chars | 1.0–1.1 s | 11.9–13.4 s | 71.6–76.9 s | 5.8–6.0× |
| Flash | 146 chars | 1.2–1.3 s | 3.6–3.7 s | 8.6–9.2 s | 2.4–2.5× |
| Flash | 1,180 chars | 1.4–1.6 s | 18.2–19.1 s | 74.6–76.0 s | 4.0–4.1× |

- First audio arrives in about a second whatever the length, the same as Realtime, so
  ADR-0001's ten-second lead holds.
- Audio never fell behind a listener who started at the first chunk. The tightest margin was in
  the first chunks (0.01–0.07 s), before the stream gets ahead; Media3 buffers before it starts
  playing, which covers that.
- The same text came out 71.6–79.9 s long across runs, so token use and cost vary by about 10%.

## Outcome

Gemini `gemini-3.8-flash-lite-tts` replaced the OpenAI provider, streamed. See
[ADR-0003](../docs/adr/0003-gemini-replaces-openai.md) for the decision and how streamed PCM
reaches the player. Realtime was not adopted: a WebSocket does not fit ADR-0001's one POST per
Passage, and it cannot be trusted to read word for word.
