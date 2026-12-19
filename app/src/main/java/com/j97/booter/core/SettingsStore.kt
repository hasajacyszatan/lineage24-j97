package com.j97.booter.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class AppSettings(
    val bootargs: String = Constants.DEFAULT_BOOTARGS,
    val forceHost: String = FORCE_HOST_AUTO,
    val waitDfuSec: Int = Constants.TIMEOUT_WAIT_DFU_SEC,
    val ibssSec: Int = Constants.TIMEOUT_IBSS_SEC,
    val waitAdbSec: Int = Constants.TIMEOUT_WAIT_ADB_SEC,
    val waitBootSec: Int = Constants.TIMEOUT_WAIT_BOOT_SEC
) {
    fun sanitized(): AppSettings {
        val cleanBootargs = bootargs.trim().ifEmpty { Constants.DEFAULT_BOOTARGS }
        val cleanHost = forceHost.takeIf { it in FORCE_HOST_VALUES } ?: FORCE_HOST_AUTO
        return copy(
            bootargs = cleanBootargs,
            forceHost = cleanHost,
            waitDfuSec = waitDfuSec.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC),
            ibssSec = ibssSec.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC),
            waitAdbSec = waitAdbSec.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC),
            waitBootSec = waitBootSec.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC)
        )
    }

    fun toJson(): String = JSONObject().apply {
        put("bootargs", bootargs)
        put("force_host", forceHost)
        put("wait_dfu_sec", waitDfuSec)
        put("ibss_sec", ibssSec)
        put("wait_adb_sec", waitAdbSec)
        put("wait_boot_sec", waitBootSec)
    }.toString(2)

    companion object {
        const val FORCE_HOST_AUTO = "auto"
        const val FORCE_HOST_TYPEC = "typec"
        const val FORCE_HOST_DWC3 = "dwc3"
        const val FORCE_HOST_NONE = "none"
        val FORCE_HOST_VALUES = listOf(
            FORCE_HOST_AUTO, FORCE_HOST_TYPEC, FORCE_HOST_DWC3, FORCE_HOST_NONE
        )
        const val MIN_TIMEOUT_SEC = 10
        const val MAX_TIMEOUT_SEC = 600

        fun fromJson(text: String): AppSettings {
            val o = JSONObject(text)
            return AppSettings(
                bootargs = o.optString("bootargs", Constants.DEFAULT_BOOTARGS),
                forceHost = o.optString("force_host", FORCE_HOST_AUTO),
                waitDfuSec = o.optInt("wait_dfu_sec", Constants.TIMEOUT_WAIT_DFU_SEC),
                ibssSec = o.optInt("ibss_sec", Constants.TIMEOUT_IBSS_SEC),
                waitAdbSec = o.optInt("wait_adb_sec", Constants.TIMEOUT_WAIT_ADB_SEC),
                waitBootSec = o.optInt("wait_boot_sec", Constants.TIMEOUT_WAIT_BOOT_SEC)
            ).sanitized()
        }
    }
}

class SettingsStore(context: Context) {
    private val file = File(context.filesDir, "settings.json")
    private val _settings = MutableStateFlow(load())

    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    val current: AppSettings get() = _settings.value

    private fun load(): AppSettings {
        if (!file.isFile) return AppSettings()
        return try {
            AppSettings.fromJson(file.readText())
        } catch (_: Throwable) {
            AppSettings()
        }
    }

    suspend fun update(newSettings: AppSettings) = withContext(Dispatchers.IO) {
        val clean = newSettings.sanitized()
        file.parentFile?.mkdirs()
        file.writeText(clean.toJson())
        _settings.value = clean
    }

    fun resetToDefaults(): AppSettings = AppSettings()
}
