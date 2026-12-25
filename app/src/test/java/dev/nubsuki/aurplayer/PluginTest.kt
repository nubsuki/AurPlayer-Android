// Tests for reading and unpacking plugins.
package dev.nubsuki.aurplayer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val target get() = File(temporary.root, "target")

    private fun extract(vararg files: Pair<String, String>): List<File> {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
            }
        }
        return extractPlugins(ByteArrayInputStream(bytes.toByteArray()), target)
    }

    @Test
    fun findsEveryPluginAndSkipsOtherFolders() {
        val plugins = extract(
            "README.md" to "",
            "all/one/plugin.json" to """{"name": "One", "version": "1.0"}""",
            "all/one/main.js" to "one()",
            "all/one/source/build.js" to "",
            "all\\two\\plugin.json" to "\uFEFF{\"name\": \"Two\", \"script\": \"two.js\"}",
            "all\\two\\two.js" to "two()",
        )
        assertEquals(listOf("one", "two"), plugins.map { it.name })
        assertEquals(listOf("main.js", "plugin.json"), plugins[0].list()!!.sorted())
        assertEquals("one()", loadPlugin(plugins[0]).script)
        assertEquals("two()", loadPlugin(plugins[1]).script)
    }

    @Test
    fun neverWritesOutsideTheTarget() {
        extract(
            "../evil/plugin.json" to "{}",
            "a/../../../plugin.json" to "{}",
            "../../main.js" to "",
            "/main.js" to "",
        )
        assertEquals(listOf("target"), temporary.root.list()!!.toList())
    }

    @Test
    fun rejectsBrokenPlugins() {
        val files = mapOf(
            "no name" to "{}",
            "not JSON" to "hello",
            "script outside the folder" to """{"name": "A", "script": "../main.js"}""",
            "panel outside the folder" to """{"name": "A", "panel": "a/b.html"}""",
            "icon outside the folder" to """{"name": "A", "icon": "../icon.svg"}""",
            "host with extra rules" to """{"name": "A", "hosts": ["a.com; script-src *"]}""",
            "path to another server" to """{"name": "A", "serverPaths": ["@evil.com/a"]}""",
            "missing script" to """{"name": "A"}""",
        )
        for ((problem, manifest) in files) {
            val folder = temporary.newFolder(problem)
            File(folder, "plugin.json").writeText(manifest)
            if (problem != "missing script") File(folder, "main.js").writeText("")
            assertThrows(problem, PluginException::class.java) { loadPlugin(folder) }
        }
    }

    @Test
    fun readsThePanel() {
        val folder = temporary.newFolder("panel")
        File(folder, "main.js").writeText("")
        File(folder, "plugin.json").writeText(
            """{"name": "A", "panel": "panel.html", "hosts": ["raw.example.com"]}""",
        )
        val plugin = loadPlugin(folder)
        assertEquals("panel.html", plugin.panel)
        assertEquals(listOf("raw.example.com"), plugin.hosts)
    }

    @Test
    fun onlyAcceptsSafeServerAddresses() {
        assertEquals("https://music.example.com", serverAddress(" music.example.com/ "))
        assertEquals("https://example.com:8443/music", serverAddress("https://example.com:8443/music/"))
        val wrong = listOf(
            "http://example.com", "ftp://example.com", "https://", "a b",
            "https://me:secret@example.com", "https://example.com/?a=b", "https://example.com/#a",
        )
        for (address in wrong) {
            assertThrows(address, PluginException::class.java) { serverAddress(address) }
        }
    }

    @Test
    fun aFileThatIsNotAZipHasNoPlugins() {
        assertEquals(emptyList<File>(), extractPlugins(ByteArrayInputStream("hello".toByteArray()), target))
    }
}
