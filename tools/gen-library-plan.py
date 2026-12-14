# 图书馆重绘平面图的标注数据工具。规则与字段说明见 docs/library-plan.md。
#
#   python tools/gen-library-plan.py extract <区域码> <底图.jpg> <lib_seats.json>
#       从学校底图提取房间轮廓与木色桌子（兴庆那批木纹底图），写 tools/library-plan/<区域码>.json 初稿；
#       已有文件只覆盖 rooms / tables，人工标的 pois / objects / walls 等保留。需要 opencv-python、numpy。
#   python tools/gen-library-plan.py build
#       把 tools/library-plan/*.json 打包成 feature/library/.../PlanMapsGenerated.kt。
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA = os.path.join(ROOT, 'tools', 'library-plan')
OUT = os.path.join(ROOT, 'feature', 'library', 'src', 'commonMain', 'kotlin', 'com', 'xjtu', 'toolbox', 'library', 'PlanMapsGenerated.kt')


def seats_of(dump, area):
    out = []
    for k, v in dump.get(area, {}).items():
        if not k or k in ('cancel', 'spacecancel') or not isinstance(v, list):
            continue
        out.append([float(x) for x in v[:4]])
    return out


def extract(area, img_path, seats_path):
    import cv2, numpy as np
    im = cv2.imread(img_path)
    H, W = im.shape[:2]
    seats = seats_of(json.load(open(seats_path, encoding='utf8')), area)
    seat_a = float(np.median([w * h for _, _, w, h in seats])) if seats else 700.0
    # 房间 = 最大白色连通块的凸包（兴庆底图的白色画布都是凸多边形）
    g = cv2.cvtColor(im, cv2.COLOR_BGR2GRAY)
    n, lab, st, _ = cv2.connectedComponentsWithStats((g > 235).astype(np.uint8), 8)
    i = 1 + int(np.argmax(st[1:, 4]))
    hull = cv2.convexHull(np.argwhere(lab == i)[:, ::-1].astype(np.int32))
    room = cv2.approxPolyDP(hull, 3, True).reshape(-1, 2)
    mask = np.zeros((H, W), np.uint8)
    cv2.fillPoly(mask, [hull], 1)
    mask = cv2.erode(mask, np.ones((9, 9), np.uint8))
    hsv = cv2.cvtColor(im, cv2.COLOR_BGR2HSV)
    tan = cv2.inRange(hsv, (8, 35, 120), (30, 200, 250)) * mask
    tan = cv2.morphologyEx(tan, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    tan = cv2.morphologyEx(tan, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    cs, _ = cv2.findContours(tan, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    tables = []
    for c in cs:
        a = cv2.contourArea(c)
        if a < 120 or a > seat_a * 60:
            continue
        (x, y), (w, h), ang = cv2.minAreaRect(c)
        if w < h:
            w, h, ang = h, w, ang + 90
        while ang > 90: ang -= 180
        while ang < -90: ang += 180
        if abs(ang) < 4: ang = 0
        if abs(abs(ang) - 90) < 4: w, h, ang = h, w, 0
        if a / (w * h + 1e-6) < 0.72:
            pts = cv2.approxPolyDP(c, 0.02 * cv2.arcLength(c, True), True).reshape(-1).tolist()
            tables.append({'p': [float(v) for v in pts]})
        else:
            tables.append({'r': [round(x, 1), round(y, 1), round(w, 1), round(h, 1), round(ang, 1)]})
    tables.sort(key=lambda t: (t.get('r') or t['p'])[1])
    path = os.path.join(DATA, area + '.json')
    doc = json.load(open(path, encoding='utf8')) if os.path.exists(path) else {}
    doc.update({'area': area, 'w': W, 'h': H, 'rooms': [room.reshape(-1).astype(float).tolist()], 'tables': tables})
    for k in ('walls', 'windows', 'voids', 'objects', 'pois'):
        doc.setdefault(k, [])
    write_doc(path, doc)
    print(area, len(tables), 'tables')


def write_doc(path, doc):
    # 一行一个元素，方便人工改和看 diff
    order = ['area', 'w', 'h', 'socket', 'rooms', 'walls', 'windows', 'voids', 'tables', 'objects', 'pois']
    keys = [k for k in order if k in doc] + [k for k in doc if k not in order]
    lines = ['{']
    for j, k in enumerate(keys):
        v = doc[k]
        tail = ',' if j < len(keys) - 1 else ''
        if isinstance(v, list) and v:
            lines.append(f'  "{k}": [')
            for m, item in enumerate(v):
                lines.append('    ' + json.dumps(item, ensure_ascii=False) + (',' if m < len(v) - 1 else ''))
            lines.append('  ]' + tail)
        else:
            lines.append(f'  "{k}": {json.dumps(v, ensure_ascii=False)}{tail}')
    lines.append('}')
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf8', newline='\n') as f:
        f.write('\n'.join(lines) + '\n')


def build():
    files = sorted(f for f in os.listdir(DATA) if f.endswith('.json'))
    out = ['// 由 tools/gen-library-plan.py build 生成，别手改；改 tools/library-plan/*.json 后重新生成。',
           'package com.xjtu.toolbox.library', '',
           'internal val PLAN_MAP_SOURCES: Map<String, String> = mapOf(']
    for f in files:
        doc = json.load(open(os.path.join(DATA, f), encoding='utf8'))
        text = json.dumps(doc, ensure_ascii=False, separators=(',', ':'))
        if '$' in text or '"""' in text:
            sys.exit(f'{f}: 不能含 $ 或三引号（会破坏 Kotlin 原始字符串）')
        out.append(f'    "{doc["area"]}" to """{text}""",')
    out.append(')')
    with open(OUT, 'w', encoding='utf8', newline='\n') as fh:
        fh.write('\n'.join(out) + '\n')
    print('wrote', len(files), 'areas ->', os.path.relpath(OUT, ROOT))


if __name__ == '__main__':
    if len(sys.argv) >= 2 and sys.argv[1] == 'extract' and len(sys.argv) == 5:
        extract(*sys.argv[2:])
    elif len(sys.argv) == 2 and sys.argv[1] == 'build':
        build()
    else:
        print(__doc__ or open(__file__, encoding='utf8').read().split('import')[0])
        sys.exit(2)
