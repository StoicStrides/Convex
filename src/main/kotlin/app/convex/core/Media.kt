package app.convex.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64

/** Video, sound and subtitles. Tracks are moved across untouched whenever the new file can hold them. */
object Media {
    private class Box(val video: Set<String>, val audio: Set<String>, val subs: String?, val muxer: String, vararg val more: String)

    private val pcm = setOf("pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le")
    private val boxes = mapOf(
        "mp4" to Box(setOf("h264", "hevc", "av1", "mpeg4", "vp9"), setOf("aac", "mp3", "ac3", "eac3", "alac", "opus", "flac"), "mov_text", "mp4", "-movflags", "+faststart", "-strict", "-2"),
        "mov" to Box(setOf("h264", "hevc", "prores", "mpeg4", "dnxhd", "mjpeg"), setOf("aac", "mp3", "ac3", "eac3", "alac", "pcm_s16be", "pcm_s24be") + pcm, "mov_text", "mov", "-movflags", "+faststart", "-strict", "-2"),
        "mkv" to Box(setOf("*"), setOf("*"), "srt", "matroska"),
        "webm" to Box(setOf("vp8", "vp9", "av1"), setOf("opus", "vorbis"), "webvtt", "webm"),
        "avi" to Box(setOf("mpeg4", "mjpeg", "msmpeg4v3", "msmpeg4v2"), setOf("mp3", "ac3", "mp2", "pcm_s16le"), null, "avi"),
        "wmv" to Box(setOf("wmv1", "wmv2", "wmv3", "vc1"), setOf("wmav1", "wmav2", "wmapro"), null, "asf"),
        "mpg" to Box(setOf("mpeg1video", "mpeg2video"), setOf("mp2", "ac3"), null, "vob"),
        "ts" to Box(setOf("h264", "hevc", "mpeg2video"), setOf("aac", "ac3", "eac3", "mp2", "mp3", "dts"), null, "mpegts"),
        "flv" to Box(setOf("h264", "flv1"), setOf("aac", "mp3"), null, "flv"),
        "ogv" to Box(setOf("theora"), setOf("vorbis", "opus", "flac"), null, "ogg"),
        "3gp" to Box(setOf("h264", "h263", "mpeg4"), setOf("aac", "amr_nb", "amr_wb"), null, "3gp"),
        "mxf" to Box(setOf("mpeg2video"), setOf("pcm_s16le", "pcm_s24le"), null, "mxf"),
        "prores" to Box(setOf("prores"), pcm, "mov_text", "mov"),
    )
    private val pictureSubs = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub", "dvb_teletext")

    /** Anything that could be pointed at another computer from inside a playlist is turned off. */
    private val local = listOf("-protocol_whitelist", "file,pipe,crypto,data")

    /** Eases HDR into ordinary colours. Without it, everything comes out grey and washed out. */
    private const val EASE = "zscale=t=linear:npl=203,format=gbrpf32le,zscale=p=bt709,tonemap=mobius:desat=0,zscale=t=bt709:m=bt709:r=tv,format=yuv420p,"

    @Volatile private var graphics: Boolean? = null

    /** Dolby Vision without a fallback has to be worked out by the graphics chip. This turns it into ordinary HDR, or ordinary colours. */
    private fun undolby(w: Work, hdr: Boolean): String {
        val how = if (hdr) "libplacebo=colorspace=bt2020nc:color_primaries=bt2020:color_trc=smpte2084:range=tv:format=yuv420p10le" else "libplacebo=colorspace=bt709:color_primaries=bt709:color_trc=bt709:range=tv:tonemapping=bt.2390:format=yuv420p"
        val able = graphics ?: (w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", "-f", "lavfi", "-i", "color=gray:s=64x64:d=0.1", "-vf", "libplacebo=format=yuv420p", "-frames:v", "1", "-f", "null", "-").code == 0).also { graphics = it }
        if (!able) throw Trouble("This is a kind of Dolby Vision that only a graphics chip can turn into other colours, and this PC's couldn't be used. MKV and MP4 keep it just as it is")
        return "$how,"
    }

    private fun ease(w: Work, v: Track) = if (v.dolbyOnly) undolby(w, hdr = false) else EASE

    fun plan(s: Source, to: Format, c: Choices): Plan? {
        (s.facts as? CueFacts)?.let { return songs(it, to, c) }
        val m = s.facts as? MediaFacts ?: return null
        return when {
            to.kind == Kind.Audio -> if (m.audio.isEmpty()) null else audio(s, m, to, c)
            to.kind == Kind.Subtitles && to.writes -> if (m.subs.none { it.codec !in pictureSubs }) null else subsOut(s, m, to)
            to.kind != Kind.Video || m.video.isEmpty() -> null
            to.id == "gifv" || to.id == "webpv" -> pictures(s, m, to, c)
            else -> video(s, m, to, c)
        }
    }

    // ------------------------------------------------------------ Video

    private fun video(s: Source, m: MediaFacts, to: Format, c: Choices): Plan {
        val box = boxes.getValue(to.id)
        val v = m.video.first()
        val notes = mutableListOf<String>()
        var loss = Loss.None
        fun lose(how: Loss, why: String) {
            if (how > loss) { loss = how; notes.add(0, why) } else notes += why
        }
        // On anything but "Small", a track that fits goes across as it is, bit for bit.
        val keepVideo = ("*" in box.video || v.codec in box.video) && c.quality != Quality.Small &&
            !(to.id in setOf("mp4", "mov", "webm") && v.codec == "h264" && v.pixels.contains("444") && to.id != "mov")
        val deepBox = to.id in setOf("mp4", "mkv", "mov", "webm", "ts", "prores")
        val many = to.id in setOf("mp4", "mkv", "mov", "webm", "ts", "prores", "mxf")
        val sounds = if (many) m.audio else m.audio.take(1)
        val words = mutableListOf("-map", "0:${v.index}")
        if (keepVideo) {
            words += listOf("-c:v", "copy")
            if (v.codec == "hevc" && box.muxer in setOf("mp4", "mov")) words += listOf("-tag:v", if (v.dolbyOnly && to.id != "mov") "dvh1" else "hvc1")
            else if (v.codec == "hevc" && v.tag.startsWith("dv")) words += listOf("-tag:v", "hvc1")
            if (v.hdr) notes += listOfNotNull("Dolby Vision".takeIf { v.dolby > 0 || m.rpu }, "HDR10+".takeIf { m.plus }).joinToString(" and ").ifEmpty { "HDR" } + " stays exactly as it was"
        } else {
            lose(Loss.Little, if (c.quality == Quality.Small) "The picture is squeezed to make the file smaller"
                else if (to.id == "prores") "Made to be edited many times over without wearing out"
                else "${to.name} can't hold ${pretty(v.codec)}, so the picture is made again at very high quality")
            if (v.hdr && !deepBox) lose(Loss.Some, "HDR isn't possible in ${to.name}, so colours are eased into ordinary ones")
            else if (v.deep && !deepBox) lose(Loss.Some, "10-bit colour becomes 8-bit")
            else if (v.hdr) {
                val kept = guidesKept(to.id, m)
                if (kept.isNotEmpty()) notes += kept.joinToString(" and ") { if (it == "Dolby") "Dolby Vision" else it } + (if (kept.size == 1) " comes" else " come") + " along too"
                if (m.rpu && "Dolby" !in kept) lose(Loss.Some, if (v.dolby == 7) "Dolby Vision from a Blu-ray becomes ordinary HDR. MKV at a higher quality keeps it" else "Dolby Vision becomes ordinary HDR")
                if (m.plus && "HDR10+" !in kept) lose(Loss.Some, "HDR10+ becomes ordinary HDR")
            }
            if (Regex("4[24][24]p|gbr").containsMatchIn(v.pixels) && !v.pixels.contains("420") && to.id !in setOf("prores", "mxf") && !v.seeThrough) lose(Loss.Little, "The finest colour detail is halved, since most players can't show it")
            if (v.seeThrough && (to.id !in setOf("webm", "prores", "mov") || to.id == "webm" && !vp9)) lose(Loss.Some, "See-through areas turn black")
            if (to.id in setOf("avi", "wmv", "mpg", "flv", "ogv", "3gp")) lose(Loss.Some, "${to.name} is an old format, so expect it to look a little worse")
        }
        if (m.video.size > 1) lose(Loss.Some, "Only the first of ${m.video.size} pictures")
        if (sounds.size < m.audio.size) lose(Loss.Some, "Only the first of ${m.audio.size} soundtracks")
        sounds.forEachIndexed { i, a ->
            words += listOf("-map", "0:${a.index}")
            val keep = ("*" in box.audio || a.codec in box.audio) && !(c.quality == Quality.Small && a.exact)
            if (keep) words += listOf("-c:a:$i", "copy")
            else if (a.exact && to.id in setOf("mp4", "mov") && c.quality == Quality.Best && a.bits in 1..24 && a.channels <= 8) words += listOf("-c:a:$i", "alac")
            else {
                words += soundFor(to.id, a, i, c.quality)
                if (a.exact && to.id in setOf("prores", "mov", "mxf") && a.bits in 1..24) Unit else lose(Loss.Little, "Sound is made again as ${soundName(to.id)}")
            }
        }
        val words2 = m.subs.filter { it.codec !in pictureSubs || to.id == "mkv" }
        if (box.subs != null) words2.forEachIndexed { i, t ->
            words += listOf("-map", "0:${t.index}", "-c:s:$i", if (to.id == "mkv" && t.codec !in setOf("mov_text", "webvtt", "eia_608")) "copy" else box.subs)
            if (t.codec in setOf("ass", "ssa") && to.id != "mkv") lose(Loss.Some, "Subtitles lose their fonts and colours")
        }
        val gone = m.subs.size - if (box.subs == null) 0 else words2.size
        if (gone > 0) lose(Loss.Some, if (gone == 1) "One set of subtitles won't fit in ${to.name}. MKV would keep it" else "$gone sets of subtitles won't fit in ${to.name}. MKV would keep them")
        if (to.id == "mkv") words += listOf("-map", "0:t?")
        if (loss == Loss.None) notes += "Only the wrapping changes, so it's quick and nothing is made again"
        val f = Fidelity(loss, notes.distinct())
        return Plan(to, f, { w ->
            val out = w.fresh(to.ending)
            val picture = if (keepVideo) emptyList() else pictureFor(w, s.file, to.id, m, c)
            val head = if (m.container.contains("avi") || m.container.contains("mpeg")) listOf("-fflags", "+genpts") else emptyList()
            ffmpeg(w, m.seconds, head + local + listOf("-i", s.file.path) + words + picture + listOf("-map_metadata", "0", "-map_chapters", "0", "-max_muxing_queue_size", "4096") +
                box.more + listOf("-f", box.muxer), out)
            out
        }) { w, out -> check(w, s, m, out, f, copied = keepVideo) }
    }

    private fun pretty(codec: String) = when (codec) {
        "h264" -> "H.264 video"; "hevc" -> "HEVC video"; "av1" -> "AV1 video"; "vp9", "vp8" -> "${codec.uppercase()} video"; "mpeg2video" -> "MPEG-2 video"
        "prores" -> "ProRes video"; "mpeg4", "msmpeg4v3", "msmpeg4v2" -> "DivX video"; "wmv3", "wmv2", "wmv1", "vc1" -> "Windows Media video"; "gif" -> "GIFs"; else -> "this kind of video"
    }

    private fun soundName(to: String) = when (to) { "webm" -> "Opus"; "ogv" -> "Vorbis"; "avi" -> "MP3"; "wmv" -> "WMA"; "mpg" -> "MP2"; "prores", "mxf" -> "WAV"; else -> "AAC" }

    private fun soundFor(to: String, a: Track, i: Int, q: Quality): List<String> {
        val ch = a.channels.coerceIn(1, 8)
        val each = when (q) { Quality.Best -> 160; Quality.Balanced -> 112; Quality.Small -> 64 }
        return when (to) {
            "webm" -> listOf("-c:a:$i", "libopus", "-b:a:$i", "${minOf(510, ch * each * 3 / 4)}k", "-ar:a:$i", "48000") + if (ch > 2) listOf("-mapping_family:a:$i", "1") else emptyList()
            "ogv" -> listOf("-c:a:$i", "libvorbis", "-q:a:$i", if (q == Quality.Small) "4" else "8")
            "avi" -> listOf("-c:a:$i", "libmp3lame", "-b:a:$i", if (q == Quality.Small) "160k" else "320k", "-ac:a:$i", "${minOf(2, ch)}", "-ar:a:$i", if (a.rate == 44100) "44100" else "48000")
            "wmv" -> listOf("-c:a:$i", "wmav2", "-b:a:$i", "320k", "-ac:a:$i", "${minOf(2, ch)}", "-ar:a:$i", if (a.rate == 44100) "44100" else "48000")
            "mpg" -> listOf("-c:a:$i", "mp2", "-b:a:$i", "384k", "-ac:a:$i", "2", "-ar:a:$i", "48000")
            "flv" -> listOf("-c:a:$i", "aac", "-b:a:$i", "256k", "-ac:a:$i", "${minOf(2, ch)}", "-ar:a:$i", "44100")
            "prores" -> listOf("-c:a:$i", if (a.bits > 16 || !a.exact) "pcm_s24le" else "pcm_s16le")
            "mxf" -> listOf("-c:a:$i", if (a.bits > 16) "pcm_s24le" else "pcm_s16le", "-ar:a:$i", "48000")
            else -> listOf("-c:a:$i", "aac", "-b:a:$i", "${minOf(1024, ch * each)}k", "-ar:a:$i", "${minOf(a.rate, 96000)}")
        }
    }

    /** The only way to keep see-through areas in a WebM, which FFmpeg for Snapdragon comes without. */
    private val vp9 = !(onWindows && System.getProperty("os.arch") == "aarch64")

    @Volatile private var card: Boolean? = null

    /** Whether there's an NVIDIA card here that can make videos. */
    fun hasCard(w: Work): Boolean = card ?: (w.run(w.tools.ffmpeg, "-hide_banner", "-v", "error", "-f", "lavfi", "-i", "color=black:s=640x360:d=0.2", "-c:v", "hevc_nvenc", "-f", "null", "-").code == 0).also { card = it }

    /** Which frame by frame guides can be written again with a new picture. */
    private fun guidesKept(to: String, m: MediaFacts): List<String> {
        val v = m.video.first()
        return when (to) {
            // Half of a Blu-ray's Dolby Vision is in its second layer, and the guide is wrong without it.
            "mp4", "mkv", "mov", "ts" -> listOfNotNull("Dolby".takeIf { m.rpu && v.dolby != 7 }, "HDR10+".takeIf { m.plus && v.codec == "hevc" && !v.dolbyOnly })
            "webm" -> listOfNotNull("Dolby".takeIf { m.rpu && v.dolby != 7 && !v.dolbyOnly })
            else -> emptyList()
        }
    }

    private fun pictureFor(w: Work, file: File, to: String, m: MediaFacts, c: Choices): List<String> {
        val v = m.video.first()
        val kept = guidesKept(to, m)
        val q = c.quality.ordinal
        val deep = v.deep || v.hdr
        val plainOnly = to in setOf("avi", "wmv", "mpg", "mxf", "ogv", "3gp", "flv")
        val even = (if (v.hdr && plainOnly) ease(w, v) else if (v.dolbyOnly && "Dolby" !in kept) undolby(w, hdr = true) else "") + if (v.width % 2 + v.height % 2 == 0) "null" else "pad=ceil(iw/2)*2:ceil(ih/2)*2"
        val full = Regex("444|gbr").containsMatchIn(v.pixels)
        val steady = listOf("-fps_mode", "passthrough")
        // How the colours are meant, passed on so that nothing looks washed out.
        val colours = if (v.dolbyOnly) emptyList() else listOf("color_primaries" to "-color_primaries", "color_transfer" to "-color_trc", "color_space" to "-colorspace").flatMap { (k, o) ->
            v.o.optString(k).takeIf { it.isNotEmpty() && it != "unknown" && it != "gbr" }?.let { listOf(o, it) } ?: emptyList()
        } + (v.o.optString("color_range").takeIf { it == "tv" || it == "pc" }?.let { listOf("-color_range", it) } ?: emptyList())
        // These old formats only know a few speeds.
        val speed = listOf(24000 / 1001.0 to "24000/1001", 24.0 to "24", 25.0 to "25", 30000 / 1001.0 to "30000/1001", 30.0 to "30", 50.0 to "50", 60000 / 1001.0 to "60000/1001", 60.0 to "60")
            .minBy { kotlin.math.abs(it.first - v.fps) }.second
        return when (to) {
            "webm" -> if (v.seeThrough && vp9) listOf("-c:v", "libvpx-vp9", "-crf", "${listOf(12, 22, 34)[q]}", "-b:v", "0", "-row-mt", "1", "-pix_fmt", "yuva420p", "-vf", even) + steady
            else listOf("-c:v", "libsvtav1", "-preset", "${listOf(4, 6, 6)[q]}", "-crf", "${listOf(14, 24, 36)[q]}", "-pix_fmt", "yuv420p10le", "-g", "240", "-vf", even) + (if ("Dolby" in kept) listOf("-dolbyvision", "1") else emptyList()) + steady + colours
            "prores" -> listOf("-c:v", "prores_ks", "-profile:v", if (v.seeThrough || full && q == 0) "4444" else listOf("hq", "standard", "lt")[q], "-vendor", "apl0",
                "-pix_fmt", if (v.seeThrough) "yuva444p10le" else if (full && q == 0) "yuv444p10le" else "yuv422p10le") + (if (v.dolbyOnly) listOf("-vf", even) else emptyList()) + steady + colours
            "avi" -> listOf("-c:v", "mpeg4", "-vtag", "xvid", "-q:v", "${listOf(2, 4, 8)[q]}", "-bf", "0", "-pix_fmt", "yuv420p", "-vf", even)
            "wmv" -> listOf("-c:v", "wmv2", "-q:v", "${listOf(2, 4, 8)[q]}", "-pix_fmt", "yuv420p", "-vf", even)
            "mpg" -> listOf("-c:v", "mpeg2video", "-q:v", "${listOf(2, 4, 8)[q]}", "-r", speed, "-pix_fmt", "yuv420p", "-vf", even)
            "mxf" -> listOf("-c:v", "mpeg2video", "-q:v", "${listOf(1, 2, 5)[q]}", "-qmin", "1", "-r", speed, "-pix_fmt", "yuv422p", "-vf", even)
            "ogv" -> listOf("-c:v", "libtheora", "-q:v", "${listOf(10, 8, 5)[q]}", "-pix_fmt", "yuv420p", "-vf", even)
            "3gp", "flv" -> listOf("-c:v", "libx264", "-preset", "slow", "-crf", "${listOf(15, 20, 26)[q]}", "-pix_fmt", "yuv420p", "-vf", even)
            else -> {
                val newer = deep || maxOf(v.width, v.height) > 4096 || c.quality == Quality.Small
                val pixels = if (deep) "yuv420p10le" else "yuv420p"
                // Only the processor's way of making videos can write these guides.
                if (c.graphicsCard && kept.isEmpty() && hasCard(w)) listOf("-c:v", if (newer) "hevc_nvenc" else "h264_nvenc", "-preset", "p7", "-tune", "hq", "-rc", "vbr", "-cq", "${listOf(15, 21, 28)[q]}", "-b:v", "0",
                    "-pix_fmt", if (deep) "p010le" else "yuv420p", "-vf", even) + (if (newer) listOf("-tag:v", "hvc1") else emptyList()) + steady + colours
                else if (newer) listOf("-c:v", "libx265", "-preset", if (q == 0) "slow" else "medium", "-crf", "${listOf(15, 20, 26)[q]}", "-pix_fmt", pixels, "-vf", even,
                    "-x265-params", "log-level=error" + (if (v.transfer == "smpte2084") ":hdr10-opt=1" else "") + if ("HDR10+" in kept) hdr10plus(w, file, v) else "") +
                    // Dolby Vision has to promise never to go above some speed. This one is far out of reach.
                    (if ("Dolby" in kept) listOf("-dolbyvision", "1", "-maxrate", "160M", "-bufsize", "160M") else emptyList()) +
                    (if (to != "mkv" && to != "ts") listOf("-tag:v", if (v.dolbyOnly && to != "mov") "dvh1" else "hvc1") else emptyList()) + steady + colours
                else listOf("-c:v", "libx264", "-preset", "slow", "-crf", "${listOf(14, 19, 25)[q]}", "-pix_fmt", pixels, "-vf", even) + steady + colours
            }
        }
    }

    /** Takes the HDR10+ guide out of the original, for the new picture to be made with. */
    private fun hdr10plus(w: Work, file: File, v: Track): String {
        w.doing("Reading HDR10+")
        val out = File(w.dir, "hdr10plus.json")
        w.help("hdr10plus", "in" to file.path, "track" to v.index, "out" to out.path, "ffmpeg" to w.tools.ffmpeg!!.first(), "tool" to (w.tools.hdr10plus ?: return "").first())
        return if (out.length() > 0) ":dhdr10-info=${out.name}" else ""
    }

    /** Moving pictures without sound. */
    private fun pictures(s: Source, m: MediaFacts, to: Format, c: Choices): Plan {
        val v = m.video.first()
        val gif = to.id == "gifv"
        val wide = listOf(1280, 800, 480)[c.quality.ordinal]
        val fps = listOf(25, 20, 12)[c.quality.ordinal]
        val notes = listOfNotNull(
            if (gif) "Only 256 colours at a time" else "Squeezed a little", "No sound".takeIf { m.audio.isNotEmpty() },
            "Made smaller, to $wide pixels wide".takeIf { v.width > wide }, "$fps frames a second".takeIf { v.fps > fps + 0.5 },
            "HDR colours are eased into ordinary ones".takeIf { v.hdr },
            "It's long, so the file will be huge".takeIf { m.seconds > 45 },
        )
        val f = Fidelity(Loss.Some, notes)
        return Plan(to, f, { w -> frames(w, s.file, m.seconds, to, minOf(fps.toDouble(), v.fps.takeIf { it > 0 } ?: 25.0), wide, c, emptyList(), v.takeIf { it.hdr }) }) { w, out ->
            // The video converter can make a moving WebP, but it can't open one.
            if (gif) check(w, s, m, out, f, copied = false)
            else if (w.run(w.tools.identify, "-ping", "-format", "%w\n", out.path).out.lines().count(String::isNotEmpty) < 1) throw Failure("The new picture didn't open again afterwards, so it wasn't kept", "")
            else f
        }
    }

    /** Each song of an album that was copied as one long track, cut at the exact sample. */
    private fun songs(q: CueFacts, to: Format, c: Choices): Plan? {
        if (to.kind != Kind.Audio || to.id in setOf("m4b", "m4r")) return null
        val flac = Formats["flac"]
        val a = q.facts.audio.first()
        val one = plan(Source(q.sound, if (a.exact) flac else Look.format(q.sound) ?: flac, q.facts), to, c) ?: plan(Source(q.sound, Formats["wav"], q.facts), to, c) ?: return null
        val f = Fidelity(if (a.exact && to.id in exactSound) Loss.None else maxOf(Loss.Little, one.fidelity.loss), listOf("${q.songs.size} songs, each in its own file with its name and number"))
        return Plan(to, f, { w ->
            val d = w.freshDir()
            val digits = maxOf(2, q.songs.maxOf { it.number }.toString().length)
            q.songs.forEachIndexed { i, s ->
                w.doing("Song ${i + 1} of ${q.songs.size}")
                val cut = w.fresh("flac")
                val ends = s.to?.let { ":end_sample=${it * a.rate / 75}" } ?: ""
                val tags = listOf("title" to s.title, "artist" to s.artist, "album" to q.album, "album_artist" to q.artist, "date" to q.date, "track" to "${s.number}/${q.songs.size}").filter { it.second != null }.flatMap { listOf("-metadata", "${it.first}=${it.second}") }
                ffmpeg(w, 0.0, local + listOf("-i", q.sound.path, "-map", "0:${a.index}") + (q.facts.cover?.let { listOf("-map", "0:${it.index}", "-c:v", "copy", "-disposition:v:0", "attached_pic") } ?: emptyList()) +
                    listOf("-af", "atrim=start_sample=${s.from * a.rate / 75}$ends,asetpts=PTS-STARTPTS", "-c:a", "flac", "-sample_fmt", if (a.exact && a.bits <= 16) "s16" else "s32") +
                    (if (a.exact && a.bits <= 16) emptyList() else listOf("-bits_per_raw_sample", "24")) + listOf("-map_metadata", "0", "-map_chapters", "-1") + tags + listOf("-f", "flac"), cut)
                val name = (s.number.toString().padStart(digits, '0') + (s.title?.let { " $it" } ?: "")).replace(Regex("[\\\\/:*?\"<>|]"), "_").trim(' ', '.').take(120)
                val done = if (to.id == "flac") cut else plan(Source(cut, flac, Look.media(w, cut)), to, c)!!.let { p -> p.make(w).also { p.check(w, it) } }
                done.renameTo(File(d, "$name.${to.ending}"))
                w.progress((i + 1f) / q.songs.size)
            }
            d
        }) { w, out ->
            w.doing("Checking")
            val all = out.listFiles()!!
            if (all.size != q.songs.size) throw Failure("Some songs are missing, so they weren't kept", "${all.size} of ${q.songs.size}")
            f
        }
    }

    private fun frames(w: Work, file: File, seconds: Double, to: Format, fps: Double, wide: Int, c: Choices, head: List<String>, hdr: Track? = null): File {
        val out = w.fresh(to.ending)
        val size = (if (hdr != null) ease(w, hdr) else "") + "fps=$fps,scale='min($wide,iw)':-2:flags=lanczos"
        ffmpeg(w, seconds, head + local + listOf("-i", file.path) + if (to.id == "gifv")
            listOf("-filter_complex", "[0:v:0]$size,split[a][b];[a]palettegen=stats_mode=diff[p];[b][p]paletteuse=dither=sierra2_4a:diff_mode=rectangle", "-loop", "0", "-f", "gif")
        else listOf("-map", "0:v:0", "-vf", size, "-c:v", "libwebp_anim", "-q:v", "${listOf(92, 80, 60)[c.quality.ordinal]}", "-compression_level", "5", "-loop", "0", "-f", "webp"), out)
        return out
    }

    /** A picture that moves, into a video. */
    fun moving(s: Source, to: Format, c: Choices): Plan? {
        if (to.id == "gifv" && s.format.id == "gif") return null
        val p = s.facts as PictureFacts
        val f = Fidelity(if (to.id == "gifv") Loss.Some else Loss.Little, listOfNotNull("Only 256 colours at a time".takeIf { to.id == "gifv" }, "Much smaller than the ${s.format.name}".takeIf { to.id == "mp4" && s.format.id == "gif" }))
        return Plan(to, f, { w ->
            // The video converter can't read every kind of moving picture, so those are taken apart first.
            var file = s.file
            if (s.format.id == "webp") {
                file = w.fresh("gif").also { g ->
                    val said = w.run(w.tools.magick, w.plain(s.file, "webp").path, "-coalesce", g.path)
                    if (g.length() == 0L) throw Failure("This picture couldn't be converted", said.err)
                }
            }
            val m = Look.media(w, file)
            val v = m.video.first()
            if (to.id == "gifv" || to.id == "webpv") return@Plan frames(w, file, m.seconds, to, v.fps.coerceIn(1.0, 50.0), p.width, c, emptyList())
            val box = boxes[to.id] ?: throw Trouble("That isn't possible")
            val out = w.fresh(to.ending)
            ffmpeg(w, m.seconds, local + listOf("-i", file.path, "-map", "0:v:0") + pictureFor(w, file, to.id, m, c) + box.more + listOf("-f", box.muxer), out)
            out
        }) { w, out -> if (to.id != "webpv" && Look.media(w, out).video.isEmpty()) throw Failure("The new video didn't open again afterwards, so it wasn't kept", ""); f }
    }

    // ------------------------------------------------------------ Sound

    private val exactSound = setOf("flac", "wav", "alac", "aiff", "wv", "tta", "caf", "au")
    private val sameSound = mapOf("mp3" to "mp3", "m4a" to "aac", "m4b" to "aac", "alac" to "alac", "flac" to "flac", "opus" to "opus", "ogg" to "vorbis", "ac3" to "ac3", "wma" to "wmav2", "mp2" to "mp2", "wv" to "wavpack", "tta" to "tta")

    private fun audio(s: Source, m: MediaFacts, to: Format, c: Choices): Plan? {
        val a = m.audio.first()
        val notes = mutableListOf<String>()
        var loss = Loss.None
        fun lose(how: Loss, why: String) {
            if (how > loss) { loss = how; notes.add(0, why) } else notes += why
        }
        val ring = to.id == "m4r"
        val copy = sameSound[to.id] == a.codec && (c.quality != Quality.Small || to.id in exactSound)
        val exact = to.id in exactSound
        val deep = if (a.dsd) 24 else if (a.exact) a.bits else 24
        val words = mutableListOf<String>()
        var rate = a.rate
        if (a.dsd) rate = 176400
        if (copy) words += listOf("-c:a", "copy")
        else if (exact) {
            val floats = a.floats
            val most = when (to.id) { "wav", "caf", "wv" -> 32; else -> 24 }
            when (to.id) {
                "flac" -> words += listOf("-c:a", "flac", "-compression_level", "8", "-sample_fmt", if (deep <= 16) "s16" else "s32") + if (deep > 16) listOf("-bits_per_raw_sample", "24") else emptyList()
                "alac" -> words += listOf("-c:a", "alac", "-sample_fmt", if (deep <= 16) "s16p" else "s32p")
                "wav", "caf" -> words += listOf("-c:a", if (floats && a.exact) "pcm_f32le" else if (deep <= 16) "pcm_s16le" else if (deep <= 24) "pcm_s24le" else "pcm_s32le")
                "aiff", "au" -> words += listOf("-c:a", if (deep <= 16) "pcm_s16be" else "pcm_s24be")
                // Squeezed sound is unpacked to decimals, which WavPack can hold just as they are. The first piece of an MP3 is
                // very short, and unless told otherwise the encoder would take that for the size of them all.
                "wv" -> words += listOf("-c:a", "wavpack", "-sample_fmt", if (!a.exact || floats) "fltp" else if (deep <= 16) "s16p" else "s32p", "-frame_size", "${(rate / 2).coerceIn(4096, 100_000)}")
                "tta" -> words += listOf("-c:a", "tta", "-sample_fmt", if (deep <= 16) "s16" else "s32")
            }
            if (a.dsd) lose(Loss.Little, "DSD becomes 24-bit at 176.4 kHz, which nobody can tell apart")
            else if (a.exact && (deep > most || floats && most < 32)) lose(Loss.Little, "32-bit sound becomes 24-bit")
            else if (!a.exact) notes += "Keeps all that's there, but it can't bring back what ${soundOf(a.codec)} left out. The file will be much bigger"
            if (to.id == "alac" && a.channels > 8) lose(Loss.Some, "Fewer channels")
            words += listOf("-ar", "$rate")
        } else {
            val q = c.quality.ordinal
            val ch = a.channels.coerceAtLeast(1)
            fun rates(vararg known: Int) = known.filter { it <= rate }.maxOrNull() ?: known.min()
            when (to.id) {
                "mp3" -> { rate = rates(32000, 44100, 48000); words += listOf("-c:a", "libmp3lame") + listOf(listOf("-b:a", "320k"), listOf("-q:a", "0"), listOf("-q:a", "4"))[q] + listOf("-ac", "${minOf(2, ch)}") }
                "m4a", "m4b", "m4r" -> { rate = minOf(rate, 48000); words += listOf("-c:a", "aac", "-b:a", "${minOf(ch, 8) * listOf(160, 128, 64)[q]}k") }
                "opus" -> { rate = 48000; words += listOf("-c:a", "libopus", "-b:a", "${minOf(510, minOf(ch, 8) * listOf(128, 80, 48)[q])}k") + if (ch > 2) listOf("-mapping_family", "1") else emptyList() }
                "ogg" -> { rate = minOf(rate, 96000); words += listOf("-c:a", "libvorbis", "-q:a", "${listOf(9, 7, 4)[q]}") }
                "ac3" -> { rate = rates(32000, 44100, 48000); words += listOf("-c:a", "ac3", "-b:a", if (ch > 2) "640k" else "448k", "-ac", "${minOf(6, ch)}") }
                "wma" -> { rate = rates(32000, 44100, 48000); words += listOf("-c:a", "wmav2", "-b:a", "${listOf(320, 256, 128)[q]}k", "-ac", "${minOf(2, ch)}") }
                "mp2" -> { rate = rates(32000, 44100, 48000); words += listOf("-c:a", "mp2", "-b:a", "384k", "-ac", "${minOf(2, ch)}") }
                else -> return null
            }
            words += listOf("-ar", "$rate")
            lose(Loss.Little, if (a.exact) "Leaves out only what's nearly impossible to hear" else "Made again from ${soundOf(a.codec)}, which loses a tiny bit more")
            if (ch > 2 && to.id in setOf("mp3", "wma", "mp2")) lose(Loss.Some, "Surround sound becomes stereo")
        }
        if (ring && m.seconds > 30) lose(Loss.Some, "Only the first 30 seconds")
        if (m.audio.size > 1) lose(Loss.Some, "Only the first of ${m.audio.size} soundtracks")
        val cover = m.cover ?: m.video.firstOrNull { it.codec in setOf("mjpeg", "png") && s.kind == Kind.Audio }
        val coverStays = to.id in setOf("flac", "mp3", "m4a", "alac", "m4b", "aiff", "opus", "ogg")
        if (cover != null && !coverStays) lose(maxOf(loss, Loss.Little), "${to.name} can't hold the cover")
        if (copy && loss == Loss.None) notes += "The sound goes across untouched"
        val f = Fidelity(loss, notes)
        val muxer = when (to.id) { "m4a", "alac", "m4b", "m4r" -> "ipod"; "wma" -> "asf"; "wav" -> "wav"; else -> to.id }
        return Plan(to, f, { w ->
            val out = w.fresh(to.ending)
            val inputs = mutableListOf("-i", s.file.path)
            val maps = mutableListOf("-map", "0:${a.index}")
            val tags = mutableListOf("-map_metadata", "0")
            // Ogg files keep their tags with the sound, and everything else keeps them with the file.
            if (a.o.optJSONObject("tags")?.length() ?: 0 > 1 && s.format.id in setOf("ogg", "opus")) tags += listOf("-map_metadata:g", "0:s:a:0")
            if (cover != null && coverStays) {
                if (to.id in setOf("opus", "ogg")) coverTag(w, s.file, cover)?.let { inputs += listOf("-i", it.path); tags.clear(); tags += listOf("-map_metadata", "1", "-map_metadata:s:a:0", "1:g") }
                else maps += listOf("-map", "0:${cover.index}", "-c:v", if (cover.codec in setOf("mjpeg", "png")) "copy" else "mjpeg", "-disposition:v:0", "attached_pic")
            }
            val more = when (to.id) {
                "mp3", "tta" -> listOf("-id3v2_version", "3", "-write_id3v1", "1")
                "aiff" -> listOf("-write_id3v2", "1")
                "m4a", "alac", "m4b", "m4r" -> listOf("-movflags", "+faststart")
                "wav" -> listOf("-rf64", "auto")
                else -> emptyList()
            }
            ffmpeg(w, if (ring) minOf(30.0, m.seconds) else m.seconds, local + inputs + maps + words + tags + listOf("-map_chapters", "0") + (if (ring) listOf("-t", "30") else emptyList()) + more + listOf("-f", muxer), out)
            out
        }) { w, out ->
            w.doing("Checking")
            val now = Look.media(w, out)
            val want = if (ring) minOf(30.0, m.seconds) else m.seconds
            if (now.audio.isEmpty() || want > 0 && kotlin.math.abs(now.seconds - want) > maxOf(1.0, want * 0.01)) throw Failure("The new file came out the wrong length, so it wasn't kept", "${now.seconds} instead of $want")
            if (loss == Loss.None && (copy || a.exact)) {
                val before = sound(w, s.file, a.index)
                if (before.isNotEmpty() && before == sound(w, out, now.audio.first().index)) Fidelity(Loss.None, listOf("Checked: the sound is exactly the same") + notes)
                else if (copy) f else Fidelity(Loss.Little, listOf("The sound came out very slightly different") + notes)
            } else f
        }
    }

    private fun soundOf(codec: String) = when (codec) { "mp3" -> "the MP3"; "aac" -> "the AAC"; "opus" -> "Opus"; "vorbis" -> "Vorbis"; "ac3", "eac3" -> "Dolby Digital"; else -> "the original" }

    /** Sums up every single sample, so that two files can be compared. */
    private fun sound(w: Work, f: File, track: Int): String =
        w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", *local.toTypedArray(), "-i", f.path, "-map", "0:$track", "-c:a", "pcm_s32le", "-f", "md5", "-").out.trim()

    /** Ogg files hold their cover as a very long line of text among the tags. */
    private fun coverTag(w: Work, f: File, cover: Track): File? {
        val picture = w.fresh(if (cover.codec == "png") "png" else "jpg")
        w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", "-i", f.path, "-map", "0:${cover.index}", "-c:v", if (cover.codec in setOf("mjpeg", "png")) "copy" else "mjpeg", "-frames:v", "1", "-f", "image2", "-update", "1", picture.path)
        if (picture.length() == 0L) return null
        val block = ByteArrayOutputStream()
        DataOutputStream(block).apply {
            val type = (if (picture.extension == "png") "image/png" else "image/jpeg").toByteArray()
            writeInt(3); writeInt(type.size); write(type); writeInt(0)
            writeInt(cover.width); writeInt(cover.height); writeInt(24); writeInt(0)
            val b = picture.readBytes()
            writeInt(b.size); write(b)
        }
        val tags = w.fresh("txt")
        w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", "-i", f.path, "-f", "ffmetadata", tags.path)
        val lines = tags.readLines().toMutableList()
        if (lines.isEmpty()) lines += ";FFMETADATA1"
        lines.add(1, "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(block.toByteArray()).replace("=", "\\="))
        tags.writeText(lines.joinToString("\n") + "\n")
        return tags
    }

    // ------------------------------------------------------------ Subtitles

    private fun subsOut(s: Source, m: MediaFacts, to: Format): Plan {
        val good = m.subs.filter { it.codec !in pictureSubs }
        val styled = good.first().codec in setOf("ass", "ssa") && to.id != "ass"
        val f = Fidelity(if (styled) Loss.Some else Loss.None, listOfNotNull("Fonts and colours are left out".takeIf { styled }, "All ${good.size} sets, as separate files".takeIf { good.size > 1 }))
        return Plan(to, f, { w ->
            val d = w.freshDir()
            good.forEachIndexed { i, t ->
                val tags = t.o.optJSONObject("tags")
                val name = listOfNotNull("${i + 1}", tags?.optString("language")?.ifEmpty { null }, tags?.optString("title")?.ifEmpty { null }).joinToString(" ").replace(Regex("[\\\\/:*?\"<>|]"), "")
                ffmpeg(w, m.seconds, local + listOf("-i", s.file.path, "-map", "0:${t.index}", "-f", if (to.id == "vtt") "webvtt" else to.id), File(d, "$name.${to.ending}"))
            }
            if (good.size == 1) d.listFiles()!!.first() else d
        })
    }

    fun subs(s: Source, to: Format): Plan? {
        val text = to.id == "txt"
        if (to.kind != Kind.Subtitles && !text) return null
        val f = when {
            text -> Fidelity(Loss.Some, listOf("Only the words, without the times"))
            s.format.id == "ass" && to.id != "ass" -> Fidelity(Loss.Some, listOf("Fonts, colours and places are left out"))
            to.id == "lrc" -> Fidelity(Loss.Some, listOf("Only when each line starts, not when it ends"))
            else -> Fidelity(Loss.None)
        }
        return Plan(to, f, { w ->
            // Older subtitles aren't always in Unicode, and accents would turn to rubbish.
            val from = File(w.dir, "in.${s.file.extension.lowercase()}")
            val raw = s.file.readBytes()
            val fine = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)) }.isSuccess || raw.size > 1 && (raw[0].toInt() and 0xff) >= 0xfe
            if (fine) from.writeBytes(raw) else from.writeText(raw.toString(charset("windows-1252")))
            val out = w.fresh(if (text) "srt" else to.ending)
            ffmpeg(w, 0.0, local + listOf("-i", from.path, "-f", if (text) "srt" else if (to.id == "vtt") "webvtt" else to.id), out)
            if (text) w.fresh("txt").also { w.help("subs-text", "in" to out.path, "out" to it.path) } else out
        }) { _, out -> if (out.length() < 5) throw Trouble("There are no subtitles in this file") else f }
    }

    // ------------------------------------------------------------ Running it

    private fun ffmpeg(w: Work, seconds: Double, words: List<String>, out: File) {
        w.doing("Converting")
        val said = w.run(w.tools.ffmpeg, "-hide_banner", "-v", "error", "-nostdin", "-y", "-progress", "pipe:1", "-nostats", *words.toTypedArray(), out.path) { l ->
            if (seconds > 0 && l.startsWith("out_time_us=")) l.substringAfter('=').toLongOrNull()?.let { w.progress((it / 1e6 / seconds).toFloat()) }
        }
        if (said.code != 0 || out.length() == 0L) {
            throw if ("No space left" in said.err) Trouble("There isn't enough space on the disk") else Failure("This file couldn't be converted", said.err.lines().takeLast(25).joinToString("\n"))
        }
    }

    private fun check(w: Work, s: Source, m: MediaFacts, out: File, f: Fidelity, copied: Boolean): Fidelity {
        w.doing("Checking")
        val now = Look.media(w, out)
        if (now.video.isEmpty()) throw Failure("The new video didn't open again afterwards, so it wasn't kept", "")
        if (m.seconds > 0 && kotlin.math.abs(now.seconds - m.seconds) > maxOf(1.5, m.seconds * 0.02)) throw Failure("The new video came out the wrong length, so it wasn't kept", "${now.seconds} instead of ${m.seconds}")
        // What was promised about HDR is only said once it's been seen in the new file.
        val before = if (copied) m.guides else guidesKept(s.format.id.let { out.extension.lowercase().let { e -> if (e == "mov" && now.video.first().codec == "prores") "prores" else e } }, m).toSet()
        val lost = before - now.guides
        val kept = when {
            "Dolby" in lost -> "Dolby Vision didn't come across, so it plays as ordinary HDR"
            "HDR10+" in lost -> "HDR10+ didn't come across, so it plays as ordinary HDR"
            else -> null
        }.let { why -> if (why == null) f else Fidelity(Loss.Some, listOf(why) + f.notes.filter { "come along" !in it && "comes along" !in it && "stays exactly" !in it }) }
        if (!copied) return kept
        fun sum(file: File, t: Track) = w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", *local.toTypedArray(), "-i", file.path, "-map", "0:${t.index}", "-c", "copy", "-f", "streamhash", "-hash", "md5", "-").out.substringAfter("MD5=", "").trim()
        val says = when {
            sum(s.file, m.video.first()).let { it.isNotEmpty() && it == sum(out, now.video.first()) } -> "Checked: the picture is exactly the same"
            // Some wrappers hold the very same picture in slightly different parcels. Then it's what's on the screen that counts.
            seen(w, s.file, m.video.first()).let { it.isNotEmpty() && it == seen(w, out, now.video.first()) } -> if (m.seconds <= 60) "Checked: the picture is exactly the same" else "Checked: the first minute of picture is exactly the same"
            else -> null
        }
        return if (says != null) Fidelity(kept.loss, listOf(says) + kept.notes) else kept
    }

    /** Sums up every frame of the first minute, as it looks when it's played. */
    private fun seen(w: Work, f: File, t: Track): String =
        w.run(w.tools.ffmpeg, "-v", "error", "-nostdin", *local.toTypedArray(), "-t", "60", "-i", f.path, "-map", "0:${t.index}", "-fps_mode", "passthrough", "-c:v", "rawvideo", "-f", "md5", "-").out.trim()
}
