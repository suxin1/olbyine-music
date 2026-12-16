package com.olbyine.music.data

import java.io.IOException

/**
 * 酷狗歌曲下载：用本地服务解析出非试听直链，再复用通用下载器写入 MediaStore。
 *
 * 歌词暂不随音频保存（酷狗 KRC 与本地 .lrc 的格式映射留给后续），封面按设置单独保存并嵌入标签。
 */
class KugouDownloader(
    private val client: KugouClient,
    private val downloader: NeteaseDownloader,
) {
    suspend fun download(
        song: KugouSong,
        quality: String,
        saveCover: Boolean,
        onProgress: (Long, Long) -> Unit,
    ): DownloadedSong {
        val url = client.playUrl(song.hash, quality, song.albumId, song.albumAudioId)
        if (url.isTrial || url.url.isBlank()) {
            throw IOException("这首歌只能试听，无法下载完整文件")
        }
        val cover = resolveArtworkUrl(song.coverUrl).orEmpty()
        return downloader.download(
            meta = DownloadTrackMeta(
                id = song.hash,
                title = song.title,
                artist = song.artist,
                album = song.album,
                durationMs = song.durationMs,
                coverUrl = cover,
            ),
            info = NeteaseDownloadInfo(
                url = url.url,
                type = "",
                sizeBytes = url.fileSize,
                bitrate = url.bitRate,
                level = quality,
                coverUrl = cover,
            ),
            lyrics = null,
            saveLyrics = false,
            saveCover = saveCover,
            onProgress = onProgress,
        )
    }
}
