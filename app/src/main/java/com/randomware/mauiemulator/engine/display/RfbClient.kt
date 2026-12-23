package com.randomware.mauiemulator.engine.display

import android.graphics.Bitmap
import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin RFB 3.8 (VNC) client that streams QEMU's emulated MediaTek LCM
 * framebuffer over a local Unix domain socket (`vnc.sock`) using zero-overhead Raw encoding
 * and forwards pointer/touch + X11 keypad events back to QEMU.
 */
class RfbClient : Closeable {

    private val _framebuffer = MutableStateFlow<Bitmap?>(null)
    val framebuffer: StateFlow<Bitmap?> = _framebuffer.asStateFlow()

    private val _fps = MutableStateFlow(0)
    val fps: StateFlow<Int> = _fps.asStateFlow()

    private val _dimensions = MutableStateFlow(240 to 320)
    val dimensions: StateFlow<Pair<Int, Int>> = _dimensions.asStateFlow()

    private val writeMutex = Mutex()
    private var socket: LocalSocket? = null
    private var output: DataOutputStream? = null
    private var readerJob: Job? = null

    fun start(scope: CoroutineScope, socketFile: File) {
        stop()
        readerJob = scope.launch(Dispatchers.IO) {
            runSession(socketFile)
        }
    }

    fun stop() {
        readerJob?.cancel()
        readerJob = null
        closeInternal()
        _fps.value = 0
    }

    suspend fun sendPointerEvent(x: Int, y: Int, pressed: Boolean) = withContext(Dispatchers.IO) {
        val out = output ?: return@withContext
        val (w, h) = _dimensions.value
        val clampedX = x.coerceIn(0, (w - 1).coerceAtLeast(0))
        val clampedY = y.coerceIn(0, (h - 1).coerceAtLeast(0))
        runCatching {
            writeMutex.withLock {
                out.writeByte(5) // PointerEvent
                out.writeByte(if (pressed) 1 else 0)
                out.writeShort(clampedX)
                out.writeShort(clampedY)
                out.flush()
            }
        }
    }

    suspend fun sendKeyEvent(x11KeySym: Int, down: Boolean) = withContext(Dispatchers.IO) {
        val out = output ?: return@withContext
        runCatching {
            writeMutex.withLock {
                out.writeByte(4) // KeyEvent
                out.writeByte(if (down) 1 else 0)
                out.writeShort(0) // padding
                out.writeInt(x11KeySym)
                out.flush()
            }
        }
    }

    private suspend fun runSession(socketFile: File) {
        val sock = LocalSocket(LocalSocket.SOCKET_STREAM)
        try {
            sock.connect(
                LocalSocketAddress(
                    socketFile.absolutePath,
                    LocalSocketAddress.Namespace.FILESYSTEM,
                ),
            )
            socket = sock
            val input = DataInputStream(BufferedInputStream(sock.inputStream, 64 * 1024))
            val out = DataOutputStream(BufferedOutputStream(sock.outputStream, 16 * 1024))
            output = out

            // 1. ProtocolVersion handshake
            val versionBytes = ByteArray(12)
            input.readFully(versionBytes)
            out.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII))
            out.flush()

            // 2. Security handshake (Security Type 1 = None on local Unix socket)
            val numSecTypes = input.readUnsignedByte()
            if (numSecTypes == 0) return
            val secTypes = ByteArray(numSecTypes)
            input.readFully(secTypes)
            if (secTypes.none { it.toInt() == 1 }) return
            out.writeByte(1)
            out.flush()
            val secResult = input.readInt()
            if (secResult != 0) return

            // 3. ClientInit (shared = 1)
            out.writeByte(1)
            out.flush()

            // 4. ServerInit
            var fbWidth = input.readUnsignedShort().coerceAtLeast(1)
            var fbHeight = input.readUnsignedShort().coerceAtLeast(1)
            val serverPixelFormat = ByteArray(16)
            input.readFully(serverPixelFormat)
            val nameLen = input.readInt().coerceIn(0, 4096)
            if (nameLen > 0) {
                input.readFully(ByteArray(nameLen))
            }

            _dimensions.value = fbWidth to fbHeight
            var pixels = IntArray(fbWidth * fbHeight)

            // 5. Request 32-bit little-endian BGRA (matches Android ARGB_8888 when read as int LE)
            writeMutex.withLock {
                out.writeByte(0) // SetPixelFormat
                out.writeByte(0); out.writeByte(0); out.writeByte(0)
                out.writeByte(32) // bits-per-pixel
                out.writeByte(24) // depth
                out.writeByte(0)  // big-endian = false (little-endian)
                out.writeByte(1)  // true-color = true
                out.writeShort(255) // red-max
                out.writeShort(255) // green-max
                out.writeShort(255) // blue-max
                out.writeByte(16) // red-shift
                out.writeByte(8)  // green-shift
                out.writeByte(0)  // blue-shift
                out.writeByte(0); out.writeByte(0); out.writeByte(0)

                // SetEncodings: Raw (0) + DesktopSize pseudo-encoding (-223)
                out.writeByte(2)
                out.writeByte(0)
                out.writeShort(2)
                out.writeInt(0)
                out.writeInt(-223)
                out.flush()
            }

            // Initial full framebuffer request
            requestUpdate(out, incremental = false, width = fbWidth, height = fbHeight)

            var frameCount = 0
            var lastFpsMark = System.currentTimeMillis()

            while (currentCoroutineContext().isActive) {
                val msgType = input.readUnsignedByte()
                when (msgType) {
                    0 -> { // FramebufferUpdate
                        input.readByte() // padding
                        val rectCount = input.readUnsignedShort()
                        var dirty = false
                        repeat(rectCount) {
                            val rx = input.readUnsignedShort()
                            val ry = input.readUnsignedShort()
                            val rw = input.readUnsignedShort()
                            val rh = input.readUnsignedShort()
                            val encoding = input.readInt()
                            when (encoding) {
                                0 -> { // Raw
                                    val rowBytes = ByteArray(rw * 4)
                                    val rowBuf = ByteBuffer.wrap(rowBytes).order(ByteOrder.LITTLE_ENDIAN)
                                    for (row in 0 until rh) {
                                        input.readFully(rowBytes)
                                        val dstY = ry + row
                                        if (dstY in 0 until fbHeight) {
                                            rowBuf.rewind()
                                            val rowOffset = dstY * fbWidth + rx
                                            val maxCols = minOf(rw, fbWidth - rx)
                                            for (col in 0 until maxCols) {
                                                pixels[rowOffset + col] = rowBuf.int or 0xFF000000.toInt()
                                            }
                                        }
                                    }
                                    dirty = true
                                }
                                -223 -> { // DesktopSize resize
                                    fbWidth = rw.coerceAtLeast(1)
                                    fbHeight = rh.coerceAtLeast(1)
                                    _dimensions.value = fbWidth to fbHeight
                                    pixels = IntArray(fbWidth * fbHeight)
                                }
                                else -> return
                            }
                        }

                        if (dirty) {
                            val bmp = Bitmap.createBitmap(fbWidth, fbHeight, Bitmap.Config.ARGB_8888)
                            bmp.setPixels(pixels, 0, fbWidth, 0, 0, fbWidth, fbHeight)
                            _framebuffer.value = bmp
                            frameCount++
                            val now = System.currentTimeMillis()
                            if (now - lastFpsMark >= 1000L) {
                                _fps.value = frameCount
                                frameCount = 0
                                lastFpsMark = now
                            }
                        }

                        delay(16L) // Cap poll rate around ~60 Hz
                        requestUpdate(out, incremental = true, width = fbWidth, height = fbHeight)
                    }
                    1 -> { // SetColourMapEntries (skip)
                        input.readByte()
                        input.readUnsignedShort()
                        val count = input.readUnsignedShort()
                        input.skipBytes(count * 6)
                    }
                    2 -> { // Bell (ignored)
                    }
                    3 -> { // ServerCutText (skip)
                        input.skipBytes(3)
                        val len = input.readInt().coerceAtLeast(0)
                        input.skipBytes(len)
                    }
                    else -> break
                }
            }
        } catch (_: Exception) {
            // Stream ended or VM stopped
        } finally {
            closeInternal()
        }
    }

    private suspend fun requestUpdate(
        out: DataOutputStream,
        incremental: Boolean,
        width: Int,
        height: Int,
    ) {
        writeMutex.withLock {
            out.writeByte(3) // FramebufferUpdateRequest
            out.writeByte(if (incremental) 1 else 0)
            out.writeShort(0)
            out.writeShort(0)
            out.writeShort(width)
            out.writeShort(height)
            out.flush()
        }
    }

    override fun close() {
        stop()
    }

    private fun closeInternal() {
        runCatching { output?.close() }
        runCatching { socket?.close() }
        output = null
        socket = null
    }
}
