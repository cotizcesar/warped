package com.warped.ui.wizard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.ui.components.PageIndicator
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.navigation.Screen


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizardScreen(
    onWizardComplete: () -> Unit,
    onNavigate: (Screen) -> Unit = {},
    isReEntry: Boolean = false,
    onBackFromReEntry: () -> Unit = {},
    viewModel: WizardViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(isReEntry) {
        viewModel.setIsReEntry(isReEntry)
    }

    val pagerState = rememberPagerState(
        initialPage = uiState.currentPage,
        pageCount = { viewModel.pageCount }
    )

    LaunchedEffect(uiState.currentPage) {
        if (pagerState.currentPage != uiState.currentPage) {
            pagerState.animateScrollToPage(uiState.currentPage)
        }
    }

    LaunchedEffect(pagerState) {
        androidx.compose.runtime.snapshotFlow { pagerState.settledPage }.collect { settled ->
            if (settled != uiState.currentPage) {
                viewModel.goToPage(settled)
            }
        }
    }

    if (uiState.showExitConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { viewModel.dismissExitDialog() },
            title = { Text(stringResource(R.string.wizard_exit_title), color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Text(stringResource(R.string.wizard_exit_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.completeWizard(onDone = onWizardComplete)
                }) {
                    Text(stringResource(R.string.wizard_exit), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissExitDialog() }) {
                    Text(stringResource(R.string.wizard_cancel))
                }
            }
        )
    }

    val isFirstPage = uiState.currentPage == 0
    val isLastPage = uiState.currentPage == viewModel.pageCount - 1
    val currentStep = viewModel.steps[uiState.currentPage]

    BackHandler {
        if (isFirstPage) {
            if (uiState.isReEntry) {
                onBackFromReEntry()
            } else {
                viewModel.showExitDialog()
            }
        } else {
            viewModel.goToPreviousPage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(currentStep.titleRes),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        PageIndicator(
                            pageCount = viewModel.pageCount,
                            currentPage = uiState.currentPage,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp
            ) {
                // 2026-10-04 Next-only flow: no Back/Skip buttons on
                // screen (system back and pager swipe still browse back).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // Edge-to-edge: a plain Surface bottomBar does not
                        // consume insets — on 3-button navigation (API 28-30,
                        // most 2 GB phones) Next/Done sat UNDER the nav bar and
                        // could not be tapped.
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLastPage) {
                        Button(
                            onClick = {
                                viewModel.completeWizard {
                                    if (uiState.isReEntry) {
                                        onBackFromReEntry()
                                    } else {
                                        onWizardComplete()
                                    }
                                }
                            },
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Icon(
                                Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.wizard_done))
                        }
                    } else {
                        Button(
                            onClick = { viewModel.goToNextPage() },
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text(
                                text = if (uiState.isReEntry) stringResource(R.string.wizard_revisar)
                                else stringResource(R.string.wizard_next)
                            )
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            userScrollEnabled = true
        ) { page ->
            val step = viewModel.steps[page]
            StepContent(
                step = step,
                contextData = uiState.contextData,
            )
        }
    }
}
