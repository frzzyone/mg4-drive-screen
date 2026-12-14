# Step 1 of 2 for assets/mg4_rear.png (not in the repo): python3 mg4_cut.py <top-view photo, nose right> <out prefix>
# Cut the MG4 out of the light studio background: car = saturated (paint) or dark (glass, trim, mirrors).
import sys, colorsys
from PIL import Image, ImageFilter, ImageDraw
src, out = sys.argv[1], sys.argv[2]
im = Image.open(src).convert('RGB')
W, H = im.size
px = im.load()
m = Image.new('L', (W, H), 0); mp = m.load()
for y in range(H):
    for x in range(W):
        r, g, b = px[x, y]
        h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
        sat = (max(r, g, b) - min(r, g, b)) / 255
        if sat > 0.28 or l < 0.42: mp[x, y] = 255
m = m.filter(ImageFilter.MedianFilter(5)).filter(ImageFilter.MaxFilter(17)).filter(ImageFilter.MinFilter(17))   # close reflections
mp = m.load()                                 # the filtered image, not the first one
# fill holes: flood the background from a corner, everything not reached is car
f = m.copy(); ImageDraw.floodfill(f, (0, 0), 128)
fp = f.load()
for y in range(H):
    for x in range(W):
        mp[x, y] = 0 if fp[x, y] == 128 else 255
for x in range(W):                            # the car is solid across its width: fill each column edge to edge
    ys = [y for y in range(H) if mp[x, y]]
    if ys:
        for y in range(ys[0], ys[-1] + 1): mp[x, y] = 255
bbox = m.getbbox(); print('car bbox', bbox)
m = m.crop(bbox); car = im.crop(bbox)
m = m.filter(ImageFilter.GaussianBlur(0.8))
# photo: near the outline, drop pixels that are studio background (light, unsaturated) that the closing pulled in
from PIL import ImageOps
inner = ImageOps.expand(m, 30, 0).filter(ImageFilter.MinFilter(21)).crop((30, 30, 30 + m.size[0], 30 + m.size[1])); ip = inner.load(); cp = car.load(); qm = m.load()
for y in range(m.size[1]):
    for x in range(m.size[0]):
        if qm[x, y] and not ip[x, y]:
            r, g, b = cp[x, y]
            if (max(r, g, b) - min(r, g, b)) < 40 and min(r, g, b) > 150: qm[x, y] = 0
cut = car.convert('RGBA'); cut.putalpha(m)
# nose is on the right in the photo: rotate so the nose points up, rear down
cut = cut.rotate(90, expand=True)
sil = Image.new('RGBA', cut.size, (0, 0, 0, 0)); sil.putalpha(cut.getchannel('A'))
cut.save(out + '_photo.png'); sil.save(out + '_mask.png')
print('size', cut.size)
