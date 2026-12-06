package com.example.presentation.activity

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import com.example.presentation.common.AppAlertDialog
import com.example.presentation.common.AppDatePickerDialog
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import com.example.presentation.common.CustomTopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.activity.ActivityType
import com.example.domain.common.AppTimeZone
import com.example.presentation.common.LocalAppTerms
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * استمارة إضافة وتعديل النشاط الكشفي (Activity Form Screen)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityFormScreen(
    activityId: String?,
    viewModel: ActivityViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val terms = LocalAppTerms.current
    val formState by viewModel.formUiState.collectAsStateWithLifecycle()
    val approvedLeaders by viewModel.approvedLeaders.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    val dateFormatter = remember { com.example.domain.common.AppTimeZone.newDateFormat("yyyy/MM/dd", com.example.presentation.common.AppLocale.AR_DZ) }

    var typeDropdownExpanded by remember { mutableStateOf(false) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var showStartTimePicker by remember { mutableStateOf(false) }
    var showEndTimePicker by remember { mutableStateOf(false) }
    var showLeadersPickerDialog by remember { mutableStateOf(false) }

    LaunchedEffect(activityId) {
        viewModel.initForm(activityId)
    }

    LaunchedEffect(formState.isSavedSuccess) {
        if (formState.isSavedSuccess) {
            viewModel.resetFormSuccess()
            onNavigateBack()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBar = {
            CustomTopAppBar(
                title = if (activityId.isNullOrBlank()) {
                    stringResource(id = R.string.add_activity_button)
                } else {
                    stringResource(id = R.string.edit_activity_title)
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("activity_form_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(id = R.string.cancel_action),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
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
            if (formState.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .testTag("activity_form_loading"),
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // رسالة الخطأ العامة
                    AnimatedVisibility(
                        visible = formState.generalError != null,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        formState.generalError?.let { err ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = err,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }

                    // بطاقة 1: عنوان ونوع النشاط
                    FormCard(title = stringResource(id = R.string.section_activity_basic_info)) {
                        // عنوان النشاط
                        OutlinedTextField(
                            value = formState.title,
                            onValueChange = viewModel::onFormTitleChanged,
                            label = {
                                Text(
                                    text = stringResource(id = R.string.activity_title_label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Title,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            maxLines = 3,
                            isError = formState.titleError != null,
                            supportingText = {
                                formState.titleError?.let { errRes ->
                                    Text(
                                        text = stringResource(id = errRes),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Next
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .testTag("form_activity_title_input"),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        // نوع النشاط (ExposedDropdownMenu)
                        ExposedDropdownMenuBox(
                            expanded = typeDropdownExpanded,
                            onExpandedChange = { typeDropdownExpanded = !typeDropdownExpanded }
                        ) {
                            OutlinedTextField(
                                value = ActivityType.fromKey(formState.type).displayLabel(terms),
                                onValueChange = {},
                                readOnly = true,
                                maxLines = 3,
                                label = {
                                    Text(
                                        text = stringResource(id = R.string.activity_type_label),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = ActivityFormatters.getIconForType(ActivityType.fromKey(formState.type)),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeDropdownExpanded)
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .testTag("form_activity_type_dropdown"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                )
                            )
                            ExposedDropdownMenu(
                                expanded = typeDropdownExpanded,
                                onDismissRequest = { typeDropdownExpanded = false }
                            ) {
                                ActivityType.entries.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.displayLabel(terms)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = ActivityFormatters.getIconForType(item),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        onClick = {
                                            viewModel.onFormTypeChanged(item.key)
                                            typeDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // تفعيل تحصيل الاشتراكات المالية
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("form_collect_subscriptions_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(id = R.string.collect_subscriptions_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(id = R.string.collect_subscriptions_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = formState.collectSubscriptions,
                                onCheckedChange = viewModel::onFormCollectSubscriptionsChanged,
                                modifier = Modifier.testTag("form_collect_subscriptions_switch")
                            )
                        }

                        // حقل قيمة الاشتراك المخصصة للأنشطة غير التدريبية (رحلات، مخيمات...)
                        val showCustomSubscriptionField = formState.type != ActivityType.TRAINING_MEETING.key && formState.collectSubscriptions
                        AnimatedVisibility(
                            visible = showCustomSubscriptionField,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = formState.customSubscriptionAmountInput,
                                    onValueChange = viewModel::onFormCustomSubscriptionAmountChanged,
                                    label = {
                                        Text(
                                            text = stringResource(id = R.string.custom_subscription_amount_label),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Payments,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Next
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .testTag("form_custom_subscription_amount_input"),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                    )
                                )
                            }
                        }
                    }

                    // بطاقة مواضيع الاجتماع (تظهر فقط عند اختيار نوع نشاط اجتماعي)
                    val isMeetingType = ActivityType.fromKey(formState.type).isMeetingType()
                    AnimatedVisibility(
                        visible = isMeetingType,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        FormCard(title = stringResource(id = R.string.section_meeting_topics)) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                formState.meetingTopics.forEachIndexed { index, topic ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = topic,
                                            onValueChange = { viewModel.onUpdateTopic(index, it) },
                                            label = {
                                                Text(
                                                    text = "${stringResource(id = R.string.label_topic)} ${index + 1}",
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 56.dp)
                                                .testTag("form_meeting_topic_$index"),
                                            shape = RoundedCornerShape(12.dp),
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = { viewModel.onRemoveTopic(index) },
                                                    modifier = Modifier.testTag("remove_topic_$index")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Clear,
                                                        contentDescription = stringResource(id = R.string.cancel_action),
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                        )
                                    }
                                }

                                TextButton(
                                    onClick = { viewModel.onAddTopic() },
                                    modifier = Modifier
                                        .align(Alignment.Start)
                                        .testTag("add_topic_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(id = R.string.action_add_topic),
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    // بطاقة 2: التواريخ والمواعيد
                    val useStackedDatePickers = LocalDensity.current.fontScale >= 1.3f
                    FormCard(title = stringResource(id = R.string.activity_date_label)) {
                        val startDateLabel = stringResource(id = R.string.activity_start_date_label)
                        val endDateLabel = stringResource(id = R.string.activity_end_date_label)
                        val startDateText = dateFormatter.format(Date(formState.startDate))
                        val endDateText = dateFormatter.format(Date(formState.endDate))
                        val endDateErrorText = formState.endDateError?.let { stringResource(id = it) }

                        // تاريخ البداية وتاريخ النهاية
                        if (useStackedDatePickers) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ActivityDateTimePickerCard(
                                    label = startDateLabel,
                                    value = startDateText,
                                    placeholder = "",
                                    icon = Icons.Default.CalendarMonth,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showStartDatePicker = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                ActivityDateTimePickerCard(
                                    label = endDateLabel,
                                    value = endDateText,
                                    placeholder = "",
                                    icon = Icons.Default.CalendarMonth,
                                    isError = endDateErrorText != null,
                                    errorText = endDateErrorText,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showEndDatePicker = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                ActivityDateTimePickerCard(
                                    label = startDateLabel,
                                    value = startDateText,
                                    placeholder = "",
                                    icon = Icons.Default.CalendarMonth,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showStartDatePicker = true
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                ActivityDateTimePickerCard(
                                    label = endDateLabel,
                                    value = endDateText,
                                    placeholder = "",
                                    icon = Icons.Default.CalendarMonth,
                                    isError = endDateErrorText != null,
                                    errorText = endDateErrorText,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showEndDatePicker = true
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // وقت البداية ووقت النهاية (اختياري)
                        val startTimeLabel = stringResource(id = R.string.activity_start_time_label)
                        val endTimeLabel = stringResource(id = R.string.activity_end_time_label)
                        val startTimeValue = if (formState.startTime.isNotBlank()) {
                            ActivityFormatters.formatTimeArabic(formState.startTime)
                        } else {
                            ""
                        }
                        val endTimeValue = if (formState.endTime.isNotBlank()) {
                            ActivityFormatters.formatTimeArabic(formState.endTime)
                        } else {
                            ""
                        }

                        if (useStackedDatePickers) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ActivityDateTimePickerCard(
                                    label = startTimeLabel,
                                    value = startTimeValue,
                                    placeholder = "بدون وقت",
                                    icon = Icons.Default.AccessTime,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showStartTimePicker = true
                                    },
                                    onClear = if (formState.startTime.isNotBlank()) {
                                        { viewModel.onFormStartTimeChanged("") }
                                    } else null,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                ActivityDateTimePickerCard(
                                    label = endTimeLabel,
                                    value = endTimeValue,
                                    placeholder = "بدون وقت",
                                    icon = Icons.Default.AccessTime,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showEndTimePicker = true
                                    },
                                    onClear = if (formState.endTime.isNotBlank()) {
                                        { viewModel.onFormEndTimeChanged("") }
                                    } else null,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                ActivityDateTimePickerCard(
                                    label = startTimeLabel,
                                    value = startTimeValue,
                                    placeholder = "بدون وقت",
                                    icon = Icons.Default.AccessTime,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showStartTimePicker = true
                                    },
                                    onClear = if (formState.startTime.isNotBlank()) {
                                        { viewModel.onFormStartTimeChanged("") }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                                ActivityDateTimePickerCard(
                                    label = endTimeLabel,
                                    value = endTimeValue,
                                    placeholder = "بدون وقت",
                                    icon = Icons.Default.AccessTime,
                                    onClick = {
                                        focusManager.clearFocus()
                                        showEndTimePicker = true
                                    },
                                    onClear = if (formState.endTime.isNotBlank()) {
                                        { viewModel.onFormEndTimeChanged("") }
                                    } else null,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // بطاقة 3: المكان والمسؤول
                    FormCard(title = stringResource(id = R.string.section_activity_leadership)) {
                        // المكان
                        OutlinedTextField(
                            value = formState.location,
                            onValueChange = viewModel::onFormLocationChanged,
                            label = {
                                Text(
                                    text = stringResource(id = R.string.activity_location_label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            maxLines = 3,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Next
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .testTag("form_activity_location_input"),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // اختيار القادة المسؤولين
                        Text(
                            text = stringResource(id = R.string.activity_responsible_plural_label),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedButton(
                            onClick = {
                                focusManager.clearFocus()
                                showLeadersPickerDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("choose_responsible_leaders_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.action_choose_responsible_leaders),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }

                        if (formState.selectedLeaderNames.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("selected_leaders_chips_row"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                formState.selectedLeaderNames.forEach { leaderName ->
                                    InputChip(
                                        selected = true,
                                        onClick = { viewModel.onRemoveSelectedLeader(leaderName) },
                                        label = {
                                            Text(
                                                text = leaderName,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = stringResource(id = R.string.cancel_action),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = InputChipDefaults.inputChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(10.dp))

                        // قسم أشخاص آخرون (نصوص حرة ديناميكية)
                        DynamicTextListSection(
                            title = stringResource(id = R.string.other_responsible_people_label),
                            icon = Icons.Default.Person,
                            items = formState.otherResponsibleNames,
                            itemLabelPrefix = stringResource(id = R.string.label_other_person),
                            addButtonLabel = "+ ${stringResource(id = R.string.action_add_other_person)}",
                            onAddItem = viewModel::onAddOtherResponsible,
                            onUpdateItem = viewModel::onUpdateOtherResponsible,
                            onRemoveItem = viewModel::onRemoveOtherResponsible,
                            fieldTagPrefix = "form_other_responsible",
                            removeTagPrefix = "remove_other_responsible",
                            addButtonTag = "add_other_responsible_button",
                            maxLines = 2
                        )
                    }

                    // بطاقة 4: الأهداف التربوية والأدوات والملاحظات
                    FormCard(title = stringResource(id = R.string.section_activity_objectives_tools)) {
                        // الأهداف التربوية
                        DynamicTextListSection(
                            title = stringResource(id = R.string.activity_objectives_label),
                            icon = Icons.AutoMirrored.Filled.FactCheck,
                            items = formState.objectivesList,
                            itemLabelPrefix = stringResource(id = R.string.label_objective),
                            addButtonLabel = "+ ${stringResource(id = R.string.action_add_objective)}",
                            onAddItem = viewModel::onAddObjective,
                            onUpdateItem = viewModel::onUpdateObjective,
                            onRemoveItem = viewModel::onRemoveObjective,
                            fieldTagPrefix = "form_activity_objective",
                            removeTagPrefix = "remove_activity_objective",
                            addButtonTag = "add_objective_button"
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(12.dp))

                        // الأدوات واللوازم
                        DynamicTextListSection(
                            title = stringResource(id = R.string.activity_tools_label),
                            icon = Icons.Default.Handyman,
                            items = formState.toolsList,
                            itemLabelPrefix = stringResource(id = R.string.label_tool),
                            addButtonLabel = "+ ${stringResource(id = R.string.action_add_tool)}",
                            onAddItem = viewModel::onAddTool,
                            onUpdateItem = viewModel::onUpdateTool,
                            onRemoveItem = viewModel::onRemoveTool,
                            fieldTagPrefix = "form_activity_tool",
                            removeTagPrefix = "remove_activity_tool",
                            addButtonTag = "add_tool_button"
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(12.dp))

                        // ملاحظات
                        DynamicTextListSection(
                            title = stringResource(id = R.string.notes_label),
                            icon = Icons.AutoMirrored.Filled.Notes,
                            items = formState.notesList,
                            itemLabelPrefix = stringResource(id = R.string.label_note),
                            addButtonLabel = "+ ${stringResource(id = R.string.action_add_note)}",
                            onAddItem = viewModel::onAddNote,
                            onUpdateItem = viewModel::onUpdateNote,
                            onRemoveItem = viewModel::onRemoveNote,
                            fieldTagPrefix = "form_activity_note",
                            removeTagPrefix = "remove_activity_note",
                            addButtonTag = "add_note_button"
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // زر الحفظ
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            viewModel.saveActivity()
                        },
                        enabled = !formState.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .testTag("save_activity_submit_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        if (formState.isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.5.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(id = R.string.saving))
                        } else {
                            Icon(
                                imageVector = Icons.Default.Save,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(id = R.string.save_activity_button),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }
        }
    }

    // منتقي تاريخ البداية
    if (showStartDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = AppTimeZone.toPickerMillis(formState.startDate)
        )
        AppDatePickerDialog(
            onDismissRequest = { showStartDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        viewModel.onFormStartDateChanged(
                            AppTimeZone.fromPickerMillis(it, keepTimeOfDayFrom = formState.startDate)
                        )
                    }
                    showStartDatePicker = false
                }) {
                    Text(stringResource(id = R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartDatePicker = false }) {
                    Text(stringResource(id = R.string.cancel_action))
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    // منتقي تاريخ النهاية
    if (showEndDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = AppTimeZone.toPickerMillis(formState.endDate)
        )
        AppDatePickerDialog(
            onDismissRequest = { showEndDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        viewModel.onFormEndDateChanged(
                            AppTimeZone.fromPickerMillis(it, keepTimeOfDayFrom = formState.endDate)
                        )
                    }
                    showEndDatePicker = false
                }) {
                    Text(stringResource(id = R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEndDatePicker = false }) {
                    Text(stringResource(id = R.string.cancel_action))
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    // منتقي وقت البداية
    if (showStartTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = if (formState.startTime.contains(":")) formState.startTime.split(":")[0].toIntOrNull() ?: 9 else 9,
            initialMinute = if (formState.startTime.contains(":")) formState.startTime.split(":")[1].toIntOrNull() ?: 0 else 0,
            is24Hour = true
        )
        AppAlertDialog(
            onDismissRequest = { showStartTimePicker = false },
            title = { Text(stringResource(id = R.string.activity_start_time_label)) },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(onClick = {
                    val formatted = String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                    viewModel.onFormStartTimeChanged(formatted)
                    showStartTimePicker = false
                }) {
                    Text(stringResource(id = R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStartTimePicker = false }) {
                    Text(stringResource(id = R.string.cancel_action))
                }
            }
        )
    }

    // منتقي وقت النهاية
    if (showEndTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = if (formState.endTime.contains(":")) formState.endTime.split(":")[0].toIntOrNull() ?: 17 else 17,
            initialMinute = if (formState.endTime.contains(":")) formState.endTime.split(":")[1].toIntOrNull() ?: 0 else 0,
            is24Hour = true
        )
        AppAlertDialog(
            onDismissRequest = { showEndTimePicker = false },
            title = { Text(stringResource(id = R.string.activity_end_time_label)) },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(onClick = {
                    val formatted = String.format(Locale.US, "%02d:%02d", timePickerState.hour, timePickerState.minute)
                    viewModel.onFormEndTimeChanged(formatted)
                    showEndTimePicker = false
                }) {
                    Text(stringResource(id = R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showEndTimePicker = false }) {
                    Text(stringResource(id = R.string.cancel_action))
                }
            }
        )
    }

    // حوار اختيار القادة المسؤولين (متعدد)
    if (showLeadersPickerDialog) {
        AppAlertDialog(
            onDismissRequest = { showLeadersPickerDialog = false },
            modifier = Modifier.testTag("responsible_leaders_picker_dialog"),
            title = { Text(stringResource(id = R.string.action_choose_responsible_leaders)) },
            text = {
                if (approvedLeaders.isEmpty()) {
                    Text(
                        text = stringResource(id = R.string.no_approved_leaders_available),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        approvedLeaders.forEach { leader ->
                            val leaderName = leader.fullName.trim()
                            val isSelected = leaderName in formState.selectedLeaderNames
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable { viewModel.onToggleResponsibleLeader(leaderName) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .testTag("leader_option_${leader.uid}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { viewModel.onToggleResponsibleLeader(leaderName) }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = leaderName.ifBlank { stringResource(id = R.string.scout_leader_default_title) },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLeadersPickerDialog = false }) {
                    Text(stringResource(id = R.string.done_action))
                }
            }
        )
    }
}

@Composable
private fun DynamicTextListSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    items: List<String>,
    itemLabelPrefix: String,
    addButtonLabel: String,
    onAddItem: () -> Unit,
    onUpdateItem: (Int, String) -> Unit,
    onRemoveItem: (Int) -> Unit,
    fieldTagPrefix: String,
    removeTagPrefix: String,
    addButtonTag: String,
    maxLines: Int = 3
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        items.forEachIndexed { index, value ->
            OutlinedTextField(
                value = value,
                onValueChange = { onUpdateItem(index, it) },
                label = {
                    Text(
                        text = "$itemLabelPrefix ${index + 1}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                maxLines = maxLines,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("${fieldTagPrefix}_$index"),
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    IconButton(
                        onClick = { onRemoveItem(index) },
                        modifier = Modifier.testTag("${removeTagPrefix}_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = stringResource(id = R.string.cancel_action),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
        }

        TextButton(
            onClick = onAddItem,
            modifier = Modifier
                .align(Alignment.Start)
                .heightIn(min = 48.dp)
                .testTag(addButtonTag)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = addButtonLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun FormCard(
    title: String,
    content: @Composable () -> Unit
) {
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
                .padding(16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 12.dp)
            )
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityDateTimePickerCard(
    label: String,
    value: String,
    placeholder: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    errorText: String? = null,
    onClear: (() -> Unit)? = null
) {
    val borderColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.outline
    }
    Column(modifier = modifier) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, borderColor),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(16.dp)
                            .align(Alignment.CenterVertically)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val hasValue = value.isNotBlank()
                    Text(
                        text = if (hasValue) value else placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (hasValue) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (onClear != null) {
                        IconButton(onClick = onClear) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(id = R.string.cancel_action),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp)
            )
        }
    }
}
