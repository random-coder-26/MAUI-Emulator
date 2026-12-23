package com.randomware.mauiemulator.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.randomware.mauiemulator.MainActivity
import com.randomware.mauiemulator.R
import com.randomware.mauiemulator.domain.model.VmProfile
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileWriter
import java.util.concurrent.TimeUnit

/**
 * Isolated foreground service (`android:process=":qemu"`) that supervises the native
 * `libqemu-system-arm.so` child process so TCG memory pressure or guest resets never
 * destabilize the Material You UI process.
 */
class QemuVmService : Service() {

    private val json = Json { ignoreUnknownKeys = true }
    @Volatile
    private var qemuProcess: Process? = null
    @Volatile
    private var activeVmId: String? = null
    private var monitorThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_VM -> {
                val profileJson = intent.getStringExtra(EXTRA_PROFILE_JSON)
                if (profileJson != null) {
                    val profile = runCatching { json.decodeFromString<VmProfile>(profileJson) }.getOrNull()
                    if (profile != null) {
                        startForegroundNotification(profile.name)
                        launchQemuProcess(profile)
                    }
                }
            }
            ACTION_STOP_VM -> {
                terminateProcess()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun launchQemuProcess(profile: VmProfile) {
        terminateProcess()
        activeVmId = profile.id

        val paths = VmRuntimePaths.forVm(filesDir, profile.id)
        // Remove stale Unix sockets from any prior unclean shutdown
        listOf(paths.qmpSocket, paths.vncSocket, paths.uartSocket).forEach { sock ->
            if (sock.exists()) sock.delete()
        }

        val engineStatus = QemuEngineLocator.inspect(this)
        val logWriter = FileWriter(paths.processLogFile, false)

        if (engineStatus !is QemuEngineStatus.Ready) {
            val missing = engineStatus as QemuEngineStatus.MissingBinary
            logWriter.use {
                it.appendLine("[ENGINE] ERROR: Missing native QEMU binary at ${missing.expectedPath}")
                it.appendLine("[ENGINE] ABI=${missing.primaryAbi}. Run native-qemu/scripts/build-qemu-android.sh to build libqemu-system-arm.so.")
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        val command = QemuCommandBuilder.buildCommand(
            qemuBinaryPath = engineStatus.binaryPath,
            profile = profile,
            paths = paths,
        )

        monitorThread = Thread {
            try {
                logWriter.appendLine("[ENGINE] Starting QEMU for ${profile.name} (${profile.soc.displayName})")
                logWriter.appendLine("[ENGINE] CMD: ${command.joinToString(" ")}")
                logWriter.flush()

                val pb = ProcessBuilder(command)
                    .directory(paths.runDir)
                    .redirectErrorStream(true)
                val env = pb.environment()
                val existingLd = env["LD_LIBRARY_PATH"].orEmpty()
                env["LD_LIBRARY_PATH"] = if (existingLd.isBlank()) {
                    engineStatus.nativeLibDir
                } else {
                    "${engineStatus.nativeLibDir}:$existingLd"
                }

                val proc = pb.start()
                qemuProcess = proc

                proc.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        logWriter.appendLine(line)
                        logWriter.flush()
                    }
                }
                val code = proc.waitFor()
                logWriter.appendLine("[ENGINE] QEMU exited with code $code")
                logWriter.flush()
            } catch (e: Exception) {
                runCatching {
                    logWriter.appendLine("[ENGINE] Process failure: ${e.message}")
                    logWriter.flush()
                }
            } finally {
                runCatching { logWriter.close() }
                qemuProcess = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.apply {
            name = "QemuSupervisor-${profile.id.take(8)}"
            start()
        }
    }

    private fun terminateProcess() {
        val proc = qemuProcess ?: return
        qemuProcess = null
        runCatching {
            proc.destroy()
            if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
            }
        }
        monitorThread?.interrupt()
        monitorThread = null
    }

    private fun startForegroundNotification(vmName: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MAUI Virtual Machine",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Active MediaTek MAUI QEMU virtual machine session"
        }
        manager.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, QemuVmService::class.java).setAction(ACTION_STOP_VM),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("MAUI VM Running")
            .setContentText("$vmName · QEMU ARMv5TEJ")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Power Off", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        terminateProcess()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "maui_vm_channel"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START_VM = "com.randomware.mauiemulator.action.START_VM"
        const val ACTION_STOP_VM = "com.randomware.mauiemulator.action.STOP_VM"
        const val EXTRA_PROFILE_JSON = "extra_profile_json"

        fun startVm(context: Context, profile: VmProfile) {
            val payload = Json.encodeToString(VmProfile.serializer(), profile)
            val intent = Intent(context, QemuVmService::class.java).apply {
                action = ACTION_START_VM
                putExtra(EXTRA_PROFILE_JSON, payload)
            }
            context.startForegroundService(intent)
        }

        fun stopVm(context: Context) {
            val intent = Intent(context, QemuVmService::class.java).apply {
                action = ACTION_STOP_VM
            }
            context.startService(intent)
        }
    }
}
