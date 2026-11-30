package com.warped.data.local.apiserver

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.warped.data.local.security.KeystoreManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

private val Context.localApiStore: DataStore<Preferences> by preferencesDataStore(
    name = "local_api_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Local API server settings: port + LAN toggle in DataStore; the LAN API key
 * in [KeystoreManager] (Keystore-backed encrypted prefs — never plaintext).
 */
@Singleton
class LocalApiPreferences @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val keystore: KeystoreManager,
) {
    val port: Flow<Int> = context.localApiStore.data
        .map { it[KEY_PORT] ?: LocalApiServer.DEFAULT_PORT }
        .distinctUntilChanged()

    val lanAccess: Flow<Boolean> = context.localApiStore.data
        .map { it[KEY_LAN] ?: false }
        .distinctUntilChanged()

    suspend fun setPort(port: Int) {
        require(isValidPort(port)) { "Port out of range: $port" }
        context.localApiStore.edit { it[KEY_PORT] = port }
    }

    suspend fun setLanAccess(enabled: Boolean) {
        context.localApiStore.edit { it[KEY_LAN] = enabled }
    }

    /** The LAN API key, created on first use. */
    suspend fun apiKey(): String = withContext(Dispatchers.IO) {
        keystore.get(KEY_API_KEY) ?: newKey().also { keystore.put(KEY_API_KEY, it) }
    }

    suspend fun regenerateApiKey(): String = withContext(Dispatchers.IO) {
        newKey().also { keystore.put(KEY_API_KEY, it) }
    }

    /** Snapshot for starting the server. The key is only enforced in LAN mode. */
    suspend fun loadConfig(): LocalApiConfig {
        val lan = lanAccess.first()
        return LocalApiConfig(port = port.first(), lanAccess = lan, apiKey = if (lan) apiKey() else null)
    }

    companion object {
        private val KEY_PORT = intPreferencesKey("port")
        private val KEY_LAN = booleanPreferencesKey("lan_access")
        private const val KEY_API_KEY = "local_api_key"
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535

        fun isValidPort(port: Int): Boolean = port in MIN_PORT..MAX_PORT

        private fun newKey(): String {
            val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            return "wpd-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
