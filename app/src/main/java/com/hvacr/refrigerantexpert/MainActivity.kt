package com.hvacr.refrigerantexpert

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hvacr.refrigerantexpert.engine.FluidCatalog
import com.hvacr.refrigerantexpert.ui.MainTab
import com.hvacr.refrigerantexpert.ui.MainViewModel
import com.hvacr.refrigerantexpert.ui.screens.*
import com.hvacr.refrigerantexpert.ui.theme.RefrigerantTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RefrigerantTheme {
                RefrigerantExpertApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RefrigerantExpertApp(vm: MainViewModel = viewModel()) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showFluidSheet by remember { mutableStateOf(false) }

    val showToast: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("制冷剂计算助手", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("离线 CoolProp 引擎", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { vm.toggleUnitSystem() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(vm.units.system.label, style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = { vm.togglePressureMode() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Text(vm.units.pressureMode.label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    val f = vm.activeFluid
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { showFluidSheet = true },
                        color = MaterialTheme.colorScheme.background,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        f.displayName,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Text(
                                    "${f.safetyClass} · GWP ${f.gwp}${if (f.isBlendWithGlide) " · 滑移 ${f.approxGlideK}K" else ""}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text("切换 ▾", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    val icon = when (tab) {
                        MainTab.CYCLES -> Icons.Filled.Loop
                        MainTab.SIZING -> Icons.Filled.Straighten
                        MainTab.TABLES -> Icons.Filled.TableChart
                        MainTab.FLUIDS -> Icons.Filled.WaterDrop
                        MainTab.SETTINGS -> Icons.Filled.Settings
                    }
                    NavigationBarItem(
                        selected = vm.activeTab == tab,
                        onClick = { vm.activeTab = tab },
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label, maxLines = 1) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (vm.activeTab) {
                MainTab.CYCLES -> CycleScreen(vm, showToast)
                MainTab.SIZING -> SizingScreen(vm)
                MainTab.TABLES -> TableScreen(vm)
                MainTab.FLUIDS -> FluidsScreen(vm, showToast)
                MainTab.SETTINGS -> SettingsScreen(vm)
            }
        }
    }

    if (showFluidSheet) {
        ModalBottomSheet(onDismissRequest = { showFluidSheet = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("选择当前制冷剂", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val sorted = FluidCatalog.all.sortedByDescending { vm.favorites.contains(it.id) }
                    items(sorted, key = { it.id }) { f ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable {
                                vm.selectFluid(f.id)
                                showFluidSheet = false
                            },
                            color = if (f.id == vm.activeFluidId) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text("${f.displayName}  ·  ${f.series}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                    Text("${f.safetyClass} · GWP ${f.gwp} · 沸点 ${f.nbpC}°C", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (f.id == vm.activeFluidId) {
                                    Text("当前", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
