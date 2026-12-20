package com.j97.booter.core

import com.topjohnwu.superuser.Shell

/**
 * Thin wrapper over libsu. The default builder is installed once in
 * J97BooterApp.onCreate(); every command still runs through the root shell
 * granted by Magisk/KernelSU/APatch.
 */
object RootShell {
    fun installDefaultBuilder() {
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_REDIRECT_STDERR)
                .setTimeout(15)
        )
    }

    fun isRoot(): Boolean = try {
        Shell.getShell().isRoot
    } catch (_: Throwable) {
        false
    }

    fun exec(command: String): Shell.Result =
        Shell.cmd(command).exec()

    fun execString(command: String): String = try {
        exec(command).out.joinToString("\n")
    } catch (_: Throwable) {
        ""
    }

    fun getProp(name: String): String =
        execString("getprop ${RootProcess.shellQuote(name)}").trim()
}
