#!/usr/bin/env python3
"""生成小岱的「大肥鱼」角色：把上游 Live2D 模型的贴图切成零件，重新摆成趴在栏上、下巴搁着胳膊的样子，再绑上骨骼和动作。

贴图来自 https://github.com/A8Chann/dsh-pet-live2d 的
dsh-live2d-pet/pets/ds-whale-girl/textures/texture_00.png，CC BY-NC-SA 4.0。
产物是它的改编，沿用同一许可，署名见 THIRD_PARTY_NOTICES.md；不属于本仓库的 GPL-3.0。

用法：python make_whale.py <texture_00.png> <输出目录>    依赖 numpy、Pillow、scipy
  pidai_whale.riv   App 里用的角色
  pidai_whale.webp  静态图：设置页缩略图，加载好之前和加载失败时也显示它
"""
import io
import math
import sys
from pathlib import Path

import numpy as np
from PIL import Image
from scipy import ndimage

import make_riv as rive
from make_riv import NAME, OPACITY, PARENT, ROT, SX, SY, X, Y, blob, f, obj, s, u, varuint

# 零件，从后到前：(名字, 在贴图里的 x y 宽 高, 中心 x, 中心 y, 横向倍数, 纵向倍数, 逆时针角度, 左右翻转)
LAYERS = [
    ("back", (12, 12, 580, 631), 618, 627, 2.07, 1.623, 0, 0),
    ("tail", (15, 663, 420, 423), 985, 940, 1.27, 1.27, -26, 0),
    ("body", (1108, 1787, 87, 108), 530, 958, 2.9, 3.6, 90, 0),
    ("sleeveR", (1108, 1787, 87, 108), 753, 1016, 2.82, 2.22, -14, 0),
    ("sleeveL", (1108, 1787, 87, 108), 307, 1016, 2.82, 2.22, 14, 1),
    ("foreR", (1891, 1301, 90, 73), 668, 1053, 2.38, 2.28, 0, 0),
    ("handR", (1328, 1904, 71, 80), 580, 1050, 2.38, 2.22, 0, 0),
    ("foreL", (1891, 1301, 90, 73), 449, 1053, 3.64, 2.28, 0, 1),
    ("handL", (1328, 1904, 71, 80), 594, 1050, 2.38, 2.22, 0, 1),
    # 离开栏时露出来的身子
    ("airBody", (1108, 1787, 87, 108), 530, 1150, 3.0, 3.1, 90, 0),
    ("airApron", (1717, 776, 137, 115), 530, 1165, 2.75, 2.75, 0, 0),
    ("airNeck", (1048, 1822, 48, 66), 539, 978, 2.71, 2.71, 0, 0),
    ("airCollar", (550, 1927, 68, 45), 535, 943, 2.71, 2.71, 0, 0),
    ("airRibL", (1748, 1564, 39, 42), 456, 1119, 2.51, 2.51, 0, 0),
    ("airRibR", (1859, 1993, 33, 39), 568, 1112, 2.51, 2.51, 0, 0),
    ("airRibbon", (1960, 1869, 78, 42), 516, 1018, 2.78, 2.78, 0, 0),
    ("airSleeveR", (1108, 1787, 87, 108), 720, 1085, 2.4, 2.1, 18, 0),
    ("airSleeveL", (1108, 1787, 87, 108), 340, 1085, 2.4, 2.1, -18, 1),
    ("curlL", (1604, 780, 95, 208), 230, 998, 1.6, 1.55, 10, 0),
    ("curlR", (1398, 1508, 121, 205), 802, 970, 1.6, 1.65, -4, 0),
    ("frillL", (382, 1503, 261, 111), 105.55, 777.96, 1.09, 1.09, -5.26, 0),
    ("earL", (754, 1454, 246, 146), 79.07, 686.41, 1.14, 1.14, 0.01, 0),
    ("frillR", (1580, 652, 196, 106), 1075.58, 793.29, 1.43, 1.43, -1.22, 0),
    ("earR", (1396, 835, 188, 142), 1077.01, 691.34, 1.7, 1.7, -2.59, 0),
    ("face", (1077, 9, 372, 385), 535, 672, 1.72, 1.72, 0, 0),
    ("outline", (604, 462, 378, 390), 535, 672, 1.72, 1.72, 0, 0),
    ("cheekL", (1866, 1892, 79, 63), 345, 912, 1.9, 1.9, 0, 0),
    ("cheekR", (1866, 1892, 79, 63), 652, 893, 1.9, 1.9, 0, 0),
    ("whiteL", (991, 726, 73, 83), 325, 805, 1.9, 1.9, 0, 1),
    ("whiteR", (991, 726, 73, 83), 690, 795, 1.9, 1.9, 0, 0),
    ("irisL", (709, 985, 61, 79), 350, 797, 1.75, 2.05, 0, 0),
    ("irisR", (709, 985, 61, 79), 660, 785, 1.95, 2.05, 0, 0),
    ("shineL", (1879, 457, 19, 19), 345, 747, 1.45, 1.8, 0, 0),
    ("shineR", (1879, 457, 19, 19), 657, 731, 1.45, 1.8, 0, 0),
    ("lashL", (1233, 1906, 88, 47), 316, 742, 2.25, 2.2, 0, 0),
    ("lashR", (1197, 1327, 102, 45), 690, 730, 2.2, 2.3, 0, 0),
    ("outL", (571, 685, 20, 31), 252, 785, 2.2, 2.5, 0, 0),
    ("outR", (571, 722, 18, 32), 768, 775, 2.2, 2.5, 0, 0),
    ("tipL1", (1541, 880, 25, 14), 246, 826, 1.9, 1.9, 0, 0),
    ("tipR1", (1541, 880, 25, 14), 756, 822, 1.9, 1.9, 0, 1),
    ("mouth", (978, 2003, 42, 6), 503, 945, 1.65, 1.9, 0, 0),
    ("bowLa", (1977, 1721, 45, 76), 20, 585, 1.75, 1.75, 0, 0),
    ("bowLb", (1978, 1633, 45, 76), 100, 585, 1.75, 1.75, 0, 0),
    ("bowLk", (575, 795, 17, 22), 60, 582, 1.7, 1.7, 0, 0),
    ("winkArc", (372, 1964, 64, 23), 335, 810, 2.3, 2.3, 0, 0),
    ("tongue", (1971, 536, 63, 25), 515, 945, 2.0, 2.0, 0, 0),
    ("tapL", (1908, 305, 82, 97), 325, 800, 2.0, 2.0, 0, 0),
    ("tapR", (1651, 1702, 93, 102), 680, 800, 2.0, 2.0, 0, 0),
    ("dizL", (1370, 393, 78, 95), 340, 800, 2.1, 2.1, 0, 0),
    ("dizR", (1148, 1908, 75, 79), 672, 795, 2.1, 2.1, 0, 0),
    ("starL", (309, 1925, 55, 54), 345, 800, 2.3, 2.3, 0, 0),
    ("starR", (309, 1925, 55, 54), 665, 790, 2.3, 2.3, 0, 0),
    ("lockL", (510, 1138, 220, 345), 243, 585, 1.95, 1.95, 0, 0),
    ("lockR", (13, 1393, 344, 228), 752, 585, 1.95, 1.95, 90, 0),
    ("bangs", (1005, 845, 375, 296), 508, 476, 1.7, 1.95, 0, 0),
    ("browL", (939, 1667, 46, 13), 303, 580, 1.95, 1.9, 0, 0),
    ("browR", (1676, 1412, 46, 14), 638, 558, 2.3, 1.6, 0, 0),
    ("band", (507, 865, 464, 253), 537, 300, 2.08, 2.08, 0, 0),
    ("ahoge", (831, 1732, 93, 102), 496.49, 91.78, 2.12, 2.12, 0, 0),
    ("bowRa", (1977, 1721, 45, 76), 955, 572, 2.05, 1.95, 0, 0),
    ("bowRb", (1978, 1633, 45, 76), 1048, 585, 1.95, 1.95, 0, 0),
    ("bowRk", (575, 795, 17, 22), 1002, 577, 1.5, 1.7, 0, 0),
    # 举起来的胳膊画在最前面：搁着的那双在下巴底下，直接转上来会被脸挡住
    ("upForeL", (1891, 1301, 90, 73), 262, 1053, 2.38, 2.28, 0, 1),
    ("upHandL", (1328, 1904, 71, 80), 350, 1050, 2.38, 2.22, 0, 1),
    ("upForeR", (1891, 1301, 90, 73), 798, 1053, 2.38, 2.28, 0, 0),
    ("upHandR", (1328, 1904, 71, 80), 710, 1050, 2.38, 2.22, 0, 0),
    ("airForeR", (1891, 1301, 90, 73), 760, 1185, 2.0, 1.9, 110, 0),
    ("airHandR", (1328, 1904, 71, 80), 791, 1268, 1.95, 1.85, 110, 0),
    ("airForeL", (1891, 1301, 90, 73), 300, 1185, 2.0, 1.9, -110, 1),
    ("airHandL", (1328, 1904, 71, 80), 269, 1268, 1.95, 1.85, -110, 1),
    ("ex1", (1639, 9, 123, 144), 120, 105, 1.75, 1.75, 0, 0),
    ("ex2", (1743, 28, 51, 99), 268, 20, 1.35, 1.35, 0, 0),
    ("q1", (941, 1693, 117, 116), 95, 70, 2.2, 2.2, 0, 0),
    ("q2", (1050, 1716, 45, 66), 275, -25, 2.1, 2.1, 0, 0),
    ("anger", (1942, 1498, 62, 66), 850, 250, 2.7, 2.7, 8, 0),
    ("sweat", (1571, 1253, 102, 178), 905, 330, 0.95, 0.95, 0, 0),
    ("spark0", (1503, 1253, 62, 60), 540, 130, 1.9, 1.9, 0, 0),
    ("spark1", (1503, 1253, 62, 60), 540, 130, 1.5, 1.5, 12, 0),
    ("spark2", (1503, 1253, 62, 60), 540, 130, 1.7, 1.7, -12, 0),
]

# 取景：画板 512，对应布局坐标里以 (CX, CY) 为中心的 1360 见方。底边 FLOOR 就是她趴着的栏，头顶留的空给蹦跳
CX, CY, SPAN = 612, 459, 1360
FLOOR = CY + SPAN / 2
K = 512 / SPAN
# 存图的清晰度：72dp 的画布在 3.5 倍屏上是 252 像素，存到约 310 足够
Q = 0.6

HEAD = (520, 1010)
PIVOT = {
    "tail": (760, 1040), "back": (560, 300), "ahoge": (515, 190), "earL": (110, 650), "earR": (960, 640),
    "lockL": (330, 300), "lockR": (700, 300), "eyeL": (335, 860), "eyeR": (675, 860), "mouth": (503, 946),
    "curlL": (215, 850), "curlR": (815, 815), "armL": (330, 1060), "armR": (755, 1060),
    "upL": (205, 1060), "upR": (855, 1060), "q": (95, 200), "qq": (275, 40), "ex": (165, 230), "anger": (850, 250),
    "sweat": (905, 250), "spark0": (540, 130), "spark1": (540, 130), "spark2": (540, 130),
    "airShR": (640, 1060), "airShL": (420, 1060), "airR": (735, 1115), "airL": (325, 1115), "spinL": (340, 800), "spinR": (672, 795),
}
# 零件挂在哪根骨头上；没写的挂 tilt（头）
OWNER = {
    "tail": "tail", "back": "back", "ahoge": "ahoge", "earL": "earL", "frillL": "earL", "earR": "earR", "frillR": "earR",
    "lockL": "lockL", "lockR": "lockR", "mouth": "mouth", "curlL": "curlL", "curlR": "curlR",
    "body": "low", "sleeveL": "low", "sleeveR": "low", "airSleeveL": "airShL", "airSleeveR": "airShR",
    "airForeL": "airL", "airHandL": "airL", "airForeR": "airR", "airHandR": "airR", "foreL": "armL", "handL": "armL", "foreR": "armR", "handR": "armR",
    "upForeL": "upL", "upHandL": "upL", "upForeR": "upR", "upHandR": "upR", "anger": "anger", "sweat": "sweat", "dizL": "spinL", "dizR": "spinR",
    "winkArc": "wink", "tongue": "wink", "tapL": "tap", "tapR": "tap", "starL": "star", "starR": "star",
    "ex1": "ex", "ex2": "ex", "q1": "q", "q2": "qq", "spark0": "spark0", "spark1": "spark1", "spark2": "spark2",
}
OWNER.update({part: "air" for part in ("airBody", "airApron", "airNeck", "airCollar", "airRibL", "airRibR", "airRibbon")})
for side in "LR":
    OWNER.update({f"iris{side}": f"iris{side}", f"shine{side}": f"iris{side}"})
    OWNER.update({part + side: "eye" + side for part in ("white", "lash", "out")})
    OWNER[f"tip{side}1"] = "eye" + side
# 平时不显示、某个动作里才换上的表情
SWAPS = ["wink", "tap", "star"]
PROPS = ["ex", "q", "qq", "anger", "sweat", "spark0", "spark1", "spark2"]
HIDDEN = {*SWAPS, *PROPS, "spinL", "spinR", "upL", "upR", "air"}
# 挂在藏着的骨头下面的
INNER = {"airShL", "airShR", "airL", "airR"}
# 由好几块拼成、不能只留最大一块的零件
PIECES = {"anger"}
# 悬空时整只缩到几成，给身子腾地方
AIR = 0.92
# 会弯的零件：网格 (列, 行)
MESHES = {"tail": (5, 5), "ahoge": (4, 5), "lockL": (3, 7), "lockR": (3, 7), "curlL": (3, 6), "curlR": (3, 6)}


def cut(texture: np.ndarray, box, whole=False) -> Image.Image:
    """贴图里零件挨得近，框里会带进邻居：只留框里最大的那一块，[whole] 时全留。"""
    x, y, w, h = box
    region = texture[y:y + h, x:x + w].copy()
    if whole:
        return Image.fromarray(region)
    labels, n = ndimage.label(region[..., 3] > 24, structure=np.ones((3, 3)))
    sizes = np.bincount(labels.ravel())
    sizes[0] = 0
    region[labels != sizes.argmax()] = 0
    return Image.fromarray(region)


def baked(texture, layer, scale=1.0) -> Image.Image:
    name, box, _, _, sx, sy, angle, flip = layer
    im = cut(texture, box, name in PIECES)
    if flip:
        im = im.transpose(Image.Transpose.FLIP_LEFT_RIGHT)

    def resize(p):
        return p.resize((max(1, round(p.width * sx * scale)), max(1, round(p.height * sy * scale))), Image.Resampling.BICUBIC)

    if angle % 90:
        return resize(im).rotate(angle, expand=True, resample=Image.Resampling.BICUBIC)
    return resize(im.rotate(angle, expand=True) if angle else im)


def still(texture) -> Image.Image:
    canvas = Image.new("RGBA", (SPAN, SPAN))
    for layer in LAYERS:
        if OWNER.get(layer[0]) in HIDDEN | INNER:
            continue
        im = baked(texture, layer)
        sheet = Image.new("RGBA", canvas.size)
        sheet.paste(im, (round(layer[2] - CX + SPAN / 2 - im.width / 2), round(layer[3] - CY + SPAN / 2 - im.height / 2)))
        canvas.alpha_composite(sheet)
    return canvas.resize((384, 384), Image.Resampling.LANCZOS)


class Whale:
    def __init__(self, texture):
        self.images = []  # (名字, 尺寸, PNG)
        self.vertices = {}  # 零件 → (根部, 最远距离, [(顶点, x, y)])
        self.texture = texture

    def scene(self):
        rig, at = rive.Rig(), {}
        self.bones, self.parts = {}, []  # 只给 preview.py 用

        def bone(name, parent, x, y, scale=1.0):
            at[name] = (x, y)
            px, py = at.get(parent, (CX, CY)) if parent else (CX - SPAN / 2, CY - SPAN / 2)
            self.bones[name] = (parent, (x - px) * K, (y - py) * K, scale)
            rig.add(name, obj(2, (NAME, s(name)), (PARENT, u(rig.pid(parent))), (X, f((x - px) * K)), (Y, f((y - py) * K)),
                              (SX, f(scale)), (SY, f(scale)), (OPACITY, f(0.0 if name in HIDDEN else 1.0))))

        rig.node("ringScale", None, (520 - CX) * K + 256, (520 - CY) * K + 256)
        # 翻跟头绕身子中间转；蹦、压扁都从栏上发力
        bone("spin", None, 560, 560)
        bone("floor", "spin", CX, FLOOR)
        bone("hop", "floor", CX, FLOOR)
        bone("squash", "hop", CX, FLOOR)
        bone("bob", "squash", CX, FLOOR)
        bone("tilt", "bob", *HEAD)
        # 两套身子：趴着的、悬空的
        bone("low", "squash", CX, FLOOR)
        bone("air", "squash", CX, FLOOR)
        for name in ("tail", "upL", "upR"):
            bone(name, "squash", *PIVOT[name])
        for name in ("armL", "armR"):
            bone(name, "low", *PIVOT[name])
        for name in ("airShL", "airShR", "airL", "airR"):
            bone(name, "air", *PIVOT[name])
        for name in ("back", "ahoge", "earL", "earR", "lockL", "lockR", "curlL", "curlR", "mouth", "spinL", "spinR", *PROPS):
            bone(name, "tilt", *PIVOT[name])
        for name in (*SWAPS, "alertDot", "think0", "think1", "think2"):
            bone(name, "tilt", *HEAD)
        for side in "LR":
            pivot = PIVOT["eye" + side]
            bone("lid" + side, "tilt", *pivot)
            bone("eye" + side, "lid" + side, *pivot)
            # 视线属性是按 ±30 像素映射的，眼珠只该动几像素：缩小一层再放回来
            bone("gazeIn" + side, "eye" + side, *pivot, scale=0.16)
            bone("gaze" + side, "gazeIn" + side, *pivot)
            bone("iris" + side, "gaze" + side, *pivot, scale=1 / 0.16)
            rig.bind("gaze" + side, X, "gazeX", 0)
            rig.bind("gaze" + side, Y, "gazeY", 1)
        # 文件里靠前的画在上面
        for layer in reversed(LAYERS):
            name = layer[0]
            owner = OWNER.get(name, "tilt")
            px, py = at[owner]
            im = baked(self.texture, layer, Q)
            data = io.BytesIO()
            im.save(data, "PNG", optimize=True)
            # 举着和搁着的胳膊是同一张图，只存一份
            same = [i for i, (_, _, png) in enumerate(self.images) if png == data.getvalue()]
            asset = same[0] if same else len(self.images)
            if not same:
                self.images.append((name, im.size, data.getvalue()))
            self.parts.append((name, owner, im, (layer[2] - px) * K, (layer[3] - py) * K))
            image = rig.add(None, obj(100, (NAME, s(name)), (PARENT, u(rig.pid(owner))), (X, f((layer[2] - px) * K)), (Y, f((layer[3] - py) * K)),
                                      (SX, f(K / Q)), (SY, f(K / Q)), (206, u(asset))))
            if name in MESHES:
                self.mesh(rig, name, image, im.size, layer[2:4])
        rig.shape("ring", "ringScale", "ellipse", 0, 0, 344, 344, rive.BLUE, stroke=9)
        ring = rig.ids["ring"] - 1
        rig.objects[ring] = rig.objects[ring][:-1] + varuint(OPACITY) + f(0.0) + b"\0"
        rig.bind("ringScale", SX, "voice", 2)
        rig.bind("ringScale", SY, "voice", 2)
        return rig

    def mesh(self, rig, name, image, size, center):
        cols, rows = MESHES[name]
        triangles = []
        for j in range(rows - 1):
            for i in range(cols - 1):
                a = j * cols + i
                triangles += [a, a + 1, a + cols, a + 1, a + cols + 1, a + cols]
        mesh = rig.add(None, obj(109, (PARENT, u(image)), (223, blob(b"".join(map(varuint, triangles))))))
        root = ((PIVOT[name][0] - center[0]) * Q, (PIVOT[name][1] - center[1]) * Q)
        points = []
        for j in range(rows):
            for i in range(cols):
                x, y = (i / (cols - 1) - 0.5) * size[0], (j / (rows - 1) - 0.5) * size[1]
                key = f"v_{name}_{len(points)}"
                rig.add(key, obj(108, (PARENT, u(mesh)), (24, f(x)), (25, f(y)), (215, f(i / (cols - 1))), (216, f(j / (rows - 1)))))
                points.append((key, x, y))
        far = max(math.hypot(x - root[0], y - root[1]) for _, x, y in points)
        self.vertices[name] = (root, far, points)

    def bend(self, name, frames, cycles, swing, lag=1.5):
        """每个顶点绕根部转：离根越远转得越多，并且慢半拍，看起来是一道波往外传。[swing] 为 0 就是原样。"""
        root, far, points = self.vertices[name]
        steps = min(frames, 12 * cycles) if swing else 0
        out = {}
        for key, x, y in points:
            dx, dy = x - root[0], y - root[1]
            reach = min(1.0, math.hypot(dx, dy) / far)
            xs, ys = [], []
            for i in range(steps + 1):
                a = swing * math.sin(2 * math.pi * cycles * i / max(steps, 1) - lag * reach) * reach ** 1.4 if steps else 0.0
                frame = round(frames * i / max(steps, 1))
                xs.append((frame, root[0] + dx * math.cos(a) - dy * math.sin(a)))
                ys.append((frame, root[1] + dx * math.sin(a) + dy * math.cos(a)))
            out[(key, 24)], out[(key, 25)] = xs, ys
        return out

    def beats(self, _breathe):
        out = {}
        blank = {("eyeL", OPACITY): [(0, 0)], ("eyeR", OPACITY): [(0, 0)]}

        def swing(frames, amount, cycles=1, base=0.0):
            quarter = frames / (4 * cycles)
            return [(round(quarter * i), base + amount * (0, 1, 0, -1)[i % 4]) for i in range(4 * cycles)] + [(frames, base)]

        def show(frames, *spans):
            """在这几段里显示，其余时间不显示。两头各用一帧硬切。"""
            keys = [] if spans[0][0] == 0 else [(0, 0)]
            for a, b in spans:
                keys += ([(a - 1, 0)] if a > 1 else []) + [(a, 1)] + ([(b, 1), (b + 1, 0)] if b < frames else [])
            return keys

        def swap(frames, name, *spans, mouth=False):
            """这几段换上另一双眼睛。[mouth] 时嘴也换掉。"""
            on = show(frames, *spans)
            off = [(frame, 1 - v) for frame, v in on]
            tracks = {(name, OPACITY): on, ("eyeL", OPACITY): off, ("eyeR", OPACITY): off}
            if mouth:
                tracks[("mouth", OPACITY)] = off
            return tracks

        def raised(frames, side, start, end, keys):
            """[start] 到 [end] 之间举起这只胳膊，[keys] 是举着时的角度（往上为正），两头自己接回去。"""
            sign = -1 if side == "L" else 1
            on = show(frames, (start, end))
            return {("up" + side, OPACITY): on, ("arm" + side, OPACITY): [(f_, 1 - v) for f_, v in on],
                    ("up" + side, ROT): [(0, 0)] * (start > 0) + [(start, 0)] + [(f_, sign * v) for f_, v in keys] + [(end, 0)]}

        def jump(*keys):
            """(帧, 高度, 高矮)：一个动作里连着的几下蹦和压。压扁时变宽，抻长时变窄。"""
            return {("hop", Y): [(f_, -h) for f_, h, _ in keys], ("hop", SY): [(f_, v) for f_, _, v in keys],
                    ("hop", SX): [(f_, 1 + (1 - v) * 0.35) for f_, _, v in keys]}

        def aloft(flat=(), left=(), right=()):
            """换上悬空的身子，整只抬高一截让身子落在画布里。[flat] 是高矮的变化；[left]、[right] 是胳膊从垂着往外、往上转多少。"""
            tracks = {("low", OPACITY): [(0, 0)], ("air", OPACITY): [(0, 1)], ("hop", Y): [(0, -172 * AIR * K)],
                      ("hop", SX): [(0, AIR)], ("hop", SY): [(f_, AIR * v) for f_, v in flat] or [(0, AIR)], ("tail", Y): [(0, (1130 - FLOOR) * K)]}
            for side, sign, keys in (("L", 1, left), ("R", -1, right)):
                x, y = (PIVOT["air" + side][0] - CX) * K, (PIVOT["air" + side][1] - FLOOR) * K
                for f_, turn in keys or [(0, 0)]:
                    # 举起来时袖子跟着往外张，肘也跟着出去
                    lift = turn / 2.6
                    for key, v in ((("air" + side, ROT), sign * turn), (("airSh" + side, ROT), sign * 0.4 * lift),
                                   (("air" + side, X), x - sign * 85 * K * lift), (("air" + side, Y), y - 45 * K * lift)):
                        tracks.setdefault(key, []).append((f_, v))
            return tracks

        def pop(name, *keys):
            return {(name, SX): list(keys), (name, SY): list(keys)}

        def look(frames_x, frames_y):
            return {(eye, prop): keys for eye in ("irisL", "irisR") for prop, keys in ((X, frames_x), (Y, frames_y))}

        def beat(name, frames, loop, *tracks, tail=0.07, ear=0.05, cycles=1):
            moving = {}
            for part, amount, lag in (("tail", tail * 4.2, 1.5), ("ahoge", 0.42, 1.5), ("lockL", 0.12, 2), ("lockR", 0.12, 2),
                                      ("curlL", 0.1 + tail * 0.6, 2), ("curlR", 0.1 + tail * 0.6, 2)):
                moving.update(self.bend(part, frames, cycles, amount if tail else 0, lag))
            if tail:
                moving.update({("earL", ROT): swing(frames, ear, cycles), ("earR", ROT): swing(frames, -ear, cycles),
                               ("back", ROT): swing(frames, -0.015)})
            for extra in tracks:
                moving.update(extra)
            out[name] = (frames, loop, moving)

        # 待命和探头会一直挂着：只有一个静止姿势，状态机才能停帧。活气由应用隔一阵插播的微动给
        beat("REST", 1, 0, tail=0)
        beat("DANGLE", 1, 0, aloft(left=[(0, 0.12)], right=[(0, 0.12)]), {("eyeL", SY): [(0, 0.86)], ("eyeR", SY): [(0, 0.86)]}, tail=0)
        beat("PEEK", 1, 0, aloft(left=[(0, 0.35)], right=[(0, 0.35)]), {("tilt", ROT): [(0, 0.07)], ("eyeL", SY): [(0, 1.06)], ("eyeR", SY): [(0, 1.06)]}, tail=0)
        # 打招呼：直起身蹦两下，挤眼吐舌，举手挥
        beat("IDLE", 96, 0, jump((0, 0, 1), (6, 0, 0.9), (15, 30, 1.07), (24, 0, 0.9), (33, 26, 1.06), (42, 0, 0.92), (50, 0, 1), (96, 0, 1)),
             swap(96, "wink", (8, 84), mouth=True),
             raised(96, "R", 8, 90, [(18, 1.75), (28, 1.35), (38, 1.85), (48, 1.35), (58, 1.85), (68, 1.35), (76, 1.7)]),
             {("tilt", ROT): [(0, 0), (18, -0.08), (50, 0.05), (76, -0.07), (96, 0)],
              ("spark0", OPACITY): show(96, (12, 40)), ("spark1", OPACITY): show(96, (44, 74)),
              ("spark0", X): [(0, self.near("spark0", 110)[0])], ("spark0", Y): [(0, self.near("spark0", 0, 120)[1])],
              ("spark1", X): [(0, self.near("spark1", 200)[0])], ("spark1", Y): [(0, self.near("spark1", 0, -30)[1])]},
             pop("spark0", (0, 0.2), (12, 0.2), (22, 1.15), (40, 0.2)), pop("spark1", (0, 0.2), (44, 0.2), (54, 1.15), (74, 0.2)),
             tail=0.14, ear=0.14, cycles=2)
        # 有新消息：连着蹦，感叹号跟着弹，耳朵竖起来扇
        beat("ALERT", 60, 1, jump((0, 0, 0.9), (12, 34, 1.08), (24, 0, 0.9), (36, 22, 1.05), (48, 0, 0.92), (60, 0, 0.9)),
             {("ex", OPACITY): [(0, 1)], ("eyeL", SY): [(0, 1.1)], ("eyeR", SY): [(0, 1.1)], ("tilt", ROT): swing(60, 0.05),
              ("ex", ROT): swing(60, 0.12, 2)},
             pop("ex", (0, 0.85), (12, 1.18), (24, 0.92), (36, 1.12), (60, 0.85)), tail=0.17, ear=0.24, cycles=2)
        # 被戳：拍成饼、停一下、弹起来，落地抖，气鼓鼓
        beat("TAP", 60, 0, jump((0, 0, 1), (4, 0, 0.6), (11, 0, 0.6), (20, 40, 1.12), (29, 0, 0.84), (37, 10, 1.04), (45, 0, 0.97), (60, 0, 1)),
             swap(60, "tap", (1, 40)),
             raised(60, "L", 13, 32, [(20, 1.5), (26, 1.2)]), raised(60, "R", 13, 32, [(20, 1.5), (26, 1.2)]),
             {("anger", OPACITY): show(60, (24, 56)), ("tilt", ROT): [(0, 0), (30, 0), (34, 0.05), (38, -0.05), (42, 0.04), (46, -0.03), (52, 0), (60, 0)]},
             pop("anger", (0, 0.2), (24, 0.2), (31, 1.25), (38, 0.95), (44, 1.1), (56, 0.8)), tail=0.18, ear=0.22, cycles=2)
        # 彩蛋：蹲下蓄力，缩成一团翻一圈，落地压扁，再转着晕眼晃悠，星星绕着头飞
        orbit = {}
        for i in range(3):
            xs, ys, size = [], [], []
            for step in range(25):
                a = 2 * math.pi * (step / 24 * 2.5 + i / 3)
                x, y = self.near(f"spark{i}", 540 + 360 * math.cos(a), 120 + 80 * math.sin(a))
                frame = 56 + round(84 * step / 24)
                xs.append((frame, x)), ys.append((frame, y)), size.append((frame, 0.8 + 0.3 * math.sin(a)))
            orbit.update({(f"spark{i}", X): xs, (f"spark{i}", Y): ys, (f"spark{i}", OPACITY): show(150, (56, 140)), **pop(f"spark{i}", *size)})
        beat("COMET", 150, 0, jump((0, 0, 1), (10, 0, 0.74), (18, 30, 1.08), (30, 40, 1), (42, 30, 1.05), (50, 0, 0.7), (60, 10, 1.07), (68, 0, 0.95), (76, 0, 1), (150, 0, 1)),
             swap(150, "tap", (3, 49)),
             {("spin", ROT): [(0, 0), (12, 0), (46, 2 * math.pi), (47, 0)], **pop("spin", (0, 1), (12, 1), (20, 0.7), (38, 0.7), (48, 1)),
              ("spinL", OPACITY): show(150, (50, 142)), ("spinR", OPACITY): show(150, (50, 142)),
              ("eyeL", OPACITY): [(0, 1), (2, 1), (3, 0), (142, 0), (143, 1)], ("eyeR", OPACITY): [(0, 1), (2, 1), (3, 0), (142, 0), (143, 1)],
              ("spinL", ROT): [(0, 0), (50, 0), (142, -12.6)], ("spinR", ROT): [(0, 0), (50, 0), (142, -12.6)],
              ("tilt", ROT): [(0, 0), (60, 0), (74, 0.15), (92, -0.15), (110, 0.12), (128, -0.08), (142, 0), (150, 0)],
              ("bob", X): [(0, 0), (60, 0), (74, 14), (92, -14), (110, 11), (128, -7), (142, 0), (150, 0)]},
             orbit, tail=0.13, cycles=2)
        # 想事情：头左右换着歪，眼睛往上瞟，两个问号轮流冒，尾巴慢慢摆
        beat("THINKING", 168, 1,
             {("tilt", ROT): [(0, 0.1), (62, 0.1), (84, -0.1), (146, -0.1), (168, 0.1)], ("bob", Y): [(0, 0), (73, -7), (84, 0), (157, -7), (168, 0)],
              ("eyeL", SY): [(0, 0.92)], ("eyeR", SY): [(0, 0.92)],
              ("q", OPACITY): [(0, 1), (62, 1), (72, 0), (146, 0), (156, 1), (168, 1)],
              ("qq", OPACITY): [(0, 0), (30, 0), (40, 1), (130, 1), (140, 0), (168, 0)]},
             look([(0, 30), (62, 30), (84, -30), (146, -30), (168, 30)], [(0, -42)]),
             pop("q", (0, 1), (31, 1.08), (62, 1), (72, 0.3), (146, 0.3), (158, 1.15), (168, 1)),
             pop("qq", (0, 0.3), (30, 0.3), (42, 1.2), (52, 1), (90, 1.08), (130, 1), (140, 0.3), (168, 0.3)), tail=0.1, ear=0.08)
        # 听你说：星星眼，跟着拍子左右摇，耳朵一扇一扇
        beat("LISTEN", 84, 1, jump((0, 0, 1), (10, 0, 0.95), (21, 8, 1.03), (42, 0, 1), (52, 0, 0.95), (63, 8, 1.03), (84, 0, 1)),
             blank, {("star", OPACITY): [(0, 1)], ("ring", OPACITY): [(0, 1)], ("tilt", ROT): swing(84, 0.1)}, tail=0.12, ear=0.26, cycles=2)
        # 记下来：低头盯着，两只手轮流敲栏杆，飙汗；写一段抬头看一眼
        tap_l = [(0, 0)] + [(f_, v) for k in range(6) for f_, v in ((k * 12 + 4, -0.2), (k * 12 + 8, 0))] + [(120, 0)]
        tap_r = [(0, 0)] + [(f_, v) for k in range(6) for f_, v in ((k * 12 + 6, 0), (k * 12 + 10, 0.22), (k * 12 + 14, 0))] + [(120, 0)]
        beat("TRANSCRIBE", 120, 1,
             {("armL", ROT): tap_l, ("armR", ROT): tap_r,
              ("bob", Y): [(0, 0)] + [(k * 6 + 3, 5 if k % 2 == 0 else 1) for k in range(12)] + [(80, -8), (104, -8), (120, 0)],
              ("eyeL", SY): [(0, 0.7), (74, 0.7), (82, 1.05), (104, 1.05), (112, 0.7), (120, 0.7)],
              ("eyeR", SY): [(0, 0.7), (74, 0.7), (82, 1.05), (104, 1.05), (112, 0.7), (120, 0.7)],
              ("tilt", ROT): [(0, -0.04), (36, 0.03), (74, -0.04), (84, 0.06), (104, 0.06), (120, -0.04)],
              ("sweat", OPACITY): show(120, (10, 60)), ("sweat", Y): [(0, self.near("sweat", 0, 250)[1]), (10, self.near("sweat", 0, 250)[1]), (60, self.near("sweat", 0, 430)[1])]},
             look([(0, 0)], [(0, 34), (74, 34), (82, 0), (104, 0), (112, 34), (120, 34)]), tail=0.09, ear=0.08, cycles=2)
        # 走路：一拱一拱，身子左右倒，落地压一下。一步 0.3 秒，两步一个循环
        beat("WALK", 36, 1, jump((0, 0, 0.92), (9, 24, 1.06), (18, 0, 0.92), (27, 24, 1.06), (36, 0, 0.92)),
             {("tilt", ROT): [(0, 0), (9, 0.09), (18, 0), (27, -0.09), (36, 0)],
              ("armL", ROT): [(0, 0), (9, -0.3), (18, 0), (36, 0)], ("armR", ROT): [(0, 0), (18, 0), (27, 0.3), (36, 0)]}, tail=0.17, ear=0.2)
        # 被拎起来：眼睛挤成一团，两只手举过头顶乱扑，尾巴猛甩，飙汗
        beat("STRUGGLE", 30, 1, blank,
             aloft([(0, 1.04), (8, 0.97), (15, 1.04), (23, 0.97), (30, 1.04)],
                   left=[(0, 2.1), (8, 2.9), (15, 2.1), (23, 2.9), (30, 2.1)], right=[(0, 2.9), (8, 2.1), (15, 2.9), (23, 2.1), (30, 2.9)]),
             {("tap", OPACITY): [(0, 1)], ("tilt", ROT): swing(30, 0.12),
              ("sweat", OPACITY): show(30, (2, 26)), ("sweat", Y): [(0, self.near("sweat", 0, 220)[1]), (30, self.near("sweat", 0, 400)[1])]},
             tail=0.26, ear=0.3)
        return out

    @staticmethod
    def near(bone, x, y=0.0):
        """头上的东西放到布局坐标 (x, y) 时，它那根骨头的位置。"""
        return (x - HEAD[0]) * K, (y - HEAD[1]) * K

    @staticmethod
    def animation(rig, name, duration, loop, tracks, ease):
        """同 make_riv.animation，只是网格顶点用直线插值：关键帧已经很密，再缓动反而一顿一顿。"""
        out = obj(31, (55, s(name)), (56, u(rive.FPS)), (57, u(duration)), (59, u(loop)))
        by_node = {}
        for (node, prop), keys in tracks.items():
            by_node.setdefault(node, []).append((prop, keys))
        for node, props in by_node.items():
            out += obj(25, (51, u(rig.ids[node])))
            for prop, keys in props:
                out += obj(26, (53, u(prop)))
                for i, (frame, value) in enumerate(keys):
                    # 转满一圈后直接归零（看起来一样），不然收尾时会倒着再转一圈
                    whole_turn = prop == ROT and i + 1 < len(keys) and abs(value - keys[i + 1][1]) > 6
                    kind = [(68, u(0))] if whole_turn and keys[i + 1][0] == frame + 1 else [(68, u(1))] if prop in (24, 25) else [(68, u(2)), (69, u(ease))]
                    out += obj(30, (67, u(frame)), *kind, (70, f(value)))
        return out

    def build(self) -> bytes:
        rive.build_scene, rive.beat_tracks, rive.animation = self.scene, self.beats, self.animation
        pose = rive.POSE
        for side in "LR":
            del pose[("hand" + side, Y)]
            pose[("eye" + side, OPACITY)] = pose[("arm" + side, OPACITY)] = 1.0
            pose[("iris" + side, X)] = pose[("iris" + side, Y)] = 0.0
        for name in ("tail", "back", "ahoge", "earL", "earR", "spinL", "spinR", "armL", "armR", "upL", "upR", "airL", "airR", "airShL", "airShR", "ex"):
            pose[(name, ROT)] = 0.0
        for name in HIDDEN:
            pose[(name, OPACITY)] = 0.0
        pose[("mouth", OPACITY)] = 1.0
        pose[("low", OPACITY)] = 1.0
        pose[("tail", Y)] = (PIVOT["tail"][1] - FLOOR) * K
        for side in "LR":
            pose[("air" + side, X)], pose[("air" + side, Y)] = (PIVOT["air" + side][0] - CX) * K, (PIVOT["air" + side][1] - FLOOR) * K
        pose[("bob", X)] = pose[("hop", Y)] = 0.0
        # 平时的位置取骨架里的；spark 每个动作里都另给
        for name in PROPS:
            pose[(name, SX)] = pose[(name, SY)] = 1.0
            pose[(name, X)], pose[(name, Y)] = self.near(name, *PIVOT[name])
        for name in ("hop", "spin"):
            pose[(name, SX)] = pose[(name, SY)] = 1.0
        data = rive.build(True)
        # 图片放在文件头和 backboard 之后
        head = 8 + len(obj(23))
        assets = b"".join(
            obj(105, (203, s(name)), (204, u(i)), (207, f(size[1])), (208, f(size[0]))) + obj(106, (212, blob(png)))
            for i, (name, size, png) in enumerate(self.images))
        return data[:head] + assets + data[head:]


if __name__ == "__main__":
    atlas = np.array(Image.open(sys.argv[1]).convert("RGBA"))
    target = Path(sys.argv[2])
    data = Whale(atlas).build()
    (target / "pidai_whale.riv").write_bytes(data)
    still(atlas).save(target / "pidai_whale.webp", quality=88, method=6)
    print(f"pidai_whale.riv {len(data)} bytes")
