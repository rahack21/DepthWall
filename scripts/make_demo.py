"""Draws the bundled demo scene: app/src/main/assets/demo.jpg and its exact depth map."""
import math, random, sys
import cairocffi as cairo, cv2, numpy as np

W, H = 1080, 2340
random.seed(11)
out = sys.argv[1]


def surf():
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, H)
    return s, cairo.Context(s)


def arr(s):
    return np.frombuffer(bytes(s.get_data()), np.uint8).reshape(H, W, 4)[..., :3].copy()


cs, c = surf()
ds, d = surf()
d.set_source_rgb(0, 0, 0); d.paint()
g = cairo.LinearGradient(0, 0, 0, 1650)
for t, col in ((0, (.07, .09, .23)), (.35, (.25, .20, .43)), (.62, (.74, .36, .45)), (.82, (.98, .60, .40)), (1, (1, .80, .56))):
    g.add_color_stop_rgb(t, *col)
c.set_source(g); c.paint()
for _ in range(170):
    y = random.random() ** 1.6 * 900
    c.set_source_rgba(1, .96, .9, (1 - y / 950) * random.uniform(.25, .9))
    c.arc(random.random() * W, y, random.uniform(.8, 2.3), 0, 7); c.fill()
g = cairo.RadialGradient(690, 1190, 60, 690, 1190, 620)
g.add_color_stop_rgba(0, 1, .86, .62, .75); g.add_color_stop_rgba(1, 1, .7, .5, 0)
c.set_source(g); c.paint()
c.set_source_rgb(1, .95, .82); c.arc(690, 1190, 118, 0, 7); c.fill()


def ridge(base, amp, rough, seed):
    r = random.Random(seed)
    ph = [(r.uniform(0, 7), r.uniform(.7, 1.3)) for _ in range(9)]
    def f(x):
        y = 0
        for k, (p, q) in enumerate(ph):
            s = math.sin(x / W * math.pi * (1.1 * 1.75 ** k) * q + p)
            y += (1 - 2 * abs(s) if k < 6 else s) * rough ** k
        return base - amp * y
    return f


def layer(f, top, bottom, z0, z1):
    for ctx in (c, d):
        ctx.move_to(-5, H + 5)
        for x in range(-5, W + 8, 3):
            ctx.line_to(x, f(x))
        ctx.line_to(W + 5, H + 5); ctx.close_path()
    y0 = min(f(x) for x in range(0, W, 9))
    g = cairo.LinearGradient(0, y0, 0, y0 + 620)
    g.add_color_stop_rgb(0, *top); g.add_color_stop_rgb(1, *bottom)
    c.set_source(g); c.fill()
    g = cairo.LinearGradient(0, y0, 0, H)
    g.add_color_stop_rgb(0, z0, z0, z0); g.add_color_stop_rgb(1, z1, z1, z1)
    d.set_source(g); d.fill()


def pine(x, base, h, col, z):
    lean = random.uniform(-.01, .01) * h
    for ctx in (c, d):
        ctx.set_source_rgb(*(col if ctx is c else (z, z, z)))
        ctx.rectangle(x - h * .011, base - h * .4, h * .022, h * .45); ctx.fill()
    n = 15
    for i in range(n):
        t = i / (n - 1)
        y = base - h * (.98 - t * .84)
        w = h * (.018 + .185 * t ** .88) * random.uniform(.86, 1.12)
        dy = h * .098
        l, r = w * random.uniform(.88, 1.1), w * random.uniform(.88, 1.1)
        sx = x + lean * (1 - t)
        for ctx in (c, d):
            ctx.move_to(sx, y - dy * .75)
            ctx.curve_to(sx + r * .22, y - dy * .1, sx + r * .6, y + dy * .22, sx + r, y + dy * .44)
            ctx.curve_to(sx + r * .5, y + dy * .36, sx + r * .25, y + dy * .4, sx, y + dy * .3)
            ctx.curve_to(sx - l * .25, y + dy * .4, sx - l * .5, y + dy * .36, sx - l, y + dy * .44)
            ctx.curve_to(sx - l * .6, y + dy * .22, sx - l * .22, y - dy * .1, sx, y - dy * .75)
            ctx.set_source_rgb(*(col if ctx is c else (z, z, z))); ctx.fill()


layer(ridge(1390, 150, .5, 5), (.66, .38, .50), (.96, .64, .52), .10, .14)
layer(ridge(1520, 140, .52, 21), (.45, .27, .44), (.82, .48, .50), .24, .30)
f = ridge(1690, 95, .5, 8)
layer(f, (.28, .18, .36), (.52, .30, .44), .40, .48)
for i in range(46):
    x = i * 25 + random.uniform(-9, 9); pine(x, f(x) + 26, random.uniform(70, 150), (.24, .155, .33), .43)
f = ridge(1900, 60, .45, 14)
for i in range(17):
    x = i * 68 + random.uniform(-22, 22); pine(x, f(x) + 40, random.uniform(170, 330), (.145, .10, .245), .60)
layer(f, (.15, .10, .25), (.10, .07, .19), .60, .70)
f = ridge(2170, 34, .4, 3)
for x, h in ((70, 1180), (268, 760), (1010, 990), (850, 560)):
    pine(x, f(x) + 60, h, (.05, .04, .11), .95)
layer(f, (.05, .04, .11), (.03, .025, .07), .93, 1.0)

img = arr(cs).astype(np.int16) + np.random.default_rng(1).integers(-2, 3, (H, W, 1))
cv2.imwrite(out + '/demo.jpg', np.clip(img, 0, 255).astype(np.uint8), [cv2.IMWRITE_JPEG_QUALITY, 91])
cv2.imwrite(out + '/demo_depth.png', cv2.resize(arr(ds)[..., 0], (504, 1092), interpolation=cv2.INTER_AREA))
