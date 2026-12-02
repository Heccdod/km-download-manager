package ir.amirab.downloader.queue

import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.DownloadManagerMinimalControl
import ir.amirab.downloader.downloaditem.DownloadItemContext
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SiteConcurrencyQueueTest {

    private class FakeControl(
        private val siteById: Map<Long, String>,
        private val hostMaxConcurrent: Map<String, Int>,
    ) : DownloadManagerMinimalControl {
        val startedOrder = Collections.synchronizedList(mutableListOf<Long>())
        val activeIds = ConcurrentHashMap.newKeySet<Long>()
        private val activatableIds = siteById.keys.toMutableSet()

        override val listOfJobsEvents = MutableSharedFlow<DownloadManagerEvents>(extraBufferCapacity = 32)

        override suspend fun startJob(id: Long, context: DownloadItemContext) {
            activeIds.add(id)
            startedOrder.add(id)
        }

        override suspend fun stopJob(id: Long, context: DownloadItemContext) {
            activeIds.remove(id)
        }

        override fun canActivateJob(id: Long): Boolean = id in activatableIds

        override fun canStartJobByHostConcurrency(id: Long, pendingActiveIds: Set<Long>): Boolean {
            val host = siteById[id] ?: return true
            val limit = hostMaxConcurrent[host] ?: return true
            val currentForHost = (activeIds + pendingActiveIds).count { it != id && siteById[it] == host }
            return currentForHost < limit
        }

        fun completeJob(id: Long) {
            activeIds.remove(id)
            activatableIds.remove(id)
            listOfJobsEvents.tryEmit(
                DownloadManagerEvents.OnJobCompleted(
                    HttpDownloadItem(
                        id = id,
                        folder = ".",
                        name = "$id.zip",
                        link = "https://${siteById[id] ?: "example.com"}/$id.zip",
                    ),
                    EmptyContext,
                )
            )
        }
    }

    @Test
    fun manualQueueSkipsHostSaturatedItemWithoutRemovingItAndStartsWhenReleased() = runBlocking {
        val testScope = CoroutineScope(SupervisorJob())
        try {
            // 任务 1、2 同属 a.example.com（限并发 1），任务 3 属 b.example.com（不限）
            val control = FakeControl(
                siteById = mapOf(1L to "a.example.com", 2L to "a.example.com", 3L to "b.example.com"),
                hostMaxConcurrent = mapOf("a.example.com" to 1),
            )
            val manualQueue = ManualDownloadQueue(control, testScope)
            manualQueue.boot()
            manualQueue.setMaxConcurrent(2)

            manualQueue.resume(1L)
            manualQueue.resume(2L)
            manualQueue.resume(3L)
            delay(700)

            // 任务 1 启动占满 siteA，任务 2 因 siteA 限流暂缓保留在队列，队列继续拉起任务 3
            assertTrue(1L in control.startedOrder, "startedOrder=${control.startedOrder}, order1=${manualQueue.getOrder(1L)}, order2=${manualQueue.getOrder(2L)}, order3=${manualQueue.getOrder(3L)}")
            assertTrue(3L in control.startedOrder, "startedOrder=${control.startedOrder}")
            assertTrue(2L !in control.startedOrder, "startedOrder=${control.startedOrder}")
            assertTrue(manualQueue.getOrder(2L) >= 0)
            assertEquals(setOf(1L, 3L), control.activeIds.toSet())

            // 任务 1 完成后，ManualDownloadQueue debouncedShake(500ms) 自动唤醒并拉起被暂缓的任务 2
            control.completeJob(1L)
            delay(700)

            assertTrue(2L in control.startedOrder, "startedOrder=${control.startedOrder}")
            assertEquals(setOf(2L, 3L), control.activeIds.toSet())
        } finally {
            testScope.cancel()
        }
    }
}
