@file:OptIn(ExperimentalTime::class)

package ir.amirab.downloader

import ir.amirab.downloader.db.DownloadListFileStorage
import ir.amirab.downloader.db.DownloadQueuePersistedDataAccess
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.db.TransactionalFileSaver
import ir.amirab.downloader.downloaditem.DownloadItemContext
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.queue.DownloadQueue
import ir.amirab.downloader.queue.QueueEvent
import ir.amirab.downloader.queue.ScheduleMode
import ir.amirab.downloader.queue.ScheduleTimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime

class RegressionFixesCoreTest {

    private fun createTestFileSaver(): TransactionalFileSaver {
        val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            serializersModule = SerializersModule {
                polymorphic(IDownloadItem::class) {
                    subclass(HttpDownloadItem::class, HttpDownloadItem.serializer())
                    defaultDeserializer { HttpDownloadItem.serializer() }
                }
            }
        }
        return TransactionalFileSaver(json)
    }

    private fun newHttpItem(id: Long, name: String = "file_$id.bin"): HttpDownloadItem {
        return HttpDownloadItem(
            link = "https://example.com/$name",
            id = id,
            folder = ".",
            name = name,
        )
    }

    private data class EndTimeSnapshot(
        val event: QueueEvent.QueueEndTimeReached,
        val activeCountAtEvent: Int,
        val queueActiveAtEvent: Boolean,
        val stoppedIdsAtEvent: Set<Long>,
    )

    @Test
    fun queueEndTimeReachedEmitsOnlyAfterActiveJobsAreStopped(): Unit = runBlocking {
        val activeIds = ConcurrentHashMap.newKeySet<Long>()
        val stoppedIds = ConcurrentHashMap.newKeySet<Long>()
        val jobEvents = MutableSharedFlow<DownloadManagerEvents>(extraBufferCapacity = 32)
        val snapshotDeferred = CompletableDeferred<EndTimeSnapshot>()

        val control = object : DownloadManagerMinimalControl {
            override val listOfJobsEvents = jobEvents

            override suspend fun startJob(id: Long, context: DownloadItemContext) {
                activeIds.add(id)
            }

            override suspend fun stopJob(id: Long, context: DownloadItemContext) {
                // 模拟真实下载任务停止耗时：若事件先于 stopAsync() 发出，回调时 activeIds 仍非空
                delay(150)
                activeIds.remove(id)
                stoppedIds.add(id)
                jobEvents.tryEmit(
                    DownloadManagerEvents.OnJobCanceled(
                        downloadItem = newHttpItem(id),
                        context = context,
                        e = CancellationException("stopped by queue"),
                    )
                )
            }

            override fun canActivateJob(id: Long): Boolean = id in setOf(1L, 2L)
        }

        val db = object : DownloadQueuePersistedDataAccess {
            var model = QueueModel(
                id = 11L,
                name = "auto-stop-queue",
                maxConcurrent = 2,
                queueItems = listOf(1L, 2L),
                stopQueueOnEmpty = false,
            )

            override suspend fun setModel(queue: QueueModel) {
                model = queue
            }

            override suspend fun getModel(): QueueModel = model
        }

        lateinit var queue: DownloadQueue
        queue = DownloadQueue(
            persistedModel = db.model,
            persistedData = db,
            downloadEvents = control,
            onQueueEvent = { event ->
                if (event is QueueEvent.QueueEndTimeReached) {
                    snapshotDeferred.complete(
                        EndTimeSnapshot(
                            event = event,
                            activeCountAtEvent = activeIds.size,
                            queueActiveAtEvent = queue.isQueueActive,
                            stoppedIdsAtEvent = stoppedIds.toSet(),
                        )
                    )
                }
            },
        )

        try {
            queue.boot()
            queue.start()

            withTimeout(3_000) {
                while (activeIds.size < 2) {
                    delay(10)
                }
            }
            assertTrue(queue.isQueueActive)
            assertEquals(setOf(1L, 2L), activeIds.toSet())

            val tz = TimeZone.currentSystemDefault()
            val targetDateTime = kotlin.time.Instant
                .fromEpochMilliseconds(System.currentTimeMillis() + 350L)
                .toLocalDateTime(tz)

            queue.setScheduledTimes {
                ScheduleTimes(
                    daysOfWeek = DayOfWeek.entries.toSet(),
                    startTime = LocalTime(0, 0),
                    endTime = targetDateTime.time,
                    enabledStartTime = false,
                    enabledEndTime = true,
                    scheduleMode = ScheduleMode.ONCE,
                    oneTimeDate = targetDateTime.date.toString(),
                )
            }

            val snapshot = withTimeout(5_000) { snapshotDeferred.await() }
            assertEquals(11L, snapshot.event.queueId)
            assertTrue(snapshot.event.wasActive, "到点触发前队列处于活跃状态，事件必须携带 wasActive = true")
            assertEquals(0, snapshot.activeCountAtEvent, "发出 QueueEndTimeReached 瞬间本队列活跃任务数必须已归零")
            assertFalse(snapshot.queueActiveAtEvent, "发出 QueueEndTimeReached 瞬间队列本身必须已停止")
            assertEquals(setOf(1L, 2L), snapshot.stoppedIdsAtEvent)
        } finally {
            queue.dispose()
        }
    }

    @Test
    fun cancelingAutoStopJobDoesNotEmitQueueEndTimeReached(): Unit = runBlocking {
        val activeIds = ConcurrentHashMap.newKeySet<Long>()
        val receivedEvents = CopyOnWriteArrayList<QueueEvent>()
        val control = object : DownloadManagerMinimalControl {
            override val listOfJobsEvents = MutableSharedFlow<DownloadManagerEvents>(extraBufferCapacity = 16)
            override suspend fun startJob(id: Long, context: DownloadItemContext) {
                activeIds.add(id)
            }

            override suspend fun stopJob(id: Long, context: DownloadItemContext) {
                activeIds.remove(id)
            }

            override fun canActivateJob(id: Long): Boolean = id == 1L
        }
        val db = object : DownloadQueuePersistedDataAccess {
            var model = QueueModel(
                id = 12L,
                name = "cancel-auto-stop-queue",
                maxConcurrent = 1,
                queueItems = listOf(1L),
            )

            override suspend fun setModel(queue: QueueModel) {
                model = queue
            }

            override suspend fun getModel(): QueueModel = model
        }
        val queue = DownloadQueue(db.model, db, control) { receivedEvents.add(it) }
        try {
            queue.boot()
            queue.start()
            withTimeout(3_000) {
                while (1L !in activeIds) {
                    delay(10)
                }
            }

            val tz = TimeZone.currentSystemDefault()
            val targetDateTime = kotlin.time.Instant
                .fromEpochMilliseconds(System.currentTimeMillis() + 300L)
                .toLocalDateTime(tz)

            queue.setScheduledTimes {
                ScheduleTimes(
                    daysOfWeek = DayOfWeek.entries.toSet(),
                    startTime = LocalTime(0, 0),
                    endTime = targetDateTime.time,
                    enabledStartTime = false,
                    enabledEndTime = true,
                    scheduleMode = ScheduleMode.ONCE,
                    oneTimeDate = targetDateTime.date.toString(),
                )
            }

            // 在到达 endTime 之前关闭定时停止，取消 autoStopJob
            delay(50)
            queue.setScheduledTimes { copy(enabledEndTime = false) }

            // 等待超过原定 endTime，确认不会误发 QueueEndTimeReached
            delay(450)
            assertTrue(receivedEvents.none { it is QueueEvent.QueueEndTimeReached })
            assertTrue(queue.isQueueActive)
        } finally {
            queue.dispose()
        }
    }

    @Test
    fun downloadListFileStorageColdStartConcurrentAddAndGetAllDoesNotLoseItems(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_dl_storage_cold_").toFile()
        try {
            val fileSaver = createTestFileSaver()
            // 先预置 1..20 条历史记录落盘，使新实例冷启动扫盘有真实负载
            val seedStorage = DownloadListFileStorage(tempDir, fileSaver)
            for (id in 1L..20L) {
                seedStorage.add(newHttpItem(id, "seed_$id.bin"))
            }

            // 全新实例（cachedItems == null）冷启动并发执行 getAll / getById / add
            val coldStorage = DownloadListFileStorage(tempDir, fileSaver)
            withTimeout(15_000) {
                val readJobs = (1..8).map {
                    async(Dispatchers.Default) {
                        coldStorage.getAll()
                    }
                }
                val getByIdJobs = (1L..4L).map { id ->
                    async(Dispatchers.Default) {
                        coldStorage.getById(id)
                    }
                }
                val addJobs = (21L..40L).map { id ->
                    async(Dispatchers.Default) {
                        coldStorage.add(newHttpItem(id, "added_$id.bin"))
                    }
                }
                readJobs.awaitAll()
                getByIdJobs.awaitAll()
                addJobs.awaitAll()
            }

            val allItems = coldStorage.getAll()
            assertEquals(
                (1L..40L).toSet(),
                allItems.map { it.id }.toSet(),
                "冷启动并发 add 与 getAll 后不应丢失任何历史或新增条目",
            )
            for (id in 1L..40L) {
                assertNotNull(coldStorage.getById(id), "条目 $id 应存在于内存缓存中")
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun downloadListFileStorageConcurrentRemoveAndUpdateDoesNotResurrect(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_dl_storage_rm_upd_").toFile()
        try {
            val fileSaver = createTestFileSaver()
            val storage = DownloadListFileStorage(tempDir, fileSaver)
            val ids = (1L..30L).toList()
            for (id in ids) {
                storage.add(newHttpItem(id, "init_$id.bin"))
            }
            assertEquals(ids.size, storage.getAll().size)

            // 对每个条目并发执行 removeById 与多次 update，验证绝不出现删后复活或死锁
            withTimeout(15_000) {
                ids.flatMap { id ->
                    listOf(
                        async(Dispatchers.Default) {
                            storage.removeById(id)
                        },
                        async(Dispatchers.Default) {
                            storage.update(newHttpItem(id, "updated_a_$id.bin"))
                        },
                        async(Dispatchers.Default) {
                            storage.update(newHttpItem(id, "updated_b_$id.bin"))
                        },
                        async(Dispatchers.Default) {
                            storage.update(newHttpItem(id, "updated_c_$id.bin"))
                        },
                    )
                }.awaitAll()
            }

            assertTrue(storage.getAll().isEmpty(), "所有已删条目均不应残留在 getAll 缓存中")
            for (id in ids) {
                assertNull(storage.getById(id), "已删条目 $id 不应被并发 update 复活到缓存")
                assertFalse(
                    storage.getDownloadItemFile(id).exists(),
                    "已删条目 $id 不应被并发 update 重新写回磁盘",
                )
            }

            // 确认合法的 update（含温缓存与冷启动直接 update）不受影响，且对不存在条目的 update 为无操作
            val existing = newHttpItem(100L, "v1.bin")
            storage.add(existing)
            storage.update(existing.copy(name = "v2.bin"))
            assertEquals("v2.bin", storage.getById(100L)?.name)

            val coldStorage = DownloadListFileStorage(tempDir, fileSaver)
            coldStorage.update(existing.copy(name = "v3_cold.bin"))
            assertEquals("v3_cold.bin", coldStorage.getById(100L)?.name)
            assertEquals(listOf(100L), coldStorage.getAll().map { it.id })

            coldStorage.update(newHttpItem(999L, "ghost.bin"))
            assertNull(coldStorage.getById(999L))
            assertFalse(coldStorage.getDownloadItemFile(999L).exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
