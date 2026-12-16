package com.olbyine.music.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 酷狗歌单写接口 payload / 乐观锁 / 响应解析（P1 歌单管理）。 */
class KugouPlaylistWriteTest {
    @Test
    fun parsesUserPlaylistPageTotalVerAtDataLevel() {
        val json = JSONObject(
            """{"status":1,"data":{"total_ver":119,"list_ver":7,"info":[
              {"specialid":"9","name":"我的歌单","listid":"9","type":0,"is_pri":1,"sort":2,"count":12,"list_ver":31}
            ]}}""",
        )
        val page = KugouUserPlaylistPage.parse(json)

        assertEquals(119L, page.totalVer)
        assertEquals(1, page.playlists.size)
        val playlist = page.playlists.first()
        assertEquals("31", playlist.listVer)
        assertEquals(12, playlist.songCount)
        assertEquals(2, playlist.sortId)
        assertTrue(playlist.isPri)
        assertTrue(playlist.isPrivate)
        assertTrue(playlist.canEdit)
    }

    @Test
    fun totalVerFallsBackToTopLevelAndListVer() {
        assertEquals(77L, KugouUserPlaylistPage.parseTotalVer(JSONObject("""{"data":{"total_ver":"77"}}""")))
        assertEquals(5L, KugouUserPlaylistPage.parseTotalVer(JSONObject("""{"data":{"list_ver":5}}""")))
        assertEquals(3L, KugouUserPlaylistPage.parseTotalVer(JSONObject("""{"total_ver":3}""")))
        assertEquals(0L, KugouUserPlaylistPage.parseTotalVer(null))
    }

    @Test
    fun favoritesAndCollectedPlaylistsAreNotEditable() {
        val favorites = KugouPlaylistBrief(
            id = "1", name = "我喜欢", coverUrl = null, songCount = 1,
            globalCollectionId = null, listId = "2", type = 0, isDefault = true,
        )
        val collected = KugouPlaylistBrief(
            id = "g", name = "收藏的歌单", coverUrl = null, songCount = 1,
            globalCollectionId = "g", listId = "10", type = 1,
        )
        val own = KugouPlaylistBrief(
            id = "9", name = "自建", coverUrl = null, songCount = 1,
            globalCollectionId = "g9", listId = "9", type = 0,
        )

        assertFalse(favorites.canEdit)
        assertFalse(collected.canEdit)
        assertTrue(own.canEdit)
    }

    @Test
    fun buildsListSortDataWithTypeAndSkipsNonNumericListIds() {
        val a = KugouPlaylistBrief(id = "1", name = "a", coverUrl = null, songCount = 0, globalCollectionId = null, listId = "11", type = 0)
        val b = KugouPlaylistBrief(id = "2", name = "b", coverUrl = null, songCount = 0, globalCollectionId = null, listId = "abc", type = 0)
        val c = KugouPlaylistBrief(id = "3", name = "c", coverUrl = null, songCount = 0, globalCollectionId = null, listId = "13", type = 0)

        // 非数字 listid 跳过；sort 按原始下标编号（b 占 1，c 为 2）
        assertEquals("11|0|0,13|0|2", buildKugouPlaylistSortData(listOf(a, b, c), 0))
        assertEquals("11|1|0,13|1|2", buildKugouPlaylistSortData(listOf(a, b, c), 1))
    }

    @Test
    fun buildsTrackAddBatchesWithCommaAndBatchSize() {
        val songs = (1..51).map { i ->
            KugouSong(hash = "H$i", songName = "歌$i", artistName = "", albumName = "", durationMs = 0, albumId = "7", albumAudioId = "8")
        }
        val batches = buildKugouTrackAddBatches(songs)

        assertEquals(2, batches.size)
        // 上游按 ',' 切批：绝不能再用 '|' 连接（会把两首歌拼错成同一首）
        assertEquals(50, batches[0].split(",").size)
        assertEquals(1, batches[1].split(",").size)
        assertEquals("歌1|H1|7|8", batches[0].split(",").first())
        assertTrue(buildKugouTrackAddBatches(emptyList()).isEmpty())
    }

    @Test
    fun buildsTrackSortDataRequiresValidFileIds() {
        val ordered = listOf(
            KugouSong(hash = "A", songName = "a", artistName = "", albumName = "", durationMs = 0, fileId = "102"),
            KugouSong(hash = "B", songName = "b", artistName = "", albumName = "", durationMs = 0, fileId = "101"),
        )
        assertEquals("102|0,101|1", buildKugouPlaylistTrackSortData(ordered))
        assertNull(buildKugouPlaylistTrackSortData(ordered.take(1).map { it.copy(fileId = null) }))
        assertNull(buildKugouPlaylistTrackSortData(ordered.take(1).map { it.copy(fileId = "0") }))
        assertNull(buildKugouPlaylistTrackSortData(emptyList()))
    }

    @Test
    fun detectsTrackOrderWriteFailureInNestedCodes() {
        assertTrue(isKugouTrackOrderWriteOk(JSONObject("""{"status":1,"data":{"total_ver":120}}""")))
        assertTrue(isKugouTrackOrderWriteOk(JSONObject("""{"error_code":0}""")))
        assertFalse(isKugouTrackOrderWriteOk(JSONObject("""{"status":0,"msg":"bad"}""")))
        assertFalse(isKugouTrackOrderWriteOk(JSONObject("""{"status":1,"data":[{"code":1},{"code":0}]}""")))
        assertFalse(isKugouTrackOrderWriteOk(JSONObject("""{"status":1,"data":{"code":1,"error_code":20010}}""")))
        assertFalse(isKugouTrackOrderWriteOk(null))
    }

    @Test
    fun parsesCreatedListIdFromAddResponse() {
        assertEquals("123", parseKugouCreatedListId(JSONObject("""{"status":1,"data":{"listid":123}}""")))
        assertEquals("456", parseKugouCreatedListId(JSONObject("""{"status":1,"data":{"list_id":"456"}}""")))
        assertEquals("789", parseKugouCreatedListId(JSONObject("""{"status":1,"listid":"789"}""")))
        assertNull(parseKugouCreatedListId(JSONObject("""{"status":1,"data":{"listid":"0"}}""")))
        assertNull(parseKugouCreatedListId(JSONObject("""{"status":0,"msg":"fail"}""")))
    }
}
