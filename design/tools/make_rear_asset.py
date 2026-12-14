# Step 2 of 2: python3 make_rear_asset.py <prefix>_photo.png app/src/main/assets/mg4_rear.png (needs Pillow)
# The reverse view's car: the MG4 top-view photo (cut out by mg4_cut.py) scaled so the body spans cols 9-10
# (296 design px), cropped to the part above the bumper line (y 0..400) and faded at the top (alpha 0 at y 40,
# 25 % at y 200, full from y 330). Drawn by the app at x = CX - 195 * K, y = 0, 1:1 in design px.
import sys
from PIL import Image
src, out = sys.argv[1], sys.argv[2]
p = Image.open(src).convert('RGBA')
K = 296 / 337
w, h = round(p.width * K), round(p.height * K)
p = p.resize((w, h), Image.LANCZOS).crop((0, h - 400, w, h))
a = p.getchannel('A')
def fade(y):
    if y <= 40: return 0.0
    if y <= 200: return 0.25 * (y - 40) / 160
    if y <= 330: return 0.25 + 0.75 * (y - 200) / 130
    return 1.0
ap = a.load()
for y in range(400):
    f = fade(y)
    for x in range(w): ap[x, y] = int(ap[x, y] * f)
p.putalpha(a)
p.save(out, optimize=True)
print(p.size, 'left at', 1428 - 195 * K)
