package com.abdownloadmanager.github

import ir.amirab.util.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class Asset(
    @SerialName("name")
    val name: String,
    @SerialName("browser_download_url")
    val downloadLink: String,
)

@Serializable
data class Release(
    @SerialName("tag_name")
    val version: String,
    @SerialName("body")
    val body: String? = null,
    @SerialName("assets")
    val assets: List<Asset> = emptyList(),
    @SerialName("draft")
    val draft: Boolean = false,
    @SerialName("prerelease")
    val prerelease: Boolean = false,
    @SerialName("html_url")
    val htmlUrl: String = "",
)

class GithubApi(
    private val owner: String,
    private val repo: String,
    clientProvider: () -> OkHttpClient,
) {
    constructor(
        owner: String,
        repo: String,
        client: OkHttpClient,
    ) : this(
        owner = owner,
        repo = repo,
        clientProvider = { client },
    )

    // 按需懒加载 OkHttpClient，避免构造 UpdateChecker/UpdateComponent 时在 EDT 上同步触发 SSL/cacerts 初始化
    private val client: OkHttpClient by lazy(clientProvider)

    val json = Json {
        ignoreUnknownKeys = true
    }

    private suspend fun getClientOnIo(): OkHttpClient {
        return withContext(Dispatchers.IO) { client }
    }

    suspend fun getLatestReleases(): Release {
        return getLatestReleaseOrNull()
            ?: error("No latest stable release found (404)")
    }

    suspend fun getLatestReleaseOrNull(): Release? {
        val response = getClientOnIo().newCall(
            Request.Builder()
                .header("Accept", "application/vnd.github+json")
                .url("https://api.github.com/repos/${owner}/${repo}/releases/latest")
                .build()
        ).await()
        response.use {
            if (response.code == 404) {
                return null
            }
            if (!response.isSuccessful) {
                error("GitHub API error (${response.code}): ${response.message}")
            }
            val bodyText = requireNotNull(response.body) {
                "response.body is null"
            }.string()
            return json.decodeFromString<Release>(bodyText)
        }
    }

    suspend fun getReleases(perPage: Int = 20): List<Release> {
        val response = getClientOnIo().newCall(
            Request.Builder()
                .header("Accept", "application/vnd.github+json")
                .url("https://api.github.com/repos/${owner}/${repo}/releases?per_page=$perPage")
                .build()
        ).await()
        response.use {
            if (!response.isSuccessful) {
                error("GitHub API error (${response.code}): ${response.message}")
            }
            val bodyText = requireNotNull(response.body) {
                "response.body is null"
            }.string()
            return json.decodeFromString<List<Release>>(bodyText)
        }
    }
}
