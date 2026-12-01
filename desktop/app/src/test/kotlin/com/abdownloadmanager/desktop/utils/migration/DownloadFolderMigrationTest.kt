package com.abdownloadmanager.desktop.utils.migration

import com.abdownloadmanager.shared.util.DownloadFolderMigrationService
import ir.amirab.util.PathValidator
import ir.amirab.util.tryAtomicMove
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadFolderMigrationTest {

    @Test
    fun `tryAtomicMove creates missing parents and moves files cleanly`() {
        val root = Files.createTempDirectory("kmdm-atomic-move-test").toFile()
        try {
            val src = root.resolve("src/nested/hello.txt").apply {
                parentFile.mkdirs()
                writeText("hello-kmdm")
            }
            val dst = root.resolve("dst/deep/sub/hello.txt")
            src.tryAtomicMove(dst)
            assertFalse(src.exists())
            assertTrue(dst.isFile)
            assertEquals("hello-kmdm", dst.readText())
            // 目标与源相同时为幂等 no-op
            dst.tryAtomicMove(dst)
            assertEquals("hello-kmdm", dst.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `prefix matching and untracked folder migration protect conflicts and nested target`() {
        val root = Files.createTempDirectory("kmdm-folder-migrate-test").toFile()
        try {
            val oldDir = root.resolve("OldABDM").apply { mkdirs() }
            val newDir = root.resolve("NewABDM").apply { mkdirs() }

            // 构造旧目录内普通文件、子目录文件及冲突文件
            val extraRoot = oldDir.resolve("readme.txt").apply { writeText("old-readme") }
            val subDoc = oldDir.resolve("Documents/report.pdf").apply {
                parentFile.mkdirs()
                writeText("pdf-data")
            }
            val conflictSrc = oldDir.resolve("Programs/tool.exe").apply {
                parentFile.mkdirs()
                writeText("new-content-ignored")
            }
            val conflictDst = newDir.resolve("Programs/tool.exe").apply {
                parentFile.mkdirs()
                writeText("keep-existing")
            }
            // 目标位于旧目录子目录的防递归测试
            val nestedTarget = oldDir.resolve("NewInsideOld").apply {
                mkdirs()
                resolve("inside.txt").writeText("must-not-scan")
            }

            val isWin = PathValidator.isWindowsPlatform()
            val sampleOldBase = if (isWin) "D:\\Downloads\\ABDM" else "/tmp/downloads/ABDM"
            val sampleNewBase = if (isWin) "E:\\downloads\\ABDM" else "/tmp/downloads/KMDM"
            val sampleCat = if (isWin) "d:\\downloads\\abdm\\Compressed" else "/tmp/downloads/ABDM/Compressed"
            assertTrue(DownloadFolderMigrationService.isPathUnderOrEqual(sampleCat, sampleOldBase))
            assertEquals(
                if (isWin) "E:\\downloads\\ABDM\\Compressed" else "/tmp/downloads/KMDM/Compressed",
                DownloadFolderMigrationService.remapPathPrefix(sampleCat, sampleOldBase, sampleNewBase),
            )

            // 确认收集时跳过嵌套目标子目录
            val filesForNestedTarget = DownloadFolderMigrationService.collectUntrackedFiles(
                oldFolder = oldDir.absolutePath,
                newFolder = nestedTarget.absolutePath,
            )
            assertFalse(filesForNestedTarget.any { it.name == "inside.txt" })

            // 执行搬移至 newDir
            val collected = DownloadFolderMigrationService.collectUntrackedFiles(
                oldFolder = oldDir.absolutePath,
                newFolder = newDir.absolutePath,
            ).filterNot { it.name == "inside.txt" }
            val outcome = DownloadFolderMigrationService.moveUntrackedFilesBatch(
                oldFolder = oldDir.absolutePath,
                newFolder = newDir.absolutePath,
                extraFiles = collected,
                skipExistingConflicts = true,
            )
            assertEquals(2, outcome.movedCount)
            assertEquals(1, outcome.skippedCount)
            assertTrue(outcome.failedItems.isEmpty())

            assertFalse(extraRoot.exists())
            assertFalse(subDoc.exists())
            assertTrue(newDir.resolve("readme.txt").isFile)
            assertEquals("pdf-data", newDir.resolve("Documents/report.pdf").readText())
            // 冲突文件应保留原样不被覆盖
            assertTrue(conflictSrc.exists())
            assertEquals("keep-existing", File(conflictDst.absolutePath).readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
