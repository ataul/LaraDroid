package com.laradroid.app.model

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RuntimeType(val key: String, val label: String) {
    PHP("php", "PHP"),
    GO("go", "Go"),
    RUST("rust", "Rust"),
    NODE("node", "Node.js"),
    MARIADB("mariadb", "MariaDB"),
    POSTGRESQL("postgresql", "PostgreSQL")
}

enum class SiteType(val key: String, val label: String, val runtime: RuntimeType) {
    LARAVEL_PHP("php", "PHP", RuntimeType.PHP),
    GO("go", "Go", RuntimeType.GO),
    RUST("rust", "Rust", RuntimeType.RUST);

    companion object {
        fun fromKey(key: String): SiteType = entries.firstOrNull { it.key == key } ?: LARAVEL_PHP
    }
}

data class LaravelOptions(
    val starterKit: String = "none",
    val using: String = "",
    val database: String = "sqlite",
    val testing: String = "pest",
    val git: Boolean = false,
    val noAuthentication: Boolean = false,
    val teams: Boolean = false,
    val workos: Boolean = false,
    val livewireClassComponents: Boolean = false,
    val boost: Boolean = false,
    val installNode: Boolean = false
)

data class RuntimeInfo(
    val type: RuntimeType,
    val installed: Boolean,
    val version: String? = null
)

data class PhpExtensionInfo(
    val name: String,
    val packageName: String,
    val description: String,
    val installed: Boolean
)

enum class PhpVersionSource(val key: String, val label: String) {
    TERMUX("termux", "Termux"),
    IMPORTED("imported", "Imported"),
    CUSTOM_URL("url", "Custom URL");

    companion object {
        fun fromKey(key: String?): PhpVersionSource =
            entries.firstOrNull { it.key == key } ?: IMPORTED
    }
}

data class PhpVersionInfo(
    val id: String,
    val label: String,
    val version: String,
    val source: PhpVersionSource,
    val binaryPath: String,
    val rootDir: String?,
    val active: Boolean
)

data class Site(
    val id: String,
    val name: String,
    val type: SiteType,
    val dir: String,
    val port: Int,
    val createdAt: Long
) {
    val url: String get() = "http://127.0.0.1:$port"
}

class SiteStore(private val file: File) {
    fun load(): List<Site> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                Site(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    type = SiteType.fromKey(o.getString("type")),
                    dir = o.getString("dir"),
                    port = o.getInt("port"),
                    createdAt = o.optLong("createdAt")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(sites: List<Site>) {
        val array = JSONArray()
        for (s in sites) {
            array.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("type", s.type.key)
                    .put("dir", s.dir)
                    .put("port", s.port)
                    .put("createdAt", s.createdAt)
            )
        }
        file.parentFile?.mkdirs()
        file.writeText(array.toString())
    }
}
