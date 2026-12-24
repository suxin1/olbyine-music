@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.olbyine.music.ui

import androidx.media3.common.Player
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.olbyine.music.data.Track
import com.olbyine.music.playback.PlaybackState

/**
 * Android Studio 实时预览：悬浮播放条（播放中/暂停、深色/浅色）等组件的无依赖示例数据。
 */

// ---- Android Studio 实时预览 ----

internal fun previewTrack(): Track = Track(
    id = "preview:1",
    uri = "file:///preview.flac",
    title = "夜曲",
    artist = "周杰伦",
    album = "十一月的萧邦",
    durationMs = 226_000L,
    displayName = "夜曲.flac",
    mimeType = "audio/flac",
    sizeBytes = 0L,
    coverPath = null,
    lyrics = null,
    wordLyrics = null,
    translationLyrics = null,
    romanLyrics = null,
    lyricsSource = null,
    lyricsFormat = null,
    lyricsConfidence = null,
    lyricsInstrumental = false,
    lyricsLookupAt = 0L,
    lyricsLookupStatus = null,
    favorite = true,
    addedAt = 0L,
)

internal fun previewPlayback(playing: Boolean): PlaybackState = PlaybackState(
    connected = true,
    currentMediaId = "preview:1",
    currentIndex = 0,
    mediaItemCount = 1,
    durationMs = 226_000L,
    positionMs = 88_000L,
    playbackState = Player.STATE_READY,
    isPlaying = playing,
    playWhenReady = playing,
)

@Composable
internal fun MiniPlayerPreview(playing: Boolean, dark: Boolean) {
    val clock = remember { mutableLongStateOf(88_000L) }
    val track = remember { previewTrack() }
    val playback = remember(playing) { previewPlayback(playing) }
    OlbyineTheme(
        themeMode = if (dark) com.olbyine.music.data.ThemeMode.DARK else com.olbyine.music.data.ThemeMode.LIGHT,
        artworkColors = null,
        useWallpaper = false,
    ) {
        Box(
            Modifier.size(width = 393.dp, height = MiniHeight)
                .background(MaterialTheme.colorScheme.surfaceContainer),
        ) {
            MiniPlayerRow(
                track = track,
                playback = playback,
                lyric = null,
                clock = clock,
                showArtwork = false,
                interactive = true,
            )
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "悬浮播放条 · 播放中（深色）", widthDp = 411, heightDp = 64, showBackground = true)
@Composable
internal fun MiniPlayerPreviewPlaying() {
    MiniPlayerPreview(playing = true, dark = true)
}

@androidx.compose.ui.tooling.preview.Preview(name = "悬浮播放条 · 暂停（浅色）", widthDp = 411, heightDp = 64, showBackground = true)
@Composable
internal fun MiniPlayerPreviewPaused() {
    MiniPlayerPreview(playing = false, dark = false)
}
