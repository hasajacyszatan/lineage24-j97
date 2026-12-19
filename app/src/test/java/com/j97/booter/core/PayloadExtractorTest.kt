package com.j97.booter.core

import com.j97.booter.model.AssetMeta
import com.j97.booter.model.PayloadMeta
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PayloadExtractorTest {
    private class Fixture(val dir: File) {
        val payload: File = File(dir, Constants.PAYLOAD_FILENAME)
        val meta: PayloadMeta
        val kernelBytes: ByteArray
        val ramdiskBytes: ByteArray
        val dtbBytes: ByteArray

        init {
            kernelBytes = ByteArray(2048) { ((it * 13 + 1) and 0xff).toByte() }
            ramdiskBytes = ByteArray(1024) { ((it * 7 + 3) and 0xff).toByte() }
            dtbBytes = TestFdt.build("apple,j97\u0000".toByteArray())
            val kernelOff = 512L
            val ramdiskOff = kernelOff + kernelBytes.size
            val dtbOff = ramdiskOff + ramdiskBytes.size
            val total = dtbOff + dtbBytes.size
            val bytes = ByteArray(total.toInt())
            System.arraycopy(kernelBytes, 0, bytes, kernelOff.toInt(), kernelBytes.size)
            System.arraycopy(ramdiskBytes, 0, bytes, ramdiskOff.toInt(), ramdiskBytes.size)
            System.arraycopy(dtbBytes, 0, bytes, dtbOff.toInt(), dtbBytes.size)
            payload.writeBytes(bytes)
            meta = PayloadMeta(
                schemaVersion = 1,
                id = "test-payload",
                payloadFilename = Constants.PAYLOAD_FILENAME,
                payloadMd5 = HashUtils.md5(bytes),
                kernel = AssetMeta(
                    Constants.KERNEL_FILENAME,
                    AssetMeta.hex(kernelOff),
                    kernelBytes.size.toLong(),
                    HashUtils.md5(kernelBytes)
                ),
                ramdisk = AssetMeta(
                    Constants.RAMDISK_FILENAME,
                    AssetMeta.hex(ramdiskOff),
                    ramdiskBytes.size.toLong(),
                    HashUtils.md5(ramdiskBytes)
                ),
                dtb = AssetMeta(
                    Constants.DTB_FILENAME,
                    AssetMeta.hex(dtbOff),
                    dtbBytes.size.toLong(),
                    HashUtils.md5(dtbBytes),
                    Constants.DTB_EXPECTED_COMPATIBLE
                ),
                bootargs = Constants.DEFAULT_BOOTARGS
            )
        }
    }

    private fun tempDir(): File = Files.createTempDirectory("j97-payload-test").toFile()

    @Test
    fun extractsAndVerifiesAllAssets() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val out = File(root, "out")
            PayloadExtractor.extract(fixture.payload, fixture.meta, out)
            assertArrayEquals(fixture.kernelBytes, File(out, Constants.KERNEL_FILENAME).readBytes())
            assertArrayEquals(fixture.ramdiskBytes, File(out, Constants.RAMDISK_FILENAME).readBytes())
            assertArrayEquals(fixture.dtbBytes, File(out, Constants.DTB_FILENAME).readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsWrongPayloadMd5() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val bytes = fixture.payload.readBytes()
            bytes[10] = (bytes[10].toInt() xor 0x01).toByte()
            fixture.payload.writeBytes(bytes)
            assertThrows(PayloadMd5Mismatch::class.java) {
                PayloadExtractor.extract(fixture.payload, fixture.meta, File(root, "out"))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsAssetMd5Mismatch() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val badMeta = fixture.meta.copy(kernel = fixture.meta.kernel.copy(md5 = "0".repeat(32)))
            assertThrows(AssetMd5Mismatch::class.java) {
                PayloadExtractor.extract(fixture.payload, badMeta, File(root, "out"))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsWrongDtbCompatible() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val j71 = TestFdt.build("apple,j71\u0000".toByteArray())
            // Replace the DTB region in both payload and meta.
            val bytes = fixture.payload.readBytes()
            val dtbOff = fixture.meta.dtb.offset.toInt()
            System.arraycopy(j71, 0, bytes, dtbOff, j71.size)
            // If j71 has a different length, rebuild a fresh payload instead.
            if (j71.size != fixture.dtbBytes.size) {
                val base = Fixture(root)
                // Same length expected for this synthetic DTB; fail fast if not.
                assertEquals(base.dtbBytes.size, j71.size)
            }
            fixture.payload.writeBytes(bytes)
            val meta = fixture.meta.copy(
                payloadMd5 = HashUtils.md5(bytes),
                dtb = fixture.meta.dtb.copy(
                    size = j71.size.toLong(),
                    md5 = HashUtils.md5(j71),
                    compatible = null
                )
            )
            assertThrows(InvalidDtbException::class.java) {
                PayloadExtractor.extract(fixture.payload, meta, File(root, "out"))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsDtbTotalSizeMismatch() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val badDtb = TestFdt.build(overrideTotalSize = 123)
            assertEquals(fixture.dtbBytes.size, badDtb.size)
            val bytes = fixture.payload.readBytes()
            val dtbOff = fixture.meta.dtb.offset.toInt()
            System.arraycopy(badDtb, 0, bytes, dtbOff, badDtb.size)
            fixture.payload.writeBytes(bytes)
            val meta = fixture.meta.copy(
                payloadMd5 = HashUtils.md5(bytes),
                dtb = fixture.meta.dtb.copy(md5 = HashUtils.md5(badDtb))
            )
            assertThrows(InvalidDtbException::class.java) {
                PayloadExtractor.extract(fixture.payload, meta, File(root, "out"))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnsafeFilename() {
        val root = tempDir()
        try {
            val fixture = Fixture(root)
            val meta = fixture.meta.copy(
                kernel = fixture.meta.kernel.copy(filename = "../kernel.gz")
            )
            assertThrows(PayloadVerificationException::class.java) {
                PayloadExtractor.extract(fixture.payload, meta, File(root, "out"))
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
