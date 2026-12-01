package com.abdownloadmanager.shared.pages.updater

import com.abdownloadmanager.UpdateCheckStatus
import com.abdownloadmanager.shared.util.AppVersion
import com.abdownloadmanager.shared.util.BaseComponent
import com.abdownloadmanager.UpdateManager
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pagemanager.NotificationSender
import com.abdownloadmanager.shared.ui.widget.MessageDialogType
import com.abdownloadmanager.shared.util.mvi.ContainsEffects
import com.abdownloadmanager.shared.util.mvi.supportEffects
import com.abdownloadmanager.updateapplier.UpdateApplyState
import com.arkivanov.decompose.ComponentContext
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import org.koin.core.component.KoinComponent

class UpdateComponent(
    ctx: ComponentContext,
    private val notificationSender: NotificationSender,
    private val updateManager: UpdateManager,
    private val includePreReleasesProvider: () -> Boolean = { false },
) : BaseComponent(ctx),
    ContainsEffects<UpdateComponent.Effects> by supportEffects(),
    KoinComponent {

    fun isUpdateSupported(): Boolean {
        return updateManager.isUpdateSupported()
    }

    val currentVersion = AppVersion.get()
    val showNewUpdate = MutableStateFlow(false)
    val newVersionData = updateManager.newVersionData
    private var updateApplierJob: Job? = null
    private var lastCheckSilent: Boolean = false

    val updateCheckStatus = updateManager.updateCheckStatus
    val updateApplyState = updateManager.updateApplyState
    val isApplyingUpdate = updateApplyState.mapStateFlow {
        it is UpdateApplyState.Preparing || it is UpdateApplyState.Installing
    }

    fun performUpdate() {
        updateApplierJob?.cancel()
        updateApplierJob = scope.launch {
            try {
                updateManager.update()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage(e)
            }
        }
    }

    private fun showMessage(e: Exception) {
        e.printStackTrace()
        notificationSender.sendDialogNotification(
            Res.string.update_error.asStringSource(),
            e.localizedMessage.orEmpty().asStringSource(),
            type = MessageDialogType.Error,
        )
    }

    fun showNewUpdate() {
        showNewUpdate.update { true }
    }

    fun requestCheckForUpdate(
        silent: Boolean = false,
        allowSameOrDowngrade: Boolean = false,
    ) {
        if (updateCheckStatus.value is UpdateCheckStatus.Checking) {
            return
        }
        lastCheckSilent = silent
        scope.launch {
            updateManager.checkForUpdate(
                includePreReleases = includePreReleasesProvider(),
                allowSameOrDowngrade = allowSameOrDowngrade,
            )
        }
    }

    fun requestClose() {
        showNewUpdate.update { false }
    }

    init {
        updateCheckStatus
            .drop(1) // state flow
            .onEach {
                when (it) {
                    UpdateCheckStatus.Checking -> {
                        if (!lastCheckSilent) {
                            sendEffect(Effects.CheckingForUpdate)
                        }
                    }

                    is UpdateCheckStatus.Error -> {
                        if (!lastCheckSilent) {
                            sendEffect(Effects.Error(it.e))
                        }
                    }

                    UpdateCheckStatus.NewUpdate -> {
                        sendEffect(Effects.NewUpdate)
                        showNewUpdate()
                    }

                    UpdateCheckStatus.NoUpdate -> {
                        if (!lastCheckSilent) {
                            sendEffect(Effects.NoUpdate)
                        }
                    }

                    UpdateCheckStatus.IDLE -> {

                    }
                }
            }.launchIn(scope)
    }

    sealed interface Effects {
        data object CheckingForUpdate : Effects
        data object NoUpdate : Effects
        data object NewUpdate : Effects
        data class Error(val throwable: Throwable) : Effects
    }
}
