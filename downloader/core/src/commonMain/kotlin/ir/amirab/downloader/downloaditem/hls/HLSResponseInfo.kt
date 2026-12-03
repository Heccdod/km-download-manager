package ir.amirab.downloader.downloaditem.hls

import io.lindstrom.m3u8.model.KeyMethod
import io.lindstrom.m3u8.model.MasterPlaylist
import io.lindstrom.m3u8.model.MediaPlaylist
import io.lindstrom.m3u8.parser.MasterPlaylistParser
import io.lindstrom.m3u8.parser.MediaPlaylistParser
import io.lindstrom.m3u8.parser.ParsingMode
import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.utils.FileNameUtil
import ir.amirab.util.HttpUrlUtils
import okio.buffer
import java.io.IOException

data class HLSResponseInfo(
    val httpResponseInfo: HttpResponseInfo,
    val hlsManifest: MediaPlaylist,
    val resolvedPlaylistUrl: String = httpResponseInfo.requestUrl,
) : IResponseInfo {
    val name: String?
        get() = httpResponseInfo.fileName
    val duration = hlsManifest.mediaSegments()
        .sumOf { it.duration() }
        .takeIf { it > 0 }

    val suggestedExtension: String by lazy {
        val segments = hlsManifest.mediaSegments()
        val hasInitMap = segments.any { it.segmentMap().isPresent }
        val firstExt = segments.firstOrNull()?.let { seg ->
            HttpUrlUtils.createURL(resolvedPlaylistUrl)
                .resolve(seg.uri())
                ?.toString()
                ?.let(HttpUrlUtils::extractNameFromLink)
                ?.let(FileNameUtil::getExtensionOrNull)
                ?.lowercase()
        }
        when {
            hasInitMap -> "mp4"
            firstExt in setOf("mp4", "m4s", "m4v") -> "mp4"
            firstExt in setOf("m4a", "aac") -> firstExt!!
            firstExt == "ts" -> "ts"
            else -> "ts"
        }
    }

    override val isSuccessFul: Boolean
        get() = httpResponseInfo.isSuccessFul
    override val requiresAuth: Boolean
        get() = httpResponseInfo.requireBasicAuth
    override val requireBasicAuth: Boolean
        get() = httpResponseInfo.requireBasicAuth
    override val isWebPage: Boolean
        get() = httpResponseInfo.isWebPage
    override val resumeSupport: Boolean
        get() = true
    override val unsuccessFullException: Throwable?
        get() = httpResponseInfo.unsuccessFullException

    companion object {
        /**
         * 请求并解析 HLS 清单：若服务端返回 Master Playlist，则自动选择最高带宽 Variant 携带同凭据二次请求 Media Playlist。
         */
        suspend fun fetchResolvedPlaylist(
            client: HttpDownloaderClient,
            credentials: IHttpBasedDownloadCredentials,
            maxMasterDepth: Int = 2,
        ): HLSResponseInfo {
            var currentCreds = credentials
            repeat(maxMasterDepth) {
                val (responseInfo, data) = client.connect(currentCreds, null, null).use { conn ->
                    expectSuccess(conn)
                    val text = conn.source.buffer().use { it.readUtf8() }
                    conn.responseInfo to text
                }
                if (looksLikeMasterPlaylist(data)) {
                    val master = try {
                        MasterPlaylistParser(ParsingMode.LENIENT).readPlaylist(data)
                    } catch (e: Exception) {
                        throw BadHLSResponseException("can't parse HLS master playlist", e)
                    }
                    val bestVariant = selectBestVariant(master)
                        ?: throw UnsupportedOperationException("master playlist has no variants")
                    val resolvedUri = HttpUrlUtils.createURL(responseInfo.requestUrl)
                        .resolve(bestVariant.uri())
                        ?.toString()
                        ?: throw BadHLSResponseException("invalid variant URI: ${bestVariant.uri()}")
                    val sameOrigin = runCatching {
                        val a = java.net.URI(responseInfo.requestUrl)
                        val b = java.net.URI(resolvedUri)
                        a.scheme.equals(b.scheme, ignoreCase = true) &&
                            a.host.equals(b.host, ignoreCase = true) &&
                            a.port == b.port
                    }.getOrDefault(false)
                    currentCreds = HttpDownloadCredentials(
                        link = resolvedUri,
                        headers = if (sameOrigin) currentCreds.headers else null,
                        username = if (sameOrigin) currentCreds.username else null,
                        password = if (sameOrigin) currentCreds.password else null,
                        downloadPage = currentCreds.downloadPage,
                        userAgent = currentCreds.userAgent,
                    )
                } else {
                    return fromPlaylistText(responseInfo, data)
                }
            }
            throw BadHLSResponseException("too many nested HLS master playlists")
        }

        fun fromConnection(connection: Connection<HttpResponseInfo>): HLSResponseInfo {
            expectSuccess(connection)
            val data = connection.source.buffer().use { it.readUtf8() }
            return fromPlaylistText(connection.responseInfo, data)
        }

        internal fun fromPlaylistText(
            httpResponseInfo: HttpResponseInfo,
            data: String,
        ): HLSResponseInfo {
            val playlist = try {
                parseHLSAsMediaPlaylist(data)
            } catch (e: Exception) {
                throw BadHLSResponseException("can't parse HLS playlist", e)
            }
            val mediaSegments = playlist.mediaSegments()
            if (mediaSegments.isEmpty()) {
                throw UnsupportedOperationException("playlist has no segments")
            }
            val unsupportedKeyMethod = findUnsupportedKeyMethod(playlist)
            if (unsupportedKeyMethod != null) {
                throw UnsupportedOperationException(
                    "HLS encryption method '$unsupportedKeyMethod' is not supported"
                )
            }
            return HLSResponseInfo(
                httpResponseInfo = httpResponseInfo,
                hlsManifest = playlist,
                resolvedPlaylistUrl = httpResponseInfo.requestUrl,
            )
        }

        internal fun looksLikeMasterPlaylist(data: String): Boolean {
            return data.contains("#EXT-X-STREAM-INF") && !data.contains("#EXTINF:")
        }

        internal fun selectBestVariant(master: MasterPlaylist): io.lindstrom.m3u8.model.Variant? {
            return master.variants().maxByOrNull { it.bandwidth() }
        }

        private fun parseHLSAsMediaPlaylist(data: String): MediaPlaylist {
            val playlistParser = MediaPlaylistParser(ParsingMode.LENIENT)
            return playlistParser.readPlaylist(data)
        }

        private val HALS_POSSIBLE_HEADERS = listOf(
            "application/x-mpegurl",
            "application/vnd.apple.mpegurl",
            "audio/mpegurl",
            "audio/x-mpegurl",
        )

        /**
         * if no hls content-size received we check this
         */
        private const val MAXIMUM_ALLOWED_SIZE = 2 * 1024 * 1024 // 2MiB
        private fun expectSuccess(connection: Connection<HttpResponseInfo>) {
            connection.responseInfo.expectSuccess()
            val hlsPossibleHeaders = HALS_POSSIBLE_HEADERS
            val contentType = connection.responseInfo.responseHeaders["content-type"]
            var error: String? = null
            if (contentType == null) {
                error = "no content type is provided"
            } else {
                val isHLSContentType = hlsPossibleHeaders.any { contentType.startsWith(it, ignoreCase = true) }
                if (!isHLSContentType) {
                    error = "content type is not hls compatible: $contentType"
                }
            }
            if (error != null) {
                val contentLength = connection.responseInfo.contentLength
                if (contentLength == null) {
                    error += ", and content length is unknown"
                } else {
                    if (contentLength > MAXIMUM_ALLOWED_SIZE) {
                        error += ", and returned content length is too big for hls playlist"
                    } else {
                        error = null
                    }
                }
            }
            if (error != null) {
                throw BadHLSResponseException(error)
            }
        }

        private fun findUnsupportedKeyMethod(playlist: MediaPlaylist): KeyMethod? {
            for (seg in playlist.mediaSegments()) {
                for (key in seg.segmentKeys()) {
                    if (key.method() != KeyMethod.NONE && key.method() != KeyMethod.AES_128) {
                        return key.method()
                    }
                }
            }
            return null
        }
    }
}

class BadHLSResponseException(
    message: String, cause: Throwable? = null
) : IOException(message, cause)
