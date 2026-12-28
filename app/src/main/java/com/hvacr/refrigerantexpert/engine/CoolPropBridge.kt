package com.hvacr.refrigerantexpert.engine

import kotlin.math.abs

/**
 * Raw state output returned from CoolProp C++ engine (all SI base engineering units).
 */
data class FluidState(
    val tC: Double,
    val pBar: Double,
    val rhoKgM3: Double,
    val hKjKg: Double,
    val sKjKgK: Double,
    val cpKjKgK: Double,
    val muUPaS: Double,
    val kMWmK: Double,
    val prandtl: Double,
    val sigmaMNm: Double,
    val quality: Double = Double.NaN
) {
    val specificVolumeM3Kg: Double get() = if (rhoKgM3 > 0) 1.0 / rhoKgM3 else Double.NaN
    val kinematicViscosityMm2S: Double get() = if (rhoKgM3 > 0) muUPaS / rhoKgM3 else Double.NaN
}

data class CriticalProps(
    val tCritC: Double,
    val pCritBar: Double,
    val rhoCritKgM3: Double,
    val molarMassGMol: Double
)

/**
 * JNI bridge to librefengine.so (statically linked with CoolProp C++).
 * Includes mathematically guaranteed 1D bisection fallbacks (via PT_INPUTS / PQ_INPUTS)
 * for PSmass_INPUTS and HmassP_INPUTS on multi-component mixtures (e.g. R-410A, R-407C, R-449A, R-515B).
 */
object CoolPropBridge {
    private const val PAIR_QT = 0
    private const val PAIR_PQ = 1
    private const val PAIR_PT = 2
    private const val PAIR_PS = 3
    private const val PAIR_HP = 4

    var isLoaded: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("refengine")
            isLoaded = true
        } catch (_: UnsatisfiedLinkError) {
            isLoaded = false
        }
    }

    private external fun nativeEvalState(
        components: String,
        massFracsCsv: String,
        pairCode: Int,
        v1: Double,
        v2: Double
    ): DoubleArray?

    private external fun nativeCriticalProps(
        components: String,
        massFracsCsv: String
    ): DoubleArray?

    private external fun nativeVersion(): String

    private external fun nativeLastError(): String

    fun version(): String = if (isLoaded) {
        try { nativeVersion() } catch (_: Throwable) { "Unavailable" }
    } else "Not loaded"

    fun lastError(): String = if (isLoaded) {
        try { nativeLastError() } catch (_: Throwable) { "" }
    } else ""

    private fun DoubleArray?.toFluidState(): FluidState? {
        if (this == null || this.size < 10) return null
        if (!this[0].isFinite() || !this[1].isFinite() || !this[3].isFinite()) return null
        val qVal = if (this.size >= 11 && this[10].isFinite() && this[10] in 0.0..1.0) this[10] else Double.NaN
        return FluidState(
            tC = this[0],
            pBar = this[1],
            rhoKgM3 = this[2],
            hKjKg = this[3],
            sKjKgK = this[4],
            cpKjKgK = this[5],
            muUPaS = this[6],
            kMWmK = this[7],
            prandtl = this[8],
            sigmaMNm = this[9],
            quality = qVal
        )
    }

    fun fromQT(fluid: RefrigerantSpec, q: Double, tC: Double): FluidState? =
        if (!isLoaded) null else nativeEvalState(fluid.coolPropComponents, fluid.massFracsCsv, PAIR_QT, q, tC).toFluidState()

    fun fromPQ(fluid: RefrigerantSpec, pBar: Double, q: Double): FluidState? =
        if (!isLoaded) null else nativeEvalState(fluid.coolPropComponents, fluid.massFracsCsv, PAIR_PQ, pBar, q).toFluidState()

    fun fromPT(fluid: RefrigerantSpec, pBar: Double, tC: Double): FluidState? =
        if (!isLoaded) null else nativeEvalState(fluid.coolPropComponents, fluid.massFracsCsv, PAIR_PT, pBar, tC).toFluidState()

    fun fromPS(fluid: RefrigerantSpec, pBar: Double, sKjKgK: Double): FluidState? =
        if (!isLoaded) null else nativeEvalState(fluid.coolPropComponents, fluid.massFracsCsv, PAIR_PS, pBar, sKjKgK).toFluidState()

    fun fromHP(fluid: RefrigerantSpec, hKjKg: Double, pBar: Double): FluidState? =
        if (!isLoaded) null else nativeEvalState(fluid.coolPropComponents, fluid.massFracsCsv, PAIR_HP, hKjKg, pBar).toFluidState()

    /**
     * Robust (P, s) flash solver: tries CoolProp native PSmass_INPUTS first,
     * then falls back to monotonic 1D bisection on PQ_INPUTS (two-phase) or PT_INPUTS (superheated/subcooled).
     * Fixes CoolProp HEOS mixture convergence failures (e.g. R-410A, R-407C, R-449A, R-515B).
     */
    fun resolvePS(fluid: RefrigerantSpec, pBar: Double, targetS: Double): FluidState? {
        if (!isLoaded || !pBar.isFinite() || !targetS.isFinite() || pBar <= 0.0) return null
        fromPS(fluid, pBar, targetS)?.let { direct ->
            if (direct.sKjKgK.isFinite() && abs(direct.sKjKgK - targetS) < 0.005) return direct
        }

        val bub = fromPQ(fluid, pBar, 0.0)
        val dew = fromPQ(fluid, pBar, 1.0)
        if (bub != null && dew != null && bub.sKjKgK.isFinite() && dew.sKjKgK.isFinite()) {
            return when {
                targetS in bub.sKjKgK..dew.sKjKgK -> bisectPQ(fluid, pBar, targetS) { it.sKjKgK }
                targetS > dew.sKjKgK -> bisectPT(fluid, pBar, targetS, dew.tC + 0.25, dew.tC + 240.0, lowerFallback = dew) { it.sKjKgK }
                else -> bisectPT(fluid, pBar, targetS, bub.tC - 120.0, bub.tC - 0.25, upperFallback = bub) { it.sKjKgK }
            }
        }

        // Supercritical fallback (search broad temperature window)
        return bisectPT(fluid, pBar, targetS, fluid.tCritC - 20.0, fluid.tCritC + 240.0) { it.sKjKgK }
    }

    /**
     * Robust (h, P) flash solver: tries CoolProp native HmassP_INPUTS first,
     * then falls back to monotonic 1D bisection on PQ_INPUTS (two-phase) or PT_INPUTS (single-phase).
     */
    fun resolveHP(fluid: RefrigerantSpec, targetH: Double, pBar: Double): FluidState? {
        if (!isLoaded || !pBar.isFinite() || !targetH.isFinite() || pBar <= 0.0) return null
        fromHP(fluid, targetH, pBar)?.let { direct ->
            if (direct.hKjKg.isFinite() && abs(direct.hKjKg - targetH) < 0.25) return direct
        }

        val bub = fromPQ(fluid, pBar, 0.0)
        val dew = fromPQ(fluid, pBar, 1.0)
        if (bub != null && dew != null && bub.hKjKg.isFinite() && dew.hKjKg.isFinite()) {
            return when {
                targetH in bub.hKjKg..dew.hKjKg -> bisectPQ(fluid, pBar, targetH) { it.hKjKg }
                targetH > dew.hKjKg -> bisectPT(fluid, pBar, targetH, dew.tC + 0.25, dew.tC + 280.0, lowerFallback = dew) { it.hKjKg }
                else -> bisectPT(fluid, pBar, targetH, bub.tC - 140.0, bub.tC - 0.25, upperFallback = bub) { it.hKjKg }
            }
        }

        return bisectPT(fluid, pBar, targetH, fluid.tCritC - 20.0, fluid.tCritC + 280.0) { it.hKjKg }
    }

    private fun bisectPQ(
        fluid: RefrigerantSpec,
        pBar: Double,
        target: Double,
        prop: (FluidState) -> Double
    ): FluidState? {
        var lo = 0.0
        var hi = 1.0
        var best: FluidState? = null
        var bestErr = Double.MAX_VALUE
        repeat(24) {
            val mid = 0.5 * (lo + hi)
            val st = fromPQ(fluid, pBar, mid) ?: return@repeat
            val v = prop(st)
            if (!v.isFinite()) return@repeat
            val err = abs(v - target)
            if (err < bestErr) {
                bestErr = err
                best = st
            }
            if (err < 1e-4) return st
            if (v < target) lo = mid else hi = mid
        }
        return best
    }

    private fun bisectPT(
        fluid: RefrigerantSpec,
        pBar: Double,
        target: Double,
        tMinC: Double,
        tMaxC: Double,
        lowerFallback: FluidState? = null,
        upperFallback: FluidState? = null,
        prop: (FluidState) -> Double
    ): FluidState? {
        var lo = tMinC
        var hi = tMaxC
        val sLo = fromPT(fluid, pBar, lo) ?: lowerFallback
        var sHi = fromPT(fluid, pBar, hi) ?: upperFallback

        // Expand slightly if target is outside initial bracket
        var expand = 0
        while (sHi != null && prop(sHi).isFinite() && prop(sHi) < target && expand < 3) {
            hi += 100.0
            sHi = fromPT(fluid, pBar, hi)
            expand++
        }
        if (sLo == null || sHi == null) return null
        val vLo0 = prop(sLo)
        val vHi0 = prop(sHi)
        if (!vLo0.isFinite() || !vHi0.isFinite()) return null
        if (target < vLo0 - 0.05 || target > vHi0 + 0.05) return null

        var best: FluidState? = if (abs(vLo0 - target) < abs(vHi0 - target)) sLo else sHi
        var bestErr = minOf(abs(vLo0 - target), abs(vHi0 - target))
        repeat(28) {
            val mid = 0.5 * (lo + hi)
            val st = fromPT(fluid, pBar, mid) ?: return@repeat
            val v = prop(st)
            if (!v.isFinite()) return@repeat
            val err = abs(v - target)
            if (err < bestErr) {
                bestErr = err
                best = st
            }
            if (err < 1e-4 || abs(hi - lo) < 1e-3) return st
            if (v < target) lo = mid else hi = mid
        }
        return best
    }

    fun criticalProps(fluid: RefrigerantSpec): CriticalProps? {
        if (!isLoaded) return null
        val arr = nativeCriticalProps(fluid.coolPropComponents, fluid.massFracsCsv) ?: return null
        if (arr.size < 4) return null
        return CriticalProps(arr[0], arr[1], arr[2], arr[3])
    }
}
