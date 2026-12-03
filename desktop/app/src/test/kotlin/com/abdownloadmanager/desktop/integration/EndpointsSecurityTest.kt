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
        } finally {
            integration.disable()
            scope.cancel()
        }
    }
}
