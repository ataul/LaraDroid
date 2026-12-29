package com.laradroid.app.runtime

import android.content.Context
import android.os.Build
import com.laradroid.app.model.PhpExtensionInfo
import com.laradroid.app.model.PhpVersionInfo
import com.laradroid.app.model.PhpVersionSource
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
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
    val phpVersionsDir = File(filesDir, "php-versions")
    val extensionDir = File(prefix, "lib/php")
    val phpConfDir = File(prefix, "etc/php/conf.d")
    val phpExtensionsMarker = File(prefix, ".laradroid-php-extensions")
    val mariaData = File(prefix, "var/lib/mysql")
    private val mariaInitMarker = File(prefix, ".laradroid-mariadb-init")
    val pgData = File(filesDir, "data/postgresql")
    val certFile = File(prefix, "etc/tls/cert.pem")
    val phpIni = File(prefix, "etc/php.ini")
    val composerPhar = File(prefix, "bin/composer.phar")
    val composerBin = File(prefix, "bin/composer")
    val laravelBin = File(prefix, "bin/laravel")
    val log = AppLog(File(filesDir, "logs/laradroid.log"))
    val phpVersions = PhpVersionManager(phpVersionsDir, prefix)

    val phpBin: File get() = phpVersions.activeBinary()

    init {
        listOf(
            prefix, home, tmp, sitesDir, cacheDir, phpVersionsDir, extensionDir, phpConfDir,
            mariaData, pgData, File(prefix, "etc/tls"), File(prefix, "var/run")
        ).forEach {
            it.mkdirs()
        }
    }

    fun arch(): String = TermuxRepo.archFor(Build.SUPPORTED_ABIS.toList())

    fun info(type: RuntimeType): RuntimeInfo {
        if (type == RuntimeType.PHP) {
            val active = phpVersions.activeVersion()
            if (active != null && File(active.binaryPath).isFile) {
                return RuntimeInfo(type, true, active.version)
            }
        }
        val marker = File(prefix, ".laradroid-${type.key}")
        val installed = marker.exists() && binaryFor(type).exists()
        return RuntimeInfo(type, installed, if (installed) marker.readText().trim().ifEmpty { null } else null)
    }

    private fun binaryFor(type: RuntimeType): File = when (type) {
        RuntimeType.PHP -> File(prefix, "bin/php")
        RuntimeType.GO -> File(prefix, "bin/go")
        RuntimeType.RUST -> File(prefix, "bin/rustc")
        RuntimeType.NODE -> File(prefix, "bin/node")
        RuntimeType.MARIADB -> File(prefix, "bin/mariadbd")
        RuntimeType.POSTGRESQL -> File(prefix, "bin/postgres")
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
            installResolved(packages, onProgress)
            packages.first { it.name == roots.first() }.version
        }

    /** Downloads and extracts the given resolved package list into the prefix. */
    private suspend fun installResolved(
        packages: List<TermuxPackage>,
        onProgress: (String, Int?) -> Unit
    ) = withContext(Dispatchers.IO) {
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
        tmp.mkdirs()
        ensurePhpIni()
        when (type) {
            RuntimeType.PHP -> {
                File(prefix, ".laradroid-php").writeText(version)
                runCatching { phpVersions.selectVersion(PhpVersionManager.TERMUX_ID) }
                ensureLaravelInstaller(phpBin.absolutePath)
            }
            RuntimeType.GO -> {
                File(home, "go").mkdirs()
                File(prefix, ".laradroid-${type.key}").writeText(version)
            }
            RuntimeType.RUST -> {
                File(home, ".cargo").mkdirs()
                File(prefix, ".laradroid-${type.key}").writeText(version)
            }
            RuntimeType.NODE -> {
                File(home, ".npm").mkdirs()
                File(prefix, ".laradroid-${type.key}").writeText(version)
            }
            RuntimeType.MARIADB -> {
                mariaData.mkdirs()
                File(prefix, "var/run").mkdirs()
                initMariaDb()
                File(prefix, ".laradroid-${type.key}").writeText(version)
            }
            RuntimeType.POSTGRESQL -> {
                pgData.mkdirs()
                initPostgres()
                File(prefix, ".laradroid-${type.key}").writeText(version)
            }
        }
    }

    /** Best-effort database initialization. Failures stay in the log; the tools still install. */
    private fun initMariaDb() {
        val systemTables = File(mariaData, "mysql/db.frm").exists() ||
            File(mariaData, "mysql/global_priv.frm").exists() ||
            File(mariaData, "mysql/db.ibd").exists()
        if (File(mariaData, "mysql").isDirectory && (mariaInitMarker.isFile || systemTables)) return
        doInitMariaDb()
    }

    private fun doInitMariaDb(): Int {
        val script = File(prefix, "bin/mariadb-install-db")
        if (!script.isFile) return -1
        // Termux's mariadb-install-db hard-codes /data/data/com.termux/files/usr paths.
        // Rewrite them to this app's prefix (and fix the shebang) so it can run here.
        runCatching {
            val original = script.readText()
            val patched = original
                .replace("#!/data/data/com.termux/files/usr/bin/sh", "#!/system/bin/sh")
                .replace("/data/data/com.termux/files/usr", prefix.absolutePath)
            if (patched != original) script.writeText(patched)
        }
        return try {
            val code = runCommand(
                command = listOf(
                    "/system/bin/sh", script.absolutePath,
                    "--datadir=${mariaData.absolutePath}",
                    "--auth-root-authentication-method=normal"
                ),
                cwd = home,
                onLine = { line -> log.append("mariadb", line.trimEnd()) }
            )
            log.append("runtime", "MariaDB init exit $code")
            if (code == 0) mariaInitMarker.writeText("ok")
            code
        } catch (e: Exception) {
            log.append("runtime", "MariaDB init failed: ${e.message}")
            -1
        }
    }

    /**
     * Moves the existing MariaDB data directory to a backup folder and creates a fresh
     * system database. The old data stays in mysql-backup-<time> under prefix/var/lib.
     */
    fun reinitMariaDb(): Boolean {
        if (mariaData.exists()) {
            val backup = File(prefix, "var/lib/mysql-backup-${System.currentTimeMillis()}")
            val moved = mariaData.renameTo(backup)
            if (!moved) {
                runCatching { mariaData.copyRecursively(backup, overwrite = true) }
                mariaData.deleteRecursively()
            }
            if (mariaData.exists()) {
                log.append("runtime", "Could not move broken MariaDB data aside")
                return false
            }
            log.append("runtime", "Moved MariaDB data to ${backup.absolutePath}")
        }
        mariaData.mkdirs()
        mariaInitMarker.delete()
        val code = doInitMariaDb()
        log.append("runtime", "MariaDB reinit exit $code")
        return code == 0
    }

    private fun initPostgres() {
        if (File(pgData, "PG_VERSION").isFile) return
        val initdb = File(prefix, "bin/initdb")
        if (!initdb.isFile) return
        try {
            val code = runCommand(
                command = listOf(
                    initdb.absolutePath,
                    "-D", pgData.absolutePath,
                    "-L", File(prefix, "share/postgresql").absolutePath,
                    "-U", "postgres",
                    "--auth=trust",
                    "--encoding=UTF8",
                    "--locale=C"
                ),
                cwd = home,
                onLine = { line -> log.append("postgresql", line.trimEnd()) }
            )
            log.append("runtime", "PostgreSQL init exit $code")
        } catch (e: Exception) {
            log.append("runtime", "PostgreSQL init failed: ${e.message}")
        }
    }

    fun listPhpExtensions(): List<PhpExtensionInfo> =
        PhpExtensions.list(installedPhpExtensionPackages())

    private fun installedPhpExtensionPackages(): Set<String> =
        if (phpExtensionsMarker.isFile) {
            PhpExtensions.parseInstalled(runCatching { phpExtensionsMarker.readText() }.getOrDefault(""))
        } else {
            emptySet()
        }

    /** Installs a PHP extension package (for example php-gd) from the Termux repository. */
    suspend fun installPhpExtension(packageName: String, onProgress: (String, Int?) -> Unit) =
        withContext(Dispatchers.IO) {
            val extension = PhpExtensions.byPackage(packageName)
                ?: throw IllegalArgumentException("Unknown PHP extension: $packageName")
            if (!info(RuntimeType.PHP).installed) {
                throw IllegalStateException("Install the PHP runtime first, then add extensions.")
            }
            log.append("install:php", "Installing PHP extension ${extension.name} ($packageName)")
            onProgress("Loading package list…", null)
            val index = fetchIndex(arch())
            val phpNames = if (File(prefix, "bin/php").isFile) {
                TermuxRepo.resolve(index, listOf("php")).map { it.name }.toSet()
            } else {
                emptySet()
            }
            val packages = TermuxRepo.resolve(index, listOf(packageName))
                .filterNot { it.name in phpNames }
            if (packages.isEmpty()) {
                throw IllegalStateException("No packages to install for $packageName")
            }
            installResolved(packages, onProgress)
            onProgress("Configuring extension…", 99)
            ensurePhpIni()
            val installed = installedPhpExtensionPackages() + packageName
            phpExtensionsMarker.writeText(PhpExtensions.formatInstalled(installed))
            log.append("install:php", "Installed PHP extension ${extension.name}")
            onProgress("Installed", 100)
        }

    /** Ensures Composer and the Laravel installer are available inside the prefix. */
    @Synchronized
    fun ensureLaravelInstaller(php: String = phpBin.absolutePath) {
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
    fun ensureBinWrappers(php: String = phpBin.absolutePath) {
        if (composerPhar.isFile && composerPhar.length() >= 500_000 &&
            !isWrapperFor(composerBin, php, composerPhar.name)
        ) {
            writeBinWrapper(composerBin, php, composerPhar)
        }
        val installerProxy = File(home, ".composer/vendor/bin/laravel")
        if (installerProxy.isFile && !isWrapperFor(laravelBin, php, installerProxy.absolutePath)) {
            writeBinWrapper(laravelBin, php, installerProxy)
        }
        for (wrapper in listOf(composerBin, laravelBin)) {
            if (wrapper.isFile && !wrapper.canExecute() && !wrapper.setExecutable(true)) {
                wrapper.setExecutable(true, false)
            }
        }
    }

    private fun isWrapperFor(wrapper: File, php: String, target: String): Boolean {
        if (!wrapper.isFile) return false
        val text = runCatching { wrapper.readText() }.getOrDefault("")
        return text.contains(ShellScripts.quote(php)) && text.contains(target)
    }

    private fun writeBinWrapper(dest: File, php: String, target: File) {
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        dest.writeText(
            "#!/system/bin/sh\nexec ${ShellScripts.quote(php)} ${ShellScripts.quote(target.absolutePath)} \"\$@\"\n"
        )
        if (!dest.setExecutable(true)) dest.setExecutable(true, false)
    }

    private val phpIniMigrationMarker get() = File(prefix, ".laradroid-phpini-extdir-1")

    fun defaultPhpIniContent(): String =
        PhpIni.defaultContent(certFile.absolutePath, tmp.absolutePath, extensionDir.absolutePath)

    private fun writePhpIni() {
        tmp.mkdirs()
        phpIni.parentFile?.mkdirs()
        phpIni.writeText(defaultPhpIniContent())
        phpIniMigrationMarker.writeText("ok")
    }

    /** Creates php.ini if missing or runs the one-time OPcache/temp-dir migration for existing installs. */
    @Synchronized
    fun ensurePhpIni() {
        tmp.mkdirs()
        if (!phpIni.exists()) {
            writePhpIni()
            return
        }
        if (phpIniMigrationMarker.exists()) return
        try {
            val current = phpIni.readText()
            val updated = PhpIni.ensureSafeDefaults(current, tmp.absolutePath, certFile.absolutePath, extensionDir.absolutePath)
            if (updated != current) {
                phpIni.writeText(updated)
                log.append("runtime", "Updated php.ini with OPcache and temp directory defaults")
            }
            phpIniMigrationMarker.writeText("ok")
        } catch (e: Exception) {
            log.append("runtime", "php.ini migration failed: ${e.message}")
        }
    }

    fun readPhpIni(): String {
        ensurePhpIni()
        return phpIni.readText()
    }

    @Synchronized
    fun savePhpIni(content: String) {
        tmp.mkdirs()
        phpIni.parentFile?.mkdirs()
        phpIni.writeText(content)
        phpIniMigrationMarker.writeText("ok")
        log.append("runtime", "Saved php.ini (${content.length} chars)")
    }

    @Synchronized
    fun resetPhpIni(): String {
        writePhpIni()
        log.append("runtime", "Reset php.ini to defaults")
        return phpIni.readText()
    }

    fun listPhpVersions(): List<PhpVersionInfo> = phpVersions.listVersions()

    @Synchronized
    fun selectPhpVersion(id: String): PhpVersionInfo {
        val selected = phpVersions.selectVersion(id)
        ensureBinWrappers(selected.binaryPath)
        log.append("runtime", "Switched active PHP version to ${selected.label}")
        return selected
    }

    @Synchronized
    fun deletePhpVersion(id: String) {
        phpVersions.deleteVersion(id)
        ensureBinWrappers(phpBin.absolutePath)
        log.append("runtime", "Removed custom PHP version: $id")
    }

    suspend fun installPhpFromStream(
        input: InputStream,
        fileName: String,
        label: String?,
        activate: Boolean = true,
        onProgress: (String, Int?) -> Unit
    ): PhpVersionInfo = withContext(Dispatchers.IO) {
        cacheDir.mkdirs()
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "php-package.deb" }
        val tempFile = File(cacheDir, "import-$safeName")
        try {
            onProgress("Copying $safeName…", null)
            input.use { src ->
                tempFile.outputStream().use { out -> src.copyTo(out, 64 * 1024) }
            }
            onProgress("Extracting $safeName…", 60)
            var installed = phpVersions.installFromArchive(tempFile, label, PhpVersionSource.IMPORTED)
            installed = maybeRefineDetectedVersion(installed, label)
            if (activate) selectPhpVersion(installed.id)
            log.append("install:php", "Imported PHP version ${installed.label}")
            onProgress("Installed", 100)
            if (activate) installed.copy(active = true) else installed
        } finally {
            tempFile.delete()
        }
    }

    suspend fun installPhpFromUrl(
        rawUrl: String,
        label: String?,
        activate: Boolean = true,
        onProgress: (String, Int?) -> Unit
    ): PhpVersionInfo = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            throw IllegalArgumentException("URL must start with https:// or http://")
        }
        val lower = url.substringBefore('?').lowercase()
        val isArchive = listOf(".deb", ".tar.gz", ".tgz", ".tar.xz", ".txz", ".tar").any { lower.endsWith(it) }

        var installed = if (isArchive) {
            val fileName = url.substringBefore('?').substringAfterLast('/').ifBlank { "php-package.deb" }
            val tempFile = File(cacheDir, "url-$fileName")
            try {
                onProgress("Downloading $fileName…", 20)
                downloadTo(url, tempFile, null)
                onProgress("Extracting $fileName…", 70)
                phpVersions.installFromArchive(tempFile, label, PhpVersionSource.CUSTOM_URL)
            } finally {
                tempFile.delete()
            }
        } else {
            val repoBase = if (lower.endsWith("packages.gz")) {
                url.substringBefore("/dists/").trimEnd('/') + "/"
            } else {
                url.trimEnd('/') + "/"
            }
            val indexUrl = if (lower.endsWith("packages.gz")) {
                url
            } else {
                "${repoBase}dists/stable/main/binary-${arch()}/Packages.gz"
            }
            onProgress("Loading package list…", null)
            val conn = openConnection(indexUrl)
            val index = GZIPInputStream(conn.inputStream).use { TermuxRepo.parseIndex(it) }
                .associateBy { it.name }
            val packages = TermuxRepo.resolve(index, listOf("php"))
            val total = packages.sumOf { it.size }.coerceAtLeast(1L)
            var done = 0L
            val staging = phpVersions.createStagingDir()
            try {
                cacheDir.mkdirs()
                for (pkg in packages) {
                    val deb = File(cacheDir, "custom-${pkg.name}.deb")
                    val pct = ((done * 100) / total).toInt().coerceIn(0, 95)
                    onProgress("Downloading ${pkg.name} ${pkg.version}…", pct)
                    downloadTo(repoBase + pkg.filename, deb, pkg.size.takeIf { it > 0 })
                    onProgress("Extracting ${pkg.name}…", pct)
                    DebExtractor.extract(deb, staging)
                    deb.delete()
                    done += pkg.size
                }
                val phpPkg = packages.first { it.name == "php" }
                phpVersions.finalizeStaging(staging, "php_${phpPkg.version}.deb", label, PhpVersionSource.CUSTOM_URL)
            } catch (e: Exception) {
                staging.deleteRecursively()
                throw e
            }
        }

        installed = maybeRefineDetectedVersion(installed, label)
        if (activate) selectPhpVersion(installed.id)
        log.append("install:php", "Installed PHP version ${installed.label} from $url")
        onProgress("Installed", 100)
        if (activate) installed.copy(active = true) else installed
    }

    private fun maybeRefineDetectedVersion(info: PhpVersionInfo, labelInput: String?): PhpVersionInfo {
        if (!labelInput.isNullOrBlank()) return info
        val detected = probePhpVersion(File(info.binaryPath), info.rootDir?.let { File(it, "lib") })
            ?: return info
        if (detected == info.version) return info
        return runCatching { phpVersions.updateVersionMetadata(info.id, detected) }.getOrDefault(info)
    }

    private fun probePhpVersion(phpExe: File, libDir: File?): String? = runCatching {
        val pb = ProcessBuilder(phpExe.absolutePath, "-r", "echo PHP_VERSION;")
            .redirectErrorStream(true)
        val envMap = env()
        val baseLib = File(prefix, "lib").absolutePath
        pb.environment().putAll(envMap)
        if (libDir != null && libDir.isDirectory) {
            pb.environment()["LD_LIBRARY_PATH"] = "${libDir.absolutePath}:$baseLib"
        }
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = proc.waitFor()
        if (code == 0 && Regex("^\\d+\\.\\d+(?:\\.\\d+)?").containsMatchIn(out)) out else null
    }.getOrNull()

    fun env(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val prefixBin = File(prefix, "bin").absolutePath
        val prefixLib = File(prefix, "lib").absolutePath
        val activePhpRoot = phpVersions.activeRootDir()
        val path = buildList {
            if (activePhpRoot != null) add(File(activePhpRoot, "bin").absolutePath)
            add(prefixBin)
            add("/system/bin")
            add("/system/xbin")
        }.joinToString(":")
        val ldLibPath = buildList {
            val customLib = activePhpRoot?.let { File(it, "lib") }?.takeIf { it.isDirectory }
            if (customLib != null) add(customLib.absolutePath)
            add(prefixLib)
        }.joinToString(":")

        val map = mutableMapOf(
            "HOME" to home.absolutePath,
            "PREFIX" to prefix.absolutePath,
            "PATH" to path,
            "LD_LIBRARY_PATH" to ldLibPath,
            "TMPDIR" to tmp.absolutePath,
            "PHPRC" to phpIni.absolutePath,
            "PHP_INI_SCAN_DIR" to phpConfDir.absolutePath,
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
            "NPM_CONFIG_CACHE" to File(home, ".npm").absolutePath,
            "PGDATA" to pgData.absolutePath,
            "MYSQL_UNIX_PORT" to File(tmp, "mysqld.sock").absolutePath,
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
            RuntimeType.RUST to listOf("rust"),
            RuntimeType.NODE to listOf("nodejs", "npm"),
            RuntimeType.MARIADB to listOf("mariadb"),
            RuntimeType.POSTGRESQL to listOf("postgresql")
        )
    }
}
