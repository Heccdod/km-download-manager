package com.abdownloadmanager.desktop.ui.configurable.comon.renderer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.item.FolderConfigurable
import com.abdownloadmanager.desktop.ui.util.rememberMyDirectoryPickerLauncher
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.PathValidator
import java.io.File

object FolderConfigurableRenderer : ConfigurableRenderer<FolderConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: FolderConfigurable, configurableUiProps: ConfigurableUiProps) {
        RenderFolderConfig(configurable, configurableUiProps)
    }

    @Composable
    private fun RenderFolderConfig(cfg: FolderConfigurable, configurableUiProps: ConfigurableUiProps) {
        val value by cfg.stateFlow.collectAsState()
        val resetSignal by cfg.resetDraftSignal.collectAsState()
        val setValue = cfg::set
        val focusManager = LocalFocusManager.current
        var draftText by remember(value, resetSignal) { mutableStateOf(value) }
        var hasBeenFocused by remember { mutableStateOf(false) }
        val isValid = remember(draftText) { cfg.validate(draftText.trim()) }
        val onCommitChange = cfg.onCommitChange

        fun applyCommittedPath(normalized: String) {
            draftText = normalized
            if (onCommitChange != null) {
                val isDifferent = if (PathValidator.isWindowsPlatform()) {
                    !normalized.equals(value, ignoreCase = true)
                } else {
                    normalized != value
                }
                if (isDifferent) {
                    onCommitChange.invoke(value, normalized)
                }
            } else {
                setValue(normalized)
            }
        }

        fun commitNormalizedIfValid() {
            val trimmed = draftText.trim()
            if (cfg.validate(trimmed)) {
                applyCommittedPath(PathValidator.normalizeAbsolutePath(trimmed) ?: trimmed)
            } else {
                draftText = value
            }
        }

        val pickFolderLauncher = rememberMyDirectoryPickerLauncher(
            title = cfg.title.rememberString(),
            initialDirectory = remember(value) {
                runCatching {
                    File(value).canonicalPath
                }.getOrNull()
            },
        ) { directory ->
            directory?.let {
                applyCommittedPath(PathValidator.normalizeAbsolutePath(it) ?: it)
            }
        }

        val errorBorderColor = myColors.error

        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(cfg)
            },
            value = {
                MyTextField(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                hasBeenFocused = true
                            } else if (hasBeenFocused) {
                                commitNormalizedIfValid()
                            }
                        },
                    text = draftText,
                    onTextChange = { input ->
                        draftText = input
                        if (onCommitChange == null) {
                            val trimmed = input.trim()
                            if (cfg.validate(trimmed)) {
                                setValue(trimmed)
                            }
                        }
                    },
                    borderColor = if (isValid) myColors.onBackground / 0.1f else errorBorderColor,
                    focusedBorderColor = if (isValid) myColors.primary else errorBorderColor,
                    keyboardActions = KeyboardActions(
                        onDone = {
                            commitNormalizedIfValid()
                            focusManager.clearFocus()
                        }
                    ),
                    shape = myShapes.defaultRounded,
                    textPadding = PaddingValues(4.dp),
                    placeholder = cfg.title.rememberString(),
                    end = {
                        MyIcon(
                            icon = MyIcons.folder,
                            contentDescription = null,
                            modifier = Modifier
                                .pointerHoverIcon(PointerIcon.Default)
                                .fillMaxHeight()
                                .clickable { pickFolderLauncher.launch() }
                                .wrapContentHeight()
                                .padding(horizontal = 8.dp)
                                .size(16.dp))
                    }
                )
            }
        )
    }
}
