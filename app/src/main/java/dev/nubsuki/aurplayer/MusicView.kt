// The YouTube Music page. Keeps playing when the app is hidden.
package dev.nubsuki.aurplayer

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject

const val MUSIC_ORIGIN = "https://$PLUGIN_HOST"

/** Whether the phone's WebView is new enough for plugins and background play. */
fun canAddScripts() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
    WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "RequiresFeature")
class MusicView(
    context: Context,
    onSong: (Song) -> Unit,
    onGear: (message: String) -> Unit,
    onPluginRequest: (request: JSONObject, reply: Reply) -> Unit,
) : WebView(context) {
    init {
        setBackgroundColor(context.getColor(R.color.background))
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        // Lets the next song start without a tap.
        settings.mediaPlaybackRequiresUserGesture = false
        webChromeClient = WebChromeClient()

        if (canAddScripts()) {
            WebViewCompat.addWebMessageListener(this, "aurplayerPlayer", setOf(MUSIC_ORIGIN)) {
                    _, message, _, isMainFrame, _ ->
                if (isMainFrame) readSong(message.data.orEmpty())?.let(onSong)
            }
            // See `assets/gear.js`.
            WebViewCompat.addWebMessageListener(this, "aurplayerGear", setOf(MUSIC_ORIGIN)) {
                    _, message, _, isMainFrame, _ ->
                if (isMainFrame) onGear(message.data.orEmpty())
            }
            // Used by `aurplayer.send` in plugins.
            WebViewCompat.addWebMessageListener(this, "aurplayerServer", setOf(MUSIC_ORIGIN)) {
                    _, message, _, isMainFrame, replyProxy ->
                val request = readRequest(message.data.orEmpty())
                if (isMainFrame && request != null) {
                    onPluginRequest(request, replyProxy.replyTo(request.opt("id")))
                }
            }
            for (name in listOf("player.js", "gear.js", "tap.js")) {
                val script = context.assets.open(name).bufferedReader().use { it.readText() }
                WebViewCompat.addDocumentStartJavaScript(this, script, setOf(MUSIC_ORIGIN))
            }
        }
    }

    // The page pauses the music when it knows that it is hidden.
    override fun onWindowVisibilityChanged(visibility: Int) =
        super.onWindowVisibilityChanged(View.VISIBLE)

    fun control(action: PlayerAction) = evaluateJavascript(
        "document.getElementById('movie_player')?.${action.code}", null,
    )

    private fun readRequest(json: String): JSONObject? = try {
        JSONObject(json)
    } catch (_: JSONException) {
        null
    }
}

/** Reads a song from `assets/player.js` or `assets/host-song.js`. */
fun readSong(json: String): Song? = try {
    val song = JSONObject(json)
    Song(
        id = song.getString("id"),
        title = song.getString("title"),
        artist = song.getString("artist"),
        playing = song.getBoolean("playing"),
        position = (song.getDouble("position") * 1000).toLong(),
        duration = (song.getDouble("duration") * 1000).toLong(),
    )
} catch (_: JSONException) {
    null
}

/** Times are in milliseconds. */
data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val playing: Boolean,
    val position: Long,
    val duration: Long,
)

/** What the controls can do, as code for the page's player. */
class PlayerAction private constructor(val code: String) {
    companion object {
        val PLAY = PlayerAction("playVideo()")
        val PAUSE = PlayerAction("pauseVideo()")
        val NEXT = PlayerAction("nextVideo()")
        val PREVIOUS = PlayerAction("previousVideo()")
        fun seek(position: Long) = PlayerAction("seekTo(${position / 1000.0}, true)")
    }
}
