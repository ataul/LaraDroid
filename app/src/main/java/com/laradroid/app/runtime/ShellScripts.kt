package com.laradroid.app.runtime

import java.io.File

/**
 * Android can reject execve() on scripts stored in app-private storage
 * (the shell prints "inaccessible or not found"), and Termux scripts often
 * carry shebangs pointing to /data/data/com.termux/files/usr/bin that do not
 * exist here. Defining shell functions for the prefix's scripts lets commands
 * like `composer install` run them through /system/bin/sh or php without
 * execve() on the script itself.
 */
object ShellScripts {
    private val VALID_NAME = Regex("^[A-Za-z_][A-Za-z0-9_.-]*$")

    fun prelude(
        prefix: File,
        shellPath: String = "/system/bin/sh",
        php: File? = null,
        node: File? = null
    ): String {
        val bin = File(prefix, "bin")
        val phpPath = php?.takeIf { it.isFile }?.absolutePath
        val nodePath = node?.takeIf { it.isFile }?.absolutePath
        val functions = bin.listFiles().orEmpty()
            .filter { it.isFile && it.canRead() && VALID_NAME.matches(it.name) }
            .sortedBy { it.name }
            .mapNotNull { file ->
                val shebang = shebangOf(file) ?: return@mapNotNull null
                val interpreter = when {
                    isShellShebang(shebang) -> quote(shellPath)
                    phpPath != null && isPhpShebang(shebang) -> quote(phpPath)
                    nodePath != null && isNodeShebang(shebang) -> quote(nodePath)
                    else -> return@mapNotNull null
                }
                "${file.name}() { exec $interpreter ${quote(file.absolutePath)} \"\$@\"; }"
            }
        return if (functions.isEmpty()) "" else functions.joinToString("; ") + "; "
    }

    fun isShellScript(file: File): Boolean = shebangOf(file)?.let(::isShellShebang) ?: false

    private fun shebangOf(file: File): String? = try {
        file.inputStream().use { input ->
            val bytes = ByteArray(128)
            val n = input.read(bytes)
            if (n < 2 || bytes[0] != '#'.code.toByte() || bytes[1] != '!'.code.toByte()) {
                null
            } else {
                String(bytes, 0, n, Charsets.US_ASCII).substringBefore('\n').trim()
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun isShellShebang(shebang: String): Boolean =
        shebang.endsWith("/sh") || shebang.endsWith("/bash") || shebang.endsWith("/dash") ||
            shebang.contains("env sh") || shebang.contains("env bash")

    private fun isPhpShebang(shebang: String): Boolean =
        shebang.endsWith("/php") || shebang.contains("env php")

    private fun isNodeShebang(shebang: String): Boolean =
        shebang.endsWith("/node") || shebang.contains("env node")

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
