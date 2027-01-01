// Plays the songs of the Library in the background, with controls in the notifications.
package dev.nubsuki.aurplayer.offline

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.nubsuki.aurplayer.R
import java.util.concurrent.Executors

private const val SCHEME = "aurplayer"

@OptIn(UnstableApi::class)
class OfflinePlayer : MediaSessionService() {
    private lateinit var library: Library
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private val saveThread = Executors.newSingleThreadExecutor()

    /** The id of the song that plays, for the thread that saves. */
    @Volatile
    private var current = ""

    override fun onCreate() {
        super.onCreate()
        library = Library.get(this)
        val files = songFiles()
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(files))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(SkipUnreachable())
        player.addListener(SavePlayed())
        library.onSavePlayed = { mainExecutor.execute(::saveCurrent) }

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, OfflineActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaSession.Builder(this, player)
            .setId("offline")
            .setSessionActivity(openApp)
            .setBitmapLoader(
                CacheBitmapLoader(
                    DataSourceBitmapLoader.Builder(this).setDataSourceFactory(files).build(),
                ),
            )
            .setCallback(AddSongs())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_music) },
        )
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        library.onSavePlayed = {}
        current = ""
        saveThread.shutdown()
        session.release()
        player.release()
        super.onDestroy()
    }

    /** Finds the real address late, so the login stays out of the session. */
    private fun songFiles(): DataSource.Factory = ResolvingDataSource.Factory(
        DefaultDataSource.Factory(this, OkHttpDataSource.Factory(httpClient)),
    ) { request ->
        val id = request.uri.lastPathSegment.orEmpty()
        request.withUri(
            when (request.uri.host) {
                "song" -> library.source(id)
                else -> library.cover(id)?.let(Uri::fromFile) ?: throw ServerException("No cover")
            },
        )
    }

    /** The page only sends the ids of songs. */
    private inner class AddSongs : MediaSession.Callback {
        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            items: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            Futures.immediateFuture(library.findTracks(items.map { it.mediaId }).map(::mediaItem))
    }

    private inner class SavePlayed : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            current = item?.mediaId.orEmpty()
            saveCurrent()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = saveCurrent()
    }

    /** Saves the song that plays, if the user wants that. */
    private fun saveCurrent() {
        val id = current
        if (!library.savePlayed || !player.isPlaying || saveThread.isShutdown) return
        if (library.isSaved(id) || SaveQueue.isWaiting(id)) return
        val track = library.findTracks(listOf(id)).firstOrNull() ?: return
        saveThread.execute { saveSong(track) }
    }

    private fun saveSong(track: Track) {
        if (library.isSaved(track.id)) return
        try {
            // Stops when the user skips the song.
            library.saveSong(track) { library.savePlayed && track.id == current }
            if (library.isSaved(track.id)) SaveQueue.finished(track.id)
        } catch (_: NoConnectionException) {
            // Tries again the next time it plays.
        } catch (e: ServerException) {
            SaveQueue.failed(track.id, "Could not save ${track.title}: ${e.message}")
        }
    }

    /** Without internet, goes on with the next saved song. */
    private inner class SkipUnreachable : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            var index = player.nextMediaItemIndex
            // Follows the shuffled order. Ends when every song was checked.
            repeat(player.mediaItemCount) {
                if (index == C.INDEX_UNSET) return
                if (library.isSaved(player.getMediaItemAt(index).mediaId)) {
                    player.seekTo(index, 0)
                    player.prepare()
                    return
                }
                index = player.currentTimeline.getNextWindowIndex(
                    index, player.repeatMode, player.shuffleModeEnabled,
                )
            }
        }
    }
}

private fun mediaItem(track: Track) = MediaItem.Builder()
    .setMediaId(track.id)
    .setUri(address("song", track.id))
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setArtworkUri(track.cover.ifEmpty { null }?.let { address("cover", it) })
            .build(),
    )
    .build()

private fun address(kind: String, id: String): Uri =
    Uri.Builder().scheme(SCHEME).authority(kind).appendPath(id).build()
