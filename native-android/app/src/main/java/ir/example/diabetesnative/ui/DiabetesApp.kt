package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private enum class AppTab(val route: String, val labelFa: String, val icon: ImageVector) {
    Home("home", "خانه", Icons.Filled.Home),
    Glucose("glucose", "قند", Icons.Filled.WaterDrop),
    Food("food", "غذا", Icons.Filled.Restaurant),
    Log("log", "دفتر", Icons.Filled.ListAlt),
    Reports("reports", "گزارش", Icons.Filled.Assessment),
    Learn("learn", "آموزش", Icons.Filled.MenuBook)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiabetesApp(
    vm: AppViewModel,
    state: MainUiState,
    externalRoute: String?,
    onExternalRouteConsumed: () -> Unit
) {
    var currentRoute by remember { mutableStateOf("home") }
    var glucosePresetLabel by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(externalRoute) {
        if (!externalRoute.isNullOrBlank()) {
            currentRoute = externalRoute
            onExternalRouteConsumed()
        }
    }

    LaunchedEffect(state.statusBannerFa) {
        state.statusBannerFa?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            vm.clearBanner()
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (currentRoute == "settings") "تنظیمات"
                            else if (currentRoute == "hypo") "افت قند و اورژانس"
                            else state.settings.displayChildName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                actions = {
                    // Single-row compact utility icons (Emergency, Night, Settings)
                    IconButton(
                        onClick = { currentRoute = "hypo" },
                        modifier = Modifier.semantics { contentDescription = "افت قند و اورژانس" }
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = AlertRed)
                    }
                    IconButton(
                        onClick = { vm.setNightMode(!state.prefs.nightMode) },
                        modifier = Modifier.semantics { contentDescription = "حالت شب" }
                    ) {
                        Icon(
                            if (state.prefs.nightMode) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                            contentDescription = null
                        )
                    }
                    IconButton(
                        onClick = { currentRoute = "settings" },
                        modifier = Modifier.semantics { contentDescription = "تنظیمات" }
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null)
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(modifier = Modifier.fillMaxWidth()) {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            if (tab == AppTab.Glucose) glucosePresetLabel = null
                            currentRoute = tab.route
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.labelFa) },
                        label = {
                            Text(
                                text = tab.labelFa,
                                maxLines = 1,
                                overflow = TextOverflow.Clip
                            )
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentRoute) {
                "home" -> HomeScreen(
                    state = state,
                    onGoGlucose = { label ->
                        glucosePresetLabel = label
                        currentRoute = "glucose"
                    },
                    onGoFood = { currentRoute = "food" },
                    onGoHypo = { currentRoute = "hypo" },
                    onGoSettings = { currentRoute = "settings" },
                    onLogBasal = { vm.saveBasal(state.settings.basalUnits) },
                    onConfirmPending = { id, injected -> vm.confirmPendingMeal(id, injected) },
                    onSnoozeAlarm = { id -> vm.snoozeAlarm(id, 15) }
                )
                "glucose" -> GlucoseScreen(
                    state = state,
                    presetLabel = glucosePresetLabel,
                    onSaveGlucose = { g, label, iso, sick, symptoms, ketone, note ->
                        vm.saveGlucose(g, label, iso, sick, symptoms, ketone, note)
                        currentRoute = "home"
                    },
                    onOpenHypo = { currentRoute = "hypo" }
                )
                "food" -> MealFoodScreen(
                    state = state,
                    onSaveMeal = { meal, g, measuredIso, ctxOnly, fu, raw, corr, fin, actual, status, items, fpHigh, fpLevel, kFat, kPro, lateMin, unk, sick, act ->
                        vm.saveMeal(meal, g, measuredIso, ctxOnly, fu, raw, corr, fin, actual, status, items, fpHigh, fpLevel, kFat, kPro, lateMin, unk, sick, act)
                        currentRoute = "home"
                    },
                    onAddCustomFood = { name, carbs, ref, fat, pro, zeroOk ->
                        vm.addCustomLabelFood(name, carbs, ref, fat, pro, zeroOk)
                    },
                    onGoGlucose = { currentRoute = "glucose" },
                    onGoHypo = { currentRoute = "hypo" }
                )
                "log" -> LogScreen(
                    state = state,
                    onConfirmPending = { id, injected -> vm.confirmPendingMeal(id, injected) },
                    onDeleteEntry = { vm.deleteEntry(it) }
                )
                "reports" -> ReportsScreen(state = state)
                "learn" -> LearnScreen(state = state)
                "hypo" -> EmergencyHypoScreen(
                    state = state,
                    onSaveHypo = { startG, retestG ->
                        vm.saveHypoEpisode(startG, retestG)
                        if (retestG != null && retestG >= state.settings.hypoThreshold) {
                            currentRoute = "home"
                        }
                    }
                )
                "settings" -> SettingsScreen(vm = vm, state = state)
            }
        }
    }
}
