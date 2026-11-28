package com.warped.ui.endpoints.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.domain.model.ProviderPreset
import com.warped.domain.model.ProviderPresets
import com.warped.ui.endpoints.EndpointFormLogic
import com.warped.ui.endpoints.EndpointFormTest
import com.warped.ui.endpoints.EndpointFormText
import timber.log.Timber

/**
 * Provider-agnostic endpoint form.
 *
 * The provider picker comes first: choosing a preset (OpenAI, Anthropic,
 * Gemini, DeepSeek, Kimi, NVIDIA, OpenCode, or LM Studio / Ollama / Custom)
 * prefills the type and base URL. The rest of the form — name, URL, LM Studio
 * connection mode, model (with Fetch), API key (with show/hide and a
 * "Get API key" link) and Test connection — adapts to that preset.
 *
 * Field edits go through [onFieldChange]; the preset id travels as the
 * `"preset"` field so every host view model applies it via
 * [EndpointFormLogic.applyPreset].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EndpointForm(
    name: String,
    url: String,
    apiType: String,
    lmStudioMode: String = EndpointFormLogic.MODE_NATIVE,
    modelId: String,
    apiKey: String,
    hasSavedKey: Boolean = false,
    onFieldChange: (String, String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    availableModels: List<String> = emptyList(),
    availableModelsData: List<com.warped.data.remote.dto.LmStudioModelData> = emptyList(),
    isFetchingModels: Boolean = false,
    onFetchModels: () -> Unit = {},
    presetId: String? = null,
    testState: EndpointFormTest = EndpointFormTest.Idle,
    onTestConnection: (() -> Unit)? = null,
    fieldError: EndpointFormLogic.Error? = null,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var modeExpanded by remember { mutableStateOf(false) }
    var passwordVisible by remember { mutableStateOf(false) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }

    // Auto-open the model dropdown the first time models arrive.
    var hasAutoOpened by remember { mutableStateOf(false) }
    LaunchedEffect(availableModels) {
        if (availableModels.isNotEmpty() && !hasAutoOpened) {
            modelDropdownExpanded = true
            hasAutoOpened = true
        }
    }

    val preset = ProviderPresets.byId(presetId)
        ?: ProviderPresets.match(EndpointFormLogic.probeApiType(apiType), url)
    val lmStudioModes = listOf(
        EndpointFormLogic.MODE_NATIVE to "Native",
        EndpointFormLogic.MODE_OPENAI to "OpenAI-compatible",
        EndpointFormLogic.MODE_ANTHROPIC to "Anthropic-compatible"
    )
    val showApiKey = preset.id != ProviderPresets.ID_OLLAMA

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Dns,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.endpoint_configuration), style = MaterialTheme.typography.headlineMedium)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            shape = MaterialTheme.shapes.medium
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ProviderField(preset = preset, onClick = { showPicker = true })

                OutlinedTextField(
                    value = name,
                    onValueChange = { onFieldChange("name", it) },
                    label = { Text(stringResource(R.string.name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = fieldError == EndpointFormLogic.Error.NAME_REQUIRED,
                    supportingText = errorText(fieldError, EndpointFormLogic.Error.NAME_REQUIRED)
                )

                val urlErrorValue = fieldError?.takeIf {
                    it == EndpointFormLogic.Error.URL_REQUIRED || it == EndpointFormLogic.Error.URL_INVALID
                }
                val urlError = urlErrorValue != null
                val hint = EndpointFormText.hintRes(preset)
                OutlinedTextField(
                    value = url,
                    onValueChange = { onFieldChange("url", it) },
                    label = { Text(stringResource(R.string.url)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    placeholder = { Text(preset.baseUrl.ifBlank { "https://your-server.com/v1" }) },
                    isError = urlError,
                    supportingText = when {
                        urlErrorValue != null -> {
                            { Text(stringResource(EndpointFormText.errorRes(urlErrorValue))) }
                        }
                        hint != null -> {
                            { Text(stringResource(hint)) }
                        }
                        else -> null
                    }
                )

                if (preset.id == ProviderPresets.ID_LM_STUDIO) {
                    LmStudioModeSelector(
                        current = lmStudioMode,
                        options = lmStudioModes,
                        expanded = modeExpanded,
                        onExpandedChange = { modeExpanded = !modeExpanded },
                        onSelected = {
                            onFieldChange("lmStudioMode", it)
                            modeExpanded = false
                        }
                    )
                }

                if (showApiKey) {
                    ApiKeyField(
                        apiKey = apiKey,
                        hasSavedKey = hasSavedKey,
                        passwordVisible = passwordVisible,
                        onToggleVisibility = { passwordVisible = !passwordVisible },
                        onFieldChange = onFieldChange,
                        isError = fieldError == EndpointFormLogic.Error.API_KEY_REQUIRED,
                        apiKeyUrl = preset.apiKeyUrl,
                    )
                }

                ModelIdField(
                    modelId = modelId,
                    availableModels = availableModels,
                    availableModelsData = availableModelsData,
                    isFetching = isFetchingModels,
                    modelDropdownExpanded = modelDropdownExpanded,
                    onModelDropdownToggle = { modelDropdownExpanded = !modelDropdownExpanded },
                    onModelDropdownDismiss = { modelDropdownExpanded = false },
                    onFieldChange = onFieldChange,
                    onFetchModels = onFetchModels,
                    isError = fieldError == EndpointFormLogic.Error.MODEL_REQUIRED,
                )

                if (onTestConnection != null) {
                    TestConnectionRow(testState = testState, onTest = onTestConnection)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.cancel))
            }
            Button(
                onClick = onSave,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.save))
            }
        }
    }

    if (showPicker) {
        ProviderPickerSheet(
            selectedId = preset.id,
            onDismiss = { showPicker = false },
            onSelected = {
                onFieldChange("preset", it.id)
                showPicker = false
            }
        )
    }
}

private fun errorText(
    current: EndpointFormLogic.Error?,
    target: EndpointFormLogic.Error,
): (@Composable () -> Unit)? =
    if (current == target) {
        { Text(stringResource(EndpointFormText.errorRes(target))) }
    } else {
        null
    }

@Composable
private fun presetName(preset: ProviderPreset): String =
    EndpointFormText.nameRes(preset)?.let { stringResource(it) } ?: preset.displayName

@Composable
private fun presetSubtitle(preset: ProviderPreset): String =
    EndpointFormText.localDescriptionRes(preset)?.let { stringResource(it) } ?: preset.host.orEmpty()

/** Read-only field that opens the provider picker sheet. */
@Composable
private fun ProviderField(preset: ProviderPreset, onClick: () -> Unit) {
    val label = stringResource(R.string.endpoint_provider)
    OutlinedTextField(
        value = presetName(preset),
        onValueChange = {},
        readOnly = true,
        enabled = false,
        label = { Text(label) },
        leadingIcon = { Icon(presetIcon(preset), contentDescription = null) },
        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
        supportingText = { Text(presetSubtitle(preset)) },
        singleLine = true,
        // Disabled-but-styled-as-enabled so the whole field is one tap
        // target (a read-only enabled field would swallow the click).
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            disabledTextColor = MaterialTheme.colorScheme.onSurface,
            disabledBorderColor = MaterialTheme.colorScheme.outline,
            disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            disabledSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.endpoint_provider_choose), onClick = onClick)
    )
}

private fun presetIcon(preset: ProviderPreset) =
    if (preset.isCloud) Icons.Filled.Cloud else Icons.Filled.Computer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderPickerSheet(
    selectedId: String,
    onDismiss: () -> Unit,
    onSelected: (ProviderPreset) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(modifier = Modifier.navigationBarsPadding()) {
            item {
                Text(
                    stringResource(R.string.endpoint_provider_choose),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
            }
            item { SectionHeader(stringResource(R.string.endpoint_provider_section_cloud)) }
            items(ProviderPresets.cloud, key = { it.id }) { preset ->
                PresetRow(preset, selected = preset.id == selectedId, onClick = { onSelected(preset) })
            }
            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }
            item { SectionHeader(stringResource(R.string.endpoint_provider_section_local)) }
            items(ProviderPresets.local, key = { it.id }) { preset ->
                PresetRow(preset, selected = preset.id == selectedId, onClick = { onSelected(preset) })
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
    )
}

@Composable
private fun PresetRow(preset: ProviderPreset, selected: Boolean, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(presetName(preset)) },
        supportingContent = { Text(presetSubtitle(preset)) },
        leadingContent = { Icon(presetIcon(preset), contentDescription = null) },
        trailingContent = {
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        },
        colors = if (selected) {
            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            ListItemDefaults.colors()
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun TestConnectionRow(testState: EndpointFormTest, onTest: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onTest,
            enabled = testState != EndpointFormTest.Running,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (testState == EndpointFormTest.Running) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.endpoint_testing))
            } else {
                Icon(Icons.Filled.NetworkCheck, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.endpoint_test_connection))
            }
        }
        when (testState) {
            is EndpointFormTest.Success -> StatusLine(
                text = stringResource(R.string.endpoint_test_success, testState.modelCount),
                isError = false
            )
            is EndpointFormTest.Failed -> StatusLine(
                text = EndpointFormText.failureMessage(context, testState.failure, testState.httpCode),
                isError = true
            )
            else -> Unit
        }
    }
}

@Composable
private fun StatusLine(text: String, isError: Boolean) {
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LmStudioModeSelector(
    current: String,
    options: List<Pair<String, String>>,
    expanded: Boolean,
    onExpandedChange: () -> Unit,
    onSelected: (String) -> Unit
) {
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { onExpandedChange() }
    ) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == current }?.second ?: "Native",
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.connection_type)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true)
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = onExpandedChange
        ) {
            options.forEach { (key, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onSelected(key) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelIdField(
    modelId: String,
    availableModels: List<String>,
    availableModelsData: List<com.warped.data.remote.dto.LmStudioModelData>,
    isFetching: Boolean,
    modelDropdownExpanded: Boolean,
    onModelDropdownToggle: () -> Unit,
    onModelDropdownDismiss: () -> Unit,
    onFieldChange: (String, String) -> Unit,
    onFetchModels: () -> Unit,
    isError: Boolean,
) {
    ExposedDropdownMenuBox(
        expanded = modelDropdownExpanded,
        onExpandedChange = { if (availableModels.isNotEmpty()) onModelDropdownToggle() }
    ) {
        OutlinedTextField(
            value = modelId,
            onValueChange = { onFieldChange("modelId", it) },
            label = { Text(stringResource(R.string.model_id)) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.select_or_type_model)) },
            isError = isError,
            supportingText = if (isError) {
                { Text(stringResource(R.string.endpoint_error_model_required)) }
            } else {
                null
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isFetching) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                    } else {
                        TextButton(onClick = onFetchModels) { Text(stringResource(R.string.fetch)) }
                    }
                    if (availableModels.isNotEmpty()) {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelDropdownExpanded)
                        Spacer(Modifier.width(8.dp))
                    }
                }
            },
            enabled = true
        )
        if (availableModels.isNotEmpty()) {
            ExposedDropdownMenu(
                expanded = modelDropdownExpanded,
                onDismissRequest = onModelDropdownDismiss
            ) {
                availableModels.forEachIndexed { index, model ->
                    val caps = availableModelsData.getOrNull(index)?.capabilities
                    DropdownMenuItem(
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(model, modifier = Modifier.weight(1f))
                                if (caps?.vision == true) {
                                    Icon(Icons.Filled.Visibility, contentDescription = stringResource(R.string.badge_vision),
                                        modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                                    Spacer(Modifier.width(2.dp))
                                }
                                if (caps?.trainedForToolUse == true) {
                                    Icon(Icons.Filled.Build, contentDescription = stringResource(R.string.cap_tool_use),
                                        modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
                                }
                            }
                        },
                        onClick = {
                            onFieldChange("modelId", model)
                            onModelDropdownDismiss()
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.custom_manual), color = MaterialTheme.colorScheme.primary) },
                    onClick = onModelDropdownDismiss
                )
            }
        }
    }
}

@Composable
private fun ApiKeyField(
    apiKey: String,
    hasSavedKey: Boolean,
    passwordVisible: Boolean,
    onToggleVisibility: () -> Unit,
    onFieldChange: (String, String) -> Unit,
    isError: Boolean,
    apiKeyUrl: String?,
) {
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = apiKey,
            onValueChange = { onFieldChange("apiKey", it) },
            label = { Text(stringResource(R.string.api_key)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { if (hasSavedKey && apiKey.isBlank()) Text("••••••••") },
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            isError = isError,
            supportingText = {
                Text(
                    stringResource(
                        when {
                            isError -> R.string.endpoint_error_key_required
                            hasSavedKey -> R.string.endpoint_api_key_saved_hint
                            else -> R.string.endpoint_api_key_secure_hint
                        }
                    )
                )
            },
            trailingIcon = {
                IconButton(onClick = onToggleVisibility) {
                    Icon(
                        if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(
                            if (passwordVisible) R.string.cd_hide_api_key else R.string.cd_show_api_key
                        )
                    )
                }
            }
        )
        if (apiKeyUrl != null) {
            TextButton(
                onClick = {
                    try {
                        uriHandler.openUri(apiKeyUrl)
                    } catch (e: Exception) {
                        // No browser / blocked intent: nothing to open, keep the form usable.
                        Timber.w(e, "EndpointForm: could not open the API key page")
                    }
                },
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize)
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.endpoint_get_api_key))
            }
        }
    }
}
