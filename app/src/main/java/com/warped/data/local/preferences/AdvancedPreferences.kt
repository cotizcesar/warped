package com.warped.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.serializer
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private val Context.advancedPreferencesStore: DataStore<Preferences> by preferencesDataStore(
    name = "advanced_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Singleton
class AdvancedPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private companion object {
        val KEY_CODE_THEME = stringPreferencesKey("code_theme")
        val KEY_CODE_FONT_SCALE = floatPreferencesKey("code_font_scale")
        val KEY_CACHE_MAX_SIZE_BYTES = longPreferencesKey("cache_max_size_bytes")
        val KEY_THINKING_ENABLED = booleanPreferencesKey("thinking_enabled")
        val KEY_WEB_GROUNDING = booleanPreferencesKey("web_grounding_enabled")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val KEY_PERSONAS = stringPreferencesKey("personas_json")
        val KEY_IMAGE_QUALITY = stringPreferencesKey("image_quality")
        val KEY_IMAGE_ASPECT_RATIO = stringPreferencesKey("image_aspect_ratio")
        val KEY_VOICE_QUALITY = stringPreferencesKey("voice_quality")
        val KEY_MUSIC_QUALITY = stringPreferencesKey("music_quality")
        val KEY_ACTIVE_IMAGE_BUNDLE = stringPreferencesKey("active_image_bundle")
        val KEY_ACTIVE_VOICE_BUNDLE = stringPreferencesKey("active_voice_bundle")
        val KEY_ACTIVE_VOICE_STYLE = stringPreferencesKey("active_voice_style")
        val KEY_ACTIVE_MUSIC_BUNDLE = stringPreferencesKey("active_music_bundle")
        val KEY_REQUIRE_TOOL_CONFIRMATION = booleanPreferencesKey("require_tool_confirmation")
        val KEY_CLIPBOARD_TOOLS_ENABLED = booleanPreferencesKey("clipboard_tools_enabled")
        val KEY_WEB_SEARCH_PROVIDER = stringPreferencesKey("web_search_provider")
        val KEY_SEARXNG_BASE_URL = stringPreferencesKey("searxng_base_url")
        val KEY_BRAVE_API_KEY = stringPreferencesKey("brave_search_api_key")
        const val DEFAULT_CACHE_MAX_SIZE_BYTES: Long = 500L * 1024L * 1024L
        const val MIN_CACHE_MAX_SIZE_BYTES: Long = 50L * 1024L * 1024L
        val VALID_SYNTAX_THEME_KEYS = setOf("monokai", "one_dark", "github", "dracula")
    }

    private val migrationAttempted = AtomicBoolean(false)

    /**
     * Perform a one-time migration from legacy CodeTheme enum names
     * to SyntaxTheme keys. Preserves valid lowercase SyntaxTheme keys
     * and only writes when a legacy value is detected.
     */
    suspend fun migrateCodeThemeIfNeeded() {
        if (!migrationAttempted.compareAndSet(false, true)) return
        context.advancedPreferencesStore.edit { prefs ->
            val stored = prefs[KEY_CODE_THEME] ?: return@edit
            if (stored in VALID_SYNTAX_THEME_KEYS) return@edit
            val migrated = migrateCodeTheme(stored)
            if (migrated.key != stored) {
                prefs[KEY_CODE_THEME] = migrated.key
            }
        }
    }

    private fun migrateCodeTheme(oldName: String): SyntaxTheme = when (oldName) {
        "monokai", "MONOKAI" -> SyntaxTheme.MONOKAI
        "dracula", "DRACULA" -> SyntaxTheme.DRACULA
        "NORD", "one_dark", "ONE_DARK" -> SyntaxTheme.ONE_DARK
        "github", "GITHUB" -> SyntaxTheme.GITHUB
        "SOLARIZED_DARK" -> SyntaxTheme.MONOKAI
        else -> {
            Timber.w("AdvancedPreferences: unrecognized legacy CodeTheme name '%s' — defaulting to Monokai", oldName)
            SyntaxTheme.MONOKAI
        }
    }

    val syntaxTheme: Flow<SyntaxTheme> = context.advancedPreferencesStore.data
        .onStart { migrateCodeThemeIfNeeded() }
        .map { prefs ->
            val storedKey = prefs[KEY_CODE_THEME]
            when (storedKey) {
                null -> SyntaxTheme.MONOKAI
                "monokai", "one_dark", "github", "dracula" -> SyntaxTheme.fromKey(storedKey)
                "MONOKAI", "DRACULA", "NORD", "ONE_DARK", "GITHUB", "SOLARIZED_DARK" -> {
                    val migrated = migrateCodeTheme(storedKey)
                    Timber.w("AdvancedPreferences: resolved legacy CodeTheme '%s' -> SyntaxTheme '%s' (migrated in onStart)", storedKey, migrated.key)
                    migrated
                }
                else -> SyntaxTheme.MONOKAI
            }
        }
        .distinctUntilChanged()

    suspend fun setSyntaxTheme(theme: SyntaxTheme) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_CODE_THEME] = theme.key
        }
    }

    val codeFontScale: Flow<Float> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_CODE_FONT_SCALE] ?: 1.0f
    }

    suspend fun setCodeFontScale(scale: Float) {
        if (!scale.isFinite()) return
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_CODE_FONT_SCALE] = scale.coerceIn(0.8f, 1.5f)
        }
    }

    val cacheMaxSizeBytes: Flow<Long> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_CACHE_MAX_SIZE_BYTES] ?: DEFAULT_CACHE_MAX_SIZE_BYTES
    }.distinctUntilChanged()

    suspend fun setCacheMaxSizeBytes(bytes: Long) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_CACHE_MAX_SIZE_BYTES] = bytes.coerceAtLeast(MIN_CACHE_MAX_SIZE_BYTES)
        }
    }

    val thinkingEnabled: Flow<Boolean> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_THINKING_ENABLED] ?: false
    }.distinctUntilChanged()

    suspend fun setThinkingEnabled(enabled: Boolean) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_THINKING_ENABLED] = enabled
        }
    }

    val webGroundingEnabled: Flow<Boolean> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_WEB_GROUNDING] ?: true
    }.distinctUntilChanged()

    suspend fun setWebGroundingEnabled(enabled: Boolean) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_WEB_GROUNDING] = enabled
        }
    }

    val themeMode: Flow<ThemeMode> = context.advancedPreferencesStore.data.map { prefs ->
        ThemeMode.fromKey(prefs[KEY_THEME_MODE])
    }.distinctUntilChanged()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.key
        }
    }

    /** Material You wallpaper-derived colors (Android 12+). Off by default: brand palette. */
    val dynamicColorEnabled: Flow<Boolean> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_DYNAMIC_COLOR] ?: false
    }.distinctUntilChanged()

    suspend fun setDynamicColorEnabled(enabled: Boolean) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_DYNAMIC_COLOR] = enabled
        }
    }

    /** User personas (name → system prompt), stored as a small JSON object. */
    val personas: Flow<List<Pair<String, String>>> = context.advancedPreferencesStore.data.map { prefs ->
        decodePersonas(prefs[KEY_PERSONAS])
    }.distinctUntilChanged()

    suspend fun savePersona(name: String, prompt: String) {
        val cleanName = name.trim().take(40)
        val cleanPrompt = prompt.trim().take(4_000)
        if (cleanName.isEmpty() || cleanPrompt.isEmpty()) return
        context.advancedPreferencesStore.edit { prefs ->
            val current = decodePersonas(prefs[KEY_PERSONAS]).filter { it.first != cleanName }
            prefs[KEY_PERSONAS] = encodePersonas((current + (cleanName to cleanPrompt)).takeLast(30))
        }
    }

    suspend fun deletePersona(name: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_PERSONAS] = encodePersonas(decodePersonas(prefs[KEY_PERSONAS]).filter { it.first != name })
        }
    }

    /** On-device image generation quality preset (1 / 2 / 4 Euler Ancestral steps). */
    val imageQuality: Flow<com.warped.data.local.imagegen.ImageQuality> =
        context.advancedPreferencesStore.data.map { prefs ->
            com.warped.data.local.imagegen.ImageQuality.fromKey(prefs[KEY_IMAGE_QUALITY])
        }.distinctUntilChanged()

    suspend fun setImageQuality(quality: com.warped.data.local.imagegen.ImageQuality) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_IMAGE_QUALITY] = quality.key
        }
    }

    /** Output aspect ratio for GGML image generation models (1:1, 2:3 portrait, 3:2 landscape). */
    val imageAspectRatio: Flow<com.warped.data.local.imagegen.ImageAspectRatio> =
        context.advancedPreferencesStore.data.map { prefs ->
            com.warped.data.local.imagegen.ImageAspectRatio.fromKey(prefs[KEY_IMAGE_ASPECT_RATIO])
        }.distinctUntilChanged()

    suspend fun setImageAspectRatio(ratio: com.warped.data.local.imagegen.ImageAspectRatio) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_IMAGE_ASPECT_RATIO] = ratio.key
        }
    }

    /** On-device neural voice synthesis quality tier (`fast` / `balanced` / `studio`). */
    val voiceQuality: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_VOICE_QUALITY] ?: "studio"
    }.distinctUntilChanged()

    suspend fun setVoiceQuality(key: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_VOICE_QUALITY] = key
        }
    }

    /** On-device neural music generation quality tier (`fast` / `balanced` / `studio`). */
    val musicQuality: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_MUSIC_QUALITY] ?: "studio"
    }.distinctUntilChanged()

    suspend fun setMusicQuality(key: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_MUSIC_QUALITY] = key
        }
    }

    /** Selected on-device image generation bundle ID. */
    val activeImageBundleId: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_ACTIVE_IMAGE_BUNDLE] ?: com.warped.data.local.imagegen.ImageBundles.SD_TURBO.id
    }.distinctUntilChanged()

    suspend fun setActiveImageBundleId(bundleId: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_ACTIVE_IMAGE_BUNDLE] = bundleId
        }
    }

    /** Selected on-device neural voice synthesis bundle ID. */
    val activeVoiceBundleId: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_ACTIVE_VOICE_BUNDLE] ?: "supertonic-2"
    }.distinctUntilChanged()

    suspend fun setActiveVoiceBundleId(bundleId: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_ACTIVE_VOICE_BUNDLE] = bundleId
        }
    }

    /** Selected neural voice speaker/style ID (e.g., F1..F5, M1..M5). */
    val activeVoiceStyleId: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_ACTIVE_VOICE_STYLE] ?: "F1"
    }.distinctUntilChanged()

    suspend fun setActiveVoiceStyleId(styleId: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_ACTIVE_VOICE_STYLE] = styleId
        }
    }

    /** Selected on-device music generation bundle ID. */
    val activeMusicBundleId: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_ACTIVE_MUSIC_BUNDLE] ?: "musicgen-small-q4"
    }.distinctUntilChanged()

    suspend fun setActiveMusicBundleId(bundleId: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_ACTIVE_MUSIC_BUNDLE] = bundleId
        }
    }

    /** Ask user before executing ACTION tools (alarms, calendar, memory write, clipboard, MCP). */
    val requireToolConfirmation: Flow<Boolean> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_REQUIRE_TOOL_CONFIRMATION] ?: true
    }.distinctUntilChanged()

    suspend fun setRequireToolConfirmation(required: Boolean) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_REQUIRE_TOOL_CONFIRMATION] = required
        }
    }

    /** Opt-in gate for clipboard tools (`read_clipboard`, `copy_to_clipboard`). Off by default. */
    val clipboardToolsEnabled: Flow<Boolean> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_CLIPBOARD_TOOLS_ENABLED] ?: false
    }.distinctUntilChanged()

    suspend fun setClipboardToolsEnabled(enabled: Boolean) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_CLIPBOARD_TOOLS_ENABLED] = enabled
        }
    }

    /** Selected web search backend: "ddg" (default), "searxng", or "brave". */
    val webSearchProvider: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_WEB_SEARCH_PROVIDER]?.takeIf { it in setOf("ddg", "searxng", "brave") } ?: "ddg"
    }.distinctUntilChanged()

    suspend fun setWebSearchProvider(provider: String) {
        val normalized = provider.lowercase().takeIf { it in setOf("ddg", "searxng", "brave") } ?: "ddg"
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_WEB_SEARCH_PROVIDER] = normalized
        }
    }

    val searxngBaseUrl: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_SEARXNG_BASE_URL] ?: ""
    }.distinctUntilChanged()

    suspend fun setSearxngBaseUrl(url: String) {
        // Keep user's typed slashes intact while editing; MultiProviderWebSearchClient trims trailing '/' at request time.
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_SEARXNG_BASE_URL] = url.trim()
        }
    }

    val braveSearchApiKey: Flow<String> = context.advancedPreferencesStore.data.map { prefs ->
        prefs[KEY_BRAVE_API_KEY] ?: ""
    }.distinctUntilChanged()

    suspend fun setBraveSearchApiKey(apiKey: String) {
        context.advancedPreferencesStore.edit { prefs ->
            prefs[KEY_BRAVE_API_KEY] = apiKey.trim()
        }
    }
}

private val personaSerializer =
    kotlinx.serialization.builtins.ListSerializer(
        kotlinx.serialization.builtins.ListSerializer(String.serializer())
    )

internal fun encodePersonas(list: List<Pair<String, String>>): String =
    kotlinx.serialization.json.Json.encodeToString(personaSerializer, list.map { listOf(it.first, it.second) })

internal fun decodePersonas(raw: String?): List<Pair<String, String>> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val rows: List<List<String>> = kotlinx.serialization.json.Json.decodeFromString(personaSerializer, raw)
        rows.mapNotNull { row -> if (row.size == 2) row[0] to row[1] else null }
    }.getOrDefault(emptyList())
}
