package com.abdownloadmanager.desktop.pages.toast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.LocalUiScale
import com.abdownloadmanager.shared.util.ui.theme.UiScaledContent
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.desktop.screen.applyUiScale
import kotlinx.coroutines.delay
import java.awt.GraphicsEnvironment

@Composable
fun SilentDownloadToastWindow(appComponent: AppComponent) {
    val toasts by appComponent.silentDownloadToasts.collectAsState()
    if (toasts.isEmpty()) return

    val uiScale = LocalUiScale.current
    val cardWidth = 360.applyUiScale(uiScale)
    val cardHeight = 114.applyUiScale(uiScale)
    val spacing = 8.applyUiScale(uiScale)
    val outerPadding = 12.applyUiScale(uiScale)
    val margin = 12

    val totalWidthDp = cardWidth + outerPadding * 2
    val totalHeightDp = cardHeight * toasts.size + spacing * (toasts.size - 1).coerceAtLeast(0) + outerPadding * 2

    val workBounds = remember(toasts.size) {
        GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    }
    val posX = (workBounds.x + workBounds.width - totalWidthDp - margin).coerceAtLeast(workBounds.x)
    val posY = (workBounds.y + workBounds.height - totalHeightDp - margin).coerceAtLeast(workBounds.y)

    val windowState = rememberWindowState(
        position = WindowPosition(posX.dp, posY.dp),
        size = DpSize(totalWidthDp.dp, totalHeightDp.dp),
    )

    LaunchedEffect(posX, posY, totalWidthDp, totalHeightDp) {
        windowState.size = DpSize(totalWidthDp.dp, totalHeightDp.dp)
        windowState.position = WindowPosition(posX.dp, posY.dp)
    }

    Window(
        onCloseRequest = {
            toasts.forEach { appComponent.dismissSilentDownloadToast(it.toastId) }
        },
        state = windowState,
        decoration = WindowDecoration.Undecorated(),
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        UiScaledContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (toast in toasts) {
                        key(toast.toastId) {
                            SilentDownloadToastCard(
                                toast = toast,
                                onClick = { appComponent.onClickSilentDownloadToast(toast) },
                                onDismiss = { appComponent.dismissSilentDownloadToast(toast.toastId) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SilentDownloadToastCard(
    toast: SilentDownloadToastItem,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    LaunchedEffect(toast.toastId, isHovered) {
        if (!isHovered) {
            delay(6_000L)
            onDismiss()
        }
    }

    val shape = myShapes.defaultRounded
    val borderColor = if (isHovered) myColors.primary else myColors.menuBorderColor
    Column(
        modifier = Modifier
            .width(360.dp)
            .height(114.dp)
            .shadow(8.dp, shape)
            .clip(shape)
            .border(1.dp, borderColor, shape)
            .background(myColors.menuGradientBackground, shape)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isCompleted = toast.kind == DownloadToastKind.Completed
            MyIcon(
                icon = if (isCompleted) MyIcons.check else MyIcons.download,
                contentDescription = null,
                tint = if (isCompleted) myColors.success else myColors.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = myStringResource(
                    if (isCompleted) {
                        Res.string.download_finish_toast_title
                    } else {
                        Res.string.download_start_toast_title
                    }
                ),
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Bold,
                color = myColors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            MyIcon(
                icon = MyIcons.windowClose,
                contentDescription = null,
                tint = myColors.onSurface / 0.65f,
                modifier = Modifier
                    .size(16.dp)
                    .pointerHoverIcon(PointerIcon.Default)
                    .clickable(onClick = onDismiss),
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            WithContentAlpha(0.92f) {
                Text(
                    text = "${myStringResource(Res.string.silent_download_toast_file_label)}: ${toast.fileName}",
                    fontSize = myTextSizes.sm,
                    color = myColors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            WithContentAlpha(0.72f) {
                Text(
                    text = "${myStringResource(Res.string.silent_download_toast_url_label)}: ${toast.downloadUrl}",
                    fontSize = myTextSizes.xs,
                    color = myColors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Text(
            text = myStringResource(Res.string.silent_download_toast_click_hint),
            fontSize = myTextSizes.xs,
            color = myColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
