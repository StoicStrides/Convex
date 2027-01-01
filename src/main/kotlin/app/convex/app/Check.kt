package app.convex.app

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.convex.core.*
import app.convex.ui.Actions
import app.convex.ui.Screen
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * Run by the build on the finished, installed program, to be sure that nothing was left out of it. Every converter that
 * it carries gets to do some real work. Returns 0 when all is well, and writes down how it went either way.
 */
object Check {
    fun run(dir: File): Int {
        val told = StringBuilder()
        var wrong = 0
        dir.mkdirs()
        val home = File(dir, "home")
        val c = Converter(Tools.find(), home)
        val files = File(dir, "files").apply { deleteRecursively(); mkdirs() }
        fun step(name: String, what: () -> Any?) {
            val began = System.nanoTime()
            val e = runCatching { what() }
            if (e.isFailure) wrong++
            told.append(if (e.isSuccess) "ok    " else "WRONG ").append(name).append("  ").append((System.nanoTime() - began) / 1_000_000).append(" ms  ")
                .append(e.fold({ (it as? Made)?.let { m -> "${m.fidelity.loss} ${m.fidelity.notes}" } ?: "" }, { x -> "$x ${(x as? Failure)?.detail?.take(1500) ?: x.stackTrace.take(6)}" })).append('\n')
        }
        fun to(f: File, id: String): Made = c.convert(f, Formats[id], Choices())
        val png = File(files, "Zoë’s photo & more.png")
        step("make a picture") {
            val i = BufferedImage(320, 200, BufferedImage.TYPE_INT_RGB)
            i.createGraphics().run { color = Color(40, 90, 160); fillRect(0, 0, 200, 200); color = Color.WHITE; drawString("Convex", 20, 90); dispose() }
            check(ImageIO.write(i, "png", png))
        }
        for (id in listOf("jpg", "webp", "heic", "avif", "jxl", "tiff", "psd", "ico", "pdf")) step("png > $id") { to(png, id) }
        step("jpg > jxl") { to(File(files, "${png.nameWithoutExtension}.jpg"), "jxl").also { m -> check(m.fidelity.notes.any { "very same JPEG" in it }) { m.fidelity.notes } } }
        step("heic > png") { to(File(files, "${png.nameWithoutExtension}.heic"), "png") }
        val md = File(files, "notes.md").apply { writeText("# Heading\n\nSome **words** and é.\n\n| a | b |\n|---|---|\n| 1 | 2 |\n") }
        step("md > docx") { to(md, "docx") }
        val docx = File(files, "notes.docx")
        for (id in listOf("pdf", "odt", "epub", "html", "azw3")) step("docx > $id") { to(docx, id) }
        val pdf = File(files, "notes.pdf")
        for (id in listOf("docx", "txt", "jpg")) step("pdf > $id") { to(pdf, id) }
        step("pdf > epub") { to(pdf, "epub") }
        step("scan > txt") {
            val scan = File(files, "scan.pdf")
            c.work(pdf, Choices()) { w ->
                w.help("pdf-pages", "in" to pdf.path, "out" to File(w.dir, "p").path, "dpi" to 200)
                w.help("pictures-pdf", "in" to listOf(File(w.dir, "p").listFiles()!!.first().path), "out" to scan.path)
            }
            check("words" in to(scan, "txt").file.readText())
        }
        step("read RAWs, statistics and activities") {
            c.work(files, Choices()) { w -> w.run(listOf(w.tools.python!!.first()), "-c", "import rawpy, pyreadstat, fitdecode, imagecodecs, olefile, sqlite3; print('ready')").let { check("ready" in it.out) { it.err } } }
        }
        // Neither of these can be tried without a file that only they understand, but they can say that they're there.
        step("read DjVu") { c.work(files, Choices()) { w -> w.run(w.tools.ddjvu, "-help").let { check("DjVu" in it.out + it.err) { "${it.code}" } } } }
        step("read HDR10+") { c.work(files, Choices()) { w -> w.run(w.tools.hdr10plus, "--version").let { check("hdr10plus" in it.out) { "${it.code} ${it.err}" } } } }
        step("take a background away") {
            val ball = File(files, "ball.png")
            val i = BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB)
            i.createGraphics().run {
                paint = java.awt.GradientPaint(0f, 0f, Color(150, 190, 220), 0f, 600f, Color(110, 150, 90)); fillRect(0, 0, 800, 600)
                paint = java.awt.RadialGradientPaint(360f, 240f, 220f, floatArrayOf(0f, 1f), arrayOf(Color(255, 120, 90), Color(120, 10, 10))); fillOval(250, 150, 300, 300)
                dispose()
            }
            ImageIO.write(i, "png", ball)
            c.convert(ball, Formats["webp"], Choices(cutout = true)).also {
                val back = ImageIO.read(c.convert(it.file, Formats["png"], Choices()).file)
                check(back.getRGB(400, 300) ushr 24 > 200 && back.getRGB(20, 20) ushr 24 < 40) { "wrong part taken away" }
            }
        }
        step("epub > pdf") { to(File(files, "notes.epub"), "pdf") }
        val csv = File(files, "table.csv").apply { writeText("a,b\n007,x\n") }
        step("csv > xlsx") { to(csv, "xlsx") }
        step("xlsx > ods") { to(File(files, "table.xlsx"), "ods") }
        step("csv > json") { check("007" in to(csv, "json").file.readText()) }
        val wav = File(files, "tone.wav")
        val mkv = File(files, "film.mkv")
        step("make sound and video") {
            c.work(wav, Choices()) { w ->
                w.run(w.tools.ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "sine=440:d=1", "-c:a", "pcm_s16le", wav.path)
                w.run(w.tools.ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x240:r=25:d=1", "-i", wav.path, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", mkv.path)
            }
            check(wav.isFile && mkv.isFile)
        }
        for (id in listOf("flac", "mp3", "alac", "opus")) step("wav > $id") { to(wav, id) }
        for (id in listOf("mp4", "webm", "prores", "gifv", "mp3")) step("mkv > $id") { to(mkv, id) }
        step("zip > 7z") {
            val zip = File(files, "bundle.zip")
            java.util.zip.ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("a/ü.txt")); z.write("hello".toByteArray()); z.closeEntry() }
            to(zip, "7z")
        }
        if (onWindows) step("ttf > woff2") { to(File("C:\\Windows\\Fonts\\arial.ttf").copyTo(File(files, "arial.ttf")), "woff2") }
        // On the same thread as in real life: drawing from another one can lock up.
        step("draw the window") {
            var failed: Throwable? = null
            SwingUtilities.invokeAndWait {
                runCatching {
                    val scene = ImageComposeScene(1000, 700, Density(1f)) { Screen(Desk(home, c, { it() }), Actions(), false, "check", true) }
                    try { for (t in 0..5) scene.render(t * 100_000_000L).close() } finally { scene.close() }
                }.onFailure { failed = it }
            }
            failed?.let { throw it }
        }
        told.append(if (wrong == 0) "All well\n" else "$wrong went wrong\n")
        File(dir, "check.txt").writeText(told.toString())
        return if (wrong == 0) 0 else 1
    }
}
