package com.laradroid.app.runtime

import com.laradroid.app.model.PhpExtensionInfo

/**
 * PHP extension packages available in the Termux repository.
 * Pure JVM helper so the catalog and installed-list parsing can be unit tested.
 */
object PhpExtensions {

    data class Extension(
        val name: String,
        val packageName: String,
        val description: String
    )

    val all: List<Extension> = listOf(
        Extension("gd", "php-gd", "GD image library (PNG, JPEG, WebP, FreeType)"),
        Extension("pgsql", "php-pgsql", "PostgreSQL driver (pgsql and pdo_pgsql)"),
        Extension("imagick", "php-imagick", "ImageMagick image processing"),
        Extension("redis", "php-redis", "Redis client"),
        Extension("ldap", "php-ldap", "LDAP directory access"),
        Extension("sodium", "php-sodium", "libsodium cryptography"),
        Extension("apcu", "php-apcu", "APCu user cache")
    )

    fun byPackage(packageName: String): Extension? = all.firstOrNull { it.packageName == packageName }

    fun parseInstalled(text: String): Set<String> =
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun formatInstalled(packages: Set<String>): String =
        packages.sorted().joinToString("\n")

    fun list(installedPackages: Set<String>): List<PhpExtensionInfo> = all.map { ext ->
        PhpExtensionInfo(
            name = ext.name,
            packageName = ext.packageName,
            description = ext.description,
            installed = ext.packageName in installedPackages
        )
    }
}
