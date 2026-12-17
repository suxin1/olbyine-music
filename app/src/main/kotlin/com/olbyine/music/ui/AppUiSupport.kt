@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.olbyine.music.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.ui.unit.dp
import com.olbyine.music.data.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * 主界面配套的系统辅助：刷新率切换、屏幕常亮/全屏辅助、音量 HUD、音源解析与状态栏挖孔适配。
 */

internal enum class RefreshMode { SYSTEM, PLAYER, LYRICS }

internal fun Activity.applyRefreshMode(mode: RefreshMode) {
    val window = window ?: return
    val rates = runCatching { window.decorView.display?.supportedModes?.map { it.refreshRate } }.getOrNull().orEmpty()
    val rate = when (mode) {
        RefreshMode.SYSTEM -> 0f
        RefreshMode.PLAYER, RefreshMode.LYRICS -> rates.maxOrNull() ?: 0f
    }
    window.attributes = window.attributes.apply { preferredRefreshRate = rate }
}

internal fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

internal val SPEEDS = listOf(.75f, 1f, 1.25f, 1.5f, 2f)
internal fun Float.formatSpeed(): String = if (this % 1f == 0f) "${toInt()}.0" else toString()
internal val AUDIO_MIME_TYPES = arrayOf("audio/*", "audio/mp4", "audio/x-m4a", "video/mp4", "application/mp4", "application/ogg", "application/octet-stream", "application/x-ncm", "application/ncm", "text/plain", "application/x-cue", "text/x-cue")
internal val LYRIC_MIME_TYPES = arrayOf("*/*")

@Composable
internal fun VolumeHud(driver: com.olbyine.music.playback.usb.UsbDriverState, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(driver.volume) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        visible = true
        delay(1_300)
        visible = false
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.statusBarsPadding().padding(top = 8.dp),
        enter = fadeIn(tween(160, easing = OlbyineTokens.Motion.easeOut)) +
            scaleIn(initialScale = .92f, animationSpec = appleSpring(response = .3f)),
        exit = fadeOut(tween(OlbyineTokens.Motion.quickMs, easing = OlbyineTokens.Motion.easeOut)) +
            scaleOut(targetScale = .96f, animationSpec = tween(OlbyineTokens.Motion.quickMs, easing = OlbyineTokens.Motion.easeOut)),
    ) {
        Row(
            Modifier
                .shadow(12.dp, CircleShape)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .94f))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (driver.volume == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(120.dp).height(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .12f))) {
                Box(
                    Modifier.fillMaxHeight().fillMaxWidth(driver.volume / 100f).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text("${driver.volume}", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
        }
    }
}

internal fun neteaseSongOf(track: Track): com.olbyine.music.data.NeteaseSong? {
    val id = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") } ?: return null
    return com.olbyine.music.data.NeteaseSong(
        id = id,
        title = track.title,
        artists = listOf(track.artist),
        album = track.album,
        durationMs = track.durationMs,
        coverUrl = track.artworkUrl,
        unavailable = false,
    )
}

object SphereScrimHost {
    var zoom by mutableStateOf<androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>?>(null)
}

@androidx.compose.runtime.Composable
internal fun SphereScrimOverlay() {
    val alpha = (SphereScrimHost.zoom?.value ?: 0f).coerceIn(0f, 1f)
    if (alpha > 0.001f) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha }
                .background(MaterialTheme.colorScheme.background.copy(alpha = .78f)),
        )
    }
}





/** 状态栏被隐藏时，把状态栏顶部安全区补成挖孔（前置摄像头）的高度，免得内容被摄像头挡住。 */
internal fun keepClearOfCutout(insets: androidx.core.view.WindowInsetsCompat): androidx.core.view.WindowInsetsCompat {
    val type = androidx.core.view.WindowInsetsCompat.Type.statusBars()
    if (insets.isVisible(type) && insets.getInsets(type).top > 0) return insets
    val cutoutTop = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.displayCutout()).top
    if (cutoutTop <= 0) return insets
    val current = insets.getInsets(type)
    return androidx.core.view.WindowInsetsCompat.Builder(insets)
        .setInsets(type, androidx.core.graphics.Insets.of(current.left, maxOf(current.top, cutoutTop), current.right, current.bottom))
        .build()
}
