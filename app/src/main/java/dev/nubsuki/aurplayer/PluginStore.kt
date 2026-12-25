// Keeps the installed plugins, and remembers which ones are on.
package dev.nubsuki.aurplayer

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.json.JSONArray
import org.json.JSONObject

class PanelFile(val content: InputStream, val hosts: List<String>)

/** Do not use on the main thread. */
class PluginStore(context: Context) {
    private val folder = File(context.filesDir, "plugins")
    private val staging = File(context.cacheDir, "plugin-install")
    private val settings = context.getSharedPreferences("plugins", Context.MODE_PRIVATE)

    /** Each plugin's private settings, as JSON. */
    private val pluginSettings =
        context.getSharedPreferences("plugin-settings", Context.MODE_PRIVATE)

    private var enabled: Set<String>
        get() = settings.getStringSet("enabled", null).orEmpty().toSet()
        set(ids) = settings.edit().putStringSet("enabled", ids).apply()

    /** What the settings page shows. */
    fun list(): JSONArray {
        val enabled = enabled
        return JSONArray(installed().map { folder ->
            val info = JSONObject().put("id", folder.name).put("enabled", folder.name in enabled)
            try {
                val plugin = loadPlugin(folder)
                info.put("name", plugin.name)
                    .put("version", plugin.version)
                    .put("description", plugin.description)
                    .put("icon", plugin.icon)
                    .put("details", plugin.details)
                    .put("panel", plugin.panel)
            } catch (e: PluginException) {
                info.put("name", folder.name).put("version", "").put("error", e.message)
            }
        })
    }

    /** The scripts of all plugins that are on. */
    fun enabledScripts(): List<String> {
        val enabled = enabled
        return installed().filter { it.name in enabled }.mapNotNull { folder ->
            try {
                wrapScript(folder.name, loadPlugin(folder).script)
            } catch (_: PluginException) {
                null // The settings page shows what is wrong.
            }
        }
    }

    /** Installs every plugin in a zip and turns it on. */
    fun install(zip: InputStream) {
        staging.deleteRecursively()
        try {
            val plugins = extractPlugins(zip, staging)
            if (plugins.isEmpty()) {
                throw PluginException("There is no plugin in this file. Pick a zip with the plugin's folder in it.")
            }
            for (plugin in plugins) {
                try {
                    loadPlugin(plugin)
                } catch (e: PluginException) {
                    throw PluginException("${plugin.name} is not a plugin: ${e.message}")
                }
            }
            folder.mkdirs()
            for (plugin in plugins) {
                val target = File(folder, plugin.name)
                target.deleteRecursively()
                if (!plugin.renameTo(target)) {
                    throw PluginException("Could not install ${plugin.name}")
                }
                setEnabled(plugin.name, true)
            }
        } catch (e: IOException) {
            throw PluginException("Could not read the zip: ${e.message}")
        } finally {
            staging.deleteRecursively()
        }
    }

    fun uninstall(id: String) {
        if (!find(id).deleteRecursively()) throw PluginException("Could not delete $id")
        enabled -= id
        pluginSettings.edit().remove(id).apply()
    }

    fun loadSettings(id: String): JSONObject {
        find(id)
        return JSONObject(pluginSettings.getString(id, null) ?: "{}")
    }

    fun saveSettings(id: String, settings: JSONObject) {
        find(id)
        val server = settings.optString("server")
        if (server.isNotBlank()) settings.put("server", serverAddress(server))
        pluginSettings.edit().putString(id, settings.toString()).apply()
    }

    /** Sends a plugin's request to the user's server. */
    fun send(id: String, path: String, body: JSONObject): JSONObject {
        val plugin = loadPlugin(find(id))
        if (id !in enabled) throw PluginException("This plugin is off")
        if (path !in plugin.serverPaths) throw PluginException("$path is not in \"serverPaths\"")
        return sendToServer(loadSettings(id), path, body)
    }

    fun setEnabled(id: String, on: Boolean) {
        find(id)
        if (on) enabled += id else enabled -= id
    }

    /** Replaces a plugin's script and details. Returns whether the script changed. */
    fun update(id: String, script: String, details: JSONArray): Boolean {
        val folder = find(id)
        val plugin = loadPlugin(folder)
        val manifest = JSONObject(readText(File(folder, MANIFEST))).put("details", details)
        try {
            File(folder, plugin.scriptFile).writeText(script)
            File(folder, MANIFEST).writeText(manifest.toString(2))
        } catch (e: IOException) {
            throw PluginException("Could not update $id: ${e.message}")
        }
        return script != plugin.script
    }

    fun panelFile(id: String, name: String, openApi: () -> InputStream): PanelFile? = try {
        val folder = find(id)
        val hosts = loadPlugin(folder).hosts
        when {
            name == PANEL_API_FILE -> PanelFile(openApi(), hosts)
            isFileName(name) -> PanelFile(File(folder, name).inputStream(), hosts)
            else -> null
        }
    } catch (_: PluginException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun find(id: String) =
        installed().find { it.name == id } ?: throw PluginException("This plugin is not installed")

    private fun installed() =
        folder.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
}
