package ir.amirab.downloader.destination

import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import ir.amirab.downloader.utils.speedlimiter.OkioCustomizedThrottler
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.buffer
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConcurrentDestWriterAndThrottlerTest {

    @Test
    fun concurrentFileChannelWritesWithBufferingAndFlushPreserveAllBytes() = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_dest_test_").toFile()
        try {
            val outFile = File(tempDir, "concurrent_output.bin")
            val totalSize = 4_200_000L // 8 * 525_000 bytes (crosses 512 KiB buffer boundary + remainder)
            val partCount = 8
            val partSize = totalSize / partCount

            val emptyFileCreator = EmptyFileCreator(
                diskStat = object : IDiskStat {
                    override fun getRemainingSpace(path: File): Long = 100_000_000L
                },
                useSparseFile = { true }
            )
            val destination = SimpleDownloadDestination(
                file = outFile,
                appendExtensionToIncompleteDownloads = true,
                downloadId = 101L,
                emptyFileCreator = emptyFileCreator,
            )
            destination.outputSize = totalSize
            destination.prepareFile {}

            val parts = (0 until partCount).map { idx ->
                val from = idx * partSize
                val to = from + partSize - 1
                RangedPart(from = from, to = to, current = from)
            }

            val executor = Executors.newFixedThreadPool(partCount)
            try {
                val tasks = parts.map { part ->
                    Callable {
                        val writer = destination.getWriterFor(part)
                        writer.use { w ->
                            var pos = part.from
                            val end = part.to!!
                            val chunkSize = 65_536
                            var chunkIndex = 0
                            while (pos <= end) {
                                val len = min(chunkSize.toLong(), end - pos + 1).toInt()
                                val bytes = ByteArray(len) { i ->
                                    val globalOffset = pos + i
                                    ((globalOffset * 31L + 7L) and 0xFFL).toByte()
                                }
                                val buf = Buffer().write(bytes)
                                w.write(buf, len.toLong())
                                pos += len
                                chunkIndex++
                                if (chunkIndex % 3 == 0) {
                                    destination.flush()
                                }
                            }
                        }
                    }
                }
                executor.invokeAll(tasks).forEach { it.get() }
            } finally {
                executor.shutdownNow()
            }

            parts.forEach { destination.onPartCancelled(it) }
            destination.onAllPartsCompleted()

            assertTrue(outFile.exists(), "Output file should exist after completion")
            assertEquals(totalSize, outFile.length(), "Output file length mismatch")

            val actual = outFile.readBytes()
            for (i in actual.indices) {
                val expected = ((i.toLong() * 31L + 7L) and 0xFFL).toByte()
                assertEquals(expected, actual[i], "Byte mismatch at offset $i")
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun throttlerZeroFastPathAndNonZeroLimitWork() {
        val throttler = OkioCustomizedThrottler()
        assertEquals(65_536L, throttler.take(65_536L))

        val payload = ByteArray(1_048_576) { (it and 0x7F).toByte() }
        val throttledSource = throttler.source(Buffer().write(payload)).buffer()
        val readBack = throttledSource.readByteArray()
        assertEquals(payload.size, readBack.size)
        assertTrue(payload.contentEquals(readBack))

        throttler.bytesPerSecond(512 * 1024L)
        val limited = throttler.take(64 * 1024L)
        assertTrue(limited > 0L && limited <= 64 * 1024L)
    }
}
