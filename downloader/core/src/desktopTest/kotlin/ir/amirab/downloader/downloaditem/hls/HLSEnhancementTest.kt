package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.part.MediaSegment
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.buffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HLSEnhancementTest {

    private class FakeHlsHttpClient(
        private val routes: Map<String, Pair<Map<String, String>, ByteArray>>,
    ) : HttpDownloaderClient() {
        val capturedCredentials = mutableListOf<IHttpBasedDownloadCredentials>()

        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo = error("not used")

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            capturedCredentials.add(credentials)
            val (headers, body) = routes[credentials.link]
                ?: error("Unexpected URL: ${credentials.link}")
            val buffer = Buffer().write(body)
            val info = HttpResponseInfo(
                statusCode = 200,
                message = "OK",
                requestUrl = credentials.link,
                requestHeaders = credentials.headers ?: emptyMap(),
                responseHeaders = headers,
            )
            return Connection(buffer, body.size.toLong(), info)
        }
    }

    @Test
    fun masterPlaylistSelectsHighestBandwidthAndForwardsAntiHotlinkHeaders() = runBlocking {
        val masterM3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
            high/index.m3u8
        """.trimIndent().encodeToByteArray()
        val highM3u8 = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg1.m4s
        """.trimIndent().encodeToByteArray()

        val client = FakeHlsHttpClient(
            mapOf(
                "https://cdn.video.test/master.m3u8" to (
                    mapOf("content-type" to "application/vnd.apple.mpegurl; charset=utf-8") to masterM3u8
                ),
                "https://cdn.video.test/high/index.m3u8" to (
                    mapOf("content-type" to "application/x-mpegURL") to highM3u8
                ),
            )
        )
        val creds = HLSDownloadCredentials(
            link = "https://cdn.video.test/master.m3u8",
            headers = mapOf("Referer" to "https://player.test/watch"),
            userAgent = "CustomUA/1.0",
        )
        val resolved = HLSResponseInfo.fetchResolvedPlaylist(client, creds)
        assertEquals("https://cdn.video.test/high/index.m3u8", resolved.resolvedPlaylistUrl)
        assertEquals("mp4", resolved.suggestedExtension)
        assertEquals(2, client.capturedCredentials.size)
        assertEquals("https://player.test/watch", client.capturedCredentials[1].headers?.get("Referer"))
        assertEquals("CustomUA/1.0", client.capturedCredentials[1].userAgent)
    }

    @Test
    fun aes128CbcDecryptAndPartDownloaderForwardsCredentials() = runBlocking {
        val key = ByteArray(16) { (it + 1).toByte() }
        val iv = computeHlsIv(null, 5L)
        val plainBytes = "Hello Encrypted fMP4 Video Payload!".encodeToByteArray()

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }
        val encryptedBytes = cipher.doFinal(plainBytes)

        val client = FakeHlsHttpClient(
            mapOf(
                "https://cdn.video.test/seg5.m4s" to (
                    mapOf("content-type" to "video/mp4") to encryptedBytes
                ),
            )
        )
        val seg = MediaSegment(
            segmentIndex = 5L,
            link = "seg5.m4s",
            duration = 4.0,
            keyUri = "https://cdn.video.test/key.bin",
            keyIvHex = null,
        )
        val parent = HttpDownloadCredentials(
            link = "https://cdn.video.test/playlist.m3u8",
            headers = mapOf("Cookie" to "sid=xyz", "Referer" to "https://player.test/"),
            username = "alice",
            password = "secret",
            userAgent = "TestAgent/2.0",
        )
        val partDownloader = HLSPartDownloader(
            part = seg,
            getDestWriter = { DestWriter(0L, java.io.File("unused"), 0L) },
            baseURL = "https://cdn.video.test/playlist.m3u8",
            client = client,
            speedLimiters = emptyList(),
            parentCredentials = parent,
            fetchAes128Key = { key },
        )
        val conn = partDownloader.connectAndVerify()
        val decoded = conn.use { it.source.buffer().readByteArray() }
        assertContentEquals(plainBytes, decoded)

        assertTrue(client.capturedCredentials.isNotEmpty())
        val reqCreds = client.capturedCredentials.first()
        assertEquals("sid=xyz", reqCreds.headers?.get("Cookie"))
        assertEquals("https://player.test/", reqCreds.headers?.get("Referer"))
        assertEquals("alice", reqCreds.username)
        assertEquals("secret", reqCreds.password)
        assertEquals("TestAgent/2.0", reqCreds.userAgent)
    }
}
