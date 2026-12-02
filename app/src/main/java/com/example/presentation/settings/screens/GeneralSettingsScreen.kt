package com.example.presentation.settings.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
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
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.evaluation.CriteriaType
import com.example.domain.evaluation.EvaluationCriteria
import com.example.domain.settings.replaceCustomWords
import com.example.presentation.common.AppAlertDialog
import com.example.presentation.common.CustomTopAppBar
import com.example.presentation.common.LocalAppTerms
import com.example.presentation.settings.SettingsEvent
import com.example.presentation.settings.SettingsViewModel
import com.example.presentation.settings.components.ActivityRemindersSection

/**
 * شاشة إعدادات التنقيط والتقييم (GeneralSettingsScreen)
 * تشمل: سلم التنقيط الكشفي، إعدادات شارات الكفاية والهواية، ومعايير التقييم الديناميكية.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralSettingsScreen(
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
                title = "إعدادات التنقيط والتقييم",
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("general_settings_back_btn")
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

                // فاصل بصري
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                // =============================================================
                // قسم معايير التقييم الديناميكية (Dynamic Evaluation Criteria)
                // =============================================================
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

                // فاصل بصري
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                // =============================================================
                // قسم تذكيرات الأنشطة القادمة (Activity Reminders)
                // =============================================================
                ActivityRemindersSection(
                    remindersEnabled = uiState.remindersEnabled,
                    remindDayBefore = uiState.remindDayBefore,
                    remindSameDay = uiState.remindSameDay,
                    notificationsAllowed = uiState.notificationsAllowed,
                    remindersPermissionDenied = uiState.remindersPermissionDenied,
                    onRefreshReminderState = { viewModel.refreshReminderState() },
                    onSetRemindersEnabled = { viewModel.setRemindersEnabled(it) },
                    onNotificationPermissionResult = { viewModel.onNotificationPermissionResult(it) },
                    onRemindDayBeforeChanged = { viewModel.onRemindDayBeforeChanged(it) },
                    onRemindSameDayChanged = { viewModel.onRemindSameDayChanged(it) }
                )
            }
        }

        // حوار إضافة معيار تقييم جديد
        AddCriteriaDialog(
            isOpen = uiState.isAddCriteriaDialogOpen,
            onDismiss = { viewModel.closeAddCriteriaDialog() },
            onConfirm = { name, maxScore, type ->
                viewModel.addCriteria(name, maxScore, type)
            },
            isSaving = uiState.isSavingCriteria
        )

        // حوار تأكيد حذف معيار تقييم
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

@Composable
private fun PointSettingRow(
    label: String,
    points: Int,
    badgeColor: Color,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    tag: String,
    prefix: String = "",
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = onDecrement,
                enabled = points > 0,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("decrement_$tag")
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = "إنقاص",
                    modifier = Modifier.size(18.dp)
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "$prefix$points",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("value_$tag"),
                    textAlign = TextAlign.Center
                )
            }

            FilledTonalIconButton(
                onClick = onIncrement,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("increment_$tag")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "زيادة",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun EvaluationCriterionItem(
    criterion: EvaluationCriteria,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = criterion.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (typeLabel, typeColor) = when (criterion.type) {
                        EvaluationCriteria.TYPE_QURAN, CriteriaType.QURAN.name ->
                            stringResource(id = R.string.settings_eval_type_quran) to Color(0xFF2E7D32)
                        EvaluationCriteria.TYPE_NOTEBOOK, CriteriaType.NOTEBOOK.name ->
                            stringResource(id = R.string.settings_eval_type_notebook) to Color(0xFFE64A19)
                        else ->
                            stringResource(id = R.string.settings_eval_type_leader) to MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = typeColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = typeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = typeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = "العلامة: ${criterion.maxScore}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_criterion_${criterion.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(id = R.string.settings_eval_delete),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun AddCriteriaDialog(
    isOpen: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String, maxScore: Int, type: CriteriaType) -> Unit,
    isSaving: Boolean
) {
    if (!isOpen) return

    var name by remember { mutableStateOf("") }
    var maxScore by remember { mutableIntStateOf(10) }
    var selectedType by remember { mutableStateOf(CriteriaType.LEADER_CRITERIA) }

    AppAlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !isSaving,
            dismissOnClickOutside = !isSaving
        ),
        title = {
            Text(
                text = stringResource(id = R.string.settings_eval_add),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    enabled = !isSaving,
                    label = { Text(stringResource(id = R.string.settings_eval_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_criteria_name_input"),
                    shape = RoundedCornerShape(12.dp)
                )

                // اختيار الدرجة القصوى (10 أو 20)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(id = R.string.settings_eval_max_score),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        listOf(10, 20).forEach { score ->
                            FilterChip(
                                selected = maxScore == score,
                                onClick = { if (!isSaving) maxScore = score },
                                enabled = !isSaving,
                                label = { Text("$score نقاط") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // اختيار نوع المعيار
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(id = R.string.settings_eval_type),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CriteriaType.values().forEach { type ->
                            val label = when (type) {
                                CriteriaType.LEADER_CRITERIA -> stringResource(id = R.string.settings_eval_type_leader)
                                CriteriaType.QURAN -> stringResource(id = R.string.settings_eval_type_quran)
                                CriteriaType.NOTEBOOK -> stringResource(id = R.string.settings_eval_type_notebook)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !isSaving) { selectedType = type }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedType == type,
                                    onClick = { selectedType = type },
                                    enabled = !isSaving
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, maxScore, selectedType) },
                enabled = name.isNotBlank() && !isSaving,
                modifier = Modifier.testTag("confirm_add_criteria_button")
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(stringResource(id = R.string.action_save))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving
            ) {
                Text(stringResource(id = R.string.cancel_action))
            }
        }
    )
}
