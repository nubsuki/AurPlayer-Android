// Listen Along: hosts a party, or joins someone else's and follows its song.
package dev.nubsuki.aurplayer

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private const val SERVER = "https://aurplayer.nubsuki.xyz"
private const val JOIN_TIMEOUT = 15_000L
private const val RETRY_DELAY = 3_000L
private const val GUEST_RETRIES = 10

/** More, because the server keeps a party open for a while without its host. */
private const val HOST_RETRIES = 30
private const val CLOCK_CHECKS = 5

private const val SONG_CHECK = 1_000L

/** How often guests hear from the host, even when nothing changed. */
private const val PLAYING_INTERVAL = 2_000L
private const val PAUSED_INTERVAL = 10_000L

/** A bigger jump means that the host skipped. */
private const val SKIP = 1_500L

/** How long a song may take to open. */
private const val OPEN_SONG_TIME = 8_000L

/** How to open a song, best first. See `assets/guest-sync.js`. */
private val WAYS = listOf("app", "page", "video")

private class Party(val code: String, val hostName: String, val members: JSONArray)

/** Use only on the main thread. */
class ListenAlong(private val context: Context, private val music: MusicView) {
    private val main = Handler(Looper.getMainLooper())
    private val settings = context.getSharedPreferences("listen-along", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val guestSync by lazy { asset("guest-sync.js") }
    private val hostSong by lazy { asset("host-song.js") }
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        // Notices a lost connection.
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    private var username
        get() = settings.getString("username", null).orEmpty()
        set(name) = settings.edit().putString("username", name).apply()

    /** The code of the party we are in. Kept while the connection is lost. */
    private var wanted: String? = null

    /** Proves to the server that the party is ours. Null in someone else's party. */
    private var hostToken: String? = null
    private var party: Party? = null
    private var connecting = false
    private var message = ""

    private var socket: SocketIo? = null
    private var retries = 0
    private var destroyed = false
    private val reconnect = Runnable { connect() }
    private val timeout = Runnable { retry("the server did not answer") }

    // The server's time, because every phone's clock is a bit off.
    private var clockOffset = 0L
    private var bestTrip = Long.MAX_VALUE
    private var clockChecks = 0
    private var asked = 0L

    private var songId = ""
    private var tries = 0
    private var lastTry = 0L

    // What the guests know.
    private var sentSong: Song? = null
    private var sentAt = 0L
    private val checkSong = Runnable { sendSong() }

    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    // Commands from `assets/settings/listen-along.js`

    fun status(): JSONObject = JSONObject()
        .put("username", username)
        .put("connecting", connecting)
        .put("message", message)
        .put("party", party?.let {
            JSONObject().put("code", it.code).put("hostName", it.hostName).put("members", it.members)
                .put("hosting", hostToken != null)
        })

    fun setUsername(name: String, reply: Reply) {
        val valid = checkUsername(name)
            ?: return reply(null, "Use 3 to 24 letters, numbers, spaces, hyphens or underscores.")
        if (wanted != null) return reply(null, "Leave the party to change your name.")
        username = valid
        reply(null, null)
    }

    fun openParties(reply: Reply) = load("api/parties", reply = reply)

    fun host(reply: Reply) {
        if (username.isEmpty()) return reply(null, "Choose a name first.")
        if (hostToken != null) return reply(null, null)
        load("api/party/create", JSONObject().put("hostName", username)) { created, error ->
            if (created is JSONObject) {
                leave()
                wanted = created.optString("partyId")
                hostToken = created.optString("hostToken")
                connect()
            }
            reply(null, error)
        }
    }

    /** Checks the party first, so a wrong code does not end the current one. */
    fun join(code: String, reply: Reply) {
        if (username.isEmpty()) return reply(null, "Choose a name first.")
        if (!Regex("[A-Z0-9]+").matches(code)) return reply(null, "This is not a party code.")
        if (code == wanted) return reply(null, null)
        load("api/party/$code") { _, error ->
            if (error == null) {
                leave()
                wanted = code
                connect()
            }
            reply(null, error)
        }
    }

    /** Also ends our own party. */
    fun leave(reason: String = "") {
        message = reason
        if (wanted == null) return
        wanted = null
        hostToken = null
        party = null
        retries = 0
        disconnect()
        connecting = false
        music.evaluateJavascript("window.__aurplayerUnlock?.()", null)
        PlaybackService.setParty(context, inParty = false)
    }

    /** The music must not go on through the phone's speaker. */
    fun onUnplugged() {
        if (wanted != null && hostToken == null) leave("You left the party because the headphones were unplugged.")
    }

    fun destroy() {
        destroyed = true
        leave()
        http.dispatcher.executorService.shutdown()
    }

    // Connection

    /** Sends [body] if there is one. */
    private fun load(path: String, body: JSONObject? = null, reply: Reply) {
        val json = body?.toString()?.toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("$SERVER/$path").apply { if (json != null) post(json) }.build()
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) =
                answer(null, "The server cannot be reached.")

            override fun onResponse(call: Call, response: Response) {
                val json = try {
                    JSONTokener(response.use { it.body.string() }).nextValue()
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                }
                when {
                    json is JSONObject && json.has("error") -> answer(null, json.optString("error"))
                    json is JSONObject || json is JSONArray -> answer(json, null)
                    else -> answer(null, "The server sent a bad answer.")
                }
            }

            private fun answer(result: Any?, error: String?) {
                main.post { if (!destroyed) reply(result, error) }
            }
        })
    }

    private fun connect() {
        connecting = true
        bestTrip = Long.MAX_VALUE
        clockChecks = 0
        songId = ""
        sentSong = null
        socket = SocketIo(http, SERVER, ::askTime, ::onEvent, ::retry)
        main.postDelayed(timeout, JOIN_TIMEOUT)
    }

    private fun disconnect() {
        main.removeCallbacks(reconnect)
        main.removeCallbacks(timeout)
        main.removeCallbacks(checkSong)
        socket?.close()
        socket = null
    }

    private fun retry(error: String) {
        disconnect()
        val hosting = hostToken != null
        if (++retries > if (hosting) HOST_RETRIES else GUEST_RETRIES) {
            return leave(if (hosting) "Your party has ended: $error." else "You left the party: $error.")
        }
        connecting = true
        message = "Connection lost. Trying again."
        main.postDelayed(reconnect, RETRY_DELAY)
    }

    private fun askTime() {
        asked = System.currentTimeMillis()
        socket?.ask("clock:ping", JSONObject().put("t1", asked))
    }

    private fun onTime(data: JSONObject) {
        val trip = System.currentTimeMillis() - asked
        // The fastest answer is the most accurate.
        if (trip < bestTrip) {
            bestTrip = trip
            clockOffset = data.optLong("t2") - asked - trip / 2
        }
        if (++clockChecks < CLOCK_CHECKS) return askTime()
        val message = JSONObject().put("partyId", wanted)
        if (hostToken != null) socket?.emit("party:host-connect", message.put("hostToken", hostToken))
        else socket?.emit("party:join", message.put("displayName", username))
    }

    private fun onEvent(event: SocketEvent) {
        val data = event.data
        when (event.name) {
            "" -> onTime(data)
            "party:joined" -> {
                val hostName = data.optString("hostName")
                onConnected(hostName, names(data))
                PlaybackService.setParty(context, inParty = true, hostName)
                data.optJSONObject("state")?.let(::follow)
            }
            "party:host-ready" -> {
                onConnected(username, party?.members)
                PlaybackService.setParty(context, inParty = true)
                sendSong()
                // Guests may have left while the connection was lost.
                val code = wanted
                load("api/party/$code") { result, _ ->
                    if (result is JSONObject && code == wanted) updateMembers(result)
                }
            }
            "party:closed" -> leave("The party has ended.")
            "party:error" ->
                leave(if (hostToken != null) "Your party has ended." else data.optString("message"))
            else -> {
                updateMembers(data)
                if (event.name == "party:sync" && hostToken == null) follow(data)
            }
        }
    }

    private fun onConnected(hostName: String, members: JSONArray?) {
        main.removeCallbacks(timeout)
        connecting = false
        message = ""
        retries = 0
        party = Party(wanted.orEmpty(), hostName, members ?: JSONArray())
    }

    private fun updateMembers(data: JSONObject) {
        val names = names(data) ?: return
        party = party?.let { Party(it.code, it.hostName, names) }
    }

    private fun names(data: JSONObject): JSONArray? {
        val members = data.optJSONArray("members") ?: return null
        return JSONArray(List(members.length()) { members.optJSONObject(it)?.optString("name").orEmpty() })
    }

    // Hosting

    private fun sendSong() {
        main.postDelayed(checkSong, SONG_CHECK)
        val current = socket
        music.evaluateJavascript(hostSong) { result ->
            // The party may have ended in the meantime.
            if (current == null || current !== socket) return@evaluateJavascript
            val now = SystemClock.elapsedRealtime()
            val song = songToSend(readSong(result), result == "\"ad\"", sentSong, now - sentAt)
                ?: return@evaluateJavascript
            sentSong = song
            sentAt = now
            val state = JSONObject()
                .put("song", song.title)
                .put("artist", song.artist)
                .put("url", "$MUSIC_ORIGIN/watch?v=${song.id}")
                .put("thumbnail", "https://i.ytimg.com/vi/${song.id}/hqdefault.jpg")
                .put("isPlaying", song.playing)
                .put("currentTime", song.position / 1000.0)
                .put("duration", song.duration / 1000.0)
                .put("serverTimestamp", System.currentTimeMillis() + clockOffset)
            current.emit(
                "party:state-update",
                JSONObject().put("partyId", wanted).put("hostToken", hostToken).put("state", state),
            )
        }
    }

    // Following

    private fun follow(state: JSONObject) {
        val id = videoId(state.optString("url")) ?: return
        if (id != songId) {
            songId = id
            tries = 0
            lastTry = 0
        }
        // Stays quiet during a phone call.
        val playing = state.optBoolean("isPlaying") && audio.mode == AudioManager.MODE_NORMAL
        var position = state.optDouble("currentTime", 0.0)
        if (playing) {
            // Adds the time that the message took.
            val age = System.currentTimeMillis() + clockOffset - state.optLong("serverTimestamp")
            if (age in 0..10_000) position += age / 1000.0
        }
        val opening = lastTry != 0L && SystemClock.elapsedRealtime() - lastTry < OPEN_SONG_TIME
        val wantedSong = JSONObject()
            .put("id", id)
            .put("position", position)
            .put("playing", playing)
            .put("way", if (opening) null else WAYS.getOrNull(tries))
        music.evaluateJavascript("($guestSync)($wantedSong)") { result ->
            if (id != songId) return@evaluateJavascript
            when (result) {
                "\"opening\"" -> {
                    tries++
                    lastTry = SystemClock.elapsedRealtime()
                }
                "\"ok\"" -> tries = 0
            }
        }
    }
}

/** What to tell the guests, or null if they are up to date. [sent] is [age] milliseconds old. */
fun songToSend(song: Song?, ad: Boolean, sent: Song?, age: Long): Song? {
    // Guests wait until the ad is over.
    val now = (if (ad) sent?.copy(playing = false) else song) ?: return null
    if (sent == null) return now
    val expected = sent.position + if (sent.playing) age else 0
    val changed = now.id != sent.id || now.playing != sent.playing || abs(now.position - expected) > SKIP
    val interval = if (now.playing) PLAYING_INTERVAL else PAUSED_INTERVAL
    return now.takeIf { changed || age >= interval }
}

/** Same rules as on the server. */
fun checkUsername(name: String): String? = name.trim().takeIf(Regex("[A-Za-z0-9 _-]{3,24}")::matches)

/** The song in a YouTube link. The host sends it, so it can be anything. */
fun videoId(url: String): String? =
    Regex("""https://(?:music|www)\.youtube\.com/watch\?(?:[^#]*&)?v=([A-Za-z0-9_-]{11})(?:[&#].*)?""")
        .matchEntire(url)?.groupValues?.get(1)
