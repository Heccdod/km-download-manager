package com.abdownloadmanager.desktop.utils.migration

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Paths
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Serializable
data class AbdmMigrationOptions(
    val keepKmdmPort: Boolean = true,
    val switchDefaultFolderToKmdm: Boolean = false,
    val backupBeforeApply: Boolean = true,
)

@Serializable
data class MigrationResultSummary(
    val sourceDirPath: String,
    val appliedAt: String,
    val backupDirPath: String? = null,
    val downloadCount: Int = 0,
    val queueCount: Int = 0,
    val categoryCount: Int = 0,
    val migratedSettings: Boolean = false,
    val effectiveApiPort: Int? = null,
    val rewrittenDefaultFolder: String? = null,
)

@Serializable
data class PendingMigrationManifest(
    val sourceDirPath: String,
    val options: AbdmMigrationOptions,
    val summary: MigrationResultSummary,
)

data class AbdmSourceInspection(
    val resolvedRootDir: File,
    val exists: Boolean,
    val isValidAbdmDir: Boolean,
    val isSameAsCurrentKmdm: Boolean = false,
    val isAbdmLikelyRunning: Boolean = false,
    val downloadCount: Int = 0,
    val queueCount: Int = 0,
    val categoryCount: Int = 0,
    val hasSettings: Boolean = false,
    val hasProxyOrDns: Boolean = false,
    val hasPerHostSettings: Boolean = false,
    val hasHlsTempData: Boolean = false,
    val sourceDefaultDownloadFolder: String? = null,
    val sourceApiPort: Int? = null,
    val errorMessage: String? = null,
)

object AbdmMigrationManager {
    private const val UPSTREAM_DEFAULT_DATA_DIR = ".abdm"
    private const val UPSTREAM_DEFAULT_PORT = 15151
    private const val UPSTREAM_FOLDER_SUFFIX = "ABDM"
    private const val KMDM_FOLDER_SUFFIX = "KMDM"

    private const val PENDING_DIR_NAME = "pending-migration"
    private const val PAYLOAD_DIR_NAME = "payload"
    private const val MANIFEST_FILE_NAME = "manifest.json"
    private const val RESULT_FILE_NAME = ".migration_result.json"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val whitelistedFiles = listOf(
        "config/appSettings.json",
        "config/pageStatesStorage.json",
        "config/app.properties",
        "config/options/proxySettings.json",
        "config/options/dnsSettings.json",
        "config/options/perHostSettings.json",
        "config/options/renderApi.txt",
        "config/pages/selectQueue.json",
        "config/pages/lastSavedLocation.json",
        "config/download_db/categories/categories.json",
    )

    private val whitelistedDirectories = listOf(
        "config/download_db/downloadlist",
        "config/download_db/parts",
        "config/download_db/queues",
        "config/download_db/extra_download_settings",
        "config/download_db/extra_queue_settings",
        "system/downloadData",
    )

    fun defaultAbdmDataDir(): File {
        return File(System.getProperty("user.home"), UPSTREAM_DEFAULT_DATA_DIR)
    }

    fun resolveCandidateDir(inputDir: File): File {
        val dir = runCatching { inputDir.canonicalFile }.getOrElse { inputDir.absoluteFile }
        if (dir.name.equals("config", ignoreCase = true) && dir.parentFile != null) {
            val parent = dir.parentFile
            if (looksLikeAbdmDataDir(parent)) {
                return parent
            }
        }
        val nestedDefault = dir.resolve(UPSTREAM_DEFAULT_DATA_DIR)
        if (!looksLikeAbdmDataDir(dir) && nestedDefault.isDirectory && looksLikeAbdmDataDir(nestedDefault)) {
            return nestedDefault
        }
        val portableFile = dir.resolve(".portable")
        if (!looksLikeAbdmDataDir(dir) && portableFile.isFile) {
            val targetPath = runCatching { portableFile.readText().trim() }.getOrNull()
            if (!targetPath.isNullOrBlank()) {
                val resolvedPortable = File(targetPath).let {
                    if (it.isAbsolute) it else dir.resolve(targetPath)
                }
                if (resolvedPortable.isDirectory && looksLikeAbdmDataDir(resolvedPortable)) {
                    return resolvedPortable
                }
            }
        }
        return dir
    }

    private fun looksLikeAbdmDataDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.resolve("config/appSettings.json").isFile ||
            dir.resolve("config/download_db").isDirectory ||
            dir.resolve("config/options").isDirectory
    }

    fun inspectSource(rawDir: File, currentKmdmDataDir: File): AbdmSourceInspection {
        val resolvedDir = resolveCandidateDir(rawDir)
        if (!resolvedDir.exists() || !resolvedDir.isDirectory) {
            return AbdmSourceInspection(
                resolvedRootDir = resolvedDir,
                exists = false,
                isValidAbdmDir = false,
                errorMessage = "所选目录不存在",
            )
        }
        val sameAsCurrent = runCatching {
            resolvedDir.canonicalFile == currentKmdmDataDir.canonicalFile
        }.getOrDefault(false)
        if (sameAsCurrent) {
            return AbdmSourceInspection(
                resolvedRootDir = resolvedDir,
                exists = true,
                isValidAbdmDir = false,
                isSameAsCurrentKmdm = true,
                errorMessage = "源目录不能是当前正在使用的 KMDM 数据目录",
            )
        }
        if (!looksLikeAbdmDataDir(resolvedDir)) {
            return AbdmSourceInspection(
                resolvedRootDir = resolvedDir,
                exists = true,
                isValidAbdmDir = false,
                errorMessage = "未在该目录中检测到有效的 ABDM 数据文件（缺少 config/appSettings.json 或 config/download_db）",
            )
        }

        val appLockFile = resolvedDir.resolve("config/app.lock")
        val likelyRunning = if (appLockFile.isFile) {
            runCatching {
                RandomAccessFile(appLockFile, "rw").use { raf ->
                    val lock = runCatching { raf.channel.tryLock() }.getOrNull()
                    if (lock == null) {
                        true
                    } else {
                        runCatching { lock.release() }
                        false
                    }
                }
            }.getOrDefault(false)
        } else {
            false
        }

        val downloadCount = countNumericJsonFiles(resolvedDir.resolve("config/download_db/downloadlist"))
        val queueCount = countNumericJsonFiles(resolvedDir.resolve("config/download_db/queues"))
        val categoryFile = resolvedDir.resolve("config/download_db/categories/categories.json")
        val categoryCount = if (categoryFile.isFile) {
            runCatching {
                json.parseToJsonElement(categoryFile.readText()).jsonArray.size
            }.getOrDefault(0)
        } else 0

        val appSettingsFile = resolvedDir.resolve("config/appSettings.json")
        val hasSettings = appSettingsFile.isFile
        var sourceDefaultDownloadFolder: String? = null
        var sourceApiPort: Int? = null
        if (hasSettings) {
            runCatching {
                val obj = json.parseToJsonElement(appSettingsFile.readText()).jsonObject
                sourceDefaultDownloadFolder = obj["defaultDownloadFolder"]?.jsonPrimitive?.content
                sourceApiPort = obj["apiPort"]?.jsonPrimitive?.intOrNull
            }
        }

        val hasProxyOrDns = resolvedDir.resolve("config/options/proxySettings.json").isFile ||
            resolvedDir.resolve("config/options/dnsSettings.json").isFile
        val hasPerHost = resolvedDir.resolve("config/options/perHostSettings.json").isFile
        val hlsDir = resolvedDir.resolve("system/downloadData")
        val hasHlsTemp = hlsDir.isDirectory && (hlsDir.listFiles()?.isNotEmpty() == true)

        return AbdmSourceInspection(
            resolvedRootDir = resolvedDir,
            exists = true,
            isValidAbdmDir = true,
            isSameAsCurrentKmdm = false,
            isAbdmLikelyRunning = likelyRunning,
            downloadCount = downloadCount,
            queueCount = queueCount,
            categoryCount = categoryCount,
            hasSettings = hasSettings,
            hasProxyOrDns = hasProxyOrDns,
            hasPerHostSettings = hasPerHost,
            hasHlsTempData = hasHlsTemp,
            sourceDefaultDownloadFolder = sourceDefaultDownloadFolder,
            sourceApiPort = sourceApiPort,
        )
    }

    private fun countNumericJsonFiles(dir: File): Int {
        if (!dir.isDirectory) return 0
        return dir.listFiles()?.count {
            it.isFile && it.extension.equals("json", ignoreCase = true)
        } ?: 0
    }

    /**
     * 将 ABDM 源数据复制到 KMDM 暂存区并按选项安全改写冲突端口/默认目录，
     * 实际替换操作推迟到重启后 Di 初始化之前执行，避免运行期旧内存状态反写覆盖。
     */
    fun stageMigration(
        sourceDir: File,
        targetDataDir: File,
        currentKmdmPort: Int,
        options: AbdmMigrationOptions,
    ): MigrationResultSummary {
        val inspection = inspectSource(sourceDir, targetDataDir)
        require(inspection.isValidAbdmDir) {
            inspection.errorMessage ?: "无效的 ABDM 数据目录：${sourceDir.absolutePath}"
        }
        val resolvedSource = inspection.resolvedRootDir
        val pendingRoot = pendingDir(targetDataDir)
        if (pendingRoot.exists()) {
            pendingRoot.deleteRecursively()
        }
        val payloadDir = pendingRoot.resolve(PAYLOAD_DIR_NAME)
        payloadDir.mkdirs()

        for (relPath in whitelistedFiles) {
            val srcFile = resolvedSource.resolve(relPath)
            if (srcFile.isFile) {
                val dstFile = payloadDir.resolve(relPath)
                dstFile.parentFile?.mkdirs()
                srcFile.copyTo(dstFile, overwrite = true)
            }
        }
        for (relDir in whitelistedDirectories) {
            val srcSubDir = resolvedSource.resolve(relDir)
            if (srcSubDir.isDirectory) {
                val dstSubDir = payloadDir.resolve(relDir)
                copyDirectoryClean(srcSubDir, dstSubDir)
            }
        }

        // 安全处理 appSettings.json 的端口与默认下载目录
        var effectivePort = inspection.sourceApiPort
        var rewrittenDefaultFolder: String? = null
        val stagedAppSettings = payloadDir.resolve("config/appSettings.json")
        if (stagedAppSettings.isFile) {
            val originalObj = runCatching {
                json.parseToJsonElement(stagedAppSettings.readText()).jsonObject
            }.getOrNull()
            if (originalObj != null) {
                val mutable = originalObj.toMutableMap()
                if (options.keepKmdmPort) {
                    val srcPort = originalObj["apiPort"]?.jsonPrimitive?.intOrNull
                    if (srcPort == null || srcPort == UPSTREAM_DEFAULT_PORT) {
                        mutable["apiPort"] = JsonPrimitive(currentKmdmPort)
                        effectivePort = currentKmdmPort
                    }
                }
                val oldDefaultFolder = originalObj["defaultDownloadFolder"]?.jsonPrimitive?.content
                if (options.switchDefaultFolderToKmdm && !oldDefaultFolder.isNullOrBlank()) {
                    val newDefaultFolder = rewriteTrailingAbdmFolder(oldDefaultFolder)
                    if (newDefaultFolder != null && newDefaultFolder != oldDefaultFolder) {
                        mutable["defaultDownloadFolder"] = JsonPrimitive(newDefaultFolder)
                        rewrittenDefaultFolder = newDefaultFolder
                        rewriteCategoriesFolderPrefix(
                            categoriesFile = payloadDir.resolve("config/download_db/categories/categories.json"),
                            oldDefaultFolder = oldDefaultFolder,
                            newDefaultFolder = newDefaultFolder,
                        )
                    }
                }
                stagedAppSettings.writeText(json.encodeToString(JsonObject(mutable)))
            }
        }

        val summary = MigrationResultSummary(
            sourceDirPath = resolvedSource.absolutePath,
            appliedAt = LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
            backupDirPath = null,
            downloadCount = inspection.downloadCount,
            queueCount = inspection.queueCount,
            categoryCount = inspection.categoryCount,
            migratedSettings = stagedAppSettings.isFile,
            effectiveApiPort = effectivePort,
            rewrittenDefaultFolder = rewrittenDefaultFolder,
        )
        val manifest = PendingMigrationManifest(
            sourceDirPath = resolvedSource.absolutePath,
            options = options,
            summary = summary,
        )
        pendingRoot.resolve(MANIFEST_FILE_NAME).writeText(json.encodeToString(manifest))
        return summary
    }

    /**
     * 在桌面主程序获得单实例锁之后、Di/Storage 初始化之前调用，
     * 原子化完成旧数据备份与迁移数据落盘。
     */
    fun applyPendingMigrationIfPresent(targetDataDir: File): MigrationResultSummary? {
        val pendingRoot = pendingDir(targetDataDir)
        val manifestFile = pendingRoot.resolve(MANIFEST_FILE_NAME)
        val payloadDir = pendingRoot.resolve(PAYLOAD_DIR_NAME)
        if (!manifestFile.isFile || !payloadDir.isDirectory) {
            return null
        }

        val manifest = json.decodeFromString<PendingMigrationManifest>(manifestFile.readText())
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        var backupDirPath: String? = null
        val rollbackDir: File
        val cleanupRollbackDir: Boolean
        if (manifest.options.backupBeforeApply) {
            val backupDir = targetDataDir.resolve("backups").resolve("before-abdm-migration-$timestamp")
            backupCurrentTargetData(targetDataDir, backupDir)
            backupDirPath = backupDir.absolutePath
            rollbackDir = backupDir
            cleanupRollbackDir = false
        } else {
            rollbackDir = targetDataDir.resolve("backups").resolve(".rollback-tmp-$timestamp")
            backupCurrentTargetData(targetDataDir, rollbackDir)
            cleanupRollbackDir = true
        }

        try {
            // 目录镜像覆盖（源暂存区缺失某白名单目录时也清空目标对应残留目录，防止新旧状态混杂）
            for (relDir in whitelistedDirectories) {
                val stagedSubDir = payloadDir.resolve(relDir)
                val targetSubDir = targetDataDir.resolve(relDir)
                if (targetSubDir.exists()) {
                    targetSubDir.deleteRecursively()
                }
                if (stagedSubDir.isDirectory) {
                    copyDirectoryClean(stagedSubDir, targetSubDir)
                }
            }
            // 单文件覆盖
            for (relPath in whitelistedFiles) {
                val stagedFile = payloadDir.resolve(relPath)
                if (stagedFile.isFile) {
                    val targetFile = targetDataDir.resolve(relPath)
                    targetFile.parentFile?.mkdirs()
                    stagedFile.copyTo(targetFile, overwrite = true)
                }
            }
        } catch (t: Throwable) {
            runCatching { restoreTargetDataFromSnapshot(rollbackDir, targetDataDir) }
            throw t
        }

        if (cleanupRollbackDir) {
            runCatching { rollbackDir.deleteRecursively() }
        }

        val finalSummary = manifest.summary.copy(backupDirPath = backupDirPath)
        val resultFile = targetDataDir.resolve("system").resolve(RESULT_FILE_NAME)
        resultFile.parentFile?.mkdirs()
        resultFile.writeText(json.encodeToString(finalSummary))

        pendingRoot.deleteRecursively()
        return finalSummary
    }

    fun consumeLastMigrationResult(targetDataDir: File): MigrationResultSummary? {
        val resultFile = targetDataDir.resolve("system").resolve(RESULT_FILE_NAME)
        if (!resultFile.isFile) return null
        val parsed = runCatching {
            json.decodeFromString<MigrationResultSummary>(resultFile.readText())
        }.getOrNull()
        runCatching { resultFile.delete() }
        return parsed
    }

    private fun backupCurrentTargetData(targetDataDir: File, backupDir: File) {
        backupDir.mkdirs()
        for (relPath in whitelistedFiles) {
            val src = targetDataDir.resolve(relPath)
            if (src.isFile) {
                val dst = backupDir.resolve(relPath)
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }
        for (relDir in whitelistedDirectories) {
            val src = targetDataDir.resolve(relDir)
            if (src.isDirectory) {
                copyDirectoryClean(src, backupDir.resolve(relDir))
            }
        }
    }

    private fun restoreTargetDataFromSnapshot(snapshotDir: File, targetDataDir: File) {
        if (!snapshotDir.isDirectory) return
        for (relDir in whitelistedDirectories) {
            val targetSubDir = targetDataDir.resolve(relDir)
            if (targetSubDir.exists()) {
                targetSubDir.deleteRecursively()
            }
            val snapSubDir = snapshotDir.resolve(relDir)
            if (snapSubDir.isDirectory) {
                copyDirectoryClean(snapSubDir, targetSubDir)
            }
        }
        for (relPath in whitelistedFiles) {
            val snapFile = snapshotDir.resolve(relPath)
            val targetFile = targetDataDir.resolve(relPath)
            if (snapFile.isFile) {
                targetFile.parentFile?.mkdirs()
                snapFile.copyTo(targetFile, overwrite = true)
            } else if (targetFile.isFile) {
                targetFile.delete()
            }
        }
    }

    private fun copyDirectoryClean(srcDir: File, dstDir: File) {
        dstDir.mkdirs()
        srcDir.listFiles()?.forEach { child ->
            if (child.name == "app.lock" || child.name == "app.port") {
                return@forEach
            }
            val dstChild = dstDir.resolve(child.name)
            if (child.isDirectory) {
                copyDirectoryClean(child, dstChild)
            } else if (child.isFile) {
                dstChild.parentFile?.mkdirs()
                child.copyTo(dstChild, overwrite = true)
            }
        }
    }

    internal fun rewriteTrailingAbdmFolder(folderPath: String): String? {
        val trimmed = folderPath.trimEnd('/', '\\')
        if (trimmed.isEmpty()) return null
        val lastSepIndex = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
        val folderName = if (lastSepIndex >= 0) trimmed.substring(lastSepIndex + 1) else trimmed
        if (!folderName.equals(UPSTREAM_FOLDER_SUFFIX, ignoreCase = true)) {
            return null
        }
        return if (lastSepIndex >= 0) {
            trimmed.substring(0, lastSepIndex + 1) + KMDM_FOLDER_SUFFIX
        } else {
            KMDM_FOLDER_SUFFIX
        }
    }

    private fun rewriteCategoriesFolderPrefix(
        categoriesFile: File,
        oldDefaultFolder: String,
        newDefaultFolder: String,
    ) {
        if (!categoriesFile.isFile) return
        val array = runCatching {
            json.parseToJsonElement(categoriesFile.readText()).jsonArray
        }.getOrNull() ?: return

        val rewrittenArray = JsonArray(
            array.map { elem ->
                val obj = elem as? JsonObject ?: return@map elem
                val oldPath = obj["path"]?.jsonPrimitive?.content ?: return@map elem
                val newPath = replaceFolderPrefix(oldPath, oldDefaultFolder, newDefaultFolder)
                if (newPath == oldPath) {
                    elem
                } else {
                    val mutable = obj.toMutableMap()
                    mutable["path"] = JsonPrimitive(newPath)
                    JsonObject(mutable)
                }
            }
        )
        categoriesFile.writeText(json.encodeToString(rewrittenArray))
    }

    internal fun replaceFolderPrefix(
        path: String,
        oldPrefix: String,
        newPrefix: String,
    ): String {
        val isWindowsStyle = path.contains('\\') || oldPrefix.contains('\\') ||
            (path.length >= 2 && path[1] == ':')
        return runCatching {
            val p = Paths.get(path).normalize()
            val oldP = Paths.get(oldPrefix).normalize()
            val newP = Paths.get(newPrefix).normalize()
            val matches = if (isWindowsStyle) {
                p.toString().equals(oldP.toString(), ignoreCase = true) ||
                    p.toString().startsWith(oldP.toString() + File.separator, ignoreCase = true) ||
                    p.toString().startsWith(oldP.toString() + "/", ignoreCase = true) ||
                    p.toString().startsWith(oldP.toString() + "\\", ignoreCase = true)
            } else {
                p.startsWith(oldP)
            }
            if (!matches) {
                return path
            }
            if (p.toString().equals(oldP.toString(), ignoreCase = isWindowsStyle)) {
                return newP.toString()
            }
            val relStr = p.toString().substring(oldP.toString().length).trimStart('/', '\\')
            newP.resolve(relStr).toString()
        }.getOrElse {
            if (path.startsWith(oldPrefix, ignoreCase = isWindowsStyle)) {
                newPrefix + path.substring(oldPrefix.length)
            } else {
                path
            }
        }
    }

    private fun pendingDir(targetDataDir: File): File {
        return targetDataDir.resolve("system").resolve(PENDING_DIR_NAME)
    }
}
