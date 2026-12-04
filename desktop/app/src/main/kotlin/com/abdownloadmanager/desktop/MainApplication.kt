package com.abdownloadmanager.desktop

import com.abdownloadmanager.desktop.di.Di
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.desktop.ui.Ui
import com.abdownloadmanager.desktop.utils.FirstFrameSignal
import com.abdownloadmanager.desktop.utils.GlobalAppExceptionHandler
import com.abdownloadmanager.desktop.integration.SiteSyncBridge
import com.abdownloadmanager.desktop.nativemessaging.NativeMessaging
import com.abdownloadmanager.desktop.pages.scheduler.ItemScheduleManager
import com.abdownloadmanager.desktop.util.ClipboardMonitorService
import com.abdownloadmanager.desktop.utils.renderapi.CustomRenderApi
import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceInitialized
import com.abdownloadmanager.integration.Integration
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.appinfo.PreviousVersion
import com.abdownloadmanager.shared.util.keepawake.KeepAwakeManager
import ir.amirab.downloader.connection.proxy.SystemProxySelectorProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.component.inject

/**
 * Main gui application startup
 */

class MainApplication : AutoCloseable,
    KoinComponent {
    private val applicationScope: CoroutineScope by inject()
    private val downloadSystem: DownloadSystem by inject()
    private val appRepository: AppRepository by inject()
    private val integration: Integration by inject()
    private val previousVersion: PreviousVersion by inject()
    private val keepAwakeManager: KeepAwakeManager by inject()
    private val customRenderApi: CustomRenderApi by inject()
    private val itemScheduleManager: ItemScheduleManager by inject()
    private val siteSyncBridge: SiteSyncBridge by inject()
    private val clipboardMonitorService: ClipboardMonitorService by inject()

    private val browserNativeMessaging: NativeMessaging by inject()
    fun start(
        appArguments: AppArguments,
        globalAppExceptionHandler: GlobalAppExceptionHandler,
    ) {
        try {
            runBlocking {
                //make sure to not get any dependency until boot the DI Container
                Di.boot()
                // it's better to organize these list of boot functions in a separate class

                // boot configs from the storage so download manager can use them on boot!
                customRenderApi.boot()
                appRepository.boot()
                integration.boot()
                downloadSystem.boot()
                itemScheduleManager.boot()
                keepAwakeManager.boot()
                // 非关键后台外设/同步/剪贴板/NativeMessaging移至后台 IO 线程并行初始化，缩短首帧阻塞
                applicationScope.launch(Dispatchers.IO) {
                    runCatching { siteSyncBridge.boot() }
                    runCatching { clipboardMonitorService.boot() }
                    runCatching { previousVersion.boot() }
                    runCatching { browserNativeMessaging.boot() }
                }
                // 首帧渲染完成后在后台 IO 线程预热 OkHttpClient / SSL 证书库与系统代理探测，
                // 既避免首帧/EDT 竞争 cacerts SHA2 校验，又消除首次下载 176ms ProxySearch 冷检阻塞
                applicationScope.launch(Dispatchers.IO) {
                    withTimeoutOrNull(8_000L) {
                        FirstFrameSignal.awaitDone()
                    }
                    delay(150L)
                    runCatching { get<OkHttpClient>() }
                    runCatching { get<SystemProxySelectorProvider>().getSystemProxySelector() }
                }
                Ui.boot(appArguments)
                // at this point the single instance is fully functional
                // we can signal ipc that we are ready to accept requests
                SingleInstanceInitialized.boot()
                // start the gui
                Ui.start(globalAppExceptionHandler)
            }
        } catch (e: Exception) {
            globalAppExceptionHandler.onProcessIsUseless()
            throw e
        }
    }

    override fun close() {
    }
}
