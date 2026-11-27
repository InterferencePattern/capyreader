package com.capyreader.app.common

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AudioEnclosure(
    val articleID: String,
    val url: String,
    val title: String,
    val feedName: String,
    val durationSeconds: Long?,
    val artworkUrl: String?,
    // Lets a tap on the media notification land in the feed the audio came from, as an article
    // notification does, rather than resetting the list to its default filter.
    val feedID: String? = null,
) {
    companion object
}

// A Spoken Article is represented by this same type with a synthetic `capytts://` URL --
// see CONTEXT.md. The reader uses this scheme, not missing duration metadata, to tell the
// article it is showing being spoken from a podcast enclosure of the same article playing.
const val SPOKEN_ARTICLE_SCHEME = "capytts"

val AudioEnclosure.isSpokenArticle: Boolean
    get() = url.startsWith("$SPOKEN_ARTICLE_SCHEME://")

val AudioEnclosure.Companion.Saver
    get() = Saver<MutableState<AudioEnclosure?>, String>(
        save = { state ->
            Json.encodeToString(state.value)
        },
        restore = { jsonString ->
            mutableStateOf(Json.decodeFromString(jsonString))
        }
    )
