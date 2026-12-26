package com.hvacr.refrigerantexpert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.*
import com.hvacr.refrigerantexpert.ui.MainViewModel

@Composable
fun TableScreen(vm: MainViewModel) {
    val u = vm.units
    val ctx = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Quick PT Lookup Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("单点 PT 速查", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("饱和温度: ${u.formatT(vm.quickPtC)} ${u.tUnit}", style = MaterialTheme.typography.bodySmall)
                        Slider(
                            value = vm.quickPtC.toFloat(),
                            onValueChange = {
                                vm.quickPtC = it.toInt().toDouble()
                                vm.recomputeQuickPt()
                            },
                            valueRange = -40f..80f
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.End) {
                            Text("压力 ${u.pUnit}", style = MaterialTheme.typography.labelSmall)
                            Text(
                                vm.quickPtVap?.let { u.formatP(it.pBar) } ?: "—",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        // Controls Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TableKind.entries.forEach { k ->
                        val sel = vm.tableKind == k
                        FilledTonalButton(
                            onClick = { vm.tableKind = k },
                            modifier = Modifier.weight(1f).height(34.dp),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
                                contentColor = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) { Text(k.label, style = MaterialTheme.typography.labelMedium) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TablePhase.entries.forEach { p ->
                        FilterChip(
                            selected = vm.tablePhase == p,
                            onClick = {
                                vm.tablePhase = p
                                vm.recomputeTable()
                            },
                            label = { Text(p.label) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("起始 (°C)", vm.tableStartC, Modifier.weight(1f)) { vm.tableStartC = it; vm.recomputeTable() }
                    NumField("结束 (°C)", vm.tableEndC, Modifier.weight(1f)) { vm.tableEndC = it; vm.recomputeTable() }
                    NumField("步长 (K)", vm.tableStepK, Modifier.weight(1f)) { vm.tableStepK = it; vm.recomputeTable() }
                }

                if (vm.tablePhase != TablePhase.SATURATED) {
                    NumField(
                        if (vm.tablePhase == TablePhase.SUPERHEATED) "过热度 ΔT (K)" else "过冷度 ΔT (K)",
                        vm.tableOffsetK,
                        Modifier.fillMaxWidth()
                    ) { vm.tableOffsetK = it; vm.recomputeTable() }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("共 ${vm.tableRows.size} 行", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = {
                            if (vm.tableRows.isNotEmpty()) {
                                val csv = vm.buildCsvText()
                                TableCalculator.exportAndShareCsv(ctx, "${vm.activeFluid.id}_table.csv", csv)
                            }
                        }
                    ) { Text("导出 CSV 分享") }
                }
            }
        }

        // Data Table
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(10.dp).horizontalScroll(rememberScrollState())) {
                if (vm.tableKind == TableKind.THERMO) {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        TableCell("T(${u.tUnit})", 64.dp, true)
                        TableCell("P ${u.pUnit}", 76.dp, true)
                        TableCell("h_l(${u.hUnit})", 78.dp, true)
                        TableCell("h_v(${u.hUnit})", 78.dp, true)
                        TableCell("ρ_l", 64.dp, true)
                        TableCell("ρ_v", 64.dp, true)
                    }
                    Divider(color = MaterialTheme.colorScheme.outline)
                    vm.tableRows.forEach { r ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            TableCell(u.formatT(r.refTC), 64.dp, true)
                            TableCell(u.formatP(r.refPBar), 76.dp)
                            TableCell(r.liquid?.let { u.formatH(it.hKjKg) } ?: "—", 78.dp)
                            TableCell(r.vapor?.let { u.formatH(it.hKjKg) } ?: "—", 78.dp)
                            TableCell(r.liquid?.let { u.formatRho(it.rhoKgM3) } ?: "—", 64.dp)
                            TableCell(r.vapor?.let { u.formatRho(it.rhoKgM3) } ?: "—", 64.dp)
                        }
                    }
                } else {
                    Row(Modifier.padding(vertical = 4.dp)) {
                        TableCell("T(${u.tUnit})", 64.dp, true)
                        TableCell("μ_l(μPa·s)", 78.dp, true)
                        TableCell("μ_v(μPa·s)", 78.dp, true)
                        TableCell("k_l(mW/mK)", 82.dp, true)
                        TableCell("σ(mN/m)", 72.dp, true)
                    }
                    Divider(color = MaterialTheme.colorScheme.outline)
                    vm.tableRows.forEach { r ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            TableCell(u.formatT(r.refTC), 64.dp, true)
                            TableCell(r.liquid?.let { String.format("%.1f", it.muUPaS) } ?: "—", 78.dp)
                            TableCell(r.vapor?.let { String.format("%.2f", it.muUPaS) } ?: "—", 78.dp)
                            TableCell(r.liquid?.let { String.format("%.1f", it.kMWmK) } ?: "—", 82.dp)
                            TableCell(r.liquid?.let { String.format("%.2f", it.sigmaMNm) } ?: "—", 72.dp)
                        }
                    }
                }
            }
        }
    }
}
