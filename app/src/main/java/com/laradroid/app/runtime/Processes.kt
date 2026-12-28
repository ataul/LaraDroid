package com.laradroid.app.runtime

import android.os.Process as AndroidProcess
import java.io.File

/** Terminates a process and all of its descendants (read from /proc). */
object Processes {
    fun killTree(process: Process) {
        try {
            val pid = pidOf(process)
            if (pid <= 0) {
                process.destroy()
                return
            }
            val children = childPids()
            val toKill = mutableListOf<Int>()
            fun collect(parent: Int) {
                children[parent]?.forEach { child ->
                    collect(child)
                    toKill.add(child)
                }
            }
            collect(pid)
            toKill.add(pid)
            for (id in toKill) {
                try {
                    AndroidProcess.sendSignal(id, 15)
                } catch (e: Throwable) {
                }
            }
            Thread.sleep(150)
            for (id in toKill.reversed()) {
                try {
                    AndroidProcess.sendSignal(id, 9)
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
            // Fall back to a plain destroy below.
        }
        process.destroy()
    }

    /** Sends SIGINT to the child processes of [process] and keeps [process] alive. */
    fun interruptChildren(process: Process) {
        try {
            val pid = pidOf(process)
            if (pid <= 0) return
            val children = childPids()
            val toSignal = mutableListOf<Int>()
            fun collect(parent: Int) {
                children[parent]?.forEach { child ->
                    toSignal.add(child)
                    collect(child)
                }
            }
            collect(pid)
            for (id in toSignal) {
                try {
                    AndroidProcess.sendSignal(id, 2)
                } catch (e: Throwable) {
                }
            }
        } catch (e: Throwable) {
            // Nothing to interrupt.
        }
    }

    private fun pidOf(process: Process): Int {
        try {
            val method = process.javaClass.getMethod("pid")
            return (method.invoke(process) as Number).toInt()
        } catch (e: Throwable) {
            // Fall through to parsing the process description.
        }
        val match = Regex("pid=(\\d+)").find(process.toString())
        return match?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    /** Reads parent/child relations from /proc. */
    private fun childPids(): Map<Int, List<Int>> {
        val result = HashMap<Int, MutableList<Int>>()
        val proc = File("/proc")
        val dirs = proc.listFiles() ?: return result
        for (dir in dirs) {
            val pid = dir.name.toIntOrNull() ?: continue
            try {
                val stat = File(dir, "stat").readText()
                val close = stat.lastIndexOf(')')
                if (close < 0) continue
                val rest = stat.substring(close + 1).trim().split(' ')
                val ppid = rest.getOrNull(1)?.toIntOrNull() ?: continue
                result.getOrPut(ppid) { mutableListOf() }.add(pid)
            } catch (e: Exception) {
                // Process vanished while reading.
            }
        }
        return result
    }
}
