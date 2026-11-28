package com.warped.data.local.apiserver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Running state of the Local API server, observed by Settings and the service. */
sealed interface LocalApiStatus {
    data object Stopped : LocalApiStatus
    data class Running(val config: LocalApiConfig, val port: Int) : LocalApiStatus
    data class Failed(val reason: String) : LocalApiStatus
}

/** Owns the single [LocalApiServer] instance. Driven by [LocalApiService]. */
@Singleton
class LocalApiServerController @Inject constructor(
    private val backend: LocalModelApiBackend,
) {
    private val _status = MutableStateFlow<LocalApiStatus>(LocalApiStatus.Stopped)
    val status: StateFlow<LocalApiStatus> = _status.asStateFlow()

    private var server: LocalApiServer? = null

    /** Binds the server (blocking — call off Main). Returns false and records [LocalApiStatus.Failed] on error. */
    @Synchronized
    fun start(config: LocalApiConfig): Boolean {
        server?.stop()
        server = null
        return try {
            val instance = LocalApiServer(backend, config)
            val port = instance.start()
            server = instance
            _status.value = LocalApiStatus.Running(config, port)
            true
        } catch (e: IOException) {
            Timber.w(e, "LocalApiServerController: bind failed on port %d", config.port)
            _status.value = LocalApiStatus.Failed(e.message ?: e.javaClass.simpleName)
            false
        } catch (e: SecurityException) {
            Timber.w(e, "LocalApiServerController: bind not permitted")
            _status.value = LocalApiStatus.Failed(e.message ?: e.javaClass.simpleName)
            false
        }
    }

    @Synchronized
    fun stop() {
        server?.stop()
        server = null
        if (_status.value is LocalApiStatus.Running) _status.value = LocalApiStatus.Stopped
    }

    /** Clears a [LocalApiStatus.Failed] so the next attempt starts clean. */
    fun clearFailure() {
        if (_status.value is LocalApiStatus.Failed) _status.value = LocalApiStatus.Stopped
    }
}
