package com.abdownloadmanager.desktop.cli.gui.run

import com.abdownloadmanager.desktop.AppArguments
import com.abdownloadmanager.desktop.MainApplication
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.FirstFrameSignal
import com.abdownloadmanager.desktop.utils.createAndSetGlobalExceptionHandler
import com.abdownloadmanager.desktop.utils.isInIDE
import com.abdownloadmanager.desktop.utils.migration.AbdmMigrationManager
import com.abdownloadmanager.desktop.utils.singleInstance.AnotherInstanceIsRunning
import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceInitialized
import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceManager
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Abort
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import dev.nucleusframework.aot.runtime.AotRuntime
import ir.amirab.util.logger.appLogger
import ir.amirab.util.writeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.GraphicsEnvironment
import kotlin.concurrent.thread
import kotlin.system.exitProcess

class RunGui : SuspendingCliktCommand(AppArguments.Commands.RUN) {
    val background by option(AppArguments.Args.BACKGROUND).flag()

    override suspend fun run() {
        AppArguments.update {
            it.copy(startSilent = background)
        }
        try {
            trainTheAOT()
            defaultApp(AppArguments.get())
        } catch (e: Throwable) {
            appLogger.e(throwable = e) { "Fail to start the ${AppInfo.displayName} app because:" }
            echo(
                message = ("Fail to start the ${AppInfo.displayName} app because:"),
                err = true
            )
            e.printStackTrace()
            AppInfo.definedPaths.crashLogFile.writeText(e.stackTraceToString())
            throw Abort()
        }
    }

    private fun defaultApp(
        appArguments: AppArguments,
    ) {
        val singleInstance = SingleInstanceManager.get()
        try {
            singleInstance.lockInstance()
        } catch (_: AnotherInstanceIsRunning) {
            echo("instance already running")
            runBlocking {
                singleInstance.singleInstanceService().useService {
                    it.showUserThatAppIsRunning()
                }
            }
            return
        }
        val startedMessage = "${AppInfo.displayName}-${AppInfo.version} started"
        appLogger.i { startedMessage }
        echo(startedMessage)
        if (AppInfo.isInIDE()) {
            appLogger.i { "App is in IDE" }
        }

        // 在 Koin DI / DataStore 加载前应用待迁移数据，杜绝运行期内存状态覆盖
        runCatching {
            AbdmMigrationManager.applyPendingMigrationIfPresent(AppInfo.dataDir)
        }.onSuccess { result ->
            if (result != null) {
                appLogger.i { "Applied pending ABDM migration from ${result.sourceDirPath}" }
            }
        }.onFailure { err ->
            appLogger.e(throwable = err) { "Failed to apply pending ABDM migration" }
        }

        val globalExceptionHandler = createAndSetGlobalExceptionHandler()
        MainApplication().use {
            it.start(
                appArguments = appArguments,
                globalAppExceptionHandler = globalExceptionHandler,
            )
        }
    }


    private fun trainTheAOT() {
        if (!AotRuntime.isTraining()) {
            return
        }
        // 使用 daemon 线程并为初始化等待增加 90s 兜底（防止主线程异常或单实例撞锁退出时阻塞，同时给足 AOT 录制+杀软扫描下的冷启动耗时）
        thread(name = "AOT-Training-Monitor", isDaemon = true) {
            runBlocking {
                val initialized = withTimeoutOrNull(90_000L) {
                    SingleInstanceInitialized.awaitDone()
                    true
                } == true
                // 有界面且非静默启动时，等待 HomeWindow 首帧渲染并短暂留白以训练后半段 Compose/Skiko/HomePage 类；
                // AOT 录制模式下类加载与解释执行较慢，给定充裕上限（25s），首帧就绪后会立即唤醒；无头 CI 或静默模式直接退出
                if (initialized && shouldAwaitFirstFrameForAot(
                        isHeadless = GraphicsEnvironment.isHeadless(),
                        startSilent = AppArguments.get().startSilent,
                    )
                ) {
                    val waitStart = System.currentTimeMillis()
                    val rendered = withTimeoutOrNull(25_000L) {
                        FirstFrameSignal.awaitDone()
                        true
                    } == true
                    val elapsed = System.currentTimeMillis() - waitStart
                    println("[AOT] FirstFrameSignal rendered=$rendered elapsed=${elapsed}ms")
                    delay(500L)
                }
            }
            exitProcess(0)
        }
    }
}

internal fun shouldAwaitFirstFrameForAot(
    isHeadless: Boolean,
    startSilent: Boolean,
): Boolean = !isHeadless && !startSilent
