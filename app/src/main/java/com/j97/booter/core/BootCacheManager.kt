package com.j97.booter.core

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.j97.booter.model.CacheStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class BootCacheManager(private val context: Context) {
    private val filesDir = context.filesDir
    val cacheDir: File = File(filesDir, Constants.BOOT_CACHE_DIR)

    fun verifyInstalled(): CacheStatus {
        if (!cacheDir.isDirectory) return CacheStatus.Missing
        return checkDir(cacheDir)
    }

    private fun checkDir(root: File): CacheStatus {
        val ibssDir = File(root, Constants.IBSS_DIR)
        val searchDirs = listOf(ibssDir, root).filter { it.isDirectory }
        if (searchDirs.isEmpty()) return CacheStatus.Missing
        val hasIbss = searchDirs.any { dir ->
            Constants.IBSS_ASSET_NAMES.any { File(dir, it).isFile }
        }
        if (!hasIbss) {
            return CacheStatus.Invalid("brak ibss.img4 / ibss.raw w boot-cache/ibss")
        }
        val hasRestore = searchDirs.any { dir ->
            Constants.RESTORE_ASSET_NAMES.any { File(dir, it).isFile }
        }
        if (!hasRestore) {
            return CacheStatus.Invalid("brak restore/m1n1 w boot-cache/ibss")
        }
        return CacheStatus.Ok
    }

    suspend fun importTree(treeUri: Uri): CacheStatus = withContext(Dispatchers.IO) {
        val tmp = File(filesDir, "boot-cache.tmp")
        if (tmp.exists()) tmp.deleteRecursively()
        if (!tmp.mkdirs()) throw IOException("Nie można utworzyć katalogu tymczasowego")
        try {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            copyDirectory(treeUri, rootDocId, tmp, 0)

            // Accept either the boot-cache folder itself or a parent containing
            // a single "boot-cache" folder.
            val nested = File(tmp, Constants.BOOT_CACHE_DIR)
            var stageRoot = tmp
            if (!File(tmp, Constants.IBSS_DIR).isDirectory && nested.isDirectory) {
                stageRoot = nested
            }
            val status = checkDir(stageRoot)
            if (status !is CacheStatus.Ok) {
                throw IOException(
                    "Wybrany folder nie wygląda na boot-cache: " +
                        ((status as? CacheStatus.Invalid)?.message ?: "brak wymaganych plików")
                )
            }
            val replacement = File(filesDir, "boot-cache.new")
            if (replacement.exists()) replacement.deleteRecursively()
            if (stageRoot != tmp) {
                if (!stageRoot.renameTo(replacement)) {
                    stageRoot.copyRecursively(replacement, overwrite = true)
                }
            } else {
                if (!tmp.renameTo(replacement)) {
                    tmp.copyRecursively(replacement, overwrite = true)
                }
            }
            if (cacheDir.exists() && !cacheDir.deleteRecursively()) {
                throw IOException("Nie można zastąpić boot-cache")
            }
            if (!replacement.renameTo(cacheDir)) {
                throw IOException("Nie można zapisać boot-cache")
            }
            verifyInstalled()
        } finally {
            tmp.deleteRecursively()
            File(filesDir, "boot-cache.new").deleteRecursively()
        }
    }

    private fun copyDirectory(
        treeUri: Uri,
        parentDocId: String,
        targetDir: File,
        depth: Int
    ) {
        if (depth > 10) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
            ?: throw IOException("Nie można odczytać wybranego folderu")
        cursor.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val rawName = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                val name = sanitizeName(rawName)
                val child = File(targetDir, name)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (!child.exists()) child.mkdirs()
                    copyDirectory(treeUri, docId, child, depth + 1)
                } else {
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val input = context.contentResolver.openInputStream(docUri)
                        ?: throw IOException("Nie można odczytać pliku $rawName")
                    input.use { inp ->
                        child.outputStream().buffered(64 * 1024).use { out ->
                            inp.copyTo(out, 64 * 1024)
                        }
                    }
                }
            }
        }
    }

    private fun sanitizeName(name: String): String {
        var n = name.replace('/', '_').replace('\\', '_')
        if (n.isEmpty() || n == "." || n == "..") n = "_"
        return n
    }
}
