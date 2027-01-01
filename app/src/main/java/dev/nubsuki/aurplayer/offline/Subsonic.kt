// Talks to a Navidrome server, or another one with the Subsonic API.
package dev.nubsuki.aurplayer.offline

import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val API_VERSION = "1.16.1"
private const val COVER_SIZE = 600
private const val SONGS_AT_ONCE = 100

/** Never follows the server to another address, because the links hold the login. */
val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
}

/** An error with a text for the user. */
open class ServerException(message: String) : IOException(message)

class NoConnectionException : ServerException("Could not reach the server")

/** The [token] is made from the password, which is not kept. */
data class Login(val server: String, val username: String, val salt: String, val token: String)

fun createLogin(server: String, username: String, password: String): Login {
    val salt = ByteArray(16).also(SecureRandom()::nextBytes).toHex()
    return Login(serverAddress(server), username.trim(), salt, hash("MD5", password + salt))
}

/** The Subsonic API needs MD5 for its token. */
fun hash(algorithm: String, text: String) =
    MessageDigest.getInstance(algorithm).digest(text.toByteArray()).toHex()

private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

/** Addresses in a home network, or in a private one such as Tailscale. */
private val HOME_ADDRESS = Regex(
    """localhost|[^.:]+|.+\.(local|lan|internal|home\.arpa)""" +
        """|(127|10)(\.\d{1,3}){3}|192\.168(\.\d{1,3}){2}|172\.(1[6-9]|2\d|3[01])(\.\d{1,3}){2}""" +
        """|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])(\.\d{1,3}){2}""" +
        """|\[(::1|f[cd][0-9a-f:]+|fe80:[0-9a-f:]+)]""",
    RegexOption.IGNORE_CASE,
)

/** Checks the address that the user typed. Only a server at home can go without HTTPS. */
fun serverAddress(typed: String): String {
    val text = typed.trim()
    if (text.isEmpty()) throw ServerException("Enter your server's address")
    val address = try {
        if ("://" in text) URI(text)
        else URI("https://$text").let { if (isHome(it)) URI("http://$text") else it }
    } catch (_: URISyntaxException) {
        throw ServerException("The server address is not valid")
    }
    val extras = listOf(address.rawUserInfo, address.rawQuery, address.rawFragment)
    if (address.host == null || extras.any { it != null }) {
        throw ServerException("The server address is not valid")
    }
    when (address.scheme.lowercase()) {
        "https" -> {}
        "http" -> if (!isHome(address)) {
            throw ServerException("Use https:// for a server outside your home network")
        }
        else -> throw ServerException("The server address must start with https://")
    }
    return address.toString().trimEnd('/')
}

/** Whether the server is on the same network as the phone. */
fun isLocal(typed: String): Boolean = try {
    val host = URI(serverAddress(typed)).host
    HOME_ADDRESS.matches(host) || InetAddress.getAllByName(host).any { it.isSiteLocalAddress }
} catch (_: IOException) {
    false
}

private fun isHome(address: URI) = address.host?.let(HOME_ADDRESS::matches) == true

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val cover: String,
    /** In seconds. */
    val duration: Int,
)

data class Playlist(
    val id: String,
    val name: String,
    val owner: String,
    val cover: String,
    val count: Int,
    /** Null until the playlist was opened once. */
    val tracks: List<Track>? = null,
    /** Only the app knows this, not the server. */
    val pinned: Boolean = false,
)

// The app saves these with the same names as the server.

fun readTrack(json: JSONObject) = Track(
    id = json.getString("id"),
    title = json.optString("title"),
    artist = json.optString("artist"),
    album = json.optString("album"),
    cover = json.optString("coverArt"),
    duration = json.optInt("duration"),
)

/** Whether every word is in the title, the artist or the album. */
fun Track.matches(query: String) = query.split(' ').all { word ->
    listOf(title, artist, album).any { it.contains(word, ignoreCase = true) }
}

fun Track.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("title", title)
    .put("artist", artist)
    .put("album", album)
    .put("coverArt", cover)
    .put("duration", duration)

fun readPlaylist(json: JSONObject) = Playlist(
    id = json.getString("id"),
    name = json.optString("name"),
    owner = json.optString("owner"),
    cover = json.optString("coverArt"),
    count = json.optInt("songCount"),
    tracks = json.optJSONArray("entry")?.objects()?.map(::readTrack),
    pinned = json.optBoolean("pinned"),
)

fun Playlist.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("name", name)
    .put("owner", owner)
    .put("coverArt", cover)
    .put("songCount", count)
    .put("pinned", pinned)
    .put("entry", tracks?.let { list -> JSONArray(list.map { it.toJson() }) })

fun JSONArray.objects() = List(length()) { getJSONObject(it) }

class Subsonic(private val login: Login) {
    /** Checks the login. */
    fun ping() {
        ask("ping")
    }

    fun playlists(): List<Playlist> =
        ask("getPlaylists").optJSONObject("playlists")?.optJSONArray("playlist")
            ?.objects()?.map(::readPlaylist).orEmpty()

    fun playlist(id: String): Playlist {
        val playlist = readPlaylist(ask("getPlaylist", "id" to id).getJSONObject("playlist"))
        // An empty playlist has no list of songs.
        return playlist.copy(tracks = playlist.tracks.orEmpty())
    }

    /** A part of the songs that match [query], or of all songs without one. */
    fun songs(query: String, offset: Int): List<Track> = ask(
        "search3",
        // Two quotes ask for everything.
        "query" to query.ifEmpty { "\"\"" },
        "songCount" to "$SONGS_AT_ONCE",
        "songOffset" to "$offset",
        "artistCount" to "0",
        "albumCount" to "0",
    ).optJSONObject("searchResult3")?.optJSONArray("song")?.objects()?.map(::readTrack).orEmpty()

    /** Whether the server has the same song with this id. */
    fun has(track: Track): Boolean = try {
        ask("getSong", "id" to track.id).optJSONObject("song")?.optString("title") == track.title
    } catch (e: NoConnectionException) {
        throw e
    } catch (_: ServerException) {
        false
    }

    /** The original file, without converting it. */
    fun songUrl(id: String) = url("stream", "id" to id, "format" to "raw")

    fun coverUrl(id: String) = url("getCoverArt", "id" to id, "size" to "$COVER_SIZE")

    /** Opens a song or a cover. Close the answer after use. */
    fun open(url: HttpUrl): Response {
        val response = request(url)
        // Errors come as JSON instead of the file.
        val type = response.body.contentType()
        if (response.isSuccessful && type?.subtype != "json") return response
        response.use { readAnswer(it) }
        throw ServerException("The server did not send the file")
    }

    private fun ask(method: String, vararg params: Pair<String, String>) =
        request(url(method, *params)).use(::readAnswer)

    private fun url(method: String, vararg params: Pair<String, String>): HttpUrl {
        val url = "${login.server}/rest/$method".toHttpUrl().newBuilder()
            .addQueryParameter("u", login.username)
            .addQueryParameter("t", login.token)
            .addQueryParameter("s", login.salt)
            .addQueryParameter("v", API_VERSION)
            .addQueryParameter("c", "AurPlayer")
            .addQueryParameter("f", "json")
        for ((name, value) in params) url.addQueryParameter(name, value)
        return url.build()
    }

    private fun request(url: HttpUrl): Response = try {
        httpClient.newCall(Request.Builder().url(url).build()).execute()
    } catch (_: IOException) {
        throw NoConnectionException()
    }

    private fun readAnswer(response: Response): JSONObject {
        val text = try {
            response.body.string()
        } catch (_: IOException) {
            throw NoConnectionException()
        }
        // A proxy answers like this while the server is off.
        if (response.code in 502..504) throw NoConnectionException()
        return readAnswer(text)
    }
}

fun readAnswer(text: String): JSONObject {
    val answer = try {
        JSONObject(text).getJSONObject("subsonic-response")
    } catch (_: JSONException) {
        throw ServerException("This is not a Navidrome or Subsonic server")
    }
    if (answer.optString("status") == "ok") return answer
    val message = answer.optJSONObject("error")?.optString("message").orEmpty()
    throw ServerException(message.ifEmpty { "The server refused the request" })
}
