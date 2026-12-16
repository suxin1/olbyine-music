#!/usr/bin/env bash
#
# 重新交叉编译 libkugou_server.so 并覆盖本项目的 jniLibs。
#
# 平时不需要跑：预编译产物已经放在 app/src/main/jniLibs/ 里。
# 只有改了 third_party/kugou_api_server/rust/ 下的 Rust 源码才需要重建。
#
# 前置要求：
#   1. rustup + android target（未装时本脚本会自动安装）：
#        rustup target add aarch64-linux-android armv7-linux-androideabi
#   2. Android NDK（本项目 app/build.gradle 里的 ndkVersion 为 26.3.11579264）
#
# NDK 查找顺序：
#   $ANDROID_NDK_HOME → $ANDROID_NDK → $ANDROID_HOME/ndk/<ndkVersion> → $ANDROID_HOME/ndk 下最高版本
#
# 用法：
#   scripts/build_kugou_server.sh              # 编译 2 个 ABI 并覆盖 jniLibs
#   scripts/build_kugou_server.sh --no-copy    # 只编译不复制
#   scripts/build_kugou_server.sh --host       # 额外编译主机 release（验证编译 / 跑测试用）
#   scripts/build_kugou_server.sh --out=/path/to/jniLibs
#
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RUST_DIR="$REPO_ROOT/third_party/kugou_api_server/rust"
OUT_DIR="$REPO_ROOT/app/src/main/jniLibs"
DO_COPY=1
DO_HOST=0
BUILD_TYPE="release"
# 与 app/build.gradle 的 ndkVersion 保持一致
PREFERRED_NDK="26.3.11579264"

for arg in "$@"; do
  case "$arg" in
    --no-copy) DO_COPY=0 ;;
    --host)    DO_HOST=1 ;;
    --debug)   BUILD_TYPE="debug" ;;
    --out=*)   OUT_DIR="${arg#--out=}" ;;
    -h|--help)
      echo "用法：scripts/build_kugou_server.sh [--no-copy] [--host] [--debug] [--out=<jniLibs目录>]"
      exit 0 ;;
    *)
      echo "未知参数：$arg" >&2
      exit 1 ;;
  esac
done

cd "$RUST_DIR"

# ---------- 1. 定位 NDK ----------
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
if [ -n "${ANDROID_NDK_HOME:-}" ] && [ -d "$ANDROID_NDK_HOME" ]; then
  NDK="$ANDROID_NDK_HOME"
elif [ -n "${ANDROID_NDK:-}" ] && [ -d "$ANDROID_NDK" ]; then
  NDK="$ANDROID_NDK"
elif [ -d "$SDK_ROOT/ndk/$PREFERRED_NDK" ]; then
  NDK="$SDK_ROOT/ndk/$PREFERRED_NDK"
elif [ -d "$SDK_ROOT/ndk" ]; then
  NDK="$(ls -1d "$SDK_ROOT"/ndk/* 2>/dev/null | sort -V | tail -1)"
else
  echo "错误：找不到 Android NDK。请设置 ANDROID_NDK_HOME，或安装 NDK 到 $SDK_ROOT/ndk/" >&2
  exit 1
fi

BIN="$NDK/toolchains/llvm/prebuilt"
if [ -d "$BIN/darwin-x86_64" ]; then
  BIN="$BIN/darwin-x86_64/bin"
elif [ -d "$BIN/linux-x86_64" ]; then
  BIN="$BIN/linux-x86_64/bin"
else
  echo "错误：NDK 缺少 LLVM 预编译工具链：$NDK" >&2
  exit 1
fi

echo "使用 NDK：$NDK"

# ---------- 2. 确认 rustup / android target ----------
if command -v rustup >/dev/null 2>&1; then
  for t in aarch64-linux-android armv7-linux-androideabi; do
    if ! rustup target list --installed | grep -qx "$t"; then
      echo "安装 rustup target：$t"
      rustup target add "$t"
    fi
  done
else
  echo "提示：未检测到 rustup，跳过 target 自动安装（请自行确认 android target 已安装）"
fi

# ---------- 3. 构建 ----------
# 本项目只发布 arm64-v8a 与 armeabi-v7a（见 app/build.gradle 的 abiFilters）
build() {
  local target="$1"
  local clang="$2"
  local ccvar="CC_${target//-/_}"
  local arvar="AR_${target//-/_}"
  local lc="${target//-/_}"
  local linker="CARGO_TARGET_${lc^^}_LINKER"
  local release_flag=""
  [ "$BUILD_TYPE" = "release" ] && release_flag="--release"
  echo "==> 构建 $target ($BUILD_TYPE)"
  env "$ccvar"="$BIN/$clang" \
      "$arvar"="$BIN/llvm-ar" \
      "$linker"="$BIN/$clang" \
      cargo build --target "$target" $release_flag
}

build aarch64-linux-android   aarch64-linux-android21-clang
build armv7-linux-androideabi armv7a-linux-androideabi21-clang

if [ "$DO_HOST" = "1" ]; then
  echo "==> 构建主机 release（编译 / 测试验证）"
  cargo build --release
fi

# ---------- 4. 复制到 jniLibs ----------
if [ "$DO_COPY" = "1" ]; then
  echo "==> 复制到 $OUT_DIR"
  for pair in "aarch64-linux-android:arm64-v8a" "armv7-linux-androideabi:armeabi-v7a"; do
    target="${pair%%:*}"
    abi="${pair##*:}"
    src="target/$target/$BUILD_TYPE/libkugou_server.so"
    mkdir -p "$OUT_DIR/$abi"
    cp "$src" "$OUT_DIR/$abi/libkugou_server.so"
    echo "    $abi: $(stat -f%z "$src" 2>/dev/null || stat -c%s "$src") bytes"
  done
  echo
  echo "完成。记得同步更新 third_party/kugou_api_server/README.md 里的 sha256。"
else
  echo
  echo "完成（--no-copy）。产物位于 $RUST_DIR/target/<target>/$BUILD_TYPE/libkugou_server.so"
fi
