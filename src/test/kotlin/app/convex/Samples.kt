package app.convex

import app.convex.core.*
import org.json.JSONObject
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Makes a small real file of every kind, so that nothing has to be downloaded or kept in the project. */
class Samples(val dir: File, val c: Converter) {
    init { dir.deleteRecursively(); dir.mkdirs() }

    private fun ff(vararg words: String, out: String): File = File(dir, out).also { f ->
        c.work(f, Choices()) { w -> w.run(w.tools.ffmpeg, "-v", "error", "-y", *words, f.path).also { check(f.length() > 0) { "${f.name}: ${it.err}" } } }
    }

    fun picture(w: Int = 640, h: Int = 427, alpha: Boolean = false, text: String = "Convex") = BufferedImage(w, h, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().run {
            paint = GradientPaint(0f, 0f, Color(20, 60, 160, if (alpha) 90 else 255), w.toFloat(), h.toFloat(), Color(240, 160, 40))
            fillRect(0, 0, w, h)
            color = Color.WHITE
            font = font.deriveFont(48f)
            drawString(text, 40, h / 2)
            dispose()
        }
    }

    val png by lazy { File(dir, "photo with é & [1] 100%.png").also { ImageIO.write(picture(), "png", it) } }
    val seeThrough by lazy { File(dir, "logo.png").also { ImageIO.write(picture(300, 200, alpha = true), "png", it) } }
    val jpg by lazy { File(dir, "photo.jpg").also { ImageIO.write(picture(), "jpg", it) } }
    val deep by lazy { ff("-f", "lavfi", "-i", "gradients=s=320x240:d=1", "-frames:v", "1", "-pix_fmt", "rgb48be", "-update", "1", out = "deep.png") }
    val gif by lazy { ff("-f", "lavfi", "-i", "testsrc=s=161x121:r=10:d=1", out = "moving.gif") }
    val svg by lazy { File(dir, "drawing.svg").apply { writeText("""<svg xmlns="http://www.w3.org/2000/svg" width="100" height="60"><rect width="100" height="60" fill="#246"/><circle cx="50" cy="30" r="20" fill="#fc3"/></svg>""") } }

    val wav by lazy { ff("-f", "lavfi", "-i", "sine=440:d=3:r=44100", "-ac", "2", "-c:a", "pcm_s16le", out = "tone.wav") }
    val wav24 by lazy { ff("-f", "lavfi", "-i", "anoisesrc=d=2:r=96000:a=0.3", "-ac", "2", "-c:a", "pcm_s24le", out = "hires.wav") }
    val flac by lazy { ff("-i", wav.path, "-i", jpg.path, "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-disposition:v", "attached_pic", "-metadata", "title=Tïtle = one", "-metadata", "artist=Someone", out = "song.flac") }
    val mp3 by lazy { ff("-i", flac.path, "-map", "0", "-c:v", "copy", "-b:a", "192k", "-id3v2_version", "3", out = "song.mp3") }

    val srt by lazy { File(dir, "words.srt").apply { writeText("1\n00:00:00,500 --> 00:00:01,500\nHello <i>thére</i>\n\n2\n00:00:01,600 --> 00:00:02,500\nGoodbye\n") } }
    val mkv by lazy {
        ff("-f", "lavfi", "-i", "testsrc2=s=320x240:r=25:d=3", "-i", wav.path, "-i", srt.path, "-map", "0", "-map", "1", "-map", "2", "-map", "1",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a:0", "aac", "-c:a:1", "flac", "-c:s", "srt", "-metadata:s:s:0", "language=eng", "-metadata", "title=A film", out = "film.mkv")
    }
    val hdr by lazy {
        ff("-f", "lavfi", "-i", "testsrc2=s=320x240:r=25:d=1", "-c:v", "libx265", "-pix_fmt", "yuv420p10le", "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc",
            "-x265-params", "log-level=error:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc", out = "hdr.mkv")
    }

    val md by lazy { File(dir, "notes.md").apply { png; writeText("# Títle\n\nSome **bold** words and a [link](https://example.com).\n\n- one\n- two\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n![pic](photo.jpg)\n"); jpg } }
    val html by lazy { File(dir, "page.html").apply { jpg; writeText("<html><head><title>Page</title><style>h1{color:red}</style></head><body><h1>Heading</h1><p>Some <b>words</b> – é.</p><img src='photo.jpg' width='200'></body></html>") } }
    val txt by lazy { File(dir, "plain.txt").apply { writeText("First line * with # symbols_and_things\n1. not a list\n\n<b>not bold</b> & é\n") } }
    val docx by lazy { c.convert(md, Formats["docx"], Choices()).file }
    val pdf by lazy { c.convert(docx, Formats["pdf"], Choices()).file }
    val epub by lazy { c.convert(md, Formats["epub"], Choices()).file }
    val csv by lazy { File(dir, "table.csv").apply { writeText("name;code;amount\nZoë;007;12.50\n\"a;b\";1234567890123456789;=1+1\n") } }
    val xlsx by lazy { c.convert(csv, Formats["xlsx"], Choices()).file }
    val json by lazy { File(dir, "things.json").apply { writeText("""[{"name":"Zoë","address":{"town":"Leeds"},"tags":["x","y"],"n":1.5},{"name":"Bob","ok":true,"none":null}]""") } }
    val pptx by lazy { c.work(md, Choices()) { w -> File(dir, "slides.pptx").also { w.run(w.tools.pandoc, md.path, "--resource-path", dir.path, "-o", it.path) } } }

    val cbz by lazy {
        File(dir, "comic.cbz").also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                for (i in 1..11) { z.putNextEntry(ZipEntry("page $i.jpg")); val b = java.io.ByteArrayOutputStream(); ImageIO.write(picture(200, 300, text = "$i"), "jpg", b); z.write(b.toByteArray()); z.closeEntry() }
            }
        }
    }
    val zip by lazy {
        File(dir, "bundle.zip").also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                for ((n, t) in listOf("a.txt" to "hello", "deep/er/ü.txt" to "there", "-dash.txt" to "x")) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
            }
        }
    }
    val obj by lazy {
        File(dir, "cube.obj").apply {
            writeText("v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nv 0 0 1\nv 1 0 1\nv 1 1 1\nv 0 1 1\nf 1 3 2\nf 1 4 3\nf 5 6 7\nf 5 7 8\nf 1 2 6\nf 1 6 5\nf 2 3 7\nf 2 7 6\nf 3 4 8\nf 3 8 7\nf 4 1 5\nf 4 5 8\n")
        }
    }
    val gpx by lazy { File(dir, "walk.gpx").apply { writeText("""<?xml version="1.0"?><gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1"><wpt lat="53.8" lon="-1.5"><name>Leeds</name></wpt><trk><name>Walk</name><trkseg><trkpt lat="53.81" lon="-1.51"><ele>50.5</ele><time>2026-01-01T10:00:00Z</time></trkpt><trkpt lat="53.82" lon="-1.52"><ele>51</ele></trkpt></trkseg></trk></gpx>""") } }

    /** Any TrueType font that's lying around on this computer. */
    val ttf by lazy {
        val from = if (onWindows) File("C:\\Windows\\Fonts\\arial.ttf") else File("/usr/share/fonts").walkTopDown().first { it.name == "DejaVuSans.ttf" }
        File(dir, "font.ttf").also { from.copyTo(it, true) }
    }

    fun help(what: String, vararg d: Pair<String, Any?>): JSONObject = c.work(dir, Choices()) { it.help(what, *d) }
    fun probe(f: File) = c.work(f, Choices()) { Look.media(it, f) }
}
