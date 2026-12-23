package com.randomware.mauiemulator.ui.emulator

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomware.mauiemulator.data.preferences.AppSettings
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.KeypadKey
import com.randomware.mauiemulator.domain.model.VmProfile
import com.randomware.mauiemulator.engine.MmioTrapEvent
import com.randomware.mauiemulator.engine.VmRunState
import com.randomware.mauiemulator.engine.VmSessionState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmulatorScreen(
    profile: VmProfile,
    sessionState: VmSessionState,
    settings: AppSettings,
    onNavigateBack: () -> Unit,
    onBootVm: () -> Unit,
    onTogglePause: () -> Unit,
    onResetVm: () -> Unit,
    onStopVm: () -> Unit,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
    onTouchEvent: (Int, Int, Boolean) -> Unit,
    onSendUartCommand: (String) -> Unit,
    onAddMmioStub: (addressHex: String, valueHex: String, label: String) -> Unit,
    onRemoveMmioRule: (ruleId: String) -> Unit,
    onUpdateGdbSettings: (enabled: Boolean, haltOnBoot: Boolean) -> Unit,
    onSaveSnapshot: (String) -> Unit,
    onLoadSnapshot: (String) -> Unit,
    onResetNvram: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var showDevSheet by remember { mutableStateOf(false) }
    var showAddStubDialog by remember { mutableStateOf(false) }
    var prefillStubAddress by remember { mutableStateOf("0xA0010000") }

    val isThisVmActive = sessionState.activeVmId == profile.id
    val effectiveState = if (isThisVmActive) sessionState.runState else VmRunState.STOPPED

    LaunchedEffect(profile.id) {
        if (!isThisVmActive || effectiveState == VmRunState.STOPPED) {
            onBootVm()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = profile.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = buildString {
                                append(profile.soc.displayName.removePrefix("MediaTek "))
                                append(" · ")
                                append(effectiveState.label)
                                if (effectiveState == VmRunState.RUNNING && sessionState.fps > 0) {
                                    append(" · ${sessionState.fps} FPS")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (effectiveState == VmRunState.RUNNING || effectiveState == VmRunState.PAUSED) {
                        IconButton(onClick = onTogglePause) {
                            Icon(
                                imageVector = if (effectiveState == VmRunState.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = if (effectiveState == VmRunState.PAUSED) "Resume" else "Pause",
                            )
                        }
                        IconButton(onClick = onResetVm) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Hard Reset")
                        }
                        IconButton(onClick = onStopVm) {
                            Icon(
                                Icons.Filled.PowerSettingsNew,
                                contentDescription = "Power Off",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        FilledTonalIconButton(onClick = onBootVm) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Boot VM")
                        }
                    }
                    IconButton(onClick = { showDevSheet = true }) {
                        Icon(Icons.Outlined.Terminal, contentDescription = "Developer Workbench")
                    }
                },
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val isExpandedLayout = maxWidth >= 720.dp

            if (isExpandedLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    DeviceConsolePane(
                        profile = profile,
                        sessionState = sessionState,
                        effectiveState = effectiveState,
                        settings = settings,
                        onBootVm = onBootVm,
                        onKeyEvent = onKeyEvent,
                        onTouchEvent = onTouchEvent,
                        onHoldPower = {
                            scope.launch {
                                onKeyEvent(KeypadKey.END_POWER, true)
                                delay(2000L)
                                onKeyEvent(KeypadKey.END_POWER, false)
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    ElevatedCard(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        DeveloperWorkbenchContent(
                            profile = profile,
                            sessionState = sessionState,
                            onSendUartCommand = onSendUartCommand,
                            onOpenAddStub = { addr ->
                                prefillStubAddress = addr
                                showAddStubDialog = true
                            },
                            onRemoveMmioRule = onRemoveMmioRule,
                            onUpdateGdbSettings = onUpdateGdbSettings,
                            onSaveSnapshot = onSaveSnapshot,
                            onLoadSnapshot = onLoadSnapshot,
                            onResetNvram = onResetNvram,
                        )
                    }
                }
            } else {
                DeviceConsolePane(
                    profile = profile,
                    sessionState = sessionState,
                    effectiveState = effectiveState,
                    settings = settings,
                    onBootVm = onBootVm,
                    onKeyEvent = onKeyEvent,
                    onTouchEvent = onTouchEvent,
                    onHoldPower = {
                        scope.launch {
                            onKeyEvent(KeypadKey.END_POWER, true)
                            delay(2000L)
                            onKeyEvent(KeypadKey.END_POWER, false)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }

    if (showDevSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDevSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(520.dp),
            ) {
                DeveloperWorkbenchContent(
                    profile = profile,
                    sessionState = sessionState,
                    onSendUartCommand = onSendUartCommand,
                    onOpenAddStub = { addr ->
                        prefillStubAddress = addr
                        showAddStubDialog = true
                    },
                    onRemoveMmioRule = onRemoveMmioRule,
                    onUpdateGdbSettings = onUpdateGdbSettings,
                    onSaveSnapshot = onSaveSnapshot,
                    onLoadSnapshot = onLoadSnapshot,
                    onResetNvram = onResetNvram,
                )
            }
        }
    }

    if (showAddStubDialog) {
        AddMmioStubDialog(
            initialAddress = prefillStubAddress,
            onDismiss = { showAddStubDialog = false },
            onConfirm = { addr, value, label ->
                onAddMmioStub(addr, value, label)
                showAddStubDialog = false
            },
        )
    }
}

@Composable
private fun DeviceConsolePane(
    profile: VmProfile,
    sessionState: VmSessionState,
    effectiveState: VmRunState,
    settings: AppSettings,
    onBootVm: () -> Unit,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
    onTouchEvent: (Int, Int, Boolean) -> Unit,
    onHoldPower: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LcdViewport(
            framebuffer = if (sessionState.activeVmId == profile.id) sessionState.framebuffer else null,
            lcdWidth = profile.lcdWidth,
            lcdHeight = profile.lcdHeight,
            runState = effectiveState,
            statusMessage = if (sessionState.activeVmId == profile.id) sessionState.statusMessage else "Powered off",
            showPixelGrid = settings.lcdPixelGrid,
            onBootVm = onBootVm,
            onTouchEvent = onTouchEvent,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = onHoldPower,
                label = { Text("Hold Power (2s)") },
                leadingIcon = {
                    Icon(
                        Icons.Filled.PowerSettingsNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
            Text(
                text = "${profile.lcdWidth}×${profile.lcdHeight} RGB565 · ${profile.inputProfile.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when (profile.inputProfile) {
            InputProfile.SMARTWATCH_TOUCH -> SmartwatchControlStrip(
                hapticsEnabled = settings.keypadHaptics,
                onKeyEvent = onKeyEvent,
            )
            InputProfile.FULL_TOUCH_BAR -> SoftkeyBarOnly(
                hapticsEnabled = settings.keypadHaptics,
                onKeyEvent = onKeyEvent,
            )
            InputProfile.T9_FEATURE_PHONE -> FeaturePhoneKeypad(
                hapticsEnabled = settings.keypadHaptics,
                onKeyEvent = onKeyEvent,
            )
        }
    }
}

@Composable
private fun LcdViewport(
    framebuffer: Bitmap?,
    lcdWidth: Int,
    lcdHeight: Int,
    runState: VmRunState,
    statusMessage: String,
    showPixelGrid: Boolean,
    onBootVm: () -> Unit,
    onTouchEvent: (Int, Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val aspect = (lcdWidth.toFloat() / lcdHeight.coerceAtLeast(1).toFloat()).coerceIn(0.45f, 1.8f)

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF14181E),
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxHeight()
                .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                .border(
                    width = 2.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(24.dp),
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0A0D10))
                    .pointerInput(lcdWidth, lcdHeight) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val downX = ((down.position.x / size.width.coerceAtLeast(1)) * lcdWidth).toInt()
                            val downY = ((down.position.y / size.height.coerceAtLeast(1)) * lcdHeight).toInt()
                            onTouchEvent(downX, downY, true)
                            val up = waitForUpOrCancellation()
                            val upPos = up?.position ?: down.position
                            val upX = ((upPos.x / size.width.coerceAtLeast(1)) * lcdWidth).toInt()
                            val upY = ((upPos.y / size.height.coerceAtLeast(1)) * lcdHeight).toInt()
                            onTouchEvent(upX, upY, false)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (framebuffer != null) {
                    val imageBitmap = remember(framebuffer) { framebuffer.asImageBitmap() }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawImage(
                            image = imageBitmap,
                            dstOffset = IntOffset.Zero,
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            filterQuality = FilterQuality.None,
                        )
                        if (showPixelGrid) {
                            val gridColor = Color.Black.copy(alpha = 0.14f)
                            val stepY = (size.height / lcdHeight.coerceAtLeast(1)).coerceAtLeast(3f)
                            var y = 0f
                            while (y < size.height) {
                                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 0.7f)
                                y += stepY
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "MAUI LCM",
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFD0D7DE),
                            textAlign = TextAlign.Center,
                        )
                        if (runState == VmRunState.STOPPED || runState == VmRunState.ERROR) {
                            FilledTonalButton(onClick = onBootVm) {
                                Text("Power On")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturePhoneKeypad(
    hapticsEnabled: Boolean,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Navigation Cluster: LSK/Call | 5-Way D-Pad | RSK/End
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HardwareKeyButton(
                        key = KeypadKey.SOFT_LEFT,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp),
                    )
                    HardwareKeyButton(
                        key = KeypadKey.CALL,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        containerColor = Color(0xFF1F6E43),
                        contentColor = Color.White,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp),
                    )
                }

                // 5-way D-Pad
                Column(
                    modifier = Modifier.weight(1.3f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HardwareKeyButton(
                        key = KeypadKey.DPAD_UP,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        modifier = Modifier
                            .width(58.dp)
                            .height(30.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HardwareKeyButton(
                            key = KeypadKey.DPAD_LEFT,
                            hapticsEnabled = hapticsEnabled,
                            onKeyEvent = onKeyEvent,
                            modifier = Modifier
                                .width(38.dp)
                                .height(36.dp),
                        )
                        HardwareKeyButton(
                            key = KeypadKey.DPAD_CENTER,
                            hapticsEnabled = hapticsEnabled,
                            onKeyEvent = onKeyEvent,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = CircleShape,
                            modifier = Modifier.size(40.dp),
                        )
                        HardwareKeyButton(
                            key = KeypadKey.DPAD_RIGHT,
                            hapticsEnabled = hapticsEnabled,
                            onKeyEvent = onKeyEvent,
                            modifier = Modifier
                                .width(38.dp)
                                .height(36.dp),
                        )
                    }
                    HardwareKeyButton(
                        key = KeypadKey.DPAD_DOWN,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        modifier = Modifier
                            .width(58.dp)
                            .height(30.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HardwareKeyButton(
                        key = KeypadKey.SOFT_RIGHT,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp),
                    )
                    HardwareKeyButton(
                        key = KeypadKey.END_POWER,
                        hapticsEnabled = hapticsEnabled,
                        onKeyEvent = onKeyEvent,
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp),
                    )
                }
            }

            // T9 Numeric Matrix
            val rows = listOf(
                listOf(KeypadKey.NUM_1, KeypadKey.NUM_2, KeypadKey.NUM_3),
                listOf(KeypadKey.NUM_4, KeypadKey.NUM_5, KeypadKey.NUM_6),
                listOf(KeypadKey.NUM_7, KeypadKey.NUM_8, KeypadKey.NUM_9),
                listOf(KeypadKey.STAR, KeypadKey.NUM_0, KeypadKey.POUND),
            )
            rows.forEach { rowKeys ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    rowKeys.forEach { key ->
                        HardwareKeyButton(
                            key = key,
                            hapticsEnabled = hapticsEnabled,
                            onKeyEvent = onKeyEvent,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartwatchControlStrip(
    hapticsEnabled: Boolean,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HardwareKeyButton(
                key = KeypadKey.HOME,
                hapticsEnabled = hapticsEnabled,
                onKeyEvent = onKeyEvent,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            )
            HardwareKeyButton(
                key = KeypadKey.SOFT_RIGHT,
                hapticsEnabled = hapticsEnabled,
                onKeyEvent = onKeyEvent,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            )
            HardwareKeyButton(
                key = KeypadKey.END_POWER,
                hapticsEnabled = hapticsEnabled,
                onKeyEvent = onKeyEvent,
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            )
        }
    }
}

@Composable
private fun SoftkeyBarOnly(
    hapticsEnabled: Boolean,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(KeypadKey.SOFT_LEFT, KeypadKey.CALL, KeypadKey.HOME, KeypadKey.END_POWER).forEach { key ->
                HardwareKeyButton(
                    key = key,
                    hapticsEnabled = hapticsEnabled,
                    onKeyEvent = onKeyEvent,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                )
            }
        }
    }
}

@Composable
private fun HardwareKeyButton(
    key: KeypadKey,
    hapticsEnabled: Boolean,
    onKeyEvent: (KeypadKey, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(14.dp),
) {
    val haptics = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }

    Surface(
        shape = shape,
        color = if (pressed) MaterialTheme.colorScheme.primary else containerColor,
        contentColor = if (pressed) MaterialTheme.colorScheme.onPrimary else contentColor,
        tonalElevation = if (pressed) 6.dp else 1.dp,
        modifier = modifier.pointerInput(key, hapticsEnabled) {
            awaitEachGesture {
                awaitFirstDown()
                pressed = true
                if (hapticsEnabled) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onKeyEvent(key, true)
                waitForUpOrCancellation()
                pressed = false
                onKeyEvent(key, false)
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = key.label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            )
            if (key.subLabel.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = key.subLabel,
                    fontSize = 9.sp,
                    color = if (pressed) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                    else contentColor.copy(alpha = 0.65f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeveloperWorkbenchContent(
    profile: VmProfile,
    sessionState: VmSessionState,
    onSendUartCommand: (String) -> Unit,
    onOpenAddStub: (String) -> Unit,
    onRemoveMmioRule: (String) -> Unit,
    onUpdateGdbSettings: (Boolean, Boolean) -> Unit,
    onSaveSnapshot: (String) -> Unit,
    onLoadSnapshot: (String) -> Unit,
    onResetNvram: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("UART1 / AT", "MMIO Stubs", "Snapshots & GDB")

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = selectedTab) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }

        when (selectedTab) {
            0 -> UartConsoleTab(
                lines = sessionState.uartLines + sessionState.qemuLogs.takeLast(20),
                onSendCommand = onSendUartCommand,
            )
            1 -> MmioInspectorTab(
                profile = profile,
                traps = sessionState.mmioTraps,
                lastCommandLine = sessionState.lastCommandLine,
                onOpenAddStub = onOpenAddStub,
                onRemoveRule = onRemoveMmioRule,
            )
            2 -> SnapshotsAndGdbTab(
                profile = profile,
                onUpdateGdbSettings = onUpdateGdbSettings,
                onSaveSnapshot = onSaveSnapshot,
                onLoadSnapshot = onLoadSnapshot,
                onResetNvram = onResetNvram,
            )
        }
    }
}

@Composable
private fun UartConsoleTab(
    lines: List<String>,
    onSendCommand: (String) -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = Color(0xFF101317),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(lines) { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        ),
                        color = Color(0xFFB5E8B0),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = { Text("AT command or UART1 input…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            FilledTonalIconButton(
                onClick = {
                    if (inputText.isNotBlank()) {
                        onSendCommand(inputText)
                        inputText = ""
                    }
                },
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send UART")
            }
        }
    }
}

@Composable
private fun MmioInspectorTab(
    profile: VmProfile,
    traps: List<MmioTrapEvent>,
    lastCommandLine: String,
    onOpenAddStub: (String) -> Unit,
    onRemoveRule: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Custom MMIO Stubs (${profile.mmioOverrides.size})", style = MaterialTheme.typography.titleSmall)
                FilledTonalButton(onClick = { onOpenAddStub("0xA0010000") }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Rule")
                }
            }
        }

        if (profile.mmioOverrides.isEmpty()) {
            item {
                Text(
                    text = "If a real handset firmware loops polling an undocumented vendor GPIO/PMIC register, add an override here to return a ready mask.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(profile.mmioOverrides, key = { it.id }) { rule ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rule.label, style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = "${rule.addressHex} -> ${rule.readValueHex}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                        IconButton(onClick = { onRemoveRule(rule.id) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete Rule")
                        }
                    }
                }
            }
        }

        item {
            HorizontalDivider()
            Text("Unmapped MMIO Traps (${traps.size})", style = MaterialTheme.typography.titleSmall)
        }

        if (traps.isEmpty()) {
            item {
                Text(
                    text = "No unmapped MMIO register traps recorded in this session yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(traps) { trap ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${trap.accessType} @ ${trap.addressHex} (×${trap.hitCount})",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            )
                            Text(
                                text = "Last value: ${trap.lastValueHex}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { onOpenAddStub(trap.addressHex) }) {
                            Text("Stub")
                        }
                    }
                }
            }
        }

        if (lastCommandLine.isNotBlank()) {
            item {
                HorizontalDivider()
                Text("QEMU Invocation", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = lastCommandLine,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SnapshotsAndGdbTab(
    profile: VmProfile,
    onUpdateGdbSettings: (Boolean, Boolean) -> Unit,
    onSaveSnapshot: (String) -> Unit,
    onLoadSnapshot: (String) -> Unit,
    onResetNvram: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Quick State Snapshots (QMP)", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            listOf("slot1", "slot2", "slot3").forEach { slot ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = slot.uppercase(),
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.width(64.dp),
                    )
                    FilledTonalButton(
                        onClick = { onSaveSnapshot(slot) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                    OutlinedButton(
                        onClick = { onLoadSnapshot(slot) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Load")
                    }
                }
            }
        }

        item {
            HorizontalDivider()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("GDB Stub (Ghidra / IDA Pro)", style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Enable TCP GDB Server (port ${profile.gdbPort})", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Attach with `arm-none-eabi-gdb -ex 'target remote :${profile.gdbPort}'`",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = profile.gdbStubEnabled,
                    onCheckedChange = { onUpdateGdbSettings(it, profile.haltOnBoot) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Halt CPU at Reset Vector (-S)", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "Wait for debugger `continue` before executing first Bootloader instruction",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = profile.haltOnBoot,
                    onCheckedChange = { onUpdateGdbSettings(profile.gdbStubEnabled, it) },
                )
            }
        }

        item {
            HorizontalDivider()
            OutlinedButton(
                onClick = onResetNvram,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Restore Clean NOR Flash (Wipe NVRAM Changes)")
            }
        }
    }
}

@Composable
private fun AddMmioStubDialog(
    initialAddress: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String) -> Unit,
) {
    var address by remember { mutableStateOf(initialAddress) }
    var value by remember { mutableStateOf("0x00000001") }
    var label by remember { mutableStateOf("Ready Bit Stub") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add MMIO Read Override") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Register Address (Hex)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Return Value (32-bit Hex)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label / Note") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(address, value, label) }) {
                Text("Save Stub")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
