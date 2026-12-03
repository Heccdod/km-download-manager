package com.abdownloadmanager.desktop.utils

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicReference

/**
 * 主窗口（HomeWindow）首帧渲染完成信号。
 * 用于 AOT 训练等待首帧 UI 类加载完成以及托盘图标延后挂载等启动优化协调。
 */
object FirstFrameSignal {
    private val signalRef = AtomicReference(CompletableDeferred<Unit>())

    fun markRendered() {
        signalRef.get().complete(Unit)
    }

    suspend fun awaitDone() {
        signalRef.get().await()
    }

    fun isDone(): Boolean {
        return signalRef.get().isCompleted
    }

    internal fun resetForTest() {
        signalRef.set(CompletableDeferred())
    }
}
