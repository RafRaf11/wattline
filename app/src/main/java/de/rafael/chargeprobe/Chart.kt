package de.rafael.chargeprobe

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max

/**
 * Watts against time, with temperature behind it.
 *
 * Deliberately hand-drawn rather than pulled from a charting library: two
 * series on one axis is not worth a dependency, and this way the scale can be
 * chosen to tell the truth - the y axis starts at zero and is rounded up to a
 * sensible ceiling, so a tapering charge looks like a tapering charge rather
 * than a cliff.
 */
@Composable
fun WattChart(
    points: List<Point>,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    val onSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val tempColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f)

    Box(modifier.fillMaxWidth().height(170.dp)) {
        if (points.size < 2) {
            Text(
                "Waiting for a charge to start…",
                style = MaterialTheme.typography.bodyMedium,
                color = onSurface,
                modifier = Modifier.align(Alignment.Center),
            )
            return@Box
        }

        val maxWatts = max(5.0, ceil(points.maxOf { it.watts } / 5.0) * 5.0)
        val minTemp = 20.0
        val maxTemp = max(45.0, points.maxOf { it.tempC })

        Canvas(Modifier.fillMaxWidth().height(170.dp).padding(top = 18.dp, bottom = 18.dp)) {
            val w = size.width
            val h = size.height
            fun x(i: Int) = w * i / (points.size - 1).toFloat()

            // gridlines every 5 W
            var gw = 0.0
            while (gw <= maxWatts) {
                val y = h - (gw / maxWatts * h).toFloat()
                drawLine(onSurface.copy(alpha = 0.15f), Offset(0f, y), Offset(w, y), 1f)
                gw += 5.0
            }

            // temperature, behind
            val tempPath = Path()
            points.forEachIndexed { i, p ->
                val y = h - ((p.tempC - minTemp) / (maxTemp - minTemp) * h).toFloat()
                if (i == 0) tempPath.moveTo(0f, y) else tempPath.lineTo(x(i), y)
            }
            drawPath(tempPath, tempColor, style = Stroke(width = 2f))

            // watts, in front
            val wattPath = Path()
            points.forEachIndexed { i, p ->
                val y = h - (p.watts / maxWatts * h).toFloat().coerceIn(0f, h)
                if (i == 0) wattPath.moveTo(0f, y) else wattPath.lineTo(x(i), y)
            }
            drawPath(wattPath, lineColor, style = Stroke(width = 4f))
        }

        Text(
            "${maxWatts.toInt()} W",
            fontSize = 11.sp,
            color = onSurface,
            modifier = Modifier.align(Alignment.TopStart),
        )
        Text(
            "temperature",
            fontSize = 11.sp,
            color = tempColor,
            modifier = Modifier.align(Alignment.TopEnd),
        )
        Text(
            spanOf(points),
            fontSize = 11.sp,
            color = onSurface,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

private fun spanOf(points: List<Point>): String {
    val minutes = (points.last().t - points.first().t) / 60_000
    return if (minutes < 1) "last minute" else "last $minutes min"
}
