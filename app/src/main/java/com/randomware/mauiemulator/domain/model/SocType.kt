package com.randomware.mauiemulator.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class SocType(
    val displayName: String,
    val qemuMachine: String,
    val qemuCpu: String,
    val chipIdHex: String,
    val defaultRamMb: Int,
    val defaultFlashMb: Int,
    val iramKb: Int,
    val defaultLcdWidth: Int,
    val defaultLcdHeight: Int,
    val defaultInputProfile: InputProfile,
    val summary: String,
) {
    MT6261DA(
        displayName = "MediaTek MT6261DA",
        qemuMachine = "mt6261",
        qemuCpu = "arm926",
        chipIdHex = "0x6261",
        defaultRamMb = 4,
        defaultFlashMb = 4,
        iramKb = 52,
        defaultLcdWidth = 240,
        defaultLcdHeight = 240,
        defaultInputProfile = InputProfile.SMARTWATCH_TOUCH,
        summary = "ARM7EJ-S (ARMv5TEJ) · 4 MB integrated RAM + 4 MB SPI NOR (DZ09, Nokia S30+)",
    ),
    MT6261A(
        displayName = "MediaTek MT6261A",
        qemuMachine = "mt6261",
        qemuCpu = "arm926",
        chipIdHex = "0x6261",
        defaultRamMb = 4,
        defaultFlashMb = 8,
        iramKb = 52,
        defaultLcdWidth = 240,
        defaultLcdHeight = 320,
        defaultInputProfile = InputProfile.T9_FEATURE_PHONE,
        summary = "ARM7EJ-S (ARMv5TEJ) · 4 MB RAM + external SPI NOR flash (MAUI 11C)",
    ),
    MT6260A(
        displayName = "MediaTek MT6260A",
        qemuMachine = "mt6260",
        qemuCpu = "arm926",
        chipIdHex = "0x6260",
        defaultRamMb = 8,
        defaultFlashMb = 16,
        iramKb = 48,
        defaultLcdWidth = 240,
        defaultLcdHeight = 320,
        defaultInputProfile = InputProfile.T9_FEATURE_PHONE,
        summary = "Fernvale ARM7EJ-S · 364 MHz, 8 MB RAM, 8–16 MB SPI flash (MAUI 11B)",
    ),
    MT6250(
        displayName = "MediaTek MT6250",
        qemuMachine = "mt6250",
        qemuCpu = "arm926",
        chipIdHex = "0x6250",
        defaultRamMb = 4,
        defaultFlashMb = 8,
        iramKb = 44,
        defaultLcdWidth = 176,
        defaultLcdHeight = 220,
        defaultInputProfile = InputProfile.T9_FEATURE_PHONE,
        summary = "ARM7EJ-S · 260 MHz feature phone baseband (MAUI 11B)",
    ),
    MT6225(
        displayName = "MediaTek MT6225",
        qemuMachine = "mt6225",
        qemuCpu = "arm926",
        chipIdHex = "0x6225",
        defaultRamMb = 8,
        defaultFlashMb = 16,
        iramKb = 64,
        defaultLcdWidth = 240,
        defaultLcdHeight = 320,
        defaultInputProfile = InputProfile.T9_FEATURE_PHONE,
        summary = "Classic ARM7EJ-S GSM/GPRS chipset (MAUI 08A / 09A)",
    ),
}

@Serializable
enum class InputProfile(val label: String) {
    T9_FEATURE_PHONE("T9 Feature Phone"),
    SMARTWATCH_TOUCH("Smartwatch + Touch"),
    FULL_TOUCH_BAR("Touchscreen + Softkeys"),
}

@Serializable
enum class BootMode(val label: String, val description: String) {
    DIRECT_BOOTLOADER(
        label = "Direct Flash Bootloader",
        description = "Boots directly from flash offset 0x00000000 (standard for full NOR readbacks)",
    ),
    BOOTROM_CHAIN(
        label = "BootROM Chainload (BROM.bin)",
        description = "Executes attached MediaTek BootROM image before jumping to SPI flash",
    ),
}

data class LcdPreset(
    val width: Int,
    val height: Int,
    val label: String,
) {
    companion object {
        val ALL = listOf(
            LcdPreset(128, 160, "128×160 (QQVGA)"),
            LcdPreset(176, 220, "176×220 (QCIF+)"),
            LcdPreset(240, 240, "240×240 (Smartwatch)"),
            LcdPreset(240, 320, "240×320 (QVGA)"),
            LcdPreset(320, 480, "320×480 (HVGA)"),
        )
    }
}
