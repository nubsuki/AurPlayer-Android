// The settings page, loaded from `assets/settings`.
package dev.nubsuki.aurplayer

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import java.io.ByteArrayInputStream
import java.io.IOException
import org.json.JSONObject

/** Not a real site. The app answers its requests. */
private const val HOST = "settings.aurplayer.invalid"
private const val ORIGIN = "https://$HOST"

/** Answers a message from a page. */
typealias Reply = (result: Any?, error: String?) -> Unit

/** Both the settings page and plugins find their answer by its [id]. */
@SuppressLint("RequiresFeature")
fun JavaScriptReplyProxy.replyTo(id: Any?): Reply = { result, error ->
    postMessage(JSONObject().put("id", id).put("result", result).put("error", error).toString())
}

@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "RequiresFeature")
class SettingsView(
    context: Context,
    private val plugins: PluginStore,
    onCommand: (name: String, args: JSONObject, reply: Reply) -> Unit,
) : WebView(context) {
    init {
        setBackgroundColor(context.getColor(R.color.background))
        settings.javaScriptEnabled = true
        webViewClient = AssetClient()
        WebViewCompat.addWebMessageListener(this, "aurplayerApp", setOf(ORIGIN)) {
                _, message, _, isMainFrame, replyProxy ->
            if (isMainFrame) {
                val command = JSONObject(message.data.orEmpty())
                val args = command.optJSONObject("args") ?: JSONObject()
                onCommand(command.getString("name"), args, replyProxy.replyTo(command.getInt("id")))
            }
        }
        loadUrl("$ORIGIN/index.html")
    }

    private inner class AssetClient : WebViewClient() {
        // The settings page has no links.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.isForMainFrame

        // The main screen starts again, which also closes the settings.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
            when (request.url.host) {
                HOST -> asset(request.url)
                PANELS_HOST -> panelFile(request.url)
                // A site that a panel may connect to.
                else -> null
            }
    }

    private fun asset(url: Uri): WebResourceResponse {
        val name = url.lastPathSegment.orEmpty()
        return try {
            WebResourceResponse(contentType(name), "utf-8", context.assets.open("settings/$name"))
        } catch (_: IOException) {
            notFound()
        }
    }

    private fun panelFile(url: Uri): WebResourceResponse {
        val path = url.pathSegments
        if (path.size != 2) return notFound()
        val (id, name) = path
        val file = plugins.panelFile(id, name) { context.assets.open("settings/panel-api.js") }
            ?: return notFound()
        val headers = panelHeaders(id, file.hosts)
        return WebResourceResponse(contentType(name), "utf-8", 200, "OK", headers, file.content)
    }

    private fun notFound() = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
    )
}
