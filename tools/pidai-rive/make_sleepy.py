#!/usr/bin/env python3
"""生成小岱角色「早八人」：一个永远睡不醒的大学生，全部是本脚本里写的矢量路径。

头沿用旧版代码角色的形状和颜色，身子、骨架和动作是新做的。
身子的每一块（MORPHS）在正面、侧身、被拎起时各有一组点，切换动作时逐点变过去；
胳膊和腿是能弯的粗线，由肩（胯）、弯的方向、手腕（脚腕）三个点定，所以能从肩膀一直举过头。

用法：python make_sleepy.py <输出目录>    只用标准库
看效果用 preview.html（见 docs/pidai-rive.md）。
"""
import math
import sys
from pathlib import Path

import make_riv as rive
from make_cat import SPEED, oval, parse, wall
from make_riv import NAME, OPACITY, PARENT, ROT, SX, SY, X, Y, color, f, obj, s, u

HAIR, SKIN, BLUSH, BAGS, BUBBLE = 0xFF5A4E85, 0xFFFFDDC2, 0xB3FF9C9C, 0xFFB9A3D6, 0xE0AEDBFF
BLUE, BLUE_D, BLUE_L = 0xFF6FA8E8, 0xFF4C82C4, 0xFF8FBFF2
PANTS, PANTS_D, SHOE, SHOE_D = 0xFF46507E, 0xFF6A76A8, 0xFFFFFFFF, 0xFFB7BED2
PACK, PACK_D = 0xFFF2B04C, 0xFFC98429
SKIN_D, EYE, MOUTH, TONGUE, WHITE = 0xFFE5AE8A, 0xFF2A2433, 0xFF8A3B45, 0xFFE8927A, 0xFFFFFFFF
STICK, MATCH, ZED, BOOK, PAGE, RED = 0xFFA8733F, 0xFFE5484D, 0xFF6C7BD0, 0xFF5B8DEF, 0xFFF4F1EA, 0xFFE5484D

FLOOR = 512  # 画布底边就是栏
K = 1.68  # 头放大几倍；头里的坐标沿用旧版：下巴在 (0, 92)，眼睛在 y = 42
CHIN = (256, 380)
NAPE = (256, 380)  # 身子和头相接的地方
EYE_Y, EYE_GAP, EYE_R = 42, 27, 13
TUCK = (330, 400)  # 贴边探头时身子缩在哪

# 骨头：名字 → (挂在哪, 支点, 缩放)。头以下是画布坐标，头里是旧版的坐标
BONES = {
    "hang": (None, (256, 44), 1),  # 被拎着时绕提手晃
    "hop": ("hang", (256, FLOOR), 1), "squash": ("hop", (256, FLOOR), 1),
    "body": ("squash", NAPE, 1),
    "pack": ("body", (256, 372), 1), "trunk": ("body", (256, 452), 1), "chest": ("trunk", (256, 414), 1),
    "neck": ("squash", CHIN, K),
    "doze": ("neck", (0, 92), 1), "nod": ("doze", (0, 92), 1),
    "faceBase": ("nod", (0, 38), 1), "tuft": ("nod", (4, -70), 1), "tuftVoice": ("tuft", (4, -70), 1),
    "look": ("nod", (0, 92), 1), "mid": ("look", (0, 70), 1),
    "bubble": ("mid", (12, 70), 1), "pop": ("mid", (27, 73), 1),
    "yawn": ("mid", (0, 74), 1), "shout": ("mid", (0, 74), 1), "wave": ("mid", (0, 74), 1),
    "book": ("squash", (182, FLOOR), 1), "pad": ("body", (234, 440), 1), "pencil": ("body", (240, 454), 1),
    **{f"grip{_v}{_h}": ("squash", (400, _y), 1) for _h in "RL" for _v, _y in (("T", 168), ("B", 440))},
    "ex": ("hop", (446, 128), 1), "sweat": ("hop", (410, 130), 1),
    "waves": ("hop", (438, 288), 1), "wavesVoice": ("waves", (438, 288), 1),
}
for _i in range(3):
    BONES[f"zb{_i}"] = BONES[f"zf{_i}"] = ("hop", (256, 120), 1)
for _side, _m in (("L", -1), ("R", 1)):
    _x = _m * EYE_GAP
    BONES.update({
        "cheek" + _side: ("look", (_m * 52, 66), 1), "eye" + _side: ("look", (_x, EYE_Y), 1), "wide" + _side: ("eye" + _side, (_x, EYE_Y), 1),
        "lid" + _side: ("wide" + _side, (_x, EYE_Y), 1), "woken" + _side: ("lid" + _side, (_x, EYE_Y), 1), "shut" + _side: ("woken" + _side, (_x, EYE_Y), 1),
        "glare" + _side: ("eye" + _side, (_x, EYE_Y), 1),
        "open" + _side: ("lid" + _side, (_x, EYE_Y), 1), "ball" + _side: ("open" + _side, (_x, EYE_Y), 1),
        "cover" + _side: ("open" + _side, (_x, EYE_Y), 1), "match" + _side: ("eye" + _side, (_x, EYE_Y), 1),
    })
# 会前后换层的手脚各画几份，同一帧互换：胳膊在身子后面、前面（B、F）；左腿在右腿后面、前面（B、F）
ARMS, LEGS = ("armLB", "armRB", "armLF", "armRF"), ("legLB", "legRF", "legLF")
for _n in ARMS:
    BONES.update({_n: ("body", (256, 400), 1), "hand" + _n[3:]: (_n, (256, 400), 1)})
for _n in LEGS:
    BONES.update({_n: ("body", (256, 460), 1), "foot" + _n[3:]: (_n, (256, 495), 1)})
# 挂在头上的孩子用头里的坐标：同一个支点在头里叫什么
INSIDE = {"neck": (0, 92)}
HIDDEN = {"openL", "openR", "glareL", "glareR", "matchL", "matchR", "pop", "yawn", "shout", "wave", "ex", "sweat", "waves", "pad", "pencil", "book",
          "armLF", "armRF", "legLB", *(f"z{a}{i}" for a in "bf" for i in range(3))}
GRIPS = ("gripTR", "gripBR", "gripTL", "gripBL")  # 扒着屏幕右边、左边的两只手
ARM_POINTS, LEG_POINTS, TUFT_POINTS = 8, 5, 16


def quarter(p, n):
    """三个点定的一段弧（二次曲线）上均匀取 n 个点。"""
    a, b, c = p
    return [tuple((1 - t) ** 2 * a[i] + 2 * t * (1 - t) * b[i] + t * t * c[i] for i in (0, 1)) for t in (k / (n - 1) for k in range(n))]


def along(d, n):
    """路径上按弧长均匀取 n 个点；闭合的不重复起点。"""
    (closed, points), = parse(d)
    dense = [points[0][0]]
    for k in range(len(points) - (not closed)):
        (p, _, b), (q, a, _) = points[k], points[(k + 1) % len(points)]
        c1, c2 = (p[0] + b[0], p[1] + b[1]), (q[0] + a[0], q[1] + a[1])
        dense += [tuple((1 - t) ** 3 * p[i] + 3 * (1 - t) ** 2 * t * c1[i] + 3 * (1 - t) * t * t * c2[i] + t ** 3 * q[i] for i in (0, 1))
                  for t in (j / 40 for j in range(1, 41))]
    walked = [0.0]
    for a, b in zip(dense, dense[1:]):
        walked.append(walked[-1] + math.dist(a, b))
    out, k = [], 0
    for i in range(n):
        want = walked[-1] * i / (n if closed else n - 1)
        while k < len(walked) - 2 and walked[k + 1] < want:
            k += 1
        t = (want - walked[k]) / max(walked[k + 1] - walked[k], 1e-6)
        out.append(tuple(dense[k][j] + (dense[k + 1][j] - dense[k][j]) * t for j in (0, 1)))
    return out


def mirror(points, closed):
    """左右翻：闭合的从正上方起，翻完仍旧顺时针数，编号才对得上。"""
    flipped = [(512 - x, y) for x, y in points]
    return flipped[:1] + flipped[:0:-1] if closed else flipped


def hung(points):
    """正面的一块在被拎起时的样子：往上提、收窄一点。"""
    return [(0.9 * x + 25.6, 0.94 * (y + 12) - 15.2) for x, y in points]


# 身子的每一块：(挂在哪, 点数, 闭合, {正面, 朝右侧身, 被拎起})。拎起没写的由正面提上去得来
MORPHS = {
    "loop": ("pack", 9, False, {"front": "M236 356C236 336 276 336 276 356", "side": "M160 362C156 338 186 336 188 358",
                                "lift": "M212 96C216 70 240 38 256 38C272 38 296 70 300 96"}),
    "sack": ("pack", 64, True, {
        "front": "M256 355L320 355Q354 355 354 389L354 427Q354 461 320 461L192 461Q158 461 158 427L158 389Q158 355 192 355Z",
        "side": "M176 359L196 360L206 450L162 452C136 450 126 434 130 402C134 378 150 362 176 359Z",
        "lift": "M256 86L298 86C326 86 348 104 348 140L348 280C348 300 336 310 318 310L194 310C176 310 164 300 164 280L164 140C164 104 186 86 214 86Z"}),
    "seam": ("pack", 9, False, {"front": "M166 385C196 372 316 372 346 385", "side": "M133 416C146 408 166 410 168 424L166 450",
                                "lift": "M168 132C198 110 314 110 344 132"}),
    "torso": ("trunk", 40, True, {
        "front": "M256 353Q281 353 306 368C310 398 316 428 318 450Q318 462 304 462L208 462Q194 462 194 450C196 428 202 398 206 368Q231 353 256 353Z",
        "side": "M248 364L288 364C296 388 300 418 300 448Q300 460 288 460L212 460Q200 460 200 450C198 428 200 398 208 364Z"}),
    "hem": ("trunk", 2, False, {"front": "M200 452L312 452", "side": "M206 451L294 451"}),
    "strapL": ("trunk", 6, False, {"front": "M218 360C210 388 210 408 202 434", "side": "M262 364C276 384 268 404 246 412"}),
    "strapR": ("trunk", 6, False, {"front": "M294 360C302 388 302 408 310 434", "side": "M262 364C276 384 268 404 246 412"}),
    "hood": ("trunk", 28, True, {
        "front": "M256 355C286 355 313 358 316 372C312 392 282 396 256 396C230 396 200 392 196 372C199 358 226 355 256 355Z",
        "side": "M246 355C276 354 303 358 306 370C304 390 270 396 246 396C216 396 186 390 184 372C186 360 215 355 246 355Z"}),
}
SHOES = {"front": "M0 -13C14 -13 25 -10 24 6L24 14L-24 14L-24 6C-25 -10 -14 -13 0 -13Z",
         "side": "M0 -14C4 -14 8 -13 10 -12C24 -8 36 -4 36 10L36 14L-22 14L-22 -4C-22 -12 -12 -14 0 -14Z"}
SHOE_POINTS = 20
TUFT = "M4 -70C8 -86 26 -96 24 -105C22 -111 13 -109 15 -102"


def morph(name, pose):
    """[name] 这一块在 [pose]（front、sideR、sideL、lift）里的点。"""
    _, n, closed, drawn = MORPHS[name]
    kind = pose.rstrip("LR") if pose.startswith("side") else pose
    if kind not in drawn:
        return hung(along(drawn["front"], n))
    points = along(drawn[kind], n)
    return mirror(points, closed) if pose == "sideL" else points


def shoe(pose):
    points = along(SHOES["side" if pose.startswith("side") else "front"], SHOE_POINTS)
    if pose == "sideL":
        points = [(-x, y) for x, y in points]
        points = points[:1] + points[:0:-1]
    return points


def tuft(lean, bend=0.0):
    """呆毛：整根歪 [lean]，梢头再多弯 [bend]。"""
    points = along(TUFT, TUFT_POINTS)
    x0, y0 = points[0]
    out = []
    for i, (x, y) in enumerate(points):
        a = lean + bend * (i / (TUFT_POINTS - 1)) ** 1.2
        dx, dy = x - x0, y - y0
        out.append((x0 + dx * math.cos(a) - dy * math.sin(a), y0 + dx * math.sin(a) + dy * math.cos(a)))
    return out


def skull():
    """后脑勺：方圆的一团，比脸高出一截额头。"""
    out = []
    for i in range(72):
        a = 2 * math.pi * i / 72
        r = ((abs(math.cos(a)) / 88) ** 2.4 + (abs(math.sin(a)) / 82) ** 2.4) ** (-1 / 2.4)
        out.append((r * math.cos(a), 4 + r * math.sin(a)))
    return out


FRINGE = "M-80 30Q-46 30 -30 0Q-2 26 26 0Q42 30 80 30L80 -20L-80 -30Z"


def fringe(turn):
    """刘海的顶点：脸转过去时跟着挪，两头挪得少。"""
    (_, points), = parse(FRINGE)
    shift = (0, 1.6, 1.6, 0.55, 0.3, 0) if turn > 0 else (0.55, 1.6, 1.6, 0, 0, 0.3)
    return [(x + 9 * turn * k, y) for ((x, y), _, _), k in zip(points, shift)]


def parts():
    """从后到前：(挂在哪, 路径, [画笔])。画笔是 (填色,) 或 (描边色, 粗细)，同一条路径上从下往上叠。

    路径写成 ("点的名字", 闭合, [点]) 的，动作可以直接挪这些点。
    """
    out = []

    def fill(bone, d, c, edge=None, w=0):
        out.append((bone, d, [(c,)] + ([(edge, w)] if edge else [])))

    def line(bone, d, *paints):
        out.append((bone, d, list(paints)))

    def shape(name, *paints):
        owner, _, closed, _ = MORPHS[name]
        out.append((owner, (name, closed, morph(name, "front")), list(paints)))

    def zed(bone):
        x, y = BONES[bone][1]
        line(bone, f"M{x - 13} {y - 13}L{x + 13} {y - 13}L{x - 13} {y + 13}L{x + 13} {y + 13}", (WHITE, 15), (ZED, 8))

    for i in range(3):
        zed(f"zb{i}")
    shape("loop", (PACK_D, 17), (PACK, 8))
    shape("sack", (PACK,), (PACK_D, 6))
    shape("seam", (PACK_D, 5))

    def leg(name):
        out.append((name, (name, False, quarter(stance(name[3], "front"), LEG_POINTS)), [(PANTS_D, 46), (PANTS, 38)]))
        foot = "foot" + name[3:]
        x, y = BONES[foot][1]
        out.append((foot, ("shoe" + name[3:], True, [(x + a, y + b) for a, b in shoe("front")]), [(SHOE,), (SHOE_D, 5)]))
        out.append((foot, ("sole" + name[3:], False, [(x - 23, y + 14), (x + 23, y + 14)]), [(BLUE, 6)]))

    def arm(name):
        hand = "hand" + name[3:]
        x, y = BONES[hand][1]
        fill(hand, oval(x, y + 15, 14), SKIN, SKIN_D, 4)
        out.append((name, (name, False, quarter(reach(name[3], "front"), ARM_POINTS)), [(BLUE_D, 44), (BLUE, 36)]))
        line(hand, f"M{x - 15} {y + 5}L{x + 15} {y + 5}", (BLUE_L, 9))

    for name in LEGS:
        leg(name)
    arm("armLB")
    arm("armRB")
    shape("torso", (BLUE,), (BLUE_D, 6))
    shape("hem", (BLUE_L, 10))
    fill("chest", "M226 444L234 414Q236 408 242 408L270 408Q276 408 278 414L286 444Z", BLUE_L, BLUE_D, 4)
    shape("strapR", (PACK_D, 17), (PACK, 11))
    shape("strapL", (PACK_D, 17), (PACK, 11))
    shape("hood", (BLUE_L,), (BLUE_D, 5))
    line("chest", "M243 392L241 412M269 392L271 412", (WHITE, 5))
    # 趴着睡的那本课本
    fill("book", "M36 500Q36 494 42 494L322 494Q328 494 328 500L328 512L36 512Z", BOOK)
    fill("book", "M46 484L318 484L318 497L46 497Z", PAGE)

    # ── 头：坐标沿用旧版 ──
    out.append(("tuftVoice", ("tuft", False, tuft(-0.14)), [(HAIR, 10)]))
    out.append(("nod", ("skull", True, skull()), [(HAIR,)]))
    fill("faceBase", oval(0, 38, 77, 54), SKIN)
    for side, m in (("L", -1), ("R", 1)):
        x = m * EYE_GAP
        fill("cheek" + side, oval(m * 52, 66, 13, 7.5), BLUSH)
        line("eye" + side, f"M{x - 12} {EYE_Y + 16}Q{x} {EYE_Y + 23} {x + 12} {EYE_Y + 16}", (BAGS, 4.5))
        fill("ball" + side, oval(x, EYE_Y + 2, EYE_R), EYE)
        fill("ball" + side, oval(x + 4.4, EYE_Y - 2.4, 4.2) + oval(x - 5, EYE_Y + 7, 2), WHITE)
        # 眼皮：一块肤色盖住眼珠上半截，往下挪就越困。升上去时藏在刘海后面
        lid = EYE_Y + 2 - EYE_R
        fill("cover" + side, f"M{x - 17} {lid - 32}L{x + 17} {lid - 32}L{x + 17} {lid}L{x - 17} {lid}Z", SKIN)
        line("cover" + side, f"M{x - 16} {lid}L{x + 16} {lid}", (EYE, 5))
        line("shut" + side, f"M{x - 13} {EYE_Y - 2}Q{x} {EYE_Y + 12} {x + 13} {EYE_Y - 2}", (EYE, 8))
        # 睡死了又被戳：半睁眼瞪一下
        fill("glare" + side, f"M{x - 13} {EYE_Y + 1}C{x - 13} {EYE_Y + 18} {x + 13} {EYE_Y + 18} {x + 13} {EYE_Y + 1}Z", EYE)
        line("glare" + side, f"M{x - 16} {EYE_Y + 1 - 3 * m}L{x + 16} {EYE_Y + 1 + 3 * m}", (EYE, 5))
        line("match" + side, f"M{x} {EYE_Y - 17}L{x} {EYE_Y + 21}", (STICK, 6.5))
        fill("match" + side, oval(x, EYE_Y - 19, 5.5), MATCH)
    (_, points), = parse(FRINGE)
    out.append(("nod", ("fringe", True, points), [(HAIR,)]))
    fill("yawn", oval(0, 74, 15, 14), MOUTH)
    fill("yawn", oval(0, 82, 9, 5), TONGUE)
    fill("shout", "M-13 67Q0 63 13 67C15 84 7 88 0 88C-7 88 -15 84 -13 67Z", MOUTH)
    fill("shout", oval(0, 83, 7, 3.6), TONGUE)
    line("wave", "M-8 74Q-4 69 0 74Q4 79 8 74", (MOUTH, 4.5))
    fill("bubble", oval(27.4, 73.3, 22), BUBBLE)
    fill("bubble", oval(19.7, 65.6, 4.8), WHITE)
    for i in range(6):
        a = i * math.pi / 3 + 0.3
        fill("pop", oval(27 + 24 * math.cos(a), 73 + 24 * math.sin(a), 4), 0xFFAEDBFF)

    # ── 压在头前面的 ──
    fill("pad", "M176 396L292 396Q300 396 300 404L300 474Q300 482 292 482L176 482Q168 482 168 474L168 404Q168 396 176 396Z", 0xFFE8707A, 0xFFB84C58, 5)
    fill("pad", "M178 406L290 406L290 472L178 472Z", PAGE)
    line("pad", "M190 422L276 422M190 438L254 438", (BAGS, 5))
    arm("armLF")
    arm("armRF")
    x, y = BONES["pencil"][1]
    line("pencil", f"M{x} {y}L{x + 24} {y - 42}", (STICK, 9))
    fill("pencil", oval(x, y, 4.5), EYE)
    # 扒着屏幕边的手：四根手指朝左，袖口露一点；根在支点上
    for bone in GRIPS:
        x, y = BONES[bone][1]
        line(bone, f"M{x + 60} {y}L{x + 14} {y}", (BLUE_D, 66), (BLUE, 58))
        line(bone, f"M{x - 10} {y - 23}L{x - 10} {y + 23}", (BLUE_L, 11))
        for c, w in ((SKIN_D, 21), (SKIN, 14)):
            line(bone, "".join(f"M{x - 22} {y + j * 15}L{x - 46 + abs(j) * 5} {y + j * 15}" for j in (-1.5, -.5, .5, 1.5)), (c, w))
    for i in range(3):
        zed(f"zf{i}")
    x, y = BONES["ex"][1]
    fill("ex", f"M{x - 15} {y - 50}Q{x} {y - 60} {x + 15} {y - 50}L{x + 8} {y + 14}Q{x} {y + 21} {x - 8} {y + 14}Z" + oval(x, y + 40, 10), RED, WHITE, 5)
    x, y = BONES["sweat"][1]
    fill("sweat", f"M{x} {y - 26}C{x + 12} {y - 8} {x + 17} {y} {x + 17} {y + 8}C{x + 17} {y + 18} {x + 9} {y + 24} {x} {y + 24}C{x - 9} {y + 24} {x - 17} {y + 18} {x - 17} {y + 8}C{x - 17} {y} {x - 12} {y - 8} {x} {y - 26}Z", 0xFFAEDBFF, WHITE, 4)
    x, y = BONES["waves"][1]
    line("wavesVoice", f"M{x + 8} {y - 20}Q{x + 20} {y} {x + 8} {y + 20}M{x + 24} {y - 34}Q{x + 44} {y} {x + 24} {y + 34}", (BLUE, 8))
    return out


def reach(side, pose):
    """胳膊在各姿势里：肩、弯的方向、手腕。"""
    near = {"front": ((208, 386), (186, 408), (180, 430)), "sideR": ((230, 402), (214, 418), (214, 436)), "sideL": ((238, 392), (217, 409), (196, 422)),
            "lift": ((208, 364), (173, 378), (146, 392))}
    if side == "L":
        return near[pose]
    return [(512 - x, y) for x, y in near[{"sideR": "sideL", "sideL": "sideR"}.get(pose, pose)]]


def stance(side, pose):
    """腿在各姿势里：胯、膝、脚腕。鞋底在脚腕下面 31。"""
    m = -1 if side == "L" else 1
    if pose == "lift":
        return (256 + 18 * m, 436), (256 + 21 * m, 448), (256 + 25 * m, 461)  # 晃到最低时鞋也不碰画布底边
    if pose.startswith("side"):
        return (250, 446), (250, 464), (250 + 30 * m, 481)
    return (256 + 23 * m, 452), (256 + 25 * m, 468), (256 + 26 * m, 481)


def swing(frames, amount, cycles=1, base=0.0):
    quart = frames / (4 * cycles)
    return [(round(quart * i), base + amount * (0, 1, 0, -1)[i % 4]) for i in range(4 * cycles)] + [(frames, base)]


def show(frames, *spans):
    """在这几段里显示，其余时间不显示。两头各用一帧硬切。"""
    keys = [] if spans[0][0] == 0 else [(0, 0)]
    for a, b in spans:
        keys += ([(a - 1, 0)] if a > 1 else []) + [(a, 1)] + ([(b, 1), (b + 1, 0)] if b < frames else [])
    return keys


def both(name, keys):
    return {(name, SX): list(keys), (name, SY): list(keys)}


def pair(name, prop, keys):
    return {(name + "L", prop): list(keys), (name + "R", prop): list(keys)}


def at(bone, keys):
    """把 [bone] 挪到这些地方：[(帧, (x, y))]，坐标和 BONES 里的支点同一套。"""
    parent = BONES[bone][0]
    ox, oy = INSIDE.get(parent, BONES[parent][1])
    return {(bone, X): [(t, x - ox) for t, (x, _) in keys], (bone, Y): [(t, y - oy) for t, (_, y) in keys]}


def dots(name, owner, keys):
    """挪一组有名字的点：[(帧, [点])]。"""
    ox, oy = INSIDE.get(owner, BONES[owner][1])
    out = {}
    for i in range(len(keys[0][1])):
        out[(f"{name}{i}", 24)] = [(t, points[i][0] - ox) for t, points in keys]
        out[(f"{name}{i}", 25)] = [(t, points[i][1] - oy) for t, points in keys]
    return out


def arm(side, *keys):
    """胳膊：[(帧, (肩, 弯, 手腕))]。前后两份一起动，露哪份由 front() 定。"""
    out = {}
    for name in (f"arm{side}B", f"arm{side}F"):
        hand = "hand" + name[3:]
        out.update(dots(name, name, [(t, quarter(p, ARM_POINTS)) for t, p in keys]))
        out.update(at(hand, [(t, p[2]) for t, p in keys]))
        turns = []
        for t, (_, b, c) in keys:
            a = math.atan2(c[1] - b[1], c[0] - b[0]) - math.pi / 2
            # 举手一律从外侧抬上去：左手的角度取 -90..270 度，右手取 -270..90 度
            low = -math.pi / 2 if side == "L" else -3 * math.pi / 2
            turns.append((t, (a - low) % (2 * math.pi) + low))
        out[(hand, ROT)] = turns
    return out


def leg(side, *keys):
    """腿：[(帧, (胯, 膝, 脚腕), 脚尖往下压多少)]。"""
    out = {}
    for name in ("legLB", "legLF") if side == "L" else ("legRF",):
        out.update(dots(name, name, [(t, quarter(p, LEG_POINTS)) for t, p, _ in keys]))
        out.update(at("foot" + name[3:], [(t, (p[2][0], p[2][1] + 14)) for t, p, _ in keys]))
        out[("foot" + name[3:], ROT)] = [(t, a) for t, _, a in keys]
    return out


def front(*sides):
    """哪只胳膊画在最前面。"""
    out = {}
    for side in "LR":
        on = float(side in sides)
        out.update({(f"arm{side}F", OPACITY): [(0, on)], (f"arm{side}B", OPACITY): [(0, 1 - on)]})
    return out


def turned(turn, frames=((0, 1.0),)):
    """脸转过去多少，-1..1；[frames] 是随时间打几折。转过去的那半边窄一点。"""
    out = dots("fringe", "nod", [(t, fringe(turn * k)) for t, k in frames])
    out.update(at("faceBase", [(t, (9 * turn * k, 38)) for t, k in frames]))
    out.update(at("mid", [(t, (24 * turn * k, 70)) for t, k in frames]))
    for side, m in (("L", -1), ("R", 1)):
        near = [(t, k, 1 - 0.14 * max(0, m * turn * k)) for t, k in frames]
        out.update(at("eye" + side, [(t, (24 * turn * k + m * EYE_GAP * n, EYE_Y)) for t, k, n in near]))
        out.update(at("cheek" + side, [(t, (24 * turn * k + m * 52 * n, 66)) for t, k, n in near]))
        out[("eye" + side, SX)] = out[("cheek" + side, SX)] = [(t, n) for t, _, n in near]
    return out


def head(x, y, k=K, rot=0.14):
    return {**at("neck", [(0, (x, y))]), **both("neck", [(0, k)]), ("neck", ROT): [(0, rot)]}


def hair(*keys):
    """呆毛：[(帧, 歪多少, 梢头多弯多少)]。"""
    return dots("tuft", "tuftVoice", [(t, tuft(a, b)) for t, a, b in keys])


def lids(*keys):
    """睁着眼，睁开几成：[(帧, 0..1)]。"""
    return {**pair("open", OPACITY, [(0, 1)]), **pair("shut", OPACITY, [(0, 0)]), **pair("cover", Y, [(t, 2 * EYE_R * (1 - v)) for t, v in keys])}


def wide(*spans, frames=1, size=1.2):
    """瞪圆：眼皮收起来，眼珠大一圈。不写 [spans] 就是一直瞪着。"""
    on = show(frames, *spans) if spans else [(0, 1)]
    return {**pair("cover", OPACITY, [(t, 1 - v) for t, v in on]), **pair("wide", SX, [(t, 1 + (size - 1) * v) for t, v in on]), **pair("wide", SY, [(t, 1 + (size - 1) * v) for t, v in on])}


def awake(frames, *spans):
    """这几段睁眼，其余闭着。"""
    on = show(frames, *spans)
    return {**pair("open", OPACITY, on), **pair("shut", OPACITY, [(t, 1 - v) for t, v in on])}


def snot(*keys):
    """鼻涕泡多大：[(帧, 0..1)]。"""
    return both("bubble", [(t, max(v, 0.001)) for t, v in keys])


def burst(frames, start):
    """鼻涕泡在 [start] 破掉。"""
    end = start + 9
    return {("pop", OPACITY): show(frames, (start, end)), **both("pop", [(0, 0.4)] * (start > 0) + [(start, 0.4), (end, 1.5), (frames, 1.5)])}


def jump(*keys):
    """(帧, 高度, 高矮)：压扁时变宽，抻长时变窄。"""
    return {("hop", Y): [(t, FLOOR - 44 - h) for t, h, _ in keys], ("hop", SY): [(t, v) for t, _, v in keys], ("hop", SX): [(t, 1 + (1 - v) * 0.4) for t, _, v in keys]}


def pose(kind):
    """一整套静止的姿势：front 站着、sideR / sideL 侧身、lift 被拎起、peekR / peekL 扒在边上。"""
    body = "front" if kind.startswith("peek") else kind
    out = {}
    for name, (owner, *_) in MORPHS.items():
        out.update(dots(name, owner, [(0, morph(name, body))]))
    for name in LEGS:
        x, y = BONES["foot" + name[3:]][1]
        shift = {"sideR": 6.5, "sideL": -6.5}.get(body, 0)
        half = 28 if shift else 23
        out.update(dots("shoe" + name[3:], "foot" + name[3:], [(0, [(x + a, y + b) for a, b in shoe(body)])]))
        out.update(dots("sole" + name[3:], "foot" + name[3:], [(0, [(x + shift - half, y + 14), (x + shift + half, y + 14)])]))
    toes = {"lift": 0.28}.get(body, 0.0)
    out.update({**leg("L", (0, stance("L", body), toes)), **leg("R", (0, stance("R", body), -toes))})
    out.update({**arm("L", (0, reach("L", body))), **arm("R", (0, reach("R", body)))})
    # 侧身时离得近的胳膊、腿画在前面
    out.update(front(*{"sideR": "L", "sideL": "R"}.get(body, "")))
    behind = float(body == "sideL")
    out.update({("legLB", OPACITY): [(0, behind)], ("legLF", OPACITY): [(0, 1 - behind)]})
    # 口袋和帽绳在胸前，侧过去就转到边上看不见了
    if body.startswith("side"):
        out.update({**at("chest", [(0, (296 if body == "sideR" else 216, 414))]), ("chest", SX): [(0, 0.001)]})
    elif body == "lift":
        out.update({**at("chest", [(0, hung([(256, 414)])[0])]), ("chest", SX): [(0, 0.9)], ("chest", SY): [(0, 0.94)]})
    else:
        out.update({**at("chest", [(0, (256, 414))]), ("chest", SX): [(0, 1.0)], ("chest", SY): [(0, 1.0)]})
    out.update({("body", ROT): [(0, 0.0)], **at("body", [(0, NAPE)]), **both("body", [(0, 1.0)]), ("body", OPACITY): [(0, 1.0)]})
    for name in GRIPS:
        # 扒着时落在屏幕边上（在哪由 wall() 算），平时收在外面，伸出来只走一小段
        m, y = 1 if name.endswith("R") else -1, BONES[name][1][1]
        on = kind == "peek" + name[-1]
        out.update({**at(name, [(0, (256 + (wall(y) - 2 - 256 + 90 * (not on)) * m, y))]), (name, SX): [(0, m * (1.0 if on else 0.001))], (name, SY): [(0, 1.0 if on else 0.001)],
                    (name, ROT): [(0, m * math.radians(14))], (name, OPACITY): [(0, float(on))]})
    if kind == "front":
        out.update({**head(*CHIN), **hair((0, -0.14, 0)), **turned(0), **snot((0, 1))})
    elif kind.startswith("side"):
        m = 1 if kind == "sideR" else -1
        out.update({**head(256 - 2 * m, 376, K, 0.12 * m), **hair((0, -0.38 if m > 0 else 0.1, 0)), **turned(0.8 * m), **snot((0, 0.77))})
    elif kind == "lift":
        out.update({**head(264, 360, 1.36, -0.09), **hair((0, 0.45, 0)), **turned(0), **snot((0, 0))})
    else:
        m = 1 if kind == "peekR" else -1
        # 身子收进屏幕外面，只剩头和两只手。屏幕边在哪由 wall() 算
        out.update({**head(256 + 96 * m, 420, 1.55, 0.157 * m), **hair((0, -0.52 * m, 0)), **turned(0), **snot((0, 0)),
                    **at("body", [(0, (256 + (TUCK[0] - 256) * m, TUCK[1]))]), **both("body", [(0, 0.001)]), ("body", OPACITY): [(0, 0.0)]})
    return out


def walking(toward, cycles=4, period=32, duty=0.66):
    """闭着眼拖着脚走。

    先定脚：踩地时在地面上一动不动（相对身子匀速往后退），再贴着地往前蹭，鞋尖耷拉着。
    身子每一步沉一下，头、书包、呆毛依次慢半拍；第三圈头往下栽一截，一激灵又抬起来，免得像节拍器。
    """
    frames = cycles * period
    half = SPEED * duty * period / 2
    legs, arms, tracks = {"L": [], "R": []}, {"L": [], "R": []}, {}
    pose_ = "sideR" if toward > 0 else "sideL"
    heads, tufts, packs = [], [], []
    for frame in range(0, frames + 1, 2):
        turn = 2 * math.pi * frame / period

        def sink(late):
            return 3.5 * math.sin(2 * turn + 0.6 - late)

        fall = math.exp(-((frame - 2.55 * period) / 13) ** 2) - 0.45 * math.exp(-((frame - 3.15 * period) / 7) ** 2)
        for side, start in (("L", 0.0), ("R", 0.5)):
            p = (frame / period + start) % 1
            if p < duty:
                x, lift, down = half - 2 * half * p / duty, 0.0, 0.0
            else:
                t = (p - duty) / (1 - duty)
                slope = -SPEED * (1 - duty) * period
                x = ((2 * t ** 3 - 3 * t * t + 1) * -half + (t ** 3 - 2 * t * t + t) * slope + (3 * t * t - 2 * t ** 3) * half + (t ** 3 - t * t) * slope)
                down = 0.42 * math.sin(math.pi * min(t * 1.25, 1)) ** 2
                lift = 5 * math.sin(math.pi * t) + 38 * math.sin(down)  # 脚尖压下去多少，脚就得抬多少，不然鞋尖戳到地里
            ankle = (250 + toward * x, 481 - lift)
            hip = (250, 446 + sink(0) * 0.6)
            legs[side].append((frame, (hip, ((hip[0] + ankle[0]) / 2 + toward * (4 + lift * 0.7), (hip[1] + ankle[1]) / 2), ankle), toward * down))
            shoulder, bend, wrist = reach(side, pose_)
            away = 7 * math.sin(turn + (0 if side == "L" else math.pi) - 0.7)
            arms[side].append((frame, (shoulder, (bend[0] - away * 0.4 * toward, bend[1]), (wrist[0] - away * toward, wrist[1] - abs(away) * 0.2))))
        heads.append((frame, (256 - 2 * toward + toward * (2 * math.sin(2 * turn - 0.6) + 7 * fall), 376 + 0.9 * sink(0.9) + 7 * fall), toward * (0.12 + 0.02 * math.sin(turn - 0.5) + 0.15 * fall)))
        tufts.append((frame, (-0.38 if toward > 0 else 0.1) + toward * (0.07 * math.sin(2 * turn - 1.4) - 0.3 * fall), toward * (0.22 * math.sin(2 * turn - 2.4) - 0.35 * fall)))
        packs.append((frame, sink(1.5), toward * 0.05 * math.sin(2 * turn - 1.6)))
        tracks.setdefault(("trunk", Y), []).append((frame, 452 - NAPE[1] + 0.6 * sink(0)))
        tracks.setdefault(("trunk", ROT), []).append((frame, toward * 0.012 * math.sin(2 * turn + 2)))
    tracks.update({**leg("L", *legs["L"]), **leg("R", *legs["R"]), **arm("L", *arms["L"]), **arm("R", *arms["R"]),
                   **at("neck", [(t, p) for t, p, _ in heads]), ("neck", ROT): [(t, a) for t, _, a in heads], **hair(*tufts),
                   ("pack", Y): [(t, 372 - NAPE[1] + 1.3 * v) for t, v, _ in packs], ("pack", ROT): [(t, a) for t, _, a in packs]})
    low, high = 0.62, 0.95
    tracks.update(snot(*[(period * c + round(period * q), v) for c in range(cycles) for q, v in ((0, low), (0.5, high))], (frames, low)))
    return frames, tracks


def beats():
    """每个动作：(帧数, 循环方式 0 一次 / 1 循环, 轨道)。"""
    out = {}

    def beat(name, frames, loop, *tracks):
        moving = {}
        for extra in tracks:
            moving.update(extra)
        out[name] = (frames, loop, moving)

    stood = {side: reach(side, "front") for side in "LR"}

    # 待命：站着睡，一个静止姿势，状态机才能停帧。点头、吹泡泡由应用的眨眼触发（见 PULSES）
    beat("REST", 1, 0, pose("front"))

    # 打哈欠：泡泡缩回去，仰起头，两只手往外伸个懒腰
    up = {"L": ((208, 386), (128, 398), (88, 338)), "R": ((304, 386), (384, 398), (424, 338))}
    beat("IDLE", 96, 0, pose("front"), jump((0, 0, 1), (12, 0, 0.96), (34, 0, 1.03), (60, 0, 1.03), (76, 0, 0.97), (88, 0, 1), (96, 0, 1)),
         {("neck", ROT): [(0, 0.14), (12, 0.2), (34, -0.13), (62, -0.1), (80, 0.18), (96, 0.14)]},
         *[arm(side, (0, stood[side]), (12, stood[side]), (36, up[side]), (58, up[side]), (80, stood[side]), (96, stood[side])) for side in "LR"],
         hair((0, -0.14, 0), (12, -0.1, 0.1), (32, 0.12, -0.5), (60, 0.06, -0.3), (78, -0.3, 0.4), (88, -0.1, -0.1), (96, -0.14, 0)),
         {("yawn", OPACITY): show(96, (13, 72))}, both("yawn", [(0, 0.1), (13, 0.1), (32, 1), (42, 1.12), (56, 1.05), (72, 0.1), (96, 0.1)]),
         snot((0, 1), (9, 0), (76, 0), (96, 1)))

    # 有新消息：一激灵，鼻涕泡破掉，瞪着眼左右看；看着看着又要睡过去，再惊醒
    beat("ALERT", 150, 1, pose("front"),
         jump((0, 0, 0.94), (5, 0, 0.88), (12, 20, 1.04), (20, 0, 0.92), (28, 10, 1.02), (35, 0, 0.97), (42, 0, 1), (112, 0, 1), (142, 0, 0.95), (150, 0, 0.94)),
         awake(150, (3, 134)), pair("cover", Y, [(0, 26), (3, 0), (92, 0), (112, 13), (120, 9), (134, 24), (150, 26)]), wide((3, 84), frames=150),
         {("neck", ROT): [(0, 0.2), (8, -0.05), (20, 0.03), (32, 0), (92, 0), (112, 0.1), (118, 0.06), (146, 0.2), (150, 0.2)]},
         turned(0.5, ((0, 0), (36, 0), (44, -1), (58, -1), (68, 1), (82, 1), (94, 0), (150, 0))),
         {("ex", OPACITY): show(150, (5, 100)), ("ex", ROT): [(0, 0), (12, 0.12), (22, -0.1), (32, 0.06), (42, 0), (150, 0)]},
         both("ex", [(0, 0.2), (5, 0.2), (13, 1.15), (22, 0.92), (30, 1), (64, 1.06), (92, 1), (100, 0.2), (150, 0.2)]),
         hair((0, -0.2, 0), (6, 0.1, 0.5), (12, -0.35, -0.6), (20, 0.1, 0.5), (28, -0.25, -0.3), (38, -0.14, 0), (112, -0.14, 0), (150, -0.2, 0)),
         snot((0, 0.8), (3, 0.9), (4, 0), (118, 0), (150, 0.8)), burst(150, 4),
         *[arm(side, (0, stood[side]), (10, ((x, 386), (x + m * 46, 392), (x + m * 74, 366))), (24, stood[side]), (150, stood[side])) for side, x, m in (("L", 208, -1), ("R", 304, 1))])

    # 被戳：像被点名，一缩，蹦起来举手「到！」，手从肩膀伸出来
    called = ((304, 386), (424, 408), (446, 268))
    beat("TAP", 60, 0, pose("front"), jump((0, 0, 1), (5, 0, 0.84), (14, 16, 1.03), (22, 0, 0.93), (28, 0, 1.02), (34, 0, 1), (60, 0, 1)),
         awake(60, (2, 56)), wide((2, 42), frames=60, size=1.15), pair("cover", Y, [(0, 0), (42, 0), (56, 18), (60, 18)]),
         {("neck", ROT): [(0, 0.14), (5, 0.1), (14, -0.12), (40, -0.1), (60, 0.14)], ("shout", OPACITY): show(60, (8, 38))}, both("shout", [(0, 0.3), (8, 0.3), (14, 1.15), (26, 0.95), (38, 0.6), (60, 0.6)]),
         arm("R", (0, stood["R"]), (5, stood["R"]), (14, called), (20, ((304, 386), (424, 408), (456, 274))), (27, ((304, 386), (424, 408), (438, 268))), (34, ((304, 386), (424, 408), (452, 272))), (42, called), (56, stood["R"]), (60, stood["R"])),
         snot((0, 1), (2, 1), (3, 0), (60, 0)), burst(60, 3),
         hair((0, -0.14, 0), (6, 0.2, 0.4), (14, -0.3, -0.6), (22, 0.1, 0.5), (30, -0.25, -0.3), (40, -0.12, 0.1), (60, -0.14, 0)))

    # 彩蛋：晃两下，整个人侧着栽倒在课本上睡死，冒 Z；最后爬起来
    lying = [(0, (256, 380)), (6, (260, 380)), (12, (252, 380)), (28, (324, 366)), (34, (324, 358)), (40, (324, 366)), (112, (324, 366)), (132, (252, 382)), (142, (257, 380)), (150, CHIN)]
    snore = [(40, 0.35), (58, 1.15), (74, 0.6), (92, 1.15), (108, 0.5)]
    zeds = {}
    for i in range(3):
        a, b = 40 + 16 * i, 80 + 16 * i
        zeds.update({**at(f"zf{i}", [(0, (150, 180)), (a, (150, 180)), ((a + b) // 2, (196 + 6 * i, 116)), (b, (228 + 8 * i, 56)), (150, (228 + 8 * i, 56))]),
                     (f"zf{i}", OPACITY): [(0, 0), (a, 0), (a + 8, 1), (b - 8, 1), (b, 0), (150, 0)], **both(f"zf{i}", [(0, 0.5), (a, 0.5), (b, 1.1), (150, 1.1)])})
    beat("COMET", 150, 0, pose("front"), at("neck", lying),
         {("neck", ROT): [(0, 0.14), (6, 0.24), (12, 0.04), (28, -1.42), (34, -1.34), (40, -1.4), (112, -1.4), (132, 0.05), (142, 0.2), (150, 0.14)],
          ("body", ROT): [(0, 0), (6, 0.04), (12, -0.04), (28, -1.1), (34, -1.04), (40, -1.08), (112, -1.08), (130, 0.05), (140, 0), (150, 0)]},
         at("body", [(0, NAPE), (12, NAPE), (28, (300, 396)), (34, (300, 390)), (40, (300, 396)), (112, (300, 396)), (130, (256, 382)), (140, NAPE), (150, NAPE)]),
         {("book", OPACITY): show(150, (6, 132)), ("book", SY): [(0, 0.001), (6, 0.001), (16, 1), (28, 1), (31, 0.7), (36, 1), (114, 1), (131, 0.001), (150, 0.001)]},
         hair((0, -0.14, 0), (12, 0.1, 0.2), (26, 0.9, 0.5), (34, 1.5, 0.5), (42, 1.25, 0.1), (112, 1.25, 0.1), (130, -0.4, -0.5), (140, 0, 0.3), (150, -0.14, 0)),
         snot((0, 1), (10, 1), (24, 0.3), *snore, (114, 0), (134, 0), (150, 1)), zeds,
         arm("L", (0, stood["L"]), (12, stood["L"]), (30, ((208, 386), (184, 412), (186, 440))), (112, ((208, 386), (184, 412), (186, 440))), (130, stood["L"]), (150, stood["L"])),
         arm("R", (0, stood["R"]), (12, stood["R"]), (22, ((304, 386), (360, 392), (380, 372))), (34, ((304, 386), (338, 404), (334, 438))), (112, ((304, 386), (338, 404), (334, 438))), (130, stood["R"]), (150, stood["R"])))

    # 思考：火柴棍撑着眼皮，头一点点往下栽，栽到底猛地弹回来；三个 Z 绕着头转
    spin = {}
    for i in range(3):
        spots, size, near, far = [], [], [], []
        for frame in range(0, 145, 4):
            a = 2 * math.pi * (frame / 144 + i / 3)
            depth = math.sin(a)
            spots.append((frame, (256 + 168 * math.cos(a), 112 + 40 * depth)))
            size.append((frame, 0.92 + 0.3 * depth))
            near.append((frame, float(depth >= 0)))
            far.append((frame, float(depth < 0)))
        for name, on in ((f"zf{i}", near), (f"zb{i}", far)):
            spun = both(name, size)
            spin.update({**at(name, spots), **spun, (name, OPACITY): on})
    drop = [(0, 0), (30, 0.12), (66, 0.5), (102, 1), (108, -0.45), (116, 0.2), (126, -0.06), (136, 0), (144, 0)]
    beat("THINKING", 144, 1, pose("front"), lids(*[(t, max(0.35, min(0.95, 0.9 - 0.5 * v))) for t, v in drop]), snot((0, 0)), spin,
         {("neck", ROT): [(t, 0.02 + 0.3 * v) for t, v in drop], **at("neck", [(t, (256 + 10 * v, 380 + 12 * max(v, 0))) for t, v in drop]),
          ("wave", OPACITY): [(0, 1)], **pair("match", OPACITY, [(0, 1)]), **pair("match", SY, [(t, 1 - 0.3 * max(0, v)) for t, v in drop])},
         jump(*[(t, 0, 1 - 0.05 * v) for t, v in drop]),
         hair(*[(t, -0.14 - 0.25 * v, b) for (t, v), b in zip(drop, (0, -0.05, -0.15, -0.3, 0.9, -0.6, 0.3, -0.1, 0))]))

    # 在听：醒过来，歪着头，一只手拢在耳边。声音越大眼睛越圆、呆毛翘得越高，声波跟着涨（见 scene 里的绑定）
    ear = ((304, 388), (430, 430), (428, 332))
    beat("LISTEN", 90, 1, pose("front"), lids((0, 1)), wide(size=1.08), snot((0, 0)), front("R"),
         arm("R", (0, ear), (45, ((304, 388), (430, 430), (425, 328))), (90, ear)), both("handRF", [(0, 1.45)]),
         {("neck", ROT): swing(90, 0.025, base=0.13), **at("neck", [(0, (250, 380)), (45, (252, 377)), (90, (250, 380))]), ("waves", OPACITY): [(0, 1)]},
         both("waves", [(0, 0.92), (22, 1.04), (45, 0.92), (68, 1.04), (90, 0.92)]), hair((0, -0.1, 0), (22, -0.14, 0.12), (45, -0.1, 0), (68, -0.06, -0.12), (90, -0.1, 0)))

    # 记下来：左手抱着本子，右手奋笔疾书，写完一行甩回行首
    rows, writing, tip, bob = 3, [], [], []
    for row in range(rows):
        for step in range(0, 9):
            x, y = 196 + 8 * step, 458 + (4 if step % 2 else -4)
            tip.append((row * 40 + step * 4, (x, y)))
            writing.append((row * 40 + step * 4, ((304, 388), (376, 452), (x + 44, y - 12))))
        bob += [(row * 40, 0), (row * 40 + 32, 1)]
    writing.append((rows * 40, writing[0][1]))
    tip.append((rows * 40, tip[0][1]))
    bob.append((rows * 40, 0))
    beat("TRANSCRIBE", rows * 40, 1, pose("front"), lids((0, 0.5), (32, 0.5), (36, 0.75), (42, 0.5), (72, 0.5), (76, 0.75), (82, 0.5), (112, 0.5), (116, 0.75), (120, 0.5)),
         snot((0, 0)), front("L", "R"), arm("L", (0, ((208, 388), (134, 424), (156, 448)))), arm("R", *writing), at("pencil", tip),
         {("pad", OPACITY): [(0, 1)], ("pencil", OPACITY): [(0, 1)], ("wave", OPACITY): [(0, 1)], ("neck", ROT): [(t, -0.03 + 0.09 * v) for t, v in bob], ("pad", ROT): [(0, -0.05)]},
         at("neck", [(t, (252 + 6 * v, 374)) for t, v in bob]), turned(0.3, tuple((t, 2 * v - 1) for t, v in bob)),
         hair(*[(t, -0.14 + 0.05 * (-1) ** i, 0.2 * (-1) ** i) for i, t in enumerate(range(0, rows * 40, 10))], (rows * 40, -0.09, 0.2)))

    # 踱步：闭着眼拖着脚走，见 walking()。朝哪边走各一套，掉头时直接从一套变到另一套
    for side, toward in (("R", 1), ("L", -1)):
        frames, tracks = walking(toward)
        beat("WALK" + side, frames, 1, pose("side" + side), tracks)

    # 刚被拎起来、被使劲晃：惊醒，手脚乱蹬
    def flail(m, out_, high):
        return (256 + m * 48, 364), (256 + m * (86 + 10 * out_), 372 - 14 * high), (256 + m * (112 + 22 * out_), 398 - 86 * high)

    def kick(m, out_, high):
        return (256 + m * 18, 436), (256 + m * (30 + 16 * out_), 446 - 6 * high), (256 + m * (22 + 34 * out_), 461 - 12 * high)

    beat("STRUGGLE", 30, 1, pose("lift"), lids((0, 1)), wide(size=1.25),
         {("yawn", OPACITY): [(0, 1)], ("neck", ROT): swing(30, 0.09), **at("neck", [(0, (256, 360)), (8, (250, 356)), (15, (256, 360)), (23, (262, 356)), (30, (256, 360))]),
          ("hang", ROT): swing(30, 0.035, base=0), ("sweat", OPACITY): show(30, (3, 26)), **at("sweat", [(0, (402, 170)), (3, (402, 170)), (26, (424, 250)), (30, (424, 250))])},
         both("yawn", [(0, 0.8), (8, 0.6), (15, 0.8), (23, 0.6), (30, 0.8)]),
         arm("L", (0, flail(-1, 0, 0.2)), (8, flail(-1, 1, 1)), (15, flail(-1, 0.6, 0.3)), (23, flail(-1, 1, 0)), (30, flail(-1, 0, 0.2))),
         arm("R", (0, flail(1, 0.6, 0.3)), (8, flail(1, 1, 0)), (15, flail(1, 0, 0.2)), (23, flail(1, 1, 1)), (30, flail(1, 0.6, 0.3))),
         leg("L", (0, kick(-1, 0, 0), 0.2), (8, kick(-1, 1, 1), 0.6), (15, kick(-1, 0.2, 0.4), 0.1), (23, kick(-1, 0, 0), 0.3), (30, kick(-1, 0, 0), 0.2)),
         leg("R", (0, kick(1, 0.2, 0.4), -0.1), (8, kick(1, 0, 0), -0.3), (15, kick(1, 0, 0), -0.2), (23, kick(1, 1, 1), -0.6), (30, kick(1, 0.2, 0.4), -0.1)),
         front("L", "R"), hair((0, 0.2, 0.4), (8, -0.3, -0.5), (15, 0.1, 0.5), (23, -0.4, -0.4), (30, 0.2, 0.4)))

    # 扒在边上：刚探出来还睁着，眼皮慢慢往下掉，撑一下，又掉下去，停住
    for side in "RL":
        beat("PEEK" + side, 230, 0, pose("peek" + side), lids((0, 0.72), (84, 0.72), (150, 0.34), (160, 0.56), (176, 0.56), (230, 0.26)))

    # 拎累了、飞在半空：认命了，手脚垂着轻轻晃，眼皮一沉一沉
    hang_ = {side: (reach(side, "lift"), [(256 + (x - 256) * 0.96, y + 7 * (i == 2)) for i, (x, y) in enumerate(reach(side, "lift"))]) for side in "LR"}
    limp = {side: stance(side, "lift") for side in "LR"}

    def dangling(side, dx):
        hip, knee, ankle = limp[side]
        return hip, (knee[0] + dx * 0.3, knee[1]), (ankle[0] + dx, ankle[1] - abs(dx) * 0.1)

    beat("DANGLE", 120, 1, pose("lift"), lids((0, 0.42), (50, 0.2), (62, 0.46), (120, 0.42)),
         {("wave", OPACITY): [(0, 1)], ("hang", ROT): swing(120, 0.035), ("neck", ROT): [(0, -0.09), (30, -0.05), (60, -0.09), (90, -0.13), (120, -0.09)]},
         *[arm(side, (0, hang_[side][0]), (60, hang_[side][1]), (120, hang_[side][0])) for side in "LR"],
         leg("L", *[(t, dangling("L", v), 0.28) for t, v in ((0, 5), (30, 0), (60, -5), (90, 0), (120, 5))]),
         leg("R", *[(t, dangling("R", v), -0.28) for t, v in ((0, 5), (30, 0), (60, -5), (90, 0), (120, 5))]),
         hair((0, 0.45, 0), (30, 0.4, 0.15), (60, 0.45, 0), (90, 0.5, -0.15), (120, 0.45, 0)))
    return out


# 应用每隔几秒触发一次「眨眼」，在待命、探头、拎着时：眼皮动一下，头往下一栽又抬起来，鼻涕泡跟着胀
BLINK = (46, {**pair("lid", SY, [(0, 1), (5, 0.5), (11, 1), (46, 1)]),
              ("doze", ROT): [(0, 0), (24, 0.075), (30, -0.03), (38, 0.01), (46, 0)]})
# 睡死了又被戳：半睁眼瞪一下，再睡回去
KICK = (40, {("squash", X): [(0, 0), (5, -12), (12, 10), (18, -4), (24, 0), (40, 0)], **pair("woken", OPACITY, [(0, 1), (2, 1), (3, 0), (32, 0), (33, 1), (40, 1)]),
             **pair("glare", OPACITY, [(0, 0), (2, 0), (3, 1), (32, 1), (33, 0), (40, 0)])})


class Sleepy:
    def scene(self):
        rig = rive.Rig()
        # 素材里存的初始值就是待命姿势：状态机头几帧从初始值过渡过来，不一样会闪一下
        rest = {key: keys[0][1] for key, keys in pose("front").items()}
        for name, (parent, (x, y), scale) in self.ordered():
            px, py = (INSIDE.get(parent) or BONES[parent][1]) if parent else (0, 0)
            first = {X: x - px, Y: y - py, ROT: 0.0, SX: scale, SY: scale, OPACITY: 0.0 if name in HIDDEN else 1.0}
            rig.add(name, obj(2, (NAME, s(name)), (PARENT, u(rig.pid(parent))), *((prop, f(rest.get((name, prop), v))) for prop, v in first.items())))
        # 视线：脸上的东西整个挪一点，睁着眼时眼珠再多挪一点。绑定写的是绝对值，这几根骨头的支点必须和父骨头重合
        rig.bind("look", X, "gazeX", 3)
        rig.bind("look", Y, "gazeY", 4)
        for side in "LR":
            rig.bind("ball" + side, X, "gazeX", 5)
            rig.bind("ball" + side, Y, "gazeY", 5)
            rig.bind("ball" + side, SX, "voice", 6)
            rig.bind("ball" + side, SY, "voice", 6)
        rig.bind("tuftVoice", ROT, "voice", 7)
        rig.bind("wavesVoice", SX, "voice", 2)
        rig.bind("wavesVoice", SY, "voice", 2)
        # 文件里靠前的画在上面
        for bone, d, paints in reversed(parts()):
            px, py = INSIDE.get(bone) or BONES[bone][1]
            shape = rig.add(None, obj(3, (PARENT, u(rig.pid(bone))), (X, f(0.0)), (Y, f(0.0))))
            if isinstance(d, str):
                for closed, points in parse(d):
                    self.path(rig, shape, closed, [((x - px, y - py), a, b) for (x, y), a, b in points])
            else:
                name, closed, points = d
                points = [p if len(p) == 3 else (p, (0, 0), (0, 0)) for p in points]
                self.path(rig, shape, closed, [((x - px, y - py), a, b) for (x, y), a, b in points], [f"{name}{i}" for i in range(len(points))])
            # 同一条路径上，文件里靠后的画笔盖在上面
            for one in paints:
                paint = rig.add(None, obj(20, (PARENT, u(shape))) if len(one) == 1 else obj(24, (PARENT, u(shape)), (47, f(one[1])), (48, u(1)), (49, u(1))))
                rig.add(None, obj(18, (PARENT, u(paint)), (37, color(one[0]))))
        return rig

    @staticmethod
    def ordered():
        """父骨头排在前面。"""
        done, left = [], dict(BONES)
        while left:
            for name in [n for n, (parent, *_) in left.items() if parent not in left]:
                done.append((name, left.pop(name)))
        return done

    @staticmethod
    def path(rig, shape, closed, points, names=None):
        path = rig.add(None, obj(16, (PARENT, u(shape)), (32, u(int(closed)))))
        for i, ((x, y), a, b) in enumerate(points):
            where = [(PARENT, u(path)), (24, f(x)), (25, f(y))]
            if a == b == (0, 0):
                data = obj(5, *where)
            else:
                data = obj(6, *where, (84, f(math.atan2(a[1], a[0]))), (85, f(math.hypot(*a))), (86, f(math.atan2(b[1], b[0]))), (87, f(math.hypot(*b))))
            rig.add(names[i] if names else None, data)

    @staticmethod
    def animation(rig, name, duration, loop, tracks, ease):
        """同 make_riv.animation；关键帧很密的轨道用直线插值，开关一类的硬切。"""
        out = obj(31, (55, s(name)), (56, u(rive.FPS)), (57, u(duration)), (59, u(loop)))
        by_node = {}
        for (node, prop), keys in tracks.items():
            by_node.setdefault(node, []).append((prop, keys))
        for node, props in by_node.items():
            out += obj(25, (51, u(rig.ids[node])))
            for prop, keys in props:
                out += obj(26, (53, u(prop)))
                if all(v == keys[0][1] for _, v in keys):
                    keys = keys[:1]
                dense = len(keys) > 24
                for i, (frame, value) in enumerate(keys):
                    step = prop == OPACITY and dense
                    kind = [(68, u(0))] if step else [(68, u(1))] if dense else [(68, u(2)), (69, u(ease))]
                    out += obj(30, (67, u(frame)), *kind, (70, f(value)))
        return out

    def build(self) -> bytes:
        made = beats()
        rive.build_scene, rive.beat_tracks, rive.animation = self.scene, lambda _breathe: made, self.animation
        rive.EXTRA_RANGES = [(-1, 1, -7, 7), (-1, 1, -4, 4), (-1, 1, -3, 3), (0, 1, 1.0, 1.2), (0, 1, 0.0, -0.4)]
        rive.PULSES = {"blink": BLINK, "kick": KICK}
        rive.STATES = [
            ("REST", 0, 260, ()), ("IDLE", 1, 200, ()), ("ALERT", 2, 140, ()), ("TAP", 3, 80, ()), ("COMET", 4, 120, ()), ("THINKING", 5, 220, ()),
            ("LISTEN", 6, 200, ()), ("TRANSCRIBE", 7, 220, ()),
            ("WALKR", 8, 280, (rive.when_number("side", 0, op=3),)), ("WALKL", 8, 280, (rive.when_number("side", 0, op=4),)),
            ("STRUGGLE", 9, 160, ()),
            ("PEEKR", 10, 260, (rive.when_number("side", 0, op=3),)), ("PEEKL", 10, 260, (rive.when_number("side", 0, op=4),)),
            ("DANGLE", 11, 360, ()),
        ]
        quick = {name + side for name in ("open", "shut", "cover", "wide", "match") for side in "LR"}
        rive.FACE = ({*quick, *ARMS, *LEGS, "yawn", "shout", "wave", "pop", "pad", "pencil"}, 70)
        still = {}
        for _, _, tracks in made.values():
            for name, prop in tracks:
                if prop in (24, 25):
                    continue
                parent, (x, y), scale = BONES[name]
                px, py = (INSIDE.get(parent) or BONES[parent][1]) if parent else (0, 0)
                still[(name, prop)] = {X: x - px, Y: y - py, ROT: 0.0, SX: scale, SY: scale, OPACITY: 0.0 if name in HIDDEN else 1.0}[prop]
        rive.POSE.clear()
        rive.POSE.update({**still, **{key: keys[0][1] for key, keys in pose("front").items()}})
        return rive.build(True)


if __name__ == "__main__":
    target = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    target.mkdir(parents=True, exist_ok=True)
    data = Sleepy().build()
    (target / "pidai_sleepy.riv").write_bytes(data)
    print(f"pidai_sleepy.riv {len(data)} bytes")
