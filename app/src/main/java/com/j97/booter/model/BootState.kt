package com.j97.booter.model

import com.j97.booter.core.Constants

enum class BootState(val title: String) {
    IDLE("Gotowy"),
    PREFLIGHT("Sprawdzanie warunków"),
    ARM_USB_GUARD("Izolacja USB"),
    WAIT_DFU("Oczekiwanie na DFU"),
    ENTER_DFU("Wejście w DFU"),
    RUN_IBSS("Uruchamianie m1n1 (ibss)"),
    WAIT_ADB("Oczekiwanie na ADB"),
    WAIT_BOOT_COMPLETED("Oczekiwanie na system"),
    RESTORE_USB("Przywracanie USB"),
    DONE("Uruchomiono"),
    FAILED("Błąd"),
    CANCELLED("Anulowano");

    val isRunning: Boolean
        get() = this != IDLE && this != DONE && this != FAILED && this != CANCELLED

    val isTerminal: Boolean
        get() = this == DONE || this == FAILED || this == CANCELLED
}

sealed interface PayloadStatus {
    data object Missing : PayloadStatus
    data object Ok : PayloadStatus
    data class Invalid(val message: String) : PayloadStatus
}

sealed interface CacheStatus {
    data object Missing : CacheStatus
    data object Ok : CacheStatus
    data class Invalid(val message: String) : CacheStatus
}

data class UiState(
    val bootState: BootState = BootState.IDLE,
    val progress: Int = 0,
    val stageMessage: String = "",
    val logs: List<String> = emptyList(),
    val rootOk: Boolean = false,
    val batteryPct: Int = 0,
    val payloadStatus: PayloadStatus = PayloadStatus.Missing,
    val cacheStatus: CacheStatus = CacheStatus.Missing,
    val detectedDevice: DetectedDevice? = null,
    val awaitingDfuPrompt: Boolean = false,
    val dfuPhase: String = "",
    val errorMessage: String? = null,
    val bootStartedAtElapsedMs: Long? = null,
    val elapsedMs: Long = 0,
    val serial: String? = null,
    val ibssExitCode: Int? = null,
    val logFilePath: String? = null,
    val activePayloadId: String = Constants.DEFAULT_PAYLOAD_ID
) {
    val payloadOk: Boolean get() = payloadStatus is PayloadStatus.Ok
    val cacheOk: Boolean get() = cacheStatus is CacheStatus.Ok
    val batteryOk: Boolean get() = batteryPct >= Constants.MIN_HOST_BATTERY_PCT
    val canStart: Boolean
        get() = bootState == BootState.IDLE && rootOk && batteryOk && payloadOk && cacheOk
}
