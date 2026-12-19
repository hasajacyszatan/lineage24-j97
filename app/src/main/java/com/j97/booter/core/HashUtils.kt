package com.j97.booter.core

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

object HashUtils {
    private const val BUFFER_SIZE = 64 * 1024

    fun md5(file: File): String = file.inputStream().use { md5(it) }

    fun sha256(file: File): String = file.inputStream().use { sha256(it) }

    fun md5(input: InputStream): String = digest(input, "MD5")

    fun sha256(input: InputStream): String = digest(input, "SHA-256")

    fun md5(bytes: ByteArray): String = hex(MessageDigest.getInstance("MD5").digest(bytes))

    fun sha256(bytes: ByteArray): String =
        hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            out.append("0123456789abcdef"[v ushr 4])
            out.append("0123456789abcdef"[v and 0x0f])
        }
        return out.toString()
    }

    private fun digest(input: InputStream, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            md.update(buffer, 0, read)
        }
        return hex(md.digest())
    }
}
