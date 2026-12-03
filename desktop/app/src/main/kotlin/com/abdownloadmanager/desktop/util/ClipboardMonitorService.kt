package com.abdownloadmanager.desktop.util

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import com.abdownloadmanager.shared.util.ClipboardUtil
import com.abdownloadmanager.shared.util.extractors.linkextractor.DefaultDownloadCredentialsExtractor
import ir.amirab.downloader.utils.FileNameUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 后台剪贴板监视服务：
 * - 开启时自动记录当前剪贴板内容作为基线，不误弹已有旧文本；
 * - 700ms 轮询剪贴板变化（安全吞掉系统剪贴板占用异常）；
 * - 按配置校验扩展名白名单并触发添加下载（支持弹窗确认或静默立即下载）。
 */
class ClipboardMonitorService(
    private val scope: CoroutineScope,
    private val appSettings: AppSettingsStorage,
    private val extensionSyncStorage: ExtensionSyncStorage,
) : KoinComponent {
    private val appComponent: AppComponent by inject()

    private var pollingJob: Job? = null
    @Volatile
    private var lastSeenText: String? = null

    fun boot() {
        combine(
            appSettings.monitorClipboard,
            appSettings.clipboardAutoStart,
            appSettings.clipboardOnlyRegisteredTypes,
        ) { monitor, _, _ -> monitor }
            .distinctUntilChanged()
            .onEach { enabled ->
                if (enabled) {
                    startPolling()
                } else {
                    stopPolling()
                }
            }
            .launchIn(scope)
    }

    private fun startPolling() {
        if (pollingJob?.isActive == true) return
        // 开启瞬间快照当前剪贴板（统一 trim），避免立即弹出旧内容
        lastSeenText = ClipboardUtil.read()?.trim()
        pollingJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(700L)
                val current = ClipboardUtil.read()?.trim()
                if (current.isNullOrEmpty() || current == lastSeenText) {
                    continue
                }
                lastSeenText = current
                if (current.length > MAX_CLIPBOARD_TEXT_LENGTH) {
                    continue
                }
                handleClipboardText(current)
            }
        }
    }

    private fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
    }

    private fun handleClipboardText(text: String) {
        val extracted = DefaultDownloadCredentialsExtractor.extract(text)
            .filter { creds ->
                val url = creds.link.trim()
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }
            .distinctBy { it.link.trim() }
            .take(MAX_LINKS_PER_CLIPBOARD_EVENT)
        if (extracted.isEmpty()) return

        val onlyRegistered = appSettings.clipboardOnlyRegisteredTypes.value
        val registeredExts = extensionSyncStorage.profileFlow.value.registeredFileTypes
            .map { it.trim().lowercase().removePrefix(".") }
            .filter { it.isNotEmpty() }
            .toSet()

        val filtered = if (!onlyRegistered || registeredExts.isEmpty()) {
            extracted
        } else {
            extracted.filter { creds ->
                val pathName = creds.link.toHttpUrlOrNull()?.pathSegments?.lastOrNull().orEmpty()
                val ext = FileNameUtil.getExtensionOrNull(pathName)?.lowercase()
                ext != null && ext in registeredExts
            }
        }
        if (filtered.isEmpty()) return

        val importOptions = ImportOptions(
            silentImport = if (appSettings.clipboardAutoStart.value) {
                SilentImportOptions(silentDownload = true)
            } else {
                null
            }
        )
        appComponent.openAddDownloadDialog(
            links = filtered.map { AddDownloadCredentialsInUiProps(it) },
            importOptions = importOptions,
        )
    }

    companion object {
        private const val MAX_CLIPBOARD_TEXT_LENGTH = 256 * 1024
        private const val MAX_LINKS_PER_CLIPBOARD_EVENT = 50
    }
}
