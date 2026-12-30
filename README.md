# LaraDroid

LaraDroid is an Android app that creates and runs Laravel (PHP), Go and Rust web sites on your phone. You do not need root.

## Features

- **Sites**: create a new site or clone a project from GitHub. Each site runs on its own local port. Start, stop, open in the browser, show logs and remove sites from the site card menu (three dots).
- **Runtimes**: PHP (with Composer, for Laravel), Go, Rust, Node.js + npm, MariaDB and PostgreSQL. They download from the Termux package repository and install inside the app storage. The PHP card also has an **Extensions** button to install PHP extensions such as gd, pgsql, imagick, redis, ldap, sodium and apcu.
- **Laravel projects**: The Laravel CLI (`laravel new`) creates a full Laravel project. Use `--go` and `--rust` for Laravel Go and Laravel Rust projects.
- **File manager**: browse the site folder, open and edit text files up to 1 MB, create and delete files.
- **Database manager**: open **Database** from a site card menu. It reads the site's `.env` file (`DB_CONNECTION` for SQLite, MariaDB or PostgreSQL and the related `DB_*` settings). Browse tables, run custom SQL, edit table columns, and add, edit or delete rows. MariaDB and PostgreSQL use the runtimes installed on the **Runtimes** tab. For local connections on the default port, the database server starts automatically when you open the dialog.
- **GitHub**: push and pull a site with a repository URL and an access token. You can also clone a repository when you create a site. The token is stored only on this device.
- **Terminal**: a Termux-style shell for each site. One shell stays open, so `cd`, variables and shell functions persist. It shows ANSI colors, word wrap and a cursor. Type in the terminal screen. The extra keys row has ESC, CTRL, TAB, arrows, HOME/END and PgUp/PgDn. CTRL then C stops the running command, CTRL then D exits the shell, and TAB completes commands and file paths.
- **Logs**: all actions and errors are saved in a log file. You can view, refresh, clear and copy the log. Error dialogs also have a Copy button and stay open until you close them.

## Build

```sh
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Requirements

- Android 8.0 (API 26) or newer.
- Free storage for runtimes: PHP about 40 MB, Go about 130 MB, Rust about 230 MB download and over 1 GB extracted, Node.js + npm about 13 MB, MariaDB about 15 MB, PostgreSQL about 7 MB.
- Internet access for runtime downloads, Composer and GitHub.

## Notes

- The app uses `targetSdk 28` so it can run binaries from its own storage.
- Runtimes come from the Termux package repository. The app rewrites the compiled shell path in the binaries to `/system/bin/sh`.
