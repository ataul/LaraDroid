package com.laradroid.app.runtime

/** Thin JNI wrapper around a Unix pseudo-terminal. */
object Pty {
    init {
        System.loadLibrary("larapty")
    }

    /** Starts [shell] on a new pseudo-terminal. Returns [masterFd, pid], or null on error. */
    fun open(shell: String, cwd: String, env: Array<String>, cols: Int, rows: Int): IntArray? =
        nativeOpen(shell, cwd, env, cols, rows)

    fun resize(fd: Int, cols: Int, rows: Int) {
        nativeResize(fd, cols, rows)
    }

    fun kill(pid: Int, signal: Int) {
        nativeKill(pid, signal)
    }

    private external fun nativeOpen(
        shell: String,
        cwd: String,
        env: Array<String>,
        cols: Int,
        rows: Int
    ): IntArray?

    private external fun nativeResize(fd: Int, cols: Int, rows: Int)

    private external fun nativeKill(pid: Int, signal: Int)
}
