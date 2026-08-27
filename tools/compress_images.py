#!/usr/bin/env python3
# 压缩 Android 版 PNG 素材供小程序使用（等比缩放，不裁剪，保持透明通道）。
# 几何比值基于素材直径的比例，等比缩放后各环带半径比值不变。
# 输出到 weapp/assets/。
import os
from PIL import Image

SRC_DIR = "app/src/main/res/drawable-nodpi"
OUT_DIR = "weapp/assets"
MAX_EDGE = 768  # 最长边像素上限（控制主包体积：1024px 时约 400KB）

TARGETS = [
    ("circle_of_fifths.png", "circle_of_fifths.png"),
    ("frame.png", "frame.png"),
    ("logo.png", "logo.png"),
]

os.makedirs(OUT_DIR, exist_ok=True)

for src_name, dst_name in TARGETS:
    src = os.path.join(SRC_DIR, src_name)
    dst = os.path.join(OUT_DIR, dst_name)
    im = Image.open(src).convert("RGBA")
    w, h = im.size
    scale = min(1.0, MAX_EDGE / max(w, h))
    if scale < 1.0:
        im = im.resize((round(w * scale), round(h * scale)), Image.Resampling.LANCZOS)
    im.save(dst, "PNG", optimize=True)
    print(f"{src_name}: {w}x{h} -> {im.size[0]}x{im.size[1]}  {os.path.getsize(dst)//1024}KB")

print(f"\n输出目录 {OUT_DIR}/，总大小 {sum(os.path.getsize(os.path.join(OUT_DIR, d)) for _, d in TARGETS)//1024}KB")