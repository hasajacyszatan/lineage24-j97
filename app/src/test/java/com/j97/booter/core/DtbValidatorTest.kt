package com.j97.booter.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

object TestFdt {
    private fun be32(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte()
    )

    private fun pad4(bytes: ByteArray): ByteArray {
        val pad = (4 - (bytes.size % 4)) % 4
        return bytes + ByteArray(pad)
    }

    fun build(
        compatibleProperty: ByteArray? = "apple,j97\u0000".toByteArray(Charsets.UTF_8),
        magic: Int = 0xd00dfeed.toInt(),
        overrideTotalSize: Int? = null
    ): ByteArray {
        val strings = "compatible\u0000".toByteArray(Charsets.UTF_8)
        val struct = java.io.ByteArrayOutputStream()
        // FDT_BEGIN_NODE + empty root name ("\0" padded to 4)
        struct.write(be32(1))
        struct.write(byteArrayOf(0, 0, 0, 0))
        if (compatibleProperty != null) {
            struct.write(be32(3)) // FDT_PROP
            struct.write(be32(compatibleProperty.size))
            struct.write(be32(0)) // nameoff -> "compatible"
            struct.write(pad4(compatibleProperty))
        }
        struct.write(be32(2)) // FDT_END_NODE
        struct.write(be32(9)) // FDT_END
        val structBytes = struct.toByteArray()

        val offStruct = 40
        val offStrings = offStruct + structBytes.size
        val total = offStrings + strings.size
        val header = java.io.ByteArrayOutputStream()
        header.write(be32(magic))
        header.write(be32(overrideTotalSize ?: total))
        header.write(be32(offStruct))
        header.write(be32(offStrings))
        header.write(be32(40)) // off_mem_rsvmap
        header.write(be32(17)) // version
        header.write(be32(16)) // last_comp_version
        header.write(be32(0))  // boot_cpuid_phys
        header.write(be32(strings.size))
        header.write(be32(structBytes.size))
        val prefix = header.toByteArray()
        assertEquals(40, prefix.size)
        return prefix + structBytes + strings
    }
}

class DtbValidatorTest {
    @Test
    fun acceptsAppleJ97() {
        val dtb = TestFdt.build("apple,j97\u0000".toByteArray())
        assertEquals("apple,j97", DtbValidator.readCompatible(dtb))
        assertTrue(DtbValidator.isExpectedJ97(dtb))
    }

    @Test
    fun returnsFirstCompatibleStringFromList() {
        val dtb = TestFdt.build("apple,j97\u0000apple,j71\u0000".toByteArray())
        assertEquals("apple,j97", DtbValidator.readCompatible(dtb))
        assertTrue(DtbValidator.isExpectedJ97(dtb))
    }

    @Test
    fun rejectsAppleJ71() {
        val dtb = TestFdt.build("apple,j71\u0000".toByteArray())
        assertEquals("apple,j71", DtbValidator.readCompatible(dtb))
        assertTrue(!DtbValidator.isExpectedJ97(dtb))
    }

    @Test
    fun rejectsGarbageAndTruncated() {
        assertNull(DtbValidator.readCompatible(ByteArray(0)))
        assertNull(DtbValidator.readCompatible(ByteArray(40)))
        assertNull(DtbValidator.readCompatible(ByteArray(100) { 0x5A }))
        val dtb = TestFdt.build()
        assertNull(DtbValidator.readCompatible(dtb.copyOf(20)))
        assertNull(DtbValidator.readCompatible(dtb.copyOf(dtb.size - 1)))
    }

    @Test
    fun rejectsBadMagicAndTotalsize() {
        assertNull(DtbValidator.readCompatible(TestFdt.build(magic = 0x12345678)))
        assertNull(DtbValidator.readCompatible(TestFdt.build(overrideTotalSize = 1)))
        assertNull(DtbValidator.readCompatible(TestFdt.build(overrideTotalSize = 1_000_000)))
    }

    @Test
    fun rejectsTruncatedPropertyData() {
        val dtb = TestFdt.build()
        // Truncate inside the property value while header claims full struct.
        assertNull(DtbValidator.readCompatible(dtb.copyOf(48)))
    }
}
