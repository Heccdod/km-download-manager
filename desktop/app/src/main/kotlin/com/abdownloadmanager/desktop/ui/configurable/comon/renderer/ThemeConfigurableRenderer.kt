package com.abdownloadmanager.desktop.ui.configurable.comon.renderer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.RenderSpinner
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.configurable.item.ThemeConfigurable
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.mySpacings
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen

object ThemeConfigurableRenderer : ConfigurableRenderer<ThemeConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: ThemeConfigurable, configurableUiProps: ConfigurableUiProps) {
        RenderThemeConfig(configurable, configurableUiProps)
    }

    @Composable
    private fun RenderThemeConfig(cfg: ThemeConfigurable, configurableUiProps: ConfigurableUiProps) {
        val value by cfg.stateFlow.collectAsState()
        val possibleValues = cfg.possibleValuesFlow?.collectAsState()?.value ?: cfg.possibleValues
        val setValue = cfg::set
        val enabled = isConfigEnabled()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(cfg)
            },
            value = {
                RenderSpinner(
                    possibleValues = possibleValues,
                    value = value,
                    onSelect = {
                        setValue(it)
                    },
                    modifier = Modifier.widthIn(min = 180.dp),
                    enabled = enabled,
                    valueToString = cfg.valueToString,
                    itemTrailingContent = cfg.onEditTheme?.let { onEdit ->
                        { item, dismiss ->
                            if (item.id != ThemeManager.systemThemeInfo.id) {
                                MyIcon(
                                    icon = MyIcons.edit,
                                    contentDescription = myStringResource(Res.string.edit),
                                    tint = myColors.onSurface,
                                    modifier = Modifier
                                        .padding(end = 2.dp)
                                        .clip(myShapes.defaultRounded)
                                        .clickable {
                                            dismiss()
                                            onEdit(item)
                                        }
                                        .padding(6.dp)
                                        .size(13.dp)
                                )
                            }
                        }
                    },
                    footerContent = cfg.onCreateCustomTheme?.let { onCreate ->
                        { dismiss ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        dismiss()
                                        onCreate()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MyIcon(
                                    icon = MyIcons.add,
                                    contentDescription = null,
                                    tint = myColors.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = myStringResource(Res.string.theme_dropdown_custom),
                                    color = myColors.primary,
                                    fontSize = myTextSizes.base,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    },
                    render = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.ifThen(!enabled) {
                                alpha(0.5f)
                            }
                        ) {
                            Spacer(
                                Modifier
                                    .clip(CircleShape)
                                    .border(
                                        1.dp,
                                        Brush.verticalGradient(myColors.primaryGradientColors),
                                        CircleShape
                                    )
                                    .padding(1.dp)
                                    .background(
                                        it.color,
                                    )
                                    .size(16.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            WithContentAlpha(1f) {
                                Text(cfg.describe(it).rememberString(), fontSize = myTextSizes.lg)
                            }
                        }
                    }
                )
            }
        )
    }
}
