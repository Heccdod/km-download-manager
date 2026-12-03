package com.abdownloadmanager.desktop.pages.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.FirstFrameSignal
import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.desktop.window.custom.isMinimizedOrNull
import com.abdownloadmanager.desktop.window.custom.placementOrNull
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
import com.abdownloadmanager.desktop.window.custom.sizeOrNull
import com.abdownloadmanager.shared.util.LocalShortCutManager
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.mvi.HandleEffects
import com.abdownloadmanager.shared.util.rememberChild
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun HomeWindow(
    appComponent: AppComponent,
) {
    appComponent.showHomeSlot.rememberChild()?.let {
        HomeWindow(it, appComponent::closeHome)
    }
}

@Composable
private fun HomeWindow(
    homeComponent: HomeComponent,
    onCLoseRequest: () -> Unit,
) {
    val size by homeComponent.windowSize.collectAsState()
    val isMaximized by homeComponent.isMaximized.collectAsState()
    val windowState = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Fixed(
                size = size,
            ),
            positionProvider = WindowPositionProvider.CenteredOnScreen
        ),
        initialPlacement = if (isMaximized) {
            WindowPlacement.Maximized
        } else {
            WindowPlacement.Floating
        }
    )
    val windowIcon = MyIcons.appIcon
    val windowController = rememberWindowController(
        AppInfo.displayName,
        windowIcon.rememberPainter(),
    )
    val effectiveBackground by homeComponent.appearanceManager.effectiveBackgroundState.collectAsState()

    CompositionLocalProvider(
        LocalShortCutManager provides homeComponent.shortcutManager
    ) {
        CustomWindow(
            state = windowState,
            onCloseRequest = onCLoseRequest,
            windowController = windowController,
            onKeyEvent = {
                homeComponent.shortcutManager.handle(it)
            },
            minSize = DpSize(400.dp, 400.dp),
            backgroundLayer = {
                val bmp = effectiveBackground.bitmap
                if (bmp != null) {
                    // 壁纸已在 IO 线程通过 Skia 离屏降采样并预模糊一次，此处直接渲染以避免每帧实时 GPU blur 与首帧 glFinish 阻塞
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(effectiveBackground.opacity),
                    )
                    if (effectiveBackground.readabilityOverlay > 0f) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(myColors.background / effectiveBackground.readabilityOverlay)
                        )
                    }
                }
            },
        ) {
            @OptIn(FlowPreview::class)
            LaunchedEffect(windowState) {
                snapshotFlow {
                    if (windowState.isMinimizedOrNull == false && windowState.placementOrNull == WindowPlacement.Floating) {
                        windowState.sizeOrNull
                    } else {
                        null
                    }
                }
                    .filterNotNull()
                    .distinctUntilChanged()
                    .debounce(150.milliseconds)
                    .collect {
                        homeComponent.setWindowSize(it)
                    }
            }
            LaunchedEffect(windowState) {
                snapshotFlow { windowState.placementOrNull }
                    .filterNotNull()
                    .onEach {
                        homeComponent.setIsMaximized(it == WindowPlacement.Maximized)
                    }.launchIn(this)
            }
            HandleEffects(homeComponent) {
                when (it) {
                    HomeComponent.Effects.BringToFront -> {
                        windowState.requestMinimized(false)
                        window.toFront()
                    }

                    else -> {}
                }
            }
            BoxWithConstraints {
                HomePage(homeComponent)
                LaunchedEffect(Unit) {
                    // 放在 BoxWithConstraints（子组合）内 HomePage 之后，确保 HomePage 表格/工具栏完成首帧绘制后再发出信号
                    withFrameNanos { }
                    FirstFrameSignal.markRendered()
                }
            }
        }
    }
}
