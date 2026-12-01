package com.abdownloadmanager.shared.ui.widget

import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.resources.myStringResource

@Composable
fun AddUrlButton(
    modifier: Modifier = Modifier,
    colored: Boolean = true,
    accentColor: Color? = null,
    customIcon: IconSource? = null,
    onClick: () -> Unit,
) {
    val shape = myShapes.defaultRounded
    val addUrlIcon = customIcon ?: MyIcons.link
    val downloadIcon = MyIcons.download
    val accent = accentColor ?: Color(0xFF0EA5E9)
    val bgColor = if (colored) {
        accent.copy(alpha = if (myColors.isLight) 0.10f else 0.14f)
    } else {
        myColors.surface
    }
    val borderColor = if (colored) {
        accent.copy(alpha = if (myColors.isLight) 0.28f else 0.32f)
    } else {
        myColors.onSurface / 0.08f
    }
    Row(
        modifier
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .height(44.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WithContentAlpha(1f) {
            MyIcon(
                icon = addUrlIcon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (colored) accent else myColors.onBackground,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                myStringResource(Res.string.new_download),
                Modifier,
                maxLines = 1,
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(myColors.primaryGradient)
                .padding(6.dp)
        ) {
            MyIcon(
                downloadIcon,
                null,
                Modifier.size(16.dp),
                tint = myColors.onPrimaryGradient,
            )
        }
    }
}
