package com.abdownloadmanager.shared.downloaderinui.add

import arrow.core.identity
import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkChecker
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.util.flow.onEachLatest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

/**
 * 判断是否应当采用探针产出的建议文件名覆盖当前文件名：
 * - 当当前文件名为空，或不再需要保护初始建议名（例如初始名为空、用户更换了 URL）时，直接采用；
 * - 当需要保护浏览器扩展等透传的初始建议名时，探针尚未返回（`responseInfo == null`）或 HTTP 响应未携带
 *   `Content-Disposition` 文件名（仅靠 URL 尾段兜底）时禁止覆盖，避免冲掉扩展已解码的真实文件名。
 */
fun shouldApplySuggestedName(
    currentName: String,
    preserveInitialSuggestedName: Boolean,
    responseInfo: IResponseInfo?,
): Boolean {
    if (currentName.isBlank()) return true
    if (!preserveInitialSuggestedName) return true
    if (responseInfo == null) return false
    return when (responseInfo) {
        is HttpResponseInfo -> responseInfo.fileNameFromHeader != null
        else -> true
    }
}

abstract class NewDownloadUiChecker<
        TCredentials : IDownloadCredentials,
        TResponseInfoType : IResponseInfo,
        TDownloadSize : DownloadSize,
        TLinkChecker : LinkChecker<TCredentials, TResponseInfoType, TDownloadSize>,
        >(
    initialCredentials: TCredentials,
    linkCheckerFactory: LinkCheckerFactory<TCredentials, TResponseInfoType, TDownloadSize, TLinkChecker>,
    initialFolder: String,
    initialName: String = "",
    findDownloadItemsBy: suspend ((IDownloadItem) -> Boolean) -> List<IDownloadItem>,
    errorReasonMapper: (Throwable) -> DownloadErrorReason?,
    scope: CoroutineScope,
) {
    constructor(
        initialCredentials: TCredentials,
        linkCheckerFactory: LinkCheckerFactory<TCredentials, TResponseInfoType, TDownloadSize, TLinkChecker>,
        initialFolder: String,
        initialName: String = "",
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) : this(
        initialCredentials = initialCredentials,
        linkCheckerFactory = linkCheckerFactory,
        initialFolder = initialFolder,
        initialName = initialName,
        findDownloadItemsBy = downloadSystem::getDownloadItemsBy,
        errorReasonMapper = downloadSystem.errorMapperRegistry::getReason,
        scope = scope,
    )

    val credentials = MutableStateFlow(initialCredentials)
    val name = MutableStateFlow(initialName)
    val folder = MutableStateFlow(initialFolder)

    @Volatile
    private var preserveInitialSuggestedName: Boolean = initialName.isNotBlank()

    protected val linkChecker = linkCheckerFactory.createLinkChecker(credentials.value)
    protected val newDownloadChecker = NewDownloadChecker(
        linkChecker = linkChecker,
        initialName = name.value,
        initialFolder = folder.value,
        findDownloadItemsBy = findDownloadItemsBy,
        parentScope = scope,
    )
    val downloadSize: StateFlow<TDownloadSize?> = linkChecker.downloadSize

    val gettingResponseInfo = linkChecker.isLoading
    val responseResult = linkChecker.responseResult
    val responseInfo = linkChecker.responseInfo
    val lastErrorReason = responseResult.map { result ->
        result
            ?.fold(
                onSuccess = { it.unsuccessFullException },
                onFailure = ::identity
            )
            ?.let(errorReasonMapper)

    }.stateIn(scope, started = SharingStarted.Eagerly, null)

    val canAddToDownloadResult = newDownloadChecker.canAddResult
    val canAdd = newDownloadChecker.canAdd
    val isDuplicate = newDownloadChecker.isDuplicate

    private val refreshResponseInfoImmediately = MutableSharedFlow<Unit>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_LATEST
    )
    private val scheduleRefreshResponseInfo = MutableSharedFlow<Unit>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_LATEST
    )
    private val scheduleRecheckAddToDownloadIsPossible = MutableSharedFlow<Unit>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_LATEST
    )

    fun refresh() {
        refreshResponseInfoImmediately.tryEmit(Unit)
    }

    private fun scheduleRefresh(
        alsoRecheckLink: Boolean
    ) {
        if (alsoRecheckLink) {
            scheduleRefreshResponseInfo.tryEmit(Unit)
        }
        scheduleRecheckAddToDownloadIsPossible.tryEmit(Unit)
    }

    init {
        merge(
            scheduleRefreshResponseInfo.debounce(500.milliseconds),
            refreshResponseInfoImmediately
        ).onEachLatest {
            linkChecker.check()
        }.launchIn(scope)
        merge(
            scheduleRecheckAddToDownloadIsPossible,
//            ...
        ).onEachLatest {
            newDownloadChecker.check()
        }.launchIn(scope)



        linkChecker.suggestedName
            .onEach { suggested ->
                val candidate = suggested?.takeIf { it.isNotBlank() } ?: return@onEach
                val currentResponse = linkChecker.responseInfo.value
                if (shouldApplySuggestedName(
                        currentName = this.name.value,
                        preserveInitialSuggestedName = preserveInitialSuggestedName,
                        responseInfo = currentResponse,
                    )
                ) {
                    if (currentResponse != null) {
                        preserveInitialSuggestedName = false
                    }
                    this.name.update { candidate }
                }
            }.launchIn(scope)

        var isFirstCredentialsEmission = true
        var lastLink = initialCredentials.link
        credentials.onEach { credentials ->
            linkChecker.credentials.update { credentials }
            if (isFirstCredentialsEmission) {
                isFirstCredentialsEmission = false
                lastLink = credentials.link
                if (credentials.link.isNotBlank()) {
                    refreshResponseInfoImmediately.tryEmit(Unit)
                    scheduleRecheckAddToDownloadIsPossible.tryEmit(Unit)
                } else {
                    scheduleRefresh(alsoRecheckLink = false)
                }
            } else {
                if (credentials.link != lastLink) {
                    lastLink = credentials.link
                    preserveInitialSuggestedName = false
                }
                scheduleRefresh(alsoRecheckLink = true)
            }
        }.launchIn(scope)
        name.onEach { name ->
            if (newDownloadChecker.name.value != name) {
                newDownloadChecker.name.update { name }
                scheduleRefresh(alsoRecheckLink = false)
            }
        }.launchIn(scope)
        folder.onEach { folder ->
            if (newDownloadChecker.folder.value != folder) {
                newDownloadChecker.folder.update { folder }
                scheduleRefresh(alsoRecheckLink = false)
            }
        }.launchIn(scope)
    }
}
