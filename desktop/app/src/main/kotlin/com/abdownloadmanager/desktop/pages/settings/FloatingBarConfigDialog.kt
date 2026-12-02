package com.abdownloadmanager.desktop.pages.settings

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.abdownloadmanager.integration.model.MediaFloatingRule
import com.abdownloadmanager.integration.model.defaultMediaFloatingRules
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.IconActionButton
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Switch
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource

@Composable
fun FloatingBarConfigDialog(
    visible: Boolean,
    extensionSyncStorage: ExtensionSyncStorage,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val profile by extensionSyncStorage.profileFlow.collectAsState()

    var floatingEnabled by remember(profile.floatingBarEnabled) { mutableStateOf(profile.floatingBarEnabled) }
    var floatingStyle by remember(profile.floatingBarStyle) {
        mutableStateOf(if (profile.floatingBarStyle == "mini") "mini" else "full")
    }
    var selectionBarEnabled by remember(profile.floatingBarSelectionEnabled) {
        mutableStateOf(profile.floatingBarSelectionEnabled)
    }
    var dontAutoCaptureFromPlayers by remember(profile.dontAutoCaptureFromMediaPlayers) {
        mutableStateOf(profile.dontAutoCaptureFromMediaPlayers)
    }
    var mediaRules by remember(profile.floatingBarMediaTypes) {
        mutableStateOf(profile.floatingBarMediaTypes.ifEmpty { defaultMediaFloatingRules() })
    }
    var newExtText by remember { mutableStateOf("") }
    var exceptionUrlsText by remember(profile.floatingBarExceptionUrls) {
        mutableStateOf(profile.floatingBarExceptionUrls.joinToString("\n"))
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(560.dp)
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
                    myStringResource(Res.string.cfg_floating_bar_dialog_title),
                    fontSize = myTextSizes.lg,
                    fontWeight = FontWeight.Bold,
                )
                WithContentAlpha(0.65f) {
                    Text(
                        myStringResource(Res.string.cfg_floating_bar_dialog_desc),
                        fontSize = myTextSizes.xs,
                    )
                }
            }

            Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.12f))

            Column(
                Modifier
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 总开关 & 样式选择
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
                        Text(
                            myStringResource(Res.string.cfg_floating_bar_enable),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = floatingEnabled, onCheckedChange = { floatingEnabled = it })
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            myStringResource(Res.string.cfg_floating_bar_style),
                            fontSize = myTextSizes.sm,
                            modifier = Modifier.weight(1f),
                        )
                        StyleChip(
                            text = myStringResource(Res.string.cfg_floating_bar_style_full),
                            selected = floatingStyle == "full",
                            onClick = { floatingStyle = "full" },
                        )
                        StyleChip(
                            text = myStringResource(Res.string.cfg_floating_bar_style_mini),
                            selected = floatingStyle == "mini",
                            onClick = { floatingStyle = "mini" },
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().clickable { selectionBarEnabled = !selectionBarEnabled },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckBox(value = selectionBarEnabled, onValueChange = { selectionBarEnabled = it })
                        Spacer(Modifier.width(8.dp))
                        Text(myStringResource(Res.string.cfg_floating_bar_selection), fontSize = myTextSizes.sm)
                    }

                    Row(
                        Modifier.fillMaxWidth().clickable { dontAutoCaptureFromPlayers = !dontAutoCaptureFromPlayers },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CheckBox(
                            value = dontAutoCaptureFromPlayers,
                            onValueChange = { dontAutoCaptureFromPlayers = it },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(myStringResource(Res.string.cfg_floating_bar_dont_auto_capture), fontSize = myTextSizes.sm)
                    }
                }

                // 媒体类型与最小大小阈值列表
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(myShapes.defaultRounded)
                        .background(myColors.surface / 0.4f)
                        .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            myStringResource(Res.string.cfg_floating_bar_media_types),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        ActionButton(
                            text = myStringResource(Res.string.select_all),
                            onClick = { mediaRules = mediaRules.map { it.copy(enabled = true) } },
                        )
                        ActionButton(
                            text = myStringResource(Res.string.clear),
                            onClick = { mediaRules = mediaRules.map { it.copy(enabled = false) } },
                        )
                    }

                    LazyColumn(
                        Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(myShapes.defaultRounded)
                            .background(myColors.background / 0.6f)
                            .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(mediaRules, key = { idx, item -> "${idx}_${item.extension}" }) { idx, rule ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CheckBox(
                                    value = rule.enabled,
                                    onValueChange = { checked ->
                                        mediaRules = mediaRules.toMutableList().also {
                                            it[idx] = rule.copy(enabled = checked)
                                        }
                                    },
                                )
                                Text(
                                    rule.extension.uppercase(),
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                WithContentAlpha(0.65f) {
                                    Text("Min KB:", fontSize = myTextSizes.xs)
                                }
                                MyTextField(
                                    text = rule.minSizeKb.toString(),
                                    onTextChange = { input ->
                                        if (input.isEmpty() || input.all { it.isDigit() }) {
                                            val kb = input.toIntOrNull() ?: 0
                                            mediaRules = mediaRules.toMutableList().also {
                                                it[idx] = rule.copy(minSizeKb = kb)
                                            }
                                        }
                                    },
                                    placeholder = "0",
                                    textPadding = PaddingValues(horizontal = 6.dp, vertical = 3.dp),
                                    modifier = Modifier.width(72.dp),
                                )
                                IconActionButton(
                                    icon = MyIcons.remove,
                                    contentDescription = Res.string.remove.asStringSource(),
                                    onClick = {
                                        mediaRules = mediaRules.filterIndexed { i, _ -> i != idx }
                                    },
                                )
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MyTextField(
                            text = newExtText,
                            onTextChange = { newExtText = it },
                            placeholder = myStringResource(Res.string.cfg_floating_bar_add_ext_hint),
                            textPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                            modifier = Modifier.weight(1f),
                        )
                        ActionButton(
                            text = myStringResource(Res.string.add),
                            enabled = newExtText.isNotBlank(),
                            onClick = {
                                val ext = newExtText.trim().removePrefix(".").uppercase()
                                if (ext.isNotEmpty() && mediaRules.none { it.extension.equals(ext, true) }) {
                                    mediaRules = mediaRules + MediaFloatingRule(ext, enabled = true, minSizeKb = 0)
                                }
                                newExtText = ""
                            },
                        )
                    }
                }

                // 例外站点列表
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(myShapes.defaultRounded)
                        .background(myColors.surface / 0.4f)
                        .border(1.dp, myColors.onBackground / 0.08f, myShapes.defaultRounded)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(myStringResource(Res.string.cfg_floating_bar_exceptions), fontWeight = FontWeight.Medium)
                    WithContentAlpha(0.6f) {
                        Text(myStringResource(Res.string.cfg_floating_bar_exceptions_hint), fontSize = myTextSizes.xs)
                    }
                    MyTextField(
                        text = exceptionUrlsText,
                        onTextChange = { exceptionUrlsText = it },
                        singleLine = false,
                        maxLines = 4,
                        placeholder = "*://*.example.com/*",
                        textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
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
                        val exceptions = exceptionUrlsText
                            .lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .toList()
                        extensionSyncStorage.updateFromDesktop { current ->
                            current.copy(
                                floatingBarEnabled = floatingEnabled,
                                floatingBarStyle = floatingStyle,
                                floatingBarSelectionEnabled = selectionBarEnabled,
                                floatingBarMediaTypes = mediaRules,
                                floatingBarExceptionUrls = exceptions,
                                dontAutoCaptureFromMediaPlayers = dontAutoCaptureFromPlayers,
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
private fun StyleChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .clip(myShapes.defaultRounded)
            .background(if (selected) myColors.primary / 0.2f else myColors.surface)
            .border(
                1.dp,
                if (selected) myColors.primary else myColors.onBackground / 0.12f,
                myShapes.defaultRounded,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(text, fontSize = myTextSizes.sm, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}
