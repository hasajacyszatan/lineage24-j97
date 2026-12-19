package com.j97.booter.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class HashUtilsTest {
    @Test
    fun knownMd5AndSha256Vectors() {
        val abc = "abc".toByteArray(Charsets.UTF_8)
        assertEquals("900150983cd24fb0d6963f7d28e17f72", HashUtils.md5(abc))
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            HashUtils.sha256(abc)
        )
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", HashUtils.md5(ByteArray(0)))
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            HashUtils.sha256(ByteArray(0))
        )
    }

    @Test
    fun streamAndFileDigestsMatchByteArray() {
        val data = ByteArray(200_000) { ((it * 31 + 7) and 0xff).toByte() }
        assertEquals(HashUtils.md5(data), HashUtils.md5(ByteArrayInputStream(data)))
        assertEquals(HashUtils.sha256(data), HashUtils.sha256(ByteArrayInputStream(data)))

        val tmp = File.createTempFile("j97-hash-", ".bin")
        try {
            tmp.writeBytes(data)
            assertEquals(HashUtils.md5(data), HashUtils.md5(tmp))
            assertEquals(HashUtils.sha256(data), HashUtils.sha256(tmp))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun hexIsLowercaseAndZeroPadded() {
        assertEquals("000f10ff", HashUtils.hex(byteArrayOf(0, 0x0f, 0x10, 0xff.toByte())))
    }
}
