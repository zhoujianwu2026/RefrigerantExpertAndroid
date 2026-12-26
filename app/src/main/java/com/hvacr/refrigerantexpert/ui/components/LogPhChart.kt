package com.hvacr.refrigerantexpert.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.CycleResult
import com.hvacr.refrigerantexpert.engine.UnitConfig
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive logarithmic Pressure-Enthalpy (log p-h) diagram rendered on Compose Canvas.
 */
@Composable
fun LogPhChart(
    result: CycleResult,
    units: UnitConfig,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val domeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val textColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val bgDot = MaterialTheme.colorScheme.surface

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(210.dp)
    ) {
        if (result.loopPoints.isEmpty() || result.evapPBar <= 0 || result.condPBar <= 0) return@Canvas

        val padL = 48.dp.toPx()
        val padR = 14.dp.toPx()
        val padT = 16.dp.toPx()
        val padB = 30.dp.toPx()
        val chartW = size.width - padL - padR
        val chartH = size.height - padT - padB
        if (chartW <= 10f || chartH <= 10f) return@Canvas

        val allH = (result.domeLiquid + result.domeVapor + result.loopPoints).map { it.hKjKg }.filter { it.isFinite() }
        val allP = (result.loopPoints.map { it.pBar } + listOf(result.evapPBar, result.condPBar)).filter { it.isFinite() && it > 0.0 }
        val hMin = (allH.minOrNull() ?: 100.0) - 25.0
        val hMax = (allH.maxOrNull() ?: 500.0) + 25.0
        val pMin = max(0.08, (allP.minOrNull() ?: 1.0) * 0.5)
        val pMax = max(pMin * 2.0, (allP.maxOrNull() ?: 30.0) * 1.45)

        val logMin = log10(pMin)
        val logMax = log10(pMax)

        fun xOf(h: Double): Float = padL + (((h - hMin) / (hMax - hMin)).toFloat()).coerceIn(0f, 1f) * chartW
        fun yOf(p: Double): Float = padT + (1f - (((log10(max(0.05, p)) - logMin) / (logMax - logMin)).toFloat()).coerceIn(0f, 1f)) * chartH

        // Axes
        drawLine(outline, Offset(padL, padT), Offset(padL, size.height - padB), strokeWidth = 2f)
        drawLine(outline, Offset(padL, size.height - padB), Offset(size.width - padR, size.height - padB), strokeWidth = 2f)

        // Isobars for Evap / Cond
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        val ye = yOf(result.evapPBar)
        val yc = yOf(result.condPBar)
        drawLine(outline, Offset(padL, ye), Offset(size.width - padR, ye), strokeWidth = 1.5f, pathEffect = dash)
        drawLine(outline, Offset(padL, yc), Offset(size.width - padR, yc), strokeWidth = 1.5f, pathEffect = dash)

        // Saturation Dome
        if (result.domeLiquid.isNotEmpty() && result.domeVapor.isNotEmpty()) {
            val domePath = Path()
            val combined = result.domeLiquid + result.domeVapor.reversed()
            combined.forEachIndexed { idx, pt ->
                val x = xOf(pt.hKjKg)
                val y = yOf(pt.pBar)
                if (idx == 0) domePath.moveTo(x, y) else domePath.lineTo(x, y)
            }
            drawPath(domePath, color = domeColor, style = Stroke(width = 3f))
        }

        // Cycle polygon
        val loopPath = Path()
        result.loopPoints.forEachIndexed { idx, pt ->
            val x = xOf(pt.hKjKg)
            val y = yOf(pt.pBar)
            if (idx == 0) loopPath.moveTo(x, y) else loopPath.lineTo(x, y)
        }
        loopPath.close()
        drawPath(loopPath, color = primary.copy(alpha = 0.12f))
        drawPath(loopPath, color = primary, style = Stroke(width = 4.5f))

        // Paint for labels
        val labelPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = textColor.toArgb()
            textSize = 11.dp.toPx()
            isFakeBoldText = true
        }
        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = mutedColor.toArgb()
            textSize = 10.dp.toPx()
        }

        // State points & labels
        result.loopPoints.forEachIndexed { idx, pt ->
            val x = xOf(pt.hKjKg)
            val y = yOf(pt.pBar)
            drawCircle(color = primary, radius = 6.5f, center = Offset(x, y))
            drawCircle(color = bgDot, radius = 2.6f, center = Offset(x, y))
            val lbl = result.states.getOrNull(idx)?.code ?: "${idx + 1}"
            val dx = if (x > size.width * 0.65f) -20f else 10f
            val dy = if (y < size.height * 0.45f) -10f else 22f
            drawContext.canvas.nativeCanvas.drawText(lbl, x + dx, y + dy, labelPaint)
        }

        // Axis pressure labels
        drawContext.canvas.nativeCanvas.drawText(units.formatP(result.condPBar), 4f, yc + 4f, axisPaint)
        drawContext.canvas.nativeCanvas.drawText(units.formatP(result.evapPBar), 4f, ye + 4f, axisPaint)
        axisPaint.textAlign = android.graphics.Paint.Align.CENTER
        drawContext.canvas.nativeCanvas.drawText(
            "比焓 h (${units.hUnit}) · log p-h (${units.pUnit})",
            padL + chartW / 2f,
            size.height - 6f,
            axisPaint
        )
    }
}
