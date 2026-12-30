package app.convex.app

import androidx.compose.runtime.mutableStateMapOf
import app.convex.core.*
import java.io.File
import java.util.concurrent.ExecutorService
import kotlin.concurrent.thread

/** How a watched folder is getting on. */
data class Tally(val done: Int = 0, val busy: Int = 0, val trouble: String? = null)

/**
 * Converts whatever lands in the folders that are being watched. It looks at them every couple of seconds, which costs
 * next to nothing and, unlike being told by Windows, also works for folders on a network or in the cloud.
 */
class Watch(home: File, private val converter: Converter, private val settings: () -> Settings, private val pool: ExecutorService, private val post: (() -> Unit) -> Unit, private val every: Long = 2000) {
    private val book = File(home, "watched").apply { mkdirs() }
    val tallies = mutableStateMapOf<String, Tally>()
    private val seen = HashMap<String, MutableSet<String>>()
    private val growing = HashMap<String, Pair<Long, Long>>()
    private val works = java.util.Collections.synchronizedSet(HashSet<Work>())
    @Volatile private var open = true
    @Volatile private var fresh = false
    private var runner: Thread? = null

    fun start() { runner = thread(isDaemon = true, name = "watch") { while (open) { runCatching(::round); runCatching { Thread.sleep(every) } } } }
    fun changed() { fresh = true }
    fun close() {
        open = false
        synchronized(works) { works.toList() }.forEach(Work::stop)
    }

    private fun mark(f: File) = "${f.name}|${f.length()}|${f.lastModified()}"

    private fun known(r: Rule): MutableSet<String> = seen.getOrPut(r.id) {
        val file = File(book, r.id)
        if (file.isFile) file.readLines().toMutableSet()
        // What's there already when a folder is first watched was there for a reason, and is left alone.
        else (files(r).map(::mark).toMutableSet()).also { file.writeText(it.joinToString("") { l -> "$l\n" }) }
    }

    private fun files(r: Rule): List<File> = r.folder.listFiles()?.filter { it.isFile && !it.isHidden && !it.name.startsWith(".") && !it.name.startsWith("~$") && it.extension.lowercase() !in unfinished } ?: emptyList()

    internal fun round() {
        val rules = settings().rules
        if (fresh) {
            fresh = false
            book.listFiles()?.filter { f -> rules.none { it.id == f.name } }?.forEach(File::delete)
            seen.keys.retainAll(rules.map { it.id }.toSet())
        }
        for (r in rules) {
            if (!r.folder.isDirectory) { tell(r) { it.copy(trouble = "This folder isn't there") }; continue }
            tell(r) { if (it.trouble == "This folder isn't there") it.copy(trouble = null) else it }
            val done = known(r)
            for (f in files(r)) {
                val m = mark(f)
                if (m in done) continue
                // Switched off, so files that arrive meanwhile count as seen.
                if (!r.on) { note(r, done, m); continue }
                // A file that's still being copied or downloaded keeps changing, or is held by the program writing it.
                val now = f.length() to f.lastModified()
                if (growing.put(f.path, now) != now || f.length() == 0L || !free(f)) continue
                growing.remove(f.path)
                val format = Look.format(f)
                note(r, done, m)
                if (format == null || format.kind != r.kind || format.id == r.target) continue
                tell(r) { it.copy(busy = it.busy + 1) }
                pool.execute { one(r, f) }
            }
        }
    }

    private fun one(r: Rule, f: File) {
        var why: String? = null
        var work: Work? = null
        try {
            val c = settings()
            converter.convert(f, Formats[r.target], Choices(r.quality, graphicsCard = c.graphicsCard), r.into, hold = { work = it; works += it; if (!open) it.stop() })
        } catch (_: Already) {
        } catch (_: Stopped) {
            return
        } catch (t: Throwable) {
            why = "${f.name}: ${(t as? Trouble)?.message ?: "something went wrong"}"
        } finally {
            work?.let(works::remove)
        }
        tell(r) { it.copy(busy = (it.busy - 1).coerceAtLeast(0), done = it.done + if (why == null) 1 else 0, trouble = why ?: it.trouble) }
    }

    private fun note(r: Rule, done: MutableSet<String>, m: String) {
        done += m
        File(book, r.id).appendText("$m\n")
    }

    private fun tell(r: Rule, how: (Tally) -> Tally) = post { val was = tallies[r.id] ?: Tally(); val now = how(was); if (now != was) tallies[r.id] = now }

    /** On Windows, opening it for writing only works once nobody else is. Nothing is written. */
    private fun free(f: File) = !onWindows || !f.canWrite() || runCatching { java.io.RandomAccessFile(f, "rw").close() }.isSuccess

    private companion object { val unfinished = setOf("part", "crdownload", "tmp", "download", "partial", "opdownload", "!ut", "aria2") }
}
