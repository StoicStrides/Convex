package app.convex.app

import app.convex.core.*
import java.io.File

/** Convex in the menu that opens when a file is right-clicked, for this person only. */
class RightClick(private val home: File, private val program: File? = System.getProperty("jpackage.app-path")?.let(::File)) {
    val possible get() = onWindows && program != null && launcher.isFile
    private val launcher get() = File(program!!.parentFile, "ConvexSend.exe")

    /** The formats that are one click away. Everything else is one more click, in Convex itself. */
    private fun quick(f: Format): List<String> = when (f.kind) {
        Kind.Image -> if (f.id == "gif") listOf("mp4", "png", "webp") else listOf("jpg", "png", "webp", "heic", "pdf")
        Kind.Video -> listOf("mp4", "mkv", "gifv", "mp3")
        Kind.Audio -> listOf("mp3", "flac", "m4a", "wav")
        Kind.Document -> if (f.id == "pdf") listOf("epub", "docx", "jpg", "txt") else listOf("pdf", "docx", "txt")
        Kind.Sheet -> listOf("xlsx", "csv", "pdf")
        Kind.Slides -> listOf("pdf", "pptx")
        Kind.Ebook -> listOf("epub", "azw3", "pdf")
        Kind.Comic -> listOf("cbz", "pdf")
        Kind.Subtitles -> listOf("srt", "vtt")
        Kind.Archive -> listOf("zip", "7z")
        Kind.Data -> listOf("json", "xlsx", "yaml")
        Kind.Font -> listOf("ttf", "woff2")
        Kind.Model -> listOf("stl", "3mf", "obj")
        Kind.Map -> listOf("gpx", "kml")
    }.filter { it != f.id }

    /** Endings that belong to Windows or to programs as often as to anything worth converting. */
    private val leftAlone = setOf("log", "msi", "ini", "cfg", "conf", "dat", "img", "cur", "ps", "mod", "key", "pic", "bin", "wim", "apk", "jar", "deb", "rpm", "db", "sav", "por", "001", "xpt")

    internal fun entries(): String = buildString {
        append("Windows Registry Editor Version 5.00\r\n\r\n")
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        fun key(path: String, vararg values: Pair<String, String>) {
            append("[$ROOT\\$path]\r\n")
            for ((k, v) in values) append(if (k == "@") "@" else q(k)).append('=').append(if (v.startsWith("dword:")) v else q(v)).append("\r\n")
            append("\r\n")
        }
        val send = "\"${launcher.path}\""
        for (e in Formats.endings.filter { '.' !in it && it !in leftAlone }) {
            val at = "SystemFileAssociations\\.$e\\shell\\Convex"
            key(at, "MUIVerb" to "Convert with Convex", "Icon" to program!!.path, "SubCommands" to "")
            quick(Formats.ofName("x.$e")!!).forEachIndexed { i, id ->
                key("$at\\shell\\$i$id", "MUIVerb" to Formats[id].name, "MultiSelectModel" to "Player")
                key("$at\\shell\\$i$id\\command", "@" to "$send --to $id \"%1\"")
            }
            if (Formats.ofName("x.$e")!!.kind == Kind.Image) {
                key("$at\\shell\\y", "MUIVerb" to "Remove background", "MultiSelectModel" to "Player", "CommandFlags" to "dword:00000020")
                key("$at\\shell\\y\\command", "@" to "$send --to cutout \"%1\"")
            }
            key("$at\\shell\\z", "MUIVerb" to "More formats", "MultiSelectModel" to "Player", "CommandFlags" to "dword:00000020")
            key("$at\\shell\\z\\command", "@" to "$send \"%1\"")
        }
        key("Directory\\shell\\Convex", "MUIVerb" to "Convert with Convex", "Icon" to program!!.path)
        key("Directory\\shell\\Convex\\command", "@" to "$send \"%1\"")
    }

    internal fun removal(): String = "Windows Registry Editor Version 5.00\r\n\r\n" +
        Formats.endings.filter { '.' !in it }.joinToString("") { "[-$ROOT\\SystemFileAssociations\\.$it\\shell\\Convex]\r\n\r\n" } + "[-$ROOT\\Directory\\shell\\Convex]\r\n"

    fun set(on: Boolean): Boolean {
        if (!possible) return false
        val f = File(home, "menu.reg")
        fun give(text: String) = runCatching {
            f.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE))
            ProcessBuilder("reg.exe", "import", f.path).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
        }.getOrDefault(false)
        // Taken out first either way, so that nothing is left behind from an older version.
        val out = give(removal())
        val done = if (on) give(entries()) else out
        f.delete()
        return done
    }

    private companion object { const val ROOT = "HKEY_CURRENT_USER\\Software\\Classes" }
}

/** Starting along with Windows, for this person only. Needed for watched folders to work without opening Convex. */
class Startup(private val program: String? = System.getProperty("jpackage.app-path")) {
    val possible get() = onWindows && program != null
    val on: Boolean get() = possible && reg("query", KEY, "/v", "Convex")

    fun set(on: Boolean) = if (on) reg("add", KEY, "/v", "Convex", "/t", "REG_SZ", "/d", "\\\"$program\\\" --quiet", "/f") else reg("delete", KEY, "/v", "Convex", "/f")

    private fun reg(vararg words: String) = possible && runCatching {
        ProcessBuilder(listOf("reg.exe") + words).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0
    }.getOrDefault(false)

    private companion object { const val KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run" }
}
