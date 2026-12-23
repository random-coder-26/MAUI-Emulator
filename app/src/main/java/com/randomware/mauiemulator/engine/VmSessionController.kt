package com.randomware.mauiemulator.engine

import android.content.Context
import android.graphics.Bitmap
import com.randomware.mauiemulator.data.repository.VmRepository
import com.randomware.mauiemulator.domain.model.KeypadKey
import com.randomware.mauiemulator.domain.model.MmioOverrideRule
import com.randomware.mauiemulator.domain.model.VmProfile
import com.randomware.mauiemulator.engine.display.RfbClient
import com.randomware.mauiemulator.engine.qmp.QmpClient
import com.randomware.mauiemulator.engine.serial.UartClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class VmRunState(val label: String) {
    STOPPED("Powered Off"),
    STARTING("Booting QEMU…"),
    RUNNING("Running"),
    PAUSED("Paused"),
    ENGINE_MISSING("QEMU Engine Missing"),
    ERROR("Boot Error"),
}

data class MmioTrapEvent(
    val addressHex: String,
    val accessType: String,
    val hitCount: Int,
    val lastValueHex: String,
)

data class VmSessionState(
    val activeVmId: String? = null,
    val runState: VmRunState = VmRunState.STOPPED,
    val statusMessage: String = "Ready to boot",
    val framebuffer: Bitmap? = null,
    val fps: Int = 0,
    val uartLines: List<String> = emptyList(),
    val qemuLogs: List<String> = emptyList(),
    val mmioTraps: List<MmioTrapEvent> = emptyList(),
    val lastCommandLine: String = "",
    val qmpConnected: Boolean = false,
)

/**
 * Coordinates the isolated [QemuVmService] with the UI-process QMP, RFB Display, and UART
 * local Unix-socket clients, plus live parsing of QEMU's unmapped MMIO trap diagnostics.
 */
class VmSessionController(
    private val context: Context,
    private val vmRepository: VmRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val qmpClient = QmpClient()
    private val rfbClient = RfbClient()
    private val uartClient = UartClient()

    private val _state = MutableStateFlow(VmSessionState())
    val state: StateFlow<VmSessionState> = _state.asStateFlow()

    private var attachJob: Job? = null
    private var logTailJob: Job? = null

    private val mmioTrapRegex = Regex("""\[MTK-MMIO]\s+UNMAPPED\s+(READ|WRITE)\s+@\s*(0x[0-9A-Fa-f]+)(?:\s+val=(0x[0-9A-Fa-f]+))?""")

    init {
        scope.launch {
            rfbClient.framebuffer.collect { bmp ->
                _state.update { it.copy(framebuffer = bmp) }
            }
        }
        scope.launch {
            rfbClient.fps.collect { fps ->
                _state.update { it.copy(fps = fps) }
            }
        }
        scope.launch {
            uartClient.lines.collect { lines ->
                _state.update { it.copy(uartLines = lines) }
            }
        }
    }

    fun bootVm(profile: VmProfile) {
        stopActiveVm()

        val paths = VmRuntimePaths.forVm(context.filesDir, profile.id)
        val engineStatus = QemuEngineLocator.inspect(context)
        val previewCmd = QemuCommandBuilder.buildCommand(
            qemuBinaryPath = when (engineStatus) {
                is QemuEngineStatus.Ready -> engineStatus.binaryPath
                is QemuEngineStatus.MissingBinary -> engineStatus.expectedPath
            },
            profile = profile,
            paths = paths,
        ).joinToString(" ")

        if (engineStatus !is QemuEngineStatus.Ready) {
            val missing = engineStatus as QemuEngineStatus.MissingBinary
            uartClient.clear()
            uartClient.appendLocalLog("[MAUI-VM] Firmware loaded: ${profile.firmwareSourceLabel}")
            uartClient.appendLocalLog("[MAUI-VM] Target SoC: ${profile.soc.displayName} (${profile.soc.chipIdHex}) · ${profile.ramMb}MB RAM / ${profile.flashMb}MB NOR")
            uartClient.appendLocalLog("[MAUI-VM] Native QEMU binary not bundled yet for ABI ${missing.primaryAbi}.")
            uartClient.appendLocalLog("[MAUI-VM] Expected path: ${missing.expectedPath}")
            uartClient.appendLocalLog("[MAUI-VM] Build libqemu-system-arm.so via native-qemu/scripts/build-qemu-android.sh and rebuild APK.")
            _state.value = VmSessionState(
                activeVmId = profile.id,
                runState = VmRunState.ENGINE_MISSING,
                statusMessage = "Native libqemu-system-arm.so (${missing.primaryAbi}) not installed",
                lastCommandLine = previewCmd,
                uartLines = uartClient.lines.value,
            )
            return
        }

        uartClient.clear()
        uartClient.appendLocalLog("[MAUI-VM] Booting ${profile.name} on ${profile.soc.displayName}...")
        _state.value = VmSessionState(
            activeVmId = profile.id,
            runState = VmRunState.STARTING,
            statusMessage = "Launching QEMU (${profile.soc.qemuMachine})…",
            lastCommandLine = previewCmd,
            uartLines = uartClient.lines.value,
        )

        scope.launch { vmRepository.markBooted(profile.id) }
        QemuVmService.startVm(context, profile)

        startLogTail(paths.processLogFile)
        attachToSockets(profile, paths)
    }

    private fun attachToSockets(profile: VmProfile, paths: VmRuntimePaths) {
        attachJob?.cancel()
        attachJob = scope.launch(Dispatchers.IO) {
            var qmpOk = false
            // Poll up to 10 seconds for QEMU to bind its local Unix domain sockets
            repeat(40) {
                if (!isActive) return@launch
                if (!qmpOk && paths.qmpSocket.exists()) {
                    qmpOk = qmpClient.connect(paths.qmpSocket).isSuccess
                }
                if (qmpOk && paths.vncSocket.exists() && paths.uartSocket.exists()) {
                    rfbClient.start(scope, paths.vncSocket)
                    uartClient.start(scope, paths.uartSocket)
                    _state.update {
                        it.copy(
                            runState = if (profile.haltOnBoot) VmRunState.PAUSED else VmRunState.RUNNING,
                            statusMessage = if (profile.haltOnBoot) {
                                "Halted at reset vector — waiting for GDB on port ${profile.gdbPort}"
                            } else {
                                "Running ${profile.soc.displayName}"
                            },
                            qmpConnected = true,
                        )
                    }
                    return@launch
                }
                delay(250L)
            }

            if (qmpOk) {
                if (paths.vncSocket.exists()) rfbClient.start(scope, paths.vncSocket)
                if (paths.uartSocket.exists()) uartClient.start(scope, paths.uartSocket)
                _state.update {
                    it.copy(
                        runState = VmRunState.RUNNING,
                        statusMessage = "Running (partial socket attach)",
                        qmpConnected = true,
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        runState = VmRunState.ERROR,
                        statusMessage = "QEMU process exited or failed to open QMP socket. Check Developer Drawer logs.",
                    )
                }
            }
        }
    }

    private fun startLogTail(logFile: File) {
        logTailJob?.cancel()
        logTailJob = scope.launch(Dispatchers.IO) {
            var lastLength = 0L
            val trapCounts = linkedMapOf<String, MmioTrapEvent>()
            while (currentCoroutineContext().isActive) {
                if (logFile.exists() && logFile.length() != lastLength) {
                    val allLines = runCatching { logFile.readLines() }.getOrDefault(emptyList())
                    lastLength = logFile.length()
                    trapCounts.clear()
                    for (line in allLines) {
                        val m = mmioTrapRegex.find(line)
                        if (m != null) {
                            val type = m.groupValues[1]
                            val addr = m.groupValues[2].uppercase()
                            val valHex = m.groupValues.getOrNull(3).orEmpty().ifBlank { "0x0" }
                            val key = "$type:$addr"
                            val prev = trapCounts[key]
                            trapCounts[key] = MmioTrapEvent(
                                addressHex = addr,
                                accessType = type,
                                hitCount = (prev?.hitCount ?: 0) + 1,
                                lastValueHex = valHex,
                            )
                        }
                    }
                    _state.update {
                        it.copy(
                            qemuLogs = allLines.takeLast(250),
                            mmioTraps = trapCounts.values.sortedByDescending { e -> e.hitCount },
                        )
                    }
                }
                delay(500L)
            }
        }
    }

    fun togglePauseResume() {
        scope.launch {
            when (_state.value.runState) {
                VmRunState.RUNNING -> {
                    if (qmpClient.pauseVm().isSuccess) {
                        _state.update { it.copy(runState = VmRunState.PAUSED, statusMessage = "Execution paused") }
                    }
                }
                VmRunState.PAUSED -> {
                    if (qmpClient.resumeVm().isSuccess) {
                        _state.update { it.copy(runState = VmRunState.RUNNING, statusMessage = "Running") }
                    }
                }
                else -> Unit
            }
        }
    }

    fun resetVm() {
        scope.launch {
            qmpClient.resetVm()
            uartClient.appendLocalLog("[MAUI-VM] Sent hard system_reset via QMP")
        }
    }

    fun saveSnapshot(slotName: String) {
        scope.launch {
            val res = qmpClient.saveSnapshot(slotName)
            uartClient.appendLocalLog(
                if (res.isSuccess) "[SNAPSHOT] Saved VM state to slot '$slotName'"
                else "[SNAPSHOT] Failed to save '$slotName': ${res.exceptionOrNull()?.message}",
            )
        }
    }

    fun loadSnapshot(slotName: String) {
        scope.launch {
            val res = qmpClient.loadSnapshot(slotName)
            uartClient.appendLocalLog(
                if (res.isSuccess) "[SNAPSHOT] Restored VM state from slot '$slotName'"
                else "[SNAPSHOT] Failed to restore '$slotName': ${res.exceptionOrNull()?.message}",
            )
        }
    }

    fun sendKeypadEvent(key: KeypadKey, down: Boolean) {
        scope.launch {
            if (qmpClient.isConnected) {
                qmpClient.sendKeyEvent(key, down)
            }
            rfbClient.sendKeyEvent(key.x11KeySym, down)
        }
    }

    fun sendTouchEvent(x: Int, y: Int, pressed: Boolean) {
        scope.launch {
            rfbClient.sendPointerEvent(x, y, pressed)
        }
    }

    fun sendUartCommand(command: String) {
        if (command.isBlank()) return
        scope.launch {
            if (!uartClient.sendCommand(command)) {
                uartClient.appendLocalLog("[UART1] Not connected (command not sent: $command)")
            }
        }
    }

    fun addQuickMmioStub(vmId: String, addressHex: String, returnValueHex: String, label: String) {
        scope.launch {
            vmRepository.addOrUpdateMmioRule(
                vmId = vmId,
                rule = MmioOverrideRule(
                    id = UUID.randomUUID().toString(),
                    addressHex = addressHex,
                    readValueHex = returnValueHex,
                    label = label.ifBlank { "Custom Stub $addressHex" },
                ),
            )
            uartClient.appendLocalLog("[MMIO] Saved stub $addressHex -> $returnValueHex (reboot VM to apply)")
        }
    }

    fun stopActiveVm() {
        attachJob?.cancel()
        logTailJob?.cancel()
        scope.launch(Dispatchers.IO) {
            runCatching { qmpClient.quitVm() }
            qmpClient.close()
        }
        rfbClient.stop()
        uartClient.stop()
        QemuVmService.stopVm(context)
        _state.update {
            it.copy(
                runState = VmRunState.STOPPED,
                statusMessage = "Powered off",
                qmpConnected = false,
                fps = 0,
            )
        }
    }
}
