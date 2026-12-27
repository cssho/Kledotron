"""Cast 機器の画面に出す静止画を作る。重なる波の線だけの、自前の絵。

使い方: python tools/make_cast_picture.py(numpy と av が要る)
"""
import av
import numpy as np

SIZE = 800
LINES = 14
AMBER = np.array([255, 145, 0]) / 255
CYAN = np.array([0, 229, 255]) / 255

y, x = np.mgrid[0:SIZE, 0:SIZE] / SIZE
picture = np.zeros((SIZE, SIZE, 3))
for line in range(LINES):
    part = line / (LINES - 1)
    # 端で細くまとまり、中ほどで広がる。
    swell = np.sin(np.pi * x) ** 2
    height = 0.5 + swell * (0.26 * (part - 0.5) + 0.13 * np.sin(2 * np.pi * (1.5 * x + 0.55 * part)))
    slope = np.gradient(height, 1 / SIZE, axis=1)
    distance = np.abs(y - height) / np.sqrt(1 + slope**2) * SIZE
    light = np.exp(-((distance / 1.3) ** 2)) + 0.16 * np.exp(-distance / 9)
    picture += light[..., None] * (AMBER * (1 - part) + CYAN * part) * (0.45 + 0.55 * swell[..., None])
pixels = (np.clip(1 - np.exp(-1.6 * picture), 0, 1) * 255).astype(np.uint8)

with av.open("app/src/main/res/raw/cast_picture.png", "w", format="image2") as output:
    stream = output.add_stream("png", rate=1)
    stream.width = stream.height = SIZE
    stream.pix_fmt = "rgb24"
    frame = av.VideoFrame.from_ndarray(pixels, format="rgb24")
    for packet in [*stream.encode(frame), *stream.encode(None)]:
        output.mux(packet)
