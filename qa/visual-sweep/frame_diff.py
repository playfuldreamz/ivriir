"""Decide whether playback is advancing by comparing two screenshots of the video area.

WHY PIXELS: IvriirDiag only logs posMs when a SEGMENT loads. With a 90 s buffer nothing is
logged for 90+ seconds while playback is perfectly healthy, so a log-based "did posMs change"
check reports a false stall (measured on Shawshank: posMs frozen at 2552 with 90 s buffered and
the OSD clock visibly running).

The video region changes every second when playing. A frozen frame (pause, stall, black screen)
does not. Comparing a centre crop of the video area is cheap and needs no OCR.

Usage:  python frame_diff.py <a.png> <b.png>
Prints a 0..1 difference ratio. Below ~0.002 means the picture did not change.
"""
import sys
from PIL import Image, ImageChops, ImageStat

def diff(a_path, b_path):
    a = Image.open(a_path).convert('RGB')
    b = Image.open(b_path).convert('RGB')
    w, h = a.size
    # Centre of the video area: exclude the OSD strip at the bottom and the header at the top,
    # and stay well inside the letterbox so UI text cannot contribute movement.
    box = (int(w * 0.28), int(h * 0.22), int(w * 0.72), int(h * 0.62))
    a, b = a.crop(box), b.crop(box)
    d = ImageChops.difference(a, b)
    stat = ImageStat.Stat(d)
    mean = sum(stat.mean) / len(stat.mean)
    return mean / 255.0

if __name__ == '__main__':
    r = diff(sys.argv[1], sys.argv[2])
    print(f'{r:.5f}')
