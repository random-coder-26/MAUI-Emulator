package com.randomware.mauiemulator.domain.firmware

import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.SocType
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parses real MediaTek MAUI firmware images by scanning for:
 * - GFH (General File Header) "MMM\x01" structures (GFH_FILE_INFO_v1 = 56 bytes)
 * - Serial Flash boot headers ("SF_BOOT", "BRLYT")
 * - Embedded MAUI platform & version strings (e.g., "MT6261", "MT6260", "MAUI.11C.W13.52")
 */
object GfhHeaderParser {

    private const val MAX_SCAN_BYTES = 16 * 1024 * 1024 // Cap at 16 MB for feature-phone NOR dumps
    private val GFH_MAGIC = byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 'M'.code.toByte(), 0x01)
    private val FILE_INFO_ID = "FILE_INFO".toByteArray(Charsets.US_ASCII)
    private val SF_BOOT_MAGIC = "SF_BOOT".toByteArray(Charsets.US_ASCII)
    private val BRLYT_MAGIC = "BRLYT".toByteArray(Charsets.US_ASCII)

    private val MAUI_VERSION_REGEX = Regex("""MAUI\.[0-9A-Z._-]{4,48}""")
    private val PLATFORM_REGEX = Regex("""MT62(61[A-Z0-9]*|60[A-Z0-9]*|50[A-Z0-9]*|52[A-Z0-9]*|35[A-Z0-9]*|25[A-Z0-9]*|23[A-Z0-9]*)""")

    fun analyzeStream(
        stream: InputStream,
        sourceName: String,
        knownSizeBytes: Long = -1L,
    ): FirmwareAnalysis {
        val bytes = readBounded(stream, MAX_SCAN_BYTES)
        val effectiveSize = if (knownSizeBytes > bytes.size) knownSizeBytes else bytes.size.toLong()
        return analyzeBytes(bytes, sourceName, effectiveSize)
    }

    fun analyzeBytes(
        data: ByteArray,
        sourceName: String,
        totalSizeBytes: Long = data.size.toLong(),
    ): FirmwareAnalysis {
        val sections = scanGfhSections(data)
        val hasSfBoot = indexOfSequence(data, SF_BOOT_MAGIC, 0, minOf(data.size, 4096)) >= 0
        val hasBrlyt = indexOfSequence(data, BRLYT_MAGIC, 0, minOf(data.size, 16384)) >= 0
        val hasBootloader = hasSfBoot || hasBrlyt || sections.any { it.fileTypeCode in 0x0001..0x0003 }

        val asciiChunks = extractInterestingAscii(data)
        val platformMatch = PLATFORM_REGEX.find(asciiChunks)?.value
            ?: PLATFORM_REGEX.find(sourceName.uppercase())?.value
        val mauiVersion = MAUI_VERSION_REGEX.find(asciiChunks)?.value

        val (detectedSoc, highConfidence) = resolveSoc(platformMatch, totalSizeBytes, sourceName)
        val recommendedFlashMb = inferFlashSizeMb(totalSizeBytes, detectedSoc)
        val (lcdW, lcdH, inputProfile) = inferDisplayAndInput(asciiChunks, sourceName, detectedSoc)

        val warnings = mutableListOf<String>()
        if (sections.isEmpty() && !hasSfBoot) {
            warnings += "No MediaTek GFH ('MMM') or SF_BOOT headers found. Ensure this is a decrypted/uncompressed MediaTek MAUI dump."
        }
        if (totalSizeBytes < 512 * 1024) {
            warnings += "Image is smaller than 512 KB — it may be a single bootloader or partition rather than a full flash dump."
        }
        if (!highConfidence) {
            warnings += "Exact SoC identifier was not found in binary strings; defaulted to ${detectedSoc.displayName}. You can override it below."
        }

        val format = when {
            hasBootloader && totalSizeBytes >= 1024 * 1024 -> FirmwareFormat.RAW_NOR_DUMP
            sections.isNotEmpty() -> FirmwareFormat.SINGLE_MAUI_ROM
            totalSizeBytes >= 2 * 1024 * 1024 -> FirmwareFormat.RAW_NOR_DUMP
            else -> FirmwareFormat.UNKNOWN
        }

        return FirmwareAnalysis(
            format = format,
            sourceName = sourceName,
            totalSizeBytes = totalSizeBytes,
            detectedSoc = detectedSoc,
            socConfidenceHigh = highConfidence,
            detectedPlatformId = platformMatch,
            detectedMauiVersion = mauiVersion,
            hasBootloaderHeader = hasBootloader,
            hasSerialFlashHeader = hasSfBoot,
            recommendedFlashMb = recommendedFlashMb,
            recommendedRamMb = detectedSoc.defaultRamMb,
            recommendedLcdWidth = lcdW,
            recommendedLcdHeight = lcdH,
            recommendedInputProfile = inputProfile,
            gfhSections = sections,
            warnings = warnings,
        )
    }

    internal fun scanGfhSections(data: ByteArray): List<GfhSectionInfo> {
        val results = mutableListOf<GfhSectionInfo>()
        var idx = 0
        val limit = data.size - 56
        while (idx <= limit) {
            val found = indexOfSequence(data, GFH_MAGIC, idx, data.size)
            if (found < 0 || found > limit) break

            val buf = ByteBuffer.wrap(data, found, 56).slice().order(ByteOrder.LITTLE_ENDIAN)
            val headerSize = buf.getShort(4).toInt() and 0xFFFF
            val headerType = buf.getShort(6).toInt() and 0xFFFF

            if (headerSize == 0x0038 && headerType == 0x0000 && matchesAt(data, found + 8, FILE_INFO_ID)) {
                val idBytes = data.copyOfRange(found + 8, found + 20)
                val identifier = String(idBytes, Charsets.US_ASCII).trimEnd('\u0000', ' ')
                val fileVersion = buf.getInt(20).toLong() and 0xFFFFFFFFL
                val fileType = buf.getShort(24).toInt() and 0xFFFF
                val loadAddress = buf.getInt(28).toLong() and 0xFFFFFFFFL
                val fileLength = buf.getInt(32).toLong() and 0xFFFFFFFFL
                val maxSize = buf.getInt(36).toLong() and 0xFFFFFFFFL
                val jumpOffset = buf.getInt(48).toLong() and 0xFFFFFFFFL

                results += GfhSectionInfo(
                    offsetInImage = found.toLong(),
                    identifier = identifier,
                    fileTypeCode = fileType,
                    fileTypeName = gfhFileTypeName(fileType),
                    fileVersion = fileVersion,
                    loadAddress = loadAddress,
                    fileLength = fileLength,
                    maxSize = maxSize,
                    jumpOffset = jumpOffset,
                )
                idx = found + 56
            } else {
                idx = found + 4
            }
        }
        return results
    }

    fun gfhFileTypeName(code: Int): String = when (code) {
        0x0001 -> "ARM_BL (Primary Bootloader)"
        0x0002 -> "ARM_EXT_BL (Extended Bootloader)"
        0x0003 -> "DUALMAC_DSP_BL"
        0x0100 -> "PRIMARY_MAUI (Nucleus / MAUI Core)"
        0x0101 -> "SECONDARY_MAUI"
        0x0102 -> "ON_DEMAND_PAGING"
        0x0103 -> "LANGUAGE_PACK"
        0x0104 -> "CUSTOM_PACK"
        0x0105 -> "JUMP_TABLE"
        0x0106 -> "FOTA_UE"
        0x0107 -> "VIVA (Compressed ZImage/Alice)"
        0x0108 -> "SECURE_RO_S"
        0x0109 -> "SECURE_RO_ME"
        0x010A -> "CARD_DOWNLOAD_INFO"
        0x010B -> "RESOURCE_BIN"
        else -> "GFH_TYPE_0x${code.toString(16).uppercase().padStart(4, '0')}"
    }

    private fun resolveSoc(platformId: String?, sizeBytes: Long, sourceName: String): Pair<SocType, Boolean> {
        val upper = (platformId ?: sourceName).uppercase()
        return when {
            upper.contains("MT6261DA") || upper.contains("MT6261D") || upper.contains("MT6261M") ->
                SocType.MT6261DA to true
            upper.contains("MT6261") -> {
                if (sizeBytes <= 4L * 1024 * 1024) SocType.MT6261DA to true else SocType.MT6261A to true
            }
            upper.contains("MT6260") -> SocType.MT6260A to true
            upper.contains("MT6250") || upper.contains("MT6252") -> SocType.MT6250 to true
            upper.contains("MT6225") || upper.contains("MT6223") || upper.contains("MT6235") ->
                SocType.MT6225 to true
            else -> {
                val guessed = when {
                    sizeBytes <= 4L * 1024 * 1024 -> SocType.MT6261DA
                    sizeBytes <= 8L * 1024 * 1024 -> SocType.MT6261A
                    else -> SocType.MT6260A
                }
                guessed to false
            }
        }
    }

    private fun inferFlashSizeMb(sizeBytes: Long, soc: SocType): Int {
        val mb = ((sizeBytes + (1024 * 1024 - 1)) / (1024 * 1024)).toInt()
        return when {
            mb <= 3 -> 4
            mb <= 4 -> 4
            mb <= 8 -> 8
            mb <= 16 -> 16
            mb <= 32 -> 32
            else -> soc.defaultFlashMb
        }
    }

    private fun inferDisplayAndInput(
        ascii: String,
        sourceName: String,
        soc: SocType,
    ): Triple<Int, Int, InputProfile> {
        val combined = "$sourceName $ascii".uppercase()
        return when {
            combined.contains("DZ09") || combined.contains("GT08") || combined.contains("240X240") ->
                Triple(240, 240, InputProfile.SMARTWATCH_TOUCH)
            combined.contains("320X480") || combined.contains("HVGA") ->
                Triple(320, 480, InputProfile.FULL_TOUCH_BAR)
            combined.contains("240X320") || combined.contains("QVGA") ->
                Triple(240, 320, InputProfile.T9_FEATURE_PHONE)
            combined.contains("176X220") || combined.contains("QCIF") ->
                Triple(176, 220, InputProfile.T9_FEATURE_PHONE)
            combined.contains("128X160") || combined.contains("QQVGA") ->
                Triple(128, 160, InputProfile.T9_FEATURE_PHONE)
            else -> Triple(soc.defaultLcdWidth, soc.defaultLcdHeight, soc.defaultInputProfile)
        }
    }

    private fun extractInterestingAscii(data: ByteArray): String {
        val sb = StringBuilder(4096)
        val run = StringBuilder(64)
        for (b in data) {
            val c = b.toInt() and 0xFF
            if (c in 32..126) {
                run.append(c.toChar())
            } else {
                if (run.length >= 6) {
                    val token = run.toString()
                    if (
                        token.contains("MAUI", ignoreCase = true) ||
                        token.contains("MT62", ignoreCase = true) ||
                        token.contains("240X", ignoreCase = true) ||
                        token.contains("320X", ignoreCase = true) ||
                        token.contains("176X", ignoreCase = true) ||
                        token.contains("128X", ignoreCase = true) ||
                        token.contains("DZ09", ignoreCase = true)
                    ) {
                        sb.append(token).append('\n')
                        if (sb.length > 32_768) break
                    }
                }
                run.setLength(0)
            }
        }
        return sb.toString()
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun indexOfSequence(data: ByteArray, pattern: ByteArray, start: Int, endExclusive: Int): Int {
        val limit = minOf(endExclusive, data.size) - pattern.size
        var i = start
        while (i <= limit) {
            if (matchesAt(data, i, pattern)) return i
            i++
        }
        return -1
    }

    private fun matchesAt(data: ByteArray, offset: Int, pattern: ByteArray): Boolean {
        if (offset < 0 || offset + pattern.size > data.size) return false
        for (j in pattern.indices) {
            if (data[offset + j] != pattern[j]) return false
        }
        return true
    }
}
