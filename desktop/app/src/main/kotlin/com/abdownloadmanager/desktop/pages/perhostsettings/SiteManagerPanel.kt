package com.abdownloadmanager.desktop.pages.perhostsettings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.settings.UserAgentPresets
import com.abdownloadmanager.shared.ui.configurable.RenderSpinner
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.IconActionButton
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen

/**
 * 内嵌于设置页「站点管理」标签页的完整站点定制面板：
 * 支持域名及路径通配符、HTTP 登录凭据、单任务线程数、站点最大并发数、限速、UA 预设、自定义 Headers 与扩展捕获/浮动条控制。
 */
@Composable
fun SiteManagerPanel(
    perHostSettingsManager: PerHostSettingsManager,
    modifier: Modifier = Modifier,
) {
    val allSites by perHostSettingsManager.settingsFlow.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var selectedHostKey by remember { mutableStateOf<String?>(allSites.firstOrNull()?.host) }
    var draftItem by remember(selectedHostKey, allSites) {
        val found = selectedHostKey?.let { key ->
            allSites.firstOrNull {
                PerHostSettingsManager.normalizePattern(it.host) ==
                    PerHostSettingsManager.normalizePattern(key)
            }
        }
        mutableStateOf(found)
    }

    val filteredSites = remember(allSites, searchQuery) {
        allSites.ifThen(searchQuery.isNotBlank()) {
            filter { it.host.contains(searchQuery.trim(), ignoreCase = true) }
        }
    }

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 左侧站点列表栏
        Column(
            Modifier
                .width(230.dp)
                .fillMaxHeight()
                .clip(myShapes.defaultRounded)
                .background(myColors.surface / 0.45f)
                .border(1.dp, myColors.onBackground / 0.1f, myShapes.defaultRounded)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    myStringResource(Res.string.site_manager),
                    fontWeight = FontWeight.Bold,
                    fontSize = myTextSizes.base,
                )
                IconActionButton(
                    icon = MyIcons.add,
                    contentDescription = Res.string.site_manager_add.asStringSource(),
                    onClick = {
                        val blank = PerHostSettingsItem(host = "")
                        selectedHostKey = ""
                        draftItem = blank
                    },
                )
            }

            MyTextField(
                text = searchQuery,
                onTextChange = { searchQuery = it },
                placeholder = myStringResource(Res.string.search),
                textPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filteredSites, key = { it.host }) { item ->
                    val isSelected = selectedHostKey != null &&
                        PerHostSettingsManager.normalizePattern(selectedHostKey!!) ==
                        PerHostSettingsManager.normalizePattern(item.host)
                    SiteListItemCard(
                        item = item,
                        selected = isSelected,
                        onClick = {
                            selectedHostKey = item.host
                            draftItem = item
                        },
                    )
                }
            }
        }

        // 右侧编辑详情表单
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(myShapes.defaultRounded)
                .background(myColors.surface / 0.35f)
                .border(1.dp, myColors.onBackground / 0.1f, myShapes.defaultRounded)
                .padding(16.dp),
        ) {
            val editing = draftItem
            if (editing == null) {
                Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        myStringResource(Res.string.settings_per_host_settings_not_selected),
                        color = myColors.onBackground / 0.7f,
                    )
                    ActionButton(
                        text = myStringResource(Res.string.site_manager_add),
                        onClick = {
                            selectedHostKey = ""
                            draftItem = PerHostSettingsItem(host = "")
                        },
                    )
                }
            } else {
                SiteRuleEditorForm(
                    initial = editing,
                    originalHostKey = selectedHostKey,
                    onSave = { updated ->
                        val normalizedNew = PerHostSettingsManager.normalizePattern(updated.host)
                        if (normalizedNew.isNotEmpty()) {
                            val oldKey = selectedHostKey?.let { PerHostSettingsManager.normalizePattern(it) }
                            if (!oldKey.isNullOrEmpty() && oldKey != normalizedNew) {
                                perHostSettingsManager.removeForHost(oldKey)
                            }
                            perHostSettingsManager.upsertForHost(updated)
                            selectedHostKey = updated.host.trim()
                            draftItem = updated.copy(host = updated.host.trim())
                        }
                    },
                    onDelete = {
                        val key = selectedHostKey?.takeIf { it.isNotBlank() } ?: editing.host
                        if (key.isNotBlank()) {
                            perHostSettingsManager.removeForHost(key)
                        }
                        val next = perHostSettingsManager.getStorageData().firstOrNull()
                        selectedHostKey = next?.host
                        draftItem = next
                    },
                )
            }
        }
    }
}

@Composable
private fun SiteListItemCard(
    item: PerHostSettingsItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(myShapes.defaultRounded)
            .background(if (selected) myColors.primary / 0.16f else myColors.surface / 0.7f)
            .border(
                1.dp,
                if (selected) myColors.primary else myColors.onBackground / 0.08f,
                myShapes.defaultRounded,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = item.host.ifBlank { myStringResource(Res.string.settings_per_host_settings_new_host) },
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val badges = buildList {
            if (!item.username.isNullOrBlank()) add(myStringResource(Res.string.site_manager_badge_auth))
            item.maxConcurrentDownloads?.let { add("${myStringResource(Res.string.site_manager_badge_concurrent)}:$it") }
            item.threadCount?.let { add("T:$it") }
            item.speedLimit?.takeIf { it > 0L }?.let { add("${it / 1024}KB/s") }
        }
        if (badges.isNotEmpty()) {
            Text(
                text = badges.joinToString(" · "),
                fontSize = myTextSizes.xs,
                color = myColors.onBackground / 0.65f,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SiteRuleEditorForm(
    initial: PerHostSettingsItem,
    originalHostKey: String?,
    onSave: (PerHostSettingsItem) -> Unit,
    onDelete: () -> Unit,
) {
    var host by remember(initial, originalHostKey) { mutableStateOf(initial.host) }
    var username by remember(initial, originalHostKey) { mutableStateOf(initial.username.orEmpty()) }
    var password by remember(initial, originalHostKey) { mutableStateOf(initial.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var threadCountStr by remember(initial, originalHostKey) {
        mutableStateOf(initial.threadCount?.toString().orEmpty())
    }
    var maxConcurrentStr by remember(initial, originalHostKey) {
        mutableStateOf(initial.maxConcurrentDownloads?.toString().orEmpty())
    }
    var speedLimitKbStr by remember(initial, originalHostKey) {
        mutableStateOf(initial.speedLimit?.takeIf { it > 0L }?.let { (it / 1024L).toString() }.orEmpty())
    }
    var userAgent by remember(initial, originalHostKey) { mutableStateOf(initial.userAgent.orEmpty()) }
    var headersText by remember(initial, originalHostKey) {
        mutableStateOf(
            initial.customHeaders?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty()
        )
    }
    var autoCaptureOverride by remember(initial, originalHostKey) { mutableStateOf(initial.autoCapture) }
    var floatingBarOverride by remember(initial, originalHostKey) { mutableStateOf(initial.showFloatingBar) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 站点地址与路径通配符
            EditorFieldBlock(
                label = myStringResource(Res.string.site_manager_host_pattern),
                hint = myStringResource(Res.string.site_manager_host_pattern_hint),
            ) {
                MyTextField(
                    text = host,
                    onTextChange = { host = it },
                    placeholder = "example.com / *.example.com/files/*",
                    textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 登录凭据（HTTP Basic Auth）
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EditorFieldBlock(
                    label = myStringResource(Res.string.username),
                    modifier = Modifier.weight(1f),
                ) {
                    MyTextField(
                        text = username,
                        onTextChange = { username = it },
                        placeholder = myStringResource(Res.string.username),
                        textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                EditorFieldBlock(
                    label = myStringResource(Res.string.password),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        MyTextField(
                            text = password,
                            onTextChange = { password = it },
                            placeholder = myStringResource(Res.string.password),
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f),
                        )
                        ActionButton(
                            text = if (showPassword) myStringResource(Res.string.hide) else myStringResource(Res.string.show),
                            onClick = { showPassword = !showPassword },
                        )
                    }
                }
            }

            // 线程数、站点同时下载数、单任务限速
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EditorFieldBlock(
                    label = myStringResource(Res.string.download_item_settings_thread_count),
                    hint = myStringResource(Res.string.site_manager_zero_means_default),
                    modifier = Modifier.weight(1f),
                ) {
                    MyTextField(
                        text = threadCountStr,
                        onTextChange = { s -> if (s.isEmpty() || s.all { it.isDigit() }) threadCountStr = s },
                        placeholder = "0",
                        textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                EditorFieldBlock(
                    label = myStringResource(Res.string.site_manager_max_concurrent),
                    hint = myStringResource(Res.string.site_manager_max_concurrent_hint),
                    modifier = Modifier.weight(1f),
                ) {
                    MyTextField(
                        text = maxConcurrentStr,
                        onTextChange = { s -> if (s.isEmpty() || s.all { it.isDigit() }) maxConcurrentStr = s },
                        placeholder = "0",
                        textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                EditorFieldBlock(
                    label = myStringResource(Res.string.site_manager_speed_limit_kb),
                    hint = myStringResource(Res.string.site_manager_zero_means_unlimited),
                    modifier = Modifier.weight(1f),
                ) {
                    MyTextField(
                        text = speedLimitKbStr,
                        onTextChange = { s -> if (s.isEmpty() || s.all { it.isDigit() }) speedLimitKbStr = s },
                        placeholder = "0",
                        textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 自定义 User-Agent（预设下拉 + 自由文本）
            EditorFieldBlock(
                label = myStringResource(Res.string.settings_default_user_agent),
            ) {
                val customMarker = remember { "__CUSTOM__" }
                val presets = UserAgentPresets.all
                val matched = remember(userAgent) { presets.firstOrNull { it.value == userAgent } }
                val possibleValues = remember { presets.map { it.value } + customMarker }
                val customLabel = myStringResource(Res.string.ua_preset_custom)
                RenderSpinner(
                    possibleValues = possibleValues,
                    value = matched?.value ?: customMarker,
                    onSelect = { chosen ->
                        if (chosen != customMarker) userAgent = chosen
                    },
                    modifier = Modifier.fillMaxWidth(),
                    render = { candidate ->
                        val title = presets.firstOrNull { it.value == candidate }?.title?.rememberString() ?: customLabel
                        Text(title)
                    }
                )
                Spacer(Modifier.height(4.dp))
                MyTextField(
                    text = userAgent,
                    onTextChange = { userAgent = it },
                    placeholder = myStringResource(Res.string.site_manager_ua_placeholder),
                    textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 自定义请求头
            EditorFieldBlock(
                label = myStringResource(Res.string.site_manager_custom_headers),
                hint = myStringResource(Res.string.site_manager_custom_headers_hint),
            ) {
                MyTextField(
                    text = headersText,
                    onTextChange = { headersText = it },
                    singleLine = false,
                    maxLines = 4,
                    placeholder = "Referer: https://example.com/\nX-Token: abc",
                    textPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 扩展行为覆盖
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TriStateOverrideSelector(
                    title = myStringResource(Res.string.site_manager_ext_auto_capture),
                    value = autoCaptureOverride,
                    onChange = { autoCaptureOverride = it },
                    modifier = Modifier.weight(1f),
                )
                TriStateOverrideSelector(
                    title = myStringResource(Res.string.site_manager_ext_floating_bar),
                    value = floatingBarOverride,
                    onChange = { floatingBarOverride = it },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.onBackground / 0.1f))
        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionButton(
                text = myStringResource(Res.string.delete),
                onClick = onDelete,
            )
            ActionButton(
                text = myStringResource(Res.string.site_manager_save),
                enabled = host.isNotBlank(),
                onClick = {
                    val parsedHeaders = headersText
                        .lineSequence()
                        .mapNotNull { line ->
                            val idx = line.indexOf(':')
                            if (idx <= 0) null
                            else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                        }
                        .filter { it.first.isNotEmpty() }
                        .toMap()
                        .takeIf { it.isNotEmpty() }

                    onSave(
                        PerHostSettingsItem(
                            host = host.trim(),
                            username = username.trim().takeIf { it.isNotEmpty() },
                            password = password.takeIf { it.isNotEmpty() },
                            userAgent = userAgent.trim().takeIf { it.isNotEmpty() },
                            threadCount = threadCountStr.toIntOrNull()?.takeIf { it > 0 }?.coerceIn(1, 128),
                            speedLimit = speedLimitKbStr.toLongOrNull()?.takeIf { it > 0L }?.times(1024L),
                            maxConcurrentDownloads = maxConcurrentStr.toIntOrNull()?.takeIf { it > 0 }?.coerceIn(1, 32),
                            customHeaders = parsedHeaders,
                            autoCapture = autoCaptureOverride,
                            showFloatingBar = floatingBarOverride,
                        )
                    )
                },
            )
        }
    }
}

@Composable
private fun EditorFieldBlock(
    label: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, fontSize = myTextSizes.sm, fontWeight = FontWeight.Medium)
        if (!hint.isNullOrBlank()) {
            WithContentAlpha(0.6f) {
                Text(hint, fontSize = myTextSizes.xs)
            }
        }
        content()
    }
}

@Composable
private fun TriStateOverrideSelector(
    title: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options: List<Pair<Boolean?, String>> = listOf(
        null to myStringResource(Res.string.site_manager_override_follow_global),
        true to myStringResource(Res.string.enabled),
        false to myStringResource(Res.string.disabled),
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, fontSize = myTextSizes.sm, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (opt, label) ->
                val selected = value == opt
                Box(
                    Modifier
                        .weight(1f)
                        .clip(myShapes.defaultRounded)
                        .background(if (selected) myColors.primary / 0.2f else myColors.surface)
                        .border(
                            1.dp,
                            if (selected) myColors.primary else myColors.onBackground / 0.1f,
                            myShapes.defaultRounded,
                        )
                        .clickable { onChange(opt) }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, fontSize = myTextSizes.xs)
                }
            }
        }
    }
}
