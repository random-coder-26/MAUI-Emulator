package com.randomware.mauiemulator.engine.serial

import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Streams MediaTek UART1 serial output (BootROM handshake, Bootloader logs,
 * Nucleus PLUS / KAL trace messages, and AT command responses) over a local Unix socket.
 */
class UartClient(private val maxLines: Int = 500) : Closeable {

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private var socket: LocalSocket? = null
    private var writer: BufferedWriter? = null
    private var readerJob: Job? = null

    fun start(scope: CoroutineScope, socketFile: File) {
        stop()
        readerJob = scope.launch(Dispatchers.IO) {
            val sock = LocalSocket(LocalSocket.SOCKET_STREAM)
            try {
                sock.connect(
                    LocalSocketAddress(
                        socketFile.absolutePath,
                        LocalSocketAddress.Namespace.FILESYSTEM,
                    ),
                )
                socket = sock
                writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))
                _connected.value = true
                appendLine("[UART1] Connected to ${socketFile.name}")

                val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.ISO_8859_1))
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    appendLine(line)
                }
            } catch (e: Exception) {
                if (currentCoroutineContext().isActive) {
                    appendLine("[UART1] Disconnected (${e.message ?: "closed"})")
                }
            } finally {
                _connected.value = false
                closeInternal()
            }
        }
    }

    suspend fun sendCommand(text: String): Boolean = withContext(Dispatchers.IO) {
        val w = writer ?: return@withContext false
        runCatching {
            w.write(text)
            w.write("\r\n")
            w.flush()
            appendLine("> $text")
            true
        }.getOrDefault(false)
    }

    fun appendLocalLog(line: String) {
        appendLine(line)
    }

    fun clear() {
        _lines.value = emptyList()
    }

    fun stop() {
        readerJob?.cancel()
        readerJob = null
        _connected.value = false
        closeInternal()
    }

    private fun appendLine(line: String) {
        val current = _lines.value
        val next = if (current.size >= maxLines) {
            current.drop(current.size - maxLines + 1) + line
        } else {
            current + line
        }
        _lines.value = next
    }

    override fun close() {
        stop()
    }

    private fun closeInternal() {
        runCatching { writer?.close() }
        runCatching { socket?.close() }
        writer = null
        socket = null
    }
}
