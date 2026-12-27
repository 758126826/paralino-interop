#!/usr/bin/env python3
"""从 Young 选定图原像素提取玻璃砖图标，不重绘、不压平。
根因: adaptive icon 画布108dp只显示中央72dp,旧前景砖占86%宽,
砖边+右上玻璃高光被系统遮罩裁掉 -> 装机变扁平。
修复: 整块玻璃砖(含高光/阴影)缩进安全区,遮罩内完整可见。"""
from PIL import Image, ImageDraw, ImageFilter
import numpy as np, os

SRC = os.path.expanduser("~/workspace/imagine_media/media-generation-0-5f8840aa-b465-420d-a34e-3a9398a90128.webp")
ROOT = os.path.expanduser("~/workspace/projects/paralino-fork")

def extract_tile():
    im = Image.open(SRC).convert("RGB")
    a = np.array(im).astype(int)
    mask = (255 - a).max(axis=2) > 42  # 排除砖外柔影(黑边来源),只取砖体
    ys, xs = np.where(mask)
    box = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
    tile = im.crop(box)
    # alpha 用砖体几何 squircle 遮罩: 白面/高光/灰边全不透明,只抠砖外白底
    w, h = tile.size
    m = Image.new("L", (w*4, h*4), 0)
    ImageDraw.Draw(m).rounded_rectangle(
        [0, 0, w*4, h*4],
        radius=int(min(w, h)*4*0.24), fill=255)
    alpha = m.resize((w, h), Image.LANCZOS)
    out = tile.convert("RGBA"); out.putalpha(alpha)
    # 方形画布
    s = max(out.size)
    sq = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    sq.paste(out, ((s - out.width)//2, (s - out.height)//2), out)
    c=int(s*0.02); return sq.crop((c,c,s-c,s-c))  # 裁掉砖外阴影线(黑边)

def bg(size):
    # 柔粉白渐变底,让透明玻璃砖在桌面上立得住
    top = np.array([255, 255, 255]); bot = np.array([255, 255, 255])  # 纯白底与砖面无缝,无黑/蓝边
    grad = np.linspace(0, 1, size)[:, None, None]
    arr = (top[None, None, :] * (1 - grad) + bot[None, None, :] * grad)
    arr = np.repeat(arr, size, axis=1).astype(np.uint8)
    return Image.fromarray(arr).convert("RGBA")

def foreground(size, frac=1.0):
    """adaptive 前景: 整砖铺满108画布,三星方形遮罩下无背景框露出"""
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    t = int(size * frac)
    tile = TILE.resize((t, t), Image.LANCZOS)
    canvas.paste(tile, ((size - t)//2, (size - t)//2), tile)
    return canvas

def legacy(size, frac=0.98):
    canvas = bg(size)
    t = int(size * frac)
    tile = TILE.resize((t, t), Image.LANCZOS)
    canvas.paste(tile, ((size - t)//2, (size - t)//2), tile)
    return canvas

def round_icon(size):
    im = legacy(size, 0.98)
    m = Image.new("L", (size*4, size*4), 0)
    ImageDraw.Draw(m).ellipse([0, 0, size*4, size*4], fill=255)
    im.putalpha(m.resize((size, size), Image.LANCZOS))
    return im

TILE = extract_tile()
if __name__ == "__main__":
    TILE.resize((1024, 1024), Image.LANCZOS).save("/tmp/mylove-icon-1024.png")
    dens = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for d, s in dens.items():
        p = f"{ROOT}/androidApp/src/main/res/mipmap-{d}"
        legacy(s).convert("RGB").save(f"{p}/ic_launcher.png")
        round_icon(s).save(f"{p}/ic_launcher_round.png")
        foreground(s * 108 // 48).save(f"{p}/ic_launcher_foreground.png")
        legacy(s * 108 // 48, 1.0).convert("RGB").save(f"{p}/ic_launcher_background.png")
    # 应用内 logo / 商店512 / 下载页
    TILE.resize((512, 512), Image.LANCZOS).save(
        f"{ROOT}/core-resources/core-resources-icons/src/commonMain/composeResources/drawable/ic_launcher_foreground.png")
    os.makedirs(os.path.expanduser("~/workspace/your_files/MyLove-上架资料"), exist_ok=True)
    legacy(512).convert("RGB").save(os.path.expanduser("~/workspace/your_files/MyLove-上架资料/icon-512.png"))
    legacy(512).save(os.path.expanduser("~/workspace/projects/mylove-site/icon.png"))
    # 预览: 模拟三星桌面遮罩(中央72/108 squircle裁切) + 原图对照
    prev = Image.new("RGB", (1200, 620), (30, 32, 38))
    d = ImageDraw.Draw(prev)
    # 左: 原图砖
    prev.paste(TILE.resize((420, 420), Image.LANCZOS), (60, 80), TILE.resize((420, 420), Image.LANCZOS))
    # 中: adaptive 实际显示(108画布裁中央72)
    comp = bg(432); fg = foreground(432); comp.paste(fg, (0, 0), fg)
    shown = comp.resize((420, 420), Image.LANCZOS)  # 三星方形遮罩: 全画布
    m = Image.new("L", (1680, 1680), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, 1680, 1680], radius=420, fill=255)
    shown.putalpha(m.resize((420, 420), Image.LANCZOS))
    prev.paste(shown, (560, 80), shown)
    prev.save(os.path.expanduser("~/workspace/your_files/MyLove-图标预览-修复轮12.png"))
    print("done", TILE.size)
