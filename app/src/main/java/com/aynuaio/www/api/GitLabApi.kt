package com.aynuaio.www.api

import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.UpdateIntegrityPolicy
import com.google.gson.JsonParser
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class GitLabAsset(val name: String, val downloadUrl: String, val sizeBytes: Long, val sha256: String?)
data class GitLabRelease(val tagName: String, val body: String, val publishedAt: String, val apkAsset: GitLabAsset?)

object GitLabApi {
    private const val BASE = "https://gitlab.com/api/v4/projects/90585645"

    private val client = SharedHttpClient.base.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private fun request(path: String): Request =
        Request.Builder()
            .url("$BASE$path")
            .header("Accept", "application/json")
            .header("User-Agent", "aynu-aio-Android")
            .build()

    private suspend fun getJson(path: String): String? = withContext(Dispatchers.IO) {
        try {
            client.newCall(request(path)).executeCancellable { resp ->
                if (!resp.isSuccessful) {
                    AppLogger.w("GitLab API ${resp.code} $path")
                    return@executeCancellable null
                }
                resp.body?.string()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.w("GitLab API 请求失败 $path: ${e.message}")
            null
        }
    }

    /** 最新 Release；失败返回 null */
    suspend fun fetchLatestRelease(): GitLabRelease? {
        val json = getJson("/releases/permalink/latest") ?: return null
        return try {
            parseRelease(JsonParser.parseString(json).asJsonObject)
        } catch (e: Exception) {
            AppLogger.e("解析 GitLab release 失败", e)
            null
        }
    }


    private fun JsonObject.field(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

    internal fun parseRelease(o: JsonObject): GitLabRelease {
        val tag = o.field("tag_name").also { require(it.isNotBlank()) }
        val files = o.getAsJsonObject("assets")?.getAsJsonArray("links")?.mapNotNull { el ->
            val link = el.asJsonObject
            val url = listOf("direct_asset_url", "url").firstNotNullOfOrNull {
                val parsed = link.field(it).toHttpUrlOrNull() ?: return@firstNotNullOfOrNull null
                parsed.takeIf { u -> UpdateIntegrityPolicy.isTrustedUrl(u.toString()) }
            } ?: return@mapNotNull null
            val name = listOf(link.field("name"), url.pathSegments.last(),
                link.field("url").toHttpUrlOrNull()?.pathSegments?.last().orEmpty())
                .firstOrNull { it.endsWith(".apk", true) && '/' !in it && '\\' !in it }
                ?: return@mapNotNull null
            if (Regex("(?i)(x86|armeabi|debug)").containsMatchIn(name)) return@mapNotNull null
            val digest = UpdateIntegrityPolicy.normalizeSha256(link.field("digest"))
                ?: return@mapNotNull null
            val size = link.field("size").toLongOrNull() ?: return@mapNotNull null
            if (!UpdateIntegrityPolicy.isValidSize(size)) return@mapNotNull null
            GitLabAsset(name, url.toString(), size, digest)
        }.orEmpty()
        val apk = files.firstOrNull { it.name.contains("arm64", true) } ?: files.firstOrNull()
        return GitLabRelease(tag, o.field("description"), o.field("released_at").take(10), apk)
    }
}
