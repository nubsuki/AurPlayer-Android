// A page of the app itself, loaded from a folder in `assets`.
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

/** Answers a message from a page. */
typealias Reply = (result: Any?, error: String?) -> Unit

/** Both the app's pages and plugins find their answer by its [id]. */
@SuppressLint("RequiresFeature")
fun JavaScriptReplyProxy.replyTo(id: Any?): Reply = { result, error ->
    postMessage(JSONObject().put("id", id).put("result", result).put("error", error).toString())
}

/** [folder] is also the page's address, which is not a real site. The app answers its requests. */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled", "RequiresFeature")
open class AppPage(
    context: Context,
    private val folder: String,
    onCommand: (name: String, args: JSONObject, reply: Reply) -> Unit,
) : WebView(context) {
    private val host = "$folder.aurplayer.invalid"

    init {
        setBackgroundColor(context.getColor(R.color.background))
        settings.javaScriptEnabled = true
        webViewClient = AssetClient()
        val origin = "https://$host"
        WebViewCompat.addWebMessageListener(this, "aurplayerApp", setOf(origin)) {
                _, message, _, isMainFrame, replyProxy ->
            if (isMainFrame) {
                val command = JSONObject(message.data.orEmpty())
                val args = command.optJSONObject("args") ?: JSONObject()
                onCommand(command.getString("name"), args, replyProxy.replyTo(command.getInt("id")))
            }
        }
        loadUrl("$origin/index.html")
    }

    /** Files that are not in `assets`. Null loads the address from the internet. */
    protected open fun otherFile(url: Uri): WebResourceResponse? = null

    /** Android can close the page when memory is low. */
    protected open fun onGone() {}

    private inner class AssetClient : WebViewClient() {
        // The app's pages have no links.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.isForMainFrame

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onGone()
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            return if (url.host == host && url.pathSegments.size == 1) asset(url) else otherFile(url)
        }
    }

    private fun asset(url: Uri): WebResourceResponse {
        val name = url.lastPathSegment.orEmpty()
        // Every page uses this one.
        val path = if (name == "app.js") name else "$folder/$name"
        return try {
            WebResourceResponse(contentType(name), "utf-8", context.assets.open(path))
        } catch (_: IOException) {
            notFound()
        }
    }

    protected fun notFound() = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)),
    )
}
