package ai.prism.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

@Composable
fun PrismMark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier) {
        val scale = size.minDimension
        val center = this.center
        val top = center + Offset(0f, -0.36f) * scale
        val left = center + Offset(-0.31f, 0.21f) * scale
        val right = center + Offset(0.31f, 0.21f) * scale
        val bottom = center + Offset(0f, 0.37f) * scale
        val joint = center + Offset(0.09f, 0.11f) * scale

        facet(top, left, joint, colors.primary, colors.primaryContainer)
        facet(top, joint, right, colors.inversePrimary, colors.primary)
        facet(left, bottom, joint, colors.primary, colors.onPrimaryContainer)
        facet(joint, bottom, right, colors.tertiary, colors.tertiaryContainer)
    }
}

private fun DrawScope.facet(a: Offset, b: Offset, c: Offset, start: Color, end: Color) {
    val path = Path().apply {
        moveTo(a.x, a.y)
        lineTo(b.x, b.y)
        lineTo(c.x, c.y)
        close()
    }
    drawPath(path, Brush.linearGradient(listOf(start, end), start = a, end = c))
}

@Composable
fun PrismBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(38.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        PrismMark(Modifier.size(32.dp).padding(2.dp))
    }
}
