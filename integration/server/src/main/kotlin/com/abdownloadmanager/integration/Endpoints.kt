package com.abdownloadmanager.integration

import com.abdownloadmanager.integration.model.AddDownloadsFromIntegration
import com.abdownloadmanager.integration.model.ApiQueueModel
import com.abdownloadmanager.integration.model.NewDownloadTask
import com.abdownloadmanager.integration.model.SyncConfigResponse
import com.abdownloadmanager.integration.model.UpdateExtensionSyncRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.apikey.apiKey
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private data class AppPrincipal(val key: String)

private const val AuthOptional = "auth-optional"
private const val AuthRequired = "auth-required"
private const val ClientHeaderName = "X-KMDM-Client"
private const val BrowserExtensionClientId = "browser-extension"

private val ALLOWED_EXTENSION_ORIGIN_PREFIXES = listOf(
    "chrome-extension://",
    "moz-extension://",
    "edge-extension://",
    "safari-web-extension://",
)

private fun isLoopbackHostHeader(hostHeader: String?): Boolean {
    if (hostHeader.isNullOrBlank()) return true
    val trimmed = hostHeader.trim().lowercase()
    val hostOnly = if (trimmed.startsWith("[")) {
        trimmed.substringBefore("]") + "]"
    } else {
        trimmed.substringBefore(":")
    }
    return hostOnly == "127.0.0.1" || hostOnly == "localhost" || hostOnly == "[::1]"
}

private fun isAllowedOrigin(origin: String): Boolean {
    val lower = origin.trim().lowercase()
    return ALLOWED_EXTENSION_ORIGIN_PREFIXES.any { lower.startsWith(it) }
}

internal fun Application.setupRouting(
    json: Json,
    integrationHandler: IntegrationHandler,
    settings: IntegrationSettings,
) {
    intercept(ApplicationCallPipeline.Plugins) {
        val headers = call.request.headers
        if (!isLoopbackHostHeader(headers[HttpHeaders.Host])) {
            call.respondText("Forbidden host", status = HttpStatusCode.Forbidden)
            finish()
            return@intercept
        }
        val origin = headers[HttpHeaders.Origin]
        val hasTrustedExtensionOrigin = origin != null && isAllowedOrigin(origin)
        if (origin != null && !hasTrustedExtensionOrigin) {
            call.respondText("Forbidden origin", status = HttpStatusCode.Forbidden)
            finish()
            return@intercept
        }
        val hasTrustedClientHeader = headers[ClientHeaderName] == BrowserExtensionClientId
        val secFetchSite = headers["Sec-Fetch-Site"]?.trim()?.lowercase()
        if (secFetchSite != null && secFetchSite != "none") {
            // 浏览器扩展向 127.0.0.1 发起 fetch 时会携带 Sec-Fetch-Site: cross-site；
            // 服务端不返回 CORS 放行头，普通网页无法伪造扩展 Origin 或自定义客户端请求头，
            // 因此仅放行已过扩展 Origin 白名单或无 Origin 且带合法客户端标识头的跨站请求。
            val allowExtensionCrossSite = secFetchSite == "cross-site" &&
                (hasTrustedExtensionOrigin || (origin == null && hasTrustedClientHeader))
            if (!allowExtensionCrossSite) {
                call.respondText("Forbidden cross-site request", status = HttpStatusCode.Forbidden)
                finish()
                return@intercept
            }
        }
        val method = call.request.local.method
        val path = call.request.local.uri.substringBefore('?')
        val isFromBrowserContext = origin != null || headers["Sec-Fetch-Mode"] != null || secFetchSite != null
        val isWriteMethod = method == HttpMethod.Post || method == HttpMethod.Put
        if (isWriteMethod && path != "/ping") {
            val ct = headers[HttpHeaders.ContentType]?.trim()?.lowercase()
            if (ct != null && !ct.startsWith("application/json")) {
                call.respondText("Unsupported content type", status = HttpStatusCode.Forbidden)
                finish()
                return@intercept
            }
            if (isFromBrowserContext && !hasTrustedClientHeader) {
                call.respondText("Missing trusted client header", status = HttpStatusCode.Forbidden)
                finish()
                return@intercept
            }
        }
        if (path == "/sync/config" && isFromBrowserContext && !hasTrustedClientHeader) {
            call.respondText("Missing trusted client header", status = HttpStatusCode.Forbidden)
            finish()
            return@intercept
        }
    }
    val apiKey = settings.apiKey
    install(Authentication) {
        apiKey(AuthOptional) {
            validate { receivedKey ->
                if (receivedKey == apiKey) {
                    AppPrincipal(receivedKey)
                } else null
            }
            skipWhen {
                !settings.apiKeyEnforced
            }
        }
        apiKey(AuthRequired) {
            validate { receivedKey ->
                if (receivedKey == apiKey) {
                    AppPrincipal(receivedKey)
                } else null
            }
        }
    }
    routing {
        authenticate(AuthOptional) {
            post("/add") {
                val itemsToAdd = kotlin.runCatching {
                    val message = call.receiveText()
                    AddDownloadsFromIntegration.createFromRequest(
                        json = json,
                        jsonData = message
                    )
                }
                itemsToAdd.onFailure { it.printStackTrace() }
                itemsToAdd.getOrThrow().let { newImportRequest ->
                    integrationHandler.addDownloadByGui(
                        AddDownloadsFromIntegration(
                            newImportRequest.items,
                            newImportRequest.options,
                        )
                    )
                }
                call.respondText("OK")
            }
            get("/queues") {
                val queues = integrationHandler.listQueues()
                val jsonResponse = json.encodeToString(ListSerializer(ApiQueueModel.serializer()), queues)
                call.respondText(jsonResponse)
            }
            post("/ping") {
                call.respondText("pong")
            }
            get("/sync/config") {
                val syncConfig = integrationHandler.getSyncConfig()
                val jsonResponse = json.encodeToString(SyncConfigResponse.serializer(), syncConfig)
                call.respondText(jsonResponse, ContentType.Application.Json)
            }
            put("/sync/config") {
                val body = call.receiveText()
                val req = kotlin.runCatching {
                    json.decodeFromString(UpdateExtensionSyncRequest.serializer(), body)
                }.getOrElse {
                    call.respondText(
                        "Invalid sync request payload",
                        status = HttpStatusCode.BadRequest,
                    )
                    return@put
                }
                val result = integrationHandler.updateSyncConfig(req)
                val status = if (result.conflict) HttpStatusCode.Conflict else HttpStatusCode.OK
                val jsonResponse = json.encodeToString(SyncConfigResponse.serializer(), result.response)
                call.respondText(
                    text = jsonResponse,
                    contentType = ContentType.Application.Json,
                    status = status,
                )
            }
        }
        authenticate(AuthRequired) {
            post("/start-headless-download") {
                val itemsToAdd = kotlin.runCatching {
                    val message = call.receiveText()
                    json.decodeFromString<NewDownloadTask>(message)
                }
                itemsToAdd.onFailure { it.printStackTrace() }
                integrationHandler.addDownload(itemsToAdd.getOrThrow())
                call.respondText("OK")
            }
        }
    }
}
