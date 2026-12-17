"""由 web 端的 512 图标生成 desktop/icons/macos.icns（macOS 圆角方块 + 透明边距）。

用法：python desktop/icons/gen-macos-icon.py   （需要 Pillow；输出覆盖 desktop/icons/macos.icns）
icns 是「类型 + 长度 + PNG」的简单容器，这里不依赖 iconutil，Windows / Linux 上也能生成。
"""
import io
import struct
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent.parent
SOURCE = ROOT / "web/src/wasmJsMain/resources/icons/icon-512.png"
TARGET = ROOT / "desktop/icons/macos.icns"

CANVAS = 1024
BODY = 824  # macOS 图标网格：1024 画布里图形占 824，四周留给阴影
RADIUS = 195  # 比源图自带的圆角略大，把它四角的灰底切干净
TRIM = 8  # 源图四周各裁掉的像素（512 基准）

# (类型, 像素边长)
CHUNKS = [
    ("ic11", 32), ("ic12", 64), ("ic07", 128), ("ic13", 256),
    ("ic08", 256), ("ic14", 512), ("ic09", 512), ("ic10", 1024),
]


def master() -> Image.Image:
    art = Image.open(SOURCE).convert("RGBA").crop((TRIM, TRIM, 512 - TRIM, 512 - TRIM)).resize((BODY, BODY), Image.LANCZOS)
    mask = Image.new("L", (BODY * 4, BODY * 4), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, BODY * 4 - 1, BODY * 4 - 1), RADIUS * 4, fill=255)
    art.putalpha(mask.resize((BODY, BODY), Image.LANCZOS))
    canvas = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    canvas.paste(art, ((CANVAS - BODY) // 2,) * 2, art)
    return canvas


def main() -> None:
    base = master()
    body = b""
    for kind, size in CHUNKS:
        buf = io.BytesIO()
        base.resize((size, size), Image.LANCZOS).save(buf, "PNG", optimize=True)
        data = buf.getvalue()
        body += kind.encode() + struct.pack(">I", len(data) + 8) + data
    TARGET.write_bytes(b"icns" + struct.pack(">I", len(body) + 8) + body)
    print(f"{TARGET} {TARGET.stat().st_size} bytes")


if __name__ == "__main__":
    main()
