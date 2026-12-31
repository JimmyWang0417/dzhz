# 校区简图数据生成：OpenStreetMap → shared/model/src/commonMain/kotlin/com/xjtu/toolbox/campusmap/CampusMapsGenerated.kt
# 推荐先下载五个校区的宽幅 OSM 数据（核心校区外扩约 650–800m）到 <osm_dir>/（bbox 为 minLon,minLat,maxLon,maxLat，请附带 User-Agent）：
#   xingqing.osm      108.9670,34.2355,108.9950,34.2590
#   yanta.osm         108.9220,34.2095,108.9490,34.2300
#   qujiang.osm       108.9855,34.2158,109.0066,34.2352
#   chuangxingang.osm 108.6290,34.2360,108.6680,34.2700
#   suzhou.osm        120.7315,31.2615,120.7505,31.2776
# 再运行：python tools/gen-campus-map.py <输出 .kt 路径> [osm_dir]
# 数据 © OpenStreetMap contributors，ODbL 1.0。
import io
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

CAMPUS = [
    # (文件名, 显示名, Kotlin 函数前缀, 边界定义)
    ('xingqing', '兴庆校区', 'xingqing', ('rel', '17568632')),
    ('yanta', '雁塔校区', 'yanta', ('rel', '17568634')),
    ('qujiang', '曲江校区', 'qujiang', ('way', '379517666')),
    ('chuangxingang', '创新港校区', 'chuangxingang', ('way', '492791467')),
    ('suzhou', '苏州校区', 'suzhou', ('box', (31.2683, 120.7395, 31.2708, 120.7425))),
]

# 校外教学/医疗/公寓附属区域，仅允许收录相关建筑或明确的白名单对象
EXTRA_ZONES = {
    'yanta': [
        # 一附院院区（含科教楼 w1411003625）
        (34.2202, 108.9322, 34.2238, 108.9368),
    ],
    'chuangxingang': [
        # 创新港南区公寓 + 东/西侧运动区 + 创新港医院
        (34.2425, 108.6365, 34.2468, 108.6552),
        (34.2525, 108.6558, 34.2572, 108.6602),
        (34.2570, 108.6442, 34.2602, 108.6472),
    ],
}

ROAD = {
    'footway', 'path', 'service', 'residential', 'pedestrian',
    'living_street', 'steps', 'unclassified', 'tertiary', 'cycleway', 'track',
}
MAIN_ROAD = {
    'trunk', 'primary', 'secondary', 'tertiary', 'residential',
    'unclassified', 'living_street', 'pedestrian',
}
OUTER_MAIN_ROAD = {
    'motorway', 'motorway_link', 'trunk', 'trunk_link',
    'primary', 'primary_link', 'secondary', 'secondary_link',
    'tertiary', 'tertiary_link',
}
OUTER_MINOR_ROAD = {
    'residential', 'unclassified', 'living_street', 'service',
}
# 跳过过于细碎的内部服务道（outer 只收 residential/unclassified/living_street）
OUTER_MINOR_KEEP = {'residential', 'unclassified', 'living_street'}

PARK_LEISURE = {'park', 'garden', 'nature_reserve', 'recreation_ground'}
PARK_LANDUSE = {'park', 'forest', 'grass', 'meadow', 'recreation_ground', 'greenfield'}
PARK_NATURAL = {'wood', 'scrub'}
WATER_LANDUSE = {'reservoir', 'basin'}
WATER_WATERWAY = {'riverbank', 'dock'}

OUTER_BUFFER_M = 780.0
OUTER_LABEL_BUFFER_M = 700.0
SUBWAY_BUFFER_M = 880.0
OUTER_BLDG_BUFFER_M = 400.0
OUTER_BLDG_MIN_SPAN_M = 18.0
MAX_OUTER_MINOR = 240
MAX_OUTER_PARKS = 60
MAX_OUTER_WATER = 30
MAX_OUTER_BUILDINGS = 260
MAX_OUTER_ROAD_NAMES = 28


def enc_num(v):
    v = ~(v << 1) if v < 0 else (v << 1)
    s = ''
    while v >= 0x20:
        s += chr((0x20 | (v & 0x1f)) + 63)
        v >>= 5
    return s + chr(v + 63)


def encode(pts):
    out, pl, pn = '', 0, 0
    for la, lo in pts:
        a, b = round(la * 1e5), round(lo * 1e5)
        out += enc_num(a - pl) + enc_num(b - pn)
        pl, pn = a, b
    return out


def simplify(pts, eps):
    if len(pts) < 3:
        return pts
    (ax, ay), (bx, by) = pts[0], pts[-1]
    dmax, idx = 0.0, 0
    for i in range(1, len(pts) - 1):
        px, py = pts[i]
        dx, dy = bx - ax, by - ay
        if dx or dy:
            d = abs(dy * px - dx * py + bx * ay - by * ax) / (math.hypot(dx, dy) or 1e-12)
        else:
            d = math.hypot(px - ax, py - ay)
        if d > dmax:
            dmax, idx = d, i
    if dmax > eps:
        return simplify(pts[:idx + 1], eps)[:-1] + simplify(pts[idx:], eps)
    return [pts[0], pts[-1]]


def point_in_ring(pt, ring):
    x, y = pt[1], pt[0]
    inside = False
    n = len(ring)
    for i in range(n):
        y1, x1 = ring[i]
        y2, x2 = ring[i - 1]
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            inside = not inside
    return inside


def inside(pt, rings):
    return any(point_in_ring(pt, ring) for ring in rings)


def inside_with_holes(pt, outer_rings, inner_rings):
    return inside(pt, outer_rings) and not inside(pt, inner_rings)


def in_box(pt, box):
    return box[0] <= pt[0] <= box[2] and box[1] <= pt[1] <= box[3]


def expand_box(box, meters):
    mid_lat = (box[0] + box[2]) / 2.0
    d_lat = meters / 111320.0
    d_lon = meters / (111320.0 * math.cos(math.radians(mid_lat)))
    return (box[0] - d_lat, box[1] - d_lon, box[2] + d_lat, box[3] + d_lon)


def union_boxes(boxes):
    return (
        min(b[0] for b in boxes),
        min(b[1] for b in boxes),
        max(b[2] for b in boxes),
        max(b[3] for b in boxes),
    )


def dist_m(a, b):
    return math.hypot((a[0] - b[0]) * 111320, (a[1] - b[1]) * 111320 * math.cos(math.radians(a[0])))


def polyline_len_m(pts):
    return sum(dist_m(pts[i], pts[i + 1]) for i in range(len(pts) - 1))


def span_m(pts):
    if not pts:
        return (0.0, 0.0)
    la0 = min(p[0] for p in pts)
    la1 = max(p[0] for p in pts)
    lo0 = min(p[1] for p in pts)
    lo1 = max(p[1] for p in pts)
    k = math.cos(math.radians((la0 + la1) / 2.0))
    return ((lo1 - lo0) * 111320.0 * k, (la1 - la0) * 111320.0)


def bbox_area_m2(pts):
    w, h = span_m(pts)
    return w * h


def clip_segment(p0, p1, box):
    """Liang-Barsky segment clip against (min_lat, min_lon, max_lat, max_lon)."""
    y0, x0 = p0
    y1, x1 = p1
    ymin, xmin, ymax, xmax = box
    dx = x1 - x0
    dy = y1 - y0
    t0, t1 = 0.0, 1.0
    for p, q in ((-dx, x0 - xmin), (dx, xmax - x0), (-dy, y0 - ymin), (dy, ymax - y0)):
        if p == 0:
            if q < 0:
                return None
        else:
            r = q / p
            if p < 0:
                if r > t1:
                    return None
                if r > t0:
                    t0 = r
            else:
                if r < t0:
                    return None
                if r < t1:
                    t1 = r
    c0 = (y0 + t0 * dy, x0 + t0 * dx)
    c1 = (y0 + t1 * dy, x0 + t1 * dx)
    return c0, c1, (t0 > 0.0), (t1 < 1.0)


def clip_polyline(pts, box):
    """Clip open polyline to box, splitting into contiguous visible chunks."""
    chunks = []
    cur = []
    for i in range(len(pts) - 1):
        res = clip_segment(pts[i], pts[i + 1], box)
        if res is None:
            if len(cur) >= 2:
                chunks.append(cur)
            cur = []
            continue
        c0, c1, clipped_start, clipped_end = res
        if not cur or clipped_start:
            if len(cur) >= 2:
                chunks.append(cur)
            cur = [c0, c1]
        else:
            if cur[-1] != c1:
                cur.append(c1)
        if clipped_end:
            chunks.append(cur)
            cur = []
    if len(cur) >= 2:
        chunks.append(cur)
    return chunks


def clip_polygon(ring, box):
    """Sutherland-Hodgman polygon clip against (min_lat, min_lon, max_lat, max_lon)."""
    ymin, xmin, ymax, xmax = box
    pts = ring[:-1] if len(ring) >= 2 and ring[0] == ring[-1] else ring[:]
    if len(pts) < 3:
        return []

    def clip_edge(poly, inside_fn, intersect_fn):
        if not poly:
            return []
        out = []
        prev = poly[-1]
        prev_in = inside_fn(prev)
        for curr in poly:
            curr_in = inside_fn(curr)
            if curr_in:
                if not prev_in:
                    out.append(intersect_fn(prev, curr))
                out.append(curr)
            elif prev_in:
                out.append(intersect_fn(prev, curr))
            prev, prev_in = curr, curr_in
        return out

    def ix_x(a, b, x):
        dx = b[1] - a[1]
        t = (x - a[1]) / dx if abs(dx) > 1e-12 else 0.0
        return (a[0] + t * (b[0] - a[0]), x)

    def ix_y(a, b, y):
        dy = b[0] - a[0]
        t = (y - a[0]) / dy if abs(dy) > 1e-12 else 0.0
        return (y, a[1] + t * (b[1] - a[1]))

    pts = clip_edge(pts, lambda p: p[1] >= xmin, lambda a, b: ix_x(a, b, xmin))
    pts = clip_edge(pts, lambda p: p[1] <= xmax, lambda a, b: ix_x(a, b, xmax))
    pts = clip_edge(pts, lambda p: p[0] >= ymin, lambda a, b: ix_y(a, b, ymin))
    pts = clip_edge(pts, lambda p: p[0] <= ymax, lambda a, b: ix_y(a, b, ymax))
    if len(pts) < 3:
        return []
    if pts[0] != pts[-1]:
        pts.append(pts[0])
    return pts


def scanline_interior_point(outer_rings, inner_rings):
    """计算严格落在多边形外环内且避开内洞的代表点（优先居中且最宽水平线段中点）。"""
    all_pts = [p for r in outer_rings for p in r]
    if not all_pts:
        return (0.0, 0.0)
    min_lat = min(p[0] for p in all_pts)
    max_lat = max(p[0] for p in all_pts)
    min_lon = min(p[1] for p in all_pts)
    max_lon = max(p[1] for p in all_pts)
    mid_lat = (min_lat + max_lat) / 2.0
    mid_lon = (min_lon + max_lon) / 2.0

    cx = sum(p[0] for p in all_pts) / len(all_pts)
    cy = sum(p[1] for p in all_pts) / len(all_pts)
    cand5 = (round(cx, 5), round(cy, 5))
    if inside_with_holes(cand5, outer_rings, inner_rings):
        return cand5

    lats = sorted({p[0] for p in all_pts})
    probe_lats = []
    for i in range(len(lats) - 1):
        if lats[i + 1] - lats[i] > 1e-7:
            probe_lats.append((lats[i] + lats[i + 1]) / 2.0)
    for k in range(1, 20):
        probe_lats.append(min_lat + (max_lat - min_lat) * k / 20.0)

    def crossings_at(y, ring):
        xs = []
        n = len(ring)
        for i in range(n):
            y1, x1 = ring[i]
            y2, x2 = ring[i - 1]
            if (y1 > y) != (y2 > y):
                xs.append(x1 + (y - y1) * (x2 - x1) / (y2 - y1))
        xs.sort()
        return xs

    best_score = -1.0
    best_pt = (cx, cy)
    span_lat = max(max_lat - min_lat, 1e-6)
    span_lon = max(max_lon - min_lon, 1e-6)

    for y in probe_lats:
        xs = []
        for ring in outer_rings + inner_rings:
            xs.extend(crossings_at(y, ring))
        xs.sort()
        for i in range(len(xs) - 1):
            x0, x1 = xs[i], xs[i + 1]
            width = x1 - x0
            if width <= 1e-7:
                continue
            mx = (x0 + x1) / 2.0
            if not inside_with_holes((y, mx), outer_rings, inner_rings):
                continue
            lat_pen = abs(y - mid_lat) / span_lat
            lon_pen = abs(mx - mid_lon) / span_lon
            score = width * (1.0 - 0.15 * (lat_pen + lon_pen))
            if score > best_score:
                best_score = score
                best_pt = (y, mx)

    r5 = (round(best_pt[0], 5), round(best_pt[1], 5))
    if inside_with_holes(r5, outer_rings, inner_rings):
        return r5
    r6 = (round(best_pt[0], 6), round(best_pt[1], 6))
    if inside_with_holes(r6, outer_rings, inner_rings):
        return r6
    return r5


def near_ring(pt, rings, m):
    return any(dist_m(pt, p) < m for ring in rings for p in ring)


def kind_of(name, tags):
    a = tags.get('amenity', '')
    b = tags.get('building', '')
    leisure = tags.get('leisure', '')
    s = tags.get('shop', '')
    if a == 'library' or '图书' in name:
        return 'LIBRARY'
    if a in ('restaurant', 'fast_food', 'food_court', 'canteen') or re.search(r'(苑|食堂|餐厅|面屋)$', name):
        return 'CANTEEN'
    if a == 'cafe' or s:
        return 'SHOP'
    if b in ('dormitory', 'apartments', 'residential') or re.search(r'(舍|公寓|宿舍)', name):
        return 'DORM'
    if re.search(r'门(（.*）)?$', name) and not b:
        return 'GATE'
    if leisure in ('pitch', 'sports_centre', 'stadium', 'track') or re.search(r'(操场|体育|球场|田径)', name):
        return 'SPORT'
    if b in ('university', 'school', 'college', 'yes', 'hospital', 'civic', 'public') or re.search(
        r'(楼|馆|中心|学院|实验室|大厦|坊|部|巨构)', name
    ):
        return 'BUILDING'
    if leisure in ('park', 'garden') or tags.get('landuse') in ('meadow', 'grass') or tags.get('tourism'):
        return 'LANDMARK'
    return 'OTHER'


def is_park_tags(tags):
    return (
        tags.get('leisure') in PARK_LEISURE
        or tags.get('landuse') in PARK_LANDUSE
        or tags.get('natural') in PARK_NATURAL
    )


def is_water_tags(tags):
    return (
        tags.get('natural') == 'water'
        or tags.get('landuse') in WATER_LANDUSE
        or tags.get('waterway') in WATER_WATERWAY
    )


def normalize_subway_name(name):
    s = name.strip()
    s = re.sub(r'[-－\s]*[A-Za-z]\d*口$', '', s)
    s = re.sub(r'（[^）]*口）$', '', s)
    s = re.sub(r'站$', '', s)
    return s.strip()


SKIP = re.compile(
    r'(社区|家属院|宾馆|酒店|影城|MOMOPARK|阳阳|皇家|郝佳|罗家寨|附中|附小|附属中学|附属小学|幼儿园|派出所|消防|银行|一村|二村|三村|新家园|大钧院)'
)


def load(fname):
    r = ET.parse(fname).getroot()
    nodes = {n.get('id'): (float(n.get('lat')), float(n.get('lon'))) for n in r.iter('node')}
    ways = {w.get('id'): w for w in r.iter('way')}
    rels = {x.get('id'): x for x in r.iter('relation')}
    return r, nodes, ways, rels


def way_pts(w, nodes):
    return [nodes[nd.get('ref')] for nd in w.findall('nd') if nd.get('ref') in nodes]


def assemble(segs):
    rings = []
    segs = [s[:] for s in segs if s]
    while segs:
        cur = segs.pop(0)
        changed = True
        while changed and cur[0] != cur[-1]:
            changed = False
            for i, s in enumerate(segs):
                if s[0] == cur[-1]:
                    cur += s[1:]
                    segs.pop(i)
                    changed = True
                    break
                if s[-1] == cur[-1]:
                    cur += s[::-1][1:]
                    segs.pop(i)
                    changed = True
                    break
        rings.append(cur)
    return rings


def shorten_name(name):
    short = re.sub(
        r'^(西安交通大学|交大)(\(.*?\)|（.*?）)?(雁塔校区|曲江校区|创新港校区|兴庆校区)?(医学校区)?[-－\s]?',
        '',
        name,
    )
    return {'医院': '校医院', '': name}.get(short, short)


def load_campus_boundary(btype, bid, ways, rels, nodes):
    if btype == 'box':
        la0, lo0, la1, lo1 = bid
        return [[(la0, lo0), (la0, lo1), (la1, lo1), (la1, lo0), (la0, lo0)]], ''
    if btype == 'way':
        return [way_pts(ways[bid], nodes)], bid
    rel = rels[bid]
    segs = [
        way_pts(ways[m.get('ref')], nodes)
        for m in rel.findall('member')
        if m.get('type') == 'way' and m.get('role') in ('outer', '') and m.get('ref') in ways
    ]
    return assemble(segs), bid


def build_campus_boxes(rings, extra_boxes):
    # 核心边界 box 严格只由校区本体 rings 决定，保证 zoom = 1f 构图紧凑居中
    allpts = [p for ring in rings for p in ring]
    box = (
        min(p[0] for p in allpts),
        min(p[1] for p in allpts),
        max(p[0] for p in allpts),
        max(p[1] for p in allpts),
    )
    ref_box = union_boxes([box] + extra_boxes) if extra_boxes else box
    return (
        box,
        expand_box(ref_box, OUTER_BUFFER_M),
        expand_box(ref_box, OUTER_LABEL_BUFFER_M),
        expand_box(ref_box, SUBWAY_BUFFER_M),
        expand_box(ref_box, OUTER_BLDG_BUFFER_M),
    )


def new_campus_state(rings, extra_boxes):
    box, outer_box, outer_label_box, subway_box, outer_bldg_box = build_campus_boxes(rings, extra_boxes)
    return {
        'rings': rings,
        'extra_boxes': extra_boxes,
        'box': box,
        'outer_box': outer_box,
        'outer_label_box': outer_label_box,
        'subway_box': subway_box,
        'outer_bldg_box': outer_bldg_box,
        'pois': [],
        'roads': [],
        'main_roads': [],
        'outer_main_roads': [],
        'outer_minor_candidates': [],  # (length_m, enc)
        'outer_park_candidates': [],  # (area_m2, enc)
        'outer_water_candidates': [],  # (area_m2, enc)
        'outer_bldg_candidates': [],  # (area_m2, enc)
        'unnamed_buildings': [],
        'road_name_anchors': [],
        'seen_road_names': set(),
        'outer_road_name_candidates': [],  # (priority, name, pt)
        'subway_candidates': [],  # (priority, norm_name, display_name, pt)
    }


def in_campus_or_extra(pt, state):
    return inside(pt, state['rings']) or any(in_box(pt, b) for b in state['extra_boxes'])


def append_outer_polygon(ring, outer_box, is_water, state):
    clipped = clip_polygon(ring, outer_box)
    if len(clipped) < 4:
        return
    w_m, h_m = span_m(clipped)
    min_span = 20.0 if is_water else 32.0
    if max(w_m, h_m) < min_span:
        return
    simp = simplify(clipped, 0.00006)
    if len(simp) < 4:
        return
    target = 'outer_water_candidates' if is_water else 'outer_park_candidates'
    state[target].append((w_m * h_m, encode(simp)))


def collect_relation_rings(el, ways, nodes):
    outer_segs = [
        way_pts(ways[m.get('ref')], nodes)
        for m in el.findall('member')
        if m.get('type') == 'way' and m.get('role') in ('outer', '') and m.get('ref') in ways
    ]
    inner_segs = [
        way_pts(ways[m.get('ref')], nodes)
        for m in el.findall('member')
        if m.get('type') == 'way' and m.get('role') == 'inner' and m.get('ref') in ways
    ]
    return assemble(outer_segs), assemble(inner_segs)


def collect_relation_outer_features(outer_rings, is_water, state):
    for oring in outer_rings:
        if len(oring) < 4 or oring[0] != oring[-1]:
            continue
        if in_campus_or_extra(scanline_interior_point([oring], []), state):
            continue
        append_outer_polygon(oring, state['outer_box'], is_water, state)


def emitted_multipolygon(outer_rings, inner_rings):
    emitted = max(outer_rings, key=len)
    emitted_inners = [ir for ir in inner_rings if ir and point_in_ring(ir[0], emitted)]
    return emitted, [emitted], emitted_inners, scanline_interior_point([emitted], emitted_inners)


def process_relation(el, tags, bid_str, ways, nodes, state):
    if tags.get('type') != 'multipolygon':
        return None
    is_campus_rel = any(k in tags for k in ('building', 'amenity', 'leisure'))
    is_water = is_water_tags(tags)
    is_park_or_water = is_water or is_park_tags(tags)
    if not (is_campus_rel or is_park_or_water):
        return None
    outer_rings, inner_rings = collect_relation_rings(el, ways, nodes)
    if not outer_rings:
        return None
    if el.get('id') != bid_str and is_park_or_water:
        collect_relation_outer_features(outer_rings, is_water, state)
    if not is_campus_rel:
        return None
    return emitted_multipolygon(outer_rings, inner_rings)


def record_outer_road_name(ch, rname, hw, is_outer_main, state):
    if not rname or len(ch) < 2:
        return
    mid = ch[len(ch) // 2]
    if not in_box(mid, state['outer_label_box']) or inside(mid, state['rings']):
        return
    if is_outer_main:
        prio = 0 if hw in ('trunk', 'primary', 'secondary') else 1
    else:
        prio = 2
    state['outer_road_name_candidates'].append((prio, rname, mid))


def process_outer_road(hw, pts, tags, state):
    is_outer_main = hw in OUTER_MAIN_ROAD
    is_outer_minor = hw in OUTER_MINOR_KEEP
    if not (is_outer_main or is_outer_minor):
        return
    min_len, eps = (12.0, 0.00005) if is_outer_main else (25.0, 0.00006)
    rname = tags.get('name:zh') or tags.get('name') or ''
    for ch in clip_polyline(pts, state['outer_box']):
        clen = polyline_len_m(ch)
        if clen < min_len:
            continue
        simp = simplify(ch, eps)
        if len(simp) < 2:
            continue
        enc = encode(simp)
        if is_outer_main:
            state['outer_main_roads'].append(enc)
        else:
            state['outer_minor_candidates'].append((clen, enc))
        record_outer_road_name(ch, rname, hw, is_outer_main, state)


def record_campus_road_name(pts, rname, state):
    if not rname or rname in state['seen_road_names'] or len(pts) < 2:
        return
    mid = pts[len(pts) // 2]
    if inside(mid, state['rings']):
        state['seen_road_names'].add(rname)
        state['road_name_anchors'].append((rname, mid))


def process_way_road(hw, pts, tags, state):
    inside_count = sum(inside(p, state['rings']) for p in pts)
    if hw in ROAD and inside_count * 2 >= len(pts):
        enc = encode(simplify(pts, 0.00003))
        state['roads'].append(enc)
        rname = tags.get('name:zh') or tags.get('name') or ''
        if hw in MAIN_ROAD or re.search(r'(路|道|街)$', rname):
            state['main_roads'].append(enc)
        record_campus_road_name(pts, rname, state)
    elif inside_count * 2 < len(pts):
        process_outer_road(hw, pts, tags, state)


def process_way_outer_features(el_id, bid_str, pts, c, tags, state):
    if el_id == bid_str or in_campus_or_extra(c, state):
        return
    is_park = is_park_tags(tags)
    is_water = is_water_tags(tags)
    if is_park or is_water:
        append_outer_polygon(pts, state['outer_box'], is_water, state)
    # 校外约 400m 较大建筑轮廓（不含校内及附属区）
    bldg_val = tags.get('building')
    if bldg_val and bldg_val != 'no' and in_box(c, state['outer_bldg_box']):
        w_m, h_m = span_m(pts)
        if max(w_m, h_m) >= OUTER_BLDG_MIN_SPAN_M:
            simp = simplify(pts, 0.00003)
            if len(simp) >= 4:
                state['outer_bldg_candidates'].append((w_m * h_m, encode(simp)))


def process_way(el, tags, bid_str, nodes, state):
    pts = way_pts(el, nodes)
    if not pts:
        return None
    hw = tags.get('highway')
    if hw:
        process_way_road(hw, pts, tags, state)
        return None
    is_closed = len(pts) >= 4 and pts[0] == pts[-1]
    if is_closed:
        outer_rings = [pts]
        c = scanline_interior_point(outer_rings, [])
        process_way_outer_features(el.get('id'), bid_str, pts, c, tags, state)
    else:
        outer_rings = []
        c = (sum(p[0] for p in pts) / len(pts), sum(p[1] for p in pts) / len(pts))
    return pts, outer_rings, [], c


def subway_priority(tags):
    rw = tags.get('railway', '')
    if rw == 'subway_entrance':
        return 2
    if tags.get('station') != 'subway' and tags.get('subway') != 'yes':
        return None
    return {'station': 0, 'stop': 1}.get(rw)


def process_subway_node(c, tags, state):
    prio = subway_priority(tags)
    if prio is None:
        return False
    if in_box(c, state['subway_box']):
        sname = tags.get('name:zh') or tags.get('name') or ''
        if sname and '?' not in sname:
            norm = normalize_subway_name(sname)
            state['subway_candidates'].append((prio, norm, norm, c))
    return True


def resolve_poi_name(tags):
    name = tags.get('name:zh') or tags.get('name') or tags.get('official_name')
    if not name and tags.get('building'):
        return tags.get('building:ref') or tags.get('ref')
    return name


def register_unnamed_building(el_id, bid_str, tags, pts, c, state):
    # 保留校内及附属教学区暂未命名的建筑轮廓用于底图绘制，不混入 searchable places
    if tags.get('building') and pts and len(pts) >= 4 and in_campus_or_extra(c, state):
        if el_id != bid_str:
            state['unnamed_buildings'].append(encode(simplify(pts, 0.000015)))


def is_eligible_poi(el_tag, kind, c, state):
    if not (in_campus_or_extra(c, state) or (kind == 'GATE' and near_ring(c, state['rings'], 45))):
        return False
    if el_tag != 'node':
        return True
    if kind == 'OTHER':
        return False
    return not (kind == 'SHOP' and not inside(c, state['rings']))


def is_skipped_poi(el_id, bid_str, name, tags):
    return 'highway' in tags or 'public_transport' in tags or bool(SKIP.search(name)) or el_id == bid_str


def register_poi(el, tags, bid_str, pts, outer_rings, inner_rings, c, state):
    name = resolve_poi_name(tags)
    if not name:
        register_unnamed_building(el.get('id'), bid_str, tags, pts, c, state)
        return
    if is_skipped_poi(el.get('id'), bid_str, name, tags):
        return
    kind = kind_of(name, tags)
    if not is_eligible_poi(el.tag, kind, c, state):
        return
    short = shorten_name(name)
    outline = encode(simplify(pts, 0.00001)) if pts and len(pts) >= 4 and kind != 'GATE' else ''
    if outer_rings:
        c = scanline_interior_point(outer_rings, inner_rings)
    append_or_merge_poi(short, kind, c, outline, state['pois'])


def find_duplicate_poi(short, kind, c, pois):
    for i, p in enumerate(pois):
        if p[1] == kind and dist_m(p[2], c) < 35 and (p[0] in short or short in p[0]):
            return i
    return None


def append_or_merge_poi(short, kind, c, outline, pois):
    dup = find_duplicate_poi(short, kind, c, pois)
    if dup is None:
        pois.append((short, kind, c, outline))
        return
    prev_name, prev_kind, prev_c, prev_outline = pois[dup]
    if len(short) < len(prev_name):
        pois[dup] = (short, kind, c if outline else prev_c, outline or prev_outline)
    elif not prev_outline and outline:
        pois[dup] = (prev_name, prev_kind, c, outline)


def dedup_ranked(candidates, limit):
    candidates.sort(key=lambda x: x[0], reverse=True)
    seen = set()
    result = []
    for _, enc in candidates:
        if enc in seen:
            continue
        seen.add(enc)
        result.append(enc)
        if len(result) >= limit:
            break
    return result


def is_outer_road_name_crowded(rname, pt, existing):
    for prev_n, prev_p in existing:
        d = dist_m(prev_p, pt)
        if d < 120 or (prev_n == rname and d < 380):
            return True
    return False


def dedup_outer_road_names(candidates, seen_road_names):
    # 周边道路名：优先主干道，排除校内已标注名，空间去重
    candidates.sort(key=lambda x: x[0])
    result = []
    for prio, rname, pt in candidates:
        if prio == 2 and len(result) >= 12:
            continue
        if rname in seen_road_names or is_outer_road_name_crowded(rname, pt, result):
            continue
        result.append((rname, pt))
        if len(result) >= MAX_OUTER_ROAD_NAMES:
            break
    return result


def dedup_subway_stops(candidates):
    # 地铁站去重：station > stop > entrance，同名 400m 内只保留最高优先级
    candidates.sort(key=lambda x: x[0])
    result = []
    for _, norm, disp, pt in candidates:
        if not norm:
            continue
        if any(prev_norm == norm and dist_m(prev_p, pt) < 400 for prev_norm, _, prev_p in result):
            continue
        result.append((norm, disp, pt))
    return result


def collect_outer_layers(state):
    return (
        dedup_ranked(state['outer_minor_candidates'], MAX_OUTER_MINOR),
        list(dict.fromkeys(state['outer_main_roads'])),
        dedup_ranked(state['outer_park_candidates'], MAX_OUTER_PARKS),
        dedup_ranked(state['outer_water_candidates'], MAX_OUTER_WATER),
        dedup_ranked(state['outer_bldg_candidates'], MAX_OUTER_BUILDINGS),
        dedup_outer_road_names(state['outer_road_name_candidates'], state['seen_road_names']),
        dedup_subway_stops(state['subway_candidates']),
    )


def process_campus(fname, title, fn_prefix, boundary_spec, osm_dir):
    btype, bid = boundary_spec
    fpath = os.path.join(osm_dir, f'{fname}.osm')
    if not os.path.exists(fpath):
        raise FileNotFoundError(f'Missing OSM file: {fpath}')
    r, nodes, ways, rels = load(fpath)
    rings, bid_str = load_campus_boundary(btype, bid, ways, rels, nodes)
    state = new_campus_state(rings, EXTRA_ZONES.get(fname, []))

    seen_el_ids = set()
    for el in list(r.iter('relation')) + list(r.iter('way')) + list(r.iter('node')):
        el_key = (el.tag, el.get('id'))
        if el_key in seen_el_ids:
            continue
        seen_el_ids.add(el_key)
        tags = {x.get('k'): x.get('v') for x in el.findall('tag')}
        if el.tag == 'relation':
            parsed = process_relation(el, tags, bid_str, ways, nodes, state)
        elif el.tag == 'way':
            parsed = process_way(el, tags, bid_str, nodes, state)
        else:
            c = nodes[el.get('id')]
            if process_subway_node(c, tags, state):
                continue
            parsed = (None, [], [], c)
        if parsed is None:
            continue
        pts, outer_rings, inner_rings, c = parsed
        register_poi(el, tags, bid_str, pts, outer_rings, inner_rings, c, state)

    (
        outer_paths, outer_main_roads, outer_parks, outer_water,
        outer_buildings, outer_road_names, subway_stops,
    ) = collect_outer_layers(state)
    boundary = [encode(simplify(ring, 0.00002)) for ring in rings]
    print(
        f'{title}: {len(state["pois"])} pois, {len(state["roads"])} roads ({len(state["main_roads"])} main), '
        f'outerMain={len(outer_main_roads)}, outerMinor={len(outer_paths)}, '
        f'parks={len(outer_parks)}, water={len(outer_water)}, outerBldg={len(outer_buildings)}, '
        f'unnamed={len(state["unnamed_buildings"])}, roadNames={len(state["road_name_anchors"])}, '
        f'outerRoadNames={len(outer_road_names)}, subway={len(subway_stops)}',
        file=sys.stderr,
    )
    return (
        fn_prefix, title, state['box'], boundary, state['pois'], state['roads'], state['main_roads'],
        outer_paths, outer_main_roads, outer_parks, outer_water, outer_buildings,
        state['unnamed_buildings'], state['road_name_anchors'], outer_road_names, subway_stops,
    )


def kstr(s):
    return '"' + s.replace('\\', '\\\\').replace('"', '\\"').replace('$', '\\$') + '"'


def emit_string_list(lines, fn_name, items):
    lines.append(f'private fun {fn_name}(): List<String> = listOf(')
    for i in range(0, len(items), 4):
        lines.append('    ' + ' '.join(kstr(x) + ',' for x in items[i:i + 4]))
    lines.append(')')
    lines.append('')


def emit_field(lines, field_key, items, helper_refs):
    if not items:
        if field_key == 'paths':
            lines.append('    paths = emptyList(),')
        return
    if field_key in helper_refs:
        lines.append(f'    {field_key} = {helper_refs[field_key]},')
        return
    lines.append(f'    {field_key} = listOf(')
    for i in range(0, len(items), 4):
        lines.append('        ' + ' '.join(kstr(x) + ',' for x in items[i:i + 4]))
    lines.append('    ),')


def emit_place_list(lines, field_key, items, name_idx=0, pt_idx=1):
    if not items:
        return
    lines.append(f'    {field_key} = listOf(')
    for entry in items:
        name = entry[name_idx]
        c = entry[pt_idx]
        lines.append(f'        CampusPlace({kstr(name)}, PlaceKind.OTHER, {c[0]:.5f}, {c[1]:.5f}),')
    lines.append('    ),')


def format_campus_kotlin(lines, item):
    (
        fn_prefix, title, box, boundary, pois, roads, main_roads,
        outer_paths, outer_main_roads, outer_parks, outer_water, outer_buildings,
        unnamed_buildings, road_names, outer_road_names, subway_stops,
    ) = item
    fields = [
        ('paths', roads),
        ('mainPaths', main_roads),
        ('outerPaths', outer_paths),
        ('outerMainPaths', outer_main_roads),
        ('outerParks', outer_parks),
        ('outerWater', outer_water),
        ('outerBuildings', outer_buildings),
        ('unnamedBuildings', unnamed_buildings),
    ]
    helper_refs = {}
    for field_key, items in fields:
        if len(items) > 40:
            hname = f'{fn_prefix}{field_key[0].upper()}{field_key[1:]}'
            emit_string_list(lines, hname, items)
            helper_refs[field_key] = f'{hname}()'

    lines.append(f'private fun {fn_prefix}CampusMap(): CampusMapData = CampusMapData(')
    lines.append(f'    campus = {kstr(title)},')
    lines.append(f'    minLat = {box[0]:.5f}, minLon = {box[1]:.5f}, maxLat = {box[2]:.5f}, maxLon = {box[3]:.5f},')
    lines.append('    boundary = listOf(' + ', '.join(kstr(b) for b in boundary) + '),')
    lines.append('    places = listOf(')
    for name, kind, c, outline in pois:
        lines.append(f'        CampusPlace({kstr(name)}, PlaceKind.{kind}, {c[0]:.5f}, {c[1]:.5f}, {kstr(outline)}),')
    lines.append('    ),')
    for field_key, items in fields:
        emit_field(lines, field_key, items, helper_refs)
    emit_place_list(lines, 'roadNames', road_names, 0, 1)
    emit_place_list(lines, 'outerRoadNames', outer_road_names, 0, 1)
    emit_place_list(lines, 'subwayStops', subway_stops, 1, 2)
    lines.append(')')
    lines.append('')


def main():
    out_path = sys.argv[1]
    osm_dir = sys.argv[2] if len(sys.argv) > 2 else 'osm'
    out = [
        process_campus(fname, title, fn_prefix, boundary_spec, osm_dir)
        for fname, title, fn_prefix, boundary_spec in CAMPUS
    ]
    lines = [
        'package com.xjtu.toolbox.campusmap',
        '',
        '// 由 OpenStreetMap 数据生成（© OpenStreetMap contributors，ODbL 1.0），不要手改；课表楼名与分区别名见 CampusMap.kt。',
        '',
        'internal val GENERATED_CAMPUS_MAPS: List<CampusMapData> = listOf(',
    ]
    for item in out:
        lines.append(f'    {item[0]}CampusMap(),')
    lines.append(')')
    lines.append('')
    for item in out:
        format_campus_kotlin(lines, item)
    io.open(out_path, 'w', encoding='utf-8', newline='\n').write('\n'.join(lines).rstrip() + '\n')


if __name__ == '__main__':
    main()
