package com.warped.ui.settings

import android.content.Context
import android.net.ConnectivityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.local.apiserver.LocalApiPreferences
import com.warped.data.local.apiserver.LocalApiServerController
import com.warped.data.local.apiserver.LocalApiService
import com.warped.data.local.apiserver.LocalApiStatus
import com.warped.domain.model.ActiveModelSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.Inet4Address
import javax.inject.Inject

data class LocalApiUiState(
    val status: LocalApiStatus = LocalApiStatus.Stopped,
    /** Raw port field text (may be invalid while typing). */
    val portText: String = "",
    val portValid: Boolean = true,
    val lanAccess: Boolean = false,
    val apiKey: String? = null,
    val lanAddress: String? = null,
    val modelId: String? = null,
) {
    val running: Boolean get() = status is LocalApiStatus.Running
    val port: Int? get() = portText.toIntOrNull()?.takeIf { LocalApiPreferences.isValidPort(it) }

    /** `http://HOST:PORT/v1`, or null when the port is invalid. */
    val baseUrl: String?
        get() {
            val p = (status as? LocalApiStatus.Running)?.port ?: port ?: return null
            val host = if (lanAccess) lanAddress ?: "PHONE_IP" else "127.0.0.1"
            return "http://$host:$p/v1"
        }

    val curlExample: String?
        get() {
            val base = baseUrl ?: return null
            val auth = if (lanAccess && apiKey != null) " \\\n  -H \"Authorization: Bearer $apiKey\"" else ""
            return "curl $base/chat/completions \\\n" +
                "  -H \"Content-Type: application/json\"$auth \\\n" +
                "  -d '{\"model\":\"local\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"Hello!\"}]}'"
        }
}

/** Settings › Local API server card. */
@HiltViewModel
class LocalApiServerViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val preferences: LocalApiPreferences,
    private val controller: LocalApiServerController,
    selection: ActiveModelSelection,
) : ViewModel() {

    private val portText = MutableStateFlow<String?>(null)
    private val apiKey = MutableStateFlow<String?>(null)
    private val lanAddress = MutableStateFlow<String?>(null)

    val uiState: StateFlow<LocalApiUiState> = combine(
        combine(controller.status, preferences.port, preferences.lanAccess, ::Triple),
        portText,
        apiKey,
        lanAddress,
        selection.localSelection,
    ) { (status, savedPort, lan), typed, key, ip, local ->
        val text = typed ?: savedPort.toString()
        LocalApiUiState(
            status = status,
            portText = text,
            portValid = text.toIntOrNull()?.let(LocalApiPreferences::isValidPort) == true,
            lanAccess = lan,
            apiKey = key,
            lanAddress = ip,
            modelId = local.modelId?.substringAfterLast('/'),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalApiUiState())

    init {
        viewModelScope.launch {
            if (preferences.lanAccess.first()) loadLanDetails()
        }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                controller.clearFailure()
                // Persist a pending valid port edit before the service reads prefs.
                uiState.value.port?.let { preferences.setPort(it) } ?: return@launch
                try {
                    LocalApiService.start(context)
                } catch (e: Exception) {
                    Timber.w(e, "LocalApiServerViewModel: could not start service")
                }
            } else {
                LocalApiService.stop(context)
                controller.stop()
            }
        }
    }

    fun setPortText(text: String) {
        val digits = text.filter { it.isDigit() }.take(5)
        portText.value = digits
        val port = digits.toIntOrNull() ?: return
        if (LocalApiPreferences.isValidPort(port)) {
            viewModelScope.launch { preferences.setPort(port) }
        }
    }

    fun setLanAccess(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setLanAccess(enabled)
            if (enabled) loadLanDetails()
        }
    }

    fun regenerateKey() {
        viewModelScope.launch { apiKey.value = preferences.regenerateApiKey() }
    }

    private suspend fun loadLanDetails() {
        apiKey.value = preferences.apiKey()
        lanAddress.value = withContext(Dispatchers.IO) { currentIpv4() }
    }

    private fun currentIpv4(): String? = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getLinkProperties(cm.activeNetwork)?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    } catch (e: Exception) {
        Timber.w(e, "LocalApiServerViewModel: LAN address lookup failed")
        null
    }
}
