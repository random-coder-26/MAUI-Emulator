package com.randomware.mauiemulator

import com.randomware.mauiemulator.domain.firmware.FirmwareFormat
import com.randomware.mauiemulator.domain.firmware.GfhHeaderParser
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.SocType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GfhHeaderParserTest {

    @Test
    fun parsesRealMediaTekGfhFileInfoAndDetectsMt6261Smartwatch() {
        val image = ByteArray(4 * 1024 * 1024) { 0xFF.toByte() }

        // Write SF_BOOT magic at offset 0
        "SF_BOOT".toByteArray().copyInto(image, 0)

        // Write ARM_BL GFH_FILE_INFO_v1 at offset 0x800
        writeGfhFileInfo(
            dest = image,
            offset = 0x800,
            fileType = 0x0001, // ARM_BL
            loadAddr = 0x7000_0000L,
            fileLength = 0x3800L,
            maxSize = 0x4000L,
        )

        // Write PRIMARY_MAUI GFH_FILE_INFO_v1 at offset 0x20000
        writeGfhFileInfo(
            dest = image,
            offset = 0x20000,
            fileType = 0x0100, // PRIMARY_MAUI
            loadAddr = 0x1002_0000L,
            fileLength = 0x18_0000L,
            maxSize = 0x20_0000L,
        )

        // Embed real-style platform and MAUI version strings
        "MT6261DA_DZ09_240X240\u0000MAUI.11C.W13.52.MP.V2.F1\u0000"
            .toByteArray(Charsets.US_ASCII)
            .copyInto(image, 0x30000)

        val analysis = GfhHeaderParser.analyzeBytes(image, "dz09_readback.bin")

        assertEquals(FirmwareFormat.RAW_NOR_DUMP, analysis.format)
        assertEquals(SocType.MT6261DA, analysis.detectedSoc)
        assertTrue(analysis.socConfidenceHigh)
        assertTrue(analysis.hasSerialFlashHeader)
        assertTrue(analysis.hasBootloaderHeader)
        assertEquals("MAUI.11C.W13.52.MP.V2.F1", analysis.detectedMauiVersion)
        assertEquals(4, analysis.recommendedFlashMb)
        assertEquals(240, analysis.recommendedLcdWidth)
        assertEquals(240, analysis.recommendedLcdHeight)
        assertEquals(InputProfile.SMARTWATCH_TOUCH, analysis.recommendedInputProfile)
        assertEquals(2, analysis.gfhSections.size)
        assertEquals(0x0001, analysis.gfhSections[0].fileTypeCode)
        assertEquals(0x7000_0000L, analysis.gfhSections[0].loadAddress)
        assertEquals(0x0100, analysis.gfhSections[1].fileTypeCode)
        assertEquals(0x1002_0000L, analysis.gfhSections[1].loadAddress)
    }

    private fun writeGfhFileInfo(
        dest: ByteArray,
        offset: Int,
        fileType: Int,
        loadAddr: Long,
        fileLength: Long,
        maxSize: Long,
    ) {
        val buf = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('M'.code.toByte())
        buf.put('M'.code.toByte())
        buf.put('M'.code.toByte())
        buf.put(0x01) // version
        buf.putShort(0x0038) // size = 56
        buf.putShort(0x0000) // GFH_FILE_INFO
        val id = "FILE_INFO\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
        buf.put(id)
        buf.putInt(1) // file_ver
        buf.putShort(fileType.toShort())
        buf.put(0x05) // flash_dev = SF
        buf.put(0x01) // sig_type
        buf.putInt(loadAddr.toInt())
        buf.putInt(fileLength.toInt())
        buf.putInt(maxSize.toInt())
        buf.putInt(0x38) // content_offset
        buf.putInt(0) // sig_len
        buf.putInt(0x38) // jump_offset
        buf.putInt(0) // attr
        buf.array().copyInto(dest, offset)
    }
}
