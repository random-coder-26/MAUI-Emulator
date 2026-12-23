package com.randomware.mauiemulator.engine.qmp

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.randomware.mauiemulator.domain.model.KeypadKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Lightweight QEMU Machine Protocol (QMP) JSON-RPC client operating over a local
 * Unix domain socket (`qmp.sock`) for VM lifecycle control, snapshots, and key injection.
 */
class QmpClient : Closeable {

    private val json = Json { ignoreUnknownKeys = true }
    private val ioMutex = Mutex()
    private var socket: LocalSocket? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null

    val isConnected: Boolean
        get() = socket?.isConnected == true

    suspend fun connect(socketFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            ioMutex.withLock {
                closeInternal()
                val sock = LocalSocket(LocalSocket.SOCKET_STREAM)
                sock.connect(
                    LocalSocketAddress(
                        socketFile.absolutePath,
                        LocalSocketAddress.Namespace.FILESYSTEM,
                    ),
                )
                sock.soTimeout = 4000
                socket = sock
                reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
                writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))

                // Read QMP greeting banner
                reader?.readLine()
                // Negotiate capabilities
                sendCommandInternal("""{"execute":"qmp_capabilities"}""")
                Unit
            }
        }
    }

    suspend fun pauseVm(): Result<JsonObject> = executeRaw("""{"execute":"stop"}""")

    suspend fun resumeVm(): Result<JsonObject> = executeRaw("""{"execute":"cont"}""")

    suspend fun resetVm(): Result<JsonObject> = executeRaw("""{"execute":"system_reset"}""")

    suspend fun quitVm(): Result<JsonObject> = executeRaw("""{"execute":"quit"}""")

    suspend fun saveSnapshot(slotName: String): Result<JsonObject> {
        val safe = slotName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return humanMonitorCommand("savevm $safe")
    }

    suspend fun loadSnapshot(slotName: String): Result<JsonObject> {
        val safe = slotName.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return humanMonitorCommand("loadvm $safe")
    }

    suspend fun humanMonitorCommand(commandLine: String): Result<JsonObject> {
        val escaped = commandLine.replace("\\", "\\\\").replace("\"", "\\\"")
        return executeRaw("""{"execute":"human-monitor-command","arguments":{"command-line":"$escaped"}}""")
    }

    suspend fun sendKeyEvent(key: KeypadKey, down: Boolean): Result<JsonObject> {
        val payload = """{"execute":"input-send-event","arguments":{"events":[{"type":"key","data":{"down":$down,"key":{"type":"qcode","data":"${key.qKeyCode}"}}}]}}"""
        return executeRaw(payload)
    }

    suspend fun executeRaw(commandJson: String): Result<JsonObject> = withContext(Dispatchers.IO) {
        runCatching {
            ioMutex.withLock {
                sendCommandInternal(commandJson)
            }
        }
    }

    private fun sendCommandInternal(commandJson: String): JsonObject {
        val w = writer ?: error("QMP not connected")
        val r = reader ?: error("QMP not connected")
        w.write(commandJson)
        w.newLine()
        w.flush()

        // Skip asynchronous QMP event objects until we receive "return" or "error"
        repeat(16) {
            val line = r.readLine() ?: error("QMP stream closed")
            val obj = json.parseToJsonElement(line).jsonObject
            if ("return" in obj || "error" in obj) {
                return obj
            }
        }
        error("Timed out awaiting QMP response")
    }

    override fun close() {
        closeInternal()
    }

    private fun closeInternal() {
        runCatching { reader?.close() }
        runCatching { writer?.close() }
        runCatching { socket?.close() }
        reader = null
        writer = null
        socket = null
    }
}
