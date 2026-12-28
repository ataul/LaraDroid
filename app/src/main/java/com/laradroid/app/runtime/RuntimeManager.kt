package com.laradroid.app.runtime

import android.content.Context
import android.os.Build
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * Installs and describes the PHP, Go and Rust runtimes.
 * Runtime binaries come from the public Termux package repository and are
 * extracted into the app-private prefix folder.
 */
class RuntimeManager(private val context: Context) {

    val filesDir: File = context.filesDir
    val prefix = File(filesDir, "usr")
    val home = File(filesDir, "home")
    val tmp = File(filesDir, "tmp")
    val sitesDir = File(filesDir, "sites")
    val cacheDir = File(context.cacheDir, "debs")
    val certFile = File(prefix, "etc/tls/cert.pem")
    val phpIni = File(prefix, "etc/php.ini")
    val composerPhar = File(prefix, "bin/composer.phar")
    val composerBin = File(prefix, "bin/composer")
    val laravelBin = File(prefix, "bin/laravel")
    val log = AppLog(File(filesDir, "logs/laradroid.log"))

    init {
        listOf(prefix, home, tmp, sitesDir, cacheDir, File(prefix, "etc/tls")).forEach { it.mkdirs() }
    }

    fun arch(): String = TermuxRepo.archFor(Build.SUPPORTED_ABIS.toList())

    fun info(type: RuntimeType): RuntimeInfo {
        val marker = File(prefix, ".laradroid-${type.key}")
        val installed = marker.exists() && binaryFor(type).exists()
        return RuntimeInfo(type, installed, if (installed) marker.readText().trim().ifEmpty { null } else null)
    }

    private fun binaryFor(type: RuntimeType): File = when (type) {
        RuntimeType.PHP -> File(prefix, "bin/php")
        RuntimeType.GO -> File(prefix, "bin/go")
        RuntimeType.RUST -> File(prefix, "bin/rustc")
    }

    suspend fun install(type: RuntimeType, onProgress: (String, Int?) -> Unit) =
        withContext(Dispatchers.IO) {
            log.append("install:${type.key}", "Installing ${type.label} runtime on ${arch()}")
            val roots = ROOTS.getValue(type)
            val version = installPackages(roots, onProgress)
            onProgress("Final setup…", 99)
            postInstall(type, version)
            log.append("install:${type.key}", "Installed ${type.label} $version")
            onProgress("Installed", 100)
        }

    /** Downloads and extracts the given packages and their dependencies. Returns the first root version. */
    suspend fun installPackages(roots: List<String>, onProgress: (String, Int?) -> Unit): String =
        withContext(Dispatchers.IO) {
            onProgress("Loading package list…", null)
            val index = fetchIndex(arch())
            val packages = TermuxRepo.resolve(index, roots)
            val total = packages.sumOf { it.size }.coerceAtLeast(1L)
            var done = 0L
            cacheDir.mkdirs()
            for (pkg in packages) {
                val deb = File(cacheDir, pkg.name + ".deb")
                val pct = ((done * 100) / total).toInt().coerceIn(0, 99)
                if (!deb.exists() || (pkg.size > 0 && deb.length() != pkg.size)) {
                    onProgress("Downloading ${pkg.name} ${pkg.version}…", pct)
                    downloadTo(TermuxRepo.debUrl(pkg), deb, pkg.size.takeIf { it > 0 })
                }
                onProgress("Extracting ${pkg.name}…", pct)
                DebExtractor.extract(deb, prefix)
                deb.delete()
                done += pkg.size
            }
            fixShellPaths()
            packages.first { it.name == roots.first() }.version
        }

    /** Patches already installed runtimes (from older app versions). Safe to call often. */
    @Synchronized
    fun ensureShellFix() {
        val marker = File(prefix, ".laradroid-shellfix-1")
        if (marker.exists()) return
        try {
            val changed = ShellPathFixer.patch(prefix)
            marker.writeText("ok")
            if (changed > 0) log.append("runtime", "Fixed shell path in $changed files")
        } catch (e: Exception) {
            log.append("runtime", "Shell path fix failed: ${e.message}")
        }
    }

    private fun fixShellPaths() {
        try {
            val changed = ShellPathFixer.patch(prefix)
            File(prefix, ".laradroid-shellfix-1").writeText("ok")
            if (changed > 0) log.append("runtime", "Fixed shell path in $changed files")
        } catch (e: Exception) {
            log.append("runtime", "Shell path fix failed: ${e.message}")
        }
    }

    private fun postInstall(type: RuntimeType, version: String) {
        if (!certFile.exists()) {
            certFile.parentFile?.mkdirs()
            context.assets.open("cacert.pem").use { input ->
                certFile.outputStream().use { out -> input.copyTo(out) }
            }
        }
        writePhpIni()
        when (type) {
            RuntimeType.PHP -> {
                ensureLaravelInstaller(File(prefix, "bin/php").absolutePath)
            }
            RuntimeType.GO -> {
                File(home, "go").mkdirs()
            }
            RuntimeType.RUST -> {
                File(home, ".cargo").mkdirs()
            }
        }
        File(prefix, ".laradroid-${type.key}").writeText(version)
    }

    /** Ensures Composer and the Laravel installer are available inside the prefix. */
    @Synchronized
    fun ensureLaravelInstaller(php: String = File(prefix, "bin/php").absolutePath) {
        ensureBinWrappers(php)
        val installerProxy = File(home, ".composer/vendor/bin/laravel")
        if (installerProxy.exists() && laravelBin.exists()) return
        if (!composerPhar.exists() || composerPhar.length() < 500_000) {
            downloadTo("https://getcomposer.org/download/latest-stable/composer.phar", composerPhar, null)
            if (composerPhar.length() < 500_000) {
                composerPhar.delete()
                throw IllegalStateException("Composer download looks incomplete")
            }
        }
        writeBinWrapper(composerBin, php, composerPhar)
        log.append("install:php", "Installing laravel/installer…")
        val code = runCommand(
            command = listOf(
                php,
                composerPhar.absolutePath,
                "global", "require", "laravel/installer",
                "--no-interaction",
                "--no-progress"
            ),
            cwd = home,
            extraEnv = mapOf("COMPOSER_PROCESS_TIMEOUT" to "1200"),
            onLine = { line -> log.append("composer", line.trimEnd()) }
        )
        if (code != 0 || !installerProxy.exists()) {
            throw IllegalStateException("Could not install the Laravel installer (exit $code)")
        }
        writeBinWrapper(laravelBin, php, installerProxy)
        log.append("install:php", "Laravel installer ready")
    }

    /** Recreates missing local wrappers for Composer and the Laravel installer without downloading anything. */
    @Synchronized
    fun ensureBinWrappers(php: String = File(prefix, "bin/php").absolutePath) {
        if (composerPhar.isFile && composerPhar.length() >= 500_000 &&
            !isWrapperFor(composerBin, composerPhar.name)
        ) {
            writeBinWrapper(composerBin, php, composerPhar)
        }
        val installerProxy = File(home, ".composer/vendor/bin/laravel")
        if (installerProxy.isFile && !isWrapperFor(laravelBin, installerProxy.absolutePath)) {
            writeBinWrapper(laravelBin, php, installerProxy)
        }
        for (wrapper in listOf(composerBin, laravelBin)) {
            if (wrapper.isFile && !wrapper.canExecute() && !wrapper.setExecutable(true)) {
                wrapper.setExecutable(true, false)
            }
        }
    }

    private fun isWrapperFor(wrapper: File, target: String): Boolean =
        wrapper.isFile && runCatching { wrapper.readText().contains(target) }.getOrDefault(false)

    private fun writeBinWrapper(dest: File, php: String, target: File) {
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        dest.writeText(
            "#!/system/bin/sh\nexec ${ShellScripts.quote(php)} ${ShellScripts.quote(target.absolutePath)} \"\$@\"\n"
        )
        if (!dest.setExecutable(true)) dest.setExecutable(true, false)
    }

    private fun writePhpIni() {
        val cert = certFile.absolutePath
        phpIni.parentFile?.mkdirs()
        phpIni.writeText(
            """
            memory_limit = 512M
            date.timezone = UTC
            display_errors = On
            error_reporting = E_ALL
            variables_order = "EGPCS"
            openssl.cafile = "$cert"
            curl.cainfo = "$cert"
            opcache.enable_cli = 0
            """.trimIndent() + "\n"
        )
    }

    fun env(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val bin = File(prefix, "bin").absolutePath
        val lib = File(prefix, "lib").absolutePath
        val map = mutableMapOf(
            "HOME" to home.absolutePath,
            "PREFIX" to prefix.absolutePath,
            "PATH" to "$bin:/system/bin:/system/xbin",
            "LD_LIBRARY_PATH" to lib,
            "TMPDIR" to tmp.absolutePath,
            "PHPRC" to phpIni.absolutePath,
            "PHP_INI_SCAN_DIR" to "",
            "SSL_CERT_FILE" to certFile.absolutePath,
            "CURL_CA_BUNDLE" to certFile.absolutePath,
            "COMPOSER_HOME" to File(home, ".composer").absolutePath,
            "COMPOSER_CACHE_DIR" to File(home, ".composer/cache").absolutePath,
            "COMPOSER_NO_INTERACTION" to "1",
            "COMPOSER_ALLOW_SUPERUSER" to "1",
            "COMPOSER_MEMORY_LIMIT" to "-1",
            "GOPATH" to File(home, "go").absolutePath,
            "GOCACHE" to File(filesDir, "cache/go-build").absolutePath,
            "GOTMPDIR" to tmp.absolutePath,
            "GO111MODULE" to "on",
            "CGO_ENABLED" to "0",
            "CARGO_HOME" to File(home, ".cargo").absolutePath,
            "LANG" to "C.UTF-8",
            "TERM" to "dumb",
            "CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER" to "clang",
            "CARGO_TARGET_AARCH64_UNKNOWN_LINUX_ANDROID_LINKER" to "clang",
            "CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER" to "clang",
            "CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER" to "clang",
            "CARGO_TARGET_I686_LINUX_ANDROID_LINKER" to "clang"
        )
        File(prefix, "lib/go").takeIf { it.isDirectory }?.let { map["GOROOT"] = it.absolutePath }
        File(prefix, "libexec/git-core").takeIf { it.isDirectory }?.let {
            map["GIT_EXEC_PATH"] = it.absolutePath
        }
        File(prefix, "share/git-core/templates").takeIf { it.isDirectory }?.let {
            map["GIT_TEMPLATE_DIR"] = it.absolutePath
        }
        File(prefix, "etc/tls/openssl.cnf").takeIf { it.exists() }?.let {
            map["OPENSSL_CONF"] = it.absolutePath
        }
        map.putAll(extra)
        return map
    }

    /** Runs a command and returns its exit code. Output lines go to [onLine]. */
    fun runCommand(
        command: List<String>,
        cwd: File,
        onLine: (String) -> Unit,
        extraEnv: Map<String, String> = emptyMap()
    ): Int {
        val pb = ProcessBuilder(command)
            .directory(cwd)
            .redirectErrorStream(true)
        pb.environment().putAll(env(extraEnv))
        log.append("command", command.joinToString(" ") + " (cwd=${cwd.absolutePath})")
        val process = pb.start()
        process.inputStream.bufferedReader().use { reader ->
            reader.forEachLine { onLine(it) }
        }
        val code = process.waitFor()
        log.append("command", "exit $code: ${command.firstOrNull()?.substringAfterLast('/') ?: ""}")
        return code
    }

    fun fetchIndex(arch: String): Map<String, TermuxPackage> {
        val conn = openConnection(TermuxRepo.indexUrl(arch))
        val list = GZIPInputStream(conn.inputStream).use { TermuxRepo.parseIndex(it) }
        return list.associateBy { it.name }
    }

    fun downloadTo(url: String, dest: File, expectedSize: Long? = null) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        openConnection(url).inputStream.use { input ->
            part.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
        }
        if (expectedSize != null && expectedSize > 0 && part.length() != expectedSize) {
            part.delete()
            throw IllegalStateException("Download size mismatch for ${dest.name}")
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
    }

    private fun openConnection(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "LaraDroid/1.0")
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("Server returned HTTP $code for $url")
        }
        return conn
    }

    companion object {
        val ROOTS: Map<RuntimeType, List<String>> = mapOf(
            RuntimeType.PHP to listOf("php", "unzip"),
            RuntimeType.GO to listOf("golang"),
            RuntimeType.RUST to listOf("rust")
        )
    }
}
