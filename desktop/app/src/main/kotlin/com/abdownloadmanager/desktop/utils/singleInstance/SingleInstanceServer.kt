package com.abdownloadmanager.desktop.utils.singleInstance

import com.abdownloadmanager.desktop.utils.singleInstance.service.IDefaultAppIPCService
import com.abdownloadmanager.desktop.utils.singleInstance.service.ISingleInstanceService
import io.ktor.client.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.rpc.annotations.Rpc
import kotlinx.rpc.krpc.client.KrpcClient
import kotlinx.rpc.withService
import okio.Path
import kotlin.concurrent.thread
import kotlin.io.path.exists
import kotlin.io.path.readText


class SingleInstanceServer(
    private val portPath: Path,
    private val portReadMaxRetries: Int = DEFAULT_PORT_READ_MAX_RETRIES,
    private val portReadRetryDelayMs: Long = DEFAULT_PORT_READ_RETRY_DELAY_MS,
) {
    private var serverInfo: ServerInfo? = null
    private var shutdownHookRegistered = false

    @Synchronized
    fun start() {
        val server = createServer()
        server.start()
        this.serverInfo = server
        portPath.toFile().writeText(server.getPort().toString())
        if (!shutdownHookRegistered) {
            shutdownHookRegistered = true
            Runtime
                .getRuntime()
                .addShutdownHook(thread(start = false) {
                    stop()
                })
        }
    }

    @Synchronized
    fun stop() {
        runCatching { portPath.toFile().delete() }
        runCatching { serverInfo?.stop() }
        serverInfo = null
    }


    private fun createServer(): ServerInfo {
        val server = embeddedServer(
            factory = CIO,
            port = 0,
            host = "127.0.0.1"
        ) {
            setupKtorKRpcServer()
        }

        return ServerInfo(
            getPort = {
                runBlocking {
                    server.engine.resolvedConnectors().first().port
                }
            },
            start = { server.start(wait = false) },
            stop = { server.stop() },
        )
    }

    fun singleInstanceService() = getIPCService<ISingleInstanceService>()
    fun appIPCService() = getIPCService<IDefaultAppIPCService>()

    private fun readPortWithRetry(): Int {
        val maxRetries = portReadMaxRetries.coerceAtLeast(0)
        val retryDelayMs = portReadRetryDelayMs.coerceAtLeast(0L)
        for (attempt in 0..maxRetries) {
            val port = portPath
                .toNioPath()
                .takeIf { it.exists() }
                ?.runCatching { readText() }
                ?.getOrNull()
                ?.trim()
                ?.toIntOrNull()
                ?.takeIf { it in 1..65535 }
            if (port != null) {
                return port
            }
            if (attempt < maxRetries && retryDelayMs > 0L) {
                try {
                    Thread.sleep(retryDelayMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        throw ServerNotExist()
    }

    private inline fun <@Rpc reified T : Any> getIPCService(): CloseableService<T> {
        val port = readPortWithRetry()
        val ktorClient = getKtorClient()
        val kRpcClient = ktorClient.getRpcClient(port)
        val service = kRpcClient.withService<T>()
        return service.withCloseable(kRpcClient, ktorClient)
    }

    companion object {
        // 覆盖主实例后台启动 IPC 并写入 app.port 的短暂启动窗口（默认首次 + 最多 3 次重试，每次 150ms）
        const val DEFAULT_PORT_READ_MAX_RETRIES: Int = 3
        const val DEFAULT_PORT_READ_RETRY_DELAY_MS: Long = 150L
    }
}

private data class ServerInfo(
    val getPort: () -> Int,
    val start: () -> Unit,
    val stop: () -> Unit,
)

class ServerNotExist : Exception("Server Not Exists")

class CloseableService<T> internal constructor(
    val service: T,
    private val closeService: (T) -> Unit
) : AutoCloseable {
    override fun close() {
        closeService(service)
    }

    inline fun <R> useService(action: (T) -> R): R {
        return use {
            action(service)
        }
    }
}

private fun <T> T.withCloseable(
    kRpcClient: KrpcClient,
    client: HttpClient,
): CloseableService<T> {
    return CloseableService(
        service = this,
        closeService = {
            runCatching { kRpcClient.close() }
            runCatching { client.close() }
        }
    )
}

interface IPCServiceProvider<T> {
    fun getService(): CloseableService<T>

    companion object {
        fun <T> from(provider: () -> CloseableService<T>): IPCServiceProvider<T> {
            return object : IPCServiceProvider<T> {
                override fun getService(): CloseableService<T> {
                    return provider()
                }
            }
        }
    }
}

class IPCServiceProviderAwakerSupport<T>(
    private val serviceProvider: IPCServiceProvider<T>,
) {
    // awake the app if it's not running
    suspend fun getService(): CloseableService<T> {
        withContext(Dispatchers.IO) {
            SingleInstanceManager.get().awakeMainInstance()
        }
        return serviceProvider.getService()
    }
}

fun <T> IPCServiceProvider<T>.withAwake(): IPCServiceProviderAwakerSupport<T> {
    return IPCServiceProviderAwakerSupport(this)
}
