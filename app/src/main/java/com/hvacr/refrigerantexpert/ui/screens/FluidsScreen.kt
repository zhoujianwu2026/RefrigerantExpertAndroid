package com.hvacr.refrigerantexpert.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hvacr.refrigerantexpert.engine.FluidCatalog
import com.hvacr.refrigerantexpert.ui.MainTab
import com.hvacr.refrigerantexpert.ui.MainViewModel

@Composable
fun FluidsScreen(vm: MainViewModel, onShowToast: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    var safetyFilter by remember { mutableStateOf("ALL") }

    val filtered = remember(query, safetyFilter, vm.favorites) {
        val q = query.trim().lowercase()
        FluidCatalog.all
            .filter { safetyFilter == "ALL" || it.safetyClass == safetyFilter }
            .filter {
                q.isEmpty() ||
                    it.id.lowercase().contains(q) ||
                    it.compositionDesc.lowercase().contains(q) ||
                    it.applicationNote.lowercase().contains(q)
            }
            .sortedByDescending { vm.favorites.contains(it.id) }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索 R-407C / R-515B / R-1233zd(E)...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("ALL" to "全部(14)", "A1" to "A1", "A2L" to "A2L", "A2" to "A2", "B1" to "B1").forEach { (k, l) ->
                FilterChip(
                    selected = safetyFilter == k,
                    onClick = { safetyFilter = k },
                    label = { Text(l) }
                )
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.id }) { f ->
                val isSelected = f.id == vm.activeFluidId
                val isFav = vm.favorites.contains(f.id)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            vm.selectFluid(f.id)
                            vm.activeTab = MainTab.CYCLES
                            onShowToast("已切换当前制冷剂为 ${f.displayName}")
                        },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(f.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(f.series, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    f.safetyClass,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (f.safetyClass == "A1") Color(0xFF15803D) else Color(0xFFB45309)
                                )
                            }
                            IconButton(onClick = { vm.toggleFavorite(f.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (isFav) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                    contentDescription = "收藏",
                                    tint = if (isFav) Color(0xFFD97706) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(f.compositionDesc, style = MaterialTheme.typography.bodySmall)
                        Text(f.applicationNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Divider(color = MaterialTheme.colorScheme.outline)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("GWP ${f.gwp}", style = MaterialTheme.typography.labelSmall)
                            Text("沸点 ${f.nbpC}°C", style = MaterialTheme.typography.labelSmall)
                            Text("Tc ${f.tCritC}°C", style = MaterialTheme.typography.labelSmall)
                            Text("Pc ${f.pCritBar} bar", style = MaterialTheme.typography.labelSmall)
                            Text("滑移 ${f.approxGlideK}K", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
