package app.convex.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/** The outline of a lens that's thickest in the middle, in a box of this size. */
fun lens(at: Offset, size: Size) = Path().apply {
    val (w, h) = size
    val blunt = w * 0.1f
    moveTo(at.x + w / 2 - blunt, at.y)
    cubicTo(at.x - w * 0.16f, at.y + h * 0.3f, at.x - w * 0.16f, at.y + h * 0.7f, at.x + w / 2 - blunt, at.y + h)
    quadraticTo(at.x + w / 2, at.y + h * 1.02f, at.x + w / 2 + blunt, at.y + h)
    cubicTo(at.x + w * 1.16f, at.y + h * 0.7f, at.x + w * 1.16f, at.y + h * 0.3f, at.x + w / 2 + blunt, at.y)
    quadraticTo(at.x + w / 2, at.y - h * 0.02f, at.x + w / 2 - blunt, at.y)
    close()
}

/**
 * Rays arrive side by side on the left, bend in the glass, and meet on the right. [lit] is how much of the glass is
 * full of light, and [glow] how bright the rays are.
 */
@Composable
fun Lens(modifier: Modifier, tone: Tone, wide: Float, tall: Float, lit: Float, glow: Float, rays: Int = 5) = Canvas(modifier) {
    val s = Size(wide.dp.toPx(), tall.dp.toPx())
    val at = Offset((size.width - s.width) / 2, (size.height - s.height) / 2)
    val shape = lens(at, s)
    val mid = size.height / 2
    val ray = lerp(tone.line, tone.light, glow)
    val meet = Offset(size.width, mid)
    for (i in 0 until rays) {
        val y = mid + s.height * 0.66f * ((i + 0.5f) / rays - 0.5f)
        // Where the ray leaves the glass on its way to where they all meet.
        val bend = Offset(size.width / 2, y)
        drawLine(Brush.horizontalGradient(listOf(ray.copy(alpha = 0f), ray), 0f, size.width / 2), Offset(0f, y), bend, 1.4.dp.toPx(), StrokeCap.Round)
        drawLine(ray, bend, Offset(meet.x - 2.dp.toPx(), meet.y), 1.4.dp.toPx(), StrokeCap.Round)
    }
    drawPath(shape, Brush.horizontalGradient(listOf(lerp(tone.raised, tone.line, 0.55f), tone.raised, lerp(tone.raised, tone.back, 0.35f)), at.x, at.x + s.width))
    if (lit > 0f) clipPath(shape) {
        drawRect(Brush.verticalGradient(listOf(lerp(tone.light, Color.White, if (tone.dark) 0.25f else 0.12f), tone.light), at.y, at.y + s.height), Offset(at.x - s.width * 0.1f, at.y + s.height * (1 - lit) - 2), Size(s.width * 1.2f, s.height * lit + 6))
    }
    // The bright edge that glass has where it's cut.
    drawPath(shape, Brush.horizontalGradient(listOf(tone.none.copy(alpha = 0.55f), tone.line, tone.none.copy(alpha = 0.25f)), at.x, at.x + s.width), style = Stroke(1.5.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
}
