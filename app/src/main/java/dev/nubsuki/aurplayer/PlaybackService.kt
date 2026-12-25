// Keeps the app alive during music and parties, and shows the song with its controls.
package dev.nubsuki.aurplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.PowerManager
import java.io.IOException
import java.net.URL
import java.util.concurrent.Executors

private const val CHANNEL = "playback"
private const val NOTIFICATION = 1
private const val MAX_AWAKE = 12 * 60 * 60 * 1000L

class PlaybackService : Service() {
    private lateinit var session: MediaSession
    private lateinit var wakeLock: PowerManager.WakeLock
    private val coverThread = Executors.newSingleThreadExecutor()
    private var coverId = ""
    private var cover: Bitmap? = null

    /** Pauses when headphones are unplugged. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onUnplugged()
            control(PlayerAction.PAUSE)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        running = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.playback), NotificationManager.IMPORTANCE_LOW),
        )
        // Without this, the phone falls asleep between songs.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aurplayer:playback")
        wakeLock.setReferenceCounted(false)

        session = MediaSession(this, "AurPlayer")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = tapped(PlayerAction.PLAY)
            override fun onPause() = tapped(PlayerAction.PAUSE)
            override fun onSkipToNext() = tapped(PlayerAction.NEXT)
            override fun onSkipToPrevious() = tapped(PlayerAction.PREVIOUS)
            override fun onSeekTo(position: Long) = tapped(PlayerAction.seek(position))
        })
        session.isActive = true
        registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "play" -> tapped(PlayerAction.PLAY)
            "pause" -> tapped(PlayerAction.PAUSE)
            "next" -> tapped(PlayerAction.NEXT)
            "previous" -> tapped(PlayerAction.PREVIOUS)
        }
        show()
        return START_NOT_STICKY
    }

    /** In someone else's party, only the host has control. */
    private fun tapped(action: PlayerAction) {
        if (partyHost == null) control(action)
    }

    override fun onDestroy() {
        running = null
        unregisterReceiver(unplugged)
        coverThread.shutdown()
        wakeLock.release()
        session.release()
    }

    private fun show() {
        val host = partyHost
        // A party can start before its first song.
        val song = song ?: partySong(host).takeIf { inParty } ?: return stopSelf()
        // A party needs its connection, even when the song is paused.
        if (song.playing || inParty) wakeLock.acquire(MAX_AWAKE) else wakeLock.release()
        if (song.id != coverId) loadCover(song.id)

        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, song.duration)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover)
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    if (host != null) 0 else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                )
                .setState(
                    if (song.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    song.position,
                    if (song.playing) 1f else 0f,
                )
                .build(),
        )
        startForeground(
            NOTIFICATION, notification(song), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
    }

    private fun partySong(host: String?) =
        Song("", "Listen Along", if (host != null) "Listening with $host" else "Hosting a party", false, 0, 0)

    private fun notification(song: Song): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val style = Notification.MediaStyle().setMediaSession(session.sessionToken)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_music)
            .setLargeIcon(cover)
            .setContentTitle(song.title)
            .setContentText(song.artist)
            .setContentIntent(openApp)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(song.playing || inParty)
            .setStyle(style)
        if (partyHost != null) return builder.build()

        style.setShowActionsInCompactView(0, 1, 2)
        return builder
            .addAction(button("previous", R.string.previous, android.R.drawable.ic_media_previous))
            .addAction(
                if (song.playing) button("pause", R.string.pause, android.R.drawable.ic_media_pause)
                else button("play", R.string.play, android.R.drawable.ic_media_play),
            )
            .addAction(button("next", R.string.next, android.R.drawable.ic_media_next))
            .build()
    }

    private fun button(action: String, label: Int, icon: Int): Notification.Action {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        val pending = PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), pending)
            .build()
    }

    private fun loadCover(id: String) {
        coverId = id
        cover = null
        if (!Regex("[\\w-]+").matches(id)) return
        coverThread.execute {
            val image = try {
                URL("https://i.ytimg.com/vi/$id/hqdefault.jpg").openStream().use(BitmapFactory::decodeStream)
            } catch (_: IOException) {
                null
            } ?: return@execute
            // Cuts off the black bars around the cover.
            val size = image.height * 3 / 4
            val square = Bitmap.createBitmap(
                image, (image.width - size) / 2, (image.height - size) / 2, size, size,
            )
            mainExecutor.execute {
                if (running == this && id == coverId) {
                    cover = square
                    show()
                }
            }
        }
    }

    companion object {
        /** Controls the page's player. Set while the main screen exists. */
        var control: (PlayerAction) -> Unit = {}
        var onUnplugged: () -> Unit = {}
        private var running: PlaybackService? = null
        private var song: Song? = null

        /** Null when not in someone else's party. */
        private var partyHost: String? = null

        /** True in any party, also our own. */
        private var inParty = false

        fun update(context: Context, newSong: Song) {
            song = newSong
            refresh(context, start = newSong.playing)
        }

        /** [hostName] is null in our own party. */
        fun setParty(context: Context, inParty: Boolean, hostName: String? = null) {
            this.inParty = inParty
            partyHost = hostName
            refresh(context, start = inParty)
        }

        private fun refresh(context: Context, start: Boolean) {
            val service = running
            if (service != null) service.show()
            else if (start) try {
                context.startForegroundService(Intent(context, PlaybackService::class.java))
            } catch (_: IllegalStateException) {
                // Android only allows this while the app is open.
            }
        }

        fun stop(context: Context) {
            song = null
            partyHost = null
            inParty = false
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }
}
