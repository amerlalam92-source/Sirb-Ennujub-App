package com.example.presentation.academic

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.academic.AcademicResult
import com.example.domain.academic.AcademicResultsRules
import com.example.domain.academic.AcademicResultsSortMode
import com.example.domain.academic.AcademicTerms
import com.example.domain.scout.AcademicLevels
import com.example.domain.scout.Scout
import com.example.presentation.common.AppAlertDialog
import com.example.presentation.common.CustomTopAppBar
import com.example.presentation.common.LocalAppTerms
import com.example.presentation.common.replaceCustomWords
import java.util.Locale

@StringRes
fun academicLevelLabelRes(code: String): Int = when (code.trim().uppercase()) {
    AcademicLevels.LEVEL_P2 -> R.string.academic_level_p2
    AcademicLevels.LEVEL_P3 -> R.string.academic_level_p3
    AcademicLevels.LEVEL_P4 -> R.string.academic_level_p4
    AcademicLevels.LEVEL_P5 -> R.string.academic_level_p5
    AcademicLevels.LEVEL_M1 -> R.string.academic_level_m1
    AcademicLevels.LEVEL_M2 -> R.string.academic_level_m2
    AcademicLevels.LEVEL_M3 -> R.string.academic_level_m3
    AcademicLevels.LEVEL_M4 -> R.string.academic_level_m4
    AcademicLevels.LEVEL_S1 -> R.string.academic_level_s1
    AcademicLevels.LEVEL_S2 -> R.string.academic_level_s2
    AcademicLevels.LEVEL_S3 -> R.string.academic_level_s3
    else -> R.string.academic_level_unselected
}

@StringRes
fun academicStageLabelRes(stage: String): Int = when (stage.trim().uppercase()) {
    AcademicLevels.STAGE_PRIMARY -> R.string.academic_stage_primary
    AcademicLevels.STAGE_MIDDLE -> R.string.academic_stage_middle
    AcademicLevels.STAGE_HIGH -> R.string.academic_stage_high
    else -> R.string.academic_level_unselected
}

@StringRes
private fun termLabelRes(term: String): Int = when (term) {
    AcademicTerms.TERM_1 -> R.string.academic_results_term1
    AcademicTerms.TERM_2 -> R.string.academic_results_term2
    AcademicTerms.TERM_3 -> R.string.academic_results_term3
    AcademicTerms.CERTIFICATE -> R.string.academic_results_certificate
    else -> R.string.academic_results_term1
}

/**
 * شاشة النتائج الدراسية (المعدلات الفصلية ومعدل الشهادة)
 * مستقلة تماماً عن نظام التقييم الكشفي.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AcademicResultsScreen(
    viewModel: AcademicResultsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val terms = LocalAppTerms.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSortDialog by remember { mutableStateOf(false) }

    BackHandler {
        onNavigateBack()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(replaceCustomWords(message, terms))
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CustomTopAppBar(
                title = stringResource(id = R.string.academic_results_title),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("academic_results_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.cancel_action),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showSortDialog = true },
                        enabled = !uiState.isLoading && !uiState.isExportingPdf && uiState.scouts.isNotEmpty(),
                        modifier = Modifier.testTag("academic_print_pdf_btn")
                    ) {
                        if (uiState.isExportingPdf) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = stringResource(id = R.string.academic_results_print_pdf),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .testTag("academic_results_loading")
                    )
                }

                uiState.errorMessage != null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = uiState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = { viewModel.retry() },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("academic_results_retry_btn")
                        ) {
                            Text(text = stringResource(id = R.string.academic_results_retry))
                        }
                    }
                }

                else -> {
                    val availableTerms = remember(uiState.showCertificateTab) {
                        if (uiState.showCertificateTab) AcademicTerms.listOfTerms()
                        else AcademicTerms.regularTerms()
                    }
                    val visibleScouts = uiState.visibleScouts

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("academic_results_list"),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // بطاقة السنة الدراسية وحالة قفل الفصل الحالي
                        item(key = "header") {
                            AcademicHeaderCard(
                                schoolYear = uiState.schoolYear,
                                selectedTerm = uiState.selectedTerm,
                                isTermOpen = uiState.isSelectedTermOpen,
                                isMainLeader = uiState.isMainLeader,
                                isToggling = uiState.isTogglingLock,
                                onToggleLock = {
                                    viewModel.toggleTermOpen(
                                        term = uiState.selectedTerm,
                                        open = !uiState.isSelectedTermOpen
                                    )
                                }
                            )
                        }

                        // تبويبات الفصول الدراسية
                        item(key = "term_tabs") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                availableTerms.forEach { termKey ->
                                    val selected = uiState.selectedTerm == termKey
                                    val open = AcademicResultsRules.isTermOpen(uiState.config, termKey)
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.selectTerm(termKey) },
                                        label = {
                                            Text(
                                                text = stringResource(id = termLabelRes(termKey)),
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (open) Icons.Default.LockOpen else Icons.Default.Lock,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("academic_term_tab_${termKey.lowercase()}")
                                    )
                                }
                            }
                        }

                        // شريط تنبيه القفل أو صلاحية العرض فقط
                        if (!uiState.isSelectedTermOpen || !uiState.isMainLeader) {
                            item(key = "status_banner") {
                                val bannerText = if (!uiState.isMainLeader) {
                                    stringResource(id = R.string.academic_results_view_only_hint)
                                } else {
                                    stringResource(id = R.string.academic_results_locked_banner)
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("academic_status_banner"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (!uiState.isSelectedTermOpen) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (!uiState.isSelectedTermOpen) Icons.Default.Lock else Icons.Default.School,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = bannerText,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        // حالة فارغة
                        if (visibleScouts.isEmpty()) {
                            item(key = "empty_state") {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surface
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.School,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Text(
                                            text = if (uiState.selectedTerm == AcademicTerms.CERTIFICATE) {
                                                stringResource(id = R.string.academic_results_no_eligible_scouts)
                                            } else {
                                                stringResource(id = R.string.academic_results_empty)
                                            },
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            items(
                                items = visibleScouts,
                                key = { it.id }
                            ) { scout ->
                                val result = uiState.resultFor(scout.id, uiState.selectedTerm)
                                val maxScale = AcademicResultsRules.maxScaleFor(scout, uiState.selectedTerm)
                                AcademicScoutRowCard(
                                    scout = scout,
                                    result = result,
                                    maxScale = maxScale,
                                    canEdit = uiState.canEditSelectedTerm,
                                    onEditClick = { viewModel.openEditDialog(scout) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // نافذة إدخال / تعديل النتيجة الدراسية
    val editingScout = uiState.editingScout
    if (editingScout != null) {
        val existingResult = uiState.resultFor(editingScout.id, uiState.selectedTerm)
        val maxScale = AcademicResultsRules.maxScaleFor(editingScout, uiState.selectedTerm)
        AcademicResultEditDialog(
            scout = editingScout,
            termLabel = stringResource(id = termLabelRes(uiState.selectedTerm)),
            maxScale = maxScale,
            existingResult = existingResult,
            isSaving = uiState.isSaving,
            validationError = uiState.editValidationError,
            onInputChanged = { viewModel.clearEditValidationError() },
            onSave = { avgText, noteText ->
                viewModel.saveResult(
                    scoutId = editingScout.id,
                    term = uiState.selectedTerm,
                    rawAverage = avgText,
                    note = noteText
                )
            },
            onDelete = {
                viewModel.deleteResult(
                    scoutId = editingScout.id,
                    term = uiState.selectedTerm
                )
            },
            onDismiss = { viewModel.dismissEditDialog() }
        )
    }

    // نافذة اختيار ترتيب تقرير PDF
    if (showSortDialog) {
        AcademicPdfSortDialog(
            initialSortMode = uiState.sortMode,
            onConfirm = { chosenMode ->
                showSortDialog = false
                viewModel.exportAndSharePdf(
                    context = context,
                    sortMode = chosenMode,
                    terms = terms
                )
            },
            onDismiss = { showSortDialog = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AcademicHeaderCard(
    schoolYear: String,
    selectedTerm: String,
    isTermOpen: Boolean,
    isMainLeader: Boolean,
    isToggling: Boolean,
    onToggleLock: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(id = R.string.academic_results_school_year_format, schoolYear),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(id = termLabelRes(selectedTerm)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isTermOpen) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isTermOpen) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = null,
                            tint = if (isTermOpen) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                id = if (isTermOpen) R.string.academic_results_open_chip
                                else R.string.academic_results_locked_chip
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isTermOpen) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (isMainLeader) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleLock,
                        enabled = !isToggling,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isTermOpen) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("academic_toggle_term_lock_btn")
                    ) {
                        if (isToggling) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = if (isTermOpen) Icons.Default.Lock else Icons.Default.LockOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                id = if (isTermOpen) R.string.academic_results_close_button
                                else R.string.academic_results_open_button
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AcademicScoutRowCard(
    scout: Scout,
    result: AcademicResult?,
    maxScale: Int,
    canEdit: Boolean,
    onEditClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("academic_scout_row_${scout.id}"),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = scout.fullName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = stringResource(id = academicLevelLabelRes(scout.academicLevelCode)),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                if (result != null && result.note.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Notes,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = result.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // عرض المعدل
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (result != null) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                }
            ) {
                Text(
                    text = if (result != null) {
                        String.format(Locale.US, "%.2f / %d", result.average, maxScale)
                    } else {
                        "—"
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = if (result != null) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }

            // زر التعديل (متاح فقط للقائد الرئيسي وعندما يكون الفصل مفتوحاً)
            IconButton(
                onClick = onEditClick,
                enabled = canEdit,
                modifier = Modifier.testTag("academic_edit_btn_${scout.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = stringResource(id = R.string.academic_results_edit_title),
                    tint = if (canEdit) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    }
                )
            }
        }
    }
}

@Composable
private fun AcademicResultEditDialog(
    scout: Scout,
    termLabel: String,
    maxScale: Int,
    existingResult: AcademicResult?,
    isSaving: Boolean,
    validationError: EditValidationError?,
    onInputChanged: () -> Unit,
    onSave: (averageText: String, noteText: String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var averageText by remember(scout.id, existingResult?.id) {
        mutableStateOf(
            existingResult?.let { String.format(Locale.US, "%.2f", it.average) }.orEmpty()
        )
    }
    var noteText by remember(scout.id, existingResult?.id) {
        mutableStateOf(existingResult?.note.orEmpty())
    }

    val errorString = when (validationError) {
        is EditValidationError.InvalidAverage ->
            stringResource(id = R.string.academic_results_invalid_average_format, validationError.maxScale)
        EditValidationError.CertificateOnlyM4S3 ->
            stringResource(id = R.string.academic_results_certificate_only_m4_s3)
        EditValidationError.TermLocked ->
            stringResource(id = R.string.academic_results_locked_banner)
        null -> null
    }

    AppAlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = {
            Text(
                text = stringResource(id = R.string.academic_results_edit_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "${scout.fullName} — $termLabel (/ $maxScale)",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary
                )

                OutlinedTextField(
                    value = averageText,
                    onValueChange = {
                        averageText = it
                        onInputChanged()
                    },
                    label = { Text("${stringResource(id = R.string.academic_results_avg_placeholder)} (0 - $maxScale)") },
                    singleLine = true,
                    isError = errorString != null,
                    supportingText = errorString?.let { msg ->
                        {
                            Text(
                                text = msg,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("academic_avg_input")
                )

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text(stringResource(id = R.string.academic_results_note_placeholder)) },
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("academic_note_input")
                )

                if (existingResult != null) {
                    OutlinedButton(
                        onClick = onDelete,
                        enabled = !isSaving,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("academic_delete_result_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(id = R.string.academic_results_delete_result))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(averageText, noteText) },
                enabled = !isSaving,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("academic_save_result_btn")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(text = stringResource(id = R.string.action_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(text = stringResource(id = R.string.cancel_action))
            }
        }
    )
}

@Composable
private fun AcademicPdfSortDialog(
    initialSortMode: AcademicResultsSortMode,
    onConfirm: (AcademicResultsSortMode) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedMode by remember { mutableStateOf(initialSortMode) }
    val options = listOf(
        AcademicResultsSortMode.ALPHABETICAL to R.string.academic_results_sort_alpha,
        AcademicResultsSortMode.BY_AVERAGE to R.string.academic_results_sort_avg,
        AcademicResultsSortMode.BY_LEVEL_AND_AVERAGE to R.string.academic_results_sort_level_avg,
        AcademicResultsSortMode.BY_LEVEL_AND_GENERAL_AVERAGE to R.string.academic_sort_by_level_and_general_average
    )

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(id = R.string.academic_results_sort_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { (mode, labelRes) ->
                    Surface(
                        onClick = { selectedMode = mode },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selectedMode == mode) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("academic_sort_option_${mode.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedMode == mode,
                                onClick = { selectedMode = mode }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = labelRes),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedMode) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("academic_pdf_confirm_btn")
            ) {
                Text(text = stringResource(id = R.string.academic_results_print_pdf))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(text = stringResource(id = R.string.cancel_action))
            }
        }
    )
}
