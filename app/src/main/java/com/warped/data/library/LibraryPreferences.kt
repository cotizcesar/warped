package com.warped.data.library

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.libraryPreferencesStore: DataStore<Preferences> by preferencesDataStore(
    name = "library_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** "Use my library" chat toggle (a simple global pref: applies to every chat). Default off. */
@Singleton
class LibraryPreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val keyUseLibrary = booleanPreferencesKey("use_library_in_chat")

    val useLibrary: Flow<Boolean> = context.libraryPreferencesStore.data
        .map { it[keyUseLibrary] ?: false }
        .distinctUntilChanged()

    suspend fun setUseLibrary(enabled: Boolean) {
        context.libraryPreferencesStore.edit { it[keyUseLibrary] = enabled }
    }
}
