// The main screen: YouTube Music, and a gear that opens the settings.
package dev.nubsuki.aurplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import dev.nubsuki.aurplayer.offline.OfflineActivity
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

private const val HOME = "https://music.youtube.com/"
private const val PICK_PLUGIN = 1
private const val GEAR_DELAY = 8000L
private const val MAX_STATUS_LENGTH = 500
private const val MAX_SHARED_LENGTH = 1024 * 1024

/** Sites that stay in the app. Others open in the browser. */
private val APP_HOSTS = Regex("""(.+\.)?(youtube\.com|google\.(com|[a-z]{2}|com?\.[a-z]{2}))""")

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var music: MusicView
    private lateinit var plugins: PluginStore
    private lateinit var listenAlong: ListenAlong

    /** Only shows when the page's own gear is missing, see `assets/gear.js`. */
    private lateinit var gear: ImageButton
    private val showGear = Runnable { gear.visibility = View.VISIBLE }

    /** Null while the settings are closed. */
    private var settings: SettingsView? = null
    private var pickPluginReply: Reply? = null
    private var pluginScripts = emptyList<ScriptHandler>()

    /** Changes plugins one at a time. */
    private val pluginThread = Executors.newSingleThreadExecutor()

    /** Separate, because a server can be slow. */
    private val serverThread = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // YouTube Music never loads in the Library.
        if (isOffline(this)) return openOffline()
        plugins = PluginStore(this)
        music = MusicView(this, { PlaybackService.update(this, it) }, ::onGear, ::sendToServer)
        music.webViewClient = MusicClient()
        listenAlong = ListenAlong(this, music)
        PlaybackService.control = { music.control(it) }
        PlaybackService.onUnplugged = listenAlong::onUnplugged

        root = FrameLayout(this)
        root.addView(music)
        gear = createGear()
        root.addView(gear)
        // Keeps the page clear of the system bars and the keyboard.
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.ime(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                ::goBack,
            )
        }

        // Plugins must be in place before the page loads.
        updatePluginScripts {
            music.loadUrl(savedInstanceState?.getString("url") ?: HOME)
        }
    }

    private fun openOffline() {
        startActivity(Intent(this, OfflineActivity::class.java))
        finish()
    }

    // Settings

    @SuppressLint("RtlHardcoded")
    private fun createGear() = ImageButton(this).apply {
        val dp = resources.displayMetrics.density
        layoutParams = FrameLayout.LayoutParams(
            (48 * dp).toInt(), (48 * dp).toInt(), Gravity.BOTTOM or Gravity.RIGHT,
        ).apply {
            rightMargin = (12 * dp).toInt()
            // Above the player bar.
            bottomMargin = (84 * dp).toInt()
        }
        setImageResource(R.drawable.ic_gear)
        setBackgroundResource(R.drawable.gear_background)
        alpha = 0.75f
        visibility = View.GONE
        contentDescription = getString(R.string.open_settings)
        setOnClickListener { openSettings() }
    }

    /** Messages from `assets/gear.js`. */
    private fun onGear(message: String) {
        when (message) {
            "open" -> openSettings()
            "placed" -> {
                gear.removeCallbacks(showGear)
                gear.visibility = View.GONE
            }
            "missing" -> showGear.run()
        }
    }

    private fun openSettings() {
        if (!canAddScripts()) {
            Toast.makeText(this, "Update Android System WebView to use plugins", Toast.LENGTH_LONG).show()
            return
        }
        if (settings == null) settings = SettingsView(this, plugins, ::runCommand).also(root::addView)
    }

    private fun closeSettings() {
        val view = settings ?: return
        settings = null
        root.removeView(view)
        view.destroy()
    }

    /** Commands from the pages in `assets/settings`. */
    private fun runCommand(name: String, args: JSONObject, reply: Reply) {
        when (name) {
            // Waits until the page's message is done.
            "close" -> root.post(::closeSettings)
            "list_plugins" -> inBackground(reply) { plugins.list() }
            "install_plugin" -> pickPlugin(reply)
            "uninstall_plugin" -> changePlugins(reply) {
                plugins.uninstall(args.getString("id"))
                true
            }
            "set_plugin_enabled" -> changePlugins(reply) {
                plugins.setEnabled(args.getString("id"), args.getBoolean("enabled"))
                true
            }
            "update_plugin" -> changePlugins(reply) {
                plugins.update(
                    args.getString("id"), args.getString("script"), args.getJSONArray("details"),
                )
            }
            "load_plugin_settings" -> inBackground(reply) {
                plugins.loadSettings(args.getString("id"))
            }
            "save_plugin_settings" -> inBackground(reply) {
                plugins.saveSettings(args.getString("id"), args.getJSONObject("settings"))
                null
            }
            "plugin_statuses" -> readStatuses(reply)
            "load_plugin_shared" -> readShared(args.getString("id"), reply)
            "tell_plugin" -> tell(args.getString("id"), args.getJSONObject("message"), reply)
            "party_status" -> reply(listenAlong.status(), null)
            "set_username" -> listenAlong.setUsername(args.getString("name"), reply)
            "list_parties" -> listenAlong.openParties(reply)
            "host_party" -> listenAlong.host(reply)
            "join_party" -> listenAlong.join(args.getString("code"), reply)
            "leave_party" -> {
                listenAlong.leave()
                reply(null, null)
            }
            "go_offline" -> {
                setOffline(this, true)
                openOffline()
            }
            "get_version" -> reply(version(), null)
            "check_releases" -> inBackground(reply, serverThread) { findReleases(loadReleases(), version()) }
            "open_github" -> {
                openInBrowser(Uri.parse(PROJECT))
                reply(null, null)
            }
            "open_update" -> {
                openInBrowser(Uri.parse(NEWEST_RELEASE))
                reply(null, null)
            }
            else -> reply(null, "Unknown command: $name")
        }
    }

    private fun version() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    // Plugins

    /** Runs [task] in the background and replies with its result. */
    private fun inBackground(reply: Reply, thread: Executor = pluginThread, task: () -> Any?) {
        thread.execute {
            var result: Any? = null
            var error: String? = null
            try {
                result = task()
            } catch (e: PluginException) {
                error = e.message
            } catch (e: JSONException) {
                error = "Unexpected data: ${e.message}"
            }
            runOnUiThread { if (!isDestroyed) reply(result, error) }
        }
    }

    /** A request from a plugin's script. */
    private fun sendToServer(request: JSONObject, reply: Reply) = inBackground(reply, serverThread) {
        plugins.send(
            request.getString("plugin"), request.getString("path"), request.getJSONObject("body"),
        )
    }

    /** Reloads the music page if [change] returns true. */
    private fun changePlugins(reply: Reply, change: () -> Boolean) = inBackground(
        reply = { scriptsChanged, error ->
            if (scriptsChanged != true) reply(null, error)
            else updatePluginScripts {
                music.reload()
                reply(null, null)
            }
        },
        task = change,
    )

    /** Adds the enabled plugins to pages that load after this. */
    @SuppressLint("RequiresFeature")
    private fun updatePluginScripts(onDone: () -> Unit) {
        if (!canAddScripts()) return onDone()
        pluginThread.execute {
            val scripts = plugins.enabledScripts()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                pluginScripts.forEach { it.remove() }
                pluginScripts = scripts.map {
                    WebViewCompat.addDocumentStartJavaScript(music, it, setOf(MUSIC_ORIGIN))
                }
                onDone()
            }
        }
    }

    // The page keeps these objects for `aurplayer`, see `wrapScript`.

    private fun readStatuses(reply: Reply) = music.evaluateJavascript("window.__aurplayerStatus") { json ->
        // The page can put anything here, so only accept short text.
        val statuses = JSONObject()
        try {
            val page = JSONObject(json)
            for (id in page.keys()) {
                val text = page.get(id)
                if (text is String && text.length <= MAX_STATUS_LENGTH) statuses.put(id, text)
            }
        } catch (_: JSONException) {
            // No plugin has a status.
        }
        reply(statuses, null)
    }

    /** What a plugin's script shared with its panel. */
    private fun readShared(id: String, reply: Reply) = music.evaluateJavascript(
        "window.__aurplayerShared?.[${JSONObject.quote(id)}]",
    ) { json ->
        if (json.length > MAX_SHARED_LENGTH) reply(null, "The plugin shared too much data")
        else reply(JSONTokener(json).nextValue(), null)
    }

    /** Passes a panel's message to its plugin's script. */
    private fun tell(id: String, message: JSONObject, reply: Reply) = music.evaluateJavascript(
        "window.__aurplayerListeners?.[${JSONObject.quote(id)}]?.($message); 0",
    ) { reply(null, null) }

    private fun pickPlugin(reply: Reply) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"),
            )
        try {
            startActivityForResult(intent, PICK_PLUGIN)
            pickPluginReply = reply
        } catch (_: ActivityNotFoundException) {
            reply(null, "There is no app to pick files with")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != PICK_PLUGIN) return
        // The settings may have closed while the file picker was open.
        val reply = pickPluginReply ?: { _, _ -> }
        pickPluginReply = null
        val file = data?.data
        if (resultCode != RESULT_OK || file == null) return reply(null, null)

        changePlugins(reply) {
            val zip = try {
                contentResolver.openInputStream(file)
            } catch (_: IOException) {
                null
            }
            plugins.install(zip ?: throw PluginException("Could not open the file"))
            true
        }
    }

    // Android events

    override fun onPause() {
        super.onPause()
        saveSignIn()
    }

    /** Without this, closing the app can sign the user out. */
    private fun saveSignIn() = CookieManager.getInstance().flush()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Only the address, because the whole page can be too big for Android.
        outState.putString("url", music.url)
    }

    // Only used before Android 13.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    private fun goBack() {
        if (settings != null) closeSettings()
        else if (music.canGoBack()) music.goBack()
        else moveTaskToBack(true)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Nothing was opened for the Library.
        if (!::music.isInitialized) return
        listenAlong.destroy()
        PlaybackService.control = {}
        PlaybackService.onUnplugged = {}
        PlaybackService.stop(this)
        pluginThread.shutdown()
        serverThread.shutdownNow()
        closeSettings()
        music.destroy()
    }

    private inner class MusicClient : WebViewClient() {
        /** Gives the page some time to add its own gear. */
        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            gear.removeCallbacks(showGear)
            gear.postDelayed(showGear, GEAR_DELAY)
        }

        override fun onPageFinished(view: WebView, url: String) = saveSignIn()

        /** Android can close the page when memory is low. Opens it again instead of crashing. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            recreate()
            return true
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (!request.isForMainFrame) return false
            if (url.scheme == "https" && APP_HOSTS.matches(url.host.orEmpty())) return false
            // Only web links, so the page cannot open other apps.
            if (url.scheme == "https" || url.scheme == "http") openInBrowser(url)
            return true
        }
    }

    private fun openInBrowser(url: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url))
        } catch (_: ActivityNotFoundException) {
            // No browser is installed.
        }
    }
}
