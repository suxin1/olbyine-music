@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.olbyine.music.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.olbyine.music.KugouArtistUiState
import com.olbyine.music.data.HapticArea
import com.olbyine.music.data.KugouSong

/**
 * 酷狗歌手详情页：与 md3Music 歌手页同源（`/artist/detail` + `/artist/audios`），
 * 从播放页歌手名进入酷狗曲目时打开，避免落到网易云歌手页出现「不可播放」的歌曲。
 */
@Composable
internal fun KugouArtistPage(
    page: KugouArtistUiState,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    favoriteHashes: Set<String>,
    onBack: () -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: (KugouSong) -> Unit,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
    onLoadMore: () -> Unit,
) {
    BackHandler { onBack() }
    val listState = rememberLazyListState()
    val haptics = rememberHaptics()
    var descExpanded by remember(page.artistId) { mutableStateOf(false) }
    val avatar = page.detail?.avatarUrl
    val title = page.detail?.name?.takeIf(String::isNotBlank) ?: page.name
    val description = page.detail?.description
    LaunchedEffect(page.artistId) {
        listState.scrollToItem(0)
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = bottomPadding + 24.dp),
        ) {
            item(key = "head") {
                Box(Modifier.fillMaxWidth().clipToBounds()) {
                    Box(Modifier.fillMaxWidth().height(300.dp)) {
                        UrlImage(
                            avatar,
                            Modifier.fillMaxWidth().height(300.dp).blur(36.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        )
                        Box(
                            Modifier.fillMaxWidth().height(300.dp).background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = .28f),
                                        MaterialTheme.colorScheme.background.copy(alpha = .62f),
                                        MaterialTheme.colorScheme.background,
                                    ),
                                ),
                            ),
                        )
                    }
                    Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OlbyineIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, size = 40.dp, iconSize = 20.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(104.dp).clip(RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                UrlImage(avatar, Modifier.fillMaxSize())
                                if (avatar == null) {
                                    Text(title.take(1), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Badge("酷狗歌手", color = Color(0xFF2CA2F9), filled = true)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOfNotNull(
                                        (page.total.takeIf { it > 0 } ?: page.detail?.songCount?.takeIf { it > 0 })?.let { "$it 首" },
                                        page.detail?.albumCount?.takeIf { it > 0 }?.let { "$it 张专辑" },
                                    ).joinToString(" · ").ifBlank { "歌手" },
                                    Modifier.padding(top = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (!description.isNullOrBlank()) {
                            Text(
                                description,
                                Modifier.padding(top = 12.dp).expandable().clickable { descExpanded = !descExpanded },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (descExpanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillButton(
                                "播放全部",
                                {
                                    haptics.click(HapticArea.PLAYBACK)
                                    if (page.songs.isNotEmpty()) onPlay(page.songs, 0, false)
                                },
                                icon = Icons.Rounded.PlayArrow,
                                enabled = page.songs.isNotEmpty(),
                            )
                            PillButton(
                                "随机播放",
                                {
                                    haptics.click(HapticArea.PLAYBACK)
                                    if (page.songs.isNotEmpty()) onPlay(page.songs, 0, true)
                                },
                                icon = Icons.Rounded.Shuffle,
                                style = PillStyle.TONAL,
                                enabled = page.songs.isNotEmpty(),
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
            if (page.loading && page.songs.isEmpty()) skeletonRows(8)
            else if (page.error != null && page.songs.isEmpty()) {
                item(key = "error") { LoadingOrError(false, page.error, {}) }
            } else {
                itemsIndexed(page.songs, key = { index, song -> "$index:${song.hash}" }) { _, song ->
                    MotionItem {
                        KugouSongRow(
                            song = song,
                            playing = currentTrackId == com.olbyine.music.data.KugouSong.trackId(song.hash),
                            favorite = song.hash.lowercase() in favoriteHashes,
                            onToggleFavorite = { onToggleFavorite(song) },
                            onDownload = onDownload,
                            onComment = onComment,
                            onClick = {
                                val index = page.songs.indexOfFirst { it.hash.equals(song.hash, ignoreCase = true) }
                                if (index >= 0) onPlay(page.songs, index, false)
                            },
                        )
                    }
                }
                if (page.moreLoading) {
                    item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
                    }
                } else if (!page.end && page.songs.isNotEmpty()) {
                    item(key = "load-more") {
                        LaunchedEffect(page.songs.size) { onLoadMore() }
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
        }
    }
}
