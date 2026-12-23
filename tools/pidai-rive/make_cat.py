#!/usr/bin/env python3
"""生成「小猫」主题自带的小岱：一只橘猫，全部是本脚本里写的矢量路径。

脸型、毛色和虎斑改自 MeltyCat（https://github.com/viztopia/meltycat，MIT），姿势、骨架和动作是自己做的。

从头到尾只有一只猫：一个头、一条尾巴、一圈身子轮廓，
每个姿势（POSES）只改这些点和骨头的位置，切换动作时 Rive 就能把它从一个姿势捏到另一个，不用换图。

用法：python make_cat.py <输出目录>    只用标准库
看效果用 preview.html（见 docs/pidai-rive.md）。
"""
import math
import re
import sys
from pathlib import Path

import make_riv as rive
from make_riv import NAME, OPACITY, PARENT, ROT, SX, SY, X, Y, color, f, obj, s, u

# 毛色、花纹、脸型来自 MeltyCat 的 orange-tabby（MIT，见 THIRD_PARTY_NOTICES.md）
FUR, STRIPE, SOCK, LIGHT = 0xFFEC973F, 0xFFB35221, 0xFFFFD9A0, 0xFFF8B25D
EDGE, CREASE, WHISKER, IRIS = 0xFFB46A30, 0xFF8F5230, 0xFFFFE7BE, 0xFFBCD972
FAR_FUR, FAR_STRIPE, FAR_SOCK = 0xFFD3812F, 0xFF97451B, 0xFFE8BE84  # 离得远的那两条腿暗一档
PINK, NOSE, LINE, DEEP = 0xFFE8927A, 0xFFC4604A, 0xFF3F2A1E, 0xFF9C3F38
RED, WHITE = 0xFFD9685F, 0xFFFFFFFF
STEEL, STEEL_DARK = 0xFFB9C3CC, 0xFF93A0AB
GOLD, BLUE = 0xFFF2C14E, 0xFF7FA9BF

FLOOR = 512  # 画布底边就是栏
HEAD = (236, 352)
CHIN = (236, 478)

# 各姿势的身子轮廓、尾巴走向、头在哪（中心、缩放）。侧身只写朝右的，朝左由 mirror() 翻
POSES = {
    "front": ("M190 512C176 412 262 344 346 358C428 372 456 430 450 484Q448 512 420 512Z",
              [(396, 486), (448, 470), (460, 408), (438, 350), (440, 286)], (HEAD, 1.0)),
    "side": ("M246 450C206 438 176 452 138 455C92 458 68 424 72 380C76 326 118 303 174 306C222 310 262 308 306 299C360 290 404 320 404 378C404 430 374 456 330 456C296 456 276 460 246 450Z",
             [(108, 352), (52, 334), (33, 282), (45, 226), (76, 196)], ((372, 284), 0.66)),
    "long": ("M256 470C216 470 192 460 188 424C178 380 186 300 200 222Q256 200 312 222C326 300 334 380 324 424C320 460 296 470 256 470Z",
             [(268, 430), (330, 456), (372, 426), (366, 374), (392, 336)], ((256, 158), 0.64)),
    "ball": ("M256 476C176 476 120 426 120 352C120 276 180 226 256 226C332 226 392 276 392 352C392 426 336 476 256 476Z",
             [(374, 390), (362, 440), (294, 466), (214, 462), (158, 428)], ((256, 250), 0.78)),
    # 扒在屏幕右边：只冒出脑袋和两只爪子，身子和尾巴都在屏幕外面（见 wall()）
    "peek": ("M446 500C390 500 356 460 356 400C362 330 384 270 440 250C500 240 540 300 540 380C540 460 500 500 446 500Z",
             [(450, 420), (480, 400), (495, 365), (500, 330), (498, 300)], ((264, 322), 0.9)),
}
BODY_POINTS = 48
TAIL_WIDTH = 36
# App 每 0.3 秒推着它走 11dp，画布 72dp 宽：折成每帧几个单位。脚踩在地上时按这个速度往后退，才不打滑
SPEED = 11 / 72 * 512 / 18
SIDE_MID = 502
MIDDLE = {"sideL": SIDE_MID, "peekL": 512}  # 朝左的几个姿势是朝右的翻过来：x 变成 MIDDLE - x

# 贴在屏幕边上时，App 把画布往外推、再绕底边中点往里歪 14 度，露出来的只有屏幕边这条线以内的部分
WALL_LEAN = math.radians(14)


def wall(y):
    """贴右边时，画布上高 [y] 处屏幕边在哪个 x。"""
    return 256 + (57 - (y - 512) * math.sin(WALL_LEAN)) / math.cos(WALL_LEAN)


# 骨头：名字 → (挂在哪, 支点, 缩放)。支点是画布坐标
BONES = {
    "spin": (None, (246, 330), 1), "hop": ("spin", (256, FLOOR), 1), "squash": ("hop", (256, FLOOR), 1),
    "bob": ("squash", (256, FLOOR), 1),
    "body": ("bob", (256, FLOOR), 1), "trunk": ("body", (246, 380), 1), "belly": ("trunk", (256, 340), 1),
    "loafMarks": ("trunk", (290, 420), 1), "sideMarks": ("trunk", (246, 400), 1), "longMarks": ("trunk", (256, 400), 1),
    "neck": ("bob", HEAD, 1), "tilt": ("neck", CHIN, 1),
    "earL": ("tilt", (148, 268), 1), "earR": ("tilt", (324, 268), 1),
    # 五官跟着视线挪一点，头就像转了过去；眼睛再多挪一点
    "turn": ("tilt", HEAD, 1), "faceIn": ("turn", HEAD, 0.34), "face": ("faceIn", HEAD, 1), "faceOut": ("face", HEAD, 1 / 0.34),
    "pawL": ("squash", (172, FLOOR), 1), "pawR": ("squash", (300, FLOOR), 1),
    "upL": ("squash", (96, 520), 1), "upR": ("squash", (384, 520), 1),
    "laptop": ("squash", (236, FLOOR), 1),
    "gripL": ("squash", (100, 400), 1), "gripR": ("squash", (400, 400), 1),
    "armL": ("body", (210, 262), 1), "armR": ("body", (302, 262), 1),
    "legL": ("body", (222, 432), 1), "legR": ("body", (290, 432), 1),
}
# 走路的四条腿：胯、膝、脚三节，直着站时的位置。膝在胯下 THIGH，脚在膝下 SHIN
THIGH, SHIN, HIP = 46, 50, 412
WALKING = {"hindN": 122, "foreN": 318, "hindF": 146, "foreF": 342}
for _n, _x in WALKING.items():
    BONES.update({_n: ("body", (_x, HIP), 1), _n + "K": (_n, (_x, HIP + THIGH), 1), _n + "F": (_n + "K", (_x, HIP + THIGH + SHIN), 1)})
for _side, _x in (("L", 172), ("R", 300)):
    BONES.update({
        "lid" + _side: ("faceOut", (_x, 348), 1), "eye" + _side: ("lid" + _side, (_x, 348), 1),
        "gazeIn" + _side: ("eye" + _side, (_x, 348), 0.36), "gaze" + _side: ("gazeIn" + _side, (_x, 348), 1),
        "iris" + _side: ("gaze" + _side, (_x, 348), 1 / 0.36), "dizzy" + _side: ("faceOut", (_x, 348), 1),
    })
EYES = ["happy", "squint", "shiny"]
MOUTHS = ["mouth", "grin", "grump", "wail"]
for _n in EYES + MOUTHS:
    BONES[_n] = ("faceOut", HEAD, 1)
MARKS = {"ex": (70, 176), "q": (72, 170), "qq": (128, 92), "anger": (392, 214), "sweat": (404, 232),
         "spark0": (236, 100), "spark1": (236, 100), "spark2": (236, 100)}
for _n, _at in MARKS.items():
    BONES[_n] = ("tilt", _at, 1)
HIDDEN = {*EYES, "grin", "grump", "wail", *MARKS, "dizzyL", "dizzyR", "upL", "upR", "laptop", "sideMarks", "longMarks"}
# 平时缩在身子里的，用到时长出来
TUCKED = {"gripL", "gripR", "belly", "armL", "armR", "legL", "legR", *WALKING}
TUCK = (250, 400)  # 缩在哪：每个姿势里这一点都在身子里面

TAIL_POINTS = 13


def curve(points, n):
    """过这几个点的顺滑曲线上均匀取 n 个点（Catmull-Rom）。"""
    p = [points[0], *points, points[-1]]
    out = []
    for i in range(n):
        t = i / (n - 1) * (len(points) - 1)
        k = min(int(t), len(points) - 2)
        t -= k
        a, b, c, d = p[k:k + 4]
        out.append(tuple(0.5 * (2 * b[j] + (c[j] - a[j]) * t + (2 * a[j] - 5 * b[j] + 4 * c[j] - d[j]) * t * t
                                + (3 * b[j] - a[j] - 3 * c[j] + d[j]) * t ** 3) for j in (0, 1)))
    return out


def parse(d):
    """SVG 路径（只认大写 M L C Q Z）→ [(闭合, [(点, 进手柄, 出手柄)])]，手柄是相对点的偏移。"""
    out, points, closed = [], [], False
    tokens = re.findall(r"[MLCQZ]|-?[\d.]+", d)
    i, cmd = 0, None

    def finish():
        nonlocal points, closed
        if points:
            if closed and len(points) > 1 and math.dist(points[0][0], points[-1][0]) < 0.01:
                points[0][1] = points[-1][1]
                points.pop()
            out.append((closed, points))
        points, closed = [], False

    def take(n):
        nonlocal i
        v = [float(t) for t in tokens[i:i + 2 * n]]
        i += 2 * n
        return list(zip(v[::2], v[1::2]))

    while i < len(tokens):
        if tokens[i].isalpha():
            cmd = tokens[i]
            i += 1
        if cmd == "Z":
            closed = True
            finish()
        elif cmd == "M":
            finish()
            points.append([take(1)[0], (0, 0), (0, 0)])
            cmd = "L"
        elif cmd == "L":
            points.append([take(1)[0], (0, 0), (0, 0)])
        else:
            start = points[-1][0]
            if cmd == "C":
                a, b, end = take(3)
            else:
                m, end = take(2)
                a, b = [tuple(e[j] + (m[j] - e[j]) * 2 / 3 for j in (0, 1)) for e in (start, end)]
            points[-1][2] = (a[0] - start[0], a[1] - start[1])
            points.append([end, (b[0] - end[0], b[1] - end[1]), (0, 0)])
    finish()
    return out


def sampled(d, n):
    """闭合路径上按弧长均匀取 n 个点，从写在最前面的那个点开始。"""
    (_, points), = parse(d)
    dense = []
    for k, (p, _, b) in enumerate(points):
        q, a, _ = points[(k + 1) % len(points)]
        c1, c2 = (p[0] + b[0], p[1] + b[1]), (q[0] + a[0], q[1] + a[1])
        for j in range(40):
            t = j / 40
            dense.append(tuple((1 - t) ** 3 * p[i] + 3 * (1 - t) ** 2 * t * c1[i] + 3 * (1 - t) * t * t * c2[i] + t ** 3 * q[i] for i in (0, 1)))
    dense.append(dense[0])
    walked = [0.0]
    for a, b in zip(dense, dense[1:]):
        walked.append(walked[-1] + math.dist(a, b))
    out, k = [], 0
    for i in range(n):
        want = walked[-1] * i / n
        while walked[k + 1] < want:
            k += 1
        t = (want - walked[k]) / max(walked[k + 1] - walked[k], 1e-6)
        out.append(tuple(dense[k][j] + (dense[k + 1][j] - dense[k][j]) * t for j in (0, 1)))
    return out


def mirror(points, pose):
    return [(MIDDLE[pose] - x, y) for x, y in points]


def body_of(pose):
    """身子轮廓的点。都从底边中间起、顺时针数，编号对得上，捏过去时才不会拧起来。"""
    points = sampled(POSES[pose.rstrip("LR")][0], BODY_POINTS)
    if pose in MIDDLE:
        points = mirror(points, pose)
        points = points[:1] + points[:0:-1]
    # 趴着的轮廓从左下角写起，挪到底边中间
    if pose == "front":
        k = min(range(BODY_POINTS), key=lambda i: math.dist(points[i], (320, 512)))
        points = points[k:] + points[:k]
    return points


def tail_of(pose):
    points = curve(POSES[pose.rstrip("LR")][1], TAIL_POINTS)
    return mirror(points, pose) if pose in MIDDLE else points


def head_of(pose):
    (x, y), scale = POSES[pose.rstrip("LR")][2]
    return (MIDDLE[pose] - x if pose in MIDDLE else x, y), scale


def oval(x, y, rx, ry=None):
    k, ry = 0.5523, rx if ry is None else ry
    return (f"M{x - rx} {y}C{x - rx} {y - ry * k} {x - rx * k} {y - ry} {x} {y - ry}C{x + rx * k} {y - ry} {x + rx} {y - ry * k} {x + rx} {y}"
            f"C{x + rx} {y + ry * k} {x + rx * k} {y + ry} {x} {y + ry}C{x - rx * k} {y + ry} {x - rx} {y + ry * k} {x - rx} {y}Z")


def move(d, dx, dy, k=1.0):
    """整条路径放大 [k] 倍再平移。"""
    n = iter(range(10 ** 6))
    return re.sub(r"-?\d+\.?\d*", lambda m: f"{float(m[0]) * k + (dx if next(n) % 2 == 0 else dy):.3f}", d)


def star(x, y, r, waist=0.3):
    """四角星。"""
    w = r * waist
    return (f"M{x} {y - r}Q{x + w * .4} {y - w * .4} {x + r} {y}Q{x + w * .4} {y + w * .4} {x} {y + r}"
            f"Q{x - w * .4} {y + w * .4} {x - r} {y}Q{x - w * .4} {y - w * .4} {x} {y - r}Z")


def spiral(x, y, r):
    pts = [(x + r * t / 26 * math.cos(t * 0.6), y + r * t / 26 * math.sin(t * 0.6)) for t in range(2, 27)]
    return "M" + "L".join(f"{a:.1f} {b:.1f}" for a, b in pts)


def pad(x, y, k):
    return oval(x, y + 5 * k, 8 * k, 6.5 * k) + "".join(oval(x + dx * k, y + dy * k, 2.9 * k, 3.6 * k) for dx, dy in ((-9.5, -3), (-3.6, -8), (3.6, -8), (9.5, -3)))


def wedge(x, y, angle, length, width, bend=0.2):
    """一道虎斑：根部宽、末端尖，微微弯。[angle] 是朝哪个方向伸（弧度）。"""
    c, s_ = math.cos(angle), math.sin(angle)

    def p(a, b):
        return f"{x + a * c - b * s_:.1f} {y + a * s_ + b * c:.1f}"

    w, b = width / 2, bend * length
    return (f"M{p(0, -w)}C{p(length * .4, -w * 1.15 + b * .1)} {p(length * .75, b * .6 - w * .5)} {p(length, b)}"
            f"C{p(length * .62, b * .75 + w * .5)} {p(length * .3, w * 1.2 + b * .1)} {p(0, w)}Q{p(-w * .35, 0)} {p(0, -w)}Z")


def parts():
    """从后到前：(挂在哪, 路径, [画笔])。画笔是 (填色,) 或 (描边色, 粗细[, "flat" 平头])，同一条路径上从下往上叠。"""
    out = []

    def fill(bone, d, c, edge=0):
        out.append((bone, d, [(c,)] + ([(EDGE, edge)] if edge else [])))

    def line(bone, d, c, w):
        out.append((bone, d, [(c, w)]))

    out.append(("tail", None, [(EDGE, TAIL_WIDTH + 6), (FUR, TAIL_WIDTH)]))
    for i in range(3, TAIL_POINTS - 1, 2):
        out.append(("tail", i, [(STRIPE, TAIL_WIDTH)]))

    def leg(bone, far):
        """走路的腿：先画一圈描边，再盖上毛色，节与节之间就没有缝。"""
        fur, sock, dark = (FAR_FUR, FAR_SOCK, FAR_STRIPE) if far else (FUR, SOCK, STRIPE)
        x, knee, foot = WALKING[bone], HIP + THIGH, HIP + THIGH + SHIN
        thigh, shin = f"M{x} {HIP}L{x} {knee}", f"M{x} {knee}L{x} {foot - 5}"
        paw = f"M{x - 30} {foot + 4}C{x - 32} {foot - 14} {x - 16} {foot - 20} {x + 2} {foot - 20}C{x + 20} {foot - 20} {x + 32} {foot - 12} {x + 31} {foot + 6}C{x + 30} {foot + 20} {x - 28} {foot + 20} {x - 30} {foot + 4}Z"
        # 大腿的描边从根部往下才有、上头是平口：毛色在根部和身子连成一片
        out.append((bone, f"M{x} {HIP + 10}L{x} {knee}", [(EDGE, 56, "flat")]))
        line(bone + "K", shin, EDGE, 42)
        fill(bone + "F", paw, sock, 6)
        line(bone, thigh, fur, 50)
        line(bone + "K", shin, fur, 36)
        fill(bone + "K", wedge(x + 17, knee + 14, math.pi - .1, 32, 11, .1), dark)
        line(bone + "F", f"M{x - 8} {foot + 4}L{x - 7} {foot + 13}M{x + 9} {foot + 4}L{x + 9} {foot + 13}", CREASE, 3.6)

    leg("hindF", True)
    leg("foreF", True)
    # 悬空时的后腿
    for side, x, m in (("L", 222, -1), ("R", 290, 1)):
        bone = "leg" + side
        line(bone, f"M{x} 432L{x + 6 * m} 474", EDGE, 52)
        line(bone, f"M{x} 432L{x + 6 * m} 474", FUR, 46)
        fill(bone, oval(x + 8 * m, 486, 28, 20), SOCK, 5)
        fill(bone, pad(x + 8 * m, 486, 1.35), PINK)
    out.append(("trunk", None, [(FUR,), (EDGE, 6)]))
    fill("belly", "M228 236C216 300 214 380 222 418C228 440 240 448 256 448C272 448 284 440 290 418C298 380 296 300 284 236Z", SOCK)
    down = math.pi / 2
    for x, y, a, l, w in ((366, 366, 1.75, 62, 24), (402, 384, 2.05, 66, 24), (432, 412, 2.4, 62, 22), (447, 452, 2.8, 52, 20)):
        fill("loafMarks", wedge(x, y, a, l, w), STRIPE)
    fill("sideMarks", "M92 430C130 442 190 428 236 434C290 440 340 444 372 424C356 450 330 453 306 452C270 451 262 440 236 436C200 432 160 450 128 450C112 450 100 442 92 430Z", LIGHT)
    for x, y, l in ((104, 318, 70), (146, 306, 78), (190, 309, 72), (234, 309, 66), (276, 304, 56)):
        fill("sideMarks", wedge(x, y, down + .28, l, 24, -.12), STRIPE)
    for y in (300, 340, 380):
        edge = {300: 192, 340: 187, 380: 186}[y]
        fill("longMarks", wedge(edge + 3, y, .35, 40, 19, .1), STRIPE)
        fill("longMarks", wedge(512 - edge - 3, y, math.pi - .35, 40, 19, -.1), STRIPE)
    leg("hindN", False)
    leg("foreN", False)
    for side, x, m in (("L", 210, -1), ("R", 302, 1)):
        bone, end = "arm" + side, x + 20 * m
        line(bone, f"M{x} 262L{end} 322", EDGE, 48)
        line(bone, f"M{x} 262L{end} 322", FUR, 42)
        fill(bone, wedge(x + 26 * m, 288, (math.pi - .2) if m > 0 else .2, 36, 12, .05 * m), STRIPE)
        fill(bone, oval(end + 3 * m, 336, 26, 22), SOCK, 5)
        line(bone, f"M{end - 4 * m} 342L{end - 5 * m} 352M{end + 9 * m} 342L{end + 10 * m} 351", CREASE, 4)

    # ── 头：MeltyCat 的短毛脸型，取右半边对称过来，K 是放大倍数 ──
    cx, cy = HEAD
    K = 4.6

    def at(d, k=K):
        return move(d, cx, cy, k)

    fill("tilt", at("M0 -23.5C4 -23.8 8 -23.4 13 -22C20 -21 28 -17 31 -12C34 -7 36 -2 36 5C36 14 31.5 21 24 24C15 27.6 8 28 0 28C-8 28 -15 27.6 -24 24C-31.5 21 -36 14 -36 5C-36 -2 -34 -7 -31 -12C-28 -17 -20 -21 -13 -22C-8 -23.4 -4 -23.8 0 -23.5Z"), FUR, 6)
    for m in (1, -1):
        # 额头两道、脸颊两道
        for d in ("M1.2 -23.2C2.2 -20 3.8 -15.5 3.4 -11C5.4 -14.500 6.700 -19 7.200 -23C5 -23.6 3 -23.6 1.2 -23.2Z",
                  "M9 -22.6C10.200 -20 10.300 -16.500 9.400 -12.500C12.500 -15 14.600 -18.500 16.200 -21.200C14 -22 11.500 -22.4 9 -22.6Z",
                  "M35.400 0C32 -3.500 29 -3.500 25.500 -2C29 -1.500 32 .5 35.700 2.800Z", "M35.800 7.500C32 5.200 29 5.400 25 7.400C28.500 7.800 32 9.600 34.900 12.400Z"):
            pts = re.sub(r"(-?[\d.]+) (-?[\d.]+)", lambda q: f"{float(q[1]) * m} {q[2]}", re.sub(r"(?<=[ C])\.(\d)", r"0.\1", d))
            fill("tilt", at(pts), STRIPE)
        side = "R" if m > 0 else "L"
        ear = f"M{9 * m} -21C{11 * m} -27 {13.5 * m} -33 {17 * m} -38.500C{19 * m} -42 {22.5 * m} -42 {24 * m} -39C{26.5 * m} -33 {28 * m} -26 {28.8 * m} -17.5"
        fill("ear" + side, at(ear + f"Q{20 * m} -14 {9 * m} -21Z"), FUR)
        line("ear" + side, at(ear), EDGE, 6)
        fill("ear" + side, at(f"M{21.5 * m} -36C{19 * m} -35 {16 * m} -29 {14 * m} -23.5C{18 * m} -23 {22 * m} -20.500 {25 * m} -17.500C{25.5 * m} -24 {24 * m} -31 {21.5 * m} -36Z"), PINK)
    fill("faceOut", at("M0 8C5 8 13 11 13 17.500C13 22.500 6 24 0 24C-6 24 -13 22.500 -13 17.500C-13 11 -5 8 0 8Z"), SOCK)
    for m in (1, -1):
        for y0, lift in ((9.5, 2.2), (13, 0), (16.5, -2.2)):
            line("faceOut", at(f"M{19 * m} {y0 + 1}Q{24 * m} {y0 - lift * .7} {31 * m} {y0 - lift}"), WHISKER, 4)
    for side, x in (("L", 172), ("R", 300)):
        fill("eye" + side, oval(x, 348, 42, 41), IRIS, 4)
        fill("iris" + side, oval(x, 348, 21, 32), LINE)
        fill("iris" + side, oval(x - 9, 333, 8.5, 9.5) + oval(x + 8, 364, 4), WHITE)
        line("dizzy" + side, spiral(x, 348, 34), LINE, 8)
    line("happy", at("M-23 2Q-17 -9 -11 2M11 2Q17 -9 23 2", 4), LINE, 14)
    line("squint", at("M-24 -8L-12 -1L-24 6M24 -8L12 -1L24 6", 4), LINE, 14)
    for x in (172, 300):
        fill("shiny", oval(x, 348, 44, 44), IRIS, 4)
        fill("shiny", oval(x, 348, 34, 35), LINE)
        fill("shiny", star(x - 8, 338, 20) + oval(x + 13, 366, 6.5), WHITE)
    fill("grin", at("M-8 15Q0 17.500 8 15Q7.500 27 0 27Q-7.500 27 -8 15Z", 4), DEEP)
    fill("grin", at(oval(0, 23.6, 4.4, 2.8), 4), PINK)
    fill("wail", at(oval(0, 20.5, 5.4, 6.4), 4), DEEP)
    fill("wail", at(oval(0, 23.7, 3.6, 2.6), 4), PINK)
    line("mouth", at("M0 13.500Q-4 19.500 -8 15.500M0 13.500Q4 19.500 8 15.500", 4), LINE, 7.5)
    line("grump", at("M-6 21Q0 14.500 6 21", 4), LINE, 8)
    fill("faceOut", at("M-4.200 8.600Q0 7.200 4.200 8.600Q3.600 12.400 0 14Q-3.600 12.400 -4.200 8.600Z", 4), NOSE)
    # ── 记号 ──
    fill("ex", "M54 104Q70 92 86 104L78 176Q70 184 62 176Z" + oval(70, 206, 11), RED)
    line("q", "M46 132C46 92 104 92 104 132C104 158 74 156 74 180", GOLD, 15)
    fill("q", oval(74, 206, 10), GOLD)
    line("qq", "M112 66C112 42 148 42 148 66C148 82 130 82 130 96", BLUE, 10)
    fill("qq", oval(130, 113, 6.5), BLUE)
    line("anger", "M372 200Q386 202 386 186M400 186Q400 202 414 200M414 228Q400 226 400 242M386 242Q386 226 372 228", RED, 9)
    fill("sweat", "M404 200C420 226 428 238 428 248C428 262 417 270 404 270C391 270 380 262 380 248C380 238 388 226 404 200Z", BLUE)
    fill("sweat", oval(394, 246, 5, 9), WHITE)
    fill("spark0", star(236, 100, 34), GOLD)
    # 绕着头转的一条小鱼
    fill("spark1", "M206 100C216 78 246 78 256 98L272 84L272 116L256 102C246 122 216 122 206 100Z", BLUE)
    fill("spark1", oval(220, 97, 3.6), WHITE)
    fill("spark2", star(236, 100, 26), RED)
    # ── 前爪和电脑，压在下巴前面 ──
    fill("laptop", "M136 444Q136 430 150 430L322 430Q336 430 336 444L344 520L128 520Z", STEEL)
    fill("laptop", "M124 504L348 504L352 520L120 520Z", STEEL_DARK)
    fill("laptop", pad(236, 468, 1.7), WHITE)
    for side, x in (("L", 172), ("R", 300)):
        fill("paw" + side, f"M{x - 24} 512C{x - 62} 512 {x - 54} 456 {x} 456C{x + 54} 456 {x + 62} 512 {x + 24} 512Z", FUR, 6)
        fill("paw" + side, f"M{x - 24} 510C{x - 54} 510 {x - 50} 484 {x - 40} 478C{x - 20} 486 {x + 20} 486 {x + 40} 478C{x + 50} 484 {x + 54} 510 {x + 24} 510Z", SOCK)
        fill("paw" + side, f"M{x - 34} 466C{x - 14} 474 {x + 14} 474 {x + 34} 466C{x + 38} 470 {x + 40} 472 {x + 41} 475C{x + 18} 482 {x - 18} 482 {x - 41} 475C{x - 40} 472 {x - 38} 470 {x - 34} 466Z", STRIPE)
        line("paw" + side, f"M{x - 13} 492L{x - 12} 506M{x + 13} 492L{x + 12} 506", CREASE, 5)
    # 从屏幕外伸进来扒着边的爪子：画成竖着往上伸的，根部在支点，贴边时放倒
    for side in "LR":
        x, y = BONES["grip" + side][1]
        line("grip" + side, f"M{x} {y + 40}L{x} {y - 34}", EDGE, 62)
        line("grip" + side, f"M{x} {y + 40}L{x} {y - 34}", FUR, 56)
        fill("grip" + side, oval(x, y - 44, 35, 27), SOCK, 6)
        line("grip" + side, f"M{x - 11} {y - 52}L{x - 12} {y - 66}M{x + 11} {y - 52}L{x + 12} {y - 66}", CREASE, 5)
    # 举起来的爪子露出肉垫
    for side, x in (("L", 96), ("R", 384)):
        line("up" + side, f"M{x} 540L{x} 428", EDGE, 68)
        line("up" + side, f"M{x} 540L{x} 428", FUR, 62)
        fill("up" + side, wedge(x - 30, 470, .1, 46, 15, .1) + wedge(x + 30, 494, math.pi - .1, 46, 15, -.1), STRIPE)
        fill("up" + side, oval(x, 408, 44, 39), SOCK, 6)
        fill("up" + side, pad(x, 408, 2.4), PINK)
    return out


class Cat:
    def scene(self):
        rig = rive.Rig()
        rig.node("ringScale", None, 236, 330)
        for name, (parent, (x, y), scale) in BONES.items():
            px, py = BONES[parent][1] if parent else (0, 0)
            rig.add(name, obj(2, (NAME, s(name)), (PARENT, u(rig.pid(parent))), (X, f(x - px)), (Y, f(y - py)),
                              (SX, f(scale)), (SY, f(scale)), (OPACITY, f(0.0 if name in HIDDEN else 1.0))))
        for name in ("gazeL", "gazeR", "face"):
            rig.bind(name, X, "gazeX", 0)
            rig.bind(name, Y, "gazeY", 1)
        # 文件里靠前的画在上面
        for bone, d, paints in reversed(parts()):
            owner = "trunk" if bone == "tail" else bone
            px, py = BONES[owner][1]
            shape = rig.add(None, obj(3, (PARENT, u(rig.pid(owner))), (X, f(0.0)), (Y, f(0.0))))
            if bone in ("tail", "trunk"):
                # 尾巴、身子的每个点都有名字，姿势和动作直接挪它们；d 是第几节尾巴上的环纹
                points = tail_of("front") if bone == "tail" else body_of("front")
                span = range(len(points)) if d is None else range(d, min(d + 2, len(points)))
                key = "body" if bone == "trunk" else "tail" + ("b" if d is None else f"r{d}x")
                self.path(rig, shape, bone == "trunk", [((points[i][0] - px, points[i][1] - py), (0, 0), (0, 0)) for i in span],
                          [f"{key}{i}" for i in span])
            else:
                for closed, points in parse(d):
                    self.path(rig, shape, closed, [((x - px, y - py), a, b) for (x, y), a, b in points])
            for one in paints:
                if len(one) == 1:
                    paint = rig.add(None, obj(20, (PARENT, u(shape))))
                else:
                    # 环纹两头是平的，最后一节收圆
                    flat = len(one) > 2 or bone == "tail" and d is not None and d < TAIL_POINTS - 2
                    paint = rig.add(None, obj(24, (PARENT, u(shape)), (47, f(one[1])), (48, u(0 if flat else 1)), (49, u(1))))
                rig.add(None, obj(18, (PARENT, u(paint)), (37, color(one[0]))))
        rig.shape("ring", "ringScale", "ellipse", 0, 0, 330, 330, STRIPE, stroke=9)
        ring = rig.ids["ring"] - 1
        rig.objects[ring] = rig.objects[ring][:-1] + bytes([OPACITY]) + f(0.0) + b"\0"
        rig.bind("ringScale", SX, "voice", 2)
        rig.bind("ringScale", SY, "voice", 2)
        return rig

    @staticmethod
    def path(rig, shape, closed, points, names=None):
        path = rig.add(None, obj(16, (PARENT, u(shape)), (32, u(int(closed)))))
        for i, ((x, y), a, b) in enumerate(points):
            at = [(PARENT, u(path)), (24, f(x)), (25, f(y))]
            if a == b == (0, 0):
                data = obj(5, *at)
            else:
                data = obj(6, *at, (84, f(math.atan2(a[1], a[0]))), (85, f(math.hypot(*a))), (86, f(math.atan2(b[1], b[0]))), (87, f(math.hypot(*b))))
            rig.add(names[i] if names else None, data)

    @staticmethod
    def wag(pose, frames=1, cycles=1, amount=0.0, lag=1.6, lean=0.0):
        """尾巴每一节绕根部转，离根越远转得越多、慢半拍。[lean] 是整条往外歪多少。"""
        px, py = BONES["trunk"][1]
        points = tail_of(pose)
        steps = min(frames, 12 * cycles) if amount else 0
        out = {}
        for i, (x, y) in enumerate(points):
            dx, dy, reach = x - points[0][0], y - points[0][1], i / (TAIL_POINTS - 1)
            keys = []
            for j in range(steps + 1):
                a = (amount * math.sin(2 * math.pi * cycles * j / max(steps, 1) - lag * reach) + lean) * reach ** 1.3
                keys.append((round(frames * j / max(steps, 1)), points[0][0] + dx * math.cos(a) - dy * math.sin(a) - px, points[0][1] + dx * math.sin(a) + dy * math.cos(a) - py))
            for part in ["b", *(f"r{r}x" for r in range(3, TAIL_POINTS - 1, 2) if r <= i <= r + 1)]:
                out[(f"tail{part}{i}", 24)] = [(t, v) for t, v, _ in keys]
                out[(f"tail{part}{i}", 25)] = [(t, v) for t, _, v in keys]
        return out

    @staticmethod
    def stand(pose, frames=1, squish=None):
        """摆成 [pose]：身子轮廓、头的位置、露出哪几条腿。[squish] (x, y, 相位 0..1) → (x, y) 让轮廓一直在变。"""
        px, py = BONES["trunk"][1]
        steps = 12 if squish else 0
        out = {}
        for i, (x, y) in enumerate(body_of(pose)):
            keys = [(round(frames * j / max(steps, 1)), *(squish(x, y, j / steps) if squish else (x, y))) for j in range(steps + 1)]
            out[(f"body{i}", 24)] = [(t, a - px) for t, a, _ in keys]
            out[(f"body{i}", 25)] = [(t, b - py) for t, _, b in keys]
        (hx, hy), scale = head_of(pose)
        out.update({("neck", X): [(0, hx - 256)], ("neck", Y): [(0, hy - FLOOR)], ("neck", SX): [(0, scale)], ("neck", SY): [(0, scale)]})
        kind = pose.rstrip("LR")
        # 花纹从身子里长出来、收回去，变形途中不会掉在身子外面
        for name, on in (("loafMarks", "front"), ("sideMarks", "side"), ("longMarks", "long")):
            out[(name, OPACITY)] = [(0, float(kind == on))]
            out[(name, SX)] = out[(name, SY)] = [(0, 1.0 if kind == on else 0.001)]
        shown = {"side": WALKING, "long": ("belly", "armL", "armR", "legL", "legR"), "ball": ("belly", "armL", "armR", "legL", "legR")}.get(kind, ())
        for name in sorted(TUCKED):  # 顺序固定，同样的脚本每次生成的文件一字不差
            out[(name, SX)] = out[(name, SY)] = [(0, 1.0 if name in shown else 0.001)]
            x, y = BONES[name][1] if name in shown else TUCK
            ox, oy = BONES[BONES[name][0]][1]
            out[(name, X)], out[(name, Y)] = [(0, x - ox)], [(0, y - oy)]
        for name in ("pawL", "pawR"):
            out[(name, SX)] = out[(name, SY)] = [(0, 1.0 if kind == "front" else 0.001)]
            x, y = BONES[name][1] if kind == "front" else TUCK
            out[(name, X)], out[(name, Y)] = [(0, x - 256)], [(0, y - FLOOR)]
        if kind == "peek":
            # 两只爪子一上一下扒着屏幕边，爪尖朝里
            toward = 1 if pose.endswith("L") else -1
            for name, y in (("gripL", 158), ("gripR", 446)):
                x = wall(y) + 6
                out[(name, SX)] = out[(name, SY)] = [(0, 1.0)]
                out[(name, X)], out[(name, Y)] = [(0, (512 - x if toward > 0 else x) - 256)], [(0, y - FLOOR)]
                out[(name, ROT)] = [(0, toward * (math.pi / 2 - WALL_LEAN))]
            out[("tilt", ROT)], out[("turn", X)] = [(0, toward * 0.06)], [(0, toward * 16)]
        if kind == "side":
            toward = -1 if pose.endswith("L") else 1
            out[("turn", X)] = [(0, 40 * toward)]
            far = "R" if toward > 0 else "L"
            out[("eye" + far, SX)], out[("ear" + far, SX)] = [(0, 0.72)], [(0, 0.8)]
            out[("sideMarks", SX)] = [(0, float(toward))]
        return out

    @staticmethod
    def steps(toward, cycles=4, period=36, duty=0.66):
        """猫走路：后脚、同侧前脚、对侧后脚、对侧前脚依次落地，每只脚有 [duty] 的时间踩着地。

        先定脚：踩地时在地面上一动不动（相对身子匀速往后退），离地后往前甩。再由胯和脚的距离反推膝盖怎么弯。
        身子前后轮流沉一点，头慢半拍跟着点。几个循环里只有一次扭头看你、甩一下耳朵，免得像节拍器。
        """
        frames = cycles * period
        reach = SPEED * duty * period / 2
        tracks = {}

        def put(node, prop, frame, value):
            tracks.setdefault((node, prop), []).append((frame, value))

        def sway(frame):
            """身子此刻沉多少、前后倾多少：每落一对脚沉一下。"""
            a = 4 * math.pi * frame / period
            return 3.2 * math.sin(a + 0.6), 0.02 * math.sin(a + 2.1)

        for frame in range(0, frames + 1, 2):
            drop, pitch = sway(frame)
            put("trunk", Y, frame, 380 - FLOOR + drop)
            put("trunk", ROT, frame, toward * pitch)
            late, _ = sway(frame - 4)
            look = math.exp(-((frame - 2.45 * period) / 14) ** 2)  # 第三圈扭头看一眼
            (hx, hy), _ = head_of("sideR" if toward > 0 else "sideL")
            put("neck", X, frame, hx - 256 + toward * 3 * math.sin(4 * math.pi * frame / period - 0.4))
            put("neck", Y, frame, hy - FLOOR + 1.5 * late - 5 * look)
            put("tilt", ROT, frame, toward * (0.02 * math.sin(2 * math.pi * frame / period) - 0.05 * look))
            put("turn", X, frame, toward * (40 - 28 * look))
            for name, start in (("hindN", 0.0), ("foreN", 0.25), ("hindF", 0.5), ("foreF", 0.75)):
                u_ = (frame / period - start) % 1
                if u_ < duty:
                    x, lift, pointed = reach - 2 * reach * u_ / duty, 0.0, 0.0
                else:
                    t = (u_ - duty) / (1 - duty)
                    slope = -SPEED * (1 - duty) * period
                    x = ((2 * t ** 3 - 3 * t * t + 1) * -reach + (t ** 3 - 2 * t * t + t) * slope + (3 * t * t - 2 * t ** 3) * reach + (t ** 3 - t * t) * slope)
                    lift = (26 if name.startswith("fore") else 20) * math.sin(math.pi * t ** 0.8)
                    pointed = 0.75 * math.sin(math.pi * min(t * 1.5, 1))
                hip = (WALKING[name], HIP + drop + pitch * (WALKING[name] - 246))
                foot = (WALKING[name] + x, HIP + 80 - lift)
                dx, dy = foot[0] - hip[0], foot[1] - hip[1]
                far = min(math.hypot(dx, dy), THIGH + SHIN - 0.5)
                bend = math.acos((THIGH ** 2 + far ** 2 - SHIN ** 2) / (2 * THIGH * far))
                # 后腿膝盖朝前，前腿肘朝后
                thigh = math.atan2(-dx, dy) + (bend if name.startswith("fore") else -bend)
                knee = (hip[0] - THIGH * math.sin(thigh), hip[1] + THIGH * math.cos(thigh))
                shin = math.atan2(-(foot[0] - knee[0]), foot[1] - knee[1])
                put(name, X, frame, (hip[0] if toward > 0 else SIDE_MID - hip[0]) - 256)
                put(name, Y, frame, hip[1] - FLOOR)
                put(name, ROT, frame, toward * thigh)
                put(name + "K", ROT, frame, toward * (shin - thigh))
                put(name + "F", ROT, frame, toward * (pointed - shin))
        flick = [(0, 0.0), (int(3.3 * period), 0.0), (int(3.3 * period) + 4, 0.3), (int(3.3 * period) + 8, 0.0), (int(3.3 * period) + 12, 0.22), (int(3.3 * period) + 17, 0.0), (frames, 0.0)]
        tracks[("earL" if toward > 0 else "earR", ROT)] = [(t, -toward * v) for t, v in flick]
        return tracks

    def beats(self, _breathe):
        out = {}

        def swing(frames, amount, cycles=1, base=0.0):
            quarter = frames / (4 * cycles)
            return [(round(quarter * i), base + amount * (0, 1, 0, -1)[i % 4]) for i in range(4 * cycles)] + [(frames, base)]

        def show(frames, *spans):
            """在这几段里显示，其余时间不显示。两头各用一帧硬切。"""
            keys = [] if spans[0][0] == 0 else [(0, 0)]
            for a, b in spans:
                keys += ([(a - 1, 0)] if a > 1 else []) + [(a, 1)] + ([(b, 1), (b + 1, 0)] if b < frames else [])
            return keys

        def eyes(name, keys=((0, 1),)):
            off = [(t, 1 - v) for t, v in keys]
            return {(name, OPACITY): list(keys), ("eyeL", OPACITY): off, ("eyeR", OPACITY): off}

        def mouth(name, keys=((0, 1),)):
            return {(name, OPACITY): list(keys), ("mouth", OPACITY): [(t, 1 - v) for t, v in keys]}

        def pop(name, *keys):
            return {(name, SX): list(keys), (name, SY): list(keys)}

        def jump(*keys):
            """(帧, 高度, 高矮)：压扁时变宽，抻长时变窄。"""
            return {("hop", Y): [(t, FLOOR - 330 - h) for t, h, _ in keys], ("hop", SY): [(t, v) for t, _, v in keys],
                    ("hop", SX): [(t, 1 + (1 - v) * 0.28) for t, _, v in keys]}

        def ears(frames, amount, cycles=1, base=0.0):
            return {("earL", ROT): swing(frames, amount, cycles, base), ("earR", ROT): swing(frames, -amount, cycles, -base)}

        def raised(frames, side, start, end, keys):
            """[start] 到 [end] 举起这只爪子，[keys] 是往外歪的角度；从栏下面伸上来再收回去。"""
            sign, on = (-1 if side == "L" else 1), show(frames, (start, end))
            y = BONES["up" + side][1][1] - FLOOR
            return {("up" + side, OPACITY): on, ("paw" + side, OPACITY): [(t, 1 - v) for t, v in on],
                    ("up" + side, Y): [(0, y + 110)] * (start > 0) + [(start, y + 110), (start + 8, y), (end - 8, y), (end, y + 110)],
                    ("up" + side, ROT): [(t, sign * v) for t, v in keys]}

        def aloft(pose, left=((0, 0),), right=((0, 0),), legs=((0, 0),), squish=None, frames=1):
            """悬空：[pose] 是 long 或 ball。[left]、[right] 是胳膊往外往上转多少，[legs] 是两条腿往外撇多少。"""
            return {**self.stand(pose, frames, squish),
                    ("armL", ROT): [(t, v) for t, v in left], ("armR", ROT): [(t, -v) for t, v in right],
                    ("legL", ROT): [(t, v) for t, v in legs], ("legR", ROT): [(t, -v) for t, v in legs]}

        def beat(name, frames, loop, *tracks):
            moving = {}
            for extra in tracks:
                moving.update(extra)
            out[name] = (frames, loop, moving)

        # 待命和探头会一直挂着：只有一个静止姿势，状态机才能停帧
        beat("REST", 1, 0)
        # 被拎着：认命了，像一滩液体慢慢往下淌，鼓包顺着身子一路滑下去。手一松就结束，不怕它一直播
        def drip(x, y, t):
            depth = min(max((y - 222) / 248, 0), 1)
            wide = 1 + 0.18 * math.sin(2 * math.pi * (t - depth * 0.8)) * depth ** 0.5 + 0.14 * depth
            return 256 + (x - 256) * wide, y + 10 * depth * math.sin(2 * math.pi * (t - 0.2))

        beat("DANGLE", 108, 1, aloft("long", left=swing(108, 0.06, base=0.1), right=swing(108, -0.06, base=0.1), legs=swing(108, 0.12, base=0.05), squish=drip, frames=108),
             {("earL", ROT): [(0, -0.14)], ("earR", ROT): [(0, 0.14)], ("eyeL", SY): [(0, 0.72)], ("eyeR", SY): [(0, 0.72)],
              # 淌到最低时脚底也要留在画布里，不然会被切平
              ("legL", Y): swing(108, 7, base=432 - FLOOR - 7), ("legR", Y): swing(108, 7, base=432 - FLOOR - 7)}, self.wag("long", 108, 1, 0.3))
        for side in "RL":
            beat("PEEK" + side, 1, 0, self.wag("peek" + side), self.stand("peek" + side), {("eyeL", SY): [(0, 1.06)], ("eyeR", SY): [(0, 1.06)]})
        # 打招呼：直起来，眯眼笑，举着肉垫挥
        beat("IDLE", 96, 0, jump((0, 0, 1), (7, 0, 0.9), (17, 34, 1.06), (27, 0, 0.92), (37, 0, 1.02), (46, 0, 1), (96, 0, 1)),
             eyes("happy", show(96, (8, 86))), mouth("grin", show(96, (8, 86))),
             raised(96, "R", 10, 90, [(0, 0.1), (20, 0.1), (30, 0.42), (40, 0), (50, 0.42), (60, 0), (70, 0.42), (80, 0.1), (96, 0.1)]),
             ears(96, 0.1, 2), {("tilt", ROT): [(0, 0), (22, -0.1), (50, -0.05), (76, -0.1), (96, 0)]}, self.wag("front", 96, 2, 0.22, lean=-0.16))
        # 有新消息：耳朵竖直，连着蹦，感叹号跟着弹
        beat("ALERT", 60, 1, jump((0, 0, 0.9), (12, 40, 1.07), (24, 0, 0.9), (36, 24, 1.04), (48, 0, 0.93), (60, 0, 0.9)),
             {("ex", OPACITY): [(0, 1)], ("eyeL", SY): [(0, 1.16)], ("eyeR", SY): [(0, 1.16)], ("tilt", ROT): swing(60, 0.05), ("ex", ROT): swing(60, 0.12, 2)},
             pop("ex", (0, 0.85), (12, 1.15), (24, 0.92), (36, 1.08), (60, 0.85)), ears(60, 0.16, 2, 0.06), self.wag("front", 60, 1, 0.27, lean=-0.16))
        # 被戳：拍成饼，弹起来，落地撇嘴生气
        beat("TAP", 60, 0, jump((0, 0, 1), (4, 0, 0.58), (11, 0, 0.58), (20, 46, 1.1), (29, 0, 0.84), (37, 10, 1.03), (45, 0, 0.97), (60, 0, 1)),
             eyes("squint", show(60, (1, 42))), mouth("grump", show(60, (1, 56))),
             {("anger", OPACITY): show(60, (24, 56)), ("tilt", ROT): [(0, 0), (30, 0), (34, 0.05), (38, -0.05), (42, 0.04), (46, -0.03), (52, 0), (60, 0)]},
             pop("anger", (0, 0.2), (24, 0.2), (31, 1.25), (38, 0.95), (44, 1.1), (56, 0.8), (60, 0.8)),
             {("earL", ROT): [(0, 0), (5, -0.5), (30, -0.4), (52, 0), (60, 0)], ("earR", ROT): [(0, 0), (5, 0.5), (30, 0.4), (52, 0), (60, 0)]},
             self.wag("front", 60, 2, 0.22, lean=-0.2))
        # 彩蛋：缩成一团翻个跟头，落地转晕眼，小鱼和星星绕着头飞
        orbit = {}
        for i in range(3):
            xs, ys, size = [], [], []
            for step in range(25):
                a = 2 * math.pi * (step / 24 * 2.5 + i / 3)
                x, y = self.near(236 + 170 * math.cos(a), 176 + 40 * math.sin(a))
                frame = 56 + round(84 * step / 24)
                xs.append((frame, x)), ys.append((frame, y)), size.append((frame, 0.8 + 0.3 * math.sin(a)))
            orbit.update({(f"spark{i}", X): xs, (f"spark{i}", Y): ys, (f"spark{i}", OPACITY): show(150, (56, 140)), **pop(f"spark{i}", *size)})
        spun = [(0, 1), (2, 1), (3, 0), (142, 0), (143, 1), (150, 1)]
        beat("COMET", 150, 0, jump((0, 0, 1), (10, 0, 0.74), (18, 30, 1.06), (30, 40, 1), (42, 30, 1.04), (50, 0, 0.7), (60, 10, 1.05), (68, 0, 0.95), (76, 0, 1), (150, 0, 1)),
             {("squint", OPACITY): show(150, (3, 49)), ("eyeL", OPACITY): spun, ("eyeR", OPACITY): spun, **mouth("wail", show(150, (3, 142))),
              ("spin", ROT): [(0, 0), (12, 0), (46, 2 * math.pi), (47, 0), (150, 0)], **pop("spin", (0, 1), (12, 1), (20, 0.68), (38, 0.68), (48, 1), (150, 1)),
              ("dizzyL", OPACITY): show(150, (50, 142)), ("dizzyR", OPACITY): show(150, (50, 142)),
              ("dizzyL", ROT): [(0, 0), (50, 0), (142, 12.6), (150, 12.6)], ("dizzyR", ROT): [(0, 0), (50, 0), (142, 12.6), (150, 12.6)],
              ("tilt", ROT): [(0, 0), (60, 0), (74, 0.15), (92, -0.15), (110, 0.12), (128, -0.08), (142, 0), (150, 0)],
              ("bob", X): [(0, 0), (60, 0), (74, 10), (92, -8), (110, 7), (128, -5), (142, 0), (150, 0)]},
             orbit, self.wag("front", 150, 3, 0.22, lean=-0.16))
        # 想事情：一只爪子托着脸，头慢慢换边歪，眼睛往上瞟，问号轮流冒
        beat("THINKING", 168, 1,
             {("tilt", ROT): [(0, 0.1), (62, 0.1), (84, -0.07), (146, -0.07), (168, 0.1)], ("bob", Y): [(0, 0), (73, -6), (84, 0), (157, -6), (168, 0)],
              ("eyeL", SY): [(0, 0.9)], ("eyeR", SY): [(0, 0.9)],
              ("q", OPACITY): [(0, 1), (62, 1), (72, 0), (146, 0), (156, 1), (168, 1)], ("qq", OPACITY): [(0, 0), (30, 0), (40, 1), (130, 1), (140, 0), (168, 0)],
              ("irisL", Y): [(0, -40)], ("irisR", Y): [(0, -40)], ("irisL", X): [(0, -24), (62, -24), (84, 24), (146, 24), (168, -24)], ("irisR", X): [(0, -24), (62, -24), (84, 24), (146, 24), (168, -24)],
              ("upR", OPACITY): [(0, 1)], ("pawR", OPACITY): [(0, 0)], ("upR", ROT): [(0, -0.12), (62, -0.12), (84, -0.02), (146, -0.02), (168, -0.12)], ("upR", Y): [(0, 26)]},
             pop("q", (0, 1), (31, 1.08), (62, 1), (72, 0.3), (146, 0.3), (158, 1.15), (168, 1)),
             pop("qq", (0, 0.3), (30, 0.3), (42, 1.2), (52, 1), (90, 1.08), (130, 1), (140, 0.3), (168, 0.3)), ears(168, 0.06, 2), self.wag("front", 168, 2, 0.18, lean=-0.16))
        # 听你说：眼睛发亮，耳朵一扇一扇，跟着左右摇
        beat("LISTEN", 84, 1, jump((0, 0, 1), (10, 0, 0.95), (21, 8, 1.03), (42, 0, 1), (52, 0, 0.95), (63, 8, 1.03), (84, 0, 1)),
             eyes("shiny"), {("ring", OPACITY): [(0, 1)], ("tilt", ROT): swing(84, 0.1)}, ears(84, 0.2, 2, 0.04), self.wag("front", 84, 1, 0.22, lean=-0.16))
        # 记下来：盯着小电脑，两只爪子轮流敲；写一段抬头看一眼
        y = 0.0
        beat("TRANSCRIBE", 120, 1,
             {("laptop", OPACITY): [(0, 1)],
              ("pawL", Y): [(0, y)] + [(t, v) for n in range(6) for t, v in ((n * 12 + 3, y - 24), (n * 12 + 7, y))] + [(120, y)],
              ("pawR", Y): [(0, y)] + [(t, v) for n in range(6) for t, v in ((n * 12 + 5, y), (n * 12 + 9, y - 24), (n * 12 + 13, y))] + [(120, y)],
              ("pawL", X): [(0, -154)], ("pawR", X): [(0, 114)],
              ("neck", Y): [(0, 0)] and [(0, HEAD[1] - FLOOR - 26)],
              ("bob", Y): [(0, 0)] + [(n * 6 + 3, 5 if n % 2 == 0 else 1) for n in range(12)] + [(80, -8), (104, -8), (120, 0)],
              ("eyeL", SY): [(0, 0.76), (74, 0.76), (82, 1.05), (104, 1.05), (112, 0.76), (120, 0.76)], ("eyeR", SY): [(0, 0.76), (74, 0.76), (82, 1.05), (104, 1.05), (112, 0.76), (120, 0.76)],
              ("irisL", Y): [(0, 36), (74, 36), (82, 0), (104, 0), (112, 36), (120, 36)], ("irisR", Y): [(0, 36), (74, 36), (82, 0), (104, 0), (112, 36), (120, 36)],
              ("tilt", ROT): [(0, -0.03), (36, 0.03), (74, -0.03), (84, 0.05), (104, 0.05), (120, -0.03)]}, ears(120, 0.06, 2), self.wag("front", 120, 2, 0.17, lean=-0.16))
        # 走路：侧着身，四只脚轮着落地，见 steps()。朝哪边走各一套，掉头时直接从一套捏到另一套
        for side, toward in (("R", 1), ("L", -1)):
            beat("WALK" + side, 144, 1, self.stand("side" + side), self.steps(toward), self.wag("side" + side, 144, 2, 0.21 * toward, lag=2.4))
        # 刚被拎起来、被使劲晃：缩成一个球，挤着眼，四只爪子轮着往外顶，顶到哪边球就往哪边鼓
        def wriggle(x, y, t):
            push = math.sin(2 * math.pi * t)
            out = (x - 256) / 136
            return x + 14 * push * abs(out) + 9 * out * math.sin(4 * math.pi * t), y - 8 * math.sin(4 * math.pi * t) * (y - 226) / 250

        beat("STRUGGLE", 30, 1, eyes("squint"), mouth("wail"),
             aloft("ball", left=[(0, 0.9), (8, 0.5), (15, 0.9), (23, 1.7), (30, 0.9)], right=[(0, 0.9), (8, 1.7), (15, 0.9), (23, 0.5), (30, 0.9)],
                   legs=[(0, 0.2), (8, 0.6), (15, 0.2), (23, 0.6), (30, 0.2)], squish=wriggle, frames=30),
             {("neck", X): swing(30, 5), ("belly", SY): [(0, 0.8)], ("belly", SX): [(0, 1.8)], ("belly", Y): [(0, 376 - 380)], ("armL", X): [(0, 178 - 256)], ("armR", X): [(0, 334 - 256)], ("armL", Y): [(0, 320 - FLOOR)], ("armR", Y): [(0, 320 - FLOOR)],
              ("legL", Y): [(0, 420 - FLOOR)], ("legR", Y): [(0, 420 - FLOOR)],
              ("sweat", OPACITY): show(30, (4, 26)), ("sweat", Y): [(0, self.near(0, 200)[1]), (4, self.near(0, 200)[1]), (26, self.near(0, 280)[1]), (30, self.near(0, 280)[1])],
              ("earL", ROT): [(0, -0.4)], ("earR", ROT): [(0, 0.4)]}, self.wag("ball", 30, 1, 0.12))
        return out

    @staticmethod
    def near(x, y):
        return x - CHIN[0], y - CHIN[1]

    @staticmethod
    def animation(rig, name, duration, loop, tracks, ease):
        """同 make_riv.animation；轮廓的点和走路的关节用直线插值（关键帧已经很密），转满一圈后直接归零。"""
        out = obj(31, (55, s(name)), (56, u(rive.FPS)), (57, u(duration)), (59, u(loop)))
        by_node = {}
        for (node, prop), keys in tracks.items():
            by_node.setdefault(node, []).append((prop, keys))
        for node, props in by_node.items():
            out += obj(25, (51, u(rig.ids[node])))
            for prop, keys in props:
                out += obj(26, (53, u(prop)))
                for i, (frame, value) in enumerate(keys):
                    turned = prop == ROT and i + 1 < len(keys) and abs(value - keys[i + 1][1]) > 6 and keys[i + 1][0] == frame + 1
                    kind = [(68, u(0))] if turned else [(68, u(1))] if prop in (24, 25) or len(keys) > 30 else [(68, u(2)), (69, u(ease))]
                    out += obj(30, (67, u(frame)), *kind, (70, f(value)))
        return out

    def build(self) -> bytes:
        rive.build_scene, rive.beat_tracks, rive.animation = self.scene, self.beats, self.animation
        rive.STATES = [
            ("REST", 0, 260, ()), ("IDLE", 1, 200, ()), ("ALERT", 2, 160, ()), ("TAP", 3, 90, ()), ("COMET", 4, 120, ()), ("THINKING", 5, 220, ()),
            ("LISTEN", 6, 200, ()), ("TRANSCRIBE", 7, 220, ()),
            ("WALKR", 8, 280, (rive.when_number("side", 0, op=3),)), ("WALKL", 8, 280, (rive.when_number("side", 0, op=4),)),
            ("STRUGGLE", 9, 160, ()),
            ("PEEKR", 10, 260, (rive.when_number("side", 0, op=3),)), ("PEEKL", 10, 260, (rive.when_number("side", 0, op=4),)),
            ("DANGLE", 11, 700, ()),
        ]
        rive.FACE = ({*EYES, *MOUTHS, "eyeL", "eyeR", "dizzyL", "dizzyR"}, 70)
        pose = rive.POSE
        pose.clear()
        moved = {}
        tracks = self.beats(True)
        for _, _, beat in tracks.values():
            moved.update(dict.fromkeys(beat))
        for name, prop in moved:
            if prop in (24, 25):
                continue
            if name == "ring":
                pose[(name, prop)] = 0.0
                continue
            parent, (x, y), scale = BONES[name]
            px, py = BONES[parent][1] if parent else (0, 0)
            pose[(name, prop)] = {X: x - px, Y: y - py, ROT: 0.0, SX: scale, SY: scale, OPACITY: 0.0 if name in HIDDEN else 1.0}[prop]
        pose.update({key: keys[0][1] for key, keys in {**self.stand("front"), **self.wag("front")}.items()})
        return rive.build(True)


if __name__ == "__main__":
    target = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    target.mkdir(parents=True, exist_ok=True)
    data = Cat().build()
    (target / "pidai_cat.riv").write_bytes(data)
    print(f"pidai_cat.riv {len(data)} bytes")
