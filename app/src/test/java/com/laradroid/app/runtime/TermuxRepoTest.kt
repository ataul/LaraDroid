package com.laradroid.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class TermuxRepoTest {

    private val indexText = """
        Package: php
        Version: 9.0.1
        Depends: libfoo, openssl (>= 3.0), zlib | libz
        Filename: pool/main/p/php/php_9.0.1_aarch64.deb
        Size: 1000

        Package: openssl
        Version: 3.0.0
        Depends: libc++
        Filename: pool/main/o/openssl/openssl_3.0.0_aarch64.deb
        Size: 500

        Package: libfoo
        Version: 1.0
        Filename: pool/main/f/libfoo/libfoo_1.0_aarch64.deb
        Size: 200

        Package: libc++
        Version: 2.0
        Depends: libfoo
        Filename: pool/main/l/libcxx/libcxx_2.0_aarch64.deb
        Size: 100

        Package: libz
        Version: 1.3
        Filename: pool/main/z/libz/libz_1.3_aarch64.deb
        Size: 50
    """.trimIndent()

    private fun index(): Map<String, TermuxPackage> =
        TermuxRepo.parseIndex(ByteArrayInputStream(indexText.toByteArray())).associateBy { it.name }

    @Test
    fun parsesAllStanzasAndDependencies() {
        val index = index()
        assertEquals(5, index.size)
        val php = index.getValue("php")
        assertEquals("9.0.1", php.version)
        assertEquals(1000L, php.size)
        assertEquals(
            listOf(listOf("libfoo"), listOf("openssl"), listOf("zlib", "libz")),
            php.depends
        )
    }

    @Test
    fun resolvesTransitiveClosureWithAlternatives() {
        val resolved = TermuxRepo.resolve(index(), listOf("php"))
        val names = resolved.map { it.name }
        assertEquals(setOf("php", "libfoo", "openssl", "libc++", "libz"), names.toSet())
        // Alternative "zlib | libz" picks libz, because zlib is not in the index.
        assertTrue(names.contains("libz"))
        // Dependencies come before their parent.
        assertTrue(names.indexOf("libc++") < names.indexOf("openssl"))
        assertTrue(names.indexOf("openssl") < names.indexOf("php"))
        assertEquals(names.size, names.toSet().size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun failsForMissingRootPackage() {
        TermuxRepo.resolve(index(), listOf("does-not-exist"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun failsForMissingDependency() {
        val broken = index() + ("php" to TermuxPackage("php", "1", "f", 1, listOf(listOf("ghost"))))
        TermuxRepo.resolve(broken, listOf("php"))
    }

    @Test
    fun mapsAndroidAbisToTermuxArch() {
        assertEquals("aarch64", TermuxRepo.archFor(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("arm", TermuxRepo.archFor(listOf("armeabi-v7a")))
        assertEquals("x86_64", TermuxRepo.archFor(listOf("x86_64")))
        assertEquals("i686", TermuxRepo.archFor(listOf("x86")))
        assertEquals("aarch64", TermuxRepo.archFor(emptyList()))
    }
}
