package app.convex.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.convex.app.*
import app.convex.core.*
import java.io.File

enum class Page { Main, Folders, Settings }

/** What the window can do that drawing can't: open boxes, folders and files. */
class Actions(
    val files: () -> Unit = {}, val folder: () -> Unit = {}, val pickFolder: (String, (File) -> Unit) -> Unit = { _, _ -> },
    val open: (File) -> Unit = {}, val show: (File) -> Unit = {}, val copy: (String) -> Unit = {},
)

@Composable
fun Screen(d: Desk, act: Actions, over: Boolean, version: String, systemDark: Boolean, moving: Boolean = false, start: Page = Page.Main, startAll: Boolean = false) {
    val dark = when (d.settings.theme) { Theme.Auto -> systemDark; Theme.Dark -> true; Theme.Light -> false }
    val colors = glow(d.settings.glow, d.settings.hue)
    val tone = remember(dark, colors) { Tone.of(dark, colors) }
    // While something is converting it always moves, since then it's saying something.
    val sky = rememberSky(colors, moving && (d.settings.drifts || d.converting))
    CompositionLocalProvider(LocalTone provides tone, LocalSky provides sky) {
        val t = LocalTone.current
        val part by remember(d) { derivedStateOf { part(d) } }
        var page by remember { mutableStateOf(start) }
        LaunchedEffect(d.groups.size) { if (d.groups.isNotEmpty()) page = Page.Main }
        Box(Modifier.fillMaxSize().sky(sky, t)) {
        EdgeLight(if (d.converting) Edge.Working else if (over) Edge.Over else if (d.finished) Edge.Done else if (d.ready) Edge.Ready else Edge.Calm, part, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 20.dp, top = 18.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (page == Page.Main) Words("Convex", title = true, size = 22.sp) else Link("Back", Modifier.offset(x = (-8).dp)) { page = Page.Main }
                Spacer(Modifier.weight(1f))
                if (page == Page.Main) {
                    Link("Watched folders", color = t.soft) { page = Page.Folders }
                    Link("Settings", color = t.soft) { page = Page.Settings }
                }
            }
            Box(Modifier.weight(1f)) {
                when (page) {
                    Page.Folders -> Folders(d, act)
                    Page.Settings -> SettingsPage(d, act, version)
                    Page.Main -> if (d.groups.isEmpty()) Empty(d, act, over) else Main(d, act, over, startAll)
                }
            }
        }
        }
    }
}

// ---------------------------------------------------------------- Nothing yet

@Composable
private fun Empty(d: Desk, act: Actions, over: Boolean) {
    val t = LocalTone.current
    val glow by animateFloatAsState(if (over || d.adding) 1f else 0f, tween(260))
    Column(Modifier.fillMaxSize().padding(bottom = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
            Rays(Modifier.fillMaxSize(), 250f, 0.4f + glow * 0.6f, 7)
            Lens(Modifier.size(116.dp, 262.dp), glow, 1f)
        }
        Words(if (d.adding) "Looking at your files" else if (over) "Let go to add them" else "Drop anything here", title = true, size = 30.sp)
        Spacer(Modifier.height(10.dp))
        Words(
            if (d.leftOut > 0 && !d.adding) "Convex doesn't know ${if (d.leftOut == 1) "that kind of file" else "any of those ${d.leftOut} files"}. Try another."
            else "Pictures, videos, music, documents, ebooks, spreadsheets, slides, comics, subtitles, archives, fonts, 3D models and maps",
            Modifier.widthIn(max = 520.dp), color = t.soft, size = 15.sp, middle = true,
        )
        Spacer(Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Push("Choose files", main = true, act = act.files)
            Push("Choose a folder", act = act.folder)
        }
    }
}

// ---------------------------------------------------------------- Files on the left, what they become on the right

@Composable
private fun Main(d: Desk, act: Actions, over: Boolean, startAll: Boolean) {
    val t = LocalTone.current
    var chosen by remember { mutableStateOf<Kind?>(null) }
    val g = d.groups.find { it.kind == chosen } ?: d.groups.first()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).padding(horizontal = 28.dp)) {
            Files(d, g, act, over, Modifier.weight(1f)) { chosen = it.kind }
            Middle(d, Modifier.width(148.dp).fillMaxHeight())
            Box(Modifier.weight(1.08f).fillMaxHeight().padding(start = 10.dp)) {
                if (d.converting || d.finished) Results(d, act) else key(g.kind) { Targets(d, g, startAll) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!d.converting && !d.finished) {
                Choose(Quality.entries, d.settings.quality, { it.title }) { d.change(d.settings.copy(quality = it)) }
                Spacer(Modifier.width(12.dp))
                Words(d.settings.quality.says, Modifier.weight(1f), color = t.soft, size = 13.sp, lines = 1)
                val place = d.settings.saveIn
                Words(if (place == null) "Saved beside the originals" else "Saved in ${place.name.ifEmpty { place.path }}", color = t.soft, size = 13.sp, lines = 1)
                Link(if (place == null) "Change" else "Put beside originals") {
                    if (place == null) act.pickFolder("Save everything in") { d.change(d.settings.copy(saveIn = it)) } else d.change(d.settings.copy(saveIn = null))
                }
            } else Words(if (d.converting) "Your originals are never changed" else "Your originals are just as they were", color = t.soft, size = 13.sp)
        }
    }
}

@Composable
private fun Files(d: Desk, now: Group, act: Actions, over: Boolean, modifier: Modifier, pick: (Group) -> Unit) {
    val t = LocalTone.current
    val list = rememberLazyListState()
    val fixed = d.converting || d.finished
    Column(modifier.fillMaxHeight().glass(22.dp, t.card, if (over && !fixed) 0.2f else 0.4f)) {
        Box(Modifier.weight(1f)) {
            LazyColumn(state = list, contentPadding = PaddingValues(10.dp)) {
                for (g in d.groups) {
                    item(key = g.kind) { Header(g, g === now && d.groups.size > 1 && !fixed, fixed, { pick(g) }) { d.remove(g) } }
                    items(g.entries, key = { it.file.path }) { e -> Row(d, g, e, fixed, act) }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp), style = bar())
        }
        if (!fixed) Row(Modifier.padding(start = 8.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Link("Add files", act = act.files)
            Link("Clear", color = t.soft, act = d::clear)
            Spacer(Modifier.weight(1f))
            if (d.leftOut > 0) Words("${many(d.leftOut, "other file")} left out", color = t.soft, size = 12.sp, lines = 1)
        }
    }
}

@Composable
private fun bar() = LocalTone.current.let { ScrollbarStyle(40.dp, 5.dp, RoundedCornerShape(3.dp), 200, it.line, it.soft) }

@Composable
private fun Header(g: Group, now: Boolean, fixed: Boolean, pick: () -> Unit, remove: () -> Unit) {
    val t = LocalTone.current
    Row(
        Modifier.fillMaxWidth().press(16.dp, if (now) t.ink.copy(alpha = 0.13f) else Color.Transparent, enabled = !fixed, act = pick).padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Words(many(g.entries.size, g.kind.one), title = true, size = 18.sp)
            Words(listOfNotNull(bytes(g.entries.sumOf { it.size }), g.target?.let { "becoming ${it.name}" }).joinToString(", "), color = t.soft, size = 13.sp, lines = 1)
        }
        if (!fixed) Cross("Remove these", remove)
    }
}

@Composable
private fun Row(d: Desk, g: Group, e: Entry, fixed: Boolean, act: Actions) {
    val t = LocalTone.current
    val s = e.stage
    val open = (s as? Stage.Done)?.file
    Column(Modifier.fillMaxWidth().then(if (open != null) Modifier.press(label = "Open ${open.name}") { act.open(open) } else Modifier).padding(start = 12.dp, end = 6.dp).height(34.dp), Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words(e.file.name, Modifier.weight(1f), size = 14.sp, lines = 1, color = if (s is Stage.LeftAlone || s is Stage.Stopped) t.soft else t.ink)
            Spacer(Modifier.width(10.dp))
            when (s) {
                is Stage.Waiting -> if (fixed) Unit else { Words(bytes(e.size), color = t.soft, size = 12.sp, lines = 1); Spacer(Modifier.width(2.dp)); Cross("Remove ${e.file.name}") { d.remove(e) } }
                is Stage.Working -> Words(if (s.part != null) "${(s.part * 100).toInt()}%" else s.doing, Modifier.padding(end = 6.dp), color = t.soft, size = 12.sp, lines = 1)
                is Stage.Done -> { LossMark(s.fidelity.loss); Spacer(Modifier.width(6.dp)); Words(bytes(s.size), Modifier.padding(end = 6.dp), color = t.soft, size = 12.sp, lines = 1) }
                is Stage.Failed -> Words(if (s.password) "Has a password" else "Didn't work", Modifier.padding(end = 6.dp), color = t.some, size = 12.sp, lines = 1, bold = true)
                is Stage.LeftAlone -> Words("Left alone", Modifier.padding(end = 6.dp), color = t.soft, size = 12.sp, lines = 1)
                is Stage.Stopped -> Words("Stopped", Modifier.padding(end = 6.dp), color = t.soft, size = 12.sp, lines = 1)
            }
        }
        if (s is Stage.Working && s.began) {
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth().padding(end = 6.dp).height(2.dp).drawBehind {
                drawRect(t.line)
                drawRect(t.light, Offset.Zero, Size(size.width * (s.part ?: 0.04f), size.height))
            })
        }
    }
}

/** How far everything is, from 0 to 1. */
private fun part(d: Desk): Float {
    val all = d.groups.flatMap { g -> g.album?.let(::listOf) ?: g.entries.filter { it.stage !is Stage.Waiting } }
    if (all.isEmpty()) return 0f
    return all.sumOf { e -> when (val s = e.stage) { is Stage.Working -> (s.part ?: 0f).toDouble(); else -> 1.0 } }.toFloat() / all.size
}

@Composable
private fun Middle(d: Desk, modifier: Modifier) {
    val t = LocalTone.current
    val part by remember(d) { derivedStateOf { part(d) } }
    val lit by animateFloatAsState(if (d.converting) part.coerceAtLeast(0.03f) else if (d.finished) 1f else 0f, tween(320))
    val glow by animateFloatAsState(if (d.converting || d.finished) 1f else if (d.ready) 0.55f else 0f, tween(320))
    val n = d.groups.filter { it.target != null }.sumOf { if (it.joins) 1 else it.entries.size }
    Column(modifier, Arrangement.Center, Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            Rays(Modifier.fillMaxWidth().height(236.dp), 210f, glow, 5)
            Lens(Modifier.size(82.dp, 218.dp), lit, if (d.converting) 1f else 0f)
            if (d.converting) Words("${(part * 100).toInt()}%", title = true, size = 19.sp, color = if (lit > 0.55f) Color(0xFF17121F) else t.ink)
            if (d.ready && !d.finished) Box(Modifier.size(82.dp, 218.dp).press(41.dp, label = "Convert", act = { d.convert() }))
        }
        Spacer(Modifier.height(16.dp))
        when {
            d.converting -> Push("Stop", act = d::stop)
            d.finished -> Push("Start again", main = true, act = d::clear)
            else -> Push(if (n > 1) "Convert ${"%,d".format(n)}" else "Convert", main = d.ready, enabled = d.ready) { d.convert() }
        }
    }
}

// ---------------------------------------------------------------- Choosing a format

@Composable
private fun Targets(d: Desk, g: Group, startAll: Boolean) {
    val t = LocalTone.current
    var all by remember { mutableStateOf(startAll) }
    val offers = g.offers
    when {
        offers == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Words("Looking inside", color = t.soft) }
        offers.isEmpty() -> Trouble(d, g)
        all -> AllFormats(g, offers, { all = false }) { d.choose(g, it); all = false }
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.Center) {
            // Whatever was chosen from the long list stays in sight.
            val shown = (listOfNotNull(g.offer.takeIf { o -> o != null && g.first.none { it.format === o.format } }) + g.first).take(4)
            shown.chunked(2).forEach { pair ->
                Row(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
                    pair.forEach { o -> Tile(o, o.format === g.target, Modifier.weight(1f)) { d.choose(g, o.format) } }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (offers.size > shown.size) Push("All ${offers.size} formats", Modifier.fillMaxWidth()) { all = true }
            if (g.kind == Kind.Image) Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Switch(g.cutout, "Remove the background") { d.cutout(g, it) }
                Spacer(Modifier.width(10.dp))
                Words(if (g.entries.size == 1) "Remove the background" else "Remove the backgrounds", size = 14.sp, bold = true)
            }
            Spacer(Modifier.height(18.dp))
            g.offer?.let { o ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LossMark(o.fidelity.loss, 12.dp)
                    Spacer(Modifier.width(8.dp))
                    Words(o.fidelity.loss.title, bold = true, color = t.of(o.fidelity.loss))
                }
                for (n in o.fidelity.notes.ifEmpty { listOf(when (o.fidelity.loss) { Loss.None -> "Everything in the original is in the new file too"; Loss.Little -> "You won't see or hear a difference"; Loss.Some -> "Some things can't be kept in ${o.format.name}" }) })
                    Words(n, Modifier.padding(top = 4.dp), color = t.soft, size = 14.sp)
            }
            if (g.canJoin) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (g.target?.id == "pdf") {
                    Switch(g.together, "All in one PDF") { g.together = it }
                    Spacer(Modifier.width(10.dp))
                }
                Words(if (g.joins) "All ${g.entries.size} pictures go into one ${if (g.target?.id == "pdf") "PDF" else "comic"}, in this order" else "Each picture gets its own PDF", size = 14.sp)
            }
        }
    }
}

@Composable
private fun Tile(o: Offer, on: Boolean, modifier: Modifier, pick: () -> Unit) {
    val t = LocalTone.current
    Column(
        modifier.height(104.dp).press(22.dp, if (on) t.light else t.card, if (on) 0.95f else 0.34f, role = Role.RadioButton, act = pick).padding(horizontal = 18.dp, vertical = 14.dp),
        Arrangement.SpaceBetween,
    ) {
        Words(o.format.name, title = true, size = 21.sp, color = if (on) t.onLight else t.ink, lines = 1)
        Words(o.format.says, size = 13.sp, color = if (on) t.onLight.copy(alpha = 0.82f) else t.soft, lines = 2, height = 1.25f)
    }
}

@Composable
private fun AllFormats(g: Group, offers: List<Offer>, back: () -> Unit, pick: (Format) -> Unit) {
    val t = LocalTone.current
    var search by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val found = remember(search, offers) {
        val s = search.trim().lowercase().removePrefix(".")
        offers.filter { o -> s.isEmpty() || s in o.format.name.lowercase() || o.format.endings.any { it.startsWith(s) } || s in o.format.says.lowercase() }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(search, "Search ${offers.size} formats", Modifier.weight(1f), done = { found.firstOrNull()?.let { pick(it.format) } }) { search = it }
            Link("Back", color = t.soft, act = back)
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.weight(1f).glass(22.dp, t.card, 0.4f)) {
            LazyColumn(state = list, contentPadding = PaddingValues(8.dp)) {
                if (found.isEmpty()) item { Words("Nothing here is called that", Modifier.padding(12.dp), color = t.soft) }
                val kinds = found.groupBy { it.format.kind }.toList().sortedBy { (k, _) -> if (k == g.kind) -1 else k.ordinal }
                for ((kind, some) in kinds) {
                    if (kinds.size > 1) item(key = kind) { Words(if (g.kind == Kind.Video && kind == Kind.Audio) "Just the sound" else if (g.kind == Kind.Video && kind == Kind.Subtitles) "Just the subtitles" else kind.title, Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp), title = true, size = 16.sp) }
                    items(some, key = { it.format.id }) { o ->
                        Row(Modifier.fillMaxWidth().press(12.dp, if (o.format === g.target) t.ink.copy(alpha = 0.13f) else Color.Transparent, role = Role.RadioButton) { pick(o.format) }.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Words(o.format.name, Modifier.width(118.dp), bold = true, lines = 1)
                            Words(o.format.says, Modifier.weight(1f), color = t.soft, size = 13.sp, lines = 1)
                            Spacer(Modifier.width(8.dp))
                            LossMark(o.fidelity.loss)
                        }
                    }
                }
                item { Row(Modifier.padding(12.dp), Arrangement.spacedBy(14.dp)) { Loss.entries.forEach { l -> Row(verticalAlignment = Alignment.CenterVertically) { LossMark(l); Spacer(Modifier.width(6.dp)); Words(l.title, size = 12.sp, color = t.soft) } } } }
            }
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 14.dp), style = bar())
        }
    }
}

@Composable
private fun Trouble(d: Desk, g: Group) {
    val t = LocalTone.current
    val s = g.trouble ?: return
    Column(Modifier.fillMaxSize(), Arrangement.Center) {
        Words(s.why, title = true, size = 20.sp)
        if (s.password) Password(d, g) else Words("Take it off the list to carry on without it.", Modifier.padding(top = 6.dp), color = t.soft)
    }
}

@Composable
private fun Password(d: Desk, g: Group) {
    var word by remember { mutableStateOf("") }
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(word, "Password", Modifier.width(200.dp), secret = true, done = { if (word.isNotEmpty()) d.password(g, word) }) { word = it }
        Spacer(Modifier.width(8.dp))
        Push("Unlock", main = true, enabled = word.isNotEmpty()) { d.password(g, word) }
    }
}

// ---------------------------------------------------------------- How it went

@Composable
private fun Results(d: Desk, act: Actions) {
    val t = LocalTone.current
    val all = d.groups.flatMap { g -> (g.album?.let(::listOf) ?: g.entries.toList()).map { g to it } }.filter { it.second.stage !is Stage.Waiting }
    val done = all.mapNotNull { it.second.stage as? Stage.Done }
    val failed = all.filter { it.second.stage is Stage.Failed }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.Center) {
        if (d.converting) {
            Words(if (all.size == 1) "Converting" else "${"%,d".format(done.size)} of ${"%,d".format(all.size)} done", title = true, size = 26.sp)
            val now = all.map { it.second }.filter { (it.stage as? Stage.Working)?.began == true }.take(3)
            for (e in now) Words("${(e.stage as Stage.Working).doing}: ${e.file.name}", Modifier.padding(top = 6.dp), color = t.soft, lines = 1)
        } else {
            Words(when {
                done.isEmpty() && failed.isEmpty() -> "Nothing was converted"
                done.isEmpty() -> "That didn't work"
                all.size == 1 -> done.first().file.name
                else -> "${many(done.size, "file")} ready"
            }, title = true, size = 26.sp, lines = 3)
            if (done.isNotEmpty()) {
                val was = all.filter { it.second.stage is Stage.Done }.sumOf { (g, e) -> if (e === g.album) g.entries.sumOf { it.size } else e.size }
                Words("${bytes(was)} became ${bytes(done.sumOf { it.size })}", Modifier.padding(top = 6.dp), color = t.soft)
                Spacer(Modifier.height(12.dp))
                for (l in Loss.entries) done.count { it.fidelity.loss == l }.takeIf { it > 0 }?.let { n ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { LossMark(l, 12.dp); Spacer(Modifier.width(8.dp)); Words(if (all.size == 1) l.title else "%,d ${if (l == Loss.Some) "with some loss" else l.title.lowercase()}".format(n), bold = true, color = t.of(l)) }
                }
                if (done.size == 1) Preview(done.first().file)
                if (done.size == 1) done.first().fidelity.notes.forEach { Words(it, Modifier.padding(top = 4.dp), color = t.soft) }
                Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(10.dp)) {
                    if (done.size == 1) Push("Open") { act.open(done.first().file) }
                    Push("Show in folder") { act.show(done.first().file) }
                }
            }
        }
        if (failed.isNotEmpty() && !d.converting) {
            Spacer(Modifier.height(20.dp))
            if (done.isNotEmpty()) Words("${many(failed.size, "file")} didn't work", title = true, size = 17.sp)
            for ((_, e) in failed.filter { !(it.second.stage as Stage.Failed).password }.take(20)) {
                val s = e.stage as Stage.Failed
                Column(Modifier.padding(top = 8.dp)) {
                    Words(e.file.name, bold = true, lines = 1)
                    Words(s.why, color = t.soft)
                    if (s.detail != null) Link("Copy the details", Modifier.offset(x = (-8).dp)) { act.copy("Convex ${System.getProperty("convex.version")}\n${e.file.name}\n${s.why}\n${s.detail}") }
                }
            }
            for (g in failed.filter { (it.second.stage as Stage.Failed).password }.map { it.first }.distinct()) {
                val n = g.entries.count { (it.stage as? Stage.Failed)?.password == true }
                val wrong = g.entries.any { (it.stage as? Stage.Failed)?.let { s -> s.password && "right" in s.why } == true }
                Words(if (wrong) "That password isn't right" else if (n == 1) "This file has a password" else "$n files have a password", Modifier.padding(top = 8.dp), bold = true)
                Password(d, g)
            }
        }
        if (!d.converting) Link("Make something else from the same files", Modifier.offset(x = (-8).dp).padding(top = 14.dp), act = d::again)
    }
}

/** A look at a finished picture. Whatever is see-through shows the squares behind it. */
@Composable
private fun Preview(f: File) {
    val t = LocalTone.current
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f) {
        value = if (f.extension.lowercase() !in setOf("png", "jpg", "webp") || f.length() > 60_000_000) null
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { small(f) }.getOrNull() }
    }
    val p = picture ?: return
    Canvas(Modifier.padding(top = 14.dp).heightIn(max = 190.dp).aspectRatio(p.width.toFloat() / p.height, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(14.dp))) {
        val s = 9.dp.toPx()
        drawRect(if (t.dark) Color(0xFF3A3344) else Color(0xFFFFFFFF))
        for (y in 0..(size.height / s).toInt()) for (x in 0..(size.width / s).toInt()) if ((x + y) % 2 == 0) drawRect(if (t.dark) Color(0xFF4B4357) else Color(0xFFE2DCEB), Offset(x * s, y * s), Size(s, s))
        drawImage(p, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

/** Made small before it's drawn, so that a huge photo doesn't stay in memory. */
private fun small(f: File): androidx.compose.ui.graphics.ImageBitmap = org.jetbrains.skia.Image.makeFromEncoded(f.readBytes()).use { i ->
    val k = minOf(1f, 760f / maxOf(i.width, i.height))
    val w = (i.width * k).toInt().coerceAtLeast(1)
    val h = (i.height * k).toInt().coerceAtLeast(1)
    val to = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(w, h) }
    i.scalePixels(to.peekPixels()!!, org.jetbrains.skia.FilterMipmap(org.jetbrains.skia.FilterMode.LINEAR, org.jetbrains.skia.MipmapMode.LINEAR), false)
    to.setImmutable()
    to.asComposeImageBitmap()
}

// ---------------------------------------------------------------- Watched folders

@Composable
private fun Folders(d: Desk, act: Actions) {
    val t = LocalTone.current
    val rules = d.settings.rules
    fun set(r: Rule, now: Rule?) = d.change(d.settings.copy(rules = d.settings.rules.mapNotNull { if (it.id == r.id) now else it }))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).widthIn(max = 760.dp)) {
        Words("Watched folders", title = true, size = 28.sp)
        Words("Drop a file into one of these folders and it converts by itself, into a folder inside called Converted. Files that were there before you started watching are left alone.", Modifier.padding(top = 8.dp, bottom = 18.dp).widthIn(max = 600.dp), color = t.soft)
        for (r in rules) key(r.id) {
            val tally = d.watch.tallies[r.id] ?: Tally()
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).glass(22.dp, t.card, 0.4f).padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Words(r.folder.path.split('\\', '/').last { it.isNotEmpty() }, title = true, size = 18.sp, lines = 1)
                        Words(r.folder.path, color = t.soft, size = 13.sp, lines = 1)
                    }
                    Link("Open") { act.open(r.folder) }
                    Switch(r.on, "Watch ${r.folder.name}") { set(r, r.copy(on = it)) }
                    Spacer(Modifier.width(6.dp))
                    Cross("Stop watching ${r.folder.name}") { set(r, null) }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Drop(r.kind.title, Kind.entries.filter { targets(it).isNotEmpty() }, { it.title }) { set(r, r.copy(kind = it, target = targets(it).first().id)) }
                    Words("become", Modifier.padding(horizontal = 10.dp), color = t.soft)
                    Drop(Formats[r.target].name, targets(r.kind), { it.name }) { set(r, r.copy(target = it.id)) }
                    Spacer(Modifier.width(10.dp))
                    Drop(r.quality.title, Quality.entries, { it.title }) { set(r, r.copy(quality = it)) }
                }
                val says = when { !r.on -> "Paused"; tally.busy > 0 -> "Converting ${tally.busy}"; tally.done > 0 -> "${many(tally.done, "file")} converted since Convex was opened"; else -> "Waiting for files" }
                Words(says, Modifier.padding(top = 10.dp), color = t.soft, size = 13.sp)
                tally.trouble?.let { Words(it, Modifier.padding(top = 2.dp), color = t.some, size = 13.sp, lines = 2) }
            }
        }
        Push(if (rules.isEmpty()) "Watch a folder" else "Watch another folder", main = rules.isEmpty()) {
            act.pickFolder("Watch this folder") { f -> d.change(d.settings.copy(rules = d.settings.rules + Rule(f, Kind.Image, "jpg"))) }
        }
        if (rules.isNotEmpty() && d.startupPossible) Row(Modifier.padding(top = 22.dp, bottom = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            Switch(d.startsWithWindows, "Start with Windows", d::startWithWindows)
            Spacer(Modifier.width(12.dp))
            Column {
                Words("Start with Windows", bold = true)
                Words("Folders are only watched while Convex is running. It waits quietly by the clock.", color = t.soft, size = 13.sp)
            }
        }
    }
}

/** What each kind can always become, whichever file it is. */
private fun targets(k: Kind): List<Format> = when (k) {
    Kind.Image -> Formats.all.filter { it.writes && it.kind == Kind.Image && it.id != "svg-pages" } + Formats["pdf"]
    Kind.Video -> Formats.all.filter { it.writes && (it.kind == Kind.Video || it.kind == Kind.Audio) }
    Kind.Ebook -> Formats.all.filter { it.writes && it.kind == Kind.Ebook } + Formats["pdf"]
    Kind.Document -> listOf(Formats["pdf"]) + Formats.all.filter { it.writes && it.kind == Kind.Document && it.id != "pdf" } + Formats["epub"]
    Kind.Sheet, Kind.Slides -> Formats.all.filter { it.writes && it.kind == k } + Formats["pdf"]
    Kind.Data -> Formats.all.filter { it.writes && it.kind == Kind.Data } + Formats["xlsx"] + Formats["csv"]
    Kind.Comic -> Formats.all.filter { it.writes && it.kind == Kind.Comic } + Formats["pdf"] + Formats["epub"]
    else -> Formats.all.filter { it.writes && it.kind == k }
}

@Composable
private fun <T> Drop(now: String, all: List<T>, name: (T) -> String, pick: (T) -> Unit) {
    val t = LocalTone.current
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.height(34.dp).press(17.dp, t.raised, 0.5f) { open = true }.padding(start = 14.dp, end = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(now, bold = true, lines = 1)
            Spacer(Modifier.width(8.dp))
            Canvas(Modifier.size(9.dp, 6.dp)) {
                drawLine(t.soft, Offset(0f, 0f), Offset(size.width / 2, size.height), 1.6.dp.toPx())
                drawLine(t.soft, Offset(size.width, 0f), Offset(size.width / 2, size.height), 1.6.dp.toPx())
            }
        }
        if (open) androidx.compose.ui.window.Popup(onDismissRequest = { open = false }, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
            val list = rememberLazyListState()
            Box(Modifier.width(210.dp).heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)).background(t.raised).border(1.dp, t.line, RoundedCornerShape(12.dp))) {
                LazyColumn(Modifier.padding(5.dp), list) {
                    items(all) { x -> Box(Modifier.fillMaxWidth().press { open = false; pick(x) }.padding(horizontal = 10.dp, vertical = 7.dp)) { Words(name(x), lines = 1) } }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
private fun SettingsPage(d: Desk, act: Actions, version: String) {
    val t = LocalTone.current
    val s = d.settings
    @Composable fun Line(title: String, says: String, what: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 24.dp)) { Words(title, bold = true, size = 15.sp); Words(says, color = t.soft, size = 13.sp) }
        what()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).widthIn(max = 760.dp)) {
        Words("Settings", Modifier.padding(bottom = 10.dp), title = true, size = 28.sp)
        Line("Quality", s.quality.says) { Choose(Quality.entries, s.quality, { it.title }, !d.converting) { d.change(s.copy(quality = it)) } }
        Line("Where to save", s.saveIn?.path ?: "Beside the originals") {
            if (s.saveIn != null) Link("Beside the originals", color = t.soft) { d.change(s.copy(saveIn = null)) }
            Push("Choose a folder") { act.pickFolder("Save everything in") { d.change(d.settings.copy(saveIn = it)) } }
        }
        if (d.menuPossible) Line("Right-click menu", "Convert files straight from File Explorer. On Windows 11 it's under Show more options.") { Switch(s.menu, "Right-click menu") { d.change(s.copy(menu = it)) } }
        if (d.card) Line("Use the graphics card for videos", "Many times faster. Files come out a little bigger for the same quality.") { Switch(s.graphicsCard, "Use the graphics card") { d.change(s.copy(graphicsCard = it)) } }
        if (d.startupPossible) Line("Start with Windows", "Waits quietly by the clock, for watched folders") { Switch(d.startsWithWindows, "Start with Windows", d::startWithWindows) }
        Line("Glow", if (s.glow in Glows) s.glow else OWN) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (name in Glows.keys + OWN) {
                    val c = glow(name, s.hue)
                    Box(Modifier.size(34.dp).press(17.dp, Color.Transparent, label = name, role = Role.RadioButton) { d.change(s.copy(glow = name)) }.drawBehind {
                        val r = size.width / 2
                        drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(if (name == OWN) (0..6).map { Color.hsv(it * 60f % 360f, 0.7f, 1f) } else c + c[0]), r * 0.68f)
                        if (name == s.glow) drawCircle(t.ink, r - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    })
                }
            }
        }
        if (s.glow == OWN) Line("Your own colour", "Slide to pick") { Hue(s.hue) { d.change(d.settings.copy(hue = it)) } }
        Line("Moving light", "Lets the light behind the glass drift. It stops by itself when you're not using Convex.") { Switch(s.drifts, "Moving light") { d.change(s.copy(drifts = it)) } }
        Line("Theme", "Light or dark") { Choose(Theme.entries, s.theme, { it.title }) { d.change(s.copy(theme = it)) } }
        Words("Everything happens on this computer. Convex never goes online and never sends anything anywhere.", Modifier.padding(top = 18.dp), color = t.soft, size = 13.sp)
        Words("Convex $version, built on FFmpeg, ImageMagick, LibreOffice, Calibre, Pandoc, 7-Zip, ExifTool, libjxl, MuPDF, Tesseract, BiRefNet and Python. They're all inside, so nothing else needs installing. Their licences are in Convex's folder.", Modifier.padding(top = 6.dp, bottom = 28.dp), color = t.soft, size = 13.sp)
    }
}

@Composable
private fun Hue(now: Float, set: (Float) -> Unit) {
    val ink = LocalTone.current.ink
    val to by rememberUpdatedState(set)
    Canvas(
        Modifier.size(240.dp, 26.dp).pointerInput(Unit) { detectTapGestures { to((it.x / size.width * 360f).coerceIn(0f, 360f)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> to((c.position.x / size.width * 360f).coerceIn(0f, 360f)) } },
    ) {
        val r = size.height / 2
        drawRoundRect(androidx.compose.ui.graphics.Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.75f, 1f) }), Offset(0f, r * 0.55f), Size(size.width, r * 0.9f), androidx.compose.ui.geometry.CornerRadius(r))
        val x = r + (size.width - 2 * r) * now / 360f
        drawCircle(ink, r, Offset(x, r))
        drawCircle(Color.hsv(now % 360f, 0.8f, 1f), r * 0.72f, Offset(x, r))
    }
}
