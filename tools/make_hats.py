# 오목이 모자 만들기: 도트 모자를 그려서 프레임마다 머리 위에 씌운 그림을 만들어요
#   windows/sprites/<모자>/  ·  android/app/src/main/res/drawable-nodpi/bird_<모자>_<프레임>.png
#   산타 모자는 원래 그림(xmas)에서 위치를 읽어 와 다른 모자도 같은 자리에 씌워요
import os
import numpy as np
from PIL import Image, ImageDraw

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SP = os.path.join(root, 'windows', 'sprites')
AND = os.path.join(root, 'android', 'app', 'src', 'main', 'res', 'drawable-nodpi')
FRAMES = ['blink1', 'blink2', 'blink3', 'blink4'] + ['flap%d' % i for i in range(1, 9)]
OUT = (61, 40, 46, 255)   # 원래 그림의 테두리 색

# 산타 모자 위치 → 프레임마다 모자 바닥 가운데(앵커)
anchor = {}
for n in FRAMES:
    a = np.array(Image.open(os.path.join(SP, n + '.png')).convert('RGBA')).astype(int)
    b = np.array(Image.open(os.path.join(SP, 'xmas', n + '.png')).convert('RGBA')).astype(int)
    ys, xs = np.where(np.abs(a - b).sum(axis=2) > 0)
    anchor[n] = (int(xs.min()) + 27, int(ys.min()) + 36)


def outline(im):
    """색칠한 모양 둘레에 1픽셀 진한 테두리"""
    a = np.array(im)
    al = a[:, :, 3] > 0
    pad = np.pad(al, 1)
    near = pad[:-2, 1:-1] | pad[2:, 1:-1] | pad[1:-1, :-2] | pad[1:-1, 2:]
    edge = near & ~al
    a[edge] = OUT
    return Image.fromarray(a, 'RGBA')


def canvas(w, h):
    im = Image.new('RGBA', (w, h), (0, 0, 0, 0))
    return im, ImageDraw.Draw(im)


def crown():
    w, h = 40, 26
    im, d = canvas(w, h)
    G, GL, GD = (246, 196, 60, 255), (255, 226, 120, 255), (214, 150, 40, 255)
    d.rectangle([4, 15, 35, 23], fill=G)
    for cx in (8, 20, 32):   # 뾰족 세 개
        d.polygon([(cx - 6, 16), (cx, 4), (cx + 6, 16)], fill=G)
        d.line([(cx - 3, 13), (cx, 6)], fill=GL)
    d.line([(5, 16), (34, 16)], fill=GL)
    d.rectangle([4, 21, 35, 23], fill=GD)
    for cx, col in ((8, (233, 80, 110, 255)), (20, (80, 170, 240, 255)), (32, (120, 210, 120, 255))):
        d.rectangle([cx - 1, 18, cx + 1, 20], fill=col); d.point((cx - 1, 18), fill=(255, 255, 255, 255))
    for cx in (8, 20, 32):
        d.ellipse([cx - 2, 1, cx + 2, 5], fill=(255, 240, 160, 255))
    return outline(im)


def ribbon():
    w, h = 40, 22
    im, d = canvas(w, h)
    P, PL, PD = (255, 140, 180, 255), (255, 190, 215, 255), (220, 90, 140, 255)
    d.ellipse([3, 3, 18, 17], fill=P); d.ellipse([21, 3, 36, 17], fill=P)
    d.ellipse([6, 6, 13, 13], fill=PD); d.ellipse([26, 6, 33, 13], fill=PD)
    d.line([(5, 6), (8, 4)], fill=PL); d.line([(24, 5), (27, 4)], fill=PL)
    d.polygon([(15, 14), (11, 21), (16, 19)], fill=P); d.polygon([(24, 14), (28, 21), (23, 19)], fill=P)
    d.ellipse([15, 6, 24, 15], fill=PL); d.ellipse([17, 8, 22, 13], fill=P)
    return outline(im)


def beanie():
    w, h = 50, 32
    im, d = canvas(w, h)
    B, BL, BD, W = (90, 150, 230, 255), (140, 190, 250, 255), (60, 110, 190, 255), (250, 250, 255, 255)
    d.ellipse([20, 0, 30, 10], fill=W); d.point((22, 3), fill=(215, 225, 240, 255)); d.point((27, 6), fill=(215, 225, 240, 255))
    d.pieslice([3, 7, 46, 44], 180, 360, fill=B)
    d.rectangle([3, 22, 46, 25], fill=W)
    d.rectangle([3, 25, 46, 30], fill=BD)
    for x in range(5, 46, 3): d.line([(x, 26), (x, 29)], fill=B)
    d.arc([8, 11, 40, 40], 200, 250, fill=BL, width=2)
    for x in range(8, 44, 6): d.point((x, 23), fill=(255, 140, 180, 255))
    return outline(im)


def party():
    w, h = 34, 40
    im, d = canvas(w, h)
    Y, P, W = (255, 214, 80, 255), (255, 120, 170, 255), (255, 255, 255, 255)
    d.polygon([(4, 37), (17, 6), (30, 37)], fill=Y)
    a = np.array(im)
    for y in range(h):   # 줄무늬
        for x in range(w):
            if a[y, x, 3] and ((x + y) // 5) % 2 == 0: a[y, x] = P
    im = Image.fromarray(a, 'RGBA'); d = ImageDraw.Draw(im)
    for x, y in ((12, 26), (20, 18), (22, 31), (14, 34)): d.point((x, y), fill=W)
    d.ellipse([13, 0, 21, 8], fill=(130, 210, 250, 255)); d.point((15, 2), fill=W)
    d.rectangle([3, 35, 31, 38], fill=(255, 245, 200, 255))
    return outline(im)


def flowers():
    w, h = 52, 18
    im, d = canvas(w, h)
    leaf = (110, 190, 90, 255)
    d.arc([2, 5, 49, 40], 200, 340, fill=leaf, width=2)
    cols = [(255, 150, 190, 255), (255, 220, 90, 255), (255, 255, 255, 255), (190, 160, 255, 255), (255, 150, 190, 255)]
    pts = [(7, 12), (16, 7), (26, 5), (36, 7), (45, 12)]
    for (cx, cy), c in zip(pts, cols):
        for dx, dy in ((-2, 0), (2, 0), (0, -2), (0, 2)):
            d.ellipse([cx + dx - 2, cy + dy - 2, cx + dx + 2, cy + dy + 2], fill=c)
        d.ellipse([cx - 1, cy - 1, cx + 1, cy + 1], fill=(255, 190, 60, 255))
    for x, y in ((11, 10), (21, 6), (31, 6), (41, 10)): d.polygon([(x - 2, y + 1), (x, y - 2), (x + 2, y + 1)], fill=leaf)
    return outline(im)


def frog():
    w, h = 52, 34
    im, d = canvas(w, h)
    G, GL, GD = (120, 200, 100, 255), (170, 230, 140, 255), (80, 160, 70, 255)
    d.pieslice([4, 10, 47, 48], 180, 360, fill=G)
    d.rectangle([4, 27, 47, 31], fill=GD)
    for ex in (9, 30):   # 눈 두 개
        d.ellipse([ex, 2, ex + 12, 14], fill=G)
        d.ellipse([ex + 2, 4, ex + 10, 12], fill=(255, 255, 255, 255))
        d.ellipse([ex + 4, 6, ex + 8, 10], fill=(40, 30, 35, 255)); d.point((ex + 5, 7), fill=(255, 255, 255, 255))
    d.arc([14, 14, 38, 26], 20, 160, fill=(60, 110, 50, 255))
    d.ellipse([8, 19, 12, 22], fill=(255, 160, 170, 255)); d.ellipse([39, 19, 43, 22], fill=(255, 160, 170, 255))
    d.line([(10, 15), (14, 13)], fill=GL)
    return outline(im)


HATS = {'crown': crown(), 'ribbon': ribbon(), 'beanie': beanie(), 'party': party(), 'flowers': flowers(), 'frog': frog()}
# 모자 바닥 위치 조정 (머리에 얹히는 깊이): 앵커 y 에서 얼마나 위로
SINK = {'crown': 10, 'ribbon': 14, 'beanie': 3, 'party': 9, 'flowers': 11, 'frog': 4}
SHIFT = {'ribbon': 8}   # 리본은 살짝 오른쪽

for name, hat in HATS.items():
    od = os.path.join(SP, name); os.makedirs(od, exist_ok=True)
    for n in FRAMES:
        base = Image.open(os.path.join(SP, n + '.png')).convert('RGBA')
        a = np.array(base)
        ax, ay = anchor[n]
        # 날갯짓할 때 머리 위 검은 깃(볏)은 모자 아래로 숨겨요
        for y in range(0, max(0, ay - 13)):
            for x in range(max(0, ax - 22), min(a.shape[1], ax + 23)):
                if a[y, x, 3] > 0 and int(a[y, x, 0]) + int(a[y, x, 1]) + int(a[y, x, 2]) < 600: a[y, x] = (0, 0, 0, 0)
        im = Image.fromarray(a, 'RGBA')
        x0 = ax - hat.width // 2 + SHIFT.get(name, 0); y0 = ay + SINK[name] - hat.height - 4
        layer = Image.new('RGBA', im.size, (0, 0, 0, 0)); layer.paste(hat, (x0, max(0, y0)))
        im = Image.alpha_composite(im, layer)
        im.save(os.path.join(od, n + '.png'))
        im.save(os.path.join(AND, 'bird_%s_%s.png' % (name, n)))
# 산타 모자도 안드로이드에
for n in FRAMES:
    Image.open(os.path.join(SP, 'xmas', n + '.png')).save(os.path.join(AND, 'bird_santa_%s.png' % n))

# 미리 보기
names = ['none', 'santa'] + list(HATS)
sheet = Image.new('RGBA', (len(names) * 150, 2 * 140), (200, 225, 245, 255))
for i, nm in enumerate(names):
    for j, fr in enumerate(['blink1', 'flap4']):
        p = os.path.join(SP, fr + '.png') if nm == 'none' else os.path.join(SP, 'xmas' if nm == 'santa' else nm, fr + '.png')
        im = Image.open(p).convert('RGBA'); sheet.alpha_composite(im, (i * 150, j * 140))
sheet.resize((sheet.width * 2, sheet.height * 2), Image.NEAREST).save('/tmp/hats_preview.png')
print('ok', list(HATS))
