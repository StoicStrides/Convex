package app.convex.core


/** Chooses how to make one kind of file out of another. */
object Planner {
    fun plan(s: Source, to: Format, c: Choices): Plan? = runCatching {
        if (!to.writes) return null
        // The same format again only makes sense when something changes.
        if (to.id == s.format.id && s.file.extension.lowercase() == to.ending && !(c.cutout && s.kind == Kind.Image || c.quality != Quality.Best && s.kind in setOf(Kind.Image, Kind.Video, Kind.Audio) || to.kind == Kind.Archive)) return null
        when (s.kind) {
            Kind.Image -> if (to.kind == Kind.Image || to.kind == Kind.Video || to.id == "pdf") Pictures.plan(s, to, c) else null
            Kind.Video -> Media.plan(s, to, c)
            Kind.Audio -> if (to.kind == Kind.Audio) Media.plan(s, to, c) else null
            Kind.Subtitles -> Media.subs(s, to)
            Kind.Archive -> if (to.kind == Kind.Archive) Archives.plan(to, s) else null
            Kind.Comic -> if (to.kind == Kind.Comic) Archives.plan(to, s) else Papers.plan(s, to)
            Kind.Font -> if (to.kind == Kind.Font) font(s, to) else null
            Kind.Model -> if (to.kind == Kind.Model) model(s, to) else null
            Kind.Map -> if (to.kind == Kind.Map) map(s, to) else null
            else -> Papers.plan(s, to)
        }
    }.getOrElse { if (it is Trouble) throw it else null }

    fun plans(s: Source, c: Choices): List<Plan> = Formats.all.mapNotNull { plan(s, it, c) }

    /**
     * The few that are shown first. Mostly the ones that people ask for, unless this very file has a better answer:
     * a picture that moves can be a video, and a song that's already squeezed gains nothing from FLAC.
     */
    fun best(s: Source, plans: List<Plan>): List<Plan> {
        val f = s.facts
        val wanted = when (s.kind) {
            Kind.Image -> when {
                (f as? PictureFacts)?.clip != null -> listOf("jpg", "mp4", "gifv", "png", "webp")
                (f as? PictureFacts)?.let { it.frames > 1 && s.format.id in setOf("gif", "webp", "avif") } == true -> listOf("mp4", "webpv", "gifv", "png")
                s.format.id in setOf("svg") -> listOf("png", "pdf", "ico", "webp")
                else -> listOf("jpg", "png", "webp", "pdf", "heic")
            }
            Kind.Video -> listOf("mp4", "mkv", "mp3", "mov", "gifv")
            Kind.Audio -> if ((f as? MediaFacts)?.audio?.first()?.exact == true) listOf("flac", "mp3", "m4a", "alac", "wav") else listOf("mp3", "m4a", "opus", "wav")
            Kind.Document -> if (s.format.id == "pdf" || s.format.id == "xps") listOf("epub", "docx", "jpg", "txt") else listOf("pdf", "docx", "odt", "html", "md", "epub")
            Kind.Sheet -> listOf("xlsx", "csv", "pdf", "ods", "json")
            Kind.Slides -> listOf("pdf", "pptx", "jpg", "odp")
            Kind.Ebook -> listOf("epub", "azw3", "pdf", "docx")
            Kind.Comic -> listOf("cbz", "pdf", "epub")
            Kind.Subtitles -> listOf("srt", "vtt", "ass", "txt")
            Kind.Archive -> listOf("zip", "7z", "tar.gz")
            Kind.Data -> listOf("json", "xlsx", "csv", "yaml")
            Kind.Font -> listOf("ttf", "woff2", "woff")
            Kind.Model -> listOf("stl", "3mf", "obj", "glb")
            Kind.Map -> listOf("gpx", "kml", "geojson")
        }
        return wanted.mapNotNull { id -> plans.find { it.target.id == id } }.take(4)
    }

    private fun font(s: Source, to: Format): Plan {
        val curves = to.id == "ttf" && Look.inside(s.file)?.id == "otf" || to.id == "ttf" && s.format.id == "otf"
        return Plan(to, if (curves) Fidelity(Loss.Little, listOf("The curves are redrawn in TrueType's way, within a thousandth")) else Fidelity(Loss.None), { w ->
            w.fresh(to.id).also { w.help("font", "in" to s.file.path, "out" to it.path, "to" to to.id) }
        })
    }

    private fun model(s: Source, to: Format): Plan {
        val bare = to.id in setOf("stl", "off", "ply")
        val step = s.format.id == "step"
        val f = Fidelity(if (step || bare && s.format.id !in setOf("stl", "off", "ply")) Loss.Some else Loss.None, listOfNotNull(
            "Smooth curves become small flat pieces".takeIf { step }, "The shape only, without colours or materials".takeIf { bare && s.format.id !in setOf("stl", "off", "ply") }))
        return Plan(to, f, { w ->
            // A model often has its colours in other files beside it, so it's read where it is.
            w.fresh(to.id).also { w.help("mesh", "in" to s.file.path, "out" to it.path, "from" to s.format.id, "to" to to.id) }
        }) { w, out ->
            w.doing("Checking")
            val now = w.help("mesh-count", "in" to out.path, "from" to to.id)
            if (now.optInt("faces") < 1) throw Failure("The new model was empty, so it wasn't kept", "$now")
            if (step) f else {
                val was = w.help("mesh-count", "in" to s.file.path, "from" to s.format.id)
                if (was.optInt("faces") == now.optInt("faces")) Fidelity(f.loss, listOf("Checked: all ${"%,d".format(now.optInt("faces"))} faces are there") + f.notes) else Fidelity(maxOf(f.loss, Loss.Little), f.notes)
            }
        }
    }

    private fun map(s: Source, to: Format) = Plan(to, Fidelity(Loss.Little, listOfNotNull("Places, routes and heights are kept, but not colours and icons", "Times aren't kept".takeIf { to.id in setOf("kml", "kmz") && s.format.id !in setOf("kml", "kmz") })), { w ->
        w.fresh(to.id).also { w.help("map", "in" to s.file.path, "out" to it.path, "from" to s.format.id, "to" to to.id) }
    })
}
