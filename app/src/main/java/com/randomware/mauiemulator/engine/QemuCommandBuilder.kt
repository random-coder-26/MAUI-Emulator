package com.randomware.mauiemulator.engine

import com.randomware.mauiemulator.domain.model.BootMode
import com.randomware.mauiemulator.domain.model.MmioOverrideRule
import com.randomware.mauiemulator.domain.model.VmProfile
import java.io.File

data class VmRuntimePaths(
    val runDir: File,
    val qmpSocket: File,
    val vncSocket: File,
    val uartSocket: File,
    val mmioRulesFile: File,
    val processLogFile: File,
) {
    companion object {
        fun forVm(filesDir: File, vmId: String): VmRuntimePaths {
            val dir = File(filesDir, "run/$vmId").apply { mkdirs() }
            return VmRuntimePaths(
                runDir = dir,
                qmpSocket = File(dir, "qmp.sock"),
                vncSocket = File(dir, "vnc.sock"),
                uartSocket = File(dir, "uart1.sock"),
                mmioRulesFile = File(dir, "mmio_overrides.cfg"),
                processLogFile = File(dir, "qemu_process.log"),
            )
        }
    }
}

object QemuCommandBuilder {

    /**
     * Writes active MMIO override rules into a simple line-oriented format read by the
     * custom `mt626x` QEMU machine at startup:
     *   0xA0010000=0x00000001 # PLL_LOCK
     */
    fun writeMmioOverridesFile(rules: List<MmioOverrideRule>, targetFile: File): Boolean {
        val active = rules.filter { it.enabled && it.normalizedAddress() != null && it.normalizedValue() != null }
        if (active.isEmpty()) {
            if (targetFile.exists()) targetFile.delete()
            return false
        }
        val content = buildString {
            appendLine("# MediaTek MAUI QEMU MMIO Override Table")
            for (rule in active) {
                val addr = rule.normalizedAddress() ?: continue
                val value = rule.normalizedValue() ?: continue
                appendLine("0x${addr.toString(16).uppercase()}=0x${value.toString(16).uppercase()} # ${rule.label}")
            }
        }
        targetFile.writeText(content)
        return true
    }

    fun buildCommand(
        qemuBinaryPath: String,
        profile: VmProfile,
        paths: VmRuntimePaths,
    ): List<String> {
        val hasOverrides = writeMmioOverridesFile(profile.mmioOverrides, paths.mmioRulesFile)

        val machineOpts = buildString {
            append(profile.soc.qemuMachine)
            append(",lcd-width=${profile.lcdWidth}")
            append(",lcd-height=${profile.lcdHeight}")
            if (hasOverrides) {
                append(",mmio-rules=${paths.mmioRulesFile.absolutePath}")
            }
        }

        val cmd = mutableListOf(
            qemuBinaryPath,
            "-machine", machineOpts,
            "-cpu", profile.soc.qemuCpu,
            "-m", "${profile.ramMb}M",
            "-drive", "if=pflash,format=raw,file=${profile.flashImagePath}",
            "-qmp", "unix:${paths.qmpSocket.absolutePath},server=on,wait=off",
            "-vnc", "unix:${paths.vncSocket.absolutePath}",
            "-serial", "unix:${paths.uartSocket.absolutePath},server=on,wait=off",
            "-monitor", "none",
            "-no-reboot",
        )

        if (profile.bootMode == BootMode.BOOTROM_CHAIN && !profile.bootRomPath.isNullOrBlank()) {
            cmd += listOf("-bios", profile.bootRomPath)
        }

        if (profile.gdbStubEnabled) {
            cmd += listOf("-gdb", "tcp::${profile.gdbPort}")
        }

        if (profile.haltOnBoot) {
            cmd += "-S"
        }

        return cmd
    }
}
