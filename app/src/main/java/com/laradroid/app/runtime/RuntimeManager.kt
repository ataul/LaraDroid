package com.laradroid.app.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import android.os.Build
import com.laradroid.app.model.PhpExtensionInfo
import com.laradroid.app.model.PhpVersionInfo
import com.laradroid.app.model.PhpVersionSource
import com.laradroid.app.model.RuntimeInfo
import com.laradroid.app.model.RuntimeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.net.HttpURLConnection
import java.net.URL
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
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

    /** Removes the runtime program files and marker. Database data is kept. */
    suspend fun uninstall(type: RuntimeType) = withContext(Dispatchers.IO) {
        val binaries = when (type) {
            RuntimeType.PHP -> listOf("php")
            RuntimeType.GO -> listOf("go")
            RuntimeType.RUST -> listOf("rustc")
            RuntimeType.NODE -> listOf("node")
            RuntimeType.MARIADB -> listOf(
                "mariadbd", "mariadb", "mariadb-admin", "mariadb-dump", "mariadb-install-db"
            )
            RuntimeType.POSTGRESQL -> listOf("postgres", "psql", "initdb", "pg_ctl")
        }
        for (name in binaries) {
            val file = File(prefix, "bin/$name")
            if (file.exists() && !file.delete()) {
                throw IllegalStateException("Could not remove ${type.label} file: $name")
            }
        }
        File(prefix, ".laradroid-${type.key}").delete()
        log.append("uninstall:${type.key}", "Uninstalled ${type.label} runtime")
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
        refreshGoResolvConf()
        val marker = File(prefix, ".laradroid-shellfix-3")
        if (marker.exists()) return
        try {
            val changed = ShellPathFixer.patch(prefix)
            val dnsChanged = ShellPathFixer.patchGoResolvConf(prefix)
            val shmemChanged = ShellPathFixer.patchAndroidShmem(prefix, tmp)
            refreshGoResolvConf()
            ShellPathFixer.clearAndroidShmemKeys(tmp)
            marker.writeText("ok")
            if (changed > 0) log.append("runtime", "Fixed shell path in $changed files")
            if (dnsChanged > 0) log.append("runtime", "Fixed Go DNS config in $dnsChanged files")
            if (shmemChanged > 0) log.append("runtime", "Fixed libandroid-shmem tmp path")
        } catch (e: Exception) {
            log.append("runtime", "Shell path fix failed: ${e.message}")
        }
    }

    @Synchronized
    private fun fixShellPaths() {
        try {
            val changed = ShellPathFixer.patch(prefix)
            val dnsChanged = ShellPathFixer.patchGoResolvConf(prefix)
            val shmemChanged = ShellPathFixer.patchAndroidShmem(prefix, tmp)
            refreshGoResolvConf()
            ShellPathFixer.clearAndroidShmemKeys(tmp)
            File(prefix, ".laradroid-shellfix-3").writeText("ok")
            if (changed > 0) log.append("runtime", "Fixed shell path in $changed files")
            if (dnsChanged > 0) log.append("runtime", "Fixed Go DNS config in $dnsChanged files")
            if (shmemChanged > 0) log.append("runtime", "Fixed libandroid-shmem tmp path")
        } catch (e: Exception) {
            log.append("runtime", "Shell path fix failed: ${e.message}")
        }
    }

    /**
     * PostgreSQL calls shmget() even with shared_memory_type=mmap. Make sure
     * libandroid-shmem points its key symlinks into our tmp folder before any
     * PostgreSQL binary runs, and remove stale symlinks from dead processes.
     */
    @Synchronized
    fun preparePostgresShmem() {
        runCatching { ShellPathFixer.patchAndroidShmem(prefix, tmp) }
        runCatching { ShellPathFixer.clearAndroidShmemKeys(tmp) }
    }

    /**
     * Go's pure-Go resolver reads the Termux-patched resolv.conf path while the
     * Go tool downloads modules. Write Android's current DNS servers to the
     * same-length path we patch into the Go binaries.
     */
    @Synchronized
    private fun refreshGoResolvConf() {
        val file = ShellPathFixer.goResolvConfFile(prefix) ?: return
        val servers = LinkedHashSet<String>()
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val props = if (network != null) cm?.getLinkProperties(network) else null
            props?.dnsServers?.forEach { address ->
                val host = address.hostAddress?.trim()
                if (!host.isNullOrEmpty()) servers.add(host)
            }
        }
        if (servers.isEmpty()) {
            servers.add("8.8.8.8")
            servers.add("8.8.4.4")
        }
        val text = servers.take(3).joinToString("\n") { "nameserver $it" } + "\n"
        if (file.isFile && runCatching { file.readText() }.getOrNull() == text) return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(text)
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
                ensureAndroidToolSymlinks()
            }
            RuntimeType.RUST -> {
                File(home, ".cargo").mkdirs()
                File(prefix, ".laradroid-${type.key}").writeText(version)
                ensureAndroidToolSymlinks()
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
                ensurePostgresInit()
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

    fun postgresInitialized(): Boolean =
        File(pgData, "PG_VERSION").isFile && File(pgData, "global/pg_control").isFile

    /**
     * Creates the PostgreSQL data directory when it is missing or incomplete.
     * A directory left over from a failed initdb is moved aside (not deleted)
     * to data/postgresql-backup-<time>. Set [reset] to force a fresh cluster.
     * Returns null on success, or a short error message with initdb output.
     */
    @Synchronized
    fun ensurePostgresInit(reset: Boolean = false): String? {
        if (!reset && postgresInitialized()) return null
        val initdb = File(prefix, "bin/initdb")
        if (!initdb.isFile) {
            val message = "PostgreSQL initdb was not found in the prefix."
            log.append("postgresql", message)
            return message
        }
        val hasFiles = pgData.list()?.isNotEmpty() == true
        if (pgData.exists() && (reset || hasFiles)) {
            val backup = File(filesDir, "data/postgresql-backup-${System.currentTimeMillis()}")
            val moved = pgData.renameTo(backup)
            if (!moved) {
                runCatching { pgData.copyRecursively(backup, overwrite = true) }
                pgData.deleteRecursively()
            }
            log.append("postgresql", "Moved old PostgreSQL data to ${backup.absolutePath}")
        }
        pgData.mkdirs()
        preparePostgresShmem()
        val output = ArrayDeque<String>()
        val code = try {
            runCommand(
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
                onLine = { line ->
                    val clean = line.trimEnd()
                    log.append("postgresql", clean)
                    synchronized(output) {
                        output.addLast(clean)
                        while (output.size > 40) output.removeFirst()
                    }
                }
            )
        } catch (e: Exception) {
            val message = "PostgreSQL init failed: ${e.message ?: e}"
            log.append("runtime", message)
            return message
        }
        log.append("runtime", "PostgreSQL init exit $code")
        if (code == 0 && postgresInitialized()) return null
        val tail = synchronized(output) { output.takeLast(8).joinToString("\n") }
        return "PostgreSQL init failed (exit $code)." + if (tail.isNotBlank()) "\n\n$tail" else ""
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

    /** Ensures Composer is available and installs the new Laravel CLI (supports --go, --rust, --php). */
    @Synchronized
    fun ensureLaravelInstaller(php: String = phpBin.absolutePath) {
        ensureBinWrappers(php)
        if (!composerPhar.exists() || composerPhar.length() < 500_000) {
            downloadTo("https://getcomposer.org/download/latest-stable/composer.phar", composerPhar, null)
            if (composerPhar.length() < 500_000) {
                composerPhar.delete()
                throw IllegalStateException("Composer download looks incomplete")
            }
        }
        writeBinWrapper(composerBin, php, composerPhar)
        // Install the new Laravel CLI binary (Termux bionic build) which supports --go/--rust/--php.
        ensureLaravelCli()
        log.append("install:php", "Laravel tooling ready")
    }

    private val laravelCliRepoBase = "https://github.com/jamesandrs/laravel-cli-termux/releases/latest/download"

    /** Downloads and extracts the Laravel CLI Termux build into the prefix. */
    @Synchronized
    fun ensureLaravelCli() {
        // Always repair the Android cross-compilation wrappers and npm wrapper,
        // even when the Laravel CLI is already installed.
        ensureAndroidToolSymlinks()
        ensureNpmWrapper()
        if (laravelBin.isFile && isNativeBinary(laravelBin)) return
        log.append("install:laravel-cli", "Installing Laravel CLI (Termux build)…")
        // Ensure curl and tar are available (needed by the Laravel CLI at runtime).
        runCatching {
            val index = fetchIndex(arch())
            val needed = listOf("curl", "tar").filter { !File(prefix, "bin/$it").isFile }
            if (needed.isNotEmpty()) {
                val pkgs = TermuxRepo.resolve(index, needed)
                var done = 0L
                val total = pkgs.sumOf { it.size }.coerceAtLeast(1L)
                cacheDir.mkdirs()
                for (pkg in pkgs) {
                    val deb = File(cacheDir, pkg.name + ".deb")
                    if (!deb.exists() || (pkg.size > 0 && deb.length() != pkg.size)) {
                        downloadTo(TermuxRepo.debUrl(pkg), deb, pkg.size.takeIf { it > 0 })
                    }
                    DebExtractor.extract(deb, prefix)
                    deb.delete()
                    done += pkg.size
                }
                fixShellPaths()
            }
        }
        val tmpDir = File(tmp, "laravel-cli-download")
        tmpDir.deleteRecursively()
        tmpDir.mkdirs()
        try {
            val packagesGz = File(tmpDir, "Packages.gz")
            downloadTo("$laravelCliRepoBase/Packages.gz", packagesGz, null)
            // Download the pacman package (.tar.xz) instead of the .deb (which uses zstd).
            val packages = GZIPInputStream(FileInputStream(packagesGz)).use { TermuxRepo.parseIndex(it) }
            val version = packages.firstOrNull { it.name == "laravel-cli" }?.version
                ?: throw IllegalStateException("laravel-cli not found in repository index")
            val asset = "laravel-cli-${version}-1-aarch64.pkg.tar.xz"
            val archive = File(tmpDir, asset)
            downloadTo("$laravelCliRepoBase/$asset", archive, null)
            // Extract the tar.xz with path rewriting (same layout as .deb).
            extractTarXz(archive, prefix)
            laravelBin.setExecutable(true, false)
            val dnsChanged = ShellPathFixer.patchGoResolvConf(prefix)
            if (dnsChanged > 0) log.append("install:laravel-cli", "Fixed Go DNS config in $dnsChanged files")
            log.append("install:laravel-cli", "Laravel CLI ready")
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /** Extracts a Termux pacman .tar.xz package into the prefix, rewriting Termux paths. */
    private fun extractTarXz(archive: File, prefixDir: File) {
        val prefixPath = prefixDir.absolutePath.trimEnd('/')
        BufferedInputStream(FileInputStream(archive)).use { bis ->
            XZCompressorInputStream(bis).use { xz ->
                TarArchiveInputStream(xz).use { tar ->
                    while (true) {
                        val entry = tar.nextEntry ?: break
                        val rawName = entry.name.removePrefix("./")
                        val idx = rawName.indexOf(TermuxRepo.TERMUX_PREFIX)
                        if (idx < 0) continue
                        val rel = rawName.substring(idx + TermuxRepo.TERMUX_PREFIX.length).trimStart('/')
                        if (rel.isEmpty() || rel.contains("..")) continue
                        val dest = File(prefixDir, rel)
                        try {
                            when {
                                entry.isDirectory -> dest.mkdirs()
                                entry.isSymbolicLink -> {
                                    dest.parentFile?.mkdirs()
                                    val target = entry.linkName
                                    if (target.isNotEmpty()) {
                                        val mapped = if (target.startsWith(TermuxRepo.TERMUX_PREFIX) ||
                                            target.startsWith("/${TermuxRepo.TERMUX_PREFIX}")) {
                                            val p = target.removePrefix("/").removePrefix(TermuxRepo.TERMUX_PREFIX).trimStart('/')
                                            "$prefixPath/$p"
                                        } else {
                                            target
                                        }
                                        if (dest.exists()) dest.delete()
                                        Files.createSymbolicLink(dest.toPath(), java.nio.file.Paths.get(mapped))
                                    }
                                }
                                entry.isLink -> {
                                    dest.parentFile?.mkdirs()
                                    val linkTarget = File(prefixDir, entry.linkName.removePrefix("./").removePrefix(TermuxRepo.TERMUX_PREFIX).trimStart('/'))
                                    if (linkTarget.exists()) {
                                        if (dest.exists()) dest.delete()
                                        try {
                                            java.nio.file.Files.createLink(dest.toPath(), linkTarget.toPath())
                                        } catch (e: Exception) {
                                            linkTarget.copyTo(dest, overwrite = true)
                                        }
                                    }
                                }
                                else -> {
                                    dest.parentFile?.mkdirs()
                                    FileOutputStream(dest).use { out -> tar.copyTo(out) }
                                    val mode = entry.mode
                                    if (mode.toInt() and 0b001_001_001 != 0) {
                                        dest.setExecutable(true, false)
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // Keep extracting remaining files if an entry fails.
                        }
                    }
                }
            }
        }
    }

    /**
     * Repairs Android cross-compilation tools that Rust crates expect.
     *
     * Termux's triplet-prefixed compiler names are bash scripts with a Termux
     * shebang, which Android cannot execute from app-private storage. Replace
     * them with small native ELF wrappers that invoke clang/clang++ with the
     * Android target. Also makes sure binutils symlinks exist.
     */
    @Synchronized
    fun ensureAndroidToolSymlinks() {
        val clangBin = File(prefix, "bin/clang")
        if (!clangBin.isFile) return
        val archPrefix = when (arch()) {
            "aarch64" -> "aarch64-linux-android"
            "arm" -> "armv7a-linux-androideabi"
            "x86_64" -> "x86_64-linux-android"
            else -> "i686-linux-android"
        }
        val tools = listOf("clang", "clang++", "cpp", "gcc", "g++")
        val wrappers = tools.associateWith { File(prefix, "bin/$archPrefix-$it") }
        val needsWrapper = wrappers.values.any { file ->
            !file.isFile || Files.isSymbolicLink(file.toPath()) || !isNativeBinary(file)
        }
        if (needsWrapper) {
            ensureAndroidCompilerWrappers(clangBin, archPrefix, wrappers)
        }

        val binTargets = listOf("ar", "nm", "objdump", "ranlib", "readelf", "strip", "ld")
        for (name in binTargets) {
            val link = File(prefix, "bin/$archPrefix-$name")
            if (Files.isSymbolicLink(link.toPath()) && !link.exists()) link.delete()
            if (!link.exists()) {
                val target = File(prefix, "bin/$name")
                if (target.isFile) runCatching { Os.symlink(target.absolutePath, link.absolutePath) }
            }
        }
    }

    private fun ensureAndroidCompilerWrappers(
        clangBin: File,
        archPrefix: String,
        wrappers: Map<String, File>
    ) {
        val target = detectAndroidCompilerTarget(archPrefix)
        val tmpDir = File(tmp, "android-cc-wrapper")
        tmpDir.deleteRecursively()
        tmpDir.mkdirs()
        try {
            val cFile = File(tmpDir, "cc_wrapper.c")
            val prefixLiteral = cEscape(prefix.absolutePath)
            val targetLiteral = cEscape(target)
            cFile.writeText(
                "#include <stdio.h>\n" +
                "#include <stdlib.h>\n" +
                "#include <string.h>\n" +
                "#include <unistd.h>\n" +
                "static int ends_with(const char *s, const char *suffix) {\n" +
                "    size_t sl = strlen(s), xl = strlen(suffix);\n" +
                "    return sl >= xl && strcmp(s + sl - xl, suffix) == 0;\n" +
                "}\n" +
                "int main(int argc, char *argv[]) {\n" +
                "    const char *name = argv[0];\n" +
                "    const char *slash = strrchr(name, '/');\n" +
                "    if (slash) name = slash + 1;\n" +
                "    const char *compiler = ends_with(name, \"++\") ? \"clang++\" : \"clang\";\n" +
                "    char path[4096];\n" +
                "    snprintf(path, sizeof(path), \"%s/bin/%s\", \"$prefixLiteral\", compiler);\n" +
                "    if (argc > 1 && strcmp(argv[1], \"-cc1\") == 0) {\n" +
                "        argv[0] = path;\n" +
                "        execv(path, argv);\n" +
                "        perror(\"execv\");\n" +
                "        return 1;\n" +
                "    }\n" +
                "    char **new_argv = malloc((size_t)(argc + 2) * sizeof(char *));\n" +
                "    if (!new_argv) return 1;\n" +
                "    new_argv[0] = path;\n" +
                "    new_argv[1] = \"--target=$targetLiteral\";\n" +
                "    for (int i = 1; i < argc; i++) new_argv[i + 1] = argv[i];\n" +
                "    new_argv[argc + 1] = NULL;\n" +
                "    execv(path, new_argv);\n" +
                "    perror(\"execv\");\n" +
                "    return 1;\n" +
                "}\n"
            )
            val compiled = File(tmpDir, "cc_wrapper")
            val code = runCommand(
                command = listOf(clangBin.absolutePath, "-o", compiled.absolutePath, cFile.absolutePath),
                cwd = tmpDir,
                onLine = { line -> log.append("cc-wrapper", line.trimEnd()) }
            )
            if (code == 0 && compiled.isFile) {
                compiled.setExecutable(true, false)
                for ((name, dest) in wrappers) {
                    dest.parentFile?.mkdirs()
                    if (dest.exists() || Files.isSymbolicLink(dest.toPath())) dest.delete()
                    compiled.copyTo(dest, overwrite = true)
                    dest.setExecutable(true, false)
                    log.append("cc-wrapper", "Created Android compiler wrapper: $name")
                }
            } else {
                log.append("cc-wrapper", "Failed to compile Android compiler wrapper (exit $code); falling back to symlinks")
                val clangxxBin = File(prefix, "bin/clang++").takeIf { it.isFile } ?: clangBin
                for ((name, dest) in wrappers) {
                    val target = if (name.endsWith("++")) clangxxBin else clangBin
                    if (dest.exists() || Files.isSymbolicLink(dest.toPath())) dest.delete()
                    dest.parentFile?.mkdirs()
                    runCatching { Os.symlink(target.absolutePath, dest.absolutePath) }
                }
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun detectAndroidCompilerTarget(archPrefix: String): String {
        val existing = File(prefix, "bin/$archPrefix-clang")
        if (existing.isFile && !isNativeBinary(existing)) {
            val text = runCatching { existing.readText() }.getOrDefault("")
            Regex("--target=\"([^\"]+)\"").find(text)?.let { return it.groupValues[1] }
        }
        return when (arch()) {
            "aarch64" -> "aarch64-linux-android24"
            "arm" -> "armv7a-linux-androideabi24"
            "x86_64" -> "x86_64-linux-android24"
            else -> "i686-linux-android24"
        }
    }

    private fun cEscape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    /** Creates a native npm wrapper binary so the Laravel CLI can exec npm on Android. */
    @Synchronized
    fun ensureNpmWrapper() {
        val nodeBin = File(prefix, "bin/node")
        val npmCli = File(prefix, "lib/node_modules/npm/bin/npm-cli.js")
        if (!nodeBin.isFile || !npmCli.isFile) return
        val npmBin = File(prefix, "bin/npm")
        if (npmBin.isFile && isNativeBinary(npmBin)) return
        val clangBin = File(prefix, "bin/clang")
        if (!clangBin.isFile) return
        val tmpDir = File(tmp, "npm-wrapper")
        tmpDir.deleteRecursively()
        tmpDir.mkdirs()
        try {
            val cFile = File(tmpDir, "npm_wrapper.c")
            val prefixLiteral = cEscape(prefix.absolutePath)
            cFile.writeText(
                "#include <stdio.h>\n" +
                "#include <stdlib.h>\n" +
                "#include <string.h>\n" +
                "#include <unistd.h>\n" +
                "int main(int argc, char *argv[]) {\n" +
                "    const char *prefix = getenv(\"PREFIX\");\n" +
                "    if (!prefix || !*prefix) prefix = \"$prefixLiteral\";\n" +
                "    char node_path[4096];\n" +
                "    snprintf(node_path, sizeof(node_path), \"%s/bin/node\", prefix);\n" +
                "    char npm_cli[4096];\n" +
                "    snprintf(npm_cli, sizeof(npm_cli), \"%s/lib/node_modules/npm/bin/npm-cli.js\", prefix);\n" +
                "    char **new_argv = malloc((argc + 2) * sizeof(char *));\n" +
                "    if (!new_argv) return 1;\n" +
                "    new_argv[0] = node_path;\n" +
                "    new_argv[1] = npm_cli;\n" +
                "    for (int i = 1; i < argc; i++) new_argv[i + 1] = argv[i];\n" +
                "    new_argv[argc + 1] = NULL;\n" +
                "    execv(node_path, new_argv);\n" +
                "    perror(\"execv\");\n" +
                "    return 1;\n" +
                "}\n"
            )
            val compiled = File(tmpDir, "npm_wrapper")
            val code = runCommand(
                command = listOf(
                    clangBin.absolutePath,
                    "-o", compiled.absolutePath,
                    cFile.absolutePath
                ),
                cwd = tmpDir,
                onLine = { line -> log.append("npm-wrapper", line.trimEnd()) }
            )
            if (code == 0 && compiled.isFile) {
                // Replace the existing npm (symlink or script) only once the
                // native wrapper compiled successfully.
                if (npmBin.exists() || Files.isSymbolicLink(npmBin.toPath())) npmBin.delete()
                compiled.copyTo(npmBin, overwrite = true)
                npmBin.setExecutable(true, false)
                log.append("npm-wrapper", "Native npm wrapper created")
            } else {
                log.append("npm-wrapper", "Failed to compile npm wrapper (exit $code)")
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    /** Checks whether npm is a native binary (not a script/symlink). */
    fun isNpmNative(): Boolean {
        val npmBin = File(prefix, "bin/npm")
        return npmBin.isFile && isNativeBinary(npmBin)
    }

    /** Checks whether a file is a native ELF binary (not a shell wrapper). */
    private fun isNativeBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        val header = ByteArray(4)
        val read = runCatching {
            file.inputStream().use { input ->
                var total = 0
                while (total < 4) {
                    val n = input.read(header, total, 4 - total)
                    if (n < 0) break
                    total += n
                }
                total
            }
        }.getOrDefault(0)
        return read == 4 &&
            header[0] == 0x7f.toByte() &&
            header[1] == 'E'.code.toByte() &&
            header[2] == 'L'.code.toByte() &&
            header[3] == 'F'.code.toByte()
    }

    /** Recreates missing local wrappers for Composer and the Laravel installer without downloading anything. */
    @Synchronized
    fun ensureBinWrappers(php: String = phpBin.absolutePath) {
        if (composerPhar.isFile && composerPhar.length() >= 500_000 &&
            !isWrapperFor(composerBin, php, composerPhar.name)
        ) {
            writeBinWrapper(composerBin, php, composerPhar)
        }
        // Don't overwrite laravelBin if it is already the native Laravel CLI binary.
        if (!isNativeBinary(laravelBin)) {
            val installerProxy = File(home, ".composer/vendor/bin/laravel")
            if (installerProxy.isFile && !isWrapperFor(laravelBin, php, installerProxy.absolutePath)) {
                writeBinWrapper(laravelBin, php, installerProxy)
            }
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
        refreshGoResolvConf()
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
            "CGO_ENABLED" to if (File(prefix, "bin/clang").isFile) "1" else "0",
            "CARGO_HOME" to File(home, ".cargo").absolutePath,
            "NPM_CONFIG_CACHE" to File(home, ".npm").absolutePath,
            "PGDATA" to pgData.absolutePath,
            "MYSQL_UNIX_PORT" to File(tmp, "mysqld.sock").absolutePath,
            "LANG" to "C.UTF-8",
            "TERM" to "dumb"
        )
        val clangBin = File(prefix, "bin/clang")
        if (clangBin.isFile) {
            val clang = clangBin.absolutePath
            val clangxx = File(prefix, "bin/clang++").takeIf { it.isFile }?.absolutePath ?: clang
            val ar = File(prefix, "bin/ar").takeIf { it.isFile }?.absolutePath ?: clang
            val archPrefix = when (arch()) {
                "aarch64" -> "aarch64-linux-android"
                "arm" -> "armv7a-linux-androideabi"
                "x86_64" -> "x86_64-linux-android"
                else -> "i686-linux-android"
            }
            val wrapper = File(prefix, "bin/$archPrefix-clang")
            val cc = if (isNativeBinary(wrapper)) wrapper.absolutePath else clang
            val cxxWrapper = File(prefix, "bin/$archPrefix-clang++")
            val cxx = if (isNativeBinary(cxxWrapper)) cxxWrapper.absolutePath else clangxx
            map["CC"] = cc
            map["CXX"] = cxx
            map["AR"] = ar
            map["GODEBUG"] = "netdns=cgo"
            map["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = cc
            map["CARGO_TARGET_AARCH64_UNKNOWN_LINUX_ANDROID_LINKER"] = cc
            map["CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER"] = cc
            map["CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER"] = cc
            map["CARGO_TARGET_I686_LINUX_ANDROID_LINKER"] = cc
            map["CC_aarch64_linux_android"] = cc
            map["CXX_aarch64_linux_android"] = cxx
            map["AR_aarch64_linux_android"] = ar
        }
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
