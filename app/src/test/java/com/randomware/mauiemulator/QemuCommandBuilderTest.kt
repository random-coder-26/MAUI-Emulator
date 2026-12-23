package com.randomware.mauiemulator

import com.randomware.mauiemulator.domain.model.BootMode
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.MmioOverrideRule
import com.randomware.mauiemulator.domain.model.SocType
import com.randomware.mauiemulator.domain.model.VmProfile
import com.randomware.mauiemulator.engine.QemuCommandBuilder
import com.randomware.mauiemulator.engine.VmRuntimePaths
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QemuCommandBuilderTest {

    @Test
    fun buildsExpectedQemuArgsWithBootRomGdbAndMmioRules() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "maui_cmd_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val paths = VmRuntimePaths.forVm(tempDir, "vm-1")
            val profile = VmProfile(
                id = "vm-1",
                name = "Nokia 216",
                soc = SocType.MT6261A,
                ramMb = 4,
                flashMb = 8,
                lcdWidth = 240,
                lcdHeight = 320,
                inputProfile = InputProfile.T9_FEATURE_PHONE,
                bootMode = BootMode.BOOTROM_CHAIN,
                flashImagePath = "/data/vms/vm-1/flash_work.bin",
                bootRomPath = "/data/vms/vm-1/brom.bin",
                firmwareSourceLabel = "nokia216.bin",
                gdbStubEnabled = true,
                gdbPort = 1234,
                haltOnBoot = true,
                mmioOverrides = listOf(
                    MmioOverrideRule("r1", "0xA0010000", "0x00000001", "PLL Ready"),
                ),
            )

            val cmd = QemuCommandBuilder.buildCommand(
                qemuBinaryPath = "/app/lib/arm64/libqemu-system-arm.so",
                profile = profile,
                paths = paths,
            )

            assertTrue(cmd.contains("mt6261,lcd-width=240,lcd-height=320,mmio-rules=${paths.mmioRulesFile.absolutePath}"))
            assertTrue(cmd.contains("-bios"))
            assertTrue(cmd.contains("/data/vms/vm-1/brom.bin"))
            assertTrue(cmd.contains("-gdb"))
            assertTrue(cmd.contains("tcp::1234"))
            assertTrue(cmd.contains("-S"))
            assertTrue(paths.mmioRulesFile.exists())
            assertTrue(paths.mmioRulesFile.readText().contains("0xA0010000=0x1"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
