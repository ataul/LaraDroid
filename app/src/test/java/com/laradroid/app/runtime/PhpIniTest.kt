package com.laradroid.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhpIniTest {

    @Test
    fun defaultContentDisablesOpcacheAndSetsWritableTempDirs() {
        val ini = PhpIni.defaultContent("/data/usr/etc/tls/cert.pem", "/data/tmp")
        assertTrue(ini.contains("opcache.enable = 0"))
        assertTrue(ini.contains("opcache.enable_cli = 0"))
        assertTrue(ini.contains("opcache.lockfile_path = \"/data/tmp\""))
        assertTrue(ini.contains("sys_temp_dir = \"/data/tmp\""))
        assertTrue(ini.contains("upload_tmp_dir = \"/data/tmp\""))
        assertTrue(ini.contains("session.save_path = \"/data/tmp\""))
        assertTrue(ini.contains("openssl.cafile = \"/data/usr/etc/tls/cert.pem\""))
        assertTrue(ini.contains("curl.cainfo = \"/data/usr/etc/tls/cert.pem\""))
    }

    @Test
    fun ensureSafeDefaultsAppendsMissingDirectivesWithoutClobberingExisting() {
        val oldIni = """
            memory_limit = 256M
            openssl.cafile = "/custom/cert.pem"
            curl.cainfo = "/custom/cert.pem"
            opcache.enable_cli = 0
            ; opcache.enable = 1
        """.trimIndent()

        val migrated = PhpIni.ensureSafeDefaults(oldIni, "/data/tmp", "/data/cert.pem")
        // Keeps user's existing values intact.
        assertTrue(migrated.contains("memory_limit = 256M"))
        assertTrue(migrated.contains("openssl.cafile = \"/custom/cert.pem\""))
        assertFalse(migrated.contains("openssl.cafile = \"/data/cert.pem\""))
        // Commented-out opcache.enable doesn't count as configured, so safe default is appended.
        assertTrue(migrated.contains("opcache.enable = 0"))
        assertTrue(migrated.contains("opcache.lockfile_path = \"/data/tmp\""))
        assertTrue(migrated.contains("sys_temp_dir = \"/data/tmp\""))
        assertTrue(migrated.contains("upload_tmp_dir = \"/data/tmp\""))
        assertTrue(migrated.contains("session.save_path = \"/data/tmp\""))
        // Does not duplicate opcache.enable_cli.
        assertEquals(1, Regex("(?m)^opcache\\.enable_cli\\s*=").findAll(migrated).count())
    }

    @Test
    fun ensureSafeDefaultsIsIdempotentAndRespectsExplicitUserEnable() {
        val custom = """
            memory_limit = 512M
            sys_temp_dir = "/my/tmp"
            upload_tmp_dir = "/my/tmp"
            session.save_path = "/my/tmp"
            opcache.enable = 1
            opcache.enable_cli = 0
            opcache.lockfile_path = "/my/tmp"
        """.trimIndent() + "\n"

        assertEquals(custom, PhpIni.ensureSafeDefaults(custom, "/data/tmp"))
    }
}
