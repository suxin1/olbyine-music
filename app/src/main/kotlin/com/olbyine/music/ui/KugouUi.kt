package com.olbyine.music.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Comment
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.olbyine.music.KugouCollection
import com.olbyine.music.SortKeys
import com.olbyine.music.data.HapticArea
import com.olbyine.music.KugouLoginMode
import com.olbyine.music.KugouTab
import com.olbyine.music.KugouUiState
import com.olbyine.music.data.KugouLoginAccount
import com.olbyine.music.data.KugouPlaylistBrief
import com.olbyine.music.data.KugouQuality
import com.olbyine.music.data.KugouRank
import com.olbyine.music.data.KugouSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 酷狗在线音源（搜索 / 推荐 / 排行 / 我的 + 扫码登录 + 歌单榜单详情）。
 *
 * 播放地址由本地 API 服务解析：点击歌曲后进入播放队列，`PlaybackService` 的
 * `ResolvingDataSource` 会把 `kg://song/<hash>` 换成真实地址。
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
internal fun KugouScreen(
    state: KugouUiState,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    onSearch: (String) -> Unit,
    onSelectTab: (KugouTab) -> Unit,
    onLoadDaily: (Boolean) -> Unit,
    onLoadCategories: (Boolean) -> Unit,
    onSelectCategory: (String) -> Unit,
    onLoadDiscoverMore: () -> Unit,
    onLoadRanks: () -> Unit,
    onLoadMine: (Boolean) -> Unit,
    onOpenPlaylist: (KugouPlaylistBrief) -> Unit,
    onOpenRank: (KugouRank) -> Unit,
    onCloseCollection: () -> Unit,
    onStartLogin: () -> Unit,
    onSelectLoginMode: (KugouLoginMode) -> Unit,
    onRefreshQr: () -> Unit,
    onSendCode: (String) -> Unit,
    onPhoneLogin: (String, String) -> Unit,
    onChooseAccount: (KugouLoginAccount) -> Unit,
    onCancelLogin: () -> Unit,
    onLogout: () -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: (KugouSong) -> Unit,
    onAddToPlaylist: (List<KugouSong>) -> Boolean,
    onDownload: (KugouSong, String) -> Unit,
    onOpenComments: (KugouSong) -> Unit,
    onToggleCollectCurrent: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onUpdatePlaylistInfo: (String, String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onUncollectPlaylist: (KugouPlaylistBrief) -> Unit,
    onReorderPlaylists: (List<KugouPlaylistBrief>) -> Unit,
    onOpenSongPicker: () -> Unit,
    onCloseSongPicker: () -> Unit,
    onSongPickerQuery: (String) -> Unit,
    onAddSongFromPicker: (KugouSong) -> Unit,
    onRemoveSongs: (List<String>) -> Unit,
    onSaveTrackOrder: (List<KugouSong>) -> Unit,
    onOpenPlaylistComments: () -> Unit,
    onOpenSimilar: () -> Unit,
    onCloseSimilar: () -> Unit,
    onRetrySimilar: () -> Unit,
    onLoadSignIn: () -> Unit,
    onKugouSignIn: () -> Unit,
    onKugouListenClaim: () -> Unit,
    onKugouAdClaim: () -> Unit,
    onSetKugouAutoSignIn: (Boolean) -> Unit,
    backGestureEnabled: Boolean = true,
) {
    val collection = state.collection
    var managingPlaylists by rememberSaveable { mutableStateOf(false) }
    var signInCalendarOpen by rememberSaveable { mutableStateOf(false) }
    var createPlaylistDialog by remember { mutableStateOf(false) }
    if (collection != null) {
        BackHandler(enabled = backGestureEnabled) { onCloseCollection() }
    }
    if (managingPlaylists && collection == null) {
        BackHandler(enabled = backGestureEnabled) { managingPlaylists = false }
        KugouPlaylistManagerPage(
            state = state,
            bottomPadding = bottomPadding,
            onBack = { managingPlaylists = false },
            onCreate = { createPlaylistDialog = true },
            onUpdateInfo = onUpdatePlaylistInfo,
            onDelete = onDeletePlaylist,
            onUncollect = onUncollectPlaylist,
            onSaveOrder = onReorderPlaylists,
            onRefresh = { onLoadMine(true) },
        )
        if (createPlaylistDialog) {
            KugouCreatePlaylistDialog(onDismiss = { createPlaylistDialog = false }) { name ->
                createPlaylistDialog = false
                onCreatePlaylist(name)
            }
        }
        return
    }

    if (signInCalendarOpen && collection == null) {
        BackHandler(enabled = backGestureEnabled) { signInCalendarOpen = false }
        LaunchedEffect(Unit) { onLoadSignIn() }
        KugouSignInCalendarPage(
            state = state,
            bottomPadding = bottomPadding,
            onBack = { signInCalendarOpen = false },
            onRefresh = onLoadSignIn,
            onManualSignIn = onKugouSignIn,
            onListenClaim = onKugouListenClaim,
            onAdClaim = onKugouAdClaim,
            onToggleAutoSignIn = onSetKugouAutoSignIn,
        )
        return
    }

    // 歌单详情与列表页共用同一 SharedTransitionLayout：封面在卡片与 hero 间连贯过渡
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = collection,
            modifier = Modifier.fillMaxSize(),
            contentKey = { page -> page?.let { c -> "collection:${c.listId ?: c.collectKey ?: c.title}" } ?: "tabs" },
            transitionSpec = {
                when {
                    initialState == null && targetState != null -> (
                        fadeIn(tween(240, delayMillis = 30, easing = OlbyineTokens.Motion.easeOut)) +
                            slideInVertically(tween(320, easing = OlbyineTokens.Motion.easeOut)) { it / 12 }
                        ).togetherWith(fadeOut(tween(160)))
                    initialState != null && targetState == null ->
                        fadeIn(tween(220, delayMillis = 30, easing = OlbyineTokens.Motion.easeOut)).togetherWith(
                            fadeOut(tween(160)) + slideOutVertically(tween(240, easing = OlbyineTokens.Motion.easeOut)) { it / 12 },
                        )
                    else -> fadeIn(tween(200, easing = OlbyineTokens.Motion.easeOut)).togetherWith(
                        fadeOut(tween(140, easing = OlbyineTokens.Motion.easeOut)),
                    )
                }
            },
            label = "kugou-page",
        ) { page ->
            CompositionLocalProvider(
                LocalSharedKugou provides SharedKugouScope(this@SharedTransitionLayout, this@AnimatedContent),
            ) {
                if (page != null) {
                    KugouCollectionPage(
                        collection = page,
                        message = state.message,
                        bottomPadding = bottomPadding,
                        currentTrackId = currentTrackId,
                        isPlaying = isPlaying,
                        favoriteHashes = state.favoriteHashes,
                        onClose = onCloseCollection,
                        onPlay = onPlay,
                        onToggleFavorite = onToggleFavorite.takeIf { state.loggedIn && !state.loginExpired },
                        onAddToPlaylist = onAddToPlaylist,
                        onDownload = onDownload,
                        onComment = onOpenComments,
                        onToggleCollect = onToggleCollectCurrent.takeIf {
                            state.loggedIn && !state.loginExpired && page.collectKey != null &&
                                !page.isFavorites && !page.isOwn
                        },
                        onCommentPlaylist = onOpenPlaylistComments.takeIf {
                            state.loggedIn && !state.loginExpired && page.commentId != null
                        },
                        onOpenSongPicker = onOpenSongPicker.takeIf {
                            state.loggedIn && !state.loginExpired && page.isOwn
                        },
                        onUpdateInfo = onUpdatePlaylistInfo,
                        onDelete = onDeletePlaylist,
                        onRemoveSongs = onRemoveSongs.takeIf {
                            state.loggedIn && !state.loginExpired && page.isOwn
                        },
                        onSaveOrder = onSaveTrackOrder.takeIf {
                            state.loggedIn && !state.loginExpired && page.isOwn
                        },
                        onOpenSimilar = onOpenSimilar.takeIf { page.commentId != null && !page.isFavorites },
                    )
                } else {
                    LaunchedEffect(state.tab, state.loggedIn, state.loginExpired) {
                        when (state.tab) {
                            KugouTab.RECOMMEND -> onLoadDaily(false)
                            KugouTab.RANK -> onLoadRanks()
                            KugouTab.MINE -> if (state.loggedIn && !state.loginExpired) {
                                onLoadMine(false)
                                onLoadSignIn()
                            }
                            KugouTab.SEARCH -> Unit
                        }
                    }

                    // 顶栏浮在内容上：内容滚到顶栏下面时逐级变模糊，并跟网易云首页一样随滑动收起 / 弹出
                    val contentSource = rememberBackdropSource()
                    val density = LocalDensity.current
                    var headerPx by remember { mutableStateOf(0) }
                    val headerHeight = with(density) { headerPx.toDp() }
                    val colors = MaterialTheme.colorScheme
                    val dark = colors.background.luminance() < .5f
                    val headerTint = colors.background.copy(alpha = if (LocalPageBackdrop.current) (if (dark) .52f else .58f) else (if (dark) .80f else .84f))
                    val headerPrefsContext = LocalContext.current.applicationContext
                    remember(headerPrefsContext) { NeteaseTabPrefs.load(headerPrefsContext) }
                    val headerMode = NeteaseTabPrefs.headerMode
                    var headerWanted by remember { mutableStateOf(true) }
                    var lastScrollAt by remember { mutableStateOf(0L) }
                    val scrolledFromTop = remember { floatArrayOf(0f) }
                    LaunchedEffect(state.tab) {
                        scrolledFromTop[0] = 0f
                        headerWanted = true
                    }
                    LaunchedEffect(headerMode, lastScrollAt) {
                        if (headerMode != "scroll") {
                            if (headerMode == "always") headerWanted = true
                            return@LaunchedEffect
                        }
                        if (lastScrollAt == 0L) return@LaunchedEffect
                        headerWanted = true
                        kotlinx.coroutines.delay(1_500L)
                        if (scrolledFromTop[0] < -4f) headerWanted = false
                    }
                    val headerScroll = remember(headerMode) {
                        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                            override fun onPostScroll(
                                consumed: androidx.compose.ui.geometry.Offset,
                                available: androidx.compose.ui.geometry.Offset,
                                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
                            ): androidx.compose.ui.geometry.Offset {
                                scrolledFromTop[0] = if (available.y > 0f) 0f else (scrolledFromTop[0] + consumed.y).coerceAtMost(0f)
                                when (headerMode) {
                                    "scroll" -> if (consumed.y != 0f) lastScrollAt = android.os.SystemClock.uptimeMillis()
                                    "direction" -> when {
                                        scrolledFromTop[0] > -4f -> headerWanted = true
                                        consumed.y < -6f -> headerWanted = false
                                        consumed.y > 6f -> headerWanted = true
                                    }
                                }
                                return androidx.compose.ui.geometry.Offset.Zero
                            }
                        }
                    }
                    val headerShown by animateFloatAsState(
                        if (headerMode == "always" || headerWanted) 1f else 0f,
                        tween(280, easing = OlbyineTokens.Motion.easeInOut),
                        label = "kugou-header",
                    )
                    Box(Modifier.fillMaxSize().nestedScroll(headerScroll)) {
                        AnimatedContent(
                            targetState = state.tab,
                            modifier = Modifier.fillMaxSize().backdropSource(contentSource),
                            transitionSpec = {
                                fadeIn(tween(150, easing = OlbyineTokens.Motion.easeOut)) togetherWith
                                    fadeOut(tween(90, easing = OlbyineTokens.Motion.easeOut))
                            },
                            label = "kugou-tab",
                        ) { tab ->
                            CompositionLocalProvider(
                                LocalKugouHomeTop provides headerHeight,
                                LocalKugouHeaderShown provides { headerShown },
                            ) {
                                val canFavorite = state.loggedIn && !state.loginExpired
                                when (tab) {
                                    KugouTab.SEARCH -> KugouSearchTab(
                                        state = state,
                                        bottomPadding = bottomPadding,
                                        currentTrackId = currentTrackId,
                                        isPlaying = isPlaying,
                                        onSearch = onSearch,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onPlay = onPlay,
                                        onToggleFavorite = onToggleFavorite.takeIf { canFavorite },
                                        onDownload = onDownload,
                                        onComment = onOpenComments,
                                    )
                                    KugouTab.RECOMMEND -> KugouDiscoverContent(
                                        state = state,
                                        bottomPadding = bottomPadding,
                                        currentTrackId = currentTrackId,
                                        isPlaying = isPlaying,
                                        onLoadDaily = onLoadDaily,
                                        onLoadCategories = onLoadCategories,
                                        onSelectCategory = onSelectCategory,
                                        onLoadMore = onLoadDiscoverMore,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onStartLogin = onStartLogin,
                                        onPlay = onPlay,
                                        onToggleFavorite = onToggleFavorite.takeIf { canFavorite },
                                        onDownload = onDownload,
                                        onComment = onOpenComments,
                                    )
                                    KugouTab.RANK -> KugouRankTab(
                                        state = state,
                                        bottomPadding = bottomPadding,
                                        onLoadRanks = onLoadRanks,
                                        onOpenRank = onOpenRank,
                                    )
                                    KugouTab.MINE -> KugouMineTab(
                                        state = state,
                                        bottomPadding = bottomPadding,
                                        onLoadMine = onLoadMine,
                                        onOpenPlaylist = onOpenPlaylist,
                                        onStartLogin = onStartLogin,
                                        onLogout = onLogout,
                                        onCreate = { createPlaylistDialog = true },
                                        onOpenManager = { managingPlaylists = true },
                                        onOpenSignInCalendar = { signInCalendarOpen = true },
                                    )
                                }
                            }
                        }
                        // 渐进模糊层：比顶栏多出 28dp 的过渡带，越往上越糊、底色越实
                        if (headerPx > 0) {
                            Box(
                                Modifier.fillMaxWidth().height(headerHeight + 28.dp)
                                    .graphicsLayer { translationY = -size.height * .35f * (1f - headerShown) }
                                    .gradualBlur(contentSource, BlurEdge.TOP, strength = 22.dp, layers = 5, tint = headerTint, solid = headerHeight * .55f, reveal = { headerShown }),
                            )
                        }
                        Column(
                            Modifier.fillMaxWidth().onSizeChanged { headerPx = it.height }
                                .graphicsLayer {
                                    translationY = -size.height * (1f - headerShown)
                                    alpha = headerShown
                                },
                        ) {
                            // 顶栏保留「酷狗音乐」标题与音源切换按钮；按钮旁不再显示账号头像 / 昵称
                            Row(
                                Modifier.statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "酷狗音乐",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.displaySmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                )
                                LocalStreamingSwitch.current?.invoke()
                            }
                            if (state.loginExpired) {
                                Row(
                                    Modifier.fillMaxWidth().clickable(onClick = onStartLogin).padding(horizontal = 20.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "酷狗登录已过期，点此重新登录",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            PillTabs(
                                KugouTab.entries.map { it to it.label },
                                state.tab,
                                onSelectTab,
                                Modifier.padding(bottom = 10.dp),
                            )
                        }
                    }

                    if (state.loginDialog) {
                        KugouLoginDialog(
                            state = state,
                            onSelectMode = onSelectLoginMode,
                            onRefreshQr = onRefreshQr,
                            onSendCode = onSendCode,
                            onPhoneLogin = onPhoneLogin,
                            onChooseAccount = onChooseAccount,
                            onDismiss = onCancelLogin,
                        )
                    }
                }
            }
        }
    }

    state.songPicker?.let { picker ->
        KugouSongPickerDialog(picker, onClose = onCloseSongPicker, onQuery = onSongPickerQuery, onAdd = onAddSongFromPicker)
    }

    state.similar?.let { similar ->
        KugouSimilarPlaylistsSheet(
            state = similar,
            onDismiss = onCloseSimilar,
            onRetry = onRetrySimilar,
            onOpenPlaylist = onOpenPlaylist,
        )
    }

    if (createPlaylistDialog) {
        KugouCreatePlaylistDialog(onDismiss = { createPlaylistDialog = false }) { name ->
            createPlaylistDialog = false
            onCreatePlaylist(name)
        }
    }
}

/** 酷狗首页顶栏的高度：各标签页把它加到列表顶部留白里，内容可以滚到顶栏下面。 */
internal val LocalKugouHomeTop = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** 酷狗首页顶栏当前显示了多少（1 全显示，0 收起）。 */
internal val LocalKugouHeaderShown = androidx.compose.runtime.compositionLocalOf { { 1f } }

@Composable
private fun KugouSearchTab(
    state: KugouUiState,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    onSearch: (String) -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: ((KugouSong) -> Unit)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
    onOpenPlaylist: (KugouPlaylistBrief) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var input by rememberSaveable { mutableStateOf(state.query) }
    // 和网易云搜索页一样：搜索框浮在列表上面，随首页顶栏一起收起 / 弹出，列表滚到下面时逐级变模糊
    val homeTop = LocalKugouHomeTop.current
    val headerShown = LocalKugouHeaderShown.current
    val listSource = rememberBackdropSource()
    var controlsPx by remember { mutableStateOf(0) }
    val controlsHeight = with(LocalDensity.current) { controlsPx.toDp() }
    val listTop = homeTop + controlsHeight
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val blurTint = colors.background.copy(alpha = if (LocalPageBackdrop.current) (if (dark) .52f else .58f) else (if (dark) .80f else .84f))
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().backdropSource(listSource)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = listTop, bottom = bottomPadding + 12.dp),
            ) {
                if (state.playlistResults.isNotEmpty()) {
                    item(key = "playlist-section") {
                        Text(
                            "歌单",
                            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(state.playlistResults, key = { index, p -> "pr:$index:${p.id}" }) { _, playlist ->
                                Box(Modifier.width(132.dp)) {
                                    KugouPlaylistCard(
                                        playlist = playlist,
                                        onClick = { onOpenPlaylist(playlist) },
                                        sharedCoverKey = com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist),
                                    )
                                }
                            }
                        }
                        if (state.results.isNotEmpty()) {
                            Text(
                                "歌曲",
                                Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                itemsIndexed(state.results, key = { index, song -> "$index-${song.hash}" }) { index, song ->
                    KugouSongRow(
                        song = song,
                        playing = isPlaying && currentTrackId == KugouSong.trackId(song.hash),
                        favorite = song.hash.lowercase() in state.favoriteHashes,
                        onToggleFavorite = onToggleFavorite?.let { toggle -> { toggle(song) } },
                        onDownload = onDownload,
                        onComment = onComment,
                        onClick = { onPlay(state.results, index, false) },
                    )
                }
            }
        }
        if (controlsPx > 0) {
            Box(
                Modifier.fillMaxWidth().height(listTop + 28.dp)
                    .graphicsLayer { translationY = -size.height * .35f * (1f - headerShown()) }
                    .gradualBlur(listSource, BlurEdge.TOP, strength = 22.dp, layers = 5, tint = blurTint, solid = listTop * .7f, reveal = headerShown),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(top = homeTop).onSizeChanged { controlsPx = it.height }
                .graphicsLayer {
                    // 和首页顶栏一样随列表滑动收起：整排往上移出屏幕并淡出
                    val hidden = 1f - headerShown()
                    translationY = -(homeTop.toPx() + size.height) * hidden
                    alpha = 1f - hidden
                },
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                placeholder = { Text("搜索歌曲、歌单") },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    onSearch(input.trim())
                }),
                trailingIcon = {
                    IconButton(onClick = {
                        keyboard?.hide()
                        onSearch(input.trim())
                    }) { Icon(Icons.Rounded.Search, contentDescription = "搜索") }
                },
            )
            if (state.results.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${state.results.size} 首",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onPlay(state.results, 0, false) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "播放全部")
                    }
                    IconButton(onClick = { onPlay(state.results, 0, true) }) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = "随机播放")
                    }
                }
            }
            when {
                state.searching || state.playlistSearching -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                    OlbyineSpinner()
                }
                state.message != null && state.results.isEmpty() && state.playlistResults.isEmpty() -> Text(
                    state.message,
                    Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.results.isEmpty() && state.playlistResults.isEmpty() -> Text(
                    "输入歌名、歌手或歌单名搜索。未登录时酷狗可能只给试听片段。",
                    Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun KugouDailyTab(
    state: KugouUiState,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    onLoadDaily: (Boolean) -> Unit,
    onStartLogin: () -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: ((KugouSong) -> Unit)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
) {
    if (!state.loggedIn || state.loginExpired) {
        KugouLoginPrompt(
            title = "登录酷狗音乐",
            description = "登录后可查看每日推荐、我的歌单，并解锁更高音质。登录凭据只保存在本机。",
            expired = state.loginExpired,
            onLogin = onStartLogin,
        )
        return
    }
    if (state.dailyLoading && state.daily.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) { OlbyineSpinner() }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottomPadding + 12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("每日推荐", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "根据你的口味每天更新",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.daily.isNotEmpty()) {
                    IconButton(onClick = { onPlay(state.daily, 0, false) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "播放全部")
                    }
                    IconButton(onClick = { onPlay(state.daily, 0, true) }) {
                        Icon(Icons.Rounded.Shuffle, contentDescription = "随机播放")
                    }
                }
                IconButton(onClick = { onLoadDaily(true) }, enabled = !state.dailyLoading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                }
            }
        }
        if (state.message != null) {
            item {
                Text(
                    state.message,
                    Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.daily.isEmpty() && !state.dailyLoading) {
            item {
                Text(
                    "暂时没有每日推荐歌曲，稍后再试。",
                    Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(state.daily, key = { index, song -> "$index-${song.hash}" }) { index, song ->
            KugouSongRow(
                song = song,
                playing = isPlaying && currentTrackId == KugouSong.trackId(song.hash),
                favorite = song.hash.lowercase() in state.favoriteHashes,
                onToggleFavorite = onToggleFavorite?.let { toggle -> { toggle(song) } },
                onDownload = onDownload,
                onComment = onComment,
                onClick = { onPlay(state.daily, index, false) },
            )
        }
    }
}

@Composable
private fun KugouRankTab(
    state: KugouUiState,
    bottomPadding: Dp,
    onLoadRanks: () -> Unit,
    onOpenRank: (KugouRank) -> Unit,
) {
    if (state.ranksLoading && state.ranks.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) { OlbyineSpinner() }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = LocalKugouHomeTop.current, bottom = bottomPadding + 12.dp),
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("排行榜", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { onLoadRanks() }, enabled = !state.ranksLoading) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                }
            }
        }
        if (state.message != null) {
            item {
                Text(
                    state.message,
                    Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (state.ranks.isEmpty() && !state.ranksLoading) {
            item {
                Text(
                    "暂时没有获取到排行榜。",
                    Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(state.ranks, key = { index, rank -> "$index-${rank.id}" }) { _, rank ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onOpenRank(rank) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UrlImage(
                    rank.coverUrl,
                    Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        rank.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (rank.songCount > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${rank.songCount} 首",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForwardIos,
                    null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val KugouBlue = Color(0xFF2CA2F9)
private val KugouBlueDeep = Color(0xFF1668D6)

/**
 * 酷狗「我的」页：布局对齐网易云 [NeteaseMine]——
 * 账号卡片（头像 / 昵称 / VIP / 歌单数 / 刷新 / 退出登录 + 统计行 + 快捷入口）→ 会员卡片 →
 * 「我喜欢的音乐」大卡片 → 「创建的歌单」「收藏的歌单」两个网格分区（超过 9 个可展开）。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun KugouMineTab(
    state: KugouUiState,
    bottomPadding: Dp,
    onLoadMine: (Boolean) -> Unit,
    onOpenPlaylist: (KugouPlaylistBrief) -> Unit,
    onStartLogin: () -> Unit,
    onLogout: () -> Unit,
    onCreate: () -> Unit,
    onOpenManager: () -> Unit,
    onOpenSignInCalendar: () -> Unit,
) {
    if (!state.loggedIn || state.loginExpired) {
        KugouMineLoginCard(
            expired = state.loginExpired,
            onLogin = onStartLogin,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
        return
    }
    val favorites = state.myPlaylists.firstOrNull { it.isFavorites }
    val own = state.myPlaylists.filter { !it.isCollected && !it.isFavorites }
    val saved = state.myPlaylists.filter { it.isCollected }
    val likedCount = maxOf(state.favoriteHashes.size, favorites?.songCount ?: 0)
    val today = java.time.LocalDate.now()
    val signedDays = remember(state.signInRecords, state.localSignedDays, today.year, today.monthValue) {
        buildSet {
            // 与签到日历页同口径：只算概念版(svip)签到记录，再合并本地兜底日期
            state.signInRecords.forEach { record ->
                if (record.vipType.equals("svip", ignoreCase = true)) {
                    parseMonthDay(record.day, today.year, today.monthValue)?.let { add(it) }
                }
            }
            state.localSignedDays.forEach { key -> parseMonthDay(key, today.year, today.monthValue)?.let { add(it) } }
        }.size
    }
    var ownExpanded by rememberSaveable { mutableStateOf(false) }
    var savedExpanded by rememberSaveable { mutableStateOf(false) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = LocalKugouHomeTop.current, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "mine-account") {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .78f))
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UrlImage(
                        state.avatarUrl,
                        Modifier.size(52.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                state.nickname?.takeIf(String::isNotBlank) ?: "酷狗用户",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.vip) {
                                Spacer(Modifier.width(6.dp))
                                Badge("VIP", color = KugouBlue, filled = true)
                            }
                        }
                        Text(
                            "${state.myPlaylists.size} 个歌单",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    GhostIconButton(
                        Icons.Rounded.Refresh,
                        "刷新",
                        { onLoadMine(true) },
                        size = 40.dp,
                        iconSize = 20.dp,
                        enabled = !state.mineLoading,
                    )
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).pressable(label = "退出登录", onClick = onLogout),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconSwap(Icons.AutoMirrored.Rounded.Logout, "退出登录", 24.dp, MaterialTheme.colorScheme.onSurface)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .04f))
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MineStatCell(own.size.toString(), "创建", Modifier.weight(1f))
                    MineStatCell(saved.size.toString(), "收藏", Modifier.weight(1f))
                    MineStatCell(likedCount.takeIf { it > 0 }?.toString(), "喜欢", Modifier.weight(1f))
                    MineStatCell(signedDays.takeIf { it > 0 }?.toString(), "本月签到", Modifier.weight(1f))
                }
                KugouMineShortcuts(
                    onCreate = onCreate,
                    onOpenManager = onOpenManager,
                    onOpenSignInCalendar = onOpenSignInCalendar,
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "mine-vip-card") {
            KugouVipCard(
                state = state,
                onOpenCalendar = onOpenSignInCalendar,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        state.message?.let { message ->
            item(span = { GridItemSpan(maxLineSpan) }, key = "mine-message") {
                Text(
                    message,
                    Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (state.mineLoading && state.myPlaylists.isEmpty()) skeletonCards(6)
        if (favorites != null) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "mine-liked") {
                MotionItem { KugouMineLikedCard(likedCount) { onOpenPlaylist(favorites) } }
            }
        }
        if (own.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "mine-own-title") {
                Overline("创建的歌单", Modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp))
            }
            val shown = if (ownExpanded) own else own.take(9)
            gridItemsIndexed(shown, key = { index, playlist -> "own-$index-${com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)}" }) { _, playlist ->
                MotionItem { KugouMinePlaylistTile(playlist, state.myPlaylistCovers) { onOpenPlaylist(playlist) } }
            }
            if (own.size > 9) {
                item(key = "mine-own-more") {
                    MotionItem {
                        MoreTile(if (ownExpanded) "收起" else "显示更多", if (ownExpanded) 0 else own.size - 9, ownExpanded) {
                            ownExpanded = !ownExpanded
                        }
                    }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "mine-saved-title") {
                Overline("收藏的歌单", Modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp))
            }
            val shown = if (savedExpanded) saved else saved.take(9)
            gridItemsIndexed(shown, key = { index, playlist -> "saved-$index-${com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)}" }) { _, playlist ->
                MotionItem { KugouMinePlaylistTile(playlist, state.myPlaylistCovers) { onOpenPlaylist(playlist) } }
            }
            if (saved.size > 9) {
                item(key = "mine-saved-more") {
                    MotionItem {
                        MoreTile(if (savedExpanded) "收起" else "显示更多", if (savedExpanded) 0 else saved.size - 9, savedExpanded) {
                            savedExpanded = !savedExpanded
                        }
                    }
                }
            }
        }
        if (!state.mineLoading && state.mineLoaded && state.myPlaylists.isEmpty() && state.message == null) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "mine-empty") {
                Text(
                    "这个账号还没有歌单。",
                    Modifier.padding(horizontal = 6.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 快捷入口行：对齐网易云 [NeteaseMineShortcuts] 的排布（图标 + 文案的等分方块）。 */
@Composable
private fun KugouMineShortcuts(
    onCreate: () -> Unit,
    onOpenManager: () -> Unit,
    onOpenSignInCalendar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    Row(modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple("新建歌单", Icons.Rounded.Add, onCreate),
            Triple("歌单管理", Icons.Rounded.Tune, onOpenManager),
            Triple("签到日历", Icons.Rounded.EventAvailable, onOpenSignInCalendar),
        ).forEach { (label, icon, action) ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .05f))
                    .pressable(label = label) {
                        haptics.light(HapticArea.MENUS)
                        action()
                    }
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(5.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

/** 「我喜欢的音乐」大卡片：对齐网易云 [LikedCard]。 */
@Composable
private fun KugouMineLikedCard(count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFFF4D6D), Color(0xFFB72A6F))))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = .18f)),
            contentAlignment = Alignment.Center,
        ) {
            StyledIcon(Icons.Rounded.Favorite, null, Modifier.size(32.dp), tint = Color.White)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("我喜欢的音乐", style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("$count 首", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .85f))
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
            StyledIcon(Icons.Rounded.PlayArrow, "打开", tint = Color(0xFFD7335F))
        }
    }
}

/** 歌单方块：对齐网易云 [PlaylistTile]（方形封面 + 名称 + 首数 / 创建者）。 */
@Composable
private fun KugouMinePlaylistTile(
    playlist: KugouPlaylistBrief,
    covers: Map<String, String>,
    onClick: () -> Unit,
) {
    val key = com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(6.dp)) {
        UrlImage(
            playlist.coverUrl ?: covers[key],
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .sharedKugouCover(key, RoundedCornerShape(16.dp)),
        )
        Text(
            playlist.name,
            Modifier.padding(start = 2.dp, top = 8.dp),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(
                playlist.songCount.takeIf { it > 0 }?.let { "$it 首" },
                playlist.creator?.takeIf(String::isNotBlank),
            ).joinToString(" · ").ifBlank { "歌单" },
            Modifier.padding(start = 2.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 未登录卡片：对齐网易云 [LoginCard] 的排布，配色换成酷狗蓝。 */
@Composable
private fun KugouMineLoginCard(expired: Boolean, onLogin: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(KugouBlue.copy(alpha = .9f), KugouBlueDeep)))
            .padding(22.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = .18f)),
            contentAlignment = Alignment.Center,
        ) {
            StyledIcon(Icons.Rounded.Cloud, null, Modifier.size(30.dp), tint = Color.White)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (expired) "重新登录酷狗音乐" else "登录酷狗音乐",
            style = MaterialTheme.typography.headlineSmall,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (expired) "登录已过期，请重新登录以查看你的歌单与收藏。登录凭据只保存在本机，只发送给酷狗。"
            else "登录后可以查看你创建和收藏的歌单、「我喜欢」，红心会同步回酷狗。能播放什么由酷狗按你的账号决定（会员歌曲需要会员）。登录凭据只保存在本机，只发送给酷狗。",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = .86f),
        )
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.height(44.dp).clip(CircleShape).background(Color.White).clickable(onClick = onLogin).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (expired) "重新登录" else "登录",
                style = MaterialTheme.typography.labelLarge,
                color = KugouBlueDeep,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun KugouLoginPrompt(
    title: String,
    description: String,
    expired: Boolean,
    onLogin: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            if (expired) "登录已过期。$description" else description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        PillButton(if (expired) "重新登录" else "登录", onLogin, icon = Icons.Rounded.QrCode2)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun KugouCollectionPage(
    collection: KugouCollection,
    message: String?,
    bottomPadding: Dp,
    currentTrackId: String?,
    isPlaying: Boolean,
    favoriteHashes: Set<String>,
    onClose: () -> Unit,
    onPlay: (List<KugouSong>, Int, Boolean) -> Unit,
    onToggleFavorite: ((KugouSong) -> Unit)?,
    onAddToPlaylist: ((List<KugouSong>) -> Boolean)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
    onToggleCollect: (() -> Unit)?,
    onCommentPlaylist: (() -> Unit)?,
    onOpenSongPicker: (() -> Unit)?,
    onUpdateInfo: (String, String, String) -> Unit,
    onDelete: (String) -> Unit,
    onRemoveSongs: ((List<String>) -> Unit)?,
    onSaveOrder: ((List<KugouSong>) -> Unit)?,
    onOpenSimilar: (() -> Unit)? = null,
) {
    val allSongs = collection.songs
    val pageKey = collection.listId ?: collection.collectKey ?: collection.title
    var query by rememberSaveable(pageKey) { mutableStateOf("") }
    var sortMode by rememberSaveable(pageKey) { mutableStateOf(OnlinePlaylistSort.DEFAULT) }
    var sortDesc by rememberSaveable(pageKey) { mutableStateOf(false) }
    // 歌单筛选（歌手 / 语种 / 曲风 / 最近常听），和网易云歌单同一套
    var songFilter by rememberSaveable(pageKey) { mutableStateOf<String?>(null) }
    var filterSheet by remember(pageKey) { mutableStateOf(false) }
    val genreRevision = SongGenres.revision
    val songs = remember(allSongs, query, sortMode, sortDesc, songFilter, genreRevision) {
        sortKugouSongs(filterKugouSongs(PlaylistFilter.apply(allSongs, songFilter) { it.filterSong() }, query), sortMode, sortDesc)
    }
    if (filterSheet) {
        val pool = remember(allSongs) { allSongs.map { it.filterSong() } }
        PlaylistFilterSheet(pool, songFilter, onPick = { songFilter = it; filterSheet = false }, onDismiss = { filterSheet = false })
    }
    var selecting by remember(pageKey) { mutableStateOf(false) }
    var copySong by remember(pageKey) { mutableStateOf<KugouSong?>(null) }
    // 长按菜单「收藏」请求打开喜欢按钮的操作菜单（多选 / 收藏到歌单 / 下一首播放等）
    var heartMenuSong by remember(pageKey) { mutableStateOf<KugouSong?>(null) }
    var moreMenu by remember(pageKey) { mutableStateOf(false) }
    var editDialog by remember(pageKey) { mutableStateOf(false) }
    var deleteConfirm by remember(pageKey) { mutableStateOf(false) }
    val chosen = remember(pageKey) { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val listState = rememberLazyListState()
    DisposableEffect(selecting) {
        NcmSelection.active = selecting
        onDispose { if (selecting) NcmSelection.active = false }
    }
    DisposableEffect(pageKey) {
        SongSelectionHook.start = { selecting = true; chosen.clear() }
        onDispose { if (SongSelectionHook.start != null) SongSelectionHook.start = null }
    }
    val playNextTrack = LocalPlayNextTrack.current
    val currentQuality = LocalKugouQuality.current?.first ?: KugouQuality.HIGH
    val play: (Int, Boolean) -> Unit = { index, shuffle -> onPlay(songs, index, shuffle) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottomPadding + 24.dp + 68.dp),
        ) {
            item(key = "header") {
                val headerCover = collection.coverUrl ?: allSongs.firstOrNull()?.coverUrl
                val bleedPx = with(LocalDensity.current) { 12.dp.roundToPx() }
                Box(
                    Modifier.fillMaxWidth().layout { measurable, constraints ->
                        val wide = constraints.maxWidth + bleedPx * 2
                        val placeable = measurable.measure(
                            Constraints(minWidth = wide, maxWidth = wide, minHeight = constraints.minHeight, maxHeight = constraints.maxHeight),
                        )
                        layout(constraints.maxWidth, placeable.height) { placeable.place(-bleedPx, 0) }
                    },
                ) {
                    Box(Modifier.matchParentSize().fadeOutBottom(.45f)) {
                        UrlImage(
                            headerCover,
                            Modifier.fillMaxSize().blur(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = .32f),
                                        MaterialTheme.colorScheme.background.copy(alpha = .58f),
                                        MaterialTheme.colorScheme.background.copy(alpha = .72f),
                                    ),
                                ),
                            ),
                        )
                    }
                    Column(Modifier.statusBarsPadding().padding(horizontal = 20.dp)) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            OlbyineIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onClose, size = 38.dp, iconSize = 19.dp)
                            Spacer(Modifier.weight(1f))
                            if (onCommentPlaylist != null) {
                                GhostIconButton(
                                    Icons.Rounded.ChatBubbleOutline,
                                    "歌单评论",
                                    onCommentPlaylist,
                                    size = 38.dp,
                                    iconSize = 19.dp,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            if (onOpenSongPicker != null && !selecting) {
                                PillButton(
                                    "加歌",
                                    onOpenSongPicker,
                                    icon = Icons.Rounded.Add,
                                    style = PillStyle.TONAL,
                                    height = 34.dp,
                                    horizontalPadding = 12.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            PillButton(
                                if (selecting) "完成" else "多选",
                                { selecting = !selecting; chosen.clear() },
                                icon = Icons.Rounded.DoneAll,
                                style = if (selecting) PillStyle.FILLED else PillStyle.TONAL,
                                height = 34.dp,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (collection.isFavorites) {
                                Box(
                                    Modifier.size(112.dp).clip(RoundedCornerShape(20.dp))
                                        .background(Brush.linearGradient(listOf(Color(0xFFFF4D6D), Color(0xFFB72A6F)))),
                                    contentAlignment = Alignment.Center,
                                ) { StyledIcon(Icons.Rounded.Favorite, null, Modifier.size(48.dp), tint = Color.White) }
                            } else {
                                UrlImage(
                                    headerCover,
                                    Modifier.size(112.dp).clip(RoundedCornerShape(20.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .sharedKugouCover(collection.collectKey, RoundedCornerShape(20.dp)),
                                )
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "歌单",
                                    Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (collection.isFavorites) "我喜欢的音乐" else collection.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    listOfNotNull(
                                        (if (allSongs.isNotEmpty()) "${allSongs.size} 首" else collection.subtitle).orEmpty().takeIf { it.isNotBlank() },
                                        collection.creator?.takeIf { it.isNotBlank() },
                                        collection.playCount.takeIf { it > 0 }?.let { "▶ " + playCountLabel(it) },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        val onSort: (OnlinePlaylistSort) -> Unit = { mode ->
                            if (mode == sortMode) sortDesc = !sortDesc else {
                                sortMode = mode
                                sortDesc = false
                            }
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val roomy = maxWidth >= 420.dp
                            val playRow: @Composable () -> Unit = {
                                PillButton("播放", { haptics.click(HapticArea.PLAYBACK); play(0, false) }, icon = Icons.Rounded.PlayArrow, enabled = songs.isNotEmpty())
                                PillButton("随机", { haptics.click(HapticArea.PLAYBACK); play(0, true) }, icon = Icons.Rounded.Shuffle, style = PillStyle.TONAL, enabled = songs.isNotEmpty())
                            }
                            val sortControl: @Composable () -> Unit = {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OnlineSortPill(sortMode, sortDesc, onSort)
                                    GhostIconButton(
                                        Icons.Rounded.FilterList,
                                        songFilter?.let { "筛选中：${PlaylistFilter.label(it)}" } ?: "筛选歌曲",
                                        { filterSheet = true },
                                        tint = if (songFilter != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            val similarControl: @Composable () -> Unit = {
                                if (onOpenSimilar != null) {
                                    GhostIconButton(
                                        Icons.Rounded.Explore,
                                        "相似歌单",
                                        onOpenSimilar,
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            val collectControl: @Composable () -> Unit = {
                                if (onToggleCollect != null) {
                                    GhostIconButton(
                                        if (collection.collected) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                        if (collection.collected) "取消收藏歌单" else "收藏歌单",
                                        onToggleCollect,
                                        tint = if (collection.collected) Color(0xFFFF6B6B) else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            val moreControl: @Composable () -> Unit = {
                                if (collection.isOwn) {
                                    Box {
                                        GhostIconButton(
                                            Icons.Rounded.MoreVert,
                                            "更多",
                                            { moreMenu = true },
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                                            DropdownMenuItem(
                                                text = { Text("编辑名称 / 简介") },
                                                onClick = { moreMenu = false; editDialog = true },
                                            )
                                            if (onSaveOrder != null) {
                                                val canSaveOrder = query.isBlank() && songFilter == null &&
                                                    songs.size == allSongs.size &&
                                                    (sortMode != OnlinePlaylistSort.DEFAULT || sortDesc)
                                                DropdownMenuItem(
                                                    text = { Text("按当前排序保存到歌单") },
                                                    enabled = canSaveOrder,
                                                    onClick = { moreMenu = false; onSaveOrder(songs) },
                                                )
                                            }
                                            DropdownMenuItem(
                                                text = { Text("删除歌单", color = MaterialTheme.colorScheme.error) },
                                                onClick = { moreMenu = false; deleteConfirm = true },
                                            )
                                        }
                                    }
                                }
                            }
                            if (roomy) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    playRow()
                                    Spacer(Modifier.weight(1f))
                                    sortControl()
                                    similarControl()
                                    collectControl()
                                    moreControl()
                                }
                            } else {
                                Column(Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { playRow() }
                                    Spacer(Modifier.height(8.dp))
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        sortControl()
                                        Spacer(Modifier.weight(1f))
                                        similarControl()
                                        collectControl()
                                        moreControl()
                                    }
                                }
                            }
                        }
                        if (allSongs.size > 8) {
                            Spacer(Modifier.height(12.dp))
                            OlbyineSearchField(
                                query,
                                { query = it },
                                if (collection.isFavorites) "在我喜欢的音乐中搜索" else "在歌单中搜索",
                                Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            if (collection.loading && songs.isEmpty()) {
                skeletonRows(10)
            } else if (collection.loading) {
                item(key = "loading") { Box(itemMotion().fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { OlbyineSpinner() } }
            }
            if (message != null) {
                item(key = "message") {
                    Text(
                        message,
                        itemMotion().fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (!collection.loading && songs.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (allSongs.isNotEmpty() && (songFilter != null || query.isNotBlank())) "没有符合条件的歌曲。" else "这个歌单暂时没有可播放的歌曲。",
                        itemMotion().fillMaxWidth().padding(horizontal = 12.dp, vertical = 20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(songs, key = { index, song -> "$index:${song.hash}" }) { index, song ->
                val key = song.hash.lowercase()
                val current = currentTrackId != null && currentTrackId == KugouSong.trackId(song.hash)
                val highlight by animateColorAsState(
                    if (current) MaterialTheme.colorScheme.primary.copy(alpha = .08f) else Color.Transparent,
                    tween(OlbyineTokens.Motion.standardMs),
                    label = "kg-row-current",
                )
                Row(
                    itemMotion().fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .semantics { isTraversalGroup = true }
                        .background(if (selecting && key in chosen) MaterialTheme.colorScheme.primary.copy(alpha = .18f) else highlight)
                        .combinedClickable(
                            onClick = {
                                if (selecting) {
                                    if (!chosen.remove(key)) chosen += key
                                } else {
                                    haptics.click(HapticArea.PLAYBACK)
                                    play(index, false)
                                }
                            },
                            onLongClick = { copySong = song },
                        )
                        .padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (copySong?.hash == song.hash) {
                        SongCopyMenu(
                            expanded = true,
                            onDismiss = { copySong = null },
                            title = song.title,
                            artist = song.artist,
                            album = song.album,
                            coverUrl = song.coverUrl,
                            onOpenFavoriteMenu = onToggleFavorite?.let {
                                {
                                    copySong = null
                                    heartMenuSong = song
                                }
                            },
                        )
                    }
                    Box(Modifier.size(48.dp)) {
                        UrlImage(
                            song.coverUrl,
                            Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = current,
                            enter = fadeIn(tween(OlbyineTokens.Motion.standardMs, easing = OlbyineTokens.Motion.easeOut)),
                            exit = fadeOut(tween(OlbyineTokens.Motion.quickMs)),
                        ) {
                            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = .42f)), contentAlignment = Alignment.Center) {
                                EqualizerBars(isPlaying, Color.White, Modifier.size(16.dp))
                            }
                        }
                        PopIn(selecting, Modifier.fillMaxSize()) { SelectionCover(key in chosen, Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            song.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = animateColorAsState(
                                if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                tween(OlbyineTokens.Motion.standardMs),
                                label = "kg-row-title",
                            ).value,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            remember(song) { listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · ") },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    GhostIconButton(
                        Icons.Rounded.ChatBubbleOutline,
                        "评论",
                        { onComment(song) },
                        size = 40.dp,
                        iconSize = 19.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    var downloadMenu by remember(song.hash) { mutableStateOf(false) }
                    Box {
                        GhostIconButton(
                            Icons.Rounded.FileDownload,
                            "下载",
                            { downloadMenu = true },
                            size = 40.dp,
                            iconSize = 19.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        DropdownMenu(expanded = downloadMenu, onDismissRequest = { downloadMenu = false }) {
                            Text(
                                "下载音质",
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            KugouQuality.QUALITIES.forEach { (level, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = { downloadMenu = false; onDownload(song, level) },
                                )
                            }
                        }
                    }
                    if (onToggleFavorite != null) {
                        HeartWithMenu(
                            track = { song.toTrack() },
                            liked = key in favoriteHashes,
                            onToggle = { onToggleFavorite(song) },
                            likedColor = Color(0xFFFF4D6D),
                            idleColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconSize = 20.dp,
                            minSize = 40.dp,
                            onDownload = { onDownload(song, currentQuality) },
                            openMenu = heartMenuSong?.hash == song.hash,
                            onOpenMenuHandled = {
                                if (heartMenuSong?.hash == song.hash) heartMenuSong = null
                            },
                        )
                    }
                }
            }
        }

        val showTop by remember { derivedStateOf { listState.firstVisibleItemIndex > 1 || listState.firstVisibleItemScrollOffset > 240 } }
        AnimatedVisibility(
            visible = showTop && !selecting,
            enter = fadeIn() + scaleIn(initialScale = .8f),
            exit = fadeOut() + scaleOut(targetScale = .8f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = bottomPadding + 14.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .92f))
                    .clickable {
                        haptics.light(HapticArea.GESTURES)
                        scope.launch { listState.animateScrollToItem(0) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                StyledIcon(Icons.Rounded.KeyboardArrowUp, "回到顶部", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AnimatedVisibility(
            visible = selecting,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            SongSelectionBar(
                count = chosen.size,
                total = songs.size,
                removable = onRemoveSongs != null,
                onSelectAll = {
                    if (chosen.size == songs.size) chosen.clear() else {
                        chosen.clear()
                        songs.forEach { chosen += it.hash.lowercase() }
                    }
                },
                onClose = { selecting = false; chosen.clear() },
                onPlayNext = {
                    val picked = songs.filter { it.hash.lowercase() in chosen }
                    if (playNextTrack != null && picked.isNotEmpty()) picked.asReversed().forEach { playNextTrack(it.toTrack()) }
                    selecting = false; chosen.clear()
                },
                onSave = {
                    val picked = songs.filter { it.hash.lowercase() in chosen }
                    val add = onAddToPlaylist
                    val opened = add != null && picked.isNotEmpty() && add(picked)
                    if (opened) { selecting = false; chosen.clear() }
                },
                onDownload = {
                    val picked = songs.filter { it.hash.lowercase() in chosen }
                    picked.forEach { onDownload(it, currentQuality) }
                    selecting = false; chosen.clear()
                },
                onRemove = {
                    val picked = songs.filter { it.hash.lowercase() in chosen }
                    val ids = picked.mapNotNull { song ->
                        song.fileId?.takeIf(String::isNotBlank) ?: song.hash.takeIf(String::isNotBlank)
                    }
                    onRemoveSongs?.invoke(ids)
                    selecting = false
                    chosen.clear()
                },
                modifier = Modifier.navigationBarsPadding().padding(bottom = 14.dp),
            )
        }
    }

    val listId = collection.listId
    if (editDialog && listId != null) {
        KugouPlaylistEditDialog(
            playlist = KugouPlaylistBrief(
                id = listId,
                name = collection.title,
                coverUrl = collection.coverUrl,
                songCount = allSongs.size,
                globalCollectionId = collection.commentId,
                listId = listId,
                type = 0,
                description = collection.intro,
                listCreateGid = collection.commentId,
            ),
            onDismiss = { editDialog = false },
            onSave = { name, intro -> editDialog = false; onUpdateInfo(listId, name, intro) },
        )
    }
    if (deleteConfirm && listId != null) {
        ConfirmDialog(
            title = "删除歌单？",
            message = "「${collection.title}」会从你的酷狗账号里删除，无法恢复。",
            confirmLabel = "删除",
            onConfirm = { deleteConfirm = false; onDelete(listId) },
            onDismiss = { deleteConfirm = false },
        )
    }
}

private fun filterKugouSongs(songs: List<KugouSong>, query: String): List<KugouSong> {
    val q = query.trim()
    if (q.isEmpty()) return songs
    return songs.filter { song ->
        song.title.contains(q, ignoreCase = true) || song.artist.contains(q, ignoreCase = true) || song.album.contains(q, ignoreCase = true)
    }
}

private fun sortKugouSongs(songs: List<KugouSong>, mode: OnlinePlaylistSort, descending: Boolean): List<KugouSong> {
    if (mode == OnlinePlaylistSort.DEFAULT) return if (descending) songs.reversed() else songs
    val sorted = when (mode) {
        OnlinePlaylistSort.DURATION -> songs.sortedBy { it.durationMs }
        else -> songs.sortedBy {
            SortKeys.of(
                when (mode) {
                    OnlinePlaylistSort.ARTIST -> it.artist
                    OnlinePlaylistSort.ALBUM -> it.album
                    else -> it.title
                },
            )
        }
    }
    return if (descending) sorted.reversed() else sorted
}

@Composable
internal fun KugouSongRow(
    song: KugouSong,
    playing: Boolean,
    favorite: Boolean,
    onToggleFavorite: (() -> Unit)?,
    onDownload: (KugouSong, String) -> Unit,
    onComment: (KugouSong) -> Unit,
    onClick: () -> Unit,
) {
    var downloadMenu by remember { mutableStateOf(false) }
    var copySong by remember(song.hash) { mutableStateOf(false) }
    var heartMenuRequested by remember(song.hash) { mutableStateOf(false) }
    val currentQuality = LocalKugouQuality.current?.first ?: KugouQuality.HIGH
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = { copySong = true })
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (copySong) {
            SongCopyMenu(
                expanded = true,
                onDismiss = { copySong = false },
                title = song.title,
                artist = song.artist,
                album = song.album,
                coverUrl = song.coverUrl,
                onOpenFavoriteMenu = onToggleFavorite?.let {
                    {
                        copySong = false
                        heartMenuRequested = true
                    }
                },
            )
        }
        UrlImage(
            song.coverUrl,
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (song.durationMs > 0) {
            Text(
                formatKugouDuration(song.durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onToggleFavorite != null) {
            HeartWithMenu(
                track = { song.toTrack() },
                liked = favorite,
                onToggle = onToggleFavorite,
                likedColor = Color(0xFFFF4D6D),
                idleColor = MaterialTheme.colorScheme.onSurfaceVariant,
                iconSize = 20.dp,
                minSize = 40.dp,
                onDownload = { onDownload(song, currentQuality) },
                openMenu = heartMenuRequested,
                onOpenMenuHandled = { heartMenuRequested = false },
            )
        }
        IconButton(onClick = { onComment(song) }, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.Comment,
                contentDescription = "评论",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { downloadMenu = true }, modifier = Modifier.size(40.dp)) {
                Icon(
                    Icons.Rounded.FileDownload,
                    contentDescription = "下载",
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(expanded = downloadMenu, onDismissRequest = { downloadMenu = false }) {
                Text(
                    "下载音质",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                KugouQuality.QUALITIES.forEach { (level, label) ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { downloadMenu = false; onDownload(song, level) },
                    )
                }
            }
        }
    }
}

@Composable
private fun KugouLoginDialog(
    state: KugouUiState,
    onSelectMode: (KugouLoginMode) -> Unit,
    onRefreshQr: () -> Unit,
    onSendCode: (String) -> Unit,
    onPhoneLogin: (String, String) -> Unit,
    onChooseAccount: (KugouLoginAccount) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("登录酷狗音乐", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            PillTabs(
                items = KugouLoginMode.entries.map { it to it.label },
                selected = state.loginMode,
                onSelect = onSelectMode,
                contentPadding = PaddingValues(horizontal = 0.dp),
            )
            Spacer(Modifier.height(14.dp))
            when (state.loginMode) {
                KugouLoginMode.QR -> KugouQrLoginPanel(state, onRefreshQr, onDismiss)
                KugouLoginMode.PHONE -> KugouPhoneLoginPanel(state, onSendCode, onPhoneLogin, onChooseAccount, onDismiss)
            }
        }
    }
}

@Composable
private fun KugouQrLoginPanel(
    state: KugouUiState,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val bitmap by produceState<Bitmap?>(null, state.qrBase64, state.qrUrl) {
        value = withContext(Dispatchers.Default) {
            decodeQrBase64(state.qrBase64) ?: state.qrUrl?.let { runCatching { qrBitmap(it, 720) }.getOrNull() }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(220.dp).clip(RoundedCornerShape(16.dp)).background(androidx.compose.ui.graphics.Color.White).padding(10.dp),
            contentAlignment = Alignment.Center,
        ) {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), "登录二维码", Modifier.fillMaxSize())
            else OlbyineSpinner(color = androidx.compose.ui.graphics.Color(0xFF111111))
        }
        Spacer(Modifier.height(12.dp))
        val statusText = when {
            state.qrLoading -> "正在生成二维码…"
            state.qrError != null -> state.qrError
            state.qrStatus == 2 || state.qrStatus == 803 -> "已扫码，请在酷狗音乐 App 里确认登录"
            state.qrStatus == 0 || state.qrStatus == 800 -> "二维码已过期，请点刷新"
            else -> "打开酷狗音乐 App，用「扫一扫」扫描二维码"
        }
        Text(
            statusText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.qrError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("刷新二维码", onRefresh, icon = Icons.Rounded.Refresh, style = PillStyle.OUTLINED, enabled = !state.qrLoading, height = 38.dp)
            PillButton("取消", onDismiss, style = PillStyle.TONAL, height = 38.dp)
        }
    }
}

@Composable
private fun KugouPhoneLoginPanel(
    state: KugouUiState,
    onSendCode: (String) -> Unit,
    onLogin: (String, String) -> Unit,
    onChooseAccount: (KugouLoginAccount) -> Unit,
    onDismiss: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var phone by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    val busy = state.phoneSending || state.phoneLoggingIn
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.phoneAccounts.isNotEmpty()) {
            Text(
                "该手机号绑定了多个账号，请选择要登录的账号",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                state.phoneAccounts.forEach { account ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !state.phoneLoggingIn) { onChooseAccount(account) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        UrlImage(
                            account.avatarUrl,
                            Modifier.size(40.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                account.nickname?.takeIf(String::isNotBlank) ?: "酷狗用户",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "ID: ${account.userid}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.phoneLoggingIn) {
                            OlbyineSpinner(Modifier.size(16.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            state.phoneError?.let { error ->
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            OutlinedTextField(
                value = phone,
                onValueChange = { input -> phone = input.filter(Char::isDigit).take(11) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("手机号") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { input -> code = input.filter(Char::isDigit).take(6) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("验证码") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    keyboard?.hide()
                    onLogin(phone, code)
                }),
                trailingIcon = {
                    val countdown = state.phoneCountdown
                    val canSend = !busy && countdown == 0
                    TextButton(
                        onClick = {
                            keyboard?.hide()
                            onSendCode(phone)
                        },
                        enabled = canSend,
                    ) {
                        Text(
                            when {
                                state.phoneSending -> "发送中…"
                                countdown > 0 -> "${countdown}s"
                                else -> "获取验证码"
                            },
                        )
                    }
                },
            )
            Spacer(Modifier.height(10.dp))
            val error = state.phoneError
            val info = state.phoneInfo
            Text(
                when {
                    error != null -> error
                    info != null -> info
                    else -> "使用酷狗绑定的手机号接收验证码登录"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.phoneAccounts.isEmpty()) {
                PillButton(
                    if (state.phoneLoggingIn) "登录中…" else "登录",
                    onClick = {
                        keyboard?.hide()
                        onLogin(phone, code)
                    },
                    enabled = !busy,
                    height = 38.dp,
                )
            }
            PillButton("取消", onDismiss, style = PillStyle.TONAL, height = 38.dp)
        }
    }
}

private fun decodeQrBase64(raw: String?): Bitmap? {
    val value = raw?.trim().orEmpty()
    if (value.isBlank()) return null
    val payload = if (value.startsWith("data:")) value.substringAfter(',', "") else value
    if (payload.isBlank()) return null
    return runCatching {
        val bytes = android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

private fun qrBitmap(content: String, size: Int): Bitmap {
    val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
        content,
        com.google.zxing.BarcodeFormat.QR_CODE,
        size,
        size,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 1),
    )
    val pixels = IntArray(size * size) { index ->
        if (matrix.get(index % size, index / size)) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

private fun formatKugouDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
