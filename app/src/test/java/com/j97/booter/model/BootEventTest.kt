package com.j97.booter.model

import com.j97.booter.core.AppSettings
import com.j97.booter.core.Constants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootEventTest {
    @Test
    fun parsesAllNativeEventTypes() {
        val stage = NativeJson.parseBootEvent(
            """{"event":"stage","name":"sending_ibss","progress":50,"msg":"Sending the patched iBSS"}"""
        )
        assertEquals(BootEvent.Stage("sending_ibss", 50, "Sending the patched iBSS"), stage)

        val done = NativeJson.parseBootEvent("""{"event":"done","code":11,"msg":"ok"}""")
        assertEquals(BootEvent.Done(11, "ok"), done)

        val error = NativeJson.parseBootEvent("""{"event":"error","code":6,"msg":"dfu failed"}""")
        assertEquals(BootEvent.Error(6, "dfu failed"), error)

        val guardReady = NativeJson.parseBootEvent(
            """{"event":"guard_ready","controller":"dwc3","path":"/sys/x","hal_stopped":["vendor.usb-hal","vendor.usb-gadget-hal"],"authorized_default":true}"""
        )
        assertEquals(
            BootEvent.GuardReady(
                controller = "dwc3",
                path = "/sys/x",
                halStopped = listOf("vendor.usb-hal", "vendor.usb-gadget-hal"),
                authorizedDefault = true
            ),
            guardReady
        )

        assertEquals(
            BootEvent.GuardRestored(true),
            NativeJson.parseBootEvent("""{"event":"guard_restored","ok":true}""")
        )
        assertEquals(
            BootEvent.GuardError("netlink_failed", "boom"),
            NativeJson.parseBootEvent("""{"event":"guard_error","code":"netlink_failed","msg":"boom"}""")
        )
        assertEquals(
            BootEvent.UsbAuthorized("1-1", "05ac", "1227"),
            NativeJson.parseBootEvent("""{"event":"usb_authorized","dev":"1-1","vid":"05ac","pid":"1227"}""")
        )
        assertEquals(
            BootEvent.Unknown("future"),
            NativeJson.parseBootEvent("""{"event":"future"}""")
        )
        assertNull(NativeJson.parseBootEvent(""))
        assertNull(NativeJson.parseBootEvent("not json"))
        assertNull(NativeJson.parseBootEvent("{\"event\":\"\"}"))
    }

    @Test
    fun parsesDeviceListing() {
        val devices = NativeJson.parseDevices(
            """{"devices":[
                {"location":"1-1","mode":"dfu","vid":"05ac","pid":"1227"},
                {"location":"1-1","mode":"recovery","vid":"05ac","pid":"1281","serial":"ABC"},
                {"location":"1-2","mode":"adb","vid":"18d1","pid":"4ee7"},
                {"location":"1-3","mode":"other","vid":"1234","pid":"5678"}
            ]}"""
        )
        assertEquals(3, devices.size)
        assertEquals(DeviceMode.DFU, devices[0].mode)
        assertNull(devices[0].serial)
        assertEquals("ABC", devices[1].serial)
        assertEquals(DeviceMode.ADB, devices[2].mode)
    }

    @Test
    fun modeStrings() {
        assertEquals(DeviceMode.DFU, NativeJson.modeFromString("dfu"))
        assertEquals(DeviceMode.RECOVERY, NativeJson.modeFromString("RECOVERY"))
        assertEquals(DeviceMode.ADB, NativeJson.modeFromString("adb"))
        assertEquals(DeviceMode.NONE, NativeJson.modeFromString("other"))
    }

    @Test
    fun payloadMetaDefaultMatchesConstantsAndRoundTrips() {
        val meta = PayloadMeta.default()
        assertEquals(Constants.DEFAULT_PAYLOAD_ID, meta.id)
        assertEquals(Constants.DEFAULT_PAYLOAD_NAME, meta.payloadFilename)
        assertEquals(Constants.DEFAULT_PAYLOAD_MD5, meta.payloadMd5)
        assertEquals("0x63a2d2", meta.kernel.offsetHex)
        assertEquals(Constants.KERNEL_SIZE, meta.kernel.size)
        assertEquals(Constants.KERNEL_MD5, meta.kernel.md5)
        assertEquals("0x128743a", meta.ramdisk.offsetHex)
        assertEquals(Constants.RAMDISK_SIZE, meta.ramdisk.size)
        assertEquals(Constants.RAMDISK_MD5, meta.ramdisk.md5)
        assertEquals("0x39e146", meta.dtb.offsetHex)
        assertEquals(Constants.DTB_SIZE, meta.dtb.size)
        assertEquals(Constants.DTB_MD5, meta.dtb.md5)
        assertEquals("apple,j97", meta.dtb.compatible)
        assertEquals(Constants.DEFAULT_BOOTARGS, meta.bootargs)

        val reparsed = PayloadMeta.fromJson(meta.toJsonString())
        assertEquals(meta, reparsed)
        assertEquals(Constants.KERNEL_OFFSET, reparsed.kernel.offset)
    }

    @Test
    fun bootCacheAssetNamesAreAccepted() {
        assertTrue(Constants.IBSS_ASSET_NAMES.contains("ibss.img4"))
        assertTrue(Constants.IBSS_ASSET_NAMES.contains("ibss.raw"))
        assertTrue(Constants.RESTORE_ASSET_NAMES.contains("kernelcache"))
        assertTrue(Constants.RESTORE_ASSET_NAMES.contains("m1n1.macho"))
    }

    @Test
    fun uiStateCanStartRules() {
        val ready = UiState(
            bootState = BootState.IDLE,
            rootOk = true,
            batteryPct = 25,
            payloadStatus = PayloadStatus.Ok,
            cacheStatus = CacheStatus.Ok
        )
        assertTrue(ready.canStart)
        assertFalse(ready.copy(batteryPct = 24).canStart)
        assertFalse(ready.copy(rootOk = false).canStart)
        assertFalse(ready.copy(payloadStatus = PayloadStatus.Invalid("zły md5")).canStart)
        assertFalse(ready.copy(cacheStatus = CacheStatus.Missing).canStart)
        assertFalse(ready.copy(bootState = BootState.FAILED).canStart)
    }

    @Test
    fun appSettingsSanitizesAndRoundTrips() {
        val defaults = AppSettings()
        assertEquals(Constants.DEFAULT_BOOTARGS, defaults.bootargs)
        assertEquals("auto", defaults.forceHost)
        assertEquals(180, defaults.waitDfuSec)

        val dirty = AppSettings(
            bootargs = "   ",
            forceHost = "bogus",
            waitDfuSec = 1,
            ibssSec = 9999,
            waitAdbSec = 120,
            waitBootSec = 600
        ).sanitized()
        assertEquals(Constants.DEFAULT_BOOTARGS, dirty.bootargs)
        assertEquals("auto", dirty.forceHost)
        assertEquals(10, dirty.waitDfuSec)
        assertEquals(600, dirty.ibssSec)
        assertEquals(120, dirty.waitAdbSec)
        assertEquals(600, dirty.waitBootSec)

        val parsed = AppSettings.fromJson(
            """{"bootargs":"console=tty0","force_host":"dwc3","wait_dfu_sec":60,"ibss_sec":90,"wait_adb_sec":30,"wait_boot_sec":45}"""
        )
        assertEquals("console=tty0", parsed.bootargs)
        assertEquals("dwc3", parsed.forceHost)
        assertEquals(60, parsed.waitDfuSec)
        assertEquals(90, parsed.ibssSec)
        assertEquals(30, parsed.waitAdbSec)
        assertEquals(45, parsed.waitBootSec)
    }
}
