#!/usr/bin/env python3
"""生成小岱 Rive 原型用的测试角色（.riv）。

图形全部是本脚本里写的几何体，不含第三方素材，也不经过 Rive 编辑器；随仓库同一许可证。
只用来验证「小岱状态 → Data Binding 属性 → 状态机」这条链路和运行开销，不是正式角色。

对象与属性编号取自 rive-app/rive-runtime（MIT）include/rive/generated 下各 *_base.hpp。

用法：python make_riv.py <输出目录>
  pidai_rig.riv          待命姿势静止，状态机会停帧（settle）
  pidai_rig_breathe.riv  待命持续呼吸，状态机永不停帧；用来对比待命开销
"""
import struct
import sys
from pathlib import Path

# ── 二进制写入 ──────────────────────────────────────────────────────────────


def varuint(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def u(n):  # uint / id / enum
    return varuint(n)


def f(x):  # double（文件里是 float32）
    return struct.pack("<f", x)


def s(text):  # string
    b = text.encode()
    return varuint(len(b)) + b


def blob(b):  # bytes
    return varuint(len(b)) + bytes(b)


def color(argb):
    return struct.pack("<I", argb)


def obj(type_key, *props) -> bytes:
    out = bytearray(varuint(type_key))
    for key, value in props:
        out += varuint(key) + value
    out += b"\0"
    return bytes(out)


# 属性编号
NAME, PARENT = 4, 5
X, Y, ROT, SX, SY, OPACITY = 13, 14, 15, 16, 17, 18
BP_NUMBER, BP_INT = 636, 686

# ── 契约：与 PidaiRigContract.kt 一致，顺序即属性编号 ───────────────────────

VM_NAME = "Pidai"
NUMBERS = ["beat", "gazeX", "gazeY", "voice", "side"]  # side 可以不用
TRIGGERS = ["poke", "kick", "blink"]
PROPS = NUMBERS + TRIGGERS
BEATS = ["REST", "IDLE", "ALERT", "TAP", "COMET", "THINKING", "LISTEN", "TRANSCRIBE", "WALK", "STRUGGLE", "PEEK", "DANGLE"]

INK, WHITE, PINK, BLUE = 0xFF2B2F3A, 0xFFFFFFFF, 0xFFFF9DB0, 0xFF3482FF
SKIN, EAR = 0xFFFFC94D, 0xFFF2A72E

FPS = 60

# 角色自己要加的区间映射：(输入下限, 上限, 输出下限, 上限)，编号从 3 起，给 Rig.bind 用
EXTRA_RANGES = []

# 状态机里的状态：(动画名, 节拍编号, 过渡毫秒, 额外条件)。None = 每个节拍一个，都过渡 180 毫秒
STATES = None

# 单独放一层的骨头（表情）和这一层的过渡毫秒：身子可以慢慢变，表情要立刻换，不然新旧两张脸叠着。None = 不分层
FACE = None


class Rig:
    def __init__(self):
        self.objects = []  # 画板内的对象，下标即 id（0 是画板自己）
        self.ids = {}
        self.binds = {}  # 下标 → 紧跟其后的 DataBind

    def add(self, name, data):
        self.objects.append(data)
        idx = len(self.objects)  # 画板占 0
        if name:
            self.ids[name] = idx
        return idx

    def pid(self, name):
        return self.ids[name] if name else 0

    def node(self, name, parent, x=0.0, y=0.0):
        self.add(name, obj(2, (NAME, s(name)), (PARENT, u(self.pid(parent))), (X, f(x)), (Y, f(y))))

    def shape(self, name, parent, kind, x, y, w, h, argb, stroke=0.0, corner=None, rot=0.0):
        sid = self.add(name, obj(3, (NAME, s(name)), (PARENT, u(self.pid(parent))), (X, f(x)), (Y, f(y)), (ROT, f(rot))))
        geo = [(PARENT, u(sid)), (20, f(w)), (21, f(h))]
        if corner is not None:
            geo.append((31, f(corner)))
        self.add(None, obj(4 if kind == "ellipse" else 7, *geo))
        if stroke:
            paint = self.add(None, obj(24, (PARENT, u(sid)), (47, f(stroke))))
        else:
            paint = self.add(None, obj(20, (PARENT, u(sid))))
        self.add(None, obj(18, (PARENT, u(paint)), (37, color(argb))))

    def bind(self, name, prop, source, converter=None):
        """把视图模型的 [source] 绑到某个节点的 [prop]。"""
        props = [(586, u(prop)), (587, u(0)), (588, blob(varuint(0) + varuint(PROPS.index(source))))]
        if converter is not None:
            props.append((660, u(converter)))
        self.binds.setdefault(self.ids[name], []).append(obj(447, *props))


def build_scene() -> Rig:
    r = Rig()
    # 节点层级：每层只管一件事，状态之间互不抢属性
    r.node("ringScale", None, 256, 276)  # 音量
    r.node("spin", None, 256, 276)  # 彩蛋转圈
    r.node("squash", "spin")  # 戳
    r.node("bob", "squash")  # 各节拍的身体起伏
    r.node("tilt", "bob")
    r.node("gaze", "tilt")  # 视线
    for side, x in (("L", -52), ("R", 52)):
        r.node(f"lid{side}", "gaze", x, -8)  # 眨眼
        r.node(f"eye{side}", f"lid{side}")  # 节拍决定的眼形
    # 可绘制对象：文件里靠前的画在上面，所以从前往后写
    r.shape("alertDot", "tilt", "ellipse", 118, -128, 52, 52, BLUE)
    for i in range(3):
        r.shape(f"think{i}", "tilt", "ellipse", -40 + 40 * i, -196, 22, 22, BLUE)
    r.shape("handL", "bob", "ellipse", -128, 92, 58, 46, EAR)
    r.shape("handR", "bob", "ellipse", 128, 92, 58, 46, EAR)
    for side in "LR":
        r.shape(f"shine{side}", f"eye{side}", "ellipse", 8, -12, 14, 16, WHITE)
        r.shape(f"pupil{side}", f"eye{side}", "ellipse", 0, 0, 38, 52, INK)
    r.shape("mouth", "gaze", "ellipse", 0, 48, 40, 22, INK)
    r.shape("cheekL", "gaze", "ellipse", -92, 36, 44, 24, PINK)
    r.shape("cheekR", "gaze", "ellipse", 92, 36, 44, 24, PINK)
    r.shape("head", "tilt", "ellipse", 0, 0, 300, 268, SKIN)
    r.shape("earL", "tilt", "rect", -96, -112, 72, 104, EAR, corner=34, rot=-0.45)
    r.shape("earR", "tilt", "rect", 96, -112, 72, 104, EAR, corner=34, rot=0.45)
    r.shape("ring", "ringScale", "ellipse", 0, 0, 330, 330, BLUE, stroke=10)
    r.bind("gaze", X, "gazeX", 0)
    r.bind("gaze", Y, "gazeY", 1)
    r.bind("ringScale", SX, "voice", 2)
    r.bind("ringScale", SY, "voice", 2)
    return r


# 静息姿势：每个节拍都把这些属性写全，切换时才能互相过渡、不残留
POSE = {
    ("bob", Y): 0.0, ("tilt", ROT): 0.0, ("spin", ROT): 0.0,
    ("eyeL", SX): 1.0, ("eyeL", SY): 1.0, ("eyeR", SX): 1.0, ("eyeR", SY): 1.0,
    ("mouth", SX): 1.0, ("mouth", SY): 1.0,
    ("alertDot", OPACITY): 0.0, ("alertDot", SX): 1.0, ("alertDot", SY): 1.0,
    ("think0", OPACITY): 0.0, ("think1", OPACITY): 0.0, ("think2", OPACITY): 0.0,
    ("ring", OPACITY): 0.0,
    ("handL", Y): 92.0, ("handR", Y): 92.0,
}


def beat_tracks(breathe):
    """每个节拍：(时长帧, 循环方式 0 一次 / 1 循环, {(节点, 属性): [(帧, 值), …]})"""
    rest = (120, 1, {("bob", Y): [(0, 0), (60, 7), (120, 0)]}) if breathe else (1, 0, {})
    return {
        "REST": rest,
        "IDLE": (96, 0, {("tilt", ROT): [(0, 0), (20, 0.16), (70, 0.16), (96, 0)],
                         ("eyeR", SY): [(0, 1), (14, 0.08), (40, 0.08), (54, 1)]}),
        "ALERT": (60, 1, {("alertDot", OPACITY): [(0, 1)],
                          ("alertDot", SX): [(0, 1), (30, 1.25), (60, 1)], ("alertDot", SY): [(0, 1), (30, 1.25), (60, 1)],
                          ("bob", Y): [(0, 0), (30, -10), (60, 0)],
                          ("eyeL", SY): [(0, 1.15)], ("eyeR", SY): [(0, 1.15)]}),
        "TAP": (42, 0, {("eyeL", SY): [(0, 0.12), (24, 0.12), (42, 1)], ("eyeR", SY): [(0, 0.12), (24, 0.12), (42, 1)],
                        ("mouth", SY): [(0, 1.8), (42, 1)]}),
        "COMET": (150, 0, {("spin", ROT): [(0, 0), (90, 12.566371)],
                           ("tilt", ROT): [(0, 0), (90, 0), (105, 0.22), (120, -0.18), (135, 0.1), (150, 0)],
                           ("mouth", SY): [(0, 1), (90, 2), (150, 1)]}),
        "THINKING": (72, 1, {("think0", OPACITY): [(0, 1), (24, 0.25), (72, 1)],
                             ("think1", OPACITY): [(0, 0.25), (24, 1), (48, 0.25), (72, 0.25)],
                             ("think2", OPACITY): [(0, 0.25), (24, 0.25), (48, 1), (72, 0.25)],
                             ("tilt", ROT): [(0, -0.08), (36, 0.08), (72, -0.08)],
                             ("eyeL", SY): [(0, 0.7)], ("eyeR", SY): [(0, 0.7)]}),
        "LISTEN": (90, 1, {("ring", OPACITY): [(0, 1)], ("tilt", ROT): [(0, 0.14)],
                           ("bob", Y): [(0, 0), (45, 5), (90, 0)], ("handR", Y): [(0, -6)]}),
        "TRANSCRIBE": (60, 1, {("bob", Y): [(0, 0), (15, 8), (30, 0), (45, 8), (60, 0)],
                               ("eyeL", SY): [(0, 0.55)], ("eyeR", SY): [(0, 0.55)],
                               ("handL", Y): [(0, 92), (15, 72), (30, 92)], ("handR", Y): [(0, 92), (30, 92), (45, 72), (60, 92)]}),
        # 走一步 0.3 秒，两步一个循环；往哪走由应用平移
        "WALK": (36, 1, {("bob", Y): [(0, 0), (9, -14), (18, 0), (27, -14), (36, 0)],
                         ("tilt", ROT): [(0, 0), (9, 0.1), (18, 0), (27, -0.1), (36, 0)]}),
        # 被拎起来：手乱挥、身子扭、眼睛挤一下
        "STRUGGLE": (24, 1, {("tilt", ROT): [(0, 0), (6, 0.14), (18, -0.14), (24, 0)],
                             ("handL", Y): [(0, 92), (6, 40), (12, 92), (18, 40), (24, 92)],
                             ("handR", Y): [(0, 40), (6, 92), (12, 40), (18, 92), (24, 40)],
                             ("eyeL", SY): [(0, 1.2), (12, 0.2), (24, 1.2)], ("eyeR", SY): [(0, 1.2), (12, 0.2), (24, 1.2)],
                             ("mouth", SY): [(0, 1.8)]}),
        # 扒在边上会一直挂着：姿势静止，状态机才能停帧
        "PEEK": (1, 0, {("eyeL", SY): [(0, 1.15)], ("eyeR", SY): [(0, 1.15)], ("mouth", SX): [(0, 0.6)]}),
        "DANGLE": (1, 0, {}),
    }


def animation(rig, name, duration, loop, tracks, ease_id):
    out = obj(31, (55, s(name)), (56, u(FPS)), (57, u(duration)), (59, u(loop)))
    by_node = {}
    for (node, prop), keys in tracks.items():
        by_node.setdefault(node, []).append((prop, keys))
    for node, props in by_node.items():
        out += obj(25, (51, u(rig.ids[node])))
        for prop, keys in props:
            out += obj(26, (53, u(prop)))
            for frame, value in keys:
                out += obj(30, (67, u(frame)), (68, u(2)), (69, u(ease_id)), (70, f(value)))
    return out


def transition(to, ms=0, *conditions, exit_time=False):
    """exit_time：等动画播完再走。"""
    flags = 4 | 8 if exit_time else 0
    props = [(151, u(to)), (152, u(flags)), (158, u(ms))]
    if exit_time:
        props.append((160, u(100)))
    return obj(65, *props) + b"".join(conditions)


def when_number(source, value, op=0):
    """[op]：0 等于，3 不小于，4 小于。"""
    return (obj(482, (650, u(op)))
            + obj(473, (BP_NUMBER, f(0)))
            + obj(447, (586, u(BP_NUMBER)), (587, u(0)), (588, blob(varuint(0) + varuint(PROPS.index(source)))))
            + obj(479) + obj(484, (652, f(value))))


def when_fired(source):
    return (obj(482, (650, u(0)))
            + obj(503, (BP_INT, u(0)))
            + obj(447, (586, u(BP_INT)), (587, u(0)), (588, blob(varuint(0) + varuint(PROPS.index(source)))))
            + obj(479) + obj(505, (689, u(0))))


def layer(name):
    return obj(57, (138, s(name)))


ENTRY, ANY, EXIT = 63, 62, 64


def pulse_layer(name, trigger, idle_anim, pulse_anim):
    """触发一次播一遍；播到一半再触发就从头来（两个相同状态来回切）。"""
    out = layer(name)
    out += obj(ENTRY) + transition(3) + obj(ANY) + obj(EXIT)
    out += obj(61, (149, u(idle_anim))) + transition(4, 0, when_fired(trigger))
    out += obj(61, (149, u(pulse_anim))) + transition(5, 0, when_fired(trigger)) + transition(3, 0, exit_time=True)
    out += obj(61, (149, u(pulse_anim))) + transition(4, 0, when_fired(trigger)) + transition(3, 0, exit_time=True)
    return out


def build(breathe) -> bytes:
    out = bytearray(b"RIVE" + varuint(7) + varuint(0) + varuint(0) + varuint(0))
    out += obj(23)
    # 视图模型与默认实例
    out += obj(435, (557, s(VM_NAME)))
    for n in NUMBERS:
        out += obj(431, (557, s(n)))
    for t in TRIGGERS:
        out += obj(502, (557, s(t)))
    out += obj(437, (NAME, s("Default")), (566, u(0)))
    for i, _ in enumerate(NUMBERS):
        out += obj(442, (554, u(i)), (575, f(0)))
    for i, _ in enumerate(TRIGGERS):
        out += obj(501, (554, u(len(NUMBERS) + i)))
    # 区间映射：视线 -1..1 → 像素；音量 0..1 → 声圈倍率。上下限都夹住
    for lo, hi, a, b in ((-1, 1, -30, 30), (-1, 1, -22, 22), (0, 1, 1.0, 1.35), *EXTRA_RANGES):
        out += obj(519, (713, u(1)), (715, u(3)), (716, f(lo)), (717, f(hi)), (718, f(a)), (719, f(b)))

    rig = build_scene()
    ease = rig.add("ease", obj(28, (63, f(0.42)), (64, f(0)), (65, f(0.58)), (66, f(1))))
    out += obj(1, (NAME, s("Pidai")), (7, f(512)), (8, f(512)), (583, u(0)), (236, u(0)))
    for i, data in enumerate(rig.objects, start=1):
        out += data
        for b in rig.binds.get(i, ()):
            out += b

    beats = beat_tracks(breathe)
    states = STATES or [(name, i, 180, ()) for i, name in enumerate(BEATS)]
    for name, _, _, _ in states:
        duration, loop, tracks = beats[name]
        full = {k: [(0, v)] for k, v in POSE.items()}
        full.update(tracks)
        out += animation(rig, name, duration, loop, {k: v for k, v in full.items() if not FACE or k[0] not in FACE[0]}, ease)
    if FACE:
        for name, _, _, _ in states:
            duration, loop, tracks = beats[name]
            full = {k: [(0, v)] for k, v in POSE.items()}
            full.update(tracks)
            out += animation(rig, name + "Face", duration, loop, {k: v for k, v in full.items() if k[0] in FACE[0]}, ease)
    n = len(states)
    anims = n * (2 if FACE else 1)
    still = {("squash", SX): [(0, 1)], ("squash", SY): [(0, 1)]}
    out += animation(rig, "pokeIdle", 1, 0, still, ease)
    out += animation(rig, "poke", 30, 0, {
        ("squash", SX): [(0, 1), (6, 1.14), (16, 0.95), (30, 1)],
        ("squash", SY): [(0, 1), (6, 0.82), (16, 1.06), (30, 1)]}, ease)
    lids = [("lidL", SY), ("lidR", SY)]
    out += animation(rig, "blinkIdle", 1, 0, {k: [(0, 1)] for k in lids}, ease)
    out += animation(rig, "blink", 11, 0, {k: [(0, 1), (5, 0.06), (11, 1)] for k in lids}, ease)
    hop = {("squash", X): [(0, 0)]}
    out += animation(rig, "kickIdle", 1, 0, hop, ease)
    out += animation(rig, "kick", 24, 0, {("squash", X): [(0, 0), (5, -16), (12, 14), (18, -6), (24, 0)]}, ease)

    out += obj(53, (55, s("Pidai")))
    out += layer("beat") + obj(ENTRY) + transition(3) + obj(ANY)
    for i, (_, code, ms, extra) in enumerate(states):
        out += transition(3 + i, ms, when_number("beat", code), *extra)
    out += obj(EXIT)
    for i in range(n):
        out += obj(61, (149, u(i)))
    if FACE:
        out += layer("face") + obj(ENTRY) + transition(3) + obj(ANY)
        for i, (_, code, _, extra) in enumerate(states):
            out += transition(3 + i, FACE[1], when_number("beat", code), *extra)
        out += obj(EXIT)
        for i in range(n):
            out += obj(61, (149, u(n + i)))
    out += pulse_layer("poke", "poke", anims, anims + 1)
    out += pulse_layer("blink", "blink", anims + 2, anims + 3)
    out += pulse_layer("kick", "kick", anims + 4, anims + 5)
    return bytes(out)


if __name__ == "__main__":
    target = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    target.mkdir(parents=True, exist_ok=True)
    for name, breathe in (("pidai_rig", False), ("pidai_rig_breathe", True)):
        data = build(breathe)
        (target / f"{name}.riv").write_bytes(data)
        print(f"{name}.riv {len(data)} bytes")
