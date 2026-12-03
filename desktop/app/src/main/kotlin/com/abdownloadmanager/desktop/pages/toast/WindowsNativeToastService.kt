package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.shared.pages.adddownload.single.DuplicateDownloadAction
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.StdCallLibrary.StdCallCallback
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Windows 原生 WinRT Toast 通知协议常量、XML 构建与纯函数工具。
 * 全程 100% 进程内调用，零外部子进程。
 */
internal object WindowsNativeToastProtocol {
    const val AUMID = "com.kmdownloadmanager.desktop"
    const val DISPLAY_NAME = "KM Download Manager"
    const val AUMID_REG_PATH = "Software\\Classes\\AppUserModelId\\$AUMID"
    const val ICON_RESOURCE_PATH = "/icons/toast-icon.png"
    const val ICON_CACHE_RELATIVE_PATH = "cache/toast-icon.png"

    const val STATUS_GROUP = "kmdm-status"
    const val DUPLICATE_GROUP = "kmdm-dup"
    const val STATUS_EXPIRATION_SECONDS = 25L

    private const val MAX_ATTRIBUTION_LENGTH = 84

    /** WinRT ToastDismissalReason 枚举值映射 */
    fun dismissalReasonFromCode(code: Int): String = when (code) {
        0 -> "UserCanceled"
        1 -> "ApplicationHidden"
        2 -> "TimedOut"
        else -> "Unknown($code)"
    }

    /**
     * 严格转义 XML 文本与属性值中的 5 个保留字符，并过滤 XML 1.0 非法控制字符，
     * 防止特殊文件名或链接导致 WinRT XmlDocument.LoadXml 失败。
     */
    fun escapeXml(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\t', '\n', '\r' -> sb.append(' ')
                else -> {
                    val code = ch.code
                    if (code >= 0x20 && code != 0xFFFE && code != 0xFFFF) {
                        sb.append(ch)
                    }
                }
            }
        }
        return sb.toString()
    }

    /**
     * 为通知底部归属行提取简洁的来源域名或截断后的链接。
     */
    fun formatAttribution(downloadUrl: String): String {
        val trimmed = downloadUrl.trim()
        if (trimmed.isEmpty()) return DISPLAY_NAME
        val host = runCatching { URI(trimmed).host }.getOrNull()?.takeIf { it.isNotBlank() }
        val display = host ?: trimmed
        return if (display.length > MAX_ATTRIBUTION_LENGTH) {
            display.take(MAX_ATTRIBUTION_LENGTH - 1) + "…"
        } else {
            display
        }
    }

    fun statusTag(downloadId: Long): String = "dl-$downloadId"

    fun duplicateTag(token: String): String = "dup-$token"

    fun buildStatusToastXml(
        downloadId: Long,
        title: String,
        fileLine: String,
        attribution: String,
        openButtonText: String,
    ): String {
        val launchArg = "open:$downloadId"
        return buildString(256) {
            append("<toast duration=\"short\" launch=\"")
            append(escapeXml(launchArg))
            append("\">")
            append("<audio silent=\"true\" />")
            append("<visual><binding template=\"ToastGeneric\">")
            append("<text>").append(escapeXml(title)).append("</text>")
            append("<text>").append(escapeXml(fileLine)).append("</text>")
            if (attribution.isNotBlank()) {
                append("<text placement=\"attribution\">").append(escapeXml(attribution)).append("</text>")
            }
            append("</binding></visual>")
            append("<actions>")
            append("<action content=\"").append(escapeXml(openButtonText))
            append("\" arguments=\"").append(escapeXml(launchArg))
            append("\" activationType=\"foreground\" />")
            append("</actions>")
            append("</toast>")
        }
    }

    fun buildDuplicateToastXml(
        token: String,
        title: String,
        fileLine: String,
        attribution: String,
        overwriteButtonText: String,
        skipButtonText: String,
        newFileButtonText: String,
    ): String {
        val launchArg = "dup:$token:prompt"
        val overwriteArg = "dup:$token:overwrite"
        val skipArg = "dup:$token:skip"
        val renameArg = "dup:$token:rename"
        return buildString(384) {
            append("<toast scenario=\"reminder\" launch=\"")
            append(escapeXml(launchArg))
            append("\">")
            append("<audio silent=\"true\" />")
            append("<visual><binding template=\"ToastGeneric\">")
            append("<text>").append(escapeXml(title)).append("</text>")
            append("<text>").append(escapeXml(fileLine)).append("</text>")
            if (attribution.isNotBlank()) {
                append("<text placement=\"attribution\">").append(escapeXml(attribution)).append("</text>")
            }
            append("</binding></visual>")
            append("<actions>")
            append("<action content=\"").append(escapeXml(overwriteButtonText))
            append("\" arguments=\"").append(escapeXml(overwriteArg))
            append("\" activationType=\"foreground\" />")
            append("<action content=\"").append(escapeXml(skipButtonText))
            append("\" arguments=\"").append(escapeXml(skipArg))
            append("\" activationType=\"foreground\" />")
            append("<action content=\"").append(escapeXml(newFileButtonText))
            append("\" arguments=\"").append(escapeXml(renameArg))
            append("\" activationType=\"foreground\" />")
            append("</actions>")
            append("</toast>")
        }
    }
}

internal sealed interface NativeToastEvent {
    data class Activated(val tag: String, val group: String, val arguments: String) : NativeToastEvent
    data class Dismissed(val tag: String, val group: String, val reason: String) : NativeToastEvent
    data class Failed(val tag: String, val group: String, val errorCode: Int) : NativeToastEvent
}

/**
 * 幂等回调注册表，负责将 WinRT 进程内事件精准映射到打开下载窗口或重名三按钮决策，
 * 避免按钮点击后紧随的 Dismissed(ApplicationHidden) 误触发 Skip，也避免 TimedOut 误跳过。
 */
internal class NativeToastCallbackRegistry(
    private val onOpenDownload: (Long) -> Unit = {},
) {
    private data class PendingDuplicateEntry(
        val onDecision: (DuplicateDownloadAction) -> Unit,
        val onFailedFallback: (() -> Unit)?,
    )

    private val pendingDuplicates = ConcurrentHashMap<String, PendingDuplicateEntry>()

    @Volatile
    private var openDownloadHandler: (Long) -> Unit = onOpenDownload

    fun setOpenDownloadHandler(handler: (Long) -> Unit) {
        openDownloadHandler = handler
    }

    fun registerDuplicate(
        token: String,
        onDecision: (DuplicateDownloadAction) -> Unit,
        onFailedFallback: (() -> Unit)? = null,
    ) {
        pendingDuplicates[token] = PendingDuplicateEntry(
            onDecision = onDecision,
            onFailedFallback = onFailedFallback,
        )
    }

    fun unregisterDuplicate(token: String) {
        pendingDuplicates.remove(token)
    }

    fun hasPendingDuplicate(token: String): Boolean = pendingDuplicates.containsKey(token)

    fun clearAll() {
        pendingDuplicates.clear()
    }

    fun handleEvent(event: NativeToastEvent) {
        when (event) {
            is NativeToastEvent.Activated -> handleActivated(event.arguments)
            is NativeToastEvent.Dismissed -> handleDismissed(event.tag, event.group, event.reason)
            is NativeToastEvent.Failed -> handleFailed(event.tag, event.group)
        }
    }

    private fun handleActivated(arguments: String) {
        val trimmed = arguments.trim()
        if (trimmed.isEmpty()) return
        if (trimmed.startsWith("open:")) {
            val id = trimmed.removePrefix("open:").toLongOrNull() ?: return
            openDownloadHandler(id)
            return
        }
        if (trimmed.startsWith("dup:")) {
            val parts = trimmed.split(":")
            if (parts.size < 3) return
            val token = parts[1]
            val action = when (parts[2].lowercase()) {
                "overwrite" -> DuplicateDownloadAction.Overwrite
                "skip" -> DuplicateDownloadAction.Skip
                "rename" -> DuplicateDownloadAction.AddNumbered
                // 点击通知卡片主体（dup:<token>:prompt）时保留等待，不消费 token
                "prompt" -> return
                else -> return
            }
            val entry = pendingDuplicates.remove(token) ?: return
            entry.onDecision(action)
        }
    }

    private fun handleDismissed(tag: String, group: String, reason: String) {
        if (group != WindowsNativeToastProtocol.DUPLICATE_GROUP) return
        if (!tag.startsWith("dup-")) return
        val token = tag.removePrefix("dup-")
        // 仅用户主动点击通知右上角关闭按钮（UserCanceled）视为「跳过」；
        // ApplicationHidden（紧随按钮激活或代码主动移除）与 TimedOut（系统退回操作中心）均不误触发跳过。
        if (!reason.equals("UserCanceled", ignoreCase = true)) return
        val entry = pendingDuplicates.remove(token) ?: return
        entry.onDecision(DuplicateDownloadAction.Skip)
    }

    private fun handleFailed(tag: String, group: String) {
        if (group != WindowsNativeToastProtocol.DUPLICATE_GROUP) return
        if (!tag.startsWith("dup-")) return
        val token = tag.removePrefix("dup-")
        val entry = pendingDuplicates.remove(token) ?: return
        entry.onFailedFallback?.invoke()
    }
}

/**
 * Windows `combase.dll` 原生 WinRT 运行时 C API JNA 绑定（零子进程）。
 */
internal interface CombaseLib : StdCallLibrary {
    fun RoInitialize(initType: Int): Int
    fun RoUninitialize()
    fun WindowsCreateString(sourceString: WString, length: Int, string: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer?): Int
    fun WindowsGetStringRawBuffer(string: Pointer?, length: IntByReference?): Pointer?
    fun RoActivateInstance(activatableClassId: Pointer, instance: PointerByReference): Int
    fun RoGetActivationFactory(activatableClassId: Pointer, iid: Guid.REFIID, factory: PointerByReference): Int

    companion object {
        const val RO_INIT_MULTITHREADED = 1
        const val S_OK = 0
        const val S_FALSE = 1
        const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
        const val E_NOINTERFACE = 0x80004002.toInt()

        val instance: CombaseLib? by lazy {
            runCatching { Native.load("combase", CombaseLib::class.java) }.getOrNull()
        }
    }
}

/**
 * 标准冻结 WinRT COM 接口 IID 与 vtable 调用封装。
 */
internal object WinRtToastCom {
    val IID_IUNKNOWN = Guid.IID("00000000-0000-0000-C000-000000000046")
    val IID_IAGILE_OBJECT = Guid.IID("94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90")

    val IID_IXML_DOCUMENT_IO = Guid.IID("6CD0E74E-EE65-4489-9EBF-CA43E87BA637")
    val IID_IXML_DOCUMENT = Guid.IID("F7F3A506-1E87-42D6-BCFB-B8C809FA5494")

    val IID_ITOAST_NOTIFICATION_FACTORY = Guid.IID("04124B20-82C6-4229-B109-FD9ED4662B53")
    val IID_ITOAST_NOTIFICATION = Guid.IID("997E2675-059E-4E60-8B06-1760917C8B80")
    val IID_ITOAST_NOTIFICATION2 = Guid.IID("9DFB9FD1-143A-490E-90BF-B9FBA7132DE7")

    val IID_ITOAST_NOTIFICATION_MANAGER_STATICS = Guid.IID("50AC103F-D235-4598-BBEF-98FE4D1A3AD4")
    val IID_ITOAST_NOTIFIER = Guid.IID("75927B93-03F3-41EC-91D3-6E5BAC1B38E7")

    val IID_ITOAST_ACTIVATED_EVENT_ARGS = Guid.IID("E3BF92F3-C197-436F-8265-0625824F8DAC")
    val IID_ITOAST_DISMISSED_EVENT_ARGS = Guid.IID("3F89D935-D9CB-4538-A0F0-FFE7659938F8")
    val IID_ITOAST_FAILED_EVENT_ARGS = Guid.IID("35176862-CFD4-44F8-AD64-F500FD896C3B")

    val IID_HANDLER_ACTIVATED = Guid.IID("ab54de2d-97d9-5528-b6ad-105afe156530")
    val IID_HANDLER_DISMISSED = Guid.IID("61c2402f-0ed0-5a18-ab69-59f4aa99a368")
    val IID_HANDLER_FAILED = Guid.IID("95e3e803-c969-5e3a-9753-ea2ad22a9a33")

    const val CLASS_XML_DOCUMENT = "Windows.Data.Xml.Dom.XmlDocument"
    const val CLASS_TOAST_NOTIFICATION = "Windows.UI.Notifications.ToastNotification"
    const val CLASS_TOAST_NOTIFICATION_MANAGER = "Windows.UI.Notifications.ToastNotificationManager"

    /**
     * 将 Windows GUID 转换为 COM 原生 16 字节内存布局（Data1/Data2/Data3 小端序 + Data4 原序）。
     * 注意：JNA 的 Guid.GUID.toByteArray() 按大端序展开，不能直接与原生 riid 指针内存比对。
     */
    fun guidToNativeBytes(guid: Guid.GUID): ByteArray {
        val out = ByteArray(16)
        val d1 = guid.Data1
        out[0] = (d1 and 0xFF).toByte()
        out[1] = ((d1 ushr 8) and 0xFF).toByte()
        out[2] = ((d1 ushr 16) and 0xFF).toByte()
        out[3] = ((d1 ushr 24) and 0xFF).toByte()
        val d2 = guid.Data2.toInt()
        out[4] = (d2 and 0xFF).toByte()
        out[5] = ((d2 ushr 8) and 0xFF).toByte()
        val d3 = guid.Data3.toInt()
        out[6] = (d3 and 0xFF).toByte()
        out[7] = ((d3 ushr 8) and 0xFF).toByte()
        System.arraycopy(guid.Data4, 0, out, 8, 8)
        return out
    }

    val IID_IUNKNOWN_BYTES: ByteArray = guidToNativeBytes(IID_IUNKNOWN)
    val IID_IAGILE_OBJECT_BYTES: ByteArray = guidToNativeBytes(IID_IAGILE_OBJECT)

    fun isSucceeded(hr: Int): Boolean = hr >= 0

    fun vtableFunction(comPtr: Pointer, slotIndex: Int): Function {
        val vtable = comPtr.getPointer(0)
        val fnPtr = vtable.getPointer(slotIndex.toLong() * Native.POINTER_SIZE)
        return Function.getFunction(fnPtr, Function.ALT_CONVENTION)
    }

    fun invokeHr(comPtr: Pointer, slotIndex: Int, vararg args: Any?): Int {
        val allArgs = Array<Any?>(args.size + 1) { index ->
            if (index == 0) comPtr else args[index - 1]
        }
        return vtableFunction(comPtr, slotIndex).invokeInt(allArgs)
    }

    fun queryInterface(comPtr: Pointer, iid: Guid.IID): Pair<Int, Pointer?> {
        val out = PointerByReference()
        val hr = invokeHr(comPtr, 0, Guid.REFIID(iid), out)
        return hr to (if (isSucceeded(hr)) out.value else null)
    }

    fun releaseCom(comPtr: Pointer?) {
        if (comPtr == null) return
        runCatching { invokeHr(comPtr, 2) }
    }

    fun withHString(combase: CombaseLib, text: String, block: (Pointer) -> Int): Int {
        val hStrRef = PointerByReference()
        val createHr = combase.WindowsCreateString(WString(text), text.length, hStrRef)
        if (!isSucceeded(createHr)) return createHr
        val hStr = hStrRef.value ?: return -1
        return try {
            block(hStr)
        } finally {
            runCatching { combase.WindowsDeleteString(hStr) }
        }
    }

    fun readAndDeleteHString(combase: CombaseLib, hString: Pointer?): String {
        if (hString == null) return ""
        return try {
            val lenRef = IntByReference()
            val rawPtr = combase.WindowsGetStringRawBuffer(hString, lenRef)
            if (rawPtr == null || lenRef.value <= 0) {
                ""
            } else {
                rawPtr.getWideString(0)
            }
        } finally {
            runCatching { combase.WindowsDeleteString(hString) }
        }
    }

    fun extractActivatedArguments(combase: CombaseLib, rawEventArgs: Pointer?): String {
        if (rawEventArgs == null) return ""
        val (qiHr, activatedArgsPtr) = queryInterface(rawEventArgs, IID_ITOAST_ACTIVATED_EVENT_ARGS)
        if (!isSucceeded(qiHr) || activatedArgsPtr == null) return ""
        return try {
            val hStrOut = PointerByReference()
            val hr = invokeHr(activatedArgsPtr, 6, hStrOut)
            if (isSucceeded(hr)) readAndDeleteHString(combase, hStrOut.value) else ""
        } finally {
            releaseCom(activatedArgsPtr)
        }
    }

    fun extractDismissalReason(rawEventArgs: Pointer?): String {
        if (rawEventArgs == null) return ""
        val reasonRef = IntByReference(-1)
        val hr = invokeHr(rawEventArgs, 6, reasonRef)
        return if (isSucceeded(hr)) {
            WindowsNativeToastProtocol.dismissalReasonFromCode(reasonRef.value)
        } else {
            ""
        }
    }

    fun extractFailedErrorCode(rawEventArgs: Pointer?): Int {
        if (rawEventArgs == null) return -1
        val errRef = IntByReference(-1)
        val hr = invokeHr(rawEventArgs, 6, errRef)
        return if (isSucceeded(hr)) errRef.value else hr
    }
}

/**
 * 进程内原生 COM `ITypedEventHandler<ToastNotification*, TArgs*>` 实现（4 项 vtable）。
 * 强引用全部 JNA Callback 与原生 Memory 直到 COM 引用计数归零，杜绝 GC 回收导致的崩溃。
 */
internal class WinRtTypedEventHandler private constructor(
    expectedIid: Guid.IID,
    private val onInvoke: (sender: Pointer?, args: Pointer?) -> Unit,
    private val activeHolder: ConcurrentHashMap<WinRtTypedEventHandler, Boolean>,
) {
    private val expectedIidBytes: ByteArray = WinRtToastCom.guidToNativeBytes(expectedIid)
    private val refCount = AtomicInteger(1)
    private val localReleased = AtomicBoolean(false)

    private fun interface QueryInterfaceCallback : StdCallCallback {
        fun callback(thisPtr: Pointer?, riid: Pointer?, ppvObject: Pointer?): Int
    }

    private fun interface AddRefCallback : StdCallCallback {
        fun callback(thisPtr: Pointer?): Int
    }

    private fun interface ReleaseCallback : StdCallCallback {
        fun callback(thisPtr: Pointer?): Int
    }

    private fun interface InvokeCallback : StdCallCallback {
        fun callback(thisPtr: Pointer?, sender: Pointer?, args: Pointer?): Int
    }

    private val qiCb = QueryInterfaceCallback { _, riid, ppvObject ->
        runCatching {
            if (ppvObject == null) return@runCatching CombaseLib.E_NOINTERFACE
            if (riid == null) {
                ppvObject.setPointer(0L, null)
                return@runCatching CombaseLib.E_NOINTERFACE
            }
            val bytes = riid.getByteArray(0, 16)
            val matched = bytes.contentEquals(expectedIidBytes) ||
                bytes.contentEquals(WinRtToastCom.IID_IUNKNOWN_BYTES) ||
                bytes.contentEquals(WinRtToastCom.IID_IAGILE_OBJECT_BYTES)
            if (matched) {
                refCount.incrementAndGet()
                ppvObject.setPointer(0L, instanceMem)
                CombaseLib.S_OK
            } else {
                ppvObject.setPointer(0L, null)
                CombaseLib.E_NOINTERFACE
            }
        }.getOrElse {
            runCatching { ppvObject?.setPointer(0L, null) }
            CombaseLib.E_NOINTERFACE
        }
    }

    private val addRefCb = AddRefCallback { _ ->
        runCatching { refCount.incrementAndGet() }.getOrDefault(1)
    }

    private val releaseCb = ReleaseCallback { _ ->
        runCatching {
            val remaining = refCount.decrementAndGet()
            if (remaining <= 0) {
                activeHolder.remove(this)
            }
            remaining.coerceAtLeast(0)
        }.getOrDefault(0)
    }

    private val invokeCb = InvokeCallback { _, sender, args ->
        runCatching { onInvoke(sender, args) }
        CombaseLib.S_OK
    }

    private val vtableMem: Memory = Memory(4L * Native.POINTER_SIZE).apply {
        setPointer(0L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(qiCb))
        setPointer(1L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(addRefCb))
        setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(releaseCb))
        setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invokeCb))
    }

    private val instanceMem: Memory = Memory(Native.POINTER_SIZE.toLong()).apply {
        setPointer(0L, vtableMem)
    }

    val comPointer: Pointer
        get() = instanceMem

    fun releaseLocalRef() {
        if (!localReleased.compareAndSet(false, true)) return
        val remaining = refCount.decrementAndGet()
        if (remaining <= 0) {
            activeHolder.remove(this)
        }
    }

    companion object {
        fun create(
            expectedIid: Guid.IID,
            activeHolder: ConcurrentHashMap<WinRtTypedEventHandler, Boolean>,
            onInvoke: (sender: Pointer?, args: Pointer?) -> Unit,
        ): WinRtTypedEventHandler {
            val handler = WinRtTypedEventHandler(expectedIid, onInvoke, activeHolder)
            activeHolder[handler] = true
            return handler
        }
    }
}

/**
 * 进程内 WinRT COM 链路冒烟自检结果（供单元测试断言每步 HRESULT == S_OK，不触发实际弹窗）。
 */
internal data class WinRtSmokeTestResult(
    val roInitHr: Int,
    val xmlActivateHr: Int,
    val loadXmlHr: Int,
    val createToastHr: Int,
    val putTagHr: Int,
    val putGroupHr: Int,
    val addActivatedHr: Int,
    val addDismissedHr: Int,
    val addFailedHr: Int,
    val createNotifierHr: Int,
) {
    val allSucceeded: Boolean
        get() = WinRtToastCom.isSucceeded(roInitHr) &&
            xmlActivateHr == CombaseLib.S_OK &&
            loadXmlHr == CombaseLib.S_OK &&
            createToastHr == CombaseLib.S_OK &&
            putTagHr == CombaseLib.S_OK &&
            putGroupHr == CombaseLib.S_OK &&
            addActivatedHr == CombaseLib.S_OK &&
            addDismissedHr == CombaseLib.S_OK &&
            addFailedHr == CombaseLib.S_OK &&
            createNotifierHr == CombaseLib.S_OK
}

/**
 * Windows 10/11 原生 WinRT Toast 通知服务（100% 进程内纯 JNA WinRT COM）：
 * - 零外部子进程（绝不启动 powershell.exe / cmd.exe），彻底避免 360/火绒/Defender 误报，延迟 < 2ms；
 * - 启动/首次调用时以零管理员权限向 HKCU 注册 AUMID 与应用 PNG 图标；
 * - 在专用守护单线程（kmdm-winrt-toast）上执行 RoInitialize(RO_INIT_MULTITHREADED) 与全部 WinRT COM 调用；
 * - 异常或非 Windows 平台返回失败标记，供调用方无缝回退到自绘 Compose 提示窗；
 * - 应用退出或 dispose() 时清理 COM 句柄与事件订阅，释放线程资源。
 */
class WindowsNativeToastService(
    private val dataDir: File,
    private val installationFolder: String? = null,
    private val registerAumid: Boolean = true,
    private val isWindowsPlatform: () -> Boolean = { Platform.isWindows() },
) {
    private data class ActiveToastEntry(
        val seq: Long,
        val key: String,
        val tag: String,
        val group: String,
        val toastPtr: Pointer,
        val activatedHandler: WinRtTypedEventHandler,
        val activatedToken: Long,
        val dismissedHandler: WinRtTypedEventHandler,
        val dismissedToken: Long,
        val failedHandler: WinRtTypedEventHandler,
        val failedToken: Long,
        var expireTask: ScheduledFuture<*>? = null,
    )

    private val callbackRegistry = NativeToastCallbackRegistry()
    private val activeHandlers = ConcurrentHashMap<WinRtTypedEventHandler, Boolean>()
    private val activeToasts = LinkedHashMap<Long, ActiveToastEntry>()
    private val keyToSeq = HashMap<String, Long>()
    private val seqGenerator = AtomicLong(0L)
    private val aumidRegistered = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)

    private val executorLock = Any()

    @Volatile
    private var winRtExecutor: ScheduledExecutorService? = null

    private var comInitialized = false
    private var shouldUninitializeCom = false
    private var cachedNotifierPtr: Pointer? = null
    private var cachedToastFactoryPtr: Pointer? = null

    private val shutdownHook = Thread(
        { dispose() },
        "kmdm-winrt-toast-shutdown",
    )
    private val shutdownHookRegistered = AtomicBoolean(false)

    fun setOpenDownloadHandler(handler: (Long) -> Unit) {
        callbackRegistry.setOpenDownloadHandler(handler)
    }

    /**
     * 后台异步预热：注册 HKCU AUMID 并提前初始化进程内 WinRT COM 工厂与 IToastNotifier。
     */
    fun warmUp(): Boolean {
        if (disposed.get() || !isWindowsPlatform()) return false
        return runOnWinRtThread(defaultValue = false) {
            ensureWinRtReadyOnThread()
        }
    }

    /**
     * 发送下载开始 / 下载完成原生通知（进程内 <2ms 弹出）。
     * 返回 true 表示已交由 Windows 原生通知展示；返回 false 表示不可用，调用方应回退自绘窗口。
     */
    fun showStatusToast(
        downloadId: Long,
        title: String,
        fileLabel: String,
        fileName: String,
        downloadUrl: String,
        openButtonText: String,
    ): Boolean {
        if (disposed.get() || !isWindowsPlatform()) return false
        val tag = WindowsNativeToastProtocol.statusTag(downloadId)
        val launchArg = "open:$downloadId"
        val xml = WindowsNativeToastProtocol.buildStatusToastXml(
            downloadId = downloadId,
            title = title,
            fileLine = "$fileLabel: $fileName",
            attribution = WindowsNativeToastProtocol.formatAttribution(downloadUrl),
            openButtonText = openButtonText,
        )
        return runOnWinRtThread(defaultValue = false) {
            showToastOnThread(
                tag = tag,
                group = WindowsNativeToastProtocol.STATUS_GROUP,
                launchArg = launchArg,
                xml = xml,
                expireAfterSeconds = WindowsNativeToastProtocol.STATUS_EXPIRATION_SECONDS,
            )
        }
    }

    /**
     * 发送「文件已存在下载任务」原生常驻通知（scenario="reminder"，带替换/跳过/新文件三按钮）。
     * 返回通知 token 表示发送成功；返回 null 表示不可用，调用方应回退到自绘常驻选择卡片。
     */
    fun showDuplicateToast(
        fileName: String,
        downloadUrl: String,
        title: String,
        fileLabel: String,
        overwriteButtonText: String,
        skipButtonText: String,
        newFileButtonText: String,
        existingToken: String? = null,
        onDecision: (DuplicateDownloadAction) -> Unit,
        onFailedFallback: (() -> Unit)? = null,
    ): String? {
        if (disposed.get() || !isWindowsPlatform()) return null
        val token = existingToken ?: UUID.randomUUID().toString().replace("-", "").take(16)
        callbackRegistry.registerDuplicate(
            token = token,
            onDecision = onDecision,
            onFailedFallback = onFailedFallback,
        )
        val xml = WindowsNativeToastProtocol.buildDuplicateToastXml(
            token = token,
            title = title,
            fileLine = "$fileLabel: $fileName",
            attribution = WindowsNativeToastProtocol.formatAttribution(downloadUrl),
            overwriteButtonText = overwriteButtonText,
            skipButtonText = skipButtonText,
            newFileButtonText = newFileButtonText,
        )
        val shown = runOnWinRtThread(defaultValue = false) {
            showToastOnThread(
                tag = WindowsNativeToastProtocol.duplicateTag(token),
                group = WindowsNativeToastProtocol.DUPLICATE_GROUP,
                launchArg = "dup:$token:prompt",
                xml = xml,
                expireAfterSeconds = null,
            )
        }
        if (!shown) {
            callbackRegistry.unregisterDuplicate(token)
            return null
        }
        return token
    }

    /**
     * 主动撤下并清理一条未决的重复下载常驻通知（例如组件被外部关闭或应用退出）。
     */
    fun removeDuplicateToast(token: String) {
        callbackRegistry.unregisterDuplicate(token)
        if (disposed.get() || !isWindowsPlatform()) return
        val key = "${WindowsNativeToastProtocol.DUPLICATE_GROUP}|${WindowsNativeToastProtocol.duplicateTag(token)}"
        postToWinRtThread {
            val seq = keyToSeq[key] ?: return@postToWinRtThread
            cleanupToastOnThread(seq, hideFromSystem = true)
        }
    }

    /**
     * 仅供单测验证完整进程内 WinRT COM 链路（RoInitialize -> XmlDocument.LoadXml -> CreateToastNotification
     * -> put_Tag / put_Group -> add_Activated / add_Dismissed / add_Failed -> CreateToastNotifierWithId），
     * 全程不调用 Show()，绝不打扰桌面，且零外部子进程。
     */
    internal fun runInProcessComSmokeCheck(
        xml: String,
        tag: String,
        group: String,
    ): WinRtSmokeTestResult? {
        if (disposed.get() || !isWindowsPlatform()) return null
        return runOnWinRtThread(defaultValue = null) {
            val combase = CombaseLib.instance ?: return@runOnWinRtThread null
            val roInitHr = ensureComInitializedOnThread(combase)
            if (!WinRtToastCom.isSucceeded(roInitHr) && roInitHr != CombaseLib.RPC_E_CHANGED_MODE) {
                return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, -1, -1, -1, -1, -1, -1, -1, -1, -1)
            }

            var xmlInspectable: Pointer? = null
            var xmlDocIo: Pointer? = null
            var xmlDoc: Pointer? = null
            var factoryPtr: Pointer? = null
            var toastPtr: Pointer? = null
            var toast2Ptr: Pointer? = null
            var managerStatics: Pointer? = null
            var notifierPtr: Pointer? = null
            var actHandler: WinRtTypedEventHandler? = null
            var disHandler: WinRtTypedEventHandler? = null
            var failHandler: WinRtTypedEventHandler? = null
            var actToken = 0L
            var disToken = 0L
            var failToken = 0L

            try {
                val xmlRef = PointerByReference()
                val xmlActivateHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_XML_DOCUMENT) { hCls ->
                    combase.RoActivateInstance(hCls, xmlRef)
                }
                xmlInspectable = xmlRef.value
                if (!WinRtToastCom.isSucceeded(xmlActivateHr) || xmlInspectable == null) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, -1, -1, -1, -1, -1, -1, -1, -1)
                }

                val (qiIoHr, ioPtr) = WinRtToastCom.queryInterface(xmlInspectable, WinRtToastCom.IID_IXML_DOCUMENT_IO)
                xmlDocIo = ioPtr
                if (!WinRtToastCom.isSucceeded(qiIoHr) || xmlDocIo == null) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, qiIoHr, -1, -1, -1, -1, -1, -1, -1)
                }

                val loadXmlHr = WinRtToastCom.withHString(combase, xml) { hXml ->
                    WinRtToastCom.invokeHr(xmlDocIo, 6, hXml)
                }
                if (!WinRtToastCom.isSucceeded(loadXmlHr)) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, loadXmlHr, -1, -1, -1, -1, -1, -1, -1)
                }

                val (qiDocHr, docPtr) = WinRtToastCom.queryInterface(xmlInspectable, WinRtToastCom.IID_IXML_DOCUMENT)
                xmlDoc = docPtr
                if (!WinRtToastCom.isSucceeded(qiDocHr) || xmlDoc == null) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, loadXmlHr, qiDocHr, -1, -1, -1, -1, -1, -1)
                }

                val factoryRef = PointerByReference()
                val factoryHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_TOAST_NOTIFICATION) { hCls ->
                    combase.RoGetActivationFactory(hCls, Guid.REFIID(WinRtToastCom.IID_ITOAST_NOTIFICATION_FACTORY), factoryRef)
                }
                factoryPtr = factoryRef.value
                if (!WinRtToastCom.isSucceeded(factoryHr) || factoryPtr == null) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, loadXmlHr, factoryHr, -1, -1, -1, -1, -1, -1)
                }

                val toastRef = PointerByReference()
                val createToastHr = WinRtToastCom.invokeHr(factoryPtr, 6, xmlDoc, toastRef)
                toastPtr = toastRef.value
                if (!WinRtToastCom.isSucceeded(createToastHr) || toastPtr == null) {
                    return@runOnWinRtThread WinRtSmokeTestResult(roInitHr, xmlActivateHr, loadXmlHr, createToastHr, -1, -1, -1, -1, -1, -1)
                }

                val (qiT2Hr, t2Ptr) = WinRtToastCom.queryInterface(toastPtr, WinRtToastCom.IID_ITOAST_NOTIFICATION2)
                toast2Ptr = t2Ptr
                val putTagHr = if (WinRtToastCom.isSucceeded(qiT2Hr) && toast2Ptr != null) {
                    WinRtToastCom.withHString(combase, tag) { hTag -> WinRtToastCom.invokeHr(toast2Ptr, 6, hTag) }
                } else {
                    qiT2Hr
                }
                val putGroupHr = if (WinRtToastCom.isSucceeded(qiT2Hr) && toast2Ptr != null) {
                    WinRtToastCom.withHString(combase, group) { hGrp -> WinRtToastCom.invokeHr(toast2Ptr, 8, hGrp) }
                } else {
                    qiT2Hr
                }

                actHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_ACTIVATED, activeHandlers) { _, _ -> }
                disHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_DISMISSED, activeHandlers) { _, _ -> }
                failHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_FAILED, activeHandlers) { _, _ -> }

                val actTokRef = LongByReference()
                val addActivatedHr = WinRtToastCom.invokeHr(toastPtr, 11, actHandler.comPointer, actTokRef)
                if (WinRtToastCom.isSucceeded(addActivatedHr)) actToken = actTokRef.value

                val disTokRef = LongByReference()
                val addDismissedHr = WinRtToastCom.invokeHr(toastPtr, 9, disHandler.comPointer, disTokRef)
                if (WinRtToastCom.isSucceeded(addDismissedHr)) disToken = disTokRef.value

                val failTokRef = LongByReference()
                val addFailedHr = WinRtToastCom.invokeHr(toastPtr, 13, failHandler.comPointer, failTokRef)
                if (WinRtToastCom.isSucceeded(addFailedHr)) failToken = failTokRef.value

                val staticsRef = PointerByReference()
                val staticsHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_TOAST_NOTIFICATION_MANAGER) { hCls ->
                    combase.RoGetActivationFactory(hCls, Guid.REFIID(WinRtToastCom.IID_ITOAST_NOTIFICATION_MANAGER_STATICS), staticsRef)
                }
                managerStatics = staticsRef.value
                val createNotifierHr = if (WinRtToastCom.isSucceeded(staticsHr) && managerStatics != null) {
                    val notifierRef = PointerByReference()
                    val hr = WinRtToastCom.withHString(combase, WindowsNativeToastProtocol.AUMID) { hId ->
                        WinRtToastCom.invokeHr(managerStatics, 7, hId, notifierRef)
                    }
                    notifierPtr = notifierRef.value
                    if (WinRtToastCom.isSucceeded(hr) && notifierPtr != null) CombaseLib.S_OK else hr
                } else {
                    staticsHr
                }

                WinRtSmokeTestResult(
                    roInitHr = roInitHr,
                    xmlActivateHr = xmlActivateHr,
                    loadXmlHr = loadXmlHr,
                    createToastHr = createToastHr,
                    putTagHr = putTagHr,
                    putGroupHr = putGroupHr,
                    addActivatedHr = addActivatedHr,
                    addDismissedHr = addDismissedHr,
                    addFailedHr = addFailedHr,
                    createNotifierHr = createNotifierHr,
                )
            } finally {
                if (toastPtr != null) {
                    if (actToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 12, actToken) }
                    if (disToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 10, disToken) }
                    if (failToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 14, failToken) }
                }
                actHandler?.releaseLocalRef()
                disHandler?.releaseLocalRef()
                failHandler?.releaseLocalRef()
                WinRtToastCom.releaseCom(notifierPtr)
                WinRtToastCom.releaseCom(managerStatics)
                WinRtToastCom.releaseCom(toast2Ptr)
                WinRtToastCom.releaseCom(toastPtr)
                WinRtToastCom.releaseCom(factoryPtr)
                WinRtToastCom.releaseCom(xmlDoc)
                WinRtToastCom.releaseCom(xmlDocIo)
                WinRtToastCom.releaseCom(xmlInspectable)
            }
        }
    }

    internal fun isWinRtReady(): Boolean = !disposed.get() && cachedNotifierPtr != null

    /**
     * 确保 PNG 图标已释放到 dataDir/cache/toast-icon.png，返回有效文件或 null。
     */
    internal fun ensureToastIconFile(): File? {
        val target = File(dataDir, WindowsNativeToastProtocol.ICON_CACHE_RELATIVE_PATH)
        runCatching { target.parentFile?.mkdirs() }

        val resourceBytes = runCatching {
            WindowsNativeToastService::class.java
                .getResourceAsStream(WindowsNativeToastProtocol.ICON_RESOURCE_PATH)
                ?.use { it.readBytes() }
        }.getOrNull()

        if (resourceBytes != null && resourceBytes.isNotEmpty()) {
            if (target.isFile && target.length() == resourceBytes.size.toLong()) {
                return target
            }
            val written = runCatching {
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeBytes(resourceBytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(resourceBytes)
                    tmp.delete()
                }
                target
            }.getOrNull()
            if (written != null && written.isFile) {
                return written
            }
        }

        val fallbackCandidates = buildList {
            installationFolder?.let {
                add(File(it, "resources/icon.png"))
                add(File(it, "icon.png"))
            }
            add(File("desktop/app/icons/icon.png"))
            add(File("icons/icon.png"))
        }
        val source = fallbackCandidates.firstOrNull { it.isFile && it.length() > 0L }
        if (source != null) {
            if (target.isFile && target.length() == source.length()) {
                return target
            }
            val copied = runCatching {
                source.copyTo(target, overwrite = true)
            }.getOrNull()
            if (copied != null && copied.isFile) {
                return copied
            }
        }

        return target.takeIf { it.isFile && it.length() > 0L }
    }

    /**
     * 以零管理员权限向 HKCU 注册 AUMID，使 Windows 原生通知展示 KM Download Manager 名称与图标。
     */
    internal fun ensureAumidRegistered() {
        if (!registerAumid || !isWindowsPlatform()) return
        if (!aumidRegistered.compareAndSet(false, true)) return
        runCatching {
            val iconFile = ensureToastIconFile()
            Advapi32Util.registryCreateKey(
                WinReg.HKEY_CURRENT_USER,
                WindowsNativeToastProtocol.AUMID_REG_PATH,
            )
            Advapi32Util.registrySetStringValue(
                WinReg.HKEY_CURRENT_USER,
                WindowsNativeToastProtocol.AUMID_REG_PATH,
                "DisplayName",
                WindowsNativeToastProtocol.DISPLAY_NAME,
            )
            Advapi32Util.registrySetStringValue(
                WinReg.HKEY_CURRENT_USER,
                WindowsNativeToastProtocol.AUMID_REG_PATH,
                "IconBackgroundColor",
                "0",
            )
            if (iconFile != null && iconFile.isFile) {
                Advapi32Util.registrySetStringValue(
                    WinReg.HKEY_CURRENT_USER,
                    WindowsNativeToastProtocol.AUMID_REG_PATH,
                    "IconUri",
                    iconFile.absolutePath,
                )
            }
        }.onFailure {
            aumidRegistered.set(false)
        }
    }

    private fun ensureExecutor(): ScheduledExecutorService? {
        if (disposed.get()) return null
        winRtExecutor?.let { if (!it.isShutdown) return it }
        synchronized(executorLock) {
            if (disposed.get()) return null
            winRtExecutor?.let { if (!it.isShutdown) return it }
            if (shutdownHookRegistered.compareAndSet(false, true)) {
                runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook) }
            }
            val created = Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "kmdm-winrt-toast").apply { isDaemon = true }
            }
            winRtExecutor = created
            return created
        }
    }

    private fun <T> runOnWinRtThread(defaultValue: T, block: () -> T): T {
        val executor = ensureExecutor() ?: return defaultValue
        return runCatching {
            executor.submit(Callable { block() }).get(COM_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }.getOrDefault(defaultValue)
    }

    private fun postToWinRtThread(block: () -> Unit) {
        val executor = winRtExecutor ?: return
        if (executor.isShutdown) return
        runCatching { executor.execute(block) }
    }

    private fun ensureComInitializedOnThread(combase: CombaseLib): Int {
        if (comInitialized) return CombaseLib.S_OK
        val hr = combase.RoInitialize(CombaseLib.RO_INIT_MULTITHREADED)
        if (hr == CombaseLib.S_OK || hr == CombaseLib.S_FALSE) {
            comInitialized = true
            shouldUninitializeCom = true
        } else if (hr == CombaseLib.RPC_E_CHANGED_MODE) {
            comInitialized = true
            shouldUninitializeCom = false
        }
        return hr
    }

    private fun ensureWinRtReadyOnThread(): Boolean {
        if (disposed.get()) return false
        ensureAumidRegistered()
        val combase = CombaseLib.instance ?: return false
        val roHr = ensureComInitializedOnThread(combase)
        if (!WinRtToastCom.isSucceeded(roHr) && roHr != CombaseLib.RPC_E_CHANGED_MODE) {
            return false
        }
        if (cachedToastFactoryPtr == null) {
            val factoryRef = PointerByReference()
            val factoryHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_TOAST_NOTIFICATION) { hCls ->
                combase.RoGetActivationFactory(hCls, Guid.REFIID(WinRtToastCom.IID_ITOAST_NOTIFICATION_FACTORY), factoryRef)
            }
            if (!WinRtToastCom.isSucceeded(factoryHr) || factoryRef.value == null) {
                return false
            }
            cachedToastFactoryPtr = factoryRef.value
        }
        if (cachedNotifierPtr == null) {
            var staticsPtr: Pointer? = null
            try {
                val staticsRef = PointerByReference()
                val staticsHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_TOAST_NOTIFICATION_MANAGER) { hCls ->
                    combase.RoGetActivationFactory(hCls, Guid.REFIID(WinRtToastCom.IID_ITOAST_NOTIFICATION_MANAGER_STATICS), staticsRef)
                }
                staticsPtr = staticsRef.value
                if (!WinRtToastCom.isSucceeded(staticsHr) || staticsPtr == null) {
                    return false
                }
                val notifierRef = PointerByReference()
                val notifierHr = WinRtToastCom.withHString(combase, WindowsNativeToastProtocol.AUMID) { hId ->
                    WinRtToastCom.invokeHr(staticsPtr, 7, hId, notifierRef)
                }
                if (!WinRtToastCom.isSucceeded(notifierHr) || notifierRef.value == null) {
                    return false
                }
                cachedNotifierPtr = notifierRef.value
            } finally {
                WinRtToastCom.releaseCom(staticsPtr)
            }
        }
        return true
    }

    private fun showToastOnThread(
        tag: String,
        group: String,
        launchArg: String,
        xml: String,
        expireAfterSeconds: Long?,
    ): Boolean {
        if (!ensureWinRtReadyOnThread()) return false
        val combase = CombaseLib.instance ?: return false
        val factoryPtr = cachedToastFactoryPtr ?: return false
        val notifierPtr = cachedNotifierPtr ?: return false

        val key = "$group|$tag"
        keyToSeq[key]?.let { oldSeq ->
            cleanupToastOnThread(oldSeq, hideFromSystem = false)
        }

        var xmlInspectable: Pointer? = null
        var xmlDocIo: Pointer? = null
        var xmlDoc: Pointer? = null
        var toastPtr: Pointer? = null
        var toast2Ptr: Pointer? = null
        var actHandler: WinRtTypedEventHandler? = null
        var disHandler: WinRtTypedEventHandler? = null
        var failHandler: WinRtTypedEventHandler? = null
        var actToken = 0L
        var disToken = 0L
        var failToken = 0L
        var handedOff = false

        try {
            val xmlRef = PointerByReference()
            val activateHr = WinRtToastCom.withHString(combase, WinRtToastCom.CLASS_XML_DOCUMENT) { hCls ->
                combase.RoActivateInstance(hCls, xmlRef)
            }
            xmlInspectable = xmlRef.value
            if (!WinRtToastCom.isSucceeded(activateHr) || xmlInspectable == null) return false

            val (qiIoHr, ioPtr) = WinRtToastCom.queryInterface(xmlInspectable, WinRtToastCom.IID_IXML_DOCUMENT_IO)
            xmlDocIo = ioPtr
            if (!WinRtToastCom.isSucceeded(qiIoHr) || xmlDocIo == null) return false

            val loadHr = WinRtToastCom.withHString(combase, xml) { hXml ->
                WinRtToastCom.invokeHr(xmlDocIo, 6, hXml)
            }
            if (!WinRtToastCom.isSucceeded(loadHr)) return false

            val (qiDocHr, docPtr) = WinRtToastCom.queryInterface(xmlInspectable, WinRtToastCom.IID_IXML_DOCUMENT)
            xmlDoc = docPtr
            if (!WinRtToastCom.isSucceeded(qiDocHr) || xmlDoc == null) return false

            val toastRef = PointerByReference()
            val createHr = WinRtToastCom.invokeHr(factoryPtr, 6, xmlDoc, toastRef)
            toastPtr = toastRef.value
            if (!WinRtToastCom.isSucceeded(createHr) || toastPtr == null) return false

            val (qiT2Hr, t2Ptr) = WinRtToastCom.queryInterface(toastPtr, WinRtToastCom.IID_ITOAST_NOTIFICATION2)
            toast2Ptr = t2Ptr
            if (WinRtToastCom.isSucceeded(qiT2Hr) && toast2Ptr != null) {
                if (tag.isNotEmpty()) {
                    WinRtToastCom.withHString(combase, tag) { hTag -> WinRtToastCom.invokeHr(toast2Ptr, 6, hTag) }
                }
                if (group.isNotEmpty()) {
                    WinRtToastCom.withHString(combase, group) { hGrp -> WinRtToastCom.invokeHr(toast2Ptr, 8, hGrp) }
                }
            }

            val seq = seqGenerator.incrementAndGet()

            actHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_ACTIVATED, activeHandlers) { _, args ->
                val rawArgs = WinRtToastCom.extractActivatedArguments(combase, args)
                val resolvedArgs = rawArgs.ifBlank { launchArg }
                runCatching {
                    callbackRegistry.handleEvent(
                        NativeToastEvent.Activated(tag = tag, group = group, arguments = resolvedArgs)
                    )
                }
            }

            disHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_DISMISSED, activeHandlers) { _, args ->
                val reason = WinRtToastCom.extractDismissalReason(args)
                runCatching {
                    callbackRegistry.handleEvent(
                        NativeToastEvent.Dismissed(tag = tag, group = group, reason = reason)
                    )
                }
                // TimedOut 退回操作中心时保留回调以支持用户在操作中心继续点击；其余终止原因立即回收
                if (!reason.equals("TimedOut", ignoreCase = true)) {
                    postToWinRtThread { cleanupToastOnThread(seq, hideFromSystem = false) }
                }
            }

            failHandler = WinRtTypedEventHandler.create(WinRtToastCom.IID_HANDLER_FAILED, activeHandlers) { _, args ->
                val errorCode = WinRtToastCom.extractFailedErrorCode(args)
                runCatching {
                    callbackRegistry.handleEvent(
                        NativeToastEvent.Failed(tag = tag, group = group, errorCode = errorCode)
                    )
                }
                postToWinRtThread { cleanupToastOnThread(seq, hideFromSystem = false) }
            }

            val actTokRef = LongByReference()
            if (WinRtToastCom.isSucceeded(WinRtToastCom.invokeHr(toastPtr, 11, actHandler.comPointer, actTokRef))) {
                actToken = actTokRef.value
            }
            val disTokRef = LongByReference()
            if (WinRtToastCom.isSucceeded(WinRtToastCom.invokeHr(toastPtr, 9, disHandler.comPointer, disTokRef))) {
                disToken = disTokRef.value
            }
            val failTokRef = LongByReference()
            if (WinRtToastCom.isSucceeded(WinRtToastCom.invokeHr(toastPtr, 13, failHandler.comPointer, failTokRef))) {
                failToken = failTokRef.value
            }

            val showHr = WinRtToastCom.invokeHr(notifierPtr, 6, toastPtr)
            if (!WinRtToastCom.isSucceeded(showHr)) return false

            val entry = ActiveToastEntry(
                seq = seq,
                key = key,
                tag = tag,
                group = group,
                toastPtr = toastPtr,
                activatedHandler = actHandler,
                activatedToken = actToken,
                dismissedHandler = disHandler,
                dismissedToken = disToken,
                failedHandler = failHandler,
                failedToken = failToken,
            )
            if (expireAfterSeconds != null && expireAfterSeconds > 0L) {
                val executor = winRtExecutor
                if (executor != null && !executor.isShutdown) {
                    entry.expireTask = runCatching {
                        executor.schedule(
                            { cleanupToastOnThread(seq, hideFromSystem = true) },
                            expireAfterSeconds,
                            TimeUnit.SECONDS,
                        )
                    }.getOrNull()
                }
            }
            activeToasts[seq] = entry
            keyToSeq[key] = seq
            trimOldToastsOnThread()
            handedOff = true
            return true
        } finally {
            WinRtToastCom.releaseCom(toast2Ptr)
            WinRtToastCom.releaseCom(xmlDoc)
            WinRtToastCom.releaseCom(xmlDocIo)
            WinRtToastCom.releaseCom(xmlInspectable)
            if (!handedOff) {
                if (toastPtr != null) {
                    if (actToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 12, actToken) }
                    if (disToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 10, disToken) }
                    if (failToken != 0L) runCatching { WinRtToastCom.invokeHr(toastPtr, 14, failToken) }
                }
                actHandler?.releaseLocalRef()
                disHandler?.releaseLocalRef()
                failHandler?.releaseLocalRef()
                WinRtToastCom.releaseCom(toastPtr)
            }
        }
    }

    private fun cleanupToastOnThread(seq: Long, hideFromSystem: Boolean) {
        val entry = activeToasts.remove(seq) ?: return
        if (keyToSeq[entry.key] == seq) {
            keyToSeq.remove(entry.key)
        }
        entry.expireTask?.cancel(false)
        if (hideFromSystem) {
            cachedNotifierPtr?.let { notifier ->
                runCatching { WinRtToastCom.invokeHr(notifier, 7, entry.toastPtr) }
            }
        }
        if (entry.activatedToken != 0L) {
            runCatching { WinRtToastCom.invokeHr(entry.toastPtr, 12, entry.activatedToken) }
        }
        if (entry.dismissedToken != 0L) {
            runCatching { WinRtToastCom.invokeHr(entry.toastPtr, 10, entry.dismissedToken) }
        }
        if (entry.failedToken != 0L) {
            runCatching { WinRtToastCom.invokeHr(entry.toastPtr, 14, entry.failedToken) }
        }
        entry.activatedHandler.releaseLocalRef()
        entry.dismissedHandler.releaseLocalRef()
        entry.failedHandler.releaseLocalRef()
        WinRtToastCom.releaseCom(entry.toastPtr)
    }

    private fun trimOldToastsOnThread() {
        while (activeToasts.size > MAX_ACTIVE_TOASTS) {
            val oldest = activeToasts.keys.firstOrNull() ?: break
            cleanupToastOnThread(oldest, hideFromSystem = false)
        }
    }

    /**
     * 释放全部 WinRT COM 接口指针、撤下未决常驻通知并关闭专用线程，供应用退出时调用。
     */
    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        callbackRegistry.clearAll()
        val executor = synchronized(executorLock) {
            val current = winRtExecutor
            winRtExecutor = null
            current
        }
        if (executor != null && !executor.isShutdown) {
            runCatching {
                executor.submit {
                    val pendingSeqs = activeToasts.keys.toList()
                    for (seq in pendingSeqs) {
                        val isDup = activeToasts[seq]?.group == WindowsNativeToastProtocol.DUPLICATE_GROUP
                        cleanupToastOnThread(seq, hideFromSystem = isDup)
                    }
                    WinRtToastCom.releaseCom(cachedNotifierPtr)
                    cachedNotifierPtr = null
                    WinRtToastCom.releaseCom(cachedToastFactoryPtr)
                    cachedToastFactoryPtr = null
                    if (shouldUninitializeCom) {
                        runCatching { CombaseLib.instance?.RoUninitialize() }
                        shouldUninitializeCom = false
                    }
                    comInitialized = false
                }.get(DISPOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
            runCatching { executor.shutdownNow() }
        }
        if (shutdownHookRegistered.compareAndSet(true, false)) {
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    companion object {
        private const val MAX_ACTIVE_TOASTS = 64
        private const val COM_CALL_TIMEOUT_MS = 3_000L
        private const val DISPOSE_TIMEOUT_MS = 1_500L
    }
}
