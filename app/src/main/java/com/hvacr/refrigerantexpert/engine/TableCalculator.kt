package com.hvacr.refrigerantexpert.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

enum class TableKind(val label: String) {
    THERMO("热力学物性"),
    TRANSPORT("输运物性")
}

enum class TablePhase(val label: String) {
    SATURATED("饱和"),
    SUPERHEATED("过热"),
    SUBCOOLED("过冷")
}

data class PropertyTableRow(
    val refTC: Double,
    val refPBar: Double,
    val liquid: FluidState?,
    val vapor: FluidState?
)

object TableCalculator {

    fun generateByTemperature(
        fluid: RefrigerantSpec,
        phase: TablePhase,
        tStartC: Double,
        tEndC: Double,
        tStepK: Double,
        deltaOffsetK: Double
    ): List<PropertyTableRow> {
        if (!CoolPropBridge.isLoaded) return emptyList()
        val safeStep = tStepK.coerceIn(0.5, 50.0)
        val rows = mutableListOf<PropertyTableRow>()
        var t = tStartC
        var count = 0
        while (t <= tEndC + 1e-6 && count < 200) {
            when (phase) {
                TablePhase.SATURATED -> {
                    val liq = CoolPropBridge.fromQT(fluid, 0.0, t)
                    val vap = CoolPropBridge.fromQT(fluid, 1.0, t)
                    if (liq != null || vap != null) {
                        rows += PropertyTableRow(t, vap?.pBar ?: liq?.pBar ?: Double.NaN, liq, vap)
                    }
                }
                TablePhase.SUPERHEATED -> {
                    val sat = CoolPropBridge.fromQT(fluid, 1.0, t)
                    if (sat != null) {
                        val sup = CoolPropBridge.fromPT(fluid, sat.pBar, sat.tC + deltaOffsetK.coerceAtLeast(0.5))
                        rows += PropertyTableRow(t, sat.pBar, null, sup)
                    }
                }
                TablePhase.SUBCOOLED -> {
                    val sat = CoolPropBridge.fromQT(fluid, 0.0, t)
                    if (sat != null) {
                        val sub = CoolPropBridge.fromPT(fluid, sat.pBar, sat.tC - deltaOffsetK.coerceAtLeast(0.5))
                        rows += PropertyTableRow(t, sat.pBar, sub, null)
                    }
                }
            }
            t += safeStep
            count++
        }
        return rows
    }

    fun exportAndShareCsv(context: Context, fileName: String, content: String) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName)
        file.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "导出物性表 CSV"))
    }
}
