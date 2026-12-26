package com.hvacr.refrigerantexpert.engine

import java.util.Locale

enum class UnitSystem(val label: String) {
    SI("SI"),
    IP("IP")
}

enum class PressureMode(val label: String) {
    ABS("绝压"),
    GAUGE("表压")
}

data class UnitConfig(
    val system: UnitSystem = UnitSystem.SI,
    val pressureMode: PressureMode = PressureMode.ABS
) {
    val tUnit: String get() = if (system == UnitSystem.SI) "°C" else "°F"
    val dTUnit: String get() = if (system == UnitSystem.SI) "K" else "°R"
    val pUnit: String
        get() {
            val base = if (system == UnitSystem.SI) "bar" else "psi"
            val suf = if (pressureMode == PressureMode.ABS) "(a)" else "(g)"
            return "$base$suf"
        }
    val dpUnit: String get() = if (system == UnitSystem.SI) "bar" else "psi"
    val hUnit: String get() = if (system == UnitSystem.SI) "kJ/kg" else "Btu/lb"
    val sUnit: String get() = if (system == UnitSystem.SI) "kJ/(kg·K)" else "Btu/(lb·°R)"
    val rhoUnit: String get() = if (system == UnitSystem.SI) "kg/m³" else "lb/ft³"
    val capUnit: String get() = if (system == UnitSystem.SI) "kW" else "kBtu/h"
    val flowUnit: String get() = if (system == UnitSystem.SI) "kg/s" else "lb/h"
    val dispUnit: String get() = if (system == UnitSystem.SI) "m³/h" else "CFM"
    val velUnit: String get() = if (system == UnitSystem.SI) "m/s" else "ft/s"

    fun formatT(tC: Double): String =
        if (!tC.isFinite()) "—"
        else if (system == UnitSystem.SI) f(tC, 1) else f(tC * 9.0 / 5.0 + 32.0, 1)

    fun formatDT(dTK: Double): String =
        if (!dTK.isFinite()) "—"
        else if (system == UnitSystem.SI) f(dTK, 2) else f(dTK * 9.0 / 5.0, 2)

    fun formatP(pBarAbs: Double): String {
        if (!pBarAbs.isFinite()) return "—"
        val pBar = if (pressureMode == PressureMode.GAUGE) pBarAbs - 1.01325 else pBarAbs
        return if (system == UnitSystem.SI) f(pBar, 2) else f(pBar * 14.5037738, 1)
    }

    fun formatDP(dpBar: Double): String =
        if (!dpBar.isFinite()) "—"
        else if (system == UnitSystem.SI) f(dpBar, 3) else f(dpBar * 14.5037738, 2)

    fun formatH(hKjKg: Double): String =
        if (!hKjKg.isFinite()) "—"
        else if (system == UnitSystem.SI) f(hKjKg, 1) else f(hKjKg * 0.4299226, 1)

    fun formatS(sKjKgK: Double): String =
        if (!sKjKgK.isFinite()) "—"
        else if (system == UnitSystem.SI) f(sKjKgK, 4) else f(sKjKgK * 0.2388459, 4)

    fun formatRho(rho: Double): String =
        if (!rho.isFinite()) "—"
        else if (system == UnitSystem.SI) f(rho, 2) else f(rho * 0.062428, 3)

    fun formatCap(kw: Double): String =
        if (!kw.isFinite()) "—"
        else if (system == UnitSystem.SI) f(kw, 2) else f(kw * 3.4121416, 2)

    fun formatFlow(kgS: Double): String =
        if (!kgS.isFinite()) "—"
        else if (system == UnitSystem.SI) f(kgS, 4) else f(kgS * 7936.6414, 1)

    fun formatDisp(m3h: Double): String =
        if (!m3h.isFinite()) "—"
        else if (system == UnitSystem.SI) f(m3h, 2) else f(m3h * 0.5885778, 2)

    fun formatVel(ms: Double): String =
        if (!ms.isFinite()) "—"
        else if (system == UnitSystem.SI) f(ms, 2) else f(ms * 3.28084, 2)

    private fun f(v: Double, digits: Int): String = String.format(Locale.US, "%.${digits}f", v)
}
