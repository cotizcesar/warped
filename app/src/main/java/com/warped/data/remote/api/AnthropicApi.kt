package com.warped.data.remote.api

import com.warped.data.remote.dto.AnthropicChatRequest
import com.warped.data.remote.dto.AnthropicModelListResponse
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Anthropic Messages API. Absolute [Url]s come from `ApiUrls.endpoint` so a
 * base with a prefix (e.g. `https://api.deepseek.com/anthropic`) works.
 */
interface AnthropicApi {
    @Streaming
    @POST
    @Headers("Content-Type: application/json", "anthropic-version: 2023-06-01")
    suspend fun chatCompletions(@Url url: String, @Body request: AnthropicChatRequest): Response<ResponseBody>

    /** Claude API `GET /v1/models` (also served by LM Studio's compat layer). */
    @GET
    @Headers("anthropic-version: 2023-06-01")
    suspend fun listModels(
        @Url url: String,
        @Query("limit") limit: Int = MODELS_PAGE_LIMIT,
        @Query("after_id") afterId: String? = null,
    ): Response<AnthropicModelListResponse>

    companion object {
        /** Documented maximum page size for `GET /v1/models`. */
        const val MODELS_PAGE_LIMIT = 1000
    }
}
