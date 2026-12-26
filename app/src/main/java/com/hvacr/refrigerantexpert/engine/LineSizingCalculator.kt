package com.hvacr.refrigerantexpert.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

enum class LineType(val label: String, val vMin: Double, val vMax: Double, val targetV: Double, val maxDtK: Double) {
    SUCTION("吸气管", 3.5, 15.0, 8.0, 1.5),
    DISCHARGE("排气管", 4.0, 18.0, 11.0, 1.0),
    LIQUID("液管", 0.3, 1.5, 0.9, 0.8)
}

data class CopperPipe(
    val nominalInch: String,
    val odMm: Double,
    val idMm: Double
)

data class PipeEvalRow(
    val pipe: CopperPipe,
    val velocityMs: Double,
    val reynolds: Double,
    val frictionFactor: Double,
    val dpBar: Double,
    val eqSatTempDropK: Double,
    val isRecommended: Boolean,
    val status: String // OK / LOW / HIGH / DP_HIGH
)

data class LineSizingInput(
    val lineType: LineType = LineType.SUCTION,
    val evapTC: Double = -5.0,
    val condTC: Double = 40.0,
    val superheatK: Double = 8.0,
    val subcoolingK: Double = 5.0,
    val capacityKw: Double = 18.0,
    val equivalentLengthM: Double = 20.0,
    val maxAllowedDtK: Double = 1.5,
    val isVerticalRiser: Boolean = false
)

data class LineSizingResult(
    val lineType: LineType,
    val massFlowKgS: Double,
    val fluidDensityKgM3: Double,
    val recommended: PipeEvalRow?,
    val rows: List<PipeEvalRow>,
    val errorMessage: String? = null
)

object LineSizingCalculator {

    // Standard ACR / ASTM B280 Type L Copper Tubing
    val copperPipes: List<CopperPipe> = listOf(
        CopperPipe("1/4\"", 6.35, 4.83),
        CopperPipe("3/8\"", 9.53, 7.90),
        CopperPipe("1/2\"", 12.70, 10.92),
        CopperPipe("5/8\"", 15.88, 13.84),
        CopperPipe("3/4\"", 19.05, 16.92),
        CopperPipe("7/8\"", 22.23, 19.94),
        CopperPipe("1-1/8\"", 28.58, 26.04),
        CopperPipe("1-3/8\"", 34.93, 32.13),
        CopperPipe("1-5/8\"", 41.28, 38.23),
        CopperPipe("2-1/8\"", 53.98, 50.42),
        CopperPipe("2-5/8\"", 66.68, 62.61),
        CopperPipe("3-1/8\"", 79.38, 74.80),
        CopperPipe("3-5/8\"", 92.08, 86.99),
        CopperPipe("4-1/8\"", 104.78, 99.18)
    )

    // Smooth drawn copper roughness ~1.5e-6 m
    private const val ROUGHNESS_M = 1.5e-6

    private fun darcyFrictionFactor(re: Double, dM: Double): Double {
        if (re <= 0.0) return 0.02
        if (re < 2300.0) return 64.0 / re
        // Swamee-Jain explicit approximation to Colebrook-White
        val term = (ROUGHNESS_M / (3.7 * dM)) + (5.74 / re.pow(0.9))
        val l = log10(term)
        return 0.25 / (l * l)
    }

    fun calculate(fluid: RefrigerantSpec, input: LineSizingInput): LineSizingResult {
        if (!CoolPropBridge.isLoaded) {
            return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "离线 CoolProp 库未加载")
        }

        val pe = CoolPropBridge.fromQT(fluid, 1.0, input.evapTC)?.pBar
            ?: return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "蒸发压力计算失败")
        val pc = CoolPropBridge.fromQT(fluid, 1.0, input.condTC)?.pBar
            ?: return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "冷凝压力计算失败")

        val s1Dew = CoolPropBridge.fromPQ(fluid, pe, 1.0)
            ?: return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "吸气露点计算失败")
        val s1 = if (input.superheatK > 0.05) CoolPropBridge.fromPT(fluid, pe, s1Dew.tC + input.superheatK) ?: s1Dew else s1Dew

        val s3Bub = CoolPropBridge.fromPQ(fluid, pc, 0.0)
            ?: return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "冷凝泡点计算失败")
        val s3 = if (input.subcoolingK > 0.05) CoolPropBridge.fromPT(fluid, pc, s3Bub.tC - input.subcoolingK) ?: s3Bub else s3Bub

        val qUnit = s1.hKjKg - s3.hKjKg
        if (qUnit <= 0.1) {
            return LineSizingResult(input.lineType, Double.NaN, Double.NaN, null, emptyList(), "单位制冷量无效")
        }
        val massFlow = max(0.0001, input.capacityKw) / qUnit

        val lineState: FluidState
        val refPBar: Double
        val vMinEff = if (input.isVerticalRiser && input.lineType != LineType.LIQUID) {
            max(input.lineType.vMin, 6.0)
        } else {
            input.lineType.vMin
        }

        when (input.lineType) {
            LineType.SUCTION -> {
                lineState = s1
                refPBar = pe
            }
            LineType.DISCHARGE -> {
                val s2Is = CoolPropBridge.resolvePS(fluid, pc, s1.sKjKgK)
                val h2 = if (s2Is != null) s1.hKjKg + (s2Is.hKjKg - s1.hKjKg) / 0.72 else s1.hKjKg + 40.0
                lineState = CoolPropBridge.resolveHP(fluid, h2, pc) ?: s1
                refPBar = pc
            }
            LineType.LIQUID -> {
                lineState = s3
                refPBar = pc
            }
        }

        val rho = lineState.rhoKgM3
        val muPas = max(1e-7, lineState.muUPaS * 1e-6)
        val tSatRef = CoolPropBridge.fromPQ(fluid, refPBar, if (input.lineType == LineType.LIQUID) 0.0 else 1.0)?.tC ?: input.evapTC

        val rawRows = copperPipes.map { pipe ->
            val dM = pipe.idMm / 1000.0
            val area = PI * dM * dM / 4.0
            val vel = massFlow / (rho * area)
            val re = rho * vel * dM / muPas
            val f = darcyFrictionFactor(re, dM)
            val dpPa = f * (max(0.5, input.equivalentLengthM) / dM) * (rho * vel * vel / 2.0)
            val dpBar = dpPa / 1e5
            val pAfter = max(0.08, refPBar - dpBar)
            val tAfter = CoolPropBridge.fromPQ(fluid, pAfter, if (input.lineType == LineType.LIQUID) 0.0 else 1.0)?.tC ?: tSatRef
            val dT = abs(tSatRef - tAfter)

            val status = when {
                vel < vMinEff -> "LOW"
                vel > input.lineType.vMax -> "HIGH"
                dT > input.maxAllowedDtK -> "DP_HIGH"
                else -> "OK"
            }

            PipeEvalRow(
                pipe = pipe,
                velocityMs = vel,
                reynolds = re,
                frictionFactor = f,
                dpBar = dpBar,
                eqSatTempDropK = dT,
                isRecommended = false,
                status = status
            )
        }

        val best = rawRows.filter { it.status == "OK" }
            .minByOrNull { abs(it.velocityMs - input.lineType.targetV) }
            ?: rawRows.minByOrNull {
                val velPenalty = if (it.velocityMs < vMinEff) (vMinEff - it.velocityMs) * 4.0
                else if (it.velocityMs > input.lineType.vMax) (it.velocityMs - input.lineType.vMax) * 3.0
                else 0.0
                velPenalty + it.eqSatTempDropK * 5.0
            }

        val finalRows = rawRows.map { r ->
            r.copy(isRecommended = best != null && r.pipe.nominalInch == best.pipe.nominalInch)
        }
        val visibleRows = finalRows.filter { it.velocityMs in 0.1..45.0 }

        return LineSizingResult(
            lineType = input.lineType,
            massFlowKgS = massFlow,
            fluidDensityKgM3 = rho,
            recommended = finalRows.firstOrNull { it.isRecommended },
            rows = visibleRows.ifEmpty { finalRows.take(6) }
        )
    }
}
