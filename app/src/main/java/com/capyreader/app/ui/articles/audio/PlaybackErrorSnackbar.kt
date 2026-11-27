package com.capyreader.app.ui.articles.audio

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.capyreader.app.R
import org.koin.compose.koinInject

/**
 * Reports why playback stopped. It stays up until it is acted on or swiped away, so a failure
 * can't vanish before it is read; and it goes on its own once playback starts again, whichever
 * control restarted it, because the effect is keyed on the error and leaving it cancels the
 * snackbar.
 *
 * A rejected key offers Settings, since retrying with the same key fails the same way; anything
 * else offers Retry, which resumes at the Passage that failed. See issue 03.
 */
@Composable
fun PlaybackErrorSnackbar(
    snackbarHostState: SnackbarHostState,
    onNavigateToListenSettings: () -> Unit,
    audioController: AudioPlayerController = koinInject(),
) {
    val error by audioController.playbackError.collectAsState()
    val message = error?.let { stringResource(it.message) }
    val actionLabel = stringResource(
        if (error == PlaybackError.Credentials) R.string.audio_player_error_open_settings
        else R.string.audio_player_error_retry
    )

    LaunchedEffect(error) {
        val current = error ?: return@LaunchedEffect

        val result = snackbarHostState.showSnackbar(
            message = message.orEmpty(),
            actionLabel = actionLabel,
            withDismissAction = true,
            duration = SnackbarDuration.Indefinite,
        )

        if (result == SnackbarResult.ActionPerformed) {
            if (current == PlaybackError.Credentials) {
                onNavigateToListenSettings()
            } else {
                audioController.resume()
            }
        }
    }
}
