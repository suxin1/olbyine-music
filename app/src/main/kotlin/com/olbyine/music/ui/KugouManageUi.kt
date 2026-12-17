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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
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
import com.olbyine.music.KugouPlaylistPickerState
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

/**
 * 播放页「加入歌单」的酷狗版选择器：交互对齐网易云 [NeteasePlaylistPicker]——
 * 顶部可切换「酷狗歌单 / 音乐库歌单」；酷狗歌单走酷狗服务（`/playlist/tracks/add`，支持新建自建歌单），
 * 音乐库歌单走本地曲目入本地歌单，两条路径互不影响。
 */
@Composable
internal fun KugouPlaylistPicker(
    picker: KugouPlaylistPickerState,
    playlists: List<KugouPlaylistBrief>,
    loading: Boolean,
    libraryPlaylists: List<com.olbyine.music.data.Playlist> = emptyList(),
    libraryTracks: List<com.olbyine.music.data.Track> = emptyList(),
    onPick: (KugouPlaylistBrief) -> Unit,
    onCreate: (String) -> Unit,
    onPickLibrary: (String) -> Unit,
    onCreateLibrary: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    var namingLibrary by remember { mutableStateOf(false) }
    var libraryMode by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val libraryTrackById = remember(libraryTracks) {
        libraryTracks.associateBy(com.olbyine.music.data.Track::id)
    }
    val pickState = rememberLazyListState()
    val pickAtTop by remember(pickState) {
        androidx.compose.runtime.derivedStateOf {
            pickState.firstVisibleItemIndex == 0 && pickState.firstVisibleItemScrollOffset <= 2
        }
    }
    GlassBottomSheet(
        onDismissRequest = onDismiss,
        dismissBlocked = !pickAtTop && !picker.adding,
        protectContentScroll = true,
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
            Text(
                "收藏到歌单",
                Modifier.padding(horizontal = 22.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.size(6.dp))
            Text(
                "${picker.track.title} · ${picker.track.artist}",
                Modifier.padding(horizontal = 22.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(10.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PickerChip("酷狗歌单", !libraryMode) {
                    if (!picker.adding) libraryMode = false
                }
                PickerChip("音乐库歌单", libraryMode) {
                    if (!picker.adding) libraryMode = true
                }
            }
            Spacer(Modifier.size(8.dp))
            if (libraryMode) {
                LazyColumn(Modifier.fillMaxWidth(), state = pickState) {
                    item(key = "library-new") {
                        PickerRow(
                            leading = {
                                Box(
                                    Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)),
                                    contentAlignment = Alignment.Center,
                                ) { StyledIcon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.onSurface) }
                            },
                            title = "新建歌单",
                            subtitle = "在音乐库里新建，并把这首歌放进去",
                            onClick = { if (!picker.adding) namingLibrary = true },
                        )
                    }
                    if (libraryPlaylists.isEmpty()) {
                        item(key = "library-empty") {
                            Text(
                                "还没有音乐库歌单，点上方「新建歌单」创建一个吧。",
                                Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(libraryPlaylists, key = { it.id }) { playlist ->
                        PickerRow(
                            leading = {
                                CoverMosaic(
                                    remember(playlist.trackIds, libraryTrackById) {
                                        playlist.trackIds.asSequence().mapNotNull(libraryTrackById::get).take(4).toList()
                                    },
                                    Modifier.size(48.dp),
                                    12.dp,
                                    playlist.id,
                                )
                            },
                            title = playlist.name,
                            subtitle = "${playlist.trackIds.size} 首",
                            onClick = {
                                if (!picker.adding) {
                                    haptics.click(HapticArea.MENUS)
                                    onPickLibrary(playlist.id)
                                }
                            },
                        )
                    }
                }
            } else {
                if (picker.adding) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OlbyineSpinner(Modifier.size(18.dp))
                        Text(
                            "正在添加到酷狗歌单…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                picker.message?.takeIf { !picker.adding }?.let { notice ->
                    Text(
                        notice,
                        Modifier.padding(horizontal = 22.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (loading) {
                    Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() }
                } else {
                    LazyColumn(Modifier.fillMaxWidth(), state = pickState) {
                        item(key = "new") {
                            PickerRow(
                                leading = {
                                    Box(
                                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)),
                                        contentAlignment = Alignment.Center,
                                    ) { StyledIcon(Icons.Rounded.Add, null, tint = MaterialTheme.colorScheme.onSurface) }
                                },
                                title = "新建歌单",
                                subtitle = "在酷狗新建自建歌单，并把这首歌放进去",
                                onClick = { if (!picker.adding) naming = true },
                            )
                        }
                        if (playlists.isEmpty()) {
                            item(key = "empty") {
                                Text(
                                    "还没有自建歌单，点上方「新建歌单」创建一个吧。",
                                    Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(playlists, key = { it.listId.ifBlank { it.id } }) { playlist ->
                            PickerRow(
                                leading = {
                                    UrlImage(
                                        playlist.coverUrl,
                                        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
                                    ) {
                                        Box(
                                            Modifier.size(48.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            StyledIcon(
                                                Icons.AutoMirrored.Rounded.QueueMusic,
                                                null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                },
                                title = playlist.name,
                                subtitle = "${playlist.songCount} 首",
                                onClick = {
                                    if (!picker.adding) {
                                        haptics.click(HapticArea.MENUS)
                                        onPick(playlist)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.size(12.dp))
        }
    }
    if (naming) {
        NameInputDialog(
            title = "新建酷狗歌单",
            label = "歌单名称",
            initial = "",
            confirmText = "创建",
            onDismiss = { naming = false },
        ) { name ->
            naming = false
            onCreate(name)
        }
    }
    if (namingLibrary) {
        PlaylistNameDialog("新建音乐库歌单", "", { namingLibrary = false }) { name ->
            namingLibrary = false
            onCreateLibrary(name)
        }
    }
}
