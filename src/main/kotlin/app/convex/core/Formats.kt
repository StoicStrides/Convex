package app.convex.core

enum class Kind(val title: String, val one: String) {
    Image("Pictures", "picture"), Video("Videos", "video"), Audio("Audio", "audio file"), Document("Documents", "document"),
    Sheet("Spreadsheets", "spreadsheet"), Slides("Slides", "slide deck"), Ebook("Ebooks", "ebook"), Comic("Comics", "comic"),
    Subtitles("Subtitles", "subtitle file"), Archive("Archives", "archive"), Data("Data", "data file"),
    Font("Fonts", "font"), Model("3D models", "3D model"), Map("Maps and routes", "map file"),
}

/**
 * One kind of file. [id] is also the ending that Convex gives to files it makes, unless [ending] says otherwise.
 * [says] is what's shown under its name, for someone who has never heard of it.
 */
class Format(
    val id: String, val name: String, val kind: Kind, val says: String, endings: String = "",
    val writes: Boolean = true, val reads: Boolean = true, ending: String? = null,
) {
    val ending = ending ?: id
    val endings: List<String> = (listOf(this.ending) + endings.split(' ').filter(String::isNotEmpty)).distinct()
    override fun toString() = id
}

object Formats {
    private fun f(id: String, name: String, kind: Kind, says: String, endings: String = "", w: Boolean = true, r: Boolean = true, ending: String? = null) =
        Format(id, name, kind, says, endings, w, r, ending)

    /** In the order that they're offered: what most people want comes first. */
    val all: List<Format> = listOf(
        // Pictures
        f("jpg", "JPEG", Kind.Image, "Opens everywhere", "jpeg jpe jfif jif"),
        f("png", "PNG", Kind.Image, "Exact, with see-through areas"),
        f("webp", "WebP", Kind.Image, "Small, made for websites"),
        f("heic", "HEIC", Kind.Image, "What newer phones take", "heif hif"),
        f("avif", "AVIF", Kind.Image, "Very small, newer programs", "avifs"),
        f("jxl", "JPEG XL", Kind.Image, "Best quality for its size"),
        f("tiff", "TIFF", Kind.Image, "For printing and editing", "tif"),
        f("gif", "GIF", Kind.Image, "256 colours, can move"),
        f("bmp", "BMP", Kind.Image, "Simple and very big", "dib"),
        f("ico", "Icon", Kind.Image, "For Windows programs and folders", "cur"),
        f("psd", "Photoshop", Kind.Image, "Flattened into one layer", "psb"),
        f("jp2", "JPEG 2000", Kind.Image, "For archives and cinema", "j2k jpf jpx j2c jpc"),
        f("tga", "TGA", Kind.Image, "For games", "targa icb vda vst"),
        f("dds", "DDS", Kind.Image, "For game textures"),
        f("exr", "OpenEXR", Kind.Image, "For film effects, huge range"),
        f("hdr", "Radiance HDR", Kind.Image, "For 3D lighting", "pic"),
        f("qoi", "QOI", Kind.Image, "Exact, very quick to open"),
        f("ppm", "PPM", Kind.Image, "Plain and simple", "pgm pbm pnm pam pfm"),
        f("pcx", "PCX", Kind.Image, "From old PCs"),
        f("sgi", "SGI", Kind.Image, "From old workstations", "rgb rgba bw"),
        f("xpm", "XPM", Kind.Image, "Icons on Linux"),
        f("xbm", "XBM", Kind.Image, "Black and white, for Linux"),
        f("ras", "Sun Raster", Kind.Image, "From old workstations", "sun"),
        f("fits", "FITS", Kind.Image, "From a telescope", "fts", w = false),
        f("svg", "SVG", Kind.Image, "A drawing that stays sharp at any size", "svgz", w = false),
        f("svg-pages", "SVG drawings", Kind.Image, "Sharp at any size, one for each page", r = false, ending = "svg"),
        f("raw", "Camera RAW", Kind.Image, "Straight from a camera",
            "dng cr2 cr3 crw nef nrw arw srf sr2 raf orf rw2 pef srw x3f erf mrw dcr kdc 3fr mef mos iiq rwl", w = false, ending = "dng"),
        f("xcf", "GIMP", Kind.Image, "A GIMP picture", w = false),
        f("wmf", "Windows drawing", Kind.Image, "An old Office drawing", "emf", w = false),
        f("dcm", "DICOM", Kind.Image, "A medical scan", "dicom", w = false),
        f("jxr", "JPEG XR", Kind.Image, "An HDR screenshot from Windows", "wdp hdp", w = false),
        f("icns", "Mac icon", Kind.Image, "From a Mac program", w = false),
        f("kra", "Drawing program", Kind.Image, "From Krita, Procreate or Clip Studio", "ora procreate clip", w = false),
        f("odd-picture", "Older picture", Kind.Image, "An old or rare picture", "pict pct wbmp cin dpx mng jng palm pcd", w = false, ending = "pict"),

        // Video
        f("mp4", "MP4", Kind.Video, "Plays everywhere", "m4v"),
        f("mkv", "MKV", Kind.Video, "Keeps every track and subtitle", "mk3d"),
        f("mov", "MOV", Kind.Video, "For Macs and iPhones", "qt"),
        f("webm", "WebM", Kind.Video, "For websites"),
        f("prores", "ProRes", Kind.Video, "For editing. Huge", r = false, ending = "mov"),
        f("avi", "AVI", Kind.Video, "For older players", "divx"),
        f("gifv", "Moving GIF", Kind.Video, "256 colours, no sound", r = false, ending = "gif"),
        f("webpv", "Moving WebP", Kind.Video, "Like a GIF, but better", r = false, ending = "webp"),
        f("wmv", "WMV", Kind.Video, "For older Windows", "asf"),
        f("mpg", "MPEG", Kind.Video, "For DVDs and old players", "mpeg vob m2v mpe m1v dat"),
        f("ts", "MPEG-TS", Kind.Video, "For broadcasts and TVs", "m2ts mts m2t tp trp"),
        f("flv", "Flash video", Kind.Video, "From the old web", "f4v"),
        f("ogv", "Ogg video", Kind.Video, "Open, for older websites", "ogm"),
        f("3gp", "3GP", Kind.Video, "For very old phones", "3g2"),
        f("mxf", "MXF", Kind.Video, "For broadcast editing"),
        f("odd-video", "Older video", Kind.Video, "An old or rare video", "rm rmvb amv dv mjpg mjpeg wtv nut y4m ivf h264 264 h265 265 hevc bik smk roq vro mod tod dvr-ms nsv swf", w = false, ending = "rm"),

        // Audio
        f("flac", "FLAC", Kind.Audio, "Exact, about half the size of WAV", "fla"),
        f("mp3", "MP3", Kind.Audio, "Plays everywhere"),
        f("m4a", "AAC", Kind.Audio, "Better than MP3 for its size", "aac m4b m4r mp4a"),
        f("wav", "WAV", Kind.Audio, "Exact and uncompressed", "wave w64 rf64 bwf"),
        f("alac", "Apple Lossless", Kind.Audio, "Exact, for iPhones and Macs", r = false, ending = "m4a"),
        f("opus", "Opus", Kind.Audio, "Best quality for its size"),
        f("ogg", "Ogg Vorbis", Kind.Audio, "Open, used in games", "oga"),
        f("aiff", "AIFF", Kind.Audio, "Exact, for Macs and studios", "aif aifc"),
        f("m4b", "Audiobook", Kind.Audio, "Remembers your place", r = false),
        f("m4r", "iPhone ringtone", Kind.Audio, "The first 30 seconds", r = false),
        f("wv", "WavPack", Kind.Audio, "Exact, and very well packed"),
        f("tta", "True Audio", Kind.Audio, "Exact, quick to play"),
        f("ac3", "Dolby Digital", Kind.Audio, "For home cinemas", "eac3 ec3"),
        f("wma", "WMA", Kind.Audio, "For older Windows"),
        f("mp2", "MP2", Kind.Audio, "For radio and old video"),
        f("caf", "Core Audio", Kind.Audio, "For Mac programs"),
        f("au", "AU", Kind.Audio, "From old workstations", "snd"),
        f("cue", "CUE sheet", Kind.Audio, "Splits one long track into songs", w = false),
        f("odd-audio", "Older audio", Kind.Audio, "An old or rare sound", "ape dsf dff mpc mka amr awb dts dtshd thd mlp ra shn spx voc 8svx gsm tak ofr vqf adx mp1 aa3 oma xwma qcp sln", w = false, ending = "ape"),

        // Documents
        f("pdf", "PDF", Kind.Document, "Looks the same everywhere", "ai"),
        f("docx", "Word", Kind.Document, "For editing in Word", "docm dotx dotm"),
        f("odt", "OpenDocument", Kind.Document, "For LibreOffice", "ott fodt sxw"),
        f("txt", "Plain text", Kind.Document, "Just the words", "text log nfo asc"),
        f("md", "Markdown", Kind.Document, "For notes and GitHub", "markdown mdown mkd"),
        f("html", "Web page", Kind.Document, "Opens in a browser", "htm xhtml"),
        f("rtf", "Rich text", Kind.Document, "Opens in nearly anything"),
        f("doc", "Word 97", Kind.Document, "For very old Word", "dot wps wri"),
        f("tex", "LaTeX", Kind.Document, "For papers", "latex ltx"),
        f("typ", "Typst", Kind.Document, "For papers, newer"),
        f("rst", "reStructuredText", Kind.Document, "For Python manuals"),
        f("adoc", "AsciiDoc", Kind.Document, "For manuals", "asciidoc", r = false),
        f("org", "Org mode", Kind.Document, "For Emacs"),
        f("wiki", "MediaWiki", Kind.Document, "For Wikipedia", "mediawiki"),
        f("textile", "Textile", Kind.Document, "For older wikis"),
        f("dbk", "DocBook", Kind.Document, "For technical books", "docbook"),
        f("ipynb", "Jupyter", Kind.Document, "A notebook for code"),
        f("eml", "Email", Kind.Document, "A saved email", "msg emlx", w = false),
        f("mht", "Saved web page", Kind.Document, "A page saved from a browser", "mhtml", w = false),
        f("vsdx", "Drawing or flyer", Kind.Document, "From Visio, Publisher or LibreOffice", "vsd vsdm vstx vst pub odg otg fodg", w = false),
        f("odd-document", "Older document", Kind.Document, "An old or rare document", "pages wpd wp abw zabw lwp hwp cwk mw mcw 602 pdb-doc", w = false, ending = "pages"),
        f("xps", "XPS", Kind.Document, "Microsoft's version of PDF", "oxps", w = false),

        // Spreadsheets
        f("xlsx", "Excel", Kind.Sheet, "For editing in Excel", "xlsm xltx xltm"),
        f("ods", "OpenDocument sheet", Kind.Sheet, "For LibreOffice", "ots fods sxc"),
        f("csv", "CSV", Kind.Sheet, "Just the values. Opens anywhere"),
        f("tsv", "TSV", Kind.Sheet, "Just the values, split by tabs", "tab"),
        f("xls", "Excel 97", Kind.Sheet, "For very old Excel", "xlt"),
        f("odd-sheet", "Older spreadsheet", Kind.Sheet, "An old or rare spreadsheet", "numbers xlsb wk1 wks 123 dif slk wb2 qpw dbf et", w = false, ending = "numbers"),

        // Slides
        f("pptx", "PowerPoint", Kind.Slides, "For editing in PowerPoint", "pptm potx potm ppsm ppsx"),
        f("odp", "OpenDocument slides", Kind.Slides, "For LibreOffice", "otp fodp sxi"),
        f("ppt", "PowerPoint 97", Kind.Slides, "For very old PowerPoint", "pps pot"),
        f("key", "Keynote", Kind.Slides, "From a Mac", w = false),

        // Ebooks
        f("epub", "EPUB", Kind.Ebook, "For Kobo, phones and Send to Kindle", "kepub"),
        f("azw3", "Kindle", Kind.Ebook, "For copying to a Kindle by cable", "azw azw4 kf8"),
        f("mobi", "Kindle (old)", Kind.Ebook, "For Kindles from before 2012", "prc"),
        f("fb2", "FictionBook", Kind.Ebook, "Popular in Eastern Europe", "fbz"),
        f("htmlz", "Zipped web page", Kind.Ebook, "One file with its pictures"),
        f("lrf", "Sony Reader", Kind.Ebook, "For old Sony readers", "lrx"),
        f("pdb", "Palm", Kind.Ebook, "For Palm organisers", "pml pmlz"),
        f("djvu", "DjVu", Kind.Ebook, "A scanned book", "djv", w = false),
        f("kfx", "Kindle (KFX)", Kind.Ebook, "What Send to Kindle turns books into", "azw8 kfx-zip", w = false),
        f("odd-ebook", "Older ebook", Kind.Ebook, "An old or rare ebook", "lit chm rb snb tcr acsm", w = false, ending = "lit"),

        // Comics
        f("cbz", "Comic (CBZ)", Kind.Comic, "Opens in every comic reader"),
        f("cb7", "Comic (CB7)", Kind.Comic, "A little smaller than CBZ"),
        f("cbr", "Comic (CBR)", Kind.Comic, "A RAR comic", "cbt cba", w = false),

        // Subtitles
        f("srt", "SubRip", Kind.Subtitles, "Works in every player"),
        f("vtt", "WebVTT", Kind.Subtitles, "For websites"),
        f("ass", "Advanced SubStation", Kind.Subtitles, "With fonts, colours and places", "ssa"),
        f("ttml", "TTML", Kind.Subtitles, "For streaming services", "dfxp"),
        f("lrc", "Lyrics", Kind.Subtitles, "Words for music players"),
        f("odd-subs", "Older subtitles", Kind.Subtitles, "Old or rare subtitles", "sub smi sami rt pjs mpl2 jss stl-subs", w = false, ending = "sub"),

        // Archives
        f("zip", "ZIP", Kind.Archive, "Opens everywhere", "zipx jar"),
        f("7z", "7-Zip", Kind.Archive, "The smallest"),
        f("tar.gz", "TAR.GZ", Kind.Archive, "For Linux", "tgz"),
        f("tar.xz", "TAR.XZ", Kind.Archive, "For Linux, smaller", "txz"),
        f("tar.bz2", "TAR.BZ2", Kind.Archive, "For older Linux", "tbz2 tbz"),
        f("tar", "TAR", Kind.Archive, "Not squeezed at all"),
        f("odd-archive", "Other archive", Kind.Archive, "An archive", "rar cab iso lzh lha arj deb rpm cpio wim gz bz2 xz zst 001 tar.zst tzst lzma z img vhd vhdx dmg xar apk msi", w = false, ending = "rar"),

        // Data
        f("json", "JSON", Kind.Data, "For programs and websites"),
        f("yaml", "YAML", Kind.Data, "For settings, easy to read", "yml"),
        f("xml", "XML", Kind.Data, "For older programs"),
        f("toml", "TOML", Kind.Data, "For settings"),
        f("jsonl", "JSON Lines", Kind.Data, "One thing to a line", "ndjson"),
        f("plist", "Property list", Kind.Data, "For Macs and iPhones"),
        f("ini", "INI", Kind.Data, "Old settings", "cfg conf", w = false),
        f("sqlite", "Database", Kind.Data, "From apps and programs", "db sqlite3 db3", w = false),
        f("sav", "Statistics", Kind.Data, "From SPSS, Stata or SAS", "zsav por dta sas7bdat xpt", w = false),
        f("bib", "References", Kind.Data, "From Zotero, Mendeley or LaTeX", "bibtex"),
        f("ris", "References (RIS)", Kind.Data, "From journals and EndNote", w = false),
        f("vcf", "Contacts", Kind.Data, "Contacts from a phone", "vcard", w = false),
        f("ics", "Calendar", Kind.Data, "Events from a calendar", "ical", w = false),

        // Fonts
        f("ttf", "TrueType", Kind.Font, "Installs anywhere", "ttc"),
        f("otf", "OpenType", Kind.Font, "Installs anywhere", w = false),
        f("woff2", "WOFF2", Kind.Font, "For websites, smallest"),
        f("woff", "WOFF", Kind.Font, "For older websites"),

        // 3D models
        f("stl", "STL", Kind.Model, "For 3D printing. Shape only"),
        f("3mf", "3MF", Kind.Model, "For 3D printing, with colours"),
        f("obj", "OBJ", Kind.Model, "Opens in every 3D program"),
        f("glb", "GLB", Kind.Model, "For websites and games"),
        f("gltf", "glTF", Kind.Model, "Like GLB, but readable"),
        f("ply", "PLY", Kind.Model, "For 3D scans"),
        f("dae", "Collada", Kind.Model, "For older 3D programs"),
        f("off", "OFF", Kind.Model, "Simple, for research"),
        f("step", "STEP", Kind.Model, "From engineering programs", "stp", w = false),

        // Maps
        f("gpx", "GPX", Kind.Map, "For watches and sat navs"),
        f("kml", "KML", Kind.Map, "For Google Earth"),
        f("kmz", "KMZ", Kind.Map, "For Google Earth, zipped"),
        f("fit", "Garmin activity", Kind.Map, "From a watch or bike computer", w = false),
        f("tcx", "Training activity", Kind.Map, "From a sports app", w = false),
        f("geojson", "GeoJSON", Kind.Map, "For online maps"),
    )

    private val byId = all.associateBy { it.id }
    private val byEnding: Map<String, Format> = buildMap { for (f in all) if (f.reads) for (e in f.endings) putIfAbsent(e, f) }

    operator fun get(id: String): Format = byId[id] ?: error("No format called $id")
    fun find(id: String): Format? = byId[id]

    /** Every file ending that can be opened. */
    val endings: Set<String> get() = byEnding.keys

    fun ofName(name: String): Format? {
        val n = name.lowercase()
        val last = n.substringAfterLast('.', "")
        val two = n.split('.').takeLast(2).joinToString(".")
        return (if (n.count { it == '.' } > 1 || two.startsWith("tar.")) byEnding[two] else null) ?: byEnding[last]
    }

    /** The name without its ending, so that photos.tar.gz becomes photos. */
    fun stem(name: String): String {
        val n = name.lowercase()
        val e = byEnding.keys.filter { '.' in it && n.endsWith(".$it") }.maxByOrNull(String::length) ?: name.substringAfterLast('.', "")
        return if (e.isEmpty() || name.length <= e.length + 1) name else name.dropLast(e.length + 1)
    }
}
