package com.randomware.mauiemulator.engine

import android.content.Context
import android.os.Build
import java.io.File

sealed interface QemuEngineStatus {
    data class Ready(
        val binaryPath: String,
        val nativeLibDir: String,
        val abi: String,
        val sizeBytes: Long,
    ) : QemuEngineStatus

    data class MissingBinary(
        val expectedPath: String,
        val primaryAbi: String,
    ) : QemuEngineStatus
}

object QemuEngineLocator {
    const val QEMU_BINARY_NAME = "libqemu-system-arm.so"

    fun inspect(context: Context): QemuEngineStatus {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val candidate = File(nativeLibDir, QEMU_BINARY_NAME)
        return if (candidate.exists() && candidate.isFile && candidate.canExecute()) {
            QemuEngineStatus.Ready(
                binaryPath = candidate.absolutePath,
                nativeLibDir = nativeLibDir,
                abi = primaryAbi,
                sizeBytes = candidate.length(),
            )
        } else {
            QemuEngineStatus.MissingBinary(
                expectedPath = candidate.absolutePath,
                primaryAbi = primaryAbi,
            )
        }
    }
}
