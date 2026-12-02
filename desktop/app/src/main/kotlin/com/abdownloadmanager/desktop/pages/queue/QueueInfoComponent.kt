package com.abdownloadmanager.desktop.pages.queue

import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.util.BaseComponent
import ir.amirab.util.flow.createMutableStateFlowFromStateFlow
import ir.amirab.util.flow.mapStateFlow
import com.abdownloadmanager.shared.util.newScopeBasedOn
import androidx.compose.runtime.toMutableStateList
import com.abdownloadmanager.desktop.storage.DesktopExtraQueueSettings
import com.abdownloadmanager.shared.storage.ExtraQueueSettingsStorage
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.DayOfWeekConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.IntConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.TimeConfigurable
import com.abdownloadmanager.shared.util.EmptyStringSource
import com.abdownloadmanager.shared.util.asToggledStringSource
import com.arkivanov.decompose.ComponentContext
import ir.amirab.downloader.monitor.IDownloadItemState
import ir.amirab.downloader.monitor.IDownloadMonitor
import ir.amirab.downloader.queue.DownloadQueue
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.queue.ScheduleMode
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.createMutableStateFlowFromFlow
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.collections.map
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

enum class QueuePowerActionChoice {
    NONE,
    SHUTDOWN,
    HIBERNATE,
    SLEEP;

    fun toPowerActionType(): PowerActionConfig.Type? = when (this) {
        NONE -> null
        SHUTDOWN -> PowerActionConfig.Type.Shutdown
        HIBERNATE -> PowerActionConfig.Type.Hibernate
        SLEEP -> PowerActionConfig.Type.Sleep
    }

    companion object {
        fun from(type: PowerActionConfig.Type?): QueuePowerActionChoice = when (type) {
            null -> NONE
            PowerActionConfig.Type.Shutdown -> SHUTDOWN
            PowerActionConfig.Type.Hibernate -> HIBERNATE
            PowerActionConfig.Type.Sleep -> SLEEP
        }
    }
}

class QueueInfoComponent(
    ctx: ComponentContext,
    id: Long,
) : BaseComponent(ctx),
    KoinComponent {
    private val downloadMonitor: IDownloadMonitor by inject()
    private val queueManager: QueueManager by inject()
    val downloadQueue = queueManager.queues.value.find {
        it.id == id
    }!!


    val selectedListItems = MutableStateFlow(emptyList<Long>())
    private val lastSelectedItem = MutableStateFlow(null as Long?)

    val extraQueueSettingsStorage by inject<ExtraQueueSettingsStorage<DesktopExtraQueueSettings>>()
    val extraDownloadItemSettingsFlow = createMutableStateFlowFromFlow(
        flow = extraQueueSettingsStorage.getExternalQueueSettingsAsFlow(
            id = id,
            initialEmit = false,
        ),
        initialValue = extraQueueSettingsStorage.getExtraQueueSettings(id),
        updater = {
            scope.launch {
                extraQueueSettingsStorage.setExtraQueueSettings(it)
            }
        },
        scope = scope,
    )

    init {
        downloadQueue.queueModel.map {
            it.queueItems
        }.onEach { l ->
            selectedListItems.value = selectedListItems.value.filter {
                it in l
            }
        }.launchIn(scope)
    }

    fun selectAll() {
        val all = downloadQueueItems.value.map {
            it.id
        }
        selectedListItems.value = all
        lastSelectedItem.value = all.last()
    }

    fun clearSelection() {
        selectedListItems.value = emptyList()
        lastSelectedItem.value = null
    }

    fun setSelectedItem(
        id: Long,
        selected: Boolean,
        ctrlPressed: Boolean,
        shiftPressed: Boolean,
    ) {
        val selectedIds = selectedListItems.value
        val availableItems = downloadQueueItems.value

        selectedListItems.value = selectedIds.let { selectedIds ->
            if (ctrlPressed) {
                lastSelectedItem.value = id
                selectedIds.toMutableStateList().also { mutableList ->
                    val contains = mutableList.contains(id)
                    if (contains && !selected) {
                        mutableList.remove(id)
                    } else if (!contains && selected) {
                        mutableList.add(id)
                    }
                }.toList()
            } else if (shiftPressed) {
                val lastSelected = lastSelectedItem.value
                val fromIndex = lastSelected?.let { lastSelectedId ->
                    availableItems.indexOfFirst { itemState ->
                        itemState.id == lastSelectedId
                    }.takeIf { it != -1 }
                }
                val toIndex = availableItems.indexOfFirst { itemState ->
                    itemState.id == id
                }.takeIf { it != -1 }
                if (fromIndex != null && toIndex != null) {
                    availableItems.map { it.id }.subList(
                        minOf(fromIndex, toIndex),
                        maxOf(fromIndex, toIndex) + 1,
                    )
                } else {
                    lastSelectedItem.value = id
                    listOf(id)
                }
            } else {
                if (selected) {
                    lastSelectedItem.value = id
                    listOf(id)
                } else {
                    lastSelectedItem.value = null
                    emptyList()
                }
            }
        }
    }


    fun updateOpenFilePathOnFinish(path: String?) {
        val cleaned = path?.trim().takeIf { !it.isNullOrEmpty() }
        extraDownloadItemSettingsFlow.update {
            it.copy(openFilePathOnFinish = cleaned)
        }
    }

    val configurations: List<ConfigurableGroup> =
        createConfigurableList(downloadQueue, scope)


    @OptIn(ExperimentalTime::class)
    private fun createConfigurableList(
        downloadQueue: DownloadQueue, parentScope: CoroutineScope,
    ): List<ConfigurableGroup> {
        val scope = newScopeBasedOn(parentScope)
        val enabledStartTimeFlow = downloadQueue.queueModel.mapStateFlow {
            it.scheduledTimes.enabledStartTime
        }
        val enabledEndTimeFlow = downloadQueue.queueModel.mapStateFlow {
            it.scheduledTimes.enabledEndTime
        }
        val enabledSchedulerFlow = combineStateFlows(enabledStartTimeFlow, enabledEndTimeFlow) { start, end ->
            start || end
        }
        val scheduleModeFlow = downloadQueue.queueModel.mapStateFlow {
            it.scheduledTimes.scheduleMode
        }
        val isWeeklyModeFlow = scheduleModeFlow.mapStateFlow { it == ScheduleMode.WEEKLY }
        val isOnceModeFlow = scheduleModeFlow.mapStateFlow { it == ScheduleMode.ONCE }
        val retryOverrideEnabledFlow = downloadQueue.queueModel.mapStateFlow { it.maxRetryCount != null }
        val powerActionEnabledFlow = extraDownloadItemSettingsFlow.mapStateFlow {
            it.powerActionTypeOnFinish != null
        }

        return listOf(
            ConfigurableGroup(
                groupTitle = MutableStateFlow(Res.string.general.asStringSource()),
                nestedConfigurable = listOf(
                    StringConfigurable(
                        Res.string.name.asStringSource(),
                        Res.string.queue_name_help.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.name
                            },
                            updater = { newValue ->
                                downloadQueue.setName(newValue)
                            },
                        ),
                        validate = {
                            it.length in 1..32
                        },
                        describe = {
                            Res.string.queue_name_describe
                                .asStringSourceWithARgs(
                                    Res.string.queue_name_describe_createArgs(
                                        value = it
                                    )
                                )
                        },
                    ),
                    IntConfigurable(
                        Res.string.queue_max_concurrent_download.asStringSource(),
                        Res.string.queue_max_concurrent_download_description.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.maxConcurrent
                            },
                            updater = { newValue ->
                                downloadQueue.setMaxConcurrent(newValue)
                            },
                        ),
                        describe = { "$it".asStringSource() },
                        range = 1..32,
                        renderMode = IntConfigurable.RenderMode.TextField,
                    ),
                    BooleanConfigurable(
                        title = Res.string.queue_start_on_app_boot.asStringSource(),
                        description = Res.string.queue_start_on_app_boot_desc.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow {
                                it.scheduledTimes.startOnAppBoot
                            },
                            updater = { newValue ->
                                downloadQueue.setScheduledTimes {
                                    copy(startOnAppBoot = newValue)
                                }
                            },
                        ),
                        describe = { it.asToggledStringSource() },
                    ),
                    BooleanConfigurable(
                        title = Res.string.queue_enable_retry_override.asStringSource(),
                        description = Res.string.queue_enable_retry_override_desc.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = retryOverrideEnabledFlow,
                            updater = { enabled ->
                                downloadQueue.setMaxRetryCount(if (enabled) 10 else null)
                            },
                        ),
                        describe = { it.asToggledStringSource() },
                    ),
                    IntConfigurable(
                        title = Res.string.settings_download_max_retries_count.asStringSource(),
                        description = Res.string.queue_retry_count_desc.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow { it.maxRetryCount ?: 10 },
                            updater = { retries ->
                                downloadQueue.setMaxRetryCount(retries)
                            },
                        ),
                        describe = { "$it".asStringSource() },
                        range = 0..1024,
                        renderMode = IntConfigurable.RenderMode.TextField,
                        visible = retryOverrideEnabledFlow,
                    ),
                ),
            ),
            ConfigurableGroup(
                groupTitle = MutableStateFlow(Res.string.on_completion.asStringSource()),
                nestedConfigurable = listOf(
                    BooleanConfigurable(
                        Res.string.queue_automatic_stop.asStringSource(),
                        Res.string.queue_automatic_stop_description.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.stopQueueOnEmpty
                            },
                            updater = { newValue ->
                                downloadQueue.setStopQueueOnEmpty(newValue)
                            },
                        ),
                        describe = {
                            it.asToggledStringSource()
                        },
                    ),
                    BooleanConfigurable(
                        title = Res.string.queue_exit_app_on_completion.asStringSource(),
                        description = Res.string.queue_exit_app_on_completion_desc.asStringSource(),
                        backedBy = extraDownloadItemSettingsFlow.mapTwoWayStateFlow(
                            map = { it.exitAppOnFinish },
                            unMap = { copy(exitAppOnFinish = it) },
                        ),
                        describe = { it.asToggledStringSource() },
                    ),
                    EnumConfigurable(
                        title = Res.string.queue_power_action_on_completion.asStringSource(),
                        description = Res.string.queue_shutdown_on_completion_description.asStringSource(),
                        backedBy = extraDownloadItemSettingsFlow.mapTwoWayStateFlow(
                            map = { QueuePowerActionChoice.from(it.powerActionTypeOnFinish) },
                            unMap = { copy(powerActionTypeOnFinish = it.toPowerActionType()) },
                        ),
                        possibleValues = QueuePowerActionChoice.entries,
                        itemTitle = { choice ->
                            when (choice) {
                                QueuePowerActionChoice.NONE -> Res.string.power_action_none.asStringSource()
                                QueuePowerActionChoice.SHUTDOWN -> Res.string.power_action_shutdown.asStringSource()
                                QueuePowerActionChoice.HIBERNATE -> Res.string.power_action_hibernate.asStringSource()
                                QueuePowerActionChoice.SLEEP -> Res.string.power_action_sleep.asStringSource()
                            }
                        },
                    ),
                    BooleanConfigurable(
                        title = Res.string.power_action_force.asStringSource(),
                        description = Res.string.power_action_force_desc.asStringSource(),
                        backedBy = extraDownloadItemSettingsFlow.mapTwoWayStateFlow(
                            map = { it.powerActionUseForceOnFinish },
                            unMap = { copy(powerActionUseForceOnFinish = it) },
                        ),
                        visible = powerActionEnabledFlow,
                        describe = { it.asToggledStringSource() },
                    ),
                ),
            ),
            ConfigurableGroup(
                groupTitle = MutableStateFlow(Res.string.queue_scheduler.asStringSource()),
                nestedVisible = enabledSchedulerFlow,
                mainConfigurable = BooleanConfigurable(
                    Res.string.queue_enable_scheduler.asStringSource(),
                    description = EmptyStringSource,
                    describe = { EmptyStringSource },
                    backedBy = createMutableStateFlowFromStateFlow(
                        flow = enabledSchedulerFlow,
                        scope = scope,
                        updater = { newValue ->
                            downloadQueue.setScheduledTimes {
                                copy(
                                    enabledStartTime = newValue,
                                    enabledEndTime = newValue,
                                )
                            }
                        }
                    ),
                ),
                nestedConfigurable = listOf(
                    EnumConfigurable(
                        title = Res.string.queue_schedule_mode.asStringSource(),
                        description = EmptyStringSource,
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = scheduleModeFlow,
                            updater = { mode ->
                                val defaultDate = Clock.System.now()
                                    .toLocalDateTime(TimeZone.currentSystemDefault())
                                    .date.toString()
                                downloadQueue.setScheduledTimes {
                                    copy(
                                        scheduleMode = mode,
                                        oneTimeDate = oneTimeDate ?: defaultDate,
                                    )
                                }
                            }
                        ),
                        possibleValues = ScheduleMode.entries,
                        itemTitle = { mode ->
                            when (mode) {
                                ScheduleMode.WEEKLY -> Res.string.queue_schedule_mode_weekly.asStringSource()
                                ScheduleMode.ONCE -> Res.string.queue_schedule_mode_once.asStringSource()
                            }
                        },
                    ),
                    StringConfigurable(
                        title = Res.string.queue_schedule_once_date.asStringSource(),
                        description = Res.string.queue_schedule_once_date_desc.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow {
                                it.scheduledTimes.oneTimeDate ?: Clock.System.now()
                                    .toLocalDateTime(TimeZone.currentSystemDefault())
                                    .date.toString()
                            },
                            updater = { newDate ->
                                downloadQueue.setScheduledTimes {
                                    copy(oneTimeDate = newDate.trim())
                                }
                            }
                        ),
                        validate = { dateText ->
                            runCatching { LocalDate.parse(dateText.trim()) }.isSuccess
                        },
                        visible = isOnceModeFlow,
                    ),
                    DayOfWeekConfigurable(
                        Res.string.queue_active_days.asStringSource(),
                        Res.string.queue_active_days_description.asStringSource(),
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.scheduledTimes.daysOfWeek
                            },
                            updater = { newValue ->
                                downloadQueue.setScheduledTimes {
                                    copy(daysOfWeek = newValue)
                                }
                            },
                        ),
                        validate = {
                            it.isNotEmpty()
                        },
                        describe = { EmptyStringSource },
                        visible = isWeeklyModeFlow,
                    ),
                    BooleanConfigurable(
                        Res.string.queue_scheduler_enable_auto_start_time.asStringSource(),
                        description = EmptyStringSource,
                        describe = { EmptyStringSource },
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = enabledStartTimeFlow,
                            updater = { newValue ->
                                downloadQueue.setScheduledTimes {
                                    copy(enabledStartTime = newValue)
                                }
                            },
                        ),
                    ),
                    TimeConfigurable(
                        Res.string.queue_scheduler_auto_start_time.asStringSource(),
                        EmptyStringSource,
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.scheduledTimes.startTime
                            },
                            updater = {
                                downloadQueue.setScheduledTimes {
                                    copy(startTime = it)
                                }
                            },
                        ),
                        describe = { EmptyStringSource },
                        visible = enabledStartTimeFlow,
                    ),
                    BooleanConfigurable(
                        Res.string.queue_scheduler_enable_auto_stop_time.asStringSource(),
                        description = EmptyStringSource,
                        describe = { EmptyStringSource },
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = enabledEndTimeFlow,
                            updater = { newValue ->
                                downloadQueue.setScheduledTimes {
                                    copy(enabledEndTime = newValue)
                                }
                            },
                        ),
                    ),
                    TimeConfigurable(
                        Res.string.queue_scheduler_auto_stop_time.asStringSource(),
                        EmptyStringSource,
                        backedBy = createMutableStateFlowFromStateFlow(
                            scope = scope,
                            flow = downloadQueue.queueModel.mapStateFlow() {
                                it.scheduledTimes.endTime
                            },
                            updater = { newValue ->
                                downloadQueue.setScheduledTimes {
                                    copy(endTime = newValue)
                                }
                            },
                        ),
                        describe = { EmptyStringSource },
                        visible = enabledEndTimeFlow,
                    ),
                )
            ),
        )
    }


    private val dls = downloadMonitor.downloadListFlow
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val downloadQueueItems = merge(
        downloadQueue.queueModel
            .map { it.queueItems }
            .distinctUntilChanged(),
        dls,
    ).map {
        getQueueItemsAsDownloadItem()
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun getQueueItemsAsDownloadItem(
    ): List<IDownloadItemState> {
        return downloadQueue.queueModel.value.queueItems.mapNotNull { dlId ->
            dls.value.find {
                it.id == dlId
            }
        }
    }

    fun deleteItems() {
        downloadQueue.removeFromQueue(selectedListItems.value)
    }

    fun moveDownItems() {
        downloadQueue.moveDown(selectedListItems.value)
    }

    fun moveUpItems() {
        downloadQueue.moveUp(selectedListItems.value)
    }

    fun swapItem(fromIndex: Int, toIndex: Int) {
        //maybe removed by queue itself during download completion
        val currentDraggingItem = runCatching {
            downloadQueue.getQueueItemFromOrder(fromIndex)
        }.getOrNull()
        val listOfIds = selectedListItems.value
            .let {
                if (currentDraggingItem != null && !it.contains(currentDraggingItem)) {
                    it.plus(currentDraggingItem)
                } else {
                    it
                }
            }


        downloadQueue.move(
            listOfIds, toIndex - fromIndex
        )
    }

}
