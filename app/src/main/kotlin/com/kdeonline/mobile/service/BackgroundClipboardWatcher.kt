package com.kdeonline.mobile.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional KDE Connect-style unattended background clipboard trigger.
 * Completely inert (zero CPU) unless the user explicitly grants BOTH
 * READ_LOGS and SYSTEM_ALERT_WINDOW via ADB.
 */
class BackgroundClipboardWatcher(
    private val context: Context,
    private val onClipboardBlockedEvent: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null

    fun hasPermissions(): Boolean = hasReadLogs(context) && Settings.canDrawOverlays(context)

    fun startIfPermitted() {
        if (!hasPermissions() || !running.compareAndSet(false, true)) return
        worker = Thread({
            var process: Process? = null
            try {
                process = Runtime.getRuntime().exec(arrayOf("logcat", "-T", "1", "ClipboardService:E", "*:S"))
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var lastTrigger = 0L
                    while (running.get()) {
                        val line = reader.readLine() ?: break
                        if (line.contains("Denying clipboard access to ${context.packageName}")) {
                            val now = System.currentTimeMillis()
                            if (now - lastTrigger > 1200L) {
                                lastTrigger = now
                                onClipboardBlockedEvent()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Silent fallback if OEM blocks logcat access
            } finally {
                process?.destroy()
                running.set(false)
            }
        }, "kdeonline-clip-watcher").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        worker?.interrupt()
        worker = null
    }

    companion object {
        fun hasReadLogs(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_LOGS) ==
                PackageManager.PERMISSION_GRANTED
    }
}

