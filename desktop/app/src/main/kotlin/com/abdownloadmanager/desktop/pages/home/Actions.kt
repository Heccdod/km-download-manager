package com.abdownloadmanager.desktop.pages.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.ui.widget.Tooltip
import com.abdownloadmanager.shared.ui.widget.menu.custom.MyDropDown
import com.abdownloadmanager.shared.ui.widget.menu.custom.SubMenu
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.MultiplatformHorizontalScrollbar
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.WithContentColor
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.needScroll
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.action.MenuItem
import ir.amirab.util.ifThen

@Composable
fun Actions(
    list: List<MenuItem>,
    showLabels: Boolean,
) {
    Actions(
        entries = list.map {
            when (it) {
                MenuItem.Separator -> ToolbarEntry.Separator
                else -> ToolbarEntry.Action(ToolbarActionId.SETTINGS, it)
            }
        },
        showLabels = showLabels,
        coloredIcons = false,
    )
}

@Composable
fun Actions(
    entries: List<ToolbarEntry>,
    showLabels: Boolean,
    coloredIcons: Boolean,
    colorOverrides: Map<ToolbarActionId, Color> = emptyMap(),
    iconOverrides: Map<ToolbarActionId, IconSource> = emptyMap(),
) {
    val scrollState = rememberScrollState()
    Column {
        Row(
            Modifier
                .height(IntrinsicSize.Max)
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (entry in entries) {
                when (entry) {
                    ToolbarEntry.Separator -> {
                        Spacer(
                            Modifier
                                .padding(horizontal = 4.dp)
                                .fillMaxHeight()
                                .padding(vertical = 6.dp)
                                .width(1.dp)
                                .background(myColors.onBackground / 5)
                        )
                    }

                    is ToolbarEntry.Action -> {
                        val accentColor = if (coloredIcons) {
                            colorOverrides[entry.id] ?: entry.id.defaultAccentColor
                        } else {
                            null
                        }
                        val customIcon = iconOverrides[entry.id]
                        when (val a = entry.item) {
                            is MenuItem.SingleItem -> {
                                ActionButton(
                                    action = a,
                                    showLabels = showLabels,
                                    accentColor = accentColor,
                                    customIcon = customIcon,
                                )
                            }

                            is MenuItem.SubMenu -> {
                                GroupActionButton(
                                    action = a,
                                    showLabels = showLabels,
                                    accentColor = accentColor,
                                    customIcon = customIcon,
                                )
                            }

                            MenuItem.Separator -> Unit
                        }
                    }
                }
            }
        }
        val adapter = rememberScrollbarAdapter(scrollState)
        if (adapter.needScroll()) {
            MultiplatformHorizontalScrollbar(
                adapter = adapter,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
            )
        }
    }
}

@Composable
private fun ActionButton(
    modifier: Modifier = Modifier,
    action: MenuItem.SingleItem,
    showLabels: Boolean,
    accentColor: Color?,
    customIcon: IconSource? = null,
) {
    val enabled by action.isEnabled.collectAsState()
    Column(modifier) {
        ActionIconWithLabel(
            title = action.title.collectAsState().value,
            icon = customIcon ?: action.icon.collectAsState().value,
            showLabels = showLabels,
            accentColor = accentColor,
            onClick = {
                action()
            },
            enabled = enabled
        )
    }
}

@Composable
private fun GroupActionButton(
    modifier: Modifier = Modifier,
    action: MenuItem.SubMenu,
    showLabels: Boolean,
    accentColor: Color?,
    customIcon: IconSource? = null,
) {
    val enabled by action.isEnabled.collectAsState()
    var showSubMenu by remember { mutableStateOf(false) }
    Column(modifier) {
        ActionIconWithLabel(
            title = action.title.collectAsState().value,
            icon = customIcon ?: action.icon.collectAsState().value,
            showLabels = showLabels,
            accentColor = accentColor,
            onClick = {
                showSubMenu = !showSubMenu
            },
            enabled = enabled
        )
        val close = {
            showSubMenu = false
        }
        if (enabled && showSubMenu) {
            MyDropDown(onDismissRequest = close) {
                val items by action.items.collectAsState()
                SubMenu(subMenu = items, onRequestClose = close)
            }
        }
    }
}

@Composable
private fun ActionIconWithLabel(
    title: StringSource,
    icon: IconSource?,
    showLabels: Boolean,
    accentColor: Color?,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val badgeBgAlpha = if (myColors.isLight) 0.12f else 0.16f
    OptionalTooltip(
        title.takeIf { !showLabels },
    ) {
        Column(
            modifier = Modifier
                .clip(myShapes.defaultRounded)
                .clickable(enabled = enabled, onClick = onClick)
                .ifThen(!enabled) {
                    alpha(0.42f)
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WithContentColor(myColors.onBackground) {
                WithContentAlpha(1f) {
                    icon?.let {
                        val iconSize = if (showLabels) 22.dp else 26.dp
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .ifThen(accentColor != null) {
                                    background(accentColor?.copy(alpha = badgeBgAlpha) ?: Color.Transparent)
                                }
                                .padding(
                                    horizontal = if (showLabels) 8.dp else 7.dp,
                                    vertical = if (showLabels) 5.dp else 7.dp,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            MyIcon(
                                icon = it,
                                contentDescription = null,
                                tint = accentColor ?: myColors.onBackground,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }
                    if (showLabels) {
                        Spacer(Modifier.size(4.dp))
                        Text(title.rememberString(), maxLines = 1, fontSize = myTextSizes.sm)
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionalTooltip(
    tooltip: StringSource?,
    content: @Composable () -> Unit
) {
    if (tooltip != null) {
        Tooltip(tooltip) {
            content()
        }
    } else {
        content()
    }
}
