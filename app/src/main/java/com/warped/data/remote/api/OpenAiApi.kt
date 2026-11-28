package com.warped.data.remote.api

import com.warped.data.remote.dto.OpenAiChatRequest
import com.warped.data.remote.dto.OpenAiCompletionsRequest
import com.warped.data.remote.dto.OpenAiEmbeddingsRequest
import com.warped.data.remote.dto.OpenAiEmbeddingsResponse
import com.warped.data.remote.dto.OpenAiModelListResponse
import com.warped.data.remote.dto.OpenAiResponsesRequest
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * OpenAI-compatible REST surface. Every call takes an absolute [Url] built
 * by `ApiUrls.endpoint` so bases that already carry a version path
 * (`…/v1`, `…/v1beta/openai`) are not double-prefixed with `v1/`.
 */
interface OpenAiApi {
    @Streaming
    @POST
    @Headers("Content-Type: application/json")
    suspend fun chatCompletions(@Url url: String, @Body request: OpenAiChatRequest): Response<ResponseBody>

    @Streaming
    @POST
    @Headers("Content-Type: application/json")
    suspend fun responses(@Url url: String, @Body request: OpenAiResponsesRequest): Response<ResponseBody>

    @POST
    @Headers("Content-Type: application/json")
    suspend fun embeddings(@Url url: String, @Body request: OpenAiEmbeddingsRequest): Response<OpenAiEmbeddingsResponse>

    @Streaming
    @POST
    @Headers("Content-Type: application/json")
    suspend fun completions(@Url url: String, @Body request: OpenAiCompletionsRequest): Response<ResponseBody>

    @GET
    suspend fun listModels(@Url url: String): Response<OpenAiModelListResponse>
}
