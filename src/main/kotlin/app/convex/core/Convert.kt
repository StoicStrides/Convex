package app.convex.core

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.UUID

/** What came out: usually one file, or a folder when there are several. */
class Made(val file: File, val fidelity: Fidelity)

/** Runs whole conversions, from a file on the disk to a finished one beside it. The original is only ever read. */
class Converter(val tools: Tools, private val home: File) {
    private val works = File(home, "work")
    private val away = File(home, "elsewhere.txt")

    init {
        Office.home = File(home, "office")
        // Whatever a crash or a power cut left behind.
        works.deleteRecursively()
        works.mkdirs()
        runCatching { away.takeIf(File::isFile)?.readLines()?.map(::File)?.filter { it.name.startsWith(".convex-") }?.forEach(File::deleteRecursively) }
        away.delete()
    }

    /**
     * Somewhere to work. On the same disk as the result where possible, as then a finished film only has to be renamed,
     * and not copied.
     */
    private fun room(near: File): File {
        val id = ".convex-" + UUID.randomUUID().toString().take(8)
        val same = runCatching { Files.getFileStore(near.toPath()) == Files.getFileStore(works.toPath()) }.getOrDefault(true)
        if (!same) runCatching {
            val d = File(near, id)
            synchronized(away) { away.appendText(d.path + "\n") }
            if (d.mkdir()) {
                if (onWindows) Files.setAttribute(d.toPath(), "dos:hidden", true)
                return d
            }
        }
        return File(works, id).apply { mkdirs() }
    }

    fun <T> work(original: File, choices: Choices, near: File = works, tell: (Float?, String?) -> Unit = { _, _ -> }, hold: (Work) -> Unit = {}, what: (Work) -> T): T {
        val d = room(near)
        val w = Work(tools, d, choices, original, tell)
        hold(w)
        try {
            return what(w)
        } finally {
            // Windows holds on to a file for a moment after the program using it has ended.
            repeat(5) { if (d.deleteRecursively()) return@repeat else Thread.sleep(150) }
        }
    }

    fun look(f: File, choices: Choices, hold: (Work) -> Unit = {}): Source = work(f, choices, hold = hold) { Look.source(it, f) }

    fun convert(f: File, to: Format, choices: Choices, into: File = f.absoluteFile.parentFile, tell: (Float?, String?) -> Unit = { _, _ -> }, hold: (Work) -> Unit = {}): Made {
        makeFolder(into)
        return work(f, choices, into, tell, hold) { w ->
            w.doing("Looking")
            val s = Look.source(w, f)
            val plan = Planner.plan(s, to, choices) ?: throw (if (s.format.id == to.id) Already("Already ${article(to.name)}, so it was left alone") else Trouble("${s.format.name} can't become ${article(to.name)}"))
            // Kindles put a long code at the end of every name.
            if (s.format.id == "kfx") w.stem = w.stem.replace(Regex("_[A-Z0-9]{32}$"), "").ifEmpty { w.stem }
            if (f.extension == "001") w.stem = w.stem.replace(Regex("\\.(7z|zip|rar|tar)$", RegexOption.IGNORE_CASE), "")
            val out = plan.make(w)
            if (w.stopped) throw Stopped()
            val fidelity = plan.check(w, out)
            if (w.stopped) throw Stopped()
            runCatching { if (out.isFile) out.setLastModified(f.lastModified()) }
            val stem = w.stem
            val made = place(out, into, if (out.isDirectory) "$stem ${if (to.kind == Kind.Image) "pages" else to.name}" else stem, if (out.isDirectory) null else to.ending)
            w.beside?.let { b -> runCatching { place(b, into, if (b.name.endsWith(" attachments")) "$stem attachments" else "$stem pictures", null, exact = true) } }
            Made(made, Fidelity(fidelity.loss, (w.notes + fidelity.notes).distinct()))
        }
    }

    /** Many pictures into one PDF or comic. */
    fun together(files: List<File>, to: Format, choices: Choices, into: File, name: String, tell: (Float?, String?) -> Unit = { _, _ -> }, hold: (Work) -> Unit = {}): Made {
        makeFolder(into)
        return work(files.first(), choices, into, tell, hold) { w ->
            val all = files.map { Look.source(w, it).also { s -> if (s.facts !is PictureFacts) throw Trouble("${it.name} isn't a picture") } }
            w.doing("Putting ${all.size} pictures together")
            val out = Pictures.together(w, all, to.id)
            Papers.opens(w, out, to.id)
            if (w.stopped) throw Stopped()
            val exact = choices.quality == Quality.Best && all.all { it.format.id in setOf("jpg", "png") && !(it.facts as PictureFacts).glow }
            Made(place(out, into, name, to.ending), Fidelity(if (exact) Loss.None else Loss.Little))
        }
    }

    internal fun makeFolder(d: File) {
        // Several conversions often want the same new folder at the same moment. It's fine for another to have made it.
        try {
            patiently { Files.createDirectories(d.toPath()) }
        } catch (e: java.io.IOException) {
            if (!d.isDirectory) throw refused(d, e)
        }
    }

    private fun refused(d: File, e: Exception) = Failure("Windows wouldn't let Convex save in ${d.path}. The folder may be read-only, or protected in Windows Security", "$e")

    /** Virus scanners hold on to new files for a moment, and Windows calls that not being allowed. It passes, so this tries for a few seconds. */
    private fun <T> patiently(what: () -> T): T {
        var wait = 50L
        while (true) try {
            return what()
        } catch (e: FileAlreadyExistsException) {
            throw e
        } catch (e: java.nio.file.FileSystemException) {
            if (wait > 2000 || "space" in (e.message ?: "")) throw e
            Thread.sleep(wait)
            wait *= 2
        }
    }

    /** One at a time, so that two results with the same name can't both think that it's free. */
    private fun settle(from: File, to: File) = patiently {
        synchronized(naming) {
            if (to.exists()) throw FileAlreadyExistsException(to.path)
            Files.move(from.toPath(), to.toPath())
        }
    }

    /** Puts the result in its place, under a name that isn't taken. Nothing is ever written over. */
    private fun place(from: File, into: File, stem: String, ending: String?, exact: Boolean = false): File {
        var n = 1
        while (true) {
            val name = (if (n == 1) stem else "$stem ($n)") + (ending?.let { ".$it" } ?: "")
            val to = File(into, name)
            try {
                if (to.exists()) throw FileAlreadyExistsException(to.path)
                if (from.isDirectory) {
                    if (!from.renameTo(to)) { from.copyRecursively(to) }
                } else {
                    val same = runCatching { Files.getFileStore(from.toPath()) == Files.getFileStore(into.toPath()) }.getOrDefault(false)
                    if (same) settle(from, to) else {
                        val part = File(into, ".convex-" + UUID.randomUUID().toString().take(8) + ".part")
                        try {
                            Files.copy(from.toPath(), part.toPath(), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
                            settle(part, to)
                        } finally {
                            part.delete()
                        }
                    }
                }
                return to
            } catch (_: FileAlreadyExistsException) {
                if (exact) return to
                n++
            } catch (e: java.nio.file.AccessDeniedException) {
                throw refused(into, e)
            } catch (e: java.io.IOException) {
                throw if ("space" in (e.message ?: "")) Trouble("There isn't enough space on the disk") else Failure("The new file couldn't be saved in ${into.path}", "$e")
            }
        }
    }

    companion object {
        private val naming = Any()

        fun article(name: String) = (if (name.first().lowercaseChar() in "aeiou" || name.startsWith("M") && name.length > 1 && name[1].isUpperCase() || name.startsWith("FL") || name.startsWith("RT") || name.startsWith("SV") || name.startsWith("XL")) "an " else "a ") + name
    }
}
