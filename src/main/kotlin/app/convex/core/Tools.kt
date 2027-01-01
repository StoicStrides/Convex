package app.convex.core

import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Something the person can understand, in words that can be shown as they are. */
open class Trouble(message: String) : Exception(message)
class Stopped : Trouble("Stopped")
class Already(message: String) : Trouble(message)
class NeedsPassword(val wrong: Boolean) : Trouble(if (wrong) "That password isn't right" else "This file has a password")

val onWindows: Boolean = System.getProperty("os.name").startsWith("Windows")

/** What was said by a program that has finished. */
class Said(val code: Int, val out: String, val err: String)

/** The converters that Convex carries with it. Nothing is ever looked for on the internet. */
class Tools(private val root: File?) {
    private fun at(vararg path: String): List<String>? = root?.let { r -> path.fold(r) { d, p -> File(d, p) }.takeIf(File::isFile)?.let { listOf(it.path) } }
    private fun known(name: String): List<String>? = if (root != null) null else
        System.getenv("PATH").split(File.pathSeparator).map { File(it, name) }.firstOrNull(File::canExecute)?.let { listOf(it.path) }

    val ffmpeg by lazy { at("ffmpeg", "ffmpeg.exe") ?: known("ffmpeg") }
    val ffprobe by lazy { at("ffmpeg", "ffprobe.exe") ?: known("ffprobe") }
    val magick by lazy { at("magick", "magick.exe") ?: known("magick") ?: known("convert") }
    val identify by lazy { at("magick", "magick.exe")?.plus("identify") ?: known("identify") }
    val cjxl by lazy { at("jxl", "cjxl.exe") ?: known("cjxl") }
    val djxl by lazy { at("jxl", "djxl.exe") ?: known("djxl") }
    val hdr10plus by lazy { at("hdr", "hdr10plus_tool.exe") ?: known("hdr10plus_tool") }
    val ddjvu by lazy { at("djvu", "ddjvu.exe") ?: known("ddjvu") }
    val exif by lazy { at("exiftool", "exiftool.exe") ?: known("exiftool") }
    val pandoc by lazy { at("pandoc", "pandoc.exe") ?: known("pandoc") }
    val calibre by lazy { at("calibre", "ebook-convert.exe") ?: known("ebook-convert") }
    val sevenZip by lazy { at("sevenzip", "7z.exe") ?: known("7z") }
    val office by lazy { at("office", "program", "soffice.com") ?: known("soffice") }
    val python by lazy {
        at("python", "python.exe")?.plus(File(root, "python/helper.py").path)
            ?: System.getProperty("convex.python")?.let { listOf(it, System.getProperty("convex.helper")) }
    }

    companion object {
        /** Next to the program once it's installed. When testing, whatever this computer has. */
        fun find(): Tools {
            System.getProperty("convex.engines")?.let { return Tools(File(it)) }
            val app = System.getProperty("jpackage.app-path")?.let { File(it).parentFile }
            return Tools(app?.let { File(it, "engines") })
        }
    }
}

/**
 * One conversion while it's happening: a private folder to work in, how far it's got, and a way to stop it.
 * The folder and everything in it is gone afterwards.
 */
class Work(val tools: Tools, val dir: File, val choices: Choices, val original: File, private val tell: (Float?, String?) -> Unit = { _, _ -> }) {
    private val running = AtomicReference<Process?>()
    @Volatile var stopped = false
        private set
    val notes = LinkedHashSet<String>()

    /** What goes beside the result, such as the pictures out of a document that's turned into Markdown. */
    var beside: File? = null

    /** What the result will be called, without its ending. */
    var stem: String = Formats.stem(original.name)

    fun stop() {
        stopped = true
        running.get()?.let(::end)
    }

    private fun end(p: Process) {
        p.descendants().forEach { it.destroyForcibly() }
        p.destroyForcibly()
    }

    fun progress(part: Float?) = tell(part?.coerceIn(0f, 1f), null)
    fun doing(what: String) = tell(null, what)

    private var count = 0
    fun fresh(ending: String): File = File(dir, "out${count++}.$ending")
    fun freshDir(): File = File(dir, "dir${count++}").apply { mkdirs() }

    /**
     * The same file under a plain name, since some converters trip over symbols in names. It's the very same data on
     * the disk where possible, so that a big file isn't copied. Nothing ever writes to it.
     */
    fun plain(f: File, ending: String): File {
        val to = File(dir, "in${count++}.$ending")
        try {
            java.nio.file.Files.createLink(to.toPath(), f.toPath())
        } catch (_: Exception) {
            f.copyTo(to)
        }
        return to
    }

    /** Runs one of the converters. [line] hears what it says as it goes. */
    fun run(
        program: List<String>?, vararg words: String, input: String? = null, minutes: Long = 0, folder: File = dir, home: Map<String, String> = emptyMap(),
        line: ((String) -> Unit)? = null,
    ): Said {
        if (stopped) throw Stopped()
        program ?: throw Trouble("Part of Convex is missing. Installing it again will fix that")
        val p = ProcessBuilder(program + words).directory(folder).apply {
            environment().apply {
                // A dead end, so that a document can't make a converter fetch something from a website.
                for (k in listOf("http_proxy", "https_proxy", "all_proxy", "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "ftp_proxy")) put(k, "http://127.0.0.1:9")
                for (k in listOf("no_proxy", "NO_PROXY", "PYTHONPATH", "PYTHONHOME", "MAGICK_CONFIGURE_PATH")) remove(k)
                put("TMP", dir.path); put("TEMP", dir.path); put("TMPDIR", dir.path); put("MAGICK_TEMPORARY_PATH", dir.path)
                put("PYTHONUTF8", "1"); put("PYTHONDONTWRITEBYTECODE", "1")
                putAll(home)
            }
        }.start()
        running.set(p)
        if (stopped) end(p)
        val err = StringBuilder()
        val listen = thread(isDaemon = true) { runCatching { p.errorStream.bufferedReader().forEachLine { if (err.length < 200_000) err.append(it).append('\n') } } }
        val watch = if (minutes > 0) thread(isDaemon = true) { if (!p.waitFor(minutes, TimeUnit.MINUTES)) end(p) } else null
        runCatching { p.outputStream.use { o -> input?.let { o.write(it.toByteArray()) } } }
        val out = StringBuilder()
        runCatching { p.inputStream.bufferedReader().forEachLine { l -> line?.invoke(l); if (out.length < 4_000_000) out.append(l).append('\n') } }
        val code = p.waitFor()
        listen.join(3000)
        watch?.interrupt()
        running.set(null)
        if (stopped) throw Stopped()
        return Said(code, out.toString(), err.toString())
    }

    /** Asks the helper for something, and gives back what it found out. */
    fun help(what: String, vararg details: Pair<String, Any?>): JSONObject {
        val found = JSONObject()
        val said = run(tools.python, what, input = JSONObject(details.toMap()).toString()) { l ->
            val o = runCatching { JSONObject(l) }.getOrNull() ?: return@run
            if (o.has("progress")) progress(o.getDouble("progress").toFloat())
            if (o.has("note")) notes += o.getString("note")
            for (k in o.keys()) found.put(k, o.get(k))
        }
        when (val e = found.optString("error", if (said.code == 0) "\u0000" else "")) {
            "\u0000" -> {}
            "needs-password" -> throw NeedsPassword(false)
            "wrong-password" -> throw NeedsPassword(true)
            "" -> throw Failure("This file couldn't be converted", found.optString("detail") + "\n" + said.err)
            else -> throw Trouble(e)
        }
        return found
    }
}

/** Something went wrong inside a converter. [detail] is for whoever is fixing it, not for reading at a glance. */
class Failure(message: String, val detail: String) : Trouble(message)

enum class Quality(val title: String, val says: String) {
    Best("Best", "Exact wherever that's possible"),
    Balanced("Balanced", "Looks and sounds the same, smaller files"),
    Small("Small", "Smallest files, a little softer"),
}

data class Choices(
    val quality: Quality = Quality.Best,
    val password: String? = null,
    /** Lets an NVIDIA graphics card do the video work: many times faster, for slightly bigger files. */
    val graphicsCard: Boolean = false,
    /** Takes the background out of pictures, leaving only what they're of. */
    val cutout: Boolean = false,
)

/** How much is lost on the way. */
enum class Loss(val title: String) { None("Lossless"), Little("Near-lossless"), Some("Some loss") }

class Fidelity(val loss: Loss, val notes: List<String> = emptyList())

/** A way of making [target]. [make] gives back a file, or a folder when there's more than one. */
class Plan(val target: Format, val fidelity: Fidelity, val make: (Work) -> File, val check: (Work, File) -> Fidelity = { _, _ -> fidelity })
