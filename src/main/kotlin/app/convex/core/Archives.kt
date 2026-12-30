package app.convex.core

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Archives {
    val pictures = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "jxl", "bmp", "tif", "tiff", "heic", "jfif")

    fun unpack(w: Work, f: File): File {
        val to = w.freshDir()
        var from = f
        // Files such as .tar.gz are one archive inside another.
        repeat(2) {
            val into = if (it == 0) to else w.freshDir()
            val said = w.run(w.tools.sevenZip, "x", "-y", "-bsp1", "-bso0", "-p${w.choices.password ?: ""}", "-o${into.path}", from.path, input = "\n") { l ->
                Regex("(\\d+)%").find(l)?.let { m -> w.progress(m.groupValues[1].toFloat() / 200) }
            }
            if (said.code > 1 || said.code == 1 && into.list()!!.isEmpty()) {
                if ("password" in said.err.lowercase()) throw NeedsPassword(w.choices.password != null)
                throw Failure("This archive is damaged, or isn't really a ${f.extension.uppercase()}", said.err)
            }
            val only = into.listFiles()!!.singleOrNull()
            if (it == 0 && only != null && only.isFile && only.extension.lowercase() == "tar" && !f.name.lowercase().endsWith(".zip")) from = only else return into
        }
        error("unreachable")
    }

    private fun files(d: File) = d.walkTopDown().filter(File::isFile)

    fun repack(w: Work, d: File, to: String, stem: String): File {
        val out = w.fresh(to)
        val level = when (w.choices.quality) { Quality.Small -> "-mx9"; else -> "-mx7" }
        fun pack(vararg words: String, folder: File = d) {
            val said = w.run(w.tools.sevenZip, "a", "-y", "-bsp1", "-bso0", *words, folder = folder) { l ->
                Regex("(\\d+)%").find(l)?.let { m -> w.progress(0.5f + m.groupValues[1].toFloat() / 200) }
            }
            if (said.code != 0) throw Failure("The new archive couldn't be made", said.err)
        }
        // "./*" and not "*", so that a file whose name begins with a dash isn't taken for an instruction.
        val everything = if (onWindows) ".\\*" else "./"
        when (to) {
            "zip" -> pack("-tzip", level, "-mcu=on", out.path, everything)
            "7z" -> pack("-t7z", level, out.path, everything)
            "tar" -> pack("-ttar", out.path, everything)
            else -> {
                val tar = File(w.freshDir(), "$stem.tar")
                pack("-ttar", tar.path, everything)
                pack(when (to) { "tar.gz" -> "-tgzip"; "tar.xz" -> "-txz"; else -> "-tbzip2" }, level, out.path, "./${tar.name}".takeIf { !onWindows } ?: ".\\${tar.name}", folder = tar.parentFile)
            }
        }
        return out
    }

    fun plan(to: Format, s: Source): Plan? {
        if (to.kind == Kind.Archive) {
            val f = Fidelity(Loss.None)
            return Plan(to, f, { w ->
                w.doing("Unpacking")
                val d = unpack(w, s.file)
                w.doing("Packing")
                repack(w, d, to.id, w.stem.replace(Regex("[^\\w .\\-]"), "_")).also { w.beside = null; before = sums(d) }
            }) { w, out ->
                w.doing("Checking")
                val now = sums(unpack(w, out))
                if (now != before) throw Failure("Some files didn't come out the same, so the new archive wasn't kept", "${before.size} before, ${now.size} after")
                Fidelity(Loss.None, listOf("Checked: all ${now.size} files inside are the same"))
            }
        }
        if (s.kind != Kind.Comic || to.kind != Kind.Comic) return null
        return Plan(to, Fidelity(Loss.None), { w ->
            val pages = pages(w, s.file)
            count = pages.size
            if (to.id == "cb7") repack(w, File(w.freshDir(), "").also { d -> pages.forEachIndexed { i, p -> link(p, File(d, "${number(i, pages.size)}.${p.extension}")) } }, "7z", w.stem)
            else w.fresh("cbz").also { comic(w, pages, it) }
        }) { w, out ->
            val now = pages(w, out).size
            if (now != count) throw Failure("Some pages are missing, so the new comic wasn't kept", "$count before, $now after")
            Fidelity(Loss.None, listOf("Checked: all $now pages are there"))
        }
    }

    // Each conversion makes its own plan, so these belong to one conversion only.
    private val kept = ThreadLocal<Map<String, Long>>()
    private var before: Map<String, Long>
        get() = kept.get() ?: emptyMap()
        set(v) = kept.set(v)
    private val counted = ThreadLocal<Int>()
    private var count: Int
        get() = counted.get() ?: 0
        set(v) = counted.set(v)

    /** What's in every file, so that two folders can be compared. */
    fun sums(d: File): Map<String, Long> = files(d).associate { f ->
        val c = CRC32()
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; c.update(b, 0, n) } }
        f.relativeTo(d).invariantSeparatorsPath to (c.value xor (f.length() shl 32))
    }

    private fun link(from: File, to: File) = runCatching { java.nio.file.Files.createLink(to.toPath(), from.toPath()) }.getOrElse { from.copyTo(to) }
    private fun number(i: Int, of: Int) = (i + 1).toString().padStart(maxOf(3, of.toString().length), '0')

    fun pages(w: Work, f: File): List<File> {
        val d = unpack(w, f)
        val found = files(d).filter { it.extension.lowercase() in pictures && !it.name.startsWith(".") && "__MACOSX" !in it.path }.toList()
        if (found.isEmpty()) throw Trouble("There are no pages in this comic")
        return found.sortedWith { a, b -> natural(a.relativeTo(d).path, b.relativeTo(d).path) }
    }

    /** So that page 10 comes after page 9 and not after page 1. */
    fun natural(a: String, b: String): Int {
        val split = Regex("\\d+|\\D+")
        val x = split.findAll(a.lowercase()).map { it.value }.toList()
        val y = split.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val c = if (x[i][0].isDigit() && y[i][0].isDigit()) x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
            if (c != 0) return c
        }
        return x.size - y.size
    }

    /** Pictures are already as small as they get, so they go in as they are. */
    fun comic(w: Work, pages: List<File>, out: File) {
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            z.setLevel(0)
            pages.forEachIndexed { i, p ->
                if (w.stopped) throw Stopped()
                z.putNextEntry(ZipEntry("${number(i, pages.size)}.${p.extension.lowercase()}"))
                p.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }
}
