package com.abdownloadmanager.desktop.pages.migration

import com.abdownloadmanager.desktop.utils.migration.AbdmMigrationManager
import com.abdownloadmanager.desktop.utils.migration.AbdmMigrationOptions
import com.abdownloadmanager.desktop.utils.migration.AbdmSourceInspection
import com.abdownloadmanager.shared.util.BaseComponent
import com.abdownloadmanager.shared.util.mvi.ContainsEffects
import com.abdownloadmanager.shared.util.mvi.supportEffects
import com.arkivanov.decompose.ComponentContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AbdmMigrationComponent(
    ctx: ComponentContext,
    private val currentKmdmDataDir: File,
    private val currentKmdmPort: Int,
    val canAutoRestart: Boolean,
    private val onRequestRestart: () -> Unit,
    val onCloseRequested: () -> Unit,
) : BaseComponent(ctx),
    ContainsEffects<AbdmMigrationComponent.Effects> by supportEffects() {

    data object Config

    private val _sourceDirPath = MutableStateFlow(AbdmMigrationManager.defaultAbdmDataDir().absolutePath)
    val sourceDirPath = _sourceDirPath.asStateFlow()

    private val _inspection = MutableStateFlow<AbdmSourceInspection?>(null)
    val inspection = _inspection.asStateFlow()

    private val _keepKmdmPort = MutableStateFlow(true)
    val keepKmdmPort = _keepKmdmPort.asStateFlow()

    private val _switchDefaultFolderToKmdm = MutableStateFlow(false)
    val switchDefaultFolderToKmdm = _switchDefaultFolderToKmdm.asStateFlow()

    private val _backupBeforeApply = MutableStateFlow(true)
    val backupBeforeApply = _backupBeforeApply.asStateFlow()

    private val _isMigrating = MutableStateFlow(false)
    val isMigrating = _isMigrating.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private val _isErrorMessage = MutableStateFlow(false)
    val isErrorMessage = _isErrorMessage.asStateFlow()

    private val _stagedCompletedAwaitingManualRestart = MutableStateFlow(false)
    val stagedCompletedAwaitingManualRestart = _stagedCompletedAwaitingManualRestart.asStateFlow()

    init {
        inspectPath(_sourceDirPath.value)
    }

    fun bringToFront() {
        sendEffect(Effects.BringToFront)
    }

    fun updateSourceDir(path: String) {
        _sourceDirPath.value = path
        _statusMessage.value = null
        _isErrorMessage.value = false
        _stagedCompletedAwaitingManualRestart.value = false
        inspectPath(path)
    }

    fun refreshInspection() {
        inspectPath(_sourceDirPath.value)
    }

    private fun inspectPath(rawPath: String) {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            _inspection.value = AbdmSourceInspection(
                resolvedRootDir = File(""),
                exists = false,
                isValidAbdmDir = false,
                errorMessage = "请输入或选择 ABDM 数据目录",
            )
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                AbdmMigrationManager.inspectSource(File(trimmed), currentKmdmDataDir)
            }
            _inspection.value = result
        }
    }

    fun setKeepKmdmPort(value: Boolean) {
        _keepKmdmPort.value = value
    }

    fun setSwitchDefaultFolderToKmdm(value: Boolean) {
        _switchDefaultFolderToKmdm.value = value
    }

    fun setBackupBeforeApply(value: Boolean) {
        _backupBeforeApply.value = value
    }

    fun startMigration() {
        if (_isMigrating.value) return
        val currentInspection = _inspection.value ?: return
        if (!currentInspection.isValidAbdmDir) return
        if (currentInspection.isAbdmLikelyRunning) {
            _statusMessage.value = "检测到原版 ABDM 正在运行，请先完全退出原版 ABDM 后再执行迁移，避免配置或任务状态损坏。"
            _isErrorMessage.value = true
            return
        }

        _isMigrating.value = true
        _statusMessage.value = null
        _isErrorMessage.value = false
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    AbdmMigrationManager.stageMigration(
                        sourceDir = currentInspection.resolvedRootDir,
                        targetDataDir = currentKmdmDataDir,
                        currentKmdmPort = currentKmdmPort,
                        options = AbdmMigrationOptions(
                            keepKmdmPort = _keepKmdmPort.value,
                            switchDefaultFolderToKmdm = _switchDefaultFolderToKmdm.value,
                            backupBeforeApply = _backupBeforeApply.value,
                        ),
                    )
                }
            }
            _isMigrating.value = false
            result.onSuccess {
                if (canAutoRestart) {
                    onRequestRestart()
                } else {
                    _stagedCompletedAwaitingManualRestart.value = true
                    _statusMessage.value = "迁移数据已暂存就绪！请手动关闭并重新启动 KMDM 以完成导入。"
                    _isErrorMessage.value = false
                }
            }.onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "迁移准备失败"
                _isErrorMessage.value = true
            }
        }
    }

    sealed interface Effects {
        data object BringToFront : Effects
    }
}
