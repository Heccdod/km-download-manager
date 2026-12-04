package ir.amirab.downloader.destination

import ir.amirab.downloader.anntation.HeavyCall
import ir.amirab.downloader.part.DownloadPart
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.util.tryAtomicMove
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

class SimpleDownloadDestination(
    file: File,
    val appendExtensionToIncompleteDownloads: Boolean,
    val downloadId: Long,
    private val emptyFileCreator: EmptyFileCreator,
) : DownloadDestination(
    outputFile = file,
) {
    // this is only used when appendExtensionToIncompleteDownloads is true
    val incompleteFile by lazy {
        IncompleteFileUtil.addIncompleteIndicator(outputFile, downloadId)
    }

    private val fileToWrite: File = if (appendExtensionToIncompleteDownloads) {
        incompleteFile
    } else {
        outputFile
    }

    @Volatile
    private var _fileChannel: FileChannel? = null
    private val fileChannel: FileChannel
        get() {
            synchronized(this) {
                return _fileChannel ?: initFileChannel()
            }
        }

    private fun initFileChannel(): FileChannel {
        // let's open a file for lock-free positional writing!
        // it will be removed when all parts are cancelled so this method
        // maybe called multiple times
        val channel = FileChannel.open(
            fileToWrite.toPath(),
            StandardOpenOption.READ,
            StandardOpenOption.WRITE,
        )
        _fileChannel = channel
        return channel
    }

    private fun removeFileHandle() {
        // flush remaining OS buffers and release channel to unlock the file
        synchronized(this) {
            _fileChannel?.let { channel ->
                runCatching { channel.force(false) }
                runCatching { channel.close() }
            }
            _fileChannel = null
        }
    }

    override fun onAllFilePartsRemoved() {
        super.onAllFilePartsRemoved()
        removeFileHandle()
    }

    @Volatile
    var expectedFinalLength: Long? = null

    private fun truncateFileIfNeeded() {
        val targetLength = expectedFinalLength ?: return
        if (targetLength < 0L) return
        synchronized(this) {
            val activeChannel = _fileChannel
            if (activeChannel != null && activeChannel.isOpen) {
                if (activeChannel.size() > targetLength) {
                    activeChannel.truncate(targetLength)
                }
            } else if (fileToWrite.exists() && fileToWrite.length() > targetLength) {
                FileChannel.open(fileToWrite.toPath(), StandardOpenOption.WRITE).use { ch ->
                    if (ch.size() > targetLength) {
                        ch.truncate(targetLength)
                    }
                }
            }
        }
    }

    override fun onAllPartsCompleted(onProgressUpdate: (Int?) -> Unit) {
        // 确保移动或完成前所有写缓冲已刷新、非续传重写尾部已截断且文件句柄已关闭（Windows 文件锁敏感）
        flush()
        truncateFileIfNeeded()
        removeFileHandle()
        if (appendExtensionToIncompleteDownloads) {
            // this function maybe called at some point that we may not even start download yet.
            // for example when the download has already completed, the DownloadJob will call this function! so we should do nothing.
            val incompleteFile = incompleteFile
            if (!incompleteFile.exists()) {
                return
            }
            val completeFile = outputFile
            // delete old file if exists to override with new one!
            if (completeFile.exists()) {
                completeFile.delete()
            }
            try {
                incompleteFile.tryAtomicMove(completeFile)
            } catch (e: Exception) {
                // prevent remove the part file if it can't be moved by us!
                throw IllegalStateException(
                    "failed to move .part file to the actual output file! ${e.localizedMessage}",
                    e
                )
            }
        }
        // clean up junk files called in the super class
        super.onAllPartsCompleted(onProgressUpdate)
    }

    var outputSize: Long = -1
    override fun getWriterFor(
        part: DownloadPart,
    ): DestWriter {
        if (!canGetFileWriter()) {
            throw IllegalStateException("First check then ask for...")
        }
        val outFile = fileToWrite
        val returned = returnIfAlreadyHaveWriter(part.getID())
        returned?.let {
            it.resetSeekPosIfNotPrepared(part.current)
            return it
        }
        val writer = DestWriter(
            id = part.getID(),
            file = outFile,
            seekPos = part.current,
            fileChannel = fileChannel,
        )
        synchronized(this) {
            fileParts.add(writer)
        }
        return writer
    }

    override fun flush() {
        val writers = synchronized(this) {
            fileParts.toList()
        }
        var firstError: Throwable? = null
        for (writer in writers) {
            try {
                writer.flushBuffer()
            } catch (e: Throwable) {
                if (firstError == null) {
                    firstError = e
                } else {
                    firstError.addSuppressed(e)
                }
            }
        }
        if (firstError != null) {
            throw firstError
        }
    }

    fun prepareDestinationFolder() {
        DownloadDestination.prepareDestinationFolder(fileToWrite)
    }

    @HeavyCall
    override suspend fun prepareFile(onProgressUpdate: (Int?) -> Unit) {
        val incompleteFile = fileToWrite
        prepareDestinationFolder()
        emptyFileCreator
            .prepareFile(incompleteFile, outputSize, onProgressUpdate)
    }

    /**
     * restart download if file was deleted by user!
     * this function will be called when the download is resumed, and it's not completed yet.
     */
    override suspend fun isDownloadedPartsIsValid(): Boolean {
        val targetFile = fileToWrite
        val fileExists = targetFile.exists()
        val fileEqualToContentSize = targetFile.length() == outputSize
        return fileExists && fileEqualToContentSize
    }

    override fun canGetFileWriter(): Boolean {
        return true
    }

    override fun updateLastModified() {
        runCatching {
            requestedToChangeLastModified?.let {
                fileToWrite.setLastModified(it)
            }
        }
    }

    override fun moveOutput(to: File) {
        if (appendExtensionToIncompleteDownloads) {
            val incompleteFile = incompleteFile
            if (incompleteFile.exists()) {
                try {
                    incompleteFile.tryAtomicMove(IncompleteFileUtil.addIncompleteIndicator(to, downloadId))
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "Failed to move .part file to the new destination: ${e.localizedMessage}",
                        e,
                    )
                }
            }
        }
        super.moveOutput(to)
    }

    override fun cleanUpJunkFiles() {
        // remove incomplete file if exists
        val incompleteFile = incompleteFile
        if (incompleteFile.exists()) {
            incompleteFile.delete()
        }
    }
}
