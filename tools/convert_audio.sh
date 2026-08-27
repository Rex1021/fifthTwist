#!/usr/bin/env bash
# 将 Android 版 res/raw 下的 72 个和弦 WAV 批量转码为小程序可用 MP3。
# 输出到 weapp/assets/audio/，文件名仅扩展名变为 .mp3，命名与 raw 一致。
# 码率 48k：保证主包 < 2M 上传限制（96k 时音频约 2.4M 会超限）。
# 用法：bash tools/convert_audio.sh   （在项目根目录运行）
set -euo pipefail

RAW_DIR="app/src/main/res/raw"
OUT_DIR="weapp/assets/audio"
BITRATE="48k"

mkdir -p "$OUT_DIR"

count=0
for src in "$RAW_DIR"/*.wav; do
  base=$(basename "$src" .wav)
  dst="$OUT_DIR/$base.mp3"
  ffmpeg -y -hide_banner -loglevel error -i "$src" -codec:a libmp3lame -b:a "$BITRATE" "$dst"
  count=$((count + 1))
done

echo "已转码 $count 个文件 -> $OUT_DIR"
du -sh "$OUT_DIR"