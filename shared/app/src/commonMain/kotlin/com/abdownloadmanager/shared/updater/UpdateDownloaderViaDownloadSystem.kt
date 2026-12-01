package com.abdownloadmanager.shared.updater

import com.abdownloadmanager.UpdateDownloadLocationProvider
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.updateapplier.UpdateDownloader
import com.abdownloadmanager.updatechecker.UpdateSource
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.monitor.CompletedDownloadItemState
import ir.amirab.downloader.utils.OnDuplicateStrategy
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File

class UpdateDownloaderViaDownloadSystem(
    private val downloadSystem: DownloadSystem,
    private val updateDownloadLocationProvider: UpdateDownloadLocationProvider,
) : UpdateDownloader() {
    override suspend fun downloadUpdateFile(updateDirectDownloadLink: UpdateSource.DirectDownloadLink): File {
        val updateDownloadsFolder = updateDownloadLocationProvider.getSaveLocation().path
        val existingDownload = downloadSystem.getDownloadItemsByFolder(updateDownloadsFolder)
            .find { it.name == updateDirectDownloadLink.name }
        if (existingDownload != null) {
            val existingFile = existingDownload.getFullPath()
            if (existingDownload is CompletedDownloadItemState &&
                existingDownload.downloadLink == updateDirectDownloadLink.link &&
                existingFile.exists() &&
                existingFile.length() > 0L
            ) {
                return existingFile
            }
            // 移除残留的未完成、链接变化或损坏旧任务，避免 manualResume 永久挂起
            downloadSystem.removeDownload(existingDownload.id, alsoRemoveFile = true, EmptyContext)
        }
        val id = downloadSystem.addDownload(
            newDownload = NewDownloadItemProps(
                downloadItem = HttpDownloadItem(
                    id = -1,
                    link = updateDirectDownloadLink.link,
                    folder = updateDownloadsFolder,
                    name = updateDirectDownloadLink.name,
                ),
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                extraConfig = null,
                context = EmptyContext,
            ),
            queueId = null,
            categoryId = null,
        )
        coroutineScope {
            val waiter = async {
                downloadSystem.downloadMonitor.waitForDownloadToFinishOrCancel(id)
            }
            downloadSystem.manualResume(id, EmptyContext)
            waiter.await()
        }
        // we recheck download info maybe some dude change the file name!
        val downloadedItem = downloadSystem.getDownloadItemById(id)
        requireNotNull(downloadedItem) {
            "Download is removed!"
        }
        return downloadSystem.getDownloadFile(downloadedItem)
    }

    override suspend fun removeUpdateFiles(updateDirectDownloadLink: UpdateSource.DirectDownloadLink) {
        val id = downloadSystem
            .getDownloadItemsByFolder(updateDownloadLocationProvider.getSaveLocation().path)
            .find { it.name == updateDirectDownloadLink.name }?.id
        id?.let {
            downloadSystem.removeDownload(id, true, EmptyContext)
        }
    }

    override suspend fun removeAllUpdateFiles() {
        val ids = downloadSystem
            .getDownloadItemsByFolder(updateDownloadLocationProvider.getSaveLocation().path)
            .map { it.id }
        for (id in ids) {
            downloadSystem.removeDownload(
                id = id, alsoRemoveFile = true, EmptyContext
            )
        }
    }
}
