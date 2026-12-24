package com.olbyine.music.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
/** 首页顶栏显隐模式，对应 [NeteaseTabPrefs.headerMode] 的持久化值。 */
private enum class FloatingHeaderMode { ALWAYS, SCROLL, DIRECTION;

    companion object {
        fun of(value: String): FloatingHeaderMode = entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ALWAYS
    }
}

/** 供网易云 / 酷狗首页共用的浮动顶栏状态：显示进度、模糊底色和嵌套滚动连接。 */
internal class FloatingHeaderState(
    val shown: Float,
    val tint: Color,
    val connection: NestedScrollConnection,
)

/**
 * 首页顶栏的显隐逻辑：始终显示 / 滑动时显示（停下约 1.5 秒自动收起，回到顶部常驻）/ 上滑隐藏、下滑显示。
 * 切换标签页时重置状态；[label] 仅用于动画调试标识。
 */
@Composable
internal fun rememberFloatingHeader(tabKey: Any?, label: String): FloatingHeaderState {
    val context = LocalContext.current.applicationContext
    remember(context) { NeteaseTabPrefs.load(context) }
    val mode = FloatingHeaderMode.of(NeteaseTabPrefs.headerMode)
    var headerWanted by remember { mutableStateOf(true) }
    var lastScrollAt by remember { mutableLongStateOf(0L) }
    val scrolledFromTop = remember { floatArrayOf(0f) }
    LaunchedEffect(tabKey) {
        scrolledFromTop[0] = 0f
        headerWanted = true
    }
    LaunchedEffect(mode, lastScrollAt) {
        if (mode != FloatingHeaderMode.SCROLL) {
            if (mode == FloatingHeaderMode.ALWAYS) headerWanted = true
            return@LaunchedEffect
        }
        if (lastScrollAt == 0L) return@LaunchedEffect
        headerWanted = true
        kotlinx.coroutines.delay(1_500L)
        if (scrolledFromTop[0] < -4f) headerWanted = false
    }
    val connection = remember(mode) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // 记下离顶部滚了多远；到顶时多余的下拉说明已经在最上面
                scrolledFromTop[0] = if (available.y > 0f) 0f else (scrolledFromTop[0] + consumed.y).coerceAtMost(0f)
                when (mode) {
                    FloatingHeaderMode.SCROLL -> if (consumed.y != 0f) lastScrollAt = android.os.SystemClock.uptimeMillis()
                    FloatingHeaderMode.DIRECTION -> when {
                        scrolledFromTop[0] > -4f -> headerWanted = true
                        consumed.y < -6f -> headerWanted = false
                        consumed.y > 6f -> headerWanted = true
                    }
                    FloatingHeaderMode.ALWAYS -> Unit
                }
                return Offset.Zero
            }
        }
    }
    val shown by animateFloatAsState(
        if (mode == FloatingHeaderMode.ALWAYS || headerWanted) 1f else 0f,
        tween(280, easing = OlbyineTokens.Motion.easeInOut),
        label = label,
    )
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val tint = colors.background.copy(alpha = if (LocalPageBackdrop.current) (if (dark) .52f else .58f) else (if (dark) .80f else .84f))
    return FloatingHeaderState(shown, tint, connection)
}
