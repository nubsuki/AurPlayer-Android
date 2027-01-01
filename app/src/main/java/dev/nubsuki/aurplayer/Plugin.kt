// Reads plugins, and unpacks them from a zip.
package dev.nubsuki.aurplayer

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Plugins only run here, so never on the Google sign-in page. */
const val PLUGIN_HOST = "music.youtube.com"

const val MANIFEST = "plugin.json"
private const val MAX_ZIP_FILES = 1000
private const val MAX_ZIP_BYTES = 100L * 1024 * 1024

/** An error to show to the user. */
class PluginException(message: String) : Exception(message)

class Plugin(
    val name: String,
    val version: String,
    val description: String,
    /** A picture to show on the plugin's card. */
    val icon: String?,
    val script: String,
    val scriptFile: String,
    /** Extra facts to show on the plugin's card. */
    val details: JSONArray,
    /** A page to show on the plugin's card, see `Panels.kt`. */
    val panel: String?,
    /** The sites that the panel may connect to. */
    val hosts: List<String>,
    /** The only paths that the script may use on the user's server. */
    val serverPaths: List<String>,
)

/** Reads and checks a plugin's folder. */
fun loadPlugin(folder: File): Plugin {
    val manifest = try {
        JSONObject(readText(File(folder, MANIFEST)))
    } catch (e: JSONException) {
        throw PluginException("$MANIFEST is not valid: ${e.message}")
    }
    val name = manifest.optString("name")
    if (name.isEmpty()) throw PluginException("$MANIFEST has no name")

    val script = manifest.optString("script", "main.js")
    val panel = if (manifest.isNull("panel")) null else manifest.optString("panel")
    val icon = if (manifest.isNull("icon")) null else manifest.optString("icon")
    if (!listOfNotNull(script, panel, icon).all(::isFileName)) {
        throw PluginException("\"script\", \"panel\" and \"icon\" must be files inside the plugin's folder")
    }
    val hosts = manifest.strings("hosts")
    // Stops a host from adding its own rules for the panel.
    if (!hosts.all(Regex("[A-Za-z0-9.-]+")::matches)) {
        throw PluginException("\"hosts\" must be plain names, such as example.com")
    }
    val serverPaths = manifest.strings("serverPaths")
    if (!serverPaths.all(Regex("(/[A-Za-z0-9_-]+)+")::matches)) {
        throw PluginException("\"serverPaths\" must be plain paths, such as /api/playlists")
    }
    return Plugin(
        name = name,
        version = manifest.optString("version"),
        description = manifest.optString("description"),
        icon = icon,
        script = readText(File(folder, script)),
        scriptFile = script,
        details = manifest.optJSONArray("details") ?: JSONArray(),
        panel = panel,
        hosts = hosts,
        serverPaths = serverPaths,
    )
}

private fun JSONObject.strings(name: String): List<String> {
    val array = optJSONArray(name) ?: return emptyList()
    return List(array.length()) { array.optString(it) }
}

/** Gives a script its `aurplayer` object. */
fun wrapScript(id: String, script: String) = """
if (location.hostname === "$PLUGIN_HOST") ((plugin, run) => run({
  // Shows a short text on the plugin's card.
  setStatus: (text) => { (window.__aurplayerStatus ??= {})[plugin] = String(text); },
  // Lets the plugin's panel read this data.
  share: (data) => { (window.__aurplayerShared ??= {})[plugin] = data; },
  // Runs when the plugin's panel calls `aurplayer.tell`.
  onTell: (listener) => { (window.__aurplayerListeners ??= {})[plugin] = listener; },
  // Posts to the user's server, and gives back its `status` and `body`.
  send: (path, body) => new Promise((resolve, reject) => {
    const id = crypto.randomUUID();
    const onReply = ({ data }) => {
      const reply = JSON.parse(data);
      if (reply.id !== id) return;
      aurplayerServer.removeEventListener("message", onReply);
      if (reply.error === undefined) resolve(reply.result);
      else reject(new Error(reply.error));
    };
    aurplayerServer.addEventListener("message", onReply);
    aurplayerServer.postMessage(JSON.stringify({ id, plugin, path, body }));
  }),
}))(${JSONObject.quote(id)}, (aurplayer) => {
$script
});
"""

/** Unpacks every folder that has a `plugin.json`. Skips subfolders. */
fun extractPlugins(zip: InputStream, target: File): List<File> {
    val folders = mutableMapOf<String, File>()
    var files = 0
    var bytesLeft = MAX_ZIP_BYTES

    ZipInputStream(zip).use { input ->
        while (true) {
            val entry = input.nextEntry ?: break
            // Some Windows apps write `\` in zips.
            val path = entry.name.replace('\\', '/')
            if (path.endsWith('/')) continue
            if (++files > MAX_ZIP_FILES) throw PluginException("The zip has too many files")

            val name = path.substringAfterLast('/')
            val parent = path.substringBeforeLast('/', "")
            val id = parent.substringAfterLast('/')
            // Stops a zip from writing files outside the target folder.
            if (!isFileName(name) || !isFileName(id)) continue

            // Numbered, because two folders can have the same name.
            val folder = folders.getOrPut(parent) { File(target, "${folders.size}/$id") }
            folder.mkdirs()
            File(folder, name).outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytesLeft -= count
                    if (bytesLeft < 0) throw PluginException("The zip is too big")
                    output.write(buffer, 0, count)
                }
            }
        }
    }
    return folders.values.filter { File(it, MANIFEST).isFile }
}

fun isFileName(name: String) =
    name.isNotEmpty() && name != "." && name != ".." && name.none { it in "/\\:\u0000" }

fun readText(file: File): String = try {
    // Some Windows editors add an invisible character at the start.
    file.readText().removePrefix("\uFEFF")
} catch (_: IOException) {
    throw PluginException("could not read ${file.name}")
}
