package com.laradroid.app.site

import android.content.Context
import com.laradroid.app.model.LaravelOptions
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Creates the files of a new site.
 * - Laravel / Go / Rust: runs `laravel new` via the Laravel CLI.
 */
class ProjectCreator(private val context: Context, private val rt: RuntimeManager) {

    suspend fun create(
        site: Site,
        options: LaravelOptions = LaravelOptions(),
        onProgress: (String, Int?) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dir = File(site.dir)
        if (dir.exists()) dir.deleteRecursively()
        dir.parentFile?.mkdirs()
        when (site.type) {
            SiteType.LARAVEL_PHP -> createLaravel(site, dir, options, onProgress)
            SiteType.GO -> createLaravel(site, dir, options, onProgress, "--go")
            SiteType.RUST -> createLaravel(site, dir, options, onProgress, "--rust")
        }
        if (!dir.isDirectory) throw IllegalStateException("Project folder was not created")
    }

    private fun createLaravel(
        site: Site,
        dir: File,
        options: LaravelOptions,
        onProgress: (String, Int?) -> Unit,
        languageFlag: String? = null
    ) {
        val tail = ArrayDeque<String>()
        onProgress("Preparing Laravel CLI…", 1)
        rt.ensurePhpIni()
        rt.ensureLaravelCli()
        val npmIsNative = rt.isNpmNative()
        rt.log.append("create:${site.type.key}", "Creating site '${site.name}' in ${dir.absolutePath}")
        val command = mutableListOf(
            rt.laravelBin.absolutePath,
            "new",
            dir.name
        )
        when (languageFlag) {
            "--go" -> {
                if (!npmIsNative) throw IllegalStateException("npm wrapper is not ready")
                command.add("--go")
            }
            "--rust" -> {
                if (!npmIsNative) throw IllegalStateException("npm wrapper is not ready")
                command.add("--rust")
            }
            else -> {
                command.add("--database=${options.database}")
                when (options.starterKit) {
                    "react" -> command.add("--react")
                    "vue" -> command.add("--vue")
                    "svelte" -> command.add("--svelte")
                    "livewire" -> command.add("--livewire")
                    "custom" -> command.add("--using=${options.using.trim()}")
                }
                when (options.testing) {
                    "phpunit" -> command.add("--phpunit")
                    else -> command.add("--pest")
                }
                if (options.git) command.add("--git")
                if (options.noAuthentication) command.add("--no-authentication")
                if (options.teams) command.add("--teams")
                if (options.workos) command.add("--workos")
                if (options.livewireClassComponents) command.add("--livewire-class-components")
                if (options.boost) command.add("--boost") else command.add("--no-boost")
                if (options.installNode) command.add("--npm") else command.add("--no-node")
            }
        }
        rt.log.append("create:${site.type.key}", "Command: ${command.joinToString(" ")}")
        val tracker = ProjectCreationProgress(
            stages = stagesFor(dir, options, languageFlag),
            emit = { message, percent -> onProgress(message, percent) }
        )
        tracker.start()
        val running = AtomicBoolean(true)
        val monitor = Thread({
            while (running.get()) {
                try {
                    Thread.sleep(500)
                } catch (e: InterruptedException) {
                    break
                }
                tracker.poll()
            }
        }, "laravel-new-progress").apply { isDaemon = true }
        monitor.start()
        val code = try {
            rt.runCommand(
                command = command,
                cwd = rt.sitesDir,
                extraEnv = mapOf(
                    "COMPOSER_PROCESS_TIMEOUT" to "1200",
                    "AI_AGENT" to "laradroid",
                    "LARAVEL_INSTALLER_NO_NODE" to "1"
                ),
                onLine = { line ->
                    val clean = line.trimEnd()
                    tracker.onOutputLine(clean)
                    rt.log.append("laravel", clean)
                    synchronized(tail) {
                        tail.addLast(clean)
                        if (tail.size > 60) tail.removeFirst()
                    }
                }
            )
        } finally {
            running.set(false)
            monitor.interrupt()
            try {
                monitor.join(1000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val created = when (languageFlag) {
            "--go" -> File(dir, "go.mod").exists()
            "--rust" -> File(dir, "Cargo.toml").exists()
            else -> File(dir, "public/index.php").exists()
        }
        if (code != 0 || !created) {
            val details = synchronized(tail) { tail.joinToString("\n") }
            throw RuntimeException("laravel new failed (exit $code)\n$details")
        }
        val envFile = File(dir, ".env")
        if (envFile.exists()) {
            val text = envFile.readText()
            val updated = text.replace(Regex("(?m)^APP_URL=.*"), "APP_URL=${site.url}")
            if (updated != text) envFile.writeText(updated)
        }
        rt.log.append("create:${site.type.key}", "Site '${site.name}' created")
        tracker.complete("Project created")
    }

    private fun stagesFor(
        dir: File,
        options: LaravelOptions,
        languageFlag: String?
    ): List<ProjectCreationProgress.Stage> {
        if (languageFlag == "--go" || languageFlag == "--rust") {
            return listOf(
                ProjectCreationProgress.Stage("Downloading starter app…", "Starter app downloaded", 35),
                ProjectCreationProgress.Stage("Installing npm dependencies…", "npm dependencies installed", 65) {
                    nodeDetail(dir)
                },
                ProjectCreationProgress.Stage("Compiling the application…", "Application compiled", 95)
            )
        }
        val stages = mutableListOf(
            ProjectCreationProgress.Stage("Creating Laravel application…", "Application installed", 50) {
                composerDetail(dir)
            },
            ProjectCreationProgress.Stage("Initializing the application…", "Application initialized", 58)
        )
        if (options.starterKit != "none") {
            stages += ProjectCreationProgress.Stage("Running starter kit hooks…", "Starter kit hooks ran", 61)
        }
        stages += ProjectCreationProgress.Stage("Running database migrations…", "Database migrated", 65)
        if (options.testing != "phpunit") {
            stages += ProjectCreationProgress.Stage("Setting up Pest…", "Pest installed", 76)
            stages += ProjectCreationProgress.Stage("Initializing Pest…", "Pest initialized", 82)
            stages += ProjectCreationProgress.Stage("Fixing test code style…", "Test code style fixed", 85)
        }
        if (options.installNode) {
            stages += ProjectCreationProgress.Stage("Installing npm packages…", "Packages installed", 91) {
                nodeDetail(dir)
            }
            stages += ProjectCreationProgress.Stage("Building assets…", "Assets built", 95)
        }
        if (options.boost) {
            stages += ProjectCreationProgress.Stage("Setting up Laravel Boost…", "Boost installed", 97)
            stages += ProjectCreationProgress.Stage("Configuring Laravel Boost…", "Boost configured", 98)
        }
        return stages
    }

    private fun composerDetail(dir: File): String? {
        val count = ProjectCreationProgress.composerPackageCount(dir)
        return when {
            count > 0 -> "($count packages)"
            File(dir, "composer.json").exists() -> "(preparing dependencies)"
            else -> null
        }
    }

    private fun nodeDetail(dir: File): String? {
        val count = ProjectCreationProgress.nodeModuleCount(dir)
        return if (count > 0) "($count packages)" else null
    }

    private fun copyTemplate(assetDir: String, destDir: File, replacements: Map<String, String>) {
        destDir.mkdirs()
        val children = context.assets.list(assetDir) ?: emptyArray()
        if (children.isEmpty()) {
            // A file, not a folder.
            val bytes = context.assets.open(assetDir).use { it.readBytes() }
            var text = String(bytes, Charsets.UTF_8)
            for ((key, value) in replacements) text = text.replace(key, value)
            val relative = assetDir.substringAfterLast("/")
            writeTextFile(File(destDir, relative), text)
            return
        }
        for (child in children) {
            val childAsset = "$assetDir/$child"
            val subChildren = context.assets.list(childAsset) ?: emptyArray()
            if (subChildren.isEmpty()) {
                val bytes = context.assets.open(childAsset).use { it.readBytes() }
                var text = String(bytes, Charsets.UTF_8)
                for ((key, value) in replacements) text = text.replace(key, value)
                writeTextFile(File(destDir, child), text)
            } else {
                copyTemplate(childAsset, File(destDir, child), replacements)
            }
        }
    }

    private fun writeTextFile(file: File, text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text)
    }
}
