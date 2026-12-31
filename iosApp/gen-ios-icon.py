"""由 web 端的 512 图标生成 iOS 1024×1024 不透明 AppIcon（iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png）。

用法：python3 iosApp/gen-ios-icon.py   （需要 Pillow）
源图自带圆角外的浅灰底（#E5E5E5），按 iOS 规则 AppIcon 必须是不透明正方形、圆角由系统遮罩裁切，
因此仅将三个外角的浅灰区域按邻近底色平滑填平后再放大，避免系统裁切后残留灰边。
"""
from collections import deque
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / "web/src/wasmJsMain/resources/icons/icon-512.png"
TARGET = ROOT / "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png"
SIZE = 1024


def is_baked_gray(rgb: tuple[int, int, int]) -> bool:
    r, g, b = rgb
    return max(r, g, b) - min(r, g, b) <= 8 and 216 <= min(r, g, b) and max(r, g, b) <= 240


def fill_baked_corners(img: Image.Image) -> Image.Image:
    out = img.convert("RGB").copy()
    w, h = out.size
    px = out.load()

    # 只处理烘焙了圆角灰底的三个角（左下角为红衣领齐边，不动）
    seeds = [
        ((0, 0), (w // 4, h // 4)),
        ((w - 1, 0), (w * 3 // 4, h // 4)),
        ((w - 1, h - 1), (w * 3 // 4, h * 3 // 4)),
    ]

    for seed, inward in seeds:
        if not is_baked_gray(px[seed]):
            continue
        region: set[tuple[int, int]] = set()
        queue = deque([seed])
        region.add(seed)
        while queue:
            x, y = queue.popleft()
            for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and (nx, ny) not in region:
                    # 限定在该角象限内，防止越界
                    if abs(nx - seed[0]) < w // 3 and abs(ny - seed[1]) < h // 3 and is_baked_gray(px[nx, ny]):
                        region.add((nx, ny))
                        queue.append((nx, ny))

        # 外扩 2 像素吃掉抗锯齿灰过渡边
        expanded = set(region)
        frontier = set(region)
        for _ in range(2):
            nxt: set[tuple[int, int]] = set()
            for x, y in frontier:
                for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                    nx, ny = x + dx, y + dy
                    if 0 <= nx < w and 0 <= ny < h and (nx, ny) not in expanded:
                        r, g, b = px[nx, ny]
                        if min(r, g, b) >= 205:
                            nxt.add((nx, ny))
            expanded |= nxt
            frontier = nxt

        # 取边界外圈像素的中位色作为填充色（若为空则退回向内采样）
        border_colors: list[tuple[int, int, int]] = []
        for x, y in expanded:
            for dx, dy in ((-1, 0), (1, 0), (0, -1), (0, 1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and (nx, ny) not in expanded:
                    r, g, b = px[nx, ny]
                    if min(r, g, b) >= 220:
                        border_colors.append((r, g, b))
        if border_colors:
            border_colors.sort()
            fill_rgb = border_colors[len(border_colors) // 2]
        else:
            fill_rgb = px[inward]

        for x, y in expanded:
            px[x, y] = fill_rgb

    return out


def main() -> None:
    with Image.open(SOURCE) as src:
        cleaned = fill_baked_corners(src)
    final = cleaned.resize((SIZE, SIZE), Image.LANCZOS)
    TARGET.parent.mkdir(parents=True, exist_ok=True)
    final.save(TARGET, "PNG", optimize=True)
    print(f"{TARGET} {final.size} {final.mode} {TARGET.stat().st_size} bytes")


if __name__ == "__main__":
    main()
