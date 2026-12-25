// Tests for names, song links, and messages to and from the server in Listen Along.
package dev.nubsuki.aurplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ListenAlongTest {
    @Test
    fun readsEventsAndAnswers() {
        val event = readEvent("""42["party:sync",{"isPlaying":true}]""")!!
        assertEquals("party:sync", event.name)
        assertEquals(true, event.data.getBoolean("isPlaying"))

        val answer = readEvent("""430[{"t2":5}]""")!!
        assertEquals("", answer.name)
        assertEquals(5, answer.data.getInt("t2"))

        for (text in listOf("2", "40{}", "42", "42[", "42[]", "430hello")) assertNull(text, readEvent(text))
    }

    @Test
    fun onlyAcceptsSongLinks() {
        assertEquals("dQw4w9WgXcQ", videoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", videoId("https://www.youtube.com/watch?list=a&v=dQw4w9WgXcQ&t=1"))
        for (url in listOf(
            "",
            "https://evil.com/watch?v=dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=short",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ\"})",
        )) assertNull(url, videoId(url))
    }

    @Test
    fun tellsGuestsOnlyWhatChanged() {
        val sent = Song("song1", "Title", "Artist", playing = true, position = 10_000, duration = 200_000)
        assertEquals(sent, songToSend(sent, ad = false, sent = null, age = 0))
        assertNull(songToSend(null, ad = false, sent, age = 5_000))
        // Playing on is no news, but guests hear it every 2 seconds.
        assertNull(songToSend(sent.copy(position = 11_000), ad = false, sent, age = 1_000))
        assertNotNull(songToSend(sent.copy(position = 12_000), ad = false, sent, age = 2_000))
        // A skip, a pause and a new song.
        assertNotNull(songToSend(sent.copy(position = 60_000), ad = false, sent, age = 1_000))
        assertNotNull(songToSend(sent.copy(playing = false), ad = false, sent, age = 100))
        assertNotNull(songToSend(sent.copy(id = "song2"), ad = false, sent, age = 100))
        // An ad pauses the last song.
        val paused = sent.copy(playing = false)
        assertEquals(paused, songToSend(sent.copy(id = "ad"), ad = true, sent, age = 100))
        assertNull(songToSend(null, ad = true, paused, age = 1_000))
        assertNull(songToSend(null, ad = true, sent = null, age = 0))
    }

    @Test
    fun checksNames() {
        assertEquals("Rick 1_a-b", checkUsername(" Rick 1_a-b "))
        for (name in listOf("", "ab", "a".repeat(25), "<b>hi</b>")) assertNull(name, checkUsername(name))
    }
}
