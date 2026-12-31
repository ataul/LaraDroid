# LaraDroid Agent Instructions

> Applies to any AI coding agent working in this repository (OpenCode, Claude Code, Cursor, Codex, etc.).

# LaraDroid runtime and path rules

LaraDroid is an unrooted Android app that runs Termux packages from the app's
private storage. Termux's compiled-in prefix `/data/data/com.termux/files/usr`
does not exist here. The real prefix is `rt.prefix` (`context.filesDir/usr`,
which varies by install — never hardcode it either).

Android has `/system/bin/sh`, but no `/bin/sh`, no `/usr/bin/env`, and no
`/usr/bin/php` or `/usr/bin/node`. Android also refuses `execve()` on scripts
stored in app-private storage with `EACCES` ("inaccessible or not found"), even
if they have the executable bit. Run scripts through an interpreter instead.

## Non-negotiable rules

1. **Never invoke a script in `prefix` directly.** That includes
   `prefix/bin/composer`, `prefix/bin/laravel`, `prefix/bin/npm`,
   `prefix/bin/mariadb-install-db`, `vendor/bin/*`, and `artisan`.
   Pass the script as an argument to its interpreter:
   - shell script -> `/system/bin/sh <absolute-script-path> ...`
   - PHP script -> `rt.phpBin.absolutePath <absolute-script-path> ...`
   - Node script -> `nodeBinary.absolutePath <absolute-script-path> ...`
2. **Compiled ELF binaries in `prefix/bin` may be run directly** (`php`,
   `mariadbd`, `postgres`, `initdb`, `psql`, `node`, `git`), but only after
   `ShellPathFixer.patch()` has replaced Termux's compiled-in shell path
   (`/data/data/com.termux/files/usr/bin/sh`) with `/system/bin/sh`.
   New installer paths must keep calling `fixShellPaths()` / `ensureShellFix()`.
3. **Never hardcode** `/data/data/com.termux/...`, `/bin/sh`, `/usr/bin/env`,
   `/tmp`, or an app package path. Use `rt.prefix`, `rt.home`, `rt.tmp`,
   `rt.phpBin`, `rt.mariaData`, `rt.pgData`, `rt.sitesDir`.
4. **Always build the child environment with `rt.env(extraEnv)`.** It sets
   `PATH` (active PHP bin, `prefix/bin`, `/system/bin`), `LD_LIBRARY_PATH`,
   `HOME`, `PREFIX`, `TMPDIR`, `PHPRC`, `PHP_INI_SCAN_DIR`, TLS certs,
   Composer/npm/Go/Cargo paths, and `MYSQL_UNIX_PORT`. Do not launch a command
   with an empty or default environment.
5. **`rt.runCommand()` does not install `ShellScripts.prelude`.** The prelude
   is only loaded in `TerminalSession`. Kotlin code must explicitly use the
   interpreter for every script it runs.
6. **Quote every generated shell argument** with `ShellScripts.quote(value)`.
   Wrappers must start with `#!/system/bin/sh` and be POSIX/mksh-safe (no bashisms).
7. When changing a one-time path fix, add a new migration marker version
   (for example `laradroid-shellfix-2`) instead of reusing an existing marker,
   so existing installs are repaired too.

## Per-tool invocation recipes

### Composer and the Laravel installer

- `rt.composerBin` (`prefix/bin/composer`) is a **shell** wrapper:
  `#!/system/bin/sh` then `exec '<php>' '<composer.phar>' "$@"`.
- `rt.laravelBin` (`prefix/bin/laravel`) is now the **native Laravel CLI binary**
  (Termux bionic build), an ELF executable. Run it directly, not via a shell:
  `listOf(rt.laravelBin.absolutePath, "new", ...)`.
- From Kotlin:
  - Composer: `listOf(rt.phpBin.absolutePath, rt.composerPhar.absolutePath, ...)`
    (preferred), or `/system/bin/sh`, `rt.composerBin.absolutePath`, ...
  - Laravel CLI: `listOf(rt.laravelBin.absolutePath, "new", dir, ...)`.
    Do **not** pass `rt.laravelBin` to `php` or `/system/bin/sh`.
- Call `rt.ensureBinWrappers()` before terminal use and after switching PHP
  versions. It rewrites the composer wrapper when the active PHP path changes,
  but never overwrites the native Laravel CLI binary.
- Composer scripts and PHP's `proc_open()` spawn a shell internally. That works
  only because `ShellPathFixer` patched the PHP ELF and `PATH` contains
  `/system/bin`. Do not remove that patching.

### PHP and Laravel artisan

- Run artisan as a PHP script: `listOf(rt.phpBin.absolutePath, "artisan", ...)`
  (or `php artisan ...` in the terminal). Never execute `./artisan` directly
  and never assume its `#!/usr/bin/env php` shebang works.
- Serve sites with `rt.phpBin.absolutePath`, `artisan`, `serve`, ...
- For custom PHP scripts use `rt.phpBin.absolutePath <script.php> ...`.

### MariaDB

- `mariadb-install-db` is a Termux shell script with hardcoded Termux paths.
  Before running it, rewrite its shebang and prefix exactly like
  `RuntimeManager.doInitMariaDb()`:
  `#!/data/data/com.termux/files/usr/bin/sh` -> `#!/system/bin/sh`, and all
  `/data/data/com.termux/files/usr` -> `rt.prefix.absolutePath`.
  Then run it via `/system/bin/sh`. Do not reintroduce flags the current
  `doInitMariaDb()` does not pass.
- Start `mariadbd` (ELF, direct) with explicit absolute paths every time:
  `--basedir=<rt.prefix>`, `--datadir=<rt.mariaData>`,
  `--socket=<rt.tmp/mysqld.sock>`, `--pid-file=<rt.tmp/mariadbd.pid>`,
  `--port=3306`, `--bind-address=127.0.0.1`. Working dir `rt.home`.
- Admin client: `rt.prefix/bin/mariadb` with `--protocol=SOCKET`,
  `--socket=<rt.tmp/mysqld.sock>`, `-u root`, `--connect-timeout=5`,
  and password via `MYSQL_PWD`. TCP clients must pass `--protocol=TCP`.
- A server is started only if `process.isAlive` **and** the port is open,
  rechecked after a short stability delay; a process that opens the port and
  crashes (broken `mysql.*` privilege tables) is not running. Repair by
  `rt.reinitMariaDb()` and retry once (data is backed up beside `mariaData`).
  Stop must also kill the pid from `mariadbd.pid` and wait until the port closes.

### Node.js and npm

- `prefix/bin/npm` is a Node script/symlink with a `#!/usr/bin/env node` or
  Termux shebang. Run it with the node binary, resolving the symlink or using
  `prefix/lib/node_modules/npm/bin/npm-cli.js` as fallback — see
  `AppViewModel.npmCommand()`.
- npm lifecycle scripts use `/bin/sh` unless told otherwise. Every npm launch
  must include `npm_config_script_shell=/system/bin/sh` and
  `SHELL=/system/bin/sh` (as in `AppViewModel.npmEnv`), plus `rt.env()`.
- Before running `node_modules/.bin` tools (and before `npm run build`), rewrite
  their shebangs: `#!/usr/bin/env node` or `.../node` ->
  `#!<absolute node path>`; `.../sh` or `.../bash` -> `#!/system/bin/sh`.
  Resolve symlinks first and keep the executable bit (see
  `AppViewModel.fixNodeBinShebangs()`). Run this after installs and before builds.
- In the terminal, `ShellScripts.prelude` maps node-shebang scripts in
  `prefix/bin` to the node binary. New Kotlin-launched Node tools do not get
  that prelude, so use `node <script>` explicitly.

### PostgreSQL and git

- PostgreSQL binaries are ELF and can run directly; pass explicit
  `-D <rt.pgData>`, `-k <rt.tmp/pg-socket>`, `-h 127.0.0.1`, `-p 5432` and
  `initdb -L <prefix/share/postgresql>`. psql's presence in `rt.env()` is
  required for `pg_ctl`.
- Git is an ELF patched by `ShellPathFixer` (including `libexec/git-core`).
  Set `GIT_EXEC_PATH`, `GIT_TEMPLATE_DIR`, and CA env through `rt.env`.

## Cloud mode

- If Freebuff is running in cloud mode, always push to the `main` branch after
the work is complete so the user can test locally.

## Before committing

- Search new/changed code for `/data/data/com.termux`, `/bin/sh`,
  `/usr/bin/env`, and raw script paths passed to `ProcessBuilder`.
- Verify every `ProcessBuilder` has `rt.env(...)` applied.
- Run `./gradlew testDebugUnitTest` (add unit tests when touching
  `ShellScripts` or `ShellPathFixer`) and `./gradlew assembleDebug` when possible.
- If an on-device error reports "inaccessible or not found", exit code 127, or a
  missing shell/env path, it is almost always a missed rule above.
