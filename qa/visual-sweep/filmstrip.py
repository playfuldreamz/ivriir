"""Stitch a folder's numbered screenshots into one filmstrip, in order."""
import sys, os, re
from PIL import Image, ImageDraw

src, out = sys.argv[1], sys.argv[2]
out_abs = os.path.abspath(out)
# Exclude the filmstrip itself: it lives in the same folder, so a second run would otherwise
# stitch the previous filmstrip in as a frame (visible in the first generated strips).
files = [
    f for f in os.listdir(src)
    if f.lower().endswith('.png') and os.path.abspath(os.path.join(src, f)) != out_abs
]
def key(f):
    m = re.match(r'^(\d+)', f)
    return (int(m.group(1)) if m else 999, f)
files.sort(key=key)
if not files:
    print('no images'); sys.exit(0)

thumb_w = 640
cols = 2
imgs = []
skipped = []
for f in files:
    try:
        im = Image.open(os.path.join(src, f)).convert('RGB')
        ratio = thumb_w / im.width
        imgs.append((f, im.resize((thumb_w, max(1, int(im.height * ratio)))), im))
    except Exception as exc:
        # A run killed mid-capture can leave a truncated PNG (adb pull interrupted). Skip it
        # rather than aborting the whole strip - the other frames are still worth reviewing.
        skipped.append(f)
if not imgs:
    print('no readable images'); sys.exit(0)

row_h = max(i[1].height for i in imgs) + 26
rows = (len(imgs) + cols - 1) // cols
canvas = Image.new('RGB', (thumb_w * cols, row_h * rows), (16, 16, 20))
draw = ImageDraw.Draw(canvas)
for idx, (name, im, _orig) in enumerate(imgs):
    c, r = idx % cols, idx // cols
    x, y = c * thumb_w, r * row_h + 22
    canvas.paste(im, (x, y))
    draw.text((x + 6, r * row_h + 5), name, fill=(200, 200, 210))
canvas.save(out)
if skipped:
    print(f'{out}  ({len(imgs)} frames, skipped {len(skipped)} unreadable: {", ".join(skipped)})')
else:
    print(f'{out}  ({len(imgs)} frames)')
