package com.j97.booter.core

import com.j97.booter.model.BootEvent
import com.j97.booter.model.NativeJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Controls one libusbguard.so daemon. The daemon always restores USB state
 * from its own signal/EOF handlers; this client explicitly sends STOP, waits
 * for guard_restored, then escalates to SIGTERM and SIGKILL if necessary.
 */
class UsbGuardClient(
    nativeDir: File,
    pidDir: File
) {
    private val exe: String = File(nativeDir, "libusbguard.so").absolutePath
    private val rootProcess = RootProcess(pidDir)

    private val lock = Any()
    private val readyLatch = CountDownLatch(1)
    private val restoredLatch = CountDownLatch(1)

    @Volatile
    private var readyEvent: BootEvent.GuardReady? = null

    @Volatile
    private var restoredOk: Boolean? = null

    @Volatile
    private var lastErrorText: String? = null

    @Volatile
    private var handle: RootProcess.Handle? = null

    val lastError: String?
        get() = lastErrorText

    fun start(
        parentPid: Int,
        forceHost: String,
        allowVids: String,
        onEvent: (BootEvent) -> Unit,
        onLog: (String) -> Unit
    ) {
        val h = rootProcess.start(
            label = "usbguard",
            exe = exe,
            args = listOf(
                "--parent-pid", parentPid.toString(),
                "--allow-vids", allowVids,
                "--force-host", forceHost
            ),
            onStdout = { raw ->
                val line = raw.trim()
                if (line.isEmpty()) return@start
                val event = NativeJson.parseBootEvent(line)
                if (event == null) {
                    onLog("[usbguard] $line")
                } else {
                    when (event) {
                        is BootEvent.GuardReady -> {
                            synchronized(lock) { readyEvent = event }
                            readyLatch.countDown()
                        }
                        is BootEvent.GuardRestored -> {
                            synchronized(lock) { restoredOk = event.ok }
                            restoredLatch.countDown()
                        }
                        is BootEvent.GuardError -> {
                            synchronized(lock) {
                                lastErrorText = "${event.code}: ${event.msg}"
                            }
                        }
                        else -> Unit
                    }
                    try {
                        onEvent(event)
                    } catch (_: Throwable) {
                    }
                }
            },
            onStderr = { raw ->
                val line = raw.trim()
                if (line.isNotEmpty()) onLog("[usbguard!] $line")
            }
        )
        handle = h
    }

    suspend fun awaitReady(timeoutMs: Long): BootEvent.GuardReady? =
        withContext(Dispatchers.IO) {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (System.nanoTime() < deadline) {
                if (!currentCoroutineContext().isActive) {
                    throw CancellationException("awaitReady anulowane")
                }
                if (readyLatch.count == 0L) {
                    return@withContext synchronized(lock) { readyEvent }
                }
                val h = handle ?: return@withContext null
                if (!h.isAlive) {
                    // One last chance: stdout reader may still be draining.
                    readyLatch.await(200, TimeUnit.MILLISECONDS)
                    return@withContext synchronized(lock) { readyEvent }
                }
                try {
                    if (readyLatch.await(50, TimeUnit.MILLISECONDS)) {
                        return@withContext synchronized(lock) { readyEvent }
                    }
                } catch (_: InterruptedException) {
                    throw CancellationException("awaitReady przerwane")
                }
            }
            synchronized(lock) { readyEvent }
        }

    /**
     * Sends STOP, waits up to timeoutMs for guard_restored, then escalates:
     * SIGTERM -> up to 2 s -> SIGKILL. Returns true when guard_restored {ok:true}.
     */
    suspend fun stopAndWait(timeoutMs: Long = Constants.USB_GUARD_RESTORE_TIMEOUT_MS): Boolean =
        withContext(Dispatchers.IO) {
            val h = handle ?: return@withContext true
            h.writeLine("STOP")

            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (System.nanoTime() < deadline) {
                if (restoredLatch.count == 0L && !h.isAlive) break
                if (restoredLatch.count == 0L) break
                try {
                    if (restoredLatch.await(50, TimeUnit.MILLISECONDS)) break
                } catch (_: InterruptedException) {
                    break
                }
            }

            if (restoredLatch.count > 0L) {
                h.signal("TERM")
                val termDeadline = System.nanoTime() + 2_000_000_000L
                while (System.nanoTime() < termDeadline) {
                    if (restoredLatch.count == 0L || !h.isAlive) break
                    try {
                        if (restoredLatch.await(50, TimeUnit.MILLISECONDS)) break
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }

            if (h.isAlive && restoredLatch.count > 0L) {
                h.signal("KILL")
                h.awaitExit(500)
            }
            h.closeStdin()
            h.awaitReaders(500)
            h.cleanup()
            handle = null

            val restored = restoredLatch.count == 0L
            val ok = synchronized(lock) { restoredOk }
            restored && ok == true
        }
}
