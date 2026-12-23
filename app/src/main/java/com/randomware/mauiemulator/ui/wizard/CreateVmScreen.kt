package com.randomware.mauiemulator.ui.wizard

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.randomware.mauiemulator.data.repository.VmRepository
import com.randomware.mauiemulator.domain.firmware.FirmwareAnalysis
import com.randomware.mauiemulator.domain.firmware.FirmwareFormat
import com.randomware.mauiemulator.domain.model.BootMode
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.LcdPreset
import com.randomware.mauiemulator.domain.model.SocType
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CreateVmScreen(
    vmRepository: VmRepository,
    onNavigateBack: () -> Unit,
    onVmCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    var selectedRawUri by remember { mutableStateOf<Uri?>(null) }
    var selectedScatterTreeUri by remember { mutableStateOf<Uri?>(null) }
    var selectedBootRomUri by remember { mutableStateOf<Uri?>(null) }

    var analysis by remember { mutableStateOf<FirmwareAnalysis?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Editable hardware configuration (auto-populated from GFH analysis)
    var vmName by remember { mutableStateOf("") }
    var selectedSoc by remember { mutableStateOf(SocType.MT6261DA) }
    var ramMb by remember { mutableIntStateOf(4) }
    var flashMb by remember { mutableIntStateOf(4) }
    var lcdWidth by remember { mutableIntStateOf(240) }
    var lcdHeight by remember { mutableIntStateOf(240) }
    var inputProfile by remember { mutableStateOf(InputProfile.SMARTWATCH_TOUCH) }
    var bootMode by remember { mutableStateOf(BootMode.DIRECT_BOOTLOADER) }

    fun applyAnalysis(result: FirmwareAnalysis) {
        analysis = result
        vmName = result.sourceName.substringBeforeLast('.')
        selectedSoc = result.detectedSoc
        ramMb = result.recommendedRamMb
        flashMb = result.recommendedFlashMb
        lcdWidth = result.recommendedLcdWidth
        lcdHeight = result.recommendedLcdHeight
        inputProfile = result.recommendedInputProfile
    }

    val rawPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selectedRawUri = uri
            selectedScatterTreeUri = null
            errorMessage = null
            isBusy = true
            scope.launch {
                runCatching { vmRepository.inspectRawFirmwareUri(uri) }
                    .onSuccess { applyAnalysis(it) }
                    .onFailure { errorMessage = it.message ?: "Failed to inspect firmware file" }
                isBusy = false
            }
        }
    }

    val scatterPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            selectedScatterTreeUri = treeUri
            selectedRawUri = null
            errorMessage = null
            isBusy = true
            scope.launch {
                runCatching { vmRepository.inspectScatterFolderUri(treeUri) }
                    .onSuccess { applyAnalysis(it) }
                    .onFailure { errorMessage = it.message ?: "Failed to inspect scatter folder" }
                isBusy = false
            }
        }
    }

    val bootRomPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            selectedBootRomUri = uri
            bootMode = BootMode.BOOTROM_CHAIN
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Import Real Firmware") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "1. Select MediaTek Firmware Source",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Choose a raw NOR flash readback (.bin from mtreader, mediatek_flash, or FlashTool v5) or a FlashTool scatter (.cfg / scat*.txt) package folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { rawPickerLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f),
                                enabled = !isBusy,
                            ) {
                                Icon(Icons.Outlined.Description, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Raw .bin Dump")
                            }
                            OutlinedButton(
                                onClick = { scatterPickerLauncher.launch(null) },
                                modifier = Modifier.weight(1f),
                                enabled = !isBusy,
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Scatter Folder")
                            }
                        }

                        if (isBusy) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            analysis?.let { info ->
                item {
                    FirmwareAnalysisCard(analysis = info)
                }

                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = "2. Virtual Machine Hardware",
                                style = MaterialTheme.typography.titleMedium,
                            )

                            OutlinedTextField(
                                value = vmName,
                                onValueChange = { vmName = it },
                                label = { Text("Virtual Machine Name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Text("Target MediaTek SoC", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SocType.entries.forEach { soc ->
                                    FilterChip(
                                        selected = selectedSoc == soc,
                                        onClick = {
                                            selectedSoc = soc
                                            ramMb = soc.defaultRamMb
                                        },
                                        label = { Text(soc.displayName.removePrefix("MediaTek ")) },
                                    )
                                }
                            }
                            Text(
                                text = selectedSoc.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            HorizontalDivider()

                            Text("RAM Size (PSRAM)", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(4, 8, 16, 32).forEach { mb ->
                                    FilterChip(
                                        selected = ramMb == mb,
                                        onClick = { ramMb = mb },
                                        label = { Text("$mb MB") },
                                    )
                                }
                            }

                            Text("SPI NOR Flash Geometry", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(4, 8, 16, 32).forEach { mb ->
                                    FilterChip(
                                        selected = flashMb == mb,
                                        onClick = { flashMb = mb },
                                        label = { Text("$mb MB") },
                                    )
                                }
                            }

                            Text("LCD Controller Resolution", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LcdPreset.ALL.forEach { preset ->
                                    FilterChip(
                                        selected = lcdWidth == preset.width && lcdHeight == preset.height,
                                        onClick = {
                                            lcdWidth = preset.width
                                            lcdHeight = preset.height
                                        },
                                        label = { Text(preset.label) },
                                    )
                                }
                            }

                            Text("Device Input Profile", style = MaterialTheme.typography.labelLarge)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                InputProfile.entries.forEach { prof ->
                                    FilterChip(
                                        selected = inputProfile == prof,
                                        onClick = { inputProfile = prof },
                                        label = { Text(prof.label) },
                                    )
                                }
                            }

                            HorizontalDivider()

                            Text("Optional MediaTek BootROM (BROM.bin)", style = MaterialTheme.typography.labelLarge)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (selectedBootRomUri != null) {
                                        "BootROM attached (chainload enabled)"
                                    } else {
                                        "Direct flash bootloader boot (offset 0x00000000)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = { bootRomPickerLauncher.launch(arrayOf("*/*")) },
                                    enabled = !isBusy,
                                ) {
                                    Text(if (selectedBootRomUri != null) "Change BROM" else "Attach BROM")
                                }
                            }
                        }
                    }
                }

                item {
                    Button(
                        onClick = {
                            isBusy = true
                            errorMessage = null
                            scope.launch {
                                val res = runCatching {
                                    val raw = selectedRawUri
                                    val tree = selectedScatterTreeUri
                                    when {
                                        raw != null -> vmRepository.createVmFromRawFirmware(
                                            uri = raw,
                                            bootRomUri = selectedBootRomUri,
                                            name = vmName,
                                            soc = selectedSoc,
                                            ramMb = ramMb,
                                            flashMb = flashMb,
                                            lcdWidth = lcdWidth,
                                            lcdHeight = lcdHeight,
                                            inputProfile = inputProfile,
                                            bootMode = bootMode,
                                            analysis = info,
                                        )
                                        tree != null -> vmRepository.createVmFromScatterFolder(
                                            treeUri = tree,
                                            bootRomUri = selectedBootRomUri,
                                            name = vmName,
                                            soc = selectedSoc,
                                            ramMb = ramMb,
                                            flashMb = flashMb,
                                            lcdWidth = lcdWidth,
                                            lcdHeight = lcdHeight,
                                            inputProfile = inputProfile,
                                            bootMode = bootMode,
                                            analysis = info,
                                        )
                                        else -> error("No firmware selected")
                                    }
                                }
                                isBusy = false
                                res.onSuccess { created -> onVmCreated(created.id) }
                                    .onFailure { errorMessage = it.message ?: "Failed to create VM" }
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Create & Prepare Virtual Machine")
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun FirmwareAnalysisCard(analysis: FirmwareAnalysis) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("MediaTek GFH Inspection", style = MaterialTheme.typography.titleMedium)
            }

            Text(
                text = "${analysis.format.label} · ${analysis.totalSizeBytes / 1024} KB",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = buildString {
                    append("Detected SoC: ${analysis.detectedSoc.displayName}")
                    analysis.detectedPlatformId?.let { append(" ($it)") }
                    analysis.detectedMauiVersion?.let { append("\nBuild: $it") }
                    append("\nSF_BOOT Header: ${if (analysis.hasSerialFlashHeader) "Present" else "Not found"}")
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )

            if (analysis.gfhSections.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "GFH 'MMM' Sections (${analysis.gfhSections.size})",
                    style = MaterialTheme.typography.labelLarge,
                )
                analysis.gfhSections.take(6).forEach { sec ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                text = sec.fileTypeName,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "Offset 0x${sec.offsetInImage.toString(16).uppercase()} · Load 0x${sec.loadAddress.toString(16).uppercase()} · Len ${sec.fileLength / 1024} KB",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (analysis.format == FirmwareFormat.SCATTER_FOLDER && analysis.scatterPartitions.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "Scatter Partitions (${analysis.scatterPartitions.size})",
                    style = MaterialTheme.typography.labelLarge,
                )
                analysis.scatterPartitions.forEach { part ->
                    Text(
                        text = "${if (part.isPresent) "✓" else "✗"} ${part.name} (${part.fileName}) @ 0x${part.baseAddress.toString(16).uppercase()}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }

            if (analysis.warnings.isNotEmpty()) {
                HorizontalDivider()
                analysis.warnings.forEach { warn ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = warn,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
