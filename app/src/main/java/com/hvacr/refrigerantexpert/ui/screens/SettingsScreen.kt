package com.hvacr.refrigerantexpert.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.CoolPropBridge
import com.hvacr.refrigerantexpert.engine.PressureMode
import com.hvacr.refrigerantexpert.engine.UnitSystem
import com.hvacr.refrigerantexpert.ui.MainViewModel

@Composable
fun SettingsScreen(vm: MainViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("单位制与显示", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("全局单位制", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = vm.units.system == UnitSystem.SI,
                            onClick = { vm.units = vm.units.copy(system = UnitSystem.SI) },
                            label = { Text("SI 国际制") }
                        )
                        FilterChip(
                            selected = vm.units.system == UnitSystem.IP,
                            onClick = { vm.units = vm.units.copy(system = UnitSystem.IP) },
                            label = { Text("IP 英制") }
                        )
                    }
                }
                Divider(color = MaterialTheme.colorScheme.outline)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("压力基准", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = vm.units.pressureMode == PressureMode.ABS,
                            onClick = { vm.units = vm.units.copy(pressureMode = PressureMode.ABS) },
                            label = { Text("绝压 (a)") }
                        )
                        FilterChip(
                            selected = vm.units.pressureMode == PressureMode.GAUGE,
                            onClick = { vm.units = vm.units.copy(pressureMode = PressureMode.GAUGE) },
                            label = { Text("表压 (g)") }
                        )
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已保存循环方案 (${vm.savedProjects.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (vm.savedProjects.isEmpty()) {
                    Text("暂无保存方案，可在「循环计算」页点击“保存方案”记录工况。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    vm.savedProjects.forEach { proj ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { vm.loadProject(proj) }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(proj.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(proj.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { vm.deleteProject(proj.id) }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Divider(color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("离线物性计算引擎", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "CoolProp C++ 状态: ${if (CoolPropBridge.isLoaded) "已加载 (v${CoolPropBridge.version()})" else "未加载"}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "内置 14 种制冷剂（含 R-407C、R-32、R-142b、R-245fa、R-515B、R-1233zd(E)），所有物性、循环与管径选型均在手机端 100% 离线计算。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
