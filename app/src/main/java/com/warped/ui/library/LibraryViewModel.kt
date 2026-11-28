package com.warped.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.library.LibraryPreferences
import com.warped.domain.rag.LibraryDocument
import com.warped.domain.rag.LibraryImportResult
import com.warped.domain.repository.LibraryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** One-shot Library notices; the screen resolves them to localized strings. */
sealed interface LibraryEvent {
    data class Imported(val name: String) : LibraryEvent
    data class Reindexed(val name: String) : LibraryEvent
    data class Unsupported(val name: String) : LibraryEvent
    data class Failed(val name: String) : LibraryEvent
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: LibraryRepository,
    private val preferences: LibraryPreferences,
) : ViewModel() {

    /** null until the first Room emission (avoids flashing the empty state). */
    val documents: StateFlow<List<LibraryDocument>?> = repository.observeDocuments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val useLibrary: StateFlow<Boolean> = preferences.useLibrary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Ids being re-indexed, or [IMPORT_SENTINEL] while an import batch runs. */
    private val _busy = MutableStateFlow<Set<Long>>(emptySet())
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()

    private val _events = Channel<LibraryEvent>(Channel.BUFFERED)
    val events: Flow<LibraryEvent> = _events.receiveAsFlow()

    fun setUseLibrary(enabled: Boolean) {
        viewModelScope.launch { preferences.setUseLibrary(enabled) }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        launchBusy(IMPORT_SENTINEL) {
            for (uri in uris) {
                _events.send(repository.importDocument(uri.toString()).toEvent(reindex = false))
            }
        }
    }

    fun reindex(id: Long) = launchBusy(id) {
        _events.send(repository.reindex(id).toEvent(reindex = true))
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            try {
                repository.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Library: delete failed")
            }
        }
    }

    private fun launchBusy(key: Long, block: suspend () -> Unit) {
        if (key in _busy.value) return
        _busy.update { it + key }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Library: operation failed")
            } finally {
                _busy.update { it - key }
            }
        }
    }

    private fun LibraryImportResult.toEvent(reindex: Boolean): LibraryEvent = when (this) {
        is LibraryImportResult.Ok ->
            if (reindex) LibraryEvent.Reindexed(document.name) else LibraryEvent.Imported(document.name)
        is LibraryImportResult.Unsupported -> LibraryEvent.Unsupported(name)
        is LibraryImportResult.Failed -> LibraryEvent.Failed(name)
    }

    companion object {
        const val IMPORT_SENTINEL = -1L
    }
}
