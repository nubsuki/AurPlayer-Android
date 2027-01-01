// Tests for the music server's address, answers and saved songs.
package dev.nubsuki.aurplayer

import dev.nubsuki.aurplayer.offline.Playlist
import dev.nubsuki.aurplayer.offline.ServerException
import dev.nubsuki.aurplayer.offline.Track
import dev.nubsuki.aurplayer.offline.createLogin
import dev.nubsuki.aurplayer.offline.matches
import dev.nubsuki.aurplayer.offline.onlyIn
import dev.nubsuki.aurplayer.offline.readAnswer
import dev.nubsuki.aurplayer.offline.readPlaylist
import dev.nubsuki.aurplayer.offline.toJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class SubsonicTest {
    private fun address(typed: String) = dev.nubsuki.aurplayer.offline.serverAddress(typed)

    @Test
    fun addsTheMissingStartOfAnAddress() {
        assertEquals("https://music.example.com", address(" music.example.com/ "))
        assertEquals("http://192.168.1.20:4533", address("192.168.1.20:4533"))
        assertEquals("http://nas:4533/music", address("nas:4533/music"))
        assertEquals("https://192.168.1.20", address("https://192.168.1.20"))
    }

    @Test
    fun allowsHttpOnlyAtHome() {
        for (home in listOf("10.0.0.2", "172.16.0.1", "172.31.9.9", "100.64.0.1", "nas.local", "[fd00::1]", "[::1]")) {
            assertEquals("http://$home", address("http://$home"))
        }
        for (outside in listOf(
            "music.example.com", "8.8.8.8", "172.32.0.1", "100.128.0.1", "192.168.1.1.example.com",
            "10.example.com", "[2001:db8::1]",
        )) {
            assertThrows(ServerException::class.java) { address("http://$outside") }
        }
    }

    @Test
    fun refusesBadAddresses() {
        for (bad in listOf("", "ftp://nas", "https://user:pass@nas", "https://nas?a=b", "not an address", "https://")) {
            assertThrows(bad, ServerException::class.java) { address(bad) }
        }
    }

    @Test
    fun doesNotKeepThePassword() {
        val login = createLogin("https://music.example.com", "me", "secret")
        assertFalse("secret" in login.toString())
    }

    @Test
    fun readsTheServersErrors() {
        val wrong = """{"subsonic-response":{"status":"failed","error":{"message":"Wrong username or password"}}}"""
        val error = assertThrows(ServerException::class.java) { readAnswer(wrong) }
        assertEquals("Wrong username or password", error.message)
        assertThrows(ServerException::class.java) { readAnswer("<html></html>") }
    }

    private fun playlist(id: String, vararg songs: String) = Playlist(
        id, "Name", "me", "cover", songs.size, songs.map { Track(it, "Title", "Artist", "Album", "cover", 60) },
    )

    @Test
    fun savesPlaylists() {
        val playlist = playlist("a", "1", "2")
        assertEquals(playlist, readPlaylist(playlist.toJson()))
        assertEquals(true, readPlaylist(playlist.copy(pinned = true).toJson()).pinned)
        assertEquals(null, readPlaylist(playlist.copy(tracks = null).toJson()).tracks)
    }

    @Test
    fun searchesSavedSongs() {
        val track = Track("1", "Going Under", "Evanescence", "Fallen", "cover", 60)
        for (query in listOf("", "going", "fallen UNDER", "evan")) assertEquals(query, true, track.matches(query))
        assertFalse(track.matches("going home"))
    }

    @Test
    fun keepsSongsOfOtherSavedPlaylists() {
        val playlists = listOf(playlist("a", "1", "2", "3"), playlist("b", "2"), playlist("c", "3", "4"))
        // Playlist c is not fully saved.
        assertEquals(setOf("1", "3"), onlyIn("a", playlists, setOf("1", "2", "3")))
    }
}
