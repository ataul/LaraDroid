package com.laradroid.app.runtime

/**
 * Generates and migrates LaraDroid's php.ini configuration.
 * Pure JVM helper so defaults and non-destructive migrations can be unit tested.
 */
object PhpIni {

    fun defaultContent(certPath: String, tmpPath: String, extensionDir: String? = null): String {
        val cert = escapeValue(certPath)
        val tmp = escapeValue(tmpPath)
        val socket = escapeValue(tmpPath.trimEnd('/') + "/mysqld.sock")
        val extension = extensionDir?.let {
            """
            extension_dir = "${escapeValue(it)}"
            mysqli.default_socket = "$socket"
            pdo_mysql.default_socket = "$socket"
            """.trimIndent()
        }
        return buildString {
            append(
                """
                memory_limit = 512M
                date.timezone = UTC
                display_errors = On
                error_reporting = E_ALL
                variables_order = "EGPCS"
                openssl.cafile = "$cert"
                curl.cainfo = "$cert"
                sys_temp_dir = "$tmp"
                upload_tmp_dir = "$tmp"
                session.save_path = "$tmp"
                opcache.enable = 0
                opcache.enable_cli = 0
                opcache.lockfile_path = "$tmp"
                """.trimIndent()
            )
            if (extension != null) {
                append('\n')
                append(extension)
            }
            append('\n')
        }
    }

    /**
     * Appends missing OPcache and temporary-directory directives without overwriting
     * any uncommented directives the user has already configured.
     */
    fun ensureSafeDefaults(
        existing: String,
        tmpPath: String,
        certPath: String? = null,
        extensionDir: String? = null
    ): String {
        val tmp = escapeValue(tmpPath)
        val additions = mutableListOf<String>()

        fun addIfMissing(key: String, value: String) {
            if (!hasDirective(existing, key)) {
                additions += "$key = $value"
            }
        }

        if (certPath != null) {
            val cert = escapeValue(certPath)
            addIfMissing("openssl.cafile", "\"$cert\"")
            addIfMissing("curl.cainfo", "\"$cert\"")
        }
        addIfMissing("sys_temp_dir", "\"$tmp\"")
        addIfMissing("upload_tmp_dir", "\"$tmp\"")
        addIfMissing("session.save_path", "\"$tmp\"")
        addIfMissing("opcache.enable", "0")
        addIfMissing("opcache.enable_cli", "0")
        addIfMissing("opcache.lockfile_path", "\"$tmp\"")
        if (extensionDir != null) {
            val extension = escapeValue(extensionDir)
            val socket = escapeValue(tmpPath.trimEnd('/') + "/mysqld.sock")
            addIfMissing("extension_dir", "\"$extension\"")
            addIfMissing("mysqli.default_socket", "\"$socket\"")
            addIfMissing("pdo_mysql.default_socket", "\"$socket\"")
        }

        if (additions.isEmpty()) return existing

        val separator = when {
            existing.isEmpty() -> ""
            existing.endsWith("\n") -> "\n"
            else -> "\n\n"
        }
        return buildString {
            append(existing)
            append(separator)
            append("; LaraDroid OPcache, extension and temp directory defaults\n")
            additions.forEach { append(it).append('\n') }
        }
    }

    fun hasDirective(content: String, key: String): Boolean {
        val pattern = Regex("^${Regex.escape(key)}\\s*=", RegexOption.IGNORE_CASE)
        return content.lineSequence().any { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(';') || line.startsWith('#') || line.startsWith('[')) {
                false
            } else {
                pattern.containsMatchIn(line)
            }
        }
    }

    private fun escapeValue(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}
