package com.warped.data.repository

import com.warped.data.remote.huggingface.HfModelFile
import com.warped.data.remote.huggingface.HfRepoSummary
import com.warped.data.remote.huggingface.hfGgufSearchUrl
import com.warped.data.remote.huggingface.hfSearchUrl
import com.warped.data.remote.huggingface.hfTreeUrl
import com.warped.data.remote.huggingface.parseDownloadableModelFiles
import com.warped.data.remote.huggingface.parseHfSearchResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Failure classes the search UI renders as friendly states. */
sealed interface HfSearchError {
    /** No connectivity / DNS / timeout. */
    data object Offline : HfSearchError
    data object RateLimited : HfSearchError
    data object NotFound : HfSearchError
    data class Http(val code: Int) : HfSearchError
    data object Malformed : HfSearchError
}

sealed interface HfResult<out T> {
    data class Ok<T>(val value: T) : HfResult<T>
    data class Err(val error: HfSearchError) : HfResult<Nothing>
}

/** HTTP status → error class. Pure — unit-tested. */
fun hfErrorForStatus(code: Int): HfSearchError = when (code) {
    429 -> HfSearchError.RateLimited
    401, 403, 404 -> HfSearchError.NotFound
    else -> HfSearchError.Http(code)
}

/**
 * Public Hugging Face Hub search for LiteRT-LM repos (no token is ever
 * sent). Results are cached in memory per query / repo for the process
 * lifetime so tab switches and back-navigation don't re-hit the network.
 */
@Singleton
class HuggingFaceSearchRepository @Inject constructor(
    private val okHttpClient: OkHttpClient,
) {
    private val searchCache = object : LinkedHashMap<String, List<HfRepoSummary>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<HfRepoSummary>>?) =
            size > MAX_CACHE
    }
    private val treeCache = object : LinkedHashMap<String, List<HfModelFile>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<HfModelFile>>?) =
            size > MAX_CACHE
    }

    fun cachedSearch(query: String): List<HfRepoSummary>? =
        synchronized(searchCache) { searchCache[normalize(query)] }

    fun cachedFiles(repoId: String): List<HfModelFile>? =
        synchronized(treeCache) { treeCache[repoId] }

    suspend fun search(query: String): HfResult<List<HfRepoSummary>> {
        val key = normalize(query)
        cachedSearch(key)?.let { return HfResult.Ok(it) }
        val result = coroutineScope {
            val litertJob = async { fetch(hfSearchUrl(key), ::parseHfSearchResponse) }
            val ggufJob = async { fetch(hfGgufSearchUrl(key), ::parseHfSearchResponse) }
            val litertRes = litertJob.await()
            val ggufRes = ggufJob.await()
            when {
                litertRes is HfResult.Ok && ggufRes is HfResult.Ok -> {
                    val merged = (litertRes.value + ggufRes.value)
                        .distinctBy { it.id }
                        .sortedByDescending { it.downloads }
                    HfResult.Ok(merged)
                }
                litertRes is HfResult.Ok -> litertRes
                ggufRes is HfResult.Ok -> ggufRes
                else -> litertRes
            }
        }
        if (result is HfResult.Ok) synchronized(searchCache) { searchCache[key] = result.value }
        return result
    }

    suspend fun listLitertlmFiles(repoId: String): HfResult<List<HfModelFile>> {
        cachedFiles(repoId)?.let { return HfResult.Ok(it) }
        return fetch(hfTreeUrl(repoId), ::parseDownloadableModelFiles).also { result ->
            if (result is HfResult.Ok) synchronized(treeCache) { treeCache[repoId] = result.value }
        }
    }

    private suspend fun <T> fetch(url: String, parse: (String) -> T): HfResult<T> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .build()
            try {
                okHttpClient.newCall(request).await().use { response ->
                    if (!response.isSuccessful) {
                        Timber.w("HfSearch: HTTP %d for %s", response.code, request.url.encodedPath)
                        return@withContext HfResult.Err(hfErrorForStatus(response.code))
                    }
                    val body = response.body?.string().orEmpty()
                    HfResult.Ok(parse(body))
                }
            } catch (e: SerializationException) {
                Timber.w(e, "HfSearch: malformed response")
                HfResult.Err(HfSearchError.Malformed)
            } catch (e: IllegalArgumentException) {
                Timber.w(e, "HfSearch: malformed response")
                HfResult.Err(HfSearchError.Malformed)
            } catch (e: IOException) {
                Timber.i("HfSearch: network unavailable (%s)", e.javaClass.simpleName)
                HfResult.Err(HfSearchError.Offline)
            }
        }

    private fun normalize(query: String): String = query.trim()

    private companion object {
        const val MAX_CACHE = 20
    }
}

/** Cancellable OkHttp call: coroutine cancellation (debounce) aborts the request. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
