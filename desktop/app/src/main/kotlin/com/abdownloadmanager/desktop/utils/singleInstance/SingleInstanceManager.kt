package com.abdownloadmanager.desktop.utils.singleInstance

import com.abdownloadmanager.desktop.utils.AppInfo
import ir.amirab.util.logger.appLogger
import okio.Path
import kotlin.concurrent.thread

class SingleInstanceManager private constructor(baseFolder: Path) {
    private val locker by lazy {
        SingleAppInstanceLocker(baseFolder / "app.lock")
    }
    private val server by lazy {
        SingleInstanceServer(baseFolder / "app.port")
    }

    fun singleInstanceService() = server.singleInstanceService()
    fun appIPCService() = server.appIPCService()

    fun awokenAppIPCService() = IPCServiceProviderAwakerSupport(
        IPCServiceProvider.from { appIPCService() }
    )

    @Throws(AnotherInstanceIsRunning::class)
    fun lockInstance() {
        locker.tryLockInstance()

        // 已抢占文件锁保证单实例互斥，IPC HTTP/RPC 服务交由后台守护线程启动以避免阻塞首帧
        thread(isDaemon = true, name = "kmdm-ipc-server") {
            runCatching {
                server.start()
            }.onFailure { throwable ->
                runCatching {
                    appLogger.withTag("SingleInstanceManager").e(throwable) { "后台启动单实例 IPC 服务失败" }
                }
                throwable.printStackTrace(System.err)
            }
        }
    }

    suspend fun awakeMainInstance() {
        EnsureAppIsAwake.awakeTheApp()
    }

    fun release() {
        server.stop()
        locker.release()
    }

    companion object {
        private val instance by lazy {
            SingleInstanceManager(AppInfo.definedPaths.configDir)
        }

        fun get(): SingleInstanceManager = instance
    }
}
