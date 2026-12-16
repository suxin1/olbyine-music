# 酷狗歌单体系移植方案（从 md3Music 移植 · 布局对齐本项目网易云）

> 状态：P0、P1 已完成；P2 的「相似歌单」「封面连贯过渡动画」已完成（2026-12-16）。封面上传按决策 §7.4 不做；P2 其余（收藏专辑、最近播放）按需。决策见 §7；实施记录见 §6。
> 评审结论：①「玩意云」= 本项目网易云音源；②不新增第 5 个 tab，发现内容并入现有「推荐」tab；
> ③首期只做 P0；④不做封面上传，歌单封面缺失时用第一首歌的封面兜底。
> 目标音源：现有酷狗音源（`KugouClient` / `KugouUi` / `MainViewModel.KugouUiState`）。
> 上游来源：`/Users/suxin/Dev/Android/md3Music`（AGPL-3.0，与本项目一致）。
> 布局基准：本项目网易云音源 `ui/NeteaseExplore.kt`（发现页 / 分类 / 封面卡 / 榜单）、
> `ui/OnlineUi.kt:NeteasePlaylistPage`（歌单详情 hero）、`ui/NeteaseMinePages.kt`（我的 / 歌单管理）。

## 1. 目标与范围

把 md3Music 里酷狗「歌单」这条主线的常用功能补进本项目酷狗音源，并把歌单相关页面
从当前「朴素列表」升级成与本项目网易云一致的视觉与交互范式；继续复用同一套
`Track` / 播放队列 / 下载 / 评论 / 歌词 / 诊断体系，不引入新架构。

- **功能主线**：歌单发现（分类广场 + 榜单）、歌单搜索、歌单详情（信息 hero + 歌曲列表）、
  我的歌单（创建 / 编辑 / 删除 / 排序）、歌单收藏（订阅 / 取消）、相似歌单、歌单评论、
  歌单内歌曲增删与排序、歌单封面。
- **布局主线**：把「发现 / 我的」做成网易云式两栏自适应网格 + 分类 pill + 全部分类底部弹层，
  歌单详情做成模糊封面背景 + 大封面 + 操作栏的 hero 结构，歌曲行沿用本项目统一的
  `KugouSongRow`（红心 / 下载 / 评论）与网易云的排序 / 筛选 / 多选能力。
- **与服务兼容**：本地酷狗服务（vendored Rust `.so`）**已内置全部所需路由**，本方案
  **不改 Rust 源码、不重新编译 .so、不新增依赖**，只在 Kotlin 侧扩展。

明确不做（本轮）：曲谱广场 `/sheet/*`（本项目已有独立的「乐谱」模块 `NeteaseSheet*`，
与歌单不是一回事）、听书 / 长音频、MV / 弹幕、一起听、外部歌单导入、`/theme/*` 主题歌单
（可留作 P3）。

## 2. 现状调研结论

### 2.1 本项目酷狗已有（P0/P1/P2 已完成部分）

| 能力 | 位置 | 状态 |
| --- | --- | --- |
| 四 tab：搜索 / 推荐 / 排行 / 我的 | `ui/KugouUi.kt`、`MainViewModel.KugouTab` | 已有 |
| 每日推荐、榜单列表、榜单歌曲 | `KugouClient.dailyRecommend/rankList/rankSongs` | 已有 |
| 我的歌单列表、歌单详情 | `KugouClient.userPlaylists/playlistSongs`、`KugouMineTab`、`KugouCollectionPage` | 已有但**朴素**：详情只有标题栏 + 歌曲列表，无封面 hero / 分类 / 排序 |
| 「我喜欢」收藏增删 + fileid 反查 | `addFavoriteSong/removeFavoriteSong/lookupFavoriteFileId` | 已有（仅默认歌单） |
| 歌曲评论（热门 / 最新 / 发送） | `comments/sendComment`、`KugouCommentUi.kt` | 已有（仅歌曲） |
| 扫码 + 手机号登录、凭据加密存储 | `KugouAuth.kt` | 已有 |

### 2.2 服务端已内置、本项目尚未对接的歌单路由（关键：无需动 Rust）

| 路由 | 用途 | 参数要点 |
| --- | --- | --- |
| `/playlist/tags` | 歌单分类（广场筛选栏） | 固定 `tag_type=collection, source=3` |
| `/top/playlist` | 歌单广场 / 推荐（分页） | `page`、`category_id`（→ `special_recommend.categoryid`）、`pagesize` |
| `/search/special` | 搜索歌单 | `keywords`、`page` |
| `/playlist/similar` | 相似歌单 | `id` / `global_collection_id` |
| `/comment/playlist`、`/comment/playlist/send` | 歌单评论 | `id`（listCreateGid）、`content` |
| `/playlist/add`、`/playlist/del`、`/playlist/update` | 创建 / 删除 / 改名歌单 | 需 `total_ver` 乐观锁 |
| `/playlist/sort`、`/playlist/tracks/sort` | 歌单排序 / 歌单内歌曲排序 | 需 `total_ver` |
| `/playlist/tracks/add`、`/playlist/tracks/del` | 添加 / 移除歌曲到**任意**歌单 | 现有仅用于「我喜欢」，可推广 |
| `/playlist/pic`、`/playlist/pic/upload` | 设置 / 上传歌单封面 | — |
| `/album/favorite` 类 | 收藏专辑 | MD3 `collectAlbum` |

> 结论：md3Music Dart 侧歌单能力（`PlaylistPage` 2502 行、`favorites_page` 2584 行、
> `sheet_square_page` 653 行、`kugou_api_client` 歌单段）在服务端都有对应实现，
> 移植重点是 Kotlin 侧端点封装、模型解析与 UI，风险集中在「写操作乐观锁」与「收藏后缓存同步」。

### 2.3 本项目网易云的布局范式（要对齐的目标）

| 组件 | 位置 | 可复用点 |
| --- | --- | --- |
| `NeteaseTab` 七 tab | `NeteaseExplore.kt` | 酷狗四 tab 可扩为「发现 / 排行 / 搜索 / 我的」并支持歌单搜索结果 |
| `NeteaseDiscover` | `NeteaseExplore.kt:241` | 每日推荐卡 + 为你推荐横滑 + 分类 `PillTabs` + 全部分类 `GlassBottomSheet(FlowChips)` + `LazyVerticalGrid(Adaptive 140dp)` + 触底分页 + 骨架屏 |
| `NeteaseCoverCard` | `NeteaseExplore.kt:215` | 方形封面 + 播放量角标 + 标题 + 副标题 → 酷狗歌单卡同构 |
| `playCountLabel` | `NeteaseExplore.kt:121` | 播放量「万 / 亿」格式化，酷狗歌单可直接用 |
| `NeteasePlaylistPage` 的 hero | `OnlineUi.kt:930` | 模糊封面背景 + fadeOut + 112dp 圆角封面 + 歌单/专辑标签 + 标题/数量/创建者 + 播放全部 / 随机 / 多选 / 排序 |
| `NeteasePlaylistManager` | `NeteaseMinePages.kt:564` | 我的歌单管理：改名 / 删除确认 / 标签 |
| `rememberLoad` / `LoadingOrError` | `NeteaseExplore.kt:129,162` | 统一的加载 / 错误 / 重试 |
| `itemMotion()` / `skeletonCards` / `PillTabs` / `OverlayTag` | `ui` 包内 | 动效与骨架屏保持一致 |

> 注：`NeteaseSheetListUi.kt` / `NeteaseSheetUi.kt` 是**乐谱**不是歌单，本方案不引用其布局，
> 仅参考其 `SheetCard` 的 3:4 封面 + 渐变遮罩做法（如歌单卡需要更强视觉时用）。

## 3. 功能清单与优先级

按「常用程度 × 服务端就绪 × 布局收益」排序：

### P0 — 歌单发现 + 详情对齐（本轮核心，首期实施）

1. **发现内容并入「推荐」tab**：不新增 tab，`KugouDailyTab` 扩展为「每日推荐 + 分类广场」——分类 pill（`/playlist/tags`
   全部 + 热门 14 个）、全部分类底部弹层、`Adaptive 140dp` 网格封面卡（`/top/playlist`
   `page + category_id`）、播放量角标、触底分页、骨架屏。布局直接照 `NeteaseDiscover`。
2. **歌单搜索**：搜索 tab 加「歌单」结果区（`/search/special`），与歌曲结果分段展示；复用
   `NeteaseCoverCard` 同构卡片。
3. **歌单详情 hero**：把 `KugouCollectionPage` 升级为网易云式——模糊封面背景 + 大封面 +
   歌单名 / 创建者 / 歌曲数 + 播放全部 / 随机 / 收藏歌单按钮 + 排序 / 筛选；歌曲列表沿用
   `KugouSongRow`（红心 / 下载 / 评论）。封面（歌单字段与首歌）都缺失时用渐变色块占位。
4. **歌单收藏（订阅 / 取消）**：详情页红心订阅任意歌单，取消订阅；采用 md3Music
   `CollectedPlaylistStore` 思路做本地缓存，规避服务端 2 分钟 apicache 造成的「点了没变化」；
   订阅成功后按上游建议用 `/playlist/tracks/add` 把歌曲搬进新收藏歌单。

**验收**：发现页能按分类翻页看歌单；搜索能出歌单；点歌单进详情有网易云式 hero 并能播放 /
收藏 / 取消；现有搜索 / 推荐 / 排行 / 我的 / 登录 / 收藏 / 下载 / 评论回归无异常。

### P1 — 我的歌单管理 + 歌单评论

5. **我的歌单管理**：创建（`KugouClient.createPlaylist`）、改名 / 改简介（`/playlist/update`）、
   删除（确认对话框）、歌单排序（`/playlist/sort`）。布局照 `NeteasePlaylistManager` 的
   `ManagedRow` + 操作菜单。
6. **歌单内歌曲管理**：多选 + 移除（`/playlist/tracks/del`）、按名称 / 添加时间排序
   （复用本项目 `OnlinePlaylistSort` / `PlaylistFilter` 的本地排序思路，服务端排序走
   `/playlist/tracks/sort`）；仅有管理权限的歌单显示入口。
7. **歌单评论**：把现有 `KugouCommentUi.kt` 泛化为「目标 id + 类型」，新增歌单评论
   （`/comment/playlist`、`/comment/playlist/send`，id 取 `listCreateGid` / `global_collection_id`），
   详情页加评论入口；歌曲评论行为不变。
8. **歌单封面**：我的歌单详情页「更换封面」（`/playlist/pic`、`/playlist/pic/upload`）——
   P1 末位，视时间决定。

**验收**：可新建 / 改名 / 删除 / 排序自己的歌单；可向歌单加歌 / 移歌；歌单评论可加载与
发送；封面更换生效；切号 / 登出后所有歌单操作态清空。

### P2 — 增强（按需）

9. **相似歌单**（`/playlist/similar`）详情底部弹层（✅ 已完成）；10. **收藏专辑**（`collectAlbum`，
   与现有 source=2 过滤联动，按需）；11. **历史 / 最近播放歌单**（`/user/history`，按需）；
12. **歌单封面连贯过渡动画**（参考项目 `SharedTransitionLayout` 共享元素，✅ 已完成）。

## 4. 详细设计

### 4.1 数据层：`data/KugouModels.kt`

- 新增 `KugouPlaylistCategory`（分类列表解析：兼容 `data.list` / `tags` / 顶层 `{name,id}`）。
- 增强 `KugouPlaylistBrief`：补 `creator`、`playCount`、`totalVer`（`/user/playlist` 的
  `total_ver`，写操作乐观锁必填）、`createListid`、`listCreateGid`、`sortId`、`pic`，全部可选
  并保留默认值以兼容现有解析与测试。
- 歌单广场卡 `playlistSongs` 已有；新增 `searchPlaylists` 返回 `List<KugouPlaylistBrief>`，
  解析 `/search/special`（上游 `data.lists` / `data`）。
- 新增 `KugouSimilarPlaylist`（如复用 `KugouPlaylistBrief` 则无需新类）。
- 歌单评论复用 `KugouComment` / `KugouCommentList`，不改解析。

### 4.2 客户端：`data/KugouClient.kt`

沿用现有 `get(...)` / `post(...)` 封装与鉴权、缓存绕过策略（`/images` 依旧不带鉴权），新增：

```kotlin
suspend fun playlistTags(): List<KugouPlaylistCategory>              // /playlist/tags
suspend fun playlistSquare(categoryId: String?, page: Int): List<KugouPlaylistBrief>  // /top/playlist
suspend fun searchPlaylists(keyword: String, page: Int): List<KugouPlaylistBrief>     // /search/special
suspend fun similarPlaylists(id: String): List<KugouPlaylistBrief>  // /playlist/similar
suspend fun createPlaylist(name: String)                            // /playlist/add
suspend fun updatePlaylist(listId: String, name: String, intro: String?) // /playlist/update
suspend fun deletePlaylist(listId: String)                          // /playlist/del
suspend fun sortPlaylists(ids: List<String>, totalVer: String)      // /playlist/sort
suspend fun addToPlaylist(listId: String, songs: List<KugouSong>)   // /playlist/tracks/add
suspend fun removeFromPlaylist(listId: String, fileIds: List<String>) // /playlist/tracks/del
suspend fun sortPlaylistTracks(listId: String, ids: List<String>, totalVer: String) // /playlist/tracks/sort
suspend fun setPlaylistCover(listId: String, imageUri: Uri)         // /playlist/pic(|upload)
suspend fun playlistComments(id: String, page: Int): KugouCommentList?  // /comment/playlist
suspend fun sendPlaylistComment(id: String, content: String)        // /comment/playlist/send
```

- **写操作统一前置**：`ensureAuthLoaded()` + `checkAuthBiz()`；写后清本地相关缓存并触发刷新。
- **乐观锁**：`total_ver` 取自 `/user/playlist` 响应（参考 MD3 的 `_totalVer` 与
  `favorite_list_paging.dart`），`userPlaylists()` 顺带解析并回写到 `KugouPlaylistBrief.totalVer`
  及 ViewModel 的 `kugouTotalVer`；`sort/update/pic` 带过期版本被拒时，刷新歌单列表后提示重试。
- **缓存同步**：订阅 / 取消歌单后用本地 `KugouCollectedPlaylistStore`（普通 `SharedPreferences`
  key `kugou_collected_playlists`，非敏感，纳入 `BackupRepository` 白名单）立即写状态，`userPlaylists`
  拉取后用 gid / listid 校正，避免 2 分钟 apicache 串味。
- **列表写入 `data` 格式**：沿用现有 `buildKugouTrackAddData()`（歌名清洗分隔符）。

### 4.3 状态：`MainViewModel.kt`

- `KugouTab` 枚举不变（仍为 搜索 / 推荐 / 排行 / 我的）；发现内容并入推荐 tab。
- `KugouUiState` 增加：`discoverCategories`、`discoverPlaylists`、`discoverCategory`、
  `discoverPage/discoverEnd/discoverLoading`、`playlistSearchResults`、
  `collectedPlaylistIds: Set<String>`、`totalVer`、`playlistManageMode` 等。
- `KugouCollection` 增加：`creator`、`playCount`、`totalVer`、`isOwn`、`isCollected`、
  `sortMode`（复用 `OnlinePlaylistSort`）、`cover` 已存在。
- 动作：`loadKugouDiscover(category, page)`、`searchKugouPlaylists(q)`、
  `toggleCollectKugouPlaylist(brief)`、`createKugouPlaylist(name)`、`renameKugouPlaylist`、
  `deleteKugouPlaylist`、`moveKugouPlaylist`、`addSongToKugouPlaylist`、
  `removeSongFromKugouPlaylist`、`openKugouPlaylistComments`、`sendKugouPlaylistComment`。
- 评论状态泛化：现有 `KugouCommentUiState` 加 `target: Song | Playlist`、`targetId`，
  `openKugouComments(song)` 保留为歌曲特化入口；歌单走新动作，共用同一批 job 与分页逻辑。
- 切号 / 登出：清空 `collectedPlaylistIds`、`totalVer`、歌单管理态（与现有收藏缓存清理一致）。

### 4.4 UI

**新文件 `ui/KugouDiscoverUi.kt`**（歌单发现区，嵌在推荐 tab 内，照 `NeteaseDiscover` 结构）：
- `PillTabs` 分类（全部 + 热门 14），「全部分类」按钮 → `GlassBottomSheet` + `FlowChips`；
- `LazyVerticalGrid(GridCells.Adaptive(140.dp))` + `KugouPlaylistCard`（同 `NeteaseCoverCard`：
  方形封面、播放量角标、`playCountLabel`、标题 / 创建者）；封面缺失时用第一首歌封面兜底。
- 触底 `index >= size - 6` 触发加载；骨架屏 / `LoadingOrError` 复用。
- 推荐 tab 由 `KugouDailyTab` 改为同构的 `LazyVerticalGrid`：顶部 span 整行放每日推荐歌曲横滑，
  其下是「歌单广场」标题 + 分类 + 歌单网格。

**改 `ui/KugouUi.kt`**：
- `KugouScreen` 的 RECOMMEND 分支接入发现区；搜索 tab 分段显示歌曲 / 歌单结果；
- `KugouCollectionPage` 重写为 hero：模糊封面背景（`UrlImage` + `blur(40.dp)` + 渐变）、
  112dp 圆角封面、歌单标签、标题 / 数量 / 创建者 / 播放量、播放全部 / 随机 / 收藏 / 评论 /
  更多菜单（改名、换封面、删除、排序），下方歌曲列表（沿用 `KugouSongRow`）。
- 我的 tab：歌单行增加长按 / 更多菜单，进入歌单管理（照 `NeteasePlaylistManager`）。

**改 `ui/KugouCommentUi.kt`**：标题与发送逻辑按目标类型切换（歌曲名 / 歌单名），其余不变。

**改 `ui/OlbyineApp.kt` / `ui/TabletUi.kt`**：如歌单详情走独立路由则补页面分支；否则沿用
现有 `KugouCollection` 页内切换，改动最小。

### 4.5 兼容与风险清单

| 风险 | 对策 |
| --- | --- |
| `/top/playlist` 分类 id 是数字（`categoryid`），与 `/playlist/tags` 返回 id 需对齐 | 分类模型保留 `id: String`，请求前转数字，失败回退 `category_id=0`（全部） |
| 服务端 apicache 2 分钟导致收藏 / 删除后 UI 不刷新 | 本地 `KugouCollectedPlaylistStore` 立即写 + 乐观更新 + 失败回滚 + 强制刷新 `userPlaylists` |
| `total_ver` 过期导致写操作被拒 | 每次进入歌单管理先刷新 `/user/playlist`；被拒时提示重试而非静默失败 |
| 歌单评论 id 口径（listCreateGid / global_collection_id / listid） | 优先 `listCreateGid` → `globalCollectionId` → `id`，与 MD3 一致 |
| 歌单封面 `/playlist/pic` 上传可能为 multipart | P1 末位实现，先做「选图 → 上传 → 刷新封面」，失败保留原封面并提示 |
| 歌单内歌曲排序写接口 `data` 格式敏感 | 严格照 MD3 `playlist_write_payload.dart` / `playlist_track_order.dart` 拼装，先用样本 JSON 单测锁定 |
| 现有测试 / 解析回归 | 新增解析测试，`KugouModelsTest` 从 33 例继续增长；既有坏测试 `SheetContentScrollConnectionTest` 沿用临时移出再跑的既有做法 |

## 5. 改动文件清单

**新增**
- `ui/KugouDiscoverUi.kt`（歌单发现页 + 歌单卡）
- `data/KugouCollectedPlaylistStore.kt`（收藏状态本地缓存）
- `app/src/test/.../KugouPlaylistTest.kt`（分类 / 广场 / 搜索 / 写操作 payload 解析）

**修改**
- `data/KugouClient.kt`（新增约 14 个端点 + 乐观锁 / 缓存同步）
- `data/KugouModels.kt`（分类模型、歌单字段增强、搜索解析）
- `MainViewModel.kt`（`KugouTab`/`KugouUiState`/`KugouCollection`/评论状态 + 动作）
- `ui/KugouUi.kt`（发现 tab、搜索歌单、详情 hero、我的歌单管理入口）
- `ui/KugouCommentUi.kt`（评论目标泛化）
- `ui/OlbyineApp.kt`、`ui/TabletUi.kt`（如需要页面分支）
- `data/BackupRepository.kt`（收藏缓存白名单，如纳入备份）
- `docs/kugou/INTEGRATION_PLAN.md`（进度登记）

**不动**
- `CMakeLists.txt` / `kugou_bridge.c` / `jniLibs/*.so` / `third_party/kugou_api_server/rust/**`
- `build.gradle`（无新依赖）
- `PlaybackService.kt`（歌单不改变 `kg://` 播放解析）

## 6. 分阶段实施

**P0（发现 + 详情对齐）—— 已完成（2026-12-16）**：
- 数据层：`KugouModels` 新增 `KugouPlaylistCategory` / `KugouPlaylistSquarePage`，`KugouPlaylistBrief` 补
  `creator/playCount/listCreateGid/sortId/totalVer`，`parseSquare`（含 `lists`）与 `parseTags`；
  `KugouClient` 新增 `playlistTags/playlistSquare/searchPlaylists/similarPlaylists/subscribePlaylist/
  unsubscribePlaylist/addTracksToSubscribed`，订阅 = `/playlist/add` type=1 + `list_create_gid`（gid 拆 creator/listid），
  取消 = `/playlist/del` type=0（删除接口 type 语义相反），写后绕过缓存；`KugouCollectedPlaylistStore`
  按 userid 缓存订阅态规避 2 分钟 apicache，`OlbyineApplication` 装配。
- ViewModel：`KugouUiState` 加分类 / 发现分页 / 订阅集合 / 歌单搜索态，`KugouCollection` 加
  creator/playCount/collected/collectKey/listId；实现 `loadKugouCategories/loadKugouDiscover/
  selectKugouDiscoverCategory/toggleKugouCollect/toggleKugouCollectCurrent`，切号清状态并按账号恢复缓存；
  歌单订阅乐观更新 + 失败回滚 + 成功后刷新校正；详情 / 榜单封面缺失时用第一首歌封面兜底。
- UI：新增 `KugouDiscoverUi.kt`（推荐 tab 内嵌发现区：`GridCells.Adaptive(140dp)` + 分类 pill +
  全部分类 GlassBottomSheet + `KugouPlaylistCard` + 触底分页 + 每日推荐横滑）；搜索 tab 分段显示歌单结果；
  `KugouCollectionPage` 重写为封面 hero + 大封面 + 播放 / 随机 / 收藏按钮 + 歌曲列表。
- 验证：`KugouModelsTest` 38/38（新增分类 / 广场 / 搜索去重 / 订阅 key / total_ver 5 例），
  `compileDebugKotlin` 与 `assembleDebug` 通过，APK 119M 已装一加 15，冷启动无 FATAL。
**P1（管理 + 评论）—— 已完成（2026-12-16，封面上传按决策不做）**：

- 数据层（`KugouModels.kt`）：`KugouPlaylistBrief` 补 `listVer / isPri / isPrivate / canEdit`；
  新增 `KugouUserPlaylistPage(playlists, totalVer)` 与 `parse / parseTotalVer`；
  纯函数 `buildKugouPlaylistSortData`（`listid|type|sort,...`，跳过非数字 listid）、
  `buildKugouPlaylistTrackSortData`（全量 `fileid|sort`，缺有效 fileid 返回 null）、
  `buildKugouTrackAddBatches`（`歌名|hash|专辑id|album_audio_id` 逗号拼接，50 首/批）、
  `parseKugouCreatedListId`、`isKugouTrackOrderWriteOk`。
- 客户端（`KugouClient.kt`）：`userPlaylistsPage`（带 `total_ver`）；写接口 `createPlaylist(type=0)`、
  `updatePlaylist`（回传 `sort/is_pri`，`name` 缺省不下发，`tags/intro` 空串即清空，返回新 `total_ver`）、
  `deletePlaylist(type=1)`（删除接口 type 语义与写接口相反）、`sortPlaylists`、
  `addSongsToPlaylist`（50 首/批）、`removeSongsFromPlaylist`（`fileids` 逗号分隔，50/批）、
  `sortPlaylistTracks`（按歌单 `list_ver`，`isKugouTrackOrderWriteOk` 判嵌套错误码）、
  `playlistComments` / `sendPlaylistComment`（`/comment/playlist*`）；`similarPlaylists` 参数修正为 `ids`。
  写方法统一 `ensureAuthLoaded` + 登录校验 + `ensureDevice` + `checkAuthBiz` + `isWriteOk`。
- ViewModel：`KugouCollection` 加 `isOwn/listVer/commentId/totalCount/intro`；`KugouUiState` 加
  `totalVer/songPicker`；评论态泛化 `KugouCommentKind.SONG/PLAYLIST`（`openKugouPlaylistComments`）；
  动作 `createKugouPlaylist / updateKugouPlaylistInfo / deleteKugouPlaylist / reorderKugouPlaylists /
  openKugouSongPicker / closeKugouSongPicker / setKugouSongPickerQuery`（250ms 防抖搜索）`/
  addKugouSongFromPicker / removeKugouSongsFromCollection / saveKugouTrackOrder`（整单未加载或过滤中禁止）`；
  `launchKugouMutate` 串行写任务；切号 / 登出清空 `totalVer`、`songPicker` 并取消写任务。
- UI：新增 `ui/KugouManageUi.kt`（`KugouPlaylistManagerPage` 对齐 `NeteasePlaylistManager`：自建组
  上移/下移/编辑/删除 + 收藏组取消收藏 + `PopIn(dirty)` 保存顺序；`KugouPlaylistEditDialog` 名称+简介；
  `KugouSongPickerDialog` 搜索加歌并标记已添加）；`KugouMineTab` 加「新建歌单」「歌单管理」入口；
  `KugouCollectionPage` 顶栏加歌单评论 / 加歌，更多菜单加「编辑名称 / 简介」「按当前排序保存到歌单」
  「删除歌单」，多选栏支持移除；`KugouCommentUi.kt` 支持歌单评论标题。
- 单测：`KugouPlaylistWriteTest` 8 例通过；`compileDebugKotlin` / `assembleDebug` 通过。
- 真机（一加 15）：新建歌单、加歌选择器搜索并加入（`/playlist/tracks/add` 成功、选择器标记已添加、
  详情列表即时出现）、编辑信息保存（`/playlist/update` 成功并提示）已验证；其余项用户接手自测。
- 已修：空歌单提示「这个歌单里没有可播放的歌曲」在加歌后未清除；编辑简介后详情简介/标题与 `listVer` 同步。

- 评论 UI 对齐网易云（`NeteaseCommentsSheet`）：`KugouCommentUi.kt` 重写为 `KugouCommentsSheet`（`GlassBottomSheet` + 86% 高度 + `imePadding`）：标题「评论 · N」（`SwapContent`）+ 目标名、`Overline` 精彩评论 / 最新评论、网易云同款 `KugouCommentRow`（36dp 头像、昵称、`EmojiText` 正文、引用块、yyyy-MM-dd 日期、查看 N 条回复 ›、点赞数 `ThumbUp`）、骨架屏与 `LoadingOrError`、底部 `OlbyineTextField` + 发送 `OlbyineIconButton`（`HapticArea.MENUS`）。
  评论状态新增 `childrenId/thread/replies/repliesPage/repliesLoading/repliesMore/replyTarget/error`；ViewModel 新增 `openKugouCommentThread/closeKugouCommentThread/loadKugouReplies/setKugouReplyTarget/clearKugouReplyTarget`，`sendKugouComment` 支持顶层评论（`/comment/music/send`、`/comment/playlist/send`）与楼层回复（`/comment/floor/send`，`tid` 恒为楼层根、嵌套用 `pid`、自动带 `reply_user_name/reply_content` 引用）；`KugouClient` 新增 `floorComments`（`/comment/floor`）与 `sendFloorReply`；`KugouComment` 补 `parentId/specialId/tid` 解析与 `createtime/addtime/time` 秒/毫秒/日期字符串兼容、`splitKugouReplyQuote` 拆分 `//@某人:内容` 引用。`OlbyineApp` 酷狗分支改为 `KugouScreen` + `KugouCommentsSheet` 叠加（对齐网易云弹层，不再整页替换）。单测 `KugouModelsTest` 40/40、`KugouPlaylistWriteTest` 8/8 通过；真机歌单评论面板已打开验证列表渲染正常（时间字段修复已随下一版装入）。

**P2（增强）—— 相似歌单弹层、歌单封面连贯过渡动画已完成（2026-12-16）；收藏专辑 / 最近播放按需**：

- 相似歌单（`/playlist/similar`）：
  - 数据层新增 `KugouPlaylistBrief.parseSimilar`（专用解析：实测结构为 `data: [{ collection_list: [...] }]`，
    字段为 `collection_name` / `flexible_cover` / `global_collection_id` / `heat` / `songs`，兼容 `data`
    为对象与扁平数组，按 gid 去重；`parseSquare` 不认这些字段，不能复用）。
  - `KugouClient` 新增 `similarPlaylists(gid: String)` 重载（原 brief 版委托）；`KugouUiState` 新增
    `similar: KugouSimilarState?`（`sourceId / sourceTitle / items / loading / loaded / error`）与
    `kugouSimilarJob`；ViewModel 新增 `openKugouSimilarPlaylists / reloadKugouSimilarPlaylists /
    closeKugouSimilarPlaylists`（gid 与歌单评论同口径：`listCreateGid → globalCollectionId → id`）；
    打开歌单 / 榜单、关闭详情、切号 / 登出时清空并取消任务。
  - UI：`KugouDiscoverUi.kt` 新增 `KugouSimilarPlaylistsSheet`（`GlassBottomSheet` + `KugouPlaylistCard`
    自适应 2 列网格 + 加载 / 失败重试 / 空态）；`KugouCollectionPage` hero 操作栏加 `Explore` 图标
    「相似歌单」入口（`commentId != null && !isFavorites` 时显示）；点击相似歌单直接走
    `openKugouPlaylist` 进入详情并关闭弹层。
- 歌单封面连贯过渡动画：
  - `KugouDiscoverUi.kt` 新增 `SharedKugouScope` / `LocalSharedKugou` / `Modifier.sharedKugouCover(key, shape)`
    （对齐 `SharedAlbumScope` / `sharedAlbumCover`，`sharedElement` + spring 380 阻尼 1 + `OverlayClip`）。
  - `KugouScreen` 重构为 `SharedTransitionLayout` + `AnimatedContent(targetState = collection,
    contentKey = 歌单 key)` 包裹「列表 tabs ↔ 歌单详情」：转场期间新旧页同时存在，封面 key 复用
    `KugouCollectedPlaylistStore.keyOf(playlist)`（发现网格卡片 / 搜索歌单卡片 / 我的歌单行封面 =
    详情 hero `collection.collectKey`），实现封面从卡片位置放大到 hero、返回收回；页面切换配轻量
    fade + 少量垂直位移。
- 验证：`KugouModelsTest` 42/42（新增相似歌单 `collection_list` 解析 / 去重与缺 gid 过滤 2 例）、
  `KugouPlaylistWriteTest` 8/8；`compileDebugKotlin` / `assembleDebug` 通过并装入一加 15；
  真机验证：发现页歌单详情打开 / 返回、相似歌单弹层加载并展示 4 个卡片（含封面 / 播放量 / 创建者）、
  点击相似歌单进入对应详情并关闭弹层、我的 tab 打开歌单详情再返回、进程无崩溃。
- 未做（按需）：收藏专辑（#10）、历史 / 最近播放歌单（#11）；`INTEGRATION_PLAN` 里的 MV、多账号切换、
  「一起听」评估暂不做。

## 7. 已确认决策（2026-12-16 评审）

1. **「玩意云」= 本项目网易云音源**：本文所有布局基准均指本项目网易云音源（`NeteaseExplore` /
   `NeteasePlaylistPage` / `NeteasePlaylistManager`）。
2. **tab 结构**：**不新增第 5 个 tab**，发现内容（分类广场）并入现有「推荐」tab，置于每日推荐卡片下方；
   歌单搜索结果并入现有「搜索」tab 分段展示。`KugouTab` 枚举保持不变，改动更小。
3. **首期范围**：**只做 P0**（发现 + 详情 hero + 收藏订阅）；P1（我的歌单管理 / 歌单评论）随后按需。
4. **封面**：**不做封面上传**（含服务端 multipart 验证）。歌单 / 榜单封面字段缺失时，**用第一首歌的封面兜底**
   （`songs.firstOrNull()?.artworkUrl`，与网易云 `NeteasePlaylistPage` 的 `headerCover` 同口径）；
   详情页 hero 与网格卡片统一走该兜底逻辑。


## 8. 追加 UI 调整（2026-12-16）

- 顶栏：保留「酷狗音乐」大字标题与音源切换按钮，去掉按钮旁的账号头像 / 昵称（`KugouAccountChip`）；登录入口保留在「我的」tab 与每日推荐卡片。
- Tab 顺序：`推荐 / 排行 / 搜索 / 我的`（搜索挪到排行与我的之间），默认 tab 改为推荐。
- 歌单详情页（`KugouCollectionPage`）完整对齐本项目网易云 `NeteasePlaylistPage`：模糊封面背景 + fadeOut + 112dp 封面 + 「歌单」标签 + 标题 / 数量 / 创建者 / 播放量；返回 + 多选；播放 / 随机 + 排序 pill + 筛选 + 收藏歌单；>8 首显示歌单内搜索；歌曲行（封面均衡器动画 / 多选遮罩 / 当前高亮 / 评论 / 下载音质菜单 / 红心长按菜单）；歌单筛选（`PlaylistFilter` 新增 `KugouSong.filterSong()`）、本地搜索与排序、触底回顶、多选操作栏（下一首 / 收藏到我喜欢 / 下载）；收藏 / 我喜欢封面使用网易云同款渐变红底心形封面。
