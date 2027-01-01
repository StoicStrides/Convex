package app.convex.core

import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.io.File

object Pictures {
    /** What each format can hold: bits for each colour, see-through areas, its own colour profile, and photo details. */
    private class Holds(val depth: Int, val alpha: Boolean, val profile: Boolean, val exact: Boolean, val details: Boolean = profile)

    private val holds = mapOf(
        "jpg" to Holds(8, false, true, false), "png" to Holds(16, true, true, true), "webp" to Holds(8, true, true, true),
        "heic" to Holds(10, true, true, false), "avif" to Holds(10, true, true, false), "jxl" to Holds(32, true, true, true),
        "tiff" to Holds(32, true, true, true), "gif" to Holds(8, false, false, false), "bmp" to Holds(8, true, false, true),
        "ico" to Holds(8, true, false, false), "psd" to Holds(16, true, true, true), "jp2" to Holds(16, true, true, true, details = false),
        "tga" to Holds(8, true, false, true), "dds" to Holds(8, true, false, true), "exr" to Holds(16, true, false, false),
        "hdr" to Holds(16, false, false, false), "qoi" to Holds(8, true, false, true), "ppm" to Holds(16, false, false, true),
        "pcx" to Holds(8, false, false, true), "sgi" to Holds(16, true, false, true), "xpm" to Holds(8, false, false, false),
        "xbm" to Holds(1, false, false, false), "ras" to Holds(8, false, false, true),
    )

    /** Tells ImageMagick what it's looking at, for the formats that can't be recognised from the inside. */
    fun named(f: File, format: Format) = when (format.id) {
        "raw" -> "dng:${f.path}"
        "tga", "wmf", "pcx", "dcm" -> "${f.extension.lowercase().let { if (it == "emf") "emf" else format.id }}:${f.path}"
        else -> f.path
    }

    /** Kinds that the helper opens, after which they're pictures like any other. */
    val opened = setOf("jxr", "icns", "kra")

    private val realHdr = setOf("avif", "jxl")

    /** A Windows HDR screenshot, into a kind of picture that can hold all of its brightness. */
    private fun bright(w: Work, s: Source, to: Format): File? {
        val png = w.fresh("png")
        if (!w.help("flat-picture", "in" to s.file.path, "out" to png.path, "hdr" to true).optBoolean("hdr")) return null
        val out = w.fresh(to.ending)
        val q = w.choices.quality.ordinal
        if (to.id == "jxl") w.run(w.tools.cjxl, "-d", listOf("0.4", "1", "2.5")[q], "-e", "7", "-x", "color_space=RGB_D65_202_Rel_PeQ", png.path, out.path)
        else for (how in listOf(listOf("libaom-av1", "-still-picture", "1", "-cpu-used", "4", "-pix_fmt", "yuv444p10le"), listOf("libsvtav1", "-pix_fmt", "yuv420p10le"))) {
            w.run(w.tools.ffmpeg, *(listOf("-v", "error", "-nostdin", "-y", "-i", png.path, "-vf", "scale=out_color_matrix=bt2020:out_range=pc,format=" + how.last(), "-frames:v", "1", "-c:v") + how +
                listOf("-crf", "${listOf(10, 20, 32)[q]}", "-color_primaries", "bt2020", "-color_trc", "smpte2084", "-colorspace", "bt2020nc", "-color_range", "pc", "-f", "avif", out.path)).toTypedArray())
            if (out.length() > 0) break
        }
        if (out.length() == 0L) return null
        // Looking at it earlier on made an ordinary picture of it.
        w.notes.removeIf { "eased" in it }
        return out
    }

    fun open(w: Work, f: File, format: Format): File {
        val out = w.fresh("png")
        val raw = format.id == "raw"
        val found = w.help(if (raw) "raw" else "flat-picture", "in" to f.path, "out" to out.path)
        if (found.optBoolean("matched")) w.notes += "Colours matched to the camera's own version"
        if (found.optBoolean("small")) w.notes += "Only the small preview could be taken out. Export from the program that made it for full size"
        if (found.optBoolean("eased")) w.notes += "The extra HDR brightness was eased into what an ordinary picture can show"
        return out
    }

    private val srgb by lazy { ICC_Profile.getInstance(ColorSpace.CS_sRGB).data }

    fun plan(s: Source, to: Format, c: Choices): Plan? {
        if (c.cutout) return cutout(s, to, c)
        val p = s.facts as? PictureFacts ?: return null
        if (p.clip != null && to.kind == Kind.Video) return clip(s, p.clip, to, c)
        val moves = p.frames > 1 && s.format.id in setOf("gif", "webp", "avif", "png")
        if (to.kind == Kind.Video) return if (moves) Media.moving(s, to, c) else null
        if (to.id == "pdf") return pdf(s, p, c)
        if (p.packed && to.id == "jpg" && c.quality == Quality.Best) return unpacked(s, to)
        val h = holds[to.id] ?: return null
        val pages = p.frames > 1 && !moves
        val notes = mutableListOf<String>()
        var loss = Loss.None
        fun lose(how: Loss, why: String) {
            if (how > loss) { loss = how; notes.add(0, why) } else notes += why
        }
        val exact = h.exact && c.quality == Quality.Best
        // A JPEG fits inside a JPEG XL whole, and can be taken back out again unchanged.
        val whole = s.format.id == "jpg" && to.id == "jxl" && c.quality == Quality.Best
        if (!exact) lose(Loss.Little, if (h.exact && c.quality != Quality.Best) "Squeezed to make the file smaller" else if (to.id in setOf("gif", "xpm", "xbm", "ico", "exr", "hdr")) "" else "${to.name} always squeezes a little, but you won't see it")
        if (to.id == "gif" || to.id == "xpm") lose(Loss.Some, "Only 256 colours")
        if (to.id == "xbm") lose(Loss.Some, "Only black and white")
        if (to.id == "ico" && maxOf(p.width, p.height) > 256) lose(Loss.Some, "Icons are 256 pixels at most")
        if (s.format.id == "raw") lose(Loss.Some, "The photo is developed to look as the camera showed it. Keep the RAW if you might edit it later")
        if (s.format.id in setOf("svg", "wmf")) lose(Loss.Some, "The drawing becomes pixels, so it won't stay sharp at every size")
        if (moves) lose(Loss.Some, "Only the first frame, since ${to.name} can't move")
        if (p.glow && !whole) lose(Loss.Some, "The extra HDR brightness is left out. The normal photo is all there")
        if (p.clip != null) lose(Loss.Some, "It's a motion photo, and only the still is kept. Choose MP4 for its ${clipLong(p.clip)} of video")
        if (s.format.id == "jxr") if (to.id in realHdr) lose(Loss.Little, "All of its HDR brightness is kept") else lose(Loss.Some, "HDR brightness is eased into what an ordinary picture can show")
        if (s.format.id in setOf("psd", "xcf", "kra")) lose(Loss.Some, "Layers become one picture")
        if (p.alpha && !h.alpha && to.id != "gif" && to.id != "xpm") lose(Loss.Some, "See-through areas turn white")
        if (p.float && h.depth < 32 && to.id !in setOf("exr", "hdr")) lose(Loss.Some, "The huge brightness range is cut down")
        else if (p.depth > h.depth && h.depth > 1 && to.id != "gif" && to.id != "xpm") lose(if (h.depth >= 10) Loss.Little else Loss.Some, "${p.depth}-bit colour becomes ${h.depth}-bit")
        if (p.cmyk && to.id !in setOf("tiff", "psd", "jpg")) lose(Loss.Some, "Colours for printing become colours for screens")
        if (p.lossy && !h.details) lose(Loss.Little, "Details such as the date and place aren't kept")
        if (p.alpha && to.id in setOf("psd", "jp2")) lose(Loss.Little, "See-through edges can change very slightly")
        if (exact && p.lossy && loss == Loss.None && !whole) notes += "Nothing is lost, but the file will be bigger"
        if (whole) notes += "About a fifth smaller, and it can be turned back into the very same JPEG" + if (p.clip != null) ", without the video" else ""
        val fidelity = Fidelity(loss, notes.filter(String::isNotEmpty))
        return Plan(to, fidelity, { w -> make(w, s, p, to, h, exact, whole, pages).also { if (h.details && !pages && (to.id == "tiff" || to.id == "heic" || s.format.id == "raw")) details(w, s.file, it) } }) { w, out -> check(w, s, p, to, fidelity, out, whole, pages) }
    }

    /** The model takes a lot of memory, so only one picture at a time goes through it. It uses the whole processor anyway. */
    private val one = java.util.concurrent.Semaphore(1)

    /** The same picture with nothing behind it, as a PNG that can become anything else. */
    private fun cut(w: Work, s: Source): Source {
        val p = s.facts as PictureFacts
        val whole = make(w, s, p, Formats["png"], holds.getValue("png"), exact = false, whole = false, pages = false)
        w.doing("Finding the background")
        while (!one.tryAcquire(200, java.util.concurrent.TimeUnit.MILLISECONDS)) if (w.stopped) throw Stopped()
        val out = w.fresh("png")
        try {
            w.help("cutout", "in" to whole.path, "out" to out.path)
        } finally {
            one.release()
        }
        return Source(out, Formats["png"], PictureFacts(p.width, p.height, 8, alpha = true, frames = 1, lossy = false, float = false, cmyk = false, glow = false))
    }

    private fun cutout(s: Source, to: Format, c: Choices): Plan? {
        val p = s.facts as? PictureFacts ?: return null
        if (to.kind == Kind.Video) return null
        val clear = PictureFacts(p.width, p.height, 8, alpha = true, frames = 1, lossy = false, float = false, cmyk = false, glow = false)
        val after = plan(Source(s.file, Formats["png"], clear), if (to.id == "png") Formats["tiff"] else to, c.copy(cutout = false)) ?: return null
        val white = to.id == "pdf" || holds[to.id]?.alpha == false && to.id != "gif" && to.id != "xpm"
        val notes = listOfNotNull(
            if (white) "The background turns white, since ${to.name} can't be see-through. PNG and WebP can" else "The background becomes see-through",
            "Look closely at hair and fine edges afterwards", "Only the first frame".takeIf { p.frames > 1 },
        ) + after.fidelity.notes.filter { "See-through areas" !in it && "Checked" !in it }
        val f = Fidelity(maxOf(Loss.Little, if (white) Loss.Little else after.fidelity.loss), notes)
        return Plan(to, f, { w ->
            val clean = cut(w, s)
            val out = if (to.id == "png") clean.file else if (to.id == "pdf") together(w, listOf(clean), "pdf")
                else make(w, clean, clean.facts as PictureFacts, to, holds.getValue(to.id), holds.getValue(to.id).exact && c.quality == Quality.Best, whole = false, pages = false)
            if (to.id != "pdf" && holds.getValue(to.id).details) details(w, s.file, out)
            out
        }) { w, out -> if (to.id == "pdf") Papers.opens(w, out, "pdf") else if (w.run(w.tools.identify, "-ping", "-format", "%w\n", out.path).out.isBlank()) throw Failure("The new picture didn't open again afterwards, so it wasn't kept", ""); f }
    }

    private fun clipLong(c: Clip) = "%.1f seconds".format(c.facts.seconds)

    /** The video out of a motion photo. */
    private fun clip(s: Source, clip: Clip, to: Format, c: Choices): Plan? {
        val mp4 = Formats["mp4"]
        val seen = Media.plan(Source(s.file, mp4, clip.facts), to, c) ?: return null
        val f = Fidelity(seen.fidelity.loss, listOf("The ${clipLong(clip)} of video from inside the photo") + seen.fidelity.notes)
        var real: Plan? = null
        return Plan(to, f, { w ->
            val out = w.fresh("mp4")
            java.io.RandomAccessFile(s.file, "r").use { r ->
                r.seek(clip.at)
                out.outputStream().use { o -> val b = ByteArray(1 shl 16); var left = clip.size; while (left > 0) { val n = r.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) break; o.write(b, 0, n); left -= n } }
            }
            Media.plan(Source(out, mp4, Look.media(w, out)), to, c)!!.also { real = it }.make(w)
        }) { w, out -> real!!.check(w, out) }
    }

    /** The JPEG that was packed into this JPEG XL, byte for byte. */
    private fun unpacked(s: Source, to: Format): Plan {
        val f = Fidelity(Loss.None, listOf("Takes out the very JPEG that was packed into it"))
        return Plan(to, f, { w ->
            val out = w.fresh("jpg")
            val said = w.run(w.tools.djxl, w.plain(s.file, "jxl").path, out.path)
            if (out.length() == 0L) throw Failure("This picture couldn't be converted", said.err)
            out
        }) { w, out -> if (w.run(w.tools.identify, "-ping", "-format", "%w\n", out.path).out.isBlank()) throw Failure("The new picture didn't open again afterwards, so it wasn't kept", "") else f }
    }

    /** A photo without the video at its end, which JPEG XL has no room for. */
    private fun still(w: Work, f: File, p: PictureFacts): File = if (p.clip == null) f else w.fresh("jpg").also { o ->
        f.inputStream().use { i -> o.writeBytes(i.readNBytes(p.clip.at.toInt())) }
    }

    private fun make(w: Work, s: Source, p: PictureFacts, to: Format, h: Holds, exact: Boolean, whole: Boolean, pages: Boolean): File {
        if (s.format.id == "jxr" && to.id in realHdr && !pages) bright(w, s, to)?.let { return it }
        if (s.format.id == "raw" || s.format.id in opened) {
            w.doing(if (s.format.id == "raw") "Developing" else "Converting")
            val png = open(w, s.file, s.format)
            return make(w, Source(png, Formats["png"], NoFacts), p, to, h, exact, whole = false, pages = false)
        }
        val from = w.plain(s.file, s.format.ending.let { if (s.format.id == "wmf") s.file.extension.lowercase() else it })
        val out = w.fresh(to.ending)
        if (whole && w.tools.cjxl != null) {
            val said = w.run(w.tools.cjxl, "--lossless_jpeg=1", "-e", "7", still(w, from, p).path, out.path)
            if (said.code == 0 && out.length() > 0) return out
            out.delete()
        }
        if (s.format.id == "wmf" && !onWindows) return drawn(w, from, to, s, p, h, exact)
        if (to.id == "heic") {
            // This comes in two steps, as only the helper can write HEIC.
            val png = make(w, s, p, Formats["png"], Holds(if (p.depth > 8) 16 else 8, true, true, true), exact = p.depth > 8, whole = false, pages = false)
            w.help("heic", "in" to png.path, "out" to out.path, "quality" to when (w.choices.quality) { Quality.Best -> 95; Quality.Balanced -> 80; Quality.Small -> 55 })
            return out
        }
        val words = mutableListOf<String>()
        if (s.format.id == "svg") {
            // Big enough to be useful, whatever size the drawing says it is.
            val longest = maxOf(p.width, p.height, 1)
            words += listOf("-background", "none", "-density", (96.0 * maxOf(1.0, 2048.0 / longest)).coerceAtMost(2400.0).toInt().toString())
        }
        words += named(from, s.format) + if (pages) "" else "[0]"
        words += "-quiet"
        if (s.format.id != "tiff" || !pages) words += "-auto-orient"
        if (!h.profile || p.cmyk && to.id !in setOf("tiff", "psd", "jpg")) {
            // The profile says what the colours mean. Where it can't come along, the colours are changed to match instead.
            val profile = File(w.dir, "srgb.icc").apply { if (!exists()) writeBytes(srgb) }
            if (p.lossy || p.cmyk || s.format.id in setOf("tiff", "psd", "png")) words += listOf("-profile", profile.path, "+profile", "icc")
        }
        if (p.alpha && !h.alpha && to.id !in setOf("gif", "xpm")) words += listOf("-background", "white", "-alpha", "remove", "-alpha", "off")
        words += settings(to, p, w.choices.quality, exact)
        val target = if (pages) File(w.freshDir(), "%0${p.frames.toString().length}d.${to.ending}") else out
        words += (if (to.id in setOf("ras", "tga", "sgi")) "${if (to.id == "ras") "sun" else to.id}:" else "") + target.path
        if (pages) words.addAll(words.size - 1, listOf("+adjoin", "-scene", "1"))
        val said = w.run(w.tools.magick, *words.toTypedArray())
        val made = if (pages) target.parentFile.listFiles()!!.isNotEmpty() else out.length() > 0
        if (!made) throw Failure("This picture couldn't be converted", said.err)
        return if (pages) target.parentFile else out
    }

    /** The date, place and camera, for the cases where they don't come across by themselves. */
    private fun details(w: Work, from: File, to: File) {
        w.run(w.tools.exif ?: return, "-q", "-q", "-m", "-overwrite_original", "-TagsFromFile", w.plain(from, from.extension.ifEmpty { "dat" }).path, "-EXIF:all", "-GPS:all", "-IPTC:all", "-XMP-dc:all", "-XMP-xmp:all",
            "-XMP-photoshop:all", "--ThumbnailImage", "--PreviewImage", "--IFD0:ImageWidth", "--IFD0:ImageHeight", "--Compression", "--ColorSpace", "-IFD0:Orientation#=1", to.path)
    }

    private fun settings(to: Format, p: PictureFacts, q: Quality, exact: Boolean): List<String> = when (to.id) {
        "jpg" -> when (q) {
            Quality.Best -> listOf("-quality", "96", "-sampling-factor", "4:4:4")
            Quality.Balanced -> listOf("-quality", "88", "-interlace", "JPEG")
            Quality.Small -> listOf("-quality", "74", "-sampling-factor", "4:2:0", "-interlace", "JPEG")
        }
        "png" -> listOf("-define", "png:compression-level=9", "-define", "png:exclude-chunk=date,tIME") + if (exact) emptyList() else if (q == Quality.Small) listOf("-colors", "256") else listOf("-depth", "8")
        "webp" -> if (exact) listOf("-define", "webp:lossless=true", "-define", "webp:exact=true", "-define", "webp:method=5", "-quality", "80")
        else listOf("-quality", if (q == Quality.Small) "72" else "88", "-define", "webp:method=6", "-define", "webp:sharp-yuv=true")
        "avif" -> listOf("-quality", when (q) { Quality.Best -> "95"; Quality.Balanced -> "82"; Quality.Small -> "58" }) + if (p.depth > 8) listOf("-depth", "10") else listOf("-depth", "8")
        "jxl" -> listOf("-quality", if (exact) "100" else if (q == Quality.Balanced) "90" else "72")
        "tiff" -> listOf("-compress", if (exact || p.depth > 8) "zip" else "jpeg") + if (exact) emptyList() else listOf("-quality", if (q == Quality.Small) "75" else "90")
        "gif" -> listOf("-dither", "FloydSteinberg", "-colors", "256")
        "ico" -> listOf("-background", "none", "-resize", "256x256>", "-gravity", "center", "-extent", maxOf(p.width, p.height).coerceIn(16, 256).let { "${it}x$it" },
            "-define", "icon:auto-resize=" + listOf(256, 128, 64, 48, 32, 24, 16).filter { it <= maxOf(p.width, p.height).coerceAtLeast(16) }.joinToString(","))
        "jp2" -> if (exact) listOf("-quality", "0", "-define", "jp2:rate=1.0") else listOf("-quality", if (q == Quality.Small) "38" else "46")
        "dds" -> listOf("-define", "dds:compression=none", "-define", "dds:mipmaps=0")
        "exr" -> listOf("-compress", "zip")
        "bmp" -> if (p.alpha) emptyList() else listOf("-define", "bmp:format=bmp3")
        "tga", "ras", "pcx" -> listOf("-depth", "8")
        "xbm" -> listOf("-monochrome")
        "xpm" -> listOf("-colors", "256")
        else -> emptyList()
    }

    /** Old Office drawings, which only Windows itself or an office program can draw. */
    private fun drawn(w: Work, from: File, to: Format, s: Source, p: PictureFacts, h: Holds, exact: Boolean): File {
        val png = Office.convert(w, from, "png")
        if (to.id == "png") return png
        return make(w, Source(png, Formats["png"], NoFacts), p, to, h, exact, whole = false, pages = false)
    }

    /** Opens the result again, and where it's meant to be exact, compares every pixel with the original. */
    private fun check(w: Work, s: Source, p: PictureFacts, to: Format, f: Fidelity, out: File, whole: Boolean, pages: Boolean): Fidelity {
        if (pages) return f
        w.doing("Checking")
        if (whole && w.tools.djxl != null) {
            val back = w.fresh("jpg")
            w.run(w.tools.djxl, out.path, back.path)
            if (back.isFile && java.nio.file.Files.mismatch(back.toPath(), still(w, s.file, p).toPath()) == -1L)
                return if (p.clip == null) Fidelity(Loss.None, listOf("Checked: turns back into the very same JPEG")) else Fidelity(f.loss, listOf("Checked: turns back into the very same JPEG, without the video") + f.notes.take(1))
            return Fidelity(if (p.glow || p.clip != null) Loss.Some else Loss.Little, listOfNotNull("The picture was packed again, so it can't be turned back into the same JPEG", "The extra HDR brightness is left out".takeIf { p.glow }) +
                if (p.clip != null) f.notes.take(1) else emptyList())
        }
        val opened = w.run(w.tools.identify, "-ping", "-format", "%w|%h\n", (if (to.id in setOf("tga")) "${to.id}:" else "") + out.path)
        val size = opened.out.lines().firstOrNull()?.split('|')?.mapNotNull(String::toIntOrNull)
        if (size?.size != 2) throw Failure("The new picture didn't open again afterwards, so it wasn't kept", opened.err)
        // A photo taken sideways is stored on its side. It's fine for width and height to have swapped.
        if (p.width > 0 && to.id != "ico" && s.format.id !in setOf("svg", "wmf") && size.sorted() != listOf(p.width, p.height).sorted())
            throw Failure("The new picture came out the wrong size, so it wasn't kept", "$size instead of ${p.width}, ${p.height}")
        if (f.loss != Loss.None) return f
        val same = w.run(w.tools.magick, w.plain(s.file, s.format.ending).let { named(it, s.format) } + "[0]", "-auto-orient",
            (if (to.id in setOf("tga")) "${to.id}:" else "") + out.path + "[0]", "-metric", "AE", "-compare", "-format", "%[distortion]", "info:")
        val different = same.out.trim().toDoubleOrNull()
        return if (different == 0.0) Fidelity(Loss.None, listOf("Checked: every pixel is the same") + f.notes)
        else Fidelity(Loss.Little, listOf("Not quite every pixel came out the same") + f.notes)
    }

    // ------------------------------------------------------------ Into a PDF

    private fun pdf(s: Source, p: PictureFacts, c: Choices): Plan {
        val asIs = s.format.id in setOf("jpg", "png")
        val vector = s.format.id == "svg"
        val f = when {
            s.format.id == "jpg" && c.quality == Quality.Best && !p.glow -> Fidelity(Loss.None, listOf("The JPEG goes in exactly as it is"))
            vector -> Fidelity(Loss.Little, listOf("Stays sharp at any size"))
            asIs && p.depth <= 8 && c.quality == Quality.Best -> Fidelity(Loss.None)
            else -> Fidelity(Loss.Little, listOfNotNull("HDR brightness is left out".takeIf { p.glow }))
        }
        return Plan(Formats["pdf"], f, { w -> together(w, listOf(s), "pdf") }, { w, out -> Papers.opens(w, out, "pdf"); f })
    }

    /** Lots of pictures into one PDF or comic, in order. */
    fun together(w: Work, all: List<Source>, to: String): File {
        val ready = all.mapIndexed { i, s ->
            if (w.stopped) throw Stopped()
            w.progress(i * 0.8f / all.size)
            if (w.choices.cutout && s.facts is PictureFacts && s.file.parentFile != w.dir) {
                val clean = cut(w, s)
                return@mapIndexed if (to == "cbz") clean.file else make(w, clean, clean.facts as PictureFacts, Formats["png"], Holds(8, false, true, true), exact = true, whole = false, pages = false)
            }
            val p = s.facts as PictureFacts
            val c = w.choices.quality
            val turned = s.format.id == "jpg" && w.run(w.tools.identify, "-format", "%[orientation]", w.plain(s.file, "jpg").path).out.trim() !in setOf("", "Undefined", "TopLeft")
            when {
                s.format.id == "jpg" && c == Quality.Best && !turned && !p.cmyk -> w.plain(s.file, "jpg")
                s.format.id == "png" && c == Quality.Best && p.depth <= 8 && p.frames == 1 -> w.plain(s.file, "png")
                s.format.id == "webp" && to == "cbz" && c == Quality.Best && p.frames == 1 -> w.plain(s.file, "webp")
                else -> {
                    val format = Formats[if (p.lossy || c != Quality.Best) "jpg" else "png"]
                    make(w, s, p, format, holds.getValue(format.id), c == Quality.Best && format.id == "png", whole = false, pages = p.frames > 1 && s.format.id == "tiff")
                }
            }
        }.flatMap { if (it.isDirectory) it.listFiles()!!.sortedBy(File::getName) else listOf(it) }
        val out = w.fresh(to)
        if (to == "cbz") Archives.comic(w, ready, out) else w.help("pictures-pdf", "in" to ready.map { it.path }, "out" to out.path)
        return out
    }
}
