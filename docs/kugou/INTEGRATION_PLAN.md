# 酷狗服务嵌入方案（移植 md3Music kugou_api_server）

> 状态：已评审，决策见 §8。可按 §6 分阶段实施。
> 另见歌单体系移植方案：`docs/kugou/PLAYLIST_PORTING_PLAN.md`（P0 已完成：分类广场 / 歌单搜索 / 详情 hero / 订阅，2026-12-16）。
> 进度（2026-12-16）：**P0、P1 与 P2 前五项（「我喜欢」收藏、歌词走本地服务、播放上报、下载、歌曲评论）已完成**（原生桥接、服务管理、客户端、`kg://` 播放、搜索 / 推荐 / 排行 / 我的四 tab、扫码与手机号登录 + 加密存储、歌单 / 榜单详情、设置页服务状态与重启、诊断日志、许可文件；收藏支持列表红心与播放页红心、乐观更新与回滚、`fileid` 反查；歌词由本地服务 `/search/lyric` → `/lyric?fmt=krc&decode=1` 提供 KRC 逐字，失败回落直连；播放上报按真实出声时长发送 start/end，暂停与拖动扣除、15s 门槛、切号丢弃、设置页可关；下载复用通用 MediaStore / 标签链路，支持音质选择与断点续传；评论支持热门 / 最新列表、分页与登录后发送）；`assembleDebug` 与 `KugouModelsTest`（33 例）通过；一加 15 真机已验证手机号登录。P2 其余项（MV、多账号、一起听）暂不做。另：歌单体系移植（见 `PLAYLIST_PORTING_PLAN.md`）的 P0 / P1 与 P2 的相似歌单、封面连贯过渡动画已完成；收藏专辑 / 最近播放按需。
> 上游来源：`/Users/suxin/Dev/Android/md3Music`（AGPL-3.0，与本项目一致）

## 1. 目标

把 md3Music 的**嵌入式酷狗本地 API 服务**（Rust `tiny_http`，编译为 `libkugou_server.so`）搬进 Olbyine，新增一个「酷狗」在线音源，与现有网易云 / 洛雪（酷我）/ SoundCloud / Navidrome / WebDAV 并列，并且：

- 共用同一个播放队列、同一套 `Track` 模型、同一套歌词 / 封面 / 下载 / 诊断 / 设置体系；
- 不破坏任何现有音源的解析路径（`ncm://`、`kw://`、`sc://`、`nd:`）；
- 不引入新的架构范式（沿用本项目「Application 装配 + OkHttp + org.json + Compose」的风格）。

非目标（首期不做）：评论、MV / 弹幕、长音频、云盘、蝰蛇音效、一起听房间、AI 推荐等 md3Music 侧的全量功能（对应 Dart 侧约 1.3 万行代码），避免一次性移植带来的维护负担。

## 2. 现状调研结论

### 2.1 md3Music 侧（要移植的东西）

| 项 | 事实 |
| --- | --- |
| 服务实现 | `kugou_api_server/rust/`，`crate-type = ["cdylib","rlib"]`，`tiny_http`（vendored patch）+ `ureq` + `rustls` + `aes/rsa/md-5/sha` + `qrcode` + `realfft` |
| 模块规模 | `src/modules/` 约 50 个文件、150+ 路由（登录、搜索、播放地址、歌单、排行、评论、一起听、听书……） |
| 对外接口 | 纯 C FFI：`start_server(port, data_dir)` / `stop_server()` / `is_server_running()` / `get_server_port()`；另有频谱 FFI（`spectrum_*`）与 **JNI 符号 `Java_com_md3music_md3music_KugouApiService_*`（包名绑定）** |
| 监听 | `127.0.0.1`，port=0 时在 10000–60000 随机，冲突则 1s 后重试，最多 10 次；`data_dir` 持久化 `device_info.json`（dfid / mid 跨重启稳定） |
| 缓存 | 服务端 2 分钟 apicache，**缓存 key 不含 token**；已登录请求必须带 `x-apicache-bypass: 1` + `Cache-Control: no-cache`，否则切账号会串号 |
| 鉴权 | 客户端在 `Authorization` 头写 `token=…;userid=…[;vip_token=…]`（服务端按 `;` 切成 cookie 对象），`dfid` 走 query；`/images` 路径**不能**带鉴权 |
| 播放地址 | `/song/url`（`hash` + `quality` + `album_id` / `album_audio_id` / `ppage_id`）；有 `vip_token` 时先走 `/song/url/new`（→ 上游 `/v6/priv_url`），失败回落 `/song/url`；需要**降级链 + 试听（free_part）判定 + errcode 20028 二次验证**处理 |
| 音质档位 | `128` / `320` / `flac` / `high`(Hi-Res) / `hi-res` / `viper_tape`（蝰蛇母带） |
| 登录 | `/login/qr/key` → `/login/qr/create?key=…&qrimg=true` → 轮询 `/login/qr/check`；备选手机号验证码（`/captcha/sent` + `/login/cellphone`，多账号时服务端返回 502 但 body 带 `data.info_list`）、微信 / QQ 扫码；`/register/dev` 取 dfid；`/login/token` 刷新 |
| 客户端规模 | Dart `kugou_api_client.dart` 5842 行 + `kugou_models.dart` 4049 行 + `kugou_provider.dart` 3548 行 |
| 产物 | `android/app/src/main/jniLibs/{arm64-v8a,armeabi-v7a,x86,x86_64}/libkugou_server.so`，4.9MB / 3.3MB / 5.1MB / 5.8MB；`build_android.sh` 用 NDK 28.2 交叉编译 |
| 许可 | 仓库 LICENSE 为 AGPL-3.0（与本项目相同）；`DISCLAIMER.md` 声明非官方、仅个人学习用途 |

### 2.2 Olbyine 侧（要对接的东西）

- **无 DI 框架**：服务在 `OlbyineApplication` 里 `lateinit` / `by lazy` 装配；客户端统一 `OkHttp + org.json + suspend + withContext(Dispatchers.IO)`（见 `KuwoClient`、`SoundCloudClient`、`NeteaseClient`）。
- **音源接入四件套**：
  1. `data/<Source>Client.kt`；
  2. `MainViewModel` 里的 `<Source>UiState` + 动作（`searchKuwo` / `openKuwoPlaylist` / `playKuwo`…）；
  3. `ui/<Source>Ui.kt`（`KuwoScreen` / `SoundCloudScreen` / `NavidromeScreen`）；
  4. `ui/OlbyineApp.kt` 的 `streamingProvider` 分支（顺序表 `listOf("netease","kuwo","soundcloud","navidrome")`）+ `ui/TabletUi.kt` 侧栏 + `SettingsRepository.startStreamingProvider`。
- **播放解析**：`playback/PlaybackService.kt` 的 `dataSourceFactory()` 用 `ResolvingDataSource` 按 scheme 分派（`sc` / `kw` / `ncm`），**同步阻塞**取 URL（内部 `runBlocking`）；音质取 `settings.<source>QualityWifi/Mobile` + `NetworkState.onCellular()`。
- **Track 模型**：`data/Models.kt`，`isOnline` 由 uri scheme 决定；`id` 前缀 `kw:` / `ncm:` / `nd:`；队列持久化在 `MainViewModel.encodeQueue/decodeQueue`（**只存 id + uri**，所以播放所需的关键参数必须落在 uri 里）。
- **本地库过滤点**：`MusicLibraryRepository` 第 503 / 699 / 1261 行按 scheme 排除在线曲目。
- **歌词**：`LyricsSearchSource` 已有 `KUGOU`，当前直连 `mobilecdn.kugou.com` / `lyrics.kugou.com`（`OnlineLyricsRepository.kugouSearch`）。
- **凭据**：`NeteaseClient` 用普通 `SharedPreferences("netease_account")`。
- **原生现状**：`app/src/main/cpp/CMakeLists.txt` 只有 `olbyineusb`；**没有 jniLibs**；`abiFilters 'arm64-v8a','armeabi-v7a'`；`ndkVersion 26.3.11579264`；`usesCleartextTraffic="true"`（本地 http 可用）；`packaging.jniLibs.useLegacyPackaging = true`。

## 3. 总体架构

```
┌─────────────────────────── UI 层 ───────────────────────────┐
│ ui/KugouUi.kt（搜索 / 推荐 / 排行 / 我的）                    │
│ MainViewModel.KugouUiState + 动作   OlbyineApp/TabletUi 入口  │
└───────────────┬──────────────────────────┬──────────────────┘
                │                          │
┌───────────────▼───────────┐   ┌──────────▼──────────────────┐
│ data/KugouClient.kt       │   │ playback/PlaybackService.kt  │
│  - 端点封装 / JSON 解析     │   │  ResolvingDataSource: kg://  │
│  - 鉴权头 / 缓存绕过        │   │  → playUrl(hash, aid, q)     │
│ data/KugouAuth.kt 凭据     │   └──────────┬──────────────────┘
└───────────────┬───────────┘              │
                │ http://127.0.0.1:<随机端口>│
┌───────────────▼───────────────────────────▼──────────────────┐
│ data/KugouServerManager.kt（生命周期 / 就绪探测 / 退避重连）   │
└───────────────┬──────────────────────────────────────────────┘
                │ JNI
┌───────────────▼──────────────────────────────────────────────┐
│ libkugoubridge.so（app/src/main/cpp/kugou_bridge.c，dlopen）  │
└───────────────┬──────────────────────────────────────────────┘
                │ dlsym: start_server / stop_server / is_server_running
┌───────────────▼──────────────────────────────────────────────┐
│ libkugou_server.so（vendored，md3Music Rust 产物，未改源码）   │
└──────────────────────────────────────────────────────────────┘
```

## 4. 详细设计

### 4.1 原生层：如何把 .so 嵌进来

**已确认方案 A：预编译 .so + C 桥接（不改 Rust 源码）**

- 产物落位：`app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libkugou_server.so`（只取本项目 `abiFilters` 覆盖的两个 ABI）。
- 桥接层：新增 `app/src/main/cpp/kugou_bridge.c`，`dlopen` + `dlsym` 调用纯 C 符号，再以本项目包名导出 JNI：

```c
// 伪代码骨架
static void *g_handle;
static int (*fn_start)(int, const char *);
static void (*fn_stop)(void);
static int (*fn_running)(void);

JNIEXPORT jint JNICALL
Java_com_olbyine_music_data_KugouNative_nativeStart(JNIEnv *env, jclass, jint port, jstring dir);
JNIEXPORT jboolean JNICALL
Java_com_olbyine_music_data_KugouNative_nativeIsRunning(JNIEnv *, jclass);
JNIEXPORT void JNICALL
Java_com_olbyine_music_data_KugouNative_nativeStop(JNIEnv *, jclass);
```

  - `dlopen` 传**绝对路径**（`context.applicationInfo.nativeLibraryDir + "/libkugou_server.so"`），避免 Android linker namespace 下按库名找不到。
  - `CMakeLists.txt` 追加 `add_library(kugoubridge SHARED kugou_bridge.c)` 并链接 `dl`、`log`。
- 好处：md3Music 升级时**直接替换 .so 即可**，不需要 rebase Rust 改动；Rust 侧 `Java_com_md3music_*` 符号保留但不使用，无害。
- Kotlin 侧：

```kotlin
object KugouNative {
    @JvmStatic external fun nativeStart(port: Int, dataDir: String): Int
    @JvmStatic external fun nativeIsRunning(): Boolean
    @JvmStatic external fun nativeStop()
}
```
  加载失败必须捕获 `UnsatisfiedLinkError`，不得让类加载崩溃；ProGuard 需保留该类。

**备选方案 B（已否决）**：改 Rust 源码新增 `Java_com_olbyine_music_*` 导出——需要改源码 + 交叉编译 + 上游同步 rebase；仅在未来必须改 Rust 逻辑时才重新考虑。

**源码与重建（已确认：vendored 进仓库）**：

- `third_party/kugou_api_server/rust/`（含 `vendor/tiny_http`、`Cargo.lock`）整目录 vendored，用于审计与重建，**不参与 Gradle 构建**；
- `scripts/build_kugou_server.sh`：由 md3Music 的 `build_android.sh` 改造——`--out` 指向本项目 `app/src/main/jniLibs`、只编 `aarch64-linux-android` + `armv7-linux-androideabi`、NDK 用本项目的 `26.3.11579264`；
- 记录 md3Music 的 commit / .so 的构建时间与 sha256，写进 `THIRD_PARTY_NOTICES.md`。

**体积影响**：两 ABI 合计约 +8.2MB（未压缩）。若后续要压体积，可评估只保留 arm64-v8a。

**不接入**：Rust 里的频谱 FFI（`spectrum_*`）——本项目已有 `AveeSpectrum` 自有实现。

### 4.2 服务生命周期：`data/KugouServerManager.kt`

- 单例，`OlbyineApplication.onCreate`（**在 `getProcessName() != packageName` 判断之后**）按需启动；建议**懒启动**：首次进入酷狗页或首次解析 `kg://` 时才 `start()`，避免无谓占用端口与线程。
- 状态：`StateFlow<KugouServerState>` = `Stopped | Starting | Ready(port) | Failed(reason)`。
- 启动流程：`nativeStart(0, filesDir)`（`Dispatchers.IO`）→ 拿到 port → Socket 连 `127.0.0.1:port` 探测就绪（200ms 轮询，上限 30s）→ `Ready` → 触发 `registerDev` 拿 dfid。
- 并发控制：`Mutex` 串行化 start/stop/restart；并发 `start()` 合并为同一个 `Deferred`；`restart()` = stop + start。
- 失败退避重连：2s / 5s / 15s / 30s；客户端遇到**连接类错误**时回调 `onUnavailable()` 触发重连（4xx/5xx 属业务错误，不触发）。
- 停止：`onTerminate` / 应用退出时 `nativeStop()`（会 join listener 线程，**禁止在主线程调用**）。
- 端口暴露：`KugouServerManager.baseUrl`（`http://127.0.0.1:<port>`）；未就绪时请求快速失败，不打到旧端口。
- 日志：走 `diagnostics/DiagnosticLogs`，记录 dlopen / start / ready / port / 重连。

### 4.3 客户端：`data/KugouClient.kt`（+ `KugouModels.kt`、`KugouAuth.kt`）

沿用 `KuwoClient` 风格（OkHttp + org.json + suspend），关键差异是**动态 baseUrl + 就绪门禁 + 鉴权头**：

```kotlin
private suspend fun get(
    path: String,
    params: Map<String, String> = emptyMap(),
    noCache: Boolean = false,
    allowNonOk: Boolean = false,
): JSONObject?
```

- 前置：`KugouServerManager.awaitReady(timeout = 8s)`，未就绪抛「本地音乐服务尚未就绪」。
- 请求头：`Accept: application/json`；已登录时 `Authorization: "token=…;userid=…[;vip_token=…]"` + `x-apicache-bypass: 1` + `Cache-Control: no-cache`；**`/images` 路径不带鉴权、不带 dfid**。
- `dfid` 注入 query（`/images` 除外）；`noCache = true` 时额外加 `t=<epochMillis>`。
- 错误分类：连接类错误 → `KugouServerManager.onUnavailable()`；非 200 → 业务错误；`allowNonOk = true` 用于 `/login/cellphone`（多账号 502 但 body 有 `data.info_list`）。

**首期端点清单（P0/P1）**

| 分类 | 端点 |
| --- | --- |
| 设备 | `/register/dev`、`/server/now` |
| 搜索 | `/search`（`type=song/album/artist/special`）、`/search/hot`、`/search/suggest`、`/search/complex` |
| 播放 | `/song/url`、`/song/url/new`、`/audio`（详情） |
| 歌词 | `/search/lyric`、`/lyric`（P2） |
| 推荐 / 排行 | `/recommend/songs`、`/everyday/recommend`、`/home/discover`、`/rank/list`、`/rank/audio`、`/top/song`、`/top/playlist` |
| 歌单 | `/playlist/detail`、`/playlist/track/all`、`/playlist/track/all/new`、`/playlist/tracks/add`、`/playlist/tracks/del` |
| 用户 | `/user/detail`、`/user/vip/detail`、`/user/playlist`、`/user/history`、`/user/listen/report`（P2） |
| 登录 | `/login/qr/key`、`/login/qr/create`、`/login/qr/check`、`/captcha/sent`、`/login/cellphone`、`/login/token` |

**模型**（`KugouModels.kt`，只保留需要的字段）：

- `KugouSong(hash, albumAudioId, albumId, songName, artistName, albumName, durationSec, artworkUrl, privilege, …)`
- `KugouPlayUrl(url, fileSize, bitRate, quality, isTrial)`
- `KugouPlaylistBrief`、`KugouRank`、`KugouUser`、`KugouQrKey/QrCreate/QrCheck`

### 4.4 Track 映射与 URI 设计（兼容关键点）

- `Track.id = "kg:<hash>"`；`uri = "kg://song/<hash>?aid=<albumAudioId>&alb=<albumId>"`（`aid` / `alb` 可缺省）。
  - **hash 必须落在 uri 里**：队列持久化（`encodeQueue`）只存 `id` + `uri`，重启后要能还原播放。
  - hash 放 **path 段**（与 `kw://song/<id>`、`ncm://song/<id>` 一致），避免 host 段大小写被规范化。
- `KugouSong.toTrack()` 与 `KuwoSong.toTrack()` 同构：`artworkUrl = 封面`，`durationMs`，其余字段留空。
- **必须同步修改的兼容点**：
  - `data/Models.kt` → `Track.isOnline` 增加 `uri.startsWith("kg://")`；
  - `data/MusicLibraryRepository.kt` 第 503 / 699 / 1261 行的 scheme 过滤补 `kg://`（否则在线曲目会被当本地文件扫描 / 回填标签 / 修乱码）；
  - `data/LxTrackRouting.kt` **不动**（酷狗收藏走服务端，不落本地 `favoriteId`）；
  - `Models.kt` 的 `neteaseSongIdOf` **不动**。
- 酷狗曲目**不写入本地曲库表**（与 `sc://` / `nd:` 一致），只进播放队列。

### 4.5 播放接入：`playback/PlaybackService.kt`

在 `dataSourceFactory()` 的 `ResolvingDataSource` 中新增 `kg` 分支（放在 `sc` / `kw` 之后，`ncm` 之前；**不改变其它分支与默认路径**）：

```kotlin
if (spec.uri.scheme == "kg") {
    val hash = spec.uri.lastPathSegment ?: throw IOException("无效的酷狗歌曲")
    val url = try {
        runBlocking { app.kugou.playUrl(hash, aid = spec.uri.getQueryParameter("aid"), albumId = spec.uri.getQueryParameter("alb"), quality = spec.uri.getQueryParameter("q") ?: kugouStreamQuality()) }
    } catch (error: Exception) {
        throw IOException(error.message ?: "酷狗无法播放这首歌", error)
    }
    return@Factory spec.withUri(Uri.parse(url))
}
```

**地址解析策略**（移植 Dart `getSongUrl` / `getSongUrlWithFallback` 的要点）：

1. 有 `vip_token` 先 `/song/url/new`，失败回落 `/song/url`；
2. 按 `downgradeChain(quality)` 依次尝试，**跳过空 URL 与 `isTrial` 结果**（试听结果不能短路降级链）；
3. 非标准音质失败时降级到 `128` 再试一次；
4. `errcode == 20028` → 抛「需要二次验证」（P0 只提示，不做验证流程）；
5. 全部失败 → 试听兜底 → 抛 `IOException("酷狗无法播放这首歌")`；
6. 整体预算 45s，避免 ExoPlayer 长时间挂起。

**音质设置**：`SettingsRepository` 新增 `kugouQualityWifi` / `kugouQualityMobile`（默认 wifi = `flac`，移动 = `128`），取值 `128 / 320 / flac / high / hi-res / viper_tape`；`ui/QualityUi.kt` 增加酷狗分组；移动网络判断复用 `NetworkState.onCellular()`。

### 4.6 歌词

- **默认保持现状**：`LyricsSearchSource.KUGOU` 继续走 `mobilecdn.kugou.com` / `lyrics.kugou.com`，行为不变、UI 不变。
- **P2 增强**：本地服务优先（`/search/lyric` → `/lyric`，酷狗 KRC 逐字），失败回落现有实现；解析复用现有 `LyricsParser` / `QrcDecrypter` / `wordLyrics` 字段。

### 4.7 账号与登录：`data/KugouAuth.kt`

- 存储：`SharedPreferences("kugou_account")`：`kugou_current_userid`、`kugou_userid_<uid>`、账号列表 JSON（非机密，用于定位与展示账号）。
- **token / vip_token 用 `EncryptedSharedPreferences`（已确认）**：新增依赖 `androidx.security:security-crypto`；主密钥创建失败（部分设备 `KeyStoreException`）时必须降级到普通 prefs 并记一条诊断日志，不能因此崩溃或让登录不可用。
- 备份：`BackupRepository` 明确**不导出**酷狗 token / vip_token。
- 登录 UI：复用 `ui/OnlineUi.kt` 的二维码组件（`qrBitmap` + zxing）；流程 `key → create(qrimg=true) → 轮询 check（2s 间隔，120s 超时）→ 写 token/userid/vip_token → /user/detail 拉昵称头像`。
- 备选：手机号验证码（`/captcha/sent` + `/login/cellphone`，注意 502 多账号 body）。
- 账号过期：接口返回登录失效 → 标记 expired → UI 提示重新登录（对应 md3Music 的 `kugou_account_expired_dialog`）。
- 多账号切换：P2。

### 4.8 UI 接入

- `MainViewModel`：新增 `KugouUiState`（query / searching / results / hot / playlists / ranks / collection / loading / message / 登录态）+ 动作 `searchKugou` / `loadKugouExplore` / `openKugouPlaylist` / `closeKugouCollection` / `playKugou(songs, index, shuffle)`（照 `playKuwo` 写）。
- `ui/KugouUi.kt`：`KugouScreen`，四个 tab（搜索 / 推荐 / 排行 / 我的），与 `KuwoUi.kt` 同构（列表、封面、播放全部、加入队列）。
- `ui/OlbyineApp.kt`：`streamingProvider` 增加 `"kugou"` 分支与顺序表项、来源菜单加「酷狗」；`setStartStreamingProvider` 支持 `"kugou"`。
- `ui/TabletUi.kt`：侧栏 / rail 增加「酷狗」项。
- `ui/SettingsUi.kt`：音源设置里显示本地服务状态（运行中 / 端口 / 「重启服务」按钮），对应 md3Music 的 `restart()`。

### 4.9 回归与兼容清单

- 现有 `ncm://` / `kw://` / `sc://` / `nd:` 解析路径不变（新增分支不影响默认 `return@Factory spec`）。
- 队列 / 播放记忆：靠 uri 里的 hash 还原，重启后可直接播放。
- 收藏：酷狗走服务端「我喜欢」，不写本地 `favorite`。
- 下载：P2（复用 `NeteaseDownloader` + `AudioTagWriter` 思路）。
- 一起听 / TV / 桌面歌词：基于 `Track` 与 `PlaybackState`，无需改动。
- 备份：`BackupRepository` 需确认不导出酷狗 token；新增设置键纳入备份白名单。
- 单测：`app/src/test/kotlin/...` 新增 `KugouClient` JSON 解析测试（样本）与 `kg://` URI 解析测试。

### 4.10 诊断、许可与合规

- `diagnostics/DiagnosticLogs`：服务启动 / 端口 / 失败 / 重连、请求失败分类。
- `THIRD_PARTY_NOTICES.md` 新增条目：kugou_api_server（md3Music 仓库 + commit、AGPL-3.0、vendored `tiny_http` Apache-2.0/MIT、**本项目未修改 Rust 源码，仅新增 C 桥接层**）；`licenses/` 放 md3Music LICENSE 与 tiny_http LICENSE。
- `README.md`「在线音源」新增酷狗条目；参考 md3Music `DISCLAIMER.md` 补「非官方、仅个人学习用途」声明。

## 5. 改动文件清单

**新增**

- `app/src/main/jniLibs/{arm64-v8a,armeabi-v7a}/libkugou_server.so`
- `app/src/main/cpp/kugou_bridge.c`
- `app/src/main/kotlin/com/olbyine/music/data/KugouNative.kt`
- `app/src/main/kotlin/com/olbyine/music/data/KugouServerManager.kt`
- `app/src/main/kotlin/com/olbyine/music/data/KugouClient.kt`
- `app/src/main/kotlin/com/olbyine/music/data/KugouModels.kt`
- `app/src/main/kotlin/com/olbyine/music/data/KugouAuth.kt`
- `app/src/main/kotlin/com/olbyine/music/ui/KugouUi.kt`
- `scripts/build_kugou_server.sh`
- `third_party/kugou_api_server/rust/**`（源码，可选）
- `app/src/test/kotlin/com/olbyine/music/data/KugouClientTest.kt`

**修改**

- `app/build.gradle`（新增 `androidx.security:security-crypto`；确认 `jniLibs` 打包与 `abiFilters`）
- `app/src/main/cpp/CMakeLists.txt`（加 `kugoubridge`）
- `app/src/main/kotlin/com/olbyine/music/OlbyineApplication.kt`（装配 + 生命周期）
- `app/src/main/kotlin/com/olbyine/music/data/Models.kt`（`isOnline`）
- `app/src/main/kotlin/com/olbyine/music/data/MusicLibraryRepository.kt`（3 处 scheme 过滤）
- `app/src/main/kotlin/com/olbyine/music/data/SettingsRepository.kt`（音质键）
- `app/src/main/kotlin/com/olbyine/music/playback/PlaybackService.kt`（`kg://` 分支）
- `app/src/main/kotlin/com/olbyine/music/MainViewModel.kt`（`KugouUiState` + 动作）
- `app/src/main/kotlin/com/olbyine/music/ui/OlbyineApp.kt`、`ui/TabletUi.kt`、`ui/SettingsUi.kt`、`ui/QualityUi.kt`
- `app/proguard-rules.pro`（保留 `KugouNative`）
- `THIRD_PARTY_NOTICES.md`、`README.md`

## 6. 分阶段实施

### P0 — 骨架：服务能起、能搜、能播

1. vendored `.so` + `kugou_bridge.c` + `KugouNative` + `KugouServerManager`；冒烟：启动 / 拿到端口 / 探测就绪 / 停止。
2. `KugouClient` 最小集（`/register/dev`、`/search`、`/song/url`）+ 模型 + `toTrack()` + `kg://` 播放解析 + 音质设置。
3. `KugouUi` 搜索页 + provider 入口（OlbyineApp / TabletUi）。

**验收**：搜索一首歌 → 点击播放 → 出声；现有网易云 / 洛雪 / SoundCloud / Navidrome 回归无异常；冷启动与杀进程后重开不崩。

### P1 — 完整音源

4. 扫码登录 + 凭据存储 + 我的歌单 / 收藏 + 每日推荐 / 排行榜 / 歌单详情。
5. 音质降级链、试听判定、45s 预算、错误提示。
6. 设置页服务状态与重启、诊断日志、ProGuard 与许可文件。

**验收**：登录后能看 / 播自己的歌单；VIP 与非 VIP 账号都能播（VIP 走 `/song/url/new`）；弱网与未登录场景提示明确。

> 实施记录（2026-12-16，已完成）：`KugouAuth`（token / vip_token 走 `EncryptedSharedPreferences`，失败降级普通 prefs + 警告日志；账号列表与 userid 存普通 prefs）、`KugouClient` 重写（45s 预算、`resolvePlayUrl` 降级链跳过试听、`free_part=1` 兜底、20028 二次验证提示、20017/20018 过期标记、已登录自动 `x-apicache-bypass` + `no-cache`）、扫码登录（`/login/qr/key` → `/create` → 每 2s 轮询 `/check`，120s 超时）与手机号验证码登录（`/captcha/sent` 60s 倒计时 + `/login/cellphone`，兼容 HTTP 502 + `error_code=34175` 多账号 `data.info_list` 候选选择后带 `userid` 二次登录）；`KugouUi` 四 tab（搜索 / 推荐 / 排行 / 我的）+ 登录对话框 + 歌单 / 榜单详情页；`SettingsUi` 新增「酷狗音乐」分组（账号、Wi-Fi / 移动音质、本地服务状态与点击重启、免责声明）；`DiagnosticEvent.KUGOU_SERVER_STATE`；`licenses/` 补 AGPL-3.0 与 tiny_http 双许可，`THIRD_PARTY_NOTICES.md` / `README.md` 补条目；`BackupRepository` 排除 `kugou_account*`。测试：`KugouModelsTest` 20/20 通过（QR 解析、过期三态、用户详情、歌单过滤、榜单、Authorization 头）。

### P2 — 增强（按需）

7. 歌词走本地服务（KRC 逐字，已完成）；8. 下载（已完成）；9. 播放上报（已完成）；10. 评论（已完成，含歌单评论）/ MV（暂不做）；11. 多账号（暂不做）；12. 评估与「一起听」的关系（暂不做）。

> 实施记录（2026-12-16）：**歌词走本地服务已完成**。`KugouClient` 新增 `searchLyrics`（`/search/lyric`，`man=yes`，支持 hash / keywords / duration 精确搜索）与 `fetchLyric`（`/lyric?fmt=krc&decode=1`，服务端解密写入 `decodeContent`）；`KugouModels` 新增 `KugouLyricCandidate` / `KugouLyricPayload` 解析（兼容顶层与 `data` 包裹）；`OnlineLyricsRepository` 注入本地服务客户端，`kugouSearch` 优先本地候选、失败自动回落原直连实现，`kugouLyricsByHash` 供播放中 `kg:` 曲目按 hash 精确取词；`LyricsQuery` 增加 `hash` 字段（`kg:` 曲目由 `prepare` 写入）；`LyricsHub` 为 `kg:` id 增加专用分支，按 hash 取本地歌词并缓存；`decodeLocalKrc` 处理明文 KRC、未解密 `krc1` 与 LRC 三种响应。测试：`KugouModelsTest` 28/28 通过（新增本地歌词候选解析与响应解析 2 例）。

> 实施记录（2026-12-16）：**下载与歌曲评论已完成**。下载：`NeteaseDownloader` 抽出通用 `DownloadTrackMeta` 入口（网易云与酷狗共用 MediaStore / AudioTagWriter / 封面写入），新增 `KugouDownloader`（`playUrl` 解析非试听直链 → 通用下载，按 `{size}` 归一化封面）；`MainViewModel` 维护 `kugouDownloads`（暂停 / 继续 / 取消、通知进度、写入 `DownloadRecord`），酷狗歌曲行下载按钮弹出 `KugouQuality.QUALITIES` 音质菜单，下载管理页同步显示酷狗进度。评论：`KugouComment` / `KugouCommentList` 解析（热门 / 歌手评论去重、秒 / 毫秒时间、头像归一），`KugouClient.comments`（`/comment/music`）与 `sendComment`（`/comment/music/send`，仅传 mixsongid + content，服务端反查 special_id，不重试）；新增 `KugouCommentPage`（热门 + 最新、分页、登录后发送）；播放页评论入口挂在歌曲行。测试：`KugouModelsTest` 33/33（新增评论解析 2 例）。

> 实施记录（2026-12-16）：**播放上报已完成**。`KugouClient.reportListenEvent` 走 `/user/listen/report`（`timestamp` + `noCache` 绕过 apicache，失败静默、不重试）；新增 `KugouListenReporter` 与纯逻辑 `KugouPlaybackTracker`：切歌先结算前一首 `end` 再发新 `start`，`duration` 只累计真正出声的墙钟时间（暂停停表、seek 先结算再起表），低于 15s 不发 end，账号切换 / 退出 / 关闭开关时丢弃当前段；`mixsongid` 取 `kg://...?aid=`。`PlaybackService` 在 media item transition / isPlaying / seek / STATE_ENDED 挂钩；`UserSettings.kugouListenReport` 默认开启，设置页「听歌数据云同步」可关；`app.kugouListenReporter` 懒装配。测试：`KugouModelsTest` 31/31（新增计时器 3 例）。

> 实施记录（2026-12-16）：**「我喜欢」收藏已完成**。`KugouClient` 新增 `favoritePlaylist`（按名称「我喜欢」或 `is_def==2` 识别）、`favoriteSongs`（按 `listid` 分页最多 1000 首，回落 `global_collection_id`）、`addFavoriteSong`（`/playlist/tracks/add`，`data = 歌名|hash|albumId|album_audio_id`，歌名清洗分隔符）、`removeFavoriteSong`（`/playlist/tracks/del`，只认歌单记录 `fileid`）、`lookupFavoriteFileId`（先查首页再查末页反查 `fileid`）；`KugouSong` 增加 `fileId` 与 `fromTrack`，`KugouPlaylistBrief` 增加 `isDefault/isFavorites`。`MainViewModel` 维护 `favoriteHashes` 与 `fileid` 缓存，红心乐观更新 + 失败回滚 + 同一首歌防连点，并把红心状态同步到 `onlineTracks`（播放页 / 队列）与「我喜欢」歌单详情计数；`toggleFavorite` 增加 `kg:` 分支；`KugouUi` 搜索 / 每日推荐 / 歌单榜单详情行增加红心按钮；切换账号 / 退出登录会清空收藏缓存，避免串号。测试：`KugouModelsTest` 26/26 通过（新增「我喜欢」歌单识别、`fileid` 解析、`data` 拼装 3 例）。

## 7. 风险与对策

| 风险 | 对策 |
| --- | --- |
| Rust `panic = "abort"`：任何 panic 直接杀进程 | 桥接层与客户端全链路 try/catch；播放解析失败抛 `IOException` 而非崩溃；灰度观察 logcat |
| 服务未就绪 / 端口被占用 | 就绪门禁 + 快速失败 + 退避重连；`start_server` 内置 10 次重试 |
| 缓存串号（服务端 apicache key 不含 token） | 已登录请求强制 `x-apicache-bypass` + `no-cache` |
| 播放地址拿到试听片段 | 降级链跳过 `isTrial`，试听只做最后兜底 |
| 上游接口变动 | 端点集中封装在 `KugouClient`，便于单点修复；记录 md3Music commit |
| 登录风控 / 设备指纹 | dfid / mid 持久化在 `filesDir`（`device_info.json`），不要清理 |
| 体积 +8.2MB | 仅保留两 ABI；必要时只留 arm64-v8a |
| 许可与合规 | 同为 AGPL-3.0；补 `THIRD_PARTY_NOTICES` + 非官方声明 |
| 上游同步 | .so 与 vendored 源码版本必须对应，记录 sha256 |

## 8. 已确认决策

1. **.so 接入方式**：预编译 `.so` + `kugou_bridge.c` 桥接（dlopen/dlsym → 导出 `Java_com_olbyine_music_data_KugouNative_*`），**不改 Rust 源码**；md3Music 升级时直接替换 `.so`。
2. **首期范围**：**P0 + P1** —— 服务启动、搜索、播放、音质设置、扫码登录、我的歌单 / 每日推荐 / 排行榜 / 歌单详情、设置页服务状态与重启、诊断日志、许可文件。P2（歌词走本地服务、下载、播放上报、评论 / MV、多账号、一起听）后续按需。
3. **Rust 源码 vendored 进仓库**：`third_party/kugou_api_server/rust/`（含 `vendor/tiny_http`、`Cargo.lock`），用于审计与重建，不参与 Gradle 构建；`.so` 与源码版本必须对应，记录 commit 与 sha256。
4. **token 存储**：`token` / `vip_token` 走 `EncryptedSharedPreferences`（新增 `androidx.security:security-crypto`），失败降级到普通 prefs；`userid` / 账号列表仍用普通 prefs。
5. **ABI**：只保留 `arm64-v8a` + `armeabi-v7a`（与现有 `abiFilters` 一致），不引入 x86 / x86_64。
