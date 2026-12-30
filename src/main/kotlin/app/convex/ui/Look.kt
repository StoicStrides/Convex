package app.convex.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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

/** The greens come from looking at thick glass edge-on, and the yellow is the light that goes through it. */
@Immutable
class Tone(val back: Color, val card: Color, val raised: Color, val ink: Color, val soft: Color, val line: Color, val light: Color, val onLight: Color, val none: Color, val little: Color, val some: Color, val dark: Boolean) {
    fun of(l: Loss) = when (l) { Loss.None -> none; Loss.Little -> little; Loss.Some -> some }
}

val DarkGlass = Tone(
    back = Color(0xFF0D1E1D), card = Color(0xFF152C2A), raised = Color(0xFF1E3B38), ink = Color(0xFFEFF7F3), soft = Color(0xFFA3BDB6), line = Color(0xFF2B4B47),
    light = Color(0xFFFFD27A), onLight = Color(0xFF2B1E02), none = Color(0xFF6FE0B2), little = Color(0xFF8FCBFF), some = Color(0xFFFFA583), dark = true,
)
val LightGlass = Tone(
    back = Color(0xFFE3EDEA), card = Color(0xFFF5F9F8), raised = Color(0xFFFFFFFF), ink = Color(0xFF0E2523), soft = Color(0xFF48625D), line = Color(0xFFC3D5D0),
    light = Color(0xFF0B5B53), onLight = Color(0xFFFFFFFF), none = Color(0xFF0A7650), little = Color(0xFF1C669F), some = Color(0xFFA9431B), dark = false,
)
val LocalTone = staticCompositionLocalOf { DarkGlass }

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

/** Anything that can be pressed, with the mouse or the keyboard. */
@Composable
fun Modifier.press(shape: RoundedCornerShape = RoundedCornerShape(8.dp), fill: Color = Color.Transparent, over: Color? = null, edge: BorderStroke? = null, enabled: Boolean = true, label: String? = null, role: Role = Role.Button, act: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val tone = LocalTone.current
    val now by animateColorAsState(if (hovered && enabled) over ?: (if (fill == Color.Transparent) tone.ink.copy(alpha = 0.07f) else fill) else fill)
    return this.clip(shape).background(now)
        .then(if (focused) Modifier.border(2.dp, tone.light, shape) else if (edge != null) Modifier.border(edge, shape) else Modifier)
        .hoverable(source, enabled).pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(source, null, enabled, role = role, onClick = act)
}

@Composable
fun Push(text: String, modifier: Modifier = Modifier, main: Boolean = false, enabled: Boolean = true, act: () -> Unit) {
    val t = LocalTone.current
    Box(
        modifier.height(38.dp).press(RoundedCornerShape(19.dp), if (main) t.light else t.raised, if (main) t.light.copy(alpha = 0.88f) else t.line, enabled = enabled, act = act).padding(horizontal = 18.dp),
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
    Box(Modifier.size(26.dp).press(RoundedCornerShape(13.dp), label = label, act = act).drawBehind {
        val a = size.width * 0.36f
        val b = size.width * 0.64f
        drawLine(soft, Offset(a, a), Offset(b, b), 1.6.dp.toPx(), StrokeCap.Round)
        drawLine(soft, Offset(b, a), Offset(a, b), 1.6.dp.toPx(), StrokeCap.Round)
    })
}

@Composable
fun <T> Choose(all: List<T>, now: T, name: (T) -> String, enabled: Boolean = true, pick: (T) -> Unit) {
    val t = LocalTone.current
    Row(Modifier.clip(RoundedCornerShape(17.dp)).background(t.card).padding(3.dp)) {
        for (x in all) Box(Modifier.height(28.dp).press(RoundedCornerShape(14.dp), if (x == now) t.line else Color.Transparent, enabled = enabled, role = Role.RadioButton) { pick(x) }.padding(horizontal = 14.dp), Alignment.Center) {
            Words(name(x), size = 13.sp, bold = x == now, color = if (x == now) t.ink else t.soft, lines = 1)
        }
    }
}

@Composable
fun Switch(on: Boolean, label: String, set: (Boolean) -> Unit) {
    val t = LocalTone.current
    val fill by animateColorAsState(if (on) t.light else t.line)
    val knob by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f)
    Box(Modifier.size(44.dp, 26.dp).press(RoundedCornerShape(13.dp), fill, fill, label = label, role = Role.Switch) { set(!on) }.drawBehind {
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
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(t.raised).padding(horizontal = 12.dp), Alignment.CenterStart) {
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
