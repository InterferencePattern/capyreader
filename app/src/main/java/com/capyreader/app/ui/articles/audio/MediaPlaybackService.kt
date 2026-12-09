package com.capyreader.app.ui.articles.audio

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.capyreader.app.MainActivity
import com.capyreader.app.R
import com.capyreader.app.ui.DeepLink
import com.capyreader.app.ui.articles.audio.speech.SpeechCacheFlagResolver
import com.capyreader.app.ui.articles.audio.speech.SpeechDataSourceResolver
import com.capyreader.app.ui.articles.audio.speech.SpeechEventStreamDataSource
import com.capyreader.app.ui.articles.audio.speech.SpeechPcmExtractor
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.jocmp.capy.accounts.baseHttpClient
import java.io.File

private const val CACHE_SIZE_BYTES = 100L * 1024L * 1024L

@UnstableApi
class MediaPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var cache: SimpleCache? = null

    companion object {
        const val CUSTOM_COMMAND_SKIP_BACK = "SKIP_BACK_30"
        const val CUSTOM_COMMAND_SKIP_FORWARD = "SKIP_FORWARD_30"

        /** Media item extras naming the article the audio belongs to. */
        const val ARTICLE_ID_KEY = "article_id"
        const val FEED_ID_KEY = "feed_id"
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val cacheDir = File(cacheDir, "audio_cache")
        val databaseProvider = StandaloneDatabaseProvider(this)
        cache =
            SimpleCache(cacheDir, LeastRecentlyUsedCacheEvictor(CACHE_SIZE_BYTES), databaseProvider)

        val okHttpClient = baseHttpClient()
        val okHttpDataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        // Rewrites a Spoken Article's synthetic `capytts://` playlist item into the POST that
        // fetches its Passage audio; podcast enclosure URLs pass through unchanged. See
        // ADR-0001.
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(
            okHttpDataSourceFactory,
            SpeechDataSourceResolver(),
        )
        val cacheDataSourceFactory = CacheDataSource.Factory()
            // Below the cache, so it stores the playable PCM rather than the provider's events.
            .setUpstreamDataSourceFactory(SpeechEventStreamDataSource.Factory(resolvingDataSourceFactory))
            .also { factory ->
                cache?.let {
                    factory.setCache(it)
                }
            }

        // Above the cache, so a Passage is still written to it despite its length being unknown
        // until the download finishes.
        val cacheableDataSourceFactory = ResolvingDataSource.Factory(
            cacheDataSourceFactory,
            SpeechCacheFlagResolver(),
        )

        val mediaSourceFactory = DefaultMediaSourceFactory(this, SpeechPcmExtractor.Factory())
            .setDataSourceFactory(cacheableDataSourceFactory)

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(SkipCalculator.SKIP_DURATION_MS)
            .setSeekForwardIncrementMs(SkipCalculator.SKIP_DURATION_MS)
            .build()

        val notificationProvider = DefaultMediaNotificationProvider(this)
        notificationProvider.setSmallIcon(R.drawable.capy_icon_small)
        setMediaNotificationProvider(notificationProvider)

        val player = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .remove(Player.COMMAND_SEEK_TO_NEXT)
                    .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> false

                    else -> super.isCommandAvailable(command)
                }
            }
        }

        // Tapping the notification body opens the article being played, which changes as the
        // playlist moves on.
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaSession?.setSessionActivity(sessionActivity(mediaItem))
            }
        })

        mediaSession = MediaSession.Builder(this, player)
            .setCallback(MediaSessionCallback())
            .setSessionActivity(sessionActivity(player.currentMediaItem))
            .build()
    }

    private fun sessionActivity(mediaItem: MediaItem?): PendingIntent {
        val extras = mediaItem?.mediaMetadata?.extras
        val articleID = extras?.getString(ARTICLE_ID_KEY)
        // MainActivity is singleTask, so an open app takes this through onNewIntent rather than
        // being rebuilt. With nothing playing, the tap just brings the app forward.
        val intent = if (articleID == null) {
            Intent(this, MainActivity::class.java)
        } else {
            Intent(
                Intent.ACTION_VIEW,
                DeepLink.articleUri(
                    articleID = articleID,
                    feedID = extras.getString(FEED_ID_KEY),
                ),
                this,
                MainActivity::class.java,
            )
        }

        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player?.playWhenReady == false || player?.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        cache?.release()
        cache = null
        super.onDestroy()
    }

    private inner class MediaSessionCallback : MediaSession.Callback {
        @OptIn(UnstableApi::class)
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val skipBackCommand = SessionCommand(CUSTOM_COMMAND_SKIP_BACK, Bundle.EMPTY)
            val skipForwardCommand = SessionCommand(CUSTOM_COMMAND_SKIP_FORWARD, Bundle.EMPTY)

            val skipBackButton = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_30)
                .setDisplayName(getString(R.string.audio_player_skip_back))
                .setSessionCommand(skipBackCommand)
                .build()

            val skipForwardButton = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
                .setDisplayName(getString(R.string.audio_player_skip_forward))
                .setSessionCommand(skipForwardCommand)
                .build()

            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(skipBackCommand)
                        .add(skipForwardCommand)
                        .build()
                )
                .setMediaButtonPreferences(ImmutableList.of(skipBackButton, skipForwardButton))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                CUSTOM_COMMAND_SKIP_BACK -> {
                    val newPosition = SkipCalculator.skipBack(player.currentPosition)
                    player.seekTo(newPosition)
                }

                CUSTOM_COMMAND_SKIP_FORWARD -> {
                    val newPosition = SkipCalculator.skipForward(player.currentPosition, player.duration)
                    player.seekTo(newPosition)
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }
}
