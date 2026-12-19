package com.j97.booter.core

import com.j97.booter.model.AssetMeta
import com.j97.booter.model.PayloadMeta
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

open class PayloadVerificationException(message: String) : Exception(message)

class PayloadMd5Mismatch(message: String) : PayloadVerificationException(message)

class AssetMd5Mismatch(val asset: String, message: String) : PayloadVerificationException(message)

class InvalidDtbException(message: String) : PayloadVerificationException(message)

/**
 * Pure-JVM payload verification and extraction (kept free of Android classes
 * so it can be unit tested directly).
 */
object PayloadExtractor {
    private const val BUFFER_SIZE = 64 * 1024

    fun extract(payload: File, meta: PayloadMeta, outDir: File) {
        if (!payload.isFile) {
            throw PayloadVerificationException("Brak pliku payloadu: ${payload.path}")
        }
        if (!outDir.isDirectory && !outDir.mkdirs()) {
            throw PayloadVerificationException("Nie można utworzyć katalogu: ${outDir.path}")
        }
        val actualPayloadMd5 = HashUtils.md5(payload)
        if (!actualPayloadMd5.equals(meta.payloadMd5, ignoreCase = true)) {
            throw PayloadMd5Mismatch(
                "MD5 payloadu ${actualPayloadMd5.uppercase()} != ${meta.payloadMd5.uppercase()}"
            )
        }

        val kernelFile = checkedTarget(outDir, meta.kernel.filename)
        val ramdiskFile = checkedTarget(outDir, meta.ramdisk.filename)
        val dtbFile = checkedTarget(outDir, meta.dtb.filename)

        extractSlice(payload, meta.kernel, kernelFile, "kernel.gz")
        extractSlice(payload, meta.ramdisk, ramdiskFile, "ramdisk.cpio.gz")
        extractDtb(payload, meta.dtb, dtbFile)
    }

    private fun checkedTarget(outDir: File, filename: String): File {
        if (filename.isEmpty() || filename.contains('/') || filename.contains('\\') ||
            filename == "." || filename == ".."
        ) {
            throw PayloadVerificationException("Niebezpieczna nazwa pliku w meta.json: $filename")
        }
        return File(outDir, filename)
    }

    private fun extractDtb(payload: File, meta: AssetMeta, target: File) {
        val payloadLen = payload.length()
        val offset = meta.offset
        if (offset < 0 || meta.size <= 0 || offset + 40 > payloadLen) {
            throw InvalidDtbException("DTB: brak nagłówka FDT w payloadzie")
        }
        val header = ByteArray(40)
        RandomAccessFile(payload, "r").use { raf ->
            raf.seek(offset)
            if (raf.read(header) != 40) throw InvalidDtbException("DTB: niepełny nagłówek")
        }
        val magic = readBe32(header, 0)
        if (magic != 0xd00dfeedL) {
            throw InvalidDtbException("DTB: zły magic 0x${magic.toString(16)}")
        }
        val totalSize = readBe32(header, 4)
        if (totalSize <= 0 || totalSize != meta.size) {
            throw InvalidDtbException(
                "DTB: totalsize $totalSize nie zgadza się z meta.size ${meta.size}"
            )
        }
        if (offset + totalSize > payloadLen) {
            throw InvalidDtbException("DTB: rozmiar wykracza poza payload")
        }

        extractSlice(payload, meta, target, "dtb-j97.img")

        val dtbBytes = target.readBytes()
        val compatible = DtbValidator.readCompatible(dtbBytes)
        if (compatible != Constants.DTB_EXPECTED_COMPATIBLE) {
            throw InvalidDtbException(
                "DTB compatible=$compatible, oczekiwano ${Constants.DTB_EXPECTED_COMPATIBLE}"
            )
        }
        if (meta.compatible != null && meta.compatible != Constants.DTB_EXPECTED_COMPATIBLE) {
            throw InvalidDtbException(
                "meta.dtb.compatible=${meta.compatible}, oczekiwano ${Constants.DTB_EXPECTED_COMPATIBLE}"
            )
        }
    }

    private fun extractSlice(payload: File, meta: AssetMeta, target: File, asset: String) {
        val offset = meta.offset
        val size = meta.size
        val payloadLen = payload.length()
        if (offset < 0 || size < 0 || offset > payloadLen || size > payloadLen - offset) {
            throw AssetMd5Mismatch(asset, "$asset: wycinek 0x${offset.toString(16)}+$size poza payloadem")
        }

        val md = MessageDigest.getInstance("MD5")
        RandomAccessFile(payload, "r").use { raf ->
            raf.seek(offset)
            target.outputStream().buffered(BUFFER_SIZE).use { out ->
                val buf = ByteArray(BUFFER_SIZE)
                var remaining = size
                while (remaining > 0) {
                    val wanted = minOf(remaining, buf.size.toLong()).toInt()
                    val read = raf.read(buf, 0, wanted)
                    if (read < 0) {
                        throw AssetMd5Mismatch(asset, "$asset: nieoczekiwany koniec payloadu")
                    }
                    md.update(buf, 0, read)
                    out.write(buf, 0, read)
                    remaining -= read
                }
            }
        }

        val writtenSize = target.length()
        if (writtenSize != size) {
            throw AssetMd5Mismatch(asset, "$asset: zapisano $writtenSize zamiast $size bajtów")
        }
        val actualMd5 = HashUtils.hex(md.digest())
        if (!actualMd5.equals(meta.md5, ignoreCase = true)) {
            throw AssetMd5Mismatch(
                asset,
                "$asset: MD5 ${actualMd5.uppercase()} != ${meta.md5.uppercase()}"
            )
        }
    }

    private fun readBe32(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xff) shl 24) or
            ((b[off + 1].toLong() and 0xff) shl 16) or
            ((b[off + 2].toLong() and 0xff) shl 8) or
            (b[off + 3].toLong() and 0xff)
}
