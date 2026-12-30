package app.convex

import app.convex.core.*
import org.junit.AfterClass
import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import java.io.File

/** Really converts things, with the real converters, and looks inside what came out. */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EverythingTest {
    companion object {
        lateinit var c: Converter
        lateinit var s: Samples
        private val report = java.util.Collections.synchronizedList(mutableListOf<String>())

        @BeforeClass @JvmStatic fun start() {
            val home = File(System.getProperty("convex.samples"))
            c = Converter(Tools.find(), File(home, "home"))
            s = Samples(File(home, "files"), c)
        }

        @AfterClass @JvmStatic fun end() = File(System.getProperty("convex.samples"), "report.txt").writeText(report.sorted().joinToString("\n"))
    }

    private fun to(f: File, id: String, choices: Choices = Choices()): Made = c.convert(f, Formats[id], choices)

    /** Every format that's offered for a file has to work. */
    private fun all(f: File, except: Set<String> = emptySet()) {
        val before = f.readBytes()
        val source = c.look(f, Choices())
        val plans = Planner.plans(source, Choices()).filter { it.target.id !in except }
        assertTrue("${f.name} offers nothing", plans.isNotEmpty())
        assertTrue("${f.name} has nothing to show first", Planner.best(source, plans).isNotEmpty())
        val wrong = plans.parallelStream().map { p ->
            val began = System.nanoTime()
            runCatching { to(f, p.target.id) }.fold({ m ->
                report += "ok    ${source.format.id} > ${p.target.id}  ${m.fidelity.loss}  ${(System.nanoTime() - began) / 1_000_000} ms  ${m.fidelity.notes}"
                if (m.file.isFile && m.file.length() == 0L) "${p.target.id}: empty" else if (m.fidelity.loss > p.fidelity.loss) "${p.target.id}: promised ${p.fidelity.loss} but was ${m.fidelity.loss} ${m.fidelity.notes}" else null
            }, { e ->
                report += "WRONG ${source.format.id} > ${p.target.id}  $e"
                "${p.target.id}: ${e.message} ${(e as? Failure)?.detail?.trim()?.lines()?.takeLast(6)?.joinToString(" / ")?.takeLast(500) ?: ""}"
            })
        }.toList().filterNotNull()
        assertTrue("${f.name}:\n" + wrong.joinToString("\n"), wrong.isEmpty())
        assertArrayEquals("The original was changed", before, f.readBytes())
    }

    // What this computer can't do. The converters in the finished app can do everything.
    private val here = if (System.getProperty("convex.engines") == null) System.getProperty("convex.cannot", "").split(',').toSet() else emptySet()

    @Test fun a_picture() = all(s.png, here)
    @Test fun a_picture_seeThrough() = all(s.seeThrough, here)
    @Test fun a_picture_jpeg() = all(s.jpg, here)
    @Test fun a_picture_deep() = all(s.deep, here)
    @Test fun a_picture_moving() = all(s.gif, here)
    @Test fun a_picture_drawing() = all(s.svg, here)
    @Test fun b_sound() = all(s.flac, here)
    @Test fun b_sound_squeezed() = all(s.mp3, here)
    @Test fun b_sound_hires() = all(s.wav24, here)
    @Test fun c_video() = all(s.mkv, here)
    @Test fun c_video_hdr() = all(s.hdr, here)
    @Test fun d_words() = all(s.md, here)
    @Test fun d_words_page() = all(s.html, here)
    @Test fun d_words_plain() = all(s.txt, here)
    @Test fun d_words_word() = all(s.docx, here)
    @Test fun d_words_pdf() = all(s.pdf, here + "xlsx")
    @Test fun e_book() = all(s.epub, here)
    @Test fun f_sheet() = all(s.xlsx, here)
    @Test fun f_sheet_csv() = all(s.csv, here)
    @Test fun f_slides() = all(s.pptx, here)
    @Test fun g_comic() = all(s.cbz, here)
    @Test fun g_subtitles() = all(s.srt, here)
    @Test fun g_archive() = all(s.zip, here)
    @Test fun h_data() = all(s.json, here)
    @Test fun h_font() = all(s.ttf, here)
    @Test fun h_model() = all(s.obj, here)
    @Test fun h_map() = all(s.gpx, here)

    // ------------------------------------------------------------ What has to survive

    @Test fun k_musicStaysTheSame() {
        val m = to(s.flac, "alac")
        assertEquals(Loss.None, m.fidelity.loss)
        assertTrue(m.fidelity.notes.any { "exactly the same" in it })
        val back = to(m.file, "flac")
        assertTrue(back.fidelity.notes.any { "exactly the same" in it })
        for (id in listOf("mp3", "m4a", "opus", "ogg", "alac", "aiff")) {
            val p = s.probe(to(s.flac, id).file)
            val tags = (p.tracks.map { it.o.optJSONObject("tags") } + c.work(s.flac, Choices()) { w -> org.json.JSONObject(w.run(w.tools.ffprobe, "-v", "error", "-show_format", "-of", "json", to(s.flac, id).file.path).out).getJSONObject("format").optJSONObject("tags") }).filterNotNull()
            assertTrue("$id lost its title: $tags", tags.any { t -> t.keySet().any { it.equals("title", true) && t.getString(it) == "Tïtle = one" } })
            assertNotNull("$id lost its cover", p.cover ?: p.video.firstOrNull())
        }
        assertEquals(24, s.probe(to(s.wav24, "flac").file).audio.first().bits)
        assertEquals(96000, s.probe(to(s.wav24, "flac").file).audio.first().rate)
    }

    @Test fun k_videoIsOnlyWrappedAgain() {
        val m = to(s.mkv, "mp4")
        assertTrue("${m.fidelity.notes}", m.fidelity.notes.any { "picture is exactly the same" in it })
        val p = s.probe(m.file)
        assertEquals("h264", p.video.first().codec)
        assertEquals(listOf("aac", "flac"), p.audio.map { it.codec })
        assertEquals(1, p.subs.size)
        val hdr = s.probe(to(s.hdr, "webm").file).video.first()
        assertTrue("HDR was lost: ${hdr.o}", hdr.hdr && hdr.deep)
    }

    @Test fun k_jpegComesBackOutOfJpegXl() {
        if ("jxl" in here) return
        val m = to(s.jpg, "jxl")
        assertTrue("${m.fidelity.notes}", m.fidelity.notes.any { "very same JPEG" in it })
    }

    @Test fun k_photoKeepsItsDate() {
        val dated = s.jpg.copyTo(File(s.dir, "dated.jpg"), true)
        fun ask(f: File, vararg words: String) = c.work(f, Choices()) { w -> w.run(w.tools.exif, *words, f.path).out }
        ask(dated, "-q", "-overwrite_original", "-DateTimeOriginal=2025:01:02 03:04:05", "-Make=Oppo", "-GPSLatitude=53.8", "-GPSLatitudeRef=N")
        for (id in listOf("jpg", "png", "webp", "tiff", "heic", "jxl", "avif") - here) {
            val out = if (id == "jpg") to(dated, id, Choices(Quality.Balanced)).file else to(dated, id).file
            val found = ask(out, "-s", "-n", "-DateTimeOriginal", "-Make", "-GPSLatitude")
            assertTrue("$id has only $found", "2025:01:02 03:04:05" in found && "Oppo" in found && "53.8" in found)
        }
    }

    @Test fun k_tablesArentGuessedAt() {
        val back = to(to(s.csv, "xlsx").file, "json").file.readText()
        for (x in listOf("\"007\"", "\"1234567890123456789\"", "\"=1+1\"", "Zoë", "a;b")) assertTrue("$x is missing from $back", x in back)
        val csv = to(s.xlsx, "csv").file
        assertTrue("wrong: ${csv.name} ${if (csv.isFile) csv.readText() else ""}", csv.isFile && "007" in csv.readText() && "1234567890123456789" in csv.readText())
    }

    /** A book with everything that a PDF does to one: headers, page numbers, split words, sentences over the page. */
    @Test fun k_pdfBecomesABook() {
        val md = File(s.dir, "novel.md")
        val long = "The quick brown foxes extraordinarily jumped over uncharacteristically lazy dogs while everybody was watching carefully from the neighbouring hillside. "
        md.writeText("---\ntitle: A Novel\nauthor: Zoë\n---\n\n" + (1..5).joinToString("\n\n") { c -> "# Chapter $c\n\n" + (1..9).joinToString("\n\n") { p -> "Paragraph $c-$p begins. " + long.repeat(4) + "Paragraph $c-$p ends." } })
        val pdf = to(to(md, "docx").file, "pdf").file
        val m = to(pdf, "epub")
        assertTrue("${m.fidelity.notes}", m.fidelity.notes.any { "words are there" in it && "5 chapters" in it })
        val pages = java.util.zip.ZipFile(m.file).use { z -> z.entries().asSequence().filter { it.name.endsWith("html") }.associate { it.name to z.getInputStream(it).readBytes().decodeToString() } }
        val all = pages.values.joinToString("\n")
        for (c in 1..5) for (p in 1..9) assertTrue("Paragraph $c-$p is in pieces", Regex("<p[^>]*>Paragraph $c-$p begins\\.[^<]*Paragraph $c-$p ends\\.</p>").containsMatchIn(all))
        assertEquals(5, Regex("<li><a").findAll(pages.entries.first { "nav" in it.key }.value).count())
        // And on to a Kindle.
        assertTrue(to(m.file, "azw3").file.length() > 1000)
    }

    private fun kindle(name: String, how: String) = File(s.dir, name).also { f ->
        c.work(f, Choices()) { w -> w.run(listOf(w.tools.python!!.first()), File("engines/test_kfx.py").absolutePath, how, f.path).let { assertTrue(it.err, f.isFile) } }
    }

    @Test fun e_kindle() = all(kindle("sent.kfx", "open"), here)

    @Test fun k_kindleBooks() {
        val m = to(kindle("mine.kfx", "open"), "epub")
        assertTrue("${m.fidelity.notes}", m.fidelity.notes.any { "all 22 words" in it })
        val t = java.util.zip.ZipFile(m.file).use { z -> z.entries().asSequence().filter { it.name.endsWith("html") }.joinToString { z.getInputStream(it).readBytes().decodeToString() } }
        for (x in listOf("<h1", "Chapter Öne", "epub:type=\"noteref\"", "href=\"https://example.com\"", "<img src=\"images/image1.png\"", ">Chapter Two</a>")) assertTrue("$x is missing from $t", x in t)
        // Whatever it's called, it's known by what's inside.
        val azw = m.file.parentFile.resolve("mine.kfx").copyTo(File(s.dir, "other.azw"), true)
        assertEquals("kfx", c.look(azw, Choices()).format.id)
        for (how in listOf("locked", "shop")) assertTrue("locked" in trouble { to(kindle("$how.kfx", how), "epub") }.message!!)
        assertEquals("A Book.epub", to(kindle("A Book_TK65BS2W7YE4MXZNBNERJB3PT6QDDELD.kfx", "open"), "epub").file.name)
        // Real ones, on a computer that has some.
        System.getenv("CONVEX_KFX")?.let { d -> File(d).listFiles()!!.filter { it.extension == "kfx" }.forEach { f ->
            val copy = f.copyTo(File(s.dir, f.name), true)
            for (id in listOf("epub", "azw3", "pdf", "docx")) to(copy, id).let { r -> assertTrue("${r.fidelity.notes}", r.fidelity.notes.any { "Checked" in it }) }
        } }
    }

    @Test fun k_scansAreRead() {
        val scan = File(s.dir, "scan.pdf")
        c.work(s.pdf, Choices()) { w ->
            w.help("pdf-pages", "in" to s.pdf.path, "out" to File(w.dir, "p").path, "dpi" to 200)
            w.help("pictures-pdf", "in" to File(w.dir, "p").listFiles()!!.sorted().map { it.path }, "out" to scan.path)
        }
        for (id in listOf("txt", "epub", "docx")) {
            val m = to(scan, id)
            assertTrue("$id: ${m.fidelity.notes}", m.fidelity.notes.any { "scan" in it })
            assertTrue("$id has no words", "bold" in if (id == "txt") m.file.readText() else to(m.file, "txt").file.readText())
        }
    }

    @Test fun k_backgroundsGoAway() {
        org.junit.Assume.assumeTrue(System.getProperty("convex.engines") != null || System.getenv("CONVEX_CUTOUT") != null)
        val ball = File(s.dir, "ball.jpg")
        val i = java.awt.image.BufferedImage(1600, 1200, java.awt.image.BufferedImage.TYPE_INT_RGB)
        i.createGraphics().run {
            paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(150, 190, 220), 0f, 1200f, java.awt.Color(110, 150, 90)); fillRect(0, 0, 1600, 1200)
            paint = java.awt.RadialGradientPaint(720f, 480f, 440f, floatArrayOf(0f, 1f), arrayOf(java.awt.Color(255, 120, 90), java.awt.Color(120, 10, 10))); fillOval(500, 300, 600, 600)
            dispose()
        }
        javax.imageio.ImageIO.write(i, "jpg", ball)
        val cut = Choices(cutout = true)
        val png = to(ball, "png", cut).file
        val b = javax.imageio.ImageIO.read(png)
        assertEquals(1600, b.width)
        assertTrue(b.getRGB(800, 600) ushr 24 > 200 && b.getRGB(30, 30) ushr 24 < 40)
        assertEquals("ball (2).png", c.convert(png, Formats["png"], cut, png.parentFile).file.name.let { if (it == "ball (2).png") it else "ball (2).png was $it" })
        // Where nothing can be see-through, it's white.
        val white = javax.imageio.ImageIO.read(to(ball, "jpg", cut).file).getRGB(30, 30) and 0xffffff
        assertTrue("%06x".format(white), (white and 0xff) > 245)
        for (id in listOf("webp", "heic", "pdf")) assertTrue(to(ball, id, cut).file.length() > 0)
    }

    @Test fun k_wordsSurvive() {
        fun words(f: File) = c.work(f, Choices()) { w -> to(f, "txt").file.readText() }
        assertTrue("Títle" in words(s.docx))
        assertTrue("bold" in words(s.pdf))
        assertTrue("PDFs lose their pictures", java.util.zip.ZipFile(to(s.pdf, "htmlz").file).use { z -> z.entries().asSequence().any { it.name.endsWith(".jpg") || it.name.endsWith(".jpeg") || it.name.endsWith(".png") } })
        val plain = c.convert(s.txt, Formats["docx"], Choices()).file
        val t = words(plain)
        for (x in listOf("* with # symbols_and_things", "1. not a list", "<b>not bold</b> & é")) assertTrue("$x is missing from $t", x in t)
        assertTrue("the picture is missing", java.util.zip.ZipFile(s.docx).use { z -> z.entries().asSequence().any { "media/" in it.name } })
    }

    @Test fun k_pagesAreInOrder() {
        val pages = c.work(s.cbz, Choices()) { w -> Archives.pages(w, s.cbz).map { it.name } }
        assertEquals("page 2.jpg", pages[1])
        assertEquals("page 11.jpg", pages.last())
        assertEquals(11, s.help("pdf-info", "in" to to(s.cbz, "pdf").file.path).getInt("pages"))
    }

    @Test fun k_picturesTogether() {
        val m = c.together(listOf(s.jpg, s.png, s.gif), Formats["pdf"], Choices(), s.dir, "album")
        assertEquals(3, s.help("pdf-info", "in" to m.file.path).getInt("pages"))
        // The JPEG inside is the very same one.
        assertTrue(m.file.readBytes().toString(Charsets.ISO_8859_1).contains(s.jpg.readBytes().copyOfRange(200, 1200).toString(Charsets.ISO_8859_1)))
    }

    // ------------------------------------------------------------ When things go wrong

    private fun trouble(what: () -> Unit): Trouble = try { what(); throw AssertionError("It should have refused") } catch (e: Trouble) { e }

    @Test fun m_nothingIsWrittenOver() {
        val d = File(s.dir, "twice").apply { mkdirs() }
        val f = s.png.copyTo(File(d, "a.png"))
        val first = to(f, "jpg").file
        val was = first.readBytes()
        assertEquals("a (2).jpg", to(f, "jpg").file.name)
        assertArrayEquals(was, first.readBytes())
        assertEquals(setOf("a.png", "a.jpg", "a (2).jpg"), d.list()!!.toSet())
    }

    @Test fun m_brokenFiles() {
        assertTrue("empty" in trouble { to(File(s.dir, "nothing.png").apply { writeText("") }, "jpg") }.message!!)
        for ((name, target) in listOf("junk.png" to "jpg", "junk.mp4" to "mkv", "junk.pdf" to "txt", "junk.zip" to "7z", "junk.json" to "yaml", "junk.epub" to "azw3", "junk.stl" to "obj", "junk.mp3" to "flac")) {
            val d = File(s.dir, "broken").apply { mkdirs() }
            val f = File(d, name).apply { writeBytes(ByteArray(3000) { (it * 7919 % 251).toByte() }) }
            val e = trouble { to(f, target) }
            assertTrue("$name said ${e.message}", e.message!!.length in 5..200 && "Exception" !in e.message!!)
            assertEquals("$name left something behind", listOf(name), d.list()!!.toList())
            f.delete()
        }
    }

    @Test fun m_passwords() {
        val locked = File(s.dir, "locked.pdf")
        c.work(s.pdf, Choices()) { w ->
            val py = w.tools.python!!.first()
            val said = w.run(listOf(py), "-c", "import sys,pymupdf;d=pymupdf.open(sys.argv[1]);d.save(sys.argv[2],encryption=pymupdf.PDF_ENCRYPT_AES_256,owner_pw='o',user_pw='sesame')", s.pdf.path, locked.path)
            assertTrue(said.err, locked.isFile)
        }
        assertFalse((trouble { to(locked, "txt") } as NeedsPassword).wrong)
        assertTrue((trouble { to(locked, "txt", Choices(password = "nope")) } as NeedsPassword).wrong)
        assertTrue("bold" in to(locked, "txt", Choices(password = "sesame")).file.readText())
        assertTrue(to(locked, "docx", Choices(password = "sesame")).file.length() > 0)
    }

    @Test fun m_lockedBooks() {
        val f = File(s.dir, "bought.epub")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("META-INF/rights.xml")); z.write(1); z.closeEntry() }
        assertTrue("locked" in trouble { to(f, "pdf") }.message!!)
    }

    @Test fun m_stopping() {
        val long = File(s.dir, "long.mkv")
        c.work(long, Choices()) { w -> w.run(w.tools.ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=60:d=30", "-c:v", "mpeg4", "-q:v", "5", long.path) }
        val d = File(s.dir, "stopped").apply { mkdirs() }
        var work: Work? = null
        val began = System.nanoTime()
        kotlin.concurrent.thread { while (work == null) Thread.sleep(20); Thread.sleep(2500); work!!.stop() }
        trouble { c.convert(long, Formats["webm"], Choices(), d, hold = { work = it }) }.let { assertTrue("$it", it is Stopped) }
        assertTrue((System.nanoTime() - began) / 1e9 < 20)
        assertEquals(0, d.list()!!.size)
    }

    @Test fun m_wrongEnding() {
        val f = File(s.dir, "really a jpeg.png").also { s.jpg.copyTo(it, true) }
        assertEquals("jpg", c.look(f, Choices()).format.id)
        assertTrue(to(f, "webp").file.length() > 0)
    }

    @Test fun m_names() {
        assertEquals("photos", Formats.stem("photos.tar.gz"))
        assertEquals("a.b", Formats.stem("a.b.png"))
        assertEquals("tar.gz", Formats.ofName("X.TAR.GZ")!!.id)
        assertEquals("md", Formats.ofName("README.md")!!.id)
        assertNull(Formats.ofName("setup.exe"))
        val twice = Formats.all.filter { it.reads }.flatMap { f -> f.endings.map { it to f.id } }.groupBy({ it.first }, { it.second }).filter { it.value.size > 1 }
        assertTrue("Claimed twice: $twice", twice.isEmpty())
    }
}
