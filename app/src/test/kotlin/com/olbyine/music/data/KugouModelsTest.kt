package com.olbyine.music.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 酷狗模型解析（只用 org.json，不依赖 Android 框架类）。 */
class KugouModelsTest {
    @Test
    fun parsesSearchListWithSingersArray() {
        val json = JSONObject(
            """
            {"data":{"lists":[{
              "hash":"ABC123",
              "songname":"晴天",
              "Singers":[{"name":"周杰伦","id":1}],
              "album_name":"叶惠美",
              "time_length":269000,
              "album_audio_id":"12345",
              "sizable_cover":"http://img/{size}.jpg"
            }]}}
            """.trimIndent(),
        )

        val songs = KugouSong.parseSearch(json)

        assertEquals(1, songs.size)
        val song = songs.first()
        assertEquals("ABC123", song.hash)
        assertEquals("晴天", song.songName)
        assertEquals("周杰伦", song.artistName)
        assertEquals("叶惠美", song.albumName)
        // time_length 是毫秒：269000 > 10000 归一化成 269 秒
        assertEquals(269_000L, song.durationMs)
        assertEquals("12345", song.albumAudioId)
        assertEquals("http://img/400.jpg", song.coverUrl)
        assertTrue(song.isPlayable)
    }

    @Test
    fun fallsBackToNestedAudioInfoAndMergedName() {
        val json = JSONObject(
            """
            {"audio_info":{"hash":"HASH1","img":"http://a/{size}.jpg","duration":210000},
             "album_info":{"id":"77","album_name":"范特西"},
             "audio_name":"周杰伦 - 简单爱"}
            """.trimIndent(),
        )

        val song = KugouSong.fromJson(json)

        assertEquals("HASH1", song.hash)
        assertEquals("简单爱", song.songName)
        assertEquals("周杰伦", song.artistName)
        assertEquals("范特西", song.albumName)
        assertEquals("77", song.albumId)
        assertEquals(210_000L, song.durationMs)
        assertEquals("http://a/400.jpg", song.coverUrl)
    }

    @Test
    fun neverUsesAudioIdAsAlbumAudioId() {
        // /audio 的 audio_id 属于另一个 ID 域，误用会让 /song/url 解析到无关音源
        val song = KugouSong.fromJson(JSONObject("""{"hash":"H","audio_id":"999","MixSongID":"123"}"""))

        assertEquals("123", song.albumAudioId)
    }

    @Test
    fun dropsEntriesWithoutHash() {
        val json = JSONObject("""{"data":{"lists":[{"songname":"无 hash"},{"hash":"OK"}]}}""")

        val songs = KugouSong.parseSearch(json)

        assertEquals(1, songs.size)
        assertEquals("OK", songs.first().hash)
    }

    @Test
    fun trackIdUsesKgPrefix() {
        assertEquals("kg:ABC123", KugouSong.trackId("ABC123"))
    }

    @Test
    fun marksTrialWhenFailProcessNeedsPurchase() {
        val data = JSONObject("""{"url":["http://a.mp3"],"fileSize":9000000,"fail_process":["buy"],"quality":"flac"}""")

        val play = KugouPlayUrl.fromJson(data, "flac")

        assertEquals("http://a.mp3", play.url)
        assertTrue(play.isTrial)
        assertEquals("flac", play.quality)
    }

    @Test
    fun marksTrialWhenFileIsTooSmall() {
        val play = KugouPlayUrl.fromJson(JSONObject("""{"url":"http://a.mp3","fileSize":100000}"""), "128")

        assertTrue(play.isTrial)
        // 响应没回写音质时退回请求值
        assertEquals("128", play.quality)
    }

    @Test
    fun fullSongUrlIsNotTrial() {
        val play = KugouPlayUrl.fromJson(
            JSONObject("""{"url":["http://a.mp3"],"fileSize":9000000,"bitRate":320,"quality":"320"}"""),
            "128",
        )

        assertFalse(play.isTrial)
        assertEquals(320, play.bitRate)
        assertEquals("320", play.quality)
    }

    @Test
    fun missingUrlYieldsBlank() {
        val play = KugouPlayUrl.fromJson(JSONObject("""{"fileSize":9000000}"""), "128")

        assertEquals("", play.url)
    }

    @Test
    fun downgradeChainWalksDownToStandard() {
        assertEquals(listOf("viper_tape", "high", "flac", "320", "128"), KugouQuality.downgradeChain("viper_tape"))
        assertEquals(listOf("high", "flac", "320", "128"), KugouQuality.downgradeChain("hi-res"))
        assertEquals(listOf("flac", "320", "128"), KugouQuality.downgradeChain("flac"))
        assertEquals(listOf("320", "128"), KugouQuality.downgradeChain("320"))
        assertEquals(listOf("128"), KugouQuality.downgradeChain("128"))
        assertEquals(listOf("128"), KugouQuality.downgradeChain("unknown"))
    }

    @Test
    fun labelsFallBackToRawQuality() {
        assertEquals("无损音质", KugouQuality.labelOf("flac"))
        assertEquals("weird", KugouQuality.labelOf("weird"))
    }

    @Test
    fun blankSongFallsBackToPlaceholders() {
        val song = KugouSong(hash = "H", songName = "", artistName = "", albumName = "", durationMs = 0L)

        assertEquals("未知歌曲", song.title)
        assertEquals("未知艺术家", song.artist)
        assertEquals("未知专辑", song.album)
        assertNull(song.coverUrl)
    }

    // ==================== P1：登录 / 用户 / 歌单 / 排行 ====================

    @Test
    fun parsesQrCheckSuccessWithVipToken() {
        val check = KugouQrCheck.fromJson(
            JSONObject(
                """{"status":1,"error_code":0,"data":{"status":4,"token":"TOK","userid":"42","vip_token":"VIP"}}""",
            ),
        )

        assertTrue(check.isLoggedIn)
        assertEquals("TOK", check.token)
        assertEquals("42", check.userid)
        assertEquals("VIP", check.vipToken)
    }

    @Test
    fun parsesQrCheckTopLevelFallbackAndExhaustedStatus() {
        val top = KugouQrCheck.fromJson(JSONObject("""{"data":{"status":4},"token":"T","userid":"7"}"""))
        assertEquals("T", top.token)
        assertTrue(top.isLoggedIn)

        val scanned = KugouQrCheck.fromJson(JSONObject("""{"data":{"status":2}}"""))
        assertTrue(scanned.isScanned)
        assertFalse(scanned.isLoggedIn)

        val expired = KugouQrCheck.fromJson(JSONObject("""{"data":{"status":800}}"""))
        assertTrue(expired.isExpired)

        val missing = KugouQrCheck.fromJson(JSONObject("""{"data":{}}"""))
        assertEquals(-1, missing.status)
        assertFalse(missing.isExpired)
    }

    @Test
    fun classifiesTokenExpiryThreeWays() {
        assertEquals(true, KugouUserDetail.classifyTokenExpiry(JSONObject("""{"error_code":20017}""")))
        assertEquals(true, KugouUserDetail.classifyTokenExpiry(JSONObject("""{"status":2,"error_code":20018}""")))
        assertEquals(false, KugouUserDetail.classifyTokenExpiry(JSONObject("""{"status":1,"error_code":0,"data":{"nickname":"a"}}""")))
        assertNull(KugouUserDetail.classifyTokenExpiry(JSONObject("""{"status":0,"error_code":500}""")))
        assertNull(KugouUserDetail.classifyTokenExpiry(null))
    }

    @Test
    fun parsesUserDetailProfile() {
        val detail = KugouUserDetail.fromJson(
            JSONObject("""{"status":1,"data":{"userid":123,"nickname":"听歌的人","pic":"http://a/{size}.png","vip_type":6}}"""),
        )

        assertEquals("123", detail?.userid)
        assertEquals("听歌的人", detail?.nickname)
        assertEquals("http://a/400.png", detail?.avatarUrl)
        assertTrue(detail?.isVip == true)
    }

    @Test
    fun parsesUserPlaylistsAndSkipsCollectedAlbums() {
        val json = JSONObject(
            """
            {"status":1,"data":{"info":[
              {"specialid":"1","specialname":"我喜欢","songcount":12,"listid":"list-1","sizable_cover":"http://c/{size}.jpg","type":0,"source":0},
              {"specialid":"2","specialname":"收藏的歌单","songcount":3,"listid":"list-2","global_collection_id":"gid-2","type":1,"source":0},
              {"specialid":"3","specialname":"收藏的专辑","type":1,"source":2,"listid":"list-3"},
              {"specialid":"4","specialname":"","listid":"list-4"}
            ]}}
            """.trimIndent(),
        )

        val playlists = KugouPlaylistBrief.parseUserPlaylists(json)

        assertEquals(2, playlists.size)
        val mine = playlists.first()
        assertEquals("我喜欢", mine.name)
        assertEquals(12, mine.songCount)
        assertEquals("list-1", mine.listId)
        assertEquals("http://c/400.jpg", mine.coverUrl)
        assertFalse(mine.isCollected)
        assertTrue(playlists.last().isCollected)
    }

    @Test
    fun parsesRankList() {
        val json = JSONObject(
            """
            {"status":1,"data":{"info":[
              {"rankid":"8888","rankname":"TOP500","songcount":500,"imgurl":"http://r/{size}.png"},
              {"rankid":"","rankname":"bad"}
            ]}}
            """.trimIndent(),
        )

        val ranks = KugouRank.parseList(json)

        assertEquals(1, ranks.size)
        assertEquals("8888", ranks.first().id)
        assertEquals("TOP500", ranks.first().name)
        assertEquals("http://r/400.png", ranks.first().coverUrl)
        assertEquals(500, ranks.first().songCount)
    }

    @Test
    fun parsesSongsFromPlaylistAndRankLists() {
        val playlist = JSONObject(
            """{"data":{"info":[{"hash":"H1","songname":"A","album_audio_id":"9"}]}}""",
        )
        val daily = JSONObject(
            """{"data":{"song_list":[{"hash":"H2","songname":"B","Singers":[{"name":"S"}]}]}}""",
        )
        val rank = JSONObject(
            """{"data":{"songlist":[{"hash":"H3","audio_info":{"hash":"H3","img":"http://i/{size}.jpg"}}]}}""",
        )

        assertEquals(listOf("H1"), KugouSong.parseList(playlist, "info", "songs", "list", "tracks").map { it.hash })
        assertEquals("S", KugouSong.parseList(daily, "song_list", "songs", "list").first().artistName)
        val rankSong = KugouSong.parseList(rank, "songlist", "list").first()
        assertEquals("H3", rankSong.hash)
        assertEquals("http://i/400.jpg", rankSong.coverUrl)
    }

    @Test
    fun authorizationHeaderIncludesVipTokenOnlyWhenPresent() {
        val plain = KugouSession(userid = "42", token = "TOK")
        assertEquals("token=TOK;userid=42", plain.authorization)

        val vip = plain.copy(vipToken = "VIP")
        assertEquals("token=TOK;userid=42;vip_token=VIP", vip.authorization)

        // 未登录（无 userid）不带鉴权头
        assertNull(KugouSession().authorization)
        // 轻量状态 token="" 时视为已登录但不拼半截头
        assertNull(KugouSession(userid = "42", token = "").authorization)
    }

    // ==================== P1：手机号验证码登录 ====================

    @Test
    fun parsesPhoneLoginSuccess() {
        val result = KugouPhoneLoginResult.fromJson(
            JSONObject("""{"status":1,"error_code":0,"data":{"token":"TOK","userid":"42","vip_token":"VIP"}}"""),
        )

        assertEquals(KugouPhoneLoginResult.Outcome.SUCCESS, result.outcome)
        assertEquals("TOK", result.token)
        assertEquals("42", result.userid)
        assertEquals("VIP", result.vipToken)
        assertTrue(result.accounts.isEmpty())
    }

    @Test
    fun parsesPhoneLoginMultiAccountCandidates() {
        // 一个手机号绑定多账号：服务端包成 HTTP 502 + error_code=34175，body 带 data.info_list
        val result = KugouPhoneLoginResult.fromJson(
            JSONObject(
                """
                {"status":0,"error_code":34175,"error_msg":"该手机号绑定多个账号","data":{"info_list":[
                  {"userid":"1001","nickname":"主号","pic":"http://a/{size}.png"},
                  {"userid":"1002","user_name":"小号"},
                  {"userid":""},
                  {"userid":"1001","nickname":"重复"}
                ]}}
                """.trimIndent(),
            ),
        )

        assertEquals(KugouPhoneLoginResult.Outcome.NEED_CHOOSE, result.outcome)
        assertEquals(2, result.accounts.size)
        val first = result.accounts.first()
        assertEquals("1001", first.userid)
        assertEquals("主号", first.nickname)
        assertEquals("http://a/400.png", first.avatarUrl)
        assertEquals("1002", result.accounts.last().userid)
        assertEquals("小号", result.accounts.last().nickname)
        assertNull(result.accounts.last().avatarUrl)
    }

    @Test
    fun parsesPhoneLoginFailureMessage() {
        val wrongCode = KugouPhoneLoginResult.fromJson(
            JSONObject("""{"status":0,"error_code":34176,"error_msg":"验证码错误"}"""),
        )
        assertEquals(KugouPhoneLoginResult.Outcome.FAILED, wrongCode.outcome)
        assertEquals("验证码错误", wrongCode.errorMessage)

        // 无 error_msg 时回退 msg；msg 是 success/ok 时不当作错误提示
        val msgOnly = KugouPhoneLoginResult.fromJson(JSONObject("""{"status":0,"msg":"请求过于频繁"}"""))
        assertEquals("请求过于频繁", msgOnly.errorMessage)
        val successMsg = KugouPhoneLoginResult.fromJson(JSONObject("""{"status":0,"msg":"success"}"""))
        assertEquals("登录失败", successMsg.errorMessage)

        // 账号列表兼容 user_list / userId / name
        val alt = KugouPhoneLoginResult.fromJson(
            JSONObject("""{"status":0,"data":{"user_list":[{"userId":7,"name":"七"}]}}"""),
        )
        assertEquals(KugouPhoneLoginResult.Outcome.NEED_CHOOSE, alt.outcome)
        assertEquals("7", alt.accounts.first().userid)
        assertEquals("七", alt.accounts.first().nickname)
    }

    // ==================== P2：「我喜欢」收藏 ====================

    @Test
    fun identifiesFavoritesPlaylistByIsDefOrName() {
        val json = JSONObject(
            """
            {"data":{"info":[
              {"specialname":"我喜欢","listid":"100","songcount":12,"is_def":2},
              {"specialname":"通勤","listid":"101","songcount":3},
              {"name":"我喜欢","listid":"102"}
            ]}}
            """.trimIndent(),
        )
        // 注意：is_def=2 的原生「我喜欢」与同名歌单都识别为收藏歌单
        val lists = KugouPlaylistBrief.parseUserPlaylists(json)
        assertTrue(lists.first().isDefault)
        assertTrue(lists.first().isFavorites)
        assertFalse(lists[1].isFavorites)
        assertTrue(lists.last().isFavorites)
    }

    @Test
    fun parsesRecordFileIdFromPlaylistSongs() {
        val playlist = JSONObject(
            """{"data":{"info":[{"hash":"H1","fileid":98765,"songname":"A"}],"total":201}}""",
        )

        val songs = KugouSong.parseList(playlist, "info")

        assertEquals("98765", songs.first().fileId)
        assertNull(songs.first().let { KugouSong.fromJson(JSONObject("""{"hash":"H2"}""")).fileId })
    }

    @Test
    fun buildsTrackAddDataWithFourSegmentsAndSanitizedTitle() {
        val song = KugouSong(
            hash = "HASH1",
            songName = "A|B,C",
            artistName = "歌手",
            albumName = "专辑",
            durationMs = 0L,
            albumId = "77",
            albumAudioId = "12345",
        )

        assertEquals("A B C|HASH1|77|12345", buildKugouTrackAddData(song))

        // 专辑 / 音源 id 缺失或非数字时给 0（始终给全四段）
        val bare = song.copy(songName = "晴天", albumId = null, albumAudioId = "abc")
        assertEquals("晴天|HASH1|0|0", buildKugouTrackAddData(bare))
    }

    // ==================== P2：歌词走本地服务 ====================

    @Test
    fun parsesLocalLyricCandidatesFromTopLevelAndData() {
        val top = JSONObject(
            """{"candidates":[{"id":"101","accesskey":"abc123","duration":205000},{"id":"","accesskey":"x"},{"duration":1}]}""",
        )
        val wrapped = JSONObject(
            """{"data":{"candidates":[{"download_id":"202","key":"key2","duration":198000}]}}""",
        )

        val first = KugouLyricCandidate.parseList(top)
        val second = KugouLyricCandidate.parseList(wrapped)

        assertEquals(1, first.size)
        assertEquals("101", first.first().id)
        assertEquals("abc123", first.first().accesskey)
        assertEquals(205_000L, first.first().durationMs)
        assertEquals("202", second.first().id)
        assertEquals("key2", second.first().accesskey)
        assertTrue(KugouLyricCandidate.parseList(JSONObject("""{"candidates":"bad"}""")).isEmpty())
    }

    @Test
    fun parsesLocalLyricPayloadDecodeContentAndFallback() {
        val decoded = KugouLyricPayload.fromJson(
            JSONObject("""{"data":{"decodeContent":"[00:01.00]歌词","content":"ENCODED"}}"""),
        )
        assertEquals("[00:01.00]歌词", decoded.decodeContent)
        assertEquals("ENCODED", decoded.content)

        val flat = KugouLyricPayload.fromJson(JSONObject("""{"decodeContent":"[00:02.00]A"}"""))
        assertEquals("[00:01.00]歌词", decoded.decodeContent)
        assertEquals("[00:02.00]A", flat.decodeContent)
        assertNull(flat.content)
    }

    @Test
    fun playbackTrackerCountsOnlyAudibleTime() {
        var clock = 0L
        val tracker = KugouPlaybackTracker { clock }
        // 切歌瞬间仍在缓冲：只登记，不起表
        tracker.start("kg:h1", "100", playing = false)
        clock = 3_000L
        tracker.setPlaying(true)
        clock = 8_000L
        tracker.setPlaying(false)
        clock = 20_000L // 暂停 12s 不计
        tracker.setPlaying(true)
        clock = 25_000L
        val segment = tracker.end(KugouListenReporter.EndReason.COMPLETED)!!
        assertEquals("100", segment.mixsongid)
        assertEquals(10_000L, segment.durationMs)
        assertEquals(KugouListenReporter.EndReason.COMPLETED, segment.reason)
        // 结算后幂等，不会重复上报
        assertNull(tracker.end(KugouListenReporter.EndReason.SWITCHED))
    }

    @Test
    fun playbackTrackerSeekSettlesElapsedTime() {
        var clock = 0L
        val tracker = KugouPlaybackTracker { clock }
        tracker.start("kg:h2", "200", playing = true)
        clock = 5_000L
        tracker.onSeek() // 先把已播 5s 并入累计，再重新起表
        clock = 9_000L
        val segment = tracker.end(KugouListenReporter.EndReason.SWITCHED)!!
        assertEquals(9_000L, segment.durationMs)
        assertEquals("切换下一首", segment.reason.state)
    }

    @Test
    fun playbackTrackerDiscardDropsSegment() {
        var clock = 0L
        val tracker = KugouPlaybackTracker { clock }
        tracker.start("kg:h3", "300", playing = true)
        clock = 40_000L
        tracker.discard()
        assertNull(tracker.end(KugouListenReporter.EndReason.STOPPED))
        assertTrue(30_000L >= KugouListenReporter.MIN_REPORTABLE_MS)
    }

    @Test
    fun parsesKugouCommentsWithHotAndTopLevelFallback() {
        val json = JSONObject(
            """{"data":{"list":[{"commentid":"1","user_name":"A","content":"good","createtime":1700000000,"like_count":5,"reply_num":2}],"total":9,"childrenid":"cid","weight_list":{"list":[{"commentid":"2","username":"B","content":"hot","time":1700000000000,"likes":10}]}}}}""",
        )
        val list = KugouCommentList.fromJson(json)
        assertEquals(1, list.comments.size)
        assertEquals("1", list.comments.first().id)
        assertEquals(1700000000000L, list.comments.first().timeMs)
        assertEquals(5, list.comments.first().likes)
        assertEquals(1, list.hotComments.size)
        assertTrue(list.hotComments.first().isHot)
        assertEquals("cid", list.childrenId)
        assertEquals(9, list.total)
    }

    @Test
    fun parsesKugouCommentsTopLevelAndNormalizesAvatar() {
        val json = JSONObject(
            """{"comments":[{"id":"3","nickname":"C","content":"x"}],"hot_list":{"list":[{"commentid":"3","content":"x","user_pic":"//img/a.jpg"}]}}""",
        )
        val list = KugouCommentList.fromJson(json)
        // 热门列表里已出现的评论不再重复出现在最新列表
        assertTrue(list.comments.isEmpty())
        assertEquals(1, list.hotComments.size)
        assertEquals("https://img/a.jpg", list.hotComments.first().avatarUrl)
        assertTrue(KugouCommentList.fromJson(JSONObject("""{"data":{}}""")).comments.isEmpty())
    }

    // ==================== 歌单广场 / 分类 / 订阅 ====================

    @Test
    fun parsesPlaylistTags() {
        val json = JSONObject(
            """{"data":{"tags":[
              {"category_id":"1","category_name":"流行"},
              {"tag_id":"2","tag_name":"摇滚"},
              {"id":"3","name":"古风"}
            ]}}""",
        )
        val tags = KugouPlaylistBrief.parseTags(json)
        assertEquals(3, tags.size)
        assertEquals("1", tags[0].id)
        assertEquals("流行", tags[0].name)
        assertEquals("2", tags[1].id)
        assertEquals("摇滚", tags[1].name)
        assertEquals("3", tags[2].id)
        assertTrue(KugouPlaylistBrief.parseTags(JSONObject("""{"data":{}}""")).isEmpty())
    }

    @Test
    fun parsesPlaylistSquare() {
        val json = JSONObject(
            """{"data":{"has_next":1,"special_list":[
              {"specialid":"g1","specialname":"华语经典","nickname":"小编","playcount":"123456",
               "sizable_cover":"http://img/{size}.jpg","list_create_listid":"10","list_create_gid":"abc_0_1_10"},
              {"specialid":"g2","specialname":"深夜EMO","playcount":800,"imgurl":"http://img/b.jpg"}
            ]}}""",
        )
        val list = KugouPlaylistBrief.parseSquare(json)
        assertEquals(2, list.size)
        assertEquals("华语经典", list[0].name)
        assertEquals("小编", list[0].creator)
        assertEquals(123456L, list[0].playCount)
        assertEquals("http://img/400.jpg", list[0].coverUrl)
        assertEquals("abc_0_1_10", list[0].listCreateGid)
        assertEquals(800L, list[1].playCount)
    }

    @Test
    fun parsesSearchPlaylistsAndDeduplicates() {
        val json = JSONObject(
            """{"data":{"lists":[
              {"specialid":"1","name":"测试歌单A","list_create_gid":"g_0_1_1"},
              {"global_collection_id":"g_0_1_1","name":"同名重复"}
            ]}}""",
        )
        // 两条解析出的稳定标识相同（listCreateGid），应去重
        val list = KugouPlaylistBrief.parseSquare(json)
        assertEquals(1, list.size)
        assertEquals("测试歌单A", list.first().name)
    }

    @Test
    fun playlistBriefCollectKeyPrefersGid() {
        val brief = KugouPlaylistBrief(
            id = "fallback",
            name = "x",
            coverUrl = null,
            songCount = 0,
            globalCollectionId = "gid-1",
            listId = "list-1",
        )
        // keyOf 优先 listCreateGid → globalCollectionId → listId → id
        assertEquals("gid-1", KugouCollectedPlaylistStore.keyOf(brief))
        val withListId = brief.copy(listCreateGid = null, globalCollectionId = null)
        assertEquals("list-1", KugouCollectedPlaylistStore.keyOf(withListId))
    }

    @Test
    fun parsesUserPlaylistTotalVerAndSort() {
        val json = JSONObject(
            """{"data":{"total_ver":"77","info":[
              {"specialid":"1","name":"我的歌单","listid":"9","is_def":2,"sort":3,"total_ver":"77"}
            ]}}""",
        )
        val list = KugouPlaylistBrief.parseUserPlaylists(json)
        assertEquals(1, list.size)
        assertEquals("77", list.first().totalVer)
        assertEquals(3, list.first().sortId)
        assertTrue(list.first().isDefault)
        assertTrue(list.first().isFavorites)
    }

    @Test
    fun parsesKugouCommentReplyFieldsAndSplitsQuote() {
        val raw = JSONObject(
            """{"commentid":"c2","user_name":"回复者","content":"好的//@楼主:原评论内容","createtime":1700000000,
               "pid":"c1","special_child_id":"sp-9","tid":"c0"}""",
        )
        val comment = KugouComment.fromJson(raw)
        assertEquals("c1", comment.parentId)
        assertEquals("sp-9", comment.specialId)
        assertEquals("c0", comment.tid)
        val (body, quote) = splitKugouReplyQuote(comment.content)
        assertEquals("好的", body)
        assertEquals("楼主:原评论内容", quote)
        // 没有「用户名:」结构的 //@ 不当作引用
        assertEquals("见 //@某人", splitKugouReplyQuote("见 //@某人").first)
        // pid=0 表示直接回复楼主，不当作父级
        assertNull(KugouComment.fromJson(JSONObject("""{"commentid":"c3","pid":"0"}""")).parentId)
    }

    @Test
    fun parsesKugouCommentTimeFromDateTimeStringAndSeconds() {
        val fromText = KugouComment.fromJson(JSONObject("""{"commentid":"t1","content":"x","createtime":"2024-11-25 10:22:33"}"""))
        assertEquals(1732501353000L, fromText.timeMs)
        val fromSeconds = KugouComment.fromJson(JSONObject("""{"commentid":"t2","content":"x","addtime":1700000000}"""))
        assertEquals(1700000000_000L, fromSeconds.timeMs)
    }

    @Test
    fun parsesSimilarPlaylistsCollectionListAndDeduplicates() {
        val raw = JSONObject(
            """{"status":1,"data":[{"collection_list":[
                {"global_collection_id":"gid_1","collection_name":"相似一","flexible_cover":"http://x/{size}.jpg","heat":3456,"songs":[{"a":1},{"a":2}],"nickname":"用户A"},
                {"global_collection_id":"gid_1","collection_name":"重复项"},
                {"global_collection_id":"gid_2","collection_name":"<b>相似二</b>","song_count":7}
            ]}]}""",
        )
        val lists = KugouPlaylistBrief.parseSimilar(raw)
        assertEquals(2, lists.size)
        assertEquals("相似一", lists[0].name)
        assertEquals("用户A", lists[0].creator)
        assertEquals(2, lists[0].songCount)
        assertEquals(3456L, lists[0].playCount)
        assertEquals("http://x/400.jpg", lists[0].coverUrl)
        assertEquals("gid_1", lists[0].listCreateGid)
        assertEquals(0, lists[0].type)
        assertEquals("gid_2", lists[1].listCreateGid)
        assertEquals("相似二", lists[1].name)
        assertEquals(7, lists[1].songCount)
    }

    @Test
    fun parsesSimilarPlaylistsObjectDataAndSkipsMissingGid() {
        val raw = JSONObject(
            """{"status":1,"data":{"collection_list":[
                {"collection_name":"没有 gid"},
                {"gid":"gid_9","name":"对象包裹"}
            ]}}""",
        )
        val lists = KugouPlaylistBrief.parseSimilar(raw)
        assertEquals(1, lists.size)
        assertEquals("对象包裹", lists[0].name)
        assertEquals("gid_9", lists[0].globalCollectionId)
    }
}
