"""앱 아이콘(res/mipmap/ic_launcher.png)을 그린다. 모니터에서 스피커로 소리가 나가는 모양."""
from pathlib import Path
from PIL import Image, ImageDraw

S = 192
im = Image.new("RGBA", (S * 4, S * 4), (0, 0, 0, 0))
d = ImageDraw.Draw(im)
k = 4
d.ellipse((0, 0, S * k - 1, S * k - 1), fill=(29, 91, 58, 255))
w = (235, 245, 238, 255)
# 스피커
d.rectangle((52 * k, 78 * k, 76 * k, 114 * k), fill=w)
d.polygon([(76 * k, 78 * k), (104 * k, 54 * k), (104 * k, 138 * k), (76 * k, 114 * k)], fill=w)
# 소리 물결
for r in (22, 40):
    box = ((104 + 6 - r) * k, (96 - r) * k, (104 + 6 + r) * k, (96 + r) * k)
    d.arc(box, -50, 50, fill=w, width=9 * k)
out = Path(__file__).parent / "res" / "mipmap" / "ic_launcher.png"
im.resize((S, S), Image.LANCZOS).save(out)
print(out)
