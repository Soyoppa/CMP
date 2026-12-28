package org.example.project.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A handful of extra outline icons for Settings rows that aren't about a transaction category
 * (see [CategoryGlyph] for those) — same 24-unit-grid, [Canvas]-drawn approach, so the two sets
 * read as one icon language rather than mixing in a font/vector-resource set.
 */
enum class SettingsGlyphKind { CHECK_CIRCLE, FILTER, MOON, SPARKLE, GRID, TRASH }

@Composable
fun SettingsGlyph(
    kind: SettingsGlyphKind,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = u, scaleY = u, pivot = Offset.Zero) {
            when (kind) {
                SettingsGlyphKind.CHECK_CIRCLE -> drawCheckCircle(color, stroke)
                SettingsGlyphKind.FILTER -> drawFilter(color, stroke)
                SettingsGlyphKind.MOON -> drawMoon(color, stroke)
                SettingsGlyphKind.SPARKLE -> drawSparkle(color, stroke)
                SettingsGlyphKind.GRID -> drawGrid(color, stroke)
                SettingsGlyphKind.TRASH -> drawTrash(color, stroke)
            }
        }
    }
}

private fun DrawScope.path(stroke: Stroke, color: Color, build: Path.() -> Unit) =
    drawPath(Path().apply(build), color, style = stroke)

private fun DrawScope.drawCheckCircle(c: Color, s: Stroke) {
    drawCircle(c, radius = 8.5f, center = Offset(12f, 12f), style = s)
    path(s, c) { moveTo(8f, 12.3f); lineTo(10.8f, 15f); lineTo(16f, 9f) }
}

private fun DrawScope.drawFilter(c: Color, s: Stroke) = path(s, c) {
    moveTo(4f, 5f); lineTo(20f, 5f); lineTo(14f, 13f); lineTo(14f, 19f); lineTo(10f, 21f); lineTo(10f, 13f); close()
}

private fun DrawScope.drawMoon(c: Color, s: Stroke) = path(s, c) {
    moveTo(16f, 4.5f)
    cubicTo(11f, 4.5f, 7f, 8.5f, 7f, 13.5f)
    cubicTo(7f, 18.5f, 11f, 20.5f, 16f, 19.5f)
    cubicTo(12.5f, 17.5f, 10.5f, 14f, 10.5f, 10.5f)
    cubicTo(10.5f, 7.5f, 12.5f, 5.5f, 16f, 4.5f)
    close()
}

private fun DrawScope.drawSparkle(c: Color, s: Stroke) = path(s, c) {
    moveTo(12f, 3f); lineTo(13.3f, 9.3f); lineTo(19.5f, 11f); lineTo(13.3f, 12.7f); lineTo(12f, 19f)
    lineTo(10.7f, 12.7f); lineTo(4.5f, 11f); lineTo(10.7f, 9.3f); close()
}

private fun DrawScope.drawGrid(c: Color, s: Stroke) = path(s, c) {
    moveTo(4f, 4f); lineTo(20f, 4f); lineTo(20f, 20f); lineTo(4f, 20f); close()
    moveTo(4f, 12f); lineTo(20f, 12f)
    moveTo(12f, 4f); lineTo(12f, 20f)
}

private fun DrawScope.drawTrash(c: Color, s: Stroke) = path(s, c) {
    moveTo(5f, 7f); lineTo(19f, 7f)
    moveTo(9f, 7f); lineTo(9.5f, 4.5f); lineTo(14.5f, 4.5f); lineTo(15f, 7f)
    moveTo(7f, 7f); lineTo(7.8f, 20f); lineTo(16.2f, 20f); lineTo(17f, 7f)
    moveTo(10.5f, 10.5f); lineTo(10.8f, 17f)
    moveTo(13.5f, 10.5f); lineTo(13.2f, 17f)
}
