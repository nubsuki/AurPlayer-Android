// The settings page, loaded from `assets/settings`.
package dev.nubsuki.aurplayer

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import org.json.JSONObject

@SuppressLint("ViewConstructor")
class SettingsView(
    context: Context,
    private val plugins: PluginStore,
    onCommand: (name: String, args: JSONObject, reply: Reply) -> Unit,
) : AppPage(context, "settings", onCommand) {
    // The rest are sites that a panel may connect to.
    override fun otherFile(url: Uri) = if (url.host == PANELS_HOST) panelFile(url) else null

    private fun panelFile(url: Uri): WebResourceResponse {
        val path = url.pathSegments
        if (path.size != 2) return notFound()
        val (id, name) = path
        val file = plugins.panelFile(id, name) { context.assets.open("settings/panel-api.js") }
            ?: return notFound()
        val headers = panelHeaders(id, file.hosts)
        return WebResourceResponse(contentType(name), "utf-8", 200, "OK", headers, file.content)
    }
}
