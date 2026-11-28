package com.warped.ui.endpoints

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.ui.endpoints.components.EndpointCard
import com.warped.ui.endpoints.components.EndpointForm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EndpointsScreen(
    // 2026-10-04: reached from the chat model picker — shows a back
    // arrow in that case; standalone uses (drawer tabs) omit it.
    onBack: (() -> Unit)? = null,
    viewModel: EndpointsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val dismissLabel = stringResource(R.string.dismiss)
    val error = uiState.error
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = error,
            actionLabel = dismissLabel,
            duration = SnackbarDuration.Indefinite,
        )
        // Dismissing the snackbar only clears the message; it must not throw
        // away a half-filled endpoint form (fetch errors surface here too).
        if (result == SnackbarResult.ActionPerformed) viewModel.dismissError()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.endpoints_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.back),
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { viewModel.showAddForm() }) {
                Text("+")
            }
        }
    ) { padding ->
        if (uiState.isFormVisible) {
            Box(modifier = Modifier.padding(padding)) {
                EndpointForm(
                    name = uiState.formName,
                    url = uiState.formUrl,
                    apiType = uiState.formApiType,
                    lmStudioMode = uiState.formLmStudioMode,
                    modelId = uiState.formModelId,
                    apiKey = uiState.formApiKey,
                    hasSavedKey = uiState.hasSavedApiKey,
                    onFieldChange = { field, value -> viewModel.updateFormField(field, value) },
                    onSave = { viewModel.saveEndpoint() },
                    onDismiss = { viewModel.dismissForm() },
                    availableModels = uiState.availableEndpointModels,
                    availableModelsData = uiState.availableEndpointModelsData,
                    isFetchingModels = uiState.isFetchingEndpointModels,
                    onFetchModels = { viewModel.fetchFormModels() },
                    presetId = uiState.formPresetId,
                    testState = uiState.formTest,
                    onTestConnection = { viewModel.testFormConnection() },
                    fieldError = uiState.formFieldError,
                )
            }
        } else if (uiState.endpoints.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = androidx.compose.ui.Alignment.Center
            ) {
                Text(stringResource(R.string.no_endpoints), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(uiState.endpoints, key = { it.id }) { endpoint ->
                    EndpointCard(
                        endpoint = endpoint,
                        connectionStatus = uiState.testStatus[endpoint.id],
                        onTest = { viewModel.testConnection(endpoint.id) },
                        onEdit = { viewModel.showEditForm(endpoint) },
                        onDelete = { viewModel.deleteEndpoint(endpoint.id) },
                        onActivate = { viewModel.activateEndpoint(endpoint.id) }
                    )
                }
            }
        }
    }
}
