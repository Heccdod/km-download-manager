package com.abdownloadmanager.shared.storage.appsettings

actual object PlatformDefaultSettings : DefaultAppSettings() {
    override val useSparseFileAllocation: Boolean get() = true

    val mergeTopBarWithTitleBar: Boolean get() = true
    val useNativeMenuBar: Boolean get() = false
    val useSystemTray: Boolean get() = true
    val silentDownloadNotificationOnly: Boolean get() = false
    val showDownloadStartToast: Boolean get() = false
    val showDownloadFinishToast: Boolean get() = false
    val toolbarColoredIcons: Boolean get() = true
    val autoCheckForUpdates: Boolean get() = true
    val receivePreReleaseUpdates: Boolean get() = false
    val monitorClipboard: Boolean get() = false
    val clipboardAutoStart: Boolean get() = false
    val clipboardOnlyRegisteredTypes: Boolean get() = true
}