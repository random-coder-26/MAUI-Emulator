package com.randomware.mauiemulator.domain.firmware

import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.SocType

enum class FirmwareFormat(val label: String) {
    RAW_NOR_DUMP("Raw SPI NOR Flash Dump (.bin)"),
    SCATTER_FOLDER("FlashTool Scatter / .cfg Package"),
    SINGLE_MAUI_ROM("Single MAUI ROM Binary"),
    UNKNOWN("Unrecognized Binary"),
}

data class GfhSectionInfo(
    val offsetInImage: Long,
    val identifier: String,
    val fileTypeCode: Int,
    val fileTypeName: String,
    val fileVersion: Long,
    val loadAddress: Long,
    val fileLength: Long,
    val maxSize: Long,
    val jumpOffset: Long,
)

data class ScatterPartition(
    val name: String,
    val fileName: String,
    val baseAddress: Long,
    val sizeBytes: Long? = null,
    val isPresent: Boolean = true,
)

data class FirmwareAnalysis(
    val format: FirmwareFormat,
    val sourceName: String,
    val totalSizeBytes: Long,
    val detectedSoc: SocType,
    val socConfidenceHigh: Boolean,
    val detectedPlatformId: String?,
    val detectedMauiVersion: String?,
    val hasBootloaderHeader: Boolean,
    val hasSerialFlashHeader: Boolean,
    val recommendedFlashMb: Int,
    val recommendedRamMb: Int,
    val recommendedLcdWidth: Int,
    val recommendedLcdHeight: Int,
    val recommendedInputProfile: InputProfile,
    val gfhSections: List<GfhSectionInfo>,
    val scatterPartitions: List<ScatterPartition> = emptyList(),
    val warnings: List<String> = emptyList(),
)
