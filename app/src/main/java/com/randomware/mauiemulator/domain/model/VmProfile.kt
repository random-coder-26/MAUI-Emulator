package com.randomware.mauiemulator.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class MmioOverrideRule(
    val id: String,
    val addressHex: String,
    val readValueHex: String,
    val label: String,
    val enabled: Boolean = true,
) {
    fun normalizedAddress(): Long? =
        addressHex.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)

    fun normalizedValue(): Long? =
        readValueHex.trim().removePrefix("0x").removePrefix("0X").toLongOrNull(16)
}

@Serializable
data class VmProfile(
    val id: String,
    val name: String,
    val soc: SocType,
    val ramMb: Int,
    val flashMb: Int,
    val lcdWidth: Int,
    val lcdHeight: Int,
    val inputProfile: InputProfile,
    val bootMode: BootMode = BootMode.DIRECT_BOOTLOADER,
    val flashImagePath: String,
    val cleanFlashBackupPath: String? = null,
    val bootRomPath: String? = null,
    val firmwareSourceLabel: String,
    val detectedMauiVersion: String? = null,
    val detectedPlatformId: String? = null,
    val gdbStubEnabled: Boolean = false,
    val gdbPort: Int = 1234,
    val haltOnBoot: Boolean = false,
    val mmioOverrides: List<MmioOverrideRule> = emptyList(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val lastBootedAtMillis: Long? = null,
)
