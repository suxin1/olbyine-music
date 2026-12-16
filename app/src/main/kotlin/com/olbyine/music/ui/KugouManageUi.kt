@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.olbyine.music.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.olbyine.music.KugouSongPickerState
import com.olbyine.music.KugouUiState
import com.olbyine.music.data.HapticArea
import com.olbyine.music.data.KugouPlaylistBrief
import com.olbyine.music.data.KugouSong

/**
 * 酷狗「歌单管理」页：布局对齐本项目网易云 [NeteasePlaylistManager] 的 ManagedRow 范式。
 * - 创建的歌单：上移 / 下移（本地调整后点「保存顺序」走 `/playlist/sort`）、编辑名称简介、删除；
 * - 收藏的歌单：取消收藏（走既有 `toggleKugouCollect`）。
 */
@Composable
internal fun KugouPlaylistManagerPage(
    state: KugouUiState,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onUpdateInfo: (String, String, String) -> Unit,
    onDelete: (String) -> Unit,
    onUncollect: (KugouPlaylistBrief) -> Unit,
    onSaveOrder: (List<KugouPlaylistBrief>) -> Unit,
    onRefresh: () -> Unit,
) {
    val syncedOwn = remember(state.myPlaylists) { state.myPlaylists.filter { it.canEdit } }
    val saved = remember(state.myPlaylists) { state.myPlaylists.filter { it.isCollected } }
    var own by remember { mutableStateOf(syncedOwn) }
    LaunchedEffect(syncedOwn) { own = syncedOwn }
    var dirty by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<KugouPlaylistBrief?>(null) }
    var deleting by remember { mutableStateOf<KugouPlaylistBrief?>(null) }
    var uncollecting by remember { mutableStateOf<KugouPlaylistBrief?>(null) }
    val haptics = rememberHaptics()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OlbyineIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, size = 38.dp, iconSize = 19.dp)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("歌单管理", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "调整顺序、编辑名称简介、删除或取消收藏",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GhostIconButton(Icons.Rounded.Refresh, "刷新", onRefresh, enabled = !state.mineLoading)
            PopIn(dirty) {
                PillButton("保存顺序", {
                    dirty = false
                    haptics.click(HapticArea.MENUS)
                    onSaveOrder(own)
                }, height = 34.dp, horizontalPadding = 14.dp)
            }
        }
        if (state.message != null) {
            Text(
                state.message,
                Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        LazyColumn(
            Modifier.fillMaxSize().weight(1f),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = bottomPadding + 16.dp),
        ) {
            item(key = "create") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton("新建歌单", onCreate, icon = Icons.Rounded.Add, style = PillStyle.TONAL, height = 36.dp, horizontalPadding = 14.dp)
                }
            }
            if (state.mineLoading && state.myPlaylists.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
                }
            }
            if (own.isNotEmpty()) {
                item(key = "own-title") {
                    Overline("创建的歌单", Modifier.padding(start = 8.dp, top = 10.dp, bottom = 4.dp))
                }
            }
            itemsIndexed(own, key = { _, it -> "own:${it.listId}" }) { index, playlist ->
                KugouManagedRow(playlist) {
                    GhostIconButton(Icons.Rounded.KeyboardArrowUp, "上移", {
                        if (index > 0) {
                            haptics.tick(HapticArea.MENUS)
                            own = own.toMutableList().apply { add(index - 1, removeAt(index)) }
                            dirty = true
                        }
                    }, size = 36.dp, iconSize = 20.dp, enabled = index > 0)
                    GhostIconButton(Icons.Rounded.KeyboardArrowDown, "下移", {
                        if (index < own.lastIndex) {
                            haptics.tick(HapticArea.MENUS)
                            own = own.toMutableList().apply { add(index + 1, removeAt(index)) }
                            dirty = true
                        }
                    }, size = 36.dp, iconSize = 20.dp, enabled = index < own.lastIndex)
                    GhostIconButton(Icons.Rounded.Edit, "编辑", { editing = playlist }, size = 36.dp, iconSize = 19.dp)
                    GhostIconButton(Icons.Rounded.DeleteOutline, "删除", { deleting = playlist }, size = 36.dp, iconSize = 19.dp)
                }
            }
            if (saved.isNotEmpty()) {
                item(key = "saved-title") {
                    Overline("收藏的歌单", Modifier.padding(start = 8.dp, top = 14.dp, bottom = 4.dp))
                }
            }
            itemsIndexed(saved, key = { _, it -> "saved:${it.listId.ifBlank { it.id }}" }) { _, playlist ->
                KugouManagedRow(playlist) {
                    GhostIconButton(Icons.Rounded.BookmarkRemove, "取消收藏", { uncollecting = playlist }, size = 36.dp, iconSize = 19.dp)
                }
            }
            if (!state.mineLoading && state.mineLoaded && own.isEmpty() && saved.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "这个账号还没有歌单。",
                        Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    editing?.let { playlist ->
        KugouPlaylistEditDialog(playlist, onDismiss = { editing = null }) { name, intro ->
            editing = null
            onUpdateInfo(playlist.listId, name, intro)
        }
    }
    deleting?.let { playlist ->
        ConfirmDialog(
            title = "删除歌单？",
            message = "「${playlist.name}」会从你的酷狗账号里删除，无法恢复。",
            confirmLabel = "删除",
            onConfirm = {
                own = own.filterNot { it.listId == playlist.listId }
                onDelete(playlist.listId)
            },
            onDismiss = { deleting = null },
        )
    }
    uncollecting?.let { playlist ->
        ConfirmDialog(
            title = "取消收藏？",
            message = "「${playlist.name}」会从收藏的歌单里移除，歌单本身仍然保留。",
            confirmLabel = "取消收藏",
            onConfirm = { onUncollect(playlist) },
            onDismiss = { uncollecting = null },
        )
    }
}

@Composable
private fun KugouManagedRow(playlist: KugouPlaylistBrief, actions: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UrlImage(
            playlist.coverUrl,
            Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    playlist.songCount.takeIf { it > 0 }?.let { "$it 首" },
                    playlist.creator?.takeIf { playlist.isCollected && it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "歌单" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        actions()
    }
}

/** 新建歌单对话框（仅名称，调用方负责关闭与请求）。 */
@Composable
internal fun KugouCreatePlaylistDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    NameInputDialog(
        title = "新建歌单",
        label = "歌单名称",
        initial = "",
        confirmText = "创建",
        onDismiss = onDismiss,
    ) { name ->
        onDismiss()
        onCreate(name)
    }
}

/** 编辑歌单名称 / 简介（`/playlist/update` 保存时原样回传 sort / is_pri，避免误改隐私与置顶位）。 */
@Composable
internal fun KugouPlaylistEditDialog(
    playlist: KugouPlaylistBrief,
    onDismiss: () -> Unit,
    onSave: (name: String, intro: String) -> Unit,
) {
    var name by remember(playlist.listId) { mutableStateOf(playlist.name) }
    var intro by remember(playlist.listId) { mutableStateOf(playlist.description.orEmpty()) }
    OlbyineDialog(
        onDismissRequest = onDismiss,
        title = "编辑歌单",
        confirmButton = {
            GlassTextButton(onClick = { if (name.isNotBlank()) onSave(name.trim(), intro.trim()) }) { Text("保存") }
        },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        Column(Modifier.fillMaxWidth()) {
            OlbyineTextField(name, { name = it }, "歌单名称", Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            OlbyineTextField(intro, { intro = it }, "歌单简介（选填）", Modifier.fillMaxWidth(), minLines = 2)
        }
    }
}

/** 自建歌单详情页「添加歌曲」选择器：搜索歌曲并逐首加入当前歌单。 */
@Composable
internal fun KugouSongPickerDialog(
    picker: KugouSongPickerState,
    onClose: () -> Unit,
    onQuery: (String) -> Unit,
    onAdd: (KugouSong) -> Unit,
) {
    OlbyineDialog(
        onDismissRequest = onClose,
        title = "添加到「${picker.playlistName}」",
        confirmButton = { GlassTextButton(onClick = onClose) { Text("完成") } },
    ) {
        Column(Modifier.fillMaxWidth()) {
            OlbyineSearchField(picker.query, onQuery, "搜索歌名 / 歌手", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (picker.message != null) {
                Text(
                    picker.message,
                    Modifier.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            when {
                picker.searching && picker.results.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
                }
                picker.query.isBlank() -> {
                    Text(
                        "输入歌名或歌手，点击结果加入歌单。",
                        Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                picker.results.isEmpty() && picker.message == null -> {
                    Text(
                        "没有找到相关歌曲。",
                        Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(picker.results, key = { it.hash }) { song ->
                        val added = song.hash.lowercase() in picker.addedHashes
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !added && !picker.adding) { onAdd(song) }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            UrlImage(
                                song.coverUrl,
                                Modifier.size(42.dp).clip(RoundedCornerShape(9.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(song.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                if (added) {
                                    StyledIcon(Icons.Rounded.CheckCircle, "已添加", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                                } else {
                                    StyledIcon(Icons.Rounded.Add, "添加", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
