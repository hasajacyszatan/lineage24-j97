package com.j97.booter.core

import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Spawns a long-lived native helper as root with streaming stdout/stderr and
 * an attachable stdin. The launcher records its PID in a file before `exec`
 * so the real helper (not just the `su` wrapper) can be signalled by PID.
 */
class RootProcess(private val pidDir: File) {

    inner class Handle(
        val process: Process,
        val stdin: OutputStream,
        val pidFile: File,
        private val outThread: Thread,
        private val errThread: Thread
    ) {
        val isAlive: Boolean
            get() = process.isAlive

        fun writeLine(line: String): Boolean = try {
            synchronized(stdin) {
                stdin.write((line + "\n").toByteArray(Charsets.UTF_8))
                stdin.flush()
            }
            true
        } catch (_: Throwable) {
            false
        }

        fun closeStdin() {
            try {
                stdin.close()
            } catch (_: Throwable) {
            }
        }

        fun exitCode(): Int? = try {
            if (process.isAlive) null else process.exitValue()
        } catch (_: Throwable) {
            null
        }

        fun awaitExit(timeoutMs: Long): Boolean = try {
            process.waitFor(timeoutMs.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            !process.isAlive
        }

        fun awaitReaders(timeoutMs: Long) {
            try {
                outThread.join(timeoutMs)
            } catch (_: Throwable) {
            }
            try {
                errThread.join(timeoutMs)
            } catch (_: Throwable) {
            }
        }

        fun readPid(): Int? = try {
            pidFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
        } catch (_: Throwable) {
            null
        }

        /** Send a POSIX signal to the real root helper by recorded PID. */
        fun signal(sig: String) {
            val pid = readPid()
            if (pid != null && pid > 1) {
                RootShell.exec("kill -$sig $pid")
            } else if (process.isAlive) {
                runCatching { process.destroy() }
            }
        }

        fun cleanup() {
            runCatching { pidFile.delete() }
        }
    }

    fun start(
        label: String,
        exe: String,
        args: List<String>,
        env: Map<String, String> = emptyMap(),
        onStdout: (String) -> Unit,
        onStderr: (String) -> Unit
    ): Handle {
        if (!pidDir.isDirectory) pidDir.mkdirs()
        val safeLabel = label.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val pidFile = File(pidDir, "pid-$safeLabel-${UUID.randomUUID().toString().take(8)}.pid")
        pidFile.delete()

        val argv = buildList {
            add(exe)
            addAll(args)
        }
        val script = buildString {
            append("echo \$\$ > ")
            append(shellQuote(pidFile.absolutePath))
            append("; ")
            for ((key, value) in env) {
                if (!key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) continue
                append("export ").append(key).append('=')
                append(shellQuote(value)).append("; ")
            }
            // Do not use `env`: toybox env parses any argument containing '='
            // as NAME=VALUE, and Android's install path contains "==".
            append("exec ")
            append(argv.joinToString(" ") { shellQuote(it) })
        }

        val pb = ProcessBuilder("su", "-c", script)
        pb.redirectErrorStream(false)
        val process = pb.start()
        val stdin = process.outputStream
        val outThread = Thread({
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        try {
                            onStdout(line)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }, "j97-$safeLabel-out").apply {
            isDaemon = true
            start()
        }
        val errThread = Thread({
            try {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        try {
                            onStderr(line)
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }, "j97-$safeLabel-err").apply {
            isDaemon = true
            start()
        }
        return Handle(process, stdin, pidFile, outThread, errThread)
    }

    companion object {
        fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"
    }
}
