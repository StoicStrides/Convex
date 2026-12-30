package app.convex.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/**
 * The light behind everything: four slow pools of colour. Because it's worked out and not painted, a piece of glass can
 * ask what it would look like from any other point, which is all that bending light is.
 */
private const val LIGHT = """
uniform float2 window;
uniform float time;
uniform float strength;
layout(color) uniform half4 back;
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 c3;

half3 behind(float2 p) {
    float m = min(window.x, window.y);
    float2 q = p / m;
    float2 r = window / m;
    float2 a = q - r * float2(0.14 + 0.09 * sin(time * 0.11), 0.30 + 0.16 * cos(time * 0.09));
    float2 b = q - r * float2(0.52 + 0.12 * sin(time * 0.08 + 2.0), 0.74 + 0.12 * cos(time * 0.12 + 1.0));
    float2 c = q - r * float2(0.88 + 0.08 * cos(time * 0.10 + 4.0), 0.22 + 0.14 * sin(time * 0.07));
    float2 d = q - r * float2(0.80 + 0.12 * sin(time * 0.06 + 1.0), 0.92 + 0.08 * cos(time * 0.11 + 3.0));
    half3 o = back.rgb;
    o = mix(o, c0.rgb, half(exp(-dot(a, a) * 5.5) * strength));
    o = mix(o, c2.rgb, half(exp(-dot(b, b) * 6.5) * strength * 0.85));
    o = mix(o, c3.rgb, half(exp(-dot(c, c) * 5.0) * strength));
    o = mix(o, c1.rgb, half(exp(-dot(d, d) * 7.5) * strength * 0.75));
    return o;
}

float grain(float2 p) { return (fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.012; }
"""

private const val SKY = LIGHT + """
half4 main(float2 p) { return half4(behind(p) + half(grain(p)), 1.0); }
"""

/** A piece of glass, either a rounded plate or a lens. Its rim bends what's behind it, each colour a little differently. */
private const val GLASS = LIGHT + """
uniform float2 at;
uniform float2 box;
uniform float radius;
uniform float unit;
uniform float lens;
uniform float bend;
uniform float amount;
uniform float lit;
uniform float slosh;
uniform float dark;
layout(color) uniform half4 tint;

float shape(float2 p) {
    p = p - box * 0.5;
    if (lens < 0.5) {
        float2 q = abs(p) - (box * 0.5 - radius);
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
    }
    // Where two circles overlap, with the points taken off.
    float o = 7.0 * unit;
    float a = box.x * 0.5 - o;
    float h = box.y * 0.5 - o;
    float r = (a * a + h * h) / (2.0 * a);
    float d = r - a;
    p = abs(p);
    float s = (p.y - h) * d > p.x * h ? length(p - float2(0.0, h)) : length(p - float2(-d, 0.0)) - r;
    return s - o;
}

half4 main(float2 p) {
    float d = -shape(p);
    if (d < -1.0) return half4(0.0);
    float2 e = float2(1.0, 0.0);
    float2 n = float2(shape(p + e.xy) - shape(p - e.xy), shape(p + e.yx) - shape(p - e.yx));
    n = n / max(length(n), 0.001);
    float bezel = (lens > 0.5 ? 26.0 : 15.0) * unit;
    float rise = clamp(1.0 - d / bezel, 0.0, 1.0);
    float2 off = -n * rise * rise * bend;
    if (lens > 0.5) off += (box * 0.5 - p) * 1.4;
    float2 w = p + at;
    half3 see = half3(behind(w + off * 0.82).r, behind(w + off).g, behind(w + off * 1.2).b);
    see = mix(see, tint.rgb, half(amount));
    if (lit > 0.001) {
        // The light inside is a liquid, with a surface that moves.
        float top = box.y * (1.0 - lit) - (lit > 0.995 ? 20.0 * unit : 0.0);
        top += slosh * unit * (2.6 * sin(p.x * 0.075 / unit + time * 2.6) + 1.5 * sin(p.x * 0.13 / unit - time * 3.7));
        float into = p.y - top;
        half3 glow = mix(c1.rgb, c0.rgb, half(clamp(p.y / box.y + 0.12 * sin(p.x * 0.05 / unit + time), 0.0, 1.0)));
        glow = mix(glow, half3(1.0), half(0.20 * (1.0 - p.y / box.y)));
        float in_ = smoothstep(-0.8, 0.8, into);
        see = mix(see, glow, half(in_ * 0.94));
        see += half3(half(exp(-abs(into) / (1.6 * unit)) * 0.35 * (lit < 0.995 ? 1.0 : 0.0)));
    }
    // Light catches the rim, most from above on the left, and some comes out again on the far side.
    float2 from = float2(-0.55, -0.835);
    float face = dot(n, from);
    float line = smoothstep(1.7 * unit, 0.3 * unit, abs(d - 0.9 * unit));
    float shine = line * ((dark > 0.5 ? 0.10 : 0.35) + 0.62 * pow(max(face, 0.0), 2.0) + 0.36 * pow(max(-face, 0.0), 3.0));
    shine += rise * rise * (0.05 + 0.09 * max(face, 0.0));
    see = mix(see, half3(1.0), half(clamp(shine, 0.0, 1.0)));
    if (dark < 0.5) see = mix(see, half3(0.25, 0.2, 0.35), half(line * 0.13 * max(-face, 0.0)));
    if (lens > 0.5) {
        // One soft streak down the side that faces the light.
        float2 q = (p - box * 0.5) / box;
        see = mix(see, half3(1.0), half(0.30 * exp(-pow((q.x + 0.24 - q.y * q.y * 0.9) * 17.0, 2.0)) * smoothstep(0.42, 0.1, abs(q.y + 0.08))));
    }
    float a = clamp(d + 0.5, 0.0, 1.0);
    return half4(see + half(grain(p)), 1.0) * half(a);
}
"""

/** Filex's light, which runs along the edge of the window from the middle of the top. */
private const val EDGE = """
uniform float2 size;
uniform float time;
uniform float thick;
uniform float front;
uniform float power;
uniform float head;
uniform float dark;
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 c3;

float arc(float2 p) {
    float half_ = size.x * 0.5;
    float x = abs(p.x - half_);
    float3 away = float3(p.y, half_ - x, size.y - p.y);
    away = exp((min(away.x, min(away.y, away.z)) - away) / (thick * 1.1));
    float3 along = float3(x, half_ + p.y, half_ + size.y + half_ - x);
    return dot(away, along) / (away.x + away.y + away.z) / (size.x + size.y);
}

half3 paint(float k) {
    k = fract(k) * 4.0;
    half3 a = k < 1.0 ? c0.rgb : k < 2.0 ? c1.rgb : k < 3.0 ? c2.rgb : c3.rgb;
    half3 b = k < 1.0 ? c1.rgb : k < 2.0 ? c2.rgb : k < 3.0 ? c3.rgb : c0.rgb;
    return mix(a, b, half(smoothstep(0.0, 1.0, fract(k))));
}

half4 main(float2 p) {
    float2 q = min(p, size - p);
    float d = max(min(q.x, q.y), 0.0);
    if (d > thick * 6.0) return half4(0.0);
    float s = arc(p);
    float side = sign(p.x - size.x * 0.5) * sin(s * 3.14159) * 0.5;
    float t = thick * (1.0 + 0.20 * sin(s * 19.0 - time * 3.1 + side * 2.0) + 0.14 * sin(s * 8.0 + time * 2.3 - side));
    float core = exp(-pow(d / (t * 0.34), 2.0));
    float halo = exp(-d / (t * 0.95));
    float lit = 1.0 - smoothstep(front - 0.05, front + 0.05, s);
    float tip = exp(-abs(s - front) * 22.0) * head;
    float a = (core * 0.85 + halo * 0.62) * lit * power + (core * 0.6 + halo * 0.9) * tip;
    a += (fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5) * 0.012 * min(a * 8.0, 1.0);
    a = clamp(a, 0.0, 1.0);
    half3 colour = paint(s * 0.85 - time * 0.07 + side * 0.08);
    colour = mix(colour, half3(1.0), half(core * mix(0.12, 0.45, dark) * min(power, 1.0) * lit + tip * core * 0.4));
    return half4(colour * half(a), half(a));
}
"""

private val sky by lazy { RuntimeEffect.makeForShader(SKY) }
private val glass by lazy { RuntimeEffect.makeForShader(GLASS) }
private val edge by lazy { RuntimeEffect.makeForShader(EDGE) }

/** The light that all the glass in the window shares. */
@Stable
class Sky(first: List<Color>) {
    var time by mutableFloatStateOf(0f)
    var size by mutableStateOf(Size(1f, 1f))
    var colors by mutableStateOf(first)

    internal fun give(b: RuntimeShaderBuilder, t: Tone) {
        b.uniform("window", size.width, size.height)
        b.uniform("time", time)
        b.uniform("strength", if (t.dark) 0.40f else 0.46f)
        b.uniform("back", t.back.red, t.back.green, t.back.blue, 1f)
        colors.forEachIndexed { i, c -> b.uniform("c$i", c.red, c.green, c.blue, 1f) }
    }
}

val LocalSky = staticCompositionLocalOf { Sky(Glows.getValue("Ember")) }

private fun DrawScope.paint(b: RuntimeShaderBuilder) {
    val made = b.makeShader()
    drawRect(object : ShaderBrush() { override fun createShader(size: Size) = made })
}

/**
 * Keeps the light drifting while [moving]. Thirty times a second is plenty for something this slow, whatever the screen
 * can do. When the window isn't being used it stands still, and costs nothing.
 */
@Composable
fun rememberSky(colors: List<Color>, moving: Boolean): Sky {
    val s = remember { Sky(colors) }
    val now = List(4) { animateColorAsState(colors[it], tween(500)).value }
    SideEffect { s.colors = now }
    LaunchedEffect(moving) {
        var last = 0L
        while (moving && isActive) {
            withFrameNanos { if (last != 0L) s.time += ((it - last) / 1e9f).coerceAtMost(0.1f); last = it }
            delay(28)
        }
    }
    return s
}

fun Modifier.sky(s: Sky, t: Tone) = composed {
    val b = remember { RuntimeShaderBuilder(sky) }
    drawBehind { s.size = size; s.give(b, t); paint(b) }
}

/** A plate of glass behind something. [amount] is how much of [tint] is mixed in, from clear to solid. */
fun Modifier.glass(radius: Dp, tint: Color, amount: Float, bend: Dp = 46.dp) = composed {
    val b = remember { RuntimeShaderBuilder(glass) }
    val s = LocalSky.current
    val t = LocalTone.current
    var at by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { at = it.positionInRoot() }.drawBehind {
        pane(b, s, t, at, radius.toPx(), tint, amount, bend.toPx(), false, 0f, 0f)
    }
}

private fun DrawScope.pane(b: RuntimeShaderBuilder, s: Sky, t: Tone, at: Offset, radius: Float, tint: Color, amount: Float, bend: Float, lens: Boolean, lit: Float, slosh: Float) {
    s.give(b, t)
    b.uniform("at", at.x, at.y)
    b.uniform("box", size.width, size.height)
    b.uniform("radius", minOf(radius, size.minDimension / 2))
    b.uniform("unit", density)
    b.uniform("lens", if (lens) 1f else 0f)
    b.uniform("bend", bend)
    b.uniform("amount", amount)
    b.uniform("lit", lit)
    b.uniform("slosh", slosh)
    b.uniform("dark", if (t.dark) 1f else 0f)
    b.uniform("tint", tint.red, tint.green, tint.blue, 1f)
    paint(b)
}

/** The lens itself. [lit] is how full of light it is, and [slosh] how much its surface moves. */
@Composable
fun Lens(modifier: Modifier, lit: Float, slosh: Float) {
    val b = remember { RuntimeShaderBuilder(glass) }
    val s = LocalSky.current
    val t = LocalTone.current
    var at by remember { mutableStateOf(Offset.Zero) }
    Canvas(modifier.onGloballyPositioned { at = it.positionInRoot() }) {
        pane(b, s, t, at, 0f, t.card, if (t.dark) 0.12f else 0.30f, 90.dp.toPx(), true, lit, slosh)
    }
}

/** What the light along the edge is saying. */
enum class Edge { Calm, Ready, Over, Working, Done }

@Composable
fun EdgeLight(state: Edge, part: Float, modifier: Modifier) {
    val b = remember { RuntimeShaderBuilder(edge) }
    val s = LocalSky.current
    val dark = LocalTone.current.dark
    val front = remember { Animatable(0.1f) }
    val power = remember { Animatable(0f) }
    val head = remember { Animatable(0f) }
    LaunchedEffect(state) {
        val strong = when (state) { Edge.Calm -> 0.5f; Edge.Ready -> 0.75f; Edge.Over -> 1f; Edge.Working -> 1f; Edge.Done -> 1.1f }
        coroutineScope {
            launch { power.animateTo(strong, tween(350)); if (state == Edge.Done) power.animateTo(0.3f, tween(1500)) }
            launch { head.animateTo(if (state == Edge.Working) 0.9f else 0f, tween(300)) }
            if (state != Edge.Working) launch { front.animateTo(when (state) { Edge.Calm -> 0.13f; Edge.Ready -> 0.2f; else -> 1.1f }, tween(if (state == Edge.Done) 450 else 600)) }
        }
    }
    LaunchedEffect(state, part) { if (state == Edge.Working) front.animateTo(part * 1.02f, tween(350)) }
    Canvas(modifier) {
        if (power.value < 0.01f) return@Canvas
        b.uniform("size", size.width, size.height)
        b.uniform("time", s.time)
        b.uniform("thick", 17.dp.toPx())
        b.uniform("front", front.value)
        b.uniform("power", power.value)
        b.uniform("head", head.value)
        b.uniform("dark", if (dark) 1f else 0f)
        s.colors.forEachIndexed { i, c -> b.uniform("c$i", c.red, c.green, c.blue, 1f) }
        paint(b)
    }
}
