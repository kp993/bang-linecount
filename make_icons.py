#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成「邦 / 流水线计数」品牌图标（传统图标 + 自适应前景 + 预览图）。"""
import os
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ROOT, "app", "src", "main", "res")
ASSETS = os.path.join(ROOT, "bang-assets")
FONT_BOLD = r"C:\Windows\Fonts\msyhbd.ttc"
FONT_REG = r"C:\Windows\Fonts\msyh.ttc"

GREEN = (27, 77, 62)
CREAM = (232, 245, 238)
GOLD = (239, 191, 87)

os.makedirs(ASSETS, exist_ok=True)


def font(path, size):
    return ImageFont.truetype(path, size)


def centered(draw, box, text, fnt, fill, y_offset=0):
    x0, y0, x1, y1 = box
    bbox = draw.textbbox((0, 0), text, font=fnt)
    w = bbox[2] - bbox[0]
    h = bbox[3] - bbox[1]
    x = x0 + (x1 - x0 - w) / 2 - bbox[0]
    y = y0 + (y1 - y0 - h) / 2 - bbox[1] + y_offset
    draw.text((x, y), text, font=fnt, fill=fill)


def glyph(img, size, box_top, box_bottom, sub_bottom, scale=1.0):
    d = ImageDraw.Draw(img)
    f_bang = font(FONT_BOLD, int(size * 0.42 * scale))
    f_sub = font(FONT_REG, int(size * 0.085 * scale))
    centered(d, (0, int(size * box_top), size, int(size * box_bottom)), "邦", f_bang, CREAM + (255,))
    centered(d, (0, int(size * sub_bottom[0]), size, int(size * sub_bottom[1])), "流水线计数", f_sub, GOLD + (255,))


def legacy_icon(size):
    img = Image.new("RGBA", (size, size), GREEN + (255,))
    glyph(img, size, 0.12, 0.60, (0.62, 0.88))
    return img


def adaptive_foreground(size):
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    glyph(img, size, 0.22, 0.62, (0.64, 0.84), scale=0.86)
    return img


densities = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
for name, sz in densities.items():
    folder = os.path.join(RES, "mipmap-" + name)
    os.makedirs(folder, exist_ok=True)
    legacy_icon(sz).save(os.path.join(folder, "ic_launcher.png"))
    adaptive_foreground(sz).save(os.path.join(folder, "ic_launcher_foreground.png"))
    print("icon", name, sz)

preview = Image.new("RGB", (760, 340), (245, 245, 242))
pd = ImageDraw.Draw(preview)
icon = legacy_icon(280).convert("RGB")
preview.paste(icon, (60, 30))
pd.text((120, 330), "桌面图标", font=font(FONT_REG, 20), fill=(60, 60, 60))

big = legacy_icon(720)
preview.paste(big.resize((150, 150)), (420, 30))
pd.text((420, 200), "启动/图标细节", font=font(FONT_REG, 20), fill=(60, 60, 60))
preview_path = os.path.join(ASSETS, "bang-line-preview.png")
preview.save(preview_path)
print("preview", preview_path)
