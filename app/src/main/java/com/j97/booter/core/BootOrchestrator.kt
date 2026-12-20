package com.j97.booter.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.SystemClock
import com.j97.booter.model.BootEvent
import com.j97.booter.model.BootState
import com.j97.booter.model.CacheStatus
import com.j97.booter.model.DetectedDevice
import com.j97.booter.model.DeviceMode
import com.j97.booter.model.PayloadStatus
import com.j97.booter.model.UiState
import com.j97.booter.model.UsbDeviceInfo
import com.j97.booter.service.BootForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private class BootAbort(message: String) : Exception(message)

/**
 * Boot state machine from appplan.md section 5. USB state is always restored
 * in a NonCancellable finally block, including on cancellation or failure.
 */
class BootOrchestrator(
    private val context: Context,
    private val nativeDir: File,
    private val appScope: CoroutineScope
) {
    val settingsStore = SettingsStore(context)
    private val payloadManager = PayloadManager(context)
    private val cacheManager = BootCacheManager(context)
    private val pidDir = File(context.cacheDir, "j97-pids").apply { mkdirs() }
    private val logsDir = File(context.filesDir, "logs").apply { mkdirs() }
    private val runner = J97BootRunner(nativeDir, pidDir)
    private val adbProbe = AdbProbe(File(context.filesDir, "adb-home"), nativeDir)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val bootLock = Any()
    private val logLock = Any()
    private val uiLogs = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val fileFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    var logWriter: BufferedWriter? = null
    private var bootJob: Job? = null
    @Volatile
    private var restartAfterCancel = false

    suspend fun refreshStatus(heavy: Boolean = false) = withContext(Dispatchers.IO) {
        if (_ui.value.bootState.isRunning) return@withContext
        val rootOk = RootShell.isRoot()
        val battery = readBatteryPct()
        val devices = runCatching { runner.listDevices() }.getOrDefault(emptyList())
        val best = bestDevice(devices)?.toDetected()
        val activeId = payloadManager.findActivePayloadId()
        val payloadStatus = if (heavy) payloadManager.verifyInstalled(activeId) else _ui.value.payloadStatus
        val cacheStatus = cacheManager.verifyInstalled()
        _ui.update {
            it.copy(
                rootOk = rootOk,
                batteryPct = battery,
                detectedDevice = best,
                payloadStatus = payloadStatus,
                cacheStatus = cacheStatus,
                activePayloadId = activeId
            )
        }
    }

    suspend fun importPayload(payloadUri: Uri, metaUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                appendLog("Import payloadu z SAF...")
                val status = payloadManager.importPayload(payloadUri, metaUri)
                val activeId = payloadManager.findActivePayloadId()
                _ui.update { it.copy(payloadStatus = status, activePayloadId = activeId) }
                if (status is PayloadStatus.Ok) {
                    appendLog("Payload zaimportowany i zweryfikowany: $activeId")
                    Result.success(Unit)
                } else {
                    val msg = (status as? PayloadStatus.Invalid)?.message ?: "Nieznany błąd weryfikacji"
                    appendLog("Import payloadu odrzucony: $msg")
                    Result.failure(PayloadVerificationException(msg))
                }
            } catch (t: Throwable) {
                val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                appendLog("Import payloadu nie powiódł się: $msg")
                Result.failure(t)
            }
        }

    suspend fun importBootCache(treeUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            appendLog("Import boot-cache z SAF (folder)...")
            val status = cacheManager.importTree(treeUri)
            _ui.update { it.copy(cacheStatus = status) }
            if (status is CacheStatus.Ok) {
                appendLog("boot-cache zaimportowany i zweryfikowany")
                Result.success(Unit)
            } else {
                val msg = (status as? CacheStatus.Invalid)?.message ?: "Nieprawidłowy boot-cache"
                appendLog("Import boot-cache odrzucony: $msg")
                Result.failure(java.io.IOException(msg))
            }
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            appendLog("Import boot-cache nie powiódł się: $msg")
            Result.failure(t)
        }
    }

    suspend fun updateSettings(newSettings: com.j97.booter.core.AppSettings) {
        settingsStore.update(newSettings)
        appendLog("Zapisano ustawienia")
    }

    fun startBoot() {
        synchronized(bootLock) {
            val current = _ui.value
            if (current.bootState != BootState.IDLE) return
            if (!current.canStart) {
                appendLog("Nie można wystartować: warunki wstępne nie są spełnione")
                return
            }
            _ui.update {
                it.copy(
                    bootState = BootState.PREFLIGHT,
                    progress = 0,
                    stageMessage = "Sprawdzanie warunków",
                    errorMessage = null,
                    awaitingDfuPrompt = false,
                    dfuPhase = "",
                    bootStartedAtElapsedMs = SystemClock.elapsedRealtime(),
                    elapsedMs = 0,
                    serial = null,
                    ibssExitCode = null,
                    logFilePath = null
                )
            }
            openLogFile()
            appendLog("=== Start bootowania Androida (payload ${_ui.value.activePayloadId}) ===")
            BootForegroundService.start(context)
            bootJob = appScope.launch { runBoot() }
        }
    }

    fun cancelBoot() {
        val job = synchronized(bootLock) {
            if (_ui.value.bootState.isRunning) {
                restartAfterCancel = false
                appendLog("Żądanie anulowania bootowania...")
                bootJob?.cancel()
                bootJob
            } else null
        }
        if (job == null) {
            appendLog("Brak aktywnego bootowania do anulowania")
        }
    }

    /**
     * "Zacznij od nowa" on the DFU screen: cancel the current attempt (the
     * finally block restores USB state), wait for it to finish, then reset and
     * run the boot flow again with fresh timers.
     */
    fun restartBoot() {
        val job = synchronized(bootLock) {
            if (!_ui.value.bootState.isRunning || restartAfterCancel) return
            restartAfterCancel = true
            appendLog("Żądanie rozpoczęcia od nowa — przerywam bieżącą próbę i przywracam USB")
            bootJob?.cancel()
            bootJob
        }
        if (job == null) return
        appScope.launch {
            job.join()
            val shouldRestart = synchronized(bootLock) {
                val restart = restartAfterCancel
                restartAfterCancel = false
                restart
            }
            if (shouldRestart) {
                reset()
                startBoot()
            }
        }
    }

    fun reset() {
        if (_ui.value.bootState.isRunning) return
        _ui.update {
            it.copy(
                bootState = BootState.IDLE,
                progress = 0,
                stageMessage = "",
                awaitingDfuPrompt = false,
                dfuPhase = "",
                errorMessage = null,
                bootStartedAtElapsedMs = null,
                elapsedMs = 0,
                serial = null,
                ibssExitCode = null,
                logFilePath = null
            )
        }
    }

    private suspend fun runBoot() {
        var guardClient: UsbGuardClient? = null
        var guardStarted = false
        var cancelled = false
        var failure: String? = null
        var success = false
        var restarting = false

        try {
            currentCoroutineContext().ensureActive()

            // ---------- PREFLIGHT ----------
            val rootOk = withContext(Dispatchers.IO) { RootShell.isRoot() }
            _ui.update { it.copy(rootOk = rootOk) }
            if (!rootOk) throw BootAbort("Brak uprawnień root (Magisk / KernelSU / APatch)")
            appendLog("Root OK")

            val battery = withContext(Dispatchers.IO) { readBatteryPct() }
            _ui.update { it.copy(batteryPct = battery) }
            if (battery < Constants.MIN_HOST_BATTERY_PCT) {
                throw BootAbort(
                    "Bateria telefonu $battery% jest poniżej progu " +
                        "${Constants.MIN_HOST_BATTERY_PCT}% — naładuj telefon przed bootowaniem"
                )
            }
            appendLog("Bateria OK: $battery%")

            val payloadId = withContext(Dispatchers.IO) { payloadManager.findActivePayloadId() }
            val payload = withContext(Dispatchers.IO) { payloadManager.resolveVerified(payloadId) }
            if (payload == null) {
                val status = withContext(Dispatchers.IO) { payloadManager.verifyInstalled(payloadId) }
                _ui.update { it.copy(payloadStatus = status, activePayloadId = payloadId) }
                val msg = (status as? PayloadStatus.Invalid)?.message ?: "payload nie jest zaimportowany"
                throw BootAbort("Payload ($payloadId) nie przeszedł weryfikacji: $msg")
            }
            _ui.update { it.copy(payloadStatus = PayloadStatus.Ok, activePayloadId = payloadId) }
            appendLog("Payload OK: $payloadId (MD5 + DTB compatible=apple,j97)")

            val cacheStatus = withContext(Dispatchers.IO) { cacheManager.verifyInstalled() }
            _ui.update { it.copy(cacheStatus = cacheStatus) }
            if (cacheStatus !is CacheStatus.Ok) {
                val msg = (cacheStatus as? CacheStatus.Invalid)?.message ?: "brak boot-cache"
                throw BootAbort("boot-cache nieprawidłowy: $msg")
            }
            appendLog("boot-cache OK: ${cacheManager.cacheDir.absolutePath}")

            val settings = settingsStore.current
            _ui.update { it.copy(progress = 5, stageMessage = "Warunki wstępne OK") }

            // ---------- ARM_USB_GUARD ----------
            currentCoroutineContext().ensureActive()
            _ui.update {
                it.copy(
                    bootState = BootState.ARM_USB_GUARD,
                    progress = 5,
                    stageMessage = "Uruchamianie izolacji USB",
                    awaitingDfuPrompt = false
                )
            }
            appendLog("Uruchamianie libusbguard.so (force-host=${settings.forceHost})")
            val client = UsbGuardClient(nativeDir, pidDir)
            guardClient = client
            client.start(
                parentPid = android.os.Process.myPid(),
                forceHost = settings.forceHost,
                allowVids = "05ac,18d1",
                onEvent = { event -> handleGuardEvent(event) },
                onLog = { line -> appendLog(line) }
            )
            guardStarted = true
            val ready = client.awaitReady(Constants.USB_GUARD_READY_TIMEOUT_MS)
                ?: throw BootAbort(
                    "libusbguard.so nie zgłosił guard_ready w ciągu 10 s" +
                        (client.lastError?.let { " ($it)" } ?: "")
                )
            appendLog(
                "USB guard uzbrojony: controller=${ready.controller}, path=${ready.path}, " +
                    "hal=${ready.halStopped.joinToString(",").ifEmpty { "brak" }}"
            )

            // ---------- WAIT_DFU / ENTER_DFU ----------
            currentCoroutineContext().ensureActive()
            _ui.update {
                it.copy(
                    bootState = BootState.WAIT_DFU,
                    progress = 10,
                    stageMessage = "Czekam na DFU — przytrzymaj Home + Power",
                    awaitingDfuPrompt = true
                )
            }
            appendLog("Oczekiwanie na urządzenie DFU (limit ${settings.waitDfuSec} s)")
            var deadline = SystemClock.elapsedRealtime() + settings.waitDfuSec * 1000L
            var location: String? = null
            var dfuAttempts = 0

            while (location == null) {
                currentCoroutineContext().ensureActive()
                val now = SystemClock.elapsedRealtime()
                val remaining = deadline - now
                if (remaining <= 0) {
                    throw BootAbort("Nie wykryto urządzenia DFU w ciągu ${settings.waitDfuSec} s")
                }
                val devices = withContext(Dispatchers.IO) {
                    runCatching { runner.listDevices() }.getOrDefault(emptyList())
                }
                val dfu = devices.firstOrNull { it.mode == DeviceMode.DFU }
                if (dfu != null) {
                    location = dfu.location
                    appendLog("Wykryto DFU: location=${dfu.location} vid=${dfu.vid} pid=${dfu.pid}")
                    _ui.update {
                        it.copy(
                            detectedDevice = dfu.toDetected(),
                            awaitingDfuPrompt = false,
                            dfuPhase = "",
                            progress = 20,
                            stageMessage = "Wykryto tryb DFU"
                        )
                    }
                    break
                }

                val recovery = devices.firstOrNull { it.mode == DeviceMode.RECOVERY }
                if (recovery != null) {
                    if (dfuAttempts >= 3) {
                        throw BootAbort("Urządzenie wielokrotnie wracało do Recovery zamiast DFU")
                    }
                    dfuAttempts++
                    _ui.update {
                        it.copy(
                            detectedDevice = recovery.toDetected(),
                            bootState = BootState.ENTER_DFU,
                            awaitingDfuPrompt = true,
                            progress = 12,
                            stageMessage = "Recovery wykryte — przechodzę do DFU"
                        )
                    }
                    appendLog(
                        "Wykryto Recovery (${recovery.location}) — uruchamiam dfu-enter " +
                            "(limit ${settings.waitDfuSec} s)"
                    )
                    logUsbDiagnostics("dfu-enter-start")
                    val result = withContext(Dispatchers.IO) {
                        runner.dfuEnter(
                            location = recovery.location,
                            waitSec = settings.waitDfuSec,
                            cacheDir = cacheManager.cacheDir,
                            onEvent = { event -> handleNativeEvent(event) },
                            onLog = { line -> appendLog(line) }
                        )
                    }
                    logUsbDiagnostics("dfu-enter-end")
                    if (result.exitCode != 0) {
                        val msg = result.lastError?.let {
                            "${it.msg} (kod ${it.code})"
                        } ?: "dfu-enter zakończony kodem ${result.exitCode ?: "timeout"}"
                        throw BootAbort("dfu-enter nie powiódł się: $msg")
                    }
                    appendLog("dfu-enter zakończony sukcesem — sprawdzam DFU")
                    deadline = maxOf(deadline, SystemClock.elapsedRealtime() + 15_000L)
                    continue
                }

                _ui.update {
                    it.copy(
                        detectedDevice = bestDevice(devices)?.toDetected(),
                        bootState = BootState.WAIT_DFU,
                        awaitingDfuPrompt = true,
                        dfuPhase = "",
                        stageMessage =
                            "Podłącz iPada kablem OTG do telefonu — aplikacja poprowadzi Cię " +
                                "przez wejście w DFU"
                    )
                }
                delay(minOf(Constants.PROBE_INTERVAL_MS, remaining.coerceAtLeast(100L)))
            }

            // ---------- RUN_IBSS ----------
            currentCoroutineContext().ensureActive()
            val loc = location ?: throw BootAbort("Brak location DFU")
            _ui.update {
                it.copy(
                    bootState = BootState.RUN_IBSS,
                    progress = 25,
                    stageMessage = "Wysyłanie m1n1 (ibss)",
                    awaitingDfuPrompt = false
                )
            }
            appendLog("Uruchamianie run-ibss: location=$loc")
            val bootargs = settings.bootargs.ifBlank { payload.meta.bootargs }
            val ibssResult = withContext(Dispatchers.IO) {
                runner.runIbss(
                    location = loc,
                    cacheDir = cacheManager.cacheDir,
                    kernel = payload.kernel,
                    dtb = payload.dtb,
                    initramfs = payload.ramdisk,
                    bootargs = bootargs,
                    timeoutSec = settings.ibssSec,
                    onEvent = { event -> handleNativeEvent(event) },
                    onLog = { line -> appendLog(line) }
                )
            }
            val ibssCode = ibssResult.exitCode
            _ui.update { it.copy(ibssExitCode = ibssCode) }
            appendLog("run-ibss zakończony kodem ${ibssCode ?: "brak (timeout)"}")
            var ibssProblem: String? = null
            if (ibssCode != 0 && ibssCode != 11) {
                val msg = ibssResult.lastError?.let {
                    "${it.msg} (kod ${it.code})"
                } ?: ibssResult.lastDone?.let {
                    "${it.msg} (kod ${it.code})"
                } ?: "run-ibss zakończony kodem ${ibssCode ?: "timeout"}"
                ibssProblem = msg
                appendLog(
                    "run-ibss zgłosił problem: $msg — i tak sprawdzam ADB przez " +
                        "${settings.waitAdbSec} s"
                )
            } else if (ibssCode == Constants.TOLERATED_NO_LINUX_CODE) {
                appendLog("Kod 11 tolerowany: m1n1 wysłany, czekam na ADB")
            }

            // ---------- WAIT_ADB ----------
            currentCoroutineContext().ensureActive()
            _ui.update {
                it.copy(
                    bootState = BootState.WAIT_ADB,
                    progress = 99,
                    stageMessage = "Czekam na ADB (device:j97)"
                )
            }
            appendLog("Oczekiwanie na ADB device:j97 (limit ${settings.waitAdbSec} s)")
            val serial = withContext(Dispatchers.IO) {
                adbProbe.waitForAdb(settings.waitAdbSec)
            }
            if (serial == null) {
                val suffix = ibssProblem?.let { ": $it" } ?: ""
                throw BootAbort(
                    "Nie wykryto ADB device:j97 w ciągu ${settings.waitAdbSec} s$suffix"
                )
            }
            appendLog("Wykryto ADB: serial=$serial")
            _ui.update {
                it.copy(
                    serial = serial,
                    detectedDevice = DetectedDevice("usb", DeviceMode.ADB, "18d1", "????", serial)
                )
            }

            // ---------- WAIT_BOOT_COMPLETED ----------
            currentCoroutineContext().ensureActive()
            _ui.update {
                it.copy(
                    bootState = BootState.WAIT_BOOT_COMPLETED,
                    progress = 99,
                    stageMessage = "Czekam na sys.boot_completed=1"
                )
            }
            appendLog("Oczekiwanie na ${Constants.BOOT_COMPLETED_PROP}=1 (limit ${settings.waitBootSec} s)")
            val booted = withContext(Dispatchers.IO) {
                adbProbe.waitForBootCompleted(serial, settings.waitBootSec)
            }
            if (!booted) {
                throw BootAbort(
                    "${Constants.BOOT_COMPLETED_PROP} != 1 w ciągu ${settings.waitBootSec} s"
                )
            }
            appendLog("sys.boot_completed=1 — Android uruchomiony na iPadzie")
            _ui.update { it.copy(progress = 100, stageMessage = "Android uruchomiony") }
            success = true
        } catch (_: CancellationException) {
            cancelled = true
            if (restartAfterCancel) {
                restarting = true
                appendLog("Próba przerwana na żądanie restartu — kończę i uruchamiam od nowa")
            } else {
                appendLog("Bootowanie anulowane przez użytkownika")
            }
        } catch (e: BootAbort) {
            failure = e.message ?: "Błąd bootowania"
            appendLog("BŁĄD: $failure")
        } catch (t: Throwable) {
            failure = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            appendLog("BŁĄD: $failure")
        } finally {
            withContext(NonCancellable) {
                // ---------- RESTORE_USB (always) ----------
                _ui.update {
                    it.copy(
                        bootState = BootState.RESTORE_USB,
                        stageMessage = "Przywracanie USB",
                        awaitingDfuPrompt = false
                    )
                }
                if (guardStarted && guardClient != null) {
                    appendLog("Zatrzymywanie libusbguard.so (STOP → guard_restored)")
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { guardClient.stopAndWait(Constants.USB_GUARD_RESTORE_TIMEOUT_MS) }
                            .getOrDefault(false)
                    }
                    if (ok) {
                        appendLog("USB przywrócone (guard_restored ok)")
                    } else {
                        appendLog("Uwaga: brak potwierdzenia guard_restored; proces zatrzymany awaryjnie")
                    }
                }
                try {
                    withContext(Dispatchers.IO) { adbProbe.killServer() }
                } catch (t: Throwable) {
                    appendLog("adb kill-server: ${t.message ?: t.javaClass.simpleName}")
                }

                val finalState = when {
                    restarting -> BootState.IDLE
                    cancelled -> BootState.CANCELLED
                    failure != null -> BootState.FAILED
                    success -> BootState.DONE
                    else -> BootState.FAILED
                }
                val elapsed = _ui.value.bootStartedAtElapsedMs?.let { started ->
                    (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
                } ?: 0L
                val finalError = when (finalState) {
                    BootState.FAILED -> failure ?: "Nieznany błąd"
                    BootState.CANCELLED -> "Anulowano przez użytkownika"
                    else -> null
                }
                _ui.update {
                    it.copy(
                        bootState = finalState,
                        progress = when (finalState) {
                            BootState.DONE -> 100
                            BootState.IDLE -> 0
                            else -> it.progress
                        },
                        stageMessage = when (finalState) {
                            BootState.DONE -> "Android uruchomiony"
                            BootState.CANCELLED -> "Anulowano"
                            BootState.IDLE -> ""
                            else -> "Bootowanie nie powiodło się"
                        },
                        awaitingDfuPrompt = false,
                        dfuPhase = "",
                        errorMessage = finalError,
                        elapsedMs = elapsed
                    )
                }
                appendLog(
                    "=== Zakończono: ${finalState.title}" +
                        (failure?.let { " — $it" } ?: "") + " ==="
                )
                closeLogFile()
                synchronized(bootLock) { bootJob = null }
            }
        }
    }

    /**
     * Host-side USB evidence around a DFU-entry attempt: Type-C roles plus the
     * recent kernel USB log. On this Exynos phone writing `host` to
     * `data_role` fails EPERM, so the app cannot force the role; these lines
     * show whether the port dropped host/VBUS on reset or whether the boot
     * ROM DFU (05ac:1227) was ever seen by the kernel.
     */
    private suspend fun logUsbDiagnostics(tag: String) {
        val lines = withContext(Dispatchers.IO) {
            runCatching {
                RootShell.exec(
                    "for f in /sys/class/typec/port*/data_role /sys/class/typec/port*/power_role; " +
                        "do [ -r \"\$f\" ] && printf '%s=' \"\$f\" && cat \"\$f\"; done; " +
                        "dmesg 2>/dev/null | grep -iE 'usb|typec|dwc3|xhci|05ac|1227|1281' | tail -n 40"
                ).out
            }.getOrDefault(emptyList())
        }
        if (lines.isEmpty()) {
            appendLog("[$tag] diagnostyka USB: brak danych")
        } else {
            lines.forEach { appendLog("[$tag] $it") }
        }
    }

    private fun handleGuardEvent(event: BootEvent) {
        when (event) {
            is BootEvent.GuardReady -> appendLog(
                "guard_ready: controller=${event.controller}, path=${event.path}, " +
                    "authorized_default=${event.authorizedDefault}, " +
                    "hal_stopped=${event.halStopped.joinToString(",")}"
            )
            is BootEvent.GuardRestored -> appendLog("guard_restored: ok=${event.ok}")
            is BootEvent.GuardError -> appendLog("usbguard: ${event.code}: ${event.msg}")
            is BootEvent.UsbAuthorized -> appendLog(
                "USB autoryzowane: ${event.dev} (${event.vid}:${event.pid})"
            )
            else -> handleNativeEvent(event)
        }
    }

    private fun handleNativeEvent(event: BootEvent) {
        when (event) {
            is BootEvent.Stage -> {
                val phase = if (event.name.startsWith("dfu_") || event.name == "enter_dfu") {
                    event.name
                } else {
                    ""
                }
                _ui.update {
                    it.copy(
                        progress = event.progress.coerceIn(0, 100),
                        stageMessage = event.msg.ifBlank { event.name },
                        dfuPhase = phase.ifEmpty { it.dfuPhase }
                    )
                }
                appendLog("[${event.name}] ${event.progress}% — ${event.msg}")
            }
            is BootEvent.Done -> appendLog("[done] code=${event.code} — ${event.msg}")
            is BootEvent.Error -> appendLog("[error] code=${event.code} — ${event.msg}")
            is BootEvent.GuardReady, is BootEvent.GuardRestored,
            is BootEvent.GuardError, is BootEvent.UsbAuthorized -> handleGuardEvent(event)
            is BootEvent.Unknown -> appendLog("Zdarzenie: ${event.event}")
        }
    }

    private fun appendLog(raw: String) {
        val now = System.currentTimeMillis()
        val uiLine = "[${timeFormat.format(Date(now))}] $raw"
        val fileLine = "${fileFormat.format(Date(now))} $raw"
        synchronized(logLock) {
            uiLogs.addLast(uiLine)
            while (uiLogs.size > Constants.MAX_UI_LOG_LINES) uiLogs.removeFirst()
            val snapshot = uiLogs.toList()
            try {
                logWriter?.let {
                    it.write(fileLine)
                    it.newLine()
                    it.flush()
                }
            } catch (_: Throwable) {
            }
            _ui.update { it.copy(logs = snapshot) }
        }
    }

    private fun openLogFile() {
        synchronized(logLock) {
            closeLogFileLocked()
            logsDir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            var file = File(logsDir, "boot-$stamp.log")
            var suffix = 1
            while (file.exists()) {
                file = File(logsDir, "boot-$stamp-${suffix++}.log")
            }
            try {
                logWriter = BufferedWriter(FileWriter(file, true))
            } catch (_: Throwable) {
                logWriter = null
            }
            _ui.update { it.copy(logFilePath = file.absolutePath) }
        }
    }

    private fun closeLogFile() {
        synchronized(logLock) { closeLogFileLocked() }
    }

    private fun closeLogFileLocked() {
        try {
            logWriter?.flush()
            logWriter?.close()
        } catch (_: Throwable) {
        }
        logWriter = null
    }

    private fun readBatteryPct(): Int {
        return try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (prop in 0..100) return prop
            val intent = context.registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) {
                ((level * 100f) / scale).roundToInt().coerceIn(0, 100)
            } else {
                0
            }
        } catch (_: Throwable) {
            0
        }
    }

    private fun bestDevice(devices: List<UsbDeviceInfo>): UsbDeviceInfo? =
        devices.firstOrNull { it.mode == DeviceMode.DFU }
            ?: devices.firstOrNull { it.mode == DeviceMode.RECOVERY }
            ?: devices.firstOrNull { it.mode == DeviceMode.ADB }
}
