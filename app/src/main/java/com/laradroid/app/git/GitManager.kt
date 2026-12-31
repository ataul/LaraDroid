package com.laradroid.app.git

import android.content.Context
import com.laradroid.app.model.Site
import com.laradroid.app.runtime.RuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class GitHubRepo(
    val fullName: String,
    val name: String,
    val cloneUrl: String,
    val isPrivate: Boolean
)

data class GitCommit(
    val hash: String,
    val shortHash: String,
    val subject: String,
    val author: String,
    val time: Long
)

/**
 * Runs git for a site folder.
 * Git comes from the Termux repository and installs on first use.
 * The access token is kept in app preferences and is never put in the remote URL.
 */
class GitManager(private val context: Context, private val rt: RuntimeManager) {

    private val prefs = context.getSharedPreferences("git", Context.MODE_PRIVATE)
    private val gitBin = File(rt.prefix, "bin/git")

    fun token(): String = prefs.getString("token", "") ?: ""

    fun saveToken(value: String) {
        val v = value.trim()
        if (v.isNotEmpty() && v != token()) prefs.edit().putString("token", v).apply()
    }

    fun remoteUrl(site: Site): String = prefs.getString("remote_${site.id}", "") ?: ""

    fun isGitRepo(site: Site): Boolean = File(site.dir, ".git").isDirectory

    private fun saveRemote(site: Site, url: String) {
        prefs.edit().putString("remote_${site.id}", url).apply()
    }

    suspend fun listRepos(tok: String): List<GitHubRepo> = withContext(Dispatchers.IO) {
        val clean = tok.trim()
        if (clean.isEmpty()) throw IllegalStateException("Enter a GitHub access token to load your repositories.")
        val repos = mutableListOf<GitHubRepo>()
        var page = 1
        while (page <= 5) {
            val url = "https://api.github.com/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member&page=$page"
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Authorization", "Bearer $clean")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "LaraDroid/1.0")
            }
            val code = conn.responseCode
            val body = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val err = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
                conn.disconnect()
                val detail = err?.let { runCatching { org.json.JSONObject(it).optString("message") }.getOrNull() }
                    ?.takeIf { it.isNotBlank() }
                throw IllegalStateException(
                    when (code) {
                        401 -> "GitHub rejected the token (HTTP 401). Check that it is valid."
                        403 -> "GitHub refused the request (HTTP 403). ${detail ?: "Check the token scopes or rate limit."}"
                        else -> "GitHub returned HTTP $code. ${detail ?: ""}".trim()
                    }
                )
            }
            conn.disconnect()
            val array = JSONArray(body)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val full = o.optString("full_name")
                val cloneUrl = o.optString("clone_url")
                if (full.isBlank() || cloneUrl.isBlank()) continue
                repos += GitHubRepo(
                    fullName = full,
                    name = o.optString("name").ifBlank { full.substringAfterLast('/') },
                    cloneUrl = cloneUrl,
                    isPrivate = o.optBoolean("private", false)
                )
            }
            if (array.length() < 100) break
            page++
        }
        repos.sortedBy { it.fullName.lowercase() }
    }

    fun normalizeUrl(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) return ""
        if (text.startsWith("https://") || text.startsWith("http://") || text.startsWith("git@") || text.startsWith("ssh://")) {
            return if (text.endsWith(".git")) text else "$text.git"
        }
        val clean = text.removeSuffix(".git")
        if (Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(clean)) {
            return "https://github.com/$clean.git"
        }
        return text
    }

    suspend fun ensureGit(progress: (String, Int?) -> Unit) {
        if (gitBin.exists()) return
        progress("Installing git…", null)
        rt.log.append("git", "Installing git package")
        rt.installPackages(listOf("git")) { msg, pct -> progress(msg, pct) }
        if (!gitBin.exists()) throw IllegalStateException("git was not installed")
        rt.log.append("git", "git installed")
    }

    suspend fun clone(site: Site, urlInput: String, progress: (String, Int?) -> Unit): Unit = withContext(Dispatchers.IO) {
        progress("Checking git…", null)
        ensureGit(progress)
        val url = normalizeUrl(urlInput)
        if (url.isBlank()) throw IllegalStateException("Enter the GitHub repository URL.")
        saveRemote(site, url)
        val dir = File(site.dir)
        if (dir.exists()) dir.deleteRecursively()
        dir.parentFile?.mkdirs()
        progress("Cloning repository…", null)
        val clone = run(
            site,
            listOf("clone", url, dir.absolutePath),
            token(),
            cwd = rt.sitesDir
        ) { line ->
            if (line.isNotBlank()) progress(line.takeLast(120), null)
        }
        if (clone.code != 0) throw IllegalStateException("git clone failed\n${clone.tail()}")
        if (!dir.isDirectory) throw IllegalStateException("Project folder was not created")
        // Keep the stored URL clean (no token) as the origin URL.
        run(site, listOf("remote", "set-url", "origin", url))
    }

    suspend fun modifiedFiles(site: Site): List<String> = withContext(Dispatchers.IO) {
        val dir = File(site.dir)
        if (!dir.isDirectory) return@withContext emptyList()
        if (!isGitRepo(site) || !gitBin.exists()) {
            // Not a git repo yet: every project file is a candidate for the first push.
            return@withContext dir.walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(dir).invariantSeparatorsPath }
                .filter { it.isNotEmpty() && it != ".git" && !it.startsWith(".git/") }
                .sorted()
                .toList()
        }
        val result = run(site, listOf("-c", "core.quotepath=false", "status", "--porcelain", "-uall"))
        if (result.code != 0) return@withContext emptyList()
        result.out.lines().mapNotNull { line ->
            if (line.length < 4) return@mapNotNull null
            val path = line.substring(3).substringAfter(" -> ").trim().trim('"').replace('\\', '/')
            if (path.isEmpty() || path == ".git" || path.startsWith(".git/")) return@mapNotNull null
            path
        }.distinct().sorted()
    }

    suspend fun push(
        site: Site,
        urlInput: String,
        files: List<String> = emptyList(),
        message: String = "",
        progress: (String, Int?) -> Unit
    ) = withContext(Dispatchers.IO) {
        progress("Checking git…", null)
        ensureGit(progress)
        val url = normalizeUrl(urlInput).ifBlank { remoteUrl(site) }
        if (url.isBlank()) throw IllegalStateException("Enter the GitHub repository URL.")
        saveRemote(site, url)

        initRepo(site, url)
        val selected = files.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (selected.isNotEmpty()) {
            progress("Saving changes…", null)
            val add = run(site, listOf("add", "--") + selected)
            if (add.code != 0) throw IllegalStateException("git add failed\n${add.tail()}")

            val staged = run(site, listOf("diff", "--cached", "--quiet"))
            if (staged.code != 0) {
                progress("Committing changes…", null)
                val comment = message.trim().ifBlank { "Update from LaraDroid" }
                val commit = run(site, listOf("commit", "-m", comment))
                if (commit.code != 0) throw IllegalStateException("git commit failed\n${commit.tail()}")
            }
        }

        val branch = currentBranch(site)
        progress("Pushing to GitHub…", null)
        val push = run(site, listOf("push", "-u", "origin", branch), token()) { line ->
            if (line.isNotBlank()) progress(line.takeLast(120), null)
        }
        if (push.code != 0) throw IllegalStateException("git push failed\n${push.tail()}")
    }

    suspend fun pull(site: Site, urlInput: String, progress: (String, Int?) -> Unit) = withContext(Dispatchers.IO) {
        progress("Checking git…", null)
        ensureGit(progress)
        val url = normalizeUrl(urlInput).ifBlank { remoteUrl(site) }
        if (url.isBlank()) throw IllegalStateException("Enter the GitHub repository URL.")
        saveRemote(site, url)

        initRepo(site, url)
        val tok = token()
        progress("Fetching from GitHub…", null)
        val fetch = run(site, listOf("fetch", "origin"), tok) { line ->
            if (line.isNotBlank()) progress(line.takeLast(120), null)
        }
        if (fetch.code != 0) throw IllegalStateException("git fetch failed\n${fetch.tail()}")

        val branch = remoteDefaultBranch(site, tok) ?: currentBranch(site)
        progress("Pulling changes from $branch…", null)
        val pull = run(site, listOf("pull", "--no-edit", "origin", branch), tok) { line ->
            if (line.isNotBlank()) progress(line.takeLast(120), null)
        }
        if (pull.code != 0) throw IllegalStateException("git pull failed\n${pull.tail()}")
    }

    private fun initRepo(site: Site, url: String) {
        val dir = File(site.dir)
        if (!File(dir, ".git").isDirectory) {
            val init = run(site, listOf("init", "-b", "main"))
            if (init.code != 0) {
                // Very old git without -b support.
                val plain = run(site, listOf("init"))
                if (plain.code != 0) throw IllegalStateException("git init failed\n${plain.tail()}")
            }
        }
        val remotes = run(site, listOf("remote")).out.lines().map { it.trim() }
        val code = if ("origin" in remotes) {
            run(site, listOf("remote", "set-url", "origin", url)).code
        } else {
            run(site, listOf("remote", "add", "origin", url)).code
        }
        if (code != 0) throw IllegalStateException("Could not set the remote repository")
    }

    private fun currentBranch(site: Site): String {
        val result = run(site, listOf("symbolic-ref", "--short", "HEAD"))
        val name = result.out.lines().firstOrNull { it.isNotBlank() }?.trim()
        return if (result.code == 0 && !name.isNullOrBlank()) name else "main"
    }

    private fun remoteDefaultBranch(site: Site, tok: String): String? {
        val result = run(site, listOf("ls-remote", "--symref", "origin", "HEAD"), tok)
        if (result.code != 0) return null
        for (line in result.out.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("ref: refs/heads/")) {
                return trimmed.removePrefix("ref: refs/heads/").substringBefore('\t').trim().ifEmpty { null }
            }
        }
        return null
    }

    suspend fun recentCommits(site: Site, limit: Int = 30): List<GitCommit> = withContext(Dispatchers.IO) {
        if (!isGitRepo(site)) return@withContext emptyList()
        if (!gitBin.exists()) return@withContext emptyList()
        val format = "%H%x1f%s%x1f%an%x1f%ct"
        val result = run(site, listOf("log", "--max-count=$limit", "--pretty=format:$format"))
        if (result.code != 0) return@withContext emptyList()
        result.out.lines().mapNotNull { line ->
            val parts = line.split("\u001f")
            if (parts.size < 4) return@mapNotNull null
            val hash = parts[0].trim()
            if (!Regex("[0-9a-f]{7,40}").matches(hash)) return@mapNotNull null
            GitCommit(
                hash = hash,
                shortHash = hash.take(8),
                subject = parts[1].trim().ifEmpty { "(no message)" },
                author = parts[2].trim(),
                time = parts[3].trim().toLongOrNull()?.let { it * 1000L } ?: 0L
            )
        }
    }

    suspend fun changedFiles(site: Site, commit: String): List<String> = withContext(Dispatchers.IO) {
        if (!isGitRepo(site)) return@withContext emptyList()
        if (!gitBin.exists()) return@withContext emptyList()
        if (!Regex("[0-9a-f]{7,40}").matches(commit)) return@withContext emptyList()
        val result = run(site, listOf("diff-tree", "--root", "--no-commit-id", "--name-only", "-r", commit))
        if (result.code != 0) return@withContext emptyList()
        result.out.lines()
            .map { it.trim().replace('\\', '/') }
            .filter { it.isNotEmpty() && !it.startsWith(".git/") }
            .distinct()
            .sorted()
    }

    private data class GitResult(val code: Int, val out: String) {
        fun tail(): String = out.lines().filter { it.isNotBlank() }.takeLast(20).joinToString("\n")
    }

    private fun run(
        site: Site,
        args: List<String>,
        tok: String? = null,
        cwd: File = File(site.dir),
        onLine: (String) -> Unit = {}
    ): GitResult {
        val lines = mutableListOf<String>()
        val cmd = mutableListOf(gitBin.absolutePath)
        val useToken = !tok.isNullOrBlank()
        if (useToken) {
            // Pass the token to git through an inline credential helper that reads an env var.
            cmd += listOf(
                "-c", "credential.helper=",
                "-c", "credential.helper=!f() { echo username=x-access-token; echo \"password=\$GIT_TOKEN\"; }; f"
            )
        }
        cmd += args
        val env = buildMap {
            put("GIT_TERMINAL_PROMPT", "0")
            put("GIT_SSL_CAINFO", rt.certFile.absolutePath)
            put("GIT_AUTHOR_NAME", "LaraDroid")
            put("GIT_AUTHOR_EMAIL", "laradroid@localhost")
            put("GIT_COMMITTER_NAME", "LaraDroid")
            put("GIT_COMMITTER_EMAIL", "laradroid@localhost")
            if (useToken) put("GIT_TOKEN", tok!!.trim())
        }
        val code = rt.runCommand(cmd, cwd, { line ->
            val clean = line.trimEnd()
            synchronized(lines) { lines += clean }
            rt.log.append("git", clean)
            onLine(clean)
        }, env)
        val out = synchronized(lines) { lines.joinToString("\n") }
        return GitResult(code, out)
    }
}
