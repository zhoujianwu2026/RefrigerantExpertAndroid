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
import com.hvacr.refrigerantexpert.engine.CycleConfigType
import com.hvacr.refrigerantexpert.engine.CycleResult
import com.hvacr.refrigerantexpert.engine.PhPoint
import com.hvacr.refrigerantexpert.engine.UnitConfig
import kotlin.math.log10
import kotlin.math.max

/**
 * Interactive logarithmic Pressure-Enthalpy (log p-h) diagram rendered on Compose Canvas.
 * Supports single-stage and dual-stage Cascade (both low & high cycles overlaid on one chart).
 */
@Composable
fun LogPhChart(
    result: CycleResult,
    units: UnitConfig,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val highColor = Color(0xFFD97706) // Amber/orange for high-stage cascade loop
    val outline = MaterialTheme.colorScheme.outline
    val domeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
    val highDomeColor = highColor.copy(alpha = 0.50f)
    val textColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    val bgDot = MaterialTheme.colorScheme.surface

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(225.dp)
    ) {
        if (result.loopPoints.isEmpty() || result.evapPBar <= 0 || result.condPBar <= 0) return@Canvas

        val isCascade = result.configType == CycleConfigType.CASCADE && result.highLoopPoints.isNotEmpty()
        val padL = 48.dp.toPx()
        val padR = 14.dp.toPx()
        val padT = 18.dp.toPx()
        val padB = 30.dp.toPx()
        val chartW = size.width - padL - padR
        val chartH = size.height - padT - padB
        if (chartW <= 10f || chartH <= 10f) return@Canvas

        val allPts = result.domeLiquid + result.domeVapor + result.loopPoints +
            result.highDomeLiquid + result.highDomeVapor + result.highLoopPoints
        val allH = allPts.map { it.hKjKg }.filter { it.isFinite() }
        val allP = (result.loopPoints + result.highLoopPoints).map { it.pBar }.filter { it.isFinite() && it > 0.0 }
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

        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        val ye = yOf(result.evapPBar)
        val yc = yOf(result.condPBar)
        drawLine(outline, Offset(padL, ye), Offset(size.width - padR, ye), strokeWidth = 1.4f, pathEffect = dash)
        drawLine(outline, Offset(padL, yc), Offset(size.width - padR, yc), strokeWidth = 1.4f, pathEffect = dash)

        fun drawDome(liq: List<PhPoint>, vap: List<PhPoint>, color: Color, dashed: Boolean) {
            if (liq.isEmpty() || vap.isEmpty()) return
            val path = Path()
            (liq + vap.reversed()).forEachIndexed { idx, pt ->
                val x = xOf(pt.hKjKg)
                val y = yOf(pt.pBar)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path,
                color = color,
                style = Stroke(width = 2.8f, pathEffect = if (dashed) dash else null)
            )
        }

        // Domes
        drawDome(result.domeLiquid, result.domeVapor, domeColor, dashed = false)
        if (isCascade) {
            drawDome(result.highDomeLiquid, result.highDomeVapor, highDomeColor, dashed = true)
        }

        val labelPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = textColor.toArgb()
            textSize = 10.5f.dp.toPx()
            isFakeBoldText = true
        }
        val axisPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = mutedColor.toArgb()
            textSize = 10.dp.toPx()
        }

        fun drawLoop(pts: List<PhPoint>, color: Color, prefix: String) {
            val path = Path()
            pts.forEachIndexed { idx, pt ->
                val x = xOf(pt.hKjKg)
                val y = yOf(pt.pBar)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = color.copy(alpha = 0.11f))
            drawPath(path, color = color, style = Stroke(width = 4.2f))
            pts.forEachIndexed { idx, pt ->
                val x = xOf(pt.hKjKg)
                val y = yOf(pt.pBar)
                drawCircle(color = color, radius = 6f, center = Offset(x, y))
                drawCircle(color = bgDot, radius = 2.4f, center = Offset(x, y))
                val lbl = "$prefix${idx + 1}"
                val dx = if (x > size.width * 0.68f) -22f else 9f
                val dy = if (y < size.height * 0.45f) -9f else 20f
                drawContext.canvas.nativeCanvas.drawText(lbl, x + dx, y + dy, labelPaint)
            }
        }

        if (isCascade) {
            drawLoop(result.loopPoints, primary, "L")
            drawLoop(result.highLoopPoints, highColor, "H")
            // Top-right mini legend
            val legPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                textSize = 10.dp.toPx()
                isFakeBoldText = true
            }
            legPaint.color = primary.toArgb()
            drawContext.canvas.nativeCanvas.drawText("■ 低温 ${result.fluid.displayName}", padL + 8f, padT + 12f, legPaint)
            legPaint.color = highColor.toArgb()
            drawContext.canvas.nativeCanvas.drawText("■ 高温 ${result.highFluid?.displayName ?: ""}", padL + 115.dp.toPx(), padT + 12f, legPaint)
        } else {
            // Use exact state code labels (handles 1', 1, 2, 3, 3', 4)
            val path = Path()
            result.loopPoints.forEachIndexed { idx, pt ->
                val x = xOf(pt.hKjKg)
                val y = yOf(pt.pBar)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, color = primary.copy(alpha = 0.12f))
            drawPath(path, color = primary, style = Stroke(width = 4.5f))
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
