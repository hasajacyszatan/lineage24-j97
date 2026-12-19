package com.j97.booter.core

import android.content.Context
import android.net.Uri
import com.j97.booter.model.AssetMeta
import com.j97.booter.model.PayloadMeta
import com.j97.booter.model.PayloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class InstalledPayload(
    val id: String,
    val dir: File,
    val meta: PayloadMeta,
    val payload: File,
    val kernel: File,
    val ramdisk: File,
    val dtb: File
)

class PayloadManager(private val context: Context) {
    val payloadsDir: File = File(context.filesDir, "payloads")

    fun installedDir(id: String): File = File(payloadsDir, id)

    fun installedPayloadFile(id: String): File = File(installedDir(id), Constants.PAYLOAD_FILENAME)

    private val activeMarker: File = File(payloadsDir, ".active")

    fun findActivePayloadId(): String {
        val pointed = try {
            activeMarker.takeIf { it.isFile }?.readText()?.trim()
        } catch (_: Throwable) {
            null
        }
        if (!pointed.isNullOrEmpty() && isSafeId(pointed) && installedDir(pointed).isDirectory) {
            return pointed
        }
        val root = payloadsDir
        if (!root.isDirectory) return Constants.DEFAULT_PAYLOAD_ID
        val defaultDir = installedDir(Constants.DEFAULT_PAYLOAD_ID)
        if (defaultDir.isDirectory) return Constants.DEFAULT_PAYLOAD_ID
        val candidates = root.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name }
            .orEmpty()
        return candidates.firstOrNull()?.name ?: Constants.DEFAULT_PAYLOAD_ID
    }

    private fun isSafeId(id: String): Boolean =
        id.isNotEmpty() && id.length <= 120 && !id.startsWith(".") &&
            !id.contains('/') && !id.contains('\\')

    fun verifyInstalled(id: String = Constants.DEFAULT_PAYLOAD_ID): PayloadStatus {
        val dir = installedDir(id)
        if (!dir.isDirectory) return PayloadStatus.Missing
        val metaFile = File(dir, Constants.META_FILENAME)
        val payloadFile = File(dir, Constants.PAYLOAD_FILENAME)
        if (!metaFile.isFile || !payloadFile.isFile) return PayloadStatus.Missing
        return try {
            val meta = PayloadMeta.fromJson(metaFile.readText())
            if (meta.id != id) {
                return PayloadStatus.Invalid("id w meta.json (${meta.id}) != $id")
            }
            val actualPayload = HashUtils.md5(payloadFile)
            if (!actualPayload.equals(meta.payloadMd5, ignoreCase = true)) {
                return PayloadStatus.Invalid("BŁĄD MD5 payloadu")
            }
            verifyAsset(dir, meta.kernel, "kernel.gz")
            verifyAsset(dir, meta.ramdisk, "ramdisk.cpio.gz")
            val dtbFile = verifyAsset(dir, meta.dtb, "dtb-j97.img")
            val compatible = DtbValidator.readCompatible(dtbFile.readBytes())
            if (compatible != Constants.DTB_EXPECTED_COMPATIBLE) {
                return PayloadStatus.Invalid(
                    "DTB compatible=$compatible (wymagane ${Constants.DTB_EXPECTED_COMPATIBLE})"
                )
            }
            PayloadStatus.Ok
        } catch (t: Throwable) {
            PayloadStatus.Invalid(t.message ?: "Uszkodzony payload")
        }
    }

    fun resolveVerified(id: String): InstalledPayload? {
        if (verifyInstalled(id) !is PayloadStatus.Ok) return null
        val dir = installedDir(id)
        val meta = try {
            PayloadMeta.fromJson(File(dir, Constants.META_FILENAME).readText())
        } catch (_: Throwable) {
            return null
        }
        return InstalledPayload(
            id = id,
            dir = dir,
            meta = meta,
            payload = File(dir, Constants.PAYLOAD_FILENAME),
            kernel = File(dir, meta.kernel.filename),
            ramdisk = File(dir, meta.ramdisk.filename),
            dtb = File(dir, meta.dtb.filename)
        )
    }

    suspend fun importPayload(payloadUri: Uri, metaUri: Uri): PayloadStatus = withContext(Dispatchers.IO) {
        payloadsDir.mkdirs()
        val tmp = File(payloadsDir, ".tmp")
        if (tmp.exists()) tmp.deleteRecursively()
        if (!tmp.mkdirs()) throw IOException("Nie można utworzyć katalogu tymczasowego")
        try {
            copyUri(payloadUri, File(tmp, Constants.PAYLOAD_FILENAME))
            copyUri(metaUri, File(tmp, Constants.META_FILENAME))
            val meta = PayloadMeta.fromJson(File(tmp, Constants.META_FILENAME).readText())
            validateMeta(meta)
            val payloadFile = File(tmp, Constants.PAYLOAD_FILENAME)
            PayloadExtractor.extract(payloadFile, meta, tmp)
            // Normalised meta file next to the extracted assets.
            File(tmp, Constants.META_FILENAME).writeText(meta.toJsonString())

            val target = installedDir(meta.id)
            if (target.exists() && !target.deleteRecursively()) {
                throw IOException("Nie można zastąpić istniejącego payloadu")
            }
            if (!tmp.renameTo(target)) {
                throw IOException("Nie można zapisać payloadu w katalogu docelowym")
            }
            try {
                activeMarker.writeText(meta.id)
            } catch (_: Throwable) {
                // The default/first-id fallback in findActivePayloadId still works.
            }
            verifyInstalled(meta.id)
        } catch (t: Throwable) {
            tmp.deleteRecursively()
            throw t
        }
    }

    private fun validateMeta(meta: PayloadMeta) {
        val id = meta.id
        if (id.isEmpty() || id.length > 120 || id.contains('/') || id.contains('\\') ||
            id == "." || id == ".." || id.startsWith(".")
        ) {
            throw PayloadVerificationException("Niepoprawne id w meta.json: $id")
        }
        if (meta.schemaVersion != 1) {
            throw PayloadVerificationException("Nieobsługiwana wersja meta.json")
        }
        if (meta.dtb.compatible != null && meta.dtb.compatible != Constants.DTB_EXPECTED_COMPATIBLE) {
            throw InvalidDtbException(
                "meta.dtb.compatible=${meta.dtb.compatible}, oczekiwano ${Constants.DTB_EXPECTED_COMPATIBLE}"
            )
        }
        if (meta.kernel.md5.length != 32 || meta.ramdisk.md5.length != 32 || meta.dtb.md5.length != 32) {
            throw PayloadVerificationException("Niepoprawne skróty MD5 w meta.json")
        }
    }

    private fun verifyAsset(dir: File, meta: AssetMeta, label: String): File {
        val name = meta.filename
        if (name.isEmpty() || name.contains('/') || name.contains('\\') || name == "..") {
            throw IllegalStateException("$label: niepoprawna nazwa pliku")
        }
        val file = File(dir, name)
        if (!file.isFile) throw IllegalStateException("$label: brak pliku ${file.name}")
        if (file.length() != meta.size) {
            throw IllegalStateException("$label: rozmiar ${file.length()} != ${meta.size}")
        }
        val actual = HashUtils.md5(file)
        if (!actual.equals(meta.md5, ignoreCase = true)) {
            throw IllegalStateException("$label: BŁĄD MD5 ${actual.uppercase()}")
        }
        return file
    }

    private fun copyUri(uri: Uri, target: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Nie można otworzyć wybranego pliku")
        input.use { inp ->
            target.outputStream().buffered(64 * 1024).use { out ->
                inp.copyTo(out, 64 * 1024)
            }
        }
    }
}
