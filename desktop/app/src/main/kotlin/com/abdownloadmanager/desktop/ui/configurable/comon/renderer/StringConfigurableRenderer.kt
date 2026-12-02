package com.abdownloadmanager.desktop.ui.configurable.comon.renderer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.RenderSpinner
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.configurable.item.StringConfigurable
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import ir.amirab.util.compose.resources.myStringResource

object StringConfigurableRenderer : ConfigurableRenderer<StringConfigurable> {
    @Composable
    override fun RenderConfigurable(configurable: StringConfigurable, configurableUiProps: ConfigurableUiProps) {
        RenderStringConfig(configurable, configurableUiProps)
    }

    @Composable
    fun RenderStringConfig(cfg: StringConfigurable, configurableUiProps: ConfigurableUiProps) {
        val value by cfg.stateFlow.collectAsState()
        val setValue = cfg::set
        val enabled = isConfigEnabled()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(cfg)
            },
            value = {
                if (cfg.presets.isEmpty()) {
                    MyTextField(
                        modifier = Modifier.fillMaxWidth(),
                        text = value,
                        onTextChange = {
                            setValue(it)
                        },
                        enabled = enabled,
                        shape = myShapes.defaultRounded,
                        textPadding = PaddingValues(4.dp),
                        placeholder = "",
                    )
                } else {
                    val customMarker = remember { "__CUSTOM__" }
                    val matchedPreset = remember(cfg.presets, value) {
                        cfg.presets.firstOrNull { it.second == value }
                    }
                    val possibleValues = remember(cfg.presets) {
                        cfg.presets.map { it.second } + customMarker
                    }
                    val selectedSpinnerValue = matchedPreset?.second ?: customMarker
                    val customLabel = myStringResource(Res.string.ua_preset_custom)
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RenderSpinner(
                            possibleValues = possibleValues,
                            value = selectedSpinnerValue,
                            onSelect = { chosen ->
                                if (chosen != customMarker) {
                                    setValue(chosen)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = enabled,
                            render = { candidate ->
                                val label = cfg.presets.firstOrNull { it.second == candidate }
                                    ?.first
                                    ?.rememberString()
                                    ?: customLabel
                                Text(label)
                            }
                        )
                        MyTextField(
                            modifier = Modifier.fillMaxWidth(),
                            text = value,
                            onTextChange = {
                                setValue(it)
                            },
                            enabled = enabled,
                            shape = myShapes.defaultRounded,
                            textPadding = PaddingValues(4.dp),
                            placeholder = "",
                        )
                    }
                }
            }
        )
    }
}
