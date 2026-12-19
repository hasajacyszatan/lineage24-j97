package com.j97.booter.model

import com.j97.booter.core.Constants
import org.json.JSONArray
import org.json.JSONObject

enum class DeviceMode {
    NONE, DFU, RECOVERY, ADB;
}

data class DetectedDevice(
    val location: String,
    val mode: DeviceMode,
    val vid: String,
    val pid: String,
    val serial: String? = null
) {
    val label: String
        get() = when (mode) {
            DeviceMode.DFU -> "DFU"
            DeviceMode.RECOVERY -> "Recovery"
            DeviceMode.ADB -> "ADB j97"
            DeviceMode.NONE -> "Brak"
        }
}

data class UsbDeviceInfo(
    val location: String,
    val mode: DeviceMode,
    val vid: String,
    val pid: String,
    val serial: String? = null
) {
    fun toDetected(): DetectedDevice = DetectedDevice(location, mode, vid, pid, serial)
}

sealed interface BootEvent {
    data class Stage(val name: String, val progress: Int, val msg: String) : BootEvent
    data class Done(val code: Int, val msg: String) : BootEvent
    data class Error(val code: Int, val msg: String) : BootEvent
    data class GuardReady(
        val controller: String,
        val path: String,
        val halStopped: List<String>,
        val authorizedDefault: Boolean
    ) : BootEvent

    data class GuardRestored(val ok: Boolean) : BootEvent
    data class GuardError(val code: String, val msg: String) : BootEvent
    data class UsbAuthorized(val dev: String, val vid: String, val pid: String) : BootEvent
    data class Unknown(val event: String) : BootEvent
}

object NativeJson {
    fun parseBootEvent(line: String): BootEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        val obj = try {
            JSONObject(trimmed)
        } catch (_: Throwable) {
            return null
        }
        val event = obj.optString("event", "")
        return when (event) {
            "stage" -> BootEvent.Stage(
                name = obj.optString("name", ""),
                progress = obj.optInt("progress", 0),
                msg = obj.optString("msg", "")
            )
            "done" -> BootEvent.Done(
                code = obj.optInt("code", 0),
                msg = obj.optString("msg", "")
            )
            "error" -> BootEvent.Error(
                code = obj.optInt("code", 1),
                msg = obj.optString("msg", "")
            )
            "guard_ready" -> {
                val hal = mutableListOf<String>()
                val arr = obj.optJSONArray("hal_stopped")
                if (arr != null) {
                    for (i in 0 until arr.length()) hal.add(arr.optString(i))
                }
                BootEvent.GuardReady(
                    controller = obj.optString("controller", "unknown"),
                    path = obj.optString("path", ""),
                    halStopped = hal,
                    authorizedDefault = obj.optBoolean("authorized_default", false)
                )
            }
            "guard_restored" -> BootEvent.GuardRestored(obj.optBoolean("ok", false))
            "guard_error" -> BootEvent.GuardError(
                code = obj.optString("code", ""),
                msg = obj.optString("msg", "")
            )
            "usb_authorized" -> BootEvent.UsbAuthorized(
                dev = obj.optString("dev", ""),
                vid = obj.optString("vid", ""),
                pid = obj.optString("pid", "")
            )
            "" -> null
            else -> BootEvent.Unknown(event)
        }
    }

    fun parseDevices(json: String): List<UsbDeviceInfo> {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = try {
            val start = trimmed.indexOf('{')
            if (start < 0) return emptyList()
            JSONObject(trimmed.substring(start))
        } catch (_: Throwable) {
            return emptyList()
        }
        val arr: JSONArray = root.optJSONArray("devices") ?: return emptyList()
        val out = mutableListOf<UsbDeviceInfo>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mode = modeFromString(o.optString("mode", ""))
            if (mode == DeviceMode.NONE) continue
            out.add(
                UsbDeviceInfo(
                    location = o.optString("location", ""),
                    mode = mode,
                    vid = o.optString("vid", ""),
                    pid = o.optString("pid", ""),
                    serial = if (o.has("serial")) o.optString("serial") else null
                )
            )
        }
        return out
    }

    fun modeFromString(value: String): DeviceMode = when (value.lowercase()) {
        "dfu" -> DeviceMode.DFU
        "recovery" -> DeviceMode.RECOVERY
        "adb" -> DeviceMode.ADB
        else -> DeviceMode.NONE
    }
}
