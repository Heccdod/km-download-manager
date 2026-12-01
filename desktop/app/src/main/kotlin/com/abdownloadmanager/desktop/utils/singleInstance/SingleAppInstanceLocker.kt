package com.abdownloadmanager.desktop.utils.singleInstance

import okio.Path
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import kotlin.concurrent.thread
import kotlin.io.path.createParentDirectories

class SingleAppInstanceLocker(
    private val lockPath: Path
) {
    private var lock: FileLock? = null
    private var raf: RandomAccessFile? = null
    private var lockedFile: File? = null

    private fun getLockPath(): Path {
        return lockPath
    }

    /**
     * @throws AnotherInstanceIsRunning
     */
    @Synchronized
    fun tryLockInstance() {
        val file = getLockPath()
            .also {
                it.toNioPath().createParentDirectories()
            }
            .toFile()

        val newRaf = RandomAccessFile(file, "rw")
        val newLock = kotlin
            .runCatching { newRaf.channel.tryLock() }
            .getOrElse { null }
        if (newLock != null) {
            lock = newLock
            raf = newRaf
            lockedFile = file
            Runtime
                .getRuntime()
                .addShutdownHook(thread(start = false) {
                    release()
                })
            return
        } else {
            runCatching { newRaf.close() }
            throw AnotherInstanceIsRunning()
        }
    }

    @Synchronized
    fun release() {
        runCatching { lock?.release() }
        lock = null
        runCatching { raf?.close() }
        raf = null
        runCatching { lockedFile?.delete() }
        lockedFile = null
    }
}

class AnotherInstanceIsRunning(
) : RuntimeException("Another Instance Is Running")
