package com.j97.booter.core

import java.nio.charset.StandardCharsets

/**
 * Flattened-device-tree parser implementing appplan.md §4.1 exactly.
 * Returns the first value of the root node's "compatible" property.
 */
object DtbValidator {
    private const val FDT_MAGIC = 0xd00dfeedL
    private const val FDT_BEGIN_NODE = 1
    private const val FDT_END_NODE = 2
    private const val FDT_PROP = 3
    private const val FDT_END = 9

    fun readCompatible(dtb: ByteArray): String? {
        if (dtb.size < 40) return null
        val magic = u32(dtb, 0)
        if (magic != FDT_MAGIC) return null
        val totalSize = u32(dtb, 4)
        if (totalSize < 40 || totalSize > dtb.size) return null

        val offStruct = u32(dtb, 8)
        val offStrings = u32(dtb, 12)
        val sizeStruct = u32(dtb, 36)
        if (offStruct < 40 || offStrings < 40 || sizeStruct < 0) return null
        if (offStruct + sizeStruct > totalSize) return null
        if (offStrings >= totalSize) return null

        val blockStart = offStruct.toInt()
        val blockEnd = (offStruct + sizeStruct).toInt()
        val stringsStart = offStrings.toInt()

        var i = blockStart
        while (i + 8 <= blockEnd) {
            val tag = u32(dtb, i).toInt()
            i += 4
            when (tag) {
                FDT_BEGIN_NODE -> {
                    var end = i
                    while (end < dtb.size && dtb[end] != 0.toByte()) end++
                    if (end >= dtb.size) return null
                    i = align4(end + 1L).toInt()
                }
                FDT_END_NODE -> Unit
                FDT_PROP -> {
                    if (i + 8 > dtb.size) return null
                    val len = u32(dtb, i)
                    val nameOff = u32(dtb, i + 4)
                    i += 8
                    if (len < 0 || len > dtb.size) return null
                    val valStart = i
                    val valEnd = valStart.toLong() + len
                    if (valEnd > dtb.size) return null
                    val next = align4(valEnd)
                    if (next > dtb.size) return null
                    i = next.toInt()

                    val namePos = stringsStart.toLong() + nameOff
                    if (namePos < 0 || namePos >= dtb.size) return null
                    val name = readCString(dtb, namePos.toInt(), dtb.size)
                    if (name == "compatible") {
                        return readFirstCString(dtb, valStart, (valStart + len).toInt())
                    }
                }
                FDT_END -> return null
                else -> return null
            }
        }
        return null
    }

    fun isExpectedJ97(dtb: ByteArray): Boolean =
        readCompatible(dtb) == Constants.DTB_EXPECTED_COMPATIBLE

    private fun align4(value: Long): Long = (value + 3L) and 3L.inv()

    private fun u32(b: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > b.size) return -1L
        return ((b[offset].toLong() and 0xff) shl 24) or
            ((b[offset + 1].toLong() and 0xff) shl 16) or
            ((b[offset + 2].toLong() and 0xff) shl 8) or
            (b[offset + 3].toLong() and 0xff)
    }

    private fun readCString(b: ByteArray, start: Int, limit: Int): String {
        if (start < 0 || start >= limit) return ""
        var end = start
        while (end < limit && b[end] != 0.toByte()) end++
        return String(b, start, end - start, StandardCharsets.UTF_8)
    }

    private fun readFirstCString(b: ByteArray, start: Int, endLimit: Int): String {
        if (start < 0 || endLimit > b.size || start > endLimit) return ""
        var end = start
        while (end < endLimit && b[end] != 0.toByte()) end++
        return String(b, start, end - start, StandardCharsets.UTF_8)
    }
}
