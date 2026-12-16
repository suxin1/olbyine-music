package com.olbyine.music.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.olbyine.music.KugouCommentUiState
import com.olbyine.music.data.HapticArea
import com.olbyine.music.data.KugouComment
import com.olbyine.music.data.splitKugouReplyQuote
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val kugouCommentDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)

/**
 * 酷狗评论面板（歌曲 / 歌单通用），布局对齐本项目网易云 `NeteaseCommentsSheet`：
 * 玻璃底栏 + 「评论 · N」标题 + 精彩评论 / 最新评论 + 楼中楼回复页 + 底部输入栏。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KugouCommentsSheet(
    state: KugouCommentUiState,
    signedIn: Boolean,
    onDismiss: () -> Unit,
    onLoadMore: () -> Unit,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onOpenThread: (KugouComment) -> Unit,
    onCloseThread: () -> Unit,
    onReplyTarget: (KugouComment) -> Unit,
    onClearReplyTarget: () -> Unit,
    onLoadReplies: () -> Unit,
) {
    val haptics = rememberHaptics()
    val thread = state.thread
    val replyTarget = state.replyTarget
    val sheetHeight = (LocalConfiguration.current.screenHeightDp * .86f).dp
    val listState = rememberLazyListState()
    GlassBottomSheet(onDismissRequest = onDismiss, protectContentScroll = true) {
        // 在楼层回复页按返回：先回到评论列表
        BackHandler(enabled = thread != null, onBack = onCloseThread)
        Column(Modifier.fillMaxWidth().height(sheetHeight).imePadding()) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (thread != null) {
                    GhostIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回评论", onCloseThread, size = 40.dp, iconSize = 20.dp)
                    Spacer(Modifier.width(4.dp))
                }
                Column(Modifier.padding(start = if (thread == null) 8.dp else 0.dp)) {
                    SwapContent(
                        if (thread != null) "回复 · ${thread.replyCount}" else "评论" + if (state.total > 0) " · ${state.total}" else "",
                    ) { heading ->
                        Text(heading, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    }
                    val subtitle = state.targetTitle
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                if (thread != null) {
                    item(key = "parent") {
                        KugouCommentRow(thread, onReply = onReplyTarget, onReplies = null, modifier = itemMotion())
                    }
                    item(key = "parent-line") {
                        Overline("全部回复", itemMotion().padding(start = 6.dp, top = 8.dp, bottom = 4.dp))
                    }
                    itemsIndexed(state.replies, key = { _, it -> "r${it.id}" }) { index, reply ->
                        if (index >= state.replies.size - 4 && state.repliesMore && !state.repliesLoading && state.error == null) {
                            LaunchedEffect(state.replies.size) { onLoadReplies() }
                        }
                        KugouCommentRow(reply, onReply = onReplyTarget, onReplies = null, modifier = itemMotion())
                    }
                    if (state.repliesLoading && state.replies.isEmpty()) {
                        skeletonRows(4, avatar = true)
                    } else if (state.repliesLoading || state.error != null) {
                        item(key = "replies-state") {
                            LoadingOrError(state.repliesLoading, state.error, onLoadReplies, itemMotion())
                        }
                    } else if (state.replies.isEmpty()) {
                        item(key = "replies-empty") {
                            Text(
                                "还没有回复，来说两句吧",
                                itemMotion().fillMaxWidth().padding(horizontal = 6.dp, vertical = 20.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    if (state.hotComments.isNotEmpty()) {
                        item(key = "hot") {
                            Overline("精彩评论", itemMotion().padding(start = 6.dp, top = 8.dp, bottom = 4.dp))
                        }
                        itemsIndexed(state.hotComments, key = { index, it -> "h$index:${it.id}" }) { _, comment ->
                            KugouCommentRow(
                                comment,
                                onReply = onReplyTarget,
                                onReplies = { onOpenThread(comment) },
                                modifier = itemMotion(),
                            )
                        }
                    }
                    if (state.comments.isNotEmpty()) {
                        item(key = "latest") {
                            Overline("最新评论", itemMotion().padding(start = 6.dp, top = 14.dp, bottom = 4.dp))
                        }
                        itemsIndexed(state.comments, key = { _, it -> "l${it.id}" }) { index, comment ->
                            if (index >= state.comments.size - 5 && state.total > 0 && state.comments.size < state.total &&
                                !state.loading && state.error == null
                            ) {
                                LaunchedEffect(state.comments.size) { onLoadMore() }
                            }
                            KugouCommentRow(
                                comment,
                                onReply = onReplyTarget,
                                onReplies = { onOpenThread(comment) },
                                modifier = itemMotion(),
                            )
                        }
                    } else if (!state.loading && state.error == null) {
                        item(key = "empty") {
                            Text(
                                "还没有评论，来说两句吧",
                                itemMotion().fillMaxWidth().padding(horizontal = 6.dp, vertical = 20.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (state.loading && state.hotComments.isEmpty() && state.comments.isEmpty()) {
                        skeletonRows(6, avatar = true)
                    } else if (state.loading || state.error != null) {
                        item(key = "state") {
                            LoadingOrError(state.loading, state.error, onLoadMore, itemMotion())
                        }
                    }
                }
            }
            val hint = state.message
            if (!hint.isNullOrBlank()) {
                Text(
                    hint,
                    Modifier.padding(horizontal = 22.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            val lastTarget = remember { arrayOfNulls<KugouComment>(1) }
            if (replyTarget != null) lastTarget[0] = replyTarget
            AnimatedVisibility(
                visible = replyTarget != null,
                enter = fadeIn(tween(160, easing = OlbyineTokens.Motion.easeOut)) +
                    expandVertically(tween(200, easing = OlbyineTokens.Motion.easeOut)),
                exit = fadeOut(tween(100)) + shrinkVertically(tween(160, easing = OlbyineTokens.Motion.easeOut)),
            ) {
                val shown = replyTarget ?: lastTarget[0] ?: return@AnimatedVisibility
                Row(
                    Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "回复 @${shown.nickname}",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                    Text(
                        "取消",
                        Modifier.clip(CircleShape).clickable { onClearReplyTarget() }.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp).navigationBarsPadding().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    OlbyineTextField(
                        state.input,
                        onInput,
                        when {
                            !signedIn -> "登录酷狗音乐后可以发表评论"
                            replyTarget != null -> "回复 ${replyTarget.nickname}…"
                            else -> "说点什么…"
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                OlbyineIconButton(
                    Icons.AutoMirrored.Rounded.Send,
                    "发送",
                    {
                        if (state.input.isNotBlank() && !state.sending) {
                            haptics.confirm(HapticArea.MENUS)
                            onSend()
                        }
                    },
                    size = 46.dp,
                    container = MaterialTheme.colorScheme.primary,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    enabled = signedIn && state.input.isNotBlank() && !state.sending,
                )
            }
        }
    }
}

/** 单条评论（对齐网易云 `CommentRow`：头像 + 昵称 + 正文 + 引用 + 日期 / 查看回复 / 点赞数）。 */
@Composable
private fun KugouCommentRow(
    comment: KugouComment,
    onReply: (KugouComment) -> Unit,
    onReplies: ((KugouComment) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val (body, quote) = remember(comment.content) { splitKugouReplyQuote(comment.content) }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).semantics { isTraversalGroup = true }
            .clickable { onReply(comment) }
            .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        UrlImage(
            comment.avatarUrl,
            Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                comment.nickname,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            EmojiText(body, style = MaterialTheme.typography.bodyMedium)
            if (quote != null) {
                Text(
                    "@${quote.replaceFirst(":", "：")}",
                    Modifier.padding(top = 4.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .05f)).padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val date = remember(comment.timeMs) {
                    if (comment.timeMs > 0L) kugouCommentDateFormat.format(Date(comment.timeMs)) else ""
                }
                Text(
                    date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .7f),
                )
                if (onReplies != null && comment.replyCount > 0) {
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "查看 ${comment.replyCount} 条回复 ›",
                        Modifier.clip(CircleShape).clickable { onReplies(comment) }.padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.clip(CircleShape).padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StyledIcon(
                        Icons.Rounded.ThumbUp,
                        "点赞",
                        Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f),
                    )
                    if (comment.likes > 0) {
                        Spacer(Modifier.width(3.dp))
                        Text(
                            playCountLabel(comment.likes.toLong()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
