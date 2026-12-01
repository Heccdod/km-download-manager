package com.abdownloadmanager.shared.util.category

import com.abdownloadmanager.shared.util.ui.IMyIcons
import ir.amirab.util.compose.IconSource
import java.io.File
import kotlin.concurrent.Volatile

class DefaultCategories(
    private val icons: IMyIcons,
    private val getDefaultDownloadFolder: () -> String,
) {
    private class CachedSnapshot(
        val folder: String,
        val categories: List<Category>,
        val extToCategory: Map<String, Category>,
    )

    @Volatile
    private var snapshot: CachedSnapshot? = null

    private fun getSnapshot(): CachedSnapshot {
        val folder = getDefaultDownloadFolder()
        val cached = snapshot
        if (cached != null && cached.folder == folder) {
            return cached
        }
        val categories = buildDefaultCategories(folder)
        val extMap = buildMap<String, Category> {
            categories.forEach { category ->
                category.acceptedFileTypes.forEach { ext ->
                    putIfAbsent(ext.lowercase(), category)
                }
            }
        }
        val next = CachedSnapshot(folder, categories, extMap)
        snapshot = next
        return next
    }

    fun getCategoryOfFileName(name: String): Category? {
        val snap = getSnapshot()
        val dotIdx = name.lastIndexOf('.')
        if (dotIdx < 0 || dotIdx == name.lastIndex) return null
        val ext = name.substring(dotIdx + 1).lowercase()
        return snap.extToCategory[ext]
    }

    fun getDefaultCategories(): List<Category> {
        return getSnapshot().categories
    }

    private fun buildDefaultCategories(defaultFolder: String): List<Category> {
        fun IconSource.toUri(): String {
            return requireNotNull(uri) {
                "It seems that we use an icon that does not have uri"
            }
        }

        fun relative(path: String): String {
            return File(defaultFolder, path).path
        }

        val compressed = Category(
            id = 0,
            name = "Compressed",
            path = relative("Compressed"),
            icon = icons.zipFile.toUri(),
            acceptedFileTypes = listOf(
                "zip",
                "rar",
                "7z",
                "tar",
                "gz",
                "bz2",
                "xz",
                "iso",
                "dmg",
                "tgz",
            ),
        )

        val programs = Category(
            id = 1,
            name = "Programs",
            path = relative("Programs"),
            icon = icons.applicationFile.toUri(),
            acceptedFileTypes = listOf(
                "apk",
                "exe",
                "msi",
                "bat",
                "sh",
                "jar",
                "app",
                "deb",
                "rpm",
                "bin",
            ),
        )
        val videos = Category(
            id = 2,
            name = "Videos",
            path = relative("Videos"),
            icon = icons.videoFile.toUri(),
            acceptedFileTypes = listOf(
                "mp4",
                "avi",
                "mkv",
                "mov",
                "wmv",
                "flv",
                "webm",
                "m4v",
                "3gp",
                "mpeg",
                "ts",
            ),
        )

        val music = Category(
            id = 3,
            name = "Music",
            path = relative("Music"),
            icon = icons.musicFile.toUri(),
            acceptedFileTypes = listOf(
                "mp3",
                "wav",
                "aac",
                "flac",
                "ogg",
                "aiff",
                "wma",
                "m4a",
            ),
        )

        val pictures = Category(
            id = 4,
            name = "Pictures",
            path = relative("Pictures"),
            icon = icons.pictureFile.toUri(),
            acceptedFileTypes = listOf(
                "jpg",
                "jpeg",
                "png",
                "gif",
                "bmp",
                "tiff",
                "tif",
                "svg",
                "webp",
                "heic",
                "ico",
                "raw",
                "psd",
            ),
        )
        val documents = Category(
            id = 5,
            name = "Documents",
            path = relative("Documents"),
            icon = icons.documentFile.toUri(),
            acceptedFileTypes = listOf(
                "doc",
                "docx",
                "pdf",
                "txt",
                "rtf",
                "odt",
                "xls",
                "xlsx",
                "ppt",
                "pptx",
                "csv",
                "epub",
                "pages",
            ),
        )
        return listOf(
            compressed,
            programs,
            videos,
            music,
            pictures,
            documents,
        )
    }

    fun isDefault(categories: List<Category>): Boolean {
        return getDefaultCategories() == categories.map {
            it.copy(items = emptyList())
        }
    }
}
