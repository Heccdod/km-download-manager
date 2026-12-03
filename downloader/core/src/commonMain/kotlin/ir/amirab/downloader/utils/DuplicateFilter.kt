package ir.amirab.downloader.utils

import ir.amirab.downloader.downloaditem.IDownloadItem
import java.io.File

interface DuplicateDownloadFilter {
    fun isDuplicate(downloadItem: IDownloadItem): Boolean
}

// I moved this logic here because it used multiple times
class DuplicateFilterByPath(
    file: File,
) : DuplicateDownloadFilter {
    private val normalizedTarget: File = normalizePath(file)

    override fun isDuplicate(downloadItem: IDownloadItem): Boolean {
        val candidate = normalizePath(File(downloadItem.folder, downloadItem.name))
        return normalizedTarget == candidate
    }

    companion object {
        fun normalizePath(file: File): File {
            return runCatching {
                file.toPath().toAbsolutePath().normalize().toFile()
            }.getOrElse {
                file.absoluteFile
            }
        }
    }
}
