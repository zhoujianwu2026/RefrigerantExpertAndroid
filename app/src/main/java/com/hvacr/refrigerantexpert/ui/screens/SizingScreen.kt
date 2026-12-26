package com.hvacr.refrigerantexpert.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.LineType
import com.hvacr.refrigerantexpert.ui.MainViewModel

@Composable
fun SizingScreen(vm: MainViewModel) {
    val inp = vm.sizingInput
    val res = vm.sizingResult
    val u = vm.units

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Line Type Selector (Suction / Discharge / Liquid)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            LineType.entries.forEach { lt ->
                val selected = inp.lineType == lt
                FilledTonalButton(
                    onClick = {
                        vm.updateSizingInput {
                            it.copy(lineType = lt, maxAllowedDtK = lt.maxDtK)
                        }
                    },
                    modifier = Modifier.weight(1f).height(36.dp),
                    shape = RoundedCornerShape(9.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Text(lt.label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (res?.errorMessage != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    res.errorMessage,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        // Recommendation Card
        res?.recommended?.let { rec ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("推荐铜管 (ACR Type L)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val badgeColor = when (rec.status) {
                            "OK" -> Color(0xFF15803D)
                            "LOW" -> Color(0xFFB45309)
                            else -> MaterialTheme.colorScheme.error
                        }
                        val badgeText = when (rec.status) {
                            "OK" -> "流速与回油良好"
                            "LOW" -> "流速偏低·注意回油"
                            "HIGH" -> "流速偏高·注意噪音"
                            else -> "温降超限·建议放大管径"
                        }
                        Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Text(rec.pipe.nominalInch, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text("外径 ${rec.pipe.odMm} mm · 内径 ${rec.pipe.idMm} mm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Divider(color = MaterialTheme.colorScheme.outline)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("实际流速", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${u.formatVel(rec.velocityMs)} ${u.velUnit}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("沿程压降", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${u.formatDP(rec.dpBar)} ${u.dpUnit}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("等效温降", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${u.formatDT(rec.eqSatTempDropK)} ${u.dTUnit}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Inputs Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("管路计算参数", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("系统冷量 (kW)", inp.capacityKw, Modifier.weight(1f)) { v ->
                        vm.updateSizingInput { it.copy(capacityKw = v.coerceAtLeast(0.5)) }
                    }
                    NumField("等效管长 (m)", inp.equivalentLengthM, Modifier.weight(1f)) { v ->
                        vm.updateSizingInput { it.copy(equivalentLengthM = v.coerceAtLeast(0.5)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("蒸发温度 (°C)", inp.evapTC, Modifier.weight(1f)) { v ->
                        vm.updateSizingInput { it.copy(evapTC = v) }
                    }
                    NumField("冷凝温度 (°C)", inp.condTC, Modifier.weight(1f)) { v ->
                        vm.updateSizingInput { it.copy(condTC = v) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("允许温降 ΔT (K)", inp.maxAllowedDtK, Modifier.weight(1f)) { v ->
                        vm.updateSizingInput { it.copy(maxAllowedDtK = v.coerceAtLeast(0.1)) }
                    }
                    if (inp.lineType != LineType.LIQUID) {
                        Row(
                            modifier = Modifier.weight(1f).padding(top = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            Text("垂直上升管", style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = inp.isVerticalRiser,
                                onCheckedChange = { vm.updateSizingInput { old -> old.copy(isVerticalRiser = it) } }
                            )
                        }
                    }
                }
            }
        }

        // Comparison Table
        if (res != null && res.rows.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "相邻规格对比（推荐流速 ${inp.lineType.vMin}–${inp.lineType.vMax} m/s）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Row {
                        TableCell("规格", 60.dp, bold = true)
                        TableCell("流速(${u.velUnit})", 76.dp, bold = true)
                        TableCell("压降(${u.dpUnit})", 78.dp, bold = true)
                        TableCell("ΔT(${u.dTUnit})", 64.dp, bold = true)
                        TableCell("评估", 58.dp, bold = true)
                    }
                    Divider(color = MaterialTheme.colorScheme.outline)
                    res.rows.forEach { r ->
                        val bg = if (r.isRecommended) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent
                        Row(
                            modifier = Modifier.fillMaxWidth().background(bg, RoundedCornerShape(6.dp)).padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TableCell(r.pipe.nominalInch, 60.dp, bold = r.isRecommended)
                            TableCell(u.formatVel(r.velocityMs), 76.dp, bold = r.isRecommended)
                            TableCell(u.formatDP(r.dpBar), 78.dp)
                            TableCell(u.formatDT(r.eqSatTempDropK), 64.dp)
                            val label = when {
                                r.isRecommended -> "推荐"
                                r.status == "LOW" -> "偏低"
                                r.status == "HIGH" -> "偏高"
                                r.status == "DP_HIGH" -> "压降大"
                                else -> "可用"
                            }
                            TableCell(label, 58.dp, bold = r.isRecommended)
                        }
                    }
                }
            }
        }
    }
}
