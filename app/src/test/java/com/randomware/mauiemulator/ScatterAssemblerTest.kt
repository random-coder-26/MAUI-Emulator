package com.randomware.mauiemulator

import com.randomware.mauiemulator.domain.firmware.ScatterAssembler
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ScatterAssemblerTest {

    @Test
    fun parsesFlashToolCfgAndNormalizesFlashOffsets() {
        val cfg = """
            general:
              config_version: v1.1.1
              platform: MT6261
            boot_region:
              rom:
                - file: MT6261_BOOTLOADER.bin
                  base_addr: 0x10000000
                - file: EXT_BOOTLOADER
                  base_addr: 0x10004000
            main_region:
              rom:
                - file: ROM
                  base_addr: 0x10020000
                - file: VIVA
                  base_addr: 0x10280000
        """.trimIndent()

        val partitions = ScatterAssembler.parseConfigText(cfg)
        assertEquals(4, partitions.size)
        assertEquals(0x0000_0000L, partitions[0].baseAddress)
        assertEquals("BOOTLOADER", partitions[0].name)
        assertEquals(0x0000_4000L, partitions[1].baseAddress)
        assertEquals("EXT_BOOTLOADER", partitions[1].name)
        assertEquals(0x0002_0000L, partitions[2].baseAddress)
        assertEquals("ROM", partitions[2].name)
        assertEquals(0x0028_0000L, partitions[3].baseAddress)
        assertEquals("VIVA", partitions[3].name)
    }

    @Test
    fun stitchesSegmentsIntoErased0xFFNorImage() {
        val tempFile = File.createTempFile("maui_nor_test", ".bin")
        try {
            val bl = byteArrayOf(0x11, 0x22, 0x33, 0x44)
            val rom = byteArrayOf(0x55, 0x66, 0x77, 0x88.toByte())
            ScatterAssembler.assembleToNorImage(
                outputFile = tempFile,
                flashSizeBytes = 256 * 1024L,
                segments = listOf(0x1000_0000L to bl, 0x1002_0000L to rom),
            )
            val data = tempFile.readBytes()
            assertEquals(256 * 1024, data.size)
            assertEquals(0x11.toByte(), data[0])
            assertEquals(0xFF.toByte(), data[0x100]) // erased NOR gap
            assertEquals(0x55.toByte(), data[0x20000])
            assertEquals(0x88.toByte(), data[0x20003])
        } finally {
            tempFile.delete()
        }
    }
}
