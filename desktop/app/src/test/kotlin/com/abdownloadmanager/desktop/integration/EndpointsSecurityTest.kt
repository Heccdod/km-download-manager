package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.integration.Integration
import com.abdownloadmanager.integration.IntegrationHandler
import com.abdownloadmanager.integration.IntegrationResult
import com.abdownloadmanager.integration.IntegrationSettings
import com.abdownloadmanager.integration.model.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class EndpointsSecurityTest {

    @Test
    fun `integration server enforces loopback host extension origin sec-fetch-site json and client header`(): Unit = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val scope = CoroutineScope(SupervisorJob())
        val addedCount = java.util.concurrent.atomic.AtomicInteger(0)

        val handler = object : IntegrationHandler {
            override suspend fun addDownloadByGui(request: AddDownloadsFromIntegration) {
                addedCount.incrementAndGet()
            }

            override fun listQueues(): List<ApiQueueModel> = listOf(ApiQueueModel(1L, "Main"))
            override suspend fun addDownload(task: NewDownloadTask): Long = 1L

            override fun getSyncConfig(): SyncConfigResponse {
                return SyncConfigResponse(
                    desktop = DesktopSyncState(appVersion = "1.0.0"),
                    extensionProfile = ExtensionSyncProfile(
                        siteRules = listOf(
                            SyncedSiteRule(
                                host = "secret.example.com",
                                username = "u",
                                password = null,
                                hasPassword = true,
                            )
                        )
                    ),
                    revision = 1L,
                )
            }
        }

        val integration = Integration(handler, scope, json, debugMode = false)
        integration.boot()
        integration.enable(IntegrationSettings(port = port, apiKeyEnforced = false, apiKey = null))

        try {
            withTimeout(5_000) {
                integration.integrationStatus.first { it is IntegrationResult.Success }
            }
            val client = OkHttpClient()
            val base = "http://127.0.0.1:$port"

            // 1. 恶意网页 Origin 访问 /sync/config 返回 403
            val evilSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "https://evil.example")
                .build()
            client.newCall(evilSyncReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // 2. 恶意网页跨站 Sec-Fetch-Site 或非回环 Host 访问 /add 返回 403
            val crossSiteAddReq = Request.Builder()
                .url("$base/add")
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(crossSiteAddReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            val formCsrfReq = Request.Builder()
                .url("$base/add")
                .post("[]".toRequestBody("text/plain".toMediaType()))
                .build()
            client.newCall(formCsrfReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            val dnsRebindReq = Request.Builder()
                .url("$base/ping")
                .header("Host", "rebind.evil.test:$port")
                .post("".toRequestBody(null))
                .build()
            client.newCall(dnsRebindReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }
            assertEquals(0, addedCount.get())

            // 3. 扩展 Origin 但缺少 X-KMDM-Client 返回 403
            val missingClientHeaderReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "chrome-extension://abcdefghijklmnop")
                .build()
            client.newCall(missingClientHeaderReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // 4. 合法扩展请求返回 200 且响应中不含明文密码
            val validExtReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "chrome-extension://abcdefghijklmnop")
                .header("X-KMDM-Client", "browser-extension")
                .build()
            client.newCall(validExtReq).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = resp.body.string()
                assertFalse(body.contains("\"password\":\""))
            }

            // 5. 合法 Chrome 扩展携带 Sec-Fetch-Site: cross-site 访问 GET /sync/config 与 POST /add 返回 200
            val chromeCrossSiteSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "chrome-extension://smoke-test")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .build()
            client.newCall(chromeCrossSiteSyncReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            val chromeCrossSiteAddReq = Request.Builder()
                .url("$base/add")
                .header("Origin", "chrome-extension://smoke-test")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(chromeCrossSiteAddReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(1, addedCount.get())

            // 6. 合法 Firefox 扩展携带 Sec-Fetch-Site: cross-site 访问 GET /sync/config 与 POST /add 返回 200
            val firefoxOrigin = "moz-extension://12345678-1234-1234-1234-123456789abc"
            val firefoxCrossSiteSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", firefoxOrigin)
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .build()
            client.newCall(firefoxCrossSiteSyncReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            val firefoxCrossSiteAddReq = Request.Builder()
                .url("$base/add")
                .header("Origin", firefoxOrigin)
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(firefoxCrossSiteAddReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(2, addedCount.get())

            // 7. 无 Origin + Sec-Fetch-Site: cross-site + 合法 X-KMDM-Client 返回 200
            val noOriginTrustedCrossSiteSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .build()
            client.newCall(noOriginTrustedCrossSiteSyncReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }

            val noOriginTrustedCrossSiteAddReq = Request.Builder()
                .url("$base/add")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(noOriginTrustedCrossSiteAddReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(3, addedCount.get())

            // 8. 无 Origin + Sec-Fetch-Site: cross-site 但缺少合法 X-KMDM-Client 返回 403
            val noOriginUntrustedCrossSiteSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Sec-Fetch-Site", "cross-site")
                .build()
            client.newCall(noOriginUntrustedCrossSiteSyncReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            val noOriginUntrustedCrossSiteAddReq = Request.Builder()
                .url("$base/add")
                .header("Sec-Fetch-Site", "cross-site")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(noOriginUntrustedCrossSiteAddReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // 9. 恶意网页 Origin + Sec-Fetch-Site: cross-site（无论是否附带自定义头）均返回 403
            val evilCrossSiteWithHeaderSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .build()
            client.newCall(evilCrossSiteWithHeaderSyncReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            val evilCrossSiteWithHeaderAddReq = Request.Builder()
                .url("$base/add")
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .header("X-KMDM-Client", "browser-extension")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(evilCrossSiteWithHeaderAddReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            val evilCrossSiteNoHeaderSyncReq = Request.Builder()
                .url("$base/sync/config")
                .header("Origin", "https://evil.example")
                .header("Sec-Fetch-Site", "cross-site")
                .build()
            client.newCall(evilCrossSiteNoHeaderSyncReq).execute().use { resp ->
                assertEquals(403, resp.code)
            }
            assertEquals(3, addedCount.get())

            // 10. CLI/本地直连（无 Origin 且无 Sec-Fetch-Site）不受影响
            val cliDirectAddReq = Request.Builder()
                .url("$base/add")
                .post("[]".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(cliDirectAddReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            assertEquals(4, addedCount.get())
        } finally {
            integration.disable()
            scope.cancel()
        }
    }
}
