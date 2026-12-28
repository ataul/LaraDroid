package com.laradroid.app.runtime

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/**
 * One package entry from a Termux apt "Packages" index.
 */
data class TermuxPackage(
    val name: String,
    val version: String,
    val filename: String,
    val size: Long,
    val depends: List<List<String>>
)

/**
 * Reads the public Termux package index and resolves dependency closures.
 * Pure JVM code, so it is covered by unit tests.
 */
object TermuxRepo {
    const val BASE_URL = "https://packages.termux.dev/apt/termux-main/"

    /** Termux prefix that is written inside every package. */
    const val TERMUX_PREFIX = "data/data/com.termux/files/usr"

    fun archFor(abis: List<String>): String {
        for (abi in abis) {
            when (abi) {
                "arm64-v8a" -> return "aarch64"
                "armeabi-v7a", "armeabi" -> return "arm"
                "x86_64" -> return "x86_64"
                "x86" -> return "i686"
            }
        }
        return "aarch64"
    }

    fun indexUrl(arch: String): String =
        "${BASE_URL}dists/stable/main/binary-$arch/Packages.gz"

    fun debUrl(pkg: TermuxPackage): String = BASE_URL + pkg.filename

    fun parseIndex(input: InputStream): List<TermuxPackage> {
        val result = LinkedHashMap<String, TermuxPackage>()
        var name: String? = null
        var version = ""
        var filename = ""
        var size = 0L
        val depends = mutableListOf<List<String>>()

        fun flush() {
            val n = name
            if (n != null && filename.isNotEmpty()) {
                result[n] = TermuxPackage(n, version, filename, size, depends.toList())
            }
            name = null
            version = ""
            filename = ""
            size = 0L
            depends.clear()
        }

        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: break
                if (raw.isBlank()) {
                    flush()
                    continue
                }
                val colon = raw.indexOf(':')
                if (colon <= 0) continue
                val key = raw.substring(0, colon)
                val value = raw.substring(colon + 1).trim()
                when (key) {
                    "Package" -> name = value
                    "Version" -> version = value
                    "Filename" -> filename = value
                    "Size" -> size = value.toLongOrNull() ?: 0L
                    "Depends" -> depends.addAll(parseDepends(value))
                    "Pre-Depends" -> depends.addAll(parseDepends(value))
                }
            }
        }
        flush()
        return result.values.toList()
    }

    /** Splits a Depends line into clauses; each clause is a list of alternatives. */
    fun parseDepends(value: String): List<List<String>> {
        return value.split(',')
            .mapNotNull { part ->
                val cleaned = part.replace(Regex("\\([^)]*\\)"), "")
                    .replace(Regex("\\[[^]]*]"), "")
                    .replace(":any", "")
                    .replace(":native", "")
                val alts = cleaned.split('|').map { it.trim() }.filter { it.isNotEmpty() }
                if (alts.isEmpty()) null else alts
            }
    }

    /**
     * Returns every package needed for [roots], dependencies first.
     * For alternatives ("a | b") the first package present in the index is used.
     */
    fun resolve(index: Map<String, TermuxPackage>, roots: List<String>): List<TermuxPackage> {
        val order = LinkedHashMap<String, TermuxPackage>()

        fun visit(name: String) {
            if (order.containsKey(name)) return
            val pkg = index[name]
                ?: throw IllegalArgumentException("Package not found in repository: $name")
            for (alts in pkg.depends) {
                if (alts.any { order.containsKey(it) }) continue
                val pick = alts.firstOrNull { index.containsKey(it) }
                    ?: throw IllegalArgumentException(
                        "Missing dependency '${alts.joinToString(" | ")}' for ${pkg.name}"
                    )
                visit(pick)
            }
            order[name] = pkg
        }

        roots.forEach { visit(it) }
        return order.values.toList()
    }
}
