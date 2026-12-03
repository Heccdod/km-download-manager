package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.abdownloadmanager.shared.pages.adddownload.single.DuplicateDownloadAction
import com.sun.jna.platform.win32.Guid
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsNativeToastServiceTest {

    @Test
    fun xmlEscapingHandlesReservedEntitiesAndControlChars() {
        val raw = "A & B <tag> \"quoted\" 'single'\u0000\u0007\nLine2"
        val escaped = WindowsNativeToastProtocol.escapeXml(raw)
        assertEquals("A &amp; B &lt;tag&gt; &quot;quoted&quot; &apos;single&apos; Line2", escaped)
    }

    @Test
    fun dismissalReasonCodeMappingMatchesWinRtEnum() {
        assertEquals("UserCanceled", WindowsNativeToastProtocol.dismissalReasonFromCode(0))
        assertEquals("ApplicationHidden", WindowsNativeToastProtocol.dismissalReasonFromCode(1))
        assertEquals("TimedOut", WindowsNativeToastProtocol.dismissalReasonFromCode(2))
    }

    @Test
    fun statusToastXmlContainsExpectedTemplateAndEscapedFields() {
        val xml = WindowsNativeToastProtocol.buildStatusToastXml(
            downloadId = 42L,
            title = "下载已开始",
            fileLine = "文件: report <2026> & \"final\".zip",
            attribution = "cdn.example.com",
            openButtonText = "打开下载窗口",
        )
        assertTrue(xml.contains("""<toast duration="short" launch="open:42">"""))
        assertTrue(xml.contains("""<audio silent="true" />"""))
        assertTrue(xml.contains("<text>下载已开始</text>"))
        assertTrue(xml.contains("<text>文件: report &lt;2026&gt; &amp; &quot;final&quot;.zip</text>"))
        assertTrue(xml.contains("""<text placement="attribution">cdn.example.com</text>"""))
        assertTrue(xml.contains("""<action content="打开下载窗口" arguments="open:42" activationType="foreground" />"""))
    }

    @Test
    fun duplicateToastXmlUsesReminderScenarioAndThreeButtons() {
        val xml = WindowsNativeToastProtocol.buildDuplicateToastXml(
            token = "tok123",
            title = "文件已存在下载任务",
            fileLine = "文件: installer's & pack.exe",
            attribution = "downloads.example.org",
            overwriteButtonText = "替换",
            skipButtonText = "跳过",
            newFileButtonText = "新文件",
        )
        assertTrue(xml.contains("""<toast scenario="reminder" launch="dup:tok123:prompt">"""))
        assertTrue(xml.contains("""<audio silent="true" />"""))
        assertTrue(xml.contains("<text>文件: installer&apos;s &amp; pack.exe</text>"))
        assertTrue(xml.contains("""<action content="替换" arguments="dup:tok123:overwrite" activationType="foreground" />"""))
        assertTrue(xml.contains("""<action content="跳过" arguments="dup:tok123:skip" activationType="foreground" />"""))
        assertTrue(xml.contains("""<action content="新文件" arguments="dup:tok123:rename" activationType="foreground" />"""))
    }

    @Test
    fun callbackRegistryEnforcesIdempotentTokenConsumptionAndHandlesDismissReasons() {
        val openedIds = mutableListOf<Long>()
        val registry = NativeToastCallbackRegistry(onOpenDownload = { openedIds += it })

        // 1. 普通通知激活打开下载窗口
        registry.handleEvent(NativeToastEvent.Activated("dl-99", WindowsNativeToastProtocol.STATUS_GROUP, "open:99"))
        assertEquals(listOf(99L), openedIds)

        // 2. 点击「替换」后紧随 Dismissed(ApplicationHidden / UserCanceled) 不得重复触发
        val decisions1 = mutableListOf<DuplicateDownloadAction>()
        registry.registerDuplicate("t1", onDecision = { decisions1 += it })
        // 点击通知本体（prompt）不应消费 token
        registry.handleEvent(NativeToastEvent.Activated("dup-t1", WindowsNativeToastProtocol.DUPLICATE_GROUP, "dup:t1:prompt"))
        assertTrue(decisions1.isEmpty())
        assertTrue(registry.hasPendingDuplicate("t1"))

        registry.handleEvent(NativeToastEvent.Activated("dup-t1", WindowsNativeToastProtocol.DUPLICATE_GROUP, "dup:t1:overwrite"))
        registry.handleEvent(NativeToastEvent.Dismissed("dup-t1", WindowsNativeToastProtocol.DUPLICATE_GROUP, "ApplicationHidden"))
        registry.handleEvent(NativeToastEvent.Dismissed("dup-t1", WindowsNativeToastProtocol.DUPLICATE_GROUP, "UserCanceled"))
        assertEquals(listOf(DuplicateDownloadAction.Overwrite), decisions1)
        assertFalse(registry.hasPendingDuplicate("t1"))

        // 3. TimedOut 不误触发 Skip，用户后续在操作中心点「新文件」仍可正常生效
        val decisions2 = mutableListOf<DuplicateDownloadAction>()
        registry.registerDuplicate("t2", onDecision = { decisions2 += it })
        registry.handleEvent(NativeToastEvent.Dismissed("dup-t2", WindowsNativeToastProtocol.DUPLICATE_GROUP, "TimedOut"))
        assertTrue(decisions2.isEmpty())
        assertTrue(registry.hasPendingDuplicate("t2"))

        registry.handleEvent(NativeToastEvent.Activated("dup-t2", WindowsNativeToastProtocol.DUPLICATE_GROUP, "dup:t2:rename"))
        assertEquals(listOf(DuplicateDownloadAction.AddNumbered), decisions2)
        assertFalse(registry.hasPendingDuplicate("t2"))

        // 4. 用户直接点右上角 ×（UserCanceled）触发 Skip
        val decisions3 = mutableListOf<DuplicateDownloadAction>()
        registry.registerDuplicate("t3", onDecision = { decisions3 += it })
        registry.handleEvent(NativeToastEvent.Dismissed("dup-t3", WindowsNativeToastProtocol.DUPLICATE_GROUP, "UserCanceled"))
        assertEquals(listOf(DuplicateDownloadAction.Skip), decisions3)
        assertFalse(registry.hasPendingDuplicate("t3"))

        // 5. Failed 触发回退回调，不误调 onDecision
        val decisions4 = mutableListOf<DuplicateDownloadAction>()
        var fallbackCalled = false
        registry.registerDuplicate(
            token = "t4",
            onDecision = { decisions4 += it },
            onFailedFallback = { fallbackCalled = true },
        )
        registry.handleEvent(NativeToastEvent.Failed("dup-t4", WindowsNativeToastProtocol.DUPLICATE_GROUP, 0x80070005.toInt()))
        assertTrue(fallbackCalled)
        assertTrue(decisions4.isEmpty())
        assertFalse(registry.hasPendingDuplicate("t4"))
    }

    @Test
    fun mixedHeightToastStackPlacementAvoidsOverlapBetweenNormalAndDuplicateCards() {
        val workArea = WorkAreaBounds(x = 0, y = 0, width = 1920, height = 1040)
        val placements = calculateToastStackPlacements(
            workArea = workArea,
            cardHeightsDp = listOf(
                SilentDownloadToastDefaults.DUPLICATE_CARD_HEIGHT_DP,
                SilentDownloadToastDefaults.CARD_HEIGHT_DP,
            ),
            uiScale = 1f,
        )
        assertEquals(2, placements.size)
        val bottom = placements[0]
        val upper = placements[1]
        assertEquals(SilentDownloadToastDefaults.DUPLICATE_CARD_HEIGHT_DP, bottom.height)
        assertEquals(SilentDownloadToastDefaults.CARD_HEIGHT_DP, upper.height)
        assertEquals(1040 - 14 - 136, bottom.targetY)
        assertEquals(bottom.targetY - 10 - 106, upper.targetY)
        assertTrue(upper.targetY + upper.height < bottom.targetY)
    }

    @Test
    fun allThreeLocaleFilesHaveAlignedKeysIncludingNewToastAndDuplicateKeys() {
        val localesDir = listOf(
            File("shared/resources/src/commonMain/resources/com/abdownloadmanager/resources/locales"),
            File("../../shared/resources/src/commonMain/resources/com/abdownloadmanager/resources/locales"),
        ).firstOrNull { it.isDirectory }
            ?: error("无法定位 shared/resources locales 目录，当前工作目录: ${File(".").absolutePath}")

        fun loadKeys(fileName: String): Set<String> {
            val file = File(localesDir, fileName)
            assertTrue(file.isFile, "缺少语言文件: ${file.absolutePath}")
            return file.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
                .map { it.substringBefore('=').trim() }
                .toSet()
        }

        val enKeys = loadKeys("en_US.properties")
        val zhCnKeys = loadKeys("zh_CN.properties")
        val zhTwKeys = loadKeys("zh_TW.properties")

        assertEquals(enKeys, zhCnKeys, "zh_CN.properties 键集合与 en_US.properties 不一致")
        assertEquals(enKeys, zhTwKeys, "zh_TW.properties 键集合与 en_US.properties 不一致")

        val requiredKeys = listOf(
            "toast_action_open_download_window",
            "duplicate_download_toast_title",
            "duplicate_download_toast_message",
            "duplicate_download_action_overwrite",
            "duplicate_download_action_skip",
            "duplicate_download_action_new_file",
            "duplicate_download_toast_waiting_hint",
        )
        requiredKeys.forEach { key ->
            assertTrue(key in enKeys, "缺失国际化键: $key")
        }
    }

    @Test
    fun guidToNativeBytesMatchesWindowsMixedEndianAndRefIidMemory() {
        val agileBytes = WinRtToastCom.guidToNativeBytes(WinRtToastCom.IID_IAGILE_OBJECT)
        // IID_IAGILE_OBJECT = 94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90，小端 Data1 前 4 字节应为 94 2B EA 94
        assertEquals(0x94.toByte(), agileBytes[0])
        assertEquals(0x2B.toByte(), agileBytes[1])
        assertEquals(0xEA.toByte(), agileBytes[2])
        assertEquals(0x94.toByte(), agileBytes[3])

        // 核对 IID_ITOAST_FAILED_EVENT_ARGS 修正后的精确 IID
        assertEquals(
            "{35176862-CFD4-44F8-AD64-F500FD896C3B}",
            WinRtToastCom.IID_ITOAST_FAILED_EVENT_ARGS.toGuidString().uppercase(),
        )

        // 与 JNA Guid.REFIID 写入原生内存后的 16 字节逐字节核对一致
        listOf(
            WinRtToastCom.IID_IUNKNOWN,
            WinRtToastCom.IID_IAGILE_OBJECT,
            WinRtToastCom.IID_HANDLER_ACTIVATED,
            WinRtToastCom.IID_HANDLER_DISMISSED,
            WinRtToastCom.IID_HANDLER_FAILED,
            WinRtToastCom.IID_ITOAST_FAILED_EVENT_ARGS,
        ).forEach { iid ->
            val refIid = Guid.REFIID(iid)
            val nativeMemBytes = refIid.pointer.getByteArray(0, 16)
            assertContentEquals(
                nativeMemBytes,
                WinRtToastCom.guidToNativeBytes(iid),
                "IID ${iid.toGuidString()} 的原生字节序与 REFIID 内存布局不一致",
            )
        }
    }

    @Test
    fun typedEventHandlerQueryInterfaceMatchesUnknownAgileAndExpectedIidAndRejectsUnknown() {
        if (!Platform.isWindows()) return

        val holder = ConcurrentHashMap<WinRtTypedEventHandler, Boolean>()
        val handler = WinRtTypedEventHandler.create(
            expectedIid = WinRtToastCom.IID_HANDLER_ACTIVATED,
            activeHolder = holder,
        ) { _, _ -> }
        assertTrue(holder.containsKey(handler))

        // 1. IUnknown / IAgileObject / 自身参数化 IID 均应返回 S_OK 且写出同一 COM 指针
        listOf(
            WinRtToastCom.IID_IUNKNOWN,
            WinRtToastCom.IID_IAGILE_OBJECT,
            WinRtToastCom.IID_HANDLER_ACTIVATED,
        ).forEach { iid ->
            val (hr, ptr) = WinRtToastCom.queryInterface(handler.comPointer, iid)
            assertEquals(CombaseLib.S_OK, hr, "QI ${iid.toGuidString()} 应返回 S_OK")
            assertEquals(handler.comPointer, ptr, "QI ${iid.toGuidString()} 应写出 comPointer")
            WinRtToastCom.releaseCom(ptr)
        }

        // 2. 未知 IID 必须返回 E_NOINTERFACE 且写出 null
        val (unknownHr, unknownPtr) = WinRtToastCom.queryInterface(handler.comPointer, WinRtToastCom.IID_IXML_DOCUMENT)
        assertEquals(CombaseLib.E_NOINTERFACE, unknownHr)
        assertNull(unknownPtr)

        // 3. 释放本地引用后，引用计数应归零并自动移出强引用 holder（无泄漏）
        assertTrue(holder.containsKey(handler))
        handler.releaseLocalRef()
        assertFalse(holder.containsKey(handler))
    }

    @Test
    fun fallbackQueueEvictionPreservesPersistentDuplicateToastsOverNormalToasts() {
        val dup1 = SilentDownloadToastItem(
            toastId = "dup-1",
            downloadId = -1L,
            fileName = "a.zip",
            downloadUrl = "https://example.com/a.zip",
            kind = DownloadToastKind.DuplicatePrompt,
            duplicateDialogId = "dlg-1",
        )
        var queue = listOf(dup1)
        // 连续涌入 4 张普通通知，队首常驻重名卡必须被完整保留，仅淘汰最旧普通卡
        for (i in 1..4) {
            val normal = SilentDownloadToastItem(
                toastId = "n-$i",
                downloadId = i.toLong(),
                fileName = "f$i.bin",
                downloadUrl = "https://example.com/f$i.bin",
                kind = DownloadToastKind.Started,
            )
            val res = enqueueToastWithCapacity(queue, normal, maxSize = 4)
            queue = res.retained
            assertTrue(res.evicted.none { it.isPersistent }, "普通通知不得挤掉常驻重名卡片")
        }
        assertEquals(4, queue.size)
        assertTrue(queue.any { it.toastId == "dup-1" })
        assertEquals(listOf("dup-1", "n-2", "n-3", "n-4"), queue.map { it.toastId })

        // 当全部是常驻重名卡且超过容量上限（5 张）时，最旧常驻卡应进入 evicted 以便触发 Skip 清理
        var persistentQueue = emptyList<SilentDownloadToastItem>()
        var lastEvicted = emptyList<SilentDownloadToastItem>()
        for (i in 1..5) {
            val dup = SilentDownloadToastItem(
                toastId = "p-$i",
                downloadId = -1L,
                fileName = "dup$i.zip",
                downloadUrl = "https://example.com/dup$i.zip",
                kind = DownloadToastKind.DuplicatePrompt,
                duplicateDialogId = "dlg-$i",
            )
            val res = enqueueToastWithCapacity(persistentQueue, dup, maxSize = 4)
            persistentQueue = res.retained
            lastEvicted = res.evicted
        }
        assertEquals(listOf("p-2", "p-3", "p-4", "p-5"), persistentQueue.map { it.toastId })
        assertEquals(listOf("p-1"), lastEvicted.map { it.toastId })
    }

    @Test
    fun inProcessWinRtComPipelineSucceedsWithZeroSubprocess() {
        if (!Platform.isWindows()) return

        val tempDataDir = Files.createTempDirectory("kmdm-winrt-toast-test").toFile()
        val service = WindowsNativeToastService(
            dataDir = tempDataDir,
            registerAumid = false,
        )
        try {
            // 1. 验证 PNG 图标成功提取到 cache/toast-icon.png
            val iconFile = service.ensureToastIconFile()
            assertTrue(iconFile != null && iconFile.isFile && iconFile.length() > 0L, "未能提取有效 toast-icon.png")

            // 2. 验证进程内 WinRT 预热（RoInitialize + IToastNotificationFactory + CreateToastNotifierWithId）
            assertTrue(service.warmUp(), "进程内 WinRT COM 初始化失败")
            assertTrue(service.isWinRtReady())

            // 3. 验证状态通知完整 COM 链路（LoadXml -> CreateToastNotification -> put_Tag/Group -> add_* -> CreateToastNotifierWithId）
            val statusXml = WindowsNativeToastProtocol.buildStatusToastXml(
                downloadId = 1001L,
                title = "下载已开始",
                fileLine = "文件: 测试 & <演示> \"包\".zip",
                attribution = "github.com",
                openButtonText = "打开下载窗口",
            )
            val statusCheck = service.runInProcessComSmokeCheck(
                xml = statusXml,
                tag = WindowsNativeToastProtocol.statusTag(1001L),
                group = WindowsNativeToastProtocol.STATUS_GROUP,
            )
            assertNotNull(statusCheck, "状态通知 COM 冒烟结果为空")
            assertTrue(statusCheck.allSucceeded, "状态通知 COM 链路存在非 S_OK HRESULT: $statusCheck")

            // 4. 验证三按钮常驻重名通知完整 COM 链路
            val dupXml = WindowsNativeToastProtocol.buildDuplicateToastXml(
                token = "verify01",
                title = "文件已存在下载任务",
                fileLine = "文件: 重复'测试' & <任务>.exe",
                attribution = "releases.example.com",
                overwriteButtonText = "替换",
                skipButtonText = "跳过",
                newFileButtonText = "新文件",
            )
            val dupCheck = service.runInProcessComSmokeCheck(
                xml = dupXml,
                tag = WindowsNativeToastProtocol.duplicateTag("verify01"),
                group = WindowsNativeToastProtocol.DUPLICATE_GROUP,
            )
            assertNotNull(dupCheck, "重名通知 COM 冒烟结果为空")
            assertTrue(dupCheck.allSucceeded, "重名通知 COM 链路存在非 S_OK HRESULT: $dupCheck")
        } finally {
            service.dispose()
            assertFalse(service.isWinRtReady(), "dispose() 后 WinRT 状态未清理")
            tempDataDir.deleteRecursively()
        }
    }
}
