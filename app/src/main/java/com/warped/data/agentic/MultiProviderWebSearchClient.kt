package com.warped.data.agentic

import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.GroundingBudget
import com.warped.data.grounding.WebContextSanitizer
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.GroundedSourceStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Multi-provider web search router supporting:
 * 1. DuckDuckGo (default, keyless)
 * 2. Self-hosted SearXNG JSON API (`/search?q=...&format=json`)
 * 3. Brave Search API (`api.search.brave.com/res/v1/web/search`)
 *
 * Automatically falls back to DuckDuckGo if a custom provider is unconfigured or fails.
 * Sanitizes untrusted snippets through [WebContextSanitizer] and propagates [CancellationException].
 */
@Singleton
class MultiProviderWebSearchClient @Inject constructor(
    private val ddg: DuckDuckGoSearchRepository,
    private val prefs: AdvancedPreferences,
) {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun search(query: String, contextSize: Int): LocalToolLoop.ToolCallOutcome {
        val provider = try {
            prefs.webSearchProvider.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "ddg"
        }
        when (provider) {
            "searxng" -> {
                val baseUrl = try {
                    prefs.searxngBaseUrl.first().trim().trimEnd('/')
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
                    val searxResult = searchSearxng(baseUrl, query, contextSize)
                    if (searxResult != null) return searxResult
                    Timber.w("MultiSearch: SearXNG failed, falling back to DuckDuckGo")
                }
            }
            "brave" -> {
                val apiKey = try {
                    prefs.braveSearchApiKey.first().trim()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ""
                }
                if (apiKey.isNotBlank()) {
                    val braveResult = searchBrave(apiKey, query, contextSize)
                    if (braveResult != null) return braveResult
                    Timber.w("MultiSearch: Brave Search failed, falling back to DuckDuckGo")
                }
            }
        }
        val outcome = ddg.search(
            query = query,
            maxResults = DuckDuckGoSearchRepository.DEFAULT_MAX_RESULTS,
            contextSize = contextSize,
            includeImages = true,
        )
        return LocalToolLoop.ToolCallOutcome(
            text = LocalToolLoop.mapSearchOutcome(outcome),
            sources = LocalToolLoop.searchSources(outcome),
            images = LocalToolLoop.searchImages(outcome),
        )
    }

    private suspend fun searchSearxng(
        baseUrl: String,
        query: String,
        contextSize: Int,
    ): LocalToolLoop.ToolCallOutcome? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "${baseUrl.trimEnd('/')}/search?q=$encoded&format=json"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Warped-Android/1.0")
            .get()
            .build()
        val body = executeCancellable(req) ?: return@withContext null
        parseSearxngJson(body, contextSize)
    }

    private suspend fun searchBrave(
        apiKey: String,
        query: String,
        contextSize: Int,
    ): LocalToolLoop.ToolCallOutcome? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://api.search.brave.com/res/v1/web/search?q=$encoded&count=5"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Subscription-Token", apiKey)
            .get()
            .build()
        val body = executeCancellable(req) ?: return@withContext null
        parseBraveJson(body, contextSize)
    }

    private suspend fun executeCancellable(req: Request): String? {
        val call = http.newCall(req)
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        return try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.source()?.use { src ->
                    src.request(MAX_BODY_BYTES)
                    src.buffer.clone().readUtf8(minOf(src.buffer.size, MAX_BODY_BYTES))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            handle?.dispose()
        }
    }

    internal fun parseSearxngJson(raw: String, contextSize: Int = 4096): LocalToolLoop.ToolCallOutcome? = runCatching {
        val results = json.parseToJsonElement(raw).jsonObject["results"]?.jsonArray ?: return null
        val rows = results.take(5).mapNotNull { el ->
            val obj = el.jsonObject
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
            val title = WebContextSanitizer.sanitize(obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty())
            val content = WebContextSanitizer.sanitize(obj["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty())
            Triple(url, title, content)
        }
        formatStructuredSearch(rows, contextSize)
    }.getOrNull()

    internal fun parseBraveJson(raw: String, contextSize: Int = 4096): LocalToolLoop.ToolCallOutcome? = runCatching {
        val results = json.parseToJsonElement(raw)
            .jsonObject["web"]?.jsonObject?.get("results")?.jsonArray ?: return null
        val rows = results.take(5).mapNotNull { el ->
            val obj = el.jsonObject
            val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (!url.startsWith("http://") && !url.startsWith("https://")) return@mapNotNull null
            val title = WebContextSanitizer.sanitize(obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty())
            val desc = WebContextSanitizer.sanitize(obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty())
            Triple(url, title, desc)
        }
        formatStructuredSearch(rows, contextSize)
    }.getOrNull()

    private fun formatStructuredSearch(
        rows: List<Triple<String, String, String>>,
        contextSize: Int,
    ): LocalToolLoop.ToolCallOutcome? {
        if (rows.isEmpty()) return null
        val perPageBudget = GroundingBudget.perPageBudget(contextSize, rows.size).coerceAtMost(500)
        val sources = rows.map { (url, title, snippet) ->
            GroundedSource(
                url = url,
                extractedText = snippet.ifBlank { title }.take(perPageBudget),
                status = GroundedSourceStatus.OK,
                ogTitle = title.takeIf { it.isNotBlank() },
                snippet = snippet.take(280).takeIf { it.isNotBlank() },
            )
        }
        val block = rows.mapIndexed { idx, (url, title, snippet) ->
            "Source [${idx + 1}]: ${title.ifBlank { url }}\nURL: $url\n${snippet.take(perPageBudget)}"
        }.joinToString("\n\n")
        return LocalToolLoop.ToolCallOutcome(text = block, sources = sources)
    }

    private companion object {
        const val MAX_BODY_BYTES = 512L * 1024L
    }
}
