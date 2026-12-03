package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkChecker
import com.abdownloadmanager.shared.downloaderinui.add.CanAddResult
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadChecker
import com.abdownloadmanager.shared.pages.adddownload.single.resolveInitialCategoryAndFolder
import com.abdownloadmanager.shared.util.category.Category
import com.abdownloadmanager.shared.util.category.CategoryItemWithId
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.category.CategoryStorage
import com.abdownloadmanager.shared.util.category.DefaultCategories
import com.abdownloadmanager.shared.util.category.ICategoryItemProvider
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DuplicateDetectionAndCategoryResolutionTest {

    private class FakeResponseInfo : IResponseInfo {
        override val isSuccessFul: Boolean = true
        override val requiresAuth: Boolean = false
        override val requireBasicAuth: Boolean = false
        override val resumeSupport: Boolean = true
        override val isWebPage: Boolean = false
        override val unsuccessFullException: Throwable? = null
    }

    private class FakeLinkChecker(
        initialCredentials: HttpDownloadCredentials,
    ) : LinkChecker<HttpDownloadCredentials, FakeResponseInfo, DownloadSize.Bytes>(initialCredentials) {
        override val suggestedName: StateFlow<String?> = MutableStateFlow(null)
        override val downloadSize: StateFlow<DownloadSize.Bytes?> = MutableStateFlow(null)
        override fun infoUpdated(responseInfo: FakeResponseInfo?) = Unit
        override suspend fun actualCheck(credentials: HttpDownloadCredentials): FakeResponseInfo = FakeResponseInfo()
    }

    private fun createCategoryManager(
        rootDir: File,
        scope: CoroutineScope,
        categories: List<Category>,
    ): CategoryManager {
        val storage = object : CategoryStorage {
            override suspend fun setCategories(categories: List<Category>) = Unit
            override suspend fun getCategories(): List<Category> = categories
            override suspend fun isCategoriesSet(): Boolean = true
        }
        val itemProvider = object : ICategoryItemProvider {
            override suspend fun getAll(): List<CategoryItemWithId> = emptyList()
        }
        val defaultCategories = DefaultCategories(
            icons = MyIcons,
            getDefaultDownloadFolder = { rootDir.absolutePath },
        )
        return CategoryManager(
            categoryStorage = storage,
            scope = scope,
            defaultCategoriesFactory = defaultCategories,
            categoryItemProvider = itemProvider,
        ).apply {
            setCategories(categories)
        }
    }

    @Test
    fun synchronousInitialCategoryResolutionEliminatesRootFolderRace() {
        val root = Files.createTempDirectory("kmdm-cat-sync-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val programsFolder = File(root, "Programs").apply { mkdirs() }
            val compressedFolder = File(root, "Compressed").apply { mkdirs() }
            val programs = Category(
                id = 1L,
                name = "Programs",
                icon = "",
                path = programsFolder.absolutePath,
                usePath = true,
                acceptedFileTypes = listOf("exe", "msi"),
            )
            val compressedNoPath = Category(
                id = 2L,
                name = "Compressed",
                icon = "",
                path = compressedFolder.absolutePath,
                usePath = false,
                acceptedFileTypes = listOf("zip"),
            )
            val categoryManager = createCategoryManager(root, scope, listOf(programs, compressedNoPath))

            // 命中 Programs 且开启默认分类时，同步返回 Programs 目录，避免先检根目录误判 CanAdd
            val matched = resolveInitialCategoryAndFolder(
                categoryManager = categoryManager,
                defaultSaveLocation = root.absolutePath,
                useCategoryByDefault = true,
                initialName = "installer.exe",
                initialLink = "https://example.com/installer.exe",
            )
            assertTrue(matched.useCategory)
            assertEquals(programs, matched.selectedCategory)
            assertEquals(programsFolder.absolutePath, matched.folder)

            // 关闭默认使用分类时保持根目录
            val disabledBySetting = resolveInitialCategoryAndFolder(
                categoryManager = categoryManager,
                defaultSaveLocation = root.absolutePath,
                useCategoryByDefault = false,
                initialName = "installer.exe",
                initialLink = "https://example.com/installer.exe",
            )
            assertFalse(disabledBySetting.useCategory)
            assertEquals(root.absolutePath, disabledBySetting.folder)

            // 命中分类但该分类未启用自定义路径（usePath=false）时回退默认根目录
            val noCustomPath = resolveInitialCategoryAndFolder(
                categoryManager = categoryManager,
                defaultSaveLocation = root.absolutePath,
                useCategoryByDefault = true,
                initialName = "bundle.zip",
                initialLink = "https://example.com/bundle.zip",
            )
            assertTrue(noCustomPath.useCategory)
            assertEquals(compressedNoPath, noCustomPath.selectedCategory)
            assertEquals(root.absolutePath, noCustomPath.folder)

            // 未命中任何分类时使用默认根目录
            val unmatched = resolveInitialCategoryAndFolder(
                categoryManager = categoryManager,
                defaultSaveLocation = root.absolutePath,
                useCategoryByDefault = true,
                initialName = "unknown.xyz",
                initialLink = "https://example.com/unknown.xyz",
            )
            assertFalse(unmatched.useCategory)
            assertEquals(root.absolutePath, unmatched.folder)
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun newDownloadCheckerDetectsDiskFileAndExistingTaskDuplicates(): Unit = runBlocking {
        val root = Files.createTempDirectory("kmdm-checker-dup-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val programsFolder = File(root, "Programs").apply { mkdirs() }
            // 仅磁盘存在同名普通文件（列表中无任务）
            File(programsFolder, "setup.exe").writeText("existing-on-disk")
            // 同名目录不应误判为同名普通文件
            File(programsFolder, "folder_same_name").mkdirs()

            val existingItems = mutableListOf<IDownloadItem>()
            val checker = NewDownloadChecker(
                initialName = "setup.exe",
                initialFolder = programsFolder.absolutePath,
                linkChecker = FakeLinkChecker(HttpDownloadCredentials(link = "https://example.com/setup.exe")),
                findDownloadItemsBy = { predicate -> existingItems.filter(predicate) },
                parentScope = scope,
            )

            // 1. 仅磁盘存在同名文件 -> FileAlreadyExistsOnDisk 且 isDuplicate = true
            checker.check()
            assertEquals(CanAddResult.FileAlreadyExistsOnDisk, checker.canAddResult.value)
            assertTrue(checker.isDuplicate.value)
            assertFalse(checker.canAdd.value)

            // 2. 下载列表也存在同路径任务 -> 优先返回 DownloadAlreadyExists(itemId) 且 isDuplicate = true
            existingItems += HttpDownloadItem(
                link = "https://example.com/setup.exe",
                id = 99L,
                folder = programsFolder.absolutePath,
                name = "setup.exe",
            )
            checker.check()
            val taskDup = assertIs<CanAddResult.DownloadAlreadyExists>(checker.canAddResult.value)
            assertEquals(99L, taskDup.itemId)
            assertTrue(checker.isDuplicate.value)

            // 3. 目标为全新文件名 -> CanAdd 且 isDuplicate = false
            checker.name.value = "fresh_setup.exe"
            checker.check()
            assertEquals(CanAddResult.CanAdd, checker.canAddResult.value)
            assertFalse(checker.isDuplicate.value)
            assertTrue(checker.canAdd.value)

            // 4. 目标仅存在同名文件夹而非文件 -> 不触发 FileAlreadyExistsOnDisk
            checker.name.value = "folder_same_name"
            checker.check()
            assertEquals(CanAddResult.CanAdd, checker.canAddResult.value)
            assertFalse(checker.isDuplicate.value)
        } finally {
            scope.cancel()
            root.deleteRecursively()
        }
    }
}
