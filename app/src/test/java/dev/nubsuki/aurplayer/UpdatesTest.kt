// Tests for finding updates.
package dev.nubsuki.aurplayer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UpdatesTest {
    private fun release(tag: String, prerelease: Boolean = false) = JSONObject()
        .put("tag_name", tag)
        .put("body", "Notes of $tag")
        .put("prerelease", prerelease)

    private fun find(installed: String, vararg releases: JSONObject) =
        findReleases(JSONArray(releases.toList()), installed)

    @Test
    fun findsTheNewestVersion() {
        val found = find("0.9.0", release("v0.10.0"), release("v0.9.1"), release("v0.9.0"))
        assertEquals("0.10.0", found.getJSONObject("update").getString("version"))
        assertEquals("Notes of v0.9.0", found.getJSONObject("current").getString("notes"))
    }

    @Test
    fun skipsOldAndUnfinishedVersions() {
        val found = find(
            "1.0.0",
            release("v0.9.0"),
            release("v1.0.0"),
            release("v2.0.0", prerelease = true),
            release("nightly"),
        )
        assertFalse(found.has("update"))
        assertFalse(find("1.0.0").has("current"))
    }
}
