package com.warped.data.remote.provider

import com.warped.data.local.security.ApiKeyStore
import com.warped.domain.model.Endpoint
import com.warped.domain.model.ProviderType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lists models for an endpoint that may not be saved yet (the endpoint
 * form's Fetch / Test connection). The key is the one just typed, or the
 * saved key of the endpoint being edited; it is handed straight to the
 * provider's interceptor and never logged or persisted here.
 */
@Singleton
class EndpointProbe @Inject constructor(
    private val providerRouter: ProviderRouter,
    private val apiKeyStore: ApiKeyStore,
) {

    enum class Failure { UNAUTHORIZED, NOT_FOUND, RATE_LIMITED, SERVER, HTTP, NETWORK, INVALID_URL }

    sealed interface Outcome {
        data class Success(val modelIds: List<String>) : Outcome
        data class Error(val failure: Failure, val httpCode: Int? = null) : Outcome
    }

    suspend fun listModels(
        url: String,
        apiType: ProviderType,
        typedKey: String,
        editingEndpointId: Long?,
    ): Outcome = withContext(Dispatchers.IO) {
        val key = typedKey.takeIf { it.isNotBlank() } ?: savedKey(editingEndpointId)
        try {
            val endpoint = Endpoint(id = editingEndpointId ?: 0, name = "probe", url = url, apiType = apiType)
            val provider = providerRouter.resolveWithKey(endpoint, PROBE_MODEL_ID, key)
            provider.listModels().fold(
                onSuccess = { models -> Outcome.Success(models.map { it.id }.distinct()) },
                onFailure = { classify(it) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classify(e)
        }
    }

    private fun savedKey(endpointId: Long?): String? {
        if (endpointId == null || endpointId == 0L) return null
        val chars = apiKeyStore.getKey(endpointId) ?: return null
        return try {
            if (chars.isEmpty()) null else String(chars)
        } finally {
            chars.fill('0')
        }
    }

    companion object {
        private const val PROBE_MODEL_ID = "probe"

        /** Pure mapping from a listing failure to a user-facing category. */
        fun classify(error: Throwable): Outcome.Error {
            val code = (error as? RemoteHttpException)?.code
                ?: HTTP_MESSAGE.matchEntire(error.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            return when {
                code != null -> Outcome.Error(classifyCode(code), code)
                error is IllegalArgumentException -> Outcome.Error(Failure.INVALID_URL)
                error is IOException -> Outcome.Error(Failure.NETWORK)
                else -> Outcome.Error(Failure.NETWORK)
            }
        }

        fun classifyCode(code: Int): Failure = when (code) {
            401, 403 -> Failure.UNAUTHORIZED
            404 -> Failure.NOT_FOUND
            429 -> Failure.RATE_LIMITED
            in 500..599 -> Failure.SERVER
            else -> Failure.HTTP
        }

        private val HTTP_MESSAGE = Regex("^HTTP (\\d{3}).*")
    }
}
