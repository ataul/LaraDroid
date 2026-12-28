package com.laradroid.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ShellScriptsTest {

    @Test
    fun detectsShellScriptsButNotBinaries() {
        val dir = Files.createTempDirectory("shell-scripts-detect").toFile()
        val sh = File(dir, "composer").apply {
            writeText("#!/system/bin/sh\nexec php composer.phar \"\$@\"\n")
        }
        val termuxSh = File(dir, "phpize").apply {
            writeText("#!/data/data/com.termux/files/usr/bin/sh\necho hi\n")
        }
        val elf = File(dir, "php").apply { writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }
        val empty = File(dir, "empty")

        assertTrue(ShellScripts.isShellScript(sh))
        assertTrue(ShellScripts.isShellScript(termuxSh))
        assertFalse(ShellScripts.isShellScript(elf))
        assertFalse(ShellScripts.isShellScript(empty))

        dir.deleteRecursively()
    }

    @Test
    fun preludeRunsScriptsThroughShWithoutExecPermission() {
        val dir = Files.createTempDirectory("shell-scripts-run").toFile()
        val bin = File(dir, "bin").apply { mkdirs() }
        val tool = File(bin, "composer").apply {
            writeText("#!/data/data/com.termux/files/usr/bin/sh\necho args:\$*\n")
            setExecutable(false)
        }
        // Native-looking binary must not get a shell function.
        File(bin, "php").apply { writeBytes(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())) }

        val prelude = ShellScripts.prelude(dir, "/bin/sh")
        assertTrue(prelude.contains("composer()"))
        assertFalse(prelude.contains("php()"))

        val process = ProcessBuilder("/bin/sh", "-c", prelude + "composer install --no-dev")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText().trim()
        assertEquals(0, process.waitFor())
        assertEquals("args:install --no-dev", output)

        assertTrue(ShellScripts.quote("a'b") == "'a'\\''b'")
        dir.deleteRecursively()
    }

    @Test
    fun preludeRunsPhpShebangScriptsThroughPhp() {
        val dir = Files.createTempDirectory("shell-scripts-php").toFile()
        val bin = File(dir, "bin").apply { mkdirs() }
        val php = File(bin, "php").apply {
            writeText("#!/bin/sh\necho php:\$*\n")
            setExecutable(true)
        }
        val composer = File(bin, "composer").apply {
            writeText("#!/data/data/com.termux/files/usr/bin/env php\necho composer:\$*\n")
            setExecutable(false)
        }
        val prelude = ShellScripts.prelude(dir, "/bin/sh", php)
        assertTrue(prelude.contains("composer()"))

        val process = ProcessBuilder("/bin/sh", "-c", prelude + "composer install")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText().trim()
        assertEquals(0, process.waitFor())
        assertEquals("php:" + composer.absolutePath + " install", output)
        dir.deleteRecursively()
    }
}
