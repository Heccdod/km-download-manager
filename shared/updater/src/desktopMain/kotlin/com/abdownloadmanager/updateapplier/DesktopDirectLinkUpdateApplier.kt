package com.abdownloadmanager.updateapplier

import com.abdownloadmanager.updatechecker.UpdateInfo
import com.abdownloadmanager.updatechecker.UpdateSource
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isMac
import java.io.File

class DesktopDirectLinkUpdateApplier(
    private val installationFolder: String?,
    private val appName: String,
    private val updateFolder: String,
    private val logDir: String,
    private val updatePreparer: UpdateDownloader,
) : BaseUpdateApplier() {
    override fun getUpdatePreparer(): UpdatePreparer {
        return updatePreparer
    }
    override fun updateSupported(): Boolean {
        val installationFolder = installationFolder ?: return false
        return File(installationFolder).canWrite()
    }

    override fun validateAppStateOnApplyUpdate() {
        requireNotNull(installationFolder) {
            "当前运行环境不是已安装的发行版（或安装目录不可写），无法自动覆盖更新。"
        }
        require(File(installationFolder).canWrite()) {
            "当前安装目录无写入权限：$installationFolder"
        }
    }

    suspend fun installLocalUpdateFile(localFile: File) {
        require(localFile.exists() && localFile.isFile) {
            "找不到指定的安装包文件：${localFile.absolutePath}"
        }
        validateAppStateOnApplyUpdate()
        if (preparing) {
            return
        }
        preparing = true
        setApplyState(UpdateApplyState.Installing)
        try {
            val installer = createInstallerForFile(localFile)
            installer.installUpdate()
        } catch (e: Throwable) {
            setApplyState(UpdateApplyState.Error(e))
            throw e
        } finally {
            preparing = false
        }
    }

    override fun getBestDownloadSource(updateInfo: UpdateInfo): UpdateSource {
        val downloadableSources =
            updateInfo.updateSource.filterIsInstance<UpdateSource.DirectDownloadLink>()
        var downloadSource = downloadableSources.find {
            isArchiveFile(it.name)
        }
        if (Platform.getCurrentPlatform() == Platform.Desktop.Windows) {
            val exeDirectDownloadLink = downloadableSources.find {
                isExeFile(it.name)
            }
            if (isAppInstalledWithNSIS() && exeDirectDownloadLink != null) {
                downloadSource = exeDirectDownloadLink
            }
        }
        return requireNotNull(downloadSource) {
            "Can't find proper download link for your platform! Please update it manually"
        }
    }

    override fun getUpdateInstaller(preparedUpdate: UpdatePreparer.PreparedUpdate): UpdateInstaller {
        require(preparedUpdate is UpdateDownloader.PreparedUpdateFile)
        return createInstallerForFile(preparedUpdate.file)
    }

    private fun createInstallerForFile(downloadedFile: File): UpdateInstaller {
        return when {
            isArchiveFile(downloadedFile.name) -> {
                val appFolderInArchive = when {
                    Platform.isMac() -> "$appName.app"
                    else -> appName
                }
                UpdateInstallerFromArchiveFile(
                    archiveFile = downloadedFile,
                    installationFolder = installationFolder!!,
                    appFolderInArchive = appFolderInArchive,
                    folderToExtractUpdate = File(updateFolder).resolve("extracted"),
                    logDir = logDir,
                )
            }

            isExeFile(downloadedFile.name) && Platform.getCurrentPlatform() == Platform.Desktop.Windows -> {
                UpdateInstallerByWindowsExecutable(
                    executable = downloadedFile,
                    installationFolder = installationFolder,
                )
            }

            else -> {
                error("不支持的安装包格式：${downloadedFile.name}")
            }
        }
    }

    private fun isAppInstalledWithNSIS(): Boolean {
        return File(installationFolder, "uninstall.exe").exists()
    }


    private fun isArchiveFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".zip")
    }

    private fun isExeFile(name: String): Boolean {
        return name.lowercase().endsWith(".exe")
    }
}
