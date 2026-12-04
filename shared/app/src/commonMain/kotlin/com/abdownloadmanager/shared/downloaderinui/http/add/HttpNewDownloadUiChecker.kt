package com.abdownloadmanager.shared.downloaderinui.http.add

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.add.NewDownloadUiChecker
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import kotlinx.coroutines.CoroutineScope

class HttpNewDownloadUiChecker :
    NewDownloadUiChecker<HttpDownloadCredentials, HttpResponseInfo, DownloadSize.Bytes, HttpLinkChecker> {
    constructor(
        initialCredentials: HttpDownloadCredentials = HttpDownloadCredentials.Companion.empty(),
        linkCheckerFactory: LinkCheckerFactory<HttpDownloadCredentials, HttpResponseInfo, DownloadSize.Bytes, HttpLinkChecker>,
        initialFolder: String,
        initialName: String = "",
        downloadSystem: DownloadSystem,
        scope: CoroutineScope,
    ) : super(
        initialCredentials = initialCredentials,
        linkCheckerFactory = linkCheckerFactory,
        initialFolder = initialFolder,
        initialName = initialName,
        downloadSystem = downloadSystem,
        scope = scope,
    )

    constructor(
        initialCredentials: HttpDownloadCredentials = HttpDownloadCredentials.Companion.empty(),
        linkCheckerFactory: LinkCheckerFactory<HttpDownloadCredentials, HttpResponseInfo, DownloadSize.Bytes, HttpLinkChecker>,
        initialFolder: String,
        initialName: String = "",
        findDownloadItemsBy: suspend ((IDownloadItem) -> Boolean) -> List<IDownloadItem>,
        errorReasonMapper: (Throwable) -> DownloadErrorReason? = { null },
        scope: CoroutineScope,
    ) : super(
        initialCredentials = initialCredentials,
        linkCheckerFactory = linkCheckerFactory,
        initialFolder = initialFolder,
        initialName = initialName,
        findDownloadItemsBy = findDownloadItemsBy,
        errorReasonMapper = errorReasonMapper,
        scope = scope,
    )
}
