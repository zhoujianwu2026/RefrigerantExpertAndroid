package com.hvacr.refrigerantexpert.engine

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
    val sigmaMNm: Double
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

    fun version(): String = if (isLoaded) {
        try { nativeVersion() } catch (_: Throwable) { "Unavailable" }
    } else "Not loaded"

    private fun DoubleArray?.toFluidState(): FluidState? {
        if (this == null || this.size < 10) return null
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
            sigmaMNm = this[9]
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

    fun criticalProps(fluid: RefrigerantSpec): CriticalProps? {
        if (!isLoaded) return null
        val arr = nativeCriticalProps(fluid.coolPropComponents, fluid.massFracsCsv) ?: return null
        if (arr.size < 4) return null
        return CriticalProps(arr[0], arr[1], arr[2], arr[3])
    }
}
