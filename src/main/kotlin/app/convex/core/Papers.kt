package app.convex.core

import java.io.File
import java.util.PriorityQueue
import java.util.concurrent.LinkedBlockingQueue

/** The office program that Convex carries, without its window. */
object Office {
    /** Each copy needs its own settings folder, and two at once is plenty. They're kept, since a second start is much quicker. */
    private val free = LinkedBlockingQueue(listOf(1, 2))
    var home: File = File(System.getProperty("java.io.tmpdir"), "convex-office")

    private val rules = listOf(
        // Documents can't run anything, or fetch anything.
        Triple("/org.openoffice.Office.Common/Security/Scripting", "MacroSecurityLevel", "3"),
        Triple("/org.openoffice.Office.Common/Security/Scripting", "DisableMacrosExecution", "true"),
        Triple("/org.openoffice.Office.Common/Security/Scripting", "DisableActiveContent", "true"),
        Triple("/org.openoffice.Office.Common/Security/Scripting", "BlockUntrustedRefererLinks", "true"),
        Triple("/org.openoffice.Office.Common/Misc", "CollectUsageInformation", "false"),
        Triple("/org.openoffice.Office.Common/Misc", "CrashReport", "false"),
        Triple("/org.openoffice.Office.Jobs/Jobs/org.openoffice.Office.Jobs:Job['UpdateCheck']/Arguments", "AutoCheckEnabled", "false"),
        Triple("/org.openoffice.Inet/Settings", "ooInetProxyType", "2"),
        Triple("/org.openoffice.Inet/Settings", "ooInetHTTPProxyName", "127.0.0.1"),
        Triple("/org.openoffice.Inet/Settings", "ooInetHTTPProxyPort", "9"),
        Triple("/org.openoffice.Inet/Settings", "ooInetHTTPSProxyName", "127.0.0.1"),
        Triple("/org.openoffice.Inet/Settings", "ooInetHTTPSProxyPort", "9"),
    )

    private fun settings(n: Int): File {
        val d = File(home, "$n")
        val file = File(d, "user/registrymodifications.xcu")
        if (!file.isFile) {
            file.parentFile.mkdirs()
            file.writeText(
                """<?xml version="1.0" encoding="UTF-8"?><oor:items xmlns:oor="http://openoffice.org/2001/registry" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""" +
                    rules.joinToString("") { (path, name, value) -> """<item oor:path="$path"><prop oor:name="$name" oor:op="fuse"><value>$value</value></prop></item>""" } + "</oor:items>",
            )
        }
        return d
    }

    /** [to] can also name one of its ways of writing, such as `csv:Text...`. Gives back the file, or a folder of them. */
    fun convert(w: Work, f: File, to: String, reading: String? = null, many: Boolean = false): File {
        while (true) {
            if (w.stopped) throw Stopped()
            val n = free.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
            try {
                val d = w.freshDir()
                val words = mutableListOf("-env:UserInstallation=${settings(n).toURI().toString().replace("file:/", "file:///").replace("file:////", "file:///")}", "--headless", "--norestore", "--nolockcheck")
                if (reading != null) words += "--infilter=$reading"
                words += listOf("--convert-to", to, "--outdir", d.path, f.path)
                var said = w.run(w.tools.office, *words.toTypedArray(), minutes = 20)
                if (d.list()!!.isEmpty()) {
                    // Settings left behind by a crash are the usual reason, so it gets one more go with new ones.
                    File(home, "$n").deleteRecursively()
                    settings(n)
                    said = w.run(w.tools.office, *words.toTypedArray(), minutes = 20)
                }
                val made = d.listFiles()!!
                if (made.isEmpty()) throw Failure("This file couldn't be opened. It may be damaged, or have a password", said.err + said.out)
                return if (many && made.size > 1) d else made.first()
            } finally {
                free.put(n)
            }
        }
    }
}

/**
 * Documents, ebooks, spreadsheets, slides and data. Each converter knows some of the ways between formats, and the best
 * route from one to another is found by adding up how much each step costs. Fewer and gentler steps win.
 */
object Papers {
    private class Step(val from: String, val to: String, val cost: Int, val loss: Loss, val note: String?, val make: (Work, File) -> File)

    private val markup = mapOf(
        "md" to "markdown", "html" to "html", "tex" to "latex", "rst" to "rst", "org" to "org", "wiki" to "mediawiki", "textile" to "textile",
        "dbk" to "docbook", "ipynb" to "ipynb", "typ" to "typst", "adoc" to "asciidoc", "docx" to "docx", "odt" to "odt", "rtf" to "rtf", "epub" to "epub", "fb2" to "fb2",
    )
    private val writers = listOf("docx", "odt", "rtf", "doc")
    private val books = listOf("epub", "azw3", "mobi", "fb2", "htmlz", "lrf", "pdb")
    private val table = listOf("json", "yaml", "xml", "toml", "jsonl", "plist")

    private const val LAYOUT = "Fonts you don't have get swapped, and tricky layouts can shift a little"
    private const val WORDS = "Keeps headings, lists, links and tables, but not the exact look"

    private val steps: Map<String, List<Step>> by lazy {
        val all = mutableListOf<Step>()
        fun add(from: String, to: String, cost: Int, loss: Loss, note: String?, make: (Work, File) -> File) {
            if (from != to) all += Step(from, to, cost, loss, note, make)
        }
        // Word files and their relatives
        for (from in writers + listOf("odd-document", "txt")) {
            add(from, "pdf", 10, Loss.Little, if (from == "txt") null else "Fonts you don't have get swapped for close ones") { w, f -> Office.convert(w, f, "pdf", reading = if (from == "txt") "Text (encoded):UTF8,,,," else null) }
            for (to in writers) if (from != "txt") add(from, to, if (to == "docx") 10 else 12, Loss.Little, LAYOUT) { w, f ->
                Office.convert(w, f, when (to) { "docx" -> "docx:MS Word 2007 XML"; "doc" -> "doc:MS Word 97"; else -> to })
            }
        }
        // Everything made of words and headings
        for ((from, reader) in markup) if (from != "adoc" && from != "rtf") for ((to, writer) in markup) {
            if (from in writers && to in writers || from == "epub" && to == "fb2" || from == "fb2" && to == "epub") continue
            val rich = from in writers || from == "html" || from in books
            add(from, to, if (to == "tex" || to == "typ") 11 else 10, if (rich) Loss.Some else Loss.Little, if (rich) WORDS else null) { w, f -> pandoc(w, f, reader, writer, to) }
        }
        for ((from, reader) in markup) if (from != "adoc" && from != "rtf") add(from, "txt", 9, Loss.Some, "Only the words") { w, f -> pandoc(w, f, reader, "plain", "txt") }
        for (to in markup.keys) add("txt", to, 10, Loss.None, null) { w, f -> pandoc(w, paragraphs(w, f), "commonmark+hard_line_breaks", markup.getValue(to), to) }
        // Emails, saved web pages and drawings
        for (from in listOf("eml", "mht")) add(from, "html", 5, Loss.Little, if (from == "eml") "Attachments go in a folder beside it" else null) { w, f ->
            val files = File(w.dir, "${w.stem} attachments")
            val out = w.fresh("html")
            val found = w.help("mail", "in" to f.path, "out" to out.path, "title" to w.stem, "attached" to files.path)
            if (found.optInt("online") > 0) w.notes += "Pictures that are only on the internet were left out, since Convex never goes online"
            if (files.isDirectory) w.beside = files
            out
        }
        add("vsdx", "pdf", 10, Loss.Little, "Fonts you don't have get swapped for close ones") { w, f -> Office.convert(w, f, "pdf") }
        // Lists of references
        for ((from, reader) in listOf("bib" to "biblatex", "ris" to "ris")) {
            add(from, "json", 5, Loss.Little, "In the shape that reference managers share") { w, f -> references(w, f, reader, "csljson", "json") }
            for ((to, writer) in listOf("docx" to "docx", "odt" to "odt", "html" to "html", "md" to "markdown")) add(from, to, 8, Loss.Some, "A finished list in Chicago style") { w, f -> references(w, f, reader, writer, to) }
            if (from == "ris") add("ris", "bib", 5, Loss.Little, null) { w, f -> references(w, f, reader, "biblatex", "bib") }
        }
        add("djvu", "pdf", 5, Loss.Little, "Scanned pages at their full size") { w, f ->
            val out = w.fresh("pdf")
            val said = w.run(w.tools.ddjvu, "-format=pdf", "-quality=92", f.path, out.path, minutes = 60)
            if (out.length() == 0L) throw Failure("This DjVu is damaged and can't be opened", said.err)
            out
        }
        // Ebooks
        add("kfx", "epub", 5, Loss.Little, "Colours and Kindle's own fonts are left to your reader") { w, f ->
            val out = w.fresh("epub")
            val found = w.help("kindle-book", "in" to f.path, "out" to out.path, "title" to w.stem)
            val missing = found.optInt("missing")
            w.notes += if (missing == 0) "Checked: all ${"%,d".format(found.optInt("words"))} words are there" else "About ${"%,d".format(missing)} words couldn't be placed, so check it"
            found.optInt("pictures").takeIf { it > 0 }?.let { w.notes += if (it == 1) "1 picture couldn't be read" else "$it pictures couldn't be read" }
            out
        }
        for (from in books + "odd-ebook") for (to in books) {
            val modern = to in setOf("epub", "azw3")
            add(from, to, if (modern) 8 else 9, if (modern) Loss.Little else Loss.Some, if (modern) null else "${Formats[to].name} is an old format, so the layout gets simpler") { w, f -> book(w, f, to) }
        }
        for (from in books + "odd-ebook") {
            add(from, "pdf", 14, Loss.Some, "The size of the words is fixed from now on. EPUB is nicer to read") { w, f -> book(w, f, "pdf") }
            add(from, "docx", 14, Loss.Some, "Made for editing, so it won't look quite like the book") { w, f -> book(w, f, "docx") }
            add(from, "txt", 14, Loss.Some, "Only the words") { w, f -> book(w, f, "txt") }
        }
        for (to in books) {
            add("docx", to, 9, Loss.Little, "Each heading becomes a chapter") { w, f -> book(w, f, to) }
            add("html", to, 9, Loss.Little, null) { w, f -> book(w, f, to) }
        }
        add("html", "pdf", 9, Loss.Little, "Laid out for paper") { w, f -> book(w, f, "pdf") }
        // PDFs
        add("pdf", "epub", 20, Loss.Some, "Laid out again for reading: page numbers and running headers go, and lines flow to fit the screen") { w, f -> readBook(w, f) }
        add("pdf", "docx", 30, Loss.Some, "Rebuilt from the finished pages, so check it over") { w, f ->
            // There's nothing on a scan for Word to edit until it's been read.
            if (!scan(w, f)) w.fresh("docx").also { w.help("pdf-docx", "in" to f.path, "out" to it.path) } else pandoc(w, readBook(w, f), "epub", "docx", "docx")
        }
        add("pdf", "txt", 25, Loss.Some, "Only the words") { w, f -> w.fresh("txt").also { w.help(if (scan(w, f)) "scan-text" else "pdf-text", "in" to f.path, "out" to it.path) } }
        add("pdf", "xlsx", 35, Loss.Some, "Only the tables, each on its own sheet") { w, f -> w.fresh("xlsx").also { w.help("pdf-tables", "in" to f.path, "out" to it.path) } }
        add("pdf", "pptx", 35, Loss.Some, "Rebuilt from the finished pages, so check it over") { w, f -> Office.convert(w, f, "pptx:Impress MS PowerPoint 2007 XML", reading = "impress_pdf_import") }
        for (to in listOf("png", "jpg", "tiff", "webp")) add("pdf", to, 20, Loss.Little, "Each page becomes a picture") { w, f -> pages(w, f, to) }
        add("pdf", "svg-pages", 25, Loss.Little, "Each page becomes a drawing") { w, f -> single(w.freshDir().also { w.help("pdf-svg", "in" to f.path, "out" to it.path) }) }
        add("pdf", "cbz", 25, Loss.Little, "Each page becomes a picture") { w, f -> pages(w, f, "jpg").let { d -> w.fresh("cbz").also { Archives.comic(w, if (d.isDirectory) d.listFiles()!!.sortedBy(File::getName) else listOf(d), it) } } }
        add("xps", "pdf", 5, Loss.None, null) { w, f -> w.fresh("pdf").also { w.help("to-pdf", "in" to f.path, "out" to it.path) } }
        // Comics
        for (from in listOf("cbz", "cb7", "cbr")) {
            add(from, "pdf", 10, Loss.None, null) { w, f -> comicPdf(w, f) }
            add(from, "epub", 14, Loss.Little, null) { w, f -> book(w, w.fresh("cbz").also { Archives.comic(w, Archives.pages(w, f), it) }, "epub") }
        }
        // Spreadsheets
        val sheets = listOf("xlsx", "ods", "xls")
        for (from in sheets + "odd-sheet") {
            for (to in sheets) add(from, to, if (to == "xlsx") 10 else 11, if (to == "xls") Loss.Some else Loss.Little,
                if (to == "xls") "No more than 65,536 rows and 256 columns" else "Charts and unusual formulas can change a little") { w, f ->
                Office.convert(w, f, when (to) { "xlsx" -> "xlsx:Calc MS Excel 2007 XML"; "xls" -> "xls:MS Excel 97"; else -> to })
            }
            add(from, "pdf", 12, Loss.Little, "Wide sheets are split over several pages") { w, f -> Office.convert(w, f, "pdf") }
            add(from, "html", 13, Loss.Some, "The look, without the formulas") { w, f -> Office.convert(w, f, "html") }
            // Every sheet as its own file, with the numbers in full and not rounded to what's shown.
            for (to in listOf("csv", "tsv")) add(from, to, 12, Loss.Some, "Just the values: no formulas, colours or charts") { w, f ->
                val d = Office.convert(w, f, "csv:Text - txt - csv (StarCalc):${if (to == "csv") 44 else 9},34,76,1,,0,false,false,false,false,false,-1", many = true)
                val made = if (d.isDirectory) d.listFiles()!!.toList() else listOf(d)
                val dir = w.freshDir()
                for (m in made) m.renameTo(File(dir, m.nameWithoutExtension.substringAfter('-', w.stem).ifEmpty { "Sheet" } + ".$to"))
                single(dir)
            }
        }
        // Data. Spreadsheets count as data once they're in Excel's own format.
        val data = table + listOf("csv", "tsv", "xlsx")
        for (from in data + listOf("ini", "vcf", "ics", "sqlite", "sav")) for (to in data) {
            if (from == "xlsx" && to in setOf("csv", "tsv")) continue
            // Several tables at once only fit in a CSV by way of Excel, as a file each.
            if (from == "sqlite" && to in setOf("csv", "tsv")) continue
            val flat = to in setOf("csv", "tsv", "xlsx")
            val tables = from in setOf("csv", "tsv", "xlsx", "sqlite", "sav")
            val loss = when {
                from in setOf("csv", "tsv") && flat -> Loss.None
                tables -> if (from == "xlsx") Loss.Some else Loss.None
                flat -> Loss.Little
                setOf(from, to) == setOf("json", "yaml") || setOf(from, to) == setOf("json", "jsonl") -> Loss.None
                else -> Loss.Little
            }
            val note = when {
                from == "xlsx" && !flat -> "Just the values: no formulas, colours or charts"
                flat && !tables -> "Things inside other things become columns such as address.town"
                "xml" in setOf(from, to) || "toml" in setOf(from, to) || "plist" in setOf(from, to) -> "Comments and exact spacing aren't kept"
                from == "yaml" -> "Comments aren't kept"
                else -> null
            }
            add(from, to, if (from == "xlsx") 10 else 6, loss, note) { w, f -> w.fresh(to).also { w.help("data", "in" to f.path, "out" to it.path, "from" to from, "to" to to) } }
        }
        // Slides
        val decks = listOf("pptx", "odp", "ppt")
        for (from in decks + "key") {
            for (to in decks) add(from, to, if (to == "ppt") 12 else 10, Loss.Little, "Movement and unusual fonts can change a little") { w, f ->
                Office.convert(w, f, when (to) { "pptx" -> "pptx:Impress MS PowerPoint 2007 XML"; "ppt" -> "ppt:MS PowerPoint 97"; else -> to })
            }
            add(from, "pdf", 10, Loss.Little, "Slides stop moving") { w, f -> Office.convert(w, f, "pdf") }
        }
        all.groupBy { it.from }
    }

    /** What a file can sensibly become. Many more routes exist, but nobody wants a spreadsheet as an ebook. */
    private fun sensible(from: Format, to: Format): Boolean = when (from.kind) {
        Kind.Document -> if (from.id == "vsdx") to.id in setOf("pdf", "png", "jpg", "svg-pages") else to.kind == Kind.Document || to.kind == Kind.Ebook ||
            (from.id == "pdf" || from.id == "xps") && (to.id in setOf("png", "jpg", "tiff", "webp", "svg-pages", "cbz", "pptx", "xlsx")) ||
            from.id in setOf("docx", "doc", "odt", "rtf") && to.id in setOf("png", "jpg")
        Kind.Ebook -> to.kind == Kind.Ebook || from.id == "djvu" && to.id in setOf("png", "jpg", "cbz") || to.id in setOf("pdf", "docx", "txt", "html", "md", "odt", "rtf")
        Kind.Comic -> to.id in setOf("pdf", "epub")
        Kind.Sheet -> to.kind == Kind.Sheet || to.kind == Kind.Data && to.id != "plist" && to.id != "toml" || to.id in setOf("pdf", "html")
        Kind.Slides -> to.kind == Kind.Slides || to.id in setOf("pdf", "png", "jpg", "txt", "docx")
        Kind.Data -> if (to.id == "bib") from.id == "ris" else to.kind == Kind.Data || to.kind == Kind.Sheet || from.id in setOf("bib", "ris") && to.id in setOf("docx", "odt", "html", "md", "pdf")
        else -> false
    }

    private fun route(from: String, to: String): List<Step>? {
        val best = HashMap<String, Int>()
        val queue = PriorityQueue<Pair<Int, List<Step>>>(compareBy { it.first })
        steps[from]?.forEach { queue += it.cost to listOf(it) }
        while (true) {
            val (cost, way) = queue.poll() ?: return null
            val at = way.last().to
            if (at == to) return way
            // Plain text is the end of the line: pictures and headings can't be got back out of it.
            if (at == from || at == "txt" || way.size >= 4 || (best[at] ?: Int.MAX_VALUE) <= cost) continue
            best[at] = cost
            steps[at]?.forEach { queue += cost + it.cost + 3 to way + it }
        }
    }

    fun plan(s: Source, to: Format): Plan? {
        if (!to.writes || !sensible(s.format, to)) return null
        // Illustrator files are PDFs inside.
        val way = if (s.format.id == "pdf" && to.id == "pdf") (if (s.file.extension.lowercase() == "ai") listOf(Step("pdf", "pdf", 1, Loss.None, null) { w, f -> w.fresh("pdf").also { w.help("to-pdf", "in" to f.path, "out" to it.path) } }) else return null)
        else route(s.format.id, to.id) ?: return null
        val loss = way.maxOf { it.loss }
        val notes = way.filter { it.loss == loss || way.size == 1 }.mapNotNull { it.note }.toMutableList()
        val facts = s.facts
        if (facts is PaperFacts && !facts.text && to.kind != Kind.Image && to.id != "cbz" && to.id != "pdf") notes.add(0, "This is a scan, so its words are read from the pictures. That takes a while, and makes a few mistakes")
        val f = Fidelity(loss, notes.distinct().take(2))
        return Plan(to, f, { w ->
            var at = open(w, s)
            for ((i, step) in way.withIndex()) {
                if (w.stopped) throw Stopped()
                w.doing(if (way.size > 1) "Step ${i + 1} of ${way.size}" else "Converting")
                w.progress(null)
                at = step.make(w, at)
                if (at.isDirectory && i < way.size - 1) at = at.listFiles()!!.minBy { it.name }
            }
            at
        }) { w, out ->
            w.doing("Checking")
            (if (out.isDirectory) out.listFiles()!!.toList() else listOf(out)).forEach { opens(w, it, to.id) }
            f
        }
    }

    private val zipped = setOf("docx", "odt", "xlsx", "ods", "pptx", "odp", "epub", "htmlz", "cbz")

    /** A quick look that the result is whole. */
    fun opens(w: Work, f: File, to: String) {
        fun bad(why: String): Nothing = throw Failure("The new file didn't open again afterwards, so it wasn't kept", why)
        if (f.length() == 0L) throw Trouble("Nothing came out, so there may be nothing in this file")
        when (to) {
            in zipped -> runCatching { java.util.zip.ZipFile(f).use { z -> check(z.entries().asSequence().onEach { e -> z.getInputStream(e).use { it.skip(Long.MAX_VALUE) } }.count() > 0) } }.onFailure { bad("$it") }
            "pdf" -> if (runCatching { w.help("pdf-info", "in" to f.path).optInt("pages") }.getOrElse { bad("$it") } < 1) bad("no pages")
        }
    }

    // ------------------------------------------------------------ The steps

    /** Takes off a password that the person knows, and gives the file a plain name. */
    private fun open(w: Work, s: Source): File {
        val f = s.file
        val e = f.extension.lowercase()
        if (s.format.id == "pdf" && w.choices.password != null) return w.fresh("pdf").also { w.help("pdf-unlock", "in" to f.path, "password" to w.choices.password, "out" to it.path) }
        if (s.kind in setOf(Kind.Document, Kind.Sheet, Kind.Slides) && s.format.id in setOf("docx", "xlsx", "pptx", "doc", "xls", "ppt")) {
            // Office files with a password are wrapped up in Microsoft's older kind of file.
            val old = f.inputStream().use { it.readNBytes(4) }.contentEquals(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte()))
            if (old) {
                val out = w.fresh(e)
                val opened = runCatching { w.help("office-unlock", "in" to f.path, "password" to w.choices.password, "out" to out.path) }
                val why = opened.exceptionOrNull()
                if (why is NeedsPassword || why is Stopped) throw why
                if (opened.isSuccess) return out
            }
        }
        // Web pages and notes point at pictures beside them, so those are read where they are.
        if (s.format.id in setOf("html", "md", "tex", "rst", "org", "typ", "textile", "dbk")) return if (e == s.format.ending) f else w.plain(f, s.format.ending)
        return w.plain(f, if (s.format.id == "txt") "txt" else e.ifEmpty { s.format.ending })
    }

    private fun scan(w: Work, f: File): Boolean = (!w.help("pdf-info", "in" to f.path).optBoolean("text")).also {
        if (it) { w.doing("Reading the scan"); w.notes += "This is a scan, so its words were read from the pictures. Expect a few mistakes" }
    }

    private fun readBook(w: Work, f: File): File {
        val out = w.fresh("epub")
        val found = w.help("pdf-book", "in" to f.path, "out" to out.path, "title" to w.stem)
        val words = found.optInt("words")
        val missing = found.optInt("missing")
        val chapters = found.optInt("chapters")
        val scanned = found.optInt("scanned")
        if (words > 0) w.notes += if (missing <= words / 200) "Checked: all ${"%,d".format(words)} words are there" + (if (chapters > 1) ", in $chapters chapters" else "")
            else "About ${"%,d".format(missing)} of ${"%,d".format(words + missing)} words couldn't be placed, so check it"
        if (scanned > 0) w.notes += if (scanned == found.optInt("pages")) "This is a scan, so its words were read from the pictures. Expect a few mistakes" else "${if (scanned == 1) "1 page is a scan" else "$scanned pages are scans"}, so the words there were read from pictures"
        return out
    }

    private fun references(w: Work, f: File, reader: String, writer: String, to: String): File {
        val out = w.fresh(Formats[to].ending)
        val said = w.run(w.tools.pandoc, "-f", reader, "-t", writer, "-s", *(if (writer in setOf("csljson", "biblatex")) emptyArray() else arrayOf("--citeproc", "--metadata", "title=References")), f.absolutePath, "-o", out.path)
        if (said.code != 0 || out.length() < 5) throw Failure("There are no references in this file that could be read", said.err)
        return out
    }

    private fun single(d: File): File = d.listFiles()!!.let { if (it.size == 1) it.first() else d }

    private fun pandoc(w: Work, f: File, reader: String, writer: String, to: String): File {
        val out = w.fresh(Formats[to].ending)
        val words = mutableListOf("-f", if (reader == "markdown") "markdown+lists_without_preceding_blankline" else reader, "-t", if (writer == "markdown") "gfm+tex_math_dollars" else writer, "-s", "--quiet", "--wrap=none")
        val folder = w.original.absoluteFile.parentFile
        words += "--resource-path=" + listOf(".", folder.path, f.absoluteFile.parentFile.path).distinct().joinToString(File.pathSeparator)
        if (to == "html") words += listOf("--embed-resources", "--metadata", "pagetitle=${w.stem}", "--mathml")
        if (to == "epub") words += listOf("--metadata", "title=${w.stem}", "--toc")
        if (to in setOf("md", "tex", "rst", "org", "wiki", "textile", "typ", "adoc", "dbk") && reader in setOf("docx", "odt", "epub", "html", "fb2", "ipynb")) {
            words += "--extract-media=${w.stem} pictures"
        }
        val said = w.run(w.tools.pandoc, *words.toTypedArray(), f.absolutePath, "-o", out.path, minutes = 20)
        if (said.code != 0 || !out.isFile) throw Failure("This file couldn't be converted", said.err)
        File(w.dir, "${w.stem} pictures").takeIf(File::isDirectory)?.let { w.beside = it }
        if ("http" in said.err) w.notes += "Pictures that live on a website were left out, since Convex never goes online"
        return out
    }

    /** Plain text, with every symbol that means something in Markdown made harmless. */
    private fun paragraphs(w: Work, f: File): File {
        val raw = f.readBytes()
        val text = when {
            raw.size > 1 && raw[0] == 0xFF.toByte() && raw[1] == 0xFE.toByte() -> raw.toString(Charsets.UTF_16)
            raw.size > 1 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte() -> raw.toString(Charsets.UTF_16)
            else -> runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString() }.getOrElse { raw.toString(charset("windows-1252")) }
        }.removePrefix("\uFEFF")
        return w.fresh("md").apply {
            writeText(text.lines().joinToString("\n") { l ->
                l.trimStart().replace("&", "&amp;").replace("<", "&lt;").replace(Regex("[\\\\`*_{}\\[\\]()#+\\-.!>|~]")) { "&#${it.value[0].code};" }
            })
        }
    }

    private fun book(w: Work, f: File, to: String): File {
        val out = w.fresh(to)
        val words = mutableListOf<String>()
        when (to) {
            "epub" -> words += listOf("--epub-version", "3", "--no-default-epub-cover").let { if (f.extension.lowercase() in setOf("cbz", "azw3", "mobi", "epub")) it else it.take(2) }
            "pdf" -> words += listOf("--paper-size", "a4", "--pdf-page-margin-left", "54", "--pdf-page-margin-right", "54", "--pdf-page-margin-top", "54", "--pdf-page-margin-bottom", "54", "--pdf-default-font-size", "16")
            "txt" -> words += listOf("--txt-output-encoding", "utf-8", "--newline", "windows")
            "mobi" -> words += listOf("--mobi-file-type", "old")
        }
        if (f.extension.lowercase() == "cbz") words += listOf("--dont-grayscale", "--dont-normalize", "--no-process", "--keep-aspect-ratio")
        // Pictures stay as big as they are, rather than being shrunk for a small reader.
        if (to != "pdf" && to != "lrf" && to != "pdb") words += listOf("--output-profile", "tablet")
        if (f.extension.lowercase() in setOf("html", "htm", "xhtml")) words += listOf("--max-levels", "0")
        if (f.extension.lowercase() == "html" || f.extension.lowercase() == "docx") words += listOf("--title", w.stem).takeIf { to != "txt" } ?: emptyList()
        val home = mapOf("CALIBRE_CONFIG_DIRECTORY" to File(w.dir, "calibre").apply { mkdirs() }.path, "CALIBRE_TEMP_DIR" to w.dir.path, "CALIBRE_NO_NATIVE_FILEDIALOGS" to "1") +
            if (onWindows) emptyMap() else mapOf("QT_QPA_PLATFORM" to "offscreen", "QTWEBENGINE_DISABLE_SANDBOX" to "1")
        val said = w.run(w.tools.calibre, f.absolutePath, out.path, *words.toTypedArray(), minutes = 40, home = home) { l ->
            Regex("^(\\d+)%").find(l)?.let { w.progress(it.groupValues[1].toFloat() / 100) }
        }
        if (!out.isFile || out.length() == 0L) throw if ("DRM" in said.out + said.err) Trouble("The shop it came from has locked this book, so only their app can open it") else Failure("This file couldn't be converted", (said.out + said.err).lines().takeLast(30).joinToString("\n"))
        return out
    }

    private fun pages(w: Work, f: File, to: String): File {
        val d = w.freshDir()
        w.help("pdf-pages", "in" to f.path, "out" to d.path, "dpi" to when (w.choices.quality) { Quality.Best -> 300; Quality.Balanced -> 200; Quality.Small -> 120 })
        if (to == "png") return single(d)
        val done = w.freshDir()
        val all = d.listFiles()!!.sortedBy { it.name }
        all.forEachIndexed { i, p ->
            val out = File(done, "${p.nameWithoutExtension}.$to")
            val said = w.run(w.tools.magick, p.path, "-quality", when (w.choices.quality) { Quality.Best -> "95"; Quality.Balanced -> "88"; Quality.Small -> "75" }, *(if (to == "tiff") arrayOf("-compress", "zip") else emptyArray()), out.path)
            if (out.length() == 0L) throw Failure("A page couldn't be turned into a picture", said.err)
            p.delete()
            w.progress((i + 1f) / all.size)
        }
        return single(done)
    }

    private fun comicPdf(w: Work, f: File): File {
        val pages = Archives.pages(w, f).map { p ->
            if (p.extension.lowercase() in setOf("jpg", "jpeg", "png")) p
            else w.fresh("png").also { w.run(w.tools.magick, "${p.path}[0]", it.path); if (it.length() == 0L) throw Trouble("A page in this comic is damaged") }
        }
        return w.fresh("pdf").also { w.help("pictures-pdf", "in" to pages.map { p -> p.path }, "out" to it.path) }
    }
}
