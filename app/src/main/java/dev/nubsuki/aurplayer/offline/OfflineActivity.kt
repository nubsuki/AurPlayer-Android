// The screen of the Library. Shares nothing with YouTube Music.
package dev.nubsuki.aurplayer.offline

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.webkit.WebResourceResponse
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.nubsuki.aurplayer.AppPage
import dev.nubsuki.aurplayer.MainActivity
import dev.nubsuki.aurplayer.Reply
import dev.nubsuki.aurplayer.setOffline
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val ASK_LOCAL_NETWORK = 1

class OfflineActivity : Activity() {
    private lateinit var library: Library
    private lateinit var page: OfflinePage
    private lateinit var connection: ListenableFuture<MediaController>

    /** Null until the player is ready. */
    private var player: MediaController? = null

    /** Continues the login after Android asked for the local network. */
    private var onPermission: ((allowed: Boolean) -> Unit)? = null
    private var insets = JSONObject()

    /** More than one, so a slow server does not block the rest. */
    private val threads = Executors.newCachedThreadPool()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = Library.get(this)
        page = OfflinePage()
        val root = FrameLayout(this)
        root.addView(page)
        root.setOnApplyWindowInsetsListener { view, windowInsets ->
            fitPage(view.resources.displayMetrics.density, windowInsets)
            view.setPadding(0, 0, 0, windowInsets.getInsets(WindowInsets.Type.ime()).bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                ::goBack,
            )
        }
        SaveQueue.onChange = { runOnUiThread { tellPage("showQueue", SaveQueue.toJson()) } }
        connectPlayer()
    }

    // The page

    private fun tellPage(function: String, data: JSONObject) {
        if (!isDestroyed) page.evaluateJavascript("window.$function?.($data)", null)
    }

    /** The page draws behind the system bars and keeps its buttons clear of them. */
    private fun fitPage(density: Float, windowInsets: WindowInsets) {
        val bars = windowInsets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        val keyboard = windowInsets.isVisible(WindowInsets.Type.ime())
        insets = JSONObject()
            .put("top", bars.top / density)
            .put("right", bars.right / density)
            .put("bottom", if (keyboard) 0 else bars.bottom / density)
            .put("left", bars.left / density)
        tellPage("showInsets", insets)
    }

    /** Commands from the page in `assets/offline`. */
    private fun runCommand(name: String, args: JSONObject, reply: Reply) {
        when (name) {
            "ready" -> {
                tellPage("showInsets", insets)
                tellPage("showQueue", SaveQueue.toJson())
                showPlayer()
                reply(null, null)
            }
            "go_online" -> {
                reply(null, null)
                goOnline()
            }
            "library" -> inBackground(reply) { library.toJson() }
            "log_in" -> logIn(args, reply)
            "log_out" -> {
                stopPlayer()
                SaveQueue.cancelAll()
                inBackground(reply) { library.logOut(args.getBoolean("keepSongs")) }
            }
            "refresh" -> refresh(reply) { library.refreshPlaylists() }
            "refresh_playlist" -> refresh(reply) { library.refreshPlaylist(args.getString("id")) }
            "set_pinned" -> inBackground(reply) {
                library.setPinned(args.getString("id"), args.getBoolean("pinned"))
            }
            "set_save_played" -> {
                library.savePlayed = args.getBoolean("on")
                reply(null, null)
            }
            "tracks" -> inBackground(reply) {
                library.tracks(args.getString("id"))?.let { list -> JSONArray(list.map { it.toJson() }) }
            }
            "songs" -> inBackground(reply) { songs(args.getString("query"), args.getInt("offset")) }
            "save" -> inBackground(reply) {
                SaveQueue.add(this, library.findTracks(ids(args)).filterNot { library.isSaved(it.id) })
            }
            "cancel_saving" -> {
                SaveQueue.cancel(ids(args))
                reply(null, null)
            }
            "remove_saved" -> inBackground(reply) { library.removeSaved(ids(args)) }
            "remove_playlist" -> inBackground(reply) { library.removePlaylist(args.getString("id")) }
            else -> {
                player?.let { control(it, name, args) }
                reply(null, null)
            }
        }
    }

    /** Without a connection, only the saved songs. */
    private fun songs(query: String, offset: Int): JSONObject {
        var reached = true
        val songs = try {
            library.songs(query, offset)
        } catch (_: NoConnectionException) {
            reached = false
            library.searchSaved(query)
        }
        return JSONObject()
            .put("reached", reached)
            .put("songs", JSONArray(songs.map { it.toJson() }))
    }

    private fun ids(args: JSONObject) = args.getJSONArray("ids").let { ids -> List(ids.length(), ids::getString) }

    /** Runs [task] in the background and replies with its result. */
    private fun inBackground(reply: Reply, task: () -> Any?) = threads.execute {
        var result: Any? = null
        var error: String? = null
        try {
            result = task().takeIf { it != Unit }
        } catch (e: ServerException) {
            error = e.message
        } catch (e: JSONException) {
            error = "Unexpected data: ${e.message}"
        }
        runOnUiThread { if (!isDestroyed) reply(result, error) }
    }

    /** Replies whether the server could be reached. */
    private fun refresh(reply: Reply, task: () -> Unit) = inBackground(reply) {
        try {
            task()
            true
        } catch (_: NoConnectionException) {
            false
        }
    }

    // Login

    private fun logIn(args: JSONObject, reply: Reply) {
        val server = args.getString("server")
        val logIn = {
            inBackground(reply) {
                library.logIn(server, args.getString("username"), args.getString("password"))
            }
        }
        threads.execute {
            val ask = needsPermission() && isLocal(server)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (!ask) logIn()
                else {
                    onPermission = { allowed ->
                        if (allowed) logIn()
                        else reply(null, "Allow nearby devices for AurPlayer to reach a server at home")
                    }
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), ASK_LOCAL_NETWORK)
                }
            }
        }
    }

    /** New Android versions protect the devices in the user's home. */
    private fun needsPermission() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code != ASK_LOCAL_NETWORK) return
        onPermission?.invoke(results.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        onPermission = null
    }

    // Player

    private fun connectPlayer() {
        val token = SessionToken(this, ComponentName(this, OfflinePlayer::class.java))
        connection = MediaController.Builder(this, token).buildAsync()
        connection.addListener({
            player = try {
                connection.get()
            } catch (_: ExecutionException) {
                null
            } catch (_: CancellationException) {
                null
            }
            player?.addListener(PlayerListener())
            showPlayer()
        }, mainExecutor)
    }

    private inner class PlayerListener : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = showPlayer()

        override fun onPlayerError(error: PlaybackException) {
            val title = player?.currentMediaItem?.mediaMetadata?.title ?: return
            tellPage("showProblem", JSONObject().put("text", "Could not play $title"))
        }
    }

    private fun showPlayer() {
        val player = player ?: return
        val song = player.currentMediaItem
        val state = JSONObject()
            .put("shuffle", player.shuffleModeEnabled)
            .put("repeat", player.repeatMode)
        if (song != null) {
            val details = song.mediaMetadata
            state.put("id", song.mediaId)
                .put("title", details.title)
                .put("artist", details.artist)
                .put("album", details.albumTitle)
                .put("cover", details.artworkUri?.lastPathSegment)
                .put("playing", player.playWhenReady && isActive(player))
                .put("loading", player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                .put("position", player.currentPosition)
                .put("duration", player.duration.takeIf { it != C.TIME_UNSET } ?: 0)
        }
        tellPage("showPlayer", state)
    }

    private fun isActive(player: Player) =
        player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING

    @OptIn(UnstableApi::class)
    private fun control(player: MediaController, name: String, args: JSONObject) {
        when (name) {
            "play_songs" -> {
                val shuffle = args.getBoolean("shuffle")
                val ids = ids(args)
                player.shuffleModeEnabled = shuffle
                val start = if (shuffle) ids.indices.random() else args.getInt("start")
                player.setMediaItems(
                    ids.map { MediaItem.Builder().setMediaId(it).build() }, start, C.TIME_UNSET,
                )
                player.prepare()
                player.play()
            }
            // Also starts again after the end or an error.
            "play_pause" -> Util.handlePlayPauseButtonAction(player)
            "next" -> player.seekToNext()
            "previous" -> player.seekToPrevious()
            "seek" -> player.seekTo(args.getLong("position"))
            "shuffle" -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            "repeat" -> player.repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    private fun stopPlayer() {
        player?.stop()
        player?.clearMediaItems()
    }

    private fun goOnline() {
        stopPlayer()
        stopService(Intent(this, OfflinePlayer::class.java))
        setOffline(this, false)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    // Android events

    override fun onStart() {
        super.onStart()
        page.onResume()
        showPlayer()
    }

    override fun onStop() {
        page.onPause()
        super.onStop()
    }

    // Only used before Android 13.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    private fun goBack() = page.evaluateJavascript("window.goBack?.()") { closed ->
        if (closed != "true") moveTaskToBack(true)
    }

    override fun onDestroy() {
        SaveQueue.onChange = {}
        MediaController.releaseFuture(connection)
        threads.shutdown()
        page.destroy()
        super.onDestroy()
    }

    @SuppressLint("ViewConstructor")
    private inner class OfflinePage : AppPage(this, "offline", ::runCommand) {
        init {
            // Remembers how big the playlists are.
            settings.domStorageEnabled = true
        }

        /** Covers are at `/cover/<id>`. */
        override fun otherFile(url: Uri): WebResourceResponse {
            val file = url.lastPathSegment?.let(library::cover) ?: return notFound()
            val headers = mapOf("Cache-Control" to "max-age=86400")
            return WebResourceResponse("image/webp", null, 200, "OK", headers, file.inputStream())
        }

        override fun onGone() = recreate()
    }
}
