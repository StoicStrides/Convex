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

    /** A few small ones can't be made without the programs that they come from, so they're kept with the tests. */
    fun kept(name: String) = File(dir, name).also { f -> Samples::class.java.getResourceAsStream("/$name")!!.use { i -> f.outputStream().use(i::copyTo) } }

    private val clip by lazy { ff("-i", hdr.path, "-i", wav.path, "-map", "0:v", "-map", "1:a", "-shortest", "-c:v", "copy", "-tag:v", "hvc1", "-c:a", "aac", out = "clip.mp4") }
    /** A photo with its video after it, and a smaller one after that, as some phones do. */
    val motion by lazy { File(dir, "motion.jpg").also { it.writeBytes(jpg.readBytes() + clip.readBytes() + clip.readBytes()) } }

    val kra by lazy { File(dir, "drawing.kra").also { f -> ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("mimetype")); z.write("application/x-krita".toByteArray()); z.putNextEntry(ZipEntry("mergedimage.png")); z.write(png.readBytes()) } } }
    val eml by lazy {
        val b = java.util.Base64.getMimeEncoder()
        File(dir, "lecture.eml").apply {
            writeText("From: Zoe <z@example.com>\r\nTo: me@example.com\r\nSubject: =?utf-8?Q?N=C3=B6tes?=\r\nDate: Thu, 31 Dec 2026 10:00:00 +0000\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=XX\r\n\r\n" +
                "--XX\r\nContent-Type: text/html; charset=utf-8\r\n\r\n<html><body><p>Some h\u00e9llo words</p><img src=\"cid:one\"><img src=\"https://example.com/seen.gif\"></body></html>\r\n" +
                "--XX\r\nContent-Type: image/jpeg\r\nContent-ID: <one>\r\nContent-Transfer-Encoding: base64\r\n\r\n${b.encodeToString(jpg.readBytes())}\r\n" +
                "--XX\r\nContent-Type: text/plain; name=\"a.txt\"\r\nContent-Disposition: attachment; filename=\"slides.txt\"\r\nContent-Transfer-Encoding: base64\r\n\r\n${b.encodeToString("attached".toByteArray())}\r\n--XX--\r\n")
        }
    }
    val mht by lazy { File(dir, "saved.mht").apply { writeText(eml.readText().replace("Content-ID: <one>", "Content-Location: https://example.com/p.jpg").replace("cid:one", "https://example.com/p.jpg").replace("multipart/mixed", "multipart/related").substringBefore("--XX\r\nContent-Type: text/plain") + "--XX--\r\n") } }
    val odg by lazy { c.work(svg, Choices()) { w -> Office.convert(w, svg, "odg").copyTo(File(dir, "flyer.odg"), true) } }
    val bib by lazy { File(dir, "refs.bib").apply { writeText("@article{a, author={Smith, Jane and Jones, Bob}, title={On Foxes}, journal={Animals}, year={2020}, volume={3}, pages={1--9}}\n@book{b, author={Zhang, Wei}, title={Dogs}, publisher={Press}, year={2019}}\n") } }
    val ris by lazy { File(dir, "refs.ris").apply { writeText("TY  - JOUR\nAU  - Smith, Jane\nTI  - On Foxes\nJO  - Animals\nPY  - 2020\nVL  - 3\nSP  - 1\nEP  - 9\nER  - \n") } }
    val db by lazy {
        File(dir, "app.db").also { f -> c.work(dir, Choices()) { w -> w.run(listOf(w.tools.python!!.first()), File(w.dir, "make.py").apply { writeText("import sqlite3,sys\nc=sqlite3.connect(sys.argv[1])\nc.execute('create table people(name text,n integer)')\nc.execute('insert into people values(?,?)',('Zo\\u00eb',3))\nc.execute('create table \"odd name\"(x real)')\nc.execute('insert into \"odd name\" values(1.5)')\nc.commit()\n") }.path, f.path).let { check(f.length() > 0) { it.err } } } }
    }
    val tcx by lazy { File(dir, "ride.tcx").apply { writeText("""<?xml version="1.0"?><TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Biking"><Id>2026-12-31T10:00:00Z</Id><Lap StartTime="2026-12-31T10:00:00Z"><Track>${(0..3).joinToString("") { "<Trackpoint><Time>2026-12-31T10:00:0${it}Z</Time><Position><LatitudeDegrees>53.8$it</LatitudeDegrees><LongitudeDegrees>-1.5</LongitudeDegrees></Position><AltitudeMeters>4$it</AltitudeMeters></Trackpoint>" }}</Track></Lap></Activity></Activities></TrainingCenterDatabase>""") } }
    /** One long track and the list of its songs, which begin at 0 and 1.2 seconds. */
    val cue by lazy { ff("-i", wav.path, "-c:a", "flac", out = "Album.flac"); File(dir, "Album.cue").apply { writeText("REM DATE 1999\nPERFORMER \"Band\"\nTITLE \"Album\"\nFILE \"Album.wav\" WAVE\n  TRACK 01 AUDIO\n    TITLE \"First: one\"\n    INDEX 01 00:00:00\n  TRACK 02 AUDIO\n    TITLE \"Second\"\n    PERFORMER \"Guest\"\n    INDEX 00 00:01:00\n    INDEX 01 00:01:15\n") } }

    fun help(what: String, vararg d: Pair<String, Any?>): JSONObject = c.work(dir, Choices()) { it.help(what, *d) }
    fun probe(f: File) = c.work(f, Choices()) { Look.media(it, f) }
}
