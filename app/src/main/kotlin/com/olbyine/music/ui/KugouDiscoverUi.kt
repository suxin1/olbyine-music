@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.olbyine.music.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.olbyine.music.KugouSimilarState
import com.olbyine.music.KugouUiState
import com.olbyine.music.data.KugouCollectedPlaylistStore
import com.olbyine.music.data.KugouPlaylistBrief
import com.olbyine.music.data.KugouSong

/**
 * 歌单封面连贯过渡（对齐本地曲库专辑的 [SharedAlbumScope] / [sharedAlbumCover] 做法）：
 * 列表卡片封面与歌单详情 hero 大封面在同一 [SharedTransitionLayout] 里共享 key，
 * 切换页面时封面从卡片位置/尺寸连贯放大到 hero，返回时反向收回。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
internal class SharedKugouScope(val transition: SharedTransitionScope, val visibility: AnimatedVisibilityScope)

internal val LocalSharedKugou = compositionLocalOf<SharedKugouScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.sharedKugouCover(
    key: String?,
    shape: Shape = RoundedCornerShape(14.dp),
): Modifier {
    val scope = LocalSharedKugou.current ?: return this
    if (key.isNullOrBlank()) return this
    return with(scope.transition) {
        this@sharedKugouCover.sharedElement(
            rememberSharedContentState("kugou-playlist-cover:$key"),
            scope.visibility,
            boundsTransform = { _, _ -> spring(dampingRatio = 1f, stiffness = 380f) },
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}

/**
 * 酷狗「推荐」tab：顶部每日推荐（登录后）+ 歌单广场（匿名可用）。
 * 布局对齐本项目网易云 [NeteaseDiscover]：分类 pill + 全部分类弹层 + 自适应网格封面卡 + 触底分页。
 */
@Composable
internal fun KugouDiscoverContent(
    state: KugouUiState,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    onLoadDaily: (Boolean) -> Unit,
    onLoadCategories: (Boolean) -> Unit,
    onSelectCategory: (String) -> Unit,
    onLoadMore: () -> Unit,
    onOpenPlaylist: (KugouPlaylistBrief) -> Unit,
    onStartLogin: () -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: ((KugouSong) -> Unit)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
) {
    val loggedIn = state.loggedIn && !state.loginExpired
    val categories = remember(state.categories) {
        listOf("全部") + state.categories.map { it.name }.filter { it != "全部" }.take(14)
    }
    var showAllCategories by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onLoadCategories(false)
        if (state.discoverPlaylists.isEmpty()) onLoadMore()
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(140.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = LocalKugouHomeTop.current + 4.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // 每日推荐：整行卡片（登录后可展开歌曲横滑）
        item(span = { GridItemSpan(maxLineSpan) }, key = "daily") {
            KugouDailyCard(
                loggedIn = loggedIn,
                songs = state.daily,
                loading = state.dailyLoading,
                onPlay = onPlay,
                onRefresh = { onLoadDaily(true) },
                onStartLogin = onStartLogin,
                currentTrackId = currentTrackId,
                isPlaying = isPlaying,
                onToggleFavorite = onToggleFavorite,
                onDownload = onDownload,
                onComment = onComment,
            )
        }

        // 歌单广场标题 + 全部分类
        item(span = { GridItemSpan(maxLineSpan) }, key = "square-title") {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, top = 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "歌单广场",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (state.categories.isNotEmpty()) {
                    Text(
                        "全部分类",
                        Modifier.clip(CircleShape).clickable { showAllCategories = true }.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // 分类 pill（占位也有「全部」可选）
        item(span = { GridItemSpan(maxLineSpan) }, key = "square-tabs") {
            PillTabs(
                categories.map { it to it },
                if (state.discoverCategory in categories) state.discoverCategory else "全部",
                onSelectCategory,
                contentPadding = PaddingValues(horizontal = 4.dp),
            )
        }

        // 歌单网格
        itemsIndexed(state.discoverPlaylists, key = { index, p -> "sq:$index:${com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(p)}" }) { index, playlist ->
            if (index >= state.discoverPlaylists.size - 6 && !state.discoverEnd) LaunchedEffect(state.discoverPlaylists.size) { onLoadMore() }
            KugouPlaylistCard(
                playlist = playlist,
                onClick = { onOpenPlaylist(playlist) },
                modifier = itemMotion(),
                sharedCoverKey = KugouCollectedPlaylistStore.keyOf(playlist),
            )
        }

        if (state.discoverPlaylists.isEmpty() && state.discoverLoading) {
            skeletonCards(6)
        } else if (state.discoverLoading || state.discoverEnd && state.discoverPlaylists.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "square-state") {
                if (state.message != null) {
                    Text(
                        state.message.orEmpty(),
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
                }
            }
        }
    }

    if (showAllCategories) {
        GlassBottomSheet(onDismissRequest = { showAllCategories = false }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(horizontal = 20.dp)) {
                Text("歌单分类", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { name ->
                        val selected = name == state.discoverCategory || (name == "全部" && state.discoverCategory.isBlank())
                        Text(
                            name,
                            Modifier.clip(CircleShape)
                                .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = .07f))
                                .clickable {
                                    onSelectCategory(if (name == "全部") "" else name)
                                    showAllCategories = false
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

/** 每日推荐整行卡片：未登录显示登录引导，登录后横滑展示推荐歌曲。 */
@Composable
private fun KugouDailyCard(
    loggedIn: Boolean,
    songs: List<KugouSong>,
    loading: Boolean,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onStartLogin: () -> Unit,
    currentTrackId: String?,
    isPlaying: Boolean,
    onToggleFavorite: ((KugouSong) -> Unit)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .5f))
            .padding(vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("每日推荐", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (loggedIn) "根据你的口味每天更新" else "登录后查看每日推荐",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loggedIn && songs.isNotEmpty()) {
                IconButton(onClick = { onPlay(songs, 0, false) }) { Icon(Icons.Rounded.PlayArrow, "播放全部") }
                IconButton(onClick = { onPlay(songs, 0, true) }) { Icon(Icons.Rounded.Shuffle, "随机播放") }
                IconButton(onClick = onRefresh, enabled = !loading) { Icon(Icons.Rounded.Refresh, "刷新") }
            }
        }
        when {
            !loggedIn -> {
                Text(
                    "登录酷狗音乐后可查看每日推荐与更高的音质。登录凭据只保存在本机。",
                    Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.material3.TextButton(onClick = onStartLogin, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("登录")
                }
            }
            loading && songs.isEmpty() -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
            songs.isEmpty() -> Text(
                "暂时没有每日推荐歌曲，稍后再试。",
                Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyRow(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                lazyItems(songs, key = { it.hash }) { song ->
                    Column(
                        Modifier.width(116.dp).clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = .5f))
                            .clickable { onPlay(songs, songs.indexOf(song).coerceAtLeast(0), false) }
                            .padding(6.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                            UrlImage(
                                song.coverUrl,
                                Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(song.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** 歌单封面卡：对齐网易云 NeteaseCoverCard（方形封面 + 播放量角标 + 标题 + 创建者）。 */
@Composable
internal fun KugouPlaylistCard(
    playlist: KugouPlaylistBrief,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sharedCoverKey: String? = null,
) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            UrlImage(
                playlist.coverUrl,
                Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .sharedKugouCover(sharedCoverKey, RoundedCornerShape(14.dp)),
            )
            if (playlist.playCount > 0) {
                Text(
                    "▶ " + playCountLabel(playlist.playCount),
                    Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = .38f)).padding(horizontal = 7.dp, vertical = 2.dp),
                    fontSize = 10.sp,
                    color = Color.White,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(playlist.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val sub = playlist.creator?.takeIf { it.isNotBlank() }
            ?: playlist.songCount.takeIf { it > 0 }?.let { "$it 首" }
        if (sub != null) {
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 歌单详情「相似歌单」弹层（`/playlist/similar`）：底部 [GlassBottomSheet] + 自适应网格卡片，
 * 与酷狗发现页 [KugouPlaylistCard] 同构；点卡片直接进入对应歌单详情。
 */
@Composable
internal fun KugouSimilarPlaylistsSheet(
    state: KugouSimilarState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onOpenPlaylist: (KugouPlaylistBrief) -> Unit,
) {
    GlassBottomSheet(onDismissRequest = onDismiss, protectContentScroll = true) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Text("相似歌单", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            val subtitle = state.sourceTitle?.takeIf { it.isNotBlank() }
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    "和「$subtitle」听感相近的歌单",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        when {
            state.loading && state.items.isEmpty() -> Box(
                Modifier.fillMaxWidth().height(200.dp),
                contentAlignment = Alignment.Center,
            ) { OlbyineSpinner() }
            state.error != null && state.items.isEmpty() -> Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    state.error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                PillButton("重试", onRetry, style = PillStyle.TONAL, height = 36.dp)
            }
            state.items.isEmpty() && !state.loading -> Text(
                "暂时没有找到相似歌单。",
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(140.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(state.items, key = { index, playlist -> "similar:$index:${KugouCollectedPlaylistStore.keyOf(playlist)}" }) { _, playlist ->
                    KugouPlaylistCard(playlist, { onOpenPlaylist(playlist) })
                }
            }
        }
    }
}
