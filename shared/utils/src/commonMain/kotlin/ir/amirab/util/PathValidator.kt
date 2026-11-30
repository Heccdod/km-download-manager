package ir.amirab.util

import ir.amirab.util.osfileutil.FileUtils
import java.io.File
import java.nio.file.Paths

object PathValidator {
    private val windowsDriveAbsoluteRegex = Regex("^[A-Za-z]:[\\\\/].*")
    private val windowsUncAbsoluteRegex = Regex("^\\\\\\\\[^\\\\/:*?\"<>|]+\\\\[^\\\\/:*?\"<>|]+.*")
    private val windowsInvalidChars = charArrayOf(':', '*', '?', '"', '<', '>', '|')

    fun isWindowsPlatform(): Boolean {
        return File.separatorChar == '\\' ||
            System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    }

    /**
     * 严格校验路径是否为合法的绝对路径，拦截盘符相对路径（如 D: 或 D:foo）、
     * 根相对路径（如 \foo）及包含非法字符的子段。
     */
    fun isStrictAbsolutePath(
        path: String,
        isWindows: Boolean = isWindowsPlatform(),
    ): Boolean {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed.indexOf('\u0000') >= 0) {
            return false
        }
        if (isWindows) {
            val remainder = when {
                windowsDriveAbsoluteRegex.matches(trimmed) -> trimmed.substring(3)
                windowsUncAbsoluteRegex.matches(trimmed) -> {
                    val afterPrefix = trimmed.substring(2)
                    val firstSep = afterPrefix.indexOfAny(charArrayOf('\\', '/'))
                    if (firstSep < 0) return false
                    val secondSep = afterPrefix.indexOfAny(charArrayOf('\\', '/'), startIndex = firstSep + 1)
                    if (secondSep < 0) "" else afterPrefix.substring(secondSep + 1)
                }
                else -> return false
            }
            val segments = remainder.split('\\', '/')
            for (segment in segments) {
                if (segment.isEmpty()) continue
                if (segment.any { ch -> ch.code < 32 || ch in windowsInvalidChars }) {
                    return false
                }
            }
            if (isWindowsPlatform()) {
                return runCatching {
                    val nioPath = Paths.get(trimmed)
                    nioPath.isAbsolute
                }.getOrElse { false }
            }
            return true
        } else {
            if (!trimmed.startsWith("/")) {
                return false
            }
            return runCatching {
                val nioPath = Paths.get(trimmed)
                nioPath.isAbsolute
            }.getOrElse { false }
        }
    }

    fun normalizeAbsolutePath(
        path: String,
        isWindows: Boolean = isWindowsPlatform(),
    ): String? {
        if (!isStrictAbsolutePath(path, isWindows = isWindows)) {
            return null
        }
        val trimmed = path.trim()
        return runCatching {
            Paths.get(trimmed).toAbsolutePath().normalize().toString()
        }.getOrNull()
    }

    fun canWriteToThisPath(path: String): Boolean {
        return FileUtils.canWriteInThisFolder(path)
    }

    fun isValidPath(path: String): Boolean {
        if (!isStrictAbsolutePath(path)) return false
        return runCatching {
            File(path.trim()).canonicalFile
            true
        }.getOrElse { false }
    }
}
