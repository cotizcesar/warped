package com.warped.ui.library

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R

/**
 * "My library" chat toggle. Self-contained (own ViewModel, no ChatViewModel
 * state) so the chat screen embeds it with a single line; renders nothing
 * until the Library holds at least one document.
 */
@Composable
fun LibraryChatToggle(
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(key = "library-chat-toggle"),
) {
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val enabled by viewModel.useLibrary.collectAsStateWithLifecycle()
    if (documents.isNullOrEmpty()) return
    val state = stringResource(if (enabled) R.string.library_chip_on else R.string.library_chip_off)
    FilterChip(
        selected = enabled,
        onClick = { viewModel.setUseLibrary(!enabled) },
        label = { Text(stringResource(R.string.library_chip)) },
        leadingIcon = {
            Icon(
                if (enabled) Icons.Filled.Check else Icons.AutoMirrored.Outlined.LibraryBooks,
                contentDescription = null,
                modifier = Modifier.size(FilterChipDefaults.IconSize),
            )
        },
        modifier = modifier
            .padding(horizontal = 16.dp)
            .semantics { stateDescription = state },
    )
}
