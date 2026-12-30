package app.convex.app

import app.convex.core.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Properties
import java.util.UUID

enum class Theme(val title: String) { Auto("Like Windows"), Light("Light"), Dark("Dark") }

/** Whatever lands in [folder] and is a [kind] becomes a [target], in a folder of its own inside. */
data class Rule(val folder: File, val kind: Kind, val target: String, val quality: Quality = Quality.Best, val on: Boolean = true, val id: String = UUID.randomUUID().toString()) {
    val into get() = File(folder, "Converted")
}

data class Settings(
    val theme: Theme = Theme.Auto,
    /** The colours of the light, by the names that Filex gives them, or a hue of your own. */
    val glow: String = "Ember",
    val hue: Float = 200f,
    /** Whether the light behind the glass drifts. */
    val drifts: Boolean = true,
    val quality: Quality = Quality.Best,
    /** Where results go, or null for right beside the originals. */
    val saveIn: File? = null,
    val graphicsCard: Boolean = false,
    val menu: Boolean = true,
    val rules: List<Rule> = emptyList(),
    /** What was chosen last time for each kind. */
    val last: Map<Kind, String> = emptyMap(),
    val saidItStays: Boolean = false,
)

/** Keeps the settings in one small file on this computer. */
class Store(private val home: File) {
    private val file = File(home, "settings.properties")

    fun load(): Settings {
        val p = Properties()
        runCatching { file.reader().use(p::load) }
        fun on(k: String, or: Boolean) = p.getProperty(k)?.toBoolean() ?: or
        return Settings(
            theme = Theme.entries.find { it.name == p["theme"] } ?: Theme.Auto,
            glow = p.getProperty("glow") ?: "Ember", hue = p.getProperty("hue")?.toFloatOrNull()?.coerceIn(0f, 360f) ?: 200f, drifts = on("drifts", true),
            quality = Quality.entries.find { it.name == p["quality"] } ?: Quality.Best,
            saveIn = p.getProperty("saveIn")?.ifEmpty { null }?.let(::File),
            graphicsCard = on("graphicsCard", false), menu = on("menu", true), saidItStays = on("saidItStays", false),
            rules = runCatching {
                JSONArray(p.getProperty("rules", "[]")).map { o ->
                    o as JSONObject
                    Rule(File(o.getString("folder")), Kind.valueOf(o.getString("kind")), o.getString("target"), Quality.valueOf(o.getString("quality")), o.getBoolean("on"), o.getString("id"))
                }.filter { Formats.find(it.target) != null }
            }.getOrDefault(emptyList()),
            last = Kind.entries.mapNotNull { k -> p.getProperty("last.$k")?.let { k to it } }.toMap(),
        )
    }

    fun save(s: Settings) {
        val p = Properties()
        p["theme"] = s.theme.name
        p["glow"] = s.glow
        p["hue"] = "${s.hue}"
        p["drifts"] = "${s.drifts}"
        p["quality"] = s.quality.name
        p["saveIn"] = s.saveIn?.path ?: ""
        p["graphicsCard"] = "${s.graphicsCard}"
        p["menu"] = "${s.menu}"
        p["saidItStays"] = "${s.saidItStays}"
        p["rules"] = JSONArray(s.rules.map { JSONObject(mapOf("folder" to it.folder.path, "kind" to it.kind.name, "target" to it.target, "quality" to it.quality.name, "on" to it.on, "id" to it.id)) }).toString()
        s.last.forEach { (k, v) -> p["last.$k"] = v }
        // Written beside it first, so that a power cut can't leave half a file.
        val part = File(home, "settings.part")
        part.writer().use { p.store(it, null) }
        java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }
}
