// A small Socket.IO client for Listen Along.
package dev.nubsuki.aurplayer

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val LOST = "the connection was lost"

/** Answers to [SocketIo.ask] have an empty name. */
class SocketEvent(val name: String, val data: JSONObject)

/** Calls [onEvent] and [onLost] on the main thread, and never after [close]. */
class SocketIo(
    http: OkHttpClient,
    server: String,
    private val onConnected: () -> Unit,
    private val onEvent: (SocketEvent) -> Unit,
    private val onLost: (error: String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var closed = false

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("40")
        }

        override fun onMessage(webSocket: WebSocket, text: String) = onMain { receive(text) }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = onMain { lose(LOST) }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            onMain { lose("the server cannot be reached") }
    }

    private val socket = http.newWebSocket(
        Request.Builder().url("$server/socket.io/?EIO=4&transport=websocket").build(), listener,
    )

    fun emit(name: String, data: JSONObject) {
        socket.send("42" + JSONArray().put(name).put(data))
    }

    /** Like [emit], but the server answers. */
    fun ask(name: String, data: JSONObject) {
        socket.send("420" + JSONArray().put(name).put(data))
    }

    fun close() {
        closed = true
        socket.send("41")
        socket.close(1000, null)
    }

    private fun onMain(task: () -> Unit) {
        main.post { if (!closed) task() }
    }

    private fun lose(error: String) {
        closed = true
        socket.cancel()
        onLost(error)
    }

    private fun receive(text: String) {
        when {
            // Ping and pong.
            text == "2" -> socket.send("3")
            text == "1" || text == "41" -> lose(LOST)
            text.startsWith("40") -> onConnected()
            text.startsWith("44") -> lose("the server is full")
            else -> readEvent(text)?.let(onEvent)
        }
    }
}

/** Reads `42["name",{...}]`, or the answer `430[{...}]`. */
fun readEvent(text: String): SocketEvent? {
    val answer = text.startsWith("43")
    if (!answer && !text.startsWith("42")) return null
    return try {
        val items = JSONArray(text.drop(2).trimStart { it.isDigit() })
        val name = if (answer) "" else items.getString(0)
        SocketEvent(name, items.optJSONObject(if (answer) 0 else 1) ?: JSONObject())
    } catch (_: JSONException) {
        null
    }
}
