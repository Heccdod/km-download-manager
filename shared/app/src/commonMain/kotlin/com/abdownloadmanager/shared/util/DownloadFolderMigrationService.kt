package com.abdownloadmanager.shared.util

import com.abdownloadmanager.shared.util.category.CategoryManager
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.util.PathValidator
import ir.amirab.util.tryAtomicMove
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Paths

data class DownloadFolderMigrationOptions(
    val migrateDownloadItems: Boolean = true,
    val moveUntrackedFiles: Boolean = false,
    val updateCategoryFolders: Boolean = true,
    val skipExistingConflicts: Boolean = true,
)

data class DownloadFolderMigrationPreview(
    val oldFolder: String,
    val newFolder: String,
    val affectedDownloadIds: List<Long>,
    val existingManagedFileCount: Int,
    val affectedCategoryCount: Int,
    val untrackedFileCount: Int,
    val totalBytesToMove: Long,
) {
    val hasAnythingToMigrate: Boolean
        get() = affectedDownloadIds.isNotEmpty() || affectedCategoryCount > 0 || untrackedFileCount > 0
}

data class DownloadFolderMigrationProgress(
    val completedCount: Int,
    val totalCount: Int,
    val currentItemName: String,
)

data class DownloadFolderMigrationResult(
    val migratedDownloads: Int = 0,
    val movedExtraFiles: Int = 0,
    val updatedCategories: Int = 0,
    val skippedConflicts: Int = 0,
    val failedItems: List<String> = emptyList(),
)

class DownloadFolderMigrationService(
    private val downloadSystem: DownloadSystem,
    private val categoryManager: CategoryManager,
) {
    suspend fun inspect(oldFolder: String, newFolder: String): DownloadFolderMigrationPreview =
        withContext(Dispatchers.IO) {
            val normalizedOld = PathValidator.normalizeAbsolutePath(oldFolder) ?: oldFolder
            val normalizedNew = PathValidator.normalizeAbsolutePath(newFolder) ?: newFolder
            if (pathsEqual(normalizedOld, normalizedNew)) {
                return@withContext DownloadFolderMigrationPreview(
                    oldFolder = normalizedOld,
                    newFolder = normalizedNew,
                    affectedDownloadIds = emptyList(),
                    existingManagedFileCount = 0,
                    affectedCategoryCount = 0,
                    untrackedFileCount = 0,
                    totalBytesToMove = 0L,
                )
            }

            val affectedItems = downloadSystem.getDownloadItemsBy { item ->
                isPathUnderOrEqual(item.folder, normalizedOld)
            }
            val managedCanonicalKeys = HashSet<String>(affectedItems.size * 2)
            var existingManagedFileCount = 0
            var managedBytes = 0L
            for (item in affectedItems) {
                val f = File(item.folder, item.name)
                managedCanonicalKeys.add(canonicalKey(f))
                if (f.isFile) {
                    existingManagedFileCount++
                    managedBytes += f.length()
                }
            }

            val affectedCategoryCount = categoryManager.getCategories().count { cat ->
                isPathUnderOrEqual(cat.path, normalizedOld)
            }

            val untrackedFiles = collectUntrackedFiles(
                oldFolder = normalizedOld,
                newFolder = normalizedNew,
                managedCanonicalKeys = managedCanonicalKeys,
            )
            val extraBytes = untrackedFiles.sumOf { it.length() }

            DownloadFolderMigrationPreview(
                oldFolder = normalizedOld,
                newFolder = normalizedNew,
                affectedDownloadIds = affectedItems.map { it.id },
                existingManagedFileCount = existingManagedFileCount,
                affectedCategoryCount = affectedCategoryCount,
                untrackedFileCount = untrackedFiles.size,
                totalBytesToMove = managedBytes + extraBytes,
            )
        }

    suspend fun migrate(
        oldFolder: String,
        newFolder: String,
        options: DownloadFolderMigrationOptions,
        onProgress: (DownloadFolderMigrationProgress) -> Unit = {},
    ): DownloadFolderMigrationResult = withContext(Dispatchers.IO) {
        val normalizedOld = PathValidator.normalizeAbsolutePath(oldFolder) ?: oldFolder
        val normalizedNew = PathValidator.normalizeAbsolutePath(newFolder) ?: newFolder
        if (pathsEqual(normalizedOld, normalizedNew)) {
            return@withContext DownloadFolderMigrationResult()
        }

        File(normalizedNew).mkdirs()

        var updatedCategories = 0
        if (options.updateCategoryFolders) {
            val beforeCats = categoryManager.getCategories().associate { it.id to it.path }
            categoryManager.updateCategoryFoldersBasedOnDefaultDownloadFolder(normalizedOld, normalizedNew)
            updatedCategories = categoryManager.getCategories().count { beforeCats[it.id] != it.path }
        }

        val affectedItems: List<IDownloadItem> = if (options.migrateDownloadItems) {
            downloadSystem.getDownloadItemsBy { isPathUnderOrEqual(it.folder, normalizedOld) }
        } else {
            emptyList()
        }

        val managedCanonicalKeys = downloadSystem.getDownloadItemsBy {
            isPathUnderOrEqual(it.folder, normalizedOld)
        }.mapTo(HashSet()) { item ->
            canonicalKey(File(item.folder, item.name))
        }

        val extraFiles: List<File> = if (options.moveUntrackedFiles) {
            collectUntrackedFiles(normalizedOld, normalizedNew, managedCanonicalKeys)
        } else {
            emptyList()
        }

        val totalSteps = affectedItems.size + extraFiles.size
        var completedSteps = 0
        var migratedDownloads = 0
        var skippedConflicts = 0
        val failedItems = mutableListOf<String>()

        for (item in affectedItems) {
            onProgress(
                DownloadFolderMigrationProgress(
                    completedCount = completedSteps,
                    totalCount = totalSteps,
                    currentItemName = item.name,
                )
            )
            val targetFolder = remapPathPrefix(item.folder, normalizedOld, normalizedNew)
            if (!pathsEqual(targetFolder, item.folder)) {
                val srcFile = File(item.folder, item.name)
                val dstFile = File(targetFolder, item.name)
                val conflictExists = srcFile.exists() && dstFile.exists()
                if (conflictExists && options.skipExistingConflicts) {
                    skippedConflicts++
                } else {
                    runCatching {
                        File(targetFolder).mkdirs()
                        downloadSystem.editDownload(
                            id = item.id,
                            applyUpdate = { editable -> editable.folder = targetFolder },
                            downloadJobExtraConfig = null,
                        )
                    }.onSuccess {
                        migratedDownloads++
                    }.onFailure { err ->
                        failedItems.add("${item.name}: ${err.localizedMessage ?: err.javaClass.simpleName}")
                    }
                }
            }
            completedSteps++
        }

        var movedExtraFiles = 0
        if (options.moveUntrackedFiles && extraFiles.isNotEmpty()) {
            val extraResult = moveUntrackedFilesBatch(
                oldFolder = normalizedOld,
                newFolder = normalizedNew,
                extraFiles = extraFiles,
                skipExistingConflicts = options.skipExistingConflicts,
                onFileStart = { fileName ->
                    onProgress(
                        DownloadFolderMigrationProgress(
                            completedCount = completedSteps,
                            totalCount = totalSteps,
                            currentItemName = fileName,
                        )
                    )
                    completedSteps++
                },
            )
            movedExtraFiles = extraResult.movedCount
            skippedConflicts += extraResult.skippedCount
            failedItems.addAll(extraResult.failedItems)
        }

        onProgress(
            DownloadFolderMigrationProgress(
                completedCount = totalSteps,
                totalCount = totalSteps,
                currentItemName = "",
            )
        )

        DownloadFolderMigrationResult(
            migratedDownloads = migratedDownloads,
            movedExtraFiles = movedExtraFiles,
            updatedCategories = updatedCategories,
            skippedConflicts = skippedConflicts,
            failedItems = failedItems,
        )
    }

    data class ExtraMoveOutcome(
        val movedCount: Int,
        val skippedCount: Int,
        val failedItems: List<String>,
    )

    companion object {
        fun collectUntrackedFiles(
            oldFolder: String,
            newFolder: String,
            managedCanonicalKeys: Set<String> = emptySet(),
        ): List<File> {
            val oldRoot = File(oldFolder)
            if (!oldRoot.isDirectory) return emptyList()
            val newRoot = File(newFolder)
            val newInsideOld = isPathUnderOrEqual(newRoot.absolutePath, oldRoot.absolutePath) &&
                !pathsEqual(newRoot.absolutePath, oldRoot.absolutePath)

            val result = mutableListOf<File>()
            val stack = ArrayDeque<File>()
            stack.addLast(oldRoot)
            while (stack.isNotEmpty()) {
                val current = stack.removeLast()
                if (newInsideOld && isPathUnderOrEqual(current.absolutePath, newRoot.absolutePath)) {
                    continue
                }
                val children = current.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        if (!(newInsideOld && isPathUnderOrEqual(child.absolutePath, newRoot.absolutePath))) {
                            stack.addLast(child)
                        }
                    } else if (child.isFile) {
                        if (canonicalKey(child) !in managedCanonicalKeys) {
                            result.add(child)
                        }
                    }
                }
            }
            return result
        }

        fun moveUntrackedFilesBatch(
            oldFolder: String,
            newFolder: String,
            extraFiles: List<File>,
            skipExistingConflicts: Boolean = true,
            onFileStart: (String) -> Unit = {},
        ): ExtraMoveOutcome {
            val normalizedOld = PathValidator.normalizeAbsolutePath(oldFolder) ?: oldFolder
            val normalizedNew = PathValidator.normalizeAbsolutePath(newFolder) ?: newFolder
            val oldPathObj = Paths.get(normalizedOld).normalize()
            val newPathObj = Paths.get(normalizedNew).normalize()
            var movedCount = 0
            var skippedCount = 0
            val failedItems = mutableListOf<String>()

            for (extraFile in extraFiles) {
                onFileStart(extraFile.name)
                val relPath = runCatching {
                    oldPathObj.relativize(extraFile.toPath().normalize())
                }.getOrNull() ?: continue
                val dstFile = newPathObj.resolve(relPath).normalize().toFile()
                if (dstFile.exists() && skipExistingConflicts) {
                    skippedCount++
                } else {
                    runCatching {
                        extraFile.tryAtomicMove(dstFile)
                    }.onSuccess {
                        movedCount++
                    }.onFailure { err ->
                        failedItems.add("${extraFile.name}: ${err.localizedMessage ?: err.javaClass.simpleName}")
                    }
                }
            }

            pruneEmptySubdirectories(
                root = File(normalizedOld),
                excludedSubtree = File(normalizedNew),
            )
            return ExtraMoveOutcome(
                movedCount = movedCount,
                skippedCount = skippedCount,
                failedItems = failedItems,
            )
        }

        private fun pruneEmptySubdirectories(root: File, excludedSubtree: File) {
            if (!root.isDirectory) return
            root.listFiles()?.forEach { child ->
                if (child.isDirectory && !isPathUnderOrEqual(child.absolutePath, excludedSubtree.absolutePath)) {
                    pruneEmptySubdirectories(child, excludedSubtree)
                    if (child.listFiles()?.isEmpty() == true) {
                        runCatching { child.delete() }
                    }
                }
            }
        }

        private fun canonicalKey(file: File): String {
            val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            return if (PathValidator.isWindowsPlatform()) canonical.lowercase() else canonical
        }

        fun pathsEqual(first: String, second: String): Boolean {
            val normA = PathValidator.normalizeAbsolutePath(first) ?: first.trim()
            val normB = PathValidator.normalizeAbsolutePath(second) ?: second.trim()
            return if (PathValidator.isWindowsPlatform()) {
                normA.equals(normB, ignoreCase = true)
            } else {
                normA == normB
            }
        }

        fun isPathUnderOrEqual(path: String, baseFolder: String): Boolean {
            val normPath = PathValidator.normalizeAbsolutePath(path) ?: return false
            val normBase = PathValidator.normalizeAbsolutePath(baseFolder) ?: return false
            val isWindows = PathValidator.isWindowsPlatform()
            val pObj = Paths.get(normPath).normalize()
            val bObj = Paths.get(normBase).normalize()
            if (pObj.root != bObj.root) return false
            if (isWindows) {
                val sP = pObj.toString()
                val sB = bObj.toString()
                val sep = if (sB.endsWith(File.separator)) sB else sB + File.separator
                return sP.equals(sB, ignoreCase = true) || sP.startsWith(sep, ignoreCase = true)
            }
            return pObj.startsWith(bObj)
        }

        fun remapPathPrefix(path: String, oldBase: String, newBase: String): String {
            if (!isPathUnderOrEqual(path, oldBase)) return path
            val normPath = PathValidator.normalizeAbsolutePath(path) ?: return path
            val normOld = PathValidator.normalizeAbsolutePath(oldBase) ?: return path
            val normNew = PathValidator.normalizeAbsolutePath(newBase) ?: return path
            val pObj = Paths.get(normPath).normalize()
            val oldObj = Paths.get(normOld).normalize()
            val newObj = Paths.get(normNew).normalize()
            if (pathsEqual(normPath, normOld)) {
                return newObj.toString()
            }
            val relative = if (PathValidator.isWindowsPlatform()) {
                val prefixLen = oldObj.toString().length
                val sub = pObj.toString().substring(prefixLen).trimStart('/', '\\')
                return newObj.resolve(sub).normalize().toString()
            } else {
                oldObj.relativize(pObj)
            }
            return newObj.resolve(relative).normalize().toString()
        }
    }
}
