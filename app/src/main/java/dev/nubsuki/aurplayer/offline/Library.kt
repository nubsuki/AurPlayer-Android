// The playlists, songs and covers that the app keeps on the phone.
package dev.nubsuki.aurplayer.offline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The page's name for the list of all saved songs. */
const val SAVED = "saved"
private const val COVER_QUALITY = 85
/** Leaves some space for the rest of the phone. */
private const val MIN_FREE_SPACE = 200L * 1024 * 1024

class NoSpaceException : ServerException("Your phone is out of space")

class Library private constructor(context: Context) {
    private val loginStore = LoginStore(context)
    private val settings = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val folder = File(context.filesDir, "offline")
    private val songs = File(folder, "songs")
    private val covers = File(folder, "covers")
    private val playlistsFile = File(folder, "playlists.json")
    private val savedFile = File(folder, "saved.json")

    @Volatile
    var login = loginStore.load()
        private set
    private var playlists = readList(playlistsFile).map(::readPlaylist)

    /** The saved songs by id. The newest are last. */
    private val savedSongs = readList(savedFile).map(::readTrack)
        .filter { songFile(it.id).exists() }
        .associateByTo(LinkedHashMap()) { it.id }

    /** Songs from the list of all songs, so the player knows them too. */
    private val listedSongs = HashMap<String, Track>()

    /** Saves only one song at a time. */
    private val saving = Any()

    /** Whether every song that plays is also saved. */
    var savePlayed: Boolean
        get() = settings.getBoolean("save-played", false)
        set(value) {
            settings.edit().putBoolean("save-played", value).apply()
            onSavePlayed()
        }

    /** Tells the player that the setting changed. */
    @Volatile
    var onSavePlayed: () -> Unit = {}

    private fun server() = Subsonic(login ?: throw ServerException("Log in to your server first"))

    /** Saves the login if the server accepts it. */
    fun logIn(server: String, username: String, password: String) {
        val newLogin = createLogin(server, username, password)
        val newServer = Subsonic(newLogin)
        newServer.ping()
        // Songs that were kept can be from another server.
        val kept = synchronized(this) { savedSongs.values.take(5) }
        if (kept.isNotEmpty() && kept.none(newServer::has)) deleteAll()
        loginStore.save(newLogin)
        login = newLogin
    }

    @Synchronized
    fun logOut(keepSongs: Boolean) {
        login = null
        loginStore.clear()
        listedSongs.clear()
        if (!keepSongs) deleteAll()
    }

    @Synchronized
    private fun deleteAll() {
        playlists = emptyList()
        savedSongs.clear()
        folder.deleteRecursively()
    }

    // Playlists

    fun refreshPlaylists() {
        val newest = server().playlists()
        synchronized(this) {
            val saved = playlists.associateBy { it.id }
            playlists = newest.map {
                val old = saved[it.id]
                it.copy(tracks = old?.tracks, pinned = old?.pinned == true)
            }
            savePlaylists()
        }
    }

    fun refreshPlaylist(id: String) {
        if (id == SAVED) return
        val newest = server().playlist(id)
        synchronized(this) {
            playlists = playlists.map { if (it.id == id) newest.copy(pinned = it.pinned) else it }
            savePlaylists()
        }
    }

    @Synchronized
    fun setPinned(id: String, pinned: Boolean) {
        playlists = playlists.map { if (it.id == id) it.copy(pinned = pinned) else it }
        savePlaylists()
    }

    @Synchronized
    fun tracks(playlist: String): List<Track>? =
        if (playlist == SAVED) savedSongs.values.reversed()
        else playlists.find { it.id == playlist }?.tracks

    @Synchronized
    fun findTracks(ids: List<String>): List<Track> {
        val known = listedSongs + playlists.flatMap { it.tracks.orEmpty() }.associateBy { it.id } + savedSongs
        return ids.mapNotNull(known::get)
    }

    // Songs

    fun songs(query: String, offset: Int): List<Track> {
        val songs = server().songs(query, offset)
        synchronized(this) { songs.associateByTo(listedSongs) { it.id } }
        return songs
    }

    @Synchronized
    fun searchSaved(query: String): List<Track> =
        savedSongs.values.filter { it.matches(query) }.sortedBy { it.title.lowercase() }

    /** Where the player finds a song. */
    fun source(id: String): Uri {
        val file = songFile(id)
        return if (file.exists()) Uri.fromFile(file) else Uri.parse(server().songUrl(id).toString())
    }

    @Synchronized
    fun isSaved(id: String) = id in savedSongs

    /** Stops when [onProgress], which gets the percentage, returns false. */
    fun saveSong(track: Track, onProgress: (Int) -> Boolean) = synchronized(saving) {
        if (!isSaved(track.id)) load(track, onProgress)
    }

    private fun load(track: Track, onProgress: (Int) -> Boolean) {
        val server = server()
        server.open(server.songUrl(track.id)).use { response ->
            val size = response.body.contentLength()
            val finished = save(songFile(track.id), response.body.byteStream()) { saved ->
                onProgress(if (size > 0) (saved * 100 / size).toInt() else 0)
            }
            if (!finished) return
        }
        cover(track.cover)
        synchronized(this) {
            // The user can log out while a song is being saved.
            if (login == null) {
                songFile(track.id).delete()
                if (savedSongs.isEmpty()) folder.deleteRecursively()
            } else {
                savedSongs[track.id] = track
                writeSaved()
            }
        }
    }

    /** Writes to another file first, so a broken file never looks finished. */
    private fun save(file: File, input: InputStream, onProgress: (Long) -> Boolean): Boolean {
        val part = File(file.path + ".part")
        try {
            songs.mkdirs()
            part.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var saved = 0L
                while (true) {
                    val count = try {
                        input.read(buffer)
                    } catch (_: IOException) {
                        throw NoConnectionException()
                    }
                    if (count < 0) break
                    if (folder.usableSpace < MIN_FREE_SPACE) throw NoSpaceException()
                    output.write(buffer, 0, count)
                    saved += count
                    if (!onProgress(saved)) return false
                }
            }
            return part.renameTo(file)
        } catch (e: ServerException) {
            throw e
        } catch (_: IOException) {
            throw ServerException("Could not save the song")
        } finally {
            part.delete()
        }
    }

    @Synchronized
    fun removeSaved(ids: Collection<String>) {
        for (id in ids) {
            savedSongs.remove(id)
            songFile(id).delete()
        }
        writeSaved()
    }

    /** Keeps songs that are also in another saved playlist. */
    @Synchronized
    fun removePlaylist(id: String) {
        if (id == SAVED) return removeSaved(savedSongs.keys.toList())
        removeSaved(onlyIn(id, playlists, savedSongs.keys))
    }

    // Covers

    /** Loads the cover from the server the first time. Null if there is none. */
    fun cover(id: String): File? {
        if (id.isEmpty()) return null
        val file = File(covers, fileName(id))
        if (file.exists()) return file
        return try {
            val server = server()
            val image = server.open(server.coverUrl(id)).use {
                BitmapFactory.decodeStream(it.body.byteStream())
            } ?: return null
            covers.mkdirs()
            val part = File.createTempFile("cover", ".part", covers)
            part.outputStream().use {
                image.compress(Bitmap.CompressFormat.WEBP_LOSSY, COVER_QUALITY, it)
            }
            part.renameTo(file)
            file
        } catch (_: IOException) {
            null
        }
    }

    // Files

    private fun songFile(id: String) = File(songs, fileName(id))

    /** Ids come from the server, so they are not safe as names. */
    private fun fileName(id: String) = hash("SHA-256", id)

    private fun savePlaylists() {
        if (login != null) write(playlistsFile, playlists.map { it.toJson() })
    }

    private fun writeSaved() = write(savedFile, savedSongs.values.map { it.toJson() })

    private fun write(file: File, list: List<JSONObject>) {
        folder.mkdirs()
        val part = File(file.path + ".part")
        try {
            part.writeText(JSONArray(list).toString())
            part.renameTo(file)
        } catch (_: IOException) {
            // The list is loaded again next time.
        }
    }

    private fun readList(file: File): List<JSONObject> = try {
        if (file.exists()) JSONArray(file.readText()).objects() else emptyList()
    } catch (_: JSONException) {
        emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    /** What the page shows. */
    @Synchronized
    fun toJson(): JSONObject = JSONObject()
        .put("server", login?.server)
        .put("username", login?.username)
        .put("saved", JSONArray(savedSongs.keys))
        .put("savePlayed", savePlayed)
        .put("size", folder.walk().filter { it.isFile }.sumOf { it.length() })
        .put(
            "playlists",
            // Pinned ones come first.
            JSONArray(playlists.sortedByDescending { it.pinned }.map { playlist ->
                playlist.copy(tracks = null).toJson()
                    .put("saved", playlist.tracks.orEmpty().count { it.id in savedSongs })
            }),
        )

    companion object {
        private var library: Library? = null

        @Synchronized
        fun get(context: Context) =
            library ?: Library(context.applicationContext).also { library = it }
    }
}

/** The songs of a playlist that no other fully [saved] playlist needs. */
fun onlyIn(id: String, playlists: List<Playlist>, saved: Set<String>): Set<String> {
    fun ids(playlist: Playlist) = playlist.tracks.orEmpty().mapTo(HashSet()) { it.id }
    val (removed, others) = playlists.partition { it.id == id }
    return removed.flatMapTo(HashSet(), ::ids) -
        others.map(::ids).filter(saved::containsAll).flatten().toSet()
}
