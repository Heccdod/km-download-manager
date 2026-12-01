package com.abdownloadmanager.desktop.ui.configurable.platform.renderer

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import com.abdownloadmanager.desktop.ui.configurable.ConfigTemplate
import com.abdownloadmanager.desktop.ui.configurable.TitleAndDescription
import com.abdownloadmanager.desktop.ui.configurable.platform.item.ActionConfigurable
import com.abdownloadmanager.shared.ui.configurable.ConfigurableRenderer
import com.abdownloadmanager.shared.ui.configurable.ConfigurableUiProps
import com.abdownloadmanager.shared.ui.configurable.isConfigEnabled
import com.abdownloadmanager.shared.ui.widget.ActionButton

object ActionConfigurableRenderer : ConfigurableRenderer<ActionConfigurable> {
    @Composable
    override fun RenderConfigurable(
        configurable: ActionConfigurable,
        configurableUiProps: ConfigurableUiProps,
    ) {
        val enabled = isConfigEnabled()
        ConfigTemplate(
            modifier = configurableUiProps.modifier.padding(configurableUiProps.itemPaddingValues),
            title = {
                TitleAndDescription(configurable)
            },
            value = {
                ActionButton(
                    text = configurable.buttonText.rememberString(),
                    enabled = enabled,
                    onClick = configurable.onClick,
                )
            },
        )
    }
}
