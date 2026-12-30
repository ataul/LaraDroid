package com.laradroid.app.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectCreationProgressTest {

    private data class Emission(val message: String, val percent: Int)

    @Test
    fun advancesOnMarkersAndKeepsMovingBetweenThem() {
        val dir = Files.createTempDirectory("creation-progress").toFile()
        var now = 0L
        val emitted = mutableListOf<Emission>()
        val stages = listOf(
            ProjectCreationProgress.Stage("First…", "First done", 50),
            ProjectCreationProgress.Stage("Second…", "Second done", 80)
        )
        val tracker = ProjectCreationProgress(
            stages = stages,
            emit = { message, percent -> emitted += Emission(message, percent) },
            clock = { now }
        )

        tracker.start()
        assertEquals("First…", emitted.last().message)
        assertEquals(2, emitted.last().percent)

        now = 30_000
        tracker.poll()
        val crept = emitted.last().percent
        assertTrue(crept > 2 && crept < 50)

        tracker.onOutputLine("│ ✔  First done  12s")
        assertEquals("Second…", emitted.last().message)
        assertEquals(50, emitted.last().percent)

        now += 45_000
        tracker.poll()
        val second = emitted.last().percent
        assertTrue(second in 50..79)

        tracker.onOutputLine("\u001B[32m✔\u001B[0m  Second done  2s")
        assertEquals(80, emitted.last().percent)
        assertTrue(emitted.last().message.startsWith("Finishing"))

        tracker.complete()
        assertEquals(100, emitted.last().percent)

        dir.deleteRecursively()
    }

    @Test
    fun cleanLineStripsAnsiAndTimelineDecoration() {
        assertEquals(
            "Application installed",
            ProjectCreationProgress.cleanLine("│ ✔  Application installed  ")
        )
    }

    @Test
    fun countsComposerAndNodePackages() {
        val dir = Files.createTempDirectory("creation-progress-count").toFile()
        File(dir, "vendor/laravel/framework").mkdirs()
        File(dir, "vendor/symfony/console").mkdirs()
        File(dir, "vendor/composer/installed").mkdirs()
        File(dir, "node_modules/vite").mkdirs()
        File(dir, "node_modules/.bin").mkdirs()
        assertEquals(2, ProjectCreationProgress.composerPackageCount(dir))
        assertEquals(1, ProjectCreationProgress.nodeModuleCount(dir))
        dir.deleteRecursively()
    }
}
