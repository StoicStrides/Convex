package app.convex

import app.convex.app.*
import app.convex.core.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What the window does when it's used, without the window. */
class DeskTest {
    private val base = File(System.getProperty("convex.samples") + "-desk")
    private val home = File(base, "home")
    private val screen = Executors.newSingleThreadExecutor()
    private lateinit var d: Desk
    private lateinit var s: Samples

    @Before fun open() {
        base.deleteRecursively()
        home.mkdirs()
        val c = Converter(Tools.find(), home)
        s = Samples(File(base, "files"), c)
        d = on { Desk(home, c, { screen.execute(it) }) }
    }

    @After fun close() { on { d.close() }; screen.shutdown() }

    private fun <T> on(what: () -> T): T = screen.submit(what).get(60, TimeUnit.SECONDS)
    private fun until(why: String, what: () -> Boolean) {
        val end = System.nanoTime() + 120_000_000_000
        while (!on(what)) { if (System.nanoTime() > end) fail("Waited too long: $why"); Thread.sleep(30) }
    }
    private fun add(vararg f: File) { on { d.add(f.toList()) }; until("looking") { !d.adding && d.groups.isNotEmpty() && d.groups.all { it.offers != null } } }
    private fun convert() { on { d.convert() }; until("converting") { !d.converting } }
    private fun folder(): File = File(base, "Holiday").apply {
        File(this, "day 1").mkdirs()
        s.jpg.copyTo(File(this, "a.jpg"), true); s.png.copyTo(File(this, "day 1/b.png"), true); s.wav.copyTo(File(this, "day 1/c.wav"), true)
        File(this, "setup.exe").writeText("MZ")
    }

    @Test fun wholeFolder() {
        add(folder())
        on {
            assertEquals(listOf(Kind.Image, Kind.Audio), d.groups.map { it.kind })
            assertEquals(1, d.leftOut)
            d.choose(d.groups[0], Formats["webp"]); d.choose(d.groups[1], Formats["flac"])
        }
        convert()
        assertEquals(setOf("a.webp", "day 1/b.webp"), File(base, "Holiday (WebP)").walk().filter(File::isFile).map { it.relativeTo(File(base, "Holiday (WebP)")).invariantSeparatorsPath }.toSet())
        assertTrue(File(base, "Holiday (FLAC)/day 1/c.flac").isFile)
        assertEquals(4, folder().walk().filter(File::isFile).count())
        // What was chosen is remembered, and the same files can become something else.
        on { d.again(); assertTrue(d.ready); assertEquals("webp", Store(home).load().last[Kind.Image]) }
    }

    /** They all start at the same moment, and all want the same new folder. */
    @Test fun manyAtOnce() {
        val f = File(s.dir, "small.csv").apply { writeText("a,b\n1,2\n") }
        val pool = Executors.newFixedThreadPool(8)
        try {
            for (round in 1..40) {
                val into = File(base, "Books $round/KFX (EPUB)/deeper")
                val gate = java.util.concurrent.CyclicBarrier(8)
                val all = (1..8).map { pool.submit<String> { gate.await(); s.c.makeFolder(into); "" } }
                all.forEach { it.get(30, TimeUnit.SECONDS) }
                assertTrue(into.isDirectory)
            }
            val into = File(base, "same name")
            val made = (1..8).map { pool.submit<File> { s.c.convert(f, Formats["json"], Choices(), into).file } }.map { it.get(60, TimeUnit.SECONDS) }
            assertEquals(8, made.toSet().size)
            assertEquals(8, into.list()!!.size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun picturesInOnePdf() {
        add(s.png, s.jpg)
        on { d.choose(d.groups[0], Formats["pdf"]); assertTrue(d.groups[0].joins) }
        convert()
        val album = on { (d.groups[0].album!!.stage as Stage.Done).file }
        assertEquals("photo with é & [1] 100% and 1 more.pdf", album.name)
        on { d.clear(); assertTrue(d.groups.isEmpty()) }
    }

    @Test fun someWorkAndSomeDont() {
        val bad = File(s.dir, "bad.png").apply { writeText("not a picture at all, but long enough") }
        add(s.png, bad)
        on { d.choose(d.groups[0], Formats["jpg"]) }
        convert()
        on {
            val stages = d.groups[0].entries.associate { it.file.name to it.stage }
            assertTrue(stages[s.png.name] is Stage.Done)
            assertTrue("damaged" in (stages["bad.png"] as Stage.Failed).why)
        }
    }

    @Test fun stoppingEverything() {
        val long = File(s.dir, "long.mkv")
        s.c.work(long, Choices()) { w -> w.run(w.tools.ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1280x720:r=60:d=30", "-c:v", "mpeg4", "-q:v", "5", long.path) }
        val two = long.copyTo(File(s.dir, "long 2.mkv"))
        add(long, two)
        on { d.choose(d.groups[0], Formats["webm"]); d.convert() }
        until("starting") { d.groups[0].entries.any { (it.stage as? Stage.Working)?.began == true } }
        Thread.sleep(700)
        on { d.stop() }
        until("stopping") { !d.converting }
        on { assertTrue(d.groups[0].entries.all { it.stage is Stage.Stopped }) }
        assertTrue(File(home, "work").list()!!.isEmpty())
    }

    @Test fun rightClicked() {
        val d2 = File(base, "clicks").apply { mkdirs() }
        val files = (1..5).map { s.png.copyTo(File(d2, "p$it.png")) }
        val inbox = File(home, "inbox")
        files.forEachIndexed { i, f -> File(inbox, "$i.txt").writeText("jpg\n${f.path}\n") }
        until("the right-click menu") { d.checkInbox(); !d.converting && !d.adding && d.finished }
        assertEquals(5, d2.listFiles()!!.count { it.extension == "jpg" })
        // Without a format, it only opens with the file in it.
        on { d.clear() }
        File(inbox, "x.txt").writeText("\n${files[0].path}\n")
        until("opening") { d.checkInbox(); d.groups.isNotEmpty() && d.groups[0].offers != null && !d.adding }
        Thread.sleep(200)
        on { assertFalse(d.converting); assertFalse(d.finished) }
    }

    @Test fun watchedFolder() {
        val f = File(base, "in").apply { mkdirs() }
        s.png.copyTo(File(f, "old.png"))
        val settings = Settings(rules = listOf(Rule(f, Kind.Image, "jpg")))
        val pool = Executors.newFixedThreadPool(2)
        val w = Watch(home, s.c, { settings }, pool, { it() }, 100)
        w.round()
        s.png.copyTo(File(f, "new.png")); s.wav.copyTo(File(f, "sound.wav")); File(f, "half.png.crdownload").writeText("x")
        val growing = File(f, "growing.png")
        val whole = s.png.readBytes()
        growing.writeBytes(whole.copyOf(500))
        w.round()
        growing.writeBytes(whole)
        repeat(4) { w.round(); Thread.sleep(50) }
        pool.shutdown(); assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        assertEquals(setOf("new.jpg", "growing.jpg"), File(f, "Converted").list()!!.toSet())
        assertEquals(2, w.tallies.values.single().done)
        // Opened again later, it doesn't do them all over again.
        val pool2 = Executors.newFixedThreadPool(1)
        val again = Watch(home, s.c, { settings }, pool2, { it() }, 100)
        repeat(3) { again.round() }
        pool2.shutdown(); pool2.awaitTermination(60, TimeUnit.SECONDS)
        assertEquals(2, File(f, "Converted").list()!!.size)
    }

    @Test fun settingsAreKept() {
        val was = Settings(Theme.Light, "Your own", 12.5f, false, Quality.Small, File(base, "Zoë"), true, false, listOf(Rule(File(base, "é = 1"), Kind.Audio, "flac", on = false)), mapOf(Kind.Audio to "mp3"), true)
        Store(home).save(was)
        assertEquals(was, Store(home).load())
        File(home, "settings.properties").writeText("rules=nonsense\nquality=nope\n")
        assertEquals(Settings(), Store(home).load())
    }

    @Test fun rightClickMenu() {
        val m = RightClick(home, File("C:\\Users\\me\\Programs\\Convex.exe"))
        val t = m.entries()
        assertTrue("[HKEY_CURRENT_USER\\Software\\Classes\\SystemFileAssociations\\.heic\\shell\\Convex\\shell\\0jpg\\command]" in t)
        assertTrue(t.lines().none { ".exe\\shell" in it || ".msi\\shell" in it })
        assertTrue(m.removal().lines().count { it.startsWith("[-HKEY_CURRENT_USER\\Software\\Classes\\SystemFileAssociations\\.") } > 200)
    }
}
