package com.randomware.mauiemulator.domain.firmware

import java.io.File
import java.io.RandomAccessFile

/**
 * Parses MediaTek FlashTool v5 `.cfg` files and classic `scat*.txt` scatter files,
 * and stitches split partition binaries (BOOTLOADER, EXT_BOOTLOADER, ROM, VIVA, CUSTPACK)
 * into a single 0xFF-filled, sector-aligned raw NOR flash image for QEMU pflash.
 */
object ScatterAssembler {

    private val CFG_FILE_REGEX = Regex("""file\s*:\s*([^\s#]+)""")
    private val CFG_ADDR_REGEX = Regex("""(?:base_addr|start_addr|load_addr)\s*:\s*0x([0-9A-Fa-f]+)""")
    private val SCAT_LINE_REGEX = Regex("""^([A-Za-z0-9_]+)\s+0x([0-9A-Fa-f]+)(?:\s+0x([0-9A-Fa-f]+))?""")

    fun parseConfigText(configText: String): List<ScatterPartition> {
        val partitions = mutableListOf<ScatterPartition>()
        val lines = configText.lines()

        var pendingFile: String? = null
        var currentSection = "ROM"

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue

            if (line.endsWith(":") && !line.contains(" ")) {
                currentSection = line.removeSuffix(":").uppercase()
                continue
            }

            val fileMatch = CFG_FILE_REGEX.find(line)
            if (fileMatch != null) {
                val fileName = fileMatch.groupValues[1].trim('"', '\'')
                val inlineAddr = CFG_ADDR_REGEX.find(line)?.groupValues?.get(1)?.toLongOrNull(16)
                if (inlineAddr != null) {
                    partitions += ScatterPartition(
                        name = inferPartitionName(fileName, currentSection),
                        fileName = fileName,
                        baseAddress = normalizeFlashOffset(inlineAddr),
                    )
                    pendingFile = null
                } else {
                    pendingFile = fileName
                }
                continue
            }

            val addrMatch = CFG_ADDR_REGEX.find(line)
            if (addrMatch != null && pendingFile != null) {
                val addr = addrMatch.groupValues[1].toLongOrNull(16) ?: 0L
                partitions += ScatterPartition(
                    name = inferPartitionName(pendingFile, currentSection),
                    fileName = pendingFile,
                    baseAddress = normalizeFlashOffset(addr),
                )
                pendingFile = null
                continue
            }

            // Fallback: classic scatter text format (e.g. "ROM 0x10020000 0x00300000")
            val scatMatch = SCAT_LINE_REGEX.find(line)
            if (scatMatch != null) {
                val name = scatMatch.groupValues[1]
                val addr = scatMatch.groupValues[2].toLongOrNull(16) ?: continue
                val size = scatMatch.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }?.toLongOrNull(16)
                if (name.uppercase() in setOf("ROM", "BOOTLOADER", "EXT_BOOTLOADER", "VIVA", "CUSTPACK", "JUMP_TABLE", "SECONDARY_ROM")) {
                    partitions += ScatterPartition(
                        name = name,
                        fileName = name,
                        baseAddress = normalizeFlashOffset(addr),
                        sizeBytes = size,
                    )
                }
            }
        }

        // If a .cfg listed files without explicit offsets, assign standard MT626x layout
        if (pendingFile != null) {
            partitions += ScatterPartition(
                name = inferPartitionName(pendingFile, currentSection),
                fileName = pendingFile,
                baseAddress = defaultOffsetForPartition(pendingFile),
            )
        }

        return partitions.sortedBy { it.baseAddress }
    }

    /**
     * Assembles partition byte arrays into a single NOR flash image file filled with 0xFF
     * (erased NOR flash state).
     */
    fun assembleToNorImage(
        outputFile: File,
        flashSizeBytes: Long,
        segments: List<Pair<Long, ByteArray>>,
    ) {
        outputFile.parentFile?.mkdirs()
        val eraseBlock = ByteArray(64 * 1024) { 0xFF.toByte() }
        RandomAccessFile(outputFile, "rw").use { raf ->
            raf.setLength(flashSizeBytes)
            var written = 0L
            while (written < flashSizeBytes) {
                val toWrite = minOf(eraseBlock.size.toLong(), flashSizeBytes - written).toInt()
                raf.write(eraseBlock, 0, toWrite)
                written += toWrite
            }
            for ((rawOffset, payload) in segments) {
                val offset = normalizeFlashOffset(rawOffset)
                if (offset in 0 until flashSizeBytes) {
                    val clippedLen = minOf(payload.size.toLong(), flashSizeBytes - offset).toInt()
                    raf.seek(offset)
                    raf.write(payload, 0, clippedLen)
                }
            }
        }
    }

    /**
     * Converts CPU-mapped NOR addresses (e.g., 0x10020000 or 0x08020000) into raw flash offsets.
     */
    fun normalizeFlashOffset(address: Long): Long {
        return when {
            address >= 0x1000_0000L && address < 0x1400_0000L -> address - 0x1000_0000L
            address >= 0x0800_0000L && address < 0x0C00_0000L -> address - 0x0800_0000L
            else -> address and 0x03FF_FFFFL
        }
    }

    private fun inferPartitionName(fileName: String, fallback: String): String {
        val upper = fileName.uppercase()
        return when {
            upper.contains("EXT_BOOTLOADER") || upper.contains("EXT_BL") -> "EXT_BOOTLOADER"
            upper.contains("BOOTLOADER") -> "BOOTLOADER"
            upper.contains("VIVA") -> "VIVA"
            upper.contains("CUST") -> "CUSTPACK"
            upper.contains("ROM") -> "ROM"
            else -> fallback
        }
    }

    private fun defaultOffsetForPartition(fileName: String): Long {
        val upper = fileName.uppercase()
        return when {
            upper.contains("EXT_BOOTLOADER") || upper.contains("EXT_BL") -> 0x0000_4000L
            upper.contains("BOOTLOADER") -> 0x0000_0000L
            upper.contains("VIVA") -> 0x0028_0000L
            else -> 0x0002_0000L
        }
    }
}
