package com.abdownloadmanager.updateapplier

import com.abdownloadmanager.updatechecker.UpdateInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface UpdateApplyState {
    data object Idle : UpdateApplyState
    data object Preparing : UpdateApplyState
    data object Installing : UpdateApplyState
    data class Error(val throwable: Throwable) : UpdateApplyState
}

private val DefaultIdleApplyState: StateFlow<UpdateApplyState> =
    MutableStateFlow<UpdateApplyState>(UpdateApplyState.Idle).asStateFlow()

interface UpdateApplier {
    val applyState: StateFlow<UpdateApplyState>
        get() = DefaultIdleApplyState

    fun updateSupported(): Boolean
    suspend fun applyUpdate(updateInfo: UpdateInfo)
    suspend fun cleanup()
}