package app.convex.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

/** The outline of a lens, for the icon. */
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

/** Rays that arrive side by side on the left, and leave the lens to meet on the right. [glow] is how bright they are. */
@Composable
fun Rays(modifier: Modifier, tall: Float, glow: Float, count: Int) {
    val s = LocalSky.current
    val quiet = LocalTone.current.soft.copy(alpha = 0.35f)
    Canvas(modifier) {
        val mid = size.height / 2
        for (i in 0 until count) {
            val y = mid + tall.dp.toPx() * 0.66f * ((i + 0.5f) / count - 0.5f)
            val ray = androidx.compose.ui.graphics.lerp(quiet, s.colors[i % 4], glow)
            val bend = Offset(size.width / 2, y)
            drawLine(Brush.horizontalGradient(listOf(ray.copy(alpha = 0f), ray), 0f, size.width / 2), Offset(0f, y), bend, 1.6.dp.toPx(), StrokeCap.Round)
            drawLine(ray, bend, Offset(size.width - 2.dp.toPx(), mid), 1.6.dp.toPx(), StrokeCap.Round)
        }
    }
}
