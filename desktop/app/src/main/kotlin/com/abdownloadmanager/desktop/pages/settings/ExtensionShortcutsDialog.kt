package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.RenderSpinner
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.Switch
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.util.compose.resources.myStringResource

private data class ParsedShortcut(
    val alt: Boolean = false,
    val ctrl: Boolean = false,
    val shift: Boolean = false,
    val key: String = "",
) {
    fun format(): String {
        val parts = buildList {
            if (ctrl) add("Control")
            if (alt) add("Alt")
            if (shift) add("Shift")
            if (key.isNotBlank()) add(key)
        }
        return parts.joinToString("+")
    }

    companion object {
        fun parse(raw: String): ParsedShortcut {
            if (raw.isBlank()) return ParsedShortcut()
            val tokens = raw.split("+").map { it.trim() }.filter { it.isNotEmpty() }
            var alt = false
            var ctrl = false
            var shift = false
            var key = ""
            tokens.forEach { t ->
                when (t.lowercase()) {
                    "alt" -> alt = true
                    "ctrl", "control" -> ctrl = true
                    "shift" -> shift = true
                    else -> key = t
                }
            }
            return ParsedShortcut(alt = alt, ctrl = ctrl, shift = shift, key = key)
        }
    }
}

@Composable
fun ExtensionShortcutsDialog(
    visible: Boolean,
    extensionSyncStorage: ExtensionSyncStorage,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val profile by extensionSyncStorage.profileFlow.collectAsState()

    var bypass by remember(profile.bypassShortcut) { mutableStateOf(ParsedShortcut.parse(profile.bypassShortcut)) }
    var bypassEnabled by remember(profile.bypassShortcut) { mutableStateOf(profile.bypassShortcut.isNotBlank()) }

    var force by remember(profile.forceCaptureShortcut) {
        mutableStateOf(ParsedShortcut.parse(profile.forceCaptureShortcut))
    }
    var forceEnabled by remember(profile.forceCaptureShortcut) {
        mutableStateOf(profile.forceCaptureShortcut.isNotBlank())
    }
    var forceOnLeftClick by remember(profile.forceCaptureOnLeftClick) {
        mutableStateOf(profile.forceCaptureOnLeftClick)
    }
    var forceIgnoreWebAssets by remember(profile.forceCaptureIgnoreWebAssets) {
        mutableStateOf(profile.forceCaptureIgnoreWebAssets)
    }

    val primaryKeys = remember { listOf("", "Delete", "Backspace", "Insert", "End", "Pause", "F9") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(500.dp)
                .clip(myShapes.defaultRounded)
                .background(myColors.background)
                .border(1.dp, myColors.onBackground / 0.14f, myShapes.defaultRounded)
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(myColors.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    myStringResource(Res.string.cfg_shortcuts_dialog_title),
                    fontSize = myTextSizes.lg,
                    fontWeight = FontWeight.Bold,
                )
                WithContentAlpha(0.65f) {
                    Text(
                        myStringResource(Res.string.cfg_shortcuts_dialog_desc),
                        fontSize = myTextSizes.xs,
                    )
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.12f))

            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 暂停调用 KMDM 快捷键
                ShortcutGroupBox(
                    title = myStringResource(Res.string.cfg_shortcuts_bypass_title),
                    enabled = bypassEnabled,
                    onToggle = { enabled ->
                        bypassEnabled = enabled
                        if (enabled && bypass.format().isBlank()) {
                            bypass = ParsedShortcut(key = "Delete")
                        }
                    },
                    shortcut = bypass,
                    primaryKeys = primaryKeys,
                    onChange = { bypass = it },
                )

                // 强制调用 KMDM 快捷键
                ShortcutGroupBox(
                    title = myStringResource(Res.string.cfg_shortcuts_force_title),
                    enabled = forceEnabled,
                    onToggle = { enabled ->
                        forceEnabled = enabled
                        if (enabled && force.format().isBlank()) {
                            force = ParsedShortcut(key = "Insert")
                        }
                    },
                    shortcut = force,
                    primaryKeys = primaryKeys,
                    onChange = { force = it },
                )

                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(myShapes.defaultRounded)
                        .background(myColors.surface / 0.4f)
                        .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ShortcutCheckRow(
                        checked = forceOnLeftClick,
                        label = myStringResource(Res.string.cfg_shortcuts_force_left_click),
                        onToggle = { forceOnLeftClick = it },
                    )
                    ShortcutCheckRow(
                        checked = forceIgnoreWebAssets,
                        label = myStringResource(Res.string.cfg_shortcuts_force_ignore_web_assets),
                        onToggle = { forceIgnoreWebAssets = it },
                    )
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.12f))

            Row(
                Modifier
                    .fillMaxWidth()
                    .background(myColors.surface / 0.5f)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                ActionButton(
                    text = myStringResource(Res.string.cancel),
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(8.dp))
                ActionButton(
                    text = myStringResource(Res.string.apply),
                    onClick = {
                        val finalBypass = if (bypassEnabled) bypass.format() else ""
                        val finalForce = if (forceEnabled) force.format() else ""
                        extensionSyncStorage.updateFromDesktop { current ->
                            current.copy(
                                bypassShortcut = finalBypass,
                                forceCaptureShortcut = finalForce,
                                forceCaptureOnLeftClick = forceOnLeftClick,
                                forceCaptureIgnoreWebAssets = forceIgnoreWebAssets,
                            )
                        }
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun ShortcutGroupBox(
    title: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    shortcut: ParsedShortcut,
    primaryKeys: List<String>,
    onChange: (ParsedShortcut) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(myColors.surface / 0.4f)
            .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = onToggle)
        }
        if (enabled) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModifierToggleChip("Alt", shortcut.alt) { onChange(shortcut.copy(alt = it)) }
                ModifierToggleChip("Ctrl", shortcut.ctrl) { onChange(shortcut.copy(ctrl = it)) }
                ModifierToggleChip("Shift", shortcut.shift) { onChange(shortcut.copy(shift = it)) }
                Spacer(Modifier.weight(1f))
                val noneText = myStringResource(Res.string.power_action_none)
                RenderSpinner(
                    possibleValues = primaryKeys,
                    value = if (shortcut.key in primaryKeys) shortcut.key else "",
                    onSelect = { k -> onChange(shortcut.copy(key = k)) },
                    modifier = Modifier.width(130.dp),
                    render = { k ->
                        Text(if (k.isBlank()) noneText else k)
                    }
                )
            }
        }
    }
}

@Composable
private fun ModifierToggleChip(
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier.clickable { onToggle(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckBox(value = checked, onValueChange = onToggle)
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = myTextSizes.sm)
    }
}

@Composable
private fun ShortcutCheckRow(
    checked: Boolean,
    label: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckBox(value = checked, onValueChange = onToggle)
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = myTextSizes.sm)
    }
}
