"""BiTV 图标 / TV Banner 矢量渲染脚本（PIL 超采样实现）。

设计坐标基于 512x512 图标画布，横幅按同一组几何图形缩放并加入 BiTV 字标。
生成的 PNG 覆盖 Android 各密度 mipmap 与 1280x720 TV banner。
"""
from PIL import Image, ImageDraw, ImageFont
import os

PINK = (251, 114, 153, 255)
WHITE = (255, 255, 255, 255)


def draw_emblem(draw, scale, offset_x, offset_y, ss=1):
    """在 512 设计坐标系中绘制白色电视 + 播放三角。"""
    ox, oy = offset_x, offset_y

    def xy(x, y):
        return (ox + x * scale, oy + y * scale)

    def rect(x0, y0, x1, y1, r, fill):
        a = xy(x0, y0)
        b = xy(x1, y1)
        draw.rounded_rectangle([a[0], a[1], b[0], b[1]], radius=r * scale, fill=fill)

    # 天线：两根斜向上、圆头线条；底部伸入电视上边框，视觉上连成一体
    antenna_w = 24
    for x0, y0, x1, y1 in ((194, 208, 142, 94), (318, 208, 370, 94)):
        p0, p1 = xy(x0, y0), xy(x1, y1)
        draw.line([p0, p1], fill=WHITE, width=max(1, round(antenna_w * scale)))
        r = antenna_w * scale / 2
        for (px, py) in (p0, p1):
            draw.ellipse([px - r, py - r, px + r, py + r], fill=WHITE)

    # 电视外框：圆角矩形描边
    stroke = 26
    rect(120, 190, 392, 382, 42, WHITE)
    rect(120 + stroke, 190 + stroke, 392 - stroke, 382 - stroke, 42 - stroke, PINK)

    # 播放三角（视觉居中略偏右）
    draw.polygon([xy(228, 238), xy(228, 334), xy(318, 286)], fill=WHITE)


def render_icon_png(size):
    ss = 4
    w = size * ss
    img = Image.new('RGBA', (w, w), PINK)
    d = ImageDraw.Draw(img)
    # 512 设计画布缩放到 size
    draw_emblem(d, scale=w / 512.0, offset_x=0, offset_y=0, ss=ss)
    return img.resize((size, size), Image.LANCZOS)


def render_banner_png(width=1280, height=720, with_text=True):
    ss = 2
    w, h = width * ss, height * ss
    img = Image.new('RGBA', (w, h), PINK)
    d = ImageDraw.Draw(img)

    if with_text:
        # 左侧图标，右侧 BiTV 字标
        s = (h / 512.0) * 0.78
        emblem_w = 272 * s
        emblem_h = 290 * s
        text = 'BiTV'
        font_size = int(h * 0.30)
        font = ImageFont.truetype(r'C:\Windows\Fonts\segoeuib.ttf', font_size)
        bbox = d.textbbox((0, 0), text, font=font)
        tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
        gap = int(w * 0.045)
        total = emblem_w + gap + tw
        left = (w - total) / 2
        # 图标在 512 设计坐标中的包围盒中心 (256, 238) -> 调整为视觉中心
        ox = left - 120 * s
        oy = (h - emblem_h) / 2 - 96 * s - 6 * s
        draw_emblem(d, scale=s, offset_x=ox, offset_y=oy, ss=ss)
        tx = left + emblem_w + gap
        ty = (h - th) / 2 - bbox[1]
        d.text((tx, ty), text, font=font, fill=WHITE)
    else:
        s = (h / 512.0) * 0.9
        ox = (w - 512 * s) / 2
        oy = (h - 512 * s) / 2
        draw_emblem(d, scale=s, offset_x=ox, offset_y=oy, ss=ss)

    return img.resize((width, height), Image.LANCZOS)


def main(out_dir, preview_dir=None):
    targets = {
        'mipmap-mdpi/ic_launcher.png': 48,
        'mipmap-hdpi/ic_launcher.png': 72,
        'mipmap-xhdpi/ic_launcher.png': 96,
        'mipmap-xxhdpi/ic_launcher.png': 144,
        'mipmap-xxxhdpi/ic_launcher.png': 192,
    }
    for rel, size in targets.items():
        p = os.path.join(out_dir, rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        render_icon_png(size).save(p, 'PNG')
    banner = render_banner_png(1280, 720, with_text=True)
    # 放在 drawable-nodpi，避免系统按 mdpi/xhdpi 二次缩放，1080P / 4K 都保持清晰
    banner_dir = os.path.join(out_dir, 'drawable-nodpi')
    os.makedirs(banner_dir, exist_ok=True)
    banner.save(os.path.join(banner_dir, 'tv_banner.png'), 'PNG')
    if preview_dir:
        render_icon_png(512).save(os.path.join(preview_dir, 'icon-preview.png'), 'PNG')
        render_banner_png(1280, 720, True).save(os.path.join(preview_dir, 'banner-preview.png'), 'PNG')


if __name__ == '__main__':
    import sys
    out = sys.argv[1] if len(sys.argv) > 1 else '.'
    preview = sys.argv[2] if len(sys.argv) > 2 else None
    main(out, preview)
