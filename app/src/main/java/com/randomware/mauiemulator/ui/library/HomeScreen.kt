package com.randomware.mauiemulator.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeveloperBoard
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.VmProfile
import com.randomware.mauiemulator.engine.QemuEngineLocator
import com.randomware.mauiemulator.engine.QemuEngineStatus
import com.randomware.mauiemulator.engine.VmRunState
import com.randomware.mauiemulator.engine.VmSessionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    profiles: List<VmProfile>,
    sessionState: VmSessionState,
    onCreateVmClick: () -> Unit,
    onOpenVmClick: (String) -> Unit,
    onResetNvramClick: (String) -> Unit,
    onDeleteVmClick: (String) -> Unit,
    onOpenEngineSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engineStatus = remember(context) { QemuEngineLocator.inspect(context) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var vmPendingDelete by remember { mutableStateOf<VmProfile?>(null) }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("MAUI Virtual Machines") },
                scrollBehavior = scrollBehavior,
                actions = {
                    IconButton(onClick = onOpenEngineSettingsClick) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Engine Settings")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onCreateVmClick,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Import Firmware") },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                EngineStatusBanner(
                    engineStatus = engineStatus,
                    onClick = onOpenEngineSettingsClick,
                )
            }

            if (profiles.isEmpty()) {
                item {
                    EmptyLibraryCard(onImportClick = onCreateVmClick)
                }
            } else {
                items(profiles, key = { it.id }) { profile ->
                    val isActive = sessionState.activeVmId == profile.id &&
                        sessionState.runState in setOf(VmRunState.STARTING, VmRunState.RUNNING, VmRunState.PAUSED)
                    VmProfileCard(
                        profile = profile,
                        isRunning = isActive,
                        runState = if (isActive) sessionState.runState else VmRunState.STOPPED,
                        onLaunchClick = { onOpenVmClick(profile.id) },
                        onResetNvramClick = { onResetNvramClick(profile.id) },
                        onDeleteClick = { vmPendingDelete = profile },
                    )
                }
            }
        }
    }

    vmPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { vmPendingDelete = null },
            title = { Text("Delete Virtual Machine?") },
            text = {
                Text("This permanently deletes '${target.name}' along with its NOR flash image, NVRAM state, and saved MMIO rules.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteVmClick(target.id)
                        vmPendingDelete = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { vmPendingDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun EngineStatusBanner(
    engineStatus: QemuEngineStatus,
    onClick: () -> Unit,
) {
    val isReady = engineStatus is QemuEngineStatus.Ready
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (isReady) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.tertiaryContainer
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.DeveloperBoard,
                contentDescription = null,
                tint = if (isReady) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (engineStatus) {
                        is QemuEngineStatus.Ready -> "QEMU ARMv5 Engine Ready (${engineStatus.abi})"
                        is QemuEngineStatus.MissingBinary -> "QEMU Binary Build Required (${engineStatus.primaryAbi})"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = when (engineStatus) {
                        is QemuEngineStatus.Ready -> "MediaTek mt6261 / mt6260 / mt6250 machines available"
                        is QemuEngineStatus.MissingBinary -> "Tap for WSL2/NDK build instructions · Firmware import & GFH analysis work now"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(onImportClick: () -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.PhoneAndroid,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "No MediaTek MAUI VMs Yet",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "Import a real SPI NOR flash readback (.bin) or FlashTool scatter (.cfg) folder from an MT6261, MT6260, MT6250, or MT6225 handset to auto-inspect GFH headers and create a virtual machine.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(onClick = onImportClick) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import Real MediaTek Firmware")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VmProfileCard(
    profile: VmProfile,
    isRunning: Boolean,
    runState: VmRunState,
    onLaunchClick: () -> Unit,
    onResetNvramClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    ElevatedCard(
        onClick = onLaunchClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (isRunning) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (profile.inputProfile == InputProfile.SMARTWATCH_TOUCH) {
                                Icons.Outlined.Watch
                            } else {
                                Icons.Outlined.PhoneAndroid
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = profile.detectedMauiVersion ?: profile.firmwareSourceLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "VM Actions")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Factory Reset NVRAM") },
                            leadingIcon = { Icon(Icons.Outlined.RestartAlt, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onResetNvramClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete VM") },
                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDeleteClick()
                            },
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SuggestionChip(
                    onClick = {},
                    label = { Text(profile.soc.displayName.removePrefix("MediaTek ")) },
                    icon = {
                        Icon(
                            Icons.Outlined.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                SuggestionChip(
                    onClick = {},
                    label = { Text("${profile.ramMb}MB RAM · ${profile.flashMb}MB NOR") },
                    icon = {
                        Icon(
                            Icons.Outlined.SdStorage,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                SuggestionChip(
                    onClick = {},
                    label = { Text("${profile.lcdWidth}×${profile.lcdHeight}") },
                )
                if (profile.mmioOverrides.isNotEmpty()) {
                    AssistChip(
                        onClick = onLaunchClick,
                        label = { Text("${profile.mmioOverrides.size} MMIO stubs") },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isRunning) runState.label else "Chip ID ${profile.soc.chipIdHex} · ${profile.inputProfile.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(onClick = onLaunchClick) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isRunning) "Open Console" else "Boot VM")
                }
            }
        }
    }
}
