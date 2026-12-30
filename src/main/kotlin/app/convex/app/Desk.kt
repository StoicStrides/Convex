package app.convex.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.convex.core.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

sealed interface Stage {
    data object Waiting : Stage
    data class Working(val part: Float? = null, val doing: String = "Waiting its turn", val began: Boolean = false) : Stage
    data class Done(val file: File, val fidelity: Fidelity, val size: Long) : Stage
    data class Failed(val why: String, val detail: String? = null, val password: Boolean = false) : Stage
    data class LeftAlone(val why: String) : Stage
    data object Stopped : Stage
}

/** One file. [root] is the folder it was found in, when a whole folder was dropped. */
class Entry(val file: File, val root: File?) {
    val size = file.length()
    var stage by mutableStateOf<Stage>(Stage.Waiting)
    @Volatile internal var work: Work? = null
    @Volatile internal var stopped = false
}

class Offer(val format: Format, val fidelity: Fidelity)

/** All the files of one kind, which become the same thing. */
class Group(val kind: Kind) {
    val entries = mutableStateListOf<Entry>()
    /** Null while Convex is still looking inside. */
    var offers by mutableStateOf<List<Offer>?>(null)
    var first by mutableStateOf<List<Offer>>(emptyList())
    var target by mutableStateOf<Format?>(null)
    var trouble by mutableStateOf<Stage.Failed?>(null)
    /** All the pictures in one PDF or comic, instead of one each. */
    var together by mutableStateOf(true)
    var album by mutableStateOf<Entry?>(null)
    /** Takes the background out of each picture on the way. */
    var cutout by mutableStateOf(false)
    internal var password: String? = null
    /** How many times Convex has begun looking inside, and which of those has come back. */
    internal var looked = 0
    internal var answered = 0

    val canJoin get() = kind == Kind.Image && entries.size > 1 && (target?.id == "pdf" || target?.id == "cbz")
    val joins get() = canJoin && (together || target?.id == "cbz")
    val offer get() = offers?.find { it.format === target }
}

/** Everything that Convex knows and does, apart from drawing it. [post] runs something where the window lives. */
class Desk(private val home: File, val converter: Converter, private val post: (() -> Unit) -> Unit, private val menu: RightClick = RightClick(home), private val startup: Startup = Startup()) {
    private val store = Store(home)
    val groups = mutableStateListOf<Group>()
    var settings by mutableStateOf(store.load())
        private set
    var adding by mutableStateOf(false)
        private set
    var leftOut by mutableStateOf(0)
        private set
    var converting by mutableStateOf(false)
        private set
    var card by mutableStateOf(false)
        private set
    var startsWithWindows by mutableStateOf(false)
        private set
    val menuPossible = menu.possible
    val startupPossible = startup.possible
    var onWanted: () -> Unit = {}
    var onFinished: (done: Int, failed: Int) -> Unit = { _, _ -> }

    private fun pool(n: Int, name: String): ExecutorService = Executors.newFixedThreadPool(n, ThreadFactory { r -> Thread(r, name).apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 } })
    private val looking = pool(2, "looking")
    // A video already uses the whole processor. Everything else goes quicker several at a time.
    private val heavy = pool(1, "video")
    private val light = pool((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 8), "convert")
    val watch = Watch(home, converter, { settings }, light, post)

    fun start() {
        looking.execute {
            val on = startup.on
            val has = runCatching { converter.work(home, Choices()) { Media.hasCard(it) } }.getOrDefault(false)
            post { startsWithWindows = on; card = has }
            // Every version puts its own menu in, since the formats and the place it's installed can both change.
            if (menu.possible) {
                val made = File(home, "menu.txt")
                val now = "${System.getProperty("convex.version")} ${settings.menu}"
                if (runCatching { made.readText() }.getOrNull() != now && menu.set(settings.menu)) made.writeText(now)
            }
        }
        watch.start()
    }

    fun change(s: Settings) {
        val before = settings
        settings = s
        store.save(s)
        if (before.quality != s.quality) groups.forEach(::offer)
        if (before.menu != s.menu) looking.execute { if (menu.set(s.menu)) File(home, "menu.txt").writeText("${System.getProperty("convex.version")} ${s.menu}") }
        if (before.rules != s.rules) watch.changed()
    }

    fun startWithWindows(on: Boolean) {
        startsWithWindows = on
        looking.execute { startup.set(on); val now = startup.on; post { startsWithWindows = now } }
    }

    // ------------------------------------------------------------ Adding files

    val finished get() = !converting && groups.any { g -> (listOfNotNull(g.album) + g.entries).any { it.stage !is Stage.Waiting } }

    fun clear() {
        if (converting) return
        groups.clear()
        leftOut = 0
    }

    fun remove(e: Entry) {
        if (converting) return
        groups.forEach { it.entries.remove(e) }
        groups.removeAll { it.entries.isEmpty() }
    }

    fun remove(g: Group) { if (!converting) groups.remove(g) }

    /** [then] runs once every file is in, and Convex knows what it can become. */
    fun add(files: List<File>, then: (() -> Unit)? = null) {
        if (files.isEmpty() || converting) return
        if (finished) clear()
        adding = true
        looking.execute {
            var others = 0
            val found = mutableListOf<Pair<Entry, Format>>()
            for (f in files) {
                if (f.isDirectory) f.walkTopDown().onEnter { it == f || !it.isHidden && !it.name.startsWith(".") && !it.name.startsWith("$") }.filter { it.isFile && !it.isHidden }.forEach { x ->
                    val format = Look.format(x)
                    if (format == null) others++ else found += Entry(x, f) to format
                } else if (f.isFile) {
                    val format = Look.format(f)
                    if (format == null) others++ else found += Entry(f, null) to format
                }
            }
            post {
                val here = groups.flatMap { it.entries }.mapTo(HashSet()) { it.file }
                val touched = found.filter { it.first.file !in here }.groupBy { it.second.kind }.map { (kind, all) ->
                    val g = groups.find { it.kind == kind } ?: Group(kind).also(groups::add)
                    g.entries.addAll(all.map { it.first }.sortedWith { a, b -> Archives.natural(a.file.path, b.file.path) })
                    g
                }
                groups.sortBy { it.kind }
                leftOut += others
                adding = false
                touched.forEach(::offer)
                after = then
                settle()
            }
        }
    }

    private var after: (() -> Unit)? = null

    /** Once it's known what everything can become, whatever was waiting for that goes ahead. */
    private fun settle() {
        if (groups.all { it.answered == it.looked }) after?.let { after = null; it() }
    }

    /** Looks inside one file of each format, which is enough to know what they can all become. */
    private fun offer(g: Group) {
        val turn = ++g.looked
        val choices = choices(g)
        val some = g.entries.groupBy { it.file.extension.lowercase() }.values.map { it.take(3) }.take(8)
        val single = g.entries.size == 1
        looking.execute {
            var trouble: Trouble? = null
            val seen = some.mapNotNull { tries ->
                tries.firstNotNullOfOrNull { e ->
                    try {
                        converter.look(e.file, choices)
                    } catch (t: Trouble) {
                        trouble = t
                        null
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            val plans = seen.map { s -> s to Planner.plans(s, choices) }
            val offers = Formats.all.mapNotNull { f ->
                val all = plans.mapNotNull { (_, p) -> p.find { it.target === f } }.ifEmpty { return@mapNotNull null }
                Offer(f, all.maxBy { it.fidelity.loss }.fidelity)
            }.toMutableList()
            if (g.kind == Kind.Image && !single) offers += Offer(Formats["cbz"], Fidelity(Loss.None, listOf("All the pictures in one comic")))
            val best = plans.firstOrNull()?.let { (s, p) -> Planner.best(s, p).mapNotNull { b -> offers.find { it.format === b.target } } } ?: emptyList()
            post {
                if (turn != g.looked) return@post
                g.answered = turn
                g.offers = offers
                g.first = best.ifEmpty { offers.take(4) }
                g.trouble = if (offers.isEmpty()) Stage.Failed(trouble?.message ?: "Convex can't open these", (trouble as? Failure)?.detail, trouble is NeedsPassword) else null
                val last = settings.last[g.kind]
                if (g.target == null || offers.none { it.format === g.target }) g.target = (offers.find { it.format.id == last } ?: g.first.firstOrNull())?.format
                settle()
            }
        }
    }

    fun choose(g: Group, f: Format) {
        if (converting) return
        g.target = f
        change(settings.copy(last = settings.last + (g.kind to f.id)))
    }

    /** Picks a format that can be see-through along with it, as that's nearly always what's wanted. */
    fun cutout(g: Group, on: Boolean) {
        if (converting) return
        g.cutout = on
        if (on && g.target?.id !in seeThrough) g.target = Formats["png"]
        offer(g)
    }

    private val seeThrough = setOf("png", "webp", "avif", "heic", "jxl", "tiff", "psd", "ico")

    fun password(g: Group, word: String) {
        g.password = word
        val stuck = g.entries.filter { (it.stage as? Stage.Failed)?.password == true }
        if (stuck.isEmpty()) offer(g) else {
            stuck.forEach { it.stage = Stage.Waiting }
            convert(stuck.toSet())
        }
    }

    // ------------------------------------------------------------ Converting

    private fun choices(g: Group) = Choices(settings.quality, g.password, settings.graphicsCard && card, g.cutout)

    /** Where a result goes. A folder that was dropped gets a twin beside it, laid out in the same way. */
    fun into(e: Entry, to: Format): File {
        val root = e.root ?: return settings.saveIn ?: e.file.absoluteFile.parentFile
        val twin = File(settings.saveIn ?: root.absoluteFile.parentFile ?: root, "${root.name.ifEmpty { "Disk" }} (${to.name.replace(Regex("[\\\\/:*?\"<>|]"), " ")})")
        return File(twin, e.file.parentFile.relativeTo(root).path)
    }

    val ready get() = !converting && !adding && groups.isNotEmpty() && groups.any { it.target != null && it.entries.any { e -> e.stage is Stage.Waiting } }

    fun convert(only: Set<Entry>? = null) {
        if (converting) return
        val jobs = mutableListOf<Triple<ExecutorService, Entry, (Entry) -> Made>>()
        for (g in groups) {
            val to = g.target ?: continue
            val c = choices(g)
            val todo = g.entries.filter { it.stage is Stage.Waiting && (only == null || it in only) }
            if (todo.isEmpty()) continue
            if (g.joins && only == null) {
                val all = todo.map { it.file }
                val into = todo.first().let { e -> if (e.root != null) settings.saveIn ?: e.root.absoluteFile.parentFile ?: e.root else into(e, to) }
                val name = todo.first().root?.name?.ifEmpty { null } ?: Formats.stem(all.first().name).let { "$it and ${all.size - 1} more" }
                val album = Entry(all.first(), null).also { g.album = it }
                jobs += Triple(light, album) { e -> converter.together(all, to, c, into, name, teller(e)) { hold(e, it) } }
            } else for (e in todo) {
                val into = into(e, to)
                jobs += Triple(if (g.kind == Kind.Video && to.kind == Kind.Video) heavy else light, e) { x -> converter.convert(x.file, to, c, into, teller(x)) { hold(x, it) } }
            }
        }
        if (jobs.isEmpty()) return
        converting = true
        val left = AtomicInteger(jobs.size)
        for ((_, e, _) in jobs) { e.stopped = false; e.stage = Stage.Working() }
        for ((where, e, what) in jobs) where.execute {
            val end = run(e, what)
            post {
                e.stage = end
                if (left.decrementAndGet() == 0) {
                    converting = false
                    val ends = jobs.map { it.second.stage }
                    onFinished(ends.count { it is Stage.Done }, ends.count { it is Stage.Failed })
                }
            }
        }
    }

    private fun hold(e: Entry, w: Work) {
        e.work = w
        if (e.stopped) w.stop()
    }

    private fun run(e: Entry, what: (Entry) -> Made): Stage = try {
        if (e.stopped) Stage.Stopped else what(e).let { Stage.Done(it.file, it.fidelity, if (it.file.isDirectory) it.file.walk().filter(File::isFile).sumOf(File::length) else it.file.length()) }
    } catch (_: Stopped) {
        Stage.Stopped
    } catch (t: Already) {
        Stage.LeftAlone(t.message!!)
    } catch (t: NeedsPassword) {
        Stage.Failed(t.message!!, password = true)
    } catch (t: Failure) {
        Stage.Failed(t.message!!, t.detail)
    } catch (t: Trouble) {
        Stage.Failed(t.message!!)
    } catch (t: Throwable) {
        Stage.Failed("Something went wrong with this file", t.stackTraceToString().take(4000))
    } finally {
        e.work = null
    }

    private val told = ConcurrentHashMap<Entry, Long>()

    /** Passes on how it's going, but not so often that drawing it takes longer than doing it. */
    private fun teller(e: Entry): (Float?, String?) -> Unit = { part, doing ->
        val now = System.nanoTime()
        if (doing != null || now - (told[e] ?: 0) > 80_000_000) {
            told[e] = now
            post { (e.stage as? Stage.Working)?.let { s -> e.stage = Stage.Working(if (doing != null) null else part ?: s.part, doing ?: s.doing, began = true) } }
        }
    }

    fun stop() {
        for (e in groups.flatMap { listOfNotNull(it.album) + it.entries }) if (e.stage is Stage.Working) {
            e.stopped = true
            e.work?.stop()
        }
    }

    /** Back to choosing, with the same files, to make something else out of them. */
    fun again() {
        if (converting) return
        for (g in groups) { g.album = null; g.entries.forEach { it.stage = Stage.Waiting } }
    }

    // ------------------------------------------------------------ From the right-click menu

    private val inbox = File(home, "inbox").apply { mkdirs() }
    private val queue = ArrayDeque<Pair<String, List<File>>>()
    private var quiet = 0

    /** Called a few times a second. Files that were picked together arrive one by one, so it waits until they stop. */
    fun checkInbox() {
        val notes = inbox.listFiles { f -> f.extension == "txt" } ?: return
        for (n in notes) {
            val lines = runCatching { n.readLines() }.getOrDefault(emptyList())
            n.delete()
            val files = lines.drop(1).filter(String::isNotEmpty).map(::File)
            val to = lines.firstOrNull() ?: ""
            if (files.isEmpty()) continue
            val last = queue.lastOrNull()
            if (last != null && last.first == to) queue[queue.size - 1] = to to last.second + files else queue += to to files
        }
        if (notes.isNotEmpty()) { quiet = 0; return }
        if (queue.isEmpty() || ++quiet < 2 || converting || adding) return
        val (to, files) = queue.removeFirst()
        onWanted()
        val cut = to == "cutout"
        val format = if (cut) Formats["png"] else Formats.find(to)
        if (format != null) clear()
        add(files) {
            if (format == null) return@add
            if (cut) groups.forEach { it.cutout = it.kind == Kind.Image }
            for (g in groups) if (cut && g.cutout) { g.target = format; g.together = false } else g.offers?.find { it.format === format }?.let { g.target = format; g.together = false }
            if (groups.any { it.target === format }) convert(groups.filter { it.target === format }.flatMap { it.entries }.toSet())
        }
    }

    fun close() {
        stop()
        watch.close()
        listOf(looking, heavy, light).forEach { it.shutdownNow() }
    }
}
