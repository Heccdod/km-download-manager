package com.abdownloadmanager.desktop.pages.scheduler

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Switch
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
@Composable
fun TaskScheduleDialog(
    itemIds: List<Long>,
    itemScheduleManager: ItemScheduleManager,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val firstId = itemIds.firstOrNull() ?: return
    val initialSettings = remember(itemIds) { itemScheduleManager.getItemSettings(firstId) }
    val hasActiveItem = remember(itemIds) { itemIds.any { itemScheduleManager.isItemActive(it) } }

    val tz = remember { TimeZone.currentSystemDefault() }
    val nowInstant = remember { Clock.System.now() }
    val nowLocal = remember { nowInstant.toLocalDateTime(tz) }

    val initStartLocal = remember(initialSettings) {
        initialSettings.scheduledStartEpochMs
            ?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz) }
            ?: (nowInstant + 1.hours).toLocalDateTime(tz)
    }
    val initStopLocal = remember(initialSettings) {
        initialSettings.scheduledStopEpochMs
            ?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz) }
            ?: (nowInstant + 2.hours).toLocalDateTime(tz)
    }

    var enableStart by remember(initialSettings) { mutableStateOf(initialSettings.scheduledStartEpochMs != null) }
    var startDateStr by remember(initialSettings) { mutableStateOf(initStartLocal.date.toString()) }
    var startTimeStr by remember(initialSettings) { mutableStateOf(formatTimeHHmm(initStartLocal.time)) }
    var pauseActiveOnSave by remember { mutableStateOf(hasActiveItem) }

    var enableStop by remember(initialSettings) { mutableStateOf(initialSettings.scheduledStopEpochMs != null) }
    var stopDateStr by remember(initialSettings) { mutableStateOf(initStopLocal.date.toString()) }
    var stopTimeStr by remember(initialSettings) { mutableStateOf(formatTimeHHmm(initStopLocal.time)) }

    var enableRetryOverride by remember(initialSettings) { mutableStateOf(initialSettings.maxRetryCount != null) }
    var retryCountStr by remember(initialSettings) { mutableStateOf((initialSettings.maxRetryCount ?: 10).toString()) }

    var openFileOnFinish by remember(initialSettings) { mutableStateOf(initialSettings.openFileOnFinish) }
    var openFolderOnFinish by remember(initialSettings) { mutableStateOf(initialSettings.openFolderOnFinish) }
    var exitAppOnFinish by remember(initialSettings) { mutableStateOf(initialSettings.exitAppOnFinish) }
    var powerActionType by remember(initialSettings) { mutableStateOf(initialSettings.powerActionTypeOnFinish) }
    var powerActionForce by remember(initialSettings) { mutableStateOf(initialSettings.powerActionUseForceOnFinish) }

    var validationError by remember { mutableStateOf<String?>(null) }
    val invalidFormatMsg = myStringResource(Res.string.task_schedule_invalid_datetime)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(500.dp)
                .clip(myShapes.defaultRounded)
                .background(myColors.background)
                .border(1.dp, myColors.onBackground / 0.14f, myShapes.defaultRounded)
        ) {
            // 标题栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(myColors.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyIcon(MyIcons.scheduler, null, Modifier.size(18.dp), tint = myColors.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = myStringResource(Res.string.task_schedule_title),
                        fontSize = myTextSizes.lg,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (itemIds.size == 1) {
                            myStringResource(Res.string.task_schedule_subtitle_single)
                        } else {
                            "${itemIds.size} ${myStringResource(Res.string.items)}"
                        },
                        fontSize = myTextSizes.xs,
                        color = myColors.onBackground / 0.65f,
                    )
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.12f))

            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. 定时开始
                SectionBox {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(myStringResource(Res.string.task_schedule_enable_start), fontWeight = FontWeight.Medium)
                            Text(
                                myStringResource(Res.string.task_schedule_enable_start_desc),
                                fontSize = myTextSizes.xs,
                                color = myColors.onBackground / 0.6f,
                            )
                        }
                        Switch(checked = enableStart, onCheckedChange = { enableStart = it })
                    }
                    if (enableStart) {
                        Spacer(Modifier.height(8.dp))
                        DateTimeInputs(
                            dateStr = startDateStr,
                            timeStr = startTimeStr,
                            onDateChange = { startDateStr = it },
                            onTimeChange = { startTimeStr = it },
                        )
                        Spacer(Modifier.height(6.dp))
                        QuickOffsetChips(
                            onMinutesOffset = { mins ->
                                val dt = (Clock.System.now() + mins.minutes).toLocalDateTime(tz)
                                startDateStr = dt.date.toString()
                                startTimeStr = formatTimeHHmm(dt.time)
                            },
                            onTonight = {
                                val today23 = LocalDateTime(nowLocal.date, LocalTime(23, 0))
                                val targetDate = if (nowLocal.time >= LocalTime(23, 0)) {
                                    nowLocal.date.plus(1, DateTimeUnit.DAY)
                                } else {
                                    nowLocal.date
                                }
                                startDateStr = targetDate.toString()
                                startTimeStr = formatTimeHHmm(today23.time)
                            }
                        )
                        if (hasActiveItem) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { pauseActiveOnSave = !pauseActiveOnSave },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CheckBox(
                                    value = pauseActiveOnSave,
                                    onValueChange = { pauseActiveOnSave = it },
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    myStringResource(Res.string.task_schedule_pause_active_now),
                                    fontSize = myTextSizes.sm,
                                )
                            }
                        }
                    }
                }

                // 2. 定时停止
                SectionBox {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(myStringResource(Res.string.task_schedule_enable_stop), fontWeight = FontWeight.Medium)
                            Text(
                                myStringResource(Res.string.task_schedule_enable_stop_desc),
                                fontSize = myTextSizes.xs,
                                color = myColors.onBackground / 0.6f,
                            )
                        }
                        Switch(checked = enableStop, onCheckedChange = { enableStop = it })
                    }
                    if (enableStop) {
                        Spacer(Modifier.height(8.dp))
                        DateTimeInputs(
                            dateStr = stopDateStr,
                            timeStr = stopTimeStr,
                            onDateChange = { stopDateStr = it },
                            onTimeChange = { stopTimeStr = it },
                        )
                        Spacer(Modifier.height(6.dp))
                        QuickOffsetChips(
                            onMinutesOffset = { mins ->
                                val dt = (Clock.System.now() + mins.minutes).toLocalDateTime(tz)
                                stopDateStr = dt.date.toString()
                                stopTimeStr = formatTimeHHmm(dt.time)
                            },
                            onTonight = {
                                val targetDate = if (nowLocal.time >= LocalTime(23, 0)) {
                                    nowLocal.date.plus(1, DateTimeUnit.DAY)
                                } else {
                                    nowLocal.date
                                }
                                stopDateStr = targetDate.toString()
                                stopTimeStr = "23:00"
                            }
                        )
                    }
                }

                // 3. 失败重试覆盖
                SectionBox {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            myStringResource(Res.string.task_schedule_retry_override),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = enableRetryOverride, onCheckedChange = { enableRetryOverride = it })
                    }
                    if (enableRetryOverride) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                myStringResource(Res.string.settings_download_max_retries_count),
                                fontSize = myTextSizes.sm,
                                modifier = Modifier.weight(1f),
                            )
                            MyTextField(
                                text = retryCountStr,
                                onTextChange = { input ->
                                    if (input.isEmpty() || input.all { it.isDigit() }) {
                                        retryCountStr = input
                                    }
                                },
                                placeholder = "0..1024",
                                textPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.width(100.dp),
                            )
                        }
                    }
                }

                // 4. 完成后动作
                SectionBox {
                    Text(
                        myStringResource(Res.string.on_completion),
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    CheckboxLine(
                        checked = openFileOnFinish,
                        label = myStringResource(Res.string.task_schedule_open_file_on_finish),
                        onToggle = { openFileOnFinish = it },
                    )
                    CheckboxLine(
                        checked = openFolderOnFinish,
                        label = myStringResource(Res.string.task_schedule_open_folder_on_finish),
                        onToggle = { openFolderOnFinish = it },
                    )
                    CheckboxLine(
                        checked = exitAppOnFinish,
                        label = myStringResource(Res.string.queue_exit_app_on_completion),
                        onToggle = { exitAppOnFinish = it },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        myStringResource(Res.string.queue_power_action_on_completion),
                        fontSize = myTextSizes.sm,
                        color = myColors.onBackground / 0.75f,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val options: List<Pair<PowerActionConfig.Type?, String>> = listOf(
                            null to myStringResource(Res.string.power_action_none),
                            PowerActionConfig.Type.Shutdown to myStringResource(Res.string.power_action_shutdown),
                            PowerActionConfig.Type.Hibernate to myStringResource(Res.string.power_action_hibernate),
                            PowerActionConfig.Type.Sleep to myStringResource(Res.string.power_action_sleep),
                        )
                        options.forEach { (type, label) ->
                            val selected = powerActionType == type
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(myShapes.defaultRounded)
                                    .background(if (selected) myColors.primary / 0.2f else myColors.surface)
                                    .border(
                                        1.dp,
                                        if (selected) myColors.primary else myColors.onBackground / 0.12f,
                                        myShapes.defaultRounded,
                                    )
                                    .clickable { powerActionType = type }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    fontSize = myTextSizes.sm,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                    if (powerActionType == PowerActionConfig.Type.Shutdown) {
                        Spacer(Modifier.height(4.dp))
                        CheckboxLine(
                            checked = powerActionForce,
                            label = myStringResource(Res.string.power_action_force),
                            onToggle = { powerActionForce = it },
                        )
                    }
                }

                validationError?.let { err ->
                    Text(err, color = myColors.error, fontSize = myTextSizes.sm)
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.12f))

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(myColors.surface / 0.5f)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionButton(
                    text = myStringResource(Res.string.task_schedule_clear),
                    onClick = {
                        scope.launch {
                            itemScheduleManager.clearTaskSchedule(itemIds)
                            onDismiss()
                        }
                    },
                )
                Spacer(Modifier.weight(1f))
                ActionButton(
                    text = myStringResource(Res.string.cancel),
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(8.dp))
                ActionButton(
                    text = myStringResource(Res.string.apply),
                    onClick = {
                        val startEpoch = if (enableStart) {
                            parseDateTimeEpochMs(startDateStr, startTimeStr, tz)
                        } else {
                            null
                        }
                        if (enableStart && startEpoch == null) {
                            validationError = invalidFormatMsg
                            return@ActionButton
                        }
                        val stopEpoch = if (enableStop) {
                            parseDateTimeEpochMs(stopDateStr, stopTimeStr, tz)
                        } else {
                            null
                        }
                        if (enableStop && stopEpoch == null) {
                            validationError = invalidFormatMsg
                            return@ActionButton
                        }
                        val nowMs = System.currentTimeMillis()
                        if (startEpoch != null && startEpoch <= nowMs) {
                            validationError = "开始时间必须晚于当前时间"
                            return@ActionButton
                        }
                        if (stopEpoch != null && stopEpoch <= nowMs) {
                            validationError = "停止时间必须晚于当前时间"
                            return@ActionButton
                        }
                        if (startEpoch != null && stopEpoch != null && stopEpoch <= startEpoch) {
                            validationError = "停止时间必须晚于开始时间"
                            return@ActionButton
                        }
                        val retryOverride = if (enableRetryOverride) {
                            retryCountStr.toIntOrNull()?.coerceIn(0, 1024) ?: 0
                        } else {
                            null
                        }
                        validationError = null
                        scope.launch {
                            itemScheduleManager.applyTaskSchedule(
                                itemIds = itemIds,
                                scheduledStartEpochMs = startEpoch,
                                scheduledStopEpochMs = stopEpoch,
                                pauseIfActiveForLaterStart = pauseActiveOnSave,
                                maxRetryCount = retryOverride,
                                openFileOnFinish = openFileOnFinish,
                                openFolderOnFinish = openFolderOnFinish,
                                exitAppOnFinish = exitAppOnFinish,
                                powerActionTypeOnFinish = powerActionType,
                                powerActionUseForceOnFinish = powerActionForce,
                            )
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SectionBox(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(myColors.surface / 0.45f)
            .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
            .padding(12.dp)
    ) {
        content()
    }
}

@Composable
private fun DateTimeInputs(
    dateStr: String,
    timeStr: String,
    onDateChange: (String) -> Unit,
    onTimeChange: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1.2f)) {
            WithContentAlpha(0.7f) {
                Text(myStringResource(Res.string.task_schedule_date_label), fontSize = myTextSizes.xs)
            }
            Spacer(Modifier.height(2.dp))
            MyTextField(
                text = dateStr,
                onTextChange = onDateChange,
                placeholder = "YYYY-MM-DD",
                textPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Column(Modifier.weight(0.8f)) {
            WithContentAlpha(0.7f) {
                Text(myStringResource(Res.string.task_schedule_time_label), fontSize = myTextSizes.xs)
            }
            Spacer(Modifier.height(2.dp))
            MyTextField(
                text = timeStr,
                onTextChange = onTimeChange,
                placeholder = "HH:MM",
                textPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun QuickOffsetChips(
    onMinutesOffset: (Int) -> Unit,
    onTonight: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QuickChip(myStringResource(Res.string.task_schedule_in_30_min)) { onMinutesOffset(30) }
        QuickChip(myStringResource(Res.string.task_schedule_in_1_hour)) { onMinutesOffset(60) }
        QuickChip(myStringResource(Res.string.task_schedule_in_2_hours)) { onMinutesOffset(120) }
        QuickChip(myStringResource(Res.string.task_schedule_tonight_23)) { onTonight() }
    }
}

@Composable
private fun QuickChip(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(myShapes.defaultRounded)
            .background(myColors.surface)
            .border(1.dp, myColors.onBackground / 0.1f, myShapes.defaultRounded)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, fontSize = myTextSizes.xs)
    }
}

@Composable
private fun CheckboxLine(
    checked: Boolean,
    label: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) }
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckBox(value = checked, onValueChange = onToggle)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = myTextSizes.sm)
    }
}

private fun formatTimeHHmm(time: LocalTime): String {
    val h = time.hour.toString().padStart(2, '0')
    val m = time.minute.toString().padStart(2, '0')
    return "$h:$m"
}

@OptIn(ExperimentalTime::class)
private fun parseDateTimeEpochMs(
    dateStr: String,
    timeStr: String,
    timeZone: TimeZone,
): Long? {
    return runCatching {
        val date = LocalDate.parse(dateStr.trim())
        val parts = timeStr.trim().split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        LocalDateTime(date, LocalTime(hour, minute))
            .toInstant(timeZone)
            .toEpochMilliseconds()
    }.getOrNull()
}
