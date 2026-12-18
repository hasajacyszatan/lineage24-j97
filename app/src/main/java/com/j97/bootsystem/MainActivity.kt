package com.j97.bootsystem

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

class MainActivity : AppCompatActivity() {

    private val REQUEST_PICK_FILE = 1
    private const val LOG_MAX_LINES = 1000

    // Expected MD5s from boot_system.sh
    private val expectedPayloadMD5 by lazy { "d02136115c0d5237948677acedf7ec32" }
    private val expectedKernelMD5 by lazy { "f33626a6ee0830b873f8f9ed3e422430" }
    private val expectedRamdiskMD5 by lazy { "77e82e59ae96f9e9452907257c637016" }
    private val expectedDTBMD5 by lazy { "3a43445dcf22d56b34a1e52d43e1ad66" }

    // Offsets from the script (hex)
    private val kernelOffset = 0x63a2d2.toLong()
    private val ramdiskOffset = 0x128743a.toLong()
    private val dtbOffset = 0x39e146.toLong()

    private var payloadFile: File? = null
    private var logLines: StringBuilder = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val tvLog: TextView = findViewById(R.id.tv_log)

        findViewById<Button>(R.id.btn_select_payload).setOnClickListener {
            pickPayloadFile()
        }

        findViewById<Button>(R.id.btn_verify).setOnClickListener {
            verifyMD5()
        }

        findViewById<Button>(R.id.btn_extract).setOnClickListener {
            extractImages()
        }

        findViewById<Button>(R.id.btn_adb_check).setOnClickListener {
            runAdb("devices -l")
        }

        findViewById<Button>(R.id.btn_adb_wait).setOnClickListener {
            waitForAdb()
        }

        findViewById<Button>(R.id.btn_adb_boot).setOnClickListener {
            waitForBootCompleted()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_FILE && resultCode == RESULT_OK && data != null) {
            val uri: Uri = data.data
            payloadFile = File(uri.path)
            findViewById<EditText>(R.id.et_payload_path).text = payloadFile.absolutePath
            log("Wybrano plik: ${payloadFile.absolutePath}")
        }
    }

    @SuppressLint("SetTextI18n")
    private fun log(msg: String) {
        val tvLog: TextView = findViewById(R.id.tv_log)
        logLines.append("$msg\n")
        if (logLines.length() > 10000) {
            val lines = logLines.toString().split("\n")
            val trimmed = lines.dropLast(lines.size - LOG_MAX_LINES).joinToString("\n")
            logLines = StringBuilder(trimmed)
        }
        tvLog.text = logLines.toString()
    }

    private fun computeMD5(file: File): String {
        return try {
            val md = MessageDigest.getInstance("MD5")
            val is = FileInputStream(file)
            val buf = ByteArray(8192)
            var n: Int = -1
            while (n != 0) {
                n = is.read(buf).takeIf { it > 0 } ?: 0
                if (n > 0) md.update(buf.copyOf(n))
            }
            is.close()
            val digest = md.digest()
            digest.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            "błąd"
        }
    }

    private fun pickPayloadFile() {
        val intent = Intent(Intent.ACTION_OPEN_FILE)
        intent.type = "application/octet-stream"
        try {
            startActivityForResult(intent, REQUEST_PICK_FILE)
        } catch (e: Exception) {
            Toast.makeText(this, "Nie można otworzyć selektora plików", Toast.LENGTH_SHORT).show()
        }
    }

    private fun verifyMD5() {
        val etPayloadMD5 = findViewById<EditText>(R.id.et_payload_md5)
        val etKernelMD5 = findViewById<EditText>(R.id.et_kernel_md5)
        val etRamdiskMD5 = findViewById<EditText>(R.id.et_ramdisk_md5)
        val etDTBMD5 = findViewById<EditText>(R.id.et_dtb_md5)

        if (payloadFile == null) {
            Toast.makeText(this, "Najpierw wybierz plik payload", Toast.LENGTH_SHORT).show()
            return
        }

        val actualPayloadMD5 = computeMD5(payloadFile)
        log("Payload MD5: $actualPayloadMD5 (expected: ${expectedPayloadMD5})")
        val payloadOK = actualPayloadMD5 == expectedPayloadMD5
        log("Payload MD5 match: $payloadOK")

        val kernelOK = etKernelMD5.text.toString() == expectedKernelMD5
        val ramdiskOK = etRamdiskMD5.text.toString() == expectedRamdiskMD5
        val dtbOK = etDTBMD5.text.toString() == expectedDTBMD5

        log("Kernel MD5 match: $kernelOK")
        log("Ramdisk MD5 match: $ramdiskOK")
        log("DTB MD5 match: $dtbOK")

        if (payloadOK && kernelOK && ramdiskOK && dtbOK) {
            Toast.makeText(this, "Wszystkie checksumy się zgadzają!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Nieprawidłowe checksumy", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractImages() {
        if (payloadFile == null) {
            Toast.makeText(this, "Najpierw wybierz plik payload", Toast.LENGTH_SHORT).show()
            return
        }

        log("Rozpoczynanie ekstrakcji obrazów z payloadu…")

        extractAsset("kernel.gz", kernelOffset, 12898664L)
        extractAsset("ramdisk.cpio.gz", ramdiskOffset, 1722681L)
        extractDTB()

        Toast.makeText(this, "Eksport zakończony – sprawdź log", Toast.LENGTH_SHORT).show()
    }

    private fun extractAsset(name: String, offset: Long, size: Long) {
        try {
            val input = FileInputStream(payloadFile!!)
            input.skip(offset)
            val fos = FileOutputStream("/data/local/tmp/$name")
            val buffer = ByteArray(8192)
            var totalRead = 0L
            while (totalRead < size) {
                val read = input.read(buffer).takeIf { it > 0 } ?: 0
                if (read == 0) break
                fos.write(buffer, 0, read)
                totalRead += read
            }
            fos.close()
            input.close()
            log("$name extracted: $totalRead bytes at 0x${offset.toString(16)}")
        } catch (e: Exception) {
            log("Błąd ekstrakcji $name: ${e.message}")
        }
    }

    private fun extractDTB() {
        try {
            val input = FileInputStream(payloadFile!!)
            input.skip(dtbOffset)
            // Read header (40 bytes)
            val header = ByteArray(40)
            val bytesRead = input.read(header)
            log("DTB header bytes read: $bytesRead")
            // Copy a reasonable chunk starting at dtbOffset
            input.close()
            // Re-open and copy 4096 bytes
            val input2 = FileInputStream(payloadFile!!)
            input2.skip(dtbOffset)
            val fos = FileOutputStream("/data/local/tmp/dtb-j97.img")
            val buf = ByteArray(4096)
            val r = input2.read(buf)
            if (r > 0) fos.write(buf.copyOfRange(0, r, r + r))
            fos.close()
            input2.close()
            log("DTB extracted to /data/local/tmp/dtb-j97.img")
        } catch (e: Exception) {
            log("Błąd ekstrakcji DTB: ${e.message}")
        }
    }

    private fun runAdb(command: String) {
        log("Uruchamianie adb: $command")
        try {
            val process = ProcessBuilder("adb", command).start()
            process.inputStream.bufferedReader().use { reader ->
                reader.lines().forEach { line -> log("adb: $line") }
            }
            process.waitFor()
        } catch (e: Exception) {
            log("Błąd uruchamiania adb: ${e.message}")
        }
    }

    @SuppressLint("InterruptingMainThread")
    private fun waitForAdb() {
        Thread {
            var ready = 0
            for (i in 1..60) {
                runOnUiThread { log("Czekanie na ADB... ($i/60)") }
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                runAdb("devices -l").also { output ->
                    if (output.contains("device:j97") || output.contains("device")) {
                        ready = 1
                        break
                    }
                }
            }
            if (ready == 1) {
                runOnUiThread { log("ADB jest gotowy!") }
                Toast.makeText(this, "ADB gotowy", Toast.LENGTH_SHORT).show()
            } else {
                runOnUiThread { log("ADB nie pojawił się w ciągu 120 s") }
                Toast.makeText(this, "ADB timeout", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    @SuppressLint("InterruptingMainThread")
    private fun waitForBootCompleted() {
        Thread {
            var completed = 0
            for (i in 1..60) {
                runOnUiThread { log("Czekanie na sys.boot_completed... ($i/60)") }
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                runAdb("shell getprop sys.boot_completed").also { output ->
                    val val = output.trim().replace("\r", "")
                    log("sys.boot_completed: $val")
                    if (val == "1") {
                        completed = 1
                        break
                    }
                }
            }
            if (completed == 1) {
                runOnUiThread { log("sys.boot_completed = 1") }
                Toast.makeText(this, "Boot completed!", Toast.LENGTH_SHORT).show()
            } else {
                runOnUiThread { log("Boot completed nigdy nie nastąpił") }
                Toast.makeText(this, "Boot timeout", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}