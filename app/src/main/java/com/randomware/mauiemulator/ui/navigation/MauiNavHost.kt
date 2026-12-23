package com.randomware.mauiemulator.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.randomware.mauiemulator.AppContainer
import com.randomware.mauiemulator.data.preferences.AppSettings
import com.randomware.mauiemulator.ui.emulator.EmulatorScreen
import com.randomware.mauiemulator.ui.library.HomeScreen
import com.randomware.mauiemulator.ui.settings.SettingsScreen
import com.randomware.mauiemulator.ui.wizard.CreateVmScreen
import kotlinx.coroutines.launch

object Routes {
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val CREATE_VM = "create_vm"
    const val EMULATOR = "emulator/{vmId}"

    fun emulator(vmId: String) = "emulator/$vmId"
}

@Composable
fun MauiEmulatorRoot(
    container: AppContainer,
    settings: AppSettings,
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val profiles by container.vmRepository.profiles.collectAsStateWithLifecycle()
    val sessionState by container.vmSessionController.state.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val showTopLevelNav = currentRoute == Routes.LIBRARY || currentRoute == Routes.SETTINGS
    val useNavigationRail = LocalConfiguration.current.screenWidthDp >= 600

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showTopLevelNav && !useNavigationRail) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == Routes.LIBRARY,
                        onClick = {
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(Routes.LIBRARY) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                        icon = {
                            Icon(
                                if (currentRoute == Routes.LIBRARY) Icons.Filled.Devices else Icons.Outlined.Devices,
                                contentDescription = "VMs",
                            )
                        },
                        label = { Text("VMs") },
                    )
                    NavigationBarItem(
                        selected = currentRoute == Routes.SETTINGS,
                        onClick = {
                            navController.navigate(Routes.SETTINGS) {
                                popUpTo(Routes.LIBRARY)
                                launchSingleTop = true
                            }
                        },
                        icon = {
                            Icon(
                                if (currentRoute == Routes.SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = "Settings",
                            )
                        },
                        label = { Text("Settings") },
                    )
                }
            }
        },
    ) { outerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(outerPadding),
        ) {
            if (showTopLevelNav && useNavigationRail) {
                NavigationRail {
                    NavigationRailItem(
                        selected = currentRoute == Routes.LIBRARY,
                        onClick = {
                            navController.navigate(Routes.LIBRARY) {
                                popUpTo(Routes.LIBRARY) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                        icon = {
                            Icon(
                                if (currentRoute == Routes.LIBRARY) Icons.Filled.Devices else Icons.Outlined.Devices,
                                contentDescription = "VMs",
                            )
                        },
                        label = { Text("VMs") },
                    )
                    NavigationRailItem(
                        selected = currentRoute == Routes.SETTINGS,
                        onClick = {
                            navController.navigate(Routes.SETTINGS) {
                                popUpTo(Routes.LIBRARY)
                                launchSingleTop = true
                            }
                        },
                        icon = {
                            Icon(
                                if (currentRoute == Routes.SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = "Settings",
                            )
                        },
                        label = { Text("Settings") },
                    )
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                NavHost(
                    navController = navController,
                    startDestination = Routes.LIBRARY,
                ) {
                    composable(Routes.LIBRARY) {
                        HomeScreen(
                            profiles = profiles,
                            sessionState = sessionState,
                            onCreateVmClick = { navController.navigate(Routes.CREATE_VM) },
                            onOpenVmClick = { vmId -> navController.navigate(Routes.emulator(vmId)) },
                            onResetNvramClick = { vmId ->
                                scope.launch {
                                    val ok = container.vmRepository.resetNvramToCleanFlash(vmId)
                                    snackbarHostState.showSnackbar(
                                        if (ok) "Restored clean NOR flash & wiped NVRAM" else "Clean flash backup unavailable",
                                    )
                                }
                            },
                            onDeleteVmClick = { vmId ->
                                scope.launch {
                                    if (sessionState.activeVmId == vmId) {
                                        container.vmSessionController.stopActiveVm()
                                    }
                                    container.vmRepository.deleteVm(vmId)
                                    snackbarHostState.showSnackbar("Virtual machine deleted")
                                }
                            },
                            onOpenEngineSettingsClick = {
                                navController.navigate(Routes.SETTINGS) {
                                    popUpTo(Routes.LIBRARY)
                                    launchSingleTop = true
                                }
                            },
                        )
                    }

                    composable(Routes.CREATE_VM) {
                        CreateVmScreen(
                            vmRepository = container.vmRepository,
                            onNavigateBack = { navController.popBackStack() },
                            onVmCreated = { newVmId ->
                                navController.navigate(Routes.emulator(newVmId)) {
                                    popUpTo(Routes.CREATE_VM) { inclusive = true }
                                }
                            },
                        )
                    }

                    composable(
                        route = Routes.EMULATOR,
                        arguments = listOf(navArgument("vmId") { type = NavType.StringType }),
                    ) { entry ->
                        val vmId = entry.arguments?.getString("vmId").orEmpty()
                        val profile = profiles.firstOrNull { it.id == vmId }
                        if (profile != null) {
                            EmulatorScreen(
                                profile = profile,
                                sessionState = sessionState,
                                settings = settings,
                                onNavigateBack = { navController.popBackStack() },
                                onBootVm = { container.vmSessionController.bootVm(profile) },
                                onTogglePause = { container.vmSessionController.togglePauseResume() },
                                onResetVm = { container.vmSessionController.resetVm() },
                                onStopVm = { container.vmSessionController.stopActiveVm() },
                                onKeyEvent = { key, down ->
                                    container.vmSessionController.sendKeypadEvent(key, down)
                                },
                                onTouchEvent = { x, y, down ->
                                    container.vmSessionController.sendTouchEvent(x, y, down)
                                },
                                onSendUartCommand = { cmd ->
                                    container.vmSessionController.sendUartCommand(cmd)
                                },
                                onAddMmioStub = { addr, value, label ->
                                    container.vmSessionController.addQuickMmioStub(profile.id, addr, value, label)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Added MMIO stub $addr -> $value")
                                    }
                                },
                                onRemoveMmioRule = { ruleId ->
                                    scope.launch {
                                        container.vmRepository.removeMmioRule(profile.id, ruleId)
                                    }
                                },
                                onUpdateGdbSettings = { enabled, haltOnBoot ->
                                    scope.launch {
                                        container.vmRepository.updateProfile(
                                            profile.copy(gdbStubEnabled = enabled, haltOnBoot = haltOnBoot),
                                        )
                                        snackbarHostState.showSnackbar("Updated GDB settings (reboot VM to apply)")
                                    }
                                },
                                onSaveSnapshot = { slot -> container.vmSessionController.saveSnapshot(slot) },
                                onLoadSnapshot = { slot -> container.vmSessionController.loadSnapshot(slot) },
                                onResetNvram = {
                                    scope.launch {
                                        container.vmSessionController.stopActiveVm()
                                        val ok = container.vmRepository.resetNvramToCleanFlash(profile.id)
                                        snackbarHostState.showSnackbar(
                                            if (ok) "Clean NOR flash restored" else "Clean flash backup not found",
                                        )
                                    }
                                },
                            )
                        }
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            settings = settings,
                            onDynamicColorChange = { enabled ->
                                scope.launch { container.preferencesRepository.setUseDynamicColor(enabled) }
                            },
                            onThemeModeChange = { mode ->
                                scope.launch { container.preferencesRepository.setThemeMode(mode) }
                            },
                            onLcdPixelGridChange = { enabled ->
                                scope.launch { container.preferencesRepository.setLcdPixelGrid(enabled) }
                            },
                            onLcdIntegerScalingChange = { enabled ->
                                scope.launch { container.preferencesRepository.setLcdIntegerScaling(enabled) }
                            },
                            onKeypadHapticsChange = { enabled ->
                                scope.launch { container.preferencesRepository.setKeypadHaptics(enabled) }
                            },
                        )
                    }
                }
            }
        }
    }
}
