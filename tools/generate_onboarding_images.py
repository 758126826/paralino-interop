#!/usr/bin/env python3
"""重绘 My Love 8 页引导示意图（中文 + 英文，共 16 张，1080×1150 JPG）。

设计（2026-12-20 修复轮5）：圆润丝滑如苹果图标——
logo 为 squircle（超椭圆）玻璃质感双心锁：粉色渐变底、顶部高光、
底部内阴影、边缘 rim light、柔和投影；大心 + 小心交叠，心尖处
嵌一枚小锁（锁梁+锁体+钥匙孔）。全图 2× 超采样后缩小，边缘丝滑；
手机为钛金属边框 + 黑色边框 + 屏幕玻璃反光 + 写实挖孔镜头；
卡片/按钮/开关/文件夹/SOS 均为渐变 + 高光 + 柔影的玻璃质感；
地图含街区、公园、河流、道路描边与虚线中心线、发光轨迹。
内容与旧图一致（功能名/顺序/保险库类型不变），只改图片与本脚本。

用法: python3 tools/generate_onboarding_images.py [--only start] [--lang zh|en]
输出: androidApp/src/main/res/drawable-nodpi/onboarding_*.jpg
      androidApp/src/main/res/drawable-en-nodpi/onboarding_*.jpg
"""
import argparse
import math
import os
import random

from PIL import Image, ImageDraw, ImageFilter, ImageFont

S = 2                      # 超采样倍数
W, H = 1080, 1150          # 逻辑尺寸
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "androidApp/src/main/res")

CJK_B = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
CJK_R = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
LAT_B = "/usr/share/fonts/truetype/noto/NotoSans-Bold.ttf"
LAT_SB = "/usr/share/fonts/truetype/noto/NotoSans-SemiBold.ttf"
LAT_R = "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf"
LAT_M = "/usr/share/fonts/truetype/noto/NotoSans-Medium.ttf"

# 白玉 + 嫩粉配色
INK = (58, 36, 46)
MUTED = (138, 105, 118)
FAINT = (176, 141, 155)
PINK = (219, 39, 91)
PINK_D = (190, 24, 74)
PINK_L = (244, 114, 152)
PINK_XL = (253, 231, 238)
CARD = (255, 252, 253)
LINE = (246, 214, 224)
GREEN = (22, 176, 106)


def sc(v):
    return int(round(v * S))


def box(b):
    return [sc(b[0]), sc(b[1]), sc(b[2]), sc(b[3])]


_font_cache = {}


def font(size, bold=False, latin=False, weight=None):
    key = (size, bold, latin, weight)
    if key not in _font_cache:
        if latin:
            path = {"b": LAT_B, "sb": LAT_SB, "m": LAT_M}.get(
                weight, LAT_B if bold else LAT_R)
            _font_cache[key] = ImageFont.truetype(path, sc(size))
        else:
            _font_cache[key] = ImageFont.truetype(
                CJK_B if bold else CJK_R, sc(size), index=2)  # SC
    return _font_cache[key]


def lerp(c1, c2, t):
    return tuple(int(a + (b - a) * t) for a, b in zip(c1, c2))


def vgrad(w, h, top, bottom, mid=None):
    """竖直渐变图（像素尺寸）。"""
    small = Image.new("RGB", (1, 256))
    for y in range(256):
        t = y / 255
        if mid and t < 0.5:
            c = lerp(top, mid, t * 2)
        elif mid:
            c = lerp(mid, bottom, (t - 0.5) * 2)
        else:
            c = lerp(top, bottom, t)
        small.putpixel((0, y), c)
    return small.resize((max(1, w), max(1, h)))


def dgrad(w, h, c1, c2, c3=None):
    """对角渐变（左上→右下）。"""
    base = vgrad(w, h, c1, c3 or c2, mid=c2 if c3 else None)
    side = vgrad(w, h, c1, c2).rotate(-90, expand=True).resize((w, h))
    return Image.blend(base, side, 0.45)


def squircle_mask(w, h, n=4.2):
    """超椭圆（squircle）遮罩，苹果图标式圆润。"""
    m = Image.new("L", (w, h), 0)
    px = m.load()
    cx, cy = w / 2, h / 2
    for y in range(h):
        dy = abs((y - cy) / cy) ** n
        if dy >= 1:
            continue
        half = cx * (1 - dy) ** (1 / n)
        x0, x1 = int(cx - half), int(cx + half)
        for x in range(max(0, x0), min(w, x1)):
            px[x, y] = 255
    return m.filter(ImageFilter.GaussianBlur(1.2))


def rrect_mask(w, h, r):
    m = Image.new("L", (w, h), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, w - 1, h - 1], sc(r), fill=255)
    return m


def heart_points(cx, cy, w, h, n=90):
    """参数心形点列（逻辑坐标）。"""
    pts = []
    for i in range(n + 1):
        t = 2 * math.pi * i / n
        x = 16 * math.sin(t) ** 3
        y = (13 * math.cos(t) - 5 * math.cos(2 * t)
             - 2 * math.cos(3 * t) - math.cos(4 * t))
        pts.append((cx + x / 34 * w, cy - y / 34 * h))
    return pts


class Ctx:
    """一张图的绘制上下文（逻辑坐标，内部 2×）。"""

    def __init__(self, lang):
        self.lang = lang
        self.img = Image.new("RGB", (W * S, H * S), (40, 16, 28))
        self.d = ImageDraw.Draw(self.img, "RGBA")

    # ---- 基础 ----
    def text(self, xy, s, size=30, color=INK, bold=False, anchor="la",
             latin=None, weight=None, spacing=0):
        if latin is None:
            latin = self.lang == "en"
        self.d.text((sc(xy[0]), sc(xy[1])), s,
                    font=font(size, bold, latin, weight),
                    fill=color + (255,), anchor=anchor)

    def text_w(self, s, size=30, bold=False, latin=None, weight=None):
        if latin is None:
            latin = self.lang == "en"
        f = font(size, bold, latin, weight)
        return self.d.textlength(s, font=f) / S

    def line(self, pts, fill, width=3, joint="curve"):
        self.d.line([(sc(x), sc(y)) for x, y in pts],
                    fill=fill + (255,), width=sc(width), joint=joint)

    def ellipse(self, b, fill=None, outline=None, width=2):
        self.d.ellipse(box(b), fill=fill + (255,) if fill else None,
                       outline=outline + (255,) if outline else None,
                       width=sc(width))

    def poly(self, pts, fill):
        self.d.polygon([(sc(x), sc(y)) for x, y in pts], fill=fill + (255,))

    def paste(self, layer, xy):
        self.img.paste(layer, (sc(xy[0]), sc(xy[1])), layer)
        self.d = ImageDraw.Draw(self.img, "RGBA")

    def shadow(self, b, r, blur=14, alpha=70, dy=8, color=(120, 30, 60)):
        """圆角矩形柔影。"""
        pad = blur * 2
        layer = Image.new("RGBA", (sc(b[2] - b[0] + pad * 2),
                                   sc(b[3] - b[1] + pad * 2)), (0, 0, 0, 0))
        ImageDraw.Draw(layer).rounded_rectangle(
            box([pad, pad, b[2] - b[0] + pad, b[3] - b[1] + pad]),
            sc(r), fill=color + (alpha,))
        layer = layer.filter(ImageFilter.GaussianBlur(sc(blur) / 2))
        self.paste(layer, (b[0] - pad, b[1] - pad + dy))

    def card(self, b, r=26, fill=CARD, line_c=LINE, shadow=True, alpha=70):
        if shadow:
            self.shadow(b, r, blur=13, alpha=alpha, dy=7)
        self.d.rounded_rectangle(box(b), sc(r), fill=fill + (255,),
                                 outline=line_c + (255,), width=max(1, sc(1.2)))
        # 顶部内高光
        self.d.line([(sc(b[0] + r * 0.7), sc(b[1] + 1.6)),
                     (sc(b[2] - r * 0.7), sc(b[1] + 1.6))],
                    fill=(255, 255, 255, 190), width=sc(1.6))

    def grad_pill(self, b, top, bottom, r=None, shadow=True, sheen=True):
        """渐变胶囊/圆角按钮 + 高光 + 柔影。"""
        w, h = sc(b[2] - b[0]), sc(b[3] - b[1])
        if r is None:
            r = (b[3] - b[1]) / 2
        if shadow:
            self.shadow(b, r, blur=12, alpha=95, dy=7, color=(170, 25, 70))
        layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
        grad = dgrad(w, h, top, bottom).convert("RGBA")
        grad.putalpha(rrect_mask(w, h, r))
        layer.alpha_composite(grad)
        ld = ImageDraw.Draw(layer)
        if sheen:  # 上半玻璃光泽
            sheen_img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
            ImageDraw.Draw(sheen_img).ellipse(
                [-w * 0.1, -h * 0.85, w * 1.1, h * 0.55],
                fill=(255, 255, 255, 44))
            sheen_img = sheen_img.filter(ImageFilter.GaussianBlur(sc(6)))
            sheen_img.putalpha(Image.composite(
                sheen_img.split()[3], Image.new("L", (w, h), 0),
                rrect_mask(w, h, r)))
            layer.alpha_composite(sheen_img)
        ld.rounded_rectangle([1, 1, w - 2, h - 2], sc(r),
                             outline=(255, 255, 255, 110), width=sc(1.2))
        self.paste(layer, (b[0], b[1]))

    def pill_button(self, b, label, size=30, primary=True):
        if primary:
            self.grad_pill(b, (244, 90, 138), (205, 25, 80))
            color = (255, 255, 255)
        else:
            self.card(b, r=(b[3] - b[1]) / 2, fill=(255, 244, 248))
            color = PINK_D
        self.text(((b[0] + b[2]) / 2, (b[1] + b[3]) / 2), label, size,
                  color, bold=True, anchor="mm")


# ---------------------------------------------------------------- logo
def draw_logo(ctx, x, y, size):
    """Young 选定图标（白底红心），左上角 (x,y)，边长 size。"""
    w = h = sc(size)
    _icon = Image.open("/tmp/mylove-icon-1024.png").convert("RGBA").resize((w, h), Image.LANCZOS)
    _mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(_mask).rounded_rectangle((0, 0, w, h), radius=int(w * 0.24), fill=255)
    _icon.putalpha(_mask)
    ctx.paste(_icon, (x, y))
    return
    # 柔影
    sh = Image.new("RGBA", (w + sc(40), h + sc(40)), (0, 0, 0, 0))
    sm = squircle_mask(w, h)
    sh.paste(Image.new("RGBA", (w, h), (165, 20, 65, 120)),
             (sc(20), sc(20)), sm)
    sh = sh.filter(ImageFilter.GaussianBlur(sc(7)))
    ctx.paste(sh, (x - 20, y - 14))

    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    grad = dgrad(w, h, (255, 138, 175), (236, 45, 105), (198, 18, 72))
    grad = grad.convert("RGBA")
    grad.putalpha(sm)
    layer.alpha_composite(grad)
    ld = ImageDraw.Draw(layer, "RGBA")

    # 顶部玻璃高光（椭圆光斑，裁进 squircle）
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([-w * 0.25, -h * 0.62, w * 1.05, h * 0.42],
                                 fill=(255, 255, 255, 96))
    glow = glow.filter(ImageFilter.GaussianBlur(sc(size * 0.09)))
    glow.putalpha(Image.composite(glow.split()[3],
                                  Image.new("L", (w, h), 0), sm))
    layer.alpha_composite(glow)
    # 底部内阴影
    shade = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(shade).ellipse([-w * 0.2, h * 0.62, w * 1.2, h * 1.45],
                                  fill=(120, 5, 45, 92))
    shade = shade.filter(ImageFilter.GaussianBlur(sc(size * 0.10)))
    shade.putalpha(Image.composite(shade.split()[3],
                                   Image.new("L", (w, h), 0), sm))
    layer.alpha_composite(shade)
    ld = ImageDraw.Draw(layer, "RGBA")

    u = size / 100.0  # 逻辑单位

    def P(px, py):
        return (sc(px * u), sc(py * u))

    # 小心（右下，半透明浅粉，先画在下层）
    small = [(sc((px) * u), sc((py) * u)) for px, py in
             heart_points(72, 66, 52, 50)]
    ld.polygon(small, fill=(255, 138, 178, 255), outline=(255,255,255,255), width=max(2, sc(2.6*u)))
    # 大心（左上，白色渐变感：白底 + 下部粉晕）
    big_pts = heart_points(42, 44, 62, 60)
    heart_layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    hd = ImageDraw.Draw(heart_layer)
    hd.polygon([(sc(px * u), sc(py * u)) for px, py in big_pts],
               fill=(255, 255, 255, 255))
    # 心内下部柔粉渐变
    tint = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(tint).ellipse([0, h * 0.45, w * 0.85, h * 1.05],
                                 fill=(255, 150, 185, 62))
    tint = tint.filter(ImageFilter.GaussianBlur(sc(size * 0.08)))
    tint.putalpha(Image.composite(tint.split()[3],
                                  Image.new("L", (w, h), 0),
                                  heart_layer.split()[3]))
    heart_layer.alpha_composite(tint)
    # 心形左上高光点
    hl = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(hl).ellipse([w * 0.16, h * 0.20, w * 0.40, h * 0.36],
                               fill=(255, 255, 255, 90))
    hl = hl.filter(ImageFilter.GaussianBlur(sc(size * 0.045)))
    hl.putalpha(Image.composite(hl.split()[3], Image.new("L", (w, h), 0),
                                heart_layer.split()[3]))
    heart_layer.alpha_composite(hl)
    layer.alpha_composite(heart_layer)
    ld = ImageDraw.Draw(layer, "RGBA")

    # 小锁：嵌在大心右下与小心交叠处（锁梁 + 锁体 + 钥匙孔）
    lx, ly = 65 * u, 70 * u          # 锁体中心（逻辑）
    lw, lh = 28 * u, 23 * u
    # 锁梁
    ld.arc([sc(lx - 8.5 * u), sc(ly - 23 * u), sc(lx + 8.5 * u),
            sc(ly - 5 * u)], 180, 360, fill=(146, 64, 10, 255),
           width=max(2, sc(4.6 * u)))
    # 锁体渐变
    lock = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    lb = [sc(lx - lw / 2), sc(ly - lh / 2), sc(lx + lw / 2), sc(ly + lh / 2)]
    lgrad = dgrad(w, h, (255, 205, 96), (232, 116, 18)).convert("RGBA")
    lmask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(lmask).rounded_rectangle(lb, sc(6 * u), fill=255)
    lgrad.putalpha(lmask)
    lock.alpha_composite(lgrad)
    kd = ImageDraw.Draw(lock, "RGBA")
    kd.rounded_rectangle(lb, sc(6 * u), outline=(255, 255, 255, 160),
                         width=max(1, sc(1.2 * u)))
    # 锁体高光
    kd.ellipse([lb[0] + sc(2 * u), lb[1] + sc(1 * u),
                lb[2] - sc(8 * u), lb[1] + sc(7 * u)],
               fill=(255, 255, 255, 110))
    # 钥匙孔
    kd.ellipse([sc(lx - 3.1 * u), sc(ly - 4.6 * u), sc(lx + 3.1 * u),
                sc(ly + 1.6 * u)], fill=(146, 64, 10, 255))
    kd.polygon([(sc(lx - 2.0 * u), sc(ly + 0.5 * u)),
                (sc(lx + 2.0 * u), sc(ly + 0.5 * u)),
                (sc(lx + 3.0 * u), sc(ly + 6.4 * u)),
                (sc(lx - 3.0 * u), sc(ly + 6.4 * u))],
               fill=(146, 64, 10, 255))
    layer.alpha_composite(lock)

    # rim light：squircle 边缘一圈亮线（上亮下暗）
    rim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    rd = ImageDraw.Draw(rim)
    inset = max(1, sc(1.1 * u))
    rd.rounded_rectangle([inset, inset, w - inset - 1, h - inset - 1],
                         sc(size * 0.235), outline=(255, 255, 255, 130),
                         width=max(1, sc(1.6 * u)))
    rim.putalpha(Image.composite(rim.split()[3],
                                 Image.new("L", (w, h), 0), sm))
    layer.alpha_composite(rim)
    ctx.paste(layer, (x, y))


# ---------------------------------------------------------------- 图标
def icon_pin(ctx, cx, cy, s, color=PINK):
    """定位针：圆头 + 尖尾 + 白孔 + 高光。"""
    ctx.poly([(cx - s * 0.34, cy + s * 0.02), (cx + s * 0.34, cy + s * 0.02),
              (cx, cy + s * 0.62)], color)
    ctx.ellipse([cx - s * 0.42, cy - s * 0.62, cx + s * 0.42, cy + s * 0.22],
                fill=color)
    ctx.ellipse([cx - s * 0.17, cy - s * 0.37, cx + s * 0.17, cy - s * 0.03],
                fill=(255, 255, 255))
    ctx.d.ellipse(box([cx - s * 0.28, cy - s * 0.54, cx - s * 0.10,
                       cy - s * 0.40]), fill=(255, 255, 255, 150))


def icon_album(ctx, cx, cy, s, color=PINK):
    b = [cx - s * 0.55, cy - s * 0.42, cx + s * 0.55, cy + s * 0.42]
    ctx.d.rounded_rectangle(box(b), sc(s * 0.16), fill=(255, 240, 246, 255),
                            outline=color + (255,), width=sc(s * 0.09))
    ctx.ellipse([cx - s * 0.34, cy - s * 0.28, cx - s * 0.12, cy - s * 0.06],
                fill=(255, 183, 49))
    ctx.poly([(cx - s * 0.48, cy + s * 0.34), (cx - s * 0.14, cy - s * 0.02),
              (cx + s * 0.08, cy + s * 0.18), (cx + s * 0.26, cy - s * 0.04),
              (cx + s * 0.48, cy + s * 0.34)], (52, 168, 110))


def icon_corners(ctx, cx, cy, s, color=PINK, dot=True):
    w, arm, lw = s * 0.52, s * 0.34, s * 0.11
    for sx, sy in [(-1, -1), (1, -1), (-1, 1), (1, 1)]:
        x, y = cx + sx * w, cy + sy * w
        ctx.line([(x - sx * arm, y), (x, y), (x, y - sy * arm)], color, lw)
        ctx.ellipse([x - lw / 2, y - lw / 2, x + lw / 2, y + lw / 2],
                    fill=color)
    if dot:
        ctx.ellipse([cx - s * 0.09, cy - s * 0.09, cx + s * 0.09,
                     cy + s * 0.09], fill=color)


def icon_live(ctx, cx, cy, s, color=PINK):
    b = [cx - s * 0.34, cy - s * 0.58, cx + s * 0.34, cy + s * 0.58]
    ctx.d.rounded_rectangle(box(b), sc(s * 0.17), fill=(255, 240, 246, 255),
                            outline=color + (255,), width=sc(s * 0.09))
    ctx.poly([(cx - s * 0.12, cy - s * 0.22), (cx - s * 0.12, cy + s * 0.22),
              (cx + s * 0.24, cy)], color)


def icon_camera(ctx, cx, cy, s, color=PINK):
    ctx.d.rounded_rectangle(box([cx - s * 0.24, cy - s * 0.55,
                                 cx + s * 0.24, cy - s * 0.30]),
                            sc(s * 0.10), fill=color + (255,))
    ctx.grad_pill([cx - s * 0.58, cy - s * 0.38, cx + s * 0.58, cy + s * 0.42],
                  lerp(color, (255, 255, 255), 0.25), color,
                  r=s * 0.20, shadow=False)
    ctx.ellipse([cx - s * 0.27, cy - s * 0.25, cx + s * 0.27, cy + s * 0.29],
                fill=(255, 255, 255))
    ctx.ellipse([cx - s * 0.19, cy - s * 0.17, cx + s * 0.19, cy + s * 0.21],
                fill=(70, 40, 60))
    ctx.ellipse([cx - s * 0.11, cy - s * 0.09, cx + s * 0.11, cy + s * 0.13],
                fill=(30, 60, 110))
    ctx.ellipse([cx - s * 0.07, cy - s * 0.06, cx + s * 0.02, cy + s * 0.03],
                fill=(190, 225, 255))


def icon_mic(ctx, cx, cy, s, color=PINK):
    ctx.grad_pill([cx - s * 0.20, cy - s * 0.58, cx + s * 0.20, cy + s * 0.12],
                  lerp(color, (255, 255, 255), 0.3), color,
                  r=s * 0.20, shadow=False)
    ctx.d.arc(box([cx - s * 0.38, cy - s * 0.28, cx + s * 0.38, cy + s * 0.42]),
              15, 165, fill=color + (255,), width=sc(s * 0.10))
    ctx.line([(cx, cy + s * 0.40), (cx, cy + s * 0.58)], color, s * 0.10)
    ctx.line([(cx - s * 0.26, cy + s * 0.58), (cx + s * 0.26, cy + s * 0.58)],
             color, s * 0.10)


def icon_grid(ctx, cx, cy, s):
    cols = [(244, 114, 152), (255, 183, 49), (52, 168, 110), (59, 130, 246)]
    for i, c in enumerate(cols):
        x = cx + (-0.30 if i % 2 == 0 else 0.30) * s
        y = cy + (-0.30 if i < 2 else 0.30) * s
        ctx.grad_pill([x - s * 0.24, y - s * 0.24, x + s * 0.24, y + s * 0.24],
                      lerp(c, (255, 255, 255), 0.35), c, r=s * 0.16,
                      shadow=False)


def icon_more(ctx, cx, cy, s, color=PINK):
    for dx in (-0.42, 0, 0.42):
        ctx.ellipse([cx + dx * s - s * 0.11, cy - s * 0.11,
                     cx + dx * s + s * 0.11, cy + s * 0.11], fill=color)


def icon_eye(ctx, cx, cy, s, color=PINK_D):
    pts = [(cx + math.cos(t) * s * 0.62,
            cy + math.sin(t) * s * 0.34 * (1 - 0.35 * abs(math.cos(t))))
           for t in [i * math.pi / 40 for i in range(81)]]
    ctx.d.polygon([(sc(x), sc(y)) for x, y in pts], fill=(255, 240, 246, 255),
                  outline=color + (255,), width=sc(s * 0.08))
    ctx.ellipse([cx - s * 0.20, cy - s * 0.20, cx + s * 0.20, cy + s * 0.20],
                fill=color)
    ctx.ellipse([cx - s * 0.08, cy - s * 0.08, cx + s * 0.08, cy + s * 0.08],
                fill=(60, 25, 40))
    ctx.ellipse([cx - s * 0.05, cy - s * 0.13, cx + s * 0.04, cy - s * 0.04],
                fill=(255, 255, 255))


def icon_shield_lock(ctx, cx, cy, s, color=PINK):
    pts = []
    for i in range(41):
        t = i / 40
        ang = math.pi * (1 - t)
        pts.append((cx + math.cos(ang) * s * 0.48,
                    cy - s * 0.52 + math.sin(ang) * -s * 0.10))
    pts += [(cx + s * 0.48, cy + s * 0.05), (cx, cy + s * 0.62),
            (cx - s * 0.48, cy + s * 0.05)]
    ctx.poly(pts, color)
    ctx.ellipse([cx - s * 0.13, cy - s * 0.10, cx + s * 0.13, cy + s * 0.16],
                fill=(255, 255, 255))
    ctx.poly([(cx - s * 0.07, cy + s * 0.08), (cx + s * 0.07, cy + s * 0.08),
              (cx + s * 0.10, cy + s * 0.30), (cx - s * 0.10, cy + s * 0.30)],
             (255, 255, 255))


def icon_heart(ctx, cx, cy, s, color=PINK):
    ctx.poly(heart_points(cx, cy, s * 1.7, s * 1.6), color)


def icon_search(ctx, cx, cy, s, color=PINK):
    ctx.ellipse([cx - s * 0.42, cy - s * 0.42, cx + s * 0.30, cy + s * 0.30],
                outline=color, width=s * 0.13)
    ctx.line([(cx + s * 0.22, cy + s * 0.22), (cx + s * 0.52, cy + s * 0.52)],
             color, s * 0.15)


def icon_chat(ctx, cx, cy, s, color=(52, 168, 110)):
    ctx.grad_pill([cx - s * 0.55, cy - s * 0.42, cx + s * 0.55, cy + s * 0.30],
                  lerp(color, (255, 255, 255), 0.3), color, r=s * 0.24,
                  shadow=False)
    ctx.poly([(cx - s * 0.30, cy + s * 0.26), (cx - s * 0.34, cy + s * 0.58),
              (cx - s * 0.02, cy + s * 0.28)], color)
    for dx in (-0.28, 0, 0.28):
        ctx.ellipse([cx + dx * s - s * 0.07, cy - s * 0.13,
                     cx + dx * s + s * 0.07, cy + s * 0.01],
                    fill=(255, 255, 255))


def check_badge(ctx, cx, cy, r, color=GREEN):
    ctx.shadow([cx - r, cy - r, cx + r, cy + r], r, blur=6, alpha=80, dy=3,
               color=(20, 110, 70))
    ctx.grad_pill([cx - r, cy - r, cx + r, cy + r],
                  lerp(color, (255, 255, 255), 0.35), color, r=r,
                  shadow=False)
    ctx.line([(cx - r * 0.48, cy + r * 0.02), (cx - r * 0.14, cy + r * 0.40),
              (cx + r * 0.52, cy - r * 0.38)], (255, 255, 255), r * 0.24)


def avatar(ctx, cx, cy, r, label, c1, c2, online=True):
    ctx.shadow([cx - r, cy - r, cx + r, cy + r], r, blur=8, alpha=75, dy=4,
               color=(120, 40, 70))
    ctx.grad_pill([cx - r, cy - r, cx + r, cy + r], c1, c2, r=r,
                  shadow=False)
    ctx.d.ellipse(box([cx - r, cy - r, cx + r, cy + r]),
                  outline=(255, 255, 255, 255), width=sc(3))
    ctx.text((cx, cy + 1), label, r * 0.95, (255, 255, 255), bold=True,
             anchor="mm", latin=len(label) == 1 and label.isascii())
    if online:
        ctx.ellipse([cx + r * 0.58, cy + r * 0.58, cx + r * 0.98,
                     cy + r * 0.98], fill=GREEN)
        ctx.d.ellipse(box([cx + r * 0.58, cy + r * 0.58, cx + r * 0.98,
                           cy + r * 0.98]), outline=(255, 255, 255, 255),
                      width=sc(2.5))


def toggle(ctx, x, cy, on=True, w=64, h=36):
    """玻璃开关。"""
    b = [x, cy - h / 2, x + w, cy + h / 2]
    if on:
        ctx.grad_pill(b, (74, 222, 150), (16, 160, 95), r=h / 2,
                      shadow=False)
    else:
        ctx.grad_pill(b, (226, 214, 220), (198, 182, 190), r=h / 2,
                      shadow=False)
    kx = x + w - h / 2 if on else x + h / 2
    ctx.shadow([kx - h * 0.38, cy - h * 0.38, kx + h * 0.38, cy + h * 0.38],
               h * 0.38, blur=5, alpha=90, dy=2, color=(60, 60, 60))
    ctx.grad_pill([kx - h * 0.38, cy - h * 0.38, kx + h * 0.38, cy + h * 0.38],
                  (255, 255, 255), (238, 232, 236), r=h * 0.38, shadow=False)


def folder(ctx, x, y, w=86, h=64):
    """玻璃文件夹（后盖+标签页+前盖渐变）。"""
    ctx.shadow([x, y + 6, x + w, y + h], 12, blur=8, alpha=70, dy=4,
               color=(160, 100, 20))
    # 后盖
    ctx.d.rounded_rectangle(box([x, y + 8, x + w, y + h]), sc(12),
                            fill=(245, 166, 35, 255))
    ctx.d.rounded_rectangle(box([x, y, x + w * 0.46, y + 28]), sc(9),
                            fill=(232, 140, 20, 255))
    # 前盖渐变
    ctx.grad_pill([x, y + 22, x + w, y + h], (255, 205, 92), (255, 170, 40),
                  r=12, shadow=False)
    ctx.line([(x + 10, y + 25), (x + w - 10, y + 25)], (255, 240, 200), 3)


# ---------------------------------------------------------------- 手机框
PHONE = [118, 34, 962, 1116]       # 机身外框
SCREEN = [140, 56, 940, 1094]      # 屏幕


def background(ctx, seed=7):
    rnd = random.Random(seed)
    base = dgrad(W * S, H * S, (92, 38, 66), (52, 18, 40), (30, 9, 24))
    ctx.img.paste(base, (0, 0))
    # 粉色光晕
    glow = Image.new("RGBA", (W * S, H * S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse(box([-260, -320, 620, 420]), fill=(244, 114, 152, 66))
    gd.ellipse(box([560, 760, 1340, 1420]), fill=(219, 39, 91, 52))
    glow = glow.filter(ImageFilter.GaussianBlur(sc(90)))
    ctx.paste(glow, (0, 0))
    # 柔焦光斑 bokeh
    bok = Image.new("RGBA", (W * S, H * S), (0, 0, 0, 0))
    bd = ImageDraw.Draw(bok)
    for _ in range(46):
        x, y = rnd.uniform(0, W), rnd.uniform(0, H)
        if PHONE[0] - 30 < x < PHONE[2] + 30 and PHONE[1] < y < PHONE[3]:
            continue
        r = rnd.uniform(5, 30)
        bd.ellipse(box([x - r, y - r, x + r, y + r]),
                   fill=(255, 190, 210, rnd.randint(14, 46)))
    bok = bok.filter(ImageFilter.GaussianBlur(sc(7)))
    ctx.paste(bok, (0, 0))


def phone_frame(ctx):
    """钛金属边框 + 黑边 + 白玉屏幕底。返回内容区 (x0,x1)。"""
    x0, y0, x1, y1 = PHONE
    # 大柔影
    ctx.shadow([x0, y0, x1, y1], 92, blur=42, alpha=150, dy=22,
               color=(10, 2, 8))
    # 侧边按键（金属）
    for bx, by, bh in [(x0 - 5, 330, 92), (x0 - 5, 445, 140),
                       (x1 - 2, 385, 168)]:
        ctx.grad_pill([bx, by, bx + 7, by + bh], (232, 200, 212),
                      (150, 105, 125), r=3.5, shadow=False, sheen=False)
    # 金属边框渐变
    w, h = sc(x1 - x0), sc(y1 - y0)
    frame = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    grad = dgrad(w, h, (246, 222, 231), (196, 150, 168),
                 (120, 78, 98)).convert("RGBA")
    grad.putalpha(rrect_mask(w, h, 92))
    frame.alpha_composite(grad)
    fd = ImageDraw.Draw(frame, "RGBA")
    fd.rounded_rectangle([sc(1.5), sc(1.5), w - sc(1.5), h - sc(1.5)],
                         sc(90), outline=(255, 255, 255, 170), width=sc(2))
    ctx.paste(frame, (x0, y0))
    # 黑色边框
    ctx.d.rounded_rectangle(box([x0 + 9, y0 + 9, x1 - 9, y1 - 9]), sc(84),
                            fill=(16, 10, 14, 255))
    # 屏幕白玉渐变
    sx0, sy0, sx1, sy1 = SCREEN
    sw, sh = sc(sx1 - sx0), sc(sy1 - sy0)
    scr = vgrad(sw, sh, (255, 253, 254), (255, 238, 244),
                mid=(255, 248, 250)).convert("RGBA")
    scr.putalpha(rrect_mask(sw, sh, 76))
    ctx.paste(scr, (sx0, sy0))
    # 状态栏
    ctx.text((sx0 + 52, sy0 + 34), "9:41", 33, INK, bold=True, anchor="lm",
             latin=True, weight="sb")
    # 信号格
    for i in range(4):
        bx = sx1 - 178 + i * 13
        ctx.d.rounded_rectangle(box([bx, sy0 + 44 - i * 6, bx + 8, sy0 + 46]),
                                sc(2.5), fill=INK + (255,))
    # Wi-Fi 扇形
    for r in (17, 11.5, 6):
        ctx.d.arc(box([sx1 - 112 - r, sy0 + 46 - r, sx1 - 112 + r,
                       sy0 + 46 + r]), 215, 325, fill=INK + (255,),
                  width=sc(3.6))
    ctx.ellipse([sx1 - 115, sy0 + 42, sx1 - 109, sy0 + 48], fill=INK)
    # 电池
    ctx.d.rounded_rectangle(box([sx1 - 92, sy0 + 24, sx1 - 44, sy0 + 48]),
                            sc(7), outline=(120, 100, 110, 255), width=sc(2))
    ctx.grad_pill([sx1 - 89, sy0 + 27, sx1 - 54, sy0 + 45], (110, 231, 160),
                  (34, 197, 94), r=5, shadow=False, sheen=False)
    ctx.d.rounded_rectangle(box([sx1 - 41, sy0 + 31, sx1 - 37, sy0 + 41]),
                            sc(2), fill=(120, 100, 110, 255))
    # 挖孔镜头（多层镜片 + 高光）
    cx, cy = W / 2, sy0 + 36
    ctx.ellipse([cx - 17, cy - 17, cx + 17, cy + 17], fill=(8, 8, 12))
    ctx.ellipse([cx - 12, cy - 12, cx + 12, cy + 12], fill=(22, 28, 48))
    ctx.ellipse([cx - 7, cy - 7, cx + 7, cy + 7], fill=(38, 64, 120))
    ctx.ellipse([cx - 3.5, cy - 3.5, cx + 3.5, cy + 3.5], fill=(10, 16, 34))
    ctx.ellipse([cx - 6, cy - 8, cx - 1, cy - 3], fill=(170, 210, 255))
    return sx0 + 46, sx1 - 46


def phone_finish(ctx):
    """屏幕玻璃反光 + 底部手势条（最后叠加）。"""
    sx0, sy0, sx1, sy1 = SCREEN
    sw, sh = sc(sx1 - sx0), sc(sy1 - sy0)
    glass = Image.new("RGBA", (sw, sh), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glass)
    gd.polygon([(sc(-80), 0), (sc(330), 0), (sc(60), sh), (sc(-260), sh)],
               fill=(255, 255, 255, 17))
    gd.polygon([(sc(390), 0), (sc(500), 0), (sc(230), sh), (sc(140), sh)],
               fill=(255, 255, 255, 10))
    glass = glass.filter(ImageFilter.GaussianBlur(sc(16)))
    glass.putalpha(Image.composite(glass.split()[3],
                                   Image.new("L", (sw, sh), 0),
                                   rrect_mask(sw, sh, 76)))
    ctx.paste(glass, (sx0, sy0))
    ctx.d.rounded_rectangle(box([W / 2 - 78, sy1 - 24, W / 2 + 78, sy1 - 15]),
                            sc(4.5), fill=(198, 150, 168, 255))


def header(ctx, page, title, x0, x1):
    """logo + My Love + 页码 + 大标题 + 粉色下划线。返回内容起始 y。"""
    draw_logo(ctx, x0, 118, 66)
    ctx.text((x0 + 82, 152), "My ", 40, INK, bold=True, anchor="lm",
             latin=True)
    ctx.text((x0 + 82 + ctx.text_w("My ", 40, True, latin=True), 152),
             "Love", 40, PINK, bold=True, anchor="lm", latin=True)
    # 页码胶囊
    label = f"{page} / 8"
    pw = ctx.text_w(label, 30, True, latin=True) + 44
    ctx.card([x1 - pw, 124, x1, 180], r=28, fill=(255, 240, 246), alpha=45)
    ctx.text((x1 - pw / 2, 153), label, 30, PINK_D, bold=True, anchor="mm",
             latin=True)
    # 标题（英文过长自动缩小）
    size = 52
    while ctx.text_w(title, size, True) > (x1 - x0 - 10) and size > 34:
        size -= 2
    ctx.text((W / 2, 252), title, size, INK, bold=True, anchor="mm")
    tw = min(ctx.text_w(title, size, True) * 0.42, 190)
    ctx.grad_pill([W / 2 - tw / 2, 288, W / 2 + tw / 2, 297],
                  PINK_L, PINK_D, r=4.5, shadow=False, sheen=False)
    return 330


# ---------------------------------------------------------------- 场景
def photo_scene(ctx, b, kind, r=22):
    """相册照片：渐变天空 + 太阳光晕 + 山/海/花/城市 + 玻璃光泽。"""
    w, h = sc(b[2] - b[0]), sc(b[3] - b[1])
    palettes = {
        "sunset": ((255, 196, 140), (244, 130, 160), (122, 62, 112),
                   (74, 36, 84)),
        "sea": ((168, 224, 248), (94, 186, 232), (28, 120, 190),
                (18, 92, 158)),
        "mount": ((196, 228, 250), (140, 190, 228), (70, 110, 150),
                  (44, 62, 104)),
        "field": ((226, 246, 196), (176, 228, 150), (96, 186, 96),
                  (58, 150, 78)),
        "city": ((250, 214, 196), (232, 164, 178), (110, 74, 104),
                 (66, 44, 78)),
        "bloom": ((255, 226, 236), (255, 196, 216), (150, 200, 130),
                  (96, 168, 96)),
        "live": ((255, 214, 196), (250, 176, 196), (110, 76, 140),
                 (58, 40, 96)),
    }
    top, mid, far, near = palettes[kind]
    img = vgrad(w, h, top, mid).convert("RGBA")
    d = ImageDraw.Draw(img, "RGBA")
    rnd = random.Random(hash(kind) & 0xffff)
    # 太阳 + 光晕
    sunx, suny, sunr = w * 0.72, h * 0.30, min(w, h) * 0.15
    halo = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(halo).ellipse(
        [sunx - sunr * 2.4, suny - sunr * 2.4, sunx + sunr * 2.4,
         suny + sunr * 2.4], fill=(255, 248, 214, 120))
    img.alpha_composite(halo.filter(ImageFilter.GaussianBlur(sc(10))))
    d = ImageDraw.Draw(img, "RGBA")
    d.ellipse([sunx - sunr, suny - sunr, sunx + sunr, suny + sunr],
              fill=(255, 250, 224, 255))

    def ridge(base_y, amp, color, seed):
        r2 = random.Random(seed)
        pts = [(0, h)]
        x = 0
        while x < w:
            pts.append((x, base_y - r2.uniform(0, amp)))
            x += w / r2.uniform(5, 8)
        pts += [(w, base_y - r2.uniform(0, amp)), (w, h)]
        d.polygon(pts, fill=color + (255,))

    if kind == "sea":
        d.rectangle([0, h * 0.52, w, h], fill=far + (255,))
        for _ in range(46):  # 波光
            y = rnd.uniform(h * 0.56, h * 0.96)
            x = rnd.uniform(0, w * 0.9)
            ln = rnd.uniform(w * 0.05, w * 0.16)
            d.line([(x, y), (x + ln, y)], fill=(255, 255, 255, 110),
                   width=max(1, sc(1.6)))
        d.polygon([(0, h), (w * 0.42, h * 0.60), (w * 0.62, h)],
                  fill=(240, 214, 168, 255))  # 沙滩
    elif kind in ("field", "bloom"):
        d.rectangle([0, h * 0.55, w, h], fill=far + (255,))
        cols = [(255, 105, 150), (255, 200, 60), (255, 255, 255),
                (196, 120, 255), (255, 140, 90)]
        for _ in range(240):
            x, y = rnd.uniform(0, w), rnd.uniform(h * 0.57, h * 0.99)
            rr = sc(rnd.uniform(2.2, 5.2)) * (0.5 + y / h)
            d.ellipse([x - rr, y - rr, x + rr, y + rr],
                      fill=rnd.choice(cols) + (235,))
    elif kind == "city":
        x = 0
        while x < w:
            bw = rnd.uniform(w * 0.10, w * 0.20)
            bh = rnd.uniform(h * 0.34, h * 0.62)
            d.rectangle([x, h - bh, x + bw, h], fill=far + (255,))
            for wy in range(int(h - bh + sc(8)), int(h - sc(8)), sc(15)):
                for wx in range(int(x + sc(6)), int(x + bw - sc(6)), sc(13)):
                    if rnd.random() < 0.45:
                        d.rectangle([wx, wy, wx + sc(5), wy + sc(7)],
                                    fill=(255, 220, 140, 235))
            x += bw + sc(4)
        d.rectangle([0, h * 0.94, w, h], fill=near + (255,))
    else:
        ridge(h * 0.62, h * 0.20, far, 11)
        ridge(h * 0.84, h * 0.18, near, 23)
        if kind == "live":
            for _ in range(26):
                y = rnd.uniform(h * 0.86, h * 0.97)
                x = rnd.uniform(0, w * 0.88)
                d.line([(x, y), (x + rnd.uniform(w * 0.04, w * 0.12), y)],
                       fill=(255, 220, 235, 120), width=max(1, sc(1.6)))
    # 玻璃光泽 + 圆角
    gloss = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(gloss).polygon(
        [(-w * 0.2, 0), (w * 0.45, 0), (w * 0.05, h), (-w * 0.5, h)],
        fill=(255, 255, 255, 30))
    img.alpha_composite(gloss.filter(ImageFilter.GaussianBlur(sc(8))))
    img.putalpha(rrect_mask(w, h, r))
    ctx.shadow(b, r, blur=10, alpha=65, dy=5, color=(110, 50, 80))
    ctx.paste(img, (b[0], b[1]))


def draw_map(ctx, b, lang, fence=False):
    """写实风格地图：街区/公园/河流/道路/轨迹/定位针。"""
    w, h = sc(b[2] - b[0]), sc(b[3] - b[1])
    img = Image.new("RGBA", (w, h), (238, 240, 230, 255))
    d = ImageDraw.Draw(img, "RGBA")
    rnd = random.Random(42)
    # 街区底色块
    for _ in range(60):
        x, y = rnd.uniform(0, w), rnd.uniform(0, h)
        bw, bh = rnd.uniform(w * 0.06, w * 0.16), rnd.uniform(h * 0.05, h * 0.12)
        c = rnd.choice([(232, 234, 220), (240, 238, 226), (226, 232, 214),
                        (242, 236, 224)])
        d.rounded_rectangle([x, y, x + bw, y + bh],
                            max(1, min(sc(6), int(bh / 2) - 1)),
                            fill=c + (255,))
    # 公园
    for (px, py, pw, ph) in [(0.04, 0.06, 0.30, 0.30), (0.68, 0.55, 0.30, 0.34),
                             (0.06, 0.66, 0.24, 0.26)]:
        d.rounded_rectangle([w * px, h * py, w * (px + pw), h * (py + ph)],
                            sc(26), fill=(186, 224, 170, 255))
        for _ in range(26):
            x = rnd.uniform(w * px, w * (px + pw))
            y = rnd.uniform(h * py, h * (py + ph))
            r = sc(rnd.uniform(4, 9))
            d.ellipse([x - r, y - r, x + r, y + r],
                      fill=rnd.choice([(140, 200, 128), (112, 186, 112),
                                       (164, 216, 150)]) + (255,))
    # 河流（渐变感：宽描边多层）
    river = [(w * -0.05, h * 0.78), (w * 0.12, h * 0.72), (w * 0.28, h * 0.68),
             (w * 0.42, h * 0.71), (w * 0.56, h * 0.70), (w * 0.72, h * 0.62),
             (w * 0.88, h * 0.62), (w * 1.05, h * 0.66)]
    for wd, c in [(sc(46), (168, 214, 240)), (sc(36), (140, 198, 236)),
                  (sc(20), (116, 184, 230))]:
        d.line(river, fill=c + (255,), width=wd, joint="curve")
    # 道路网：描边 + 白面 + 中心虚线
    roads_v = [0.16, 0.38, 0.60, 0.82]
    roads_h = [0.18, 0.42, 0.86]
    diag = [(w * 0.02, h * 0.98), (w * 0.45, h * 0.40), (w * 0.98, h * 0.10)]
    for fx in roads_v:
        x = w * fx + rnd.uniform(-8, 8)
        d.line([(x, 0), (x + w * 0.03, h)], fill=(206, 200, 188, 255),
               width=sc(17))
        d.line([(x, 0), (x + w * 0.03, h)], fill=(255, 255, 255, 255),
               width=sc(13))
    for fy in roads_h:
        y = h * fy
        d.line([(0, y), (w, y - h * 0.03)], fill=(206, 200, 188, 255),
               width=sc(17))
        d.line([(0, y), (w, y - h * 0.03)], fill=(255, 255, 255, 255),
               width=sc(13))
    d.line(diag, fill=(232, 196, 140, 255), width=sc(21), joint="curve")
    d.line(diag, fill=(255, 214, 150, 255), width=sc(16), joint="curve")
    for i in range(28):  # 主干道中心虚线
        t = i / 28
        x = w * (0.02 + 0.96 * t)
        y = h * (0.98 - 0.88 * t) if t < 0.45 else h * (0.40 - 0.30 *
                                                      (t - 0.45) / 0.55)
        d.ellipse([x - sc(2), y - sc(2), x + sc(2), y + sc(2)],
                  fill=(255, 255, 255, 220))
    img.putalpha(rrect_mask(w, h, 28))
    ctx.shadow(b, 28, blur=12, alpha=70, dy=6, color=(90, 70, 60))
    ctx.paste(img, (b[0], b[1]))
    ctx.d.rounded_rectangle(box(b), sc(28), outline=(255, 255, 255, 255),
                            width=sc(2.5))
    if fence:
        return
    # 路名标签
    ctx.text((b[0] + 168, b[1] + 52), "幸福路" if lang == "zh" else "Xingfu Rd",
             21, (120, 124, 110), anchor="mm")
    ctx.text((b[0] + (b[2] - b[0]) * 0.80, b[1] + (b[3] - b[1]) * 0.90),
             "滨河公园" if lang == "zh" else "Riverside Park", 21,
             (88, 140, 92), anchor="mm")


def map_pin(ctx, cx, cy, label, c1, c2, r=30):
    """地图定位针：针形 + 头像圆 + 脉冲圈。"""
    for rr, a in [(r * 1.9, 34), (r * 1.45, 52)]:
        ctx.d.ellipse(box([cx - rr, cy - rr - 14, cx + rr, cy + rr - 14]),
                      fill=PINK + (a,))
    ctx.shadow([cx - r, cy - r - 26, cx + r, cy + 30], r, blur=9, alpha=90,
               dy=6, color=(120, 30, 60))
    ctx.poly([(cx - r * 0.55, cy + 2), (cx + r * 0.55, cy + 2),
              (cx, cy + 44)], c2)
    ctx.grad_pill([cx - r, cy - r - 26, cx + r, cy + r - 26], c1, c2, r=r,
                  shadow=False)
    ctx.d.ellipse(box([cx - r, cy - r - 26, cx + r, cy + r - 26]),
                  outline=(255, 255, 255, 255), width=sc(3.5))
    ctx.text((cx, cy - 25), label, r * 0.92, (255, 255, 255), bold=True,
             anchor="mm", latin=len(label) == 1 and label.isascii())


def input_field(ctx, b, placeholder, size=27):
    ctx.d.rounded_rectangle(box(b), sc(20), fill=(255, 250, 251, 255),
                            outline=LINE + (255,), width=sc(1.6))
    ctx.line([(b[0] + 22, b[1] + 2), (b[2] - 22, b[1] + 2)],
             (243, 222, 230), 2)  # 内凹顶影
    ctx.text((b[0] + 26, (b[1] + b[3]) / 2), placeholder, size, FAINT,
             anchor="lm")


def label(ctx, x, y, s, size=27):
    ctx.text((x, y), s, size, INK, bold=True, anchor="lm")


# ---------------------------------------------------------------- 文案
T = {
    "zh": {
        "start_t": "注册 / 登录", "tab1": "邮箱注册", "tab2": "手机号注册",
        "email": "邮箱", "email_ph": "请输入邮箱",
        "code": "邮箱验证码（6 位数字）", "code_ph": "验证码",
        "get_code": "获取验证码", "pwd": "密码", "pwd_ph": "设置密码 · 记住它",
        "signup": "注册并登录", "have": "已有账号？直接登录",
        "guest": "游客进入 ›", "banner": "家人同意后，才开始共享",
        "group_t": "建群 · 加好友", "create": "创建新群组", "invite": "邀请码",
        "share": "分享", "join": "加入群组", "join_ph": "填写邀请码 ›",
        "friends": "好友", "friends_sub": "搜索手机号 / 邮箱发送请求",
        "mom": "妈妈", "dad": "爸爸", "member": "群成员",
        "group_note": "对方同意后，即可在群组里选择他",
        "group_note2": "邀请码只发给家人，不要发给陌生人",
        "loc_t": "位置地图", "mom_just": "妈妈", "mom_sub": "刚刚 · 320 米",
        "me": "我", "layers": ["标准", "卫星", "谷歌", "路况"],
        "my_loc": "我的位置", "nav": "导航找她",
        "req_t": "点功能 · 选家人", "feat": "功能",
        "feat_sub": "对方同意后开始",
        "feats": ["位置", "相册", "截屏", "实时屏幕", "摄像头", "麦克风",
                  "应用情况", "更多功能"],
        "pick": "再选一位家人",
        "eye_t": "图标变深表示正在使用", "eye_s": "离开查看页面，共享自动停止",
        "con_t": "对方同意后才开始", "con_req": "妈妈请求互通",
        "con_sub": "双方都可查看已同意的功能",
        "con_items": ["位置", "相册", "实时屏幕", "摄像头", "麦克风",
                      "保存到保险库"],
        "con_note": "不想继续时，在设置里随时关闭 · 长期授权在设置中管理",
        "decline": "拒绝", "agree": "同意",
        "view_t": "相册 · 屏幕 · 摄像头", "album": "相册",
        "live": "实时屏幕 / 摄像头", "live_badge": "实时",
        "album_note": "点照片全屏 · 左右滑换张",
        "clarity": ["流畅", "默认", "高清", "超清"],
        "mic": "麦克风 · 扬声器", "stop": "停止",
        "safe_t": "SOS · 围栏 · 群聊", "sos_sub": "紧急求助 · 全群组",
        "fence_sub": "地点围栏 · 出圈提醒", "chat": "群聊",
        "chat_msg": "我到家了，放心吧", "chat_reply": "好的，路上慢点",
        "vault_t": "保险库", "vault_h": "保存内容按类型分文件夹",
        "vault_s": "加密保存在本机 · 应用锁保护",
        "folders": [("屏幕录制", "12 项"), ("摄像头录制", "8 项"),
                    ("录音", "5 项"), ("截屏", "23 项"),
                    ("相册照片", "46 项"), ("定位快照", "9 项")],
        "mask": "验证码 / 银行卡 / 敏感应用自动打码",
        "vault_note": "在主页或设置页顶部打开",
    },
    "en": {
        "start_t": "Sign up / Log in", "tab1": "Email", "tab2": "Phone",
        "email": "Email", "email_ph": "Enter your email",
        "code": "Email code (6 digits)", "code_ph": "Code",
        "get_code": "Get code", "pwd": "Password",
        "pwd_ph": "Set a password · remember it",
        "signup": "Sign up & log in", "have": "Have an account? Log in",
        "guest": "Guest ›", "banner": "Sharing starts only after family agrees",
        "group_t": "Groups · Friends", "create": "Create a group",
        "invite": "Code", "share": "Share", "join": "Join a group",
        "join_ph": "Enter code ›", "friends": "Friends",
        "friends_sub": "Search phone / email to send a request",
        "mom": "Mom", "dad": "Dad", "member": "Group member",
        "group_note": "After they agree, pick them in the group",
        "group_note2": "Send the invite code to family only",
        "loc_t": "Location map", "mom_just": "Mom",
        "mom_sub": "Just now · 320 m", "me": "Me",
        "layers": ["Standard", "Satellite", "Google", "Traffic"],
        "my_loc": "My location", "nav": "Navigate",
        "req_t": "Pick a feature", "feat": "Features",
        "feat_sub": "Starts after they agree",
        "feats": ["Location", "Album", "Snapshot", "Live screen", "Camera",
                  "Mic", "App use", "More"],
        "pick": "Then choose a family member",
        "eye_t": "A darker icon means it is in use",
        "eye_s": "Leaving the viewing page stops sharing",
        "con_t": "Only after they agree", "con_req": "Mom requests sharing",
        "con_sub": "Both sides can view approved features",
        "con_items": ["Location", "Album", "Live screen", "Camera",
                      "Microphone", "Save to vault"],
        "con_note": "Turn off anytime in Settings · Long-term access there too",
        "decline": "Decline", "agree": "Agree",
        "view_t": "Album · Screen · Camera", "album": "Album",
        "live": "Live screen / Camera", "live_badge": "LIVE",
        "album_note": "Tap for full screen · swipe to switch",
        "clarity": ["Smooth", "Default", "HD", "Ultra"],
        "mic": "Mic · Speaker", "stop": "Stop",
        "safe_t": "SOS · Fence · Chat", "sos_sub": "Emergency · all groups",
        "fence_sub": "Geofence · exit alert", "chat": "Group chat",
        "chat_msg": "I am home, do not worry",
        "chat_reply": "Okay, take care on the road",
        "vault_t": "Vault", "vault_h": "Saved items sorted by type",
        "vault_s": "Encrypted on this phone · app lock",
        "folders": [("Screen recordings", "12 items"),
                    ("Camera recordings", "8 items"), ("Audio", "5 items"),
                    ("Snapshots", "23 items"), ("Album photos", "46 items"),
                    ("Location snapshots", "9 items")],
        "mask": "Codes / bank cards / sensitive apps auto-masked",
        "vault_note": "Open Vault from Home or the top of Settings",
    },
}



# ---------------------------------------------------------------- 页面
def page_start(ctx, t, x0, x1):
    y = header(ctx, 1, t["start_t"], x0, x1)
    # 分段选择
    ctx.card([x0, y + 14, x1, y + 84], r=35, fill=(253, 233, 240), alpha=40)
    mid = (x0 + x1) / 2
    ctx.grad_pill([x0 + 6, y + 20, mid - 4, y + 78], (244, 90, 138),
                  (205, 25, 80))
    ctx.text(((x0 + mid) / 2, y + 50), t["tab1"], 30, (255, 255, 255),
             bold=True, anchor="mm")
    ctx.text(((mid + x1) / 2, y + 50), t["tab2"], 30, MUTED, bold=True,
             anchor="mm")
    label(ctx, x0 + 4, y + 128, t["email"])
    input_field(ctx, [x0, y + 150, x1, y + 222], t["email_ph"])
    label(ctx, x0 + 4, y + 262, t["code"])
    input_field(ctx, [x0, y + 284, x0 + 452, y + 356], t["code_ph"])
    ctx.pill_button([x0 + 472, y + 284, x1, y + 356], t["get_code"], 28)
    label(ctx, x0 + 4, y + 396, t["pwd"])
    input_field(ctx, [x0, y + 418, x1, y + 490], t["pwd_ph"])
    # 密码小眼睛
    icon_eye(ctx, x1 - 46, y + 454, 34, FAINT)
    ctx.pill_button([x0, y + 522, x1, y + 600], t["signup"], 33)
    ctx.text((x0 + 4, y + 630), t["have"], 27, PINK_D, bold=True, anchor="lm")
    ctx.text((x1 - 4, y + 630), t["guest"], 27, MUTED, bold=True, anchor="rm")
    # 底部横幅照片 + 玻璃字条（底边 y+724=1054，不压手势条）
    photo_scene(ctx, [x0, y + 658, x1, y + 724], "sunset", r=24)
    ctx.d.rounded_rectangle(box([x0, y + 680, x1, y + 724]), sc(24),
                            fill=(52, 24, 44, 212))
    ctx.d.rectangle(box([x0, y + 680, x1, y + 704]), fill=(52, 24, 44, 212))
    icon_heart(ctx, x0 + 40, y + 703, 17, PINK_L)
    size = 28
    while ctx.text_w(t["banner"], size, True) > x1 - x0 - 96 and size > 20:
        size -= 1
    ctx.text((x0 + 68, y + 704), t["banner"], size, (255, 240, 246),
             bold=True, anchor="lm")


def member_row(ctx, t, x0, x1, y, who):
    ctx.card([x0, y, x1, y + 96], r=26)
    if who == "mom":
        avatar(ctx, x0 + 58, y + 48, 36, "妈" if ctx.lang == "zh" else "M",
               (255, 150, 180), (219, 39, 91))
        name = t["mom"]
    else:
        avatar(ctx, x0 + 58, y + 48, 36, "爸" if ctx.lang == "zh" else "D",
               (130, 190, 250), (37, 99, 235))
        name = t["dad"]
    ctx.text((x0 + 116, y + 34), name, 31, INK, bold=True, anchor="lm")
    ctx.text((x0 + 116, y + 68), t["member"], 23, MUTED, anchor="lm")
    check_badge(ctx, x1 - 52, y + 48, 24)


def page_group(ctx, t, x0, x1):
    y = header(ctx, 2, t["group_t"], x0, x1)
    ctx.card([x0, y + 14, x1, y + 186], r=28)
    label(ctx, x0 + 30, y + 52, t["create"], 30)
    ctx.text((x0 + 30, y + 92), t["invite"], 24, MUTED, anchor="lm")
    # 邀请码数字格
    code = "862419"
    cw = 58
    for i, ch in enumerate(code):
        bx = x0 + 128 + i * (cw + 8)
        ctx.d.rounded_rectangle(box([bx, y + 80, bx + cw, y + 160]), sc(16),
                                fill=(255, 243, 247, 255),
                                outline=LINE + (255,), width=sc(1.6))
        ctx.text((bx + cw / 2, y + 121), ch, 40, PINK_D, bold=True,
                 anchor="mm", latin=True)
    ctx.pill_button([x1 - 148, y + 90, x1 - 28, y + 152], t["share"], 27)
    # 加入群组
    ctx.card([x0, y + 210, x1, y + 322], r=28)
    label(ctx, x0 + 30, y + 250, t["join"], 30)
    ctx.text((x1 - 30, y + 286), t["join_ph"], 26, PINK_D, bold=True,
             anchor="rm")
    ctx.line([(x0 + 30, y + 286), (x1 - 250, y + 286)], LINE, 2)
    # 好友
    label(ctx, x0 + 4, y + 364, t["friends"], 30)
    ctx.text((x0 + 4, y + 400), t["friends_sub"], 23, MUTED, anchor="lm")
    icon_search(ctx, x1 - 36, y + 378, 30)
    member_row(ctx, t, x0, x1, y + 428, "mom")
    member_row(ctx, t, x0, x1, y + 540, "dad")
    # 提示卡
    ctx.card([x0, y + 650, x1, y + 726], r=26, fill=(240, 250, 244),
             line_c=(196, 232, 210))
    check_badge(ctx, x0 + 44, y + 688, 21)
    size = 26
    while ctx.text_w(t["group_note"], size, True) > x1 - x0 - 110 and size > 19:
        size -= 1
    ctx.text((x0 + 82, y + 674), t["group_note"], size, (30, 110, 70),
             bold=True, anchor="lm")
    ctx.text((x0 + 82, y + 706), t["group_note2"], 22, MUTED, anchor="lm")


def page_location(ctx, t, x0, x1):
    y = header(ctx, 3, t["loc_t"], x0, x1)
    mb = [x0, y + 14, x1, y + 520]
    draw_map(ctx, mb, ctx.lang)
    # 轨迹发光线（我 → 妈妈）
    me = (x0 + 150, y + 430)
    mom = (x1 - 190, y + 190)
    route = [me, (x0 + 250, y + 380), (x0 + 360, y + 330),
             (x0 + 440, y + 262), mom]
    for wd, c, a in [(13, PINK_L, 90), (7, PINK, 255)]:
        ctx.d.line([(sc(px), sc(py)) for px, py in route], fill=c + (a,),
                   width=sc(wd), joint="curve")
    for px, py in route[1:-1]:
        ctx.ellipse([px - 8, py - 8, px + 8, py + 8], fill=(255, 255, 255))
        ctx.ellipse([px - 5, py - 5, px + 5, py + 5], fill=PINK)
    # 我的位置蓝点
    for rr, a in [(34, 40), (22, 70)]:
        ctx.d.ellipse(box([me[0] - rr, me[1] - rr, me[0] + rr, me[1] + rr]),
                      fill=(59, 130, 246, a))
    ctx.grad_pill([me[0] - 15, me[1] - 15, me[0] + 15, me[1] + 15],
                  (130, 190, 250), (37, 99, 235), r=15, shadow=False)
    ctx.d.ellipse(box([me[0] - 15, me[1] - 15, me[0] + 15, me[1] + 15]),
                  outline=(255, 255, 255, 255), width=sc(3.5))
    ctx.card([me[0] - 34, me[1] + 24, me[0] + 34, me[1] + 62], r=19,
             alpha=50)
    ctx.text((me[0], me[1] + 44), t["me"], 24, INK, bold=True, anchor="mm")
    # 妈妈针 + 信息气泡
    map_pin(ctx, mom[0], mom[1], "妈" if ctx.lang == "zh" else "M",
            (255, 150, 180), (219, 39, 91), r=32)
    bw = 196 if ctx.lang == "zh" else 216
    ctx.card([mom[0] - bw - 26, mom[1] - 96, mom[0] - 26, mom[1] - 22],
             r=20, alpha=70)
    ctx.poly([(mom[0] - 30, mom[1] - 52), (mom[0] - 30, mom[1] - 34),
              (mom[0] - 12, mom[1] - 43)], CARD)
    ctx.text((mom[0] - bw - 2, mom[1] - 74), t["mom_just"], 27, INK,
             bold=True, anchor="lm")
    ctx.text((mom[0] - bw - 2, mom[1] - 42), t["mom_sub"], 22, MUTED,
             anchor="lm")
    # 缩放 / 指南针控件
    ctx.card([x1 - 76, y + 40, x1 - 20, y + 148], r=18, alpha=60)
    ctx.text((x1 - 48, y + 68), "+", 34, INK, bold=True, anchor="mm",
             latin=True)
    ctx.line([(x1 - 66, y + 94), (x1 - 30, y + 94)], LINE, 2)
    ctx.text((x1 - 48, y + 122), "-", 34, INK, bold=True, anchor="mm",
             latin=True)
    ctx.card([x0 + 20, y + 40, x0 + 76, y + 96], r=28, alpha=60)
    ctx.poly([(x0 + 48, y + 52), (x0 + 58, y + 74), (x0 + 48, y + 68),
              (x0 + 38, y + 74)], PINK)
    ctx.text((x0 + 48, y + 84), "N", 17, MUTED, bold=True, anchor="mm",
             latin=True)
    # 图层胶囊
    lw = (x1 - x0 - 3 * 14) / 4
    for i, name in enumerate(t["layers"]):
        bx = x0 + i * (lw + 14)
        if i == 1:
            ctx.pill_button([bx, y + 548, bx + lw, y + 610], name, 26)
        else:
            ctx.pill_button([bx, y + 548, bx + lw, y + 610], name, 26,
                            primary=False)
    # 底部按钮
    half = (x0 + x1) / 2
    ctx.pill_button([x0, y + 634, half - 10, y + 712], t["my_loc"], 30)
    icon_pin(ctx, x0 + 62, y + 672, 24, (255, 255, 255))
    ctx.pill_button([half + 10, y + 634, x1, y + 712], t["nav"], 30,
                    primary=False)


FEAT_ICONS = ["pin", "album", "corners", "live", "camera", "mic", "grid",
              "more"]


def feat_icon(ctx, kind, cx, cy, s=44):
    {"pin": icon_pin, "album": icon_album, "corners": icon_corners,
     "live": icon_live, "camera": icon_camera, "mic": icon_mic,
     "grid": icon_grid, "more": icon_more}[kind](ctx, cx, cy, s)


def page_request(ctx, t, x0, x1):
    y = header(ctx, 4, t["req_t"], x0, x1)
    label(ctx, x0 + 4, y + 34, t["feat"], 30)
    ctx.text((x1 - 4, y + 34), t["feat_sub"], 23, MUTED, anchor="rm")
    cw = (x1 - x0 - 3 * 16) / 4
    for i, name in enumerate(t["feats"]):
        bx = x0 + (i % 4) * (cw + 16)
        by = y + 62 + (i // 4) * 172
        selected = i == 4
        if selected:
            ctx.shadow([bx, by, bx + cw, by + 156], 28, blur=14, alpha=110,
                       dy=7, color=(200, 40, 90))
            ctx.d.rounded_rectangle(box([bx, by, bx + cw, by + 156]), sc(28),
                                    fill=(255, 238, 244, 255),
                                    outline=PINK + (255,), width=sc(3))
            check_badge(ctx, bx + cw - 24, by + 24, 17, PINK)
        else:
            ctx.card([bx, by, bx + cw, by + 156], r=28, alpha=55)
        feat_icon(ctx, FEAT_ICONS[i], bx + cw / 2, by + 62, 46)
        size = 26
        while ctx.text_w(name, size, True) > cw - 12 and size > 17:
            size -= 1
        ctx.text((bx + cw / 2, by + 126), name, size,
                 PINK_D if selected else INK, bold=True, anchor="mm")
    label(ctx, x0 + 4, y + 448, t["pick"], 30)
    half = (x0 + x1) / 2
    for j, who in enumerate(["mom", "dad"]):
        bx = x0 if j == 0 else half + 10
        bx1 = half - 10 if j == 0 else x1
        by = y + 478
        if j == 0:
            ctx.d.rounded_rectangle(box([bx, by, bx1, by + 108]), sc(28),
                                    fill=(255, 240, 246, 255),
                                    outline=PINK_L + (255,), width=sc(2.5))
            ctx.shadow([bx, by, bx1, by + 108], 28, blur=12, alpha=70, dy=6,
                       color=(200, 80, 120))
            ctx.d.rounded_rectangle(box([bx, by, bx1, by + 108]), sc(28),
                                    fill=(255, 240, 246, 255),
                                    outline=PINK_L + (255,), width=sc(2.5))
        else:
            ctx.card([bx, by, bx1, by + 108], r=28)
        if who == "mom":
            avatar(ctx, bx + 62, by + 54, 38,
                   "妈" if ctx.lang == "zh" else "M",
                   (255, 150, 180), (219, 39, 91))
        else:
            avatar(ctx, bx + 62, by + 54, 38,
                   "爸" if ctx.lang == "zh" else "D",
                   (130, 190, 250), (37, 99, 235))
        ctx.text((bx + 122, by + 55), t[who], 32, INK, bold=True, anchor="lm")
        if j == 0:
            check_badge(ctx, bx1 - 46, by + 54, 24)
    # 眼睛提示
    ctx.card([x0, y + 618, x1, y + 726], r=28, fill=(255, 244, 248))
    icon_eye(ctx, x0 + 62, y + 672, 40)
    size = 29
    while ctx.text_w(t["eye_t"], size, True) > x1 - x0 - 150 and size > 20:
        size -= 1
    ctx.text((x0 + 126, y + 652), t["eye_t"], size, INK, bold=True,
             anchor="lm")
    ctx.text((x0 + 126, y + 692), t["eye_s"], 24, MUTED, anchor="lm")



def page_consent(ctx, t, x0, x1):
    y = header(ctx, 5, t["con_t"], x0, x1)
    ctx.card([x0, y + 14, x1, y + 128], r=28, fill=(255, 240, 246))
    avatar(ctx, x0 + 66, y + 71, 40, "妈" if ctx.lang == "zh" else "M",
           (255, 150, 180), (219, 39, 91))
    size = 32
    while ctx.text_w(t["con_req"], size, True) > x1 - x0 - 160 and size > 22:
        size -= 1
    ctx.text((x0 + 130, y + 54), t["con_req"], size, INK, bold=True,
             anchor="lm")
    ctx.text((x0 + 130, y + 94), t["con_sub"], 23, MUTED, anchor="lm")
    icons = ["pin", "album", "live", "camera", "mic", "shield"]
    ctx.card([x0, y + 152, x1, y + 152 + 6 * 72], r=28)
    for i, name in enumerate(t["con_items"]):
        ry = y + 152 + i * 72
        if i:
            ctx.line([(x0 + 96, ry), (x1 - 30, ry)], (248, 228, 235), 2)
        cy = ry + 36
        # 图标小底座
        ctx.d.rounded_rectangle(box([x0 + 26, cy - 25, x0 + 76, cy + 25]),
                                sc(15), fill=(255, 238, 244, 255))
        if icons[i] == "shield":
            icon_shield_lock(ctx, x0 + 51, cy, 30)
        else:
            feat_icon(ctx, icons[i], x0 + 51, cy, 30)
        ctx.text((x0 + 98, cy), name, 30, INK, bold=True, anchor="lm")
        toggle(ctx, x1 - 104, cy, on=True, w=72, h=40)
    size = 24
    while ctx.text_w(t["con_note"], size) > x1 - x0 - 8 and size > 17:
        size -= 1
    ctx.text((W / 2, y + 618), t["con_note"], size, MUTED, anchor="mm")
    ctx.pill_button([x0, y + 648, x0 + 220, y + 726], t["decline"], 30,
                    primary=False)
    ctx.pill_button([x0 + 244, y + 648, x1, y + 726], t["agree"], 32)


def page_view(ctx, t, x0, x1):
    y = header(ctx, 6, t["view_t"], x0, x1)
    label(ctx, x0 + 4, y + 34, t["album"], 30)
    live_x = x0 + 368
    ctx.text((live_x + 4, y + 34), t["live"], 30, INK, bold=True, anchor="lm")
    kinds = ["sunset", "sea", "mount", "field", "city", "bloom"]
    tw, th = 162, 128
    for i, kind in enumerate(kinds):
        bx = x0 + (i % 2) * (tw + 14)
        by = y + 62 + (i // 2) * (th + 14)
        photo_scene(ctx, [bx, by, bx + tw, by + th], kind, r=20)
    # 实时大图
    lb = [live_x, y + 62, x1, y + 62 + 3 * th + 28]
    photo_scene(ctx, lb, "live", r=26)
    badge_w = ctx.text_w(t["live_badge"], 25, True) + 62
    ctx.grad_pill([lb[0] + 20, lb[1] + 20, lb[0] + 20 + badge_w, lb[1] + 72],
                  (244, 90, 138), (205, 25, 80), r=26)
    ctx.ellipse([lb[0] + 38, lb[1] + 38, lb[0] + 54, lb[1] + 54],
                fill=(255, 255, 255))
    ctx.text((lb[0] + 64, lb[1] + 47), t["live_badge"], 25, (255, 255, 255),
             bold=True, anchor="lm")
    icon_corners(ctx, (lb[0] + lb[2]) / 2, (lb[1] + lb[3]) / 2 - 10, 74,
                 (255, 255, 255), dot=False)
    # 相册说明 + 清晰度
    if ctx.lang == "zh":
        ctx.text((x0 + 4, y + 512), t["album_note"], 24, MUTED, anchor="lm")
    else:
        ctx.text((x0 + 4, y + 498), "Tap a photo for full screen", 22, MUTED,
                 anchor="lm")
        ctx.text((x0 + 4, y + 528), "Swipe left / right to switch", 22,
                 MUTED, anchor="lm")
    cw = (x1 - live_x - 3 * 12) / 4
    for i, name in enumerate(t["clarity"]):
        bx = live_x + i * (cw + 12)
        csize = 24
        while ctx.text_w(name, csize, True) > cw - 14 and csize > 15:
            csize -= 1
        ctx.pill_button([bx, y + 492, bx + cw, y + 550], name, csize,
                        primary=(i == 1))
    # 麦克风卡：波形 + 停止
    ctx.card([x0, y + 584, x1, y + 712], r=28)
    icon_mic(ctx, x0 + 92, y + 638, 40)
    ctx.text((x0 + 92, y + 692), t["mic"], 22, MUTED, anchor="mm")
    rnd = random.Random(5)
    wx0, wx1 = x0 + 196, x1 - 190
    n = 34
    for i in range(n):
        bx = wx0 + i * (wx1 - wx0) / n
        amp = (0.35 + 0.65 * abs(math.sin(i * 0.7))) * rnd.uniform(0.6, 1.0)
        hh = 14 + amp * 44
        c = PINK if i < n * 0.62 else (244, 180, 200)
        ctx.d.rounded_rectangle(box([bx, y + 648 - hh / 2, bx + 7,
                                     y + 648 + hh / 2]), sc(3.5),
                                fill=c + (255,))
    ctx.pill_button([x1 - 168, y + 612, x1 - 28, y + 684], t["stop"], 29)


def page_safety(ctx, t, x0, x1):
    y = header(ctx, 7, t["safe_t"], x0, x1)
    half = (x0 + x1) / 2
    # SOS 卡
    ctx.card([x0, y + 14, half - 10, y + 356], r=30)
    cx, cy, r = (x0 + half - 10) / 2, y + 150, 96
    for rr, a in [(r + 34, 30), (r + 18, 46)]:
        ctx.d.ellipse(box([cx - rr, cy - rr, cx + rr, cy + rr]),
                      fill=PINK + (a,))
    ctx.shadow([cx - r, cy - r, cx + r, cy + r], r, blur=18, alpha=130, dy=10,
               color=(180, 20, 70))
    ctx.grad_pill([cx - r, cy - r, cx + r, cy + r], (255, 120, 160),
                  (205, 25, 80), r=r, shadow=False)
    ctx.d.ellipse(box([cx - r + 9, cy - r + 9, cx + r - 9, cy + r - 9]),
                  outline=(255, 255, 255, 120), width=sc(2.5))
    ctx.text((cx, cy + 2), "SOS", 62, (255, 255, 255), bold=True, anchor="mm",
             latin=True)
    ctx.text((cx, y + 302), t["sos_sub"], 26, PINK_D, bold=True, anchor="mm")
    # 围栏卡（小地图 + 多边形）
    fb = [half + 10, y + 14, x1, y + 356]
    ctx.card(fb, r=30)
    mb = [fb[0] + 18, fb[1] + 18, fb[2] - 18, fb[3] - 74]
    draw_map(ctx, mb, ctx.lang, fence=True)
    fcx, fcy = (mb[0] + mb[2]) / 2, (mb[1] + mb[3]) / 2
    poly = [(fcx - 104, fcy - 84), (fcx + 30, fcy - 112), (fcx + 112, fcy - 30),
            (fcx + 84, fcy + 92), (fcx - 62, fcy + 104), (fcx - 116, fcy + 10)]
    ctx.d.polygon([(sc(px), sc(py)) for px, py in poly], fill=PINK + (38,))
    ctx.d.line([(sc(px), sc(py)) for px, py in poly + [poly[0]]],
               fill=PINK + (255,), width=sc(4.5), joint="curve")
    for px, py in poly:
        ctx.ellipse([px - 8, py - 8, px + 8, py + 8], fill=(255, 255, 255))
        ctx.ellipse([px - 4.5, py - 4.5, px + 4.5, py + 4.5], fill=PINK)
    map_pin(ctx, fcx, fcy + 16, "妈" if ctx.lang == "zh" else "M",
            (255, 150, 180), (219, 39, 91), r=27)
    ctx.text(((fb[0] + fb[2]) / 2, fb[3] - 38), t["fence_sub"], 26, PINK_D,
             bold=True, anchor="mm")
    # 群聊卡
    ctx.card([x0, y + 386, x1, y + 726], r=30)
    icon_chat(ctx, x0 + 58, y + 436, 34)
    ctx.text((x0 + 108, y + 438), t["chat"], 31, INK, bold=True, anchor="lm")
    ctx.grad_pill([x1 - 75, y + 415, x1 - 29, y + 461], PINK_L, PINK_D,
                  r=23, shadow=False)
    ctx.text((x1 - 52, y + 439), "3", 26, (255, 255, 255), bold=True,
             anchor="mm", latin=True)
    # 对方气泡
    avatar(ctx, x0 + 58, y + 534, 34, "妈" if ctx.lang == "zh" else "M",
           (255, 150, 180), (219, 39, 91), online=False)
    bw = ctx.text_w(t["chat_msg"], 28) + 56
    ctx.card([x0 + 112, y + 498, x0 + 112 + bw, y + 572], r=24, alpha=50)
    ctx.poly([(x0 + 116, y + 524), (x0 + 116, y + 546), (x0 + 98, y + 535)],
             CARD)
    ctx.text((x0 + 140, y + 536), t["chat_msg"], 28, INK, anchor="lm")
    # 我的回复气泡
    bw2 = ctx.text_w(t["chat_reply"], 28) + 56
    ctx.grad_pill([x1 - 30 - bw2, y + 602, x1 - 30, y + 676], (255, 170, 198),
                  (244, 114, 152), r=24)
    ctx.poly([(x1 - 34, y + 628), (x1 - 34, y + 650), (x1 - 16, y + 639)],
             (248, 140, 175))
    ctx.text((x1 - 30 - bw2 + 28, y + 640), t["chat_reply"], 28,
             (255, 255, 255), bold=True, anchor="lm")


def page_vault(ctx, t, x0, x1):
    y = header(ctx, 8, t["vault_t"], x0, x1)
    ctx.card([x0, y + 14, x1, y + 142], r=28, fill=(255, 240, 246))
    draw_logo(ctx, x0 + 28, y + 36, 84)
    size = 31
    while ctx.text_w(t["vault_h"], size, True) > x1 - x0 - 170 and size > 21:
        size -= 1
    ctx.text((x0 + 140, y + 60), t["vault_h"], size, INK, bold=True,
             anchor="lm")
    ctx.text((x0 + 140, y + 102), t["vault_s"], 24, MUTED, anchor="lm")
    cw = (x1 - x0 - 18) / 2
    for i, (name, count) in enumerate(t["folders"]):
        bx = x0 + (i % 2) * (cw + 18)
        by = y + 168 + (i // 2) * 138
        ctx.card([bx, by, bx + cw, by + 122], r=26, alpha=55)
        folder(ctx, bx + 24, by + 30, 84, 62)
        size = 28
        while ctx.text_w(name, size, True) > cw - 140 and size > 18:
            size -= 1
        ctx.text((bx + 128, by + 48), name, size, INK, bold=True, anchor="lm")
        ctx.text((bx + 128, by + 86), count, 23, MUTED, anchor="lm")
    ctx.card([x0, y + 596, x1, y + 668], r=26, fill=(255, 244, 248))
    icon_shield_lock(ctx, x0 + 48, y + 632, 30)
    size = 27
    while ctx.text_w(t["mask"], size, True) > x1 - x0 - 120 and size > 18:
        size -= 1
    ctx.text(((x0 + x1) / 2 + 26, y + 633), t["mask"], size, PINK_D,
             bold=True, anchor="mm")
    ctx.text((W / 2, y + 708), t["vault_note"], 24, MUTED, anchor="mm")


PAGES = [("start", page_start), ("group", page_group),
         ("location", page_location), ("request", page_request),
         ("consent", page_consent), ("view", page_view),
         ("safety", page_safety), ("vault", page_vault)]


def render(lang, name, fn, seed):
    ctx = Ctx(lang)
    background(ctx, seed=seed)
    x0, x1 = phone_frame(ctx)
    fn(ctx, T[lang], x0, x1)
    phone_finish(ctx)
    out = ctx.img.resize((W, H), Image.LANCZOS)
    folder_name = "drawable-nodpi" if lang == "zh" else "drawable-en-nodpi"
    path = os.path.join(RES, folder_name, f"onboarding_{name}.jpg")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    out.save(path, quality=92, subsampling=1)
    print(path, os.path.getsize(path))
    return path


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default=None)
    ap.add_argument("--lang", default=None, choices=["zh", "en"])
    args = ap.parse_args()
    for lang in ([args.lang] if args.lang else ["zh", "en"]):
        for i, (name, fn) in enumerate(PAGES):
            if args.only and name != args.only:
                continue
            render(lang, name, fn, seed=7 + i * 13)


if __name__ == "__main__":
    main()
