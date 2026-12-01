package com.abdownloadmanager.desktop.perf

import com.abdownloadmanager.shared.util.category.DefaultCategories
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import ir.amirab.downloader.monitor.SpeedAtTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PerformanceOptimizationTest {

    @Test
    fun `default categories caches list per folder and matches extensions in O(1)`() {
        var currentFolder = "E:\\downloads\\ABDM"
        val categories = DefaultCategories(MyIcons) { currentFolder }

        val first = categories.getDefaultCategories()
        val second = categories.getDefaultCategories()
        assertSame(first, second, "Same download folder should reuse cached category list")

        // 大小写无关的 O(1) 分类查找
        assertEquals("Compressed", categories.getCategoryOfFileName("backup.ZIP")?.name)
        assertEquals("Videos", categories.getCategoryOfFileName("demo.MKV")?.name)
        assertEquals("Documents", categories.getCategoryOfFileName("manual.Pdf")?.name)
        assertEquals("Pictures", categories.getCategoryOfFileName("wallpaper.png")?.name)
        assertEquals("Programs", categories.getCategoryOfFileName("setup.EXE")?.name)
        assertEquals("Music", categories.getCategoryOfFileName("track.flac")?.name)
        assertNull(categories.getCategoryOfFileName("README"))
        assertNull(categories.getCategoryOfFileName("archive.unknown"))

        // 更改目录后缓存失效并刷新路径
        currentFolder = "E:\\downloads\\NewABDM"
        val third = categories.getDefaultCategories()
        assertNotSame(first, third)
        assertTrue(third.all { it.path.startsWith("E:\\downloads\\NewABDM") })
        assertTrue(categories.isDefault(third))
    }

    @Test
    fun `speed at time empty helper produces empty map`() {
        val empty = SpeedAtTime.empty()
        assertTrue(empty.speed.isEmpty())
    }
}
