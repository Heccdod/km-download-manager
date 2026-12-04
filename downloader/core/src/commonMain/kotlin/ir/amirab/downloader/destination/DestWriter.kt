package ir.amirab.downloader.destination

import ir.amirab.downloader.anntation.HeavyCall
import okio.Buffer
import okio.BufferedSink
import okio.FileHandle
import okio.buffer
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.min

/**
 * this class provide an interface for independent write buffer by Part Manager Crew
 * */
class DestWriter(
    val id: Long,
    val file: File,
    var seekPos: Long,
    val writer: FileHandle? = null,
    val fileChannel: FileChannel? = null,
) {
    companion object {
        const val WRITE_BUFFER_SIZE = 512 * 1024 // 512 KiB per part
    }

    private var status: Status = Status.NotPrepared

    @Transient
    private var bufferedSink: BufferedSink? = null

    @Transient
    private var writeBuffer: ByteArray? = null

    @Transient
    private var bufferedBytes: Int = 0

    @Transient
    private var bufferStartOffset: Long = seekPos

    val lastFlushedOffset: Long
        @Synchronized get() = bufferStartOffset

    @Synchronized
    fun resetSeekPosIfNotPrepared(newSeekPos: Long) {
        if (status == Status.NotPrepared) {
            seekPos = newSeekPos
            bufferStartOffset = newSeekPos
        }
    }

    @Synchronized
    fun truncateTo(length: Long) {
        if (length < 0L) return
        val channel = fileChannel
        if (channel != null) {
            if (channel.size() > length) {
                channel.truncate(length)
            }
            return
        }
        val handle = writer
        if (handle != null && handle.size() > length) {
            handle.resize(length)
        }
    }

    @HeavyCall
    @Synchronized
    fun prepare() {
        if (status != Status.NotPrepared) {
            error("already prepared : status=$status")
        }
        if (!file.exists()) {
            error("file not exists, can't prepare file")
        }

        status = Status.Preparing
        if (fileChannel != null) {
            writeBuffer = ByteArray(WRITE_BUFFER_SIZE)
            bufferedBytes = 0
            bufferStartOffset = seekPos
        } else {
            val handle = requireNotNull(writer) { "either fileChannel or writer must be provided" }
            bufferedSink = handle.sink(seekPos).buffer()
        }
        status = Status.Prepared
    }

    private fun flushBufferLocked() {
        val channel = fileChannel ?: return
        val buf = writeBuffer ?: return
        if (bufferedBytes <= 0) return
        val byteBuf = ByteBuffer.wrap(buf, 0, bufferedBytes)
        var pos = bufferStartOffset
        while (byteBuf.hasRemaining()) {
            val written = channel.write(byteBuf, pos)
            if (written <= 0) {
                throw IllegalStateException("FileChannel.write returned $written")
            }
            pos += written
        }
        bufferStartOffset = pos
        bufferedBytes = 0
    }

    @Synchronized
    fun flushBuffer() {
        if (fileChannel != null) {
            flushBufferLocked()
        } else {
            bufferedSink?.let { sink ->
                sink.flush()
                bufferStartOffset = seekPos
            }
        }
    }

    @Synchronized
    fun release() {
        var releaseError: Throwable? = null
        try {
            if (fileChannel != null) {
                flushBufferLocked()
            } else {
                bufferedSink?.let { sink ->
                    try {
                        sink.flush()
                        bufferStartOffset = seekPos
                    } catch (e: Throwable) {
                        releaseError = e
                    } finally {
                        try {
                            sink.close()
                        } catch (closeErr: Throwable) {
                            val currentErr = releaseError
                            if (currentErr == null) {
                                releaseError = closeErr
                            } else {
                                currentErr.addSuppressed(closeErr)
                            }
                        }
                    }
                }
            }
        } finally {
            writeBuffer = null
            bufferedBytes = 0
            bufferedSink = null
            status = Status.NotPrepared
        }
        releaseError?.let { throw it }
    }

    @Synchronized
    fun write(buffer: Buffer, length: Long = buffer.size) {
        val currentStatus = status
        if (currentStatus == Status.NotPrepared) {
            throw Exception("first prepare")
        }
        if (currentStatus == Status.Finished) {
            throw Exception("finished still writing?")
        }
        if (currentStatus == Status.Prepared) {
            status = Status.Writing
        }
        if (fileChannel != null) {
            val buf = requireNotNull(writeBuffer) { "writeBuffer not initialized" }
            var remaining = length
            while (remaining > 0L) {
                val space = buf.size - bufferedBytes
                val toRead = min(remaining, space.toLong()).toInt()
                val actualRead = buffer.read(buf, bufferedBytes, toRead)
                if (actualRead <= 0) {
                    break
                }
                bufferedBytes += actualRead
                remaining -= actualRead
                if (bufferedBytes >= buf.size) {
                    flushBufferLocked()
                }
            }
        } else {
            bufferedSink!!.write(buffer, length)
        }
        seekPos += length
    }

    enum class Status { NotPrepared, Preparing, Prepared, Writing, Finished }

    fun use(block: (DestWriter) -> Unit) {
        prepare()
        var blockError: Throwable? = null
        try {
            block(this)
        } catch (e: Throwable) {
            blockError = e
            throw e
        } finally {
            try {
                release()
            } catch (releaseError: Throwable) {
                if (blockError != null) {
                    blockError.addSuppressed(releaseError)
                } else {
                    throw releaseError
                }
            }
        }
    }

}
