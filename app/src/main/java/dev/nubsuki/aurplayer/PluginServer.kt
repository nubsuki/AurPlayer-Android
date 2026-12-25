// Sends a plugin's requests to the user's own server.
package dev.nubsuki.aurplayer

import java.io.IOException
import java.io.Reader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.util.Base64
import javax.net.ssl.SSLException
import org.json.JSONObject

private const val CONNECT_TIMEOUT = 15_000
/** Long, because a server may look up a whole playlist first. */
private const val READ_TIMEOUT = 180_000
private const val MAX_ANSWER_CHARS = 1024 * 1024

/** Checks the address that the user typed. Only HTTPS, to protect the password. */
fun serverAddress(typed: String): String {
    val text = typed.trim()
    val address = try {
        URI(if ("://" in text) text else "https://$text")
    } catch (_: URISyntaxException) {
        throw PluginException("The server address is not valid")
    }
    if (!address.scheme.equals("https", ignoreCase = true)) {
        throw PluginException("The server address must start with https://")
    }
    val extras = listOf(address.rawUserInfo, address.rawQuery, address.rawFragment)
    if (address.host == null || extras.any { it != null }) {
        throw PluginException("The server address is not valid")
    }
    return address.toString().trimEnd('/')
}

/** Posts [body] as JSON. Uses `server`, `username` and `password` from the plugin's settings. */
fun sendToServer(settings: JSONObject, path: String, body: JSONObject): JSONObject {
    val server = settings.optString("server")
    if (server.isBlank()) throw PluginException("Add your server in the plugin's settings first")
    val connection = URL(serverAddress(server) + path).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = CONNECT_TIMEOUT
        connection.readTimeout = READ_TIMEOUT
        // Never takes the password to another address.
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Content-Type", "application/json")
        val password = settings.optString("password")
        if (password.isNotEmpty()) {
            val login = "${settings.optString("username")}:$password".toByteArray()
            connection.setRequestProperty(
                "Authorization", "Basic " + Base64.getEncoder().encodeToString(login),
            )
        }
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toString().toByteArray()) }

        val status = connection.responseCode
        val answer = if (status < 400) connection.inputStream else connection.errorStream
        return JSONObject()
            .put("status", status)
            .put("body", answer?.reader()?.use { readAnswer(it) }.orEmpty())
    } catch (_: SocketTimeoutException) {
        throw PluginException("The server took too long to answer")
    } catch (_: SSLException) {
        throw PluginException("Could not connect securely to the server")
    } catch (_: IOException) {
        throw PluginException("Could not reach the server")
    } finally {
        connection.disconnect()
    }
}

private fun readAnswer(reader: Reader): String {
    val answer = StringBuilder()
    val buffer = CharArray(8 * 1024)
    while (true) {
        val count = reader.read(buffer)
        if (count < 0) return answer.toString()
        answer.appendRange(buffer, 0, count)
        if (answer.length > MAX_ANSWER_CHARS) throw PluginException("The server's answer is too big")
    }
}
