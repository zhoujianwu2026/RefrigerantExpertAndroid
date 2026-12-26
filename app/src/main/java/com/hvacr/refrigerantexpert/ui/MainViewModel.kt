package com.hvacr.refrigerantexpert.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hvacr.refrigerantexpert.engine.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainTab(val label: String) {
    CYCLES("循环计算"),
    SIZING("管径选型"),
    TABLES("物性表"),
    FLUIDS("冷媒库"),
    SETTINGS("设置")
}

data class SavedProject(
    val id: Long,
    val title: String,
    val fluidId: String,
    val input: CycleInput,
    val summary: String
)

class MainViewModel : ViewModel() {

    var activeTab by mutableStateOf(MainTab.CYCLES)
    var activeFluidId by mutableStateOf("R-410A")
    var units by mutableStateOf(UnitConfig())
    var favorites by mutableStateOf(FluidCatalog.all.filter { it.defaultFav }.map { it.id }.toSet())

    // Cycle state
    var cycleInput by mutableStateOf(CycleInput())
    var cycleResult by mutableStateOf<CycleResult?>(null)
    var cycleLoading by mutableStateOf(false)

    // Line sizing state
    var sizingInput by mutableStateOf(LineSizingInput())
    var sizingResult by mutableStateOf<LineSizingResult?>(null)
    var sizingLoading by mutableStateOf(false)

    // Property table state
    var tableKind by mutableStateOf(TableKind.THERMO)
    var tablePhase by mutableStateOf(TablePhase.SATURATED)
    var tableStartC by mutableStateOf(-20.0)
    var tableEndC by mutableStateOf(40.0)
    var tableStepK by mutableStateOf(5.0)
    var tableOffsetK by mutableStateOf(10.0)
    var quickPtC by mutableStateOf(5.0)
    var quickPtLiq by mutableStateOf<FluidState?>(null)
    var quickPtVap by mutableStateOf<FluidState?>(null)
    var tableRows by mutableStateOf<List<PropertyTableRow>>(emptyList())
    var tableLoading by mutableStateOf(false)

    // Saved projects (in-memory session list; easy to swap to Room)
    var savedProjects by mutableStateOf<List<SavedProject>>(emptyList())

    private var cycleJob: Job? = null
    private var sizingJob: Job? = null
    private var tableJob: Job? = null

    val activeFluid: RefrigerantSpec get() = FluidCatalog.byId(activeFluidId)

    init {
        recomputeAll()
    }

    fun selectFluid(id: String) {
        activeFluidId = id
        recomputeAll()
    }

    fun toggleUnitSystem() {
        units = units.copy(system = if (units.system == UnitSystem.SI) UnitSystem.IP else UnitSystem.SI)
    }

    fun togglePressureMode() {
        units = units.copy(pressureMode = if (units.pressureMode == PressureMode.ABS) PressureMode.GAUGE else PressureMode.ABS)
    }

    fun toggleFavorite(id: String) {
        favorites = if (favorites.contains(id)) favorites - id else favorites + id
    }

    fun updateCycleInput(transform: (CycleInput) -> CycleInput) {
        cycleInput = transform(cycleInput)
        recomputeCycle()
    }

    fun updateSizingInput(transform: (LineSizingInput) -> LineSizingInput) {
        sizingInput = transform(sizingInput)
        recomputeSizing()
    }

    fun recomputeAll() {
        recomputeCycle()
        recomputeSizing()
        recomputeQuickPt()
        recomputeTable()
    }

    fun recomputeCycle() {
        val fluid = activeFluid
        val inp = cycleInput
        cycleJob?.cancel()
        cycleLoading = true
        cycleJob = viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                CycleCalculator.calculate(fluid, inp)
            }
            cycleResult = res
            cycleLoading = false
        }
    }

    fun recomputeSizing() {
        val fluid = activeFluid
        val inp = sizingInput
        sizingJob?.cancel()
        sizingLoading = true
        sizingJob = viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                LineSizingCalculator.calculate(fluid, inp)
            }
            sizingResult = res
            sizingLoading = false
        }
    }

    fun recomputeQuickPt() {
        val fluid = activeFluid
        val t = quickPtC
        viewModelScope.launch {
            val pair = withContext(Dispatchers.Default) {
                if (!CoolPropBridge.isLoaded) null to null
                else CoolPropBridge.fromQT(fluid, 0.0, t) to CoolPropBridge.fromQT(fluid, 1.0, t)
            }
            quickPtLiq = pair.first
            quickPtVap = pair.second
        }
    }

    fun recomputeTable() {
        val fluid = activeFluid
        val phase = tablePhase
        val start = tableStartC
        val end = tableEndC
        val step = tableStepK
        val offset = tableOffsetK
        tableJob?.cancel()
        tableLoading = true
        tableJob = viewModelScope.launch {
            val rows = withContext(Dispatchers.Default) {
                TableCalculator.generateByTemperature(fluid, phase, start, end, step, offset)
            }
            tableRows = rows
            tableLoading = false
        }
    }

    fun saveCurrentCycleProject() {
        val res = cycleResult ?: return
        val cop = if (cycleInput.configType == CycleConfigType.HEAT_PUMP) res.copHeating else res.copCooling
        val summary = "Te ${units.formatT(cycleInput.evapTC)}${units.tUnit} / Tc ${units.formatT(cycleInput.condTC)}${units.tUnit} · COP ${String.format("%.2f", cop)}"
        val proj = SavedProject(
            id = System.currentTimeMillis(),
            title = "${activeFluid.displayName} ${cycleInput.configType.shortLabel}",
            fluidId = activeFluidId,
            input = cycleInput,
            summary = summary
        )
        savedProjects = listOf(proj) + savedProjects
    }

    fun loadProject(project: SavedProject) {
        activeFluidId = project.fluidId
        cycleInput = project.input
        activeTab = MainTab.CYCLES
        recomputeAll()
    }

    fun deleteProject(id: Long) {
        savedProjects = savedProjects.filterNot { it.id == id }
    }

    fun buildCsvText(): String {
        val sb = StringBuilder()
        val u = units
        sb.appendLine("# ${activeFluid.displayName} - ${tableKind.label} - ${tablePhase.label}")
        if (tableKind == TableKind.THERMO) {
            sb.appendLine("T(${u.tUnit}),P(${u.pUnit}),h_l(${u.hUnit}),h_v(${u.hUnit}),s_l(${u.sUnit}),s_v(${u.sUnit}),rho_l(${u.rhoUnit}),rho_v(${u.rhoUnit})")
            for (r in tableRows) {
                sb.appendLine(
                    listOf(
                        u.formatT(r.refTC),
                        u.formatP(r.refPBar),
                        r.liquid?.let { u.formatH(it.hKjKg) } ?: "",
                        r.vapor?.let { u.formatH(it.hKjKg) } ?: "",
                        r.liquid?.let { u.formatS(it.sKjKgK) } ?: "",
                        r.vapor?.let { u.formatS(it.sKjKgK) } ?: "",
                        r.liquid?.let { u.formatRho(it.rhoKgM3) } ?: "",
                        r.vapor?.let { u.formatRho(it.rhoKgM3) } ?: ""
                    ).joinToString(",")
                )
            }
        } else {
            sb.appendLine("T(${u.tUnit}),P(${u.pUnit}),mu_l(uPa*s),mu_v(uPa*s),k_l(mW/mK),k_v(mW/mK),Pr_l,Pr_v,sigma(mN/m)")
            for (r in tableRows) {
                sb.appendLine(
                    listOf(
                        u.formatT(r.refTC),
                        u.formatP(r.refPBar),
                        r.liquid?.let { String.format("%.1f", it.muUPaS) } ?: "",
                        r.vapor?.let { String.format("%.2f", it.muUPaS) } ?: "",
                        r.liquid?.let { String.format("%.1f", it.kMWmK) } ?: "",
                        r.vapor?.let { String.format("%.2f", it.kMWmK) } ?: "",
                        r.liquid?.let { String.format("%.2f", it.prandtl) } ?: "",
                        r.vapor?.let { String.format("%.2f", it.prandtl) } ?: "",
                        r.liquid?.let { String.format("%.2f", it.sigmaMNm) } ?: ""
                    ).joinToString(",")
                )
            }
        }
        return sb.toString()
    }
}
