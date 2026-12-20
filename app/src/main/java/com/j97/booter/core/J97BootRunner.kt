package com.j97.booter.core

import com.j97.booter.model.BootEvent
import com.j97.booter.model.NativeJson
import com.j97.booter.model.UsbDeviceInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

data class NativeRunResult(
    val exitCode: Int?,
    val lastError: BootEvent.Error?,
    val lastDone: BootEvent.Done?
)

class J97BootRunner(
    nativeDir: File,
    pidDir: File
) {
    private val exe: String = File(nativeDir, "libj97boot.so").absolutePath
    private val rootProcess = RootProcess(pidDir)

    suspend fun listDevices(): List<UsbDeviceInfo> = withContext(Dispatchers.IO) {
        val result = runCatching {
            RootShell.exec("${RootProcess.shellQuote(exe)} devices --json")
        }.getOrNull()
            ?: return@withContext emptyList()
        val jsonLine = result.out.lastOrNull { it.trimStart().startsWith("{") }
            ?: result.out.joinToString("\n")
        NativeJson.parseDevices(jsonLine)
    }

    suspend fun dfuEnter(
        location: String,
        waitSec: Int,
        cacheDir: File,
        onEvent: (BootEvent) -> Unit,
        onLog: (String) -> Unit
    ): NativeRunResult = runStreaming(
        args = listOf(
            "dfu-enter",
            "--location", location,
            "--wait", waitSec.toString(),
            "--cache", cacheDir.absolutePath
        ),
        hardTimeoutMs = (waitSec.coerceAtLeast(1) + 15) * 1000L,
        onEvent = onEvent,
        onLog = onLog
    )

    suspend fun runIbss(
        location: String,
        cacheDir: File,
        kernel: File,
        dtb: File,
        initramfs: File,
        bootargs: String,
        timeoutSec: Int,
        onEvent: (BootEvent) -> Unit,
        onLog: (String) -> Unit
    ): NativeRunResult = runStreaming(
        args = listOf(
            "run-ibss",
            "--location", location,
            "--cache", cacheDir.absolutePath,
            "--kernel", kernel.absolutePath,
            "--dtb", dtb.absolutePath,
            "--initramfs", initramfs.absolutePath,
            "--bootargs", bootargs,
            "--timeout", timeoutSec.toString()
        ),
        hardTimeoutMs = (timeoutSec.coerceAtLeast(1) + 45) * 1000L,
        onEvent = onEvent,
        onLog = onLog
    )

    private suspend fun runStreaming(
        args: List<String>,
        hardTimeoutMs: Long,
        onEvent: (BootEvent) -> Unit,
        onLog: (String) -> Unit
    ): NativeRunResult = withContext(Dispatchers.IO) {
        val lock = Any()
        var lastError: BootEvent.Error? = null
        var lastDone: BootEvent.Done? = null

        val handle = rootProcess.start(
            label = "j97boot",
            exe = exe,
            args = args,
            onStdout = { raw ->
                val line = raw.trim()
                if (line.isNotEmpty()) {
                    val event = NativeJson.parseBootEvent(line)
                    if (event == null) {
                        onLog("[j97boot] $line")
                    } else {
                        when (event) {
                            is BootEvent.Error -> synchronized(lock) { lastError = event }
                            is BootEvent.Done -> synchronized(lock) { lastDone = event }
                            else -> Unit
                        }
                        try {
                            onEvent(event)
                        } catch (_: Throwable) {
                        }
                    }
                }
            },
            onStderr = { raw ->
                val line = raw.trim()
                if (line.isNotEmpty()) onLog("[j97boot!] $line")
            }
        )

        val deadline = System.nanoTime() + hardTimeoutMs * 1_000_000L
        var timedOut = false
        try {
            while (handle.isAlive) {
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("run-ibss/dfu-enter anulowane")
                }
                if (System.nanoTime() >= deadline) {
                    timedOut = true
                    onLog("[j97boot] przekroczono limit czasu procesu — zatrzymuję")
                    break
                }
                delay(50)
            }
        } finally {
            if (handle.isAlive) {
                onLog("[j97boot] zatrzymywanie procesu")
                handle.signal("TERM")
                if (!handle.awaitExit(1500)) {
                    handle.signal("KILL")
                    handle.awaitExit(500)
                }
                handle.closeStdin()
            }
            handle.awaitReaders(500)
            handle.cleanup()
        }

        val exitCode = if (timedOut) null else handle.exitCode()
        synchronized(lock) {
            NativeRunResult(exitCode, lastError, lastDone)
        }
    }
}
