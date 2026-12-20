package com.j97.booter.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AdbProbe drives libadb.so (serverless host ADB over raw usbfs) through the
 * root shell. It never touches TCP port 5037.
 */
class AdbProbe(
    private val adbHome: File,
    nativeDir: File
) {
    private val exe: String = File(nativeDir, "libadb.so").absolutePath

    init {
        runCatching { adbHome.mkdirs() }
    }

    private fun adbCommand(vararg args: String): String = buildString {
        append("ADB_SERVER_SOCKET=").append(RootProcess.shellQuote(Constants.ADB_SOCKET)).append(' ')
        append("HOME=").append(RootProcess.shellQuote(adbHome.absolutePath)).append(' ')
        // Avoid toybox `env` (the APK path contains "==", parsed as an assignment).
        append("exec ").append(RootProcess.shellQuote(exe))
        for (arg in args) {
            append(' ').append(RootProcess.shellQuote(arg))
        }
    }

    private fun runAdb(vararg args: String) = try {
        RootShell.exec(adbCommand(*args))
    } catch (_: Throwable) {
        null
    }

    /** Parses `devices -l` and returns (serial, rest-of-line) for online j97. */
    fun parseOnlineJ97(lines: List<String>): Pair<String, String>? {
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val serial = line.substring(0, tab).trim()
            val rest = line.substring(tab + 1).trim()
            if (serial.isEmpty()) continue
            val tokens = rest.split(Regex("\\s+"))
            if (tokens.firstOrNull() != "device") continue
            if (Constants.ADB_DEVICE_MARKER !in tokens) continue
            return serial to rest
        }
        return null
    }

    suspend fun waitForAdb(timeoutSec: Int): String? = withContext(Dispatchers.IO) {
        val deadline = System.nanoTime() + timeoutSec.coerceAtLeast(1) * 1_000_000_000L
        while (currentCoroutineContext().isActive) {
            val result = runAdb("-L", Constants.ADB_SOCKET, "devices", "-l")
            if (result != null) {
                val hit = parseOnlineJ97(result.out)
                if (hit != null) return@withContext hit.first
            }
            val remainingMs = (deadline - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0) break
            delay(minOf(Constants.PROBE_INTERVAL_MS, remainingMs))
        }
        null
    }

    suspend fun waitForBootCompleted(serial: String, timeoutSec: Int): Boolean =
        withContext(Dispatchers.IO) {
            val deadline = System.nanoTime() + timeoutSec.coerceAtLeast(1) * 1_000_000_000L
            while (currentCoroutineContext().isActive) {
                val result = runAdb(
                    "-L", Constants.ADB_SOCKET,
                    "-s", serial,
                    "shell", "getprop", Constants.BOOT_COMPLETED_PROP
                )
                if (result != null) {
                    val value = result.out.joinToString("\n")
                        .replace("\r", "")
                        .trim()
                    if (value == "1") return@withContext true
                }
                val remainingMs = (deadline - System.nanoTime()) / 1_000_000L
                if (remainingMs <= 0) break
                delay(minOf(Constants.PROBE_INTERVAL_MS, remainingMs))
            }
            false
        }

    fun killServer() {
        runAdb("-L", Constants.ADB_SOCKET, "kill-server")
    }
}
