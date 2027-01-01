// Saves songs to the phone, also while the app is hidden.
package dev.nubsuki.aurplayer.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import dev.nubsuki.aurplayer.R
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

private const val CHANNEL = "saving"
private const val NOTIFICATION = 2
private const val TRIES = 3
private const val WAIT_BEFORE_RETRY = 3000L

/** The songs that wait to be saved. */
object SaveQueue {
    private val waiting = LinkedHashMap<String, Track>()
    private var current = ""
    private var percent = 0
    private var error = ""
    private var finished = 0

    /** Runs on the thread that saves, or where the change was made. */
    @Volatile
    var onChange: () -> Unit = {}

    fun add(context: Context, tracks: List<Track>) {
        synchronized(this) {
            error = ""
            tracks.associateByTo(waiting) { it.id }
        }
        onChange()
        context.startForegroundService(Intent(context, SaveService::class.java))
    }

    fun cancel(ids: Collection<String>) {
        synchronized(this) { waiting.keys.removeAll(ids.toSet()) }
        onChange()
    }

    fun cancelAll(reason: String = "") {
        synchronized(this) {
            waiting.clear()
            error = reason
        }
        onChange()
    }

    @Synchronized
    fun next(): Track? {
        val track = waiting.values.firstOrNull()
        current = track?.id.orEmpty()
        percent = 0
        return track
    }

    @Synchronized
    fun left() = waiting.size

    @Synchronized
    fun isWaiting(id: String) = id in waiting

    /** False when it was cancelled. */
    fun progress(id: String, newPercent: Int): Boolean {
        synchronized(this) {
            if (id !in waiting) return false
            if (newPercent == percent) return true
            percent = newPercent
        }
        onChange()
        return true
    }

    fun finished(id: String) {
        synchronized(this) {
            waiting.remove(id)
            finished++
        }
        onChange()
    }

    fun failed(id: String, reason: String) {
        synchronized(this) {
            waiting.remove(id)
            error = reason
        }
        onChange()
    }

    /** What the page shows. Has each error only once. */
    @Synchronized
    fun toJson(): JSONObject = JSONObject()
        .put("waiting", JSONArray(waiting.keys))
        .put("current", current)
        .put("percent", percent)
        .put("finished", finished)
        .put("error", error)
        .also { error = "" }
}

class SaveService : Service() {
    private val thread = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.saving), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        showNotification()
        thread.execute {
            saveAll()
            // Only stops if no song was added after this one.
            mainExecutor.execute { stopSelf(startId) }
        }
        return START_NOT_STICKY
    }

    /** Android limits how long this can run in one day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        SaveQueue.cancelAll("Android stopped saving songs. Open the app to go on.")
        stopSelf()
    }

    override fun onDestroy() = thread.shutdown()

    private fun saveAll() {
        val library = Library.get(this)
        while (true) {
            val track = SaveQueue.next() ?: return
            showNotification()
            try {
                saveSong(library, track)
                SaveQueue.finished(track.id)
            } catch (e: NoConnectionException) {
                SaveQueue.cancelAll("${e.message}. Songs are no longer being saved.")
            } catch (e: NoSpaceException) {
                SaveQueue.cancelAll("${e.message}. Songs are no longer being saved.")
            } catch (e: ServerException) {
                SaveQueue.failed(track.id, "Could not save ${track.title}: ${e.message}")
            }
        }
    }

    /** Tries again after a short break in the connection. */
    private fun saveSong(library: Library, track: Track) {
        repeat(TRIES - 1) {
            try {
                return library.saveSong(track) { SaveQueue.progress(track.id, it) }
            } catch (_: NoConnectionException) {
                Thread.sleep(WAIT_BEFORE_RETRY)
                if (!SaveQueue.isWaiting(track.id)) return
            }
        }
        library.saveSong(track) { SaveQueue.progress(track.id, it) }
    }

    private fun showNotification() =
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    private fun notification(): Notification {
        val left = SaveQueue.left()
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, OfflineActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(getString(R.string.saving))
            .setContentText(resources.getQuantityString(R.plurals.songs_left, left, left))
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }
}
