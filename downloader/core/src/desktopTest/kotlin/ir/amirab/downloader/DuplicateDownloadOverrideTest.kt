package ir.amirab.downloader

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.db.IDownloadListDb
import ir.amirab.downloader.db.IDownloadPartListDb
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloader
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.part.Parts
import ir.amirab.downloader.utils.DuplicateFilterByPath
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import ir.amirab.downloader.utils.OnDuplicateStrategy
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DuplicateDownloadOverrideTest {

    private class InMemoryDownloadListDb : IDownloadListDb {
        private val items = ConcurrentHashMap<Long, IDownloadItem>()
        private val lastId = AtomicLong(0L)

        override suspend fun getAll(): List<IDownloadItem> = items.values.toList()
        override suspend fun getById(id: Long): IDownloadItem? = items[id]
        override suspend fun add(item: IDownloadItem) {
            items[item.id] = item
            lastId.updateAndGet { maxOf(it, item.id) }
        }

        override suspend fun update(item: IDownloadItem) {
            items[item.id] = item
        }

        override suspend fun remove(item: IDownloadItem) {
            items.remove(item.id)
        }

        override suspend fun removeById(itemId: Long) {
            items.remove(itemId)
        }

        override suspend fun getLastId(): Long = lastId.get()
    }

    private class InMemoryPartListDb : IDownloadPartListDb {
        private val parts = ConcurrentHashMap<Long, Parts>()
        override suspend fun getParts(id: Long): Parts? = parts[id]
        override suspend fun setParts(id: Long, parts: Parts) {
            this.parts[id] = parts
        }

        override suspend fun clear() {
            parts.clear()
        }

        override suspend fun removeParts(id: Long) {
            parts.remove(id)
        }
    }

    private fun createTestDownloadManager(dataDir: File): Pair<DownloadManager, InMemoryDownloadListDb> {
        val dlDb = InMemoryDownloadListDb()
        val partDb = InMemoryPartListDb()
        val fakeHttpClient = object : HttpDownloaderClient() {
            override suspend fun actualHead(
                credentials: IHttpDownloadCredentials,
                start: Long?,
                end: Long?,
            ): HttpResponseInfo = error("network not used in this test")

            override suspend fun actualConnect(
                credentials: IHttpBasedDownloadCredentials,
                start: Long?,
                end: Long?,
            ): Connection<HttpResponseInfo> = error("network not used in this test")
        }
        val registry = DownloaderRegistry().apply {
            add(HttpDownloader(lazyOf(fakeHttpClient)))
        }
        val manager = DownloadManager(
            dlListDb = dlDb,
            partListDb = partDb,
            settings = DownloadSettings(defaultThreadCount = 4),
            emptyFileCreator = EmptyFileCreator(
                diskStat = object : IDiskStat {
                    override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                },
                useSparseFile = { false },
            ),
            downloaderRegistry = registry,
            downloadDataFolder = dataDir,
        )
        return manager to dlDb
    }

    @Test
    fun duplicateFilterByPathMatchesNormalizedPaths() {
        val tempRoot = Files.createTempDirectory("kmdm-dup-filter-test").toFile()
        try {
            val programsDir = File(tempRoot, "Programs").apply { mkdirs() }
            val redundantPath = File(File(tempRoot, "Sub/../Programs"), "installer.exe")
            val item = HttpDownloadItem(
                link = "https://example.com/installer.exe",
                id = 1L,
                folder = programsDir.absolutePath,
                name = "installer.exe",
            )
            assertTrue(DuplicateFilterByPath(redundantPath).isDuplicate(item))
            assertFalse(
                DuplicateFilterByPath(File(programsDir, "other.exe")).isDuplicate(item)
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun overrideDownloadDeletesDiskOnlyFileAndKeepsOriginalName(): Unit = runBlocking {
        val root = Files.createTempDirectory("kmdm-override-disk-only").toFile()
        try {
            val downloadDir = File(root, "downloads").apply { mkdirs() }
            val dataDir = File(root, "data").apply { mkdirs() }
            val existingDiskFile = File(downloadDir, "app.exe").apply {
                writeText("old-disk-payload")
            }
            assertTrue(existingDiskFile.isFile)

            val (manager, db) = createTestDownloadManager(dataDir)
            val newId = manager.addDownload(
                NewDownloadItemProps(
                    downloadItem = HttpDownloadItem(
                        link = "https://example.com/app.exe",
                        id = -1L,
                        folder = downloadDir.absolutePath,
                        name = "app.exe",
                    ),
                    onDuplicateStrategy = OnDuplicateStrategy.OverrideDownload,
                    extraConfig = null,
                    context = EmptyContext,
                )
            )

            val saved = db.getById(newId)
            // 点「替换」时旧磁盘文件应被删除，且新任务保留原始文件名 app.exe，而不是被重命名为 app_1.exe
            assertFalse(existingDiskFile.exists(), "旧磁盘同名文件应被删除以实现真正替换")
            assertEquals("app.exe", saved?.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun addNumberedKeepsDiskOnlyFileAndCreatesNumberedName(): Unit = runBlocking {
        val root = Files.createTempDirectory("kmdm-numbered-disk-only").toFile()
        try {
            val downloadDir = File(root, "downloads").apply { mkdirs() }
            val dataDir = File(root, "data").apply { mkdirs() }
            val existingDiskFile = File(downloadDir, "archive.zip").apply {
                writeText("keep-me")
            }

            val (manager, db) = createTestDownloadManager(dataDir)
            val newId = manager.addDownload(
                NewDownloadItemProps(
                    downloadItem = HttpDownloadItem(
                        link = "https://example.com/archive.zip",
                        id = -1L,
                        folder = downloadDir.absolutePath,
                        name = "archive.zip",
                    ),
                    onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                    extraConfig = null,
                    context = EmptyContext,
                )
            )

            val saved = db.getById(newId)
            assertTrue(existingDiskFile.exists())
            assertEquals("keep-me", existingDiskFile.readText())
            assertEquals("archive_1.zip", saved?.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun overrideDownloadRemovesExistingTaskAndDiskFile(): Unit = runBlocking {
        val root = Files.createTempDirectory("kmdm-override-task-and-disk").toFile()
        try {
            val downloadDir = File(root, "downloads").apply { mkdirs() }
            val dataDir = File(root, "data").apply { mkdirs() }
            val existingDiskFile = File(downloadDir, "tool.msi").apply {
                writeText("old-completed-binary")
            }

            val (manager, db) = createTestDownloadManager(dataDir)
            db.add(
                HttpDownloadItem(
                    link = "https://example.com/tool.msi",
                    id = 42L,
                    folder = downloadDir.absolutePath,
                    name = "tool.msi",
                    status = DownloadStatus.Completed,
                )
            )

            val newId = manager.addDownload(
                NewDownloadItemProps(
                    downloadItem = HttpDownloadItem(
                        link = "https://example.com/tool.msi",
                        id = -1L,
                        folder = downloadDir.absolutePath,
                        name = "tool.msi",
                    ),
                    onDuplicateStrategy = OnDuplicateStrategy.OverrideDownload,
                    extraConfig = null,
                    context = EmptyContext,
                )
            )

            assertEquals(null, db.getById(42L))
            assertFalse(existingDiskFile.exists())
            assertEquals("tool.msi", db.getById(newId)?.name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun abortStrategyThrowsWhenDiskOnlyFileExists(): Unit = runBlocking {
        val root = Files.createTempDirectory("kmdm-abort-disk-only").toFile()
        try {
            val downloadDir = File(root, "downloads").apply { mkdirs() }
            val dataDir = File(root, "data").apply { mkdirs() }
            File(downloadDir, "dup.bin").writeText("existing")

            val (manager, _) = createTestDownloadManager(dataDir)
            assertFailsWith<IllegalStateException> {
                manager.addDownload(
                    NewDownloadItemProps(
                        downloadItem = HttpDownloadItem(
                            link = "https://example.com/dup.bin",
                            id = -1L,
                            folder = downloadDir.absolutePath,
                            name = "dup.bin",
                        ),
                        onDuplicateStrategy = OnDuplicateStrategy.Abort,
                        extraConfig = null,
                        context = EmptyContext,
                    )
                )
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
