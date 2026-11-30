package com.warped.data.remote.provider

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared base [OkHttpClient] for all remote LLM providers.
 *
 * Deriving per-provider clients via [newBuilder] reuses the single
 * [okhttp3.Dispatcher] and [ConnectionPool] (enabling TCP/TLS keep-alive and
 * HTTP/2 multiplexing and eliminating per-turn thread/pool leaks) while
 * enforcing `.followRedirects(false)` and `.followSslRedirects(false)` so
 * custom credentials (`x-api-key`, `Authorization`) can never leak across
 * redirects or HTTPS→HTTP downgrades.
 */
internal object ProviderHttpClient {
    private val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(5, 1, TimeUnit.MINUTES))
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = shared.newBuilder()
}
