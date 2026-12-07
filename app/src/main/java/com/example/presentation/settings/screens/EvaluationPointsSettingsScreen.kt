package com.example.presentation.settings.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Score
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.settings.replaceCustomWords
import com.example.presentation.common.AppAlertDialog
import com.example.presentation.common.CustomTopAppBar
import com.example.presentation.common.LocalAppTerms
import com.example.presentation.settings.SettingsEvent
import com.example.presentation.settings.SettingsViewModel
import com.example.presentation.settings.components.AddCriteriaDialog
import com.example.presentation.settings.components.EvaluationCriterionItem
import com.example.presentation.settings.components.PointSettingRow

/**
 * شاشة إعدادات التقييم والنقاط (EvaluationPointsSettingsScreen)
 * خاصة بالقائد الرئيسي: سلم التنقيط الكشفي، نقاط شارات الكفاية والهواية، ومعايير التقييم الديناميكية.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EvaluationPointsSettingsScreen(
    viewModel: SettingsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isMainLeader by viewModel.isMainLeader.collectAsStateWithLifecycle()
    val terms = LocalAppTerms.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is SettingsEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
                else -> {}
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CustomTopAppBar(
                title = stringResource(id = R.string.settings_eval_points_title),
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("eval_points_settings_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.back_action),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        if (uiState.isLoading || uiState.isLoadingPoints) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // بطاقة توضيحية حول نظام النقاط
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Score,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.settings_points_section),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = replaceCustomWords(
                                    "يُطبَّق سلّم النقاط هذا حصرياً على أنشطة 'اجتماع تدريبي' لتحفيز ${terms.scoutPluralDefinite} على المواظبة والانضباط.",
                                    terms
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                // عناصر تعديل النقاط (قاعدة الأساس 10 + المؤثرات)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        PointSettingRow(
                            label = stringResource(id = R.string.settings_base_points),
                            points = uiState.basePoints,
                            badgeColor = MaterialTheme.colorScheme.primary,
                            onDecrement = { viewModel.onBasePointsChanged(uiState.basePoints - 1) },
                            onIncrement = { viewModel.onBasePointsChanged(uiState.basePoints + 1) },
                            tag = "base_points"
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_early_bonus),
                            points = uiState.earlyBonus,
                            badgeColor = Color(0xFF2E7D32),
                            prefix = "+",
                            onDecrement = { viewModel.onEarlyBonusChanged(uiState.earlyBonus - 1) },
                            onIncrement = { viewModel.onEarlyBonusChanged(uiState.earlyBonus + 1) },
                            tag = "early_bonus"
                        )

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_late_deduction),
                            points = uiState.lateDeduction,
                            badgeColor = Color(0xFFF57C00),
                            prefix = "-",
                            onDecrement = { viewModel.onLateDeductionChanged(uiState.lateDeduction - 1) },
                            onIncrement = { viewModel.onLateDeductionChanged(uiState.lateDeduction + 1) },
                            tag = "late_deduction"
                        )

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_very_late_deduction),
                            points = uiState.veryLateDeduction,
                            badgeColor = Color(0xFFE64A19),
                            prefix = "-",
                            onDecrement = { viewModel.onVeryLateDeductionChanged(uiState.veryLateDeduction - 1) },
                            onIncrement = { viewModel.onVeryLateDeductionChanged(uiState.veryLateDeduction + 1) },
                            tag = "very_late_deduction"
                        )

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_excused_deduction),
                            points = uiState.excusedDeduction,
                            badgeColor = Color(0xFF0288D1),
                            prefix = "-",
                            onDecrement = { viewModel.onExcusedDeductionChanged(uiState.excusedDeduction - 1) },
                            onIncrement = { viewModel.onExcusedDeductionChanged(uiState.excusedDeduction + 1) },
                            tag = "excused_deduction"
                        )

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_unexcused_deduction),
                            points = uiState.unexcusedDeduction,
                            badgeColor = MaterialTheme.colorScheme.error,
                            prefix = "-",
                            onDecrement = { viewModel.onUnexcusedDeductionChanged(uiState.unexcusedDeduction - 1) },
                            onIncrement = { viewModel.onUnexcusedDeductionChanged(uiState.unexcusedDeduction + 1) },
                            tag = "unexcused_deduction"
                        )

                        // ملخص الحصيلة النهائية للنقاط
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "الصافي المحتسب لكل حالة حضور:",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "حاضر: ${uiState.presentPoints} • متأخر: ${uiState.latePoints} • متأخر جداً: ${uiState.veryLatePoints} • بعذر: ${uiState.absentExcusedPoints} • بدون عذر: ${uiState.absentUnexcusedPoints}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // قسم إعدادات التقييم التربوي (نقاط شارات الكفاية والهواية الإضافية)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.settings_educational_eval_section),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(id = R.string.settings_educational_eval_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        PointSettingRow(
                            label = stringResource(id = R.string.settings_kafaa_badge_points),
                            points = uiState.kafaaBadgePoints,
                            badgeColor = Color(0xFF1B5E20),
                            prefix = "+",
                            onDecrement = { viewModel.onKafaaBadgePointsChanged(uiState.kafaaBadgePoints - 1) },
                            onIncrement = { viewModel.onKafaaBadgePointsChanged(uiState.kafaaBadgePoints + 1) },
                            tag = "kafaa_badge_points"
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                        PointSettingRow(
                            label = stringResource(id = R.string.settings_extra_hobby_badge_points),
                            points = uiState.extraHobbyBadgePoints,
                            badgeColor = Color(0xFF0D47A1),
                            prefix = "+",
                            onDecrement = { viewModel.onExtraHobbyBadgePointsChanged(uiState.extraHobbyBadgePoints - 1) },
                            onIncrement = { viewModel.onExtraHobbyBadgePointsChanged(uiState.extraHobbyBadgePoints + 1) },
                            tag = "extra_hobby_badge_points"
                        )
                    }
                }

                // أزرار الحفظ واستعادة الافتراضي لسلم التنقيط والتقييم التربوي (للقائد الرئيسي فقط)
                if (!isMainLeader) {
                    Text(
                        text = "تعديل سلم التنقيط وحفظه متاح للقائد الرئيسي فقط",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.resetToDefaults() },
                        enabled = isMainLeader && !uiState.isSaving && !uiState.isSavingPoints,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("reset_defaults_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(id = R.string.action_reset_defaults))
                    }

                    Button(
                        onClick = { viewModel.saveSettings() },
                        enabled = isMainLeader && !uiState.isSaving && !uiState.isSavingPoints,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_settings_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (uiState.isSavingPoints) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(id = R.string.action_save_settings))
                        }
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                // قسم معايير التقييم الديناميكية (Dynamic Evaluation Criteria)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Score,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.settings_eval_section),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(id = R.string.settings_eval_section_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "المعايير المعتمدة (${uiState.criteriaList.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Button(
                                onClick = { viewModel.openAddCriteriaDialog() },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("add_criteria_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(id = R.string.settings_eval_add))
                            }
                        }

                        if (uiState.isLoadingCriteria) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            }
                        } else if (uiState.criteriaList.isEmpty()) {
                            Text(
                                text = stringResource(id = R.string.settings_eval_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else {
                            uiState.criteriaList.forEach { criterion ->
                                EvaluationCriterionItem(
                                    criterion = criterion,
                                    onDelete = { viewModel.onDeleteCriteriaClicked(criterion) }
                                )
                            }
                        }
                    }
                }
            }
        }

        AddCriteriaDialog(
            isOpen = uiState.isAddCriteriaDialogOpen,
            onDismiss = { viewModel.closeAddCriteriaDialog() },
            onConfirm = { name, maxScore, type ->
                viewModel.addCriteria(name, maxScore, type)
            },
            isSaving = uiState.isSavingCriteria
        )

        val pendingDelete = uiState.pendingDeleteCriteria
        if (pendingDelete != null) {
            val isDeletingCriteria = uiState.isDeletingCriteria
            AppAlertDialog(
                onDismissRequest = { if (!isDeletingCriteria) viewModel.onDeleteCriteriaDismissed() },
                properties = DialogProperties(
                    dismissOnBackPress = !isDeletingCriteria,
                    dismissOnClickOutside = !isDeletingCriteria
                ),
                title = {
                    Text(
                        text = stringResource(id = R.string.settings_delete_criteria_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                text = {
                    Text(
                        text = stringResource(id = R.string.settings_delete_criteria_body_format, pendingDelete.name),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = { viewModel.onDeleteCriteriaConfirmed() },
                        enabled = !isDeletingCriteria,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.testTag("confirm_delete_criteria_button")
                    ) {
                        if (isDeletingCriteria) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text(stringResource(id = R.string.action_delete))
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { viewModel.onDeleteCriteriaDismissed() },
                        enabled = !isDeletingCriteria,
                        modifier = Modifier.testTag("cancel_delete_criteria_button")
                    ) {
                        Text(stringResource(id = R.string.action_cancel))
                    }
                }
            )
        }
    }
}
