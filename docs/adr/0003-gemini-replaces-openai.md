---
status: accepted
---

# Gemini replaces OpenAI as the default Speech Provider

## Context

OpenAI shuts down `tts-1`, `tts-1-hd` and `gpt-4o-mini-tts` on 2027-01-06. They are every model
its `/v1/audio/speech` endpoint accepts. The named replacement, `gpt-realtime-2.1-mini`, is a
conversational model reached over a WebSocket, and OpenAI does not guarantee it reads text word
for word. In testing it added a word to a Passage while its own transcript reported the text
exactly, so its transcript cannot be used to catch rewording. The measurements and the comparison
with other engines are in `technotes/OpenAI Realtime Speech.md`.

## Decision

**`gemini-3.8-flash-lite-tts` is the default Speech Provider, and the OpenAI provider is
removed.** Gemini's TTS models are dedicated speech models, documented to read their input as a
verbatim transcript, and read every test Passage exactly. Flash-Lite cost about $0.024 a Passage
at 2027 prices, against $0.028 for Realtime and $0.034 for Gemini Flash.

A reader who had chosen OpenAI falls back to the default provider, as any unknown stored provider
does, and is asked for a Google key and a Voice. Their OpenAI key stays stored, unused. The
OpenAI-compatible provider is unaffected: it names `tts-1` only to self-hosted servers.

**Passages stream.** Gemini answers a streamed request with Server-Sent Events carrying base64
PCM. A Passage plays about a second after the request, where waiting for the whole of a long one
takes 10-13 seconds. `SpeechEventStreamDataSource` decodes the events below the cache, so the cache
holds playable audio and a replay never sees an event. `SpeechPcmExtractor` plays the PCM.

## Consequences

The length of a streamed Passage is unknown until it has all arrived. Media3's WAV extractor reads
an unknown size as a Passage about a day long, and the player queues the next Passage 10 seconds
before the current one ends (ADR-0001), so it would never queue it. `SpeechPcmExtractor` reports
no length instead, and Media3 fills it in from the last sample once the download completes.
Gemini produces audio 3-6x faster than it plays, so the length is known well before the 10-second
mark, and ADR-0001's preload rule stands unchanged.

The mini player shows no length for a Passage while it streams in. A replay from the cache knows
its length from the start.

The cache holds uncompressed PCM, about 2.9 MB a minute, several times what the same speech took
as MP3. The 100 MB cache holds about 35 minutes of Gemini audio.

A seek past what has arrived re-requests the Passage from the start and skips the decoded audio
up to the seek point, because an event stream cannot begin partway.

Google retires TTS models quickly: the three before this one lasted 7 to 19 months. Expect to
change the model name in `GeminiSpeechProvider` from time to time.
