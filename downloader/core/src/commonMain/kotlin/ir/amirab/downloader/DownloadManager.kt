package ir.amirab.downloader

import arrow.core.Some
import ir.amirab.downloader.db.IDownloadListDb
import ir.amirab.downloader.db.IDownloadPartListDb
import ir.amirab.downloader.downloaditem.*
import ir.amirab.downloader.downloaditem.contexts.DuplicateRemoval
import ir.amirab.downloader.downloaditem.contexts.RemovedBy
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.contexts.ResumingInfo
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.utils.DuplicateFilterByPath
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.FileNameUtil
import ir.amirab.downloader.utils.OnDuplicateStrategy.*
import ir.amirab.util.FileNameValidator
import ir.amirab.util.PathValidator
import ir.amirab.util.suspendGuardedEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DownloadManager(
    val dlListDb: IDownloadListDb,
    val partListDb: IDownloadPartListDb,
    val settings: DownloadSettings,
    val emptyFileCreator: EmptyFileCreator,
    private val downloaderRegistry: DownloaderRegistry,
    val downloadDataFolder: File,
    private val siteSettingsResolver: SiteSettingsResolver? = null,
) : DownloadManagerMinimalControl {

    val scope = CoroutineScope(SupervisorJob())

    private val bootGuard = suspendGuardedEntry()
    suspend fun awaitBoot() {
        bootGuard.awaitDone()
    }

    //make ready to resume download
    suspend fun boot() {
        bootGuard.action {
            createJobForPendingDownloads()
        }
    }

    private val contextContainer = ContextProvider()

    private suspend fun createJobForPendingDownloads() {
        dlListDb.getAll().filter {
            it.status != DownloadStatus.Completed
        }.forEach {
            createJob(it).boot()
        }
    }

    @Volatile
    var downloadJobs = listOf<DownloadJob>()
        private set

    private val dbAddSync = Mutex()

    suspend fun addDownload(
        props: NewDownloadItemProps
    ): Long {
        val newItem = props.downloadItem
        val onDuplicateStrategy = props.onDuplicateStrategy
        val context = props.context
        val extraConfig = props.extraConfig
        newItem.validateItem()
        require(PathValidator.isValidPath(newItem.folder)) { "folder of new download is not valid: ${newItem.folder}" }
        require(PathValidator.canWriteToThisPath(newItem.folder)) { "can't write to this new download's folder: ${newItem.folder}" }
        require(FileNameValidator.isValidFileName(newItem.name)) { "name of new download is not valid: ${newItem.name}" }
//        thisLogger().info("adding download")
        val job = dbAddSync.withLock {
            val allDownloads = dlListDb.getAll()
            val targetFile = File(newItem.folder, newItem.name)
            val duplicateFinder = DuplicateFilterByPath(targetFile)
            val foundItems = allDownloads.filter(duplicateFinder::isDuplicate)
            val diskFileExists = targetFile.exists() && targetFile.isFile
            var removedItems = emptyList<IDownloadItem>()
            if (foundItems.isNotEmpty() || diskFileExists) {
                when (onDuplicateStrategy) {
                    AddNumbered -> {
                        //we do nothing here instead we increment file name after all if necessary
                    }

                    OverrideDownload -> {
                        foundItems.forEach {
                            deleteDownload(it.id, { true }, RemovedBy(DuplicateRemoval))
                        }
                        removedItems = foundItems
                        // 当原任务已被删除但磁盘上仍保留同名文件时，必须同步删除磁盘旧文件才能真正覆盖
                        if (targetFile.exists() && targetFile.isFile) {
                            targetFile.delete()
                        }
                    }

                    Abort -> {
                        error("Aborting add download that already exists")
                    }
                }
            }

            val name = FileNameUtil.numberedIfExists(
                targetFile
            ).first { candidateNewFile ->
                val candidateDuplicateFinder = DuplicateFilterByPath(candidateNewFile)
                val withSameDestination = allDownloads
                    .filter { it !in removedItems }
                    .find(candidateDuplicateFinder::isDuplicate)
                withSameDestination == null
            }.name

            val id = dlListDb.getLastId() + 1
            val dateAdded = newItem.dateAdded
                .takeIf { it != 0L }
                ?: System.currentTimeMillis()

            val downloadItem = newItem.copy(
                id = Some(id),
                name = Some(name),
                dateAdded = Some(dateAdded),
                startTime = Some(null),
                completeTime = Some(null),
                status = Some(DownloadStatus.Added)
            )
            dlListDb.add(downloadItem)
            createJob(downloadItem)
                .apply { boot() }
                .apply {
                    extraConfig?.let {
                        extraConfigsReceived(it)
                    }
                }
        }
        contextContainer.setContext(job.id, context)
        onDownloadAdded(job.downloadItem)
//        thisLogger().info("this download added $downloadItem")
//        println("download created ${job.id}")
        return job.id
    }

    private val jobModificationLock = Any()
    private fun createJob(downloadItem: IDownloadItem): DownloadJob {
        val job = downloaderRegistry.createJob(
            downloadItem,
            this,
        )
        synchronized(jobModificationLock) {
            downloadJobs = downloadJobs + job
        }
        return job
    }

    suspend fun deleteDownload(
        id: Long,
        alsoRemoveFile: (IDownloadItem) -> Boolean,
        context: DownloadItemContext = EmptyContext,
    ) {
        kotlin.runCatching { pause(id) }
        val itemToDelete = dlListDb.getById(id) ?: return
        val job = getDownloadJob(id) ?: run {
            createJob(itemToDelete).apply { boot() }
        }
        // at this point: job will be created (and booted) if it was not created before
        contextContainer.updateContext(id) { it + context }
        job.downloadRemoved(
            removeOutputFile = if (itemToDelete.status == DownloadStatus.Completed) {
                alsoRemoveFile(itemToDelete)
            } else {
                // always remove file if download is not finished!
                true
            },
        )
        deleteJob(job.id)
        dlListDb.remove(itemToDelete)
        partListDb.removeParts(id)
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobRemoved(itemToDelete, contextContainer.getContext(id))
        )
        contextContainer.removeContext(id)
    }

    private fun deleteJob(
        id: Long,
    ) {
        synchronized(jobModificationLock) {
            val jobToDelete = downloadJobs.find {
                it.id == id
            }
            jobToDelete?.let {
                it.close()
                downloadJobs = downloadJobs.minusElement(it)
            }
        }
    }

    suspend fun pause(id: Long, context: DownloadItemContext = EmptyContext) {
        val job = getDownloadJob(id) ?: return
        contextContainer.updateContext(id) { it + context }
        job.pause()
    }

    suspend fun resume(id: Long, context: DownloadItemContext = EmptyContext) {
        val job = getDownloadJob(id) ?: run {
            dlListDb.getById(id)?.let {
                createJob(it)
            }
        }
        job?.let {
            applySiteRuleIfNeeded(it)
            contextContainer.updateContext(id) { it + context }
            it.resume()
        }
    }

    private suspend fun applySiteRuleIfNeeded(job: DownloadJob) {
        val resolver = siteSettingsResolver ?: return
        val rule = resolver.resolveForUrl(job.downloadItem.link) ?: return
        val current = job.downloadItem
        val needsChange = when (current) {
            is HttpDownloadItem -> needsSiteRulePatch(
                username = current.username,
                password = current.password,
                userAgent = current.userAgent,
                preferredConnectionCount = current.preferredConnectionCount,
                speedLimit = current.speedLimit,
                headers = current.headers,
                rule = rule,
            )

            is HLSDownloadItem -> needsSiteRulePatch(
                username = current.username,
                password = current.password,
                userAgent = current.userAgent,
                preferredConnectionCount = current.preferredConnectionCount,
                speedLimit = current.speedLimit,
                headers = current.headers,
                rule = rule,
            )

            else -> false
        }
        if (!needsChange) return
        job.changeConfig(
            updater = { item ->
                when (item) {
                    is HttpDownloadItem -> {
                        if (item.username.isNullOrBlank() && !rule.username.isNullOrBlank()) item.username = rule.username
                        if (item.password.isNullOrBlank() && !rule.password.isNullOrBlank()) item.password = rule.password
                        if (item.userAgent.isNullOrBlank() && !rule.userAgent.isNullOrBlank()) item.userAgent = rule.userAgent
                        if (item.preferredConnectionCount == null && rule.threadCount != null) {
                            item.preferredConnectionCount = rule.threadCount
                        }
                        if (item.speedLimit == 0L && rule.speedLimit != null && rule.speedLimit > 0L) {
                            item.speedLimit = rule.speedLimit
                        }
                        item.headers = mergeCustomHeaders(item.headers, rule.customHeaders)
                    }

                    is HLSDownloadItem -> {
                        if (item.username.isNullOrBlank() && !rule.username.isNullOrBlank()) item.username = rule.username
                        if (item.password.isNullOrBlank() && !rule.password.isNullOrBlank()) item.password = rule.password
                        if (item.userAgent.isNullOrBlank() && !rule.userAgent.isNullOrBlank()) item.userAgent = rule.userAgent
                        if (item.preferredConnectionCount == null && rule.threadCount != null) {
                            item.preferredConnectionCount = rule.threadCount
                        }
                        if (item.speedLimit == 0L && rule.speedLimit != null && rule.speedLimit > 0L) {
                            item.speedLimit = rule.speedLimit
                        }
                        item.headers = mergeCustomHeaders(item.headers, rule.customHeaders)
                    }
                }
            },
            extraConfig = null,
        )
    }

    private fun needsSiteRulePatch(
        username: String?,
        password: String?,
        userAgent: String?,
        preferredConnectionCount: Int?,
        speedLimit: Long,
        headers: Map<String, String>?,
        rule: ResolvedSiteRule,
    ): Boolean {
        if (username.isNullOrBlank() && !rule.username.isNullOrBlank()) return true
        if (password.isNullOrBlank() && !rule.password.isNullOrBlank()) return true
        if (userAgent.isNullOrBlank() && !rule.userAgent.isNullOrBlank()) return true
        if (preferredConnectionCount == null && rule.threadCount != null) return true
        if (speedLimit == 0L && rule.speedLimit != null && rule.speedLimit > 0L) return true
        val custom = rule.customHeaders
        if (!custom.isNullOrEmpty()) {
            val existingKeys = headers?.keys?.map { it.lowercase() }?.toSet().orEmpty()
            if (custom.keys.any { it.lowercase() !in existingKeys }) return true
        }
        return false
    }

    private fun mergeCustomHeaders(
        existing: Map<String, String>?,
        siteHeaders: Map<String, String>?,
    ): Map<String, String>? {
        if (siteHeaders.isNullOrEmpty()) return existing
        val merged = (existing ?: emptyMap()).toMutableMap()
        val existingLower = merged.keys.map { it.lowercase() }.toMutableSet()
        siteHeaders.forEach { (k, v) ->
            if (k.lowercase() !in existingLower) {
                merged[k] = v
                existingLower.add(k.lowercase())
            }
        }
        return merged.takeIf { it.isNotEmpty() }
    }

    suspend fun reset(id: Long, context: DownloadItemContext = EmptyContext) {
        val job = getDownloadJob(id) ?: run {
            dlListDb.getById(id)?.let {
                createJob(it)
            }
        }
        job?.let {
            contextContainer.updateContext(id) { it + context }
            it.reset()
        }
    }

    private fun getDownloadJob(id: Long): DownloadJob? {
//        thisLogger().info("finding job for $id")
        return downloadJobs.find {
            it.id == id
        }.also {
            if (it == null) {
//                thisLogger().info("there is no job for dl_$id")
            } else {
//                thisLogger().info("job found for dl_$id")
            }
        }
    }

    suspend fun getDownloadList(): List<IDownloadItem> {
        return dlListDb.getAll()
    }

    fun onDownloadResuming(downloadItem: IDownloadItem, resumeInfo: ResumingInfo) {
        contextContainer.updateContext(downloadItem.id) { it + resumeInfo }
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobStarting(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadResumed(downloadItem: IDownloadItem) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobStarted(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadAdded(downloadItem: IDownloadItem) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobAdded(
                downloadItem,
                contextContainer.getContext(downloadItem.id)
            )
        )
    }

    fun onDownloadCanceled(downloadItem: IDownloadItem, throwable: Throwable) {
        listOfJobsEvents.tryEmit(
            DownloadManagerEvents.OnJobCanceled(
                downloadItem,
                contextContainer.getContext(downloadItem.id),
                throwable,
            )
        )
    }

    fun onDownloadFinished(downloadItem: IDownloadItem) {
        scope.launch {
            listOfJobsEvents.tryEmit(
                DownloadManagerEvents.OnJobCompleted(
                    downloadItem,
                    contextContainer.getContext(downloadItem.id)
                )
            )
            deleteJob(downloadItem.id)
        }
    }

    fun onDownloadItemChange(downloadItem: IDownloadItem) {
        scope.launch {
            listOfJobsEvents.tryEmit(
                DownloadManagerEvents.OnJobChanged(
                    downloadItem,
                    contextContainer.getContext(downloadItem.id)
                )
            )
        }
    }

    override suspend fun startJob(id: Long, context: DownloadItemContext) {
        resume(id, context)
    }

    override suspend fun stopJob(id: Long, context: DownloadItemContext) {
        pause(id, context)
    }

    override fun canActivateJob(id: Long): Boolean {
        val job = downloadJobs.find { id == it.id }
        val status = job?.status?.value
//        println("job status $status")
        return status is DownloadJobStatus.CanBeResumed
    }

    override fun canStartJobByHostConcurrency(id: Long, pendingActiveIds: Set<Long>): Boolean {
        val resolver = siteSettingsResolver ?: return true
        val targetJob = downloadJobs.find { it.id == id } ?: return true
        val rule = resolver.resolveForUrl(targetJob.downloadItem.link) ?: return true
        val limit = rule.maxConcurrentDownloads ?: return true
        if (limit <= 0) return true
        val activeForSameRule = downloadJobs.count { other ->
            other.id != id &&
                (other.status.value is DownloadJobStatus.IsActive || other.id in pendingActiveIds) &&
                resolver.resolveForUrl(other.downloadItem.link)?.ruleKey == rule.ruleKey
        }
        return activeForSameRule < limit
    }

    override fun setJobRetryOverride(id: Long, retries: Int?) {
        getDownloadJob(id)?.setMaxAllowedRetriesOverride(retries)
    }

    suspend fun stopAll(
        context: DownloadItemContext = EmptyContext,
    ) {
        downloadJobs.filter {
            it.status.value == DownloadJobStatus.Downloading
        }.map {
            scope.async {
                pause(it.id, context)
            }
        }.awaitAll()
    }

    fun getActiveCount(): Int {
        return downloadJobs.filter {
            it.status.value is DownloadJobStatus.IsActive
        }.size
    }

    fun calculateOutputFile(downloadItem: IDownloadItem): File {
        return File(downloadItem.folder, downloadItem.name)
    }

    fun getJobStatusOf(id: Long): DownloadJobStatus? {
        return downloadJobs.find {
            it.id == id
        }?.status?.value
    }

    override val listOfJobsEvents: MutableSharedFlow<DownloadManagerEvents> =
        MutableSharedFlow(extraBufferCapacity = 512)

    //global speed limiter
    internal val speedLimiter = SpeedLimiter()
    fun limitGlobalSpeed(bytePerSecond: Long) {
        speedLimiter.bytesPerSecond(bytePerSecond)
    }

    fun reloadSetting() {
        for (downloadJob in downloadJobs) {
            downloadJob.reloadSettings()
        }
    }

    suspend fun updateDownloadItem(
        id: Long,
        downloadJobExtraConfig: DownloadJobExtraConfig?,
        updater: (IDownloadItem) -> Unit,
    ) {
        var wasCreated = false
        val job = getDownloadJob(id) ?: run {
            dlListDb.getById(id)?.let {
                wasCreated = true
                createJob(it)
            }
        } ?: return
        val updated = job.changeConfig(updater, downloadJobExtraConfig)
        if (wasCreated && updated.status == DownloadStatus.Completed) {
            deleteJob(job.id)
        }
        onDownloadItemChange(updated)
    }

}

private class ContextProvider {
    val contexts = ConcurrentHashMap<Long, DownloadItemContext>()
    fun getContext(id: Long): DownloadItemContext {
        return contexts.getOrDefault(id, EmptyContext)
    }

    fun setContext(id: Long, context: DownloadItemContext) {
        if (context == EmptyContext) {
            removeContext(id)
            return
        }
        contexts[id] = context
    }

    fun removeContext(id: Long) {
        contexts.remove(id)
    }

    fun updateContext(id: Long, block: (DownloadItemContext) -> DownloadItemContext) {
        contexts.compute(id) { _, existing ->
            val updated = (existing ?: EmptyContext).let(block)
            if (updated == EmptyContext) null else updated
        }
    }
}
