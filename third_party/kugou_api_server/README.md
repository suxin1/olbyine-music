# kugou_api_server（vendored）

酷狗本地 API 服务的 Rust 源码，来自 **md3Music**，本项目**未修改任何 Rust 源码**。

- 上游仓库：https://github.com/zzyoxml/md3Music
- 上游 commit：`c3ceb668df31b7c113e6eff780e846967db0f52e`（2026-12-16）
- 许可：AGPL-3.0（与本项目一致）
- 用途：审计与重建。**不参与 Gradle 构建**；APK 里的 `libkugou_server.so` 是预编译产物。

## 目录

```
rust/
├── Cargo.toml / Cargo.lock
├── src/                 # 服务实现（tiny_http + 约 50 个接口模块）
├── vendor/tiny_http/    # 上游 patch 过的 tiny_http
├── tests/
├── build_android.sh     # 上游脚本（本项目用 scripts/build_kugou_server.sh）
└── build_desktop.ps1
```

## 与上游的差异

- 仅移除了 `vendor/tiny_http/examples/` 下的测试用 `*.pem`（`ssl-key.pem` / `ssl-cert.pem`），
  它们是 tiny_http 的示例证书，与服务运行无关。
- 未改动任何 `.rs` / `Cargo.toml` / `Cargo.lock`。

## 预编译产物

`app/src/main/jniLibs/` 下的 `.so` 由上游仓库的同名产物原样复制而来：

| ABI | sha256 |
| --- | --- |
| arm64-v8a | `2293fc400c01fe76c10e213b2f748fbe2568371e41f38ad32c62666df55e9b69` |
| armeabi-v7a | `785ba1be3e47217cce9a27016413d0cfce29c6d9237103e3489ddd58783f051d` |

## 本项目如何调用

Rust 侧只导出纯 C 符号（`start_server` / `stop_server` / `is_server_running` / `get_server_port`），
它自带的 JNI 符号绑定了 `Java_com_md3music_md3music_KugouApiService_*`，本项目无法直接使用。

因此本项目加了 `app/src/main/cpp/kugou_bridge.c`：用 `dlopen` + `dlsym` 调纯 C 符号，
再以本项目包名导出 `Java_com_olbyine_music_data_KugouNative_*`。
**上游升级时直接替换 `.so` 即可，不需要 rebase 任何 Rust 改动。**

## 重建

```bash
scripts/build_kugou_server.sh            # 交叉编译 2 个 ABI 并覆盖 jniLibs
scripts/build_kugou_server.sh --no-copy  # 只编译
scripts/build_kugou_server.sh --host     # 额外编主机版（跑 cargo test 用）
```

重建后请同步更新上表的 sha256。
