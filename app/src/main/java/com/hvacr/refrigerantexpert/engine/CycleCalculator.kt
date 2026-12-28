package com.hvacr.refrigerantexpert.engine

import kotlin.math.max
import kotlin.math.min

enum class CycleConfigType(val label: String, val shortLabel: String) {
    SINGLE_STAGE("单级压缩制冷", "单级"),
    SINGLE_WITH_IHX("带回热器单级", "单级+IHX"),
    CASCADE("双级复叠循环", "复叠"),
    HEAT_PUMP("单级热泵循环", "热泵")
}

enum class LockMode(val label: String) {
    CAPACITY("锁定冷量/热量"),
    DISPLACEMENT("锁定理论排量"),
    HIGH_DISPLACEMENT("锁定高温排量")
}

enum class TempBasis(val label: String) {
    MEAN("平均温度"),
    DEW("露点温度"),
    BUBBLE("泡点温度")
}

data class CycleInput(
    val configType: CycleConfigType = CycleConfigType.SINGLE_STAGE,
    val evapTC: Double = -5.0,
    val condTC: Double = 40.0,
    val superheatK: Double = 8.0,
    val subcoolingK: Double = 5.0,
    val isentropicEff: Double = 0.72,
    val volumetricEff: Double = 0.82,
    val suctionDpBar: Double = 0.0,
    val dischargeDpBar: Double = 0.0,
    val ihxEff: Double = 0.65,
    val tempBasis: TempBasis = TempBasis.MEAN,
    val lockMode: LockMode = LockMode.CAPACITY,
    val capacityKw: Double = 15.0,
    val displacementM3h: Double = 25.0,
    // Cascade specific
    val cascadeHighFluidId: String = "R-134a",
    val cascadeMidTC: Double = -10.0,
    val cascadeHxApproachK: Double = 5.0,
    val highDisplacementM3h: Double = 18.0
)

data class CycleStatePoint(
    val code: String,
    val name: String,
    val state: FluidState
)

data class PhPoint(val hKjKg: Double, val pBar: Double)

data class CycleResult(
    val configType: CycleConfigType,
    val fluid: RefrigerantSpec,
    val highFluid: RefrigerantSpec? = null,
    val evapPBar: Double,
    val condPBar: Double,
    val pressureRatio: Double,
    val dischargeTC: Double,
    val evapCapKw: Double,
    val condCapKw: Double,
    val compWorkKw: Double,
    val copCooling: Double,
    val copHeating: Double,
    val massFlowKgS: Double,
    val theoreticalDispM3h: Double,
    val volCoolingCapKjM3: Double,
    val glideEvapK: Double,
    val glideCondK: Double,
    val states: List<CycleStatePoint>,
    val domeLiquid: List<PhPoint>,
    val domeVapor: List<PhPoint>,
    val loopPoints: List<PhPoint>,
    val expansionQuality: Double = Double.NaN,
    // Optional cascade high-stage & low-stage breakdown metrics
    val lowCondCapKw: Double? = null,
    val highEvapCapKw: Double? = null,
    val highCompWorkKw: Double? = null,
    val highPressureRatio: Double? = null,
    val highDischargeTC: Double? = null,
    val highMassFlowKgS: Double? = null,
    val highTheoreticalDispM3h: Double? = null,
    val lowCompWorkKw: Double? = null,
    val highExpansionQuality: Double? = null,
    val highDomeLiquid: List<PhPoint> = emptyList(),
    val highDomeVapor: List<PhPoint> = emptyList(),
    val highLoopPoints: List<PhPoint> = emptyList(),
    val errorMessage: String? = null
)

object CycleCalculator {

    private fun resolveSatPressure(fluid: RefrigerantSpec, targetTC: Double, basis: TempBasis): Double? {
        val raw = when (basis) {
            TempBasis.DEW -> CoolPropBridge.fromQT(fluid, 1.0, targetTC)?.pBar
            TempBasis.BUBBLE -> CoolPropBridge.fromQT(fluid, 0.0, targetTC)?.pBar
            TempBasis.MEAN -> {
                if (!fluid.isBlendWithGlide) {
                    CoolPropBridge.fromQT(fluid, 1.0, targetTC)?.pBar
                } else {
                    val pDew = CoolPropBridge.fromQT(fluid, 1.0, targetTC)?.pBar
                    val pBub = CoolPropBridge.fromQT(fluid, 0.0, targetTC)?.pBar
                    if (pDew != null && pBub != null) {
                        // Refine mean temperature iteratively
                        var p = 0.5 * (pDew + pBub)
                        repeat(4) {
                            val t0 = CoolPropBridge.fromPQ(fluid, p, 0.0)?.tC ?: return@repeat
                            val t1 = CoolPropBridge.fromPQ(fluid, p, 1.0)?.tC ?: return@repeat
                            val err = targetTC - 0.5 * (t0 + t1)
                            val pNext = CoolPropBridge.fromQT(fluid, 0.5, targetTC + err)?.pBar
                            if (pNext != null && pNext.isFinite()) p = pNext
                        }
                        p
                    } else {
                        pDew ?: pBub
                    }
                }
            }
        }
        return raw ?: CoolPropBridge.fromQT(fluid, 0.5, targetTC)?.pBar
    }

    private fun buildDome(fluid: RefrigerantSpec, tLowHint: Double): Pair<List<PhPoint>, List<PhPoint>> {
        val crit = CoolPropBridge.criticalProps(fluid)
        val tCrit = (crit?.tCritC ?: fluid.tCritC) - 0.5
        val tMin = max(fluid.nbpC - 15.0, min(-45.0, tLowHint - 15.0))
        val steps = 30
        val liq = mutableListOf<PhPoint>()
        val vap = mutableListOf<PhPoint>()
        for (i in 0..steps) {
            val t = tMin + (tCrit - tMin) * (i.toDouble() / steps)
            val l = CoolPropBridge.fromQT(fluid, 0.0, t)
            val v = CoolPropBridge.fromQT(fluid, 1.0, t)
            if (l != null && v != null && l.pBar.isFinite() && v.pBar.isFinite()) {
                liq += PhPoint(l.hKjKg, l.pBar)
                vap += PhPoint(v.hKjKg, v.pBar)
            }
        }
        return liq to vap
    }

    private fun solveSingleStage(
        fluid: RefrigerantSpec,
        evapTC: Double,
        condTC: Double,
        superheatK: Double,
        subcoolingK: Double,
        etaIs: Double,
        etaVol: Double,
        suctionDpBar: Double,
        dischargeDpBar: Double,
        useIhx: Boolean,
        ihxEff: Double,
        tempBasis: TempBasis,
        lockMode: LockMode,
        targetCapacityKw: Double,
        targetDispM3h: Double,
        isHeatPump: Boolean
    ): Pair<CycleResult?, String?> {
        val pe = resolveSatPressure(fluid, evapTC, tempBasis)
            ?: return null to "无法计算 ${fluid.displayName} 在蒸发温度 ${evapTC}°C 的饱和压力"
        val pc = resolveSatPressure(fluid, condTC, tempBasis)
            ?: return null to "无法计算 ${fluid.displayName} 在冷凝温度 ${condTC}°C 的饱和压力"
        if (pc <= pe) return null to "冷凝压力必须高于蒸发压力"

        val evapBub = CoolPropBridge.fromPQ(fluid, pe, 0.0) ?: return null to "蒸发泡点计算失败"
        val evapDew = CoolPropBridge.fromPQ(fluid, pe, 1.0) ?: return null to "蒸发露点计算失败"
        val condBub = CoolPropBridge.fromPQ(fluid, pc, 0.0) ?: return null to "冷凝泡点计算失败"
        val condDew = CoolPropBridge.fromPQ(fluid, pc, 1.0) ?: return null to "冷凝露点计算失败"

        val pSuction = max(0.08, pe - suctionDpBar)
        val pDischarge = pc + dischargeDpBar

        // Evaporator outlet (superheated vapor)
        val tEvapOut = evapDew.tC + max(0.0, superheatK)
        val s1Evap = if (superheatK > 0.05 || suctionDpBar > 0.001) {
            CoolPropBridge.fromPT(fluid, pSuction, tEvapOut) ?: evapDew
        } else {
            evapDew
        }

        // Condenser outlet (subcooled liquid)
        val tCondOut = condBub.tC - max(0.0, subcoolingK)
        val s3Cond = if (subcoolingK > 0.05) {
            CoolPropBridge.fromPT(fluid, pc, tCondOut) ?: condBub
        } else {
            condBub
        }

        // Internal Heat Exchanger (IHX) optional calculation
        var s1Comp = s1Evap
        var s3Exp = s3Cond
        val states = mutableListOf<CycleStatePoint>()

        if (useIhx && s3Cond.tC > s1Evap.tC + 0.5) {
            val eff = ihxEff.coerceIn(0.0, 0.95)
            val s1Max = CoolPropBridge.fromPT(fluid, pSuction, s3Cond.tC)
            val dhMax = if (s1Max != null) max(0.0, s1Max.hKjKg - s1Evap.hKjKg) else 0.0
            val dhIhx = eff * dhMax
            if (dhIhx > 0.1) {
                s1Comp = CoolPropBridge.resolveHP(fluid, s1Evap.hKjKg + dhIhx, pSuction) ?: s1Evap
                s3Exp = CoolPropBridge.resolveHP(fluid, s3Cond.hKjKg - dhIhx, pc) ?: s3Cond
            }
        }

        // Isentropic compression -> actual discharge (uses robust PS / HP solvers for mixtures)
        val s2Is = CoolPropBridge.resolvePS(fluid, pDischarge, s1Comp.sKjKgK)
            ?: return null to "等熵压缩计算失败 (${CoolPropBridge.lastError().take(80)})"
        val safeEtaIs = etaIs.coerceIn(0.35, 0.99)
        val h2Act = s1Comp.hKjKg + (s2Is.hKjKg - s1Comp.hKjKg) / safeEtaIs
        val s2 = CoolPropBridge.resolveHP(fluid, h2Act, pDischarge)
            ?: return null to "实际排气状态计算失败 (${CoolPropBridge.lastError().take(80)})"

        // Isenthalpic expansion
        val s4Raw = CoolPropBridge.resolveHP(fluid, s3Exp.hKjKg, pe)
            ?: return null to "节流出口状态计算失败 (${CoolPropBridge.lastError().take(80)})"
        val q4 = if (s4Raw.quality.isFinite()) s4Raw.quality
        else ((s4Raw.hKjKg - evapBub.hKjKg) / (evapDew.hKjKg - evapBub.hKjKg)).coerceIn(0.0, 1.0)
        val s4 = s4Raw.copy(quality = q4)

        val qEvapUnit = s1Evap.hKjKg - s4.hKjKg
        val qCondUnit = s2.hKjKg - s3Cond.hKjKg
        val wCompUnit = s2.hKjKg - s1Comp.hKjKg
        if (qEvapUnit <= 0.1 || wCompUnit <= 0.1) {
            return null to "当前工况下循环无有效制冷/做功，请调整温度"
        }

        val safeEtaVol = etaVol.coerceIn(0.35, 1.0)
        val mFlow: Double
        val dispM3h: Double

        if (lockMode == LockMode.CAPACITY) {
            val denom = if (isHeatPump) qCondUnit else qEvapUnit
            mFlow = max(0.0001, targetCapacityKw) / denom
            dispM3h = (mFlow / s1Comp.rhoKgM3) * 3600.0 / safeEtaVol
        } else {
            dispM3h = max(0.1, targetDispM3h)
            val volFlowAct = dispM3h * safeEtaVol / 3600.0
            mFlow = volFlowAct * s1Comp.rhoKgM3
        }

        val evapCapKw = mFlow * qEvapUnit
        val condCapKw = mFlow * qCondUnit
        val compWorkKw = mFlow * wCompUnit
        val copC = qEvapUnit / wCompUnit
        val copH = qCondUnit / wCompUnit
        val volCooling = qEvapUnit * s1Comp.rhoKgM3

        if (useIhx) {
            states += CycleStatePoint("1'", "蒸发器出口", s1Evap)
            states += CycleStatePoint("1", "压缩机吸气", s1Comp)
            states += CycleStatePoint("2", "压缩机排气", s2)
            states += CycleStatePoint("3", "冷凝器出口", s3Cond)
            states += CycleStatePoint("3'", "回热液出口", s3Exp)
            states += CycleStatePoint("4", "膨胀阀出口", s4)
        } else {
            states += CycleStatePoint("1", "压缩机吸气", s1Comp)
            states += CycleStatePoint("2", "压缩机排气", s2)
            states += CycleStatePoint("3", "冷凝器出口", s3Cond)
            states += CycleStatePoint("4", "膨胀阀出口", s4)
        }

        val (domeL, domeV) = buildDome(fluid, evapTC)
        val loop = if (useIhx) {
            listOf(
                PhPoint(s1Evap.hKjKg, s1Evap.pBar),
                PhPoint(s1Comp.hKjKg, s1Comp.pBar),
                PhPoint(s2.hKjKg, s2.pBar),
                PhPoint(s3Cond.hKjKg, s3Cond.pBar),
                PhPoint(s3Exp.hKjKg, s3Exp.pBar),
                PhPoint(s4.hKjKg, s4.pBar)
            )
        } else {
            listOf(
                PhPoint(s1Comp.hKjKg, s1Comp.pBar),
                PhPoint(s2.hKjKg, s2.pBar),
                PhPoint(s3Cond.hKjKg, s3Cond.pBar),
                PhPoint(s4.hKjKg, s4.pBar)
            )
        }

        return CycleResult(
            configType = when {
                isHeatPump -> CycleConfigType.HEAT_PUMP
                useIhx -> CycleConfigType.SINGLE_WITH_IHX
                else -> CycleConfigType.SINGLE_STAGE
            },
            fluid = fluid,
            evapPBar = pe,
            condPBar = pc,
            pressureRatio = pDischarge / pSuction,
            dischargeTC = s2.tC,
            evapCapKw = evapCapKw,
            condCapKw = condCapKw,
            compWorkKw = compWorkKw,
            copCooling = copC,
            copHeating = copH,
            massFlowKgS = mFlow,
            theoreticalDispM3h = dispM3h,
            volCoolingCapKjM3 = volCooling,
            glideEvapK = evapDew.tC - evapBub.tC,
            glideCondK = condDew.tC - condBub.tC,
            states = states,
            domeLiquid = domeL,
            domeVapor = domeV,
            loopPoints = loop,
            expansionQuality = q4
        ) to null
    }

    fun calculate(fluid: RefrigerantSpec, input: CycleInput): CycleResult {
        if (!CoolPropBridge.isLoaded) {
            return emptyError(fluid, input.configType, "离线 CoolProp 原生库未加载，请在云端构建 APK 后在真机运行。")
        }

        if (input.configType != CycleConfigType.CASCADE) {
            val (res, err) = solveSingleStage(
                fluid = fluid,
                evapTC = input.evapTC,
                condTC = input.condTC,
                superheatK = input.superheatK,
                subcoolingK = input.subcoolingK,
                etaIs = input.isentropicEff,
                etaVol = input.volumetricEff,
                suctionDpBar = input.suctionDpBar,
                dischargeDpBar = input.dischargeDpBar,
                useIhx = input.configType == CycleConfigType.SINGLE_WITH_IHX,
                ihxEff = input.ihxEff,
                tempBasis = input.tempBasis,
                lockMode = input.lockMode,
                targetCapacityKw = input.capacityKw,
                targetDispM3h = input.displacementM3h,
                isHeatPump = input.configType == CycleConfigType.HEAT_PUMP
            )
            return res ?: emptyError(fluid, input.configType, err ?: "计算失败")
        }

        // Two-stage Cascade Cycle
        val highFluid = FluidCatalog.byId(input.cascadeHighFluidId)
        val highEvapTC = input.cascadeMidTC - input.cascadeHxApproachK

        val lowRes: CycleResult
        val highRes: CycleResult

        if (input.lockMode == LockMode.HIGH_DISPLACEMENT) {
            // Solve high stage first from given high-stage compressor displacement
            val (hRes, hErr) = solveSingleStage(
                fluid = highFluid,
                evapTC = highEvapTC,
                condTC = input.condTC,
                superheatK = input.superheatK,
                subcoolingK = input.subcoolingK,
                etaIs = input.isentropicEff,
                etaVol = input.volumetricEff,
                suctionDpBar = 0.0,
                dischargeDpBar = 0.0,
                useIhx = false,
                ihxEff = 0.0,
                tempBasis = input.tempBasis,
                lockMode = LockMode.DISPLACEMENT,
                targetCapacityKw = 0.0,
                targetDispM3h = input.highDisplacementM3h,
                isHeatPump = false
            )
            if (hRes == null) {
                return emptyError(fluid, input.configType, "高温级(${highFluid.displayName}): ${hErr ?: "计算失败"}")
            }
            highRes = hRes

            // Cascade HX balance: low-stage condensing heat = high-stage evaporating cooling capacity
            val (lRes, lErr) = solveSingleStage(
                fluid = fluid,
                evapTC = input.evapTC,
                condTC = input.cascadeMidTC,
                superheatK = input.superheatK,
                subcoolingK = input.subcoolingK,
                etaIs = input.isentropicEff,
                etaVol = input.volumetricEff,
                suctionDpBar = input.suctionDpBar,
                dischargeDpBar = input.dischargeDpBar,
                useIhx = false,
                ihxEff = 0.0,
                tempBasis = input.tempBasis,
                lockMode = LockMode.CAPACITY,
                targetCapacityKw = highRes.evapCapKw,
                targetDispM3h = 0.0,
                isHeatPump = true // Matches targetCapacityKw against low-stage condCapKw
            )
            if (lRes == null) {
                return emptyError(fluid, input.configType, "低温级: ${lErr ?: "计算失败"}")
            }
            lowRes = lRes
        } else {
            val (lRes, lErr) = solveSingleStage(
                fluid = fluid,
                evapTC = input.evapTC,
                condTC = input.cascadeMidTC,
                superheatK = input.superheatK,
                subcoolingK = input.subcoolingK,
                etaIs = input.isentropicEff,
                etaVol = input.volumetricEff,
                suctionDpBar = input.suctionDpBar,
                dischargeDpBar = input.dischargeDpBar,
                useIhx = false,
                ihxEff = 0.0,
                tempBasis = input.tempBasis,
                lockMode = input.lockMode,
                targetCapacityKw = input.capacityKw,
                targetDispM3h = input.displacementM3h,
                isHeatPump = false
            )
            if (lRes == null) {
                return emptyError(fluid, input.configType, "低温级: ${lErr ?: "计算失败"}")
            }
            lowRes = lRes

            val (hRes, hErr) = solveSingleStage(
                fluid = highFluid,
                evapTC = highEvapTC,
                condTC = input.condTC,
                superheatK = input.superheatK,
                subcoolingK = input.subcoolingK,
                etaIs = input.isentropicEff,
                etaVol = input.volumetricEff,
                suctionDpBar = 0.0,
                dischargeDpBar = 0.0,
                useIhx = false,
                ihxEff = 0.0,
                tempBasis = input.tempBasis,
                lockMode = LockMode.CAPACITY,
                targetCapacityKw = lowRes.condCapKw,
                targetDispM3h = 0.0,
                isHeatPump = false
            )
            if (hRes == null) {
                return emptyError(fluid, input.configType, "高温级(${highFluid.displayName}): ${hErr ?: "计算失败"}")
            }
            highRes = hRes
        }

        val totalWork = lowRes.compWorkKw + highRes.compWorkKw
        val sysCopC = lowRes.evapCapKw / totalWork
        val sysCopH = highRes.condCapKw / totalWork
        val mergedStates = lowRes.states.map { it.copy(code = "L${it.code}", name = "低温 ${it.name}") } +
            highRes.states.map { it.copy(code = "H${it.code}", name = "高温 ${it.name}") }

        return lowRes.copy(
            configType = CycleConfigType.CASCADE,
            highFluid = highFluid,
            condCapKw = highRes.condCapKw,
            compWorkKw = totalWork,
            copCooling = sysCopC,
            copHeating = sysCopH,
            states = mergedStates,
            lowCondCapKw = lowRes.condCapKw,
            highEvapCapKw = highRes.evapCapKw,
            highCompWorkKw = highRes.compWorkKw,
            highPressureRatio = highRes.pressureRatio,
            highDischargeTC = highRes.dischargeTC,
            highMassFlowKgS = highRes.massFlowKgS,
            highTheoreticalDispM3h = highRes.theoreticalDispM3h,
            lowCompWorkKw = lowRes.compWorkKw,
            highExpansionQuality = highRes.expansionQuality,
            highDomeLiquid = highRes.domeLiquid,
            highDomeVapor = highRes.domeVapor,
            highLoopPoints = highRes.loopPoints
        )
    }

    private fun emptyError(fluid: RefrigerantSpec, type: CycleConfigType, msg: String): CycleResult =
        CycleResult(
            configType = type,
            fluid = fluid,
            evapPBar = Double.NaN,
            condPBar = Double.NaN,
            pressureRatio = Double.NaN,
            dischargeTC = Double.NaN,
            evapCapKw = Double.NaN,
            condCapKw = Double.NaN,
            compWorkKw = Double.NaN,
            copCooling = Double.NaN,
            copHeating = Double.NaN,
            massFlowKgS = Double.NaN,
            theoreticalDispM3h = Double.NaN,
            volCoolingCapKjM3 = Double.NaN,
            glideEvapK = Double.NaN,
            glideCondK = Double.NaN,
            states = emptyList(),
            domeLiquid = emptyList(),
            domeVapor = emptyList(),
            loopPoints = emptyList(),
            errorMessage = msg
        )
}
