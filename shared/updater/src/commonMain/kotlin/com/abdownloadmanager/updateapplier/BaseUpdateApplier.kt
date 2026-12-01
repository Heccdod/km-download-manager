package com.abdownloadmanager.updateapplier

import com.abdownloadmanager.updatechecker.UpdateInfo
import com.abdownloadmanager.updatechecker.UpdateSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

abstract class BaseUpdateApplier : UpdateApplier {
    private val _applyState = MutableStateFlow<UpdateApplyState>(UpdateApplyState.Idle)
    override val applyState: StateFlow<UpdateApplyState> = _applyState.asStateFlow()

    abstract override fun updateSupported(): Boolean

    abstract fun getUpdatePreparer(): UpdatePreparer
    override suspend fun applyUpdate(
        updateInfo: UpdateInfo,
    ) {
        if (!updateSupported()) {
            return
        }
        validateAppStateOnApplyUpdate()
        if (preparing) {
            return
        }
        preparing = true
        _applyState.value = UpdateApplyState.Preparing
        try {
            val downloadSource = getBestDownloadSource(updateInfo)
            val updatePreparer = getUpdatePreparer()
            val preparedUpdate = updatePreparer.prepareUpdate(downloadSource)
            if (!preparedUpdate.isValid()) {
                _applyState.value = UpdateApplyState.Idle
                return
            }
            val updateInstaller = getUpdateInstaller(preparedUpdate)
            _applyState.value = UpdateApplyState.Installing
            try {
                updateInstaller.installUpdate()
            } catch (e: Exception) {
                throw RuntimeException(
                    buildString {
                        appendLine("can't start installation")
                        e.localizedMessage?.let(this::append)
                    },
                    e,
                )
            }
        } catch (e: Throwable) {
            _applyState.value = UpdateApplyState.Error(e)
            throw e
        } finally {
            preparing = false
        }
    }

    protected fun setApplyState(state: UpdateApplyState) {
        _applyState.value = state
    }

    protected var preparing: Boolean = false

    protected fun extension(name: String): String {
        return name.substringAfterLast('.', "")
    }

    override suspend fun cleanup() {
        getUpdatePreparer().disposeAllUpdates()
    }

    abstract fun getBestDownloadSource(updateInfo: UpdateInfo): UpdateSource
    abstract fun getUpdateInstaller(preparedUpdate: UpdatePreparer.PreparedUpdate): UpdateInstaller
    open fun validateAppStateOnApplyUpdate() {}

}
