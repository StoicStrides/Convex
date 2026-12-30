package app.convex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.convex.app.*
import app.convex.core.*
import app.convex.ui.*
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.swing.SwingUtilities

/** Draws the window in every state into build/screens, only when asked to with CONVEX_PICTURES=1. */
class WindowPictures {
    private val out = File("build/screens").apply { mkdirs() }
    private val home = File("build/screens-home")

    private fun save(name: String, w: Int, h: Int, density: Float = 1f, last: Int = 14, what: @androidx.compose.runtime.Composable () -> Unit) {
        val scene = ImageComposeScene(w, h, Density(density), content = what)
        for (t in 0..last) scene.render(t * 100_000_000L).close()
        scene.render((last + 1) * 100_000_000L).use { i -> File(out, "$name.png").writeBytes(i.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
        scene.close()
    }

    private fun desk(vararg g: Group, settings: Settings = Settings()): Desk = Desk(home, Converter(Tools(null), home), { it() }).also { d -> d.change(settings); d.groups.addAll(g) }

    private fun group(kind: Kind, target: String, facts: Facts, format: String, vararg names: Pair<String, Int>) = Group(kind).apply {
        for ((n, size) in names) entries += Entry(File(home, n).apply { parentFile.mkdirs(); java.io.RandomAccessFile(this, "rw").use { it.setLength(size * 1000L) } }, null)
        val s = Source(entries[0].file, Formats[format], facts)
        val plans = Planner.plans(s, Choices())
        offers = plans.map { Offer(it.target, it.fidelity) } + if (kind == Kind.Image) listOf(Offer(Formats["cbz"], Fidelity(Loss.None))) else emptyList()
        first = Planner.best(s, plans).map { b -> offers!!.first { it.format === b.target } }
        this.target = Formats[target]
    }

    private fun photos(target: String = "jpg") = group(Kind.Image, target, PictureFacts(4096, 3072, 10, false, 1, true, false, false, true), "heic",
        "IMG_2041.heic" to 4100, "IMG_2042.heic" to 3870, "IMG_2043.heic" to 5210, "IMG_2047.heic" to 4420, "Whitby at dusk, from the abbey steps.heic" to 6100, "IMG_2051.heic" to 3990)
    private fun notes() = group(Kind.Document, "pdf", NoFacts, "docx", "Dissertation draft 4.docx" to 830, "Reading list.docx" to 42)

    @Test fun draw() {
        assumeTrue(System.getenv("CONVEX_PICTURES") != null)
        SwingUtilities.invokeAndWait {
            home.deleteRecursively()
            fun shot(name: String, d: Desk, dark: Boolean = true, over: Boolean = false, page: Page = Page.Main, all: Boolean = false, w: Int = 1000, h: Int = 700) = save(name, w, h) { Screen(d, Actions(), over, "1.0.1", dark, true, page, all) }
            shot("1-empty", desk())
            shot("1-empty-over", desk(), dark = false, over = true)
            shot("2-photos", desk(photos()))
            shot("2-photos-light", desk(photos()), dark = false)
            shot("2-mixed-small", desk(photos("pdf"), notes()), w = 820, h = 560)
            shot("3-all", desk(photos()), all = true)
            val going = photos()
            fun flag(d: Desk) = Desk::class.java.getDeclaredMethod("setConverting", Boolean::class.java).apply { isAccessible = true }.invoke(d, true)
            going.entries.forEachIndexed { i, e -> e.stage = if (i < 2) Stage.Done(File("a"), Fidelity(Loss.entries[i]), 2_900_000) else if (i < 4) Stage.Working(0.3f * i, "Converting", true) else Stage.Working() }
            shot("4-going", desk(going).also(::flag))
            val done = photos()
            done.entries.forEachIndexed { i, e -> e.stage = when (i) { 5 -> Stage.Failed("This picture is damaged, or isn't really a HEIC", "x"); else -> Stage.Done(File("a.jpg"), Fidelity(if (i < 3) Loss.None else Loss.Little), 2_900_000) } }
            shot("5-done", desk(done))
            shot("5-done-light", desk(done), dark = false)
            val rules = listOf(Rule(File("C:\\Users\\me\\Pictures\\From phone"), Kind.Image, "jpg"), Rule(File("C:\\Users\\me\\Music\\To convert"), Kind.Audio, "flac", on = false))
            shot("6-folders", desk(settings = Settings(rules = rules)), page = Page.Folders)
            shot("7-settings", desk(settings = Settings(glow = "Ocean")), page = Page.Settings)
            shot("8-aurora", desk(photos(), settings = Settings(glow = "Aurora")))
        }
    }

    @Test fun icon() {
        assumeTrue(System.getenv("CONVEX_PICTURES") == "icon")
        SwingUtilities.invokeAndWait {
            for (n in listOf(256, 48, 32, 24, 16)) save("icon-$n", n, n, last = 0) {
                val sky = Sky(glow("Ember", 0f))
                val tone = Tone.of(true, sky.colors)
                androidx.compose.runtime.CompositionLocalProvider(LocalSky provides sky, LocalTone provides tone) {
                    val u = n.dp
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(u * 0.23f)).sky(sky, tone).background(Color(0x33FF6A3D)), androidx.compose.ui.Alignment.Center) {
                        if (n > 40) Rays(Modifier.fillMaxSize(), n * 0.78f, 1f, 5)
                        Lens(Modifier.size(u * (if (n > 40) 0.4f else 0.5f), u * 0.86f), 0.64f, if (n > 40) n / 90f else 0f)
                    }
                }
            }
        }
    }
}
