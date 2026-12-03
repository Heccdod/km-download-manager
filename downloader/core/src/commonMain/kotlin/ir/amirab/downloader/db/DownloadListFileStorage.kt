package ir.amirab.downloader.db

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.utils.SuspendLockList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DownloadListFileStorage(
    private val downloadListFolder: File,
    private val fileSaver: TransactionalFileSaver,
) : IDownloadListDb {

    private val fileLocks = SuspendLockList<Long>()
    private val cacheLoadMutex = Mutex()
    @Volatile
    private var cachedItems: ConcurrentHashMap<Long, IDownloadItem>? = null

    fun getDownloadItemFile(id: Long): File {
        return downloadListFolder.resolve("$id.json")
    }

    private suspend fun ensureCacheLoaded(): ConcurrentHashMap<Long, IDownloadItem> {
        cachedItems?.let { return it }
        return cacheLoadMutex.withLock {
            cachedItems?.let { return it }
            val jsonExtension = ".json"
            val candidateFiles = downloadListFolder.listFiles()
                ?.mapNotNull { file ->
                    file.name
                        .takeIf { it.endsWith(jsonExtension) }
                        ?.removeSuffix(jsonExtension)
                        ?.toLongOrNull()
                        ?.let { id -> file to id }
                }
                .orEmpty()
            val map = ConcurrentHashMap<Long, IDownloadItem>(candidateFiles.size)
            coroutineScope {
                candidateFiles
                    .chunked(32)
                    .forEach { batch ->
                        batch.map { (file, id) ->
                            async(Dispatchers.IO) {
                                // 仅在 cacheLoadMutex 内扫盘读取，不嵌套获取 addLock/fileLocks，避免锁序死锁
                                fileSaver.readObject<IDownloadItem>(file)?.let { item -> map[id] = item }
                            }
                        }.awaitAll()
                    }
            }
            cachedItems = map
            map
        }
    }

    override suspend fun getAll(): List<IDownloadItem> {
        return withContext(Dispatchers.IO) {
            ensureCacheLoaded().values.toList()
        }
    }

    override suspend fun getById(id: Long): IDownloadItem? {
        cachedItems?.let { return it[id] }
        return withContext(Dispatchers.IO) {
            ensureCacheLoaded()[id]
        }
    }

    private val addLock = Mutex()
    override suspend fun add(item: IDownloadItem) {
        withContext(Dispatchers.IO) {
            val cache = ensureCacheLoaded()
            addLock.withLock {
                fileLocks.withLock(item.id) {
                    fileSaver.writeObject(getDownloadItemFile(item.id), item)
                    cache[item.id] = item
                    val lastId = getLastId()
                    if (lastId < item.id) {
                        setLastId(item.id)
                    }
                }
            }
        }
    }

    override suspend fun update(item: IDownloadItem) {
        withContext(Dispatchers.IO) {
            val cache = ensureCacheLoaded()
            // we don't use same lock for all items , but create lock for each item
            fileLocks.withLock(item.id) {
                // 若条目已被并发 removeById 删除，不再重新落盘或写回缓存，防止删后复活
                if (!cache.containsKey(item.id)) {
                    return@withLock
                }
                fileSaver.writeObject(getDownloadItemFile(item.id), item)
                cache[item.id] = item
            }
        }
    }

    override suspend fun removeById(itemId: Long) {
        withContext(Dispatchers.IO) {
            val cache = ensureCacheLoaded()
            fileLocks.withLock(itemId) {
                getDownloadItemFile(itemId).delete()
                cache.remove(itemId)
            }
        }
    }

    override suspend fun remove(item: IDownloadItem) {
        removeById(item.id)
    }


    private val lastIdFile = downloadListFolder.resolve("last_id.txt")
    private fun setLastId(id: Long) {
        fileSaver.writeObject(lastIdFile, id)
    }

    override suspend fun getLastId(): Long {
        return withContext(Dispatchers.IO) {
            var lastId = fileSaver.readObject<Long>(lastIdFile)
            if (lastId == null) {
                lastId = getLastIdFromFiles()
                setLastId(lastId)
            }
            lastId
        }
    }

    private fun getLastIdFromFiles(): Long {
        return downloadListFolder.listFiles()!!.filter {
            it.name.endsWith(".json") && it.isFile
        }.maxOfOrNull {
            it.name
                .substring(0, it.name.length - ".json".length)
                .toLong()
        } ?: -1L
    }
}
