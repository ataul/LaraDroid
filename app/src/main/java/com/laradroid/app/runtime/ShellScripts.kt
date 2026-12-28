package com.laradroid.app.runtime

import java.io.File

/**
 * Android can reject execve() on scripts stored in app-private storage
 * (the shell prints "inaccessible or not found"), while reading the same file
 * works. Defining shell functions for the prefix's sh scripts lets commands
 * like `composer install` run them through /system/bin/sh without execve() on
 * the script itself. It also bypasses stale Termux shebang paths in scripts.
 */
object ShellScripts {
    private val VALID_NAME = Regex("^[A-Za-z_][A-Za-z0-9_.-]*$")

    fun prelude(prefix: File): String {
        val bin = File(prefix, "bin")
        val functions = bin.listFiles().orEmpty()
            .filter { it.isFile && it.canRead() && VALID_NAME.matches(it.name) && isShellScript(it) }
            .sortedBy { it.name }
            .map { "${it.name}() { exec '/system/bin/sh' ${quote(it.absolutePath)} \"\$@\"; }" }
        return if (functions.isEmpty()) "" else functions.joinToString("; ") + "; "
    }

    fun isShellScript(file: File): Boolean = try {
        file.inputStream().use { input ->
            val bytes = ByteArray(128)
            val n = input.read(bytes)
            if (n < 2 || bytes[0] != '#'.code.toByte() || bytes[1] != '!'.code.toByte()) {
                false
            } else {
                val shebang = String(bytes, 0, n, Charsets.US_ASCII).substringBefore('\n').trim()
                shebang.endsWith("/sh") || shebang.endsWith("/bash") || shebang.endsWith("/dash") ||
                    shebang.contains("env sh") || shebang.contains("env bash")
            }
        }
    } catch (e: Exception) {
        false
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
