package app.convex.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What was found out about a file by looking inside. */
sealed interface Facts

class PictureFacts(
    val width: Int, val height: Int, val depth: Int, val alpha: Boolean, val frames: Int,
    val lossy: Boolean, val float: Boolean, val cmyk: Boolean, val glow: Boolean,
    /** The few seconds of video that phones hide at the end of a motion photo. */
    val clip: Clip? = null,
    /** A JPEG XL that a JPEG was packed into, and that it can be taken back out of. */
    val packed: Boolean = false,
) : Facts

class Clip(val at: Long, val size: Long, val facts: MediaFacts)

/** One song out of a long track: where it begins and ends, in the 75ths of a second that CDs count in. */
class Song(val number: Int, val title: String?, val artist: String?, val from: Long, val to: Long?)
class CueFacts(val sound: File, val album: String?, val artist: String?, val date: String?, val songs: List<Song>, val facts: MediaFacts) : Facts

class Track(val o: JSONObject) {
    val index = o.getInt("index")
    val codec: String = o.optString("codec_name", "unknown")
    val type: String = o.optString("codec_type")
    val tag: String = o.optString("codec_tag_string")
    val cover = o.optJSONObject("disposition")?.optInt("attached_pic") == 1
    val width = o.optInt("width")
    val height = o.optInt("height")
    val pixels: String = o.optString("pix_fmt")
    val transfer: String = o.optString("color_transfer")
    val channels = o.optInt("channels", 2)
    val rate = o.optString("sample_rate").toIntOrNull() ?: 48000
    val samples: String = o.optString("sample_fmt")
    val hdr get() = transfer == "smpte2084" || transfer == "arib-std-b67" || dolbyOnly
    private val sides get() = (o.optJSONArray("side_data_list") ?: JSONArray()).let { l -> (0 until l.length()).map(l::getJSONObject) }
    /** Which kind of Dolby Vision this is, or 0. Kind 7 comes from Blu-rays, and spreads the picture over two layers. */
    val dolby get() = sides.maxOfOrNull { it.optInt("dv_profile") } ?: 0
    val deep get() = Regex("1[0246](le|be)|p01[06]|f32|f16").containsMatchIn(pixels)
    val seeThrough get() = pixels.startsWith("yuva") || pixels.startsWith("rgba") || pixels.startsWith("argb") || pixels.startsWith("bgra") || pixels.startsWith("gbrap") || pixels.startsWith("ya")
    /** With nothing for an ordinary screen to fall back on, its colours only make sense once Dolby Vision has been applied. */
    val dolbyOnly get() = dolby == 5 || dolby == 10 && sides.any { it.has("dv_bl_signal_compatibility_id") && it.optInt("dv_bl_signal_compatibility_id") == 0 }
    val fps get() = o.optString("avg_frame_rate").split('/').mapNotNull(String::toDoubleOrNull).let { if (it.size == 2 && it[1] > 0) it[0] / it[1] else 0.0 }

    /** How many bits each sample really has, or 0 when the codec doesn't work that way. */
    val bits: Int get() = when {
        !exact -> 0
        codec.startsWith("pcm_f") -> 32
        else -> o.optString("bits_per_raw_sample").toIntOrNull()?.takeIf { it > 0 } ?: Regex("pcm_[su](\\d+)").find(codec)?.groupValues?.get(1)?.toInt() ?: when {
            samples.startsWith("s16") || samples.startsWith("u8") -> 16
            else -> 24
        }
    }
    val floats get() = codec.startsWith("pcm_f") || (exact && samples.startsWith("flt")) || samples.startsWith("dbl")
    val dsd get() = codec.startsWith("dsd")
    val exact get() = codec.startsWith("pcm_") && codec != "pcm_alaw" && codec != "pcm_mulaw" ||
        codec in setOf("flac", "alac", "ape", "wavpack", "tta", "truehd", "mlp", "tak", "shorten", "ralf", "als") || dsd
}

class MediaFacts(o: JSONObject) : Facts {
    /** The kinds of HDR guidance that travel with each frame, rather than with the file. */
    var guides: Set<String> = emptySet()
    val rpu get() = "Dolby" in guides
    val plus get() = "HDR10+" in guides
    val tracks = o.optJSONArray("streams")?.let { a -> (0 until a.length()).map { Track(a.getJSONObject(it)) } } ?: emptyList()
    val seconds = o.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: tracks.mapNotNull { it.o.optString("duration").toDoubleOrNull() }.maxOrNull() ?: 0.0
    val chapters = o.optJSONArray("chapters")?.length() ?: 0
    val container: String = o.optJSONObject("format")?.optString("format_name") ?: ""
    val video = tracks.filter { it.type == "video" && !it.cover }
    val audio = tracks.filter { it.type == "audio" }
    val subs = tracks.filter { it.type == "subtitle" }
    val cover = tracks.firstOrNull { it.type == "video" && it.cover }
    val locked = tracks.any { it.tag in setOf("drms", "drmi", "encv", "enca", "aavd") }
}

class PaperFacts(val pages: Int, val text: Boolean) : Facts
data object NoFacts : Facts

class Source(val file: File, val format: Format, val facts: Facts) {
    val kind get() = format.kind
}

/** Finds out what a file really is, whatever it's called. */
object Look {
    /** By its first few bytes. Files often have the wrong ending, or none at all. */
    fun inside(f: File): Format? {
        val b = runCatching { f.inputStream().use { it.readNBytes(64) } }.getOrNull() ?: return null
        fun has(at: Int, s: String) = b.size >= at + s.length && s.indices.all { b[at + it].toInt() and 0xff == s[it].code }
        val id = when {
            has(0, "\u00ff\u00d8\u00ff") -> "jpg"
            has(0, "\u0089PNG") -> "png"
            has(0, "GIF8") -> "gif"
            has(0, "RIFF") && has(8, "WEBP") -> "webp"
            has(0, "RIFF") && has(8, "WAVE") -> "wav"
            has(0, "RIFF") && has(8, "AVI ") -> "avi"
            has(4, "ftyp") -> when {
                has(8, "hei") || has(8, "hev") || has(8, "mif1") || has(8, "msf1") -> "heic"
                has(8, "avif") || has(8, "avis") -> "avif"
                has(8, "crx ") -> "raw"
                has(8, "M4A") || has(8, "M4B") || has(8, "M4P") -> "m4a"
                has(8, "qt  ") -> "mov"
                has(8, "3g") -> "3gp"
                else -> "mp4"
            }
            has(0, "\u00ff\u000a") || has(4, "JXL ") -> "jxl"
            has(0, "%PDF") -> "pdf"
            has(0, "{\\rtf") -> "rtf"
            has(0, "fLaC") -> "flac"
            has(0, "ID3") -> "mp3"
            has(0, "OggS") -> if (has(28, "OpusHead")) "opus" else if (has(28, "\u0080theora")) "ogv" else "ogg"
            has(0, "8BPS") -> "psd"
            has(0, "7z\u00bc\u00af") -> "7z"
            has(0, "Rar!") -> "odd-archive"
            has(0, "\u001aE\u00df\u00a3") -> "mkv"
            has(0, "wOF2") -> "woff2"
            has(0, "wOFF") -> "woff"
            has(0, "OTTO") -> "otf"
            has(0, "glTF") -> "glb"
            has(0, "II\u00bc") -> "jxr"
            has(0, "AT&TFORM") -> "djvu"
            has(8, ".FIT") -> "fit"
            has(0, "SIMPLE  =") -> "fits"
            has(0, "SQLite format 3") -> "sqlite"
            // Whatever Amazon called it. A locked one starts with the other.
            has(0, "CONT\u0002") || has(0, "CONT\u0001") || has(0, "\u00eaDRMION\u00ee") -> "kfx"
            else -> null
        }
        return id?.let(Formats::get)
    }

    /**
     * The ending is believed unless the contents plainly say otherwise. Only kinds that can be told apart for certain
     * count: a .docx is a zip inside, and a .dng looks like a .tiff, so those are left alone.
     */
    fun format(f: File): Format? {
        val named = Formats.ofName(f.name)
        val real = inside(f)
        if (real == null || named === real) return named
        named ?: return real
        val same = setOf(setOf("mkv", "webm"), setOf("mp4", "mov"), setOf("mp4", "m4a"), setOf("mov", "m4a"), setOf("mp4", "3gp"), setOf("ogg", "ogv"), setOf("ogg", "opus"),
            setOf("7z", "cb7"), setOf("odd-archive", "cbr"), setOf("heic", "avif"), setOf("ttf", "otf"), setOf("raw", "heic"), setOf("raw", "jpg"))
        // Subtitles, sound and so on can start with an ID3 tag, and old formats often hold a newer one inside.
        if (setOf(named.id, real.id) in same || named.id.startsWith("odd-") || real.id == "mp3" && named.kind == Kind.Audio) return named
        return real
    }

    fun source(w: Work, f: File): Source {
        if (!f.isFile) throw Trouble("This file isn't there any more")
        if (f.length() == 0L) throw Trouble("This file is empty")
        val format = format(f) ?: throw Trouble("Convex doesn't know this kind of file")
        return Source(f, format, when (format.kind) {
            Kind.Image -> picture(w, f, format)
            Kind.Video, Kind.Audio -> if (format.id == "cue") cue(w, f) else media(w, f)
            Kind.Document -> if (format.id == "pdf") paper(w, f) else NoFacts
            else -> NoFacts
        }).also { if (it.kind == Kind.Ebook) unlocked(w, f) }
    }

    private const val LOCKED = "The shop it came from has locked this file, so only their app can open it"

    private fun unlocked(w: Work, f: File) {
        when (w.help("locked", "in" to f.path).optString("lock")) {
            "shop" -> throw Trouble(LOCKED)
            "ticket" -> throw Trouble("This is only a ticket for downloading a book, and not the book itself")
        }
    }

    private fun paper(w: Work, f: File) = w.help("pdf-info", "in" to f.path, "password" to w.choices.password).let { PaperFacts(it.optInt("pages", 1), it.optBoolean("text")) }

    fun media(w: Work, f: File): MediaFacts {
        val said = w.run(w.tools.ffprobe, "-v", "error", "-protocol_whitelist", "file,crypto,data", "-show_format", "-show_streams", "-show_chapters", "-of", "json", f.path)
        val facts = MediaFacts(runCatching { JSONObject(said.out) }.getOrDefault(JSONObject()))
        if (facts.locked || f.extension.lowercase() in setOf("aax", "aaxc")) throw Trouble(LOCKED)
        if (facts.video.isEmpty() && facts.audio.isEmpty()) throw Failure("This file is damaged, or isn't really a ${f.extension.uppercase()}", said.err)
        facts.video.firstOrNull()?.takeIf { it.hdr || it.dolby > 0 }?.let { v ->
            val seen = w.run(w.tools.ffprobe, "-v", "error", "-protocol_whitelist", "file,crypto,data", "-select_streams", "${v.index}", "-read_intervals", "%+#2", "-show_frames", "-show_entries", "frame_side_data=side_data_type", "-of", "compact=p=0", f.path).out
            facts.guides = mapOf("Dolby" to "Dolby Vision", "HDR10+" to "HDR10+", "Limits" to "Mastering display").filterValues { it in seen }.keys
        }
        return facts
    }

    private val lossless = setOf("PNG", "TIFF", "TIFF64", "BMP", "BMP3", "BMP2", "GIF", "PSD", "PSB", "TGA", "PPM", "PGM", "PBM", "PNM", "PAM", "PFM", "EXR", "HDR", "QOI", "PCX", "SGI", "XPM", "XBM", "SUN", "FITS", "ICO", "CUR")

    fun picture(w: Work, f: File, format: Format): PictureFacts {
        if (format.id in Pictures.opened) {
            val png = Pictures.open(w, f, format)
            return picture(w, png, Formats["png"]).let { PictureFacts(it.width, it.height, it.depth, it.alpha, 1, lossy = false, float = false, cmyk = false, glow = false) }
        }
        if (format.id == "raw") return PictureFacts(0, 0, 14, alpha = false, frames = 1, lossy = false, float = false, cmyk = false, glow = false)
        val said = w.run(w.tools.identify, "-ping", "-format", "%m|%w|%h|%z|%[channels]|%[colorspace]|%n\n", Pictures.named(w.plain(f, format.ending), format))
        val rows = said.out.lines().filter { it.count { c -> c == '|' } == 6 }
        val r = rows.firstOrNull()?.split('|') ?: throw Failure("This picture is damaged, or isn't really a ${f.extension.uppercase()}", said.err)
        val channels = r[4].lowercase()
        // An icon holds the same picture at several sizes, and a Photoshop file its layers. Neither moves.
        val frames = if (format.id in setOf("ico", "psd", "xcf", "heic", "svg", "exr")) 1 else rows.size
        return PictureFacts(
            r[1].toInt(), r[2].toInt(), r[3].toIntOrNull() ?: 8, Regex("a(\\s|$|lpha)").containsMatchIn(channels), frames,
            lossy = r[0] !in lossless && format.id != "svg", float = format.id == "exr" || format.id == "hdr",
            cmyk = r[5].uppercase().startsWith("CMY"), glow = format.id in setOf("jpg", "heic", "avif") && glows(f),
            clip = if (format.id == "jpg" || format.id == "heic") clip(w, f) else null,
            packed = format.id == "jxl" && packed(f),
        )
    }

    private fun packed(f: File): Boolean = runCatching {
        java.io.RandomAccessFile(f, "r").use { r ->
            var at = 0L
            while (at + 8 <= r.length()) {
                r.seek(at)
                var n = r.readInt().toLong() and 0xffffffffL
                val kind = ByteArray(4).also(r::readFully).toString(Charsets.ISO_8859_1)
                if (kind == "jbrd") return true
                if (n == 1L) n = r.readLong()
                if (n < 8) return false
                at += n
            }
            false
        }
    }.getOrDefault(false)

    /**
     * Phones put the video after the photo, each maker in its own way. All of them leave a whole MP4 in there, so that's
     * what this looks for, and it has to really play. Some hold a second, smaller one. The first is the real thing.
     */
    private fun clip(w: Work, f: File): Clip? {
        if (f.length() !in 50_000..400_000_000) return null
        val b = f.readBytes()
        fun size(i: Int) = (0..3).fold(0L) { n, k -> n shl 8 or (b[i + k].toLong() and 0xff) }
        fun word(i: Int) = String(b, i, 4, Charsets.ISO_8859_1)
        var i = 1000
        while (i < b.size - 16) {
            if (b[i + 4] == 'f'.code.toByte() && b[i + 5] == 't'.code.toByte() && word(i + 4) == "ftyp" && size(i) in 16..256) {
                // From one box to the next, until something else begins.
                var end = i.toLong()
                val boxes = mutableSetOf<String>()
                while (end <= b.size - 8) {
                    val kind = word(end.toInt() + 4)
                    if (kind == "ftyp" && end > i || kind !in known) break
                    var n = size(end.toInt())
                    if (n == 1L && end <= b.size - 16) n = (0..7).fold(0L) { x, k -> x shl 8 or (b[end.toInt() + 8 + k].toLong() and 0xff) }
                    if (n == 0L) n = b.size - end
                    if (n < 8 || end + n > b.size) break
                    boxes += kind
                    end += n
                }
                if ("moov" in boxes && "mdat" in boxes) {
                    val out = w.fresh("mp4")
                    out.outputStream().use { it.write(b, i, (end - i).toInt()) }
                    val m = runCatching { media(w, out) }.getOrNull()
                    if (m != null && m.video.isNotEmpty() && m.seconds > 0.2) return Clip(i.toLong(), end - i, m)
                }
            }
            i++
        }
        return null
    }

    private val known = setOf("ftyp", "moov", "mdat", "free", "skip", "wide", "uuid", "meta", "moof", "mfra", "sidx", "udta")

    /** Reads the list of songs that came with a CD copied as one long track. */
    private fun cue(w: Work, f: File): CueFacts {
        val raw = f.readBytes()
        val text = (runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString() }.getOrElse { raw.toString(charset("windows-1252")) }).removePrefix("\uFEFF")
        var album: String? = null; var artist: String? = null; var date: String? = null; var file: String? = null; var files = 0
        class Now(val number: Int) { var title: String? = null; var artist: String? = null; var at: Long? = null }
        val songs = mutableListOf<Now>()
        for (line in text.lines()) {
            val l = line.trim()
            val said = Regex("\"([^\"]*)\"").find(l)?.groupValues?.get(1) ?: l.substringAfter(' ', "").trim()
            when (l.substringBefore(' ').uppercase()) {
                "FILE" -> { files++; if (file == null) file = Regex("\"([^\"]*)\"").find(l)?.groupValues?.get(1) ?: l.substringAfter(' ').substringBeforeLast(' ') }
                "TRACK" -> Regex("\\d+").find(l)?.let { songs += Now(it.value.toInt()) }
                "TITLE" -> songs.lastOrNull()?.let { it.title = said } ?: run { album = said }
                "PERFORMER" -> songs.lastOrNull()?.let { it.artist = said } ?: run { artist = said }
                "REM" -> if (l.uppercase().startsWith("REM DATE")) date = l.substring(8).trim().trim('"')
                "INDEX" -> Regex("INDEX\\s+01\\s+(\\d+):(\\d+):(\\d+)", RegexOption.IGNORE_CASE).find(l)?.destructured?.let { (m, s, x) -> songs.lastOrNull()?.at = (m.toLong() * 60 + s.toLong()) * 75 + x.toLong() }
            }
        }
        if (files > 1) throw Trouble("The songs in this album are already separate files, so there's nothing to split")
        val good = songs.filter { it.at != null }.sortedBy { it.at }
        if (good.isEmpty() || file == null) throw Trouble("There are no songs listed in this CUE file")
        val folder = f.absoluteFile.parentFile
        // The sound has often been converted since the list was written, so its ending may have changed.
        val stems = setOf(Formats.stem(file!!.substringAfterLast('\\').substringAfterLast('/')).lowercase(), Formats.stem(f.name).lowercase())
        val sound = File(folder, file!!.substringAfterLast('\\').substringAfterLast('/')).takeIf(File::isFile)
            ?: folder.listFiles()?.firstOrNull { it.isFile && it != f && Formats.stem(it.name).lowercase() in stems && Formats.ofName(it.name)?.let { x -> x.kind == Kind.Audio && x.id != "cue" } == true }
            ?: throw Trouble("The music that goes with this CUE file isn't in the same folder. It should be called $file")
        return CueFacts(sound, album, artist, date, good.mapIndexed { i, s -> Song(s.number, s.title, s.artist ?: artist, s.at!!, good.getOrNull(i + 1)?.at) }, media(w, sound))
    }

    /** Phones store the extra brightness of an HDR photo as a second picture inside the first. */
    private fun glows(f: File): Boolean {
        val marks = listOf("hdrgm:Version", "urn:iso:std:iso:ts:21496", "hdrgainmap", "aux:hdrgainmap").map { it.toByteArray(Charsets.ISO_8859_1) }
        val b = f.inputStream().use { it.readNBytes(600_000) }
        return marks.any { m -> (0..b.size - m.size).any { i -> b[i] == m[0] && m.indices.all { b[i + it] == m[it] } } }
    }
}
