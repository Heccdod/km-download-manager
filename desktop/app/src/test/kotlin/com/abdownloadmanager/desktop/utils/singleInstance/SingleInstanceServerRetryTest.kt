package com.abdownloadmanager.desktop.utils.singleInstance

import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class SingleInstanceServerRetryTest {

    @Test
    fun `getIPCService succeeds when app port appears after short startup delay`() {
        val tempDir = Files.createTempDirectory("kmdm-single-instance-retry")
        val portFile = tempDir.resolve("app.port").toFile()
        val writerThread = thread(isDaemon = true, name = "test-delayed-port-writer") {
            Thread.sleep(200L)
            portFile.writeText("18567")
        }
        try {
            val server = SingleInstanceServer(portFile.toOkioPath())
            server.singleInstanceService().use { closeable ->
                assertNotNull(closeable.service)
            }
        } finally {
            writerThread.join(1_000L)
            portFile.delete()
            tempDir.toFile().delete()
        }
    }

    @Test
    fun `getIPCService retries when app port file is initially empty`() {
        val tempDir = Files.createTempDirectory("kmdm-single-instance-empty")
        val portFile = tempDir.resolve("app.port").toFile().apply {
            writeText("")
        }
        val writerThread = thread(isDaemon = true, name = "test-empty-port-writer") {
            Thread.sleep(200L)
            portFile.writeText("18568")
        }
        try {
            val server = SingleInstanceServer(portFile.toOkioPath())
            server.singleInstanceService().use { closeable ->
                assertNotNull(closeable.service)
            }
        } finally {
            writerThread.join(1_000L)
            portFile.delete()
            tempDir.toFile().delete()
        }
    }

    @Test
    fun `getIPCService throws ServerNotExist when app port never appears`() {
        val tempDir = Files.createTempDirectory("kmdm-single-instance-missing")
        val portFile = tempDir.resolve("app.port").toFile()
        try {
            val server = SingleInstanceServer(portFile.toOkioPath())
            assertFailsWith<ServerNotExist> {
                server.singleInstanceService()
            }
        } finally {
            portFile.delete()
            tempDir.toFile().delete()
        }
    }
}
