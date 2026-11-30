package com.warped.data.remote.provider

import com.warped.data.agentic.ToolCapabilityMatrix
import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.GroundingPrecedence
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.inference.InputSanitizer
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.remote.api.OpenAiApi
import com.warped.data.remote.dto.OpenAiCompletionsRequest
import com.warped.data.remote.dto.OpenAiEmbeddingsRequest
import com.warped.data.remote.dto.OpenAiResponsesRequest
import com.warped.data.remote.network.asCompletionsSseFlow
import com.warped.data.remote.network.asResponsesSseFlow
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.ConnectionStatus
import com.warped.domain.model.ModelInfo
import com.warped.domain.model.ProviderType
import com.warped.domain.model.StreamToken
import com.warped.domain.provider.LlmProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import timber.log.Timber

class OpenAIProvider(
    private val baseUrl: String,
    private val modelId: String,
    endpointId: Long,
    apiKey: String? = null,
    private val inputSanitizer: InputSanitizer,
    private val ddg: DuckDuckGoSearchRepository? = null,
    private val multiUrlFetcher: MultiUrlFetcher? = null,
    private val webPageFetcher: WebPageFetcher? = null,
    private val advancedPreferences: AdvancedPreferences? = null,
    private val unifiedToolExecutor: com.warped.data.agentic.UnifiedToolExecutor? = null,
) : LlmProvider {
    override val type = ProviderType.OPENAI
    private val json = Json { ignoreUnknownKeys = true }

    private val client = ProviderHttpClient.newBuilder()
        .apply {
            if (!apiKey.isNullOrBlank()) {
                addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("Authorization", "Bearer $apiKey")
                        .build()
                    chain.proceed(request)
                }
            }
        }
        .build()

    private val retrofit = Retrofit.Builder()
        .client(client)
        .baseUrl(ApiUrls.retrofitBase(baseUrl))
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    private val api = retrofit.create(OpenAiApi::class.java)

    @Volatile
    private var currentCall: Call? = null

    /** Belt-and-braces teardown of the in-flight round, if any. */
    fun cancelChat() {
        currentCall?.cancel()
    }

    override fun chat(request: ChatRequest): Flow<StreamToken> = flow {
        val messages = mapOpenAiHistory(
            request.messages,
            includeSystem = true,
            sanitizeUser = inputSanitizer::sanitize,
            currentImages = request.images,
        )
        val postUrl = ApiUrls.endpoint(baseUrl, ApiUrls.CHAT_COMPLETIONS)
        val ddgRepo = ddg
        val fetchAll = multiUrlFetcher
        val net = webPageFetcher
        val webArmed = isLoopArmed(request.webOverride)
        val armTools = webArmed || (unifiedToolExecutor != null && ddgRepo != null && fetchAll != null && net != null) ||
            (!request.documentBlock.isNullOrBlank() && ddgRepo != null && fetchAll != null && net != null)
        if (armTools && ddgRepo != null && fetchAll != null && net != null) {
            with(CompatToolLoop) {
                runTurn(
                    client = client,
                    json = json,
                    postUrl = postUrl,
                    modelId = modelId,
                    baseMessages = messages,
                    request = request,
                    ddg = ddgRepo,
                    multiUrlFetcher = fetchAll,
                    webPageFetcher = net,
                    logTag = "OpenAI",
                    onCallCreated = { currentCall = it },
                    onCallCleared = { currentCall = null },
                    unifiedToolExecutor = unifiedToolExecutor,
                    webToolsEnabled = webArmed,
                    includeLocalSamplingParams = false,
                )
            }
        } else {
            with(CompatToolLoop) {
                postPlainTurn(
                    client = client,
                    json = json,
                    postUrl = postUrl,
                    modelId = modelId,
                    messages = messages,
                    request = request,
                    onCallCreated = { currentCall = it },
                    onCallCleared = { currentCall = null },
                    includeLocalSamplingParams = false,
                )
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun isLoopArmed(perChat: Boolean?): Boolean {
        val prefs = advancedPreferences ?: return false
        val net = webPageFetcher ?: return false
        if (ddg == null || multiUrlFetcher == null) return false
        return try {
            val global = try {
                prefs.webGroundingEnabled.first()
            } catch (e: Exception) {
                Timber.w(e, "OpenAI: global grounding read failed, treating as off")
                false
            }
            val online = try {
                net.hasValidatedInternet()
            } catch (e: Exception) {
                Timber.w(e, "OpenAI: connectivity check failed, treating as offline")
                false
            }
            ToolCapabilityMatrix.isRemoteLoopArmed(
                groundingOn = GroundingPrecedence.shouldGround(perChat, global),
                matrixAttemptsTools = ToolCapabilityMatrix.attemptsTools(
                    ToolCapabilityMatrix.modeFor(ProviderType.OPENAI),
                ),
                hasValidatedInternet = online,
            )
        } catch (_: Exception) {
            false
        }
    }

    fun responses(input: String, previousResponseId: String? = null, params: com.warped.domain.model.GenerationParameters): Flow<StreamToken> = flow {
        val body = OpenAiResponsesRequest(
            model = modelId,
            input = input,
            stream = true,
            previousResponseId = previousResponseId,
            temperature = params.temperature,
            topP = params.topP,
            maxOutputTokens = params.maxTokens.takeIf { it > 0 }
        )
        try {
            val response = api.responses(ApiUrls.endpoint(baseUrl, ApiUrls.RESPONSES), body)
            if (response.isSuccessful) {
                response.body()?.asResponsesSseFlow(json)?.collect { emit(it) }
            } else {
                response.errorBody()?.close()
                emit(StreamToken.Error("HTTP ${response.code()}: ${response.message()}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(StreamToken.Error("Connection failed: ${e.message}"))
        }
    }

    fun completions(prompt: String, params: com.warped.domain.model.GenerationParameters): Flow<StreamToken> = flow {
        val body = OpenAiCompletionsRequest(
            model = modelId,
            prompt = prompt,
            stream = true,
            temperature = params.temperature,
            topP = params.topP,
            maxTokens = params.maxTokens.takeIf { it > 0 }
        )
        try {
            val response = api.completions(ApiUrls.endpoint(baseUrl, ApiUrls.COMPLETIONS), body)
            if (response.isSuccessful) {
                response.body()?.asCompletionsSseFlow(json)?.collect { emit(it) }
            } else {
                response.errorBody()?.close()
                emit(StreamToken.Error("HTTP ${response.code()}: ${response.message()}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(StreamToken.Error("Connection failed: ${e.message}"))
        }
    }

    suspend fun embed(input: List<String>): Result<List<List<Float>>> {
        return try {
            val body = OpenAiEmbeddingsRequest(model = modelId, input = input)
            val response = api.embeddings(ApiUrls.endpoint(baseUrl, ApiUrls.EMBEDDINGS), body)
            if (response.isSuccessful) {
                val embeddings = response.body()?.data?.map { it.embedding } ?: emptyList()
                Result.success(embeddings)
            } else {
                response.errorBody()?.close()
                Result.failure(Exception("HTTP ${response.code()}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun listModels(): Result<List<ModelInfo>> {
        return try {
            val response = api.listModels(ApiUrls.endpoint(baseUrl, ApiUrls.MODELS))
            if (response.isSuccessful) {
                val models = response.body()?.data?.map {
                    val id = com.warped.domain.model.ProviderPresets.normalizeListedModelId(baseUrl, it.id)
                    ModelInfo(id = id, name = id, providerType = ProviderType.OPENAI)
                } ?: emptyList()
                Result.success(models)
            } else {
                response.errorBody()?.close()
                Result.failure(RemoteHttpException(response.code()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun testConnection(): Result<ConnectionStatus> {
        return try {
            val response = api.listModels(ApiUrls.endpoint(baseUrl, ApiUrls.MODELS))
            if (response.isSuccessful) {
                Result.success(ConnectionStatus.Connected)
            } else {
                response.errorBody()?.close()
                Result.success(ConnectionStatus.Disconnected)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.success(ConnectionStatus.Disconnected)
        }
    }
}
