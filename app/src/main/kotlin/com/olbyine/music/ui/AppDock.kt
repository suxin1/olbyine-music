@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.olbyine.music.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.olbyine.music.AppDestination
import com.olbyine.music.MainUiState
import com.olbyine.music.data.LyricsDocument
import com.olbyine.music.data.Track
import com.olbyine.music.playback.PlaybackState

/**
 * 底部 Dock 栏、标签栏与悬浮迷你播放条（含 MiniPlayerRow 及其播放进度圆环）。
 */

internal data class MiniLyric(val index: Int, val line: com.olbyine.music.data.LyricLine)

@Composable
internal fun rememberMiniLyric(
    document: LyricsDocument,
    trackId: String?,
    clock: androidx.compose.runtime.State<Long>,
): androidx.compose.runtime.State<MiniLyric?> = remember(document, trackId) {
    derivedStateOf {
        if (trackId == null || document.trackId != trackId || !document.isSynchronized) return@derivedStateOf null
        val index = document.lineIndexAt(clock.value)
        val line = document.lines.getOrNull(index) ?: return@derivedStateOf null
        if (line.text.isBlank()) null else MiniLyric(index, line)
    }
}

@Composable
internal fun dockGlass(liquid: Boolean, cornerRadius: Dp): GlassStyle {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    return if (liquid) {
        GlassStyle(
            cornerRadius = cornerRadius,
            blur = 5.dp,
            tint = if (dark) Color.Black.copy(alpha = .24f) else Color.White.copy(alpha = .34f),
            saturation = 1.5f,
            lens = true,
            refractionHeight = 24.dp,
            refractionAmount = 24.dp,
            dispersion = true,
            highlight = Color.White.copy(alpha = if (dark) .55f else .8f),
            shadow = 14.dp,
            fallback = colors.surfaceContainerHigh,
        )
    } else {
        GlassStyle(
            cornerRadius = cornerRadius,
            blur = 26.dp,
            tint = colors.surfaceContainerHigh.copy(alpha = if (dark) .70f else .66f),
            saturation = 1.7f,
            highlight = Color.White.copy(alpha = if (dark) .14f else .45f),
            shadow = 14.dp,
            fallback = colors.surfaceContainerHigh,
        )
    }
}

internal suspend fun resolvePlayerCover(
    track: com.olbyine.music.data.Track?,
    kuwoCover: (suspend (Long, String, String) -> String?)? = null,
): String? {
    if (track == null) return null
    track.coverPath?.takeIf { java.io.File(it).let { f -> f.exists() && f.length() > 0 } }?.let { return it }
    remoteArtworkPath(track.artworkUrl)?.takeIf { java.io.File(it).exists() }?.let { return it }
    if (kuwoCover != null && track.id.startsWith("kw:")) {
        val songId = track.id.removePrefix("kw:").toLongOrNull()
        if (songId != null && songId > 0L) {
            val fetched = runCatching { kuwoCover(songId, track.title, track.artist) }.getOrNull()
            remoteArtworkPath(fetched)?.takeIf { java.io.File(it).exists() }?.let { return it }
        }
    }
    return embeddedCoverFile(track.uri)
}

internal fun embeddedCoverFile(uriText: String): String? {
    val app = com.olbyine.music.OlbyineApplication.instance ?: return null
    val cacheDir = java.io.File(app.cacheDir, "player-cover").apply { mkdirs() }
    val file = java.io.File(cacheDir, "embed-${Math.abs(uriText.hashCode())}-${uriText.length}.jpg")
    if (file.exists() && file.length() > 0) return file.absolutePath
    val retriever = android.media.MediaMetadataRetriever()
    val bytes = runCatching {
        val target = android.net.Uri.parse(uriText.substringBefore("#cue="))
        retriever.setDataSource(app, target)
        retriever.embeddedPicture
    }.getOrNull()
    runCatching { retriever.release() }
    if (bytes == null || bytes.isEmpty()) return null
    if (android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return null
    return runCatching { file.writeBytes(bytes); file.absolutePath }.getOrNull()
}

@Composable
internal fun miniPlayerStyle(liquid: Boolean, dockJoin: Float = 0f): GlassStyle {
    val spec = LocalStyleSpec.current
    val colors = MaterialTheme.colorScheme
    return when (spec.style) {
        com.olbyine.music.data.UiStyle.IOS -> dockGlass(liquid, MiniCorner)
        com.olbyine.music.data.UiStyle.MATERIAL -> GlassStyle(
            cornerRadius = 16.dp * (1f - dockJoin),
            blur = 0.dp,
            tint = androidx.compose.ui.graphics.lerp(colors.surfaceContainerHigh, colors.surfaceContainer, dockJoin),
            saturation = 1f,
            shadow = 3.dp * (1f - dockJoin),
            fallback = androidx.compose.ui.graphics.lerp(colors.surfaceContainerHigh, colors.surfaceContainer, dockJoin),
        )
        com.olbyine.music.data.UiStyle.HYPEROS -> dockGlass(false, 28.dp)
        com.olbyine.music.data.UiStyle.COLOROS -> dockGlass(false, 18.dp)
    }
}

@Composable
internal fun BottomDock(
    state: MainUiState,
    selected: AppDestination,
    source: BackdropSource,
    lyric: androidx.compose.runtime.State<MiniLyric?>,
    lyricClock: androidx.compose.runtime.State<Long>,
    modifier: Modifier,
    onMiniBounds: (Rect) -> Unit,
    onOpenPlayer: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragStop: (Float) -> Unit,
    onDragCancel: () -> Unit,
    onSelect: (AppDestination) -> Unit,
    tablet: Boolean = false,
    startInset: androidx.compose.ui.unit.Dp = 0.dp,
    miniSuppressed: Boolean = false,
    instantMini: Boolean = false,
    onMiniArtBounds: (Rect) -> Unit = {},
    dockReveal: Float = 1f,
    joinedDockHeightPx: Int? = null,
) {
    val liquid = state.settings.liquidGlassEnabled
    val spec = LocalStyleSpec.current
    val density = LocalDensity.current
    val navBottom = WindowInsets.navigationBars.getBottom(density)
    val bottomPadding = if (navBottom > 0) with(density) { navBottom.toDp() } + 6.dp else 10.dp
    val showMini = state.currentTrack != null && !miniSuppressed
    val joined = spec.style == com.olbyine.music.data.UiStyle.MATERIAL && !tablet
    Column(
        modifier.fillMaxWidth().padding(start = startInset)
            .then(if (joined) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier),
        verticalArrangement = Arrangement.spacedBy(if (joined) 0.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.currentTrack != null) {
            Box(
                Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .then(if (tablet) Modifier.widthIn(max = 600.dp) else Modifier.fillMaxWidth())
                        .then(if (tablet) Modifier.fillMaxWidth() else Modifier)
                        .padding(start = if (joined) 0.dp else 12.dp, end = if (joined) 0.dp else 12.dp, top = if (joined) 0.dp else 6.dp)
                        .height(MiniHeight)
                        .onGloballyPositioned { onMiniBounds(it.boundsInRoot()) },
                ) {}
            }
        }
        if (tablet) {
            Spacer(Modifier.navigationBarsPadding().height(6.dp))
        } else Box(
            Modifier.fillMaxWidth()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0))
                    val visibleHeight = joinedDockHeightPx ?: dockVisibleHeight(placeable.height, bottomPadding.roundToPx(), dockReveal)
                    layout(placeable.width, visibleHeight) { placeable.placeRelative(0, 0) }
                }
                .clipToBounds()
                .then(if (dockReveal <= .001f) Modifier.clearAndSetSemantics {} else Modifier)
                .graphicsLayer { alpha = dockReveal },
            contentAlignment = Alignment.TopCenter,
        ) { when (spec.dock) {
            DockKind.FLOATING_GLASS -> Box(
                Modifier.fillMaxWidth().padding(bottom = bottomPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                LiquidTabBar(
                    tabs = DockTabs,
                    selected = selected,
                    source = source,
                    liquid = liquid,
                    hapticsEnabled = state.settings.hapticsEnabled,
                    onSelect = onSelect,
                )
            }
            DockKind.FLOATING_BAR -> FloatingTabBar(
                tabs = DockTabs,
                selected = selected,
                source = source,
                onSelect = onSelect,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = bottomPadding),
            )
            DockKind.FLAT_BAR -> FlatTabBar(DockTabs, selected, source, onSelect)
            DockKind.NAVIGATION_BAR -> MaterialNavigationBar(DockTabs, selected, onSelect)
        } }
    }
}

@Composable
internal fun FlatTabBar(tabs: List<DockTab>, selected: AppDestination, source: BackdropSource, onSelect: (AppDestination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val style = remember(colors) {
        GlassStyle(
            cornerRadius = 0.dp,
            blur = 24.dp,
            tint = colors.surfaceContainer.copy(alpha = .82f),
            saturation = 1.6f,
            fallback = colors.surfaceContainer,
        )
    }
    Box(Modifier.fillMaxWidth().glass(source, style).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(62.dp), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val isSelected = tab.destination == selected
                val tint by animateColorAsState(if (isSelected) colors.primary else colors.onSurfaceVariant, label = "flat-tab")
                val tabPress = remember { MutableInteractionSource() }
                val pressed = rememberPressProgress(tabPress)
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = tabPress,
                            indication = null,
                            role = Role.Tab,
                        ) {
                            haptics.tab(com.olbyine.music.data.HapticArea.GESTURES)
                            onSelect(tab.destination)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.graphicsLayer { val s = 1f - .1f * pressed.value; scaleX = s; scaleY = s }) {
                        IconSwap(if (isSelected) tab.selectedIcon else tab.icon, tab.label, 24.dp, tint)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(tab.label, fontSize = 11.sp, color = tint, fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun FloatingTabBar(
    tabs: List<DockTab>,
    selected: AppDestination,
    source: BackdropSource,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Box(modifier.fillMaxWidth().height(64.dp).glass(source, dockGlass(false, 32.dp))) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val isSelected = tab.destination == selected
                val tint by animateColorAsState(if (isSelected) colors.primary else colors.onSurfaceVariant, label = "hyper-tab")
                val lift by animateFloatAsState(if (isSelected) 1f else 0f, spring(dampingRatio = .92f, stiffness = 600f), label = "hyper-lift")
                val tabPress = remember { MutableInteractionSource() }
                val pressed = rememberPressProgress(tabPress)
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = tabPress,
                            indication = null,
                            role = Role.Tab,
                        ) {
                            haptics.tab(com.olbyine.music.data.HapticArea.GESTURES)
                            onSelect(tab.destination)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.graphicsLayer { val s = 1f + .08f * lift - .08f * pressed.value; scaleX = s; scaleY = s }) {
                        IconSwap(if (isSelected) tab.selectedIcon else tab.icon, tab.label, 24.dp, tint)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(tab.label, fontSize = 10.5.sp, color = tint, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun MaterialNavigationBar(tabs: List<DockTab>, selected: AppDestination, onSelect: (AppDestination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    Box(Modifier.fillMaxWidth().background(colors.surfaceContainer).navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(MaterialNavigationHeight), verticalAlignment = Alignment.CenterVertically) {
            tabs.forEach { tab ->
                val isSelected = tab.destination == selected
                val indicator by animateFloatAsState(if (isSelected) 1f else 0f, spring(dampingRatio = 1f, stiffness = 500f), label = "m3-indicator")
                val tabPress = remember { MutableInteractionSource() }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = tabPress,
                            indication = null,
                            role = Role.Tab,
                        ) {
                            haptics.tab(com.olbyine.music.data.HapticArea.GESTURES)
                            onSelect(tab.destination)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.size(width = 64.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = .5f + .5f * indicator
                                    alpha = indicator
                                }
                                .clip(CircleShape)
                                .background(colors.secondaryContainer),
                        )
                        IconSwap(
                            if (isSelected) tab.selectedIcon else tab.icon,
                            tab.label,
                            24.dp,
                            if (isSelected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

internal fun tabSwitch(direction: Int, material: Boolean, reduce: Boolean): androidx.compose.animation.ContentTransform {
    if (reduce) return fadeIn(tween(120)).togetherWith(fadeOut(tween(80)))
    if (material) {
        return (fadeIn(tween(210, delayMillis = 90, easing = OlbyineTokens.Motion.easeOut)) +
            scaleIn(tween(210, delayMillis = 90, easing = OlbyineTokens.Motion.easeOut), initialScale = .92f))
            .togetherWith(fadeOut(tween(90, easing = androidx.compose.animation.core.LinearEasing)))
    }
    val glide = spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 1f, stiffness = 520f)
    return (fadeIn(tween(200, delayMillis = 30, easing = OlbyineTokens.Motion.easeOut)) +
        slideInHorizontally(glide) { width -> direction * width / 9 })
        .togetherWith(
            fadeOut(tween(120, easing = OlbyineTokens.Motion.easeOut)) +
                slideOutHorizontally(glide) { width -> -direction * width / 14 },
        )
}

internal val CollapseEaseIn = androidx.compose.animation.core.CubicBezierEasing(0.32f, 0f, 0.18f, 1f)
internal val CollapseEaseOut = androidx.compose.animation.core.CubicBezierEasing(0.36f, 0f, 0.16f, 1f)

internal val MiniCorner = 22.dp
internal val MiniHeight = 58.dp
internal val MiniArtSize = 42.dp
internal val MiniArtInset = 8.dp
internal val MaterialNavigationHeight = 80.dp
internal val TabWidth = 92.dp
internal val TabBarHeight = 62.dp
internal val TabBarPadding = 5.dp

internal data class DockTab(
    val destination: AppDestination,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

internal val DockTabs = listOf(
    DockTab(AppDestination.LIBRARY, "音乐库", Icons.Outlined.LibraryMusic, Icons.Rounded.LibraryMusic),
    DockTab(AppDestination.ONLINE, "流媒体", Icons.Outlined.Cloud, Icons.Rounded.Cloud),
    DockTab(AppDestination.SETTINGS, "设置", Icons.Outlined.Settings, Icons.Rounded.Settings),
)

@Composable
internal fun LiquidTabBar(
    tabs: List<DockTab>,
    selected: AppDestination,
    source: BackdropSource,
    liquid: Boolean,
    hapticsEnabled: Boolean,
    onSelect: (AppDestination) -> Unit,
) {
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val tabWidthPx = with(density) { TabWidth.toPx() }
    val paddingPx = with(density) { TabBarPadding.toPx() }
    val maxX = tabWidthPx * (tabs.size - 1)
    val selectedIndex = tabs.indexOfFirst { it.destination == selected }.coerceAtLeast(0)
    val indicatorX = remember { androidx.compose.animation.core.Animatable(selectedIndex * tabWidthPx) }
    val press = remember { androidx.compose.animation.core.Animatable(0f) }
    var velocity by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val currentTabs by androidx.compose.runtime.rememberUpdatedState(tabs)
    val currentSelect by androidx.compose.runtime.rememberUpdatedState(onSelect)
    LaunchedEffect(selectedIndex, tabWidthPx) {
        if (!dragging) indicatorX.animateTo(selectedIndex * tabWidthPx, spring(dampingRatio = .72f, stiffness = 380f))
    }
    val accentSource = rememberBackdropSource()
    val barStyle = dockGlass(liquid, TabBarHeight / 2)
    val primary = MaterialTheme.colorScheme.primary
    val indicatorStyle = barStyle.copy(
        cornerRadius = (TabBarHeight - TabBarPadding * 2) / 2,
        lens = liquid,
        refractionHeight = 12.dp,
        refractionAmount = 16.dp,
        dispersion = liquid,
        highlight = if (liquid) Color.White.copy(alpha = .85f) else Color.Transparent,
        shadow = 0.dp,
    )
    val indicatorDynamics = remember { GlassDynamics(lensProgress = { press.value }) }

    Box(
        Modifier
            .width(TabWidth * tabs.size + TabBarPadding * 2)
            .height(TabBarHeight)
            .glass(source, barStyle)
            .pointerInput(tabs.size, tabWidthPx) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = indicatorX.value
                    val fingerX = down.position.x - paddingPx - tabWidthPx / 2f
                    val onIndicator = kotlin.math.abs(fingerX - start) < tabWidthPx / 2f
                    val origin = if (onIndicator) start else fingerX.coerceIn(0f, maxX)
                    dragging = true
                    scope.launch { press.animateTo(1f, spring(dampingRatio = .85f, stiffness = 600f)) }
                    if (!onIndicator) scope.launch { indicatorX.animateTo(origin, spring(dampingRatio = .8f, stiffness = 600f)) }
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var moved = false
                    var lastIndex = kotlin.math.round(origin / tabWidthPx).toInt()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val dx = change.position.x - down.position.x
                        if (!moved && kotlin.math.abs(dx) > viewConfiguration.touchSlop) moved = true
                        if (moved) {
                            val x = rubberbandClamp(origin + dx, 0f, maxX, dimension = tabWidthPx * .4f)
                            scope.launch { indicatorX.snapTo(x) }
                            velocity = tracker.calculateVelocity().x
                            val index = kotlin.math.round(x / tabWidthPx).toInt().coerceIn(0, currentTabs.lastIndex)
                            if (index != lastIndex) {
                                haptics.tick(com.olbyine.music.data.HapticArea.GESTURES)
                                lastIndex = index
                            }
                            change.consume()
                        }
                    }
                    val flingVelocity = tracker.calculateVelocity().x
                    val finalIndex = if (moved) {
                        kotlin.math.round((indicatorX.value + projectFling(flingVelocity, .99f)) / tabWidthPx).toInt()
                    } else {
                        ((down.position.x - paddingPx) / tabWidthPx).toInt()
                    }.coerceIn(0, currentTabs.lastIndex)
                    dragging = false
                    velocity = 0f
                    scope.launch {
                        indicatorX.animateTo(
                            finalIndex * tabWidthPx,
                            spring(dampingRatio = .86f, stiffness = 420f),
                            initialVelocity = if (moved) flingVelocity else 0f,
                        )
                    }
                    scope.launch { press.animateTo(0f, spring(dampingRatio = .82f, stiffness = 300f)) }
                    if (!moved || finalIndex != lastIndex) haptics.tab(com.olbyine.music.data.HapticArea.GESTURES)
                    currentSelect(currentTabs[finalIndex].destination)
                }
            }
            .padding(TabBarPadding),
    ) {
        TabRowContent(tabs, accent = true, modifier = Modifier.matchParentSize().hiddenBackdropSource(accentSource))
        TabRowContent(tabs, accent = false, modifier = Modifier.matchParentSize())
        Box(
            Modifier
                .width(TabWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    translationX = indicatorX.value
                    val p = press.value
                    val stretch = (kotlin.math.abs(velocity) / 7000f).coerceAtMost(.16f) * p
                    scaleX = 1f + .08f * p + stretch
                    scaleY = 1f + .08f * p - stretch * .5f
                }
                .glass(source, indicatorStyle, dynamics = indicatorDynamics, sharpSources = listOf(accentSource))
                .drawBehind { drawRect(primary.copy(alpha = .13f * (1f - press.value * .6f))) },
        )
    }
}

@Composable
internal fun TabRowContent(tabs: List<DockTab>, accent: Boolean, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        tabs.forEach { tab ->
            Column(
                Modifier.width(TabWidth).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val tabInk = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                val dockIcon = if (accent) tab.selectedIcon else tab.icon
                val isSettingsTab = tab.destination == AppDestination.SETTINGS
                StyledCenteredIcon(
                    dockIcon,
                    contentDescription = if (accent) null else tab.label,
                    modifier = Modifier
                        .size(22.dp)
                        .then(if (isSettingsTab) Modifier.offset(x = (5f / 3f).dp) else Modifier),
                    tint = tabInk,
                    opticalCenterInset = 0.dp,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    tab.label,
                    fontSize = 11.sp,
                    fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun MiniPlayerSurface(
    track: Track,
    playback: PlaybackState,
    source: BackdropSource,
    style: GlassStyle,
) {
    // 进度条已移到播放 / 暂停按钮外圈的圆环上，这里只保留玻璃底板
    Box(Modifier.fillMaxSize().glass(source, style))
}

/** 悬浮条滑动位移与待接管曲目放在同一个状态里，一次写入，避免两者分步更新时闪回旧曲目。 */
private data class MiniSwipeState(val offsetX: Float = 0f, val pending: Track? = null)

@Composable
internal fun MiniPlayer(
    track: Track,
    playback: PlaybackState,
    lyric: MiniLyric?,
    lyricClock: androidx.compose.runtime.State<Long>,
    source: BackdropSource,
    style: GlassStyle,
    modifier: Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragStop: (Float) -> Unit,
    onDragCancel: () -> Unit,
    onArtBounds: (Rect) -> Unit = {},
    dockCollapsed: Boolean = false,
    dockReveal: Float = 1f,
    onToggleDock: (() -> Unit)? = null,
    dockToggleProgress: Float = 1f,
    /** 左右滑动时预渲染的上一首 / 下一首（没有则为空，此时该方向划不动）。 */
    previousTrack: Track? = null,
    nextTrack: Track? = null,
    /** 滑过阈值并走完滑动动画后回调：true = 下一首，false = 上一首。缺省时退回 onNext / onPrevious。 */
    onSwipeCommit: ((Boolean) -> Unit)? = null,
) {
    val currentDragStart by rememberUpdatedState(onDragStart)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentDragStop by rememberUpdatedState(onDragStop)
    val currentDragCancel by rememberUpdatedState(onDragCancel)
    val currentNext by rememberUpdatedState(onNext)
    val currentPrevious by rememberUpdatedState(onPrevious)
    val currentPreviousTrack by rememberUpdatedState(previousTrack)
    val currentNextTrack by rememberUpdatedState(nextTrack)
    val currentSwipeCommit by rememberUpdatedState(onSwipeCommit)
    var swipeState by remember { androidx.compose.runtime.mutableStateOf(MiniSwipeState()) }
    var swipeWidth by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val swipeScope = rememberCoroutineScope()
    val swipeHaptics = rememberHaptics()
    val swipeAnim = remember { androidx.compose.animation.core.Animatable(0f) }
    // awaitEachGesture 是受限挂起函数，不能在其中调用 Animatable 的挂起方法；
    // 拖动时直接写 swipeX 保证跟手，回弹 / 滑出动画则在 swipeScope 里用 Animatable 驱动。
    suspend fun animateSwipe(target: Float, durationMs: Int, easing: androidx.compose.animation.core.Easing) {
        swipeAnim.snapTo(swipeState.offsetX)
        swipeAnim.animateTo(target, tween(durationMs, easing = easing)) { swipeState = swipeState.copy(offsetX = value) }
    }
    LaunchedEffect(track.id) {
        val pending = swipeState.pending
        if (pending != null && pending.id == track.id) swipeState = swipeState.copy(pending = null)
    }
    LaunchedEffect(swipeState.pending) {
        val pending = swipeState.pending
        if (pending != null) {
            // 只有在播放器迟迟没切过去时才放弃预览；1.5 秒短超时会在切歌慢时闪回旧曲目
            kotlinx.coroutines.delay(10_000)
            if (swipeState.pending?.id == pending.id && pending.id != track.id) {
                swipeState = swipeState.copy(pending = null)
            }
        }
    }
    val shownTrack = swipeState.pending ?: track
    val swipeX = swipeState.offsetX
    Box(
        modifier
            .fillMaxWidth()
            .height(MiniHeight)
            .clipToBounds()
            .glass(source, style)
            .onSizeChanged { swipeWidth = it.width }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    val slop = viewConfiguration.touchSlop
                    var previousY = down.position.y
                    var previousX = down.position.x
                    var totalY = 0f
                    var totalX = 0f
                    var dragStarted = false
                    var sideways = false
                    var canceled = false
                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                    // 有相邻曲目才允许滑到整条宽；没有的话只给一点橡皮筋阻力
                    val clampSwipe: (Float) -> Float = { x ->
                        val hasNeighbor = if (x < 0f) currentNextTrack != null else if (x > 0f) currentPreviousTrack != null else true
                        if (hasNeighbor) x.coerceIn(-widthPx, widthPx)
                        else x.coerceIn(-widthPx * .12f, widthPx * .12f)
                    }
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size > 1) {
                            canceled = true
                            if (dragStarted) currentDragCancel()
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) {
                            if (dragStarted && pressed.isNotEmpty()) {
                                canceled = true
                                currentDragCancel()
                            }
                            break
                        }
                        val deltaY = change.position.y - previousY
                        val deltaX = change.position.x - previousX
                        previousY = change.position.y
                        previousX = change.position.x
                        tracker.addPosition(change.uptimeMillis, change.position)
                        if (!dragStarted && !sideways) {
                            totalY += deltaY
                            totalX += deltaX
                            if (kotlin.math.abs(totalX) > slop && kotlin.math.abs(totalX) > kotlin.math.abs(totalY)) {
                                sideways = true
                                swipeState = swipeState.copy(offsetX = clampSwipe(totalX))
                                change.consume()
                            } else if (totalY <= -slop) {
                                dragStarted = true
                                currentDragStart()
                                currentDrag(totalY + slop)
                                change.consume()
                            }
                        } else if (dragStarted) {
                            totalX += deltaX
                            currentDrag(deltaY)
                            change.consume()
                        } else {
                            totalX += deltaX
                            swipeState = swipeState.copy(offsetX = clampSwipe(totalX))
                            change.consume()
                        }
                    }
                    if (dragStarted && !canceled) {
                        currentDragStop(tracker.calculateVelocity().y)
                    } else if (sideways) {
                        val velocityX = tracker.calculateVelocity().x
                        val width = widthPx
                        val threshold = width * .16f
                        // 用本次手势累计的最终位移判断，不能用组合时捕获的 swipeX（它是手势开始前的旧值）
                        val finalX = clampSwipe(totalX)
                        val goNext = currentNextTrack != null && (finalX <= -threshold || velocityX <= -600f)
                        val goPrevious = currentPreviousTrack != null && (finalX >= threshold || velocityX >= 600f)
                        if (!canceled && (goNext || goPrevious)) {
                            val direction = if (goNext) -1f else 1f
                            swipeScope.launch {
                                // 滑到整条宽：预渲染的相邻条正好滑到中间
                                animateSwipe(direction * width, 180, CollapseEaseOut)
                                // 归位与待接管曲目一次写入，不会先出现「位移归零但内容还是旧歌」的一帧
                                swipeState = MiniSwipeState(
                                    pending = if (goNext) currentNextTrack else currentPreviousTrack,
                                )
                                swipeHaptics.tick(com.olbyine.music.data.HapticArea.GESTURES)
                                val commit = currentSwipeCommit
                                if (commit != null) commit(goNext)
                                else if (goNext) currentNext() else currentPrevious()
                            }
                        } else {
                            swipeScope.launch { animateSwipe(0f, 200, CollapseEaseIn) }
                        }
                    }
                }
            }
            .clickable(onClickLabel = "打开播放器", onClick = onOpen),
    ) {
        // 左右两侧预渲染相邻曲目的条：平时在条外（被裁剪），滑动时跟着 finger 移到中间
        val width = swipeWidth.toFloat()
        if (previousTrack != null) {
            MiniPlayerRow(
                track = previousTrack,
                playback = playback,
                lyric = null,
                clock = lyricClock,
                showArtwork = true,
                interactive = false,
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .graphicsLayer { translationX = if (swipeX > 0f) swipeX - width else -width },
            )
        }
        if (nextTrack != null) {
            MiniPlayerRow(
                track = nextTrack,
                playback = playback,
                lyric = null,
                clock = lyricClock,
                showArtwork = true,
                interactive = false,
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .graphicsLayer { translationX = if (swipeX < 0f) swipeX + width else width },
            )
        }
        MiniPlayerRow(
            track = shownTrack,
            artBounds = onArtBounds,
            playback = playback,
            lyric = lyric,
            clock = lyricClock,
            showArtwork = true,
            interactive = true,
            onToggle = onToggle,
            onNext = onNext,
            dockCollapsed = dockCollapsed,
            dockReveal = dockReveal,
            onToggleDock = onToggleDock,
            dockToggleProgress = dockToggleProgress,
            instantTrackChange = swipeState.pending != null,
            modifier = Modifier.graphicsLayer {
                translationX = swipeX
                val progress = (kotlin.math.abs(swipeX) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                alpha = 1f - progress * .35f
            },
        )
    }
}

@Composable
internal fun MiniPlayerRow(
    track: Track,
    artBounds: (Rect) -> Unit = {},
    playback: PlaybackState,
    lyric: MiniLyric?,
    clock: androidx.compose.runtime.State<Long>,
    showArtwork: Boolean,
    interactive: Boolean,
    onToggle: () -> Unit = {},
    onNext: () -> Unit = {},
    dockCollapsed: Boolean = false,
    dockReveal: Float = 1f,
    onToggleDock: (() -> Unit)? = null,
    dockToggleProgress: Float = 1f,
    /** 左右滑动切换时由外层接管了滑动动画：内部标题 / 封面不再播自己那套小滑入过渡，避免重复抖动。 */
    instantTrackChange: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val progressClock = rememberPlaybackClock(playback, enabled = interactive, intervalMs = 250L)
    val progressDuration = playback.durationMs.takeIf { it > 0L } ?: track.durationMs
    val progressFraction = if (progressDuration > 0L) {
        ((playback.pendingSeekMs ?: progressClock.value).toFloat() / progressDuration).coerceIn(0f, 1f)
    } else 0f
    val ringTrack = MaterialTheme.colorScheme.onSurface.copy(alpha = .20f)
    val ringProgress = MaterialTheme.colorScheme.onSurface
    Row(
        modifier.fillMaxSize().padding(start = MiniArtInset, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val direction = rememberSkipDirection(playback.currentIndex, playback.mediaItemCount)
        val travel = skipDistance()
        val reduce = LocalReduceMotion.current
        val artwork: @Composable (Track) -> Unit = { shown ->
            TrackArtwork(shown, Modifier.size(MiniArtSize).onGloballyPositioned { artBounds(it.boundsInRoot()) }, corner = OlbyineTokens.Corner.thumb)
        }
        if (showArtwork) {
            // 滑动切换时外层已经播完整段位移动画，这里直接出封面，不让 AnimatedContent 残留上一首
            if (instantTrackChange) artwork(track)
            else AnimatedContent(
                targetState = track,
                contentKey = { it.coverPath ?: it.artworkUrl ?: it.id },
                transitionSpec = { skipTransition(direction, travel / 2, reduce) },
                label = "mini-art",
            ) { shown -> artwork(shown) }
        } else Spacer(Modifier.size(MiniArtSize))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val title: @Composable (Track) -> Unit = { shown ->
                Text(
                    shown.title,
                    Modifier.fillMaxWidth().then(
                        if (interactive && !reduce) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2_200, velocity = 28.dp)
                        else Modifier,
                    ),
                    maxLines = 1,
                    overflow = if (interactive && !reduce) TextOverflow.Clip else TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (instantTrackChange) title(track)
            else AnimatedContent(
                targetState = track,
                contentKey = { it.id },
                transitionSpec = { skipTransition(direction, travel, reduce) },
                label = "mini-title",
            ) { shown -> title(shown) }
            val lyricStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
            AnimatedContent(
                targetState = lyric,
                contentKey = { it?.index ?: -1 },
                transitionSpec = {
                    (slideInVertically(spring(dampingRatio = .9f, stiffness = 420f)) { it } + fadeIn(tween(200)))
                        .togetherWith(slideOutVertically(spring(dampingRatio = .9f, stiffness = 420f)) { -it } + fadeOut(tween(140)))
                },
                label = "mini-subtitle",
            ) { shown ->
                if (shown != null) {
                    LyricSweepLine(
                        line = shown.line,
                        clock = clock,
                        started = true,
                        synced = true,
                        style = lyricStyle,
                        ink = MaterialTheme.colorScheme.onSurface,
                        centered = false,
                        unsungAlpha = .5f,
                    )
                } else {
                    Text(
                        track.artist,
                        Modifier.fillMaxWidth(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.size(32.dp).clip(CircleShape)
                .drawBehind {
                    val stroke = 2.dp.toPx()
                    val inset = stroke / 2f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(
                        color = ringTrack,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                    )
                    if (progressFraction > 0f) {
                        drawArc(
                            color = ringProgress,
                            startAngle = -90f,
                            sweepAngle = 360f * progressFraction,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = stroke,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            ),
                        )
                    }
                }
                .then(if (interactive) Modifier.pressable(label = "播放或暂停", onClick = onToggle) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (playback.isBuffering) {
                OlbyineSpinner(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
            } else {
                AnimatedContent(
                    targetState = playback.isPlaying,
                    transitionSpec = {
                        (fadeIn(tween(140)) + scaleIn(initialScale = .7f, animationSpec = tween(160, easing = OlbyineTokens.Motion.easeOut)))
                            .togetherWith(fadeOut(tween(90)))
                    },
                    label = "mini-play",
                ) { playing ->
                    StyledIcon(
                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (playing) "暂停" else "播放",
                        Modifier.size(20.dp).offset(x = if (playing) 0.dp else 1.5.dp).then(morphBlur()),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        val togetherState = LocalListenTogether.current?.state?.collectAsStateWithLifecycle()?.value
        if (togetherState?.room != null) {
            Spacer(Modifier.size(32.dp))
        } else {
            Spacer(Modifier.width(2.dp))
            if (interactive) {
                GhostIconButton(Icons.Rounded.SkipNext, "下一首", onNext, size = 34.dp, iconSize = 20.dp)
            } else {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    StyledIcon(Icons.Rounded.SkipNext, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        val dockToggleAction = onToggleDock
        val toggleProgress by animateFloatAsState(
            targetValue = if (dockToggleAction != null) dockToggleProgress.coerceIn(0f, 1f) else 0f,
            animationSpec = tween(if (LocalReduceMotion.current) 0 else 220, easing = OlbyineTokens.Motion.easeOut),
            label = "mini-dock-toggle",
        )
        val label = if (dockCollapsed) "展开 Dock 栏" else "收起 Dock 栏"
        Spacer(Modifier.width(2.dp * toggleProgress))
        Box(
            Modifier.width(32.dp * toggleProgress).height(32.dp).clip(CircleShape)
                .graphicsLayer { alpha = toggleProgress },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize()
                    .then(
                        if (interactive && toggleProgress > .999f && dockToggleAction != null) {
                            Modifier.semantics { contentDescription = label }.pressable(label = label, onClick = dockToggleAction)
                        } else Modifier.clearAndSetSemantics {},
                    ),
                contentAlignment = Alignment.Center,
            ) {
                StyledIcon(
                    Icons.Rounded.KeyboardArrowDown,
                    null,
                    Modifier.size(16.dp).graphicsLayer { rotationZ = 180f * (1f - dockReveal) },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
