package com.warped.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.backup.BackupOutcome
import com.warped.data.backup.ChatBackupManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatBackupUiState(
    val busy: Boolean = false,
    val includeImages: Boolean = false,
    /** One-shot result; the screen shows it, then calls [ChatBackupViewModel.consumeOutcome]. */
    val outcome: BackupOutcome? = null,
    /** Distinguishes a failed backup from a failed restore for the message copy. */
    val lastWasRestore: Boolean = false,
)

/** Settings › App: back up every chat to / restore from a SAF document. */
@HiltViewModel
class ChatBackupViewModel @Inject constructor(
    private val backupManager: ChatBackupManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatBackupUiState())
    val uiState: StateFlow<ChatBackupUiState> = _uiState.asStateFlow()

    fun setIncludeImages(include: Boolean) {
        _uiState.update { it.copy(includeImages = include) }
    }

    fun backup(uri: Uri) = run(restore = false) { backupManager.backupAll(uri, _uiState.value.includeImages) }

    fun restore(uri: Uri) = run(restore = true) { backupManager.restore(uri) }

    fun consumeOutcome() {
        _uiState.update { it.copy(outcome = null) }
    }

    private fun run(restore: Boolean, block: suspend () -> BackupOutcome) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, lastWasRestore = restore) }
        viewModelScope.launch {
            var outcome: BackupOutcome = BackupOutcome.Failed(null)
            try {
                outcome = block()
            } finally {
                _uiState.update { it.copy(busy = false, outcome = outcome) }
            }
        }
    }
}
