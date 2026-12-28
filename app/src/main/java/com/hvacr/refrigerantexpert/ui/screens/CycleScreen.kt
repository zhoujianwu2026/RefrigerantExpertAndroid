package com.hvacr.refrigerantexpert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.*
import com.hvacr.refrigerantexpert.ui.MainViewModel
import com.hvacr.refrigerantexpert.ui.components.LogPhChart

@Composable
fun CycleScreen(vm: MainViewModel, onShowToast: (String) -> Unit) {
    val inp = vm.cycleInput
    val res = vm.cycleResult
    val u = vm.units
    val fluid = vm.activeFluid
    var showAdvanced by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 4 Cycle Configurations (matches CRE 1.0)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CycleConfigType.entries.forEach { cfg ->
                val selected = inp.configType == cfg
                FilledTonalButton(
                    onClick = {
                        vm.updateCycleInput {
                            val nextLock = if (cfg != CycleConfigType.CASCADE && it.lockMode == LockMode.HIGH_DISPLACEMENT) {
                                LockMode.DISPLACEMENT
                            } else it.lockMode
                            it.copy(configType = cfg, lockMode = nextLock)
                        }
                    },
                    modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Text(cfg.shortLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }

        // Error Banner if CoolProp not loaded or invalid input
        if (res?.errorMessage != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Text(
                    res.errorMessage,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        // Primary KPI Cards: 制冷EER | 制热COP | 压缩比 | 排气温度
        if (res != null && res.errorMessage == null) {
            val isCascade = inp.configType == CycleConfigType.CASCADE
            val eerValue = if (u.system == UnitSystem.IP) res.copCooling * 3.4121416 else res.copCooling
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KpiCard(
                    title = "制冷EER",
                    value = String.format("%.2f", eerValue),
                    highlight = true,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = "制热COP",
                    value = String.format("%.2f", res.copHeating),
                    highlight = inp.configType == CycleConfigType.HEAT_PUMP,
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = if (isCascade) "低温压比" else "压缩比",
                    value = String.format("%.2f", res.pressureRatio),
                    modifier = Modifier.weight(1f)
                )
                KpiCard(
                    title = if (isCascade) "低温排温" else "排气温度",
                    value = "${u.formatT(res.dischargeTC)}${u.tUnit}",
                    modifier = Modifier.weight(1f)
                )
            }

            // Energy & Sizing Summary Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Row 1: 制冷量 | 制热量 | 功耗
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MiniMetric("制冷量", "${u.formatCap(res.evapCapKw)} ${u.capUnit}", Modifier.weight(1f))
                        MiniMetric("制热量", "${u.formatCap(res.condCapKw)} ${u.capUnit}", Modifier.weight(1f))
                        MiniMetric(
                            if (isCascade) "总功耗" else "功耗",
                            "${u.formatCap(res.compWorkKw)} ${u.capUnit}",
                            Modifier.weight(1f)
                        )
                    }
                    Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                    if (isCascade) {
                        // Row 2 (Cascade): Both Low-Stage & High-Stage Compressor Displacements
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MiniMetric(
                                "低温排量 (${res.fluid.displayName})",
                                "${u.formatDisp(res.theoreticalDispM3h)} ${u.dispUnit}",
                                Modifier.weight(1f),
                                highlight = inp.lockMode != LockMode.DISPLACEMENT
                            )
                            MiniMetric(
                                "高温排量 (${res.highFluid?.displayName ?: "—"})",
                                "${u.formatDisp(res.highTheoreticalDispM3h ?: Double.NaN)} ${u.dispUnit}",
                                Modifier.weight(1f),
                                highlight = inp.lockMode != LockMode.HIGH_DISPLACEMENT
                            )
                        }
                        // Row 3 (Cascade): Low-stage heating cap + mass flow, High-stage cooling cap + mass flow
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MiniMetric(
                                "低温制热量 / 循环量",
                                "${u.formatCap(res.lowCondCapKw ?: Double.NaN)} ${u.capUnit} / ${u.formatFlow(res.massFlowKgS)} ${u.flowUnit}",
                                Modifier.weight(1f)
                            )
                            MiniMetric(
                                "高温制冷量 / 循环量",
                                "${u.formatCap(res.highEvapCapKw ?: Double.NaN)} ${u.capUnit} / ${u.formatFlow(res.highMassFlowKgS ?: Double.NaN)} ${u.flowUnit}",
                                Modifier.weight(1f)
                            )
                        }
                        // Row 4 (Cascade): Power, High PR/Disch, Expansion Valve Qualities
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MiniMetric("低/高温功耗", "${u.formatCap(res.lowCompWorkKw ?: Double.NaN)} / ${u.formatCap(res.highCompWorkKw ?: Double.NaN)}", Modifier.weight(1f))
                            MiniMetric(
                                "低/高节流干度",
                                "${String.format("%.3f", res.expansionQuality)} / ${String.format("%.3f", res.highExpansionQuality ?: Double.NaN)}",
                                Modifier.weight(1f)
                            )
                        }
                    } else {
                        // Row 2 (Single/IHX/HP): 排量 | 流量 | 膨胀阀出口干度
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MiniMetric("理论排量", "${u.formatDisp(res.theoreticalDispM3h)} ${u.dispUnit}", Modifier.weight(1f))
                            MiniMetric("质量流量", "${u.formatFlow(res.massFlowKgS)} ${u.flowUnit}", Modifier.weight(1f))
                            MiniMetric("节流出口干度", String.format("%.3f", res.expansionQuality), Modifier.weight(1f))
                        }
                    }
                }
            }

            // Glide badge for blends (e.g. R-407C, R-449A, R-454B)
            if (fluid.isBlendWithGlide) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "${fluid.displayName} 存在温度滑移 · 蒸发 ${u.formatDT(res.glideEvapK)}${u.dTUnit} / 冷凝 ${u.formatDT(res.glideCondK)}${u.dTUnit}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TempBasis.entries.forEach { b ->
                                FilterChip(
                                    selected = inp.tempBasis == b,
                                    onClick = { vm.updateCycleInput { it.copy(tempBasis = b) } },
                                    label = { Text(b.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }

            // log p-h Chart Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (inp.configType == CycleConfigType.CASCADE) "双级复叠压焓图 (${fluid.displayName} + ${inp.cascadeHighFluidId})"
                            else "实时压焓图 log p-h (${inp.configType.shortLabel})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        TextButton(
                            onClick = {
                                vm.saveCurrentCycleProject()
                                onShowToast("已保存到「设置 → 已保存方案」")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("保存方案")
                        }
                    }
                    LogPhChart(result = res, units = u)
                }
            }
        }

        // Operating Parameters Input Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("工况参数输入", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

                // Cascade Extra Controls
                if (inp.configType == CycleConfigType.CASCADE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("高温级冷媒", style = MaterialTheme.typography.bodySmall)
                        var expanded by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { expanded = true }) {
                                Text(inp.cascadeHighFluidId)
                            }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                FluidCatalog.all.forEach { f ->
                                    DropdownMenuItem(
                                        text = { Text("${f.displayName} (${f.series})") },
                                        onClick = {
                                            expanded = false
                                            vm.updateCycleInput { it.copy(cascadeHighFluidId = f.id) }
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("中间冷凝 (°C)", inp.cascadeMidTC, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(cascadeMidTC = v) }
                        }
                        NumField("复叠温差 (K)", inp.cascadeHxApproachK, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(cascadeHxApproachK = v.coerceAtLeast(1.0)) }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("蒸发温度 (°C)", inp.evapTC, Modifier.weight(1f)) { v ->
                        vm.updateCycleInput { it.copy(evapTC = v) }
                    }
                    NumField("冷凝温度 (°C)", inp.condTC, Modifier.weight(1f)) { v ->
                        vm.updateCycleInput { it.copy(condTC = v) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("吸气过热 (K)", inp.superheatK, Modifier.weight(1f)) { v ->
                        vm.updateCycleInput { it.copy(superheatK = v.coerceAtLeast(0.0)) }
                    }
                    NumField("液态过冷 (K)", inp.subcoolingK, Modifier.weight(1f)) { v ->
                        vm.updateCycleInput { it.copy(subcoolingK = v.coerceAtLeast(0.0)) }
                    }
                }

                // Capacity <-> Displacement Mutual Lock (Cascade supports Low-stage OR High-stage displacement)
                Divider(color = MaterialTheme.colorScheme.outline)
                if (inp.configType == CycleConfigType.CASCADE) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = inp.lockMode == LockMode.CAPACITY,
                            onClick = { vm.updateCycleInput { it.copy(lockMode = LockMode.CAPACITY) } },
                            label = { Text("给定冷量") }
                        )
                        FilterChip(
                            selected = inp.lockMode == LockMode.DISPLACEMENT,
                            onClick = { vm.updateCycleInput { it.copy(lockMode = LockMode.DISPLACEMENT) } },
                            label = { Text("给定低温排量") }
                        )
                        FilterChip(
                            selected = inp.lockMode == LockMode.HIGH_DISPLACEMENT,
                            onClick = { vm.updateCycleInput { it.copy(lockMode = LockMode.HIGH_DISPLACEMENT) } },
                            label = { Text("给定高温排量") }
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = inp.lockMode == LockMode.CAPACITY,
                            onClick = { vm.updateCycleInput { it.copy(lockMode = LockMode.CAPACITY) } },
                            label = { Text("给定冷量/热量") }
                        )
                        FilterChip(
                            selected = inp.lockMode != LockMode.CAPACITY,
                            onClick = { vm.updateCycleInput { it.copy(lockMode = LockMode.DISPLACEMENT) } },
                            label = { Text("给定理论排量") }
                        )
                    }
                }
                when {
                    inp.lockMode == LockMode.CAPACITY -> {
                        NumField(
                            if (inp.configType == CycleConfigType.HEAT_PUMP) "制热量 (kW)" else "制冷量 (kW)",
                            inp.capacityKw,
                            Modifier.fillMaxWidth()
                        ) { v -> vm.updateCycleInput { it.copy(capacityKw = v.coerceAtLeast(0.1)) } }
                    }
                    inp.configType == CycleConfigType.CASCADE && inp.lockMode == LockMode.HIGH_DISPLACEMENT -> {
                        NumField(
                            "高温级压缩机理论排量 (m³/h · ${inp.cascadeHighFluidId})",
                            inp.highDisplacementM3h,
                            Modifier.fillMaxWidth()
                        ) { v -> vm.updateCycleInput { it.copy(highDisplacementM3h = v.coerceAtLeast(0.1)) } }
                    }
                    else -> {
                        NumField(
                            if (inp.configType == CycleConfigType.CASCADE) "低温级压缩机理论排量 (m³/h · ${fluid.displayName})"
                            else "压缩机理论排量 (m³/h)",
                            inp.displacementM3h,
                            Modifier.fillMaxWidth()
                        ) { v -> vm.updateCycleInput { it.copy(displacementM3h = v.coerceAtLeast(0.1)) } }
                    }
                }

                // Expandable Efficiency & Pressure Drop
                TextButton(
                    onClick = { showAdvanced = !showAdvanced },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(if (showAdvanced) "收起效率与压降 ▴" else "展开压缩机效率 / 压降 / IHX ▾")
                }
                if (showAdvanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("等熵效率 (0-1)", inp.isentropicEff, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(isentropicEff = v.coerceIn(0.35, 0.99)) }
                        }
                        NumField("容积效率 (0-1)", inp.volumetricEff, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(volumetricEff = v.coerceIn(0.35, 1.0)) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("吸气压降 (bar)", inp.suctionDpBar, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(suctionDpBar = v.coerceAtLeast(0.0)) }
                        }
                        NumField("排气压降 (bar)", inp.dischargeDpBar, Modifier.weight(1f)) { v ->
                            vm.updateCycleInput { it.copy(dischargeDpBar = v.coerceAtLeast(0.0)) }
                        }
                    }
                    if (inp.configType == CycleConfigType.SINGLE_WITH_IHX) {
                        NumField("回热器效率 IHX (0-0.95)", inp.ihxEff, Modifier.fillMaxWidth()) { v ->
                            vm.updateCycleInput { it.copy(ihxEff = v.coerceIn(0.0, 0.95)) }
                        }
                    }
                }
            }
        }

        // State Points Table
        if (res != null && res.states.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.padding(10.dp).horizontalScroll(rememberScrollState())) {
                    Text("各状态点参数", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.padding(vertical = 4.dp)) {
                        TableCell("点", 36.dp, bold = true)
                        TableCell("位置", 94.dp, bold = true)
                        TableCell("T (${u.tUnit})", 64.dp, bold = true)
                        TableCell("P ${u.pUnit}", 74.dp, bold = true)
                        TableCell("h (${u.hUnit})", 72.dp, bold = true)
                        TableCell("s (${u.sUnit})", 82.dp, bold = true)
                        TableCell("ρ (${u.rhoUnit})", 68.dp, bold = true)
                        TableCell("干度 x", 58.dp, bold = true)
                    }
                    Divider(color = MaterialTheme.colorScheme.outline)
                    res.states.forEach { pt ->
                        Row(Modifier.padding(vertical = 5.dp)) {
                            TableCell(pt.code, 36.dp, bold = true)
                            TableCell(pt.name, 94.dp)
                            TableCell(u.formatT(pt.state.tC), 64.dp)
                            TableCell(u.formatP(pt.state.pBar), 74.dp)
                            TableCell(u.formatH(pt.state.hKjKg), 72.dp)
                            TableCell(u.formatS(pt.state.sKjKgK), 82.dp)
                            TableCell(u.formatRho(pt.state.rhoKgM3), 68.dp)
                            TableCell(
                                if (pt.state.quality.isFinite() && pt.state.quality in 0.0..1.0)
                                    String.format("%.3f", pt.state.quality)
                                else "—",
                                58.dp
                            )
                        }
                    }
                }
            }
        }

        if (vm.cycleLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun KpiCard(title: String, value: String, highlight: Boolean = false, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun MiniMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun NumField(label: String, value: Double, modifier: Modifier = Modifier, onCommit: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            raw.toDoubleOrNull()?.let { onCommit(it) }
        },
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

@Composable
fun TableCell(text: String, width: androidx.compose.ui.unit.Dp, bold: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier.width(width).padding(end = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 1
    )
}
