package com.laradroid.app.site

import android.content.Context
import com.laradroid.app.model.Site
import com.laradroid.app.model.SiteType
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Creates the files of a new site.
 * - Laravel: runs `laravel new` via the Laravel installer.
 * - Go / Rust: copies a self-contained starter web app from assets.
 */
class ProjectCreator(private val context: Context, private val rt: RuntimeManager) {

    suspend fun create(site: Site, onProgress: (String) -> Unit) = withContext(Dispatchers.IO) {
        val dir = File(site.dir)
        if (dir.exists()) dir.deleteRecursively()
        dir.parentFile?.mkdirs()
        when (site.type) {
            SiteType.LARAVEL_PHP -> createLaravel(site, dir, onProgress)
            SiteType.GO -> copyTemplate(
                "templates/go",
                dir,
                mapOf(
                    "__APP_NAME__" to site.name,
                    "__MODULE__" to "laradroid/${site.name}"
                )
            )
            SiteType.RUST -> copyTemplate(
                "templates/rust",
                dir,
                mapOf(
                    "__APP_NAME__" to site.name,
                    "__CRATE_NAME__" to site.name.replace('-', '_')
                )
            )
        }
        if (!dir.isDirectory) throw IllegalStateException("Project folder was not created")
    }

    private fun createLaravel(site: Site, dir: File, onProgress: (String) -> Unit) {
        val tail = ArrayDeque<String>()
        rt.ensurePhpIni()
        val php = rt.phpBin.absolutePath
        rt.ensureLaravelInstaller(php)
        onProgress("Running laravel new…")
        rt.log.append("create:${site.type.key}", "Creating site '${site.name}' in ${dir.absolutePath}")
        val code = rt.runCommand(
            command = listOf(
                "/system/bin/sh",
                rt.laravelBin.absolutePath,
                "new",
                dir.absolutePath,
                "--no-interaction",
                "--database=sqlite",
                "--no-node",
                "--no-boost"
            ),
            cwd = rt.sitesDir,
            extraEnv = mapOf("COMPOSER_PROCESS_TIMEOUT" to "1200"),
            onLine = { line ->
                val clean = line.trimEnd()
                onProgress(clean.trim().take(180))
                rt.log.append("laravel", clean)
                synchronized(tail) {
                    tail.addLast(clean)
                    if (tail.size > 60) tail.removeFirst()
                }
            }
        )
        if (code != 0 || !File(dir, "public/index.php").exists()) {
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
