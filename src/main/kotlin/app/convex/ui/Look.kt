package app.convex.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.convex.core.Loss

/** The same colours as Filex. [light] is the glow, made easy enough to read on this background. */
@Immutable
class Tone(val back: Color, val card: Color, val raised: Color, val ink: Color, val soft: Color, val line: Color, val light: Color, val onLight: Color, val none: Color, val little: Color, val some: Color, val dark: Boolean) {
    fun of(l: Loss) = when (l) { Loss.None -> none; Loss.Little -> little; Loss.Some -> some }

    companion object {
        fun of(dark: Boolean, glow: List<Color>): Tone {
            val ink = if (dark) Color(0xFFF5F1FA) else Color(0xFF17121F)
            // Bright enough on dark, and deep enough on light, whichever glow was picked.
            var light = if (dark) lerp(glow[1], glow[0], 0.35f) else glow[0]
            val on = if (dark) Color(0xFF2A2036) else Color(0xFFE9E4F1)
            repeat(20) { if (contrast(light, on) < 5f) light = lerp(light, if (dark) Color.White else Color.Black, 0.08f) }
            return if (dark) Tone(
                back = Color(0xFF0C0911), card = Color(0xFF1B1524), raised = Color(0xFF2A2235), ink = ink, soft = Color(0xFFC0B8CC), line = Color(0xFF453A55),
                light = light, onLight = Color(0xFF17121F), none = Color(0xFF74E8B6), little = Color(0xFF9AD0FF), some = Color(0xFFFFB08F), dark = true,
            ) else Tone(
                back = Color(0xFFF2EFF7), card = Color(0xFFFFFFFF), raised = Color(0xFFFFFFFF), ink = ink, soft = Color(0xFF4D465A), line = Color(0xFFCFC6DD),
                light = light, onLight = Color(0xFFFFFFFF), none = Color(0xFF07693F), little = Color(0xFF145A91), some = Color(0xFF96370F), dark = false,
            )
        }

        fun contrast(a: Color, b: Color): Float { val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f; return maxOf(x, y) / minOf(x, y) }
    }
}

/** The glows from Filex. Four colours each. */
val Glows = linkedMapOf(
    "Ember" to listOf(Color(0xFFFF6A3D), Color(0xFFFFC163), Color(0xFFFF3F7F), Color(0xFFB04CFF)),
    "Ocean" to listOf(Color(0xFF2F8BFF), Color(0xFF4FE3FF), Color(0xFF3B5BFF), Color(0xFF35F0C0)),
    "Aurora" to listOf(Color(0xFF3DF58C), Color(0xFF4FE0FF), Color(0xFFA7FF5C), Color(0xFF7A6BFF)),
    "Grape" to listOf(Color(0xFF8B4DFF), Color(0xFFE05CFF), Color(0xFF5566FF), Color(0xFFFF6FD0)),
    "Candy" to listOf(Color(0xFFFF5FA8), Color(0xFFFFB3D9), Color(0xFFFF7A6B), Color(0xFF8FD3FF)),
    "Gold" to listOf(Color(0xFFFFB52E), Color(0xFFFFE28A), Color(0xFFFF8A2B), Color(0xFFFFD04F)),
)
const val OWN = "Your own"

fun glow(name: String, hue: Float): List<Color> = if (name == OWN) listOf(0f, 28f, -22f, 52f).mapIndexed { i, d ->
    Color.hsv((hue + d + 360f) % 360f, if (i == 1) 0.62f else 0.82f, 1f)
} else Glows[name] ?: Glows.getValue("Ember")

val LocalTone = staticCompositionLocalOf { Tone.of(true, Glows.getValue("Ember")) }

object Type {
    private fun file(name: String) = "fonts/$name.ttf"
    val title = FontFamily(Font(file("bricolage-grotesque-600"), FontWeight.SemiBold))
    val body = FontFamily(Font(file("hanken-grotesk-400"), FontWeight.Normal), Font(file("hanken-grotesk-600"), FontWeight.SemiBold))
}

@Composable
fun Words(
    text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp, color: Color = LocalTone.current.ink, bold: Boolean = false, title: Boolean = false,
    lines: Int = Int.MAX_VALUE, height: Float = 1.4f, middle: Boolean = false,
) = BasicText(
    text, modifier, maxLines = lines, overflow = TextOverflow.Ellipsis,
    style = TextStyle(color = color, fontSize = size, lineHeight = size * (if (title) 1.12f else height), fontFamily = if (title) Type.title else Type.body, fontWeight = if (bold || title) FontWeight.SemiBold else FontWeight.Normal, textAlign = if (middle) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start),
)

/**
 * Anything that can be pressed, with the mouse or the keyboard. With [glass] it's a plate that has [fill] mixed in,
 * which gives a little under the finger. Without, it only lights up.
 */
@Composable
fun Modifier.press(radius: Dp = 8.dp, fill: Color = Color.Transparent, glass: Float? = null, enabled: Boolean = true, label: String? = null, role: Role = Role.Button, act: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val tone = LocalTone.current
    val shape = RoundedCornerShape(radius)
    val over by androidx.compose.animation.core.animateFloatAsState(if (hovered && enabled) 1f else 0f)
    val give by androidx.compose.animation.core.animateFloatAsState(if (pressed && glass != null) 0.97f else 1f, androidx.compose.animation.core.spring(0.55f, 700f))
    val plate = if (glass != null) Modifier.glass(radius, fill, glass, bend = 30.dp) else Modifier.clip(shape).background(fill)
    return this.graphicsLayer { scaleX = give; scaleY = give }.then(plate).clip(shape)
        .drawBehind { if (over > 0f) drawRect(tone.ink.copy(alpha = 0.09f * over)) }
        .then(if (focused) Modifier.border(2.dp, tone.light, shape) else Modifier)
        .hoverable(source, enabled).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(source, null, enabled, role = role, onClick = act)
}

@Composable
fun Push(text: String, modifier: Modifier = Modifier, main: Boolean = false, enabled: Boolean = true, act: () -> Unit) {
    val t = LocalTone.current
    Box(
        modifier.height(38.dp).press(19.dp, if (main) t.light else t.raised, if (main) 0.95f else 0.36f, enabled = enabled, act = act).padding(horizontal = 18.dp),
        Alignment.Center,
    ) { Words(text, color = if (main) t.onLight else t.ink, bold = true, lines = 1) }
}

/** Words that do something. */
@Composable
fun Link(text: String, modifier: Modifier = Modifier, color: Color = LocalTone.current.light, act: () -> Unit) =
    Box(modifier.press(act = act).padding(horizontal = 8.dp, vertical = 5.dp)) { Words(text, color = color, bold = true, lines = 1, size = 13.sp) }

@Composable
fun Cross(label: String, act: () -> Unit) {
    val soft = LocalTone.current.soft
    Box(Modifier.size(26.dp).press(13.dp, label = label, act = act).drawBehind {
        val a = size.width * 0.36f
        val b = size.width * 0.64f
        drawLine(soft, Offset(a, a), Offset(b, b), 1.6.dp.toPx(), StrokeCap.Round)
        drawLine(soft, Offset(b, a), Offset(a, b), 1.6.dp.toPx(), StrokeCap.Round)
    })
}

@Composable
fun <T> Choose(all: List<T>, now: T, name: (T) -> String, enabled: Boolean = true, pick: (T) -> Unit) {
    val t = LocalTone.current
    Row(Modifier.glass(17.dp, t.card, 0.5f, bend = 24.dp).padding(3.dp)) {
        for (x in all) Box(Modifier.height(28.dp).press(14.dp, if (x == now) t.ink.copy(alpha = 0.16f) else Color.Transparent, enabled = enabled, role = Role.RadioButton) { pick(x) }.padding(horizontal = 14.dp), Alignment.Center) {
            Words(name(x), size = 13.sp, bold = x == now, color = if (x == now) t.ink else t.soft, lines = 1)
        }
    }
}

@Composable
fun Switch(on: Boolean, label: String, set: (Boolean) -> Unit) {
    val t = LocalTone.current
    val fill by animateColorAsState(if (on) t.light else t.line)
    val knob by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f)
    Box(Modifier.size(44.dp, 26.dp).press(13.dp, fill, 0.88f, label = label, role = Role.Switch) { set(!on) }.drawBehind {
        val r = size.height / 2
        drawCircle(if (on) t.onLight else t.soft, r * 0.68f, Offset(r + (size.width - r * 2) * knob, r))
    })
}

@Composable
fun Field(text: String, hint: String, modifier: Modifier = Modifier, secret: Boolean = false, done: () -> Unit = {}, change: (String) -> Unit) {
    val t = LocalTone.current
    BasicTextField(
        text, change, modifier.height(38.dp), singleLine = true, cursorBrush = SolidColor(t.light),
        textStyle = TextStyle(t.ink, 14.sp, fontFamily = Type.body), visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize().glass(19.dp, t.raised, 0.6f, bend = 24.dp).padding(horizontal = 16.dp), Alignment.CenterStart) {
                if (text.isEmpty()) Words(hint, color = t.soft, lines = 1)
                inner()
            }
        },
    )
}

/** How much is lost, as a mark that doesn't depend on telling colours apart: full, nearly full, or half full. */
@Composable
fun LossMark(l: Loss, size: Dp = 10.dp) {
    val c = LocalTone.current.of(l)
    Box(Modifier.size(size).drawBehind {
        val r = this.size.width / 2
        drawCircle(c, r - 0.8.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
        val part = when (l) { Loss.None -> 1f; Loss.Little -> 0.72f; Loss.Some -> 0.4f }
        clipRectFrom(1f - part) { drawCircle(c, r - 0.8.dp.toPx()) }
    })
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.clipRectFrom(top: Float, what: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipRect(0f, size.height * top, size.width, size.height)
    what()
    drawContext.canvas.restore()
}

fun bytes(n: Long): String = when {
    n < 1000 -> "$n bytes"
    n < 1_000_000 -> "${n / 1000} KB"
    n < 1_000_000_000 -> "%.1f MB".format(n / 1e6)
    else -> "%.2f GB".format(n / 1e9)
}

fun many(n: Int, one: String, more: String = "${one}s") = if (n == 1) "1 $one" else "%,d $more".format(n)
