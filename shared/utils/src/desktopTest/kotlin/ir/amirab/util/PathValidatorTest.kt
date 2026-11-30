package ir.amirab.util

import ir.amirab.util.osfileutil.FileUtils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PathValidatorTest {
    @Test
    fun windowsRelativeAndMalformedPathsAreRejected() {
        val invalidPaths = listOf(
            "",
            "   ",
            "D:",
            "D:E\\downloads\\ABDM",
            "E:downloads\\ABDM",
            "\\E\\downloads\\ABDM",
            "/E/downloads/ABDM",
            "E\\downloads",
            "D:\\downloads\\E:\\downloads\\ABDM",
            "E:\\bad*dir",
            "E:\\bad?dir",
            "E:\\bad<dir>",
        )
        for (path in invalidPaths) {
            assertFalse(
                PathValidator.isStrictAbsolutePath(path, isWindows = true),
                "Expected invalid Windows path to be rejected: '$path'"
            )
            assertNull(
                PathValidator.normalizeAbsolutePath(path, isWindows = true),
                "Expected normalizeAbsolutePath to return null for: '$path'"
            )
            if (PathValidator.isWindowsPlatform()) {
                assertFalse(
                    FileUtils.canWriteInThisFolder(path),
                    "Expected FileUtils.canWriteInThisFolder to reject: '$path'"
                )
            }
        }
    }

    @Test
    fun windowsValidAbsolutePathsAreAcceptedAndNormalized() {
        val validPaths = listOf(
            "E:\\downloads\\ABDM",
            "E:/downloads/KMDM",
            "C:\\Users\\test\\KMDM",
            "\\\\server\\share\\downloads",
        )
        for (path in validPaths) {
            assertTrue(
                PathValidator.isStrictAbsolutePath(path, isWindows = true),
                "Expected valid Windows path to be accepted: '$path'"
            )
        }
        if (PathValidator.isWindowsPlatform()) {
            assertEquals(
                "E:\\downloads\\KMDM",
                PathValidator.normalizeAbsolutePath("  E:/downloads/foo/../KMDM/  ", isWindows = true)
            )
            val systemDrive = System.getenv("SystemDrive") ?: "C:"
            assertTrue(FileUtils.canWriteInThisFolder("$systemDrive\\KMDM_NonExistent_Test_Folder"))
        }
    }
}
