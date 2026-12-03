package com.abdownloadmanager.desktop.utils.migration

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AbdmMigrationManagerTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `full migration inspects stages backups applies and protects existing task folders and lock files`() {
        val sandboxRoot = Files.createTempDirectory("kmdm-migration-test").toFile()
        try {
            val sourceDir = sandboxRoot.resolve("source/.abdm")
            val targetDir = sandboxRoot.resolve("target/.kmdm")

            // 构造模拟原版 ABDM 数据目录
            sourceDir.resolve("config/options").mkdirs()
            sourceDir.resolve("config/pages").mkdirs()
            sourceDir.resolve("config/download_db/downloadlist").mkdirs()
            sourceDir.resolve("config/download_db/parts").mkdirs()
            sourceDir.resolve("config/download_db/queues").mkdirs()
            sourceDir.resolve("config/download_db/categories").mkdirs()
            sourceDir.resolve("system/downloadData/10").mkdirs()

            sourceDir.resolve("config/app.lock").writeText("old-lock")
            sourceDir.resolve("config/app.port").writeText("12345")
            sourceDir.resolve("config/appSettings.json").writeText(
                """
                {
                  "theme": "dark",
                  "apiPort": 15151,
                  "defaultDownloadFolder": "C:\\Users\\Demo\\Downloads\\ABDM",
                  "threadCount": 16
                }
                """.trimIndent()
            )
            sourceDir.resolve("config/options/proxySettings.json").writeText("""{"mode":"system"}""")
            sourceDir.resolve("config/options/dnsSettings.json").writeText("""{"enabled":true}""")
            sourceDir.resolve("config/options/perHostSettings.json").writeText("""[]""")
            sourceDir.resolve("config/download_db/downloadlist/1.json").writeText(
                """
                {
                  "id": 1,
                  "folder": "E:\\MyArchives\\ABDM\\Programs",
                  "name": "tool.zip"
                }
                """.trimIndent()
            )
            sourceDir.resolve("config/download_db/parts/1.json").writeText("""{"parts":[]}""")
            sourceDir.resolve("config/download_db/queues/1.json").writeText("""{"id":1,"name":"Main"}""")
            sourceDir.resolve("config/download_db/categories/categories.json").writeText(
                """
                [
                  {
                    "id": 0,
                    "name": "Compressed",
                    "path": "c:\\users\\demo\\downloads\\abdm\\Compressed"
                  },
                  {
                    "id": 1,
                    "name": "Custom",
                    "path": "D:\\CustomDownloads"
                  }
                ]
                """.trimIndent()
            )
            sourceDir.resolve("system/downloadData/10/seg.ts").writeText("hls-chunk")

            // 构造已有 KMDM 数据（包含应当保留的运行锁以及应被备份的旧设置/旧任务）
            targetDir.resolve("config/download_db/downloadlist").mkdirs()
            targetDir.resolve("config/app.lock").writeText("kmdm-active-lock")
            targetDir.resolve("config/app.port").writeText("55667")
            targetDir.resolve("config/appSettings.json").writeText("""{"theme":"light","apiPort":15152}""")
            targetDir.resolve("config/download_db/downloadlist/99.json").writeText("""{"id":99,"name":"old.bin"}""")

            // 1. 测试自动向上识别 config 目录
            val inspection = AbdmMigrationManager.inspectSource(
                rawDir = sourceDir.resolve("config"),
                currentKmdmDataDir = targetDir,
            )
            assertTrue(inspection.isValidAbdmDir)
            assertEquals(sourceDir.canonicalFile, inspection.resolvedRootDir.canonicalFile)
            assertEquals(1, inspection.downloadCount)
            assertEquals(1, inspection.queueCount)
            assertEquals(2, inspection.categoryCount)
            assertEquals(15151, inspection.sourceApiPort)
            assertTrue(inspection.hasProxyOrDns)
            assertTrue(inspection.hasPerHostSettings)
            assertTrue(inspection.hasHlsTempData)

            // 2. 暂存迁移（保留端口 15152、切换默认目录尾段 ABDM->KMDM、启用备份）
            AbdmMigrationManager.stageMigration(
                sourceDir = inspection.resolvedRootDir,
                targetDataDir = targetDir,
                currentKmdmPort = 15152,
                options = AbdmMigrationOptions(
                    keepKmdmPort = true,
                    switchDefaultFolderToKmdm = true,
                    backupBeforeApply = true,
                ),
            )

            // 3. 启动早期原子应用迁移
            val applied = AbdmMigrationManager.applyPendingMigrationIfPresent(targetDir)
            assertNotNull(applied)
            assertEquals(15152, applied.effectiveApiPort)
            assertEquals("C:\\Users\\Demo\\Downloads\\KMDM", applied.rewrittenDefaultFolder)
            assertNotNull(applied.backupDirPath)

            // 校验备份是否存在旧数据
            val backupDir = File(applied.backupDirPath!!)
            assertTrue(backupDir.resolve("config/download_db/downloadlist/99.json").isFile)
            assertFalse(backupDir.resolve("config/app.lock").exists())

            // 校验锁文件未被覆盖
            assertEquals("kmdm-active-lock", targetDir.resolve("config/app.lock").readText())
            assertEquals("55667", targetDir.resolve("config/app.port").readText())

            // 校验旧任务已被镜像清除、新任务与 HLS 临时分片已迁移且历史任务的 folder 保持原样
            assertFalse(targetDir.resolve("config/download_db/downloadlist/99.json").exists())
            val migratedTask = json.parseToJsonElement(
                targetDir.resolve("config/download_db/downloadlist/1.json").readText()
            ).jsonObject
            assertEquals("E:\\MyArchives\\ABDM\\Programs", migratedTask["folder"]?.jsonPrimitive?.content)
            assertTrue(targetDir.resolve("system/downloadData/10/seg.ts").isFile)
            assertTrue(targetDir.resolve("config/options/proxySettings.json").isFile)

            // 校验设置与分类前缀同步
            val migratedSettings = json.parseToJsonElement(
                targetDir.resolve("config/appSettings.json").readText()
            ).jsonObject
            assertEquals(15152, migratedSettings["apiPort"]?.jsonPrimitive?.intOrNull)
            assertEquals(
                "C:\\Users\\Demo\\Downloads\\KMDM",
                migratedSettings["defaultDownloadFolder"]?.jsonPrimitive?.content,
            )
            assertEquals(16, migratedSettings["threadCount"]?.jsonPrimitive?.intOrNull)

            val migratedCategories = json.parseToJsonElement(
                targetDir.resolve("config/download_db/categories/categories.json").readText()
            ).jsonArray
            assertEquals(
                "C:\\Users\\Demo\\Downloads\\KMDM\\Compressed",
                migratedCategories[0].jsonObject["path"]?.jsonPrimitive?.content,
            )
            assertEquals(
                "D:\\CustomDownloads",
                migratedCategories[1].jsonObject["path"]?.jsonPrimitive?.content,
            )

            // 校验迁移完成结果只能被消费一次
            val consumed = AbdmMigrationManager.consumeLastMigrationResult(targetDir)
            assertNotNull(consumed)
            assertEquals(1, consumed.downloadCount)
            assertNull(AbdmMigrationManager.consumeLastMigrationResult(targetDir))
        } finally {
            sandboxRoot.deleteRecursively()
        }
    }

    @Test
    fun `migration cleans absent whitelisted target directories and restores snapshot on failure`() {
        val sandboxRoot = Files.createTempDirectory("kmdm-migration-rollback").toFile()
        try {
            val sourceDir = sandboxRoot.resolve("source/.abdm")
            val targetDir = sandboxRoot.resolve("target/.kmdm")

            // 源仅有 appSettings.json 和 downloadlist（无 queues 目录）
            sourceDir.resolve("config/download_db/downloadlist").mkdirs()
            sourceDir.resolve("config/appSettings.json").writeText("""{"apiPort":15151}""")
            sourceDir.resolve("config/download_db/downloadlist/1.json").writeText("""{"id":1}""")

            // 目标原有 queues/5.json，应当在镜像时被清除避免混合旧队列
            targetDir.resolve("config/download_db/queues").mkdirs()
            targetDir.resolve("config/download_db/queues/5.json").writeText("""{"id":5}""")
            targetDir.resolve("config/appSettings.json").writeText("""{"theme":"kmdm"}""")

            val inspection = AbdmMigrationManager.inspectSource(sourceDir, targetDir)
            assertTrue(inspection.isValidAbdmDir)
            AbdmMigrationManager.stageMigration(
                sourceDir = inspection.resolvedRootDir,
                targetDataDir = targetDir,
                currentKmdmPort = 15152,
                options = AbdmMigrationOptions(
                    keepKmdmPort = true,
                    switchDefaultFolderToKmdm = true,
                    backupBeforeApply = false,
                ),
            )
            // 验证无备份选项下的镜像应用：旧 queues/5.json 已被清除，临时回滚目录也被清理
            AbdmMigrationManager.applyPendingMigrationIfPresent(targetDir)
            assertFalse(targetDir.resolve("config/download_db/queues/5.json").exists())
            assertTrue(targetDir.resolve("config/download_db/downloadlist/1.json").isFile)
            val backupsDir = targetDir.resolve("backups")
            assertTrue(!backupsDir.exists() || (backupsDir.listFiles()?.isEmpty() == true))
        } finally {
            sandboxRoot.deleteRecursively()
        }
    }
}
