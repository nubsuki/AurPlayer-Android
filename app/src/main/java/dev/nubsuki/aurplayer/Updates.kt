// Reads the app's releases on GitHub, for the release notes and updates.
package dev.nubsuki.aurplayer

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val REPOSITORY = "nubsuki/AurPlayer-Android"
const val PROJECT = "https://github.com/$REPOSITORY"
const val NEWEST_RELEASE = "$PROJECT/releases/latest"
private const val TIMEOUT = 10_000

fun loadReleases(): JSONArray {
    val connection = URL("https://api.github.com/repos/$REPOSITORY/releases").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = TIMEOUT
        connection.readTimeout = TIMEOUT
        return when (connection.responseCode) {
            200 -> JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            404 -> JSONArray()
            else -> throw PluginException("GitHub is busy. Try again later.")
        }
    } catch (_: IOException) {
        throw PluginException("GitHub cannot be reached.")
    } catch (_: JSONException) {
        throw PluginException("GitHub sent a bad answer.")
    } finally {
        connection.disconnect()
    }
}

/** Finds the release of the [installed] version, and the newest one if that is newer. */
fun findReleases(releases: JSONArray, installed: String): JSONObject {
    val found = JSONObject()
    var newest = readVersion(installed) ?: return found
    for (index in 0 until releases.length()) {
        val release = releases.getJSONObject(index)
        val name = release.getString("tag_name").removePrefix("v")
        val version = readVersion(name) ?: continue
        val info = JSONObject().put("version", name).put("notes", release.optString("body"))
        if (name == installed) found.put("current", info)
        if (version > newest && !release.optBoolean("prerelease")) {
            newest = version
            found.put("update", info)
        }
    }
    return found
}

/** Reads names such as 1.2.3, as one number that is easy to compare. */
private fun readVersion(name: String): Long? {
    val parts = Regex("""(\d{1,4})\.(\d{1,4})\.(\d{1,4})""").matchEntire(name) ?: return null
    return parts.groupValues.drop(1).fold(0L) { version, part -> version * 10_000 + part.toLong() }
}
