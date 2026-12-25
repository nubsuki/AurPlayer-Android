// Plugin panels: small, sandboxed pages on a plugin's card.
package dev.nubsuki.aurplayer

import android.net.Uri

/** Not a real site. Panels load from `<origin>/<plugin id>/<file>`. */
const val PANELS_HOST = "plugins.aurplayer.invalid"
const val PANELS_ORIGIN = "https://$PANELS_HOST"

/** Gives panels their `aurplayer` object. */
const val PANEL_API_FILE = "aurplayer.js"

/** Limits what a panel can load. */
fun panelHeaders(id: String, hosts: List<String>): Map<String, String> {
    val own = "$PANELS_ORIGIN/${Uri.encode(id)}/"
    val sites = hosts.joinToString("") { " https://$it" }
    return mapOf(
        "Content-Security-Policy" to "default-src 'none'; script-src $own 'wasm-unsafe-eval'; " +
            "style-src $own 'unsafe-inline'; img-src $own; connect-src $own$sites",
        "X-Content-Type-Options" to "nosniff",
        // No cache, so nothing is left after an uninstall.
        "Cache-Control" to "no-store",
        // Sandboxed pages need this to load their own files.
        "Access-Control-Allow-Origin" to "*",
    )
}

fun contentType(file: String) = when (file.substringAfterLast('.')) {
    "html" -> "text/html"
    "js" -> "text/javascript"
    "css" -> "text/css"
    "json" -> "application/json"
    "wasm" -> "application/wasm"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    else -> "application/octet-stream"
}
