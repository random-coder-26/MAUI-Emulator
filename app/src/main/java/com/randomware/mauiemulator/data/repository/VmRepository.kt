package com.randomware.mauiemulator.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.randomware.mauiemulator.domain.firmware.FirmwareAnalysis
import com.randomware.mauiemulator.domain.firmware.FirmwareFormat
import com.randomware.mauiemulator.domain.firmware.GfhHeaderParser
import com.randomware.mauiemulator.domain.firmware.ScatterAssembler
import com.randomware.mauiemulator.domain.firmware.ScatterPartition
import com.randomware.mauiemulator.domain.model.BootMode
import com.randomware.mauiemulator.domain.model.InputProfile
import com.randomware.mauiemulator.domain.model.MmioOverrideRule
import com.randomware.mauiemulator.domain.model.SocType
import com.randomware.mauiemulator.domain.model.VmProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class VmRepository(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val vmsRootDir = File(context.filesDir, "vms").apply { mkdirs() }
    private val catalogFile = File(vmsRootDir, "profiles.json")

    private val _profiles = MutableStateFlow<List<VmProfile>>(emptyList())
    val profiles: StateFlow<List<VmProfile>> = _profiles.asStateFlow()

    init {
        loadCatalogSync()
    }

    private fun loadCatalogSync() {
        if (!catalogFile.exists()) {
            _profiles.value = emptyList()
            return
        }
        val parsed = runCatching {
            json.decodeFromString<List<VmProfile>>(catalogFile.readText())
        }.getOrDefault(emptyList())
        _profiles.value = parsed.sortedByDescending { it.lastBootedAtMillis ?: it.createdAtMillis }
    }

    private fun persistCatalogSync(list: List<VmProfile>) {
        vmsRootDir.mkdirs()
        val tmp = File(vmsRootDir, "profiles.json.tmp")
        tmp.writeText(json.encodeToString(list))
        if (!tmp.renameTo(catalogFile)) {
            catalogFile.writeText(tmp.readText())
            tmp.delete()
        }
        _profiles.value = list.sortedByDescending { it.lastBootedAtMillis ?: it.createdAtMillis }
    }

    fun getProfile(vmId: String): VmProfile? = _profiles.value.firstOrNull { it.id == vmId }

    fun getVmDirectory(vmId: String): File = File(vmsRootDir, vmId).apply { mkdirs() }

    suspend fun inspectRawFirmwareUri(uri: Uri): FirmwareAnalysis = withContext(Dispatchers.IO) {
        val (name, size) = queryDisplayNameAndSize(uri)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            GfhHeaderParser.analyzeStream(stream, name, size)
        } ?: error("Unable to open firmware document: $uri")
    }

    suspend fun inspectScatterFolderUri(treeUri: Uri): FirmwareAnalysis = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Unable to open folder: $treeUri")
        val children = rootDoc.listFiles().filter { it.isFile }

        val configDoc = children.firstOrNull { file ->
            val n = file.name?.lowercase().orEmpty()
            n.endsWith(".cfg") || (n.contains("scat") && n.endsWith(".txt"))
        }

        val parsedPartitions = if (configDoc != null) {
            val text = context.contentResolver.openInputStream(configDoc.uri)
                ?.bufferedReader()?.readText().orEmpty()
            ScatterAssembler.parseConfigText(text)
        } else {
            emptyList()
        }

        val matchedPartitions = parsedPartitions.map { part ->
            val doc = children.firstOrNull { it.name.equals(part.fileName, ignoreCase = true) }
            part.copy(
                sizeBytes = doc?.length() ?: part.sizeBytes,
                isPresent = doc != null,
            )
        }

        val primaryRomDoc = children.firstOrNull {
            val n = it.name?.uppercase().orEmpty()
            n == "ROM" || n.startsWith("ROM") || n.contains("MAUI") || n.endsWith(".BIN")
        }

        val baseAnalysis = if (primaryRomDoc != null) {
            context.contentResolver.openInputStream(primaryRomDoc.uri)?.use { stream ->
                GfhHeaderParser.analyzeStream(
                    stream,
                    rootDoc.name ?: "Scatter Package",
                    children.sumOf { it.length() },
                )
            }
        } else null

        val warnings = mutableListOf<String>()
        if (configDoc == null) {
            warnings += "No FlashTool .cfg or scat*.txt file found in folder; partition offsets will use standard MT626x defaults."
        }
        val missing = matchedPartitions.filterNot { it.isPresent }
        if (missing.isNotEmpty()) {
            warnings += "Missing referenced partitions: ${missing.joinToString { it.fileName }}"
        }

        val fallbackSoc = baseAnalysis?.detectedSoc ?: SocType.MT6261A
        val totalSize = children.sumOf { it.length() }.coerceAtLeast(4L * 1024 * 1024)
        FirmwareAnalysis(
            format = FirmwareFormat.SCATTER_FOLDER,
            sourceName = rootDoc.name ?: "MediaTek Scatter Firmware",
            totalSizeBytes = totalSize,
            detectedSoc = fallbackSoc,
            socConfidenceHigh = baseAnalysis?.socConfidenceHigh ?: false,
            detectedPlatformId = baseAnalysis?.detectedPlatformId,
            detectedMauiVersion = baseAnalysis?.detectedMauiVersion,
            hasBootloaderHeader = matchedPartitions.any { it.name.contains("BOOTLOADER") } || (baseAnalysis?.hasBootloaderHeader == true),
            hasSerialFlashHeader = baseAnalysis?.hasSerialFlashHeader ?: false,
            recommendedFlashMb = baseAnalysis?.recommendedFlashMb ?: fallbackSoc.defaultFlashMb,
            recommendedRamMb = baseAnalysis?.recommendedRamMb ?: fallbackSoc.defaultRamMb,
            recommendedLcdWidth = baseAnalysis?.recommendedLcdWidth ?: fallbackSoc.defaultLcdWidth,
            recommendedLcdHeight = baseAnalysis?.recommendedLcdHeight ?: fallbackSoc.defaultLcdHeight,
            recommendedInputProfile = baseAnalysis?.recommendedInputProfile ?: fallbackSoc.defaultInputProfile,
            gfhSections = baseAnalysis?.gfhSections.orEmpty(),
            scatterPartitions = matchedPartitions,
            warnings = warnings + baseAnalysis?.warnings.orEmpty(),
        )
    }

    suspend fun createVmFromRawFirmware(
        uri: Uri,
        bootRomUri: Uri?,
        name: String,
        soc: SocType,
        ramMb: Int,
        flashMb: Int,
        lcdWidth: Int,
        lcdHeight: Int,
        inputProfile: InputProfile,
        bootMode: BootMode,
        analysis: FirmwareAnalysis,
    ): VmProfile = withContext(Dispatchers.IO) {
        val vmId = UUID.randomUUID().toString()
        val vmDir = getVmDirectory(vmId)
        val cleanFile = File(vmDir, "flash_clean.bin")
        val workFile = File(vmDir, "flash_work.bin")
        val targetFlashBytes = flashMb.toLong() * 1024L * 1024L

        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Could not read firmware URI")

        // Pad to full NOR flash size with 0xFF (erased NOR state) so QEMU pflash accepts exact geometry
        ScatterAssembler.assembleToNorImage(
            outputFile = cleanFile,
            flashSizeBytes = maxOf(targetFlashBytes, alignTo64K(rawBytes.size.toLong())),
            segments = listOf(0L to rawBytes),
        )
        cleanFile.copyTo(workFile, overwrite = true)

        val savedBromPath = bootRomUri?.let { copyUriToFile(it, File(vmDir, "brom.bin")).absolutePath }

        val profile = VmProfile(
            id = vmId,
            name = name.ifBlank { analysis.sourceName.substringBeforeLast('.') },
            soc = soc,
            ramMb = ramMb,
            flashMb = flashMb,
            lcdWidth = lcdWidth,
            lcdHeight = lcdHeight,
            inputProfile = inputProfile,
            bootMode = if (savedBromPath != null) bootMode else BootMode.DIRECT_BOOTLOADER,
            flashImagePath = workFile.absolutePath,
            cleanFlashBackupPath = cleanFile.absolutePath,
            bootRomPath = savedBromPath,
            firmwareSourceLabel = analysis.sourceName,
            detectedMauiVersion = analysis.detectedMauiVersion,
            detectedPlatformId = analysis.detectedPlatformId,
        )

        persistCatalogSync(_profiles.value + profile)
        profile
    }

    suspend fun createVmFromScatterFolder(
        treeUri: Uri,
        bootRomUri: Uri?,
        name: String,
        soc: SocType,
        ramMb: Int,
        flashMb: Int,
        lcdWidth: Int,
        lcdHeight: Int,
        inputProfile: InputProfile,
        bootMode: BootMode,
        analysis: FirmwareAnalysis,
    ): VmProfile = withContext(Dispatchers.IO) {
        val vmId = UUID.randomUUID().toString()
        val vmDir = getVmDirectory(vmId)
        val cleanFile = File(vmDir, "flash_clean.bin")
        val workFile = File(vmDir, "flash_work.bin")

        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Unable to open scatter folder")
        val children = rootDoc.listFiles().filter { it.isFile }

        val segments = mutableListOf<Pair<Long, ByteArray>>()
        val partitions: List<ScatterPartition> = analysis.scatterPartitions
        if (partitions.isNotEmpty()) {
            for (part in partitions) {
                val doc = children.firstOrNull { it.name.equals(part.fileName, ignoreCase = true) } ?: continue
                val payload = context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() } ?: continue
                segments += part.baseAddress to payload
            }
        } else {
            // Fallback: place BOOTLOADER at 0x0 and ROM at 0x20000
            children.firstOrNull { it.name?.uppercase()?.contains("BOOTLOADER") == true }?.let { bl ->
                context.contentResolver.openInputStream(bl.uri)?.use { segments += 0L to it.readBytes() }
            }
            children.firstOrNull { it.name?.uppercase()?.startsWith("ROM") == true }?.let { rom ->
                context.contentResolver.openInputStream(rom.uri)?.use { segments += 0x20000L to it.readBytes() }
            }
        }

        val targetFlashBytes = flashMb.toLong() * 1024L * 1024L
        ScatterAssembler.assembleToNorImage(
            outputFile = cleanFile,
            flashSizeBytes = targetFlashBytes,
            segments = segments,
        )
        cleanFile.copyTo(workFile, overwrite = true)

        val savedBromPath = bootRomUri?.let { copyUriToFile(it, File(vmDir, "brom.bin")).absolutePath }

        val profile = VmProfile(
            id = vmId,
            name = name.ifBlank { analysis.sourceName },
            soc = soc,
            ramMb = ramMb,
            flashMb = flashMb,
            lcdWidth = lcdWidth,
            lcdHeight = lcdHeight,
            inputProfile = inputProfile,
            bootMode = if (savedBromPath != null) bootMode else BootMode.DIRECT_BOOTLOADER,
            flashImagePath = workFile.absolutePath,
            cleanFlashBackupPath = cleanFile.absolutePath,
            bootRomPath = savedBromPath,
            firmwareSourceLabel = analysis.sourceName,
            detectedMauiVersion = analysis.detectedMauiVersion,
            detectedPlatformId = analysis.detectedPlatformId,
        )

        persistCatalogSync(_profiles.value + profile)
        profile
    }

    suspend fun updateProfile(updated: VmProfile) = withContext(Dispatchers.IO) {
        val next = _profiles.value.map { if (it.id == updated.id) updated else it }
        persistCatalogSync(next)
    }

    suspend fun addOrUpdateMmioRule(vmId: String, rule: MmioOverrideRule) = withContext(Dispatchers.IO) {
        val current = getProfile(vmId) ?: return@withContext
        val updatedRules = current.mmioOverrides.filterNot { it.id == rule.id } + rule
        updateProfile(current.copy(mmioOverrides = updatedRules))
    }

    suspend fun removeMmioRule(vmId: String, ruleId: String) = withContext(Dispatchers.IO) {
        val current = getProfile(vmId) ?: return@withContext
        updateProfile(current.copy(mmioOverrides = current.mmioOverrides.filterNot { it.id == ruleId }))
    }

    suspend fun markBooted(vmId: String) = withContext(Dispatchers.IO) {
        val current = getProfile(vmId) ?: return@withContext
        updateProfile(current.copy(lastBootedAtMillis = System.currentTimeMillis()))
    }

    suspend fun resetNvramToCleanFlash(vmId: String): Boolean = withContext(Dispatchers.IO) {
        val profile = getProfile(vmId) ?: return@withContext false
        val clean = profile.cleanFlashBackupPath?.let(::File) ?: return@withContext false
        if (!clean.exists()) return@withContext false
        clean.copyTo(File(profile.flashImagePath), overwrite = true)
        true
    }

    suspend fun deleteVm(vmId: String) = withContext(Dispatchers.IO) {
        val next = _profiles.value.filterNot { it.id == vmId }
        persistCatalogSync(next)
        File(vmsRootDir, vmId).deleteRecursively()
        File(context.filesDir, "run/$vmId").deleteRecursively()
    }

    private fun copyUriToFile(uri: Uri, dest: File): File {
        dest.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to copy URI: $uri")
        return dest
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "firmware.bin"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun alignTo64K(size: Long): Long {
        val block = 64L * 1024L
        return ((size + block - 1) / block) * block
    }
}
