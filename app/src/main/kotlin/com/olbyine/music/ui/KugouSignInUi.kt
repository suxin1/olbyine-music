package com.olbyine.music.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MonetizationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.olbyine.music.KugouUiState
import com.olbyine.music.data.KugouBusiVip
import com.olbyine.music.data.KugouVipDetail
import com.olbyine.music.data.formatKugouVipDateTime
import com.olbyine.music.data.formatKugouVipExpireText
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * 酷狗「我的」页会员卡片：左侧签到日历入口 + 右侧畅听 / 概念会员到期状态
 * （移植自 MD3Music 用户中心 `_buildVipCard`）。
 */
@Composable
internal fun KugouVipCard(
    state: KugouUiState,
    onOpenCalendar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    val detail = state.vipDetail
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainer)
            .padding(12.dp).height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.width(76.dp).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                .background(cs.surfaceContainerHighest).clickable(onClick = onOpenCalendar)
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Rounded.EventAvailable, null, Modifier.size(24.dp), tint = cs.primary)
            Spacer(Modifier.height(4.dp))
            Text(
                "签到日历",
                style = tt.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            KugouVipMiniRow(
                title = "畅听会员",
                icon = Icons.Rounded.Headphones,
                active = detail?.activeOf("tvip"),
                iconBg = cs.secondaryContainer,
                iconFg = cs.onSecondaryContainer,
            )
            Spacer(Modifier.height(8.dp))
            KugouVipMiniRow(
                title = "概念会员",
                icon = Icons.Rounded.WorkspacePremium,
                active = detail?.activeOf("svip"),
                iconBg = cs.primaryContainer,
                iconFg = cs.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun KugouVipMiniRow(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: KugouBusiVip?,
    iconBg: Color,
    iconFg: Color,
) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    val dimmed = active == null
    val expireText = if (active != null) {
        formatKugouVipExpireText(active.vipEndTime) ?: formatKugouVipDateTime(active.vipEndTime)
    } else {
        "未开通"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                .background(if (dimmed) cs.surfaceContainerHighest else iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(16.dp), tint = if (dimmed) cs.onSurfaceVariant else iconFg)
        }
        Spacer(Modifier.width(8.dp))
        Text(title, style = tt.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        Spacer(Modifier.weight(1f))
        Text(
            expireText,
            style = tt.bodySmall,
            color = if (dimmed) cs.onSurfaceVariant.copy(alpha = .7f) else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 签到日历页（整页移植自 MD3Music `sign_in_calendar_page.dart`）：
 * 签到 / 听歌领取 / 广告领取三个按钮、当月打卡日历、本月打卡统计与畅听 / 概念会员到期时间。
 */
@Composable
internal fun KugouSignInCalendarPage(
    state: KugouUiState,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onManualSignIn: () -> Unit,
    onListenClaim: () -> Unit,
    onAdClaim: () -> Unit,
    onToggleAutoSignIn: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    val today = LocalDate.now()
    val year = today.year
    val month = today.monthValue
    val daysInMonth = today.lengthOfMonth()
    // weekday: Mon=1..Sun=7 → 周一开头，前导空格数为 weekday - 1
    val leading = today.withDayOfMonth(1).dayOfWeek.value - 1
    val receivedDays = remember(state.signInRecords, state.localSignedDays, year, month) {
        buildSet {
            // 只显示概念版(svip)签到记录，过滤畅听(tvip)
            state.signInRecords.forEach { record ->
                if (record.vipType.equals("svip", ignoreCase = true)) {
                    parseMonthDay(record.day, year, month)?.let { add(it) }
                }
            }
            // 本地兜底：服务端记录不及时时，合并本地已签日期，保证今天立即打勾
            state.localSignedDays.forEach { key -> parseMonthDay(key, year, month)?.let { add(it) } }
        }
    }
    val cells = remember(leading, daysInMonth) {
        val list = ArrayList<Int?>()
        repeat(leading) { list += null }
        for (day in 1..daysInMonth) list += day
        while (list.size % 7 != 0) list += null
        list
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OlbyineIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, size = 38.dp, iconSize = 19.dp)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("签到日历", style = tt.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "每日签到领取畅听 VIP 与概念版会员",
                    style = tt.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GhostIconButton(Icons.Rounded.Refresh, "刷新", onRefresh, enabled = !state.signInRecordsLoading)
        }
        if (state.signInMessage != null) {
            Text(
                state.signInMessage,
                Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                style = tt.bodySmall,
                color = cs.primary,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomPadding + 24.dp),
        ) {
            item(key = "calendar") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        Modifier.widthIn(max = 420.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerLow)
                            .padding(20.dp),
                    ) {
                        Text(
                            "%d 年 %d 月".format(year, month),
                            Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            style = tt.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PillButton(
                                text = if (state.manualSignInRunning) "签到中" else "签到",
                                onClick = onManualSignIn,
                                icon = Icons.Rounded.CheckCircleOutline,
                                style = PillStyle.TONAL,
                                enabled = !state.manualSignInRunning,
                                height = 34.dp,
                                horizontalPadding = 10.dp,
                            )
                            PillButton(
                                text = if (state.listenClaimRunning) "领取中" else "听歌领取",
                                onClick = onListenClaim,
                                icon = Icons.Rounded.Headphones,
                                style = PillStyle.TONAL,
                                enabled = !state.listenClaimRunning,
                                height = 34.dp,
                                horizontalPadding = 10.dp,
                            )
                            PillButton(
                                text = if (state.adClaimRunning) "领取中" else "广告领取",
                                onClick = onAdClaim,
                                icon = Icons.Rounded.MonetizationOn,
                                style = PillStyle.TONAL,
                                enabled = !state.adClaimRunning,
                                height = 34.dp,
                                horizontalPadding = 10.dp,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "仅签到异常时点击",
                            Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            style = tt.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("每日自动签到", style = tt.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "登录后自动领取畅听 VIP 与概念版会员",
                                    style = tt.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            OlbyineSwitch(state.autoSignInEnabled, onToggleAutoSignIn)
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(Modifier.fillMaxWidth()) {
                            listOf("一", "二", "三", "四", "五", "六", "日").forEach { label ->
                                Text(
                                    label,
                                    Modifier.weight(1f),
                                    textAlign = TextAlign.Center,
                                    style = tt.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurfaceVariant.copy(alpha = .6f),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            cells.chunked(7).forEach { week ->
                                Row(Modifier.fillMaxWidth()) {
                                    week.forEach { day ->
                                        Box(Modifier.weight(1f).height(38.dp), contentAlignment = Alignment.Center) {
                                            if (day != null) {
                                                KugouCalendarDayCell(
                                                    day = day,
                                                    isToday = day == today.dayOfMonth,
                                                    isFuture = day > today.dayOfMonth,
                                                    isReceived = day in receivedDays,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        KugouSignInStatFooter(receivedCount = receivedDays.size, daysInMonth = daysInMonth)
                        Spacer(Modifier.height(12.dp))
                        KugouVipExpirySection(state.vipDetail)
                    }
                }
            }
        }
    }
}

@Composable
private fun KugouCalendarDayCell(day: Int, isToday: Boolean, isFuture: Boolean, isReceived: Boolean) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    // 每个日期自成一个无障碍节点并念出状态，避免整块日历被合并成一长串数字
    val label = when {
        isReceived -> "$day 日，已签到"
        isToday -> "$day 日，今天，未签到"
        else -> "$day 日"
    }
    Box(Modifier.size(36.dp).clearAndSetSemantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(32.dp).clip(CircleShape)
                .background(
                    when {
                        isReceived -> cs.primary
                        isToday -> cs.primary.copy(alpha = .10f)
                        else -> Color.Transparent
                    },
                )
                .then(if (isToday && !isReceived) Modifier.border(2.dp, cs.primary, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$day",
                style = tt.bodySmall,
                fontWeight = if (isToday || isReceived) FontWeight.Bold else null,
                color = when {
                    isReceived -> cs.onPrimary
                    isToday -> cs.primary
                    isFuture -> cs.onSurfaceVariant.copy(alpha = .35f)
                    else -> cs.onSurface
                },
            )
        }
        if (isReceived) {
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = (-1).dp, y = (-1).dp).size(14.dp).clip(CircleShape)
                    .background(cs.secondary).border(1.5.dp, cs.surfaceContainerLow, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Check, null, Modifier.size(9.dp), tint = cs.onSecondary)
            }
        }
    }
}

@Composable
private fun KugouSignInStatFooter(receivedCount: Int, daysInMonth: Int) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    val progress = if (daysInMonth > 0) receivedCount.toFloat() / daysInMonth else 0f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHighest)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.size(56.dp),
                color = cs.primary,
                strokeWidth = 4.dp,
                trackColor = cs.surfaceContainerLow,
            )
            Text(
                "${(progress * 100).roundToInt()}%",
                style = tt.labelSmall,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("本月已打卡", style = tt.labelMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "$receivedCount",
                    style = tt.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "/ $daysInMonth 天",
                    Modifier.padding(bottom = 3.dp),
                    style = tt.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        if (receivedCount > 0) {
            Row(
                Modifier.clip(RoundedCornerShape(999.dp)).background(cs.secondaryContainer)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.LocalFireDepartment, null, Modifier.size(14.dp), tint = cs.onSecondaryContainer)
                Spacer(Modifier.width(4.dp))
                Text(
                    "坚持中",
                    style = tt.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSecondaryContainer,
                )
            }
        }
    }
}

/** 日历下方的会员到期区块：列出畅听 / 概念会员的具体到期时间。 */
@Composable
private fun KugouVipExpirySection(detail: KugouVipDetail?) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHighest)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text("会员到期时间", style = tt.labelMedium, color = cs.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        KugouVipExpiryRow("畅听会员", detail?.activeOf("tvip"))
        Spacer(Modifier.height(8.dp))
        KugouVipExpiryRow("概念会员", detail?.activeOf("svip"))
    }
}

@Composable
private fun KugouVipExpiryRow(title: String, active: KugouBusiVip?) {
    val cs = MaterialTheme.colorScheme
    val tt = MaterialTheme.typography
    val dimmed = active == null
    val relText = if (active != null) formatKugouVipExpireText(active.vipEndTime) else null
    val absText = if (active != null) formatKugouVipDateTime(active.vipEndTime) else null
    val status = if (dimmed) "未开通" else if (relText != null) "$relText · $absText" else absText.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = tt.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (dimmed) cs.onSurfaceVariant else cs.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            status,
            Modifier.weight(1f),
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = tt.bodySmall,
            color = if (dimmed) cs.onSurfaceVariant.copy(alpha = .7f) else cs.onSurfaceVariant,
        )
    }
}

/** 解析 `yyyy-MM-dd`（或 `yyyy/M/d` 前缀）日期，返回属于指定年月的日号；不匹配返回 null。 */
internal fun parseMonthDay(dayText: String, year: Int, month: Int): Int? {
    val match = Regex("^(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})").find(dayText.trim()) ?: return null
    val y = match.groupValues[1].toIntOrNull() ?: return null
    val m = match.groupValues[2].toIntOrNull() ?: return null
    val d = match.groupValues[3].toIntOrNull() ?: return null
    return if (y == year && m == month) d else null
}
