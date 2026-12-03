package ir.amirab.downloader.queue

import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.DownloadManagerMinimalControl
import ir.amirab.downloader.db.DownloadQueuePersistedDataAccess
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.downloaditem.contexts.Queue
import ir.amirab.downloader.downloaditem.contexts.ResumedBy
import ir.amirab.downloader.downloaditem.contexts.StoppedBy
import ir.amirab.downloader.utils.swap
import ir.amirab.downloader.utils.swapped
import ir.amirab.util.coroutines.debounce
import ir.amirab.util.guardedEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds


class DownloadQueue(
    persistedModel: QueueModel,
    val persistedData: DownloadQueuePersistedDataAccess,
    val downloadEvents: DownloadManagerMinimalControl,
    val onQueueEvent: (QueueEvent) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob())

    //    private val mutex = Mutex()
    private var booted = guardedEntry()

    private val _queueModel = MutableStateFlow(
        persistedModel
    )
    val queueModel = _queueModel.asStateFlow()
    fun getQueueModel() = queueModel.value

    // this must not change
    val id: Long = getQueueModel().id
    private val stopQueueOnEmpty: Boolean
        get() = getQueueModel().stopQueueOnEmpty
    private val maxConcurrent
        get() = getQueueModel().maxConcurrent
    private val scheduleTimes: ScheduleTimes
        get() = getQueueModel().scheduledTimes

    private val activeItems = Collections.synchronizedSet(mutableSetOf<Long>())
    private val canceledItems = Collections.synchronizedSet(mutableSetOf<Long>())
    private val trimmedItems = Collections.synchronizedSet(mutableSetOf<Long>())

    private val _queueActiveFlow = MutableStateFlow(false)
    val activeFlow = _queueActiveFlow.asStateFlow()
    val isQueueActive: Boolean get() = activeFlow.value

    fun onEvent(event: QueueEvent) {
        this.onQueueEvent(event)
    }

    fun boot() {
        booted.action {
            startListenerJob()
            setupAutoStartAndStop()
            setupAutoSave()
        }
    }

    private fun setupAutoSave() {
        queueModel.onEach {
            persist()
        }.launchIn(scope)
    }

    private fun setupAutoStartAndStop() {
        setUpAutoStartJob()
        setUpAutoStopJob()
    }

    private fun setActive(v: Boolean) {
        _queueActiveFlow.value = v
        if (v) {
//            println("start queue job")
        } else {
//            println("stop queue job")
        }
    }

    private fun onDownloadCanceled(id: Long, e: Throwable) {
        val removed = activeItems.remove(id)
        if (isQueueActive) {
            if (!trimmedItems.remove(id)) {
                canceledItems.add(id)
            }
        }
        shake(
            itemChangeHappened = removed,
        )
    }


    private fun onDownloadFinished(id: Long) {
        removeFromQueue(id)
        shake(
            itemChangeHappened = true,
        )
    }

    fun start() {
        if (stopping) return
//        println("on start queue")
        canceledItems.clear()
        trimmedItems.clear()
        ensureBooted()
        setActive(true)
//        println("starting")
        shake(
            delayed = false
        )
        return
    }

    private fun ensureBooted() {
        if (!booted.isDone()) {
            error("queue is not booted!")
        }
    }

    private fun shake(
        itemChangeHappened: Boolean = false,
        delayed: Boolean = true,
    ) {
        if (delayed) {
            debouncedShake(itemChangeHappened)
        } else {
            actualShake(itemChangeHappened)
        }
    }

    private fun actualShake(
        itemChangeHappened: Boolean = false
    ): Boolean {
//        println("shake queue")
        return when {
            !isQueueActive -> false
            activeItems.isEmpty() && (getDownloadableItemFromQueue() == null) -> {
                if (hasWaitingItemsInQueue()) {
                    // 仍有可下载项但因同站点并发上限暂时阻塞，保持队列激活等待名额释放
                    return false
                }
                if (stopQueueOnEmpty) {
                    stop()
                }
                if (itemChangeHappened) {
                    onEvent(QueueEvent.OnQueueBecomesEmpty(id))
                }
                false
            }

            else -> {
                if (activeItems.size < maxConcurrent) {
                    extend()
                } else if (activeItems.size > maxConcurrent) {
                    trim()
                }
                true
            }
        }
    }

    // Note: it mostly happens in ManualDownloadQueue. couldn't fully reproduce it here yet. adding it just for safety.
    // If multiple downloads are canceled at the same time, multiple `shake` calls may occur.
    // In these situations, there is an issue where other downloads might resume
    // (even though they are already being stopped but their events have not been received yet).
    // So we use a debounced call to ensure all events are received first.
    val debouncedShake = scope.debounce(
        fn = ::actualShake,
        delayMillis = 500,
        previousValueMerge = { wasItemChangeHappened, itemChangeHappened ->
            wasItemChangeHappened || itemChangeHappened
        }
    )

    private var listenerJob: Job? = null
    private fun startListenerJob() {
        listenerJob = downloadEvents.listOfJobsEvents.onEach {
            if (!getQueueModel().queueItems.contains(it.downloadItem.id)) {
                // 其他队列或手动下载完成/释放了站点并发名额时，唤醒当前激活队列检查等待任务
                if (
                    isQueueActive &&
                    (it is DownloadManagerEvents.OnJobCompleted ||
                        it is DownloadManagerEvents.OnJobCanceled ||
                        it is DownloadManagerEvents.OnJobRemoved) &&
                    hasWaitingItemsInQueue()
                ) {
                    shake(itemChangeHappened = false)
                }
                return@onEach
            }
//            println("we (${getQueueModel().name}) found ${it.downloadItem.id} in ${getQueueModel().queueItems} command ${it}")
            when (it) {
                is DownloadManagerEvents.OnJobAdded -> {
                }

                is DownloadManagerEvents.OnJobCanceled -> onDownloadCanceled(
                    it.downloadItem.id,
                    it.e
                )

                is DownloadManagerEvents.OnJobCompleted -> onDownloadFinished(it.downloadItem.id)
                is DownloadManagerEvents.OnJobStarted -> {}
                is DownloadManagerEvents.OnJobStarting -> {}
                is DownloadManagerEvents.OnJobChanged -> {}
                is DownloadManagerEvents.OnJobRemoved -> onDownloadRemoved(it.downloadItem.id)
            }
        }.launchIn(scope)
    }

    private var autoStartJob: Job? = null
    private fun cancelAutoStartJob() {
        autoStartJob?.cancel()
        autoStartJob = null
    }

    private suspend fun delayUntilEpochMillis(targetEpochMs: Long) {
        while (true) {
            val remaining = targetEpochMs - System.currentTimeMillis()
            if (remaining <= 0L) break
            // 分段等待避免系统休眠/挂起期间单调时钟停止导致醒来后触发延误
            delay(minOf(remaining, 30_000L).milliseconds)
        }
    }

    private fun setUpAutoStartJob() {
        cancelAutoStartJob()
        val scheduleTimes = scheduleTimes
        if (scheduleTimes.enabledStartTime) {
            val targetTime = scheduleTimes.getNextStartEpochMillisOrNull() ?: return
            autoStartJob = scope.launch {
                delayUntilEpochMillis(targetTime)
                val wasActive = isQueueActive
                onEvent(QueueEvent.OnQueueStartTimeReached(id, wasActive))
                start()
                //wait a little
                delay(1.seconds)
                // 注册下一次执行（ONCE 模式在下次计算时会返回 null 自动结束）
                setUpAutoStartJob()
            }
        }
    }

    private var autoStopJob: Job? = null
    private fun cancelAutoStopJob() {
        autoStopJob?.cancel()
        autoStopJob = null
    }

    private fun setUpAutoStopJob() {
        cancelAutoStopJob()
        val scheduleTimes = scheduleTimes
        if (scheduleTimes.enabledEndTime) {
            val targetTime = scheduleTimes.getNextStopEpochMillisOrNull() ?: return
            autoStopJob = scope.launch {
                delayUntilEpochMillis(targetTime)
                val wasActive = isQueueActive
                // 先同步等待本队列活跃任务全部停止，再触发到点事件，避免关机/休眠/退出动作因活跃数大于 0 而跳过
                stopAsync()
                onEvent(QueueEvent.QueueEndTimeReached(id, wasActive))
                //wait a little
                delay(1.seconds)
                // 注册下一次执行（ONCE 模式在下次计算时会返回 null 自动结束）
                setUpAutoStopJob()
            }
        }
    }


    private fun onDownloadRemoved(id: Long) {
        removeFromQueue(id)
    }

    fun stop() {
        scope.launch {
//            println("stopping")
            stopAsync()
        }
    }

    private val stopMutex = Mutex()

    @Volatile
    var stopping = false
    suspend fun stopAsync() {
        stopMutex.withLock {
            setActive(false)
            stopping = true
            try {
                val activeSnapshot = synchronized(activeItems) { activeItems.toList() }
                val stopJobs = activeSnapshot.map {
                    scope.async {
                        try {
                            downloadEvents.stopJob(it, StoppedBy(me))
                        } catch (e: CancellationException) {
                            if (!currentCoroutineContext().isActive) {
                                throw e
                            }
                        } catch (_: Throwable) {
                        } finally {
                            activeItems.remove(it)
                        }
                    }
                }
                stopJobs.awaitAll()
            } finally {
                stopping = false
            }
        }
    }


    fun setScheduledTimes(
        updater: ScheduleTimes.() -> ScheduleTimes
    ) {
        _queueModel.update {
            it.copy(scheduledTimes = updater(it.scheduledTimes))
        }
        setupAutoStartAndStop()
    }

    fun setName(newValue: String) {
        _queueModel.update {
            it.copy(name = newValue)
        }
    }

    fun setMaxConcurrent(value: Int) {
        _queueModel.update {
            it.copy(maxConcurrent = value)
        }
        shake()
    }

    fun setStopQueueOnEmpty(enabled: Boolean) {
        _queueModel.update {
            it.copy(
                stopQueueOnEmpty = enabled
            )
        }
        shake()
    }

    fun setMaxRetryCount(value: Int?) {
        _queueModel.update {
            it.copy(
                maxRetryCount = value?.coerceIn(0, 1024)
            )
        }
    }

    fun move(listOfIds: List<Long>, diff: Int) {
        if (diff == 0) return
        _queueModel.update { q ->
            val movingIndexes = listOfIds.mapNotNull {
                q.queueItems.indexOf(it).takeIf { index -> index != -1 }
            }
                //from big to small
                .sortedDescending()
                .let {
                    if (diff < 0) it.reversed()
                    else it
                }
            if (movingIndexes.isEmpty()) {
                return@update q
            }
            val m = q.queueItems.toMutableList()
            val queueIndices = q.queueItems.indices
            val dontMovedPositions = mutableSetOf<Int>()
//            println("moving indexes $movingIndexes")
            for (index in movingIndexes) {
                val newPosition = index + diff
                //don't move out of list index
                if (newPosition !in queueIndices) {
//                    println("we don't move index $index to $newPosition")
                    dontMovedPositions.add(index)
                    continue
                }
                //we don't want to swap to an item that already wants swap
                if (newPosition in dontMovedPositions) {
//                    println("we don't move index $index to $newPosition cause of $dontMovedPositions")
                    dontMovedPositions.add(index)
                    continue
                }
                m.swap(index, newPosition)
            }
            q.copy(
                queueItems = m.toList()
            )
        }
    }

    fun moveUp(listOfIds: List<Long>) {
        move(listOfIds, -1)
    }

    fun moveDown(listOfIds: List<Long>) {
        move(listOfIds, 1)
    }

    fun swapOrders(order: Int, toOrder: (List<Long>) -> Int) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems.swapped(order, toOrder(it.queueItems))
            )
        }
    }

    fun swapQueueItem(item: Long, toPosition: (List<Long>) -> Int) {
        _queueModel.update {
            val q = it.queueItems
            val currentIndex = q.indexOf(item).takeIf { it >= 0 }
            if (currentIndex == null) {
                it
            } else {
                val swapToThisPosition = toPosition(q)
                val modifiedItems = q
                    .swapped(currentIndex, swapToThisPosition)
                it.copy(
                    queueItems = modifiedItems
                )
            }

        }
//        println("going to swipe $currentIndex , ${queue.size}")
    }


    private fun trim() {
        val count = activeItems.size - maxConcurrent
        repeat(count) {
            if (!removeAnActiveQueueItem()) {
                return
            }
        }
    }

    private val me by lazy { Queue(id) }
    private fun removeAnActiveQueueItem(): Boolean {
        val id = activeItems.lastOrNull() ?: return false
        trimmedItems.add(id)
        val result = activeItems.remove(id)
        scope.launch { downloadEvents.stopJob(id, StoppedBy(me)) }
        return result
    }

    private fun extend() {
        repeat(maxConcurrent - activeItems.size) {
            val queueItemStarted = downloadAQueueItemIfPossible()
            if (!queueItemStarted) {
                return
            }
        }
    }

    /**
     * @return is any item from queue started ?
     */
    private fun downloadAQueueItemIfPossible(): Boolean {
        return getDownloadableItemFromQueue()?.let {
            activeItems.add(it)
            downloadEvents.setJobRetryOverride(it, getQueueModel().maxRetryCount)
            scope.launch {
                downloadEvents.startJob(it, ResumedBy(me))
            }
            true
        } ?: false
    }

    private fun hasWaitingItemsInQueue(): Boolean {
        val activeSnapshot = synchronized(activeItems) { activeItems.toSet() }
        val canceledSnapshot = synchronized(canceledItems) { canceledItems.toSet() }
        return getQueueModel().queueItems.any {
            it !in activeSnapshot &&
                it !in canceledSnapshot &&
                downloadEvents.canActivateJob(it)
        }
    }

    private fun getDownloadableItemFromQueue(): Long? {
//        println(queue)
        val activeSnapshot = synchronized(activeItems) { activeItems.toSet() }
        val canceledSnapshot = synchronized(canceledItems) { canceledItems.toSet() }
        return getQueueModel().queueItems.firstOrNull {
            when {
                it in activeSnapshot -> {
                    false
                }

                it in canceledSnapshot -> {
                    false
                }

                !downloadEvents.canActivateJob(it) -> {
                    false
                }

                !downloadEvents.canStartJobByHostConcurrency(it, activeSnapshot) -> {
                    false
                }

                else -> true
            }
        }
    }


    private suspend fun persist() {
        val queue = getQueueModel()
        persistedData.setModel(queue)
    }

    //    suspend fun swapQueueItemToEnd(item: Long){
//        val currentIndex = queue.indexOf(item).takeIf { it > 0 } ?: return
//        queue.removeAt(currentIndex)
//        queue.add(item)
//        saveQueue()
//    }

    fun getOrder(item: Long): Int {
        return getQueueModel().queueItems.indexOf(item)
    }

    fun getQueueItemFromOrder(order: Int): Long {
        return getQueueModel().queueItems.toList()[order]
    }

    suspend fun addToQueue(item: Long) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems
                    .plus(item)
                    .distinct()
            )
        }
        shake(
            itemChangeHappened = true
        )
    }

    fun clearQueue() {
        _queueModel.update {
            it.copy(queueItems = emptyList())
        }
        activeItems.clear()
        canceledItems.clear()
        trimmedItems.clear()
    }

    fun removeFromQueue(ids: List<Long>) {
        _queueModel.update {
            it.copy(
                queueItems = it.queueItems.filter {
                    it !in ids
                }.distinct()
            )
        }
        for (id in ids) {
            activeItems.remove(id)
            canceledItems.remove(id)
            trimmedItems.remove(id)
        }
    }

    fun removeFromQueue(id: Long) {
        removeFromQueue(listOf(id))
    }

    fun dispose() {
        cancelAutoStartJob()
        cancelAutoStopJob()
        listenerJob?.cancel()
        scope.cancel()
        listenerJob = null
    }
}
