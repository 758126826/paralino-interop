#!/usr/bin/env python3
"""My Love 毛玻璃启动图标生成器。

设计（白玉嫩粉基调，与应用内毛玻璃功能图标同风格）：
- 背景：白玉粉 -> 嫩粉 -> 玫红的对角渐变 + 大面积柔焦色块（模拟磨砂面后的
  模糊光斑）+ 顶部斜向高光；自适应图标的背景矢量用同色渐变近似。
- Logo：原双心锁优化——左心为浅粉玻璃（半透明白粉渐变+白亮边+高光），
  右心为玫红玻璃（半透明深粉渐变+白亮边），两心交叠；锁体为白玉磨砂
  玻璃圆角矩形（半透明白+白边+柔影），锁梁白色弧线，锁孔深玫红。
  去掉旧版靛蓝底与橙色锁，避免颜色打架；整体收进自适应图标安全区。
- 输出：各密度 mipmap（legacy 方形/圆形、自适应前景）、Play 商店 512 图、
  单色主题图标矢量（与前景同几何）、预览图。

坐标系：108x108（自适应图标画布），中心 54,54，安全区直径 66。
Logo 包围盒约 x 27..81、y 28..80，圆形/方圆遮罩下不裁切关键部分。
"""
import math
import os
import random

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "androidApp/src/main/res")
SS = 4  # 超采样倍数（以 108 单位 * SS 渲染后缩回，边缘更顺滑）

# ---- 几何（108 坐标系） ----
HEART_W, HEART_H = 33.0, 31.0
HEART_L = (43.0, 29.0)   # 左心中心 x、顶部 y
HEART_R = (65.0, 29.0)   # 右心
LOCK = (40.5, 57.0, 67.5, 80.5)  # 锁体 x0,y0,x1,y1
LOCK_R = 7.0
SHACKLE_C = (54.0, 57.0)
SHACKLE_R = 9.5
KEYHOLE_C = (54.0, 66.5)
KEYHOLE_R = 3.4


def cubic(p0, p1, p2, p3, n=40):
    pts = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        x = u**3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t**3 * p3[0]
        y = u**3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t**3 * p3[1]
        pts.append((x, y))
    return pts


def heart_points(cx, top, w=HEART_W, h=HEART_H):
    """双叶爱心轮廓点（顺时针），cx=中心 x，top=顶部 y。"""
    def m(x, y):
        return (cx + x * w, top + y * h)
    segs = [
        (m(0, 0.30), m(-0.10, 0.08), m(-0.30, 0.00), m(-0.42, 0.10)),
        (m(-0.42, 0.10), m(-0.54, 0.20), m(-0.52, 0.42), m(-0.40, 0.60)),
        (m(-0.40, 0.60), m(-0.28, 0.78), m(-0.10, 0.90), m(0, 1.00)),
        (m(0, 1.00), m(0.10, 0.90), m(0.28, 0.78), m(0.40, 0.60)),
        (m(0.40, 0.60), m(0.52, 0.42), m(0.54, 0.20), m(0.42, 0.10)),
        (m(0.42, 0.10), m(0.30, 0.00), m(0.10, 0.08), m(0, 0.30)),
    ]
    pts = []
    for s in segs:
        pts.extend(cubic(*s)[:-1])
    return pts


def lerp(c1, c2, t):
    return tuple(int(a + (b - a) * t) for a, b in zip(c1, c2))


def gradient(size, stops, diagonal=True):
    """多段对角/纵向渐变 RGBA 图。stops: [(offset0..1,(r,g,b,a)),...]"""
    w = h = size
    small = 256
    img = Image.new("RGBA", (small, small))
    px = img.load()
    for y in range(small):
        for x in range(small):
            t = (x + y) / (2 * (small - 1)) if diagonal else y / (small - 1)
            for i in range(len(stops) - 1):
                o1, c1 = stops[i]
                o2, c2 = stops[i + 1]
                if o1 <= t <= o2:
                    px[x, y] = lerp(c1, c2, (t - o1) / max(o2 - o1, 1e-6))
                    break
            else:
                px[x, y] = stops[-1][1]
    return img.resize((w, h), Image.BILINEAR)


def mask_from_points(size, pts, scale):
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).polygon([(x * scale, y * scale) for x, y in pts], fill=255)
    return m


def apply_mask_alpha(img, mask, alpha_scale=1.0):
    a = mask.point(lambda v: int(v * alpha_scale))
    out = img.copy()
    out.putalpha(a)
    return out


def soft_blob(size, cx, cy, r, color, scale):
    """柔焦色块：实心圆高斯模糊，模拟磨砂玻璃后的模糊光斑。"""
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.ellipse([(cx - r) * scale, (cy - r) * scale, (cx + r) * scale, (cy + r) * scale],
              fill=color)
    return layer.filter(ImageFilter.GaussianBlur(r * scale * 0.55))


def make_background(size):
    """磨砂背景：粉色渐变 + 柔焦光斑 + 顶部高光 + 极细噪点（磨砂颗粒）。"""
    scale = size / 108.0
    img = gradient(size, [
        (0.0, (255, 243, 246, 255)),   # 白玉粉
        (0.35, (255, 194, 212, 255)),  # 嫩粉
        (0.68, (255, 143, 171, 255)),  # accent #FF8FAB
        (1.0, (244, 63, 94, 255)),     # roseStrong #F43F5E
    ])
    img.alpha_composite(soft_blob(size, 22, 16, 42, (255, 255, 255, 112), scale))
    img.alpha_composite(soft_blob(size, 92, 30, 36, (255, 93, 115, 130), scale))
    img.alpha_composite(soft_blob(size, 14, 92, 38, (255, 179, 198, 120), scale))
    img.alpha_composite(soft_blob(size, 96, 98, 44, (201, 24, 74, 110), scale))
    img.alpha_composite(soft_blob(size, 54, 58, 30, (255, 224, 230, 70), scale))
    # 顶部斜向高光带（玻璃反光）
    sheen = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(sheen)
    d.polygon([(0, 0), (size * 0.72, 0), (size * 0.30, size * 0.52), (0, size * 0.52)],
              fill=(255, 255, 255, 46))
    sheen = sheen.filter(ImageFilter.GaussianBlur(size * 0.045))
    img.alpha_composite(sheen)
    # 磨砂颗粒：极低强度噪点
    random.seed(20261215)
    noise = Image.new("L", (size, size))
    noise.putdata([random.randint(0, 255) for _ in range(size * size)])
    grain = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    grain.putalpha(noise.point(lambda v: 7 if v > 200 else 0))
    img.alpha_composite(grain)
    return img


def glass_heart(size, cx, top, stops, alpha, border_alpha):
    """一颗玻璃心：渐变半透明填充 + 白亮边 + 左上高光 + 玫红柔影。"""
    scale = size / 108.0
    pts = heart_points(cx, top)
    mask = mask_from_points(size, pts, scale)
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    # 柔影
    shadow = Image.new("RGBA", (size, size), (160, 20, 60, 0))
    shadow.putalpha(mask.point(lambda v: int(v * 0.32)))
    shadow = shadow.filter(ImageFilter.GaussianBlur(2.2 * scale))
    layer.alpha_composite(shadow, (0, int(1.6 * scale)))
    # 玻璃填充
    fill = apply_mask_alpha(gradient(size, stops), mask, alpha)
    layer.alpha_composite(fill)
    # 左上高光（裁进心形内）
    hl = soft_blob(size, cx - 7.5, top + 7.0, 8.5, (255, 255, 255, 165), scale)
    hl.putalpha(Image.composite(hl.getchannel("A"),
                                Image.new("L", (size, size), 0), mask))
    layer.alpha_composite(hl)
    # 白亮边
    d = ImageDraw.Draw(layer)
    d.line([(x * scale, y * scale) for x, y in pts] + [(pts[0][0] * scale, pts[0][1] * scale)],
           fill=(255, 255, 255, border_alpha), width=max(2, int(1.5 * scale)), joint="curve")
    return layer


def make_foreground(size):
    """自适应图标前景（透明底）：玻璃双心 + 白玉玻璃锁。"""
    scale = size / 108.0
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    # 左心：浅粉玻璃；右心：玫红玻璃（后画，交叠处压住左心）
    img.alpha_composite(glass_heart(size, *HEART_L, [
        (0.0, (255, 255, 255, 255)),
        (0.45, (255, 158, 187, 255)),
        (1.0, (255, 120, 158, 255)),
    ], alpha=0.86, border_alpha=235))
    img.alpha_composite(glass_heart(size, *HEART_R, [
        (0.0, (255, 93, 115, 255)),
        (0.55, (244, 63, 94, 255)),
        (1.0, (201, 24, 74, 255)),
    ], alpha=0.90, border_alpha=240))

    d = ImageDraw.Draw(img)
    # 锁梁：先玫红底衬（与白心分开），再白弧
    cx, cy = SHACKLE_C
    box = [(cx - SHACKLE_R) * scale, (cy - SHACKLE_R) * scale,
           (cx + SHACKLE_R) * scale, (cy + SHACKLE_R) * scale]
    d.arc(box, 180, 360, fill=(201, 24, 74, 90), width=int(6.4 * scale))
    d.arc(box, 180, 360, fill=(255, 255, 255, 245), width=int(4.6 * scale))
    for sx in (cx - SHACKLE_R, cx + SHACKLE_R):
        d.line([sx * scale, cy * scale, sx * scale, (LOCK[1] + 3) * scale],
               fill=(255, 255, 255, 245), width=int(4.6 * scale))

    # 锁体：白玉磨砂玻璃（半透明白粉渐变 + 白边 + 柔影 + 顶部高光）
    x0, y0, x1, y1 = [v * scale for v in LOCK]
    r = LOCK_R * scale
    body_mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(body_mask).rounded_rectangle([x0, y0, x1, y1], r, fill=255)
    shadow = Image.new("RGBA", (size, size), (150, 18, 58, 0))
    shadow.putalpha(body_mask.point(lambda v: int(v * 0.35)))
    img.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(2.4 * scale)),
                        (0, int(1.8 * scale)))
    body = apply_mask_alpha(gradient(size, [
        (0.0, (255, 255, 255, 255)),
        (0.5, (255, 240, 244, 255)),
        (1.0, (255, 214, 226, 255)),
    ], diagonal=False), body_mask, 0.88)
    img.alpha_composite(body)
    hl = soft_blob(size, 47, 59, 11, (255, 255, 255, 150), scale)
    hl.putalpha(Image.composite(hl.getchannel("A"),
                                Image.new("L", (size, size), 0), body_mask))
    img.alpha_composite(hl)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([x0, y0, x1, y1], r, outline=(255, 255, 255, 250),
                        width=max(2, int(1.5 * scale)))
    # 锁孔：深玫红圆 + 梯形
    kx, ky = KEYHOLE_C
    kr = KEYHOLE_R * scale
    d.ellipse([kx * scale - kr, ky * scale - kr, kx * scale + kr, ky * scale + kr],
              fill=(201, 24, 74, 255))
    d.polygon([((kx - 1.7) * scale, ky * scale), ((kx + 1.7) * scale, ky * scale),
               ((kx + 2.6) * scale, (ky + 8.2) * scale), ((kx - 2.6) * scale, (ky + 8.2) * scale)],
              fill=(201, 24, 74, 255))
    return img


def render_master():
    """2048 级母版：背景 + 前景（前景按 108 画布等比）。"""
    size = 108 * SS * 4  # 1728
    bg = make_background(size)
    fg = make_foreground(size)
    full = bg.copy()
    full.alpha_composite(fg)
    return full, fg


def save_resized(img, path, px):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.resize((px, px), Image.LANCZOS).save(path)
    print("wrote", os.path.relpath(path, ROOT), px)


def circle_masked(img):
    size = img.width
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).ellipse([0, 0, size - 1, size - 1], fill=255)
    out = img.copy()
    out.putalpha(m)
    return out


def heart_path_data(cx, top):
    pts = heart_points(cx, top)[::6]
    return "M" + "L".join(f"{x:.1f},{y:.1f}" for x, y in pts) + "Z"


def write_monochrome():
    """单色主题图标：与前景同几何的双心+锁剪影，锁孔镂空。"""
    x0, y0, x1, y1 = LOCK
    kx, ky = KEYHOLE_C
    body = (f"M{x0 + LOCK_R},{y0}h{x1 - x0 - 2 * LOCK_R}"
            f"a{LOCK_R},{LOCK_R} 0 0 1 {LOCK_R},{LOCK_R}v{y1 - y0 - 2 * LOCK_R}"
            f"a{LOCK_R},{LOCK_R} 0 0 1 -{LOCK_R},{LOCK_R}h-{x1 - x0 - 2 * LOCK_R}"
            f"a{LOCK_R},{LOCK_R} 0 0 1 -{LOCK_R},-{LOCK_R}v-{y1 - y0 - 2 * LOCK_R}"
            f"a{LOCK_R},{LOCK_R} 0 0 1 {LOCK_R},-{LOCK_R}Z")
    hole = (f"M{kx - KEYHOLE_R},{ky}a{KEYHOLE_R},{KEYHOLE_R} 0 1 0 {2 * KEYHOLE_R},0"
            f"a{KEYHOLE_R},{KEYHOLE_R} 0 1 0 -{2 * KEYHOLE_R},0Z"
            f"M{kx - 1.7},{ky}L{kx + 1.7},{ky}L{kx + 2.6},{ky + 8.2}L{kx - 2.6},{ky + 8.2}Z")
    xml = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- My Love 单色版（主题图标）：毛玻璃双心锁同几何剪影，锁孔镂空。
     由 tools/make_mylove_icon.py 生成，勿手改。 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:fillColor="#FF000000" android:pathData="{heart_path_data(*HEART_L)}" />
    <path android:fillColor="#FF000000" android:pathData="{heart_path_data(*HEART_R)}" />
    <path
        android:pathData="M{SHACKLE_C[0] - SHACKLE_R},{LOCK[1] + 2}L{SHACKLE_C[0] - SHACKLE_R},{SHACKLE_C[1]}a{SHACKLE_R},{SHACKLE_R} 0 0 1 {2 * SHACKLE_R},0L{SHACKLE_C[0] + SHACKLE_R},{LOCK[1] + 2}"
        android:strokeColor="#FF000000"
        android:strokeWidth="4.6"
        android:strokeLineCap="round" />
    <path
        android:fillColor="#FF000000"
        android:fillType="evenOdd"
        android:pathData="{body}{hole}" />
</vector>
'''
    path = os.path.join(RES, "drawable/ic_launcher_monochrome.xml")
    with open(path, "w", encoding="utf-8") as f:
        f.write(xml)
    print("wrote", os.path.relpath(path, ROOT))


def center_crop(img, units):
    size = img.width
    m = int((108 - units) / 2 / 108 * size)
    return img.crop((m, m, size - m, size - m))


def main():
    full, fg = render_master()
    legacy = center_crop(full, 84)
    densities = {"mdpi": (48, 108), "hdpi": (72, 162), "xhdpi": (96, 216),
                 "xxhdpi": (144, 324), "xxxhdpi": (192, 432)}
    for name, (legacy_px, fg_px) in densities.items():
        d = os.path.join(RES, f"mipmap-{name}")
        save_resized(legacy, os.path.join(d, "ic_launcher.png"), legacy_px)
        save_resized(circle_masked(legacy), os.path.join(d, "ic_launcher_round.png"), legacy_px)
        save_resized(fg, os.path.join(d, "ic_launcher_foreground.png"), fg_px)
    save_resized(legacy, os.path.join(ROOT, "androidApp/src/main/ic_launcher-playstore.png"), 512)
    write_monochrome()
    # 预览：方形 / 圆形遮罩 / 方圆遮罩 / 小尺寸
    prev = Image.new("RGBA", (1024, 640), (245, 240, 242, 255))
    sq = legacy.resize((384, 384), Image.LANCZOS)
    prev.alpha_composite(sq, (32, 32))
    adaptive = center_crop(full, 72)
    prev.alpha_composite(circle_masked(adaptive).resize((384, 384), Image.LANCZOS), (448, 32))
    squircle = Image.new("L", (adaptive.width, adaptive.height), 0)
    ImageDraw.Draw(squircle).rounded_rectangle(
        [0, 0, adaptive.width - 1, adaptive.height - 1], adaptive.width * 0.24, fill=255)
    masked = adaptive.copy()
    masked.putalpha(squircle)
    prev.alpha_composite(masked.resize((256, 256), Image.LANCZOS), (32, 448 - 64))
    for i, px in enumerate((144, 96, 72, 48)):
        prev.alpha_composite(legacy.resize((px, px), Image.LANCZOS),
                             (448 + i * 160, 448 - 64 + (144 - px)))
    out = os.path.expanduser("~/workspace/your_files/MyLove-毛玻璃图标预览.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    prev.convert("RGB").save(out)
    print("preview", out)


if __name__ == "__main__":
    main()
